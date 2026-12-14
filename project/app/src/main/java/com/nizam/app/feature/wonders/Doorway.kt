package com.nizam.app.feature.wonders

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.nizam.app.feature.duet.DuetBrain
import com.nizam.app.feature.duet.DuetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * The doorway: "your phone becomes a server" and "Atlas on any screen", in one switch that is OFF by default.
 * While he has it on, the phone connects out to his own relay and answers requests for one long secret address.
 * Every page needs the password Atlas shows him when he turns it on. It turns itself off after a few hours.
 * It serves only what's in Atlas's site folder (his dashboards and pages, Atlas's prototypes) and Atlas's chat.
 */
object Doorway {
    private const val HOURS = 3
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val http by lazy { okhttp3.OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }
    private var socket: okhttp3.WebSocket? = null
    @Volatile var on = false; private set
    private var password = ""
    private var app: Context? = null
    private val sessions = mutableSetOf<String>()
    private var failures = 0
    private val offTimer = Runnable { app?.let { stop(it, "It turned itself off after $HOURS hours.") } }

    private fun prefs(c: Context) = c.getSharedPreferences("wonders_door", 0)
    private fun rnd(n: Int, chars: String): String { val r = SecureRandom(); return (1..n).map { chars[r.nextInt(chars.length)] }.joinToString("") }
    private fun key(c: Context): String = prefs(c).getString("key", "").orEmpty().ifBlank { rnd(48, "0123456789abcdef").also { prefs(c).edit().putString("key", it).apply() } }
    fun address(c: Context) = com.nizam.app.feature.safe.Repair.relay(c) + "/" + key(c) + "/door/"
    fun site(c: Context) = WonderStore.sub(c, "site")

    fun start(c: Context): String {
        if (on) return "The doorway is already open at `${address(c)}` (password: **$password**)."
        app = c.applicationContext
        password = rnd(8, "abcdefghjkmnpqrstuvwxyz23456789")
        sessions.clear(); failures = 0
        connect(c)
        on = true
        main.removeCallbacks(offTimer); main.postDelayed(offTimer, HOURS * 3_600_000L)
        WonderStore.log(c, "door", "Doorway opened by him")
        return "The doorway is open for $HOURS hours. On any computer, TV or phone, open:\n`${address(c)}`\n\nPassword: **$password**\n\n" +
            "It shows my chat (talk to me from that screen) and your pages. Nobody gets in without the password, and it closes by itself. Say \"close the doorway\" to shut it now."
    }

    fun stop(c: Context, why: String = ""): String {
        main.removeCallbacks(offTimer)
        val s = socket; socket = null; on = false; sessions.clear(); password = ""
        runCatching { s?.close(1000, "off") }
        WonderStore.log(c, "door", "Doorway closed")
        if (why.isNotBlank()) WonderStore.say("I closed the doorway. $why")
        return "The doorway is closed."
    }

    fun newAddress(c: Context): String { stop(c); prefs(c).edit().remove("key").apply(); return "Done: the old address no longer works. The next time you open the doorway it gets a new one." }

    private fun connect(c: Context) {
        val base = com.nizam.app.feature.safe.Repair.relay(c)
        val ws = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/${key(c)}/atlas"
        socket = http.newWebSocket(okhttp3.Request.Builder().url(ws).build(), object : okhttp3.WebSocketListener() {
            override fun onMessage(w: okhttp3.WebSocket, text: String) {
                scope.launch {
                    val m = runCatching { JSONObject(text) }.getOrNull() ?: return@launch
                    if (m.optString("type") == "pong" || m.optString("kind") != "door") return@launch
                    val ans = runCatching { handle(c, m) }.getOrElse { JSONObject().put("status", 500).put("type", "text/plain").put("body", "Error") }
                    runCatching { w.send(ans.put("id", m.optString("id")).toString()) }
                }
            }
            override fun onFailure(w: okhttp3.WebSocket, t: Throwable, r: okhttp3.Response?) { if (on && socket === w) main.postDelayed({ if (on) connect(c) }, 4000) }
            override fun onClosed(w: okhttp3.WebSocket, code: Int, reason: String) { if (on && socket === w && reason != "replaced") main.postDelayed({ if (on) connect(c) }, 4000) }
        })
    }

    // ─────────────────────────────── answering ───────────────────────────────

    private fun html(body: String, status: Int = 200) = JSONObject().put("status", status).put("type", "text/html; charset=utf-8").put("body", body)
    private fun json(o: Any) = JSONObject().put("status", 200).put("type", "application/json").put("body", o.toString())
    private fun redirect(to: String, cookie: String = "") = JSONObject().put("status", 302).put("location", to).put("body", "").also { if (cookie.isNotBlank()) it.put("cookie", cookie) }

    private fun form(body: String): Map<String, String> = body.split('&').mapNotNull { kv ->
        val i = kv.indexOf('='); if (i <= 0) null else java.net.URLDecoder.decode(kv.substring(0, i), "UTF-8") to java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8")
    }.toMap()

    private fun handle(c: Context, m: JSONObject): JSONObject {
        val path = m.optString("path").ifBlank { "/" }
        val method = m.optString("method")
        val token = Regex("atlas_door=([A-Za-z0-9]+)").find(m.optString("cookie"))?.groupValues?.get(1)
        val authed = token != null && token in sessions
        val base = "/" + key(c) + "/door/"
        if (path == "/" || path == "/login") {
            if (method == "POST") {
                if (failures >= 8) return html(page("Locked", "<p>Too many wrong passwords. Open the doorway again in Atlas to get a new one.</p>"), 429)
                val pw = form(m.optString("body"))["password"].orEmpty().trim()
                if (pw.isNotBlank() && pw == password) {
                    val t = rnd(32, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"); sessions += t
                    WonderStore.log(c, "door", "A screen signed in to the doorway")
                    WonderStore.say("A screen just signed in to the doorway. If that wasn't you, say \"close the doorway\".")
                    return redirect(base + "home", "atlas_door=$t; Path=$base; HttpOnly; Secure; SameSite=Strict; Max-Age=${HOURS * 3600}")
                }
                failures++
                return html(page("Atlas", login("That password isn't right.")), 401)
            }
            if (authed) return redirect(base + "home")
            return html(page("Atlas", login("")))
        }
        if (!authed) return redirect(base)
        return when {
            path == "/home" -> html(page("Atlas", home(c)))
            path == "/chat" -> html(chatPage())
            path == "/api/msgs" -> {
                val after = Regex("after=(\\d+)").find(m.optString("query"))?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val arr = JSONArray()
                DuetStore.inChannel(DuetStore.MAIN).filter { it.id > after && (it.kind == "text" || it.kind == "brief" || it.kind == "checkin" || it.kind == "card" || it.kind == "genui") }
                    .takeLast(40).forEach { arr.put(JSONObject().put("id", it.id).put("me", it.fromUser).put("text", it.text.take(4000)).put("kind", it.kind)) }
                json(JSONObject().put("msgs", arr))
            }
            path == "/api/send" && method == "POST" -> {
                val text = runCatching { JSONObject(m.optString("body")).optString("text") }.getOrDefault("").trim().take(2000)
                val container = com.nizam.app.feature.living.LivingLife.container(c)
                if (text.isNotBlank() && container != null) main.post { DuetBrain.send(container, DuetStore.MAIN, text) }
                json(JSONObject().put("ok", text.isNotBlank()))
            }
            path.startsWith("/site/") -> file(c, path.removePrefix("/site/"))
            else -> html(page("Not here", "<p>Nothing at this address.</p>"), 404)
        }
    }

    private fun file(c: Context, rel: String): JSONObject {
        val clean = java.net.URLDecoder.decode(rel, "UTF-8").replace("\\", "/")
        if (clean.contains("..")) return html("No", 400)
        val f = File(site(c), clean)
        if (!f.canonicalPath.startsWith(site(c).canonicalPath) || !f.isFile) return html(page("Not here", "<p>No such page.</p>"), 404)
        val type = when (f.extension.lowercase()) {
            "html", "htm" -> "text/html; charset=utf-8"; "css" -> "text/css"; "js" -> "application/javascript"; "json" -> "application/json"
            "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "svg" -> "image/svg+xml"; "csv" -> "text/csv"; "txt", "md" -> "text/plain; charset=utf-8"; else -> "application/octet-stream"
        }
        if (f.length() > 6_000_000) return html(page("Too big", "<p>That file is too big to send through the doorway.</p>"), 413)
        val text = type.startsWith("text/") || type.contains("javascript") || type.contains("json") || type.contains("svg")
        return JSONObject().put("status", 200).put("type", type).let {
            if (text) it.put("body", f.readText()) else it.put("body", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)).put("b64", true)
        }
    }

    /** A page he sends in the chat with "host this" goes into the site folder. */
    fun host(c: Context, name: String, from: File): String {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "page.html" }
        from.copyTo(File(site(c), "pages/$safe").apply { parentFile?.mkdirs() }, true)
        return "Hosted **$safe**. It's at /site/pages/$safe through the doorway" + (if (on) " (open now)." else ". Say \"open the doorway\" when you want to reach it from another screen.")
    }

    fun pages(c: Context): List<String> = site(c).walkTopDown().filter { it.isFile && (it.extension == "html" || it.extension == "htm") }
        .map { it.relativeTo(site(c)).path }.sorted().toList()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(title: String, inner: String) = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title><style>body{font-family:system-ui,sans-serif;background:#faf7f0;color:#2b2a27;margin:0;padding:32px;max-width:720px}
a{color:#b65d3b}h1{font-weight:600}input,button{font-size:17px;padding:10px 14px;border-radius:12px;border:1px solid #d8d2c4}button{background:#2b2a27;color:#fff;border:0}
li{margin:8px 0}</style></head><body>$inner</body></html>"""

    private fun login(err: String) = "<h1>Atlas</h1><p>This is a private doorway into one person's Atlas.</p>" +
        (if (err.isNotBlank()) "<p style='color:#b33'>${esc(err)}</p>" else "") +
        "<form method='post'><input type='password' name='password' placeholder='Password' autofocus> <button>Open</button></form>"

    private fun home(c: Context) = "<h1>Atlas</h1><p><a href='chat'>Talk to Atlas on this screen</a></p><h3>Pages</h3><ul>" +
        pages(c).joinToString("") { "<li><a href='site/${esc(it)}'>${esc(it.substringAfterLast('/').substringBeforeLast('.'))}</a></li>" }.ifBlank { "<li>No pages yet. Send Atlas an HTML file with \"host this\".</li>" } + "</ul>"

    private fun chatPage() = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Atlas</title>
<style>body{font-family:system-ui,sans-serif;background:#faf7f0;color:#2b2a27;margin:0;display:flex;flex-direction:column;height:100vh}
#log{flex:1;overflow:auto;padding:24px;max-width:860px;width:100%;box-sizing:border-box;margin:0 auto}
.m{margin:10px 0;padding:12px 16px;border-radius:18px;max-width:80%;white-space:pre-wrap;line-height:1.45}.me{background:#2b2a27;color:#fff;margin-left:auto}.at{background:#fff;border:1px solid #ece6d9}
form{display:flex;gap:8px;padding:14px;max-width:860px;width:100%;box-sizing:border-box;margin:0 auto}input{flex:1;font-size:18px;padding:14px;border-radius:24px;border:1px solid #d8d2c4}
button{font-size:17px;padding:0 20px;border-radius:24px;border:0;background:#b65d3b;color:#fff}h2{text-align:center;font-weight:500;margin:14px 0 0}</style></head>
<body><h2>Atlas</h2><div id="log"></div><form id="f"><input id="t" placeholder="Talk to Atlas" autocomplete="off"><button>Send</button></form>
<script>
let last=0;const log=document.getElementById('log');
function add(m){const d=document.createElement('div');d.className='m '+(m.me?'me':'at');d.textContent=m.text.replace(/\*\*/g,'');log.appendChild(d);log.scrollTop=log.scrollHeight;}
async function poll(){try{const r=await fetch('api/msgs?after='+last);const j=await r.json();j.msgs.forEach(m=>{add(m);last=Math.max(last,m.id);});}catch(e){} setTimeout(poll,1500);}
document.getElementById('f').onsubmit=async e=>{e.preventDefault();const t=document.getElementById('t');const v=t.value.trim();if(!v)return;t.value='';
await fetch('api/send',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text:v})});};
poll();
</script></body></html>"""

    fun share(c: Context): String {
        if (!on) return "The doorway is closed. Say \"open the doorway\" first."
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, address(c))
        runCatching { c.startActivity(android.content.Intent.createChooser(send, "Send the doorway address").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { return "I couldn't open the share sheet. The address is `${address(c)}`." }
        return "Pick where to send it. The password stays here: **$password**."
    }

    fun status(c: Context) = if (on) "The doorway is open at `${address(c)}` (password: **$password**). Say \"share the doorway\" to send the address to your laptop or TV." else "The doorway is closed. Say \"open the doorway\" to reach me and your pages from any screen."
}
