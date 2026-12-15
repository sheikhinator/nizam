package com.nizam.app.feature.web

import com.nizam.app.net.Http
import com.nizam.app.net.WebSearch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Atlas reads the live web itself. Written Dec 15 after "can u search for latest news in pakistan" answered "Here are
 * today's top headlines" with no headlines, and an earlier answer said there was no iPhone 18.
 *
 * - News: real headlines from Google News, read just now, drawn in the chat as cards (source, time, picture) that open
 *   inside Atlas.
 * - Anything current (prices, products, specs, scores, people in office): the top pages are read before the model
 *   answers, so every provider answers from today's web, and the sources are shown under the answer.
 * Read-only: nothing here posts, signs in or talks to anyone online.
 */
object WebAnswer {
    data class Item(val title: String, val source: String, val url: String, val time: Long, val image: String)

    private val I = RegexOption.IGNORE_CASE
    private val NEWS = Regex("\\b(news|headlines?|khabr\\w*|khabar\\w*|akhbar|breaking|what'?s happening (?:in|around)|what is happening (?:in|around)|current affairs)\\b", I)
    private val NOT_NEWS = Regex("\\bmy (?:news|feed|notifications)\\b|\\bnews ?letter|\\bgood news\\b|\\bbad news\\b|\\bnews app\\b|\\bopen (?:the )?news\\b", I)
    private val FILL = Regex("\\b(can|could|would|will) (?:u|you)\\b|\\bplease\\b|\\bpls\\b|\\bsearch(?: for| the web for| online for)?\\b|\\bfind\\b|\\blook ?up\\b|" +
        "\\bshow(?: me)?\\b|\\bget(?: me)?\\b|\\bgive(?: me)?\\b|\\btell(?: me)?\\b|\\bwhat(?:'s| is| are)?\\b|\\bthe\\b|\\blatest\\b|\\btoday'?s?\\b|\\btop\\b|" +
        "\\brecent\\b|\\bbreaking\\b|\\bnews\\b|\\bheadlines?\\b|\\bkhabr\\w*\\b|\\bkhabar\\w*\\b|\\bakhbar\\b|\\bfor\\b|\\babout\\b|\\bon\\b|\\bme\\b|\\bany\\b|" +
        "\\bsome\\b|\\bin\\b|\\bfrom\\b|\\bof\\b|\\bnow\\b|\\bright\\b|\\bcurrent(?:ly)?\\b|\\baffairs\\b|\\bhappening\\b|\\baround\\b|\\bu\\b|\\bi\\b|\\bwant\\b|\\bto\\b|\\bknow\\b|\\bkya\\b|\\bhai\\b|\\bhain\\b|\\bki\\b|\\bke\\b|\\bbatao\\b|\\baa?j\\b|\\bdo\\b|\\bplz\\b|[?!.,]", I)

    private val COUNTRIES = mapOf(
        "pakistan" to "PK", "india" to "IN", "uk" to "GB", "britain" to "GB", "england" to "GB", "us" to "US", "usa" to "US",
        "america" to "US", "united states" to "US", "uae" to "AE", "dubai" to "AE", "saudi" to "SA", "saudi arabia" to "SA",
        "canada" to "CA", "australia" to "AU", "world" to "", "the world" to "", "international" to "", "global" to "")

    /** "latest news in pakistan", "aaj ki khabrein", "headlines about the budget". */
    fun isNews(message: String): Boolean = message.length < 160 && NEWS.containsMatchIn(message) && !NOT_NEWS.containsMatchIn(message)

    /** What the news is about once the asking words are gone: "pakistan", "cricket", "" for top stories. */
    fun topic(message: String): String = message.lowercase().replace(FILL, " ").replace(Regex("\\s+"), " ").trim()

    /** Google News feed for a topic: a country's top stories, or a search of the last two days. */
    fun feedUrl(topic: String): String {
        val t = topic.trim().lowercase()
        val gl = COUNTRIES[t]
        return when {
            t.isBlank() -> "https://news.google.com/rss?hl=en-PK&gl=PK&ceid=PK:en"
            gl != null && gl.isNotBlank() -> "https://news.google.com/rss?hl=en-$gl&gl=$gl&ceid=$gl:en"
            gl != null -> "https://news.google.com/rss?hl=en-US&gl=US&ceid=US:en"
            else -> "https://news.google.com/rss/search?q=" + URLEncoder.encode("$t when:2d", "UTF-8") + "&hl=en-PK&gl=PK&ceid=PK:en"
        }
    }

    private val DOT = setOf(RegexOption.DOT_MATCHES_ALL)

