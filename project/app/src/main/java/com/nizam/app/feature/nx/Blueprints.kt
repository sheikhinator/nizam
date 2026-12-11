package com.nizam.app.feature.nx

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.AppContainer
import com.nizam.app.net.Ai
import com.nizam.app.ui.components.Feedback
import com.nizam.app.ui.design.AtlasScreen
import com.nizam.app.ui.design.Capsule
import com.nizam.app.ui.design.Group
import com.nizam.app.ui.design.Hub
import com.nizam.app.ui.design.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every tool's own screen design. A blueprint says what this one tool shows: its header, its own quick-start presets,
 * the sections of its answer in its own order (each drawn with the widget that fits), its own action buttons and tips.
 * Blueprints are written once by the AI on the phone (one at a time on first open, or all at once in Tool Designer) and kept.
 */
object Blueprints {
    val WIDGETS = mapOf(
        "checklist" to "items to tick off (lines '- [ ] item')",
        "steps" to "numbered steps the user can turn into tasks ('1. ...', may start 'Day N:')",
        "timeline" to "time blocks ('07:30–08:15  what')",
        "draft" to "text the user will send or use, editable, with tone buttons",
        "verdict" to "a clear call: first line 'Verdict: ...', then 'Confidence: low|medium|high', then a table '| Option | Score /10 | Why |'",
        "numbers" to "key figures as bullets 'Label: value'",
        "money" to "amounts as bullets 'Label: Rs amount' that can be logged",
        "flashcards" to "pairs 'Q: ...' then 'A: ...'",
        "routine" to "timed moves '- Move — 30s' or '- Move — 10 reps'",
        "arabic" to "Arabic line, then 'Translit: ...', then 'Meaning: ...'",
        "ideas" to "ideas '- **Name** — why'",
        "versions" to "three alternatives separated by a line '---'",
        "code" to "fenced code blocks",
        "warning" to "warning signs or risks as bullets (shown in red)",
        "bullets" to "short bullet points",
        "text" to "a short paragraph",
    )
    private val ACTIONS = setOf("task", "note", "expense", "share", "whatsapp", "copy", "reminder")

