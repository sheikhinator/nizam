package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * The living brain, as the rest of Atlas sees it. Hidden: there are no pages for it.
 *
 *  - ingest(): everything said and done goes in, split into the things it mentions, linked to each other and to the day
 *  - recall(): before an answer, a walk along the links from what the question names, so the answer knows what Atlas knows
 *  - think(): the mind picker. Private work stays on the phone's own model; the rest goes online, with only the slice it needs
 *  - foldIn(): the first time, the old memories (chat history, repos, connected tools) fold in. Nothing is deleted
 */
object Living {

    private val PERSON_CUE = Regex("\\b(?:my (?:friend|brother|sister|mother|mom|mum|father|dad|wife|husband|boss|manager|colleague|cousin|uncle|aunt|son|daughter)|with|call|text|meet|met|tell|ask|from|to) ([A-Z][a-z]{2,}(?: [A-Z][a-z]{2,})?)")
    private val PLACE_CUE = Regex("\\b(?:in|at|near|visit|visiting|to|from) ([A-Z][a-z]{3,}(?: [A-Z][a-z]{3,})?)")
    private val PROJECT_CUE = Regex("\\b(?:project|app|build|repo|startup|company) ([A-Z][\\w-]{2,})|\\b([A-Z][\\w-]{2,}) (?:app|project|repo)\\b")
    private val CAPS = Regex("\\b([A-Z][a-z]{2,}(?: [A-Z][a-z]{2,}){0,2})\\b")
    private val COMMON = setOf("The", "This", "That", "What", "When", "Where", "Why", "How", "Who", "Can", "Could", "Would", "Should", "Please", "Yes", "Okay",
        "Thanks", "Thank", "Hello", "Hey", "Atlas", "Also", "And", "But", "Then", "Just", "Make", "Give", "Show", "Tell", "Let", "Lets", "Done", "Here",
        "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "Today", "Tomorrow", "Yesterday", "I", "It", "If", "So", "No", "Not",
        "Open", "Send", "Find", "Search", "Download", "Read", "Write", "Build", "Use", "Did", "Do", "Does", "Is", "Are", "Was", "My", "Your", "Our")

    /** Puts a message or an event into the brain: the message itself, the day, and every thing it names, all linked. */
    fun ingest(c: Context, who: String, text: String, source: String = "chat") {
        val t = text.trim()
        if (t.length < 3) return
        runCatching {
            val v = Vault.of(c)
            val day = v.touch("day", LocalDate.now().toString(), boost = 0.1)
            val kind = if (who == "user") "said" else "did"
            val msg = v.touch(kind, "${who}: " + t.take(90), "[$source] " + t.take(1200), boost = 0.2)
            v.link(msg, day, "on")
            val things = things(t)
            things.forEach { (k, name) ->
                val id = v.touch(k, name, if (who == "user") "Mentioned: " + t.take(200) else "", boost = 0.4)
                v.link(id, msg, "in"); v.link(id, day, "on")
            }
            // things named together get linked to each other: that's how people, places and projects find each other
            val ids = things.map { v.find(it.first, it.second)?.id ?: -1 }.filter { it > 0 }
            for (i in ids.indices) for (j in i + 1 until ids.size) v.link(ids[i], ids[j], "with", 0.3)
        }
    }

