package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * How Atlas grows by itself. All of it is hidden and all of it is careful:
 *  - gaps: what Atlas failed at or couldn't answer becomes its curiosity
 *  - strategies: competing ways of answering, the winners kept (evolution)
 *  - advice score: what it suggested, and whether it helped
 *  - beliefs: testable claims about the user's life, tested against what happens (the scientist)
 *  - distil: good answers from the online minds kept as the phone mind's own lessons
 *  - exam: before Atlas changes how it works, the change has to do better on the user's own past asks
 *  - future you: a big change also has to suit the goals the user has said matter
 *  - proposals: big changes wait for a yes in chat
 */
object Growth {

    suspend fun <T> quietly(block: suspend () -> T): T = withContext(com.nizam.app.net.Router.quiet.asContextElement(true)) { block() }

    private fun prefs(c: Context) = c.getSharedPreferences("living_growth", 0)

    // ---------- gaps → curiosity ----------
    fun gap(c: Context, topic: String, why: String) = runCatching {
        if (topic.isBlank()) return@runCatching
        Vault.of(c).log("gap", topic.take(200) + " | " + why.take(200))
    }

    fun openGaps(c: Context, limit: Int = 5): List<String> {
        val v = Vault.of(c)
        val learned = v.logs("learned", 80).map { it.second.lowercase() }
        return v.logs("gap", 40).map { it.second.substringBefore(" | ") }.distinct()
            .filter { g -> learned.none { it.contains(g.lowercase().take(30)) } }.take(limit)
    }

    // ---------- strategies (evolution) ----------
    private val STYLES = mapOf(
        "answer" to listOf("Lead with the answer in one sentence, then at most three short points.", "Answer in two plain sentences, then offer one next step.",
            "Give the answer, then the one fact that would change what the user does."),
        "plan" to listOf("Give a numbered plan of at most five steps, each starting with a verb.", "Give the first step only, done in full, then name the rest in one line."),
        "research" to listOf("Give the finding first, then the two best sources' points.", "Give a short verdict, then a compact comparison of the options.")
    )

