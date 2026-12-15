package com.nizam.app.feature.genui

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nizam.app.feature.duet.DMsg
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.ui.design.Bars3D
import com.nizam.app.ui.design.DayStop
import com.nizam.app.ui.design.Iso
import com.nizam.app.ui.design.Donut3D
import com.nizam.app.ui.design.Flow3D
import com.nizam.app.ui.design.Timeline3D
import com.nizam.app.ui.design.nowIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

/**
 * The newer answer blocks: answers that become small tools (sliders that work it out live), plans you can tick and move,
 * and the soft 3D pictures (spending bars, a share ring, how-it-works blocks, the day as a path).
 */
object GenUiPlus {
    /** Block types this file draws. */
    val TYPES = setOf("calc", "plan", "bars3d", "donut3d", "flow3d", "timeline3d", "pencil")

    const val PROMPT = """Live and 3D blocks (prefer these when they fit; the screen should feel like a small tool, not a report):
{"t":"calc","inputs":[{"key":"save","label":"Save a month","min":0,"max":100000,"step":1000,"value":40000,"unit":"Rs"},{"key":"months","label":"Months","min":1,"max":12,"step":1,"value":4}],
 "result":{"label":"You'd have","expr":"save*months","unit":"Rs","goal":180000,"goal_label":"Laptop"}} = a working calculator for money, time or amounts: the user moves the sliders and the result updates.
 expr may use the input keys, numbers, + - * / and brackets only. Add goal to compare against a target.
{"t":"plan","items":[{"time":"9:00","text":"Deep work","length":"90 min"}],"say":"Add these to my Today: {}"} = a plan the user can tick, reorder, drop and re-time.
{"t":"bars3d","unit":"Rs","items":[{"label":"Food","value":12400}]} = spending or amounts as 3D bars (2 to 7 items, biggest is lit).
{"t":"donut3d","centre":"Rs 41k","items":[{"label":"Food","value":12400}]} = shares of a whole as a 3D ring with a legend.
{"t":"flow3d","steps":["You pay","Card network","Bank","Shop"],"notes":["one short line per step"]} = how something works, 2 to 5 steps.
{"t":"timeline3d","items":[{"time":"9:00","text":"Deep work","length":"90 min","big":true}]} = a day or schedule as a 3D path; big marks the main events.
{"t":"pencil","title":"Spend by week","kind":"line|bars","labels":["W1","W2"],"values":[120,95]} = a small hand-drawn chart in pencil for a few numbers; use it for casual trends and comparisons."""

