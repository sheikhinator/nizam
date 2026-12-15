package com.nizam.app

import android.app.Application
import com.nizam.app.feature.agent.Visuals
import com.nizam.app.feature.agent.Visuals.Kind
import com.nizam.app.feature.genui.GenUi
import com.nizam.app.net.Router
import com.nizam.app.ui.components.ChartScale
import com.nizam.app.ui.components.drawnAs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Atlas answers like an instrument: the right visual for the question, and never "here is the breakdown" with nothing
 * under it. Written Dec 15 after his debt split ("do the math and show me the best split") came back as a paragraph and
 * "can u show me how?" came back as one promising sentence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class VisualTest {
    private val log = StringBuilder()
    private fun <T> check(what: String, expected: T, actual: T) {
        log.append(if (expected == actual) "ok   " else "FAIL ").append(what).append(" → ").append(actual).append(" (want ").append(expected).append(")\n")
    }

    @Test fun visuals() {
        val debt = "Now....the debts that im in. 145000 pkr in credit card bill. 180,000 in loans. and 90,000 i have to give my mother. " +
            "I have three months till february to clear these. So it means i will get 150,000 pkr per month. do the math and show me the best split to clear these out"
        val cases = listOf(
            debt to Kind.SPLIT,
            "split my 120k salary between rent, food and savings" to Kind.SPLIT,
            "how should I pay off a 300,000 loan over 6 months" to Kind.SPLIT,
            "give me a breakdown of where my money went this month" to Kind.BREAKDOWN,
            "what percentage of my income goes to rent" to Kind.BREAKDOWN,
            "compare iphone 17 vs pixel 11" to Kind.COMPARE,
            "which is better for me, a car loan or saving for 2 years" to Kind.COMPARE,
            "pros and cons of moving to dubai" to Kind.COMPARE,
            "how has my spending changed over the last 6 months" to Kind.TREND,
            "forecast my savings till june" to Kind.TREND,
            "how far am I from my savings goal" to Kind.PROGRESS,
            "make me a study plan for my exam next week" to Kind.PLAN,
            "plan my day tomorrow" to Kind.PLAN,
            "give me a gym routine" to Kind.PLAN,
            "how does a credit card work" to Kind.FLOW,
            "what happens when I send money with raast" to Kind.FLOW,
            "explain the process of getting a passport" to Kind.FLOW,
            "how do i make biryani" to Kind.STEPS,
            "walk me through setting up a github repo" to Kind.STEPS,
            "calculate 18% interest on 250,000 for 2 years" to Kind.CALC,
            "how much will I save if I put away 20k a month" to Kind.CALC,
            "can I afford a 90,000 phone with 150k salary" to Kind.CALC,
            "convert 500 usd to pkr" to Kind.CALC,
            "show me my stats for this week" to Kind.FIGURES
        )
        cases.forEach { (msg, want) -> check("pick '${msg.take(50)}'", want, Visuals.pick(msg)) }

        // "show me how?" after the debt question: the split, with the numbers from the chat
        val before = debt + "\nTotal debt is 415,000 against 450,000 incoming over three months. Clearing your mother's debt first makes the most sense."
        check("show me how? after the debt", Kind.SPLIT, Visuals.pick("can u show me how?", before))
        check("make a chart of that", Kind.AGAIN, Visuals.pick("make a chart of that", "Your prayers this week: Fajr 5, Dhuhr 6, Asr 7"))
        check("show it as a table (plan before)", Kind.AGAIN, Visuals.pick("show it as a table", "Monday gym, Tuesday study, Wednesday rest"))

        // words alone are right here
        listOf("hi", "thanks", "good night", "ok", "how are you", "tell me a joke", "who are you", "i'm tired today",
            "what's the capital of japan", "open my notes", "show me my tasks").forEach { check("no visual '$it'", null, Visuals.pick(it, "earlier 150,000 per month")) }
        check("hint is empty for small talk", "", Visuals.hint("thanks"))
        check("hint names the table for a split", true, Visuals.hint(debt).contains("Markdown table"))

        // promising without delivering
        check("promise with nothing", true, Visuals.promisesMissing("Here is the exact monthly breakdown across your three paychecks to clear every rupee by February."))
        check("promise with a table", false, Visuals.promisesMissing("Here is the split:\n\n| Month | Card |\n|---|---|\n| Dec | 145,000 |"))
        check("promise with a chart", false, Visuals.promisesMissing("Here's the trend:\n```chart\n{\"type\":\"line\",\"labels\":[\"a\"],\"values\":[1]}\n```"))
        check("promise with numbered amounts", false, Visuals.promisesMissing("Here's the plan:\n1. December: 145,000 card\n2. January: 90,000 mother"))
        check("plain answer, no promise", false, Visuals.promisesMissing("Tokyo is the capital of Japan."))

        // the agent's "visual" field reaches the chat
        val screen = JSONObject("""{"title":"Debt split","blocks":[{"t":"stats","items":[{"label":"Total","value":"Rs 415,000"}]}]}""")
        val merged = Visuals.merge("Clear the card first.", screen)
        check("visual screen becomes an atlas-ui block", "Debt split", GenUi.extract(merged).second?.let { JSONObject(it).optString("title") })
        check("visual screen leaves the words", "Clear the card first.", GenUi.extract(merged).first)
        check("visual markdown is appended", true, Visuals.merge("Split:", "| a | b |\n|---|---|\n| 1 | 2 |").contains("| 1 | 2 |"))

        // planning numbers are never logged
        check("i will get 150,000 is planning", true, Visuals.planning(debt))
        check("i have to give my mother 90,000 is planning", true, Visuals.planning("i have to give my mother 90,000 by february"))
        check("i spent 500 on food is not planning", false, Visuals.planning("i spent 500 on food"))
        check("log 150,000 income is not planning", false, Visuals.planning("log 150,000 income for this month"))
        check("got paid 150k is not planning", false, Visuals.planning("i got paid 150k today"))

        val dir = File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }
        // build 680 (Dec 15): "show me comparisom of ihpone 18 and samsung galaxy new one" came back as text, then a fenced
        // table drawn as raw pipes, a chart with nits and battery on one scale, and "there is no iPhone 18"
        val phones = "show me comparisom of ihpone 18 and samsung galaxy new one"
        check("typo'd comparison is a comparison", Kind.COMPARE, Visuals.pick(phones))
        check("compare iphone 18 and galaxy", Kind.COMPARE, Visuals.pick("compare iPhone 18 and the new Samsung Galaxy"))
        check("comparing two laptops", Kind.COMPARE, Visuals.pick("comparing the macbook air and dell xps for coding"))
        check("guide rides on every real question", true, Visuals.substantive("what is the boiling point of water at altitude"))
        check("guide stays off small talk", false, Visuals.substantive("thanks"))
        check("guide tells it never to fence a table", true, Visuals.GUIDE.contains("Never put a table inside"))
        check("guide keeps one unit per chart", true, Visuals.GUIDE.contains("ONE unit"))
        listOf(phones, "compare iPhone 18 and the new Samsung Galaxy", "price of iphone 18 in pakistan", "latest news on the AI race",
            "what are the specs of the pixel 11", "who won the match yesterday", "dollar rate today").forEach {
            check("fresh: '$it'", true, Router.fresh(it))
            check("fresh goes to the agent: '$it'", Router.Lane.ACT, Router.classify(it, false, false, emptyList()))
        }
        listOf("thanks", "what should i make for dinner", "how are you", "remind me to buy milk at 5", "what's my sleep score",
            "explain how photosynthesis works", "log 500 for food").forEach { check("not fresh: '$it'", false, Router.fresh(it)) }
        check("today's date is told", true, Router.today(java.util.GregorianCalendar(2026, 11, 15).time).startsWith("Today is Tuesday 15 December 2026"))
        // tables: in or out of a fence, they are drawn as tables
        val table = "| Spec | iPhone 18 | Galaxy S26 |\n|---|---|---|\n| Battery | 4,900 mAh | 5,000 mAh |"
        check("plain table is a table", 1 to 0, drawnAs(table))
        check("fenced table is a table", 1 to 0, drawnAs("Here:\n```\n$table\n```"))
        check("markdown-fenced table is a table", 1 to 0, drawnAs("```markdown\n$table\n```"))
        check("real code stays code", 0 to 1, drawnAs("```kotlin\nval a = 1\n```"))
        check("pipes in code stay code", 0 to 1, drawnAs("```\necho a | grep b\n```"))
        // charts: one unit to a scale
        check("nits and mAh are mixed", true, ChartScale.mixed(listOf("Peak brightness (nits)" to listOf(2000.0, 2600.0), "Battery (mAh)" to listOf(4.9, 5.0))))
        check("no units, far apart scales are mixed", true, ChartScale.mixed(listOf("Brightness" to listOf(2000.0, 2600.0), "Battery" to listOf(4.9, 5.0))))
        check("same unit is one scale", false, ChartScale.mixed(listOf("Income (Rs)" to listOf(150000.0, 150000.0), "Spent (Rs)" to listOf(12000.0, 9000.0))))
        check("similar series are one scale", false, ChartScale.mixed(listOf("Card" to listOf(145000.0, 0.0), "Mother" to listOf(45000.0, 45000.0))))
        check("unit read from the name", "mAh", ChartScale.unitOf("Battery Capacity (mAh)"))
        check("name without the unit", "Battery Capacity", ChartScale.nameOnly("Battery Capacity (mAh)"))
        File(dir, "visuals.txt").writeText(log.toString())
        val fails = log.lines().filter { it.startsWith("FAIL") }
        assertEquals("Visual failures:\n" + fails.joinToString("\n"), 0, fails.size)
    }
}
