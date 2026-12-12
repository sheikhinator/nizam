package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.Crew
import com.nizam.app.feature.hq.Hq
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * The HQ upgrade: a swarm of mixed minds. Each teammate thinks with a different AI (Gemini, Groq, Astra,
 * OpenRouter, the phone's own model), so they genuinely disagree and catch each other's mistakes.
 * Atlas calls the team itself for any big job and picks how the meeting runs. Teammates use the browser,
 * downloads, the shield and the engines like Atlas does.
 */
object Team {
    private fun p(c: Context) = c.getSharedPreferences("living_team", 0)

    /** The distinct minds this phone can use right now, as short names. */
    suspend fun minds(container: AppContainer): List<String> {
        val eps = runCatching { com.nizam.app.net.Router.endpoints(container.settingsRepository, container.appContext) }.getOrDefault(emptyList())
        val out = LinkedHashSet<String>()
        eps.forEach { e ->
            val k = when {
                e.kind == "LOCAL" -> "local"
                e.name.contains("astra", true) || e.model.contains("astra", true) -> "astra"
                e.url.contains("groq", true) -> "groq"
                e.name.contains("gemini", true) || e.kind == "GEMINI" -> "gemini"
                e.url.contains("openrouter", true) -> "openrouter"
                e.kind == "FOLAX" -> ""
                else -> e.name.lowercase().substringBefore(' ')
            }
            if (k.isNotBlank()) out += k
        }
        val list = out.toList()
        p(container.appContext).edit().putString("minds", list.joinToString(",")).apply()
        return list
    }

    /** The mind a teammate thinks with: spread across what's available, the same one each time. */
    fun mindFor(c: Context, agentId: String): String? {
        val list = p(c).getString("minds", "").orEmpty().split(',').filter { it.isNotBlank() && it != "local" }
        if (list.size < 2) return null
        return list[Math.floorMod(agentId.hashCode(), list.size)]
    }

    /** How the meeting should run, from the kind of job. */
    fun pattern(goal: String): Hq.Pattern {
        val g = goal.lowercase()
        val id = when {
            Regex("risk|scam|safe|attack|weak|security").containsMatchIn(g) -> "redblue"
            Regex("should i|decide|choose|which|compare|vs|better").containsMatchIn(g) -> "debate"
            Regex("each of|every|all of these|list of|for each|\\d+ (items|files|people|products)").containsMatchIn(g) -> "split"
            Regex("review|feedback|check my|critique|audit").containsMatchIn(g) -> "panel"
            else -> "lead"
        }
        return Hq.PATTERNS.firstOrNull { it.id == id } ?: Hq.PATTERNS.first()
    }

    /** Atlas calls the team for a big job. Returns a line for the chat with the live team view. */
    suspend fun call(container: AppContainer, goal: String, style: String = ""): String {
        val c = container.appContext
        val ms = minds(container)
        val pat = Hq.PATTERNS.firstOrNull { it.id == style } ?: pattern(goal)
        val members = Crew.agents(c).map { it.id }.filter { it != "lead" }.take(6)
        val tools = "\nEveryone may use Atlas's powers through use_atlas: web_agent (its own browser), download, research_deep, engine, scan_file."
        Hq.startMeeting(container, pat, members, goal + tools)
        Vault.of(c).log("team", "${pat.name}: ${goal.take(120)}")
        val mixed = if (ms.size > 1) " Each teammate thinks with a different AI (${ms.filter { it != "local" }.joinToString()})." else ""
        return "Your team is meeting as a ${pat.name.lowercase()} on this.$mixed Watch them live. [open:hq]"
    }

    /** A quick mixed-minds round without a meeting: each mind answers, then the answers are merged. */
    suspend fun round(container: AppContainer, question: String): String = coroutineScope {
        val ms = minds(container).filter { it != "local" }.take(3).ifEmpty { listOf("") }
        val answers = ms.map { m -> async { m to runCatching {
            withContext(com.nizam.app.net.Router.prefer.asContextElement(m.ifBlank { null })) {
                com.nizam.app.net.Ai.generate(container.settingsRepository, question, "[[group]] Answer carefully and briefly.", 700)
            } }.getOrDefault("") } }.map { it.await() }.filter { it.second.isNotBlank() }
        if (answers.size <= 1) return@coroutineScope answers.firstOrNull()?.second.orEmpty()
        com.nizam.app.net.Ai.generate(container.settingsRepository,
            "Question: $question\n\n" + answers.joinToString("\n\n") { (m, a) -> "Answer from $m:\n${a.take(1500)}" } +
                "\n\nMerge these into one best answer. Where they disagree, say which is right and why in one line.", "[[group]]", 900)
    }
}
