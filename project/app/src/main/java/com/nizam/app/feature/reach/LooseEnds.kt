package com.nizam.app.feature.reach

import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.Uri
import com.nizam.app.AppContainer
import com.nizam.app.feature.money.BankSms
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.net.Ai
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Loose ends Atlas keeps an eye on, so nothing quietly goes cold:
 *  - Waiting on a reply: you asked someone a question in a chat and a day later they still haven't answered.
 *    Atlas drafts a polite follow-up in your style; one tap (in Atlas or on Telegram) sends it.
 *  - Subscriptions: from your bank SMS, the charges that come back every month, what they cost a year, and
 *    when you last opened the app behind them. Anything you're paying for but not using is flagged, and the
 *    app agent can cancel it for you.
 */
object LooseEnds {
    private fun p(c: Context) = Reach.p(c)
    fun on(c: Context) = p(c).getBoolean("le_on", true)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean("le_on", v).apply()
    fun waits(c: Context) = JsonStore(c, "reach_waiting")
    private const val HOUR = 3_600_000L

    // ── waiting on a reply ───────────────────────────────────────────────────────────────────────
    /** Every chat notification passes through here. Your last line being a question starts a wait; any line from them ends it. */
    fun onChat(c: Context, title: String, app: String, group: Boolean, lines: List<Pair<String, String>>) {
        if (!on(c) || group || lines.isEmpty()) return
        val store = waits(c)
        val open = store.all().firstOrNull { it.optString("chat") == title && it.optString("state") == "waiting" }
        val last = lines.last()
        val mine = last.first == "Me" || last.first.equals("You", true)
        if (!mine) { open?.let { o -> store.update(o.optString("id")) { it.put("state", "answered").put("closed", System.currentTimeMillis()) } }; return }
        val q = last.second.trim()
        if (!q.endsWith("?") || q.length < 6 || q.startsWith("🤖")) return
        if (open != null && open.optString("question") == q) return
        open?.let { o -> store.remove(o.optString("id")) }
        store.add(JSONObject().put("chat", title).put("app", app).put("question", q.take(300)).put("state", "waiting").put("t", System.currentTimeMillis()))
    }

    fun waiting(c: Context) = waits(c).all().filter { it.optString("state") == "waiting" }.sortedBy { it.optLong("t") }

    suspend fun tickWaits(c: Context, container: AppContainer) {
        if (!on(c)) return
        val now = System.currentTimeMillis()
        val hour = java.time.LocalTime.now().hour
        if (hour < 10 || hour > 21) return   // never at night
        waiting(c).filter { now - it.optLong("t") > 24 * HOUR && !it.optBoolean("nudged") }.take(3).forEach { w ->
            val draft = runCatching { Ai.generate(container.settingsRepository,
                "Yesterday I asked ${w.optString("chat")}: \"${w.optString("question")}\" and they haven't replied. Write one short, friendly follow-up in my style.",
                "You write chat messages exactly as the user would. Style: ${com.nizam.app.feature.future.Twin.style(c).ifBlank { "casual, short, Roman Urdu and English mix" }}. Reply with the message text only.", 120).trim().trim('"') }.getOrDefault("")
            waits(c).update(w.optString("id")) { it.put("nudged", true).put("draft", draft) }
            Reach.tell(c, 5500 + (w.optString("id").hashCode() and 0x3F), "Still waiting on ${w.optString("chat")}",
                "You asked: “${w.optString("question").take(120)}”" + if (draft.isNotBlank()) "\nFollow-up ready: $draft" else "", "nx/reachends")
            if (draft.isNotBlank()) runCatching { Line.send(c, "${w.optString("chat")} hasn't answered “${w.optString("question").take(120)}”.\nSend this follow-up?\n$draft",
                listOf("📨 Send" to "le:" + w.optString("id"))) }
        }
        // a wait nobody touched for a week is closed quietly
        waits(c).all().filter { it.optString("state") == "waiting" && now - it.optLong("t") > 7 * 24 * HOUR }.forEach { o -> waits(c).update(o.optString("id")) { it.put("state", "expired") } }
    }

    fun sendFollowUp(c: Context, id: String): String {
        val w = waits(c).all().firstOrNull { it.optString("id") == id } ?: return "Already handled"
        val text = w.optString("draft").ifBlank { return "No draft to send" }
        val ok = GroupAtlas.send(c, w.optString("chat"), text) || com.nizam.app.feature.future.Twin.sendTo(c, w.optString("chat"), text)
        if (ok) waits(c).update(id) { it.put("state", "followed_up") }
        return if (ok) "Sent to ${w.optString("chat")}." else "The chat's reply button expired — open ${w.optString("chat")} and paste: $text"
    }
    fun dismiss(c: Context, id: String) = waits(c).update(id) { it.put("state", "dismissed") }

