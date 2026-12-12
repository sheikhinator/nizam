package com.nizam.app.feature.next12

import android.net.Uri
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.feature.lens.Hands
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The chat side of the new features. Forgetting only previews here; the forgetting itself waits for your tap. */
object FeatureActions {
    private val NAMES = setOf("remember_when", "list_moments", "recall", "forget", "make_twin", "ask_twin", "set_values", "values_check", "hands_today", "list_lessons", "kept_quiet", "always_tell")
    fun handles(a: String) = a in NAMES

    private val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")

    /** "17:30", "5pm", "tomorrow 9am", "2026-12-14 18:00", or minutes from now. */
    fun parseWhen(raw: String, minutes: Int = 0): Long {
        if (minutes > 0) return System.currentTimeMillis() + minutes * 60_000L
        val s = raw.trim().lowercase()
        if (s.isBlank()) return 0L
        runCatching { return LocalDateTime.parse(s.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        var day = LocalDate.now()
        if ("tomorrow" in s) day = day.plusDays(1)
        val m = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?").find(s.replace("tomorrow", "").replace("today", "")) ?: return 0L
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifBlank { "0" }.toInt()
        when (m.groupValues[3]) { "pm" -> if (h < 12) h += 12; "am" -> if (h == 12) h = 0 }
        if (h > 23 || min > 59) return 0L
        var at = LocalDateTime.of(day, LocalTime.of(h, min))
        if (at.isBefore(LocalDateTime.now()) && "tomorrow" !in s) at = at.plusDays(1)
        return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun cueText(o: JSONObject) = when (o.optString("kind")) {
        "app" -> "when you open ${o.optString("cue")}"
        "person" -> "when ${o.optString("cue")} messages you"
        "words" -> "when you mention ${o.optString("cue")}"
        else -> o.optLong("at").takeIf { it > 0 }?.let { "at " + java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt) } ?: "later"
    }

    suspend fun run(container: AppContainer, action: String, args: JSONObject): Pair<Boolean, String> {
        val c = container.appContext
        return when (action) {
            "remember_when" -> {
                val what = args.optString("what").trim()
                if (what.isBlank()) return false to "Say what to remind you of."
                val kind = args.optString("cue_kind").ifBlank { args.optString("kind") }.lowercase().ifBlank { if (args.has("at") || args.has("minutes")) "time" else "words" }
                val cue = args.optString("cue").trim()
                if (kind !in setOf("app", "person", "words", "time")) return false to "The moment has to be an app, a person, words you say, or a time."
                val at = if (kind == "time") parseWhen(args.optString("at").ifBlank { cue }, args.optInt("minutes")) else 0L
                if (kind == "time" && at <= System.currentTimeMillis()) return false to "I couldn't read that time. Say it like 5:30 pm or tomorrow 9 am."
                if (kind != "time" && cue.isBlank()) return false to "Say which ${if (kind == "app") "app" else if (kind == "person") "person" else "words"} should bring it up."
                val o = Moments.add(c, what, kind, cue, at)
                true to "I'll remind you to ${what.replaceFirstChar { it.lowercase() }} ${cueText(o)}."
            }
            "list_moments" -> {
                val open = Moments.open(c)
                if (open.isEmpty()) true to "Nothing is waiting for a moment. [open:atlas/moments]"
                else true to open.take(12).joinToString("\n") { "${it.optString("what")} (${cueText(it)})" } + " [open:atlas/moments]"
            }
            "recall" -> {
                val q = args.optString("question").ifBlank { args.optString("query") }.trim()
                if (q.isBlank()) return false to "Say what to look back for."
                val (a, src) = Recall.answer(container, q)
                true to a + if (src.isNotEmpty()) "\n(Answer cites ${src.size} of your own records; keep the [n] marks in your reply.)" else ""
            }
            "forget" -> {
                val thing = args.optString("thing").ifBlank { args.optString("query") }.trim()
                if (thing.length < 3) return false to "Say what to forget, in a few words."
                val r = Forget.preview(container, thing)
                if (r.total == 0) true to "Nothing Atlas holds mentions \"$thing\"."
                else true to "Forgetting \"$thing\" would remove ${r.total} things: ${r.lines.joinToString("; ")}. Nothing goes until you tap Forget. [open:atlas/forget?thing=${Uri.encode(thing)}]"
            }
            "make_twin" -> {
                val name = args.optString("name").trim()
                if (name.isBlank()) return false to "Name the thing, like My car or The fern."
                val o = Twins.make(c, name, args.optString("kind").ifBlank { "thing" }, args.optString("facts").ifBlank { args.optString("about") })
                true to "${o.optString("name")} can talk now. Ask it anything with ask_twin, or open it. [open:atlas/twins]"
            }
            "ask_twin" -> {
                val who = args.optString("twin").ifBlank { args.optString("name") }
                val t = Twins.find(c, who) ?: return false to "There's no talking thing called \"$who\". Make one with make_twin."
                val q = args.optString("question").trim().ifBlank { return false to "Say what to ask ${t.optString("name")}." }
                true to "${t.optString("name")} says: " + Twins.ask(container, t, q)
            }
            "set_values" -> {
                val list = args.optJSONArray("values")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: args.optString("values").split(',', ';', '\n')
                Values.set(c, list)
                val now = Values.get(c)
                if (now.isEmpty()) false to "Name what matters to you, like family, health, the Atlas app." else true to "Kept what matters to you: ${now.joinToString(", ")}. [open:atlas/values]"
            }
            "values_check" -> {
                val v = Values.get(c)
                if (v.isEmpty()) return true to "You haven't named what matters to you yet. Ask the user to name up to 7 things (set_values). [open:atlas/values]"
                val week = Values.week(c)
                true to "What matters to the user: ${v.joinToString(", ")}.\nWhere their last 7 days went:\n${week.joinToString("\n").ifBlank { "(no calendar, app use or tasks could be read; say which permission would help)" }}\n" +
                    "Compare honestly and kindly, and show it as an atlas-ui screen with bars for each thing that matters and one suggestion button. [open:atlas/values]"
            }
            "hands_today" -> true to Hands.today() + " [open:atlas/hands]"
            "list_lessons" -> {
                val l = Lessons.all(c)
                if (l.isEmpty()) true to "No lessons yet." else true to l.take(10).joinToString("\n") { "${it.optString("when")}: ${it.optString("better").ifBlank { "went wrong: " + it.optString("wrong") }}" } + " [open:atlas/lessons]"
            }
            "kept_quiet" -> {
                val q = Quiet.all(c)
                if (q.isEmpty()) true to "Nothing was kept quiet." else true to q.take(10).joinToString("\n") { "${it.optString("title")} (${it.optString("why").lowercase()})" } + " [open:atlas/quiet]"
            }
            "always_tell" -> {
                val w = args.optString("words").trim().ifBlank { return false to "Say which words should always come through." }
                Quiet.alwaysTell(c, w)
                true to "Anything about \"$w\" will always reach you now."
            }
            else -> false to "Unknown action."
        }
    }

    /** Called when you tap Forget on the receipt screen. */
    suspend fun forgetNow(container: AppContainer, thing: String): Forget.Receipt {
        val r = Forget.now(container, thing)
        DuetStore.post(DuetStore.MAIN, "Forgotten. ${r.total} things removed: ${r.lines.joinToString("; ")}. I didn't keep a note of what it was.")
        return r
    }
}
