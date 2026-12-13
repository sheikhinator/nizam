package com.nizam.app.feature.duet

import android.content.Context
import com.nizam.app.AppContainer
import kotlinx.coroutines.flow.first

/**
 * The first minute, inside the chat. Before this the app opened on a welcome that never mentioned
 * an AI key, so the first thing a new person typed failed with "I need an AI key". Now Atlas asks
 * their name, then gets them set up with a key (pasted right into the chat, and kept off it), or
 * lets them skip. Nothing here needs the AI, because there may not be one yet.
 */
object Welcome {

    private fun p(c: Context) = c.getSharedPreferences("duet", 0)
    fun stage(c: Context) = p(c).getString("setup_stage", "")!!
    private fun set(c: Context, s: String) = p(c).edit().putString("setup_stage", s).apply()

    /** Can Atlas think yet: a key for any provider, or the phone's own model. */
    suspend fun hasAi(c: AppContainer): Boolean =
        runCatching { com.nizam.app.net.Router.endpoints(c.settingsRepository, c.appContext).any { it.key.isNotBlank() } }.getOrDefault(false) ||
            runCatching { com.nizam.app.net.LocalModel.available(c.appContext) }.getOrDefault(false)

    /** Opens the chat for someone new: ask their name, or skip to the key if Atlas already knows it. */
    suspend fun start(c: AppContainer) {
        val name = runCatching { c.settingsRepository.displayName.first() }.getOrDefault("")
        val atlas = runCatching { com.nizam.app.feature.presence.Presence.atlasName(c.appContext) }.getOrDefault("Atlas")
        if (name.isBlank()) {
            DuetStore.post(DuetStore.MAIN, "Hi, I'm $atlas. I keep your day in one chat: your tasks, money, prayers, notes and plans, and I can show any of them right here.")
            DuetStore.post(DuetStore.MAIN, "What should I call you?", chips = listOf("Skip"))
            set(c.appContext, "name")
        } else {
            DuetStore.post(DuetStore.MAIN, "Hi $name, I'm $atlas. I keep your day in one chat: your tasks, money, prayers, notes and plans, and I can show any of them right here.")
            askKey(c, DuetStore.MAIN)
        }
    }

    private val NAME_LEAD = Regex("^(hi|hello|hey|salam|assalam[ou] ?alaikum)?[ ,!]*(my name is|my name's|i am|i'm|im|it's|its|call me|this is|mera naam|naam)\\s+", RegexOption.IGNORE_CASE)

    /** "I'm Sheikh" → Sheikh. A question or a long sentence isn't a name. */
    fun nameFrom(text: String): String? {
        val t = text.trim().trimEnd('.', '!', ' ').replace(NAME_LEAD, "").trim().trimEnd('.', '!', ',')
        if (t.isBlank() || t.contains('?') || t.any { it.isDigit() } || t.length > 32) return null
        val words = t.split(Regex("\\s+"))
        if (words.size > 3) return null
        return words.joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
    }

    /** During setup, the chat answers here and the AI isn't asked. True when it handled the message. */
    suspend fun handle(c: AppContainer, channel: String, text: String): Boolean {
        if (channel != DuetStore.MAIN) return false
        val t = text.trim().lowercase()
        when (stage(c.appContext)) {
            "name" -> {
                if (t == "skip") {
                    DuetStore.post(channel, "No problem. Tell me your name whenever you like.")
                } else {
                    val n = nameFrom(text)
                    if (n == null) {
                        DuetStore.post(channel, "That doesn't look like a name. What should I call you?", chips = listOf("Skip"))
                        return true
                    }
                    runCatching { c.settingsRepository.setDisplayName(n) }
                    DuetStore.post(channel, "Nice to meet you, $n.")
                }
                askKey(c, channel)
                return true
            }
            "key" -> {
                if (t == "skip for now" || t == "skip") { done(channel, c, skipped = true); return true }
                if (t.startsWith("how do i get")) { howTo(channel); return true }
                if (hasAi(c)) { done(channel, c); return false }
                return false
            }
        }
        return false
    }

    /** Asks for a key with the key screen live in the chat, unless Atlas can already think. */
    suspend fun askKey(c: AppContainer, channel: String) {
        if (hasAi(c)) { done(channel, c); return }
        val shared = runCatching { com.nizam.app.net.Router.endpoints(c.settingsRepository, c.appContext).isNotEmpty() }.getOrDefault(false)
        if (shared) DuetStore.post(channel, "I can answer now through a free shared service, but it's slow and allows about one reply a minute. A free Gemini key makes me much quicker. Paste it here in the chat or in the box below, and I'll keep it out of the chat.",
            chips = listOf("How do I get a free key?", "Skip for now"))
        else DuetStore.post(channel, "To think and answer, I need an AI key. Gemini's is free. Paste it here in the chat or in the box below, and I'll keep it out of the chat.",
            chips = listOf("How do I get a free key?", "Skip for now"))
        DuetScreens.show(channel, com.nizam.app.ui.nav.Routes.KEYS)
        set(c.appContext, "key")
    }

    private fun howTo(channel: String) {
        DuetStore.post(channel, "It takes about a minute:\n\n1. Open aistudio.google.com/apikey and sign in with your Google account.\n" +
            "2. Tap **Create API key** and copy it.\n3. Come back and paste it here.", chips = listOf("Skip for now"))
    }

    /** Setup is over: say so once, with a few things to try. */
    fun done(channel: String, c: AppContainer, skipped: Boolean = false) {
        if (stage(c.appContext) == "done") return
        set(c.appContext, "done")
        DuetStore.post(channel,
            if (skipped) "Okay. You can add a key any time: just type \"api keys\". Until then I can still show your screens, like your tasks or prayer times."
            else "You're all set. Ask me anything, or try one of these.",
            chips = listOf("What's on my plate today?", "Prayer times", "Show my money", "What can you do?"))
    }

    // ── keys pasted into the chat ──

    private val KEYLIKE = Regex("[A-Za-z0-9_.\\-$/]{20,}")
    private val PREFIX = Regex("^(AIza|AQ\\.|sk-|hf_|gsk_|\\$2y\\$|xai-|pplx-|nvapi-)")

    /** Does the message hold an API key? Then it's added and never kept in the chat or in memory. */
    fun hasKey(text: String): Boolean = KEYLIKE.findAll(text).any { m ->
        PREFIX.containsMatchIn(m.value) || runCatching {
            com.nizam.app.net.Providers.PRESETS.any { it.keyPrefix.isNotBlank() && m.value.startsWith(it.keyPrefix) }
        }.getOrDefault(false)
    }

    suspend fun addKey(c: AppContainer, channel: String, text: String) {
        val got = runCatching { com.nizam.app.net.ApiKeys.importAll(c.appContext, c.settingsRepository, text) }.getOrDefault(emptyList())
        if (got.isEmpty()) {
            DuetStore.post(channel, "I couldn't tell which service that key is for. Paste it in the box on the key screen and I'll try again.")
            DuetScreens.show(channel, com.nizam.app.ui.nav.Routes.KEYS)
            return
        }
        DuetStore.post(channel, "Added your ${got.joinToString(" and ")} key. I didn't keep it in the chat.")
        if (stage(c.appContext) == "key") done(channel, c)
    }
}
