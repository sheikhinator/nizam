package com.nizam.app.ui.harmony

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DMsg
import com.nizam.app.feature.duet.DuetBrain
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.ui.design.Motion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The glance: ready tasks, the next thing due, and the weather, in one short line for the top strip. */
object Glance {
    fun line(ready: Int, next: String?, temp: Int?): String? {
        val parts = mutableListOf<String>()
        if (ready > 0) parts += "$ready ready for you"
        next?.let { parts += it }
        temp?.let { parts += "$it°" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun temp(c: android.content.Context): Int? =
        c.getSharedPreferences("ambience", 0).getInt("t", 999).takeIf { it != 999 }
}

/** Smart collections: links, money, plans and times, lists and kept receipts, gathered from the chat by themselves. */
object Collections {
    private val URL = Regex("https?://\\S+")
    private val MONEY = Regex("(?i)(rs\\.?|pkr|\\$|usd|aed|£|€)\\s?\\d[\\d,.]*|\\d[\\d,.]*\\s?(rs|rupees|pkr|dollars|usd)\\b")
    private val TIME = Regex("(?i)\\b(today|tomorrow|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\\d{1,2}(:\\d{2})?\\s?(am|pm))\\b")
    private val LIST = Regex("(?m)^\\s*([-*•]|\\d+\\.)\\s+")

    data class Item(val id: Long, val text: String)

    fun build(msgs: List<DMsg>, kept: List<Long>): List<Pair<String, List<Item>>> {
        fun pick(f: (DMsg) -> Boolean, show: (DMsg) -> String) = msgs.filter { it.text.isNotBlank() && f(it) }.takeLast(12).reversed().map { Item(it.id, show(it)) }
        fun first(t: String) = t.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().replace(Regex("[#*`>]"), "").trim().take(80)
        return listOf(
            "Links" to pick({ URL.containsMatchIn(it.text) }) { URL.find(it.text)!!.value.take(80) },
            "Money" to pick({ MONEY.containsMatchIn(it.text) }) { m -> MONEY.find(m.text)!!.value + " · " + first(m.text) },
            "Plans and times" to pick({ TIME.containsMatchIn(it.text) }) { first(it.text) },
            "Lists" to pick({ !it.fromUser && LIST.findAll(it.text).count() >= 3 }) { first(it.text) },
            "Receipts" to pick({ it.id in kept }) { first(it.text) }
        ).filter { it.second.isNotEmpty() }
    }
}

/**
 * The right-hand panel (no tabs: it slides over the chat from the right, like the menu does from the left):
 * the glance, the smart collections, and two small choices, Roman Urdu answers and the typeface.
 */
@Composable
fun BoxScope.RightPanel(channel: String, glance: String?) {
    val ctx = LocalContext.current
    val msgs by DuetStore.msgs.collectAsState()
    val inCh = remember(msgs, channel) { msgs.filter { it.channel == channel } }
    val groups = remember(inCh, Harmony.kept.toList()) { Collections.build(inCh, Harmony.kept.toList()) }
    val cs = MaterialTheme.colorScheme
    AnimatedVisibility(Harmony.rightPanel, enter = fadeIn(tween(Pace.ms(180))), exit = fadeOut(tween(Pace.ms(160))), modifier = Modifier.matchParentSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)).clickable(interactionSource = null, indication = null) { Harmony.rightPanel = false })
    }
    AnimatedVisibility(Harmony.rightPanel, enter = slideInHorizontally(tween(Pace.ms(280))) { it }, exit = slideOutHorizontally(tween(Pace.ms(220))) { it },
        modifier = Modifier.align(Alignment.CenterEnd)) {
        Surface(color = cs.background, shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
            modifier = Modifier.fillMaxHeight().width(320.dp).creamEdge(RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp))) {
            LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Row(Modifier.padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        LineArtPlanet(Modifier.size(44.dp))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("At a glance", style = letterpress(MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)), color = cs.onSurface)
                            Text(glance ?: "Nothing needs you right now", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
                if (groups.isEmpty()) item {
                    Text("Links, money, plans, lists and kept receipts from the chat gather here by themselves.", style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                }
                groups.forEach { (name, list) ->
                    item(key = "h-$name") {
                        Text(name, style = MaterialTheme.typography.labelLarge, color = cs.tertiary, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                    }
                    items(list, key = { "$name-${it.id}" }) { it2 ->
                        Text(it2.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                Harmony.jumpTo = it2.id; Harmony.rightPanel = false
                            }.padding(vertical = 8.dp, horizontal = 6.dp))
                    }
                }
                item {
                    Text("Small choices", style = MaterialTheme.typography.labelLarge, color = cs.tertiary, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
                    ToggleRow("Answer in Roman Urdu when I write in it", Harmony.romanMirror) { Harmony.set(ctx, "roman_mirror", it) }
                    ToggleRow("Lighter words where Atlas is less sure", Harmony.honest) { Harmony.set(ctx, "honest", it) }
                    ToggleRow("Pictures in the page's colours", Harmony.duotone) { Harmony.set(ctx, "duotone", it) }
                    ToggleRow("Older messages step back", Harmony.readFade) { Harmony.set(ctx, "read_fade", it) }
                    FontRow()
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Switch(on, set)
    }
}

/** Inter or Geist: the same type scale in either face. */
@Composable
fun FontRow() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val now = com.nizam.app.ui.design.Style.s.font
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Typeface", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
        listOf("Inter" to "System", "Geist" to "Geist").forEach { (label, key) ->
            val picked = if (key == "System") now != "Geist" else now == "Geist"
            Surface(shape = CircleShape, color = if (picked) cs.onSurface else cs.surfaceContainerHigh,
                contentColor = if (picked) cs.surface else cs.onSurface,
                modifier = Modifier.clip(CircleShape).clickable { com.nizam.app.ui.design.Style.update(ctx) { it.copy(font = key) } }) {
                Text(label, style = MaterialTheme.typography.labelLarge.copy(fontFamily = if (key == "Geist") GeistFamily else null),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}

/**
 * Pinch to zoom out of time: the whole chat as a stack of days. Tap a day to land there.
 * Also opens by holding the Atlas mark and dragging down (scrub the past).
 */
@Composable
fun BoxScope.TimeMap(channel: String) {
    if (!Harmony.timeMap) return
    val msgs by DuetStore.msgs.collectAsState()
    val days = remember(msgs, channel) {
        msgs.filter { it.channel == channel && it.text.isNotBlank() }.groupBy {
            java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        }.toList().sortedByDescending { it.first }
    }
    val cs = MaterialTheme.colorScheme
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM") }
    Box(Modifier.matchParentSize().background(cs.background.copy(alpha = 0.96f)).clickable(interactionSource = null, indication = null) { Harmony.timeMap = false }) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Every day with Atlas", style = letterpress(MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)),
                    color = cs.onSurface, modifier = Modifier.padding(top = 76.dp, bottom = 4.dp))
                Text("Tap a day to go there. Pinch out or tap outside to come back.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            days.forEachIndexed { i, (day, list) ->
                item(key = day.toString()) {
                    val depth = (i.coerceAtMost(6)) / 6f
                    Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerLowest, contentColor = cs.onSurface,
                        modifier = Modifier.fillMaxWidth().creamEdge(RoundedCornerShape(22.dp))
                            .graphicsLayer { scaleX = 1f - depth * 0.06f; alpha = 1f - depth * 0.25f }
                            .clip(RoundedCornerShape(22.dp))
                            .clickable { Harmony.jumpTo = list.first().id; Harmony.timeMap = false }) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(day.format(fmt), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                                Spacer(Modifier.weight(1f))
                                Text("${list.size}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                            }
                            list.firstOrNull { it.fromUser }?.let {
                                Text(it.text.replace("\n", " ").take(90), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(48.dp)) }
        }
    }
}

/**
 * Two fingers swiped down anywhere in Atlas: a small box slides down to ask Atlas without leaving
 * the screen you're on. The answer goes into the chat.
 */
fun Modifier.summonGesture(): Modifier = this.pointerInput(Unit) {
    val need = 120.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val down = e.changes.filter { it.pressed }
            if (down.size != 2) continue
            val start = down.map { it.id to it.position }.toMap()
            val spread0 = dist(down[0].position, down[1].position)
            var fired = false
            while (!fired) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val now = ev.changes.filter { it.pressed }
                if (now.size != 2) break
                val dys = now.mapNotNull { c -> start[c.id]?.let { c.position.y - it.y } }
                if (dys.size == 2 && dys.all { it > need } && kotlin.math.abs(dist(now[0].position, now[1].position) - spread0) < need * 0.6f) {
                    Harmony.summon = true
                    fired = true
                }
            }
        }
    }
}

@Composable
fun QuickAsk(container: AppContainer) {
    if (!Harmony.summon) return
    var text by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    Dialog(onDismissRequest = { Harmony.summon = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { Harmony.summon = false }, contentAlignment = Alignment.TopCenter) {
            Surface(shape = RoundedCornerShape(28.dp), color = cs.background, modifier = Modifier.statusBarsPadding().imePadding().padding(16.dp).fillMaxWidth()
                .creamEdge(RoundedCornerShape(28.dp)).clickable(interactionSource = null, indication = null) {}) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LineArtPlanet(Modifier.size(28.dp))
                        Text("Ask Atlas", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 10.dp))
                    }
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp), placeholder = { Text("Anything, from anywhere") },
                        shape = RoundedCornerShape(20.dp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (text.isNotBlank()) { DuetBrain.send(container, DuetStore.MAIN, text.trim()); Harmony.summon = false }
                        }))
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                        TextButton({ Harmony.summon = false }) { Text("Not now") }
                        TextButton({ if (text.isNotBlank()) { DuetBrain.send(container, DuetStore.MAIN, text.trim()); Harmony.summon = false } }) { Text("Ask") }
                    }
                }
            }
        }
    }
}

