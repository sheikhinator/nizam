package com.nizam.app.feature.reach

import android.content.Context
import com.nizam.app.feature.next.JsonStore
import org.json.JSONObject
import java.time.YearMonth

/**
 * Your logins, sealed with the phone's secure hardware key, so the app agent can sign in to apps and sites for
 * you. Atlas never shows a saved password again, never sends one to the AI, and asks before each sign-in.
 * Banking and payment apps stay off-limits to the agent whatever is saved here.
 */
object Keyring {
    fun store(c: Context) = JsonStore(c, "reach_keyring", sealed = true)
    fun all(c: Context) = runCatching { store(c).all() }.getOrDefault(emptyList()).sortedBy { it.optString("app").lowercase() }
    fun add(c: Context, app: String, user: String, pass: String) =
        store(c).add(JSONObject().put("app", app.trim()).put("user", user.trim()).put("pass", pass).put("t", System.currentTimeMillis()))
    fun remove(c: Context, id: String) = store(c).remove(id)

    /** The saved login for the app now on screen (by package name or app label). */
    fun forApp(c: Context, pkg: String, label: String): JSONObject? {
        val p = pkg.lowercase(); val l = label.lowercase()
        return all(c).firstOrNull { e -> val k = e.optString("app").lowercase().replace(" ", "")
            k.isNotBlank() && (p.contains(k) || l.replace(" ", "").contains(k) || k.contains(l.replace(" ", "")).takeIf { l.length > 3 } == true) }
    }
}

/**
 * Spending limits: per app or shop, the most Atlas may spend in one go and in a month. When the app agent reaches
 * a pay / order / checkout button it reads the total on screen and checks it against your limit. Over the limit
 * it stops. Inside it, it asks as usual — or, if you said so for that shop, goes ahead and records the spend.
 */
object Mandates {
    fun store(c: Context) = JsonStore(c, "reach_mandates")
    fun spend(c: Context) = JsonStore(c, "reach_spend")
    fun all(c: Context) = store(c).all().sortedBy { it.optString("app").lowercase() }
    fun add(c: Context, app: String, perOrder: Double, perMonth: Double, auto: Boolean) =
        store(c).add(JSONObject().put("app", app.trim()).put("perOrder", perOrder).put("perMonth", perMonth).put("auto", auto))
    fun remove(c: Context, id: String) = store(c).remove(id)
    fun setAuto(c: Context, id: String, v: Boolean) = store(c).update(id) { it.put("auto", v) }

    fun forApp(c: Context, pkg: String): JSONObject? {
        val p = pkg.lowercase()
        return all(c).firstOrNull { val k = it.optString("app").lowercase().replace(" ", ""); k.isNotBlank() && p.contains(k) }
    }
    fun spentThisMonth(c: Context, app: String): Double {
        val ym = YearMonth.now().toString()
        return spend(c).all().filter { it.optString("app").equals(app, true) && it.optString("month") == ym }.sumOf { it.optDouble("amount", 0.0) }
    }
    fun record(c: Context, app: String, amount: Double, what: String) {
        spend(c).add(JSONObject().put("app", app).put("amount", amount).put("what", what.take(120)).put("month", YearMonth.now().toString()).put("t", System.currentTimeMillis()))
    }

    private val MONEY = Regex("(?:rs\\.?|pkr|₨)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)|([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(?:rs\\.?|pkr)\\b", RegexOption.IGNORE_CASE)
    /** The amount about to be paid: the figure next to "total" if there is one, otherwise the largest on screen. */
    fun amountOnScreen(lines: List<String>): Double? {
        fun nums(s: String) = MONEY.findAll(s).mapNotNull { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }).replace(",", "").toDoubleOrNull() }.toList()
        val totalIdx = lines.indexOfLast { it.contains("total", true) || it.contains("to pay", true) || it.contains("grand", true) }
        if (totalIdx >= 0) (lines.subList(totalIdx, minOf(lines.size, totalIdx + 3)).flatMap { nums(it) }).maxOrNull()?.let { return it }
        return lines.flatMap { nums(it) }.maxOrNull()
    }

    sealed class Gate { object None : Gate(); data class Go(val note: String) : Gate(); data class Ask(val note: String) : Gate(); data class Stop(val why: String) : Gate() }

    /** Called by the app agent before a pay / order tap. */
    fun gate(c: Context, pkg: String, screen: List<String>): Gate {
        val m = forApp(c, pkg) ?: return Gate.None
        val app = m.optString("app")
        val amt = amountOnScreen(screen) ?: return Gate.Ask("I can't read the total — your limit for $app is Rs ${m.optDouble("perOrder").toLong()} per order")
        val per = m.optDouble("perOrder", 0.0); val month = m.optDouble("perMonth", 0.0)
        val spent = spentThisMonth(c, app)
        if (per > 0 && amt > per) return Gate.Stop("Rs ${amt.toLong()} is over your Rs ${per.toLong()} per-order limit for $app")
        if (month > 0 && spent + amt > month) return Gate.Stop("Rs ${amt.toLong()} would take $app past your Rs ${month.toLong()} monthly limit (Rs ${spent.toLong()} spent)")
        val left = if (month > 0) " · Rs ${(month - spent - amt).toLong()} left this month" else ""
        return if (m.optBoolean("auto")) Gate.Go("Rs ${amt.toLong()} at $app — inside your limit$left") else Gate.Ask("Rs ${amt.toLong()} at $app, inside your limit$left")
    }
}
