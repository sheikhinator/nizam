package com.nizam.app.net

import android.content.Context
import com.nizam.app.data.prefs.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Picks the right path and the right model for each message, so simple things are instant and only
 * real work pays for the full agent.
 *
 *  LOCAL — parsed on the phone (LocalCommands): no network at all
 *  CHAT  — a question or conversation: one streamed call on the fastest endpoint, words appear at once
 *  ACT   — something must change in the app, the phone or a connected tool: the full agent loop
 *
 * Every call also fails over: when the chosen provider rate-limits or is down, the next endpoint you
 * have a key for takes the request instead of the user seeing an error.
 */
object Router {

    /** Set once at startup so code without a Context (Ai.generate's failover) can still reach the offline model. */
    @Volatile var appContext: Context? = null

    fun online(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrElse { true }

    enum class Lane { LOCAL, CHAT, ACT }

    /** One place a request can go. kind is "GEMINI" or "OPENAI" (any OpenAI-compatible API). */
    data class Endpoint(val name: String, val kind: String, val url: String, val key: String, val model: String) {
        val isGroq get() = url.contains("groq.com")
        /** Groq counts declared max_tokens against its per-minute budget, so ask for less there. */
        fun cap(tokens: Int) = when {
            // Groq counts max_tokens against a small per-minute budget (about 8k), so asking for 4k output alone
            // triggers 413/429; its reasoning models get a little thinking room, never more than 2k in total
            isGroq -> if (Compat.reasoning(model)) minOf(tokens + 768, 2048) else minOf(tokens, 1024)
            // reasoning models think before they answer — give them room, or the answer comes back empty
            Compat.reasoning(model) -> (tokens + 2048).coerceAtMost(8000)
            else -> tokens
        }
    }

    // What needs DOING, wherever it sits in the message: a reminder, a log line, a link, fresh facts from the web, his
    // own mail or PC, Atlas's memory of past days. Everything else is talk, which gets Atlas's own voice on the fast lane.
    // (Before Dec 15 a single word like "make", "find", "family" or "goal" anywhere sent the message to the agent, so
    // "what should I make for dinner" got the stiff agent script instead of Atlas.)
    private val STRONG = Regex(
        "\\b(remind me|reminder|wake me|alarm|timer|" +
            "(?:add|put) .{1,60}? (?:to|on|in|into) (?:my |the )?(?:tasks?|list|calendar|to-?dos?|notes?|shopping|diary|journal)|" +
            "i (?:just |have |also )?(?:spent|paid|bought|drank|ate|prayed|offered|walked|ran|slept|took|gave|got paid|earned|received)|" +
            "spent \\d|\\d+\\s*(?:rs|pkr|rupees)|(?:rs|pkr)\\.?\\s*\\d|" +
            "https?://|www\\.|search (?:the web|online|for|google)|look (?:it |this |that )?up|google|on the (?:web|internet)|online|" +
            "(?:the |today'?s |latest |any |local |world )news|news (?:today|about|on|from)|headlines|weather|forecast|temperature|raining|rain today|cricket|score|exchange rate|dollar rate|petrol price|gold rate|stock price|" +
            "my (?:email|emails|inbox|gmail|mail|calendar|drive|notifications|messages|whatsapp|contacts|files|downloads|battery|screen time)|" +
            "(?:your|atlas'?s?|my|the) (?:pc|computer|linux|desktop|terminal)|on (?:the |your |my )?pc|" +
            "what (?:happened|did i do) (?:today|yesterday|this|last|on|at)|replay|timeline|do you remember|did i (?:ever|say|tell|mention)|forget (?:that|what|this|about|it)|recall|" +
            "brief me|briefing|open loops|anything open|subscriptions?|bills? (?:due|to pay|this month)|zakat|" +
            "when i (?:open|mention|see|get|arrive|leave|reach)|next time i|whenever|every time|" +
            "hidden hands|kept quiet|values check|github|repos?|api keys?|wonders|council|simulate)\\b",
        RegexOption.IGNORE_CASE
    )

    /** "how do I set an alarm on my phone" is a question about doing, not a request: talk, unless it's about his own things. */
    private val HOW_TO = Regex("^(?:how (?:do|can|should|would|could) (?:i|you|we|one)|how to|is there a way to|what(?:'s| is) the (?:best |easiest )?way to)\\b", RegexOption.IGNORE_CASE)
    private val HIS_OWN = Regex("\\bmy (?:email|emails|inbox|gmail|mail|calendar|drive|notifications|messages|pc|computer|tasks?|expenses?|money|budget)\\b", RegexOption.IGNORE_CASE)

    /** An instruction: an action verb first, after any "atlas,", "please", "can you"... */
    private val IMPERATIVE = Regex(
        "^(?:(?:hey|hi|ok|okay|yo)\\s+)?(?:atlas[,!:]?\\s+)?(?:(?:please|pls|plz|kindly|just|now|also|and|then|so)\\s+)*" +
            "(?:(?:can|could|would|will) (?:you|u)\\s+(?:please\\s+)?|go ahead and\\s+|i need you to\\s+|i want you to\\s+)?(?:please\\s+)?" +
            "(open|launch|call|ring|dial|text|sms|message|whatsapp|email|mail|send|reply|set|add|log|record|note|save|create|make|build|generate|" +
            "delete|remove|clear|cancel|remind|schedule|book|order|pay|play|pause|stop|start|resume|turn|switch|enable|disable|navigate|track|" +
            "mark|complete|finish|rename|change|update|edit|move|install|uninstall|search|find|look|google|download|share|copy|forget|pin|unpin|" +
            "show|take|run|check|scan|read|buy|tick|undo|mute|unmute|block|unblock|import|export|backup|restore|sync|connect|disconnect|put|" +
            "draw|split|transfer|convert|lock|unlock|close|restart|reboot|shut|use|wake|tell (?:ammi|abbu|amma|abba|mom|dad|my))\\b",
        RegexOption.IGNORE_CASE
    )

    /** A refinement of the last reply ("make it shorter"), or "tell me about…": talk, even though it starts with a verb. */
    private val REFINE = Regex("^(?:make|write|put|turn) (?:it|that|this|them)\\b|^(?:tell|show) me (?:a |an |about |how |why |what |more|something)|^(?:tell|show) me$", RegexOption.IGNORE_CASE)

    /** Going ahead with something Atlas just offered. */
    private val GO_AHEAD = Regex("^(?:yes|yeah|yep|yup|sure|ok do it|do it|go ahead|go for it|haan|han|ji|ji haan|kar do|karo|send it|proceed|confirm|approved?)\\b(?:[ .!,]+\\w{1,12}){0,2}[ .!]*$", RegexOption.IGNORE_CASE)

    /** Things that change after any model's training: new products, prices, specs, releases, news, scores, people in office. */
    private val FRESH = Regex("\\b(latest|newest|new (?:one|model|phone|version|release|launch)|this year'?s|" +
        "prices?|cost of|how much (?:is|does|are)|specs?|specifications|release date|releas(?:e|ed|ing)|launch(?:ed|es|ing)?|announced|rumou?rs?|" +
        "i ?phones?|ipads?|macbooks?|galaxy|samsung|pixel|oneplus|xiaomi|huawei|tecno|infinix|vivo|oppo|ps5|ps6|playstation|xbox|nintendo|switch 2|" +
        "tesla|gpu|rtx|nvidia|snapdragon|exchange rate|dollar rate|gold rate|petrol price|bitcoin|crypto|stock price|share price|" +
        "news|headlines|score|who won|won the|election|ceo of|president of|prime minister|weather in|forecast)\\b", RegexOption.IGNORE_CASE)

    /** True when the answer depends on facts newer than the model: look them up on the web first. */
    fun fresh(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.split(Regex("\\s+")).size < 2 || HIS_OWN.containsMatchIn(t)) return false
        if (Regex("^(?:please )?(?:remind|log|add|note|save|set|track|create|make|schedule|spent|paid)\\b|\\b(remind|log|add|note|save|set|track) (me|a|an|my|it|this)\\b").containsMatchIn(t)) return false
        if (Regex("\\bmy (?:\\w+ )?(score|price|prices|news|launch|release|specs)\\b").containsMatchIn(t)) return false
        if (Regex("\\b(?:good|bad|great|happy|sad|some) news\\b|\\bnews ?letter|\\bnews app\\b").containsMatchIn(t)) return false
        return FRESH.containsMatchIn(t)
    }

