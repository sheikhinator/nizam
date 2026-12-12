package com.nizam.app.feature.lens

import android.content.Context
import com.nizam.app.feature.repos.RepoModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Hidden hands: everything that acts for you, seen in one place. Which AI read what and where it went,
 * what each repo module did or was stopped from doing, what ran in the background, what Gemini asked.
 * Kept on the phone, newest first, the last 800 entries.
 */
object Hands {
    /** who: the actor ("Atlas's AI · Groq", "LangBot", "Morning brief", "Gemini") · kind: did | sent | refused | blocked | quiet */
    data class Entry(val at: Long, val who: String, val kind: String, val what: String, val detail: String = "")

    private val _all = MutableStateFlow<List<Entry>>(emptyList())
    val all: StateFlow<List<Entry>> = _all
    @Volatile private var file: File? = null
    @Volatile private var loaded = false

    fun init(c: Context) {
        if (loaded) return
        val f = File(c.applicationContext.filesDir, "hands.json"); file = f
        _all.value = runCatching { JSONArray(f.readText()).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Entry(o.optLong("at"), o.optString("who"), o.optString("kind"), o.optString("what"), o.optString("detail")) } } } }.getOrDefault(emptyList())
        loaded = true
    }

    @Synchronized
    fun add(who: String, kind: String, what: String, detail: String = "") {
        val e = Entry(System.currentTimeMillis(), who.take(60), kind, what.take(200), detail.take(400))
        // the same thing again within a minute folds into one line
        val top = _all.value.firstOrNull()
        _all.value = if (top != null && top.who == e.who && top.what == e.what && e.at - top.at < 60_000) listOf(e) + _all.value.drop(1) else (listOf(e) + _all.value).take(800)
        save()
    }

    fun note(m: RepoModule, what: String) = add(m.name, "did", what)
    fun refused(m: RepoModule, what: String) = add(m.name, "refused", "Tried to $what. Not allowed, so it didn't.")
    fun blocked(m: RepoModule, host: String) = add(m.name, "blocked", "Tried to reach $host. Not allowed, so it didn't.")

    /** A request to an AI service: who got it, how much of your words, for what. */
    fun sent(service: String, model: String, chars: Int, purpose: String) =
        add("AI · $service", "sent", "$purpose: about ${(chars / 4).coerceAtLeast(1)} words went to $model")

    fun clear() { _all.value = emptyList(); save() }
    /** Real forgetting reaches here too. */
    @Synchronized fun forget(words: String) { _all.value = _all.value.filterNot { it.what.contains(words, true) || it.detail.contains(words, true) }; save() }

    private fun save() {
        val f = file ?: return
        val a = JSONArray(); _all.value.forEach { a.put(JSONObject().put("at", it.at).put("who", it.who).put("kind", it.kind).put("what", it.what).put("detail", it.detail)) }
        runCatching { f.writeText(a.toString()) }
    }

    /** One plain paragraph: what acted for you today. */
    fun today(): String {
        val start = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val t = _all.value.filter { it.at >= start }
        if (t.isEmpty()) return "Nothing acted for you today yet."
        val byWho = t.groupBy { it.who }.entries.sortedByDescending { it.value.size }
        return byWho.take(8).joinToString("\n") { (w, l) ->
            val stopped = l.count { it.kind == "refused" || it.kind == "blocked" }
            "$w: ${l.size} ${if (l.size == 1) "thing" else "things"}" + (if (stopped > 0) ", $stopped stopped" else "") + ". Latest: ${l.first().what}"
        }
    }
}
