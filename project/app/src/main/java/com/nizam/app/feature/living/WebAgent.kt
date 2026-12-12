package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

/**
 * Atlas using its hidden browser by itself: it reads the page, decides the next step, taps, types, scrolls,
 * goes back, opens tabs and downloads, until the job is done. It stops and hands over for sign-ins, human
 * checks and payments, and the user can watch it live in chat. What worked on a site is kept as a site skill.
 */
object WebAgent {
    data class Outcome(val ok: Boolean, val text: String, val needsYou: String = "", val files: List<String> = emptyList())

    private const val RULES = "[[group]] You drive a web browser for one person. Each turn you see the page and pick ONE next step. " +
        "Reply with JSON only: {\"do\":\"open|search|click|type|select|scroll|back|download|read|done|stop\",\"id\":0,\"text\":\"\",\"url\":\"\",\"submit\":false,\"answer\":\"\",\"why\":\"\"}. " +
        "Rules: never type passwords, card numbers or codes; never buy, pay, post publicly, send messages or accept terms; when the page needs a sign-in, a human check or a payment, use stop with why. " +
        "Only download files that are free and legal to download. Use done with the full answer when the goal is met."

    suspend fun run(container: AppContainer, goal: String, start: String = "", tab: String = "atlas", maxSteps: Int = 18): Outcome {
        val c = container.appContext
        if (!Gecko.supported()) return Outcome(false, "Atlas's browser can't run on this phone.")
        if (NetRoute.shouldAutoOn(c) && !NetRoute.torOn) runCatching { NetRoute.on(c) }
        val first = start.ifBlank { "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(goal, "UTF-8") }
        if (!Gecko.open(c, first, tab)) return Outcome(false, "The browser couldn't open that page.")
        val history = JSONArray()
        val files = mutableListOf<String>()
        Gecko.show(tab, first, "Starting")
        try {
            for (step in 1..maxSteps) {
                val page = Gecko.snapshot(c, tab)
                val url = page.optString("url")
                val host = runCatching { URL(url).host.removePrefix("www.") }.getOrDefault("")
                Gecko.show(tab, url, "Step $step")
                when {
                    page.optBoolean("check") -> return stop(c, goal, "a human check on $host", tab)
                    page.optBoolean("payment") -> return stop(c, goal, "a payment page on $host", tab)
                }
                val skill = SiteSkills.hint(c, host)
                val items = page.optJSONArray("items") ?: JSONArray()
                val list = (0 until minOf(items.length(), 120)).joinToString("\n") { i ->
                    val it = items.getJSONObject(i)
                    "[${it.optInt("id")}] ${it.optString("tag")}${it.optString("type").let { t -> if (t.isNotBlank()) ":$t" else "" }} \"${it.optString("text")}\"" +
                        it.optString("href").let { h -> if (h.isNotBlank() && h.length < 160) " → $h" else "" }
                }
                val prompt = buildString {
                    append("Goal: $goal\n")
                    if (skill.isNotBlank()) append("What worked on this site before: $skill\n")
                    append("Steps so far: ${history.toString().takeLast(1800)}\n\n")
                    append("Page: ${page.optString("title")} ($url)\n")
                    if (page.optBoolean("password")) append("This page asks for a password.\n")
                    append("Things on the page:\n$list\n\nPage text:\n${page.optString("text").take(3500)}")
                }
                val raw = Growth.quietly { com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, RULES, 400) }
                val a = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(raw)) }.getOrElse { JSONObject().put("do", "scroll") }
                history.put(JSONObject().put("do", a.optString("do")).put("id", a.optInt("id")).put("text", a.optString("text").take(60)).put("why", a.optString("why").take(80)))
                when (a.optString("do")) {
                    "done" -> {
                        SiteSkills.learn(c, host, goal, history)
                        Vault.of(c).let { v -> v.link(v.touch("site", host), v.touch("did", "Web: " + goal.take(80), a.optString("answer").take(600)), "used") }
                        return Outcome(true, a.optString("answer").ifBlank { "Done." }, files = files)
                    }
                    "stop" -> return stop(c, goal, a.optString("why").ifBlank { "a step only you can take" }, tab)
                    "open" -> Gecko.open(c, a.optString("url"), tab)
                    "search" -> Gecko.open(c, "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(a.optString("text"), "UTF-8"), tab)
                    "back" -> Gecko.back(c, tab)
                    "scroll" -> Gecko.ask(c, JSONObject().put("do", "scroll").put("dy", 800), tab)
                    "read" -> { /* the next snapshot reads the page */ }
                    "download" -> {
                        val link = a.optString("url").ifBlank { (0 until items.length()).map { items.getJSONObject(it) }.firstOrNull { it.optInt("id") == a.optInt("id") }?.optString("href").orEmpty() }
                        if (link.isNotBlank()) {
                            val j = Downloads.fetch(c, link)
                            history.put(JSONObject().put("downloaded", j.name).put("state", j.state))
                            if (j.state == "done") files += j.path
                        }
                    }
                    "click" -> { Gecko.ask(c, JSONObject().put("do", "click").put("id", a.optInt("id")), tab); kotlinx.coroutines.delay(1500) }
                    "type" -> {
                        val target = (0 until items.length()).map { items.getJSONObject(it) }.firstOrNull { it.optInt("id") == a.optInt("id") }
                        if (target?.optString("type") == "password") return stop(c, goal, "a sign-in on $host", tab)
                        Gecko.ask(c, JSONObject().put("do", "type").put("id", a.optInt("id")).put("text", a.optString("text")).put("submit", a.optBoolean("submit")), tab)
                        if (a.optBoolean("submit")) kotlinx.coroutines.delay(2000)
                    }
                    "select" -> Gecko.ask(c, JSONObject().put("do", "select").put("id", a.optInt("id")).put("text", a.optString("text")), tab)
                }
            }
            Growth.gap(c, "web: " + goal.take(120), "ran out of steps")
            return Outcome(false, "I took ${maxSteps} steps and didn't finish. You can watch where I got to.", needsYou = "living/browser")
        } finally {
            Gecko.hide()
        }
    }

    private fun stop(c: Context, goal: String, why: String, tab: String): Outcome {
        Vault.of(c).log("web", "Stopped at $why: ${goal.take(100)}")
        return Outcome(false, "I stopped at $why. That step is yours: open the live browser, do it, then tell me to carry on. [open:living/browser?tab=$tab]", needsYou = why)
    }

    /** The web swarm: each teammate gets its own tab and its own part of the job, all at once. */
    suspend fun swarm(container: AppContainer, goal: String, parts: List<String>): String = kotlinx.coroutines.coroutineScope {
        val jobs = parts.take(4).mapIndexed { i, p -> async { p to run(container, "$p (part of: $goal)", tab = "mate$i", maxSteps = 12) } }
        val done = jobs.map { it.await() }
        parts.indices.take(4).forEach { Gecko.close("mate$it") }
        done.joinToString("\n\n") { (p, o) -> "$p: " + o.text.take(700) }
    }
}

/** What worked on each site, learnt from Atlas's own successful runs, used as a hint next time. */
object SiteSkills {
    fun learn(c: Context, host: String, goal: String, steps: JSONArray) = runCatching {
        if (host.isBlank()) return@runCatching
        val plain = (0 until steps.length()).mapNotNull { i -> steps.optJSONObject(i)?.let { s -> s.optString("do") + (s.optString("why").let { w -> if (w.isNotBlank()) " ($w)" else "" }) } }
            .joinToString(" → ").take(500)
        Vault.of(c).touch("skill", "site:$host", "To ${goal.take(80)}: $plain")
    }

    fun hint(c: Context, host: String): String = runCatching { Vault.of(c).find("skill", "site:$host")?.body?.takeLast(600).orEmpty() }.getOrDefault("")

    fun list(c: Context): String = Vault.of(c).ofKind("skill", 100).filter { it.name.startsWith("site:") }.joinToString("\n") { "- ${it.name.removePrefix("site:")}: ${it.body.lines().lastOrNull().orEmpty().take(120)}" }
        .ifBlank { "No site skills yet. Atlas learns one each time it finishes a job on a site." }
}
