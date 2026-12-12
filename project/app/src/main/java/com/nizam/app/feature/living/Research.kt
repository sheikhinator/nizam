package com.nizam.app.feature.living

import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Deep research: Atlas splits a question into parts, reads many sources for each (with its browser when a page
 * needs it), has its mixed-minds team check the findings, and writes a report where every claim carries a receipt
 * (the source it came from). The slow track keeps improving a quick answer in the background.
 */
object Research {
    data class Report(val title: String, val text: String, val sources: List<String>, val file: File?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun deep(container: AppContainer, question: String, depth: Int = 5): Report {
        val c = container.appContext
        val planRaw = Growth.quietly {
            com.nizam.app.net.Ai.generate(container.settingsRepository, "Question: $question\n\nSplit it into $depth web searches that together answer it well. JSON {\"title\":\"\",\"searches\":[\"\"]}", "[[group]]", 300)
        }
        val plan = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(planRaw)) }.getOrDefault(JSONObject())
        val searches = plan.optJSONArray("searches")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty().ifEmpty { listOf(question) }
        val sources = mutableListOf<String>()
        val notes = coroutineScope {
            searches.take(depth).map { s -> async(Dispatchers.IO) {
                val hits = runCatching { com.nizam.app.net.WebSearch.search(s, 4) }.getOrDefault(emptyList())
                val pages = hits.take(3).mapNotNull { h ->
                    val body = runCatching { kotlinx.coroutines.withTimeout(15_000) { com.nizam.app.feature.memory.Readable.fetch(h.url).second } }.getOrDefault("")
                    val text = (if (body.length > 200) body.take(3000) else null)
                        ?: (if (Gecko.supported()) ("r" + Math.floorMod(h.url.hashCode(), 100000)).let { t -> Gecko.read(c, h.url, t).also { Gecko.close(t) } }?.take(3000) else null)
                        ?: h.snippet.takeIf { it.isNotBlank() }
                    text?.let { h.url to it }
                }
                s to pages
            } }.map { it.await() }
        }
        val block = StringBuilder()
        notes.forEach { (s, pages) ->
            block.append("## $s\n")
            pages.forEach { (u, t) -> if (u !in sources) sources += u; block.append("[${sources.indexOf(u) + 1}] ${t.take(2500)}\n") }
        }
        val draft = com.nizam.app.net.Ai.generate(container.settingsRepository,
            "Question: $question\n\nNotes, numbered by source:\n${block.toString().take(30000)}\n\n" +
                "Write a clear report: the answer first, then the findings. After every claim put its source number in brackets like [2]. " +
                "Say plainly where sources disagree or where nothing reliable was found. No claim without a number.",
            "[[group]] You are a careful researcher.", 2500)
        // the second mind checks the first: receipts that don't match their source are flagged
        val checked = runCatching {
            val check = Team.round(container, "Check this report against its notes. List any claim whose [number] doesn't support it, or reply ALL GOOD.\n\nReport:\n${draft.take(6000)}\n\nNotes:\n${block.toString().take(12000)}")
            if (check.contains("ALL GOOD", true)) draft else draft + "\n\nChecked by a second mind: " + check.take(800)
        }.getOrDefault(draft)
        val title = plan.optString("title").ifBlank { question.take(60) }
        val text = checked + "\n\nSources:\n" + sources.mapIndexed { i, u -> "[${i + 1}] $u" }.joinToString("\n")
        val f = runCatching { File(c.filesDir, "living/research").apply { mkdirs() }.let { d -> File(d, title.replace(Regex("[^\\w ]"), "").take(50).trim().replace(' ', '-') + ".md").apply { writeText("# $title\n\n$text") } } }.getOrNull()
        Vault.of(c).let { v -> v.touch("learned", "Research: " + title.take(100), checked.take(2500), 1.5); v.log("receipt", "$title: ${sources.size} sources") }
        Growth.distil(c, question, checked)
        return Report(title, text, sources, f)
    }

    /** The slow track: a quick answer now, a better one later when the deep work finishes and says something new. */
    fun slowTrack(container: AppContainer, question: String, quick: String) {
        scope.launch {
            val r = runCatching { deep(container, question, 4) }.getOrNull() ?: return@launch
            val differs = runCatching {
                Growth.quietly { com.nizam.app.net.Ai.generate(container.settingsRepository, "Quick answer:\n${quick.take(1500)}\n\nResearched answer:\n${r.text.take(3000)}\n\nDoes the researched answer change or add something important? Reply NO or one sentence saying what.", "[[group]]", 120) }
            }.getOrDefault("NO").trim()
            if (!differs.startsWith("NO", true)) {
                DuetStore.load(container.appContext)
                DuetStore.post(DuetStore.MAIN, "I looked deeper into \"${question.take(80)}\". $differs\n\n" + r.text.take(1800))
            }
        }
    }
}
