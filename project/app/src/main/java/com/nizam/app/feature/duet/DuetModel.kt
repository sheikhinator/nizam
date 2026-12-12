package com.nizam.app.feature.duet

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atlas Duet: the chat-first way of working. One conversation is home; long work runs as tasks in
 * the background and reports back into the chat; a morning brief and check-ins arrive as messages.
 *
 * Everything here is kept in small JSON files on the phone (no database migration needed).
 */

data class DButton(val id: String, val label: String, val style: String = "default") // default | primary | danger

data class DCard(
    val header: String,
    val sections: List<String> = emptyList(),
    val fields: List<Pair<String, String>> = emptyList(),
    val buttons: List<DButton> = emptyList()
)

data class DMsg(
    val id: Long,
    val channel: String,
    val fromUser: Boolean,
    val text: String,
    val at: Long = System.currentTimeMillis(),
    /** text | card | report | brief | checkin | note */
    val kind: String = "text",
    val card: DCard? = null,
    val chips: List<String> = emptyList(),
    val reaction: String? = null,
    val taskId: String? = null,
    /** extra data a card's buttons need (for example the actions waiting for approval) */
    val payload: String = ""
)

data class DStep(val text: String, val status: String = "todo", val finding: String = "") // todo | doing | done | skipped

data class DUpdate(val at: Long, val text: String)

data class DTask(
    val id: String,
    val title: String,
    val summary: String = "",
    /** working | review | input | stopped | upnext | suggested | resolved */
    val state: String = "upnext",
    val steps: List<DStep> = emptyList(),
    val updates: List<DUpdate> = emptyList(),
    val resources: List<String> = emptyList(),
    val outcome: String = "",
    val question: String = "",
    val options: List<String> = emptyList(),
    val request: String = "",
    val channel: String = DuetStore.MAIN,
    val pending: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val readyForYou get() = state == "review" || state == "input"
    val open get() = state != "resolved" && state != "suggested"
    val nextStep get() = steps.firstOrNull { it.status == "doing" } ?: steps.firstOrNull { it.status == "todo" }
}

data class DChannel(val id: String, val name: String, val emoji: String = "#")

object DuetStore {
    const val MAIN = "main"

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var dir: File? = null
    @Volatile private var loaded = false
    /** The app, for the few places that name things from a route (repo names). */
    @Volatile var ctx: Context? = null

    private val _msgs = MutableStateFlow<List<DMsg>>(emptyList())
    private val _tasks = MutableStateFlow<List<DTask>>(emptyList())
    private val _channels = MutableStateFlow(listOf(DChannel(MAIN, "Atlas", "✦")))
    val msgs: StateFlow<List<DMsg>> = _msgs
    val tasks: StateFlow<List<DTask>> = _tasks
    val channels: StateFlow<List<DChannel>> = _channels