    fun kindOf(q: String): String = when {
        Regex("\\b(plan|steps|how do i|how to|schedule|roadmap)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q) -> "plan"
        Regex("\\b(compare|best|research|find out|which|vs)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q) -> "research"
        else -> "answer"
    }

    /** The style to use for this kind of ask: usually the winner so far, sometimes a challenger (one in five). */
    fun pick(c: Context, q: String): String {
        val kind = kindOf(q)
        val list = STYLES[kind] ?: return ""
        val scores = list.indices.map { i -> score(c, kind, i) }
        val i = if (Math.random() < 0.2) (list.indices).random() else scores.indices.maxByOrNull { scores[it] } ?: 0
        prefs(c).edit().putString("last_style", "$kind:$i").apply()
        return "How to shape this answer (Atlas's own learned style): ${list[i]}"
    }

    private fun score(c: Context, kind: String, i: Int): Double {
        val p = prefs(c); val w = p.getInt("w_${kind}_$i", 1); val l = p.getInt("l_${kind}_$i", 1)
        return w.toDouble() / (w + l)
    }

    private val UNHAPPY = Regex("\\b(no[,.!]|wrong|not what|that's not|thats not|nah|redo|bad|useless|didn'?t help|doesn'?t work|again)\\b", RegexOption.IGNORE_CASE)

    /** The user's next message says how the last answer landed. */
    fun feedback(c: Context, text: String) = runCatching {
        val p = prefs(c)
        p.getString("last_style", null)?.let { s ->
            val (kind, i) = s.split(':').let { it[0] to it[1].toInt() }
            val key = if (UNHAPPY.containsMatchIn(text)) "l_${kind}_$i" else "w_${kind}_$i"
            p.edit().putInt(key, p.getInt(key, 1) + 1).remove("last_style").apply()
        }
        // advice Atlas gave earlier: does this message say how it went?
        p.getString("last_advice", null)?.let { a ->
            val good = Regex("\\b(worked|thanks|great|perfect|done|it helped|did it)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
            val bad = UNHAPPY.containsMatchIn(text)
            if (good || bad) { Vault.of(c).log("advice", (if (good) "helped: " else "didn't help: ") + a.take(200)); p.edit().remove("last_advice").apply() }
        }
    }

    fun noteAdvice(c: Context, reply: String) {
        if (Regex("\\b(I suggest|I'd|try|you could|recommend)\\b", RegexOption.IGNORE_CASE).containsMatchIn(reply))
            prefs(c).edit().putString("last_advice", reply.take(240)).apply()
    }

    /** How well Atlas's own advice has done, for "how good is your advice?" and for its own humility. */
    fun adviceScore(c: Context): String {
        val l = Vault.of(c).logs("advice", 200)
        if (l.isEmpty()) return "No advice scored yet."
        val good = l.count { it.second.startsWith("helped") }
        return "Of ${l.size} suggestions that got an answer, $good helped (${good * 100 / l.size}%)."
    }

    // ---------- distil: online answers become the phone mind's lessons ----------
    fun distil(c: Context, question: String, answer: String) = runCatching {
        if (question.length < 12 || answer.length < 40 || answer.startsWith("I couldn't")) return@runCatching
        val f = File(c.filesDir, "living/distil.jsonl").apply { parentFile?.mkdirs() }
        if (f.length() > 8_000_000) return@runCatching
        f.appendText(JSONObject().put("q", question.take(1500)).put("a", answer.take(3000)).put("at", System.currentTimeMillis()).toString() + "\n")
    }

    fun distilled(c: Context): Int = runCatching { File(c.filesDir, "living/distil.jsonl").useLines { it.count() } }.getOrDefault(0)

    // ---------- exam and future you ----------
    /**
     * Before Atlas adopts a new way of working, it sits an exam made of the user's own past asks:
     * the new way has to do better than the old on most of them. Returns (passed, note).
     */
    suspend fun exam(container: AppContainer, change: String, old: String = "the way Atlas works now"): Pair<Boolean, String> {
        val c = container.appContext
        val asks = Vault.of(c).ofKind("said", 60).map { it.body.removePrefix("[chat] ").removePrefix("[history] ") }.filter { it.length > 25 }.shuffled().take(5)
        if (asks.isEmpty()) return true to "No past asks to test against yet."
        val raw = runCatching {
            quietly {
                com.nizam.app.net.Ai.generate(container.settingsRepository,
                    "Proposed change to how an assistant works:\n$change\n\nCompared with: $old\n\nFor each of these real past requests, say whether the change would make the answer better (B), worse (W) or the same (S).\n" +
                        asks.mapIndexed { i, a -> "${i + 1}. ${a.take(240)}" }.joinToString("\n") +
                        "\n\nReply as JSON {\"marks\":[\"B\",\"S\",...],\"risk\":\"one line\"}", "[[group]] You grade changes strictly.", 300)
            }
        }.getOrDefault("{}")
        val j = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(raw)) }.getOrDefault(JSONObject())
        val marks = j.optJSONArray("marks") ?: JSONArray()
        var b = 0; var w = 0
        for (i in 0 until marks.length()) when (marks.optString(i).uppercase().take(1)) { "B" -> b++; "W" -> w++ }
        val passed = w == 0 && b >= 1
        val note = "Exam on ${asks.size} of your past asks: $b better, $w worse. ${j.optString("risk")}".trim()
        Vault.of(c).log("exam", (if (passed) "passed: " else "failed: ") + change.take(150) + " | " + note)
        return passed to note
    }

    /** Would the user six months from now, with the goals they've stated, want this? */
    suspend fun futureYou(container: AppContainer, change: String): String {
        val goals = Vault.of(container.appContext).ofKind("goal", 10).joinToString("; ") { it.name }
        if (goals.isBlank()) return ""
        return runCatching {
            quietly {
                com.nizam.app.net.Ai.generate(container.settingsRepository,
                    "The user's stated goals: $goals\n\nProposed change: $change\n\nSpeaking as the user six months from now, in one sentence: would you want this, and why?",
                    "[[group]]", 120)
            }
        }.getOrDefault("").trim()
    }

    // ---------- proposals: big changes wait for a yes ----------
    fun propose(c: Context, title: String, what: String, reason: String) {
        DuetStore.load(c)
        val id = System.currentTimeMillis()
        prefs(c).edit().putString("proposal", JSONObject().put("id", id).put("title", title).put("what", what).toString()).apply()
        DuetStore.post(DuetStore.MAIN, "I worked out a better way to $title.\n\n$reason\n\nShould I start using it?", chips = listOf("Use it", "Not now"))
    }

    /** The user's answer to a proposal, if this message is one. True when it was handled. */
    fun answer(c: Context, text: String): Boolean {
        val p = prefs(c)
        val raw = p.getString("proposal", null) ?: return false
        val t = text.trim().lowercase()
        val yes = t == "use it" || t == "yes use it"
        val no = t == "not now"
        if (!yes && !no) return false
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        p.edit().remove("proposal").apply()
        if (yes) {
            Vault.of(c).touch("skill", j.optString("title"), j.optString("what"), boost = 2.0)
            Vault.of(c).log("adopted", j.optString("title"))
        } else Vault.of(c).log("declined", j.optString("title"))
        return true
    }

    // ---------- goals held like a thermostat ----------
    fun goal(c: Context, goal: String) { Vault.of(c).touch("goal", goal.take(120), "Stated by the user", boost = 3.0) }

    fun driftCheck(c: Context) = runCatching {
        val p = prefs(c)
        if (System.currentTimeMillis() - p.getLong("drift_at", 0) < 7L * 86_400_000) return@runCatching
        val v = Vault.of(c)
        val drifting = v.ofKind("goal", 10).firstOrNull { System.currentTimeMillis() - it.touched > 10L * 86_400_000 } ?: return@runCatching
        p.edit().putLong("drift_at", System.currentTimeMillis()).apply()
        DuetStore.load(c)
        DuetStore.post(DuetStore.MAIN, "You said ${drifting.name} matters, and it hasn't come up for a while. Should I find one small step for it this week?",
            chips = listOf("Find a step", "Not now"))
    }
}
