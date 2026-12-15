package com.nizam.app

import android.app.Application
import com.nizam.app.feature.agent.Honest
import com.nizam.app.feature.media.MediaPlay
import com.nizam.app.feature.web.WebAnswer
import com.nizam.app.net.Router
import com.nizam.app.ui.components.ago
import com.nizam.app.ui.components.playerOf
import com.nizam.app.ui.components.webItems
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Atlas does what it's told, and says only what happened. Written Dec 15 after build 680:
 * "play weeknds latest song" pressed the play key, played nothing and said "Playing The Weeknd's latest track ✓ done";
 * "can u search for latest news in pakistan" said "Here are today's top headlines" with no headlines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class HonestTest {
    private val log = StringBuilder()
    private fun <T> check(what: String, expected: T, actual: T) {
        log.append(if (expected == actual) "ok   " else "FAIL ").append(what).append(" → ").append(actual).append(" (want ").append(expected).append(")\n")
    }

    @Test fun honest() {
        // ---- "play X" finds X ----
        val weeknd = MediaPlay.ask("play weeknds latest song")
        check("weeknd: query", "weeknds", weeknd?.query)
        check("weeknd: latest is looked up", true, weeknd?.latest)
        check("named song", "blinding lights by the weeknd", MediaPlay.ask("play blinding lights by the weeknd")?.query)
        check("named song is not 'latest'", false, MediaPlay.ask("play new rules by dua lipa")?.latest)
        check("on spotify: service", "spotify", MediaPlay.ask("play shape of you on spotify")?.service)
        check("on spotify: query", "shape of you", MediaPlay.ask("play shape of you on spotify")?.query)
        check("can you play", "kun faya kun", MediaPlay.ask("can you play kun faya kun please")?.query)
        check("roman urdu chalao", "atif aslam", MediaPlay.ask("atif aslam ka gaana chalao")?.query)
        check("music video", "despacito", MediaPlay.ask("play despacito music video")?.query)
        check("new song of", true, MediaPlay.ask("play the new song of taylor swift")?.latest)
        listOf("play some music", "play chess with me", "play it again", "pause the music", "what should i play", "play", "next song",
            "how do i play guitar", "resume music").forEach { check("not a song: '$it'", null, MediaPlay.ask(it)) }
        check("play goes to the agent", Router.Lane.ACT, Router.classify("play weeknds latest song", false, false, emptyList()))

        // ---- YouTube's results page → the first real video ----
        val page = "var ytInitialData = {\"contents\":[{\"reelItemRenderer\":{\"videoId\":\"SHORTSHORT1\"}}," +
            "{\"videoRenderer\":{\"videoId\":\"4NRXx6U8ABQ\",\"thumbnail\":{},\"title\":{\"runs\":[{\"text\":\"The Weeknd - Blinding Lights (Official Audio)\"}]}," +
            "\"longBylineText\":{\"runs\":[{\"text\":\"TheWeekndVEVO\"}]}}},{\"videoRenderer\":{\"videoId\":\"XXXXXXXXXXX\"}}]}"
        val v = MediaPlay.firstVideo(page)
        check("first video id", "4NRXx6U8ABQ", v?.id)
        check("first video title", "The Weeknd - Blinding Lights (Official Audio)", v?.title)
        check("first video channel", "TheWeekndVEVO", v?.channel)
        check("escaped title", "Rock & Roll", MediaPlay.firstVideo("{\"videoRenderer\":{\"videoId\":\"abcdefghijk\",\"title\":{\"runs\":[{\"text\":\"Rock \\u0026 Roll\"}]}}}")?.title)
        check("no video on page", null, MediaPlay.firstVideo("<html>nothing</html>"))
        // the chat player reads the fence the play action writes
        val fence = MediaPlay.block(v!!, "The Weeknd Blinding Lights", 1000L)
        check("player fence", true, fence.startsWith("```player\n") && fence.endsWith("\n```"))
        check("player reads its id", "4NRXx6U8ABQ", playerOf(fence.removePrefix("```player\n").removeSuffix("\n```"))?.optString("id"))
        check("bad player id refused", null, playerOf("{\"id\":\"javascript:\"}"))

        // ---- the phone's play key: done only when music really started ----
        val key = runCatching { runBlocking { MediaPlay.mediaKey(RuntimeEnvironment.getApplication(), "play") } }.getOrNull()
        check("play key with nothing paused is not done", false, key?.ok)
        check("play key says why", true, key?.summary?.contains("nothing started") == true)
        val next = runCatching { runBlocking { MediaPlay.mediaKey(RuntimeEnvironment.getApplication(), "next") } }.getOrNull()
        check("skip with nothing playing is not done", false, next?.ok)

        // ---- the reply is held against what happened ----
        fun s(a: String, sum: String, ok: Boolean) = Triple(a, sum, ok)
        check("build 680 weeknd: all failed", true, Honest.reply("Playing The Weeknd's latest track.",
            listOf(s("media", "Pressed play, but nothing started: no music app had a song paused", false))).startsWith("I couldn't do that yet"))
        check("'playing' after only opening an app is corrected", true, Honest.reply("Playing it now on YouTube.",
            listOf(s("open_in", "Opened youtube for \"blinding lights\"", true))).startsWith("Here's what actually happened: Opened youtube"))
        check("'playing' after the chat player stands", "Playing it here.", Honest.reply("Playing it here.",
            listOf(s("play", "Found \"Blinding Lights\" and started it in the chat player", true))))
        check("'sent' after a draft is corrected", true, Honest.reply("Sent it to Ali.",
            listOf(s("send_sms", "Message ready for Ali — tap send", true))).contains("tap send"))
        check("'calling' after calling stands", "Calling Ali now.", Honest.reply("Calling Ali now.", listOf(s("call", "Calling Ali", true))))
        check("alarm set stands", "Alarm set for 7.", Honest.reply("Alarm set for 7.", listOf(s("set_alarm", "Alarm set for 07:00", true))))
        check("DND claim without access is corrected", true, Honest.reply("Alarm set and Do Not Disturb on.",
            listOf(s("set_alarm", "Alarm set for 07:00", true), s("do_not_disturb", "I need Do Not Disturb access", false))).contains("Didn't work: I need Do Not Disturb access."))
        check("quiet failure is added", "Done.\n\nDidn't work: Couldn't change brightness.", Honest.reply("Done.",
            listOf(s("add_task", "Added task", true), s("set_brightness", "Couldn't change brightness", false))))
        check("failure fixed by a retry isn't added", "Calling Ali.", Honest.reply("Calling Ali.",
            listOf(s("call", "No contact matching \"aly\"", false), s("call", "Calling Ali", true))))
        check("a failure the reply admits isn't repeated", "I couldn't change the brightness, but the task is added.",
            Honest.reply("I couldn't change the brightness, but the task is added.", listOf(s("add_task", "Added task", true), s("set_brightness", "Couldn't change brightness", false))))
        check("'playing' in a reply with no media action is left alone", "Your playlist is playing in the car? Noted.",
            Honest.reply("Your playlist is playing in the car? Noted.", listOf(s("add_note", "Saved note", true))))
        check("no steps, no change", "Hi.", Honest.reply("Hi.", emptyList()))

        // ---- news: real headlines, as cards ----
        listOf("can u search for latest news in pakistan", "latest news", "what's the news today", "aaj ki khabrein batao",
            "headlines about the budget", "any news on the cricket match").forEach { check("news: '$it'", true, WebAnswer.isNews(it)) }
        listOf("i have good news", "open the news app", "subscribe to the newsletter", "show my notifications", "play some music")
            .forEach { check("not news: '$it'", false, WebAnswer.isNews(it)) }
        check("topic pakistan", "pakistan", WebAnswer.topic("can u search for latest news in pakistan"))
        check("topic blank = top stories", "", WebAnswer.topic("what's the latest news?"))
        check("topic budget", "budget", WebAnswer.topic("headlines about the budget"))
        check("pakistan feed", "https://news.google.com/rss?hl=en-PK&gl=PK&ceid=PK:en", WebAnswer.feedUrl("pakistan"))
        check("topic feed searches", true, WebAnswer.feedUrl("budget").startsWith("https://news.google.com/rss/search?q=budget"))
        check("news goes to the agent", Router.Lane.ACT, Router.classify("can u search for latest news in pakistan", false, false, emptyList()))
        check("news reads the web", true, Router.fresh("can u search for latest news in pakistan"))
        val rss = "<rss><channel><item><title>Rain lashes Karachi as monsoon spell begins - Dawn</title>" +
            "<link>https://news.google.com/rss/articles/abc?oc=5</link><pubDate>Tue, 15 Dec 2026 08:30:00 GMT</pubDate>" +
            "<source url=\"https://www.dawn.com\">Dawn</source></item>" +
            "<item><title><![CDATA[PSX gains 1,200 points &amp; closes higher - Business Recorder]]></title>" +
            "<link>https://news.google.com/rss/articles/def</link><pubDate>Tue, 15 Dec 2026 07:00:00 GMT</pubDate>" +
            "<source url=\"https://www.brecorder.com\">Business Recorder</source></item>" +
            "<item><title>Rain lashes Karachi as monsoon spell begins - Dawn</title><link>https://news.google.com/rss/articles/dup</link></item></rss>"
        val items = WebAnswer.parseRss(rss)
        check("rss items (duplicate dropped)", 2, items.size)
        check("rss title without source tail", "Rain lashes Karachi as monsoon spell begins", items.getOrNull(0)?.title)
        check("rss source", "Dawn", items.getOrNull(0)?.source)
        check("rss cdata and entities", "PSX gains 1,200 points & closes higher", items.getOrNull(1)?.title)
        check("rss time", true, (items.getOrNull(0)?.time ?: 0L) > 0L)
        check("rss picture", "https://www.google.com/s2/favicons?domain=dawn.com&sz=128", items.getOrNull(0)?.image)
        val cards = webItems(WebAnswer.newsFence(items).removePrefix("```news\n").removeSuffix("\n```"))
        check("news fence draws cards", 2, cards.size)
        check("ago 2h", "2h ago", ago(1_000_000_000L, 1_000_000_000L + 2 * 3_600_000L))
        check("ago unknown", "", ago(0L))
        val gathered = "[1] iPhone 18 Pro review — https://www.gsmarena.com/apple_iphone_18-review.php\nbody text\n\n[3] Galaxy S26 — https://www.samsung.com/s26: specs here"
        val src = WebAnswer.sourcesIn(gathered)
        check("sources read from gathered pages", listOf("https://www.gsmarena.com/apple_iphone_18-review.php", "https://www.samsung.com/s26"), src.map { it.url })
        check("sources fence draws chips", 2, webItems(WebAnswer.sourcesFence(src).removePrefix("```sources\n").removeSuffix("\n```")).size)

        // ---- current facts go to the web first ----
        listOf("who won the psl final", "price of iphone 18 in pakistan", "gold rate today", "compare iphone 18 and galaxy s26", "latest rtx gpu")
            .forEach { check("reads the web: '$it'", true, Router.fresh(it)) }

        val dir = File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }
        File(dir, "honest.txt").writeText(log.toString())
    }
}
