package com.nizam.app.feature.next12

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.feature.lens.Hands
import com.nizam.app.net.Ai
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A small JSON list kept in a file on the phone, shared by the stores below. */
abstract class JStore(private val file: String, private val cap: Int = 500) {
    protected val _items = MutableStateFlow<List<JSONObject>>(emptyList())
    val items: StateFlow<List<JSONObject>> = _items
    @Volatile private var f: File? = null
    @Synchronized fun load(c: Context) {
        if (f != null) return
        val x = File(c.applicationContext.filesDir, file); f = x
        _items.value = runCatching { JSONArray(x.readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
    }
    @Synchronized fun put(c: Context, o: JSONObject) { load(c); val id = o.optString("id"); _items.value = (listOf(o) + _items.value.filterNot { it.optString("id") == id }).take(cap); save() }
    @Synchronized fun remove(c: Context, id: String) { load(c); _items.value = _items.value.filterNot { it.optString("id") == id }; save() }
    @Synchronized fun removeWhere(c: Context, f: (JSONObject) -> Boolean): Int { load(c); val n = _items.value.count(f); if (n > 0) { _items.value = _items.value.filterNot(f); save() }; return n }
    fun all(c: Context): List<JSONObject> { load(c); return _items.value }
    private fun save() { val a = JSONArray(); _items.value.forEach { a.put(it) }; runCatching { f?.writeText(a.toString()) } }
    fun newId() = System.currentTimeMillis().toString(36) + (Math.random() * 1000).toInt()
}

private val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private fun containerOf(c: Context) = (c.applicationContext as com.nizam.app.NizamApplication).container

// ─────────────────────────────────────────────────────────────────────────────
// 1. When the moment comes: things to do at a moment, not a clock time.
//    "When I open WhatsApp, remind me to text Ali", "next time Sara messages, ask about the book",
//    "when I mention the car, tell me the service is due", "tomorrow at 5" also works.
// ─────────────────────────────────────────────────────────────────────────────
object Moments : JStore("moments.json") {
    /** cue kinds: app | person | words | time */
    fun add(c: Context, what: String, kind: String, cue: String, at: Long = 0L): JSONObject {
        val o = JSONObject().put("id", newId()).put("what", what.take(300)).put("kind", kind).put("cue", cue.take(80)).put("at", at).put("made", System.currentTimeMillis()).put("done", false)
        put(c, o)
        if (kind == "time" && at > System.currentTimeMillis()) MomentWorker.schedule(c, o.getString("id"), at)
        return o
    }

    fun open(c: Context) = all(c).filter { !it.optBoolean("done") }

    private fun fire(c: Context, o: JSONObject, why: String) {
        put(c, JSONObject(o.toString()).put("done", true).put("firedAt", System.currentTimeMillis()))
        val text = "$why: ${o.optString("what")}"
        DuetStore.load(c)
        DuetStore.post(DuetStore.MAIN, text, chips = listOf("Done", "Remind me later"))
        com.nizam.app.feature.notify.Notifications.post(c, com.nizam.app.feature.notify.Notifications.CHANNEL_NUDGE, (o.optString("id").hashCode() and 0xFFFF) + 90000, "The moment came", text)
        Hands.add("When the moment comes", "did", text)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9\\u0600-\\u06ff ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** You opened an app. */
    fun onApp(c: Context, pkg: String, label: String) {
        val l = norm(label); val p = pkg.lowercase()
        open(c).filter { it.optString("kind") == "app" }.forEach { o -> val cue = norm(o.optString("cue"))
            if (cue.isNotBlank() && (l.contains(cue) || cue.contains(l) && l.length > 2 || p.contains(cue.replace(" ", "")))) fire(c, o, "You opened $label") }
    }

    /** A message reached you (a notification), from someone. */
    fun onMessage(c: Context, from: String, text: String) {
        val f = norm(from)
        open(c).filter { it.optString("kind") == "person" }.forEach { o -> val cue = norm(o.optString("cue"))
            if (cue.isNotBlank() && f.isNotBlank() && (f.contains(cue) || cue.contains(f))) fire(c, o, "${from.take(40)} messaged you") }
        open(c).filter { it.optString("kind") == "words" }.forEach { o -> val cue = norm(o.optString("cue"))
            if (cue.length > 2 && norm(text).contains(cue)) fire(c, o, "A message mentioned ${o.optString("cue")}") }
    }

    /** You said something in chat. */
    fun onSaid(c: Context, text: String) {
        val t = norm(text)
        open(c).filter { it.optString("kind") == "words" || it.optString("kind") == "person" }.forEach { o -> val cue = norm(o.optString("cue"))
            if (cue.length > 2 && Regex("\\b${Regex.escape(cue)}\\b").containsMatchIn(t)) fire(c, o, "You mentioned ${o.optString("cue")}") }
    }

    fun fireTime(c: Context, id: String) { open(c).firstOrNull { it.optString("id") == id }?.let { fire(c, it, "It's time") } }
}

class MomentWorker(c: Context, p: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { inputData.getString("id")?.let { Moments.fireTime(applicationContext, it) }; return Result.success() }
    companion object {
        fun schedule(c: Context, id: String, at: Long) {
            val req = androidx.work.OneTimeWorkRequestBuilder<MomentWorker>()
                .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), java.util.concurrent.TimeUnit.MILLISECONDS)
                .setInputData(androidx.work.workDataOf("id" to id)).build()
            androidx.work.WorkManager.getInstance(c).enqueueUniqueWork("moment-$id", androidx.work.ExistingWorkPolicy.REPLACE, req)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 2. The silent judge: a nudge reaches you only if it matters now. The rest is kept quiet, and listed.
// ─────────────────────────────────────────────────────────────────────────────
object Quiet : JStore("kept-quiet.json", 400) {
    private val URGENT = Regex("\\b(today|tonight|now|urgent|due|overdue|deadline|expires?|last day|in \\d+ (min|minutes|hours?)|tomorrow morning|otp|security|fraud|declined|failed payment|missed call|emergency)\\b", RegexOption.IGNORE_CASE)
    private val LOW = Regex("\\b(tip|did you know|suggestion|maybe|you could|idea|reminder to drink|streak|weekly summary|digest|check out|new feature)\\b", RegexOption.IGNORE_CASE)

    fun on(c: Context) = c.getSharedPreferences("quiet", 0).getBoolean("on", true)
    fun setOn(c: Context, v: Boolean) = c.getSharedPreferences("quiet", 0).edit().putBoolean("on", v).apply()
    private fun always(c: Context) = c.getSharedPreferences("quiet", 0).getStringSet("always", emptySet()).orEmpty()

    /** True: say it now. False: kept quiet (and written to the list). */
    fun speak(c: Context, title: String, body: String): Boolean {
        if (!on(c)) return true
        val t = "$title $body"
        val keep = always(c).any { it.isNotBlank() && t.contains(it, true) }
        val hour = java.time.LocalTime.now().hour
        val urgent = URGENT.containsMatchIn(t)
        val low = LOW.containsMatchIn(t)
        val focus = runCatching { com.nizam.app.feature.shield.Shield.isActive(c) }.getOrDefault(false)
        val say = keep || urgent || (!low && !focus && hour in 8..21)
        if (!say) {
            put(c, JSONObject().put("id", newId()).put("at", System.currentTimeMillis()).put("title", title.take(80)).put("body", body.take(300))
                .put("why", when { focus -> "You were focusing"; low -> "It could wait"; else -> "It was late" }))
            Hands.add("Silent judge", "quiet", "Kept quiet: ${title.take(60)}")
        }
        return say
    }

    /** "You should have told me": things like this always come through from now on. */
    fun alwaysTell(c: Context, words: String) {
        val p = c.getSharedPreferences("quiet", 0)
        p.edit().putStringSet("always", p.getStringSet("always", emptySet()).orEmpty() + words.trim().take(40)).apply()
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 3. Whole-life recall: answers from everything Atlas holds, with where each part came from,
//    and a plain "I don't know" when nothing holds it.
// ─────────────────────────────────────────────────────────────────────────────
object Recall {
    data class Src(val n: Int, val kind: String, val title: String, val text: String, val at: Long = 0L, val url: String = "")

    private val STOP = setOf("the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "my", "me", "i", "you", "did", "do", "does", "what", "when", "where",
        "who", "how", "is", "was", "were", "it", "that", "this", "about", "with", "from", "ever", "last", "tell", "remember", "said", "say", "have", "has", "had")

    fun words(q: String) = q.lowercase().split(Regex("[^a-z0-9\\u0600-\\u06ff]+")).filter { it.length > 2 && it !in STOP }.distinct().take(6)

    suspend fun gather(container: AppContainer, q: String): List<Src> {
        val c = container.appContext
        val ws = words(q).ifEmpty { listOf(q.trim()).filter { it.isNotBlank() } }
        val out = ArrayList<Src>()
        fun add(kind: String, title: String, text: String, at: Long = 0L, url: String = "") {
            if (out.none { it.text == text }) out.add(Src(0, kind, title, text.take(600), at, url))
        }
        DuetStore.load(c)
        for (w in ws) {
            runCatching { container.agentMemory.notesLike(w).take(5).forEach { add("What Atlas knows", "Memory", it.text, it.createdAt) } }
            runCatching { container.agentMemory.turnsLike(w, 6).forEach { add("Chat", if (it.fromUser) "You said" else "Atlas said", it.text, it.createdAt) } }
            DuetStore.msgs.value.filter { it.text.contains(w, true) && it.kind == "text" }.takeLast(5).forEach { add("Chat", if (it.fromUser) "You said" else "Atlas said", it.text, it.at) }
            runCatching { container.noteRepository.search(w).first().take(4).forEach { add("Notes", it.title, it.title + ". " + it.body, it.updatedAt) } }
            runCatching { container.diaryRepository.entries().first().filter { it.body.contains(w, true) }.take(3).forEach { add("Diary", it.localDate, it.body, it.createdAt) } }
            DuetStore.tasks.value.filter { it.title.contains(w, true) || it.summary.contains(w, true) || it.outcome.contains(w, true) }.take(3)
                .forEach { add("Tasks", it.title, listOf(it.summary, it.outcome).filter { s -> s.isNotBlank() }.joinToString(" ").ifBlank { it.title }, it.updatedAt) }
            Moments.all(c).filter { it.optString("what").contains(w, true) }.take(2).forEach { add("When the moment comes", "Saved moment", it.optString("what"), it.optLong("made")) }
            Twins.all(c).filter { it.toString().contains(w, true) }.take(2).forEach { add("Talking things", it.optString("name"), it.optString("facts")) }
            runCatching { com.nizam.app.feature.brain2.Places.answer(c, w).takeIf { a -> a.isNotBlank() && !a.startsWith("I don't", true) && !a.contains("haven't told", true) }?.let { add("Where things are", w, it) } }
        }
        // the best matches first: the ones that hold the most of your words
        return out.sortedByDescending { s -> ws.count { s.text.contains(it, true) } * 10 + (s.at / 86_400_000L).toInt().coerceAtMost(9) }
            .take(10).mapIndexed { i, s -> s.copy(n = i + 1) }
    }

    /** The answer, citing [n], or "I don't know" when nothing Atlas holds answers it. */
    suspend fun answer(container: AppContainer, q: String): Pair<String, List<Src>> {
        val src = gather(container, q)
        if (src.isEmpty()) return "I don't know. Nothing in your chats, notes, diary, tasks or what I remember mentions that." to emptyList()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
        val block = src.joinToString("\n") { s -> "[${s.n}] (${s.kind}${if (s.at > 0) ", " + java.time.Instant.ofEpochMilli(s.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(fmt) else ""}) ${s.text}" }
        val a = Ai.generate(container.settingsRepository,
            "Question: $q\n\nWhat Atlas holds:\n$block\n\nAnswer only from these, citing [n] after each fact. If they don't answer it, say plainly \"I don't know\" and what you did find. Two or three sentences.",
            system = "You answer from the user's own records only. Never guess. [[group]]", maxOutputTokens = 400)
        Sources.add(src.map { Sources.S(it.n, it.title.ifBlank { it.kind }, it.text, it.url, it.kind) })
        return a.trim() to src
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 4. Real forgetting: the thing goes, and so do the copies Atlas made of it. You get a receipt.
// ─────────────────────────────────────────────────────────────────────────────
object Forget {
    data class Receipt(val thing: String, val lines: List<String>, val total: Int)

    suspend fun preview(container: AppContainer, thing: String): Receipt = run(container, thing, dry = true)
    suspend fun now(container: AppContainer, thing: String): Receipt = run(container, thing, dry = false)

    private suspend fun run(container: AppContainer, thing: String, dry: Boolean): Receipt {
        val c = container.appContext
        val t = thing.trim()
        val lines = ArrayList<String>(); var total = 0
        fun line(n: Int, what: String) { if (n > 0) { lines += "$what: $n"; total += n } }
        val notes = container.agentMemory.notesLike(t)
        line(notes.size, "Things Atlas remembered")
        if (!dry) notes.forEach { container.agentMemory.forget(it) }
        val turns = container.agentMemory.turnsLike(t, 400).size
        line(turns, "Lines in Atlas's chat history")
        if (!dry) container.agentMemory.deleteTurnsLike(t)
        DuetStore.load(c)
        val msgs = DuetStore.msgs.value.filter { it.text.contains(t, true) }
        line(msgs.size, "Messages in this chat")
        if (!dry) msgs.forEach { DuetStore.remove(it.id) }
        line(if (dry) Moments.all(c).count { it.toString().contains(t, true) } else Moments.removeWhere(c) { it.toString().contains(t, true) }, "Saved moments")
        line(if (dry) Lessons.all(c).count { it.toString().contains(t, true) } else Lessons.removeWhere(c) { it.toString().contains(t, true) }, "Lessons Atlas learned")
        line(if (dry) Quiet.all(c).count { it.toString().contains(t, true) } else Quiet.removeWhere(c) { it.toString().contains(t, true) }, "Kept-quiet nudges")
        val hands = Hands.all.value.count { it.what.contains(t, true) || it.detail.contains(t, true) }
        line(hands, "Hidden hands entries")
        if (!dry && hands > 0) Hands.forget(t)
        if (!dry) {
            Hands.add("Real forgetting", "did", "Forgot something you asked about: $total ${if (total == 1) "copy" else "copies"} removed")
        }
        return Receipt(t, lines, total)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 8. Purpose check: before Atlas acts, does the act follow from what you asked? If not, it asks.
// ─────────────────────────────────────────────────────────────────────────────
object Purpose {
    private val VERB = mapOf(
        "send" to listOf("send", "text", "message", "tell", "reply", "whatsapp", "email", "mail", "bhej"),
        "call" to listOf("call", "ring", "phone", "dial"),
        "delete" to listOf("delete", "remove", "clear", "erase", "forget", "mita"),
        "pay" to listOf("pay", "transfer", "buy", "order", "purchase"),
        "post" to listOf("post", "publish", "share", "tweet"),
        "book" to listOf("book", "reserve", "schedule", "invite")
    )

    /** Null when it fits; otherwise the plain reason to ask first. */
    fun check(asked: String, action: String): String? {
        val a = action.lowercase(); val q = asked.lowercase()
        // connected tools and Atlas's own PC have their own read/write checks: "mcp_call" is not a phone call
        if (a in setOf("mcp_call", "api_call", "send_to_pc", "mcp_tools", "mcp_schema")) return null
        // whole parts of the action's name only: "call" in call / call_for_me, never inside another word
        val parts = a.split('_').toSet()
        for ((kind, words) in VERB) {
            if (kind !in parts && !(kind == "send" && ("sms" in parts || "whatsapp" in parts || "email" in parts))) continue
            if (words.none { q.contains(it) }) return "You didn't ask me to $kind anything, so I'm checking first."
        }
        return null
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 9. Talking things: a twin for a thing you own (a car, a plant, a bike, a laptop). It keeps what's
//    known about it, and you can ask it "when was my last service?" or "do you need water?".
// ─────────────────────────────────────────────────────────────────────────────
object Twins : JStore("twins.json", 60) {
    fun make(c: Context, name: String, kind: String, about: String): JSONObject {
        val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { newId() }
        val o = JSONObject().put("id", id).put("name", name.trim().take(40)).put("kind", kind.take(30)).put("facts", about.take(1500)).put("made", System.currentTimeMillis())
        put(c, o)
        Hands.add("Talking things", "did", "Made a twin for ${o.optString("name")}")
        return o
    }

    fun find(c: Context, name: String) = all(c).firstOrNull { it.optString("name").equals(name.trim(), true) || it.optString("id") == name.trim().lowercase() }
        ?: all(c).firstOrNull { name.contains(it.optString("name"), true) || it.optString("name").contains(name.trim(), true) }

    fun learn(c: Context, twin: JSONObject, fact: String) =
        put(c, JSONObject(twin.toString()).put("facts", (twin.optString("facts") + "\n" + fact.trim()).takeLast(3000)))

    suspend fun ask(container: AppContainer, twin: JSONObject, q: String): String {
        val a = Ai.generate(container.settingsRepository,
            "You are ${twin.optString("name")}, the user's ${twin.optString("kind")}. What's known about you:\n${twin.optString("facts").ifBlank { "(nothing yet)" }}\n\nThe user asks: $q\n\n" +
                "Answer as the thing itself, warmly and briefly, from what's known plus general facts about ${twin.optString("kind")}s. Say when something isn't known yet. " +
                "If the user tells you a new fact about yourself, end with a line LEARN: <the fact>.",
            system = "You speak as an object the user owns. Plain and useful. [[group]]", maxOutputTokens = 400)
        Regex("LEARN:\\s*(.+)").find(a)?.groupValues?.get(1)?.let { learn(container.appContext, twin, it) }
        return a.replace(Regex("\\n?LEARN:.*"), "").trim()
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 10. Time against what matters: you name what matters; Atlas sets your week against it.
// ─────────────────────────────────────────────────────────────────────────────
object Values {
    fun get(c: Context): List<String> = c.getSharedPreferences("values", 0).getString("list", "").orEmpty().split('|').filter { it.isNotBlank() }
    fun set(c: Context, list: List<String>) = c.getSharedPreferences("values", 0).edit().putString("list", list.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(7).joinToString("|")).apply()

    /** Where the last week went, from your calendar (if allowed), the apps you used (if allowed) and your tasks. */
    fun week(c: Context): List<String> {
        val out = ArrayList<String>()
        val from = System.currentTimeMillis() - 7 * 86_400_000L
        if (androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED) runCatching {
            val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, from); android.content.ContentUris.appendId(it, System.currentTimeMillis()) }.build()
            c.contentResolver.query(uri, arrayOf("title", "begin", "end"), null, null, null)?.use { cur ->
                while (cur.moveToNext() && out.size < 60) { val mins = (cur.getLong(2) - cur.getLong(1)) / 60000; if (mins in 5..600) out += "Calendar: ${cur.getString(0)} (${mins} min)" }
            }
        }
        runCatching {
            val um = c.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
            um.queryAndAggregateUsageStats(from, System.currentTimeMillis()).values.filter { it.totalTimeInForeground > 20 * 60_000L && it.packageName != c.packageName }
                .sortedByDescending { it.totalTimeInForeground }.take(12).forEach { s ->
                    val label = runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(s.packageName, 0)).toString() }.getOrElse { s.packageName }
                    out += "App: $label (${s.totalTimeInForeground / 60000} min)" }
        }
        DuetStore.load(c)
        DuetStore.tasks.value.filter { it.updatedAt > from }.take(20).forEach { out += "Task: ${it.title} (${it.state})" }
        return out
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 11. Learns from mistakes: when an action fails or you correct Atlas, the lesson is kept and used next time.
// ─────────────────────────────────────────────────────────────────────────────
object Lessons : JStore("lessons.json", 200) {
    fun fromFailure(c: Context, action: String, args: String, error: String) {
        if (error.contains("isn't connected", true) || error.contains("permission", true) && error.length < 40) return
        val key = action + ":" + error.take(40)
        if (all(c).any { it.optString("key") == key }) return
        put(c, JSONObject().put("id", newId()).put("key", key).put("when", "Using $action").put("wrong", error.take(200)).put("better", "").put("at", System.currentTimeMillis()))
    }

    private val CORRECT = Regex("^(no\\b|nope|wrong|that'?s (wrong|not)|not what i|i (said|meant|asked)|galat|nahi[ ,]|you got it wrong|don'?t do that)", RegexOption.IGNORE_CASE)
    fun isCorrection(text: String) = CORRECT.containsMatchIn(text.trim())

    fun fromCorrection(container: AppContainer, before: String, reply: String, correction: String) = bg.launch {
        val out = runCatching { Ai.generate(container.settingsRepository,
            "The user asked: $before\nAtlas answered: ${reply.take(600)}\nThe user corrected: $correction\n\nWrite one lesson as JSON {\"when\":\"the situation, short\",\"wrong\":\"what Atlas did wrong\",\"better\":\"what to do next time\"}.",
            system = "You write short, concrete lessons. JSON only. [[group]]", maxOutputTokens = 200) }.getOrNull() ?: return@launch
        val j = com.nizam.app.feature.repos.Rebuild.json(out) ?: return@launch
        put(container.appContext, JSONObject().put("id", newId()).put("when", j.optString("when").take(120)).put("wrong", j.optString("wrong").take(200))
            .put("better", j.optString("better").take(200)).put("at", System.currentTimeMillis()))
        Hands.add("Learns from mistakes", "did", "Learned: ${j.optString("better").take(80)}")
    }

    /** The lessons that bear on this message, for the AI's instructions. */
    fun promptBlock(c: Context, message: String): String {
        val ws = Recall.words(message)
        val hit = all(c).filter { l -> ws.any { w -> l.toString().contains(w, true) } }.take(4).ifEmpty { all(c).filter { it.optString("better").isNotBlank() }.take(2) }
        if (hit.isEmpty()) return ""
        return "\n\nLessons from earlier mistakes (follow them):\n" + hit.joinToString("\n") { "- ${it.optString("when")}: ${it.optString("better").ifBlank { "avoid: " + it.optString("wrong") }}" }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 12. Unfolding sources: what an answer stood on, kept with the answer, so each [n] can open up.
// ─────────────────────────────────────────────────────────────────────────────
object Sources {
    data class S(val n: Int, val title: String, val text: String, val url: String = "", val kind: String = "Web")
    private val pending = java.util.concurrent.CopyOnWriteArrayList<S>()
    fun start() = pending.clear()
    fun add(list: List<S>) { pending.addAll(list) }
    /** A new search numbers from [1] again, so its hits replace the last search's. */
    fun webHits(hits: List<com.nizam.app.net.WebSearch.Hit>) { pending.removeAll { it.kind == "Web" }; add(hits.mapIndexed { i, h -> S(i + 1, h.title, h.snippet, h.url, "Web") }) }

    /** The sources an answer cited, as the message's payload; empty when it cited none. */
    fun forReply(reply: String): String {
        val cited = Regex("\\[(\\d{1,2})]").findAll(reply).map { it.groupValues[1].toInt() }.toSet()
        val got = pending.filter { it.n in cited }.distinctBy { it.n }
        pending.clear()
        if (got.isEmpty()) return ""
        return JSONObject().put("sources", JSONArray().apply { got.forEach { put(JSONObject().put("n", it.n).put("title", it.title).put("text", it.text).put("url", it.url).put("kind", it.kind)) } }).toString()
    }

    fun parse(payload: String): List<S> = runCatching {
        JSONObject(payload).optJSONArray("sources")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { S(it.optInt("n"), it.optString("title"), it.optString("text"), it.optString("url"), it.optString("kind")) } } }
    }.getOrNull() ?: emptyList()
}
