package com.nizam.app.feature.reach

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.AgentLoop
import com.nizam.app.feature.agent.ApprovalInbox
import com.nizam.app.feature.agent.Reviewer
import com.nizam.app.feature.jarvis.Background
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The Atlas line: talk to Atlas from Telegram like you text a person. Your own bot (token from @BotFather) is
 * paired to your Telegram account with a one-time code; anyone else who writes to the bot is ignored.
 * Messages go to the full Atlas agent (tools, memory, your data). Anything that needs your OK comes back as a
 * message with Approve / Decline buttons, and Atlas also sends you its finished work and alerts here.
 */
object Line {
    private fun p(c: Context) = Reach.p(c)
    fun on(c: Context) = p(c).getBoolean("line_on", false)
    fun setOn(c: Context, v: Boolean) { p(c).edit().putBoolean("line_on", v).apply(); if (v) start(c) else stop(c) }
    fun chatId(c: Context) = p(c).getLong("tg_chat", 0L)
    fun paired(c: Context) = chatId(c) != 0L
    fun unpair(c: Context) = p(c).edit().remove("tg_chat").remove("tg_name").apply()
    fun pairedName(c: Context) = p(c).getString("tg_name", "").orEmpty()
    fun code(c: Context): String = p(c).getString("pair_code", null) ?: (100000..999999).random().toString().also { p(c).edit().putString("pair_code", it).apply() }
    fun newCode(c: Context) = p(c).edit().remove("pair_code").apply()
    private fun offset(c: Context) = p(c).getLong("tg_offset", 0L)
    private fun setOffset(c: Context, v: Long) = p(c).edit().putLong("tg_offset", v).apply()
    fun lastSeen(c: Context) = p(c).getLong("tg_seen", 0L)
    fun log(c: Context): List<JSONObject> = runCatching { JSONArray(p(c).getString("tg_log", "[]")) }.getOrElse { JSONArray() }.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun addLog(c: Context, who: String, text: String) = p(c).edit().putString("tg_log",
        JSONArray(log(c).takeLast(59) + JSONObject().put("who", who).put("text", text.take(600)).put("t", System.currentTimeMillis())).toString()).apply()

    private fun api(c: Context, method: String) = "https://api.telegram.org/bot${Reach.telegramToken(c)}/$method"
    private val pollLock = Mutex()
    private var loop: Job? = null

    // ── sending ──────────────────────────────────────────────────────────────────────────────────
    suspend fun send(c: Context, text: String, buttons: List<Pair<String, String>> = emptyList()): Boolean {
        val chat = chatId(c); if (chat == 0L || Reach.telegramToken(c).isBlank()) return false
        val form = mutableMapOf("chat_id" to chat.toString(), "text" to text.take(4000))
        if (buttons.isNotEmpty()) form["reply_markup"] = JSONObject().put("inline_keyboard", JSONArray().put(JSONArray().apply {
            buttons.forEach { (label, data) -> put(JSONObject().put("text", label).put("callback_data", data.take(60))) } })).toString()
        val ok = runCatching { Reach.postForm(api(c, "sendMessage"), form); true }.getOrDefault(false)
        if (ok) addLog(c, "Atlas", text)
        return ok
    }
    /** Fire-and-forget from places that aren't suspending. Plain text only (no markdown parsing). */
    fun sendLater(c: Context, text: String) {
        if (!paired(c) || !on(c)) return
        Background.scope.launch { send(c.applicationContext, text.replace("*", "")) }
    }

    // ── receiving ────────────────────────────────────────────────────────────────────────────────
    /** One long-poll. [wait] seconds Telegram may hold the request open. */
    suspend fun pollOnce(c: Context, wait: Int = 0) {
        if (Reach.telegramToken(c).isBlank()) return
        pollLock.withLock {
            val raw = runCatching { Reach.get(api(c, "getUpdates") + "?timeout=$wait&offset=${offset(c)}&allowed_updates=" +
                URLEncoder.encode("[\"message\",\"callback_query\"]", "UTF-8")) }.getOrNull() ?: return
            p(c).edit().putLong("tg_seen", System.currentTimeMillis()).apply()
            val list = JSONObject(raw).optJSONArray("result") ?: return
            for (i in 0 until list.length()) {
                val u = list.getJSONObject(i)
                setOffset(c, u.optLong("update_id") + 1)
                runCatching { handle(c, u) }
            }
        }
    }

