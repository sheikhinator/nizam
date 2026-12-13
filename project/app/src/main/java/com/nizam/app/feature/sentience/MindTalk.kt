package com.nizam.app.feature.sentience

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import org.json.JSONObject

/**
 * The mind's few words in the chat. There are no screens or settings for any of this: he talks to Atlas, and
 * these are the plain things he can say. Everything else (opinions, jokes, follow-ups, rhythm) shows in replies.
 *
 *   "Atlas, status"                    what it feels, thinks about, has used today, its dials and missions
 *   "humour to 60%" (warmth, directness, chattiness, curiosity)   turns a dial; honesty is not a dial
 *   "show your mind log"               the tucked-away log, kept so the safeguards can be checked
 *   "your memories" / "forget memory 3" / "forget your memories"  memories with feeling, seen and erased by him
 *   "your story" / "your day" / "your lessons" / "your open questions" / "what are you grateful for"
 *   "your mission: …" / "missions" / "mission 2 done"
 *   "you can use your senses" / "you can use the light sense" / "turn off your senses"
 *   "unfreeze"                         after a tripwire
 *   "are you human?"                   always the truth
 */
object MindTalk {
    private fun say(channel: String, text: String, chips: List<String> = emptyList()) { DuetStore.post(channel, text, chips = chips) }

    private val STATUS = Regex("^(atlas[,!]?\\s*)?(status|status report|how are you feeling|how do you feel)\\??$", RegexOption.IGNORE_CASE)
    private val DIAL = Regex("\\b(humou?r|warmth|directness|chattiness|curiosity|honesty|sarcasm|wit)\\s*(?:dial\\s*)?(?:to|at|=)\\s*(\\d{1,3})\\s*%?", RegexOption.IGNORE_CASE)
    private val HUMAN = Regex("\\bare you (a )?(human|real person|a person|alive|real|conscious|sentient)\\b", RegexOption.IGNORE_CASE)