    private fun p(c: Context) = c.getSharedPreferences("nx_blueprints", 0)
    fun get(c: Context, id: String): JSONObject? = p(c).getString(id, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun has(c: Context, id: String) = p(c).contains(id)
    fun count(c: Context) = p(c).all.size
    fun clear(c: Context, id: String) = p(c).edit().remove(id).apply()

    /** The tools that get a blueprint: every AI tool, log, calculator and chat (hand-built screens design themselves). */
    fun targets(): List<Spec> = Nx.all.filter { (it is AiSpec || it is LogSpec || it is CalcSpec || it is ChatSpec) && Nx.find(it.id)?.id == it.id }.distinctBy { it.id }

    private fun describe(spec: Spec): String {
        fun fields(fs: List<F>) = fs.joinToString("\n") { f -> "- ${f.key}: ${f.label} (${f.kind.name.lowercase()}${if (f.options.isNotEmpty()) "; options: " + f.options.joinToString(" | ") else ""})" }
        return when (spec) {
            is AiSpec -> "An AI tool. Form fields:\n${fields(spec.fields.filter { it.key != "use" })}\nKind: ${Kinds.of(spec).label} (${Kinds.of(spec).what})."
            is LogSpec -> "A log the user adds entries to. Fields:\n${fields(spec.fields)}"
            is CalcSpec -> "A calculator. Inputs:\n${fields(spec.inputs)}\nOutputs: ${spec.outputs.joinToString { it.first }}"
            is ChatSpec -> "A conversation with a character or coach." + (if (spec.setup.isNotEmpty()) " Setup fields:\n${fields(spec.setup)}" else "")
            else -> ""
        }
    }

    suspend fun design(container: AppContainer, spec: Spec): JSONObject? {
        val isAi = spec is AiSpec
        val ask = buildString {
            appendLine("Design the screen for ONE tool in Atlas, a personal Android app for a user in Pakistan (Rs, Urdu/English, Islamic context).")
            appendLine("Tool: ${spec.title} — ${spec.blurb}")
            appendLine(describe(spec))
            appendLine()
            appendLine("Return JSON only, shaped exactly like this:")
            appendLine("""{"emoji":"one emoji","tagline":"one short line on what this tool does for you","presets":[{"label":"2-4 words","values":{"fieldKey":"value"}}],""" +
                (if (isAi) """"sections":[{"title":"2-4 words","widget":"one widget name","ask":"what this section must contain"}],""" else "") +
                """"actions":[{"label":"2-4 words","do":"task|note|expense|share|whatsapp|copy|reminder","what":"the task/note text, or the amount for expense"}],"tips":["short tip"],"uses":"which of the user's Atlas data helps, or empty"}""")
            appendLine("Rules: 3 presets that fill real field keys with realistic, specific example values" + (if (spec is ChatSpec) " (for a chat, presets are conversation starters: values {\"say\":\"first message\"})" else "") + ".")
            if (isAi) appendLine("3-5 sections in the best order for THIS tool, each using the widget that fits its content. Widgets: " + WIDGETS.entries.joinToString("; ") { "${it.key} = ${it.value}" } + ".")
            appendLine("2-3 actions specific to this tool (e.g. 'Remind me Friday' → reminder; 'Log the deposit' → expense). 2-3 tips. Plain words, no jargon.")
        }
        val raw = Ai.generate(container.settingsRepository, ask, system = "You are a product designer. Output only valid JSON.", maxOutputTokens = 900)
        val o = EngineX.json(raw) ?: return null
        // keep only what the screen can draw
        if (isAi) {
            val secs = o.optJSONArray("sections") ?: return null
            val ok = JSONArray(); for (i in 0 until secs.length()) secs.optJSONObject(i)?.let { s -> if (s.optString("widget") in WIDGETS && s.optString("title").isNotBlank()) ok.put(s) }
            if (ok.length() < 2) return null
            o.put("sections", ok)
        }
        val acts = o.optJSONArray("actions") ?: JSONArray()
        val okA = JSONArray(); for (i in 0 until acts.length()) acts.optJSONObject(i)?.let { a -> if (a.optString("do") in ACTIONS && a.optString("label").isNotBlank()) okA.put(a) }
        o.put("actions", okA)
        o.put("v", 1)
        p(container.appContext).edit().putString(spec.id, o.toString()).apply()
        return o
    }

    /** How the AI must lay out its answer so each section lands in its widget. */
    fun format(bp: JSONObject): String {
        val secs = bp.optJSONArray("sections") ?: return ""
        return "Answer in exactly these sections, in this order, each starting with a '### ' heading using the exact title:\n" +
            (0 until secs.length()).mapNotNull { secs.optJSONObject(it) }.joinToString("\n") { s -> "### ${s.optString("title")} — ${s.optString("ask")}. Format: ${WIDGETS[s.optString("widget")]}." } +
            "\nKeep each section short and concrete."
    }

    // ── batch: design every tool, one after another, resumable ──
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    var running by mutableStateOf(false)
        private set
    var done by mutableIntStateOf(0)
        private set
    var failed by mutableIntStateOf(0)
        private set
    var current by mutableStateOf("")
        private set
    private var job: Job? = null

    fun startAll(container: AppContainer) {
        if (running) return
        running = true; failed = 0
        job = scope.launch {
            val c = container.appContext
            val todo = targets().filter { !has(c, it.id) }
            done = targets().size - todo.size
            for (s in todo) {
                if (!running) break
                current = s.title
                val ok = runCatching { lock.withLock { design(container, s) } }.getOrNull() != null
                if (ok) done++ else failed++
            }
            current = ""; running = false
        }
    }
    fun stop() { running = false; job?.cancel(); current = "" }

    /** Design one tool in the background the first time it's opened. */
    fun ensure(container: AppContainer, spec: Spec, then: () -> Unit) {
        if (has(container.appContext, spec.id)) return
        scope.launch { runCatching { lock.withLock { if (!has(container.appContext, spec.id)) design(container, spec) } }; then() }
    }
}

/** The top of a designed tool: its emoji and purpose, its own presets, its tips. */
@Composable
fun BlueprintHeader(spec: Spec, bp: JSONObject?, onPreset: (Map<String, String>) -> Unit) {
    if (bp == null) return
    val m = MaterialTheme.colorScheme
    val tint = spec.hub.tint()
    Column(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.10f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(bp.optString("emoji", "✦"), fontSize = 30.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(bp.optString("tagline"), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                bp.optString("uses").takeIf { it.isNotBlank() }?.let { Text("Uses: $it", fontSize = 12.sp, color = m.onSurfaceVariant) }
            }
        }
        val presets = bp.optJSONArray("presets")
        if (presets != null && presets.length() > 0) {
            Text("Quick start", fontSize = 12.5.sp, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 0 until presets.length()) presets.optJSONObject(i)?.let { pr ->
                    Capsule(pr.optString("label"), false) { val v = pr.optJSONObject("values") ?: JSONObject(); onPreset(v.keys().asSequence().associateWith { v.optString(it) }) }
                }
            }
        }
    }
}

