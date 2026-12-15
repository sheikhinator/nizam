package com.nizam.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Real web search that works with every AI provider.
 *
 * Before this, search_web only asked the model to "search the web". Gemini and OpenRouter can do that,
 * but Groq, Cerebras, Mistral, Claude and the rest cannot, so with those keys Atlas never reached the
 * internet at all. This searches for real (no key needed), reads the top pages, and hands the text to
 * whichever model answers, with the sources attached.
 */
object WebSearch {
    data class Hit(val title: String, val url: String, val snippet: String)

    /** Many sites refuse an unknown client, so ask the way a phone browser does. */
    const val UA = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    val HEADERS = mapOf("User-Agent" to UA, "Accept-Language" to "en-US,en;q=0.9")

    private val DOT = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    suspend fun search(query: String, limit: Int = 6): List<Hit> {
        val q = URLEncoder.encode(query, "UTF-8")
        val hits = runCatching { duck("https://html.duckduckgo.com/html/?q=$q") }.getOrDefault(emptyList())
            .ifEmpty { runCatching { duckLite("https://lite.duckduckgo.com/lite/?q=$q") }.getOrDefault(emptyList()) }
            .ifEmpty { runCatching { wiki(q) }.getOrDefault(emptyList()) }
        return hits.distinctBy { it.url }.take(limit)
    }

    private suspend fun duck(url: String): List<Hit> {
        val html = Http.getText(url, HEADERS)
        val links = Regex("<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", DOT).findAll(html).toList()
        val snips = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", DOT).findAll(html).map { clean(it.groupValues[1]) }.toList()
        return links.mapIndexedNotNull { i, m ->
            val real = unwrap(m.groupValues[1]) ?: return@mapIndexedNotNull null
            if (real.contains("duckduckgo.com/y.js")) null   // ads
            else Hit(clean(m.groupValues[2]), real, snips.getOrElse(i) { "" })
        }
    }

    private suspend fun duckLite(url: String): List<Hit> {
        val html = Http.getText(url, HEADERS)
        val links = Regex("<a[^>]+href=\"([^\"]+)\"[^>]+class=['\"]result-link['\"][^>]*>(.*?)</a>", DOT).findAll(html).toList()
        val snips = Regex("class=['\"]result-snippet['\"][^>]*>(.*?)</td>", DOT).findAll(html).map { clean(it.groupValues[1]) }.toList()
        return links.mapIndexedNotNull { i, m -> unwrap(m.groupValues[1])?.let { Hit(clean(m.groupValues[2]), it, snips.getOrElse(i) { "" }) } }
    }

    private suspend fun wiki(q: String): List<Hit> {
        val o = org.json.JSONObject(Http.getJson("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=5&srsearch=$q", HEADERS))
        val a = o.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            val t = it.optString("title")
            Hit(t, "https://en.wikipedia.org/wiki/" + URLEncoder.encode(t.replace(' ', '_'), "UTF-8"), clean(it.optString("snippet")))
        }
    }

    /** DuckDuckGo wraps each result in its own redirect; the real address is in uddg. */
    private fun unwrap(href: String): String? {
        val h = href.replace("&amp;", "&")
        val real = if (h.contains("uddg=")) URLDecoder.decode(h.substringAfter("uddg=").substringBefore("&"), "UTF-8")
            else if (h.startsWith("//")) "https:$h" else h
        return real.takeIf { it.startsWith("http") }
    }

    private fun clean(s: String) = s.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()

    /**
     * Search, read the best pages, and gather what they say, ready for a model to answer from.
     * Returns null when nothing could be reached, so the caller can say so plainly.
     */
    /** Reads the top pages; each hit is also kept as a source the answer can cite. */
    suspend fun gather(query: String, pages: Int = 3, perPage: Int = 2500): String? {
        val hits = search(query)
        if (hits.isEmpty()) return null
        runCatching { com.nizam.app.feature.next12.Sources.webHits(hits) }
        val read = coroutineScope {
            hits.take(pages).map { h ->
                async(Dispatchers.IO) {
                    val body = runCatching { withTimeout(12_000) { com.nizam.app.feature.memory.Readable.fetch(h.url).second } }
                        .getOrDefault("")
                    // pages built by scripts come back empty to a plain download: Atlas's own Firefox-engine browser reads them instead
                    val ctx = Router.appContext
                    val full = if (body.length >= 200 || ctx == null || !com.nizam.app.feature.living.Gecko.supported()) body
                        else runCatching { withTimeout(12_000) { com.nizam.app.feature.living.Gecko.read(ctx, h.url, "read${hits.indexOf(h)}") } }.getOrNull().orEmpty().ifBlank { body }
                    h to full
                }
            }.awaitAll()
        }
        return buildString {
            read.forEachIndexed { i, (h, body) ->
                appendLine("[${i + 1}] ${h.title} — ${h.url}")
                appendLine(if (body.length > 200) body.take(perPage) else h.snippet)
                appendLine()
            }
            hits.drop(pages).forEachIndexed { i, h -> appendLine("[${pages + i + 1}] ${h.title} — ${h.url}: ${h.snippet}") }
        }
    }
}
