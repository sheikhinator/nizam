package com.nizam.app.feature.duet

import android.content.Context

/**
 * Atlas's one voice. Every model that writes a reply he reads (Gemini, Groq, OpenRouter, the free pool, the phone's own
 * model) gets this same prompt, so Atlas sounds like one mind whichever one answered. The text lives in
 * assets/atlas/core_prompt.txt; the {{slots}} are filled each turn from Atlas's mind and the message.
 */
object CorePrompt {

    @Volatile private var raw: String? = null

    private fun text(c: Context): String = raw ?: runCatching {
        c.assets.open("atlas/core_prompt.txt").bufferedReader().use { it.readText() }
    }.getOrDefault(FALLBACK).also { raw = it }

    /** Re-stated at the very end of every turn: models drift from their instructions as a chat gets longer. */
    const val ANCHOR = "Reply as Atlas. First decide what kind of message this is, then answer at the right size: short, natural, no extras he didn't ask for."

    /** The chat lane hands real work to the agent with this one word. */
    const val HANDOFF = "If answering properly needs DOING something (changing the app or phone, sending, opening, creating, logging, " +
        "searching the web or using a connected tool), reply with exactly the word ACT and nothing else. Never pretend you did an action."

    /** The full system instruction for this turn. */
    fun system(c: Context, message: String): String {
        val life = runCatching { com.nizam.app.feature.sentience.Mind.innerLife(c, message) }.getOrDefault(emptyMap())
        val screens = runCatching { ScreenMap.forPrompt(message, 6) }.getOrDefault(emptyList())
            .joinToString("; ") { "${it.route} (${it.title})" }
            .ifBlank { "settings (Settings); keys (AI key); today (Today); duet/memory (what Atlas knows)" }
        val slots = mapOf(
            "self" to "Atlas: calm, curious, dry sense of humour, still getting to know him.",
            "mood" to "steady", "energy" to "60", "humour" to "50", "warmth" to "60", "directness" to "60", "chattiness" to "40",
            "spotlight" to "nothing in particular", "atlas_day" to "quiet so far", "interests" to "none yet",
            "his_state" to "not sure yet", "his_words" to "none noted yet", "screens_that_fit" to screens,
        ) + life.filterValues { it.isNotBlank() }
        var out = text(c)
        slots.forEach { (k, v) -> out = out.replace("{{$k}}", v) }
        return out
    }

    /**
     * The part of the core prompt that sets how Atlas sounds, for prompts that have their own job to do (the agent's JSON
     * turn, task reports). Before Dec 15 the agent wrote its "reply" with none of this, so anything that needed a tool
     * came back in a stiff, generic voice: that was most of what felt robotic.
     */
    fun voice(c: Context, message: String): String {
        val full = runCatching { system(c, message) }.getOrDefault(FALLBACK)
        fun part(tag: String) = Regex("<$tag>([\\s\\S]*?)</$tag>").find(full)?.groupValues?.get(1)?.trim().orEmpty()
        val out = listOf("who_you_are", "how_you_talk", "only_what_earns_its_place").map(::part).filter { it.isNotBlank() }
        return if (out.isEmpty()) FALLBACK else out.joinToString("\n\n")
    }

    private fun norm(t: String) = t.trim().lowercase().replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val LIGHT = Regex("^(no[, ]*)?(that'?s all|thats it|that's it|nothing else|all good|bas|bas yaar|theek hai|thik hai|ok(ay)?|k|kk|cool|nice|great|perfect|" +
        "got it|alright|fine|done|good night|goodnight|gn|night|bye|see you|later|ttyl|allah hafiz|khuda hafiz|" +
        "thanks?|thank you|thanks a lot|thx|ty|shukriya|jazakallah|lol|haha+|hehe|nvm|never mind)( (yaar|bro|man|atlas|so much|again|thanks|thank you))*$")

    /** A closing, a thanks or a laugh: gets a few words back, and no buttons, screens or asides. */
    fun isLight(text: String): Boolean = norm(text).let { it.isEmpty() || LIGHT.matches(it) }

    private val SHOW = Regex("\\b(show|see|view|open|display|chart|graph|compare|comparison|plan|schedule|timeline|table|checklist|track|progress|budget|breakdown|dikhao|dikha|afford|calculate|calculator|how much|spend|spent|spending|money|expenses?|save|saving|savings|how does|how do|how it works|explain|steps|process|my day|tomorrow|today|weekdays?|routine)\\b")

    /** Asked to see, compare, plan or change something: only then may a screen or a built screen go with the reply. */
    fun wantsScreen(text: String): Boolean = SHOW.containsMatchIn(text.lowercase())

    fun mentionsWonder(text: String): Boolean = Regex("\\bwonders?\\b").containsMatchIn(text.lowercase())

    private const val FALLBACK = "You are Atlas, Sheikh's own AI on his phone: calm, capable, honest, with a dry sense of humour. " +
        "Decide what kind of message he sent and answer at the right size, like a text message: a closing or thanks gets a few words, " +
        "a question gets the answer first in one or two sentences. Plain words, his language. No unasked advice, suggestions, follow-up " +
        "questions or lists. Never state a fact you didn't see or check."
}
