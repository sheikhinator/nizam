package com.nizam.app.feature.reach

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.net.Ai
import org.json.JSONObject

/**
 * Atlas's soul, as a living document. Five parts — who Atlas is, what it values, how it speaks, what it wants
 * for you, and its hard lines — are written together into the soul text Atlas reads before every answer.
 * Every change is versioned and can be rolled back. Once a week Atlas reflects on how things went and proposes
 * changes to its own soul; nothing changes until you accept a proposal.
 */
object SoulPlus {
    val PARTS = listOf(
        "identity" to "Who Atlas is",
        "values" to "What it values",
        "voice" to "How it speaks",
        "will" to "What it wants for me",
        "lines" to "Hard lines it never crosses"
    )
    private fun soul(c: Context) = c.getSharedPreferences("soul", 0)
    private fun p(c: Context) = c.getSharedPreferences("soul_plus", 0)
    fun versions(c: Context) = JsonStore(c, "soul_versions")
    fun proposals(c: Context) = JsonStore(c, "soul_proposals")
    fun reflectOn(c: Context) = p(c).getBoolean("reflect", true)
    fun setReflect(c: Context, v: Boolean) = p(c).edit().putBoolean("reflect", v).apply()

    fun part(c: Context, k: String): String = p(c).getString(k, null) ?: if (k == "voice") soul(c).getString("text", "").orEmpty() else ""
    fun compose(c: Context): String = PARTS.mapNotNull { (k, label) -> part(c, k).trim().takeIf { it.isNotBlank() }?.let { "$label: $it" } }.joinToString("\n").take(1500)

    fun save(c: Context, parts: Map<String, String>, why: String) {
        versions(c).add(JSONObject().put("t", System.currentTimeMillis()).put("why", why).put("parts", JSONObject(PARTS.associate { it.first to part(c, it.first) })))
        val e = p(c).edit(); parts.forEach { (k, v) -> e.putString(k, v.trim()) }; e.apply()
        soul(c).edit().putString("text", compose(c)).apply()
        val all = versions(c).all().sortedBy { it.optLong("t") }; if (all.size > 40) all.take(all.size - 40).forEach { versions(c).remove(it.optString("id")) }
    }

    fun restore(c: Context, id: String): String {
        val v = versions(c).all().firstOrNull { it.optString("id") == id } ?: return "Not found"
        val o = v.optJSONObject("parts") ?: return "Empty version"
        save(c, PARTS.associate { it.first to o.optString(it.first) }, "Rolled back to a version from ${java.text.DateFormat.getDateInstance().format(java.util.Date(v.optLong("t")))}")
        return "Soul restored"
    }

    /** Weekly: Atlas looks at what it has learned about you and proposes up to three changes to its own soul. */
    suspend fun tick(c: Context, container: AppContainer) {
        if (!reflectOn(c) || System.currentTimeMillis() - p(c).getLong("last_reflect", 0L) < 7 * 86_400_000L) return
        reflect(c, container)
    }

    suspend fun reflect(c: Context, container: AppContainer): String {
        p(c).edit().putLong("last_reflect", System.currentTimeMillis()).apply()
        val learned = runCatching { container.agentMemory.recall() }.getOrDefault("").take(2500)
        val declined = runCatching { com.nizam.app.feature.agent.ApprovalInbox.store(c).all().filter { it.optString("state") == "declined" }
            .takeLast(12).joinToString("\n") { "- declined: " + it.optString("action") + " (" + it.optString("purpose").take(80) + ")" } }.getOrDefault("")
        val current = PARTS.joinToString("\n") { (k, l) -> "$k ($l): " + part(c, k).ifBlank { "(empty)" } }
        val raw = Ai.generate(container.settingsRepository,
            "Your soul now:\n$current\n\nWhat you've learned about your person:\n${learned.ifBlank { "(little yet)" }}\n\nThings they said no to:\n${declined.ifBlank { "(none)" }}",
            "You are Atlas, reflecting on your own soul — the standing description of who you are for your person. Propose at most 3 small, " +
                "specific changes that would make you serve them better, based only on the evidence given. Do not propose religious or spiritual framing of yourself. " +
                "Reply with a JSON array only: [{\"part\":\"identity|values|voice|will|lines\",\"new_text\":\"the full new text for that part\",\"why\":\"one line of evidence\"}]. " +
                "Return [] if nothing needs to change.", 900)
        val arr = runCatching { org.json.JSONArray(Ai.cleanJson(raw)) }.getOrNull() ?: return "Nothing to propose."
        var n = 0
        for (i in 0 until minOf(3, arr.length())) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("part"); if (PARTS.none { it.first == k } || o.optString("new_text").isBlank()) continue
            proposals(c).add(JSONObject().put("part", k).put("text", o.optString("new_text").take(500)).put("why", o.optString("why")).put("t", System.currentTimeMillis())); n++
        }
        if (n > 0) Reach.tell(c, 5650, "Atlas wants to change its soul", "$n proposal${if (n > 1) "s" else ""} — you decide.", "nx/reachsoul")
        return if (n == 0) "Nothing to propose." else "$n proposal${if (n > 1) "s" else ""} ready."
    }

    fun accept(c: Context, id: String) {
        val o = proposals(c).all().firstOrNull { it.optString("id") == id } ?: return
        save(c, mapOf(o.optString("part") to o.optString("text")), "Accepted Atlas's proposal: " + o.optString("why"))
        proposals(c).remove(id)
    }
    fun reject(c: Context, id: String) = proposals(c).remove(id)
}
