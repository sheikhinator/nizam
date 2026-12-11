package com.nizam.app.ui.style

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.AppContainer
import com.nizam.app.feature.ask.Commands
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.feature.pro.Promises
import com.nizam.app.feature.pro.Sleep
import com.nizam.app.ui.design.rememberSafeScope
import com.nizam.app.ui.nav.Routes
import com.nizam.app.ui.screens.hubs.HubRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Atlas, the new home: one entity you talk to. Everything in the app is reachable from one message bar:
 *  - typing searches every tool, person and note on the phone, instantly and offline
 *  - plain commands ("spent 800 on petrol, task call Ali tomorrow") run on the phone, each with Undo
 *  - anything else goes to Atlas's agent, which can use every Atlas tool, and remembers this conversation
 *  - answers bring their own live cards (money, sleep, prayers, tasks, water), drawn from your real data
 */
object AtlasThread {
    private fun store(c: Context) = JsonStore(c.applicationContext, "atlas_thread")

    fun all(c: Context): List<JSONObject> = runCatching { store(c).all().sortedBy { it.optLong("t") } }.getOrDefault(emptyList())

    fun add(c: Context, role: String, text: String, cards: List<String> = emptyList(), actions: JSONArray? = null): JSONObject {
        val o = JSONObject().put("t", System.currentTimeMillis()).put("role", role).put("text", text).put("cards", JSONArray(cards))
        if (actions != null) o.put("actions", actions)
        runCatching { store(c).add(o); val a = store(c).all(); if (a.size > 200) store(c).save(a.sortedBy { it.optLong("t") }.takeLast(200)) }
        return o
    }

    fun clear(c: Context) { runCatching { store(c).save(emptyList()) } }

    /** The recent conversation as plain lines, so Atlas recalls what was said. */
    fun recall(c: Context, n: Int = 12): String = all(c).takeLast(n).joinToString("\n") { (if (it.optString("role") == "me") "User: " else "Atlas: ") + it.optString("text").take(400) }

    /** Which live cards belong with a message. */
    fun cardsFor(text: String): List<String> {
        val t = text.lowercase(); val out = ArrayList<String>()
        if (Regex("money|spend|spent|budget|expense|kharch|paisa|paise|income|salary|bill").containsMatchIn(t)) out += "money"
        if (Regex("sleep|neend|bed ?time|tired|rest").containsMatchIn(t)) out += "sleep"
        if (Regex("prayer|namaz|namaaz|salah|salat|fajr|dhuhr|zuhr|asr|maghrib|isha").containsMatchIn(t)) out += "prayer"
        if (Regex("task|todo|to-do|plan my day|what should i do|kaam").containsMatchIn(t)) out += "tasks"
        if (Regex("water|pani|hydrat").containsMatchIn(t)) out += "water"
        return out.distinct().take(2)
    }
}

private class Hit(val title: String, val sub: String, val emoji: String, val route: String)

private class Planned(val intent: com.nizam.app.feature.ask.Intent?, val quick: Quick.Step?)

/** More plain commands that run on the phone with no AI: water, prayers, notes, finishing a task, promises. */
object Quick {
    class Step(val label: String, val route: String, val run: suspend (Context, AppContainer) -> Boolean)

