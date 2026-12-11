package com.nizam.app.feature.reach

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.nizam.app.feature.agent.AgentLoop
import com.nizam.app.feature.jarvis.Background
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.net.Ai
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Atlas in your chats (WhatsApp, WhatsApp Business, Telegram, Signal, Messages), read through the
 * notification listener and answered with the notification's own reply button.
 *
 *  - Group Atlas: in groups you switch on, anyone can write "Atlas, …" or "@atlas …". The group's Atlas is
 *    walled off from your personal data: it knows only that group's chat and its own notes for that group
 *    (lists, who's bringing what, splits, plans). If an answer needs something personal from you — your
 *    schedule, your money, a promise in your name — it asks you first (notification and Telegram buttons).
 *  - Your own chats: chats you mark as "mine" (say, your second number) get the full personal Atlas, so you
 *    can talk to Atlas from WhatsApp too.
 */
object GroupAtlas {
    private val APPS = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.google.android.apps.messaging", "com.facebook.orca")
    const val SIGN = "🤖 Atlas: "

    private fun p(c: Context) = Reach.p(c)
    private fun list(c: Context, k: String) = p(c).getString(k, "").orEmpty().split('\n').map { it.trim() }.filter { it.isNotBlank() }
    fun groups(c: Context) = list(c, "ga_groups")
    fun setGroups(c: Context, v: List<String>) = p(c).edit().putString("ga_groups", v.joinToString("\n")).apply()
    fun mine(c: Context) = list(c, "ga_mine")
    fun setMine(c: Context, v: List<String>) = p(c).edit().putString("ga_mine", v.joinToString("\n")).apply()
    fun on(c: Context) = p(c).getBoolean("ga_on", false)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean("ga_on", v).apply()

    data class Seen(val title: String, val app: String, val group: Boolean, val at: Long)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val actions = ConcurrentHashMap<String, Notification.Action>()
    private val lastHandled = ConcurrentHashMap<String, String>()
    fun recentChats(): List<Seen> = seen.values.sortedByDescending { it.at }

    fun notes(c: Context) = JsonStore(c, "reach_group_notes")
    fun notesFor(c: Context, group: String) = notes(c).all().filter { it.optString("group") == group }.sortedBy { it.optLong("t") }
    fun pending(c: Context) = JsonStore(c, "reach_group_pending")

    private fun matches(name: String, list: List<String>) = list.any { name.equals(it, true) || name.contains(it, true) }
    private val TRIGGER = Regex("^\\s*(@?atlas)[,:!\\s]+", RegexOption.IGNORE_CASE)

    fun onNotification(c: Context, sbn: StatusBarNotification, appName: String) {
        if (sbn.packageName !in APPS) return
        val action = sbn.notification.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true } ?: return
        val ms = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(sbn.notification) }.getOrNull()
        val extras = sbn.notification.extras
        val title = (ms?.conversationTitle?.toString() ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()).orEmpty().trim()
        if (title.isBlank()) return
        val group = ms?.isGroupConversation == true
        val lines = ms?.messages?.map { (it.person?.name?.toString() ?: "Me") to it.text.toString() }
            ?: listOf(title to extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
        seen[title] = Seen(title, appName, group, System.currentTimeMillis())
        if (seen.size > 60) seen.entries.minByOrNull { it.value.at }?.let { seen.remove(it.key) }
        actions[title] = action
        runCatching { LooseEnds.onChat(c, title, appName, group, lines) }
        if (!on(c)) return
        val (who, text) = lines.lastOrNull() ?: return
        if (text.startsWith(SIGN) || text.startsWith("🤖")) return
        val m = TRIGGER.find(text) ?: return
        val ask = text.substring(m.range.last + 1).trim().ifBlank { return }
        val sig = "$who|$text"
        if (lastHandled[title] == sig) return
        lastHandled[title] = sig
        val app = c.applicationContext
        when {
            !group && matches(title, mine(c)) -> Background.scope.launch { personal(app, title, ask) }
            group && matches(title, groups(c)) -> Background.scope.launch { inGroup(app, title, appName, who, ask, lines) }
        }
    }

    fun send(c: Context, title: String, text: String): Boolean {
        val a = actions[title] ?: return false
        return runCatching {
            val results = Bundle().apply { a.remoteInputs.forEach { putCharSequence(it.resultKey, text) } }
            val i = Intent(); RemoteInput.addResultsToIntent(a.remoteInputs, i, results)
            a.actionIntent.send(c, 0, i); true
        }.getOrDefault(false)
    }

    private suspend fun personal(c: Context, title: String, ask: String) {
        val container = Background.container(c)
        val out = runCatching { AgentLoop { container }.run(ask, useWeb = true, autoApprove = false) }.getOrNull() ?: return
        var reply = out.reply.ifBlank { "Done." }
        if (out.pendingApproval.isNotEmpty()) reply += "\n(Needs your OK in Atlas: " + out.pendingApproval.joinToString { it.first.replace('_', ' ') } + ")"
        out.pendingApproval.forEach { (n, a) ->
            val v = runCatching { com.nizam.app.feature.agent.Reviewer.review(container, n, a, "Chat: $ask") }.getOrElse { com.nizam.app.feature.agent.Reviewer.Verdict("medium", "ask", "needs your OK") }
            if (v.decision != "block") com.nizam.app.feature.agent.ApprovalInbox.add(c, "Chat · $title", n, a, v, ask)
        }
        send(c, title, SIGN + reply)
    }

    private const val GROUP_SYSTEM = """[[group]] You are Atlas, an assistant someone added to a group chat. You only know this chat and your notes for this group.
You have NO access to the owner's personal data, schedule, money, location or private life.
Reply with ONE JSON object only:
{"reply":"what to say in the group (short, friendly, same language mix as the group)","notes":["things worth remembering for this group: lists, who brings what, who owes whom, plans, decisions"],"done_notes":["exact text of notes that are now finished or wrong"],"needs_owner":"empty, or the question you must ask the owner before answering (anything about their availability, money, promises in their name, private info)","draft_if_ok":"what you would send if the owner says yes"}
Keep lists and splits accurate; when asked, show them in full. Never invent facts about people."""

    private suspend fun inGroup(c: Context, title: String, app: String, who: String, ask: String, lines: List<Pair<String, String>>) {
        val container = Background.container(c)
        val notes = notesFor(c, title)
        val prompt = "Group: $title ($app)\nRecent messages:\n" + lines.takeLast(14).joinToString("\n") { "${it.first}: ${it.second}" } +
            "\n\nYour notes for this group:\n" + notes.joinToString("\n") { "- " + it.optString("text") }.ifBlank { "(none yet)" } +
            "\n\n$who is asking you: $ask"
        val o = runCatching { JSONObject(Ai.cleanJson(Ai.generate(container.settingsRepository, prompt, GROUP_SYSTEM, 700))) }.getOrNull() ?: return
        val store = notes(c)
        o.optJSONArray("done_notes")?.let { a -> val gone = (0 until a.length()).map { a.optString(it).trim() }.toSet()
            notes.filter { it.optString("text").trim() in gone }.forEach { store.remove(it.optString("id")) } }
        o.optJSONArray("notes")?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotBlank() }.take(6).forEach { t ->
            if (notesFor(c, title).none { it.optString("text").equals(t, true) }) store.add(JSONObject().put("group", title).put("text", t).put("t", System.currentTimeMillis())) } }
        val trimmed = notesFor(c, title); if (trimmed.size > 60) trimmed.take(trimmed.size - 60).forEach { store.remove(it.optString("id")) }

        val needs = o.optString("needs_owner").trim()
        if (needs.isNotBlank()) {
            val item = pending(c).add(JSONObject().put("group", title).put("who", who).put("ask", ask).put("question", needs)
                .put("draft", o.optString("draft_if_ok")).put("t", System.currentTimeMillis()))
            val holding = o.optString("reply").ifBlank { "Let me check with him and get back to you." }
            send(c, title, SIGN + holding)
            Reach.tell(c, 5900 + (item.optString("id").hashCode() and 0x3F), "$title asks Atlas", "$who: $ask\nAtlas needs: $needs\nDraft: ${o.optString("draft_if_ok")}", "nx/reachgroups")
            runCatching { Line.send(c, "Group “$title” — $who asked: $ask\nI need your OK: $needs\nI'd send: ${o.optString("draft_if_ok")}",
                listOf("✅ Send it" to "gs:" + item.optString("id"), "✖ Don't" to "gx:" + item.optString("id"))) }
            return
        }
        o.optString("reply").takeIf { it.isNotBlank() }?.let { send(c, title, SIGN + it) }
    }

    /** The owner's answer to a group question. */
    fun release(c: Context, id: String, ok: Boolean, edited: String? = null): String {
        val item = pending(c).all().firstOrNull { it.optString("id") == id } ?: return "Already handled"
        pending(c).remove(id)
        if (!ok) return "Okay — I won't share that with ${item.optString("group")}."
        val text = (edited ?: item.optString("draft")).ifBlank { return "There was nothing to send." }
        return if (send(c, item.optString("group"), SIGN + text)) "Sent to ${item.optString("group")}." else
            "The group's reply button has expired — open the chat once and try again from Atlas › Group Atlas."
    }

    fun clearNotes(c: Context, group: String) = notesFor(c, group).forEach { notes(c).remove(it.optString("id")) }
    fun allNoteGroups(c: Context): List<String> = notes(c).all().map { it.optString("group") }.distinct()
    @Suppress("unused") private fun arr(a: JSONArray?) = a
}