/** What to do with a tapped word: explain it, say it simpler, or change it. */
@Composable
fun WordSheet(container: AppContainer, channel: String) {
    val w = Harmony.word ?: return
    val cs = MaterialTheme.colorScheme
    val (word, context) = w
    fun ask(q: String) { DuetBrain.send(container, channel, q); Harmony.word = null }
    Dialog(onDismissRequest = { Harmony.word = null }) {
        Surface(shape = RoundedCornerShape(26.dp), color = cs.background, modifier = Modifier.creamEdge(RoundedCornerShape(26.dp))) {
            Column(Modifier.padding(20.dp)) {
                Text("“$word”", style = letterpress(MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)), color = cs.onSurface)
                val snippet = context.replace("\n", " ").let { t -> val i = t.indexOf(word); if (i < 0) t.take(80) else t.substring((i - 40).coerceAtLeast(0), (i + word.length + 40).coerceAtMost(t.length)) }
                Text("…$snippet…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
                listOf(
                    "Explain this" to "What do you mean by \"$word\" here?",
                    "Say it simpler" to "Say the part about \"$word\" more simply.",
                    "Change this word" to "In your last answer, use a better word than \"$word\" and show the sentence again."
                ).forEach { (label, q) ->
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { ask(q) }.padding(vertical = 12.dp, horizontal = 6.dp))
                }
            }
        }
    }
}

