package com.nizam.app.feature.connect

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.nizam.app.feature.mcp.Mcp
import com.nizam.app.feature.mcp.McpServer
import com.nizam.app.feature.next.JsonStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * One-tap sign-in for remote MCP servers, the standard way (MCP authorization, OAuth 2.1):
 *  1. ask the server; a 401 says where its sign-in lives (protected-resource metadata)
 *  2. read the sign-in server's metadata, and register Atlas as a public app there (no secret)
 *  3. open the browser with PKCE; the user signs in on the service's own page
 *  4. the browser comes back to com.nizam.app://oauth/callback; Atlas swaps the code for tokens
 * Tokens live only on this phone, encrypted with its hardware key, and are refreshed when they run out.
 * When a refresh fails the connection shows Reconnect. No keys or secrets ship in the app.
 */
object McpAuth {
    const val REDIRECT = "com.nizam.app://oauth/callback"
    private val JSON = "application/json".toMediaType()
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true).build() }
    private val rnd = SecureRandom()

    @Volatile private var app: Context? = null
    private val cache = ConcurrentHashMap<String, JSONObject>()     // server url -> its sign-in
    private val _version = MutableStateFlow(0)
    /** Goes up whenever a sign-in starts, finishes, refreshes or lapses, so pages can redraw. */
    val version: StateFlow<Int> = _version

    private fun store(c: Context) = JsonStore(c, "mcp_auth", sealed = true)
    private fun pending(c: Context) = JsonStore(c, "mcp_auth_pending", sealed = true)

    fun init(c: Context) {
        if (app != null) return
        app = c.applicationContext
        runCatching { store(c).all().forEach { o -> cache[o.optString("url")] = o } }
    }

    private fun persist() {
        val c = app ?: return
        runCatching { store(c).save(cache.values.toList()) }
        _version.value++
    }

    /** True once this server has a sign-in saved here. */
    fun has(url: String) = cache[url] != null
    /** True when the sign-in ran out and couldn't be renewed: the page shows Reconnect. */
    fun lapsed(url: String) = cache[url]?.optBoolean("lapsed") == true

    /** The access token to send, renewed first if it has run out. Blank when there's no usable sign-in. */
    suspend fun token(url: String): String {
        val o = cache[url] ?: return ""
        if (o.optBoolean("lapsed")) return ""
        val exp = o.optLong("exp", 0L)
        if (exp > 0 && exp < System.currentTimeMillis() + 60_000L) return if (refresh(url)) cache[url]?.optString("access").orEmpty() else ""
        return o.optString("access")
    }

    /** Swaps the refresh token for a new access token. False (and marked lapsed) when that fails. */
    suspend fun refresh(url: String): Boolean = withContext(Dispatchers.IO) {
        val o = cache[url] ?: return@withContext false
        val rt = o.optString("refresh")
        if (rt.isBlank()) { markLapsed(url); return@withContext false }
        val form = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", rt).add("client_id", o.optString("clientId"))
            .apply { o.optString("resource").takeIf { it.isNotBlank() }?.let { add("resource", it) } }.build()
        val got = runCatching {
            http.newCall(Request.Builder().url(o.optString("tokenUrl")).post(form).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) null else JSONObject(r.body?.string().orEmpty())
            }
        }.getOrNull()
        if (got == null || got.optString("access_token").isBlank()) { markLapsed(url); return@withContext false }
        cache[url] = o.put("access", got.optString("access_token"))
            .put("refresh", got.optString("refresh_token").ifBlank { rt })
            .put("exp", expiry(got)).put("lapsed", false)
        persist(); true
    }

    fun markLapsed(url: String) { cache[url]?.let { cache[url] = it.put("lapsed", true); persist() } }

    fun forget(url: String) { if (cache.remove(url) != null) persist() }

    private fun expiry(t: JSONObject): Long = t.optLong("expires_in", 0L).let { if (it > 0) System.currentTimeMillis() + it * 1000L else 0L }

    // ───────────── starting a sign-in ─────────────

    sealed class Start {
        /** The server answers without a sign-in; it's saved and ready. */
        data class Ready(val name: String) : Start()
        /** The browser is open on the service's own sign-in page. */
        object Browser : Start()
        data class Failed(val why: String) : Start()
    }

    /** Connects a remote MCP server: straight away if it's open, or through the service's own sign-in page. */
    suspend fun begin(c: Context, name: String, url: String): Start = withContext(Dispatchers.IO) {
        init(c)
        val probe = probe(url)
        if (probe.first) {
            saveServer(c, name, url)
            val hello = runCatching { Mcp.connect(McpServer(name, url, "", true)) }.getOrNull()
            return@withContext Start.Ready(hello ?: name)
        }
        try {
            val resourceMeta = probe.second?.let { getJson(it) } ?: wellKnownResource(url)
            val issuer = resourceMeta?.optJSONArray("authorization_servers")?.optString(0)?.takeIf { it.isNotBlank() } ?: origin(url)
            val meta = authServerMeta(issuer)
            val authorize = meta?.optString("authorization_endpoint").orEmpty().ifBlank { "${origin(issuer)}/authorize" }
            val tokenUrl = meta?.optString("token_endpoint").orEmpty().ifBlank { "${origin(issuer)}/token" }
            val register = meta?.optString("registration_endpoint").orEmpty().ifBlank { if (meta == null) "${origin(issuer)}/register" else "" }
            if (register.isBlank()) return@withContext Start.Failed("$name doesn't let new apps sign in by themselves yet, so it needs a key pasted instead.")
            val clientId = registerClient(register) ?: return@withContext Start.Failed("$name didn't accept Atlas as a new app.")
            val verifier = b64(ByteArray(48).also { rnd.nextBytes(it) })
            val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            val state = b64(ByteArray(24).also { rnd.nextBytes(it) })
            val scopes = resourceMeta?.optJSONArray("scopes_supported")?.let { a -> (0 until a.length()).joinToString(" ") { a.optString(it) } }.orEmpty()
            val resource = resourceMeta?.optString("resource").orEmpty().ifBlank { url }
            val link = Uri.parse(authorize).buildUpon()
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", REDIRECT)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("resource", resource)
                .apply { if (scopes.isNotBlank()) appendQueryParameter("scope", scopes) }
                .build()
            // what the callback needs, kept encrypted in case Android closes Atlas while the browser is open
            val p = pending(c)
            p.save(p.all().filter { System.currentTimeMillis() - it.optLong("at") < 30 * 60_000L } + JSONObject()
                .put("state", state).put("verifier", verifier).put("url", url).put("name", name).put("tokenUrl", tokenUrl)
                .put("clientId", clientId).put("resource", resource).put("at", System.currentTimeMillis()))
            withContext(Dispatchers.Main) {
                c.startActivity(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Start.Browser
        } catch (e: Exception) {
            Start.Failed("Couldn't start the sign-in for $name: " + com.nizam.app.ui.components.Feedback.friendly(e).take(140))
        }
    }

    /** Whether the browser's return address is ours. */
    fun isCallback(uri: Uri?) = uri != null && uri.scheme == "com.nizam.app" && uri.host == "oauth"

    /** Finishes a sign-in when the browser comes back. Returns the service's name, or why it failed. */
    suspend fun finish(c: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        init(c)
        val state = uri.getQueryParameter("state").orEmpty()
        val p = pending(c)
        val all = p.all()
        val mine = all.firstOrNull { it.optString("state") == state && state.isNotBlank() }
            ?: return@withContext Result.failure(IllegalStateException("That sign-in link didn't come from Atlas, so I ignored it."))
        p.save(all.filter { it !== mine })
        val name = mine.optString("name")
        uri.getQueryParameter("error")?.let { return@withContext Result.failure(IllegalStateException("$name sign-in was cancelled.")) }
        val code = uri.getQueryParameter("code") ?: return@withContext Result.failure(IllegalStateException("$name didn't send a sign-in code back."))
        val form = FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", REDIRECT)
            .add("client_id", mine.optString("clientId")).add("code_verifier", mine.optString("verifier")).add("resource", mine.optString("resource")).build()
        val t = runCatching {
            http.newCall(Request.Builder().url(mine.optString("tokenUrl")).post(form).header("Accept", "application/json").build()).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
                JSONObject(body)
            }
        }.getOrElse { return@withContext Result.failure(IllegalStateException("$name didn't finish the sign-in (${it.message}).")) }
        val url = mine.optString("url")
        cache[url] = JSONObject().put("url", url).put("name", name).put("access", t.optString("access_token"))
            .put("refresh", t.optString("refresh_token")).put("exp", expiry(t)).put("tokenUrl", mine.optString("tokenUrl"))
            .put("clientId", mine.optString("clientId")).put("resource", mine.optString("resource")).put("lapsed", false)
            .put("at", System.currentTimeMillis())
        persist()
        saveServer(c, name, url)
        runCatching { Mcp.connect(McpServer(name, url, "", true)) }
        Result.success(name)
    }

    private fun saveServer(c: Context, name: String, url: String) {
        Mcp.save(c, Mcp.servers(c).filter { it.url != url && it.name != name } + McpServer(name, url, "", true))
        Connectors.version++
    }

    // ───────────── discovery ─────────────

    /** Asks the server to start. first = it answered without a sign-in; second = where its sign-in details live. */
    private fun probe(url: String): Pair<Boolean, String?> {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()
            .put("protocolVersion", "2025-06-18").put("capabilities", JSONObject()).put("clientInfo", JSONObject().put("name", "Atlas").put("version", "1.0")))
        return runCatching {
            val req = Request.Builder().url(url).post(body.toString().toRequestBody(JSON))
                .header("Accept", "application/json, text/event-stream").build()
            http.newCall(req).execute().use { r ->
                if (r.code == 401 || r.code == 403) {
                    val wa = r.headers("WWW-Authenticate").joinToString(",")
                    false to Regex("resource_metadata=\"?([^\",]+)\"?").find(wa)?.groupValues?.get(1)
                } else (r.isSuccessful) to null
            }
        }.getOrElse { false to null }
    }

    private fun origin(u: String): String = Uri.parse(u).let { "${it.scheme}://${it.authority}" }
    private fun path(u: String): String = Uri.parse(u).path.orEmpty().trimEnd('/')

    private fun getJson(u: String): JSONObject? = runCatching {
        http.newCall(Request.Builder().url(u).header("Accept", "application/json").build()).execute().use { r ->
            if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()) else null
        }
    }.getOrNull()

    private fun wellKnownResource(url: String): JSONObject? =
        getJson("${origin(url)}/.well-known/oauth-protected-resource${path(url)}") ?: getJson("${origin(url)}/.well-known/oauth-protected-resource")

    private fun authServerMeta(issuer: String): JSONObject? {
        val o = origin(issuer); val p = path(issuer)
        return listOfNotNull(
            if (p.isNotBlank()) "$o/.well-known/oauth-authorization-server$p" else null,
            "$o/.well-known/oauth-authorization-server",
            if (p.isNotBlank()) "$o/.well-known/openid-configuration$p" else null,
            if (p.isNotBlank()) "$issuer/.well-known/openid-configuration" else null,
            "$o/.well-known/openid-configuration"
        ).firstNotNullOfOrNull { getJson(it) }
    }

    /** Dynamic client registration: Atlas introduces itself as a public app with no secret. */
    private fun registerClient(endpoint: String): String? = runCatching {
        val body = JSONObject().put("client_name", "Atlas").put("redirect_uris", JSONArray().put(REDIRECT))
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code")).put("token_endpoint_auth_method", "none")
        http.newCall(Request.Builder().url(endpoint).post(body.toString().toRequestBody(JSON)).header("Accept", "application/json").build()).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body?.string().orEmpty()).optString("client_id").ifBlank { null }
        }
    }.getOrNull()

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
