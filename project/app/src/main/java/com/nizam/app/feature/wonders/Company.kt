package com.nizam.app.feature.wonders

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.sentience.MindStore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atlas runs a small company of AI workers: a researcher, a writer, a designer and a coder.
 * Atlas is the boss. Each night the boss picks one job from his missions and goals (or one he gives with
 * "company: ..."), the workers each do their part, and the finished piece lands in the morning.
 * Workers only read the web and write files inside Atlas. They never post, buy, send or talk to anyone.
 */
object Company {
    data class Worker(val name: String, val role: String, val emoji: String)
    val staff = listOf(
        Worker("Noor", "Researcher: finds facts on the web and checks them", "🔎"),
        Worker("Faraz", "Writer: turns findings into a clear piece in plain words", "✍️"),
        Worker("Mahi", "Designer: makes it a clean one-page site", "🎨"),
        Worker("Zayn", "Coder: adds a small working tool or calculator when it helps", "⚙️"),
    )

    fun give(c: Context, job: String): String {
        WonderStore.add(c, "company_jobs", JSONObject().put("x", job.trim().take(300)).put("at", System.currentTimeMillis()).put("done", false))
        return "Noted for the company: \"${job.trim().take(120)}\". The team works on it tonight and I'll bring you what they made in the morning. Say \"company work now\" if you'd like them to start now."
    }

    private fun nextJob(c: Context, container: AppContainer): String? {
        WonderStore.lines(c, "company_jobs", 30).firstOrNull { !it.optBoolean("done") }?.let { return it.optString("x") }
        MindStore.lines(c, "missions", 10).lastOrNull { !it.optBoolean("done") }?.optString("x")?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    /** One full piece of work by the team. */
    suspend fun work(container: AppContainer, forced: String? = null): String {
        val c = container.appContext
        val job = forced ?: nextJob(c, container) ?: run {
            val idea = WonderStore.ai(container, "Recent chat:\n${WonderStore.recentChat(30, 72)}",
                "You are the boss of a tiny AI company working for one person. Pick ONE useful piece of work the team could finish tonight that would help him (research, a guide, a comparison, a tool). One line, no preamble.", 120)
            idea?.trim() ?: return WonderStore.NO_AI
        }
        val plan = WonderStore.aiJson(container, "Job: $job",
            "You are Atlas, boss of a 4-person AI team (researcher, writer, designer, coder). Return {\"title\":\"\",\"search\":\"web search query\",\"brief\":\"what the finished piece must do for him\",\"tool\":\"a small in-page tool if useful, else empty\"}", 400) ?: return WonderStore.NO_AI
        val facts = runCatching { com.nizam.app.net.WebSearch.gather(plan.optString("search", job), 3, 2500) }.getOrNull().orEmpty().take(9000)
        val research = WonderStore.ai(container, "Job: $job\nSources:\n$facts", "You are Noor, a careful researcher. List the 8 to 12 most useful, checked facts with where each came from. Mark anything uncertain.", 900) ?: ""
        val (writing, toolJs) = coroutineScope {
            val w = async { WonderStore.ai(container, "Brief: ${plan.optString("brief")}\nResearch:\n$research", "You are Faraz, a writer. Write the piece in plain words with short sections and headings (markdown). Only use the research.", 1400) ?: "" }
            val t = async {
                val tool = plan.optString("tool"); if (tool.isBlank()) "" else
                    WonderStore.ai(container, "Tool: $tool\nContext: $job", "You are Zayn, a coder. Write a small self-contained HTML <div> with inline <script> for this tool. No external links or network calls. Output only the HTML.", 1200) ?: ""
            }
            w.await() to t.await()
        }
        val page = WonderStore.ai(container, "Title: ${plan.optString("title")}\nArticle (markdown):\n$writing\nTool HTML to embed as-is:\n${toolJs.take(6000)}",
            "You are Mahi, a designer. Turn this into ONE complete, beautiful, mobile-friendly HTML page with inline CSS in a warm cream and charcoal style. Keep the text, embed the tool block unchanged. No external resources. Output only HTML.", 3500) ?: return "The team got stuck on the design step. I'll try again tonight."
        val html = page.substringAfter("```html").substringBefore("```").let { if (it.contains("<html", true)) it else page }
        val slug = WonderStore.slug(plan.optString("title", job))
        val f = File(WonderStore.sub(c, "site/company"), "$slug.html").apply { writeText(html) }
        WonderStore.lines(c, "company_jobs", 30).let { all -> WonderStore.rewrite(c, "company_jobs", all.map { if (it.optString("x") == job) it.put("done", true) else it }) }
        WonderStore.add(c, "company_done", JSONObject().put("title", plan.optString("title", job)).put("job", job).put("file", f.name).put("at", System.currentTimeMillis()))
        WonderStore.log(c, "company", "Team finished: ${plan.optString("title")}")
        WonderStore.card("The team made: ${plan.optString("title", job)}",
            WonderStore.text("${staff[0].emoji} Noor researched it, ${staff[1].emoji} Faraz wrote it, ${staff[3].emoji} Zayn " + (if (toolJs.isBlank()) "checked it" else "built a small tool into it") + ", ${staff[2].emoji} Mahi designed it."),
            WonderStore.wonder("html", JSONObject().put("path", f.absolutePath).put("h", 420)),
            WonderStore.chips("company report", "open the doorway"))
        return "Done: **${plan.optString("title", job)}**."
    }

    fun report(c: Context) {
        val done = WonderStore.lines(c, "company_done", 20)
        val open = WonderStore.lines(c, "company_jobs", 30).filter { !it.optBoolean("done") }
        WonderStore.card("Atlas & Co. · company report",
            WonderStore.text(staff.joinToString("\n") { "${it.emoji} **${it.name}**, ${it.role}" }),
            JSONObject().put("t", "list").put("items", JSONArray(done.takeLast(8).reversed().map { "✓ " + it.optString("title") }.ifEmpty { listOf("Nothing finished yet. The team works overnight.") })),
            WonderStore.text(if (open.isEmpty()) "No jobs waiting. Give one with \"company: …\"." else "Waiting: " + open.joinToString("; ") { it.optString("x").take(60) }),
            WonderStore.chips("company work now", "company: compare the best supply chain certifications for me"))
    }
}