/** The quote waiting above the box after a swipe-to-answer. */
@Composable
fun ReplyQuote(modifier: Modifier = Modifier) {
    val q = Harmony.replyTo ?: return
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
        .background(cs.surfaceContainerLow).padding(start = 0.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(36.dp).background(cs.tertiary))
        Text(q.replace("\n", " "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp))
        TextButton({ Harmony.replyTo = null }) { Text("✕") }
    }
}

/**
 * Tiny planet logo with task moons: the tasks at work, and those ready for you, circle the Atlas mark
 * as small moons. A ready task's moon is terracotta.
 */
@Composable
fun MoonOrbit(working: Int, ready: Int, modifier: Modifier = Modifier) {
    val n = (working + ready).coerceAtMost(5)
    if (n == 0) return
    val cs = MaterialTheme.colorScheme
    val k = if (Motion.still) 0.1f else {
        val t = rememberInfiniteTransition(label = "moons")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "m").value
    }
    Canvas(modifier) {
        val c = center
        val rx = size.width / 2f
        val ry = size.height * 0.20f
        drawOval(cs.onSurface.copy(alpha = 0.10f), topLeft = Offset(c.x - rx, c.y - ry), size = androidx.compose.ui.geometry.Size(rx * 2, ry * 2), style = Stroke(1.dp.toPx()))
        for (i in 0 until n) {
            val a = (k + i.toFloat() / n) * 2f * PI.toFloat()
            val front = sin(a) > 0f
            val p = Offset(c.x + cos(a) * rx, c.y + sin(a) * ry)
            val r = (if (front) 3.6f else 2.6f).dp.toPx()
            val col = if (i < ready) cs.tertiary else cs.onSurface.copy(alpha = if (front) 0.6f else 0.3f)
            drawCircle(col, r, p)
        }
    }
}