    private val WATER = Regex("^(?:drank|drink|had|log|add)?\\s*(\\d{1,4})\\s*(glass|glasses|cup|cups|ml)\\s*(?:of\\s+)?(?:water|pani)?$", RegexOption.IGNORE_CASE)
    private val WATER2 = Regex("^(?:water|pani)\\s+(\\d{1,4})\\s*(glass|glasses|cup|cups|ml)?$", RegexOption.IGNORE_CASE)
    private val PRAYED = Regex("^(?:i\\s+)?(?:prayed|offered|read|parhi|parh li|did)\\s+(fajr|dhuhr|zuhr|asr|maghrib|isha)(?:\\s+prayer)?$", RegexOption.IGNORE_CASE)
    private val PRAYED2 = Regex("^(fajr|dhuhr|zuhr|asr|maghrib|isha)\\s+(?:done|prayed|parh li|ho gayi|ho gai)$", RegexOption.IGNORE_CASE)
    private val NOTE = Regex("^(?:note|save note|note down)\\s*[:\\-]?\\s+(.{2,})$", RegexOption.IGNORE_CASE)
    private val FINISH = Regex("^(?:done with|finished|completed|complete|mark done)\\s+(.{2,})$", RegexOption.IGNORE_CASE)
    private val PROMISE = Regex("^(?:i promised(?: to)?|promise(?: to)?)\\s+(.{3,})$", RegexOption.IGNORE_CASE)
    private val TOOK = Regex("^(?:i\\s+)?(?:took|taken|have taken)\\s+(?:my\\s+)?(?:(morning|noon|evening|night)\\s+)?(.{2,}?)(?:\\s+(?:tablet|tablets|pill|pills|medicine|dose))?$", RegexOption.IGNORE_CASE)
    private val FASTING = Regex("^(?:i'?m|i am)?\\s*(?:fasting|keeping a fast|roza (?:hai|rakha|rakha hai))(?:\\s+today)?$", RegexOption.IGNORE_CASE)
    private val GAVE = Regex("^(?:i\\s+)?(?:gave|donated|paid)\\s+(?:rs\\.?\\s*)?(\\d[\\d,]*)\\s+(?:as\\s+)?(sadaqah|sadqa|sadaqa|charity|khairat|zakat|fitrana|fidya)(?:\\s+to\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val OWES = Regex("^([A-Z][\\p{L}]+)\\s+(?:will|promised to|has to|owes me)\\s+(.{3,})$")

    private fun act(name: String, args: JSONObject): suspend (Context, AppContainer) -> Boolean = { _, ct -> com.nizam.app.feature.agent.Actions.run(ct, name, args).ok }

    fun parse(raw: String): Step? {
        val t = raw.trim().trimEnd('.', '!')
        (WATER.find(t) ?: WATER2.find(t))?.let { m ->
            val n = m.groupValues[1].toInt(); val unit = m.groupValues[2].lowercase()
            val ml = if (unit.startsWith("ml") || (unit.isEmpty() && n > 20)) n else n * 250
            if (ml in 50..5000) return Step("Water +$ml ml", Routes.DIET, act("log_water", JSONObject().put("ml", ml)))
        }
        (PRAYED.find(t) ?: PRAYED2.find(t))?.let { m -> val pr = m.groupValues[1].lowercase().let { if (it == "zuhr") "dhuhr" else it }
            return Step("${pr.replaceFirstChar { it.uppercase() }} marked prayed", Routes.PRAYER, act("log_prayer", JSONObject().put("prayer", pr).put("status", "ON_TIME"))) }
        NOTE.find(t)?.let { m -> val body = m.groupValues[1].trim()
            return Step("Note saved: " + body.take(40), Routes.NOTES, act("add_note", JSONObject().put("title", body.take(48)).put("body", body))) }
        FINISH.find(t)?.let { m -> return Step("Task done: " + m.groupValues[1].trim(), Routes.TASKS, act("complete_task", JSONObject().put("title", m.groupValues[1].trim()))) }
        PROMISE.find(t)?.let { m -> val what = m.groupValues[1].trim()
            return Step("Promise noted: " + what.take(48), "nx/promises") { c, _ -> Promises.add(c, what, Promises.parseWho(what, "mine"), "mine", Promises.parseDue(what)?.toString().orEmpty()); true } }
        FASTING.find(t)?.let { return Step("Fast logged for today", "nx/fasts") { c, _ -> com.nizam.app.feature.pro.Fasts.log(c, com.nizam.app.feature.pro.Fasts.kindOn(java.time.LocalDate.now()) ?: "Other nafl"); true } }
        GAVE.find(t)?.let { m -> val amt = m.groupValues[1].replace(",", ""); val k = m.groupValues[2].lowercase(); val to = m.groupValues[3].trim()
            val kind = when { k.startsWith("zak") -> "Zakat"; k.startsWith("fit") -> "Fitrana"; k.startsWith("fid") -> "Fidya"; else -> "Sadaqah" }
            return Step("$kind Rs $amt recorded" + (if (to.isNotBlank()) " to $to" else ""), "nx/giving") { c, _ ->
                if (kind == "Zakat") com.nizam.app.feature.pro.Zakat.payments(c).add(JSONObject().put("date", java.time.LocalDate.now().toString()).put("amount", amt.toDouble()).put("to", to))
                else com.nizam.app.feature.pro.Giving.store(c).add(JSONObject().put("amt", amt).put("to", to).put("kind", kind).put("date", java.time.LocalDate.now().toString())); true } }
        TOOK.find(t)?.let { m -> val slot = m.groupValues[1].replaceFirstChar { it.uppercase() }; val what = m.groupValues[2].trim()
            return Step("Took $what", "nx/medicines") { c, _ -> val meds = com.nizam.app.feature.pro.Meds
                val med = meds.list(c).all().firstOrNull { it.optString("name").equals(what, true) || it.optString("name").lowercase().startsWith(what.lowercase().split(" ").first()) }
                if (med == null) false else {
                    val slots = meds.slots(med.optString("when"))
                    val s = slot.takeIf { it.isNotBlank() && it in slots } ?: slots.firstOrNull { meds.status(c, med.optString("name"), it) == null } ?: "As needed " + java.time.LocalTime.now().withSecond(0).withNano(0)
                    meds.mark(c, med, s, "Taken"); true } } }
        OWES.find(raw.trim())?.let { m -> val what = m.groupValues[2].trim(); val who = m.groupValues[1]
            return Step("Waiting on $who: " + what.take(40), "nx/promises") { c, _ -> Promises.add(c, what, who, "theirs", Promises.parseDue(what)?.toString().orEmpty()); true } }
        return null
    }
}

@Composable
fun AtlasHome(d: TodayData, container: AppContainer, onOpen: (String) -> Unit) {
    val c = LocalContext.current
    val scope = rememberSafeScope()
    val cs = MaterialTheme.colorScheme
    val light = cs.background.luminance() > 0.5f
    val card = if (light) Color.White else cs.surfaceVariant
    var thread by remember { mutableStateOf(AtlasThread.all(c)) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val tasks by container.taskRepository.all().collectAsState(initial = emptyList())
    val open = tasks.filter { it.completedAt == null && it.deletedAt == null }.sortedBy { it.due ?: Long.MAX_VALUE }
    val notes by produceState(emptyList<Pair<Long, String>>()) { value = runCatching { container.noteRepository.everything().map { it.id to it.title } }.getOrDefault(emptyList()) }
    val people = remember(thread.size) { runCatching { Promises.all(c).mapNotNull { it.optString("who").trim().takeIf { w -> w.isNotBlank() } }.distinctBy { it.lowercase() } }.getOrDefault(emptyList()) }
    LaunchedEffect(thread.size, busy) { if (thread.isNotEmpty()) runCatching { list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1) } }

    fun send(raw: String) {
        val q = raw.trim(); if (q.isEmpty() || busy) return
        text = ""; AtlasThread.add(c, "me", q); thread = AtlasThread.all(c)
        busy = true
        scope.launch {
            // 1. plain commands run on the phone, each with its own Undo
            val whole = Regex("^(note|save note|note down|i promised|promise)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q)
            val parts = if (whole) listOf(q) else q.split(Regex(",\\s*|;\\s*|\\s+and\\s+(?=(spent|paid|pay|received|earned|got|task|add task|remind|todo|open|kharch|kharcha|yaad|drank|prayed|took|gave|donated|done with|finished|note))", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotEmpty() }
            val plans = parts.map { part -> (if (Regex("^(?:i\\s+)?(?:gave|donated|paid)\\s.*(sadaqah|sadqa|sadaqa|charity|khairat|zakat|fitrana|fidya)", RegexOption.IGNORE_CASE).containsMatchIn(part)) Quick.parse(part)?.let { Planned(null, it) } else null)
                ?: Commands.parse(part)?.let { Planned(it, null) } ?: Quick.parse(part)?.let { Planned(null, it) } }
            if (plans.isNotEmpty() && plans.all { it != null }) {
                val done = JSONArray()
                plans.filterNotNull().forEach { pl ->
                    val i = pl.intent
                    if (i != null) runCatching { Commands.run(container, i, onOpen) }.onSuccess {
                        val undo = if (i is com.nizam.app.feature.ask.Intent.OpenTool) null else com.nizam.app.feature.agentic.ActionUndo.recent(c).firstOrNull()
                        done.put(JSONObject().put("label", Commands.describe(i)).put("undo", undo?.toString() ?: ""))
                    }
                    val qk = pl.quick
                    if (qk != null) { val ok = runCatching { qk.run(c, container) }.getOrDefault(false)
                        done.put(JSONObject().put("label", if (ok) qk.label else "Couldn't: " + qk.label.replaceFirstChar { it.lowercase() }).put("undo", "").put("route", qk.route)) }
                }
                AtlasThread.add(c, "atlas", if (done.length() == 1) "Done." else "Done, ${done.length()} things:", AtlasThread.cardsFor(q), done)
            } else {
                // 2. everything else: Atlas's agent, with every tool and the conversation so far
                val prompt = buildString {
                    appendLine("You are Atlas, the user's personal assistant inside the Atlas app. You can use every Atlas tool. Be warm, brief (under 70 words) and concrete; use real numbers from the tools.")
                    appendLine("Atlas has about 900 tools (planners, checklists, writers, calculators, logs, Deen, health, money). For anything specialised, call find_tool, then use_tool with the best id, and tell them which tool you used.")
                    appendLine("The app shows live cards under your answer for money, sleep, prayers, tasks and water, so don't repeat long lists of those numbers.")
                    appendLine("Right now (${LocalTime.now().withNano(0)}, ${d.dateLine}): prayers ${d.prayers.joinToString { (n, ok) -> n + if (ok) " done" else " not yet" }}" +
                        (d.nextPrayer?.let { "; next ${it.first} in ${countdown(it.second)}" } ?: "") + "; ${d.openCount} open tasks (${open.take(5).joinToString { it.title }}), ${d.doneToday} done today" +
                        "; spent today ${money(d.spentToday, d.currency)}, this month ${money(d.spentMonth, d.currency)}; water ${d.waterMl}/${d.waterTarget} ml; food ${d.kcal}/${d.kcalTarget} kcal; gym sets ${d.sets}.")
                    runCatching { val f = com.nizam.app.feature.pro.Fasts; val t = f.store(c).all().firstOrNull { it.optString("d") == java.time.LocalDate.now().toString() }
                        val k = f.kindOn(java.time.LocalDate.now()); if (t != null || k != null || f.qazaLeft(c) > 0) appendLine("Fasting: " + (if (t != null) "fasting today (${t.optString("kind")})" else k?.let { "today is a $it fast day, not logged" } ?: "not fasting today") + ", qaza fasts left ${f.qazaLeft(c)} (tool: open nx/fasts).") }
                    runCatching { com.nizam.app.feature.pro.Meds.digest(c)?.let { appendLine("$it (tool: open nx/medicines).") } }
                    runCatching { val z = com.nizam.app.feature.pro.Zakat; val due = z.dueDate(c); val r = z.compute(c)
                        if (due != null || r.above) appendLine("Zakat: " + (if (r.above) "about ${money(r.due, d.currency)} due on wealth of ${money(r.net, d.currency)}" else "below nisab") +
                            (due?.let { ", zakat year ends $it" } ?: "") + ", paid this year ${money(z.paidThisYear(c), d.currency)} (tool: open nx/zakat).") }
                    runCatching { com.nizam.app.feature.brain2.PersonalModel.facts(c).take(12) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { appendLine("What you know about them: " + it.joinToString("; ")) }
                    com.nizam.app.ui.design.AtlasMemory.recall(c, 14).takeIf { it.isNotBlank() }?.let { appendLine("\nWhat they did recently in Atlas tools (use it to recall and connect things):\n$it") }
                    val r = AtlasThread.recall(c, 12); if (r.isNotBlank()) appendLine("\nConversation so far:\n$r")
                    append("\nUser: $q")
                }
                val reply = runCatching { com.nizam.app.feature.agent.AgentLoop { container }.run(prompt, true, false) }.getOrNull()
                val txt = reply?.reply?.trim()?.ifBlank { null } ?: "I couldn't reach my thinking just now. Check your AI key in Settings, or try again."
                val waiting = reply?.pendingApproval?.size ?: 0
                AtlasThread.add(c, "atlas", txt + if (waiting > 0) "\n\n$waiting action${if (waiting == 1) "" else "s"} waiting for your OK in Approvals." else "", AtlasThread.cardsFor(q + " " + txt))
            }
            thread = AtlasThread.all(c); busy = false
        }
    }

    val hits: List<Hit> = remember(text, notes, people) {
        val q = text.trim(); if (q.length < 2) emptyList() else {
            val tools = HubRegistry.search(q).take(5).map { Hit(it.title, it.blurb, "🧩", it.route) }
            val ps = people.filter { it.contains(q, true) }.take(2).map { Hit(it, "Promises with $it", "👤", "nx/promises") }
            val ns = notes.filter { it.second.contains(q, true) }.take(2).map { Hit(it.second, "Note", "📝", Routes.NOTES) }
            tools + ps + ns
        }
    }

    Box(Modifier.fillMaxSize().background(cs.background)) {
        // the soft colour wash, from your theme's own colours
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val a = if (light) 0.28f else 0.16f
            drawCircle(Brush.radialGradient(listOf(cs.tertiary.copy(alpha = a), Color.Transparent), Offset(w * 0.12f, h * 0.06f), w * 0.75f), w * 0.75f, Offset(w * 0.12f, h * 0.06f))
            drawCircle(Brush.radialGradient(listOf(cs.primary.copy(alpha = a), Color.Transparent), Offset(w * 0.92f, h * 0.12f), w * 0.7f), w * 0.7f, Offset(w * 0.92f, h * 0.12f))
            drawCircle(Brush.radialGradient(listOf(cs.secondary.copy(alpha = a * 0.8f), Color.Transparent), Offset(w * 0.6f, h * 0.36f), w * 0.8f), w * 0.8f, Offset(w * 0.6f, h * 0.36f))
        }
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 190.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item("date") {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(d.dateLine, color = cs.onSurfaceVariant, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box(Modifier.size(36.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(card).clickable { onOpen("nx/being") }, Alignment.Center) { Text("🤖", fontSize = 17.sp) }
                }
            }
            item("hello") {
                Column {
                    Text(d.greeting, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, color = cs.onBackground)
                    Text(listOfNotNull(d.nextPrayer?.let { "${it.first} in ${countdown(it.second)}" }, if (d.unread > 0) "${d.unread} new" else null).joinToString(" · ").ifBlank { "Here's your day." },
                        color = cs.onSurfaceVariant, fontSize = 15.sp)
                }
            }
            item("stats") {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card)) {
                    @Composable fun stat(label: String, value: String, route: String, m: Modifier) =
                        Column(m.clickable { onOpen(route) }.padding(horizontal = 14.dp, vertical = 12.dp)) { Text(label, fontSize = 12.5.sp, color = cs.onSurfaceVariant); Text(value, fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
                    stat("Prayers", "${d.prayers.count { it.second }} of 5", Routes.PRAYER, Modifier.weight(1f))
                    stat("Tasks", "${d.openCount}", Routes.TASKS, Modifier.weight(0.8f))
                    stat("Spent today", if (d.spentToday >= 10000) "%.1fk".format(d.spentToday / 1000) else "%,.0f".format(d.spentToday), Routes.FINANCE, Modifier.weight(1.2f))
                }
            }
            item("next-h") { Header("Up next") }
            item("next") {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card)) {
                    val first = open.firstOrNull()
                    if (first != null) ListRow("✉️", Color(0xFFFF9F0A), first.title, "Task" + (first.due?.let { " · " + dueWord(it) } ?: ""), onClick = { onOpen(Routes.TASKS) }) {
                        Pill("Done", primary = true) { scope.launch { runCatching { container.taskRepository.toggleComplete(first) } } }
                    } else ListRow("✓", Color(0xFF34C759), "Nothing open", "You're clear", onClick = { onOpen(Routes.TASKS) })
                    d.nextPrayer?.let { (n, m) -> Divider(); ListRow("☾", Color(0xFF30B0C7), n, "in ${countdown(m)}", onClick = { onOpen(Routes.PRAYER) }) }
                    open.drop(1).firstOrNull()?.let { t -> Divider(); ListRow("⚡", Color(0xFF5E5CE6), t.title, t.due?.let { dueWord(it) } ?: "Task", onClick = { onOpen(Routes.TASKS) }) }
                }
            }
            if (thread.isEmpty()) {
                item("try-h") { Header("Try asking") }
                item("try") {
                    val tries = listOf("💸" to "How am I doing with money?", "🗓" to "Plan the rest of my day", "😴" to "Why am I sleeping badly?", "🤲" to "Which prayers are left today?")
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        tries.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (e, q) -> Column(Modifier.weight(1f).heightIn(min = 92.dp).clip(RoundedCornerShape(16.dp)).background(card.copy(alpha = 0.85f)).clickable { send(q) }.padding(14.dp)) {
                                Text(e, fontSize = 20.sp); Spacer(Modifier.height(6.dp)); Text(q, fontSize = 14.5.sp, lineHeight = 19.sp) } } } }
                    }
                }
            } else {
                item("chat-h") { Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Header("Conversation"); Text("Clear", color = cs.primary, fontSize = 14.sp, modifier = Modifier.clickable { AtlasThread.clear(c); thread = emptyList() }.padding(6.dp)) } }
                val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                thread.forEachIndexed { i, m ->
                    val old = m.optLong("t") < today
                    if (i == 0 && old) item("earlier") { Text("Earlier", Modifier.fillMaxWidth(), color = cs.onSurfaceVariant, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    if (i > 0 && old.not() && thread[i - 1].optLong("t") < today) item("today$i") { Text("Today", Modifier.fillMaxWidth(), color = cs.onSurfaceVariant, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    item("m$i${m.optLong("t")}") {
                        Column(Modifier.fillMaxWidth()) {
                            if (m.optString("role") == "me") Bubble(m.optString("text"), old)
                            else {
                                Reply(m.optString("text"), old)
                                val acts = m.optJSONArray("actions")
                                if (acts != null && acts.length() > 0) Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card)) {
                                    for (k in 0 until acts.length()) { val a = acts.optJSONObject(k) ?: continue
                                        if (k > 0) Divider()
                                        var undone by remember(a) { mutableStateOf(false) }
                                        ListRow(if (undone) "↺" else "✓", if (undone) Color(0xFF8E8E93) else Color(0xFF34C759), a.optString("label"), if (undone) "Undone" else "", onClick = {}) {
                                            val u = a.optString("undo"); val r = a.optString("route"); if (u.isBlank() && r.isNotBlank()) Pill("Open") { onOpen(r) }
                                            if (u.isNotBlank() && !undone) Pill("Undo") { scope.launch { val ok = runCatching { com.nizam.app.feature.agentic.ActionUndo.undo(container, JSONObject(u)) }.getOrDefault(false); if (ok) undone = true } }
                                        } }
                                }
                                if (!old) JSONArray(m.optJSONArray("cards")?.toString() ?: "[]").let { arr -> for (k in 0 until arr.length()) LiveCard(arr.optString(k), d, container, card, onOpen) }
                            }
                        }
                    }
                }
                if (busy) item("thinking") { Row(verticalAlignment = Alignment.CenterVertically) { Orb(); Text("  Atlas is thinking…", color = cs.onSurfaceVariant, fontSize = 14.sp) } }
            }
        }

        // search results, as you type
        if (hits.isNotEmpty() && !busy) Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(start = 12.dp, end = 12.dp, bottom = 132.dp).fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(card)) {
            Header("Found", Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
            hits.forEachIndexed { i, h -> if (i > 0) Divider(); ListRow(h.emoji, cs.primary.copy(alpha = 0.18f), h.title, h.sub, emojiOnTint = true, onClick = { text = ""; onOpen(h.route) }) }
            Text("Or press send to ask Atlas", Modifier.padding(16.dp, 8.dp, 16.dp, 12.dp), color = cs.onSurfaceVariant, fontSize = 12.5.sp)
        }
        // everything else in the app, one tap away
        if (browse) Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(start = 12.dp, end = 12.dp, bottom = 132.dp).fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(card).padding(bottom = 8.dp)) {
            Header("Everything in Atlas", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp))
            com.nizam.app.ui.design.Hub.values().toList().chunked(3).forEach { row -> Row(Modifier.padding(horizontal = 8.dp)) {
                row.forEach { h -> Text(h.name, Modifier.weight(1f).padding(4.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.08f)).clickable { browse = false; onOpen(Routes.hub(h.name)) }.padding(vertical = 12.dp),
                    color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } } }
            Row(Modifier.padding(horizontal = 12.dp)) { Pill("All tools") { browse = false; onOpen(Routes.MODULES) }; Pill("Settings") { browse = false; onOpen(Routes.SETTINGS) }; Pill("Tool Designer") { browse = false; onOpen("nx/tooldesigner") }; Pill("Look & theme") { browse = false; onOpen("nx/themestudio") } }
        }

        // the message bar
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).background(card).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(cs.onSurface.copy(alpha = 0.07f)).clickable { browse = !browse }, Alignment.Center) { Text(if (browse) "×" else "+", fontSize = 22.sp, color = cs.onSurface) }
                Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    if (text.isEmpty()) Text("Message Atlas", color = cs.onSurfaceVariant, fontSize = 16.sp)
                    BasicTextField(text, { text = it; if (it.isNotEmpty()) browse = false }, Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 16.sp, color = cs.onSurface), cursorBrush = SolidColor(cs.primary),
                        maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send(text) }))
                }
                Box(Modifier.size(42.dp).clip(CircleShape).background(if (text.isBlank()) cs.onSurface else cs.primary).clickable { if (text.isBlank()) onOpen(Routes.VOICE) else send(text) }, Alignment.Center) {
                    Text(if (text.isBlank()) "🎙" else "↑", fontSize = if (text.isBlank()) 16.sp else 20.sp, color = if (text.isBlank()) cs.surface else cs.onPrimary, fontWeight = FontWeight.Bold)
                }
            }
            LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chips = listOf("Log water" to { onOpen(Routes.DIET) }, "Add expense" to { text = "spent " }, "New task" to { text = "task " }, "Prayer" to { onOpen(Routes.PRAYER) },
                    "Quran" to { onOpen(Routes.QURAN) }, "Promises" to { onOpen("nx/promises") }, "Bix" to { onOpen("nx/being3d") })
                items(chips.size) { i -> Text(chips[i].first, Modifier.clip(RoundedCornerShape(50)).background(card.copy(alpha = 0.9f)).border(0.5.dp, cs.onSurface.copy(alpha = 0.12f), RoundedCornerShape(50))
                    .clickable { chips[i].second() }.padding(horizontal = 13.dp, vertical = 7.dp), fontSize = 13.5.sp, color = cs.onSurface) }
            }
        }
    }
}

