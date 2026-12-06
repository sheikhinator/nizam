package com.nizam.app.feature.reach

import android.content.Context
import com.nizam.app.feature.agent.ApprovalInbox
import com.nizam.app.feature.agent.Reviewer
import com.nizam.app.feature.jarvis.Background
import com.nizam.app.feature.next.JsonStore
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Your judgment, learned. Every time you approve or decline something in the approval inbox, Atlas notes what
 * kind of request it was and who asked. Once a kind of request has been approved by you at least three times and
 * never declined, Atlas says it can decide those for you — and only if you switch that rule on does it approve
 * them on its own (still written to the inbox as "decided by your judgment"). High-risk requests always wait.
 */
object Judgment {
    fun rules(c: Context) = JsonStore(c, "reach_judgment")
    fun on(c: Context) = Reach.p(c).getBoolean("jd_on", true)
    fun setOn(c: Context, v: Boolean) = Reach.p(c).edit().putBoolean("jd_on", v).apply()

    private fun kind(source: String) = source.substringBefore(" ·").substringBefore(":").trim().ifBlank { "Atlas" }
    fun key(action: String, source: String) = action + "|" + kind(source)

    fun record(c: Context, item: JSONObject, approved: Boolean) {
        runCatching {
            val k = key(item.optString("action"), item.optString("source"))
            val store = rules(c)
            val r = store.all().firstOrNull { it.optString("key") == k }
                ?: store.add(JSONObject().put("key", k).put("action", item.optString("action")).put("source", kind(item.optString("source"))).put("yes", 0).put("no", 0).put("auto", false))
            store.update(r.optString("id")) {
                it.put(if (approved) "yes" else "no", it.optInt(if (approved) "yes" else "no") + 1).put("last", System.currentTimeMillis())
                    .put("example", item.optString("purpose").take(160))
                if (!approved) it.put("auto", false)   // one "no" and Atlas goes back to asking
            }
        }
    }

    fun ready(r: JSONObject) = r.optInt("yes") >= 3 && r.optInt("no") == 0
    fun setAuto(c: Context, id: String, v: Boolean) = rules(c).update(id) { it.put("auto", v) }

    /** Called when something lands in the approval inbox. True when your judgment rule decides it. */
    fun maybeDecide(c: Context, item: JSONObject, verdict: Reviewer.Verdict): Boolean {
        if (!on(c) || verdict.risk == "high" || verdict.decision == "block") return false
        val r = rules(c).all().firstOrNull { it.optString("key") == key(item.optString("action"), item.optString("source")) } ?: return false
        if (!r.optBoolean("auto") || !ready(r)) return false
        val id = item.optString("id")
        Background.scope.launch {
            val container = Background.container(c)
            runCatching { ApprovalInbox.store(c).update(id) { it.put("decidedBy", "your judgment") } }
            ApprovalInbox.decide(container, id, true)
        }
        return true
    }
}