    /** Today's date for the model, whose own knowledge stops earlier. */
    fun today(now: java.util.Date = java.util.Date()): String =
        "Today is " + java.text.SimpleDateFormat("EEEE d MMMM yyyy", java.util.Locale.ENGLISH).format(now) + ". Your training is older than today. " +
        "For products, models, prices, specs, releases, news, scores, rates or people in office, use the web results or search_web and answer " +
        "from them; never say a product or event doesn't exist from memory alone. If you couldn't check, say what you know and that it may be out of date."

    /** Cheap, on-device routing — no model call to decide which model to call. */
    fun classify(text: String, useWeb: Boolean, hasAttachments: Boolean, mcpServers: List<String>): Lane {
        val t = text.trim().lowercase()
        if (useWeb || fresh(t)) return Lane.ACT
        if (mcpServers.any { it.isNotBlank() && t.contains(it.lowercase()) }) return Lane.ACT
        if (HOW_TO.containsMatchIn(t) && !HIS_OWN.containsMatchIn(t)) return Lane.CHAT
        if (STRONG.containsMatchIn(t)) return Lane.ACT
        if (REFINE.containsMatchIn(t)) return Lane.CHAT
        if (IMPERATIVE.containsMatchIn(t)) return Lane.ACT
        if (t.split(Regex("\\s+")).size <= 4 && GO_AHEAD.matches(t)) return Lane.ACT
        // talk: the fast lane answers in Atlas's voice, and hands real work back to the agent with the word ACT
        return Lane.CHAT
    }

