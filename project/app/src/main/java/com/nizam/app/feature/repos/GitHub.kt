package com.nizam.app.feature.repos

import com.nizam.app.net.Http
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Public GitHub, read without an account: search, a repo's facts, its files. Nothing is ever written to GitHub. */
object GitHub {
    private const val API = "https://api.github.com"
    private val H = mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")

    data class Found(val repo: String, val about: String, val stars: Int, val language: String, val topics: List<String>, val license: String, val homepage: String, val pushedAt: String, val avatar: String = "")

    data class Facts(
        val repo: String, val name: String, val about: String, val branch: String, val homepage: String, val license: String,
        val stars: Int, val languages: List<String>, val topics: List<String>, val sha: String,
        val paths: List<String>, val pagesPaths: List<String>, val pagesSha: String, val readme: String,
        val sizes: Map<String, Long> = emptyMap(), val pagesSizes: Map<String, Long> = emptyMap()
    )

    /** Market categories: the words you see and what Atlas searches for. */
    val CATEGORIES = linkedMapOf(
        "For you" to "stars:>3000 archived:false",
        "Bots" to "topic:chatbot stars:>500",
        "Money" to "topic:personal-finance stars:>200",
        "Notes" to "topic:note-taking stars:>500",
        "Drawing" to "topic:whiteboard stars:>300",
        "Games" to "topic:html5-game stars:>300",
        "Music" to "topic:music-player stars:>500",
        "Browsers" to "topic:browser stars:>2000",
        "Tools" to "topic:pwa stars:>500",
        "Learning" to "topic:education stars:>500"
    )

    /** "owner/name" from a link, "owner/name", or a GitHub page address. */
    fun slug(s: String): String? {
        val t = s.trim().removeSuffix(".git").trimEnd('/')
        val m = Regex("(?:github\\.com/)?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)").find(t.substringAfter("github.com/", t)) ?: return null
        val (o, n) = m.destructured
        if (o.equals("http:", true) || o.equals("https:", true)) return null
        return "$o/$n"
    }

    suspend fun search(words: String, category: String? = null, limit: Int = 20): List<Found> {
        val q = buildString {
            if (words.isNotBlank()) append(words.trim()).append(' ')
            category?.let { CATEGORIES[it] }?.let { append(it) }
            if (isBlank()) append("stars:>5000")
        }.trim()
        val url = "$API/search/repositories?q=${URLEncoder.encode(q, "UTF-8")}&sort=stars&order=desc&per_page=$limit"
        val items = JSONObject(Http.getJson(url, H)).optJSONArray("items") ?: JSONArray()
        return (0 until items.length()).map { i -> items.getJSONObject(i).let { found(it) } }
    }

    private fun found(o: JSONObject) = Found(
        o.optString("full_name"), o.optString("description").takeUnless { it == "null" }.orEmpty(), o.optInt("stargazers_count"),
        o.optString("language").takeUnless { it == "null" }.orEmpty(),
        o.optJSONArray("topics")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        o.optJSONObject("license")?.optString("spdx_id")?.takeUnless { it == "NOASSERTION" }.orEmpty(),
        o.optString("homepage").takeUnless { it == "null" }.orEmpty(), o.optString("pushed_at"),
        o.optJSONObject("owner")?.optString("avatar_url").orEmpty()
    )

    /** Reads what Atlas needs to take a repo in: its facts, its file list, its README, and its web build if it has one. */
    suspend fun facts(repo: String): Facts {
        val o = JSONObject(Http.getJson("$API/repos/$repo", H))
        val branch = o.optString("default_branch", "main")
        val langs = runCatching { JSONObject(Http.getJson("$API/repos/$repo/languages", H)).let { j -> j.keys().asSequence().toList() } }.getOrDefault(emptyList())
        val tree = runCatching { JSONObject(Http.getJson("$API/repos/$repo/git/trees/$branch?recursive=1", H)) }.getOrNull()
        val sha = tree?.optString("sha").orEmpty()
        val sizes = blobs(tree)
        val paths = sizes.keys.toList()
        // a gh-pages branch is the repo's own built web app, ready to run
        val pages = runCatching { JSONObject(Http.getJson("$API/repos/$repo/git/trees/gh-pages?recursive=1", H)) }.getOrNull()
        val pagesSizes = blobs(pages)
        val pagesPaths = pagesSizes.keys.toList()
        val readmePath = paths.firstOrNull { it.equals("README.md", true) } ?: paths.firstOrNull { it.startsWith("README", true) && !it.contains('/') }
        val readme = readmePath?.let { runCatching { raw(repo, branch, it) }.getOrNull() }.orEmpty()
        val f = found(o)
        return Facts(repo, o.optString("name"), f.about, branch, f.homepage, f.license, f.stars, langs, f.topics, sha, paths, pagesPaths, pages?.optString("sha").orEmpty(), readme, sizes, pagesSizes)
    }

    private fun blobs(tree: JSONObject?): Map<String, Long> {
        val a = tree?.optJSONArray("tree") ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); if (o.optString("type") == "blob") out[o.optString("path")] = o.optLong("size") }
        return out
    }

    suspend fun latestSha(repo: String, branch: String): String =
        JSONObject(Http.getJson("$API/repos/$repo/commits/$branch", H)).optString("sha")

    fun rawUrl(repo: String, ref: String, path: String) =
        "https://raw.githubusercontent.com/$repo/$ref/" + path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    suspend fun raw(repo: String, ref: String, path: String): String = Http.getText(rawUrl(repo, ref, path))

    /** Picture addresses in a README, made absolute: screenshots first, badges left out. */
    fun pictures(f: Facts): List<String> {
        val found = Regex("!\\[[^\\]]*]\\(([^)\\s]+)[^)]*\\)|<img[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(f.readme)
            .map { it.groupValues[1].ifBlank { it.groupValues[2] } }.toList()
        return found.filterNot { u -> listOf("shields.io", "badge", "badgen", "travis", "codecov", "githubactions", "/workflows/", "sponsor", "star-history", "contrib.rocks", "deepwiki").any { u.contains(it, true) } }
            .map { u -> when {
                u.startsWith("http") -> u.replace(Regex("https://github\\.com/([^/]+/[^/]+)/blob/([^/]+)/"), "https://raw.githubusercontent.com/$1/$2/")
                else -> rawUrl(f.repo, f.branch, u.removePrefix("./").removePrefix("/"))
            } }
            .distinct().take(6)
    }

    /** The repo's own logo, if it has an obvious one. */
    fun logo(f: Facts): String? {
        val pics = Regex("\\.(png|svg|jpg|jpeg|webp)$", RegexOption.IGNORE_CASE)
        val cand = f.paths.filter { pics.containsMatchIn(it) && Regex("(^|/)(logo|icon|favicon|brand)[^/]*$", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            .sortedWith(compareBy({ !it.contains("logo", true) }, { it.count { c -> c == '/' } }, { !it.endsWith(".png", true) }))
        return cand.firstOrNull()?.let { rawUrl(f.repo, f.branch, it) }
    }
}
