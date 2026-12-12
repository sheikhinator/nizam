package com.nizam.app.feature.safe

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nizam.app.feature.linux.LinuxEnv
import com.nizam.app.feature.living.Engines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Repair mode. Off by default; the user turns it on. Atlas then runs a small MCP server on the phone,
 * reachable through a free Cloudflare tunnel at a secret address, so Claude can see Atlas's own screen,
 * tap, type, scroll, go back and read Atlas's logs. Only Atlas's window: never other apps, files,
 * messages or keys. Shows a notification while on, and turns itself off after 30 minutes.
 */
object Repair {
    const val MINUTES = 30
    private const val PORT_HINT = 0

    var state by mutableStateOf("off")          // off, starting, on, failed
        private set
    var detail by mutableStateOf("")
        private set
    var address by mutableStateOf("")
        private set
    var endsAt by mutableStateOf(0L)
        private set
    /** The last request that reached Atlas and how it was answered, shown in the panel to see what Claude tried. */
    var last by mutableStateOf("")
        private set
    /** Whether a request sent to the public address comes back through the tunnel. */
    var check by mutableStateOf("")
        private set
    private val tunnelLog = ArrayDeque<String>()
    fun tunnelLogText() = synchronized(tunnelLog) { tunnelLog.joinToString("\n") }

    private fun selfCheck(p: Process) {
        check = "Checking the tunnel…"
        val client = okhttp3.OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        val body = okhttp3.RequestBody.create("application/json".toMediaTypeOrNull(), "{\"jsonrpc\":\"2.0\",\"id\":\"self\",\"method\":\"ping\"}")
        var why = ""
        repeat(15) {
            if (state != "on") return
            if (!p.isAlive) { check = "The tunnel closed. Turn Repair mode off and on again."; return }
            val r = runCatching { client.newCall(okhttp3.Request.Builder().url(address).header("X-Atlas-Self", "1").post(body).build()).execute().use { it.code } }
            if (r.getOrNull() == 200) { check = "Tunnel works: Claude can reach Atlas at this address."; last = ""; Reports.crumb("repair tunnel check ok"); return }
            why = r.exceptionOrNull()?.message ?: "answer ${r.getOrNull()}"
            Thread.sleep(3000)
        }
        val err = tunnelLogText().lines().lastOrNull { it.contains("ERR") || it.contains("error", true) }?.substringAfter("ERR")?.trim()?.take(140).orEmpty()
        check = "The tunnel isn't passing requests to Atlas ($why)." + (if (err.isNotBlank()) " Tunnel says: $err" else "") + " Try switching between Wi-Fi and mobile data, then turn Repair mode off and on."
        Reports.crumb("repair tunnel check failed: $why")
    }

    private var key = ""
    private var server: ServerSocket? = null
    private var tunnel: Process? = null
    private var activity: WeakReference<Activity>? = null
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastScale = 1f
    private val offTimer = Runnable { app?.let { stop(it) } }
    private var app: Context? = null