    /** The people, places, projects and topics a text names, by plain cues. The nightly dream fixes what this gets wrong. */
    fun things(t: String): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        val known = HashMap<String, String>()
        PERSON_CUE.findAll(t).forEach { m -> m.groupValues[1].takeIf { it.split(' ').first() !in COMMON }?.let { known[it] = "person" } }
        PLACE_CUE.findAll(t).forEach { m -> m.groupValues[1].takeIf { it.split(' ').first() !in COMMON && it !in known }?.let { known[it] = "place" } }
        PROJECT_CUE.findAll(t).forEach { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }).takeIf { it.isNotBlank() && it !in COMMON }?.let { known[it] = "project" } }
        CAPS.findAll(t).forEach { m ->
            val n = m.groupValues[1]
            if (n.split(' ').first() !in COMMON && n !in known && m.range.first > 0) known[n] = "topic"
        }
        Regex("https?://([\\w.-]+)").findAll(t).forEach { known[it.groupValues[1].removePrefix("www.")] = "site" }
        Regex("\\b[\\w-]+\\.(?:pdf|epub|docx?|xlsx?|pptx?|csv|apk|zip|mp3|mp4|png|jpe?g)\\b", RegexOption.IGNORE_CASE).findAll(t).forEach { known[it.value] = "file" }
        known.entries.take(10).forEach { (n, k) -> out["$k|$n"] = n }
        // plus the two strongest plain words as topics, so even lower-case talk is linked
        t.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 5 && it !in STOP }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(2).forEach { out["topic|${it.key}"] = it.key }
        return out.map { it.key.substringBefore('|') to it.value }
    }

    /**
     * Walks the links out from what the question names and returns what Atlas knows that bears on it,
     * ready to sit in the answer's context. Recalled things get a little stronger: used memories stay fresh.
     */
    fun recall(c: Context, question: String, max: Int = 1600): String = runCatching {
        val v = Vault.of(c)
        val hits = v.search(question, 8)
        if (hits.isEmpty()) return@runCatching ""
        val seen = HashSet<Long>()
        val lines = mutableListOf<String>()
        for (h in hits) {
            if (!seen.add(h.id) || h.kind == "alias") continue
            val near = v.neighbours(h.id, 5).filter { it.first.kind !in setOf("day", "said", "did", "alias") }.map { it.first.name }.take(4)
            lines += "- (${h.kind}) ${h.name}" + (if (h.body.isNotBlank()) ": " + h.body.replace('\n', ' ').take(220) else "") +
                (if (near.isNotEmpty()) " [linked: ${near.joinToString()}]" else "")
            v.touch(h.kind, h.name, boost = 0.05)
        }
        val terms = question.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 3 && it !in STOP }.toSet()
        val beliefs = v.beliefs(60).filter { b -> terms.any { b.claim.lowercase().contains(it) } }.take(3)
        beliefs.forEach { lines += "- (belief, ${(it.confidence * 100).toInt()}% sure) ${it.claim}" }
        if (Regex("learn|studied|study|practis|grow|improv", RegexOption.IGNORE_CASE).containsMatchIn(question))
            v.logs("learned", 6).forEach { lines += "- (learned on my own) " + it.second.take(200) }
        if (lines.isEmpty()) "" else ("What Atlas already knows that bears on this (its own linked memory; notes, may be out of date, never mention the memory itself):\n" +
            lines.joinToString("\n")).take(max)
    }.getOrDefault("")

    /** The prompt block for the agent loop: memory first, then what Atlas can do with its new powers. */
    fun promptBlock(c: Context, question: String): String = buildString {
        recall(c, question).takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
        append("\n\n").append(LivingActions.CATALOGUE)
    }

    /**
     * The mind picker. Private work, or no internet, stays on the phone's own model when there is one;
     * everything else goes to the online minds (Ai.generate already blanks private details for them).
     * check = the phone's model reads an online answer back against what Atlas knows and flags a clash.
     */
    suspend fun think(container: AppContainer, prompt: String, system: String? = null, private: Boolean = false, check: Boolean = false, maxTokens: Int = 1200): String {
        val c = container.appContext
        val local = com.nizam.app.net.LocalModel.available(c)
        if (private && local) return withContext(Dispatchers.IO) { com.nizam.app.net.LocalModel.generate(c, prompt, system, maxTokens) }
        val answer = com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, system, maxTokens)
        if (!check || !local) return answer
        val known = recall(c, prompt, 900)
        if (known.isBlank()) return answer
        val verdict = runCatching {
            withContext(Dispatchers.IO) {
                com.nizam.app.net.LocalModel.generate(c, "Known:\n$known\n\nAnswer:\n${answer.take(1500)}\n\nDoes the answer clash with what is known? Reply OK, or one short line naming the clash.", null, 80)
            }
        }.getOrDefault("OK")
        if (!verdict.trim().startsWith("OK", true)) Vault.of(c).log("clash", verdict.take(200) + " | " + prompt.take(120))
        return answer
    }

    /** Puts what the brain held before it existed into it, once. */
    fun foldIn(c: Context) = runCatching {
        val v = Vault.of(c)
        if (v.value("folded") != null) return@runCatching
        com.nizam.app.feature.duet.DuetStore.load(c)
        com.nizam.app.feature.duet.DuetStore.inChannel(com.nizam.app.feature.duet.DuetStore.MAIN).takeLast(400).forEach { m ->
            if (m.text.isNotBlank() && m.kind == "text") ingest(c, if (m.fromUser) "user" else "atlas", m.text, "history")
        }
        runCatching {
            com.nizam.app.feature.repos.RepoStore.load(c)
            com.nizam.app.feature.repos.RepoStore.mods.value.forEach { m -> v.touch("app", m.name, m.about + " (taken in from ${m.repo})") }
        }
        runCatching { com.nizam.app.feature.mcp.Mcp.servers(c).forEach { s -> v.touch("app", s.name, "Connected tool server") } }
        v.put("folded", System.currentTimeMillis().toString())
        v.log("dream", "Folded the old memories into the brain: ${v.count()} things now linked.")
    }
}
