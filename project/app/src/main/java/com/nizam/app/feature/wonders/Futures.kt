package com.nizam.app.feature.wonders

import com.nizam.app.AppContainer
import com.nizam.app.feature.wonders.WonderStore.aiJson
import com.nizam.app.feature.wonders.WonderStore.card
import com.nizam.app.feature.wonders.WonderStore.text
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

/** Big decisions: the future simulator (five years down each path) and the council (several Atlas minds debate, then vote). */
object Futures {
    private const val SYS = "[[group]] You help one person think through a real decision. Be concrete, honest about uncertainty, and never invent facts about him; say when you're guessing."

    suspend fun simulate(container: AppContainer, decision: String): String {
        val about = runCatching { com.nizam.app.feature.agent.Snapshot.of(container) }.getOrDefault("").take(3500)
        val j = aiJson(container, "His decision: $decision\nWhat Atlas knows about his life (money in PKR):\n$about\n\n" +
            "Simulate the next 5 years down each realistic path (2 or 3 paths). For each year give money (net position change, short, e.g. \"+Rs 1.2M\"), " +
            "time (free hours a week), stress (0-10) and one line of what that year is like. JSON: {\"paths\": [{\"name\":..., \"years\": [{\"y\":1, \"money\":..., " +
            "\"time\":..., \"stress\":0, \"note\":...}], \"best_case\":..., \"worst_case\":...}], \"guesses\": what you assumed, \"lean\": which path fits what he values and why, one sentence}",
            SYS, 2200, quiet = false) ?: return WonderStore.NO_AI
        val paths = j.optJSONArray("paths") ?: return "The simulation didn't come out right. Ask me again with a bit more detail."
        val blocks = mutableListOf<JSONObject>()
        for (i in 0 until minOf(paths.length(), 3)) {
            val p = paths.optJSONObject(i) ?: continue
            val yrs = p.optJSONArray("years") ?: JSONArray()
            val rows = JSONArray()
            for (k in 0 until minOf(yrs.length(), 5)) yrs.optJSONObject(k)?.let { y ->
                rows.put(JSONArray().put("Y${y.optInt("y", k + 1)}").put(y.optString("money")).put(y.optString("time")).put("${y.optInt("stress")}/10"))
            }
            blocks += text("**${p.optString("name")}**")
            blocks += JSONObject().put("t", "table").put("head", JSONArray().put("Year").put("Money").put("Free time").put("Stress")).put("rows", rows)
            blocks += JSONObject().put("t", "bars").put("items", JSONArray().apply {
                for (k in 0 until minOf(yrs.length(), 5)) yrs.optJSONObject(k)?.let { y -> put(JSONObject().put("label", "Stress Y${k + 1}").put("value", y.optInt("stress")).put("max", 10)) }
            })
            blocks += text("Best case: ${p.optString("best_case")}\nWorst case: ${p.optString("worst_case")}")
        }
        blocks += text("I assumed: ${j.optString("guesses")}")
        blocks += text(j.optString("lean"))
        card("Your next 5 years: ${decision.take(50)}", *blocks.toTypedArray())
        WonderStore.add(container.appContext, "futures", JSONObject().put("q", decision.take(200)).put("lean", j.optString("lean").take(300)))
        return ""
    }

    private data class Seat(val id: String, val name: String, val voice: String)
    private val SEATS = listOf(
        Seat("strategist", "The Strategist", "cold logic, numbers, leverage, opportunity cost"),
        Seat("guardian", "The Guardian", "risk, safety, money buffers, what could go wrong"),
        Seat("heart", "The Heart", "relationships, his wife and family, how it will feel, his values and faith"),
        Seat("rebel", "The Rebel", "contrarian, bold, argues against whatever looks obvious"),
        Seat("elder", "The Elder", "the long view, ten years out, who he becomes, regret"),
    )

    suspend fun council(container: AppContainer, question: String): String = coroutineScope {
        val about = runCatching { com.nizam.app.feature.agent.Snapshot.of(container) }.getOrDefault("").take(2500)
        val first = SEATS.map { s ->
            async {
                s to (aiJson(container, "You are ${s.name}, one of five Atlas minds on his council. Your lens: ${s.voice}.\nQuestion: $question\nWhat Atlas knows of him:\n$about\n\n" +
                    "Give your opening argument. JSON: {\"argue\": 2-3 sentences, \"lean\": a short answer}", SYS, 300, quiet = false) ?: JSONObject())
            }
        }.awaitAll()
        if (first.all { it.second.optString("argue").isBlank() }) return@coroutineScope WonderStore.NO_AI
        val table = first.joinToString("\n") { (s, j) -> "${s.name}: ${j.optString("argue")} (leans: ${j.optString("lean")})" }
        val votes = SEATS.map { s ->
            async {
                s to (aiJson(container, "You are ${s.name} (${s.voice}) on his council. Question: $question\nThe debate so far:\n$table\n\n" +
                    "Reply to the strongest point against you in one sentence, then vote. JSON: {\"rebut\": one sentence, \"vote\": your answer in 1-4 words, \"sure\": 0..1}", SYS, 220, quiet = false) ?: JSONObject())
            }
        }.awaitAll()
        val tally = votes.groupBy { it.second.optString("vote").lowercase().trim().trimEnd('.') }.filterKeys { it.isNotBlank() }
            .mapValues { it.value.size }.entries.sortedByDescending { it.value }
        val blocks = mutableListOf<JSONObject>()
        first.forEach { (s, j) -> blocks += text("**${s.name}:** ${j.optString("argue")}") }
        blocks += JSONObject().put("t", "divider")
        votes.forEach { (s, j) -> blocks += text("**${s.name}** votes **${j.optString("vote")}**. ${j.optString("rebut")}") }
        blocks += JSONObject().put("t", "bars").put("items", JSONArray().apply { tally.forEach { put(JSONObject().put("label", it.key.take(24)).put("value", it.value).put("max", SEATS.size)) } })
        val win = tally.firstOrNull()
        blocks += text(if (win == null) "No clear vote." else if (win.value >= 3) "The council's answer: **${win.key}** (${win.value} of 5). It's still your call."
            else "Split council: **${win.key}** leads with ${win.value} of 5. This one really is yours to weigh.")
        card("The council: ${question.take(60)}", *blocks.toTypedArray())
        WonderStore.add(container.appContext, "councils", JSONObject().put("q", question.take(200)).put("win", win?.key.orEmpty()))
        ""
    }
}