    private var lastId = System.currentTimeMillis()
    @Synchronized fun newId(): Long { val n = maxOf(System.currentTimeMillis(), lastId + 1); lastId = n; return n }

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        ctx = c.applicationContext
        val d = File(c.applicationContext.filesDir, "duet").apply { mkdirs() }
        dir = d
        runCatching { File(d, "messages.json").takeIf { it.exists() }?.readText()?.let { t -> _msgs.value = JSONArray(t).let { a -> (0 until a.length()).mapNotNull { runCatching { msgFrom(a.getJSONObject(it)) }.getOrNull() } } } }
        runCatching { File(d, "tasks.json").takeIf { it.exists() }?.readText()?.let { t -> _tasks.value = JSONArray(t).let { a -> (0 until a.length()).mapNotNull { runCatching { taskFrom(a.getJSONObject(it)) }.getOrNull() } } } }
        runCatching { File(d, "channels.json").takeIf { it.exists() }?.readText()?.let { t ->
            val list = JSONArray(t).let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> DChannel(o.optString("id"), o.optString("name"), o.optString("emoji", "#")) } } }
            if (list.any { it.id == MAIN }) _channels.value = list
        } }
        lastId = maxOf(lastId, _msgs.value.maxOfOrNull { it.id } ?: 0L)
        loaded = true
    }

    // ---------- messages ----------

    fun add(m: DMsg): DMsg { _msgs.value = (_msgs.value + m).takeLast(2500); save(); return m }

    fun post(channel: String, text: String, kind: String = "text", card: DCard? = null, chips: List<String> = emptyList(),
             taskId: String? = null, payload: String = "", fromUser: Boolean = false): DMsg =
        add(DMsg(newId(), channel, fromUser, text, kind = kind, card = card, chips = chips, taskId = taskId, payload = payload))

    fun update(id: Long, f: (DMsg) -> DMsg) { _msgs.value = _msgs.value.map { if (it.id == id) f(it) else it }; save() }
    fun remove(id: Long) { _msgs.value = _msgs.value.filterNot { it.id == id }; save() }
    /** Clears one chat. Tasks, memory and everything Atlas knows stay. */
    fun clear(channel: String) { _msgs.value = _msgs.value.filterNot { it.channel == channel }; save() }
    fun msg(id: Long) = _msgs.value.firstOrNull { it.id == id }
    fun clearChips(channel: String) {
        if (_msgs.value.none { it.channel == channel && it.chips.isNotEmpty() }) return
        _msgs.value = _msgs.value.map { if (it.channel == channel && it.chips.isNotEmpty()) it.copy(chips = emptyList()) else it }; save()
    }
    fun inChannel(channel: String) = _msgs.value.filter { it.channel == channel }

    // ---------- tasks ----------

    fun task(id: String) = _tasks.value.firstOrNull { it.id == id }
    fun putTask(t: DTask) {
        val now = t.copy(updatedAt = System.currentTimeMillis())
        _tasks.value = if (_tasks.value.any { it.id == t.id }) _tasks.value.map { if (it.id == t.id) now else it } else listOf(now) + _tasks.value
        save()
    }
    fun editTask(id: String, f: (DTask) -> DTask): DTask? { val t = task(id) ?: return null; val n = f(t); putTask(n); return n }
    fun deleteTask(id: String) { _tasks.value = _tasks.value.filterNot { it.id == id }; _msgs.value = _msgs.value.filterNot { it.channel == "task:$id" }; save() }
    fun note(id: String, text: String) = editTask(id) { it.copy(updates = (it.updates + DUpdate(System.currentTimeMillis(), text)).takeLast(40)) }

    // ---------- channels ----------

    fun addChannel(name: String, emoji: String = "#"): DChannel {
        val ch = DChannel("c" + newId(), name.trim().take(40), emoji)
        _channels.value = _channels.value + ch; save(); return ch
    }
    fun renameChannel(id: String, name: String) { _channels.value = _channels.value.map { if (it.id == id) it.copy(name = name.trim().take(40)) else it }; save() }
    fun deleteChannel(id: String) {
        if (id == MAIN) return
        _channels.value = _channels.value.filterNot { it.id == id }
        _msgs.value = _msgs.value.filterNot { it.channel == id }
        save()
    }
    fun channel(id: String) = _channels.value.firstOrNull { it.id == id } ?: _channels.value.first()

    // ---------- saving ----------

    private fun save() {
        val d = dir ?: return
        val m = _msgs.value; val t = _tasks.value; val ch = _channels.value
        io.launch {
            lock.withLock {
                runCatching {
                    write(File(d, "messages.json"), JSONArray().apply { m.forEach { put(msgJson(it)) } }.toString())
                    write(File(d, "tasks.json"), JSONArray().apply { t.forEach { put(taskJson(it)) } }.toString())
                    write(File(d, "channels.json"), JSONArray().apply { ch.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("emoji", it.emoji)) } }.toString())
                }
            }
        }
    }

    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    private fun cardJson(c: DCard) = JSONObject().put("header", c.header)
        .put("sections", JSONArray(c.sections))
        .put("fields", JSONArray().apply { c.fields.forEach { put(JSONObject().put("l", it.first).put("v", it.second)) } })
        .put("buttons", JSONArray().apply { c.buttons.forEach { put(JSONObject().put("id", it.id).put("label", it.label).put("style", it.style)) } })

    private fun cardFrom(o: JSONObject) = DCard(
        o.optString("header"),
        o.optJSONArray("sections").strings(),
        o.optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { f -> f.optString("l") to f.optString("v") } } }.orEmpty(),
        o.optJSONArray("buttons")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { b -> DButton(b.optString("id"), b.optString("label"), b.optString("style", "default")) } } }.orEmpty()
    )

    private fun msgJson(m: DMsg) = JSONObject().put("id", m.id).put("ch", m.channel).put("u", m.fromUser).put("t", m.text)
        .put("at", m.at).put("k", m.kind).put("chips", JSONArray(m.chips))
        .apply { m.card?.let { put("card", cardJson(it)) }; m.reaction?.let { put("r", it) }; m.taskId?.let { put("task", it) }; if (m.payload.isNotEmpty()) put("p", m.payload) }

    private fun msgFrom(o: JSONObject) = DMsg(
        o.getLong("id"), o.optString("ch", MAIN), o.optBoolean("u"), o.optString("t"), o.optLong("at"), o.optString("k", "text"),
        o.optJSONObject("card")?.let { cardFrom(it) }, o.optJSONArray("chips").strings(),
        if (o.has("r")) o.optString("r") else null, if (o.has("task")) o.optString("task") else null, o.optString("p", "")
    )

    private fun taskJson(t: DTask) = JSONObject().put("id", t.id).put("title", t.title).put("summary", t.summary).put("state", t.state)
        .put("steps", JSONArray().apply { t.steps.forEach { put(JSONObject().put("t", it.text).put("s", it.status).put("f", it.finding)) } })
        .put("updates", JSONArray().apply { t.updates.forEach { put(JSONObject().put("at", it.at).put("t", it.text)) } })
        .put("resources", JSONArray(t.resources)).put("outcome", t.outcome).put("question", t.question)
        .put("options", JSONArray(t.options)).put("request", t.request).put("channel", t.channel).put("pending", t.pending)
        .put("created", t.createdAt).put("updated", t.updatedAt)

    private fun taskFrom(o: JSONObject) = DTask(
        o.getString("id"), o.optString("title"), o.optString("summary"), o.optString("state", "upnext"),
        o.optJSONArray("steps")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { s -> DStep(s.optString("t"), s.optString("s", "todo"), s.optString("f")) } } }.orEmpty(),
        o.optJSONArray("updates")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { u -> DUpdate(u.optLong("at"), u.optString("t")) } } }.orEmpty(),
        o.optJSONArray("resources").strings(), o.optString("outcome"), o.optString("question"), o.optJSONArray("options").strings(),
        o.optString("request"), o.optString("channel", MAIN), o.optString("pending"), o.optLong("created"), o.optLong("updated")
    )

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
}

