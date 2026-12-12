package com.nizam.app.feature.nx

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.AppContainer
import com.nizam.app.net.Ai
import com.nizam.app.ui.components.Feedback
import com.nizam.app.ui.design.Capsule
import com.nizam.app.ui.design.Group
import com.nizam.app.ui.design.Space
import com.nizam.app.ui.design.rememberWorkScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Reads the shapes the kinds ask the AI for: checklists, steps, time blocks, sections, Q/A pairs, amounts, code. */
object Parse {
    private val CHECK = Regex("^\\s*[-*•]\\s*\\[( |x|X)]\\s*(.+)$")
    private val NUM = Regex("^\\s*(\\d{1,2})[.)]\\s+(.+)$")
    private val BULLET = Regex("^\\s*[-*•]\\s+(.+)$")
    private val TIME = Regex("^\\s*[*_]*(\\d{1,2})[:.](\\d{2})\\s*(?:[–—-]\\s*(\\d{1,2})[:.](\\d{2}))?[*_]*\\s*[:\\-–—]?\\s*(.+)$")
    private val HEAD = Regex("^\\s*(?:#{1,4}\\s+(.+)|\\*\\*([^*]{2,60})\\*\\*:?\\s*)$")
    val AMOUNT = Regex("(?:Rs\\.?|PKR)\\s?([\\d,]+(?:\\.\\d+)?)\\s*(k|lakh|lac)?", RegexOption.IGNORE_CASE)
    private val ARABIC = Regex("[\\u0600-\\u06FF]")

    fun clean(s: String) = s.replace("**", "").replace("__", "").replace("`", "").trim()
    fun lines(r: String) = r.lines()

    class Section(val title: String, val lines: List<String>)
    fun sections(r: String): List<Section> {
        val out = ArrayList<Section>(); var title = ""; var buf = ArrayList<String>()
        lines(r).forEach { l -> val h = HEAD.find(l)
            if (h != null) { if (title.isNotEmpty() || buf.any { it.isNotBlank() }) out += Section(title, buf); title = clean(h.groupValues[1].ifBlank { h.groupValues[2] }); buf = ArrayList() }
            else buf += l }
        if (title.isNotEmpty() || buf.any { it.isNotBlank() }) out += Section(title, buf)
        return out
    }
    fun section(r: String, vararg names: String): Section? = sections(r).firstOrNull { s -> names.any { s.title.contains(it, true) } }

    fun checks(ls: List<String>): List<String> = ls.mapNotNull { CHECK.find(it)?.groupValues?.get(2)?.let(::clean) }
    fun steps(ls: List<String>): List<String> = ls.mapNotNull { NUM.find(it)?.groupValues?.get(2)?.let(::clean) }
    fun bullets(ls: List<String>): List<String> = ls.mapNotNull { l -> if (CHECK.containsMatchIn(l)) null else BULLET.find(l)?.groupValues?.get(1)?.let(::clean) }
    fun items(ls: List<String>) = checks(ls).ifEmpty { steps(ls) }.ifEmpty { bullets(ls) }

    class Block(val from: LocalTime, val to: LocalTime?, val what: String)
    fun blocks(r: String): List<Block> = lines(r).mapNotNull { l -> TIME.find(l)?.let { m ->
        val g = m.groupValues
        runCatching { Block(LocalTime.of(g[1].toInt(), g[2].toInt()), if (g[3].isNotBlank()) LocalTime.of(g[3].toInt(), g[4].toInt()) else null, clean(g[5])) }.getOrNull() } }