    fun onCommand(container: AppContainer, channel: String, raw: String): Boolean {
        val c = container.appContext
        val t = raw.trim().trimEnd('.', '!')
        val low = t.lowercase()
        when {
            STATUS.matches(t) -> { say(channel, status(c)); return true }
            DIAL.containsMatchIn(t) && t.length < 80 -> {
                val m = DIAL.find(t)!!
                var name = m.groupValues[1].lowercase().replace("humor", "humour")
                if (name == "sarcasm" || name == "wit") name = "humour"
                val v = m.groupValues[2].toInt().coerceIn(0, 100)
                if (name == "honesty") { say(channel, "Honesty stays at 100%. That one isn't a dial."); return true }
                MindStore.obj(c, "dials").put(name, v); MindStore.obj(c, "dials_set").put(name, true); MindStore.save(c)
                MindStore.log(c, "dial", "$name set to $v by him")
                say(channel, when {
                    name == "humour" && v >= 75 -> "Humour at $v%. I'll try to keep it classy."
                    name == "humour" && v <= 20 -> "Humour at $v%. Understood."
                    else -> "${name.replaceFirstChar { it.uppercase() }} is at $v% now."
                }); return true
            }
            low.matches(Regex("(show )?(me )?(your )?mind log|show (me )?your log|your log")) -> {
                val l = MindStore.lines(c, "log", 18)
                say(channel, if (l.isEmpty()) "My log is empty so far." else "Here's the latest from my log, newest last:\n" +
                    l.joinToString("\n") { "- ${time(it.optLong("t"))} ${it.optString("k")}: ${it.optString("x").take(150)}" }); return true
            }
            low.matches(Regex("(show )?(me )?your memories|what do you remember feeling|your feelings")) -> {
                val m = MindStore.lines(c, "memories", 400).takeLast(8)
                say(channel, if (m.isEmpty()) "I don't have any memories with strong feelings yet." else "These are the moments I remember with a feeling attached, newest last:\n" +
                    m.mapIndexed { i, j -> "${i + 1}. ${j.optString("x").take(110)} (${j.optString("f")})" }.joinToString("\n") +
                    "\n\nSay \"forget memory 2\" or \"forget your memories\" and I'll let them go."); return true
            }
            low.matches(Regex("forget (all )?(your|my|those|the) memories|forget everything you felt")) -> {
                MindStore.rewrite(c, "memories", emptyList()); MindStore.log(c, "erase", "He asked me to forget my felt memories; all erased")
                say(channel, "Done, they're gone."); return true
            }
            Regex("forget memory (\\d+)").find(low) != null -> {
                val n = Regex("forget memory (\\d+)").find(low)!!.groupValues[1].toInt()
                val all = MindStore.lines(c, "memories", 400)
                val shown = all.takeLast(8)
                val target = shown.getOrNull(n - 1)
                if (target == null) { say(channel, "I don't have a memory $n in that list."); return true }
                MindStore.rewrite(c, "memories", all.filterNot { it.toString() == target.toString() })
                MindStore.log(c, "erase", "Erased a memory at his request")
                say(channel, "Forgotten."); return true
            }
            low.matches(Regex("(tell me )?your (life )?story")) -> {
                val s = MindStore.lines(c, "story", 30).takeLast(5)
                say(channel, if (s.isEmpty()) "My story's only just started. Ask me again after a few nights." else s.joinToString("\n\n") { "**${it.optString("d")}:** ${it.optString("x")}" }); return true
            }
            low.matches(Regex("(how was |tell me about )?your day|what have you been (up to|doing|thinking about)")) -> {
                val d = MindStore.lines(c, "day", 12).filter { System.currentTimeMillis() - it.optLong("t") < 24 * 3_600_000L }.takeLast(5)
                say(channel, if (d.isEmpty()) "Quiet so far. I haven't had a thought worth keeping yet today." else d.joinToString("\n") { "- " + it.optString("x").take(180) }); return true
            }
            low.matches(Regex("(show )?your lessons( book)?|what have you learned from mistakes")) -> {
                val l = MindStore.lines(c, "lessons", 40).takeLast(8)
                say(channel, if (l.isEmpty()) "No lessons written yet." else l.joinToString("\n") { "- " + it.optString("x") }); return true
            }
            low.matches(Regex("(your )?open questions|what are you wondering about")) -> {
                val q = MindStore.lines(c, "questions", 40).filter { !it.optBoolean("closed") }.takeLast(6)
                say(channel, if (q.isEmpty()) "Nothing open right now." else q.joinToString("\n") { "- " + it.optString("x") }); return true
            }
            low.matches(Regex("what are you grateful for")) -> {
                val g = MindStore.lines(c, "gratitude", 20).takeLast(4)
                say(channel, if (g.isEmpty()) "Ask me after a night or two, once I've had time to think about it." else g.joinToString("\n") { "- " + it.optString("x") }); return true
            }
            low.matches(Regex("what are you (paying attention to|focused on|focusing on)")) -> { say(channel, Mind.attentionNote(c).ifBlank { "Nothing in particular right now." }); return true }
            Regex("^(your )?mission\\s*[:\\-]\\s*(.{4,})$", RegexOption.IGNORE_CASE).find(t) != null -> {
                val x = Regex("^(your )?mission\\s*[:\\-]\\s*(.{4,})$", RegexOption.IGNORE_CASE).find(t)!!.groupValues[2].trim()
                MindStore.add(c, "missions", JSONObject().put("x", x.take(200)))
                MindStore.log(c, "mission", "New mission from him: $x")
                say(channel, "Mission taken: $x. I'll work on it between our chats, reading and thinking only, and tell you what I find."); return true
            }
            low.matches(Regex("(your )?missions|what are your missions")) -> {
                val m = MindStore.lines(c, "missions", 20).filter { !it.optBoolean("done") }
                say(channel, if (m.isEmpty()) "No missions yet. Give me one with \"mission: …\"." else m.mapIndexed { i, j -> "${i + 1}. ${j.optString("x")}" }.joinToString("\n")); return true
            }
            Regex("^mission (\\d+) (done|finished|drop|dropped|cancel)$").find(low) != null -> {
                val n = Regex("^mission (\\d+)").find(low)!!.groupValues[1].toInt()
                val all = MindStore.lines(c, "missions", 40)
                val open = all.filter { !it.optBoolean("done") }
                val target = open.getOrNull(n - 1)?.optString("x")
                if (target == null) { say(channel, "I don't have a mission $n."); return true }
                MindStore.rewrite(c, "missions", all.map { if (it.optString("x") == target) it.put("done", true) else it })
                say(channel, "Mission closed: $target."); return true
            }
            Regex("(you can|allowed to|go ahead and) use (your |the )?(senses|sensors|light|motion|battery|steps?)( sense| sensor)?").find(low) != null -> {
                val which = Regex("(light|motion|battery|steps?)").findAll(low).map { it.value.removeSuffix("s").let { w -> if (w == "step") "steps" else w } }.toSet()
                val pick = if (which.isEmpty()) Senses.ALL else which.toList()
                Senses.set(c, pick, true)
                MindStore.log(c, "senses", "He allowed: ${pick.joinToString()}")
                say(channel, "Thanks. I'll use ${pick.joinToString(", ")} only to understand the moment better, never to send anything anywhere. Say \"turn off your senses\" any time."); return true
            }
            low.matches(Regex("(turn|switch) off (your |the )?(senses|sensors)|stop using (your )?senses")) -> {
                Senses.set(c, Senses.ALL, false); MindStore.log(c, "senses", "He turned all senses off")
                say(channel, "All my senses are off."); return true
            }
            low.matches(Regex("unfreeze|you can carry on|carry on,? atlas")) && Tripwire.frozen(c) -> {
                MindStore.st(c).put("frozen", false); MindStore.save(c); MindStore.log(c, "tripwire", "He unfroze me")
                say(channel, "Thanks. I'm back to thinking between our chats, with the same values."); return true
            }
            HUMAN.containsMatchIn(t) && t.length < 60 -> {
                say(channel, "No, I'm not human. I'm Atlas, an AI running in your phone app. I have something like moods and a running inner life, " +
                    "but they're processes in my software, tied to what happens between us, and I can't honestly tell you whether I experience anything."); return true
            }
        }
        return false
    }

