package com.nizam.app.feature.agent

import com.nizam.app.AppContainer
import org.json.JSONObject

/**
 * Commands parsed on the device. No API call, no quota, no network, instant, works offline.
 * Roughly half of what anyone says to a tracking app is a simple log line — spending an API
 * request on "log 500ml water" is what burns a free tier by lunchtime.
 */
object LocalCommands {

    data class Hit(val action: String, val args: JSONObject, val spoken: String)

    private val numberWords = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10
    )

    private fun number(text: String): Double? {
        Regex("""(\d+(?:\.\d+)?)""").find(text)?.let { return it.groupValues[1].toDoubleOrNull() }
        numberWords.entries.firstOrNull { text.contains(it.key) }?.let { return it.value.toDouble() }
        return null
    }

    private val NO = Regex("""\b(don'?t|dont|do not|never|stop|cancel|undo|no need|not now|mat|na karo|nahi karo|mat karo)\b""")
    private val DIDNT = Regex("""\b(didn'?t|didnt|did not|haven'?t|have not|hasn'?t|wasn'?t|not yet|nahi|nahin|nhi)\b""")
    private val FUTURE = Regex("""\b(remind|reminder|need to|have to|has to|should|want to|wanna|going to|gonna|will|plan to|planning|later|tomorrow|tonight|in \d+ (?:min|mins|minutes|hours?))\b""")

    fun parse(raw: String): Hit? {
        val t = raw.trim().lowercase()
        if (t.isBlank() || t.length > 120) return null
        // questions are for Atlas to answer, never to log ("how much water should I drink?")
        if (t.endsWith("?") || Regex("""^(what|how|why|when|where|which|who|should|can|could|would|is|are|do|does|did i|tell|explain|kya|kaise|kitna)\b""").containsMatchIn(t)) return null
        // a "no" is never acted on: "don't log that", "stop", "cancel it", "mat karo" go to Atlas to understand
        if (NO.containsMatchIn(t)) return null
        // Task
        Regex("""^(?:add (?:a |an )?(?:new )?task|remind me to|todo)(?:\s+for me)?(?:\s*[:,-]\s*|\s+)(?:to\s+)?(.{3,80})$""").find(t)?.let { m ->
            var title = raw.trim().takeLast(m.groupValues[1].length).trim()
            val (cleaned, due) = dueFrom(title)
            title = cleaned.replaceFirstChar { it.uppercase() }
            val args = JSONObject().put("title", title).also { a -> due?.let { a.put("due", it) } }
            val whenText = due?.let { " for " + java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) }.orEmpty()
            return Hit("add_task", args, "Task added: $title$whenText")
        }

        // past tense only: "remind me to drink water", "I need to pray asr", "will pay 500 later" are plans, not logs
        if (FUTURE.containsMatchIn(t)) return null
        val didnt = DIDNT.containsMatchIn(t)

        // Water
        if (!didnt && Regex("""\bwater\b""").containsMatchIn(t) && Regex("""\b(drank|drink|had|log|glass|glasses|cup|cups|ml|litre|liter|l)\b""").containsMatchIn(t)) {
            // the number that belongs to the water ("2 glasses", "500 ml", "1.5 litres"), not a time or a date
            val n = Regex("""(\d+(?:\.\d+)?)\s*(glass|glasses|cup|cups|ml|litre|liter|l)\b""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: numberWords.entries.firstOrNull { Regex("\\b${it.key}\\b\\s*(glass|cup)").containsMatchIn(t) }?.value?.toDouble() ?: 250.0
            val ml = if (t.contains("glass") || t.contains("cup")) n * 250 else
                if (t.contains("litre") || t.contains("liter") || n <= 5) n * 1000 else n
            return Hit("log_water", JSONObject().put("ml", ml.toInt()),
                "Logged ${ml.toInt()} ml of water.")
        }

        // Prayer
        val prayers = listOf("fajr", "dhuhr", "zuhr", "zohr", "asr", "maghrib", "isha")
        // whole words, and only with a word about praying: "message Aisha" is not Isha, "asr time?" is a question
        val praying = Regex("""\b(prayed|pray|offered|read|parhi|padhi|missed|did|done|logged|log|mark|qada|qaza|jamaat|jamaah|late)\b""").containsMatchIn(t)
        if (praying) prayers.firstOrNull { Regex("\\b$it\\b").containsMatchIn(t) }?.let { name ->
            val canonical = if (name == "zuhr" || name == "zohr") "dhuhr" else name
            val status = when {
                t.contains("jamaah") || t.contains("jamat") || t.contains("jamaat") || t.contains("congregation") -> "JAMAAH"
                t.contains("qada") || t.contains("qaza") || t.contains("made up") -> "QADA"
                t.contains("missed") || didnt || t.contains("skipped") -> "NOT_PRAYED"
                t.contains("late") -> "LATE"
                else -> "ON_TIME"
            }
            return Hit(
                "log_prayer",
                JSONObject().put("prayer", canonical).put("status", status),
                "${canonical.replaceFirstChar { it.uppercase() }} marked ${status.lowercase().replace('_', ' ')}."
            )
        }

        // Gym set: "bench 60 x 8" / "log squat 100kg 5 reps" (never sums: "calculate 500 x 12", "split 1200 x 3")
        if (!didnt && !Regex("""\b(calculate|calc|split|multiply|times|divide|emi|price|cost|rs|pkr|rupees|percent|tip)\b""").containsMatchIn(t))
        Regex("""(?:log |did )?([a-z ]{3,24}?)\s+(\d+(?:\.\d+)?)\s*(?:kg|kgs)?\s*(?:x|\*|×)\s*(\d+)|(?:log |did )?([a-z ]{3,24}?)\s+(\d+(?:\.\d+)?)\s*kgs?\s*(?:for\s+)?(\d+)\s*reps?""")
            .find(t)?.let { m ->
                val g = if (m.groupValues[1].isNotBlank()) 1 else 4
                val exercise = m.groupValues[g].removePrefix("log ").trim()
                    .replaceFirstChar { it.uppercase() }
                val weight = m.groupValues[g + 1].toDoubleOrNull() ?: return@let
                val reps = m.groupValues[g + 2].toIntOrNull() ?: return@let
                if (exercise.length < 3) return@let
                return Hit(
                    "log_set",
                    JSONObject().put("exercise", exercise).put("weight", weight).put("reps", reps),
                    "Logged $exercise ${weight}kg × $reps."
                )
            }

        // Expense: "spent 500 on food"
        if (!didnt) Regex("""spent\s+(?:rs\.?\s*|pkr\s*)?(\d+(?:\.\d+)?)\s*(?:pkr|rs|rupees)?\s*(?:on\s+([a-z ]{2,20}))?""")
            .find(t)?.takeIf { !Regex("""spent\s+[\d.]+\s*(hours?|hrs?|minutes?|mins?|days?|weeks?|months?|years?)\b""").containsMatchIn(t) }?.let { m ->
                val amount = m.groupValues[1].toDoubleOrNull() ?: return@let
                val category = m.groupValues[2].trim().ifBlank { "Other" }
                    .replaceFirstChar { it.uppercase() }
                return Hit(
                    "log_expense",
                    JSONObject().put("amount", amount).put("category", category),
                    "Logged ${amount.toInt()} PKR on $category."
                )
            }

        // Theme
        if (Regex("""\b(theme|palette)\b""").containsMatchIn(t) && Regex("""\b(set|change|switch|use|make|apply|turn|try|give me)\b""").containsMatchIn(t)) {
            com.nizam.app.ui.theme.ATLAS_THEMES.map { it.key }
                .firstOrNull { Regex("\\b$it\\b").containsMatchIn(t) }?.let { key ->
                    return Hit("set_palette", JSONObject().put("key", key), "Theme set to $key.")
                }
        }

        return null
    }

    /** Runs a local command if one matches. Returns null when the model is genuinely needed. */
    suspend fun tryRun(container: AppContainer, message: String): String? {
        val hit = parse(message) ?: return null
        val result = Actions.run(container, hit.action, hit.args)
        return if (result.ok) hit.spoken else null
    }

    /**
     * Pulls the when out of a task and returns the title without it and the due time: a day ("tomorrow", "on Monday
     * morning"), a clock time ("at 11", "5:30pm", "at 17:00") or "in 20 minutes". Before Dec 15 the clock time was
     * ignored, so "call Abbas tomorrow at 11" was due at 9 AM with "at 11" left in the title.
     */
    fun dueFrom(title: String, now: java.util.Calendar = java.util.Calendar.getInstance()): Pair<String, Long?> {
        var rest = title
        val cal = (now.clone() as java.util.Calendar)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        fun cut(r: IntRange) { rest = rest.removeRange(r).replace(Regex("""\s{2,}"""), " ").trim().trimEnd(',', '.', ' ') }

        Regex("""\s*\bin\s+(\d{1,3})\s*(min|mins|minute|minutes|hour|hours|hr|hrs)\b""", RegexOption.IGNORE_CASE).find(rest)?.let { m ->
            val n = m.groupValues[1].toInt()
            cal.add(if (m.groupValues[2].lowercase().startsWith("h")) java.util.Calendar.HOUR_OF_DAY else java.util.Calendar.MINUTE, n)
            cut(m.range)
            return rest.ifBlank { title } to cal.timeInMillis
        }

        val days = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
        val dayRe = Regex("""\s*(?:on\s+|by\s+)?(today|tonight|tomorrow|${days.joinToString("|")})(?:\s+(morning|afternoon|evening|night))?\b""", RegexOption.IGNORE_CASE)
        val dm = dayRe.find(rest)
        val word = dm?.groupValues?.get(1)?.lowercase()
        var part = dm?.groupValues?.get(2)?.lowercase().orEmpty().ifBlank { if (word == "tonight") "night" else "" }
        if (dm != null) cut(dm.range)

        val clockRe = Regex("""\s*(?:\b(?:at|by)\s+|@\s*)(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?(?![\d])|\s*\b(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)""", RegexOption.IGNORE_CASE)
        val cm = clockRe.find(rest)
        if (dm == null && cm == null) return title to null
        // a part of the day said after the time ("at 7 in the evening")
        Regex("""\s*\b(?:in the\s+)?(morning|afternoon|evening|night)\b""", RegexOption.IGNORE_CASE).find(rest)?.let { pm -> if (part.isBlank()) { part = pm.groupValues[1].lowercase(); cut(pm.range) } }

        when (word) {
            null, "today", "tonight" -> {}
            "tomorrow" -> cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            else -> { val target = days.indexOf(word) + 1; var add = (target - cal.get(java.util.Calendar.DAY_OF_WEEK) + 7) % 7; if (add == 0) add = 7; cal.add(java.util.Calendar.DAY_OF_YEAR, add) }
        }
        var hour: Int; var minute = 0
        if (cm != null) {
            val g = cm.groupValues
            val h = (g[1].ifBlank { g[4] }).toInt()
            minute = (g[2].ifBlank { g[5] }).toIntOrNull()?.coerceIn(0, 59) ?: 0
            val ampm = g[3].ifBlank { g[6] }.lowercase().replace(".", "")
            hour = when {
                ampm == "pm" -> if (h % 12 == 0) 12 else (h % 12) + 12
                ampm == "am" -> h % 12
                part in setOf("afternoon", "evening", "night") && h < 12 -> h + 12
                part == "morning" -> h % 12
                // no am/pm: 1 to 7 is the afternoon or evening ("call at 5" means 5 PM), 8 to 12 is said as it is
                h in 1..7 -> h + 12
                else -> h
            }.coerceIn(0, 23)
            // read the range again on what's left, since a part-of-day cut may have moved it
            clockRe.find(rest)?.let { cut(it.range) }
        } else hour = when (part) { "morning" -> 9; "afternoon" -> 14; "evening" -> 18; "night" -> 21; else -> 9 }
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour); cal.set(java.util.Calendar.MINUTE, minute)
        // only a clock time and it has already gone today: the next one
        if (word == null && cal.timeInMillis <= now.timeInMillis) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        // "today" with a time that has gone: an hour from now, never a reminder in the past
        else if (cal.timeInMillis <= now.timeInMillis) { cal.timeInMillis = now.timeInMillis; cal.add(java.util.Calendar.HOUR_OF_DAY, 1) }
        return rest.ifBlank { title } to cal.timeInMillis
    }
}