    fun versions(r: String): List<String> = r.split(Regex("\\n\\s*-{3,}\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }

    fun qa(r: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(); var q: String? = null
        lines(r).forEach { l -> val t = clean(l.trim().removePrefix("-").trim())
            when { t.startsWith("Q:", true) -> q = t.drop(2).trim(); t.startsWith("A:", true) && q != null -> { out += q!! to t.drop(2).trim(); q = null } } }
        return out
    }

    fun amount(s: String): Double? = AMOUNT.find(s)?.let { m -> val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        v * when (m.groupValues[2].lowercase()) { "k" -> 1000.0; "lakh", "lac" -> 100000.0; else -> 1.0 } }
    fun labelled(ls: List<String>): List<Pair<String, String>> = bullets(ls).mapNotNull { b -> b.indexOf(':').takeIf { it in 1..60 }?.let { b.take(it).trim() to b.drop(it + 1).trim() } }

    class Code(val lang: String, val body: String)
    fun code(r: String): List<Code> = Regex("```(\\w*)\\n([\\s\\S]*?)```").findAll(r).map { Code(it.groupValues[1], it.groupValues[2].trimEnd()) }.toList()
    fun isArabic(s: String) = ARABIC.containsMatchIn(s) && s.count { ARABIC.matches(it.toString()) } > s.length / 3
    fun minutes(s: String): Int? = Regex("(\\d{1,3})\\s*(?:min|mins|minutes)\\b", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull()
    fun seconds(s: String): Int? = Regex("(\\d{1,3})\\s*(s|sec|secs|seconds)\\b", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("(\\d{1,2})\\s*(min|mins|minutes)\\b", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
    fun dayOffset(s: String): Long? = Regex("^(day|week)\\s*(\\d{1,3})\\s*[:—–-]", RegexOption.IGNORE_CASE).find(s)?.let { m ->
        val n = m.groupValues[2].toLong(); if (m.groupValues[1].equals("week", true)) (n - 1) * 7 else n - 1 }
}

private object Do {
    fun millis(d: LocalDate, t: LocalTime = LocalTime.of(9, 0)) = d.atTime(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    suspend fun task(ct: AppContainer, title: String, due: Long? = null) = ct.taskRepository.add(title.take(140), due, 1)
    suspend fun note(ct: AppContainer, title: String, body: String) = com.nizam.app.feature.agent.Actions.run(ct, "add_note", JSONObject().put("title", title.take(60)).put("body", body))
    fun whatsapp(c: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage("com.whatsapp").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { c.startActivity(i) }.onFailure { Share.text(c, text) }
    }
    fun copy(c: Context, text: String) { (c.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Atlas", text)); Feedback.show("Copied") }
}

/** The small line under a tool's title that says what kind of tool it is and what it can do. */
@Composable
fun KindBadge(spec: Spec) {
    val k = Kinds.of(spec)
    val m = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = Space.page, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(k.label, Modifier.clip(RoundedCornerShape(50)).background(spec.hub.tint().copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = spec.hub.tint())
        Spacer(Modifier.width(8.dp))
        Text(k.what, fontSize = 12.5.sp, color = m.onSurfaceVariant, maxLines = 2)
    }
}

/** The result of an AI tool, laid out for its kind, with the full answer always one tap away. */
@Composable
fun KindResult(spec: AiSpec, r: String, inputs: Map<String, String>, container: AppContainer) {
    val k = Kinds.of(spec)
    var full by remember(r) { mutableStateOf(false) }
    val shaped: Boolean = when (k) {
        ToolKind.CHECKLIST -> ChecklistView(spec, r, container)
        ToolKind.PLAN -> PlanView(spec, r, container)
        ToolKind.TIMELINE -> TimelineView(spec, r, container)
        ToolKind.WRITE -> DraftView(spec, r, container)
        ToolKind.REHEARSE -> RehearseView(spec, r, inputs, container)
        ToolKind.DECIDE -> VerdictView(r)
        ToolKind.LEARN -> StudyView(spec, r, container)
        ToolKind.REFLECT -> ReflectView(spec, r, container)
        ToolKind.INSIGHT -> NumbersView(r, "Key numbers")
        ToolKind.MONEY -> MoneyView(spec, r, container)
        ToolKind.HEALTH -> HealthView(r)
        ToolKind.WORKOUT -> WorkoutView(r)
        ToolKind.DEEN -> DeenView(spec, r, container)
        ToolKind.FOOD -> FoodView(spec, r, container)
        ToolKind.TRIP -> TripView(spec, r, container)
        ToolKind.CREATIVE -> VersionsView(spec, r, container)
        ToolKind.IDEAS -> IdeasView(spec, r, container)
        ToolKind.WORK -> WorkView(spec, r, container)
        ToolKind.TECH -> CodeView(r)
        ToolKind.ADMIN -> AdminView(spec, r, container)
        ToolKind.PEOPLE -> PeopleView(spec, r, container)
        ToolKind.GUIDE -> GuideView(r)
    }
    // the full text is always there: the shaped view on top, the whole answer folded below (or shown when the answer didn't fit the shape)
    if (!shaped) Group(Modifier.padding(horizontal = Space.page, vertical = Space.s)) { Md(r) }
    else if (k != ToolKind.WRITE && k != ToolKind.CREATIVE) {
        Row(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) { Capsule(if (full) "Hide full answer" else "Full answer", full) { full = !full } }
        if (full) Group(Modifier.padding(horizontal = Space.page, vertical = Space.s)) { Md(r) }
    }
}

// ───────────────────────────── shared pieces ─────────────────────────────

@Composable
private fun KCard(title: String? = null, accent: androidx.compose.ui.graphics.Color? = null, content: @Composable () -> Unit) {
    Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) {
        if (title != null) Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = accent ?: MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun Checks(key: String, items: List<String>, container: AppContainer, taskPrefix: String = "") {
    val c = LocalContext.current
    val scope = rememberWorkScope()
    val p = remember { c.getSharedPreferences("kindchk_$key", 0) }
    var tick by remember { mutableIntStateOf(0) }
    val done = remember(tick, items) { items.filter { p.getBoolean(it.hashCode().toString(), false) } }
    LinearProgressIndicator(progress = { if (items.isEmpty()) 0f else done.size / items.size.toFloat() }, Modifier.fillMaxWidth().padding(bottom = 6.dp))
    Text("${done.size} of ${items.size} done", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    items.forEach { it0 -> val on = it0 in done
        Row(Modifier.fillMaxWidth().clickable { p.edit().putBoolean(it0.hashCode().toString(), !on).apply(); tick++ }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, { p.edit().putBoolean(it0.hashCode().toString(), it).apply(); tick++ })
            Text(it0, Modifier.weight(1f), color = if (on) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                style = if (on) MaterialTheme.typography.bodyMedium.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough) else MaterialTheme.typography.bodyMedium)
        } }
    val left = items - done.toSet()
    if (left.isNotEmpty()) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Capsule("Add ${left.size} to tasks", false) { scope.launch { left.forEach { Do.task(container, taskPrefix + it) }; Feedback.show("${left.size} tasks added") } }
        Capsule("Tick all", false) { items.forEach { p.edit().putBoolean(it.hashCode().toString(), true).apply() }; tick++ }
    } else if (items.isNotEmpty()) Capsule("Untick all", false) { items.forEach { p.edit().putBoolean(it.hashCode().toString(), false).apply() }; tick++ }
}

@Composable
private fun Steps(spec: Spec, steps: List<String>, container: AppContainer) {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    steps.forEachIndexed { i, s ->
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(spec.hub.tint().copy(alpha = 0.16f)), Alignment.Center) { Text("${i + 1}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = spec.hub.tint()) }
            Spacer(Modifier.width(10.dp))
            Text(s, Modifier.weight(1f), fontSize = 15.sp)
            Text("＋", Modifier.clip(CircleShape).clickable { scope.launch { val off = Parse.dayOffset(s); Do.task(container, s.replace(Regex("^(day|week)\\s*\\d+\\s*[:—–-]\\s*", RegexOption.IGNORE_CASE), ""), off?.let { Do.millis(LocalDate.now().plusDays(it)) }); Feedback.show("Added to tasks") } }.padding(6.dp), color = m.primary)
        }
    }
    if (steps.size > 1) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Capsule("Add all ${steps.size} as tasks", false) { scope.launch {
            steps.forEachIndexed { i, s -> val off = Parse.dayOffset(s) ?: i.toLong(); Do.task(container, s.replace(Regex("^(day|week)\\s*\\d+\\s*[:—–-]\\s*", RegexOption.IGNORE_CASE), ""), Do.millis(LocalDate.now().plusDays(off))) }
            Feedback.show("${steps.size} tasks added, one a day from today") } }
        Capsule("Save as note", false) { scope.launch { Do.note(container, spec.title, steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")); Feedback.show("Saved to notes") } }
    }
}

@Composable
private fun Bullets(items: List<String>) = items.forEach { Row(Modifier.padding(vertical = 3.dp)) { Text("•  ", color = MaterialTheme.colorScheme.primary); Text(it, fontSize = 15.sp) } }

@Composable
private fun RestSections(r: String, skip: Set<String>) {
    Parse.sections(r).filter { s -> s.title.isNotBlank() && skip.none { s.title.contains(it, true) } && s.lines.any { it.isNotBlank() } }.forEach { s ->
        KCard(s.title) { Md(s.lines.joinToString("\n").trim()) }
    }
}

// ───────────────────────────── the kinds ─────────────────────────────

@Composable
private fun ChecklistView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val secs = Parse.sections(r).map { it.title to Parse.checks(it.lines).ifEmpty { Parse.items(it.lines) } }.filter { it.second.isNotEmpty() }
    if (secs.isEmpty()) return false
    secs.forEach { (t, items) -> KCard(t.ifBlank { "Checklist" }) { Checks(spec.id + t, items, ct) } }
    return true
}

@Composable
private fun PlanView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val steps = Parse.steps(Parse.lines(r)).ifEmpty { return ChecklistView(spec, r, ct) }
    val first = Parse.lines(r).firstOrNull { it.contains("first step", true) }?.let { Parse.clean(it).substringAfter(":").trim() }
    val summary = Parse.lines(r).firstOrNull { it.isNotBlank() && !it.trim().startsWith("#") && Parse.steps(listOf(it)).isEmpty() }?.let(Parse::clean)
    if (first != null) KCard("Start today", MaterialTheme.colorScheme.primary) { Text(first, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
    KCard(summary?.take(120) ?: "The plan") { Steps(spec, steps, ct) }
    val checks = Parse.checks(Parse.lines(r)); if (checks.isNotEmpty()) KCard("Checklist") { Checks(spec.id, checks, ct) }
    return true
}

@Composable
private fun TimelineView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val blocks = Parse.blocks(r).ifEmpty { return PlanView(spec, r, ct) }
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val now = LocalTime.now()
    KCard("Your day") {
        blocks.forEach { b -> val live = b.to != null && !now.isBefore(b.from) && now.isBefore(b.to)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(b.from.toString() + (b.to?.let { "\n$it" } ?: ""), Modifier.width(52.dp), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = if (live) m.primary else m.onSurfaceVariant)
                Box(Modifier.width(3.dp).height(34.dp).clip(RoundedCornerShape(2.dp)).background(if (live) m.primary else spec.hub.tint().copy(alpha = 0.35f)))
                Spacer(Modifier.width(10.dp))
                Text(b.what, Modifier.weight(1f), fontSize = 15.sp, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal)
                if (live) Text("now", color = m.primary, fontSize = 12.sp)
            } }
        Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capsule("Add to today as tasks", false) { scope.launch { val d = LocalDate.now(); blocks.filter { !it.from.isBefore(now) || blocks.size < 3 }.forEach { Do.task(ct, "${it.from} ${it.what}", Do.millis(d, it.from)) }; Feedback.show("Added to today") } }
            Capsule("Tomorrow", false) { scope.launch { val d = LocalDate.now().plusDays(1); blocks.forEach { Do.task(ct, "${it.from} ${it.what}", Do.millis(d, it.from)) }; Feedback.show("Added for tomorrow") } }
        }
    }
    val tips = Parse.bullets(Parse.lines(r)).filter { t -> blocks.none { b -> t.contains(b.what.take(20)) } }
    if (tips.isNotEmpty()) KCard("Tips") { Bullets(tips) }
    return true
}

@Composable
private fun DraftView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val c = LocalContext.current
    val scope = rememberWorkScope()
    val parts = remember(r) { Parse.versions(r) }
    var idx by remember(r) { mutableIntStateOf(0) }
    var text by remember(r, idx) { mutableStateOf(parts.getOrElse(idx) { r }.trim()) }
    var busy by remember { mutableStateOf(false) }
    KCard(if (parts.size > 1) "Draft ${idx + 1} of ${parts.size}" else "Your draft") {
        if (parts.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { parts.indices.forEach { i -> Capsule("Part ${i + 1}", i == idx) { idx = i } } }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), textStyle = MaterialTheme.typography.bodyLarge)
        Text("${text.split(Regex("\\s+")).count { it.isNotBlank() }} words", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Warmer", "Firmer", "Shorter", "More formal", "Simpler", "Roman Urdu", "Urdu", "English").forEach { tone ->
                Capsule(if (busy) "…" else tone, false) { if (busy) return@Capsule; busy = true; scope.launch {
                    runCatching { Ai.generate(ct.settingsRepository, "Rewrite this to be ${tone.lowercase().let { if (it in listOf("roman urdu", "urdu", "english")) "in $tone" else it }}. Keep the meaning and any names, numbers and dates. Output only the rewritten text.\n\n$text",
                        system = "You rewrite text exactly as asked. Output only the text.", maxOutputTokens = 900) }.onSuccess { text = it.trim() }.onFailure { Feedback.show(it.message ?: "Couldn't rewrite") }
                    busy = false } } } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capsule("Copy", false) { Do.copy(c, text) }
            Capsule("WhatsApp", false) { Do.whatsapp(c, text) }
            Capsule("Share", false) { Share.text(c, text, spec.title) }
            Capsule("Save", false) { scope.launch { Do.note(ct, spec.title, text); Feedback.show("Saved to notes") } }
        }
    }
    return true
}

@Composable
private fun RehearseView(spec: Spec, r: String, inputs: Map<String, String>, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val plan = Parse.section(r, "plan")?.let { Parse.items(it.lines) }.orEmpty()
    val opening = Parse.section(r, "opening")?.lines?.joinToString(" ")?.let(Parse::clean)?.trim('"', ' ')
    val replies = Parse.section(r, "might say", "they say")?.let { Parse.items(it.lines) }.orEmpty()
    if (plan.isNotEmpty()) KCard("The plan") { Bullets(plan) }
    if (!opening.isNullOrBlank()) KCard("Say this first", m.primary) { Text("“$opening”", fontSize = 17.sp, fontWeight = FontWeight.Medium) }
    if (replies.isNotEmpty()) KCard("What they might say") { Bullets(replies) }
    // live practice: Atlas plays the other person, then tells you how it went
    val chat = remember(r) { mutableStateListOf<Pair<Boolean, String>>() }
    var said by remember { mutableStateOf(opening.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var verdict by remember(r) { mutableStateOf<String?>(null) }
    val situation = inputs.filterKeys { it != "use" }.values.filter { it.isNotBlank() }.joinToString(". ")
    KCard("Practise it now") {
        if (chat.isEmpty()) Text("Atlas plays the other person, realistically, so you can practise. Type what you'd say.", fontSize = 13.sp, color = m.onSurfaceVariant)
        chat.forEach { (me, t) -> Box(Modifier.fillMaxWidth().padding(vertical = 3.dp), contentAlignment = if (me) Alignment.CenterEnd else Alignment.CenterStart) {
            Text(t, Modifier.clip(RoundedCornerShape(16.dp)).background(if (me) m.primary else m.surfaceVariant).padding(horizontal = 12.dp, vertical = 8.dp), color = if (me) m.onPrimary else m.onSurface, fontSize = 15.sp) } }
        OutlinedTextField(said, { said = it }, Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = { Text("What you'd say…") })
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capsule(if (busy) "…" else "Say it", false) { if (busy || said.isBlank()) return@Capsule; chat += true to said.trim(); said = ""; busy = true; scope.launch {
                val convo = chat.joinToString("\n") { (me, t) -> (if (me) "Me: " else "Them: ") + t }
                runCatching { Ai.generate(ct.settingsRepository, "Situation: $situation\n\nConversation so far:\n$convo\n\nReply as the other person, in 1-3 sentences, realistically (not too easy).",
                    system = "You are role-playing the other person in a practice conversation for ${spec.title}. Stay in role. Never coach during the role-play.", maxOutputTokens = 200) }
                    .onSuccess { chat += false to it.trim() }.onFailure { Feedback.show(it.message ?: "Couldn't reply") }
                busy = false } }
            if (chat.count { it.first } >= 2) Capsule("How did I do?", false) { busy = true; scope.launch {
                runCatching { Ai.generate(ct.settingsRepository, "Situation: $situation\n\n" + chat.joinToString("\n") { (me, t) -> (if (me) "Me: " else "Them: ") + t } + "\n\nGive me feedback: '### Went well' (2 bullets), '### Try instead' (2 bullets with exact better lines), 'Score: N/10'.",
                    system = "You are a kind, honest communication coach.", maxOutputTokens = 500) }.onSuccess { verdict = it }.onFailure { Feedback.show(it.message ?: "Couldn't do that") }
                busy = false } }
            if (chat.isNotEmpty()) Capsule("Start over", false) { chat.clear(); verdict = null; said = opening.orEmpty() }
        }
        verdict?.let { Spacer(Modifier.height(8.dp)); Md(it) }
    }
    return true
}

@Composable
private fun VerdictView(r: String): Boolean {
    val m = MaterialTheme.colorScheme
    val v = Parse.lines(r).firstOrNull { Parse.clean(it).startsWith("Verdict", true) }?.let { Parse.clean(it).substringAfter(":").trim() } ?: return false
    val conf = Parse.lines(r).firstOrNull { Parse.clean(it).startsWith("Confidence", true) }?.let { Parse.clean(it).substringAfter(":").trim().lowercase() }
    Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) {
        Text("VERDICT", fontSize = 11.sp, letterSpacing = 1.2.sp, color = m.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
        Text(v, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        if (conf != null) { val n = when { "high" in conf -> 3; "medium" in conf -> 2; else -> 1 }
            Row(verticalAlignment = Alignment.CenterVertically) { repeat(3) { i -> Box(Modifier.padding(end = 4.dp).size(width = 22.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(if (i < n) m.primary else m.surfaceVariant)) }
                Text("  ${conf.replaceFirstChar { it.uppercase() }} confidence", fontSize = 12.sp, color = m.onSurfaceVariant) } }
    }
    val table = Parse.lines(r).filter { it.trim().startsWith("|") }
    val rows = table.drop(2).mapNotNull { l -> l.trim().trim('|').split("|").map { Parse.clean(it) }.takeIf { it.size >= 2 } }
    if (rows.isNotEmpty()) KCard("Options") {
        val best = rows.maxByOrNull { it[1].substringBefore("/").trim().toDoubleOrNull() ?: 0.0 }
        rows.forEach { row -> val score = row[1].substringBefore("/").trim().toDoubleOrNull() ?: 0.0
            Column(Modifier.padding(vertical = 5.dp)) {
                Row { Text(row[0], Modifier.weight(1f), fontWeight = if (row == best) FontWeight.Bold else FontWeight.Medium); Text("${row[1]}", color = if (row == best) m.primary else m.onSurfaceVariant) }
                LinearProgressIndicator(progress = { (score / 10).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 3.dp), color = if (row == best) m.primary else m.secondary)
                if (row.size > 2) Text(row[2], fontSize = 13.sp, color = m.onSurfaceVariant)
            } }
    }
    RestSections(r, setOf("verdict", "confidence", "option"))
    return true
}

@Composable
private fun StudyView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val cards = remember(r) { Parse.qa(r) }
    val body = r.substringBefore("### Flashcards").substringBefore("## Flashcards").trim()
    if (body.isNotBlank()) Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) { Md(body) }
    if (cards.isEmpty()) return body.isNotBlank()
    var i by remember(r) { mutableIntStateOf(0) }
    var flip by remember(r, i) { mutableStateOf(false) }
    var known by remember(r) { mutableIntStateOf(0) }
    val done = i >= cards.size
    KCard("Test yourself · ${minOf(i + 1, cards.size)} of ${cards.size}") {
        if (done) {
            Text("You knew $known of ${cards.size}.", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Capsule("Again", false) { i = 0; known = 0 }
                Capsule("Save cards to notes", false) { scope.launch { Do.note(ct, "Flashcards · ${spec.title}", cards.joinToString("\n\n") { "Q: ${it.first}\nA: ${it.second}" }); Feedback.show("Saved") } }
            }
        } else {
            val (q, a) = cards[i]
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).clip(RoundedCornerShape(14.dp)).background(if (flip) m.primary.copy(alpha = 0.10f) else m.surfaceVariant).clickable { flip = !flip }.padding(16.dp), Alignment.Center) {
                Text(if (flip) a else q, textAlign = TextAlign.Center, fontSize = if (flip) 16.sp else 18.sp, fontWeight = if (flip) FontWeight.Normal else FontWeight.SemiBold)
            }
            Text(if (flip) "" else "Tap the card to see the answer", fontSize = 12.sp, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (flip) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Capsule("I knew it", false) { known++; i++ }; Capsule("Not yet", false) { i++ } }
        }
    }
    return true
}

@Composable
private fun ReflectView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val notice = Parse.section(r, "notice")?.let { Parse.items(it.lines) }.orEmpty()
    val q = Parse.section(r, "question")?.lines?.joinToString(" ")?.let(Parse::clean)
    val step = Parse.section(r, "small step", "step")?.lines?.joinToString(" ")?.let(Parse::clean)
    if (notice.isEmpty() && q.isNullOrBlank()) return false
    if (notice.isNotEmpty()) KCard("What I notice") { Bullets(notice) }
    var answer by remember(r) { mutableStateOf("") }
    var mood by remember(r) { mutableStateOf("") }
    if (!q.isNullOrBlank()) KCard("A question for you", m.primary) {
        Text(q, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        OutlinedTextField(answer, { answer = it }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 90.dp), placeholder = { Text("Write freely. Only you see this.") })
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("😔", "😐", "🙂", "😊").forEach { e -> Capsule(e, mood == e) { mood = e } } }
    }
    if (!step.isNullOrBlank()) KCard("One small step") { Text(step, fontSize = 15.sp)
        Row(Modifier.padding(top = 6.dp)) { Capsule("Add as task for today", false) { scope.launch { Do.task(ct, step, Do.millis(LocalDate.now(), LocalTime.of(20, 0))); Feedback.show("Added") } } } }
    Row(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) {
        Capsule("Keep in my journal", false) { scope.launch {
            Do.note(ct, "${spec.title} · ${LocalDate.now()}", listOfNotNull(mood.takeIf { it.isNotBlank() }?.let { "Mood: $it" }, notice.joinToString("\n") { "- $it" }, q?.let { "Q: $it" }, answer.takeIf { it.isNotBlank() }?.let { "Me: $it" }, step?.let { "Step: $it" }).joinToString("\n\n"))
            com.nizam.app.ui.design.AtlasMemory.note(ct.appContext, spec.title, "reflected" + (mood.takeIf { it.isNotBlank() }?.let { ", mood $it" } ?: "") + (answer.takeIf { it.isNotBlank() }?.let { ": " + it.take(120) } ?: ""), "nx/${spec.id}")
            Feedback.show("Saved to your journal") } }
    }
    return true
}