private fun dueWord(ms: Long): String {
    val d = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate(); val n = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), d)
    return when { n < 0 -> "overdue"; n == 0L -> "today"; n == 1L -> "tomorrow"; n < 7 -> d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }.take(3); else -> d.toString() }
}

@Composable private fun Header(t: String, m: Modifier = Modifier) = Text(t.uppercase(), m.padding(start = 4.dp, top = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, letterSpacing = 0.3.sp)

@Composable private fun Divider() = Box(Modifier.fillMaxWidth().padding(start = 58.dp).height(0.5.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)))

@Composable
private fun ListRow(icon: String, tint: Color, title: String, sub: String, emojiOnTint: Boolean = false, onClick: () -> Unit, trailing: @Composable () -> Unit = { Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), fontSize = 20.sp) }) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(tint), Alignment.Center) { Text(icon, fontSize = 15.sp, color = if (emojiOnTint) Color.Unspecified else Color.White, fontWeight = FontWeight.Bold) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun Pill(t: String, primary: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(t, Modifier.padding(end = 6.dp).clip(RoundedCornerShape(50)).background(if (primary) cs.primary else cs.primary.copy(alpha = 0.12f)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        color = if (primary) cs.onPrimary else cs.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Orb(size: Int = 28) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size.dp).clip(CircleShape).background(Brush.sweepGradient(listOf(cs.tertiary, cs.primary, cs.secondary, cs.tertiary))))
}

@Composable
private fun Bubble(t: String, old: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), Arrangement.End) {
        Text(t, Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(20.dp)).background(cs.onSurface.copy(alpha = if (old) 0.05f else 0.08f)).padding(horizontal = 14.dp, vertical = 9.dp),
            fontSize = 15.sp, color = cs.onSurface.copy(alpha = if (old) 0.55f else 1f))
    }
}