    // ── fast lane: an optional second endpoint used for chat, e.g. Groq or Cerebras ──────────────

    private fun prefs(c: Context) = c.getSharedPreferences("router", 0)
    fun fastLane(c: Context): Endpoint? {
        val p = prefs(c)
        val url = p.getString("fast_url", "").orEmpty()
        val model = p.getString("fast_model", "").orEmpty()
        if (url.isBlank() || model.isBlank()) return null
        return Endpoint("Fast lane", "OPENAI", url.trimEnd('/') + "/chat/completions", p.getString("fast_key", "").orEmpty(), model)
    }
    fun setFastLane(c: Context, url: String, key: String, model: String) =
        prefs(c).edit().putString("fast_url", url.trim()).putString("fast_key", key.trim()).putString("fast_model", model.trim()).apply()
    fun fastLaneParts(c: Context) = Triple(
        prefs(c).getString("fast_url", "").orEmpty(), prefs(c).getString("fast_key", "").orEmpty(), prefs(c).getString("fast_model", "").orEmpty()
    )

    /** Several keys can share one slot — separated by commas, spaces or new lines. Atlas rotates through them. */
    fun keys(raw: String): List<String> {
        val many = raw.split(',', '\n', ';', ' ', '|', '\t').map { it.trim() }.filter { it.length >= 8 }.distinct()
        return many.ifEmpty { listOfNotNull(raw.trim().takeIf { it.isNotBlank() }) }
    }
    fun firstKey(raw: String) = keys(raw).firstOrNull().orEmpty()

    // Tested Sep 2026: the lite models answer in ~1 s with big free allowances; "flash-latest" (3.8 Flash) allows only
    // 20 free requests a day, so it's the last resort.
    val GEMINI_CHAIN = listOf("gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3-flash-preview", "gemini-flash-latest")
    // Concrete free slugs first — the "openrouter/free" router isn't enabled on every account
    val OPENROUTER_CHAIN = listOf("deepseek/deepseek-chat-v3.1:free", "meta-llama/llama-3.3-70b-instruct:free",
        "qwen/qwen-2.5-72b-instruct:free", "google/gemma-3-27b-it:free", "openrouter/free")

