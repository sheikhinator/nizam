package com.nizam.app.feature.living

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Atlas's own hidden browser, built on Mozilla's GeckoView (the engine inside Firefox for Android).
 * Only Atlas uses it. It reads and acts on pages through a small built-in extension, sends downloads
 * to Atlas's downloader, checks every link against the shield, and can be shown live in chat.
 * Several tabs can be open at once, one per teammate when the team browses together.
 */
object Gecko {
    @Volatile private var runtime: GeckoRuntime? = null
    @Volatile private var agentExt: WebExtension? = null
    private val tabs = ConcurrentHashMap<String, Tab>()
    @Volatile private var bgPort: WebExtension.Port? = null

    class Tab(val name: String, val session: GeckoSession) {
        @Volatile var port: WebExtension.Port? = null
        @Volatile var url: String = ""
        @Volatile var loading = false
        val waiting = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    }

    data class Live(val tab: String, val url: String, val step: String)
    private val _live = MutableStateFlow<Live?>(null)
    val live: StateFlow<Live?> = _live
    fun show(tab: String, url: String, step: String) { _live.value = Live(tab, url, step) }
    fun hide() { _live.value = null }

    private val ids = AtomicLong(1)

    /** False on test machines and phones where GeckoView can't start. */
    fun supported(): Boolean = Build.FINGERPRINT != "robolectric" && Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }

    suspend fun <T> GeckoResult<T>.await(): T? = suspendCancellableCoroutine { cont ->
        accept({ v -> if (cont.isActive) cont.resume(v) }, { e -> if (cont.isActive) cont.resumeWithException(e ?: IllegalStateException("The browser didn't answer.")) })
    }

    private suspend fun rt(c: Context): GeckoRuntime? = withContext(Dispatchers.Main) {
        runtime?.let { return@withContext it }
        if (!supported()) return@withContext null
        val r = runCatching {
            GeckoRuntime.create(c.applicationContext, GeckoRuntimeSettings.Builder().javaScriptEnabled(true).consoleOutput(false).build())
        }.getOrNull() ?: return@withContext null
        runtime = r
        runCatching { addonPrompts(r) }
        val ext = runCatching { r.webExtensionController.ensureBuiltIn("resource://android/assets/atlasagent/", "atlas-agent@nizam.app").await() }.getOrNull()
        agentExt = ext
        ext?.setMessageDelegate(object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) { bgPort = port; pushRoute() }
        }, "atlas")
        r
    }

    /** Tells the browser which way to send pages: straight, or through Tor (sign-ins stay direct when asked). */
    fun pushRoute() {
        val p = bgPort ?: return
        val route = JSONObject().put("mode", if (NetRoute.torOn) "tor" else "direct").put("host", "127.0.0.1").put("port", NetRoute.TOR_PORT)
            .put("directHosts", org.json.JSONArray(NetRoute.directHosts()))
        runCatching { p.postMessage(JSONObject().put("route", route)) }
    }

    /** A tab by name, opened if new. "atlas" is Atlas's own; teammates get their own. */
    suspend fun tab(c: Context, name: String = "atlas"): Tab? {
        tabs[name]?.let { return it }
        val r = rt(c) ?: return null
        return withContext(Dispatchers.Main) {
            val s = GeckoSession()
            val t = Tab(name, s)
            s.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                    val body = response.body ?: return
                    val name0 = response.headers["Content-Disposition"]?.let { Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)").find(it)?.groupValues?.get(1) }
                    Downloads.saveStream(c, response.uri, name0, body, response.headers["Content-Length"]?.toLongOrNull() ?: -1L)
                }
            }
            s.progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onPageStart(session: GeckoSession, url: String) { t.loading = true; t.url = url }
                override fun onPageStop(session: GeckoSession, success: Boolean) { t.loading = false }
            }
            s.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? =
                    if (Shield.badUrl(c, request.uri)) GeckoResult.fromValue(AllowOrDeny.DENY) else null
            }
            agentExt?.let { ext ->
                s.webExtensionController.setMessageDelegate(ext, object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) {
                        t.port = port
                        port.setDelegate(object : WebExtension.PortDelegate {
                            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                val j = message as? JSONObject ?: return
                                val id = j.optLong("reqId", -1)
                                if (id > 0) t.waiting.remove(id)?.complete(j)
                            }
                            override fun onDisconnect(port: WebExtension.Port) { if (t.port === port) t.port = null }
                        })
                    }
                }, "atlas")
            }
            s.open(r)
            s.setActive(true)
            tabs[name] = t
            t
        }
    }

    fun session(name: String = "atlas"): GeckoSession? = tabs[name]?.session

    suspend fun open(c: Context, url: String, tab: String = "atlas"): Boolean {
        val t = tab(c, tab) ?: return false
        if (Shield.badUrl(c, url)) return false
        t.port = null
        withContext(Dispatchers.Main) { t.session.loadUri(url) }
        t.url = url
        waitReady(t)
        return true
    }

    suspend fun back(c: Context, tab: String = "atlas") { val t = tab(c, tab) ?: return; t.port = null; withContext(Dispatchers.Main) { t.session.goBack() }; waitReady(t) }

    private suspend fun waitReady(t: Tab) {
        delay(600)
        withTimeoutOrNull(25_000) { while (t.loading || t.port == null) delay(250) }
        delay(400)
    }

    /** Sends one step to the page and waits for the answer. */
    suspend fun ask(c: Context, cmd: JSONObject, tab: String = "atlas"): JSONObject {
        val t = tab(c, tab) ?: return JSONObject().put("ok", false).put("error", "The browser isn't available on this phone.")
        val p = t.port ?: run { waitReady(t); t.port } ?: return JSONObject().put("ok", false).put("error", "The page didn't load.")
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<JSONObject>()
        t.waiting[id] = d
        withContext(Dispatchers.Main) { runCatching { p.postMessage(cmd.put("reqId", id)) } }
        return withTimeoutOrNull(15_000) { d.await() } ?: JSONObject().put("ok", false).put("error", "The page didn't answer.").also { t.waiting.remove(id) }
    }

    suspend fun snapshot(c: Context, tab: String = "atlas"): JSONObject = ask(c, JSONObject().put("do", "snapshot"), tab)

    /** Reads a page as plain text (for research and watchers), in a tab of its own. */
    suspend fun read(c: Context, url: String, tab: String = "reader"): String? {
        if (!open(c, url, tab)) return null
        return snapshot(c, tab).optString("text").takeIf { it.isNotBlank() }
    }

    fun close(name: String) { tabs.remove(name)?.let { t -> runCatching { t.session.close() } } }

    // ---------- Firefox add-ons, only after the user says yes to each one ----------
    suspend fun installAddon(c: Context, url: String): String {
        val r = rt(c) ?: return "The browser isn't available on this phone."
        return withContext(Dispatchers.Main) {
            runCatching {
                val ext = r.webExtensionController.install(url).await()
                "Added ${ext?.metaData?.name ?: "the add-on"} to Atlas's browser."
            }.getOrElse { "Firefox couldn't add that add-on: ${it.message ?: "it was refused"}" }
        }
    }

    suspend fun addons(c: Context): List<String> {
        val r = rt(c) ?: return emptyList()
        return withContext(Dispatchers.Main) {
            runCatching { r.webExtensionController.list().await().orEmpty().filter { it.id != "atlas-agent@nizam.app" }.map { it.metaData.name ?: it.id } }.getOrDefault(emptyList())
        }
    }

    /**
     * The user already said yes in Atlas before an install starts, so Firefox's own install question is answered
     * yes here. Done by reflection, because that question's shape differs between GeckoView versions.
     */
    private fun addonPrompts(r: GeckoRuntime) {
        val ctl = r.webExtensionController
        val setter = ctl.javaClass.methods.firstOrNull { it.name == "setPromptDelegate" && it.parameterTypes.size == 1 } ?: return
        val iface = setter.parameterTypes[0]
        val proxy = java.lang.reflect.Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, m, _ ->
            when {
                m.name == "onInstallPrompt" -> GeckoResult.fromValue(AllowOrDeny.ALLOW)
                m.name.startsWith("onInstallPrompt") || m.name.startsWith("onUpdatePrompt") || m.name.startsWith("onOptionalPrompt") -> {
                    val rt = m.genericReturnType.toString()
                    if (rt.contains("AllowOrDeny")) GeckoResult.fromValue(AllowOrDeny.ALLOW) else {
                        val cls = runCatching { Class.forName("org.mozilla.geckoview.WebExtension\$PermissionPromptResponse") }.getOrNull()
                        val ctor = cls?.constructors?.firstOrNull()
                        val v = ctor?.let { k -> runCatching { k.newInstance(*k.parameterTypes.map { t -> if (t == java.lang.Boolean::class.java || t == Boolean::class.javaPrimitiveType) true else null }.toTypedArray()) }.getOrNull() }
                        GeckoResult.fromValue(v)
                    }
                }
                m.returnType == Boolean::class.javaPrimitiveType -> false
                m.name == "hashCode" -> 0
                m.name == "toString" -> "AtlasAddonPrompt"
                m.name == "equals" -> false
                else -> null
            }
        }
        runCatching { setter.invoke(ctl, proxy) }
    }
}