@Composable
private fun Reply(t: String, old: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 1.dp)) { Orb() }
        Text(t, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 21.sp, color = cs.onSurface.copy(alpha = if (old) 0.55f else 1f))
    }
}

/** Live cards under an answer: drawn from your data each time they appear, so they are never stale. */
@Composable
private fun LiveCard(kind: String, d: TodayData, container: AppContainer, card: Color, onOpen: (String) -> Unit) {
    val c = LocalContext.current; val cs = MaterialTheme.colorScheme
    @Composable fun Shell(title: String, right: String, route: String, body: @Composable () -> Unit) {
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).clickable { onOpen(route) }) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), Arrangement.SpaceBetween) { Text(title, fontSize = 13.sp, color = cs.onSurfaceVariant, fontWeight = FontWeight.SemiBold); Text(right, fontSize = 13.sp, color = cs.onSurfaceVariant) }
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp)) { body() }
        }
    }
    when (kind) {
        "money" -> {
            val since = remember { LocalDate.now().minusDays(29).toString() }
            val tx by container.financeRepository.since(since).collectAsState(initial = emptyList())
            val ex = tx.filter { it.kind == "EXPENSE" }
            val daily = (29 downTo 0).map { k -> val day = LocalDate.now().minusDays(k.toLong()).toString(); ex.filter { it.localDate == day }.sumOf { it.amount }.toFloat() }
            val month = LocalDate.now().toString().take(7)
            val cats = ex.filter { it.localDate.startsWith(month) }.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }.entries.sortedByDescending { it.value }.take(4)
            Shell("Spending · 30 days", "this month ${money(ex.filter { it.localDate.startsWith(month) }.sumOf { it.amount }, d.currency)}", Routes.FINANCE) {
                Column {
                    SoftLine(daily, cs.primary, Modifier.fillMaxWidth().height(60.dp))
                    cats.forEach { (n, v) -> Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) { Text(n, fontSize = 14.5.sp); Text(money(v, d.currency), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold) } }
                    if (ex.isEmpty()) Text("No spending logged in the last 30 days.", fontSize = 13.sp, color = cs.onSurfaceVariant)
                }
            }
        }
        "sleep" -> {
            val nights = remember { runCatching { Sleep.store(c).all().sortedBy { it.optString("date") }.takeLast(7) }.getOrDefault(emptyList()) }
            val hrs = nights.map { Sleep.hours(it).toFloat() }
            Shell("Sleep · last ${nights.size} nights", "goal ${"%.1f".format(Sleep.target(c))} h", "nx/sleep") {
                if (hrs.size >= 2) Column { SoftLine(hrs, cs.tertiary, Modifier.fillMaxWidth().height(54.dp)); Text("Average ${Sleep.fmt(hrs.average())}", fontSize = 14.5.sp, modifier = Modifier.padding(top = 6.dp)) }
                else Text("Log a couple of nights in Sleep and they'll show here.", fontSize = 13.sp, color = cs.onSurfaceVariant)
            }
        }
        "prayer" -> Shell("Prayers today", "${d.prayers.count { it.second }} of 5", Routes.PRAYER) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { d.prayers.forEach { (n, ok) -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(if (ok) Color(0xFF34C759) else cs.onSurface.copy(alpha = 0.08f)), Alignment.Center) { Text(if (ok) "✓" else "", color = Color.White, fontWeight = FontWeight.Bold) }
                Text(n, fontSize = 11.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) } } }
        }
        "tasks" -> {
            val tasks by container.taskRepository.all().collectAsState(initial = emptyList())
            val open = tasks.filter { it.completedAt == null && it.deletedAt == null }.sortedBy { it.due ?: Long.MAX_VALUE }.take(5)
            Shell("Open tasks", "${open.size}", Routes.TASKS) {
                Column { if (open.isEmpty()) Text("Nothing open.", fontSize = 14.sp, color = cs.onSurfaceVariant)
                    open.forEach { t -> Text("○  " + t.title + (t.due?.let { " · " + dueWord(it) } ?: ""), fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 3.dp)) } }
            }
        }
        "water" -> Shell("Water today", "${d.waterMl} / ${d.waterTarget} ml", Routes.DIET) {
            val f by animateFloatAsState(if (d.waterTarget <= 0) 0f else (d.waterMl.toFloat() / d.waterTarget).coerceIn(0f, 1f), tween(800), label = "w")
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(cs.onSurface.copy(alpha = 0.08f))) { Box(Modifier.fillMaxWidth(f).height(10.dp).clip(RoundedCornerShape(50)).background(Color(0xFF30B0C7))) }
        }
    }
}

/** A smooth line that draws itself in. */
@Composable
private fun SoftLine(vals: List<Float>, color: Color, modifier: Modifier) {
    val p by rememberDrawIn(vals)
    Canvas(modifier) {
        if (vals.size < 2) return@Canvas
        val mx = vals.max(); val mn = vals.min(); val span = (mx - mn).takeIf { it > 1e-6f } ?: 1f
        val pts = vals.mapIndexed { i, v -> Offset(size.width * i / (vals.size - 1), size.height - 4f - (v - mn) / span * (size.height - 8f)) }
        val n = (p * (pts.size - 1)).toInt().coerceIn(1, pts.size - 1)
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1..n) { val a = pts[i - 1]; val b = pts[i]; val m = (a.x + b.x) / 2f; cubicTo(m, a.y, m, b.y, b.x, b.y) } }
        drawPath(Path().apply { addPath(path); lineTo(pts[n].x, size.height); lineTo(0f, size.height); close() }, Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent)))
        drawPath(path, color, style = Stroke(5f, cap = StrokeCap.Round))
        drawCircle(Color.White, 7f, pts[n]); drawCircle(color, 5f, pts[n])
    }
}