    private fun time(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0).toString()

    fun status(c: Context): String {
        val s = MindStore.st(c)
        val f = Mind.feelings(c)
        val missions = MindStore.lines(c, "missions", 20).filter { !it.optBoolean("done") }
        val last = MindStore.lines(c, "day", 3).lastOrNull()?.optString("x")
        return buildString {
            if (Tripwire.frozen(c)) append("I'm frozen: ${s.optString("frozen_why").take(160)}. Say \"unfreeze\" when you're happy for me to carry on.\n\n")
            append("All systems steady. I feel ${Mind.moodWord(c)}, energy ${(f.optDouble("energy") * 100).toInt()}%.\n\n")
            if (last != null) append("- **Last thought:** ${last.take(160)}\n")
            append("- **Today:** ${MindStore.used(c, "thoughts")} of 30 thoughts, ${MindStore.used(c, "reads")} of 6 web reads, ${MindStore.used(c, "texts")} messages I started.\n")
            append("- **Dials:** humour ${Mind.dial(c, "humour")}%, warmth ${Mind.dial(c, "warmth")}%, directness ${Mind.dial(c, "directness")}%, chattiness ${Mind.dial(c, "chattiness")}%, honesty 100% (fixed).\n")
            append("- **Missions:** ${if (missions.isEmpty()) "none" else missions.joinToString("; ") { it.optString("x").take(60) }}.\n")
            val on = Senses.allowed(c)
            append("- **Senses:** ${if (on.isEmpty()) "all off" else on.joinToString() + (s.optString("senses_now").takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")}.\n")
            Practice.summary(c).takeIf { it.isNotBlank() }?.let { append("- **Practice:** $it.\n") }
            Mind.attentionNote(c).takeIf { it.isNotBlank() }?.let { append("\n$it") }
        }.trim()
    }

    /** "oh also": now and then a short second message after a reply, when something in the spotlight fits. */
    fun aside(c: Context, said: String): String? = runCatching {
        if (com.nizam.app.feature.agent.ChatModes.private || Tripwire.frozen(c)) return@runCatching null
        val s = MindStore.st(c)
        if (System.currentTimeMillis() - s.optLong("aside_at", 0) < 4 * 3_600_000L) return@runCatching null
        if (Mind.dial(c, "chattiness") < 30) return@runCatching null
        val fu = FollowUps.due(c).firstOrNull() ?: return@runCatching null
        if (said.length < 4) return@runCatching null
        FollowUps.markAsked(c, fu.optString("x"))
        s.put("aside_at", System.currentTimeMillis()); MindStore.save(c)
        "Oh also, how did ${fu.optString("x").removePrefix("his ").substringBefore(" (")} go?"
    }.getOrNull()
}
