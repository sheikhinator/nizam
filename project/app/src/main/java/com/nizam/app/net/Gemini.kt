package com.nizam.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gemini client. The key is yours, entered in Settings and stored on the device.
 * Note it ships inside the APK's storage — fine for a personal build, not for a shared one.
 */
object Gemini {

    class MissingKeyException : Exception("No Gemini API key. Add one in Settings.")

    /** Gemini 3 and newer (and the "-latest" aliases that point at them) ignore temperature and take a thinking level. */
    fun modern(model: String): Boolean {
        val m = model.lowercase()
        if (m.contains("latest")) return true
        val v = Regex("gemini-(\\d+)").find(m)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return v >= 3
    }

    private val noThinkingModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun noThinking(model: String) { noThinkingModels.add(model) }

    /** How much a model thinks before it answers: as little as it allows for chat, a little for background work. */
    fun thinkLevel(model: String, quick: Boolean): String? {
        if (!modern(model) || model in noThinkingModels) return null
        val m = model.lowercase()
        // Flash-Lite already thinks very little by default: asking it for a level only adds time
        if (m.contains("lite")) return null
        if (m.contains("pro") || m.contains("argon")) return "low"
        return if (quick) "minimal" else "low"
    }

    suspend fun raw(
        apiKey: String,
        model: String,
        prompt: String,
        system: String? = null,
        maxOutputTokens: Int = 8192,
        useWeb: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw MissingKeyException()

        val parts = JSONArray().put(JSONObject().put("text", prompt))
        val contents = JSONArray().put(
            JSONObject().put("role", "user").put("parts", parts)
        )
        val body = JSONObject().apply {
            put("contents", contents)
            if (!system.isNullOrBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
                )
            }
            if (useWeb) {
                // Native search grounding — real web results, no scraping, no server.
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }
        }
        fun withConfig(think: String?): String {
            val gc = JSONObject().put("maxOutputTokens", maxOutputTokens)
            if (!modern(model)) gc.put("temperature", 0.7)
            if (think != null) gc.put("thinkingConfig", JSONObject().put("thinkingLevel", think))
            return JSONObject(body.toString()).put("generationConfig", gc).toString()
        }
        val level = thinkLevel(model, quick = false)

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val response = try { Http.postJson(url, withConfig(level)) } catch (t: Throwable) {
            if (level == null || !Regex("thinking|Invalid JSON payload|Unknown name", RegexOption.IGNORE_CASE).containsMatchIn(t.message.orEmpty())) throw t
            noThinking(model)
            Http.postJson(url, withConfig(null))
        }
        val root = JSONObject(response)

        val candidates = root.optJSONArray("candidates")
            ?: throw IllegalStateException(
                root.optJSONObject("error")?.optString("message") ?: "Empty response from Gemini."
            )
        if (candidates.length() == 0) throw IllegalStateException("Gemini returned nothing.")

        val partsOut = candidates.getJSONObject(0)
            .optJSONObject("content")?.optJSONArray("parts")
            ?: throw IllegalStateException("Gemini returned no text.")

        val builder = StringBuilder()
        for (i in 0 until partsOut.length()) {
            val part = partsOut.getJSONObject(i)
            if (part.optBoolean("thought")) continue
            builder.append(part.optString("text", ""))
        }
        builder.toString().trim()
    }

    /** Asks the API which models this key can actually use, newest first. */
    suspend fun listModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw MissingKeyException()
        val response = Http.getJson(
            "https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey&pageSize=200"
        )
        val array = JSONObject(response).optJSONArray("models") ?: return@withContext emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val m = array.getJSONObject(i)
            val methods = m.optJSONArray("supportedGenerationMethods")
            val supportsGenerate = methods != null &&
                (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            val name = m.optString("name").removePrefix("models/")
            if (supportsGenerate && name.startsWith("gemini") &&
                !name.contains("embedding") && !name.contains("audio") && !name.contains("image")
            ) {
                out.add(name)
            }
        }
        out.sortedDescending()
    }

    /** Strips markdown fences so model output can be parsed as JSON. */
    fun cleanJson(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("```")) {
            s = s.substringAfter('\n', "")
            s = s.substringBeforeLast("```")
        }
        val start = s.indexOfFirst { it == '{' || it == '[' }
        val end = s.indexOfLast { it == '}' || it == ']' }
        return if (start >= 0 && end > start) s.substring(start, end + 1) else s
    }
}
