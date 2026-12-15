package com.nizam.app.feature.agent

import org.json.JSONObject

/**
 * Atlas answers like a precise instrument: when an answer has numbers, a split, a plan, a comparison, steps or a process,
 * it shows it (a table, a chart, a timeline, a flow, key figures, or a small live screen) instead of describing it.
 *
 * Before Dec 15 nothing asked for this: the chat lane's core prompt said "no lists, no headings" and only allowed a screen
 * when a few words matched, the rich-format guide was dropped from it, and the agent lane was told "one to three sentences".
 * So "do the math and show me the best split" came back as a paragraph, and "show me how?" as "Here is the exact monthly
 * breakdown…" with nothing under it. This file decides, on the phone and instantly, which visual a message needs, tells the
 * model exactly that, and checks the answer delivers what it promised.
 */
object Visuals {

    enum class Kind(val ask: String) {
        SPLIT("Show the split as a Markdown table, one row per month or period, a column per item and a total column, with every amount exact and the rows adding up; then a ```chart bar (several series, one per item) of the same numbers."),
        BREAKDOWN("Show the parts of the whole as a ```chart donut with exact values, and a small Markdown table of the same numbers with a total row."),
        CALC("Show the working: the key figures in a ```stats block (label, exact value, one-line note), then each step of the sum on its own line. Every number exact."),
        COMPARE("Show the comparison as a Markdown table: one row per option, the columns that decide it, and a last line naming the winner and why."),
        TREND("Show how it changes as a ```chart line with real labels and values, then one line on what the trend means."),
        PLAN("Show the plan as a ```timeline block (when, title, detail), in order; for a day or schedule you may use an atlas-ui screen with a plan or timeline3d block instead."),
        STEPS("Show the steps as a numbered list, one action per line, starting with the verb; add a ```timeline only if the steps happen over days or weeks."),
        FLOW("Show how it works as a ```mermaid flowchart TD with 3 to 7 boxes, then one line per box only if a box needs it."),
        PROGRESS("Show progress toward each target as a ```progress block with real values and max, then one line on what's left."),
        FIGURES("Lead with the answer, then the key figures in a ```stats block with exact values and units."),
        AGAIN("He asked to see it: show what you just described as the visual that fits it (a Markdown table and a ```chart for numbers, a ```timeline for a plan, a ```mermaid flow for a process), with every number from the conversation, exact.");
    }

    private fun has(t: String, r: String) = Regex(r).containsMatchIn(t)

    /** Small talk, thanks and closings never get a visual. */
    private val LIGHT = Regex("^(hi|hey|hello|salam|assalam|thanks|thank you|thx|ok|okay|k|cool|nice|good night|gn|bye|lol|haha|great|perfect|done|no|yes|sure)\\b[ .!?]*$")

    /** Which visual a message needs, or null when words alone are right. [previous] is the last few lines of the chat. */
    fun pick(message: String, previous: String = ""): Kind? {
        val t = message.trim().lowercase()
        if (t.isBlank() || LIGHT.containsMatchIn(t)) return null
        val p = previous.lowercase()
        val money = has(t, "\\d[\\d,]*\\s*(k|lakh|lac|pkr|rs|rupees|\\$|usd|aed|%)|(rs|pkr|\\$)\\.?\\s*\\d|\\b(salary|debt|debts|loan|loans|bill|budget|emi|interest|installments?|rent|savings?|income|expenses?|owe|pay off|paycheck)\\b")
        val numbers = Regex("\\d[\\d,.]*").findAll(t).count()
        // "show me how?", "can you show it", "visualise that", "make a chart of it": the thing he means is in the chat above
        val showIt = has(t, "\\b(show|draw|visuali[sz]e|chart|graph|table|diagram|dikhao|dikha)\\b") &&
            (t.split(Regex("\\s+")).size <= 8 || has(t, "\\b(it|that|this|them|how)\\b")) && p.isNotBlank() && !has(t, "\\b(my|the) (screen|tasks?|notes?|settings?|keys?|calendar|inbox)\\b")
        return when {
            has(t, "\\b(split|divide|distribut|allocat|spread|clear (these|them|it|my)|pay (off|back)|repay|per month|each month|every month|monthly|installments?)") && (money || numbers >= 2) -> Kind.SPLIT
            showIt && has(p, "\\d[\\d,]{2,}") && has(p, "\\b(month|week|split|pay|debt|loan|budget|plan|save)") -> Kind.SPLIT
            has(t, "\\b(breakdown|break down|share|portion|percentage|percent|where (does|did) my money go|what('s| is) .* made of)\\b") -> Kind.BREAKDOWN
            has(t, "\\b(compar\\w*|vs\\.?|versus|differen\\w* between|better|which (one|is|should)|pros and cons|side by side)\\b") -> Kind.COMPARE
            has(t, "\\b(trend|over time|over the (last|past)|history|growth|grow|growing|progress over|month by month|year by year|forecast|projection|project)\\b") -> Kind.TREND
            has(t, "\\b(progress|how far|on track|target|goal)\\b") && has(t, "\\b(my|our|towards?|reach|hit)\\b") -> Kind.PROGRESS
            has(t, "\\b(plan|schedule|routine|itinerary|timetable|roadmap|my day|my week|weekly|daily)\\b") -> Kind.PLAN
            has(t, "\\b(how (does|do|did) .{2,40} work|how it works|explain the process|mechanism|lifecycle|life cycle|pipeline|flow|what happens when)\\b") -> Kind.FLOW
            has(t, "^(how (do|can|should) i|how to|steps|guide me|walk me through|what are the steps)\\b|\\b(step by step|steps to|recipe)\\b") -> Kind.STEPS
            has(t, "\\b(calculate|calculation|do the math|maths?|how much|how many|total|sum|average|interest|emi|convert|afford|cost)\\b") && (money || numbers >= 1) -> Kind.CALC
            showIt -> Kind.AGAIN
            money && numbers >= 2 -> Kind.CALC
            has(t, "\\b(stats|statistics|numbers|figures|kpis?|metrics|summary of my)\\b") -> Kind.FIGURES
            else -> null
        }
    }

