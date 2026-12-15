package com.nizam.app

import android.app.Application
import com.nizam.app.feature.agent.LocalCommands
import com.nizam.app.feature.next12.Purpose
import com.nizam.app.net.Router
import com.nizam.app.net.Router.Lane
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

/**
 * Real things Sheikh says, against what Atlas must do with them: which lane answers (talk or the agent), what the
 * on-device shortcut does (or that it leaves it to Atlas), and when a reminder is due. Written Dec 15 after
 * "what I ask it does completely opposite": "remind me to drink water" logged water, "I didn't drink water" logged
 * water, "don't log that" still logged, and "tomorrow at 11" became 9 AM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class IntentTest {
    private val log = StringBuilder()
    private fun <T> check(what: String, expected: T, actual: T) {
        log.append(if (expected == actual) "ok   " else "FAIL ").append(what).append(" → ").append(actual).append(" (want ").append(expected).append(")\n")
    }
    private fun lane(s: String) = Router.classify(s, useWeb = false, hasAttachments = false, mcpServers = emptyList())
    private fun local(s: String) = LocalCommands.parse(s)?.let { it.action + " " + it.args.toString() }
    private fun action(s: String) = LocalCommands.parse(s)?.action

    @Test fun intents() {
        // ── lanes: talk gets Atlas's own voice; doing goes to the agent ──
        val talk = listOf(
            "what should I make for dinner", "what do you think about my goal", "how's my family doing", "I'm feeling tired today",
            "explain black holes simply", "make it shorter", "tell me about the Mughal empire", "how do I change my phone wallpaper",
            "my goal is to read more books", "write an email to my manager asking for leave", "good news, I got the job!",
            "I wonder why the sky is blue", "what happened to the dinosaurs", "thanks", "who are you", "how do i set an alarm on my phone",
            "what's the best way to learn kotlin", "salam atlas", "give me an idea for a weekend", "should i quit sugar"
        )
        talk.forEach { check("lane '$it'", Lane.CHAT, lane(it)) }
        val act = listOf(
            "remind me to call ammi at 5", "set an alarm for 6 am", "i spent 500 on food", "add milk to my shopping list",
            "what's the weather in Lahore", "check the cricket score", "what's on my PC", "open notes", "show me my tasks",
            "tell ammi i will be late", "search for cheap flights to dubai", "what's in my inbox", "sure", "yes do it",
            "atlas, log 2 glasses of water", "can you delete the gym habit", "https://example.com summarise this",
            "what did i do yesterday", "brief me", "what's the latest news", "please start a 25 minute timer", "how do i clear my inbox"
        )
        act.forEach { check("lane '$it'", Lane.ACT, lane(it)) }

        // ── the on-device shortcut: plans are tasks, past tense is a log, "no" and "didn't" are never logged ──
        check("remind me to drink water", "add_task", action("remind me to drink water"))
        check("remind me to pray asr", "add_task", action("remind me to pray asr"))
        check("i drank 2 glasses of water", "log_water", action("i drank 2 glasses of water"))
        check("i didn't drink water today", null, action("i didn't drink water today"))
        check("don't log that i spent 500", null, action("don't log that i spent 500"))
        check("i need to drink more water", null, action("i need to drink more water"))
        check("will pay 500 later", null, action("will pay 500 later"))
        check("i haven't spent 500 yet", null, action("i haven't spent 500 yet"))
        check("spent 500 on food", "log_expense", action("spent 500 on food"))
        check("spent 3 hours on homework", null, action("spent 3 hours on homework"))
        check("prayed asr", "log_prayer", action("prayed asr"))
        check("i didn't pray fajr → not prayed", true, local("i didn't pray fajr")?.contains("NOT_PRAYED"))
        check("missed isha → not prayed", true, local("missed isha")?.contains("NOT_PRAYED"))
        check("message aisha (not Isha)", null, action("message aisha"))
        check("asr time? (a question)", null, action("asr time?"))
        check("how much water should I drink", null, action("how much water should I drink"))
        check("bench 60 x 8", "log_set", action("bench 60 x 8"))
        check("calculate 500 x 12", null, action("calculate 500 x 12"))
        check("split 1200 x 3", null, action("split 1200 x 3"))
        check("I don't like the forest theme", null, action("I don't like the forest theme"))
        check("the forest theme is nice", null, action("the forest theme is nice"))
        check("stop", null, action("stop"))
        check("cancel the reminder", null, action("cancel the reminder"))
        check("mat karo", null, action("mat karo"))

        // ── reminder times ──
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 15, 14, 0, 0); set(Calendar.MILLISECOND, 0) }   // a Tuesday, 2 PM
        fun due(s: String): String = LocalCommands.dueFrom(s, now).let { (t, d) ->
            t + " @ " + (d?.let { java.text.SimpleDateFormat("EEE d HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: "none")
        }
        check("call abbas tomorrow at 11", "call abbas @ Wed 16 11:00", due("call abbas tomorrow at 11"))
        check("call abbas at 5", "call abbas @ Tue 15 17:00", due("call abbas at 5"))
        check("pay bill at 5:30pm", "pay bill @ Tue 15 17:30", due("pay bill at 5:30pm"))
        check("gym at 9 (gone today → tomorrow)", "gym @ Wed 16 09:00", due("gym at 9"))
        check("drink water in 20 minutes", "drink water @ Tue 15 14:20", due("drink water in 20 minutes"))
        check("submit report on friday morning", "submit report @ Fri 18 09:00", due("submit report on friday morning"))
        check("call nani tonight", "call nani @ Tue 15 21:00", due("call nani tonight"))
        check("study tomorrow evening", "study @ Wed 16 18:00", due("study tomorrow evening"))
        check("meet ali tomorrow at 7 in the evening", "meet ali @ Wed 16 19:00", due("meet ali tomorrow at 7 in the evening"))
        check("buy milk (no time)", "buy milk @ none", due("buy milk"))
        check("remind me to call ammi tomorrow at 11 keeps the time", true,
            LocalCommands.parse("remind me to call ammi tomorrow at 11")?.args?.optString("title") == "Call ammi")

        // ── asking first: connected tools aren't phone calls ──
        check("mcp_call needs no 'call' word", null, Purpose.check("what's on my notion", "mcp_call"))
        check("api_call needs no 'call' word", null, Purpose.check("get my repos", "api_call"))
        check("delete asks first when not asked", true, Purpose.check("show my notes", "delete_note") != null)
        check("delete fine when asked", null, Purpose.check("delete that note", "delete_note"))

        val dir = File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }
        File(dir, "intent.txt").writeText(log.toString())
        val fails = log.lines().filter { it.startsWith("FAIL") }
        assertEquals("Intent failures:\n" + fails.joinToString("\n"), 0, fails.size)
    }
}