    /** Reads an RSS feed's items: headline (without the " - Source" tail), source, link, time, a picture where it has one. */
    fun parseRss(xml: String, limit: Int = 8): List<Item> =
        Regex("<item>(.*?)</item>", DOT).findAll(xml).mapNotNull { m ->
            val body = m.groupValues[1]
            fun tag(name: String) = Regex("<$name[^>]*>(.*?)</$name>", DOT).find(body)?.groupValues?.get(1)?.let(::text).orEmpty()
            val raw = tag("title")
            // Google News puts the outlet after " - "; an item without <source> still carries it there.
            val tail = Regex("\\s+-\\s+([^-]{2,40})$").find(raw)?.groupValues?.get(1)?.trim().orEmpty()
            val source = tag("source").ifBlank { tail }
            val title = raw.let { t -> if (source.isNotBlank() && t.endsWith(" - $source")) t.removeSuffix(" - $source") else t }.trim()
            val link = tag("link").ifBlank { Regex("<link\\s*/?>\\s*(\\S+)", DOT).find(body)?.groupValues?.get(1).orEmpty() }.trim()
            if (title.isBlank() || !link.startsWith("http")) return@mapNotNull null
            val time = runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.ENGLISH).parse(tag("pubDate"))!!.time }.getOrDefault(0L)
            val srcUrl = Regex("<source[^>]*url=\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
            val img = Regex("<media:(?:content|thumbnail)[^>]*url=\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: Regex("<img[^>]*src=\"([^\"]+)\"").find(text(body))?.groupValues?.get(1)
                ?: host(srcUrl.ifBlank { link }).let { h -> if (h.isBlank() || h == "news.google.com") "" else "https://www.google.com/s2/favicons?domain=$h&sz=128" }
            Item(title, source.ifBlank { host(link) }, link, time, img)
        }.distinctBy { it.title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() }.take(limit).toList()

    private fun host(url: String) = runCatching { java.net.URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
    private fun text(s: String) = s.replace("<![CDATA[", "").replace("]]>", "").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").trim()

    /** Today's headlines for a topic, read just now; the plain web search is the fallback. */
    suspend fun news(topic: String): List<Item> {
        val feed = withTimeoutOrNull(8_000) { runCatching { parseRss(Http.getText(feedUrl(topic), WebSearch.HEADERS)) }.getOrNull() }.orEmpty()
        if (feed.isNotEmpty()) return feed
        return withTimeoutOrNull(8_000) {
            runCatching { WebSearch.search((topic.ifBlank { "Pakistan" }) + " news today", 8).map { Item(it.title, host(it.url), it.url, 0L, "") } }.getOrNull()
        }.orEmpty()
    }

    /** The chat draws this fence as headline cards. */
    fun newsFence(items: List<Item>): String = "```news\n" + JSONArray().apply {
        items.forEach { put(JSONObject().put("title", it.title).put("source", it.source).put("url", it.url).put("time", it.time).put("image", it.image)) }
    } + "\n```"

    /** Sources under an answer, as chips that open inside Atlas. */
    fun sourcesFence(hits: List<WebSearch.Hit>): String = "```sources\n" + JSONArray().apply {
        hits.take(5).forEach { put(JSONObject().put("title", it.title).put("url", it.url).put("source", host(it.url))) }
    } + "\n```"

    /** "can u search for latest news in pakistan" → the headlines themselves, with one line on top. */
    suspend fun newsReply(message: String): Pair<String, Int>? {
        val topic = topic(message)
        val items = news(topic)
        if (items.isEmpty()) return null
        val place = COUNTRIES[topic]?.let { if (it.isBlank()) "around the world" else "in " + topic.replaceFirstChar { c -> c.uppercase() } }
            ?: if (topic.isBlank()) "in Pakistan" else "on ${topic.replaceFirstChar { it.uppercase() }}"
        val lead = items.first().title
        return ("The latest $place, from Google News just now. Top story: $lead.\n\n" + newsFence(items)) to items.size
    }

    /** For anything current: the top pages, read now, for the model to answer from, plus the sources to show. */
    suspend fun read(query: String): Pair<String, List<WebSearch.Hit>>? = withTimeoutOrNull(10_000) {
        runCatching {
            val text = WebSearch.gather(query.lines().first().take(180), pages = 2, perPage = 1600) ?: return@runCatching null
            text to sourcesIn(text)
        }.getOrNull()
    }

    /** The "[1] Title — https://…" lines of gathered pages, as sources. */
    fun sourcesIn(text: String): List<WebSearch.Hit> =
        Regex("(?m)^\\[(\\d+)\\] (.+?) — (https?://[^\\s]+?)(?::\\s.*)?$").findAll(text)
            .map { WebSearch.Hit(it.groupValues[2].trim(), it.groupValues[3].trim(), "") }.distinctBy { it.url }.toList()

    /** Sources of the pages read for the current answer, added under it by the agent. */
    @Volatile private var pending: String? = null
    fun hold(fence: String?) { pending = fence }
    fun take(): String? = pending.also { pending = null }
}