    private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)
    fun money(v: Double, unit: String): String {
        val n = if (kotlin.math.abs(v) >= 100 || v % 1.0 == 0.0) nf.format(Math.round(v)) else "%.1f".format(v)
        return when {
            unit.isBlank() -> n
            unit == "$" || unit == "€" || unit == "£" -> "$unit$n"
            unit == "Rs" || unit == "PKR" || unit == "Rs." -> "$unit $n"
            else -> "$n $unit"
        }
    }

    @Composable
    fun Block(b: JSONObject, index: Int, m: DMsg, onSay: (String) -> Unit) {
        when (b.optString("t")) {
            "calc" -> Calc(b, m.id, index)
            "pencil" -> com.nizam.app.ui.harmony.PencilChart(b)
            "plan" -> Plan(b, m, index, onSay)
            "bars3d" -> {
                val items = pairs(b.optJSONArray("items"))
                Bars3D(items, Modifier.fillMaxWidth(), b.optString("unit"))
                val total = items.sumOf { it.second }
                if (items.size > 1) Text("Total ${money(total, b.optString("unit"))}", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            "donut3d" -> Donut(b)
            "flow3d" -> Flow(b, m.id, index)
            "timeline3d" -> {
                val stops = list(b.optJSONArray("items")).map { DayStop(it.optString("time"), it.optString("text"), it.optString("length"), it.optBoolean("big")) }
                Timeline3D(stops, remember(stops) { nowIndex(stops.map { it.time }) }, Modifier.fillMaxWidth())
            }
        }
    }

    // ---------- the live calculator ----------

    @Composable
    fun Calc(b: JSONObject, key: Long, index: Int, compact: Boolean = false) {
        val cs = MaterialTheme.colorScheme
        val inputs = list(b.optJSONArray("inputs")).take(4)
        val res = b.optJSONObject("result") ?: JSONObject()
        val values = remember(key, index) { mutableStateMapOf<String, Double>().apply { inputs.forEach { put(it.optString("key"), it.optDouble("value", it.optDouble("min", 0.0))) } } }
        val unit = res.optString("unit")
        val result = Expr.eval(res.optString("expr"), values) ?: Double.NaN
        val goal = res.optDouble("goal", Double.NaN)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(res.optString("label", "Result"), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Text(if (result.isNaN()) "–" else money(result, unit), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                }
                if (!goal.isNaN() && !result.isNaN()) {
                    val diff = result - goal
                    Surface(shape = RoundedCornerShape(50), color = if (diff >= 0) cs.secondaryContainer else cs.tertiaryContainer) {
                        Text(if (diff >= 0) "${money(diff, unit)} spare" else "${money(-diff, unit)} short", style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold, color = if (diff >= 0) cs.onSecondaryContainer else cs.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
            if (!goal.isNaN() && !result.isNaN() && goal > 0) {
                val f by animateFloatAsState((result / goal).toFloat().coerceIn(0f, 1f), tween(300), label = "goal")
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(cs.surfaceContainerHighest)) {
                    Box(Modifier.fillMaxWidth(f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(cs.tertiary))
                }
                Text("${res.optString("goal_label", "Goal")}: ${money(goal, unit)}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
            inputs.forEach { o ->
                val k = o.optString("key")
                val min = o.optDouble("min", 0.0).toFloat(); val max = o.optDouble("max", 10.0).toFloat().coerceAtLeast(min + 1f)
                val step = o.optDouble("step", 0.0).toFloat()
                val v = (values[k] ?: min.toDouble()).toFloat().coerceIn(min, max)
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(o.optString("label", k), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(money(v.toDouble(), o.optString("unit")), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    val steps = if (step > 0f) (((max - min) / step).toInt() - 1).coerceIn(0, 200) else 0
                    Slider(v, { nv -> values[k] = (if (step > 0f) (Math.round((nv - min) / step) * step + min) else nv).toDouble() },
                        valueRange = min..max, steps = if (steps <= 60) steps else 0,
                        colors = SliderDefaults.colors(thumbColor = cs.tertiary, activeTrackColor = cs.tertiary))
                }
            }
        }
    }

    /** Saves a calculator so it can be opened again from the home. */
    fun keep(c: Context, title: String, b: JSONObject) = KeptTools.add(c, title.ifBlank { "Calculator" }, b)

    // ---------- the plan you can change ----------

    private data class Row3(val time: String, val text: String, val length: String, val done: Boolean)

    @Composable
    private fun Plan(b: JSONObject, m: DMsg, index: Int, onSay: (String) -> Unit) {
        val cs = MaterialTheme.colorScheme
        val rows = remember(m.id, index) { mutableStateListOf<Row3>().apply { addAll(list(b.optJSONArray("items")).map { Row3(it.optString("time"), it.optString("text"), it.optString("length"), it.optBoolean("done")) }) } }
        var editing by remember(m.id, index) { mutableIntStateOf(-1) }
        fun save() = DuetStore.update(m.id) { msg ->
            val root = runCatching { JSONObject(msg.payload) }.getOrNull() ?: return@update msg
            val arr = JSONArray(); rows.forEach { arr.put(JSONObject().put("time", it.time).put("text", it.text).put("length", it.length).put("done", it.done)) }
            root.optJSONArray("blocks")?.optJSONObject(index)?.put("items", arr)
            msg.copy(payload = root.toString())
        }
        Column(Modifier.animateContentSize()) {
            rows.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Checkbox(r.done, { rows[i] = r.copy(done = it); save() }, colors = CheckboxDefaults.colors(checkedColor = cs.tertiary))
                    if (editing == i) {
                        var t by remember(i) { mutableStateOf(r.time) }
                        Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceContainerHigh, modifier = Modifier.width(64.dp)) {
                            BasicTextField(t, { t = it.take(8) }, singleLine = true, textStyle = MaterialTheme.typography.labelLarge.copy(color = cs.onSurface),
                                cursorBrush = SolidColor(cs.tertiary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { rows[i] = r.copy(time = t); editing = -1; save() }), modifier = Modifier.padding(8.dp))
                        }
                    } else Text(r.time.ifBlank { "Set" }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = cs.tertiary, modifier = Modifier.width(64.dp).clickable { editing = i })
                    Column(Modifier.weight(1f)) {
                        Text(r.text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (r.done) cs.onSurfaceVariant else cs.onSurface, textDecoration = if (r.done) TextDecoration.LineThrough else null)
                        if (r.length.isNotBlank()) Text(r.length, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { if (i > 0) { val x = rows.removeAt(i); rows.add(i - 1, x); save() } }, enabled = i > 0, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.KeyboardArrowUp, "Move up", Modifier.size(18.dp)) }
                    IconButton(onClick = { if (i < rows.lastIndex) { val x = rows.removeAt(i); rows.add(i + 1, x); save() } }, enabled = i < rows.lastIndex, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.KeyboardArrowDown, "Move down", Modifier.size(18.dp)) }
                    IconButton(onClick = { rows.removeAt(i); save() }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Close, "Drop", Modifier.size(16.dp)) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Button(onClick = {
                val txt = rows.filterNot { it.done }.joinToString("; ") { listOf(it.time, it.text).filter { s -> s.isNotBlank() }.joinToString(" ") }
                onSay(if (b.optString("say").contains("{}")) b.optString("say").replace("{}", txt) else "Add these to my Today: $txt")
            }, enabled = rows.any { !it.done }, colors = ButtonDefaults.buttonColors(containerColor = cs.tertiary, contentColor = cs.onTertiary)) { Text("Add all to Today") }
        }
    }

    // ---------- 3D ring with its legend ----------

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Donut(b: JSONObject) {
        val items = pairs(b.optJSONArray("items")).take(6)
        if (items.isEmpty()) return
        val total = items.sumOf { it.second }.coerceAtLeast(0.0001)
        val k = Iso.set()
        val colours = Iso.slices(k).map { it.top }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Donut3D(items, b.optString("centre"), Modifier)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { i, (label, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(colours[i % colours.size]).border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("$label  ${(v / total * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    // ---------- how it works ----------

    @Composable
    private fun Flow(b: JSONObject, key: Long, index: Int) {
        val steps = strings(b.optJSONArray("steps")).take(5)
        val notes = strings(b.optJSONArray("notes"))
        var sel by remember(key, index) { mutableIntStateOf(0) }
        Flow3D(steps, sel, Modifier.fillMaxWidth()) { sel = it }
        val cs = MaterialTheme.colorScheme
        if (steps.isNotEmpty()) Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text("Step ${sel + 1}: ${steps.getOrElse(sel) { "" }}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                notes.getOrNull(sel)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)) }
                Text("Tap a block to see each step", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    private fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.take(20)
    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.take(20)
    private fun pairs(a: JSONArray?) = list(a).map { it.optString("label") to it.optDouble("value", 0.0) }.filter { it.first.isNotBlank() && it.second >= 0 }
}

/**
 * A small, safe maths reader for calculators: numbers, named values, + - * / and brackets. Nothing else runs.
 */
object Expr {
    fun eval(src: String, vars: Map<String, Double>): Double? = runCatching {
        val p = P(src.replace(" ", ""), vars); val v = p.sum(); if (p.i != p.s.length) null else v
    }.getOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }

    private class P(val s: String, val vars: Map<String, Double>) {
        var i = 0
        fun sum(): Double { var v = prod(); while (i < s.length && (s[i] == '+' || s[i] == '-')) { val op = s[i++]; val r = prod(); v = if (op == '+') v + r else v - r }; return v }
        fun prod(): Double { var v = unary(); while (i < s.length && (s[i] == '*' || s[i] == '/')) { val op = s[i++]; val r = unary(); v = if (op == '*') v * r else v / r }; return v }
        fun unary(): Double = if (i < s.length && s[i] == '-') { i++; -unary() } else atom()
        fun atom(): Double {
            if (i < s.length && s[i] == '(') { i++; val v = sum(); require(i < s.length && s[i] == ')'); i++; return v }
            val start = i
            if (i < s.length && (s[i].isDigit() || s[i] == '.')) { while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++; return s.substring(start, i).toDouble() }
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
            require(i > start)
            return vars[s.substring(start, i)] ?: error("unknown")
        }
    }
}

/** Calculators the user kept, shown on the home so they can be used again without asking. */
object KeptTools {
    data class Tool(val id: Long, val title: String, val block: JSONObject)
    private fun p(c: Context) = c.getSharedPreferences("kept_tools", Context.MODE_PRIVATE)
    fun all(c: Context): List<Tool> = runCatching {
        val a = JSONArray(p(c).getString("list", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Tool(it.optLong("id"), it.optString("title"), it.optJSONObject("block") ?: JSONObject()) }
    }.getOrDefault(emptyList())
    fun add(c: Context, title: String, block: JSONObject): Tool {
        val t = Tool(System.currentTimeMillis(), title.take(40), block)
        val list = (all(c).filterNot { it.title == t.title } + t).takeLast(8)
        save(c, list); return t
    }
    fun remove(c: Context, id: Long) = save(c, all(c).filterNot { it.id == id })
    private fun save(c: Context, list: List<Tool>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("block", it.block)) }
        p(c).edit().putString("list", a.toString()).apply()
    }
}

/**
 * "Ask about this": a one-line question under a card, answered right there in a sentence or two, without leaving it.
 */
@Composable
fun AskLine(about: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember(about) { mutableStateOf("") }
    var answer by remember(about) { mutableStateOf<String?>(null) }
    var asking by remember(about) { mutableStateOf(false) }
    Column(modifier.animateContentSize()) {
        answer?.let { a ->
            Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text(a, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(50)).padding(start = 14.dp, end = 4.dp)) {
            Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                if (q.isEmpty()) Text(if (asking) "Thinking…" else "Ask about this…", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                BasicTextField(q, { q = it.take(200) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.tertiary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (q.isNotBlank() && !asking) { val question = q; q = ""; asking = true
                        scope.launch { answer = ask(c, about, question); asking = false } } }), modifier = Modifier.fillMaxWidth())
            }
            OutlinedButton(onClick = { if (q.isNotBlank() && !asking) { val question = q; q = ""; asking = true
                scope.launch { answer = ask(c, about, question); asking = false } } }, enabled = q.isNotBlank() && !asking,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text("Ask") }
        }
    }
}

private suspend fun ask(c: Context, about: String, question: String): String = withContext(Dispatchers.IO) {
    runCatching {
        val settings = (c.applicationContext as com.nizam.app.NizamApplication).container.settingsRepository
        com.nizam.app.net.Ai.generate(settings,
            "This card is on the user's screen:\n${about.take(3000)}\n\nTheir question about it: $question",
            system = "Answer the question about this card in one or two short, plain sentences. No lists, no markdown, no links.",
            maxOutputTokens = 220).trim().ifBlank { "I couldn't answer that just now." }
    }.getOrElse { "I couldn't answer that just now." }
}
