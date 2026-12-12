package com.nizam.app.feature.repos

import com.nizam.app.feature.lens.Hands
import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The sealed web space each module runs in.
 *
 * Its own origin (https://<id>.atlas.local), served from its own folder on the phone. It can't read
 * the phone's files, other modules or Atlas. It reaches the internet only at the sites you allowed.
 * It talks to Atlas only through `window.atlas`, and every call is checked against what you allowed.
 */
object ModuleWeb {
    fun origin(id: String) = "https://$id.atlas.local"
    fun host(id: String) = "$id.atlas.local"

    /** Put into every page of a module: the bridge to Atlas, then your changes. */
    val BRIDGE = """
(function(){
 if (window.atlas) return;
 var tools = {}, waits = {}, n = 0;
 function call(m, a){ try { return AtlasBridge[m].apply(AtlasBridge, a || []); } catch(e) { return null; } }
 window.atlas = {
  tool: function(name, about, args, fn){ if (typeof args === 'function') { fn = args; args = []; } tools[name] = fn;
        call('register', [JSON.stringify({name: name, about: about || '', args: args || []})]); },
  get: function(k){ var v = call('get', [String(k)]); try { return v == null ? null : JSON.parse(v); } catch(e) { return v; } },
  set: function(k, v){ call('set', [String(k), JSON.stringify(v === undefined ? null : v)]); },
  remove: function(k){ call('remove', [String(k)]); },
  keys: function(){ try { return JSON.parse(call('keys') || '[]'); } catch(e) { return []; } },
  notify: function(t){ call('notify', [String(t)]); },
  say: function(t){ call('say', [String(t)]); },
  ask: function(q){ return new Promise(function(res){ var id = 'a' + (++n); waits[id] = res; call('ask', [id, String(q)]); }); },
  _done: function(id, v){ var f = waits[id]; delete waits[id]; if (f) f(v); },
  _call: function(id, name, argsJson){
    var f = tools[name], args = {};
    try { args = JSON.parse(argsJson || '{}'); } catch(e) {}
    if (!f) { call('result', [id, JSON.stringify({ok: false, error: 'This module has no tool called ' + name})]); return; }
    Promise.resolve().then(function(){ return f(args); }).then(
      function(v){ call('result', [id, JSON.stringify({ok: true, value: v === undefined ? null : v})]); },
      function(e){ call('result', [id, JSON.stringify({ok: false, error: String(e && e.message || e)})]); });
  }
 };
 // two tools every module has: what it shows now, and finding words in it
 atlas.tool('read_screen', 'Reads what the module shows right now', [], function(){ return (document.body && document.body.innerText || '').slice(0, 5000); });
 atlas.tool('find_text', 'Finds words on the module\'s screen', ['words'], function(a){
   var t = (document.body && document.body.innerText || ''), w = String(a.words || '').toLowerCase(), out = [];
   t.split('\n').forEach(function(l){ if (w && l.toLowerCase().indexOf(w) >= 0) out.push(l.trim()); });
   return out.slice(0, 20); });
 // its own saved data is mirrored into its data folder, so a copy can be kept if you delete it
 function mirror(){ try { var o = {}; for (var i = 0; i < localStorage.length; i++) { var k = localStorage.key(i); o[k] = localStorage.getItem(k); } call('mirror', [JSON.stringify(o)]); } catch(e) {} }
 document.addEventListener('visibilitychange', mirror); window.addEventListener('pagehide', mirror); setInterval(mirror, 30000);
})();
""".trimIndent()

    private val MIME = mapOf(
        "html" to "text/html", "htm" to "text/html", "js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css",
        "json" to "application/json", "wasm" to "application/wasm", "svg" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "ico" to "image/x-icon", "woff" to "font/woff", "woff2" to "font/woff2",
        "ttf" to "font/ttf", "otf" to "font/otf", "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "wav" to "audio/wav", "mp4" to "video/mp4",
        "webm" to "video/webm", "txt" to "text/plain", "md" to "text/markdown", "xml" to "application/xml", "webmanifest" to "application/manifest+json",
        "map" to "application/json", "data" to "application/octet-stream"
    )
    fun mime(name: String) = MIME[name.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    private fun blocked(why: String) = WebResourceResponse("text/plain", "utf-8", 403, "Not allowed", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(why.toByteArray()))

    /** A host is reachable only if you allowed the internet for this module, and only the sites it asked for (or any site, if that's what you allowed). */
    fun mayReach(m: RepoModule, host: String): Boolean {
        val p = m.perms.firstOrNull { it.id == "internet" && it.allowed } ?: return false
        if (p.hosts.isEmpty() || "*" in p.hosts) return true
        return p.hosts.any { h -> val x = h.lowercase().removePrefix("*."); host == x || host.endsWith(".$x") }
    }

    /** Serves a module's own files, with the bridge and your changes put into each page. */
    fun serve(c: Context, m: RepoModule, req: WebResourceRequest): WebResourceResponse? {
        val u = req.url
        val host = u.host.orEmpty().lowercase()
        if (host == host(m.id)) {
            val path = (u.path ?: "/").trimStart('/')
            if (path == "__atlas/changes.css") return WebResourceResponse("text/css", "utf-8", ByteArrayInputStream(m.changes.joinToString("\n") { it.css }.toByteArray()))
            if (path == "__atlas/changes.js") return WebResourceResponse("text/javascript", "utf-8",
                ByteArrayInputStream(m.changes.joinToString("\n") { "try{\n${it.js}\n}catch(e){}" }.toByteArray()))
            val site = RepoStore.site(c, m.id)
            var f = File(site, path.ifBlank { m.entry })
            if (f.isDirectory) f = File(f, "index.html")
            // single-page apps: an address that isn't a file falls back to the app's start page
            if (!f.exists() && !path.substringAfterLast('/').contains('.')) f = File(site, m.entry)
            if (!f.canonicalPath.startsWith(site.canonicalPath) || !f.exists()) return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            val type = mime(f.name)
            if (type == "text/html") {
                val head = "<script>${BRIDGE}</script><link rel=\"stylesheet\" href=\"/__atlas/changes.css\"><script src=\"/__atlas/changes.js\" defer></script>"
                var html = f.readText()
                html = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)?.let { html.replaceRange(it.range.last + 1, it.range.last + 1, head) } ?: (head + html)
                return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
            }
            return WebResourceResponse(type, if (type.startsWith("text/") || type.endsWith("javascript") || type.endsWith("json")) "utf-8" else null,
                200, "OK", mapOf("Access-Control-Allow-Origin" to origin(m.id), "Cache-Control" to "no-cache"), f.inputStream())
        }
        if (u.scheme == "data" || u.scheme == "blob") return null
        if (mayReach(m, host)) return null
        Hands.blocked(m, host)
        return blocked("${m.name} isn't allowed to reach $host")
    }

    /** The bridge object a module's page talks to. Every call is checked here, below the page. */
    class Bridge(private val c: Context, private val id: String) {
        private val main = Handler(Looper.getMainLooper())
        private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var web: WebView? = null
        private fun mod() = RepoStore.get(c, id)
        private fun store() = File(RepoStore.data(c, id), "store.json")
        @Synchronized private fun read(): JSONObject = runCatching { JSONObject(store().readText()) }.getOrDefault(JSONObject())
        @Synchronized private fun write(o: JSONObject) { store().writeText(o.toString()) }

        @JavascriptInterface fun register(json: String) { runCatching { JSONObject(json) }.getOrNull()?.let { ModuleRuntime.registered(c, id, it) } }
        @JavascriptInterface fun get(k: String): String? = read().opt(k)?.toString()
        @JavascriptInterface fun set(k: String, v: String) { val o = read(); o.put(k, v); write(o) }
        @JavascriptInterface fun remove(k: String) { val o = read(); o.remove(k); write(o) }
        @JavascriptInterface fun keys(): String = org.json.JSONArray(read().keys().asSequence().toList()).toString()
        @JavascriptInterface fun mirror(json: String) { if (json.length < 4_000_000) File(RepoStore.data(c, id), "localStorage.json").writeText(json) }
        @JavascriptInterface fun result(callId: String, json: String) { ModuleRuntime.answer(callId, json) }

        @JavascriptInterface fun notify(text: String) {
            val m = mod() ?: return
            if (!m.allowed("notify")) { Hands.refused(m, "send you a notification"); return }
            com.nizam.app.feature.notify.Notifications.post(c, com.nizam.app.feature.notify.Notifications.CHANNEL_NUDGE, (id.hashCode() and 0xFFFF) + 70000, m.name, text.take(300), "repos/open/${m.id}")
            Hands.note(m, "Sent you a notification")
        }
        @JavascriptInterface fun say(text: String) {
            val m = mod() ?: return
            if (!m.allowed("chat")) { Hands.refused(m, "write in your chat"); return }
            com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "${m.name}: ${text.take(1200)}")
            Hands.note(m, "Wrote in your chat")
        }
        @JavascriptInterface fun ask(callId: String, q: String) {
            val m = mod()
            fun back(v: String) = main.post { web?.evaluateJavascript("atlas._done(${JSONObject.quote(callId)}, ${JSONObject.quote(v)})", null) }
            if (m == null || !m.allowed("ai")) { m?.let { Hands.refused(it, "use your AI") }; back("(Atlas's AI isn't allowed for this module. You can allow it on its page.)"); return }
            io.launch {
                val a = runCatching { com.nizam.app.net.Ai.generate((c.applicationContext as com.nizam.app.NizamApplication).container.settingsRepository, q.take(6000),
                    system = "You answer for the ${m.name} module inside Atlas. Keep to what it asks. [[group]]", maxOutputTokens = 900) }.getOrElse { "(No answer: ${it.message?.take(80)})" }
                Hands.note(m, "Asked Atlas's AI")
                back(a)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun noFileUrlAccess(s: android.webkit.WebSettings) { s.allowFileAccessFromFileURLs = false; s.allowUniversalAccessFromFileURLs = false }

    fun make(c: Context, m: RepoModule, bridge: Bridge, shownAs: RepoModule? = null, onBlockedNav: (String) -> Unit = {}): WebView {
        val w = WebView(c)
        bridge.web = w
        w.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            allowFileAccess = false; allowContentAccess = false
            noFileUrlAccess(this)
            setGeolocationEnabled(false); setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true; loadWithOverviewMode = true
        }
        w.addJavascriptInterface(bridge, "AtlasBridge")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                (shownAs ?: RepoStore.get(c, m.id))?.let { serve(c, it, request) } ?: blocked("gone")
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val h = request.url.host.orEmpty()
                if (h == host(m.id)) return false
                onBlockedNav(request.url.toString()); return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                val mod = RepoStore.get(c, m.id)
                val want = request.resources.filter { r ->
                    (r == android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE && mod?.allowed("camera") == true &&
                        androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) ||
                    (r == android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE && mod?.allowed("microphone") == true &&
                        androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                }
                if (want.isEmpty()) { mod?.let { Hands.refused(it, "use the camera or microphone") }; request.deny() } else request.grant(want.toTypedArray())
            }
        }
        return w
    }

    fun forget(id: String) { runCatching { WebStorage.getInstance().deleteOrigin(origin(id)) } }
}

/**
 * Atlas's hands on a module: a quiet web space per module, kept for a few minutes after use, where
 * Atlas calls the tools the module offers. Each call waits for the module's answer, then reports it.
 */
object ModuleRuntime {
    private val main = Handler(Looper.getMainLooper())
    private val webs = ConcurrentHashMap<String, WebView>()
    private val ready = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val waits = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val lastUse = ConcurrentHashMap<String, Long>()

    fun registered(c: Context, id: String, tool: JSONObject) {
        ready[id]?.complete(Unit)
        val name = tool.optString("name").trim()
        if (name.isBlank() || name == "read_screen" || name == "find_text") return
        RepoStore.edit(c, id) { m ->
            if (m.tools.any { it.name == name }) m
            else m.copy(tools = m.tools + RepoStore.toolsFrom(org.json.JSONArray().put(tool)))
        }
    }

    fun answer(callId: String, json: String) { waits.remove(callId)?.complete(json) }

    private suspend fun webFor(c: Context, m: RepoModule): WebView = withContext(Dispatchers.Main) {
        webs[m.id]?.let { return@withContext it }
        val gate = CompletableDeferred<Unit>(); ready[m.id] = gate
        val w = ModuleWeb.make(c.applicationContext, m, ModuleWeb.Bridge(c.applicationContext, m.id))
        w.loadUrl(ModuleWeb.origin(m.id) + "/" + m.entry)
        webs[m.id] = w
        w
    }

    /** Runs one of a module's tools and hands back what it said. */
    suspend fun call(c: Context, m: RepoModule, tool: String, args: JSONObject): Pair<Boolean, String> {
        if (!m.on) return false to "${m.name} is turned off. You can turn it on from its page."
        val w = webFor(c, m)
        lastUse[m.id] = System.currentTimeMillis()
        withTimeoutOrNull(15_000) { ready[m.id]?.await() }
        val id = "t" + System.nanoTime()
        val done = CompletableDeferred<String>(); waits[id] = done
        withContext(Dispatchers.Main) { w.evaluateJavascript("window.atlas && atlas._call(${JSONObject.quote(id)}, ${JSONObject.quote(tool)}, ${JSONObject.quote(args.toString())})", null) }
        val out = withTimeoutOrNull(30_000) { done.await() } ?: run { waits.remove(id); return false to "${m.name} didn't answer in time." }
        RepoStore.edit(c, m.id) { it.copy(usedAt = System.currentTimeMillis()) }
        main.postDelayed({ sweep() }, 5 * 60_000L)
        val o = runCatching { JSONObject(out) }.getOrNull() ?: return true to out.take(3000)
        return if (o.optBoolean("ok")) true to (o.opt("value")?.toString() ?: "Done.").take(3000) else false to o.optString("error", "It didn't work.")
    }

    private fun sweep() {
        val now = System.currentTimeMillis()
        webs.keys.filter { now - (lastUse[it] ?: 0L) > 4 * 60_000L }.forEach { drop(it) }
    }

    fun drop(id: String) { main.post { webs.remove(id)?.destroy(); ready.remove(id) } }
}