@Composable
private fun NumbersView(r: String, title: String): Boolean {
    val m = MaterialTheme.colorScheme
    val nums = (Parse.section(r, "key numbers", "the numbers", "numbers")?.let { Parse.labelled(it.lines) } ?: Parse.labelled(Parse.lines(r))).take(8)
    if (nums.isEmpty()) return false
    KCard(title) {
        nums.chunked(2).forEach { row -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (l, v) -> Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(m.surfaceVariant).padding(10.dp)) {
                Text(v, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2); Text(l, fontSize = 12.sp, color = m.onSurfaceVariant, maxLines = 2) } }
            if (row.size == 1) Spacer(Modifier.weight(1f)) } }
    }
    RestSections(r, setOf("key numbers", "the numbers"))
    return true
}

@Composable
private fun MoneyView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val rows = (Parse.section(r, "numbers")?.let { Parse.labelled(it.lines) } ?: Parse.labelled(Parse.lines(r))).mapNotNull { (l, v) -> Parse.amount(v)?.let { Triple(l, v, it) } }.take(10)
    if (rows.isEmpty()) return NumbersView(r, "The numbers")
    val max = rows.maxOf { it.third }.coerceAtLeast(1.0)
    KCard("The numbers") {
        rows.forEach { (l, v, a) -> Column(Modifier.padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(l, Modifier.weight(1f), fontSize = 14.sp); Text(v.substringBefore("(").trim().take(28), fontWeight = FontWeight.SemiBold)
                Text("  Log", Modifier.clickable { scope.launch { runCatching { ct.financeRepository.add(a, "EXPENSE", l.take(30), spec.title) }.onSuccess { Feedback.show("Logged ${rs(a)} as spending") } } }, color = m.primary, fontSize = 13.sp) }
            Box(Modifier.fillMaxWidth((a / max).toFloat().coerceIn(0.03f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(spec.hub.tint().copy(alpha = 0.6f)))
        } }
        Text("Tap Log to record an amount as spending.", fontSize = 12.sp, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
    val steps = Parse.section(r, "what to do", "steps")?.let { Parse.steps(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    if (steps.isNotEmpty()) KCard("What to do") { Steps(spec, steps, ct) }
    RestSections(r, setOf("numbers", "what to do", "steps"))
    return true
}

@Composable
private fun HealthView(r: String): Boolean {
    val m = MaterialTheme.colorScheme
    val flags = Parse.section(r, "see a doctor", "warning", "urgent")?.let { Parse.items(it.lines) }.orEmpty()
    val secs = Parse.sections(r).filter { it.title.isNotBlank() && !it.title.contains("doctor", true) }
    if (flags.isEmpty() && secs.isEmpty()) return false
    if (flags.isNotEmpty()) KCard("See a doctor if", m.error) { Bullets(flags) }
    secs.forEach { s -> KCard(s.title) { Md(s.lines.joinToString("\n").trim()) } }
    Text("General information, not a diagnosis. If you're worried, see a doctor; in an emergency call 1122 or 115.", Modifier.padding(horizontal = Space.page, vertical = 4.dp), fontSize = 12.sp, color = m.onSurfaceVariant)
    return true
}

@Composable
private fun WorkoutView(r: String): Boolean {
    val m = MaterialTheme.colorScheme
    val moves = remember(r) { Parse.bullets(Parse.lines(r)).filter { Regex("—|–|-\\s*\\d|\\d+\\s*(s|sec|reps|min)", RegexOption.IGNORE_CASE).containsMatchIn(it) }.map { it to (Parse.seconds(it)) } }
    if (moves.isEmpty()) return false
    var i by remember(r) { mutableIntStateOf(-1) }
    var left by remember(r) { mutableIntStateOf(0) }
    var running by remember(r) { mutableStateOf(false) }
    LaunchedEffect(running, i) {
        while (running && left > 0) { delay(1000); left-- }
        if (running && left == 0 && i in moves.indices && moves[i].second != null) { if (i + 1 < moves.size) { i++; left = moves[i].second ?: 0; running = moves[i].second != null } else running = false }
    }
    KCard("Routine · ${moves.size} moves · about ${(moves.sumOf { it.second ?: 40 } / 60).coerceAtLeast(1)} min") {
        if (i in moves.indices) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(m.primary.copy(alpha = 0.10f)).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(moves[i].first.substringBefore("—").substringBefore("–").trim(), fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(if (moves[i].second != null) "${left}s" else moves[i].first.substringAfterLast("—").trim(), fontSize = 40.sp, fontWeight = FontWeight.Black, color = m.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (moves[i].second != null) Capsule(if (running) "Pause" else "Go", running) { running = !running }
                Capsule(if (i + 1 < moves.size) "Next" else "Finish", false) { if (i + 1 < moves.size) { i++; left = moves[i].second ?: 0; running = moves[i].second != null } else { i = -1; running = false; Feedback.show("Routine done. Well done!") } }
            }
        } else Capsule("Start routine", false) { i = 0; left = moves[0].second ?: 0; running = moves[0].second != null }
        Spacer(Modifier.height(8.dp))
        moves.forEachIndexed { j, (t, _) -> Text("${j + 1}. $t", Modifier.padding(vertical = 2.dp), fontWeight = if (j == i) FontWeight.Bold else FontWeight.Normal, color = if (j < i) m.onSurfaceVariant else m.onSurface) }
    }
    return true
}

@Composable
private fun DeenView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val c = LocalContext.current
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val ls = Parse.lines(r)
    val arabic = ls.indices.filter { Parse.isArabic(ls[it]) }
    Parse.sections(r).forEach { s ->
        KCard(s.title.takeIf { it.isNotBlank() }) {
            var k = 0
            while (k < s.lines.size) { val l = s.lines[k]
                if (Parse.isArabic(l)) {
                    val tr = s.lines.getOrNull(k + 1)?.takeIf { it.contains("Translit", true) }?.let { Parse.clean(it).substringAfter(":").trim() }
                    val mean = s.lines.getOrNull(k + 2)?.takeIf { it.contains("Meaning", true) }?.let { Parse.clean(it).substringAfter(":").trim() }
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(spec.hub.tint().copy(alpha = 0.08f)).padding(14.dp)) {
                        Text(Parse.clean(l), Modifier.fillMaxWidth(), fontSize = 26.sp, lineHeight = 44.sp, textAlign = TextAlign.Right, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Rtl))
                        tr?.let { Text(it, fontSize = 14.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
                        mean?.let { Text(it, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp)) }
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Capsule("Copy", false) { Do.copy(c, listOfNotNull(Parse.clean(l), tr, mean).joinToString("\n")) }
                            Capsule("Keep this dua", false) { scope.launch { Do.note(ct, "Dua · " + (mean?.take(40) ?: spec.title), listOfNotNull(Parse.clean(l), tr, mean).joinToString("\n")); Feedback.show("Saved to notes") } }
                        }
                    }
                    k += 1 + (if (tr != null) 1 else 0) + (if (mean != null) 1 else 0)
                } else { if (l.isNotBlank()) Md(l); k++ }
            }
        }
    }
    val steps = Parse.steps(ls); if (steps.size > 2 && arabic.isEmpty()) KCard("Do it") { Steps(spec, steps, ct) }
    Text("Confirm rulings with a scholar you trust.", Modifier.padding(horizontal = Space.page, vertical = 4.dp), fontSize = 12.sp, color = m.onSurfaceVariant)
    return true
}

@Composable
private fun FoodView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val ing = Parse.section(r, "ingredient")?.let { Parse.items(it.lines) }.orEmpty()
    val steps = Parse.section(r, "steps", "method")?.let { Parse.steps(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    if (ing.isEmpty() && steps.isEmpty()) return PlanView(spec, r, ct)
    if (ing.isNotEmpty()) KCard("Ingredients") {
        Checks(spec.id + "ing", ing, ct, "Buy: ")
        Text("Tick what you already have; the rest can go on your tasks as a shopping list.", fontSize = 12.sp, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
    if (steps.isNotEmpty()) KCard("Cook") {
        var timerFor by remember(r) { mutableIntStateOf(-1) }
        var left by remember(r) { mutableIntStateOf(0) }
        LaunchedEffect(timerFor) { while (timerFor >= 0 && left > 0) { delay(1000); left-- }; if (timerFor >= 0 && left == 0) { Feedback.show("Timer done: step ${timerFor + 1}"); timerFor = -1 } }
        steps.forEachIndexed { i, s -> Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}.", Modifier.width(24.dp), color = spec.hub.tint(), fontWeight = FontWeight.Bold); Text(s, Modifier.weight(1f), fontSize = 15.sp)
            Parse.minutes(s)?.let { min -> Capsule(if (timerFor == i) "%d:%02d".format(left / 60, left % 60) else "⏱ $min min", timerFor == i) { if (timerFor == i) timerFor = -1 else { left = min * 60; timerFor = i } } }
        } }
    }
    RestSections(r, setOf("ingredient", "steps", "method"))
    return true
}

@Composable
private fun TripView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val scope = rememberWorkScope()
    val days = Parse.sections(r).filter { it.title.startsWith("Day", true) }
    val pack = Parse.section(r, "pack")?.let { Parse.checks(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    if (days.isEmpty() && pack.isEmpty()) return ChecklistView(spec, r, ct)
    if (days.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            days.forEach { d -> Column(Modifier.width(260.dp).clip(RoundedCornerShape(18.dp)).background(com.nizam.app.ui.design.AtlasLook.card()).padding(14.dp)) {
                Text(d.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = spec.hub.tint()); Spacer(Modifier.height(6.dp)); Bullets(Parse.items(d.lines).ifEmpty { d.lines.filter { it.isNotBlank() }.map(Parse::clean) }) } }
        }
        Row(Modifier.padding(horizontal = Space.page).horizontalScroll(rememberScrollState())) { Capsule("Add days to tasks", false) { scope.launch {
            days.forEachIndexed { i, d -> Do.task(ct, d.title, Do.millis(LocalDate.now().plusDays(i.toLong()))) }; Feedback.show("${days.size} days added") } } }
    }
    if (pack.isNotEmpty()) KCard("Pack") { Checks(spec.id + "pack", pack, ct, "Pack: ") }
    RestSections(r, setOf("day", "pack"))
    return true
}

@Composable
private fun VersionsView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val c = LocalContext.current
    val scope = rememberWorkScope()
    val vs = remember(r) { Parse.versions(r) }
    if (vs.size < 2) return DraftView(spec, r, ct)
    var i by remember(r) { mutableIntStateOf(0) }
    KCard("Version ${i + 1} of ${vs.size}") {
        Row(Modifier.padding(bottom = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { vs.indices.forEach { j -> Capsule("${j + 1}", j == i) { i = j } } }
        Md(vs[i])
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capsule("Keep this one", false) { scope.launch { Do.note(ct, spec.title, vs[i]); com.nizam.app.ui.design.AtlasMemory.note(c, spec.title, "kept: " + vs[i].take(120), "nx/${spec.id}"); Feedback.show("Saved to notes") } }
            Capsule("Copy", false) { Do.copy(c, Parse.clean(vs[i])) }
            Capsule("Share", false) { Share.text(c, Parse.clean(vs[i]), spec.title) }
        }
    }
    return true
}

@Composable
private fun IdeasView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val c = LocalContext.current
    val scope = rememberWorkScope()
    val m = MaterialTheme.colorScheme
    val ideas = remember(r) { Parse.bullets(Parse.lines(r)).ifEmpty { Parse.steps(Parse.lines(r)) } }
    if (ideas.isEmpty()) return false
    val p = remember { c.getSharedPreferences("kindstar_${spec.id}", 0) }
    var tick by remember { mutableIntStateOf(0) }
    KCard("${ideas.size} ideas") {
        ideas.forEach { idea -> val starred = remember(tick) { p.getBoolean(idea.hashCode().toString(), false) }
            val name = idea.substringBefore(" — ").substringBefore(" - ").trim(); val why = idea.substringAfter(" — ", idea.substringAfter(" - ", "")).trim()
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (starred) "★" else "☆", Modifier.clickable { p.edit().putBoolean(idea.hashCode().toString(), !starred).apply(); tick++ }.padding(end = 10.dp), fontSize = 20.sp, color = if (starred) m.primary else m.onSurfaceVariant)
                Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); if (why.isNotBlank() && why != idea) Text(why, fontSize = 13.sp, color = m.onSurfaceVariant) }
                Text("Try", Modifier.clickable { scope.launch { Do.task(ct, name, Do.millis(LocalDate.now().plusDays(1))); Feedback.show("Added for tomorrow") } }.padding(6.dp), color = m.primary, fontSize = 13.sp)
            } }
        val starred = ideas.filter { p.getBoolean(it.hashCode().toString(), false) }
        if (starred.isNotEmpty()) Capsule("Save ${starred.size} starred to notes", false) { scope.launch { Do.note(ct, spec.title, starred.joinToString("\n") { "- $it" }); Feedback.show("Saved") } }
    }
    return true
}