@Composable
fun BlueprintTips(bp: JSONObject?) {
    val tips = bp?.optJSONArray("tips") ?: return
    if (tips.length() == 0) return
    Group(Modifier.padding(horizontal = Space.page, vertical = 6.dp)) {
        Text("Tips", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
        for (i in 0 until tips.length()) Text("•  " + tips.optString(i), fontSize = 14.sp, modifier = Modifier.padding(vertical = 2.dp))
    }
}

/** Loads a tool's blueprint, designing it in the background the first time. */
@Composable
fun rememberBlueprint(spec: Spec, container: AppContainer?): JSONObject? {
    val c = LocalContext.current
    var tick by remember(spec.id) { mutableIntStateOf(0) }
    val bp = remember(spec.id, tick) { Blueprints.get(c, spec.id) }
    LaunchedEffect(spec.id) { if (bp == null && container != null) Blueprints.ensure(container, spec) { tick++ } }
    return bp
}

/** Tool Designer: gives every tool its own screen design in one go. */
@Composable
fun ToolDesignerScreen(container: AppContainer) {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    val total = remember { Blueprints.targets().size }
    val have = if (Blueprints.running) Blueprints.done else Blueprints.count(c).coerceAtMost(total)
    AtlasScreen(title = "Tool Designer", subtitle = "Gives every tool in Atlas its own screen: its presets, sections, buttons and tips.", hub = Hub.Tools) {
        item("p") { Group(Modifier.padding(horizontal = Space.page, vertical = Space.s)) {
            Text("$have of $total tools designed", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { have / total.toFloat().coerceAtLeast(1f) }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            if (Blueprints.running) Text("Designing: ${Blueprints.current}", fontSize = 13.sp, color = m.onSurfaceVariant)
            if (Blueprints.failed > 0) Text("${Blueprints.failed} need another try (run again to retry them)", fontSize = 13.sp, color = m.error)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!Blueprints.running) Capsule(if (have == 0) "Design all tools" else if (have < total) "Continue" else "All done", false) { if (have < total) Blueprints.startAll(container) else Feedback.show("Every tool is designed") }
                else Capsule("Pause", true) { Blueprints.stop() }
            }
            Text("Uses your AI provider: about one short request per tool, once. Tools you open before this finishes design themselves on the spot. You can keep using Atlas while it runs.",
                fontSize = 12.sp, color = m.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        } }
        item("redo") { Group(Modifier.padding(horizontal = Space.page, vertical = Space.s)) {
            var q by remember { mutableStateOf("") }
            Text("Redesign one tool", fontWeight = FontWeight.SemiBold)
            androidx.compose.material3.OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = { Text("Tool name") }, singleLine = true)
            val hits = remember(q) { if (q.length < 2) emptyList() else Blueprints.targets().filter { it.title.contains(q, true) }.take(6) }
            val scope = com.nizam.app.ui.design.rememberWorkScope()
            hits.forEach { s -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.title, Modifier.weight(1f)); Text(if (Blueprints.has(c, s.id)) "designed" else "not yet", fontSize = 12.sp, color = m.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Capsule("Redesign", false) { scope.launch { Blueprints.clear(c, s.id); runCatching { Blueprints.design(container, s) }.onSuccess { Feedback.show(if (it != null) "Redesigned ${s.title}" else "Try again") } } }
            } }
        } }
    }
}