    /**
     * Every endpoint with credentials, expanded to each model × each key, the chosen provider first. For CHAT
     * the fast lane leads. Within a provider: your chosen model on every key, then the next model on every key —
     * a rate limit on one key moves to your next key before it moves to a weaker model.
     */
    suspend fun endpoints(settings: SettingsRepository, c: Context?, lane: Lane = Lane.ACT): List<Endpoint> {
        val ctx = c ?: appContext
        fun expand(name: String, kind: String, url: String, rawKey: String, models: List<String>, maxModels: Int): List<Endpoint> {
            val ks = keys(rawKey).ifEmpty { listOf("") }
            return models.filter { it.isNotBlank() }.distinct().take(maxModels).flatMap { m -> ks.map { k -> Endpoint(name, kind, url, k, m) } }
        }
        val geminiKey = settings.geminiApiKey.first()
        val gemini = if (geminiKey.isBlank()) emptyList() else settings.geminiModel.first().ifBlank { "gemini-flash-lite-latest" }.let { chosen ->
            expand("Gemini", "GEMINI", "https://generativelanguage.googleapis.com/v1beta/models", geminiKey, listOf(chosen) + GEMINI_CHAIN, 5)
        }
        val orKey = settings.openRouterKey.first()
        val openRouter = if (orKey.isBlank()) emptyList() else {
            val chosen = settings.openRouterModel.first().takeUnless { m -> m.isBlank() || m == "openrouter/free" }.orEmpty()
            expand("OpenRouter", "OPENAI", "https://openrouter.ai/api/v1/chat/completions", orKey, listOf(chosen) + OPENROUTER_CHAIN, 5)
        }
        val customUrl = settings.customUrl.first()
        val custom = if (customUrl.isBlank()) emptyList() else {
            val url = customUrl.trimEnd('/').let { if (it.endsWith("/chat/completions")) it else "$it/chat/completions" }
            expand("Custom", "OPENAI", url, settings.customKey.first(),
                ModelLists.chain(ctx, url, settings.customModel.first().ifBlank { "llama-3.3-70b-versatile" }), 3)
        }
        val fast = ctx?.let { fastLane(it) }?.let { f -> expand("Fast lane", "OPENAI", f.url, f.key, ModelLists.chain(ctx, f.url, f.model), 2) }.orEmpty()
        val primary = when (settings.aiProvider.first()) {
            "OPENROUTER" -> openRouter
            "CUSTOM" -> custom
            else -> gemini
        }
        val local = ctx?.takeIf { LocalModel.available(it) }?.let { Endpoint("On this phone", "LOCAL", "", "", LocalModel.file(it)?.name.orEmpty()) }
        val ordered = LinkedHashSet<Endpoint>().apply {
            // No internet: the on-device model answers straight away instead of every provider timing out
            if (local != null && ctx != null && !online(ctx)) add(local)
            // no internet: Atlas's own offline brain on its PC (inside the phone) next
            if (ctx != null && !online(ctx)) runCatching { com.nizam.app.feature.wonders.OfflineBrain.endpoint(ctx) }.getOrNull()?.let { add(it) }
            // Chat: the quickest good writers first, so the first word comes in about a second: GPT-OSS 120B on Groq and
            // Gemini Flash-Lite (asked together), then Flash 3.8 and 3.6, then GPT-OSS 120B free on OpenRouter.
            // The big Argon model only when "think harder" is on. A limit on any of them moves on in one hop.
            val gUrl = "https://generativelanguage.googleapis.com/v1beta/models"
            val gKeys = if (geminiKey.isBlank()) emptyList() else keys(geminiKey)
            fun g(m: String) = gKeys.map { Endpoint("Gemini", "GEMINI", gUrl, it, m) }
            val groq = (custom + fast + (ctx?.let { Providers.endpoints(it) }.orEmpty()))
                .filter { it.url.contains("groq.com") && it.key.isNotBlank() }
                .map { Endpoint("Groq", "OPENAI", it.url, it.key, "openai/gpt-oss-120b") }.distinctBy { it.key }
            val thinkHard = runCatching { com.nizam.app.feature.agent.ChatModes.think }.getOrDefault(false)
            // something he's waiting on (the agent's turn, a tool, a calculator): the quick capable models first, his chosen
            // model right after. Before Dec 15 the chosen model led here, so with a thinking model like 3.8 Flash every agent
            // step took tens of seconds. Groq's per-minute size limit still moves it back for long prompts (Tiers.fitToSize).
            if (lane == Lane.ACT && quiet.get() != true && !thinkHard) {
                addAll(g("gemini-flash-lite-latest"))
                addAll(groq)
            }
            if (lane == Lane.CHAT) {
                val orFree = if (orKey.isBlank()) emptyList() else keys(orKey).map {
                    Endpoint("OpenRouter", "OPENAI", "https://openrouter.ai/api/v1/chat/completions", it, "openai/gpt-oss-120b:free") }
                if (thinkHard) addAll(g("gemini-4-argon"))
                // tested on his phone Dec 15: Groq's first word in ~1 s, Gemini 3.8 Flash in ~41 s. Groq and Flash-Lite race;
                // the bigger Flash models only back them up
                addAll(groq)
                addAll(g("gemini-flash-lite-latest"))
                addAll(g("gemini-3.8-flash"))
                addAll(g("gemini-3.6-flash"))
                addAll(orFree)
                addAll(fast.filter { it.model == fast.firstOrNull()?.model })
            }
            primary.firstOrNull()?.let { p -> addAll(primary.filter { it.model == p.model }) }
            // the other providers' best model before anyone's second-best, so one provider's bad day costs one hop
            listOf(gemini, custom, openRouter, fast).forEach { l -> l.firstOrNull()?.let { add(it) } }
            listOf(gemini, custom, openRouter, fast).forEach { addAll(it) }
            // the free-provider pool (Cerebras, Mistral, GitHub Models, NVIDIA, SambaNova, OpenCode Zen, Pollinations, Ollama…)
            // keyless Pollinations gives one reply per 45 seconds per phone: keep it for what you asked, never for quiet background work
            ctx?.let { cx -> Providers.endpoints(cx).filterNot { e -> quiet.get() == true && e.key.isBlank() && e.url.contains("pollinations") }
                .forEach { e -> addAll(expand(e.name, e.kind, e.url, e.key, ModelLists.chain(cx, e.url, e.model), 2)) } }
            local?.let { add(it) }
            // last resort, when nothing else answers: Folax, the assistant built into Infinix/Tecno/itel phones
            ctx?.takeIf { quiet.get() != true && folaxBackup(it) && com.nizam.app.feature.jarvis.Folax.available(it) }?.let { add(Endpoint("Folax", "FOLAX", "", "", "folax")) }
        }
        // a teammate in a mixed team asks for its own mind first (Gemini, Groq, Astra, the phone's own model…)
        val pref = prefer.get()
        if (pref.isNullOrBlank()) return ordered.toList()
        return ordered.toList().sortedBy { e -> if (e.name.contains(pref, true) || e.model.contains(pref, true) || e.url.contains(pref, true) || (pref == "local" && e.kind == "LOCAL")) 0 else 1 }
    }