    /** Keeps track of Atlas's visible screen. Called once at start. */
    fun attach(a: Application) {
        app = a.applicationContext
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(x: Activity) { activity = WeakReference(x) }
            override fun onActivityCreated(x: Activity, b: Bundle?) {}
            override fun onActivityStarted(x: Activity) {}
            override fun onActivityPaused(x: Activity) {}
            override fun onActivityStopped(x: Activity) {}
            override fun onActivitySaveInstanceState(x: Activity, b: Bundle) {}
            override fun onActivityDestroyed(x: Activity) { if (activity?.get() === x) activity = null }
        })
    }

    fun start(c: Context) {
        if (state == "starting" || state == "on") return
        app = c.applicationContext
        state = "starting"; detail = "Starting the repair server…"; address = ""; check = ""; last = ""
        scope.launch {
            runCatching {
                key = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                val s = ServerSocket(PORT_HINT, 16, InetAddress.getByName("127.0.0.1")); server = s
                Thread { serve(s) }.apply { isDaemon = true }.start()
                runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, RepairService::class.java)) }

                if (!LinuxEnv.available(c)) error("This build of Atlas doesn't include the Linux tools the tunnel needs.")
                detail = "Getting the secure tunnel ready. The first time, Atlas downloads its Linux tools, which can take a few minutes…"
                val d = Engines.linux(c) ?: error("Atlas's Linux computer couldn't be set up on this phone.")
                val get = LinuxEnv.run(c, "command -v cloudflared >/dev/null || ((command -v curl >/dev/null || (apt-get update -qq; DEBIAN_FRONTEND=noninteractive apt-get install -y -qq curl ca-certificates)) && curl -fsSL -o /usr/local/bin/cloudflared https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64 && chmod +x /usr/local/bin/cloudflared)", "/root", 600, d)
                if (get.code != 0) error("Couldn't download the tunnel: " + get.out.takeLast(160))

                detail = "Opening the tunnel…"
                val pb = ProcessBuilder(LinuxEnv.command(c, d, listOf(d.shell, "-lc",
                    "exec cloudflared tunnel --no-autoupdate --protocol http2 --url http://127.0.0.1:${s.localPort}"), "/root")).redirectErrorStream(true)
                pb.environment().clear(); pb.environment().putAll(LinuxEnv.env(c))
                val p = pb.start(); tunnel = p
                val found = CountDownLatch(1); var url = ""
                Thread {
                    runCatching {
                        p.inputStream.bufferedReader().forEachLine { line ->
                            synchronized(tunnelLog) { tunnelLog.addLast(line.take(200)); while (tunnelLog.size > 40) tunnelLog.removeFirst() }
                            if (url.isBlank()) Regex("https://[a-z0-9-]+\\.trycloudflare\\.com").find(line)?.let { url = it.value; found.countDown() }
                        }
                    }
                }.apply { isDaemon = true }.start()
                if (!found.await(90, TimeUnit.SECONDS) || url.isBlank()) error("The tunnel didn't open. Your network may block Cloudflare; try another Wi-Fi or mobile data.")

                address = "$url/$key/mcp"
                endsAt = System.currentTimeMillis() + MINUTES * 60_000L
                main.removeCallbacks(offTimer); main.postDelayed(offTimer, MINUTES * 60_000L)
                state = "on"; detail = ""
                selfCheck(p)
                Reports.crumb("Repair mode on")
                runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, RepairService::class.java)) }
            }.onFailure {
                shutdown()
                state = "failed"; detail = it.message ?: "Repair mode couldn't start."
                runCatching { c.stopService(Intent(c, RepairService::class.java)) }
            }
        }
    }

    fun stop(c: Context) {
        shutdown()
        state = "off"; detail = ""; address = ""; endsAt = 0L; check = ""
        Reports.crumb("Repair mode off")
        runCatching { c.stopService(Intent(c, RepairService::class.java)) }
    }

    private fun shutdown() {
        main.removeCallbacks(offTimer)
        runCatching { server?.close() }; server = null
        runCatching { tunnel?.destroy() }; tunnel = null
        key = ""
    }

    // ── the tiny HTTP + MCP server ────────────────────────────────────────────
    private fun serve(s: ServerSocket) {
        while (!s.isClosed) {
            val sock = runCatching { s.accept() }.getOrNull() ?: break
            Thread { runCatching { handle(sock) }; runCatching { sock.close() } }.apply { isDaemon = true }.start()
        }
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 30_000
        val input = BufferedInputStream(sock.getInputStream())
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return; head.append(b.toChar()); if (head.length > 16_000) return }
        val lines = head.lines()
        val (method, path) = lines.first().split(" ").let { (it.getOrElse(0) { "" }) to (it.getOrElse(1) { "" }) }
        val len = lines.firstOrNull { it.startsWith("content-length:", true) }?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        val chunked = lines.any { it.startsWith("transfer-encoding:", true) && it.contains("chunked", true) }
        val body = if (chunked) readChunked(input) else ByteArray(len.coerceIn(0, 2_000_000)).also { var r = 0; while (r < it.size) { val n = input.read(it, r, it.size - r); if (n < 0) break; r += n } }
        val out = sock.getOutputStream()
        val tail = path.substringBefore('?').let { if (key.isNotBlank() && it.contains(key)) it.replace(key, "<key>") else it }.take(60)
        last = "$method $tail"; Reports.crumb("repair request: $method $tail")
        val k = key
        val okPath = k.isNotBlank() && MessageDigest.isEqual(path.substringBefore('?').toByteArray(), "/$k/mcp".toByteArray())
        if (!okPath) return write(out, 404, "application/json", "{\"error\":\"not_found\"}")
        if (method == "OPTIONS") return write(out, 204, "text/plain", "")
        if (method == "GET" || method == "DELETE" || method == "HEAD") return write(out, 405, "text/plain", "Use POST")
        if (method != "POST") return write(out, 405, "text/plain", "Use POST")
        val req = runCatching { JSONObject(String(body)) }.getOrNull() ?: return write(out, 400, "application/json", rpcError(null, -32700, "Parse error").toString())
        val id = req.opt("id")
        if (id == null || req.isNull("id")) return write(out, 202, "application/json", "")
        val res = runCatching { rpc(req.optString("method"), req.optJSONObject("params") ?: JSONObject()) }
            .fold({ JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", it) }, { rpcError(id, -32603, it.message ?: "Error") })
        write(out, 200, "application/json", res.toString())
    }

    private fun readChunked(input: BufferedInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
        while (out.size() < 2_000_000) {
            val size = line().substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size == 0) { line(); break }
            val buf = ByteArray(size); var r = 0
            while (r < size) { val n = input.read(buf, r, size - r); if (n < 0) break; r += n }
            out.write(buf, 0, r); line()
        }
        return out.toByteArray()
    }

    private fun rpcError(id: Any?, code: Int, msg: String) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", msg))

    private fun write(out: OutputStream, code: Int, type: String, text: String) {
        val bytes = text.toByteArray()
        val status = when (code) { 200 -> "OK"; 202 -> "Accepted"; 204 -> "No Content"; 400 -> "Bad Request"; 404 -> "Not Found"; else -> "Method Not Allowed" }
        last = "$last → $code"
        out.write(("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nMcp-Session-Id: atlas-repair\r\n" +
            "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nAccess-Control-Allow-Methods: POST, GET, OPTIONS\r\nAccess-Control-Expose-Headers: Mcp-Session-Id\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(bytes); out.flush()
    }

    private fun tool(name: String, desc: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", desc)
            .put("inputSchema", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required)))

    private fun num(d: String) = JSONObject().put("type", "number").put("description", d)
    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)

    private fun rpc(method: String, p: JSONObject): JSONObject = when (method) {
        "initialize" -> JSONObject().put("protocolVersion", p.optString("protocolVersion").ifBlank { "2025-06-18" })
            .put("capabilities", JSONObject().put("tools", JSONObject()))
            .put("serverInfo", JSONObject().put("name", "atlas-repair").put("version", com.nizam.app.BuildConfig.VERSION_NAME))
            .put("instructions", "Repair mode for the Atlas app on the owner's phone. Only Atlas's own window is reachable. Call see_screen first; tap and swipe use that picture's pixel coordinates.")
        "ping" -> JSONObject()
        "tools/list" -> JSONObject().put("tools", JSONArray(listOf(
            tool("see_screen", "A picture of Atlas's screen right now, with the screen's route and size."),
            tool("tap", "Tap Atlas's screen at a point in the last see_screen picture.", JSONObject().put("x", num("x in picture pixels")).put("y", num("y in picture pixels")), listOf("x", "y")),
            tool("swipe", "Drag from one point to another (scroll), in picture pixels.", JSONObject().put("x1", num("start x")).put("y1", num("start y")).put("x2", num("end x")).put("y2", num("end y")), listOf("x1", "y1", "x2", "y2")),
            tool("type", "Type text into the field that has focus.", JSONObject().put("text", str("text to type")), listOf("text")),
            tool("key", "Press a key: back, enter or delete.", JSONObject().put("name", str("back, enter or delete")), listOf("name")),
            tool("read_logs", "Atlas's recent logs, crash log and the last steps."),
        )))
        "tools/call" -> call(p.optString("name"), p.optJSONObject("arguments") ?: JSONObject())
        else -> throw IllegalArgumentException("Unknown method $method")
    }

    private fun text(t: String, error: Boolean = false) = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", t))).put("isError", error)

    private fun <T> onMain(block: () -> T): T? {
        var r: T? = null; val done = CountDownLatch(1)
        main.post { r = runCatching(block).getOrNull(); done.countDown() }
        done.await(5, TimeUnit.SECONDS); return r
    }

    private fun touch(points: List<Pair<Float, Float>>) {
        val a = activity?.get() ?: return
        val down = SystemClock.uptimeMillis()
        points.forEachIndexed { i, (x, y) ->
            val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; points.lastIndex -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            onMain {
                val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x / lastScale, y / lastScale, 0)
                e.source = InputDevice.SOURCE_TOUCHSCREEN
                a.window.decorView.dispatchTouchEvent(e).also { e.recycle() }
            }
            Thread.sleep(if (points.size > 2) 16 else 60)
        }
    }

    private fun call(name: String, a: JSONObject): JSONObject {
        Reports.crumb("repair: $name")
        val act = activity?.get()
        if (act == null && name != "read_logs") return text("Atlas isn't on screen. Ask the owner to open Atlas.", true)
        return when (name) {
            "see_screen" -> {
                val shot = onMain {
                    val v = act!!.window.decorView
                    lastScale = minOf(1f, 900f / v.width.coerceAtLeast(1))
                    Reports.capture(v) to "${(v.width * lastScale).toInt()}x${(v.height * lastScale).toInt()}"
                }
                if (shot?.first == null) text("Couldn't take the picture.", true)
                else JSONObject().put("content", JSONArray()
                    .put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(shot.first, Base64.NO_WRAP)))
                    .put(JSONObject().put("type", "text").put("text", "Screen: ${Reports.route ?: "unknown"}. Picture size ${shot.second}. Dialogs and the keyboard aren't in the picture.")))
            }
            "tap" -> { touch(listOf(a.optDouble("x").toFloat() to a.optDouble("y").toFloat(), a.optDouble("x").toFloat() to a.optDouble("y").toFloat())); text("Tapped.") }
            "swipe" -> {
                val x1 = a.optDouble("x1").toFloat(); val y1 = a.optDouble("y1").toFloat(); val x2 = a.optDouble("x2").toFloat(); val y2 = a.optDouble("y2").toFloat()
                touch((0..12).map { i -> (x1 + (x2 - x1) * i / 12f) to (y1 + (y2 - y1) * i / 12f) }); text("Swiped.")
            }
            "type" -> {
                val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(a.optString("text").toCharArray())
                if (events == null) text("Only plain English letters, numbers and symbols can be typed this way.", true)
                else { onMain { events.forEach { act!!.window.decorView.dispatchKeyEvent(it) } }; text("Typed.") }
            }
            "key" -> {
                when (a.optString("name").lowercase()) {
                    "back" -> onMain { (act as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed() }
                    "enter" -> onMain { listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { act!!.window.decorView.dispatchKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_ENTER)) } }
                    "delete" -> onMain { listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { act!!.window.decorView.dispatchKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_DEL)) } }
                    else -> return text("Use back, enter or delete.", true)
                }
                text("Pressed.")
            }
            "read_logs" -> text(buildString {
                append("Build ").append(com.nizam.app.BuildConfig.VERSION_NAME).append(", screen ").append(Reports.route ?: "unknown").append("\n\nSteps:\n").append(Reports.crumbsText())
                append("\n\nCrash log:\n").append(app?.let { CrashGuard.report(it).take(8000) } ?: "")
                append("\n\nTunnel:\n").append(tunnelLogText())
                append("\n\nLogs:\n").append(Reports.logs())
            })
            else -> text("Unknown tool $name", true)
        }
    }
}

class RepairService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("atlas_repair", "Repair mode", NotificationManager.IMPORTANCE_LOW))
            val launch = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
            val open = android.app.PendingIntent.getActivity(this, 0, launch, android.app.PendingIntent.FLAG_IMMUTABLE)
            val until = if (Repair.endsAt > 0) java.time.Instant.ofEpochMilli(Repair.endsAt).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0).toString() else ""
            val n = Notification.Builder(this, "atlas_repair").setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(if (Repair.state == "on") "Repair mode is on" else "Starting Repair mode…")
                .setContentText(if (Repair.state == "on") "Claude can see and use Atlas until $until. Tap the flag in Atlas to turn it off." else "Atlas is opening the secure tunnel")
                .setContentIntent(open).setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 34) startForeground(5711, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(5711, n)
        }
        if (Repair.state == "off" || Repair.state == "failed") {
            runCatching { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
