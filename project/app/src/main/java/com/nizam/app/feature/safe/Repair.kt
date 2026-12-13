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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Repair mode. Off by default; the user turns it on. Atlas then runs a small MCP server on the phone,
 * reachable through Atlas's relay at a fixed secret address, so Claude can see Atlas's own screen,
 * tap, type, scroll, go back and read Atlas's logs. Only Atlas's window: never other apps, files,
 * messages or keys. Shows a notification while on, and turns itself off after 30 minutes.
 */
object Repair {
    const val MINUTES = 30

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
    /** Whether a request sent to the public address comes back through the relay. */
    var check by mutableStateOf("")
        private set

    /** The relay Atlas connects out to. Set once; the connector address then never changes. */
    const val RELAY_DEFAULT = "https://atlas-relay.sheikhrabeetzulfiqar.workers.dev"
    fun relay(c: Context): String = prefs(c).getString("relay", "").orEmpty().ifBlank { RELAY_DEFAULT }.trim().trimEnd('/')
    fun setRelay(c: Context, url: String) { prefs(c).edit().putString("relay", url.trim().trimEnd('/').let { if (it.isNotBlank() && !it.startsWith("http")) "https://$it" else it }).apply() }
    private fun prefs(c: Context) = c.getSharedPreferences("atlas_repair", 0)
    private fun keyFor(c: Context): String = prefs(c).getString("key", "").orEmpty().ifBlank {
        ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { prefs(c).edit().putString("key", it).apply() }
    }
    /** Makes a new secret address; the old connector stops working. */
    fun newAddress(c: Context) { stop(c); prefs(c).edit().remove("key").apply() }
    fun addressFor(c: Context): String = relay(c).takeIf { it.isNotBlank() }?.let { "$it/${keyFor(c)}/mcp" }.orEmpty()

    private var key = ""
    private var socket: okhttp3.WebSocket? = null
    private val http by lazy { okhttp3.OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }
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
        val base = relay(c)
        if (base.isBlank()) { state = "failed"; detail = "Add the relay address first."; return }
        state = "starting"; detail = "Connecting to the relay…"; check = ""; last = ""
        key = keyFor(c); address = "$base/$key/mcp"
        runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, RepairService::class.java)) }
        endsAt = System.currentTimeMillis() + MINUTES * 60_000L
        main.removeCallbacks(offTimer); main.postDelayed(offTimer, MINUTES * 60_000L)
        connect(c, base)
    }

    private fun connect(c: Context, base: String) {
        val ws = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/$key/atlas"
        socket = http.newWebSocket(okhttp3.Request.Builder().url(ws).build(), object : okhttp3.WebSocketListener() {
            override fun onOpen(w: okhttp3.WebSocket, r: okhttp3.Response) {
                val first = state != "on"
                state = "on"; detail = ""
                if (first) {
                    Reports.crumb("Repair mode on")
                    runCatching { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, RepairService::class.java)) }
                    scope.launch { selfCheck() }
                }
            }
            override fun onMessage(w: okhttp3.WebSocket, text: String) {
                scope.launch {
                    val m = runCatching { JSONObject(text) }.getOrNull() ?: return@launch
                    if (m.optString("type") == "pong") return@launch
                    val (code, type, body) = respond(m.optString("method", "POST"), m.optString("body"))
                    runCatching { w.send(JSONObject().put("id", m.optString("id")).put("status", code).put("type", type).put("body", body).toString()) }
                }
            }
            override fun onFailure(w: okhttp3.WebSocket, t: Throwable, r: okhttp3.Response?) { lost(c, base, t.message ?: "connection failed") }
            override fun onClosed(w: okhttp3.WebSocket, code: Int, reason: String) { if (reason != "replaced") lost(c, base, "closed") }
        })
    }

    private fun lost(c: Context, base: String, why: String) {
        if (state == "off" || key.isBlank()) return
        if (state == "starting") { shutdown(); state = "failed"; detail = "Couldn't reach the relay ($why). Check your internet and try again."
            runCatching { c.stopService(Intent(c, RepairService::class.java)) }; return }
        check = "Lost the relay ($why), reconnecting…"
        main.postDelayed({ if (state == "on") connect(c, base) }, 3000)
    }

    private fun selfCheck() {
        check = "Checking the relay…"
        val body = "{\"jsonrpc\":\"2.0\",\"id\":\"self\",\"method\":\"ping\"}".toRequestBody("application/json".toMediaType())
        val r = runCatching { http.newCall(okhttp3.Request.Builder().url(address).post(body).build()).execute().use { it.code to it.body?.string().orEmpty() } }
        check = if (r.getOrNull()?.first == 200 && r.getOrNull()?.second?.contains("result") == true) "Relay works: Claude can reach Atlas at this address."
            else "The relay didn't pass a test request (${r.exceptionOrNull()?.message ?: r.getOrNull()?.first}). Turn Repair mode off and on."
        last = ""
        Reports.crumb("repair relay check: $check")
    }

    fun stop(c: Context) {
        shutdown()
        state = "off"; detail = ""; address = ""; endsAt = 0L; check = ""
        Reports.crumb("Repair mode off")
        runCatching { c.stopService(Intent(c, RepairService::class.java)) }
    }

    private fun shutdown() {
        main.removeCallbacks(offTimer)
        val s = socket; socket = null; key = ""
        runCatching { s?.close(1000, "off") }
    }

    /** Answers one request from Claude. Returns (status, content type, body). */
    private fun respond(method: String, body: String): Triple<Int, String, String> {
        last = method + " " + (runCatching { JSONObject(body).optString("method") }.getOrNull() ?: "?")
        Reports.crumb("repair request: $last")
        if (method != "POST") return Triple(405, "text/plain", "Use POST")
        val req = runCatching { JSONObject(body) }.getOrNull() ?: return Triple(400, "application/json", rpcError(null, -32700, "Parse error").toString())
        val id = req.opt("id")
        if (id == null || req.isNull("id")) return Triple(202, "application/json", "")
        val res = runCatching { rpc(req.optString("method"), req.optJSONObject("params") ?: JSONObject()) }
            .fold({ JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", it) }, { rpcError(id, -32603, it.message ?: "Error") })
        last = "$last → answered"
        return Triple(200, "application/json", res.toString())
    }

    private fun rpcError(id: Any?, code: Int, msg: String) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", msg))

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
                .setContentText(if (Repair.state == "on") "Claude can see and use Atlas until $until. Tap the flag in Atlas to turn it off." else "Atlas is connecting to its relay")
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