    /** Set (via prefer.asContextElement("gemini")) to put one provider first for this piece of work only. */
    val prefer = ThreadLocal<String?>()

    /** Set (via quiet.asContextElement(true)) for background thinking, which must never take over the screen with Folax. */
    val quiet = ThreadLocal<Boolean>()

    fun folaxBackup(c: Context) = c.getSharedPreferences("local_model", 0).getBoolean("folax_backup", true)
    fun setFolaxBackup(c: Context, on: Boolean) = c.getSharedPreferences("local_model", 0).edit().putBoolean("folax_backup", on).apply()

    /** Worth trying the next provider? Rate limits, overload and timeouts yes; a bad request no. */
    fun shouldFailOver(e: Throwable): Boolean {
        val m = (e.message ?: e.javaClass.simpleName).lowercase()
        return listOf("429", "500", "502", "503", "504", "rate", "quota", "overload", "unavailable", "timeout",
            "timed out", "exhausted", "401", "403", "unable to resolve", "failed to connect", "busy", "rejected",
            "no ai provider", "no gemini", "no openrouter", "no custom endpoint").any { m.contains(it) } ||
            e is java.io.IOException
    }

    /**
     * Opens the TLS connection to the provider before the user hits send. The handshake is a third
     * of first-token latency on mobile networks; keep-alive then reuses the warm socket.
     */
    suspend fun warm(settings: SettingsRepository, c: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val all = endpoints(settings, c, Lane.CHAT)
            // once a day, learn which models each provider offers, so a failing model has a working neighbour to fall back to
            all.filter { it.kind == "OPENAI" }.distinctBy { it.url }.forEach { e -> runCatching { ModelLists.refresh(c, e.url, e.key) } }
            all.filter { it.url.isNotBlank() }.distinctBy { URL(it.url).host }.take(2).forEach { e ->
                val host = URL(e.url).let { "${it.protocol}://${it.host}/" }
                (URL(host).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"; connectTimeout = 4000; readTimeout = 4000
                    runCatching { responseCode }
                    runCatching { inputStream.close() }
                }
            }
        }
    }
}