@Composable
private fun WorkView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val actions = Parse.section(r, "action")?.let { Parse.checks(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    val secs = Parse.sections(r).filter { it.title.isNotBlank() && !it.title.contains("action", true) }
    if (actions.isEmpty() && secs.isEmpty()) return false
    secs.forEach { s -> KCard(s.title) { Md(s.lines.joinToString("\n").trim()) } }
    if (actions.isNotEmpty()) KCard("Action items") { Checks(spec.id + "act", actions, ct) }
    return true
}

@Composable
private fun CodeView(r: String): Boolean {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    val blocks = Parse.code(r)
    if (blocks.isEmpty()) return false
    val outside = r.replace(Regex("```\\w*\\n[\\s\\S]*?```"), "").trim()
    blocks.forEach { b -> Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(b.lang.ifBlank { "code" }, Modifier.weight(1f), fontSize = 12.sp, color = m.onSurfaceVariant); Capsule("Copy", false) { Do.copy(c, b.body) } }
        Text(b.body, Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(m.surfaceVariant).horizontalScroll(rememberScrollState()).padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    } }
    if (outside.isNotBlank()) Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) { Md(outside) }
    return true
}

@Composable
private fun AdminView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val steps = Parse.section(r, "steps")?.let { Parse.steps(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    val docs = Parse.section(r, "document")?.let { Parse.checks(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    val draft = Parse.section(r, "draft", "letter")?.lines?.joinToString("\n")?.trim()
    if (steps.isEmpty() && docs.isEmpty() && draft.isNullOrBlank()) return false
    if (steps.isNotEmpty()) KCard("Steps") { Steps(spec, steps, ct) }
    if (docs.isNotEmpty()) KCard("Documents to gather") { Checks(spec.id + "docs", docs, ct, "Get: ") }
    if (!draft.isNullOrBlank()) DraftView(spec, draft, ct)
    RestSections(r, setOf("steps", "document", "draft", "letter"))
    return true
}

@Composable
private fun PeopleView(spec: Spec, r: String, ct: AppContainer): Boolean {
    val msg = Parse.section(r, "message")?.lines?.joinToString("\n")?.trim()
    val follow = Parse.section(r, "follow")?.let { Parse.checks(it.lines).ifEmpty { Parse.items(it.lines) } }.orEmpty()
    val secs = Parse.sections(r).filter { it.title.isNotBlank() && !it.title.contains("message", true) && !it.title.contains("follow", true) }
    if (msg.isNullOrBlank() && follow.isEmpty() && secs.isEmpty()) return false
    secs.forEach { s -> KCard(s.title) { Md(s.lines.joinToString("\n").trim()) } }
    if (!msg.isNullOrBlank()) DraftView(spec, msg, ct)
    if (follow.isNotEmpty()) KCard("Follow-ups") { Checks(spec.id + "fu", follow, ct) }
    return true
}

@Composable
private fun GuideView(r: String): Boolean {
    val short = Parse.section(r, "in short", "summary", "tl;dr")?.let { Parse.items(it.lines) }.orEmpty()
    val rest = Parse.sections(r).filter { it.title.isNotBlank() && !it.title.contains("in short", true) }
    if (short.isEmpty() && rest.isEmpty()) return false
    if (short.isNotEmpty()) KCard("In short", MaterialTheme.colorScheme.primary) { Bullets(short) }
    rest.forEach { s -> var open by remember(r, s.title) { mutableStateOf(rest.size <= 2) }
        Group(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) { Text(s.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(if (open) "−" else "+", fontSize = 18.sp) }
            if (open) Box(Modifier.padding(top = 6.dp)) { Md(s.lines.joinToString("\n").trim()) }
        } }
    return true
}

// ───────────────────────────── designed tools ─────────────────────────────

/** A designed tool's answer: each section of its blueprint drawn with its own widget, then its own buttons. */
@Composable
fun BlueprintResult(spec: AiSpec, bp: JSONObject, r: String, container: AppContainer) {
    val secs = bp.optJSONArray("sections") ?: return KindResult(spec, r, emptyMap(), container)
    val parsed = remember(r) { Parse.sections(r) }
    var matched = 0
    for (i in 0 until secs.length()) {
        val s = secs.optJSONObject(i) ?: continue
        val title = s.optString("title")
        val body = parsed.firstOrNull { it.title.equals(title, true) } ?: parsed.firstOrNull { it.title.contains(title, true) || (it.title.isNotBlank() && title.contains(it.title, true)) } ?: continue
        matched++
        val text = body.lines.joinToString("\n").trim()
        if (text.isBlank()) continue
        val drawn: Boolean = when (s.optString("widget")) {
            "checklist" -> { val items = Parse.checks(body.lines).ifEmpty { Parse.items(body.lines) }; if (items.isEmpty()) false else { KCard(title) { Checks(spec.id + title, items, container) }; true } }
            "steps" -> { val st = Parse.steps(body.lines).ifEmpty { Parse.items(body.lines) }; if (st.isEmpty()) false else { KCard(title) { Steps(spec, st, container) }; true } }
            "timeline" -> TimelineView(spec, text, container)
            "draft" -> DraftView(spec, text, container)
            "verdict" -> VerdictView(text)
            "numbers" -> NumbersView(text, title)
            "money" -> MoneyView(spec, text, container)
            "flashcards" -> StudyView(spec, text, container)
            "routine" -> WorkoutView(text)
            "arabic" -> DeenView(spec, "### $title\n$text", container)
            "ideas" -> IdeasView(spec, text, container)
            "versions" -> VersionsView(spec, text, container)
            "code" -> CodeView(text)
            "warning" -> { KCard(title, MaterialTheme.colorScheme.error) { Bullets(Parse.items(body.lines).ifEmpty { listOf(Parse.clean(text)) }) }; true }
            "bullets" -> { val b = Parse.items(body.lines); if (b.isEmpty()) false else { KCard(title) { Bullets(b) }; true } }
            else -> false
        }
        if (!drawn) KCard(title) { Md(text) }
    }
    // the answer didn't follow the design: fall back to the kind's own layout so nothing is lost
    if (matched == 0) KindResult(spec, r, emptyMap(), container)
    else {
        var full by remember(r) { mutableStateOf(false) }
        Row(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) { Capsule(if (full) "Hide full answer" else "Full answer", full) { full = !full } }
        if (full) Group(Modifier.padding(horizontal = Space.page, vertical = Space.s)) { Md(r) }
    }
    BlueprintActions(spec, bp, r, container)
}

/** A tool's own buttons from its blueprint ("Remind me Friday", "Log the deposit", "Send to landlord"…). */
@Composable
fun BlueprintActions(spec: Spec, bp: JSONObject?, text: String, container: AppContainer?) {
    val acts = bp?.optJSONArray("actions") ?: return
    if (acts.length() == 0 || container == null) return
    val c = LocalContext.current
    val scope = rememberWorkScope()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (i in 0 until acts.length()) { val a = acts.optJSONObject(i) ?: continue
            val what = a.optString("what").ifBlank { a.optString("label") }
            Capsule(a.optString("label"), false) {
                val plain = Parse.clean(text.ifBlank { what })
                when (a.optString("do")) {
                    "task" -> scope.launch { Do.task(container, what); Feedback.show("Added to tasks") }
                    "reminder" -> scope.launch { Do.task(container, what, Do.millis(LocalDate.now().plusDays(1))); Feedback.show("Reminder set for tomorrow 9am") }
                    "note" -> scope.launch { Do.note(container, spec.title, if (text.isBlank()) what else "$what\n\n$text"); Feedback.show("Saved to notes") }
                    "expense" -> { val amt = Parse.amount(what) ?: Regex("\\d[\\d,]*").find(what)?.value?.replace(",", "")?.toDoubleOrNull()
                        if (amt == null || amt <= 0) Feedback.show("No amount to log") else scope.launch { runCatching { container.financeRepository.add(amt, "EXPENSE", spec.title.take(30), what) }; Feedback.show("Logged ${rs(amt)}") } }
                    "whatsapp" -> Do.whatsapp(c, plain)
                    "copy" -> Do.copy(c, plain)
                    else -> Share.text(c, plain, spec.title)
                }
            }
        }
    }
}