    private suspend fun handle(c: Context, u: JSONObject) {
        val container = Background.container(c)
        u.optJSONObject("callback_query")?.let { q ->
            if (q.optJSONObject("from")?.optLong("id") != chatId(c)) return
            runCatching { Reach.postForm(api(c, "answerCallbackQuery"), mapOf("callback_query_id" to q.optString("id"))) }
            onButton(c, container, q.optString("data")); return
        }
        val m = u.optJSONObject("message") ?: return
        val from = m.optJSONObject("chat")?.optLong("id") ?: return
        val text = m.optString("text").trim()
        if (!paired(c)) {
            if (text.removePrefix("/start").trim() == code(c)) {
                p(c).edit().putLong("tg_chat", from).putString("tg_name", m.optJSONObject("from")?.optString("first_name").orEmpty()).apply()
                newCode(c)
                send(c, "Paired. This chat is now your line to Atlas. Write to me any time — I can use your apps, data and tools. Things that need your OK will come with buttons.")
            }
            return
        }
        if (from != chatId(c) || text.isBlank()) return
        addLog(c, "You", text)
        when {
            text == "/start" || text == "/help" -> { send(c, "Just write normally. Shortcuts:\n/do <task> — Atlas operates your phone's apps\n/call <name or number> | <message> | <question> — Atlas phones someone and reports back\n/pending — things waiting for your OK\n/ends — loose ends Atlas is watching"); return }
            text == "/pending" -> { showPending(c); return }
            text == "/ends" -> { send(c, LooseEnds.summary(c)); return }
            text.startsWith("/do ") -> { com.nizam.app.feature.future.AppAgent.start(c, container, text.removePrefix("/do ").trim()); send(c, "On it — working on your phone now. I'll message you when done."); return }
            text.startsWith("/call ") -> {
                val parts = text.removePrefix("/call ").split('|').map { it.trim() }
                val r = Calls.place(c, parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
                send(c, r); return
            }
        }
        runCatching { Reach.postForm(api(c, "sendChatAction"), mapOf("chat_id" to chatId(c).toString(), "action" to "typing")) }
        val out = runCatching { AgentLoop { container }.run(text, useWeb = true, autoApprove = false) }.getOrElse {
            send(c, "Couldn't do that: ${com.nizam.app.ui.components.Feedback.friendly(it)}"); return }
        send(c, out.reply.ifBlank { "Done." })
        for ((name, args) in out.pendingApproval) {
            val v = runCatching { Reviewer.review(container, name, args, "Telegram: $text") }.getOrElse { Reviewer.Verdict("medium", "ask", "needs your OK") }
            if (v.decision == "block") { send(c, "🛑 I won't ${name.replace('_', ' ')}: ${v.why}"); continue }
            val item = ApprovalInbox.add(c, "Telegram", name, args, v, text)
            send(c, "Needs your OK: ${name.replace('_', ' ')}\n${com.nizam.app.feature.agent.Secrets.redact(args.toString()).take(300)}\n(${v.risk} risk — ${v.why})",
                listOf("✅ Approve" to "ok:" + item.optString("id"), "✖ Decline" to "no:" + item.optString("id")))
        }
    }

    private suspend fun showPending(c: Context) {
        val list = ApprovalInbox.pending(c)
        if (list.isEmpty()) { send(c, "Nothing is waiting for you."); return }
        list.take(8).forEach { o ->
            send(c, "${o.optString("source")}: ${o.optString("action").replace('_', ' ')}\n${o.optString("purpose").take(200)}",
                listOf("✅ Approve" to "ok:" + o.optString("id"), "✖ Decline" to "no:" + o.optString("id")))
        }
    }

    private suspend fun onButton(c: Context, container: AppContainer, data: String) {
        when {
            data.startsWith("ok:") -> send(c, "✅ " + ApprovalInbox.decide(container, data.removePrefix("ok:"), true))
            data.startsWith("no:") -> send(c, "✖ " + ApprovalInbox.decide(container, data.removePrefix("no:"), false))
            data.startsWith("gs:") -> send(c, GroupAtlas.release(c, data.removePrefix("gs:"), true))
            data.startsWith("gx:") -> send(c, GroupAtlas.release(c, data.removePrefix("gx:"), false))
            data.startsWith("le:") -> send(c, LooseEnds.sendFollowUp(c, data.removePrefix("le:")))
        }
    }

    // ── staying connected ────────────────────────────────────────────────────────────────────────
    fun start(c: Context) {
        if (!on(c) || Reach.telegramToken(c).isBlank()) return
        val app = c.applicationContext
        runCatching {
            val i = Intent(app, LineService::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
        }.onFailure { runLoop(app) }   // background start not allowed right now: poll in-process until the app is closed
    }
    fun stop(c: Context) {
        loop?.cancel(); loop = null
        runCatching { c.applicationContext.stopService(Intent(c.applicationContext, LineService::class.java)) }
    }
    internal fun runLoop(c: Context) {
        if (loop?.isActive == true) return
        loop = Background.scope.launch {
            while (isActive && on(c)) {
                runCatching { pollOnce(c, 50) }.onFailure { delay(8000) }
                delay(300)
            }
        }
    }
    /** From the 15-minute worker: keeps the line alive and catches anything missed while it was down. */
    suspend fun tick(c: Context) {
        if (!on(c) || Reach.telegramToken(c).isBlank()) return
        if (loop?.isActive != true) { start(c); runCatching { pollOnce(c, 0) } }
    }
}

class LineService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("atlas_line", "Atlas line", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "atlas_line").setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Atlas line is open")
            .setContentText("You can message Atlas from Telegram").setOngoing(true).build()
        runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(5810, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(5810, n) }
        if (!Line.on(this)) { stopSelf(); return START_NOT_STICKY }
        Line.runLoop(applicationContext)
        return START_STICKY
    }
}
