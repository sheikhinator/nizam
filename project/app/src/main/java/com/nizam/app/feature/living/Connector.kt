package com.nizam.app.feature.living

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.nizam.app.feature.mcp.Mcp
import com.nizam.app.feature.mcp.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The lockbox: secrets kept encrypted with a key that lives in the phone's security chip and never leaves it. */
object Lockbox {
    private const val ALIAS = "atlas-lockbox"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    private fun p(c: Context) = c.getSharedPreferences("living_lockbox", 0)

    fun put(c: Context, name: String, secret: String) = runCatching {
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val enc = ci.doFinal(secret.toByteArray())
        p(c).edit().putString(name, Base64.encodeToString(ci.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)).apply()
    }.isSuccess

    fun get(c: Context, name: String): String? = runCatching {
        val (iv, enc) = (p(c).getString(name, null) ?: return null).split(':').let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        String(ci.doFinal(enc))
    }.getOrNull()

    fun has(c: Context, name: String) = p(c).contains(name)
}

/**
 * The universal connector: any service with an MCP server or a published API description (OpenAPI) can be
 * plugged into Atlas from chat. Keys go into the lockbox, never into chat or memory. Reading is free;
 * anything that changes data waits for the user's yes.
 */
object Connector {
    data class Op(val id: String, val method: String, val path: String, val about: String, val params: List<String>)
    data class Api(val name: String, val base: String, val auth: String, val ops: List<Op>)

    private fun dir(c: Context) = File(c.filesDir, "living/apis").apply { mkdirs() }

    fun addMcp(c: Context, name: String, url: String, token: String = ""): String {
        val list = Mcp.servers(c).filterNot { it.url == url }
        Mcp.save(c, list + McpServer(name.ifBlank { URL(url).host }, url, token, true))
        Vault.of(c).touch("app", name.ifBlank { url }, "Connected tool server (MCP)")
        return "Connected ${name.ifBlank { url }}. Atlas can use its tools now."
    }

    /** Reads an OpenAPI or Swagger description and keeps what each operation does. */
    suspend fun importOpenApi(c: Context, name: String, specUrl: String, auth: String = "bearer"): String = withContext(Dispatchers.IO) {
        val raw = (URL(specUrl).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 30000 }.inputStream.bufferedReader().use { it.readText() }
        val spec = runCatching { JSONObject(raw) }.getOrElse { return@withContext "That isn't a JSON API description. Ask for the service's openapi.json link." }
        val base = spec.optJSONArray("servers")?.optJSONObject(0)?.optString("url")?.takeIf { it.startsWith("http") }
            ?: spec.optString("host").takeIf { it.isNotBlank() }?.let { "https://$it" + spec.optString("basePath") }
            ?: URL(specUrl).let { "${it.protocol}://${it.host}" }
        val ops = mutableListOf<Op>()
        spec.optJSONObject("paths")?.let { paths ->
            paths.keys().forEach { path ->
                val item = paths.optJSONObject(path) ?: return@forEach
                listOf("get", "post", "put", "patch", "delete").forEach { m ->
                    item.optJSONObject(m)?.let { op ->
                        val params = op.optJSONArray("parameters")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") } }.orEmpty()
                        ops += Op(op.optString("operationId").ifBlank { "$m ${path}" }, m.uppercase(), path, op.optString("summary").ifBlank { op.optString("description") }.take(140), params)
                    }
                }
            }
        }
        if (ops.isEmpty()) return@withContext "That description lists no operations."
        val api = Api(name, base.trimEnd('/'), auth, ops)
        File(dir(c), "$name.json").writeText(JSONObject().put("name", name).put("base", api.base).put("auth", auth).put("ops", JSONArray().apply {
            ops.forEach { o -> put(JSONObject().put("id", o.id).put("m", o.method).put("p", o.path).put("a", o.about).put("params", JSONArray(o.params))) } }).toString())
        Vault.of(c).touch("app", name, "Connected API with ${ops.size} operations at ${api.base}")
        "Connected $name: ${ops.size} things it can do." + if (!Lockbox.has(c, "api:$name")) " If it needs a key, paste it in chat as: key for $name: <your key>. It goes into Atlas's lockbox." else ""
    }

    fun apis(c: Context): List<Api> = dir(c).listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { f -> runCatching {
        val j = JSONObject(f.readText())
        val a = j.getJSONArray("ops")
        Api(j.getString("name"), j.getString("base"), j.optString("auth"), (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Op(o.getString("id"), o.getString("m"), o.getString("p"), o.optString("a"), o.optJSONArray("params")?.let { p -> (0 until p.length()).map { p.getString(it) } }.orEmpty()) } })
    }.getOrNull() }

    fun promptBlock(c: Context): String {
        val l = apis(c)
        if (l.isEmpty()) return ""
        return "\nConnected APIs (use api_op {api, op, args}): " + l.joinToString("; ") { a -> a.name + ": " + a.ops.take(25).joinToString(", ") { it.id } }
    }

    /** Runs one operation. Anything but a read needs confirmed=true, which Atlas sets only after the user's yes. */
    suspend fun call(c: Context, apiName: String, opId: String, args: JSONObject, confirmed: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val api = apis(c).firstOrNull { it.name.equals(apiName, true) } ?: return@withContext false to "No API called $apiName is connected."
        val op = api.ops.firstOrNull { it.id.equals(opId, true) } ?: return@withContext false to "$apiName has no operation $opId."
        if (op.method != "GET" && !confirmed) return@withContext true to "That would change data at $apiName (${op.method} ${op.path}). Ask the user and run it again with confirmed true only after their yes."
        var path = op.path
        val query = mutableListOf<String>()
        args.keys().forEach { k -> val v = args.opt(k)?.toString().orEmpty()
            if (path.contains("{$k}")) path = path.replace("{$k}", URLEncoder.encode(v, "UTF-8")) else if (op.method == "GET" || k in op.params) query += "$k=" + URLEncoder.encode(v, "UTF-8") }
        val url = api.base + path + if (query.isNotEmpty()) "?" + query.joinToString("&") else ""
        val con = (URL(url).openConnection(NetRoute.proxy()) as HttpURLConnection).apply {
            requestMethod = op.method; connectTimeout = 20000; readTimeout = 40000
            setRequestProperty("Accept", "application/json")
            Lockbox.get(c, "api:${api.name}")?.let { k -> if (api.auth == "header") setRequestProperty("X-API-Key", k) else setRequestProperty("Authorization", "Bearer $k") }
            if (op.method != "GET") { doOutput = true; setRequestProperty("Content-Type", "application/json"); outputStream.use { it.write(args.toString().toByteArray()) } }
        }
        val code = con.responseCode
        val body = runCatching { (if (code < 400) con.inputStream else con.errorStream).bufferedReader().use { it.readText() } }.getOrDefault("")
        (code < 400) to "${api.name} answered $code: ${body.take(3000)}"
    }
}
