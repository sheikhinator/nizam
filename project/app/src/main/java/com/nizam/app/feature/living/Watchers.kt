package com.nizam.app.feature.living

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Watchers: Atlas keeps an eye on things by itself and speaks only when something changed that matters.
 *  - page: a web page (a price, a result, a notice board, a release)
 *  - search: the web for news on a subject
 *  - expect: something that should happen by a date; Atlas notices when it didn't
 */
object Watchers {
    data class Watch(val id: Long, val kind: String, val what: String, val url: String, val everyHours: Int, val until: Long, val lastHash: String, val lastAt: Long, val lastText: String)

    private fun f(c: Context) = File(c.filesDir, "living/watches.json").apply { parentFile?.mkdirs() }

    fun all(c: Context): List<Watch> = runCatching {
        val a = JSONArray(f(c).readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { j -> Watch(j.getLong("id"), j.optString("kind"), j.optString("what"), j.optString("url"),
            j.optInt("every", 6), j.optLong("until"), j.optString("hash"), j.optLong("at"), j.optString("text")) } }
    }.getOrDefault(emptyList())

    private fun save(c: Context, l: List<Watch>) = f(c).writeText(JSONArray().apply { l.forEach { w ->
        put(JSONObject().put("id", w.id).put("kind", w.kind).put("what", w.what).put("url", w.url).put("every", w.everyHours).put("until", w.until)
            .put("hash", w.lastHash).put("at", w.lastAt).put("text", w.lastText.take(6000))) } }.toString())

    fun add(c: Context, kind: String, what: String, url: String = "", everyHours: Int = 6, until: Long = 0): Watch {
        val w = Watch(System.currentTimeMillis(), kind, what.take(200), url, everyHours.coerceIn(1, 168), until, "", 0, "")
        save(c, all(c) + w)
        Vault.of(c).touch("watch", what.take(120), "${kind} ${url}".trim())
        return w
    }

    fun remove(c: Context, words: String): Int {
        val l = all(c)
        val keep = l.filterNot { it.what.contains(words, true) || it.url.contains(words, true) }
        save(c, keep)
        return l.size - keep.size
    }

    fun list(c: Context): String = all(c).joinToString("\n") { w ->
        "- ${w.what} (" + when (w.kind) { "page" -> "page, every ${w.everyHours}h"; "search" -> "news, every ${w.everyHours}h"; else -> "expected by " + java.text.DateFormat.getDateInstance().format(w.until) } + ")"
    }.ifBlank { "Nothing is being watched." }

    private suspend fun pageText(c: Context, url: String): String = withContext(Dispatchers.IO) {
        val html = runCatching {
            (URL(url).openConnection(NetRoute.proxy()) as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 30000; setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile) Atlas") }
                .inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val text = html.replace(Regex("(?is)<(script|style|noscript)[^>]*>.*?</\\1>"), " ").replace(Regex("<[^>]+>"), " ")
            .replace(Regex("&nbsp;|&#160;"), " ").replace(Regex("\\s+"), " ").trim()
        if (text.length < 200 && Gecko.supported()) Gecko.read(c, url, "watch").orEmpty().ifBlank { text } else text
    }

    /** One pass over every watch that's due. Speaks only about changes that matter. */
    suspend fun pass(container: AppContainer) {
        val c = container.appContext
        val now = System.currentTimeMillis()
        val list = all(c).toMutableList()
        for (i in list.indices) {
            val w = list[i]
            if (w.kind != "expect" && now - w.lastAt < w.everyHours * 3_600_000L) continue
            when (w.kind) {
                "expect" -> if (w.until in 1..now && w.lastAt == 0L) {
                    val seen = Vault.of(c).search(w.what, 6).any { it.touched > w.id && (it.kind == "said" || it.kind == "did") }
                    if (!seen) say(c, "${w.what} was expected by now, and I haven't seen it happen. Should I look into it?", listOf("Look into it", "Not now"))
                    list[i] = w.copy(lastAt = now)
                }
                else -> {
                    val text = if (w.kind == "page") pageText(c, w.url) else runCatching { com.nizam.app.net.WebSearch.search(w.what, 6) }.getOrDefault(emptyList()).joinToString("\n") { "${it.title}: ${it.snippet} (${it.url})" }
                    if (text.isBlank()) continue
                    val hash = Integer.toHexString(text.hashCode())
                    if (w.lastHash.isNotBlank() && hash != w.lastHash && com.nizam.app.net.Budget.allowBackground()) {
                        val verdict = Growth.quietly {
                            com.nizam.app.net.Ai.generate(container.settingsRepository, "The user asked Atlas to watch: ${w.what}\n\nBefore:\n${w.lastText.take(2500)}\n\nNow:\n${text.take(2500)}\n\n" +
                                "Did anything change that the user would want to know? Reply NO, or one or two plain sentences saying what changed.", "[[group]]", 160)
                        }.trim()
                        if (!verdict.startsWith("NO", true) && verdict.isNotBlank()) say(c, verdict + (if (w.url.isNotBlank()) "\n\n${w.url}" else ""), emptyList())
                    }
                    list[i] = w.copy(lastHash = hash, lastAt = now, lastText = text.take(6000))
                }
            }
        }
        save(c, list)
    }

    private fun say(c: Context, text: String, chips: List<String>) {
        DuetStore.load(c)
        DuetStore.post(DuetStore.MAIN, text, chips = chips)
        Vault.of(c).log("watch", text.take(200))
    }
}

class WatchWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = LivingLife.container(applicationContext) ?: return Result.retry()
        runCatching { Watchers.pass(c) }
        return Result.success()
    }
}
