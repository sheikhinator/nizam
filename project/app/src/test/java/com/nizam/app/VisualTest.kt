package com.nizam.app

import android.app.Application
import com.nizam.app.feature.agent.Visuals
import com.nizam.app.feature.agent.Visuals.Kind
import com.nizam.app.feature.genui.GenUi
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
        File(dir, "visuals.txt").writeText(log.toString())
        val fails = log.lines().filter { it.startsWith("FAIL") }
        assertEquals("Visual failures:\n" + fails.joinToString("\n"), 0, fails.size)
    }
}