    // ── subscriptions ────────────────────────────────────────────────────────────────────────────
    data class Sub(val name: String, val monthly: Double, val charges: Int, val lastDate: String, val lastOpenedDays: Int?, val pkg: String?)

    private val KNOWN = mapOf(
        "netflix" to "com.netflix.mediaclient", "spotify" to "com.spotify.music", "youtube" to "com.google.android.youtube",
        "google one" to "com.google.android.apps.subscriptions.red", "google" to null, "apple" to null, "icloud" to null,
        "prime" to "com.amazon.avod.thirdpartyclient", "canva" to "com.canva.editor", "chatgpt" to "com.openai.chatgpt", "openai" to "com.openai.chatgpt",
        "microsoft" to "com.microsoft.office.officehubrow", "linkedin" to "com.linkedin.android", "tamasha" to "com.jazz.jazzworld", "shahid" to "net.mbc.shahid",
        "disney" to "com.disney.disneyplus", "duolingo" to "com.duolingo", "claude" to "com.anthropic.claude", "anthropic" to "com.anthropic.claude",
        "x premium" to "com.twitter.android", "snapchat" to "com.snapchat.android", "telegram" to "org.telegram.messenger", "deezer" to "deezer.android.app",
        "apple music" to null, "adobe" to null, "grammarly" to "com.grammarly.android.keyboard", "notion" to "notion.id", "perplexity" to "ai.perplexity.app.android"
    )

    fun subscriptions(c: Context): List<Sub> {
        val since = System.currentTimeMillis() - 200 * 86_400_000L
        val txns = mutableListOf<com.nizam.app.feature.money.BankTxn>()
        runCatching {
            c.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("_id", "body", "date"), "date >= ?", arrayOf("$since"), "date DESC")?.use { cur ->
                while (cur.moveToNext() && txns.size < 900) BankSms.parse(cur.getString(1).orEmpty(), cur.getLong(2), cur.getLong(0))?.let { if (it.kind == "EXPENSE") txns += it }
            }
        }
        val byName = txns.groupBy { t -> KNOWN.keys.firstOrNull { t.merchant.contains(it, true) || t.raw.contains(it, true) } ?: t.merchant.lowercase().trim() }
        val usage = runCatching {
            val um = c.getSystemService(UsageStatsManager::class.java)
            um.queryAndAggregateUsageStats(System.currentTimeMillis() - 120 * 86_400_000L, System.currentTimeMillis())
        }.getOrNull()
        return byName.mapNotNull { (name, list) ->
            val months = list.map { it.date.take(7) }.distinct()
            val known = KNOWN.containsKey(name)
            if (months.size < 2 && !(known && list.isNotEmpty())) return@mapNotNull null
            // a real subscription charges about the same each time
            val typical = list.map { it.amount }.sorted()[list.size / 2]
            if (!known && list.any { abs(it.amount - typical) > typical * 0.2 }) return@mapNotNull null
            val pkg = KNOWN[name]
            val opened = pkg?.let { p -> usage?.get(p)?.lastTimeUsed?.takeIf { it > 0 }?.let { ((System.currentTimeMillis() - it) / 86_400_000L).toInt() } }
            Sub(name.replaceFirstChar { it.uppercase() }, typical, list.size, list.maxOf { it.date }, opened, pkg)
        }.sortedByDescending { it.monthly }
    }

    fun summary(c: Context): String {
        val w = waiting(c)
        val s = runCatching { subscriptions(c) }.getOrDefault(emptyList())
        val idle = s.filter { (it.lastOpenedDays ?: 0) > 30 }
        return buildString {
            append(if (w.isEmpty()) "No one owes you a reply." else "Waiting on replies:\n" + w.take(8).joinToString("\n") { "• ${it.optString("chat")}: “${it.optString("question").take(80)}” (${(System.currentTimeMillis() - it.optLong("t")) / HOUR}h)" })
            append("\n\n")
            append(if (s.isEmpty()) "No repeating charges found in your bank SMS." else "Subscriptions: Rs ${s.sumOf { it.monthly }.toLong()}/month (Rs ${(s.sumOf { it.monthly } * 12).toLong()}/year)" +
                if (idle.isNotEmpty()) "\nNot opened in a month: " + idle.joinToString { it.name } else "")
        }
    }

    @Suppress("unused") private fun date(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().toString()
}
