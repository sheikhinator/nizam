package com.nizam.app.feature.duet

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.Actions
import com.nizam.app.feature.agent.AgentLoop
import com.nizam.app.feature.agent.ChatModes
import com.nizam.app.feature.agent.Converse
import com.nizam.app.feature.agent.Learner
import com.nizam.app.feature.agent.Snapshot
import com.nizam.app.net.Ai
import com.nizam.app.net.Router
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * How Atlas works in Duet mode: answers in short texts, hands long work to background tasks that
 * report back, asks before anything that sends, spends or deletes, and keeps the Tasks page true.
 */
object DuetBrain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _typing = MutableStateFlow<Set<String>>(emptySet())
    /** Channels (and task threads) where Atlas is writing right now. */
    val typing: StateFlow<Set<String>> = _typing
    private val _streaming = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The reply as it streams in, per channel. */
    val streaming: StateFlow<Map<String, String>> = _streaming
    private val running = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    fun isRunning(id: String) = id in running

    /** A few words on what Atlas is doing right now, per chat, for the status pill under the mark. */
    private val _doing = MutableStateFlow<Map<String, String>>(emptyMap())
    val doing: StateFlow<Map<String, String>> = _doing
    fun setDoing(ch: String, what: String?) { _doing.value = if (what == null) _doing.value - ch else _doing.value + (ch to what) }

    /** For screenshots and previews: shows Atlas as busy in a chat without sending anything. */
    fun preview(ch: String, doingWhat: String?) { if (doingWhat == null) typingOff(ch) else { _typing.value = _typing.value + ch; setDoing(ch, doingWhat) } }

    private fun typingOn(ch: String) { _typing.value = _typing.value + ch; if (ch !in _doing.value) setDoing(ch, "Thinking it through") }
    private fun typingOff(ch: String) { _typing.value = _typing.value - ch; _streaming.value = _streaming.value - ch; setDoing(ch, null) }

    private const val STYLE = """Write the way a friendly, sharp chief of staff texts: lead with the answer or the point in one short sentence,
then at most two short paragraphs (blank line between them). Keep most replies under 60 words unless they asked for detail or a list.
Plain everyday words, contractions, no headings, no stock phrases. Options go as a numbered list, one line each, opening with the
option's name in bold and a colon. Ask at most one question, at the end. When you need their yes for a step, start that question with "Should I"."""

    // ─────────────────────────────── the chat ───────────────────────────────

    /** Welcome once, so the home never opens empty. Someone new is asked their name and set up with a key, in the chat. */
    fun welcome(c: Context) {
        DuetStore.load(c)
        if (DuetStore.inChannel(DuetStore.MAIN).isNotEmpty()) return
        if (DuetPrefs.tipsShown(c) && Welcome.stage(c) == "done") return
        DuetPrefs.markTips(c)
        val container = runCatching { com.nizam.app.feature.omni.O.container(c) }.getOrNull()
        if (container != null) { scope.launch { runCatching { Welcome.start(container) } }; return }
        val name = runCatching { com.nizam.app.feature.presence.Presence.atlasName(c) }.getOrDefault("Atlas")
        DuetStore.post(DuetStore.MAIN, "Hi, I'm $name. I keep your day in one chat: your tasks, money, prayers, notes and plans, and I can show any of them right here.",
            chips = listOf("What's on my plate today?", "Prayer times", "Show my money", "What can you do?"))
    }

    private val TASK_VERB = Regex("^(/task\\b|research|plan|find me|find out|look into|compare|write me|draft|build|prepare|organi[sz]e|make me a|create a plan|work out|figure out|put together|shortlist|investigate|track down|sort out|go through)")

    /** Would Duet hand this to a thread? Long, multi-step jobs: yes. Quick questions and small actions: no. */
    fun wantsTask(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.startsWith("/task")) return true
        return (TASK_VERB.containsMatchIn(t) && t.length > 40) || t.length > 320
    }

    fun send(c: AppContainer, channel: String, raw: String, files: List<com.nizam.app.feature.attach.Attachment> = emptyList()) {
        val text = raw.trim().ifEmpty { if (files.isNotEmpty()) "Have a look at ${if (files.size == 1) "this file" else "these files"}." else "" }
        if (text.isEmpty()) return
        DuetStore.load(c.appContext)
        DuetStore.clearChips(channel)
        // an API key pasted into the chat is added, and never kept in the chat or in memory
        val livingKey = com.nizam.app.feature.living.LivingHooks.isApiKey(text)
        val keyed = livingKey || Welcome.hasKey(text)
        val shown = if (keyed) "🔑 An API key (kept out of the chat)" else text
        val before = DuetStore.inChannel(channel)
        val prevUser = before.lastOrNull { it.fromUser }?.text.orEmpty()
        val prevReply = before.lastOrNull { !it.fromUser && it.kind == "text" && it.text.isNotBlank() }?.text.orEmpty()
        DuetStore.post(channel, if (files.isEmpty()) shown else com.nizam.app.feature.attach.Attachments.label(files) + "\n" + shown, fromUser = true)
        scope.launch {
            if (livingKey) { DuetStore.post(channel, com.nizam.app.feature.living.LivingHooks.saveKey(c.appContext, text)); return@launch }
            if (keyed) { Welcome.addKey(c, channel, text); return@launch }
            if (files.isNotEmpty()) {
                if (runCatching { com.nizam.app.feature.wonders.WonderTalk.onFiles(c, channel, text, files) }.getOrDefault(false)) return@launch
                // files go to whatever answers: read once (pictures and PDFs by a model that can see), then the notes ride along
                if (runCatching { com.nizam.app.feature.living.LivingHooks.onFiles(c, channel, files) }.getOrDefault(false)) return@launch
                typingOn(channel); setDoing(channel, "Reading ${if (files.size == 1) files[0].name else "${files.size} files"}")
                val notes = runCatching { com.nizam.app.feature.attach.Attachments.digest(c.settingsRepository, files, text) }.getOrDefault("")
                typingOff(channel)
                reply(c, channel, text, notes)
                return@launch
            }
            if (!ChatModes.private) runCatching { c.agentMemory.addTurn(true, text) }
            runCatching { com.nizam.app.feature.next12.Moments.onSaid(c.appContext, text) }
            if (!ChatModes.private && prevReply.isNotBlank() && com.nizam.app.feature.next12.Lessons.isCorrection(text))
                runCatching { com.nizam.app.feature.next12.Lessons.fromCorrection(c, prevUser, prevReply, text) }
            if (!ChatModes.private) runCatching { com.nizam.app.feature.living.Living.ingest(c.appContext, "user", text) }
            if (!ChatModes.private) runCatching { com.nizam.app.feature.living.Growth.feedback(c.appContext, text) }
            if (!ChatModes.private) com.nizam.app.feature.sentience.Mind.onUser(c.appContext, text)
            if (runCatching { com.nizam.app.feature.sentience.MindTalk.onCommand(c, channel, text) }.getOrDefault(false)) return@launch
            if (runCatching { com.nizam.app.feature.wonders.WonderTalk.onCommand(c, channel, text) }.getOrDefault(false)) return@launch
            if (runCatching { com.nizam.app.feature.living.LivingHooks.onUser(c, channel, text) }.getOrDefault(false)) return@launch
            if (Welcome.handle(c, channel, text)) return@launch
            // the council, inside the one chat: six advisors argue it out, then a verdict
            if (text.startsWith("/council", true)) {
                val q = text.drop(8).trim()
                if (q.isBlank()) { DuetStore.post(channel, "What should the council weigh? Write it after /council."); return@launch }
                typingOn(channel)
                val session = runCatching {
                    com.nizam.app.feature.council.CouncilEngine { c }.convene(q, com.nizam.app.feature.council.CouncilMode.AUTO, emptyList(), emptyList())
                }
                typingOff(channel)
                session.onSuccess { s ->
                    for (turn in s.turns) {
                        val who = if (turn.kind == "VERDICT") "Verdict" else (com.nizam.app.feature.council.Council.byId(turn.speaker)?.name ?: "Arbiter")
                        DuetStore.post(channel, "**$who:** ${turn.text}")
                        delay(350)
                    }
                }.onFailure { e -> DuetStore.post(channel, "The council couldn't meet just now: ${com.nizam.app.ui.components.Feedback.friendly(e)}") }
                return@launch
            }
            if (pinWords(c.appContext, channel, text)) return@launch
            if (iconWords(c.appContext, channel, text)) return@launch
            if (direct(channel, text)) return@launch
            if (wantsTask(text)) {
                val req = text.removePrefix("/task").trim()
                typingOn(channel)
                delay(450)
                val ack = listOf("On it.", "Starting on that now.", "I'll take that on.", "Leave it with me.").random()
                typingOff(channel)
                val t = startTask(c, req, channel)
                DuetStore.post(channel, ack, kind = "taskref", taskId = t.id)
                return@launch
            }
            reply(c, channel, text)
        }
    }

    /**
     * A short message that only names a screen ("api keys", "show my money") shows that screen at once.
     * The model isn't asked, so it can't guess the wrong screen or describe one it can't see.
     */
    /** "pin my money", "unpin": keeps a screen live at the top of the chat, or takes it away. */
    fun pinWords(ctx: android.content.Context, channel: String, text: String): Boolean {
        if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) return false
        val t = text.trim().trimEnd('.', '!').lowercase()
        if (t == "unpin" || t == "unpin it" || t == "unpin that" || t.startsWith("unpin ")) {
            Pins.load(ctx)
            val was = Pins.route.value
            if (was == null) DuetStore.post(channel, "Nothing is pinned right now.")
            else { Pins.unpin(ctx); DuetStore.post(channel, "Unpinned ${DuetScreens.title(was)}.") }
            return true
        }
        val m = Regex("^pin (?:the |my )?(.+?)(?: (?:to|at) the top)?$").find(t) ?: return false
        val what = m.groupValues[1].trim()
        if (what == "it" || what == "that" || what == "this") {
            val last = DuetStore.inChannel(channel).lastOrNull { it.kind == "screen" }?.payload
            if (last.isNullOrBlank()) { DuetStore.post(channel, "Which screen should I pin? Say something like \"pin prayer times\"."); return true }
            Pins.pin(ctx, last); DuetStore.post(channel, "Pinned ${DuetScreens.title(last)} to the top. Say \"unpin\" to take it away."); return true
        }
        val e = ScreenMap.best(what) ?: return false
        val r = ScreenMap.fix(e.route) ?: return false
        Pins.pin(ctx, r)
        DuetStore.post(channel, "Pinned ${DuetScreens.title(r)} to the top. It stays live while we talk. Say \"unpin\" to take it away.")
        return true
    }

    /** "change the app icon", "use the halo icon": shows the icon picker, or switches straight to the one named. */
    fun iconWords(ctx: android.content.Context, channel: String, text: String): Boolean {
        val t = text.trim().trimEnd('.', '!', '?').lowercase()
        if (!Regex("\\b(icon|icons|logo)\\b").containsMatchIn(t)) return false
        if (!Regex("\\b(change|set|switch|use|make|pick|choose|want|show|new|different|another)\\b").containsMatchIn(t) && t.split(" ").size > 3) return false
        val named = Regex("\\b(?:to|the|a|use|make it|pick)\\s+(.+?)\\s*(?:icon|one)?$").find(t)?.groupValues?.get(1)
        val v = named?.let { com.nizam.app.feature.icon.AppIcons.match(it) } ?: com.nizam.app.feature.icon.AppIcons.match(t.replace(Regex("\\b(app|icon|icons|logo|change|set|switch|the|my|to|use|make|it)\\b"), " ").trim())
            ?.takeIf { t.replace(Regex("\\b(app|icon|icons|logo|change|set|switch|the|my|to|use|make|it|a|new|please)\\b"), "").isNotBlank() }
        if (v != null) {
            if (com.nizam.app.feature.icon.AppIcons.apply(ctx, v.key))
                DuetStore.post(channel, "Done, Atlas now wears the ${v.name} icon. Your home screen shows it once you leave Atlas.")
            else DuetStore.post(channel, "This launcher wouldn't take the change. You can still pick one here.")
            DuetScreens.show(channel, "duet/appicon")
            return true
        }
        DuetStore.post(channel, "Here are the icons. Tap one, or tell me its name, like \"halo\".")
        DuetScreens.show(channel, "duet/appicon")
        return true
    }

    fun direct(channel: String, text: String): Boolean {
        if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) return false
        val e = ScreenMap.direct(text) ?: return false
        DuetStore.post(channel, "Here it is.")
        DuetScreens.show(channel, e.route)
        return true
    }

    private suspend fun reply(c: AppContainer, channel: String, text: String, fileNotes: String = "") {
        typingOn(channel)
        com.nizam.app.feature.next12.Sources.start()
        val channelNote = if (channel == DuetStore.MAIN) "" else {
            val ch = DuetStore.channel(channel)
            val recent = DuetStore.inChannel(channel).takeLast(10).joinToString("\n") { (if (it.fromUser) "User: " else "Atlas: ") + it.text.take(300) }
            "This conversation is in the user's \"${ch.name}\" channel, kept for that subject.\nRecent in this channel:\n$recent"
        }
        val waiting = DuetStore.tasks.value.filter { it.readyForYou }.take(5)
        val taskNote = if (waiting.isEmpty()) "" else "Tasks waiting on the user: " + waiting.joinToString("; ") { "${it.title} (${label(it.state)})" }
        val screenNote = if (com.nizam.app.ui.nav.OneAtlas.SINGLE) AtlasMind.screenNote(text) else ""
        try {
            val servers = runCatching { com.nizam.app.feature.mcp.Mcp.servers(c.appContext).filter { it.enabled }.map { it.name } }.getOrDefault(emptyList())
            val lane = Router.classify(text, false, fileNotes.isNotBlank(), servers)
            setDoing(channel, laneWords(lane.name))
            val chat: String? = if (lane != Router.Lane.CHAT) null else runCatching {
                // Atlas's core voice comes from its core prompt; only what this message needs rides along with it
                // the visual this answer needs, picked on the phone from his words and the last few lines (a split, a plan, a flow…)
                val previous = runCatching { DuetStore.inChannel(channel).takeLast(4).joinToString("\n") { it.text.take(600) } }.getOrDefault("")
                val visualHint = com.nizam.app.feature.agent.Visuals.hint(text, previous)
                val screens = CorePrompt.wantsScreen(text)
                // "what's new?" is answered from Atlas's own build notes, never from a guess
                val newsNote = if (!WHATS_NEW_ASK.containsMatchIn(text.lowercase())) "" else runCatching {
                    val log = com.nizam.app.feature.platform2.Changelog.read(c.appContext).take(10)
                    if (log.isEmpty()) "Atlas has no build notes on this phone. If he asks what's new, say you don't have the list here and offer the What's new screen [open:nx/whatsnew]."
                    else "Atlas's real recent changes, newest first, from its own build notes. If he asks what's new, answer only from these, in plain words, " +
                        "and never mention a change that isn't here:\n" + log.joinToString("\n") { "- " + it.text.replace(Regex("\\s*\\[(release|shots)]"), "").take(220) }
                }.getOrDefault("")
                val wonders = runCatching { com.nizam.app.feature.wonders.WonderTalk.promptBlock(c.appContext) }.getOrDefault("")
                    .let { w -> if (CorePrompt.mentionsWonder(text)) w else w.substringBefore("You also have wonders").trim() }
                // Roman Urdu mirror: when he writes in Roman Urdu, Atlas answers in it too
                val romanNote = if (com.nizam.app.ui.harmony.Harmony.romanMirror && runCatching { com.nizam.app.feature.future.Lang.mode() }.getOrDefault("en") == "en" &&
                    com.nizam.app.ui.harmony.RomanUrdu.looks(text)) com.nizam.app.ui.harmony.RomanUrdu.NOTE else ""
                com.nizam.app.ui.harmony.BrainSize.lastAsk = text
                Converse.chat(c, text, extraContext = listOf(romanNote, newsNote,
                    if (visualHint.isBlank() && !com.nizam.app.feature.agent.Visuals.substantive(text)) "" else com.nizam.app.feature.agent.Visuals.GUIDE + "\n" + visualHint,
                    com.nizam.app.net.Router.today(),
                    if (screens) com.nizam.app.feature.genui.GenUi.PROMPT else "", channelNote, taskNote,
                    if (screens) screenNote else "", fileNotes,
                    if (ChatModes.private || CorePrompt.isLight(text)) "" else runCatching { com.nizam.app.feature.living.Living.recall(c.appContext, text) }.getOrDefault(""),
                    wonders).filter { it.isNotBlank() }.joinToString("\n\n")) { d ->
                    if (_doing.value[channel] != "Writing") setDoing(channel, "Writing")
                    _streaming.value = _streaming.value + (channel to ((_streaming.value[channel] ?: "") + d))
                }
            }.getOrNull()
            com.nizam.app.ui.harmony.BrainSize.lastAsk = ""
            _streaming.value = _streaming.value - channel
            if (chat != null) runCatching {
                com.nizam.app.feature.sentience.MindStore.log(c.appContext, "reply",
                    "Answered with ${com.nizam.app.net.Streaming.lastRoute}; first word after ${com.nizam.app.net.Streaming.lastFirstWordMs} ms")
            }
            val outcome = if (chat != null) AgentLoop.Outcome(chat, emptyList()) else
                runCatching { c.agentLoop.run(listOf(text, fileNotes, channelNote.ifBlank { "" }.let { if (it.isBlank()) "" else "($it)" }).filter { it.isNotBlank() }.joinToString("\n\n"), Router.fresh(text), false) }
                    .getOrElse { e ->
                        if (e is com.nizam.app.net.Ai.MissingKeyException) AgentLoop.Outcome("I need an AI key before I can think. Add one here and send your message again. [open:${com.nizam.app.ui.nav.Routes.KEYS}]", emptyList())
                        else AgentLoop.Outcome("I couldn't do that just now: ${com.nizam.app.ui.components.Feedback.friendly(e)}", emptyList())
                    }
            val (saidText, screen) = com.nizam.app.feature.genui.GenUi.extract(AtlasMind.clean(outcome.reply))
            val replyText = buttonsOut(saidText).ifBlank { if (screen != null) "Here it is." else "Done." }
            val hasButtons = replyText.contains("```next")
            val sources = runCatching { com.nizam.app.feature.next12.Sources.forReply(replyText) }.getOrDefault("")
            val parts = if (DuetPrefs.splitBubbles(c.appContext) && sources.isEmpty()) bubbles(replyText) else listOf(replyText)
            parts.forEachIndexed { i, p ->
                if (i > 0) delay(520L + minOf(900L, p.length * 6L))
                val last = i == parts.lastIndex
                // buttons only when the reply asks something or offers choices: never on a goodnight, a thanks or a plain answer
                val wantsButtons = last && outcome.pendingApproval.isEmpty() && screen == null && !CorePrompt.isLight(text) && !hasButtons
                val asks = replyText.trimEnd('*', ' ', ')').endsWith("?") || options(replyText).size >= 2
                val posted = DuetStore.post(channel, p, payload = if (last) sources else "",
                    chips = if (wantsButtons) chipsFor(replyText) else emptyList())
                if (wantsButtons && asks) smartChips(c, posted.id, text, replyText)
            }
            if (screen != null) { delay(260); DuetStore.post(channel, runCatching { org.json.JSONObject(screen).optString("title") }.getOrDefault(""), kind = "genui", payload = screen) }
            // a step the reply already says in words needs no card of its own
            val news = outcome.steps.filterNot { st -> AtlasMind.stepLine(st.summary).trim().let { l -> l.length > 6 && replyText.contains(l.take(48), ignoreCase = true) } }
            if (news.isNotEmpty()) {
                val routes = outcome.steps.flatMap { AtlasMind.opens(it.summary) }.distinct().take(3)
                DuetStore.post(channel, "", kind = "card", card = DCard(
                    "What I did", sections = news.take(8).map { (if (it.ok) "✓ " else "✕ ") + AtlasMind.stepLine(it.summary) },
                    buttons = if (com.nizam.app.ui.nav.OneAtlas.SINGLE) emptyList() else routes.map { r -> DButton("open:$r", "Open " + AtlasMind.titleFor(r)) }))
            }
            if (com.nizam.app.ui.nav.OneAtlas.SINGLE) {
                // one screen: what the reply shows, it shows live in the chat. A screen a step only mentions shows when they asked to see it
                val said = AtlasMind.opens(outcome.reply)
                val stepped = outcome.steps.flatMap { AtlasMind.opens(it.summary) }.filter { DuetScreens.asked(text) || it == com.nizam.app.ui.nav.Routes.KEYS || it.startsWith("repos/") || it.startsWith("atlas/") || it.startsWith("genui:") } +
                    // a tool the AI chose to show ("News is shown in the chat") really shows; before, it said so and nothing appeared
                    outcome.steps.filter { it.ok && it.action in setOf("use_tool", "open_screen", "browser_open") }.flatMap { AtlasMind.opens(it.summary) }
                (said + stepped).distinct().take(2).forEach { DuetScreens.show(channel, it) }
            }
            if (outcome.pendingApproval.isNotEmpty()) postApproval(channel, outcome.pendingApproval, null)
            if (!ChatModes.private) com.nizam.app.feature.sentience.Mind.onReply(c.appContext, text, replyText, outcome.steps.count { !it.ok }, outcome.steps.count { it.ok })
            if (channel == DuetStore.MAIN && outcome.pendingApproval.isEmpty() && !CorePrompt.isLight(text)) com.nizam.app.feature.sentience.MindTalk.aside(c.appContext, text)?.let { delay(1400); DuetStore.post(channel, it) }
            if (!ChatModes.private) runCatching { c.agentMemory.addTurn(false, replyText) }
            if (!ChatModes.private) runCatching { Learner.learn(c, text, replyText) }
            if (!ChatModes.private) runCatching {
                com.nizam.app.feature.living.Living.ingest(c.appContext, "atlas", replyText)
                com.nizam.app.feature.living.Growth.noteAdvice(c.appContext, replyText)
                com.nizam.app.feature.living.Growth.distil(c.appContext, text, replyText)
            }
        } finally { typingOff(channel) }
    }

    private val WHATS_NEW_ASK = Regex("what'?s new|whats new|what is new|what changed|what'?s changed|latest update|new update|new build|this build|release notes|changelog|kya naya")

    /**
     * Buttons a model wrote as bare JSON (a [{"label":…,"kind":…,"detail":…}] list at the end of its reply) become real
     * buttons; anything that isn't a valid list is dropped. Raw JSON never shows in the chat.
     */
    private val BUTTON_JSON = Regex("(?:^|\\n)\\s*(\\[\\s*\\{[\\s\\S]*\"label\"[\\s\\S]*\\}\\s*\\])\\s*$")

    fun buttonsOut(reply: String): String = runCatching { buttonsOut0(reply) }.getOrDefault(reply)

    private fun buttonsOut0(reply: String): String {
        // Android's regex engine needs } and ] escaped, unlike desktop Java
        val m = runCatching { BUTTON_JSON.find(reply) }.getOrNull() ?: return reply
        val json = m.groupValues[1].trim()
        val head = reply.substring(0, m.range.first).trimEnd()
        // already inside a ```next fence: leave it to the button renderer
        if (head.trimEnd().endsWith("```next") || head.contains(Regex("```\\w*\\s*$"))) return reply
        val ok = runCatching { com.nizam.app.ui.components.NextSteps.fromFence(json) }.getOrNull().orEmpty().isNotEmpty()
        return if (ok) head + "\n\n```next\n" + json + "\n```" else head
    }

    /** The status pill's words for the kind of work a message needs. */
    private fun laneWords(lane: String): String = when {
        lane.contains("SEARCH", true) || lane.contains("WEB", true) -> "Searching"
        lane.contains("MCP", true) || lane.contains("TOOL", true) || lane.contains("AGENT", true) || lane.contains("ACT", true) -> "Using your tools"
        lane.contains("CODE", true) -> "Working it out"
        else -> "Thinking it through"
    }

    /** One thought per bubble: short replies are split at paragraph breaks, at most three bubbles. Lists, code and tables stay whole. */
    fun bubbles(reply: String): List<String> {
        val r = reply.trim()
        if (r.length > 1100 || r.contains("```") || r.contains("\n|") || r.contains("$$")) return listOf(r)
        val paras = r.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase().replace(Regex("[^a-z0-9]"), "") }
        if (paras.size <= 1) return listOf(r)
        // a list stays with the line that introduces it
        val merged = mutableListOf<String>()
        paras.forEach { p ->
            val isList = p.lines().all { l -> l.isBlank() || Regex("^\\s*([-•*]|\\d+[.)])\\s").containsMatchIn(l) }
            if (isList && merged.isNotEmpty() && merged.last().endsWith(":")) merged[merged.lastIndex] = merged.last() + "\n" + p else merged += p
        }
        if (merged.size <= 3) return merged
        return merged.take(2) + merged.drop(2).joinToString("\n\n")
    }

    /**
     * One-tap replies that answer what Atlas just said. This quick guess shows at once; [smartChips] then asks the
     * AI and swaps in better ones. A choice gets the option names, a real yes-or-no question gets yes and no,
     * an open question ("which one?", "what time?") gets nothing from the guess and leaves it to the AI.
     */
    fun chipsFor(reply: String): List<String> {
        val text = reply.trim()
        val question = lastQuestion(text)
        val opts = options(text)
        val choosing = question != null || Regex("\\b(pick|choose|which one|one of these|options?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text.takeLast(300))
        if (opts.size in 2..6 && choosing) return opts.take(4)
        if (question == null) return emptyList()
        val q = question.trim()
        if (Regex("^(which|what|where|when|who|whom|whose|how|why)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q) ||
            Regex("\\b(which|what time|what day|how much|how many|or)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q)) return emptyList()
        if (Regex("\\b(should i|shall i|want me to|would you like me to|do you want me to|can i go ahead|ok to|okay to)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q))
            return listOf("Yes", "Not yet")
        if (Regex("^(do|does|did|is|are|am|can|could|would|will|shall|should|have|has|had|was|were|want|ready)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q))
            return listOf("Yes", "No")
        return emptyList()
    }

    /** The last sentence that asks something, if the message ends on a question. */
    private fun lastQuestion(text: String): String? {
        val tail = text.lines().map { it.trim() }.lastOrNull { it.isNotBlank() } ?: return null
        if (!tail.trimEnd('*', ' ', ')').endsWith("?")) return null
        val clean = tail.replace("**", "").trim()
        return Regex("[^.!?]*\\?\\s*$").find(clean)?.value?.trim()?.ifBlank { null } ?: clean
    }

    /** The names of the options in a list: "1. Log a prayer", "**Option 2: Log a workout** – ...", "- **Study**: ...". */
    fun options(text: String): List<String> {
        val numbered = Regex("^\\s*(?:[-•*]\\s+)?(?:\\*\\*)?\\s*(?:option\\s*)?(?:\\d{1,2}|[a-dA-D])\\s*[.):]\\s+(.+)$", RegexOption.IGNORE_CASE)
        val boldBullet = Regex("^\\s*[-•*]\\s+\\*\\*([^*]{2,40})\\*\\*")
        fun name(raw: String): String? {
            var t = raw.replace("**", "").replace("__", "").trim()
            t = t.replace(Regex("^option\\s*\\d+\\s*[:.)-]\\s*", RegexOption.IGNORE_CASE), "")
            t = t.split(" – ", " — ", " - ", ": ", " (", "—").first().trim().trimEnd('.', ':', ',', ';', '!')
            val words = t.split(Regex("\\s+")).size
            return t.takeIf { it.length in 2..32 && words <= 5 && !it.endsWith("?") }
        }
        val a = text.lines().mapNotNull { l -> numbered.find(l)?.groupValues?.get(1)?.let(::name) }
        if (a.size >= 2) return a.distinct()
        return text.lines().mapNotNull { l -> boldBullet.find(l)?.groupValues?.get(1)?.let(::name) }.distinct()
    }

    /**
     * Asks the AI which taps fit what Atlas just said, and puts them under that message. Keeps the quick guess
     * if the AI can't answer. A tap sends its words as the user's message, so Atlas then does that thing.
     */
    fun smartChips(c: AppContainer, msgId: Long, said: String, reply: String) {
        if (reply.isBlank()) return
        scope.launch {
            val raw = runCatching {
                Ai.generate(c.settingsRepository,
                    "Atlas, a personal assistant app, just sent the user this message:\n\"\"\"\n${reply.take(1800)}\n\"\"\"\n" +
                    (if (said.isNotBlank()) "The user had written: \"${said.take(300)}\"\n" else "") +
                    "Write the replies the user is most likely to tap next, as a JSON array of 0 to 4 strings, each 1 to 5 words, " +
                    "in the user's own voice and language.\n" +
                    "Rules:\n" +
                    "- If the message lists options or asks which one, give the option names, as the user would pick them (for example \"Log a prayer\").\n" +
                    "- Give Yes and No (or \"Yes\" and \"Not yet\") only when it asks a real yes-or-no question.\n" +
                    "- If it asks for something only the user can type, like a name, an amount, a date or a time, give [] unless a few common answers fit.\n" +
                    "- If it doesn't ask anything or offer options, give [].\n" +
                    "- Every reply must make sense as an answer to the message. Never repeat the message. No emoji.\n" +
                    "Return only the JSON array.",
                    system = "[[group]] You choose quick-reply buttons for a chat app. Answer with a JSON array only.", maxOutputTokens = 120)
            }.getOrNull() ?: return@launch
            val arr = Regex("\\[[\\s\\S]*?]").find(raw)?.value ?: return@launch
            val chips = runCatching { org.json.JSONArray(arr) }.getOrNull()?.let { j -> (0 until j.length()).map { j.optString(it).trim().trim('"') } }
                ?.filter { it.isNotBlank() && it.length <= 40 }?.distinct()?.take(4) ?: return@launch
            // only if nothing newer was said meanwhile
            val m = DuetStore.msgs.value.firstOrNull { it.id == msgId } ?: return@launch
            val newer = DuetStore.inChannel(m.channel).lastOrNull { it.fromUser }?.let { it.at > m.at } ?: false
            if (!newer) DuetStore.update(msgId) { it.copy(chips = chips) }
        }
    }

    private fun readable(name: String, args: JSONObject): String {
        val detail = args.keys().asSequence().joinToString(", ") { k -> "$k: ${args.optString(k).take(70)}" }
        return name.replace('_', ' ').replaceFirstChar { it.uppercase() } + if (detail.isNotBlank()) " · $detail" else ""
    }

    private fun pendingJson(p: List<Pair<String, JSONObject>>) = JSONArray().apply { p.forEach { (n, a) -> put(JSONObject().put("a", n).put("args", a)) } }.toString()

    private fun postApproval(channel: String, pending: List<Pair<String, JSONObject>>, taskId: String?) {
        DuetStore.post(channel, "", kind = "card", taskId = taskId, payload = pendingJson(pending), card = DCard(
            if (pending.size == 1) "Should I go ahead with this?" else "Should I go ahead with these ${pending.size} steps?",
            sections = pending.map { (n, a) -> "? " + readable(n, a) },
            buttons = listOf(DButton("approve", "Go ahead", "primary"), DButton("decline", "Not now"))))
    }

    private suspend fun runPending(c: AppContainer, payload: String): List<String> {
        val arr = runCatching { JSONArray(payload) }.getOrElse { JSONArray() }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val r = runCatching { Actions.run(c, o.optString("a"), o.optJSONObject("args") ?: JSONObject()) }
                .getOrElse { Actions.Result(false, "failed: ${it.message}") }
            (if (r.ok) "✓ " else "✕ ") + r.summary.take(160)
        }
    }

    /** A button on one of Atlas's cards. Buttons that open a screen are handled by the screen itself. */
    fun press(c: AppContainer, msgId: Long, b: DButton) {
        val m = DuetStore.msg(msgId) ?: return
        val card = m.card ?: return
        when {
            b.id == "approve" -> {
                DuetStore.update(msgId) { it.copy(card = card.copy(header = "Working on it", buttons = emptyList())) }
                scope.launch {
                    val done = runPending(c, m.payload)
                    DuetStore.update(msgId) { it.copy(card = DCard(if (done.all { d -> d.startsWith("✓") }) "Done" else "Partly done", sections = done), payload = "") }
                    if (!ChatModes.private) runCatching { c.agentMemory.addTurn(false, done.joinToString("\n")) }
                    m.taskId?.let { id ->
                        DuetStore.editTask(id) { it.copy(pending = "", question = "", options = emptyList(), state = "working") }
                        DuetStore.note(id, "You said go ahead: " + done.joinToString("; ").take(200))
                        resume(c, id)
                    }
                }
            }
            b.id == "decline" -> {
                DuetStore.update(msgId) { it.copy(card = card.copy(header = "Left it for now", buttons = emptyList()), payload = "") }
                m.taskId?.let { id ->
                    DuetStore.editTask(id) { it.copy(pending = "", question = "", options = emptyList(), state = "stopped") }
                    DuetStore.note(id, "You said not now, so I stopped here.")
                }
            }
            b.id == "done" -> m.taskId?.let { id -> markDone(id); DuetStore.update(msgId) { it.copy(card = card.copy(buttons = emptyList(), header = "Marked done")) } }
        }
    }

    fun react(msgId: Long, emoji: String?) {
        val was = DuetStore.msg(msgId)?.reaction
        DuetStore.update(msgId) { it.copy(reaction = if (it.reaction == emoji) null else emoji) }
        if (was != emoji) Router.appContext?.let { com.nizam.app.feature.sentience.Mind.onReaction(it, emoji) }
    }

    // ─────────────────────────────── tasks ───────────────────────────────

    fun label(state: String) = when (state) {
        "working" -> "Working"; "review" -> "Ready to review"; "input" -> "Needs input"; "stopped" -> "Stopped"
        "upnext" -> "Up next"; "suggested" -> "Suggested"; "resolved" -> "Resolved"; else -> state
    }

    private fun guessTitle(request: String): String {
        val first = request.lines().first().trim().trimEnd('.', '?', '!')
        val t = if (first.length <= 60) first else first.take(57).substringBeforeLast(' ') + "…"
        return t.replaceFirstChar { it.uppercase() }
    }

    fun startTask(c: AppContainer, request: String, channel: String = DuetStore.MAIN): DTask {
        DuetStore.load(c.appContext)
        val t = DTask(id = "t" + DuetStore.newId(), title = guessTitle(request), request = request, state = "working", channel = channel,
            summary = "Getting started.", steps = listOf(DStep("Plan the work", "doing")))
        DuetStore.putTask(t)
        DuetStore.note(t.id, "Started from your message")
        resume(c, t.id)
        return t
    }

    /** Add a task without starting it (from a suggestion or the + button). */
    fun addTask(c: Context, title: String, request: String = title, state: String = "upnext"): DTask {
        DuetStore.load(c)
        val t = DTask(id = "t" + DuetStore.newId(), title = guessTitle(title), request = request, state = state,
            summary = if (state == "suggested") "" else "Waiting to start.")
        DuetStore.putTask(t)
        return t
    }

    fun markDone(id: String) {
        DuetStore.editTask(id) { it.copy(state = "resolved", question = "", options = emptyList(), pending = "",
            steps = it.steps.map { s -> if (s.status == "done") s else s.copy(status = "skipped") }) }
        DuetStore.note(id, "Marked done")
    }

    fun reopen(c: AppContainer, id: String) {
        DuetStore.editTask(id) { it.copy(state = "upnext") }
        DuetStore.note(id, "Reopened")
    }

    fun stop(id: String) {
        DuetStore.editTask(id) { it.copy(state = "stopped") }
        DuetStore.note(id, "You stopped this task")
    }

    fun runningIds(): List<String> = synchronized(running) { running.toList() }

    fun resume(c: AppContainer, id: String) {
        if (!running.add(id)) return
        DuetWorkService.start(c.appContext)
        DuetStore.editTask(id) { if (it.state == "working") it else it.copy(state = "working", question = "", options = emptyList()) }
        scope.launch {
            try { work(c, id) } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                DuetStore.editTask(id) { it.copy(state = "stopped") }
                DuetStore.note(id, "Stopped: " + com.nizam.app.ui.components.Feedback.friendly(e).take(160))
                DuetStore.task(id)?.let { t -> DuetStore.post(t.channel, "I had to stop on ${t.title}: ${com.nizam.app.ui.components.Feedback.friendly(e).take(160)}", kind = "taskref", taskId = id) }
            } finally { running.remove(id) }
        }
    }

    private suspend fun plan(c: AppContainer, id: String) {
        val t = DuetStore.task(id) ?: return
        val raw = Ai.generate(c.settingsRepository,
            prompt = "The user asked their assistant, in their own words:\n\"\"\"${t.request.take(2500)}\"\"\"\n\n" +
                "Plan the background work. Reply as JSON only: {\"title\": a few plain words naming the job, " +
                "\"summary\": one or two sentences on what this task is for, " +
                "\"steps\": 2 to 4 steps, each an instruction that starts with a verb and says what it gets done, " +
                "\"outcome\": what the user gets back when it is done, in one short line}",
            system = "You plan work for a personal assistant app. Output only JSON.", maxOutputTokens = 600)
        val o = runCatching { JSONObject(Ai.cleanJson(raw)) }.getOrNull()
        val steps = o?.optJSONArray("steps")?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotBlank() } }.orEmpty()
            .ifEmpty { listOf("Look into the request", "Put the result together") }.take(4)
        DuetStore.editTask(id) { it.copy(
            title = o?.optString("title")?.takeIf { s -> s.isNotBlank() }?.take(70) ?: it.title,
            summary = o?.optString("summary")?.takeIf { s -> s.isNotBlank() } ?: it.summary,
            steps = listOf(DStep("Plan the work", "done", steps.size.toString() + " steps")) + steps.map { s -> DStep(s) },
            resources = it.resources
        ) }
        DuetStore.note(id, "Planned ${steps.size} steps")
    }

    private suspend fun work(c: AppContainer, id: String) {
        var t = DuetStore.task(id) ?: return
        if (t.steps.size <= 1) { plan(c, id); t = DuetStore.task(id) ?: return }
        while (true) {
            t = DuetStore.task(id) ?: return
            if (t.state != "working") return
            val idx = t.steps.indexOfFirst { it.status == "doing" || it.status == "todo" }
            if (idx < 0) break
            DuetStore.editTask(id) { it.copy(steps = it.steps.mapIndexed { i, s -> if (i == idx) s.copy(status = "doing") else s }) }
            val step = t.steps[idx]
            val so_far = t.steps.filter { it.status == "done" && it.finding.isNotBlank() }.joinToString("\n") { "- ${it.text}: ${it.finding}" }
            val prompt = buildString {
                appendLine("You're working through a task for the user in the background. They'll read your report later.")
                appendLine("Task: ${t.title}")
                appendLine("What they asked: ${t.request.take(2000)}")
                if (so_far.isNotBlank()) { appendLine("Done so far:"); appendLine(so_far) }
                appendLine()
                appendLine("Now do this step fully: ${step.text}")
                append("Use your actions and the web where they help. Then reply with what you found or did, in 1 to 3 plain sentences with the facts that matter.")
            }
            val out = runCatching { c.agentLoop.run(prompt, true, false) }.getOrElse { e ->
                AgentLoop.Outcome("Couldn't finish this step: ${com.nizam.app.ui.components.Feedback.friendly(e)}", emptyList())
            }
            if (out.pendingApproval.isNotEmpty()) {
                val q = if (out.pendingApproval.size == 1) "Should I go ahead: ${readable(out.pendingApproval[0].first, out.pendingApproval[0].second)}?"
                    else "Should I go ahead with ${out.pendingApproval.size} steps for ${t.title}?"
                DuetStore.editTask(id) { it.copy(state = "input", question = q.take(200), options = listOf("Go ahead", "Not yet"), pending = pendingJson(out.pendingApproval),
                    steps = it.steps.mapIndexed { i, s -> if (i == idx) s.copy(finding = out.reply.take(300)) else s }) }
                DuetStore.note(id, "Waiting for your yes")
                DuetStore.post(t.channel, "${t.title} needs your yes before I go on.", kind = "taskref", taskId = id)
                postApproval(t.channel, out.pendingApproval, id)
                notify(c.appContext, t.title, "Needs your yes before I go on.", id)
                return
            }
            DuetStore.editTask(id) { it.copy(steps = it.steps.mapIndexed { i, s -> if (i == idx) s.copy(status = "done", finding = AtlasMind.clean(out.reply).take(500)) else s }) }
            DuetStore.note(id, "Finished: ${step.text}")
        }
        // the report: what the task was, what came of it, and what's theirs to do
        t = DuetStore.task(id) ?: return
        val findings = t.steps.drop(1).joinToString("\n") { "- ${it.text}: ${it.finding}" }
        val report = runCatching { Ai.generate(c.settingsRepository,
            prompt = "Task: ${t.title}\nWhat they asked: ${t.request.take(1500)}\n\nFindings:\n$findings\n\n" +
                "Write the report the user reads on their phone. The first sentence says what the task was and what came of it. " +
                "Then only what they'd act on, in at most two short paragraphs or a short list. Under 90 words unless it's a list they asked for. " +
                "End with one question that starts with \"Should I\" only if there's a clear next step you could take for them.",
            system = CorePrompt.system(c.appContext, ""), maxOutputTokens = 700) }.getOrElse { findings.take(600) }.trim()
        DuetStore.editTask(id) { it.copy(state = "review", outcome = report.lines().first().take(200), question = "", options = emptyList()) }
        DuetStore.note(id, "Report ready")
        DuetStore.post("task:$id", report)
        val rep = DuetStore.post(t.channel, report, kind = "report", taskId = id, chips = chipsFor(report))
        smartChips(c, rep.id, t.request.ifBlank { t.title }, report)
        notify(c.appContext, t.title, report.lines().first().take(160), id)
    }

    /** A message written on a task's own page. */
    fun sendInTask(c: AppContainer, id: String, raw: String) {
        val text = raw.trim(); if (text.isEmpty()) return
        val ch = "task:$id"
        DuetStore.post(ch, text, fromUser = true)
        val t = DuetStore.task(id) ?: return
        val goOn = Regex("^(yes|yeah|yep|go|go ahead|go on|continue|resume|start|carry on|do it)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        if (t.pending.isNotBlank() && goOn) { answer(c, id, t.options.firstOrNull() ?: "Go ahead"); return }
        if (goOn && (t.state == "stopped" || t.state == "upnext" || t.state == "suggested")) {
            DuetStore.post(ch, "Picking it back up.")
            resume(c, id); return
        }
        DuetStore.note(id, "You wrote: " + text.take(80))
        scope.launch {
            typingOn(ch)
            try {
                val prompt = buildString {
                    appendLine("This message is about one of the user's tasks.")
                    appendLine("Task: ${t.title} (${label(t.state)})")
                    appendLine("What they asked: ${t.request.take(1500)}")
                    t.steps.forEach { appendLine("- [${it.status}] ${it.text}${if (it.finding.isNotBlank()) ": " + it.finding.take(300) else ""}") }
                    if (t.outcome.isNotBlank()) appendLine("Report so far: ${t.outcome}")
                    appendLine(); append("They now say: $text")
                }
                val out = runCatching { c.agentLoop.run(prompt, false, false) }.getOrElse { e -> AgentLoop.Outcome("I couldn't do that just now: ${com.nizam.app.ui.components.Feedback.friendly(e)}", emptyList()) }
                val said = DuetStore.post(ch, out.reply.trim().ifBlank { "Done." }, chips = if (out.pendingApproval.isEmpty()) chipsFor(out.reply) else emptyList())
                if (out.pendingApproval.isEmpty()) smartChips(c, said.id, text, out.reply)
                if (out.pendingApproval.isNotEmpty()) postApproval(ch, out.pendingApproval, id)
                if (t.state == "review" || t.state == "resolved") DuetStore.editTask(id) { it.copy(state = "review") }
            } finally { typingOff(ch) }
        }
    }

    /** One of the answers shown with a task's question. */
    fun answer(c: AppContainer, id: String, option: String) {
        val t = DuetStore.task(id) ?: return
        if (t.pending.isNotBlank()) {
            val yes = option == t.options.firstOrNull()
            // close the matching card in the chat too
            DuetStore.msgs.value.filter { it.taskId == id && it.payload.isNotBlank() && it.card != null }.forEach { m ->
                DuetStore.update(m.id) { it.copy(card = it.card?.copy(header = if (yes) "Going ahead" else "Left it for now", buttons = emptyList()), payload = "") }
            }
            if (yes) scope.launch {
                val done = runPending(c, t.pending)
                DuetStore.editTask(id) { it.copy(pending = "", question = "", options = emptyList(), state = "working") }
                DuetStore.note(id, "You said go ahead: " + done.joinToString("; ").take(200))
                resume(c, id)
            } else {
                DuetStore.editTask(id) { it.copy(pending = "", question = "", options = emptyList(), state = "stopped") }
                DuetStore.note(id, "You said not yet, so I stopped here.")
            }
            return
        }
        DuetStore.editTask(id) { it.copy(question = "", options = emptyList()) }
        sendInTask(c, id, option)
    }

    // ─────────────────────────── brief and check-ins ───────────────────────────

    private fun notify(c: Context, title: String, body: String, taskId: String?) = runCatching {
        com.nizam.app.feature.notify.Notifications.post(c, com.nizam.app.feature.notify.Notifications.CHANNEL_NUDGE,
            3100 + ((taskId ?: title).hashCode() and 0x3ff), title, body, if (taskId != null) "duet/tasks" else "duet")
    }

    private suspend fun context(c: AppContainer): String {
        val snap = runCatching { Snapshot.of(c) }.getOrDefault("")
        val mem = runCatching { c.agentMemory.recall() }.getOrDefault("")
        val tasks = DuetStore.tasks.value.filter { it.open }.take(12).joinToString("\n") { "- ${it.title}: ${label(it.state)}" + (it.question.takeIf { q -> q.isNotBlank() }?.let { q -> " — asks: $q" } ?: "") }
        val today = java.time.LocalDate.now()
        val phone = runCatching { DuetSignals.today(c.appContext) }.getOrDefault("")
        return "Today is ${today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}, $today, ${java.time.LocalTime.now().withSecond(0).withNano(0)}.\n\n$mem\n\nOpen tasks:\n${tasks.ifBlank { "none" }}\n\nTheir app right now:\n$snap" +
            (if (phone.isBlank()) "" else "\n\nTheir phone today:\n$phone")
    }

    /** The morning brief: one message in the chat, plus up to three suggested tasks on the Tasks page. */
    suspend fun brief(c: AppContainer, force: Boolean = false): Boolean {
        val ctx = c.appContext
        DuetStore.load(ctx)
        if (!force && DuetPrefs.lastBrief(ctx) == java.time.LocalDate.now().toString()) return false
        DuetPrefs.markBrief(ctx)
        if (force) typingOn(DuetStore.MAIN)
        try {
            val raw = Ai.generate(c.settingsRepository,
                prompt = context(c) + "\n\nWrite their morning brief. Reply as JSON only: {\"brief\": the message, " +
                    "\"suggest\": up to 3 tasks you could finish for them today, each {\"title\": a few words, \"why\": one short sentence}}",
                system = CorePrompt.system(c.appContext, "") + "\n\nThe brief's first sentence stands alone and says what matters most today. Then a short numbered list of what " +
                    "needs them, nearest deadline first (name, what to do, by when), then one line on anything that's going fine. Under 120 words. " +
                    "Only use facts from the data you were given; never invent appointments or numbers. Output only JSON.",
                maxOutputTokens = 900)
            val o = runCatching { JSONObject(Ai.cleanJson(raw)) }.getOrNull()
            val text = (o?.optString("brief") ?: raw).trim().ifBlank { return false }
            DuetStore.post(DuetStore.MAIN, text, kind = "brief")
            o?.optJSONArray("suggest")?.let { a ->
                val have = DuetStore.tasks.value.map { it.title.lowercase() }
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.take(3).forEach { s ->
                    val title = s.optString("title").trim()
                    if (title.isNotBlank() && have.none { h -> h.contains(title.lowercase().take(20)) })
                        addTask(ctx, title, title + (s.optString("why").takeIf { w -> w.isNotBlank() }?.let { w -> ". $w" } ?: ""), "suggested")
                }
            }
            notify(ctx, "Morning brief", text.lines().first().take(160), null)
            return true
        } finally { if (force) typingOff(DuetStore.MAIN) }
    }

    /** A check-in only speaks when something needs them; otherwise it stays quiet. */
    suspend fun checkin(c: AppContainer, force: Boolean = false): Boolean {
        val ctx = c.appContext
        DuetStore.load(ctx)
        DuetPrefs.markCheckin(ctx)
        runCatching { DuetSignals.offerAutomations(ctx) }
        if (force) typingOn(DuetStore.MAIN)
        try {
            val talked = DuetStore.inChannel(DuetStore.MAIN).takeLast(12).joinToString("\n") { (if (it.fromUser) "User: " else "Atlas: ") + it.text.take(200) }
            val raw = Ai.generate(c.settingsRepository,
                prompt = context(c) + "\n\nWhat was already said today in the chat:\n$talked\n\n" +
                    "Is there anything that needs the user in the next few hours that they haven't already heard about? " +
                    "If yes, write the check-in message. If nothing needs them, reply with exactly: NOTHING",
                system = CorePrompt.system(c.appContext, "") + "\n\nA check-in's first sentence stands alone and says what needs them. Under 70 words. Never repeat what the chat already covered.",
                maxOutputTokens = 500).trim()
            if (raw.isBlank() || raw.uppercase().startsWith("NOTHING")) {
                if (force) DuetStore.post(DuetStore.MAIN, "Nothing needs you right now.", kind = "checkin")
                return false
            }
            val ci = DuetStore.post(DuetStore.MAIN, raw, kind = "checkin", chips = chipsFor(raw))
            smartChips(c, ci.id, "", raw)
            notify(ctx, "Check-in", raw.lines().first().take(160), null)
            return true
        } finally { if (force) typingOff(DuetStore.MAIN) }
    }

    fun briefNow(c: AppContainer) { scope.launch { runCatching { brief(c, true) } } }
    fun checkinNow(c: AppContainer) { scope.launch { runCatching { checkin(c, true) } } }
}

/** Called from Atlas's 15-minute background check: the brief, check-ins, and tasks that were cut off. */
object DuetClock {
    suspend fun tick(ctx: Context, c: AppContainer) {
        DuetStore.load(ctx)
        // tasks that were working when the app closed carry on
        DuetStore.tasks.value.filter { it.state == "working" && !DuetBrain.isRunning(it.id) }.forEach { DuetBrain.resume(c, it.id) }
        if (DuetPrefs.quiet(ctx)) return
        val hour = java.time.LocalTime.now().hour
        withContext(Router.quiet.asContextElement(true)) {
            if (DuetPrefs.briefOn(ctx) && DuetPrefs.lastBrief(ctx) != java.time.LocalDate.now().toString() && hour < 13) {
                runCatching { DuetBrain.brief(c) }
                return@withContext
            }
            val every = DuetPrefs.checkinHours(ctx).coerceAtLeast(1) * 3_600_000L
            if (DuetPrefs.checkinsOn(ctx) && System.currentTimeMillis() - DuetPrefs.lastCheckin(ctx) >= every &&
                DuetPrefs.lastBrief(ctx) == java.time.LocalDate.now().toString())
                runCatching { DuetBrain.checkin(c) }
        }
    }
}
