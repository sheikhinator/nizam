package com.nizam.app.net

import android.content.Context
import com.nizam.app.data.prefs.SettingsRepository
import com.nizam.app.feature.attach.Attachment
import com.nizam.app.feature.attach.Attachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Streamed replies. The wait is the same; the *felt* wait is not — words appear as they're generated
 * instead of after the whole answer lands.
 *
 * Gemini streams from :streamGenerateContent?alt=sse; OpenAI-compatible providers from the same
 * chat/completions endpoint with stream=true. Both use SSE framing, with different payload shapes.
 *
 * Endpoints come from the Router, in order. If one fails before any text has arrived (rate limit,
 * outage, bad key) the next one takes over, so a busy free tier costs a moment rather than an error.
 */
object Streaming {

    /** Which model answered the last reply, and how long its first word took (shown in the mind log). */
    @Volatile var lastRoute: String = ""
    @Volatile var lastFirstWordMs: Long = -1

    // A chat reply that hasn't started within a few seconds moves to the next model instead of waiting. Some free services
    // queue a request for minutes while sending keep-alive pings, so the connection never times out by itself.
    private const val FIRST_WORD_MS = 5000L
    private class RaceLost : Exception("another model answered first")
    private val firstWordDeadline = ThreadLocal<Long>()
    private val firstWordSeen = ThreadLocal<java.util.concurrent.atomic.AtomicBoolean?>()
    private val watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "first-word").apply { isDaemon = true } }

    suspend fun reply(
        settings: SettingsRepository,
        prompt: String,
        system: String = "",
        maxTokens: Int = 1200,
        attachments: List<Attachment> = emptyList(),
        context: Context? = null,
        lane: Router.Lane = Router.Lane.CHAT,
        model: String? = null,
        allowFolax: Boolean = true,
        provider: String? = null,
        endpointUrl: String? = null,
        onRouted: (Router.Endpoint) -> Unit = {},
        onDelta: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        // Atlas's core voice brings its own rules on lists, screens and buttons: the rich-format guide (with its "next steps" block) only adds padding there
        val system = listOf(system, if (system.contains("JSON") || system.contains("<who_you_are>")) "" else com.nizam.app.ui.components.RichFormat.GUIDE,
            com.nizam.app.feature.future.Lang.instruction()).filter { it.isNotBlank() }.joinToString("\n\n")
        val configured = Router.endpoints(settings, context, lane).filter {
            (allowFolax || it.kind != "FOLAX") &&
                (provider == null || it.kind.equals(provider, true)) &&
                (endpointUrl == null || it.url.equals(endpointUrl, true))
        }
        val requestedModel = model?.trim()?.takeIf { it.isNotBlank() && !it.equals("auto", true) }
        val matching = requestedModel?.let { wanted ->
            configured.filter { it.model.equals(wanted, true) || it.name.equals(wanted, true) }
        } ?: configured
        if (configured.isEmpty()) throw Ai.MissingKeyException("No AI provider set up. Add a key in Settings › API keys.")
        if (matching.isEmpty()) throw IllegalArgumentException("Model “$requestedModel” is not available in Atlas.")
        // a request too big for Groq's per-minute token limit goes to the long-context providers first
        val all = com.nizam.app.feature.expertise.Tiers.fitToSize(Health.order(matching),
            com.nizam.app.feature.expertise.Tiers.estimateTokens(prompt, system, maxTokens))
        // resting keys and models (just rate-limited, rejected or missing) are skipped while a ready one exists
        val ready = all.filter { Health.resting(it) == 0L }
        val endpoints0 = if (ready.isNotEmpty()) ready + all.filter { it !in ready }.take(1) else all.take(3)
        // brain sized to the question: a quick question tries the quickest models first, a big one the strongest first
        val endpoints = if (com.nizam.app.ui.harmony.BrainSize.lastAsk.isBlank()) endpoints0
            else com.nizam.app.ui.harmony.BrainSize.order(endpoints0) { it.model }
        // Everything already on screen, so a backup model can carry on the same reply instead of starting over.
        val sent = StringBuilder()
        var first: Throwable? = null
        val badHosts = mutableSetOf<String>()

        /** One try on one model. [sink] gets each piece of text; the try fails if no first word comes within [cutoff] ms. */
        fun once(e: Router.Endpoint, cutoff: Long, carryOn: String, sink: (String) -> Unit): String {
            val t0 = System.currentTimeMillis()
            val seen = java.util.concurrent.atomic.AtomicBoolean(false)
            firstWordDeadline.set(cutoff); firstWordSeen.set(seen)
            // a backup picking up mid-reply is told what's already said, and continues it in the same voice
            val ask = if (carryOn.isEmpty()) prompt else prompt + "\n\n(Your reply so far, already shown to him: \"" + carryOn.takeLast(1500) +
                "\". Continue it from exactly where it stops, without repeating anything or starting over.)"
            try {
                onRouted(e)
                if (e.kind != "LOCAL") runCatching { com.nizam.app.feature.lens.Hands.sent(e.name, e.model, ask.length + system.length,
                    if (attachments.isEmpty()) "Your chat" else "Your chat with ${attachments.size} ${if (attachments.size == 1) "file" else "files"}") }
                val shield = e.kind != "LOCAL" && e.kind != "FOLAX" && com.nizam.app.feature.future.Privacy.on()
                val m = com.nizam.app.feature.future.Privacy.Map()
                var fw = -1L
                val firstWord = { if (!seen.get()) { fw = System.currentTimeMillis() - t0; seen.set(true) } }
                val restorer = com.nizam.app.feature.future.Privacy.Restorer(m) { piece -> firstWord(); sink(piece) }
                val answer = if (!shield) stream(e, ask, system, maxTokens, attachments, lane) { piece -> firstWord(); sink(piece) }
                    else stream(e, com.nizam.app.feature.future.Privacy.redact(ask, m)!!, com.nizam.app.feature.future.Privacy.redact(system, m)!!,
                        maxTokens, attachments, lane) { piece -> restorer.push(piece) }.also { restorer.flush() }
                Health.ok(e, System.currentTimeMillis() - t0)
                lastRoute = "${e.name} ${e.model}"; lastFirstWordMs = fw
                runCatching { com.nizam.app.feature.expertise.EngineLog.record(e.name, e.model, true, System.currentTimeMillis() - t0, null) }
                return if (shield) com.nizam.app.feature.future.Privacy.restore(answer, m) else answer
            } catch (t: Throwable) {
                if (t !is RaceLost && t !is kotlinx.coroutines.CancellationException) {
                    Health.fail(e, t)
                    runCatching { com.nizam.app.feature.expertise.EngineLog.record(e.name, e.model, false, System.currentTimeMillis() - t0, t.message) }
                }
                throw t
            } finally { firstWordDeadline.remove(); firstWordSeen.remove() }
        }

        fun note(e: Router.Endpoint, t: Throwable) {
            if (first == null || first!!.message.orEmpty().startsWith("slow")) first = t
            val m = t.message.orEmpty()
            // a request one provider calls malformed, its other keys and models will too
            if (m.contains("HTTP 400") && !m.contains("model", true) && !m.contains("key", true))
                badHosts += e.url.substringAfter("://").substringBefore('/')
        }

        // Chat: the two quickest models on different services are asked at the same moment. Whichever says its first word
        // first is the one he sees; the other is dropped quietly. Nothing on screen says a model was switched.
        val tried = mutableSetOf<Router.Endpoint>()
        if (lane == Router.Lane.CHAT && endpoints.size >= 2 && endpoints[0].kind !in setOf("LOCAL", "FOLAX")) {
            val a = endpoints[0]
            val b = endpoints.drop(1).firstOrNull { it.kind !in setOf("LOCAL", "FOLAX") &&
                it.url.substringAfter("://").substringBefore('/') != a.url.substringAfter("://").substringBefore('/') }
            if (b != null) {
                tried += a; tried += b
                val winner = java.util.concurrent.atomic.AtomicReference<Router.Endpoint?>(null)
                val done = kotlinx.coroutines.CompletableDeferred<Result<String>>()
                val left = java.util.concurrent.atomic.AtomicInteger(2)
                val race = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
                for (e in listOf(a, b)) race.launch {
                    val r = runCatching { once(e, FIRST_WORD_MS, "") { piece ->
                        if (winner.compareAndSet(null, e) || winner.get() == e) { sent.append(piece); onDelta(piece) } else throw RaceLost()
                    } }
                    r.exceptionOrNull()?.let { t -> if (t !is RaceLost) synchronized(this@withContext) { note(e, t) } }
                    if (winner.get() == e) done.complete(r)
                    else if (left.decrementAndGet() == 0 && winner.get() == null) done.complete(Result.failure(first ?: IllegalStateException("No provider answered.")))
                }
                val r = done.await()
                if (r.isSuccess) return@withContext r.getOrThrow()
                // the winner dropped mid-reply: the backups below carry the same reply on
            }
        }

        for ((i, e) in endpoints.withIndex()) {
            if (e in tried) continue
            val host = e.url.substringAfter("://").substringBefore('/')
            if (host.isNotBlank() && host in badHosts) continue
            val quick = lane == Router.Lane.CHAT && i < endpoints.lastIndex && e.kind != "LOCAL" && e.kind != "FOLAX"
            val before = sent.toString()
            try {
                val answer = once(e, if (quick) FIRST_WORD_MS else 0L, before) { piece -> sent.append(piece); onDelta(piece) }
                return@withContext if (before.isEmpty()) answer else before + answer
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                note(e, t)
            }
        }
        throw first ?: IllegalStateException("No provider answered.")
    }

    private fun stream(
        e: Router.Endpoint, prompt: String, system: String, maxTokens: Int,
        attachments: List<Attachment>, lane: Router.Lane = Router.Lane.ACT, onDelta: (String) -> Unit
    ): String = when (e.kind) {
        "GEMINI" -> gemini(e, prompt, system, maxTokens, attachments, lane == Router.Lane.CHAT, onDelta)
        // on-device: no streaming API needed — a small model answers in one go
        "LOCAL" -> LocalModel.generate(Router.appContext ?: throw IllegalStateException("Offline model not ready"),
            Attachments.promptWithText(prompt, attachments), system, maxTokens, onDelta)
        // Folax has no API: Atlas asks it on screen and reads the answer (the backup when nothing else works)
        "FOLAX" -> kotlinx.coroutines.runBlocking { com.nizam.app.feature.jarvis.Folax.ask(Router.appContext
            ?: throw IllegalStateException("Folax not ready"), prompt.takeLast(1500)) }.also { onDelta(it) }
        else -> openAi(e, prompt, system, maxTokens, attachments, onDelta)
    }

    private fun sse(url: String, body: String, headers: Map<String, String>, onLine: (String) -> Unit) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 45000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val deadline = firstWordDeadline.get() ?: 0L
        val seen = firstWordSeen.get()
        val cut = java.util.concurrent.atomic.AtomicBoolean(false)
        val guard = if (deadline > 0 && seen != null) watchdog.schedule({ if (!seen.get()) { cut.set(true); runCatching { conn.disconnect() } } },
            deadline, java.util.concurrent.TimeUnit.MILLISECONDS) else null
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("HTTP ${conn.responseCode}: ${err.take(300)}")
            }
            conn.inputStream.bufferedReader().use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("data:")) onLine(line.removePrefix("data:").trim())
                }
            }
        } catch (t: Throwable) {
            conn.disconnect()
            if (cut.get()) throw IllegalStateException("slow: no first word in ${deadline / 1000} s")
            throw t
        } finally { guard?.cancel(false) }
        if (cut.get()) throw IllegalStateException("slow: no first word in ${deadline / 1000} s")
        // no disconnect() on success: the socket goes back to the pool, so the next request skips the TLS handshake
    }

    private fun gemini(
        e: Router.Endpoint, prompt: String, system: String, maxTokens: Int,
        attachments: List<Attachment>, quick: Boolean, onDelta: (String) -> Unit
    ): String {
        val url = "${e.url}/${e.model}:streamGenerateContent?alt=sse&key=${e.key}"
        // Gemini 3+ ignores temperature (Google plans to reject it), and thinks before answering: a chat reply asks for the
        // least thinking so the first word comes fast. A model that refuses the setting is asked again without it.
        fun body(think: String?): String {
            val gc = JSONObject().put("maxOutputTokens", maxTokens)
            if (!Gemini.modern(e.model)) gc.put("temperature", 0.7)
            if (think != null) gc.put("thinkingConfig", JSONObject().put("thinkingLevel", think))
            val b = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", if (attachments.isEmpty()) JSONArray().put(JSONObject().put("text", prompt))
                        else Attachments.geminiParts(prompt, attachments))))
                .put("generationConfig", gc)
            if (system.isNotBlank()) b.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            return b.toString()
        }
        val level = Gemini.thinkLevel(e.model, quick)
        val full = StringBuilder()
        val payload = body(level)
        try { sseGemini(url, payload, full, onDelta) }
        catch (t: Throwable) {
            if (level == null || full.isNotEmpty() || !Regex("thinking|Invalid JSON payload|Unknown name", RegexOption.IGNORE_CASE).containsMatchIn(t.message.orEmpty())) throw t
            Gemini.noThinking(e.model)
            sseGemini(url, body(null), full, onDelta)
        }
        val answer = Compat.clean(full.toString())
        if (answer.isBlank()) throw IllegalStateException("${e.name} returned an empty answer.")
        return answer
    }

    private fun sseGemini(url: String, payload: String, full: StringBuilder, onDelta: (String) -> Unit) {
        sse(url, payload, emptyMap()) { data ->
            runCatching {
                val o = JSONObject(data)
                o.optJSONObject("error")?.let { err -> throw IllegalStateException(err.optString("message", "Gemini error")) }
                val parts = o.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: return@runCatching
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.optBoolean("thought")) continue
                    val piece = part.optString("text")
                    if (piece.isNotEmpty()) { full.append(piece); onDelta(piece) }
                }
            }.onFailure { if (it is IllegalStateException) throw it }
        }
    }

    /** A canned refusal ("I'm sorry, but I can't assist with that.") that a free, keyless service gives to a long prompt. */
    private val REFUSAL = Regex("^(i'?m sorry|sorry|i apologi[sz]e)[,.]? (but )?i (can'?t|cannot|am unable to|won'?t be able to) (assist|help) with (that|this)( request)?[.!]?$", RegexOption.IGNORE_CASE)
    fun refused(answer: String) = REFUSAL.matches(answer.trim().replace('\u2019', '\''))

    private fun openAi(
        e: Router.Endpoint, prompt: String, system: String, maxTokens: Int,
        attachments: List<Attachment>, onDelta: (String) -> Unit
    ): String {
        // the free keyless service sometimes refuses Atlas's long instructions outright: its answer is held back until
        // it's known not to be a refusal, and then asked again with short instructions so the chat still gets a real answer
        if (e.key.isBlank() && e.url.contains("pollinations")) {
            val held = openAiOnce(e, prompt, system, maxTokens, attachments) {}
            if (!refused(held)) { onDelta(held); return held }
            val short = "You are Atlas, the user's personal assistant app on their phone. It keeps their tasks, money, prayers, notes and plans " +
                "in one chat and can show any of its screens. Answer helpfully, briefly and in plain words."
            return openAiOnce(e, prompt.takeLast(4000), short, maxTokens, attachments, onDelta)
        }
        return openAiOnce(e, prompt, system, maxTokens, attachments, onDelta)
    }

    private fun openAiOnce(
        e: Router.Endpoint, prompt: String, system: String, maxTokens: Int,
        attachments: List<Attachment>, onDelta: (String) -> Unit
    ): String {
        val messages = JSONArray()
        if (system.isNotBlank()) messages.put(JSONObject().put("role", "system").put("content", system))
        messages.put(JSONObject().put("role", "user").put("content",
            if (attachments.isEmpty()) prompt
            // images and PDF pages go as image parts; a text-only model still gets extracted text
            else if (Attachments.needsVision(attachments)) Attachments.openAiContent(prompt, attachments)
            else Attachments.promptWithText(prompt, attachments)))
        val body = JSONObject().put("model", e.model).put("messages", messages)
            .put("max_tokens", e.cap(maxTokens)).put("stream", true).put("temperature", 0.7)
        Compat.tune(body, e.url, e.model)
        val headers = mutableMapOf<String, String>()
        if (e.key.isNotBlank()) headers["Authorization"] = "Bearer ${e.key}"
        if (e.url.contains("openrouter.ai")) { headers["HTTP-Referer"] = "https://github.com/atlas-app"; headers["X-Title"] = "Atlas" }
        val full = StringBuilder()
        sse(e.url, body.toString(), headers) { data ->
            if (data == "[DONE]") return@sse
            runCatching {
                val o = JSONObject(data)
                o.optJSONObject("error")?.let { err -> throw IllegalStateException(err.optString("message", "provider error")) }
                val piece = o.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("delta")?.optString("content").orEmpty()
                if (piece.isNotEmpty() && piece != "null") { full.append(piece); onDelta(piece) }
            }.onFailure { if (it is IllegalStateException) throw it }
        }
        val answer = Compat.clean(full.toString())
        if (answer.isBlank()) throw IllegalStateException("${e.name} returned an empty answer.")
        return answer
    }
}