/** The brief and check-in settings, with Duet's defaults: quiet from 10 pm to 8 am, a brief when quiet hours end, check-ins every 6 hours. */
object DuetPrefs {
    private fun p(c: Context) = c.getSharedPreferences("duet", 0)
    fun quietStart(c: Context) = p(c).getInt("quiet_start", 22)
    fun quietEnd(c: Context) = p(c).getInt("quiet_end", 8)
    fun briefOn(c: Context) = p(c).getBoolean("brief_on", true)
    fun checkinsOn(c: Context) = p(c).getBoolean("checkins_on", true)
    fun checkinHours(c: Context) = p(c).getInt("checkin_hours", 6)
    fun splitBubbles(c: Context) = p(c).getBoolean("split", true)
    fun set(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()
    fun set(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()
    fun lastBrief(c: Context) = p(c).getString("last_brief", "")!!
    fun markBrief(c: Context) = p(c).edit().putString("last_brief", java.time.LocalDate.now().toString()).apply()
    fun lastCheckin(c: Context) = p(c).getLong("last_checkin", 0L)
    fun markCheckin(c: Context) = p(c).edit().putLong("last_checkin", System.currentTimeMillis()).apply()
    fun tipsShown(c: Context) = p(c).getBoolean("tips_shown", false)
    fun markTips(c: Context) = p(c).edit().putBoolean("tips_shown", true).apply()
    /** The live notification in the status bar when Atlas is in the background. */
    fun liveBar(c: Context) = p(c).getBoolean("live_bar", true)
    /** The live pill floating over other apps: off until they turn it on. */
    fun floating(c: Context) = p(c).getBoolean("floating_pill", false)
    fun setFloating(c: Context, on: Boolean) = p(c).edit().putBoolean("floating_pill", on).apply()
    /** A screen pinned to the top of the chat, kept live. */
    fun pinned(c: Context): String? = p(c).getString("pinned", null)?.ifBlank { null }
    fun setPinned(c: Context, route: String?) = p(c).edit().putString("pinned", route ?: "").apply()
    fun pinOpen(c: Context) = p(c).getBoolean("pin_open", true)
    fun setPinOpen(c: Context, on: Boolean) = p(c).edit().putBoolean("pin_open", on).apply()

    fun quiet(c: Context, hour: Int = java.time.LocalTime.now().hour): Boolean {
        val s = quietStart(c); val e = quietEnd(c)
        return if (s == e) false else if (s < e) hour in s until e else hour >= s || hour < e
    }
}