    /** One line for the prompt naming the visual this answer must carry, or "" when none. */
    fun hint(message: String, previous: String = ""): String {
        val k = pick(message, previous) ?: return ""
        return "VISUAL FOR THIS ANSWER (the app draws it in the chat): ${k.ask} Keep your words to the point around it. " +
            "If you say \"here is\" or \"below\", the thing itself must follow in this same answer."
    }

    /**
     * What every Atlas answer may use. Short on purpose: it rides on every message that needs a visual, and he wants
     * the first word in about a second.
     */
    const val GUIDE = "HOW ATLAS SHOWS THINGS. You are a precise instrument as much as a voice: exact numbers, the working shown, " +
        "and a visual whenever numbers, a split, a plan, a comparison, a trend, steps or a process are involved. The chat draws these " +
        "when you write them: a Markdown table (| a | b | with a |---| line); ```chart {\"type\":\"bar|line|pie|donut\",\"title\":\"…\",\"unit\":\"Rs\"," +
        "\"labels\":[\"Dec\",\"Jan\"],\"series\":[{\"name\":\"Card\",\"values\":[145000,0]}]} ```; ```stats [{\"label\":\"…\",\"value\":\"…\",\"note\":\"…\"}] ```; " +
        "```timeline [{\"when\":\"…\",\"title\":\"…\",\"detail\":\"…\"}] ```; ```progress [{\"label\":\"…\",\"value\":40,\"max\":100}] ```; " +
        "```mermaid flowchart TD A[Start] --> B[Next] ```. Each fence on its own lines, valid JSON inside. Do the arithmetic carefully and check that " +
        "rows add up to the totals. Never put a table inside a ``` fence: write the | rows as plain Markdown. A chart compares ONE unit on one " +
        "scale: never put nits, mAh, grams and prices in one chart; use one chart per metric, or a table. Name the unit in each series " +
        "(\"Battery (mAh)\"), with real units (mAh, not Ah). Show the visual in the FIRST answer; don't wait to be asked twice. " +
        "Never promise a table, chart or breakdown you don't include. No visual for small talk, thanks or a one-line answer."

    /** Whether a message is more than small talk, so the visual guide rides along with it. */
    fun substantive(message: String): Boolean {
        val t = message.trim().lowercase()
        return t.isNotBlank() && !LIGHT.containsMatchIn(t) && t.split(Regex("\\s+")).size >= 3
    }

    /** For the agent's JSON: the visual can ride in its own field, so it never has to be escaped inside "reply". */
    const val AGENT_FIELD = "\n\nVISUALS IN THE JSON. Put the visual inside \"reply\" as Markdown (a table, or a ``` fence), with \\n for each " +
        "new line, or in a separate \"visual\" string field with the same Markdown, which the app adds under your words. Never leave a promised breakdown out."

    /** The agent's "visual" field added to its reply: a screen object becomes an atlas-ui block, text is appended as it is. */
    fun merge(reply: String, visual: Any?): String = when (visual) {
        is JSONObject -> if ((visual.optJSONArray("blocks")?.length() ?: 0) > 0) reply.trimEnd() + "\n\n```atlas-ui\n" + visual.toString() + "\n```" else reply
        is String -> if (visual.isBlank() || reply.contains(visual.trim())) reply else reply.trimEnd() + "\n\n" + visual.trim()
        else -> reply
    }

    private val PROMISE = Regex("\\b(here('s| is| are)|below|as follows|the (exact |full |monthly |month-by-month )?(breakdown|split|table|chart|plan|schedule|steps)|let me show|i'?ll show)\\b", RegexOption.IGNORE_CASE)

    /** True when an answer says it shows something ("Here is the exact monthly breakdown…") but nothing follows. */
    fun promisesMissing(reply: String): Boolean {
        val r = reply.trim()
        if (r.isBlank() || !PROMISE.containsMatchIn(r)) return false
        val shown = r.contains("```") || Regex("(?m)^\\s*\\|.*\\|").containsMatchIn(r) ||
            Regex("(?m)^\\s*([-•*]|\\d+[.)])\\s+.*\\d").findAll(r).count() >= 2 ||
            Regex("\\d[\\d,.]{2,}").findAll(r).count() >= 4
        return !shown
    }

    /**
     * Numbers he's planning with, not telling Atlas happened: "I will get 150,000 a month, do the math", "I have to give my
     * mother 90,000". On Dec 15 the agent logged that 150,000 as income while he was asking for a debt split.
     */
    fun planning(message: String): Boolean {
        val t = message.lowercase()
        val told = Regex("\\b(log|record|note down|save (it|this|that)|add (it|this|that)|i (just )?(spent|paid|bought|received|earned|got paid|drank|ate|prayed)|just (spent|paid|got))\\b").containsMatchIn(t)
        if (told) return false
        return Regex("\\b(will (get|pay|have|give|earn|receive)|going to|gonna|have to (give|pay)|need to (give|pay)|plan|planning|budget|split|do the math|calculate|if i|what if|should i|could i|debts?|owe|loans?|till|until|by (january|february|march|april|may|june|july|august|september|october|november|december|next month|the end))\\b").containsMatchIn(t)
    }
}