/** The one-line logo: Atlas's planet drawn as a single unbroken pen line, for empty spots and the panel's header. */
@Composable
fun LineArtPlanet(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    val accent = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = 1.6.dp.toPx()
        val c = Offset(w / 2, h / 2)
        val r = minOf(w, h) * 0.30f
        val p = Path()
        // one line: the ring's back, round the planet, then the ring's front, ending in a little moon
        p.moveTo(c.x - r * 1.6f, c.y + r * 0.18f)
        p.cubicTo(c.x - r * 1.5f, c.y - r * 0.55f, c.x + r * 1.5f, c.y - r * 0.55f, c.x + r * 1.6f, c.y + r * 0.05f)
        p.cubicTo(c.x + r * 1.1f, c.y - r * 1.6f, c.x - r * 1.1f, c.y - r * 1.6f, c.x - r, c.y)
        p.cubicTo(c.x - r * 1.1f, c.y + r * 1.6f, c.x + r * 1.1f, c.y + r * 1.6f, c.x + r, c.y + r * 0.1f)
        p.cubicTo(c.x + r * 1.7f, c.y + r * 0.6f, c.x - r * 1.2f, c.y + r * 0.8f, c.x - r * 1.6f, c.y + r * 0.18f)
        drawPath(p, color.copy(alpha = 0.85f), style = Stroke(s, cap = StrokeCap.Round))
        drawCircle(accent, s * 1.6f, Offset(c.x + r * 1.45f, c.y - r * 0.9f))
    }
}

/**
 * Two-way voice wave for calls: your voice draws the lower wave in ink, Atlas's the upper wave in
 * terracotta, so you can see who is speaking and talk over it.
 */
@Composable
fun TwoWayWave(you: Float, atlas: Float, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val k = if (Motion.still) 0f else {
        val t = rememberInfiniteTransition(label = "wave")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "w").value
    }
    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        val w = size.width; val mid = size.height / 2
        fun wave(amp: Float, col: Color, up: Boolean, shift: Float) {
            val p = Path()
            val n = 48
            for (i in 0..n) {
                val x = w * i / n
                val env = sin(PI.toFloat() * i / n)
                val y = sin((i / 6f) + (k + shift) * 2f * PI.toFloat()) * amp * env * size.height * 0.42f
                val yy = if (up) mid - kotlin.math.abs(y) else mid + kotlin.math.abs(y)
                if (i == 0) p.moveTo(x, yy) else p.lineTo(x, yy)
            }
            drawPath(p, col, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        drawLine(cs.outlineVariant, Offset(0f, mid), Offset(w, mid), 1f)
        wave(atlas.coerceIn(0.04f, 1f), cs.tertiary, true, 0f)
        wave(you.coerceIn(0.04f, 1f), cs.onSurface.copy(alpha = 0.7f), false, 0.3f)
    }
}
