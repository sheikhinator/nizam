package com.nizam.app.feature.agent

/**
 * Atlas says only what happened. The model writes its reply in the same breath as the actions, before any result comes
 * back, so "Playing The Weeknd's latest track" went out while the phone had played nothing (Dec 15). Here the reply is held
 * against what the actions actually reported:
 * - every action failed: the reply says so, with the reason;
 * - the reply claims something (playing, sent, calling, alarm set, paused) that no successful action reported: it is
 *   replaced with what really happened;
 * - some actions failed and the reply doesn't mention it: the failure is added, so nothing fails quietly.
 */
object Honest {
    private val I = RegexOption.IGNORE_CASE

    /** A claim in the reply, and the words a successful action's own report must hold for the claim to stand. */
    private class Claim(val actions: Set<String>, val words: Regex, val evidence: Regex)
    private val CLAIMS = listOf(
        Claim(setOf("media", "play", "open_in", "open_app", "open_url"), Regex("\\b(now playing|playing|started playing)\\b", I), Regex("\\bplaying\\b|chat player", I)),
        Claim(setOf("send_sms", "whatsapp", "email", "send_message"), Regex("\\b(i'?ve sent|sent it|sent (?:a |the |your )?(?:message|text|sms|email|mail)|message sent|has been sent|i sent)\\b", I), Regex("\\bsent\\b|sending", I)),
        Claim(setOf("call"), Regex("\\b(calling|i called|i'?ve called|ringing)\\b", I), Regex("\\bcalling\\b", I)),
        Claim(setOf("set_alarm"), Regex("\\balarm (?:is |has been )?set\\b|\\b(?:set|added) (?:an |the |your )?alarm\\b", I), Regex("alarm set", I)),
        Claim(setOf("set_timer"), Regex("\\btimer (?:is )?(?:set|running|started)\\b|\\bstarted (?:a |the |your )?timer\\b", I), Regex("timer running", I)),
        Claim(setOf("media"), Regex("\\b(paused (?:it|the music|the song|music)|music (?:is )?paused)\\b", I), Regex("paused|nothing was playing", I)),
        Claim(setOf("media"), Regex("\\b(skipped|next song|went back a song)\\b", I), Regex("skipped|went back", I)),
        Claim(setOf("do_not_disturb"), Regex("\\b(do not disturb|dnd) (?:is )?(?:on|off)\\b|\\bturned (?:on|off) (?:do not disturb|dnd)\\b", I), Regex("do not disturb (on|off)", I)),
        Claim(setOf("set_volume"), Regex("\\bvolume (?:is )?(?:at|to|set)\\b", I), Regex("volume at", I)),
        Claim(setOf("set_brightness"), Regex("\\bbrightness (?:is )?(?:at|to|set)\\b", I), Regex("brightness at", I)),
    )
    private val ADMITS = Regex("\\b(couldn'?t|could not|didn'?t|did not|failed|unable|not able|wasn'?t able|isn'?t|nothing (?:is )?playing|hasn'?t)\\b", I)

    /** steps: action name, its own report, whether it worked. */
    fun reply(reply: String, steps: List<Triple<String, String, Boolean>>): String {
        if (steps.isEmpty()) return reply
        if (steps.none { it.third }) {
            val why = steps.last().second.substringAfter("failed: ").trim().trimEnd('.').take(180)
            return "I couldn't do that yet: $why."
        }
        val okReports = steps.filter { it.third }.joinToString("\n") { it.second }
        // a failure a later step fixed doesn't count (the agent retried and it worked)
        val stillFailed = steps.withIndex().filter { (i, s) -> !s.third && steps.drop(i + 1).none { it.first == s.first && it.third } }.map { it.value }
        val names = steps.map { it.first }.toSet()
        val unbacked = CLAIMS.any { c -> names.any { it in c.actions } && c.words.containsMatchIn(reply) && !c.evidence.containsMatchIn(okReports) }
        if (unbacked) {
            val happened = steps.filter { it.third }.joinToString(" ") { sentence(it.second) }
            val failed = stillFailed.joinToString(" ") { sentence(it.second) }
            return listOf("Here's what actually happened: $happened", if (failed.isBlank()) "" else "Didn't work: $failed")
                .filter { it.isNotBlank() }.joinToString("\n\n")
        }
        if (stillFailed.isNotEmpty() && !ADMITS.containsMatchIn(reply)) {
            return reply.trimEnd() + "\n\nDidn't work: " + stillFailed.joinToString(" ") { sentence(it.second) }
        }
        return reply
    }

    private fun sentence(s: String): String = s.trim().substringBefore("\n").take(200).let { if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else "$it." }
}
