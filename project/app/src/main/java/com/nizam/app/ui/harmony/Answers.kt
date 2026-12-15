package com.nizam.app.ui.harmony

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.ui.design.Motion
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

/** The word under a tap, without its punctuation. */
fun wordAt(t: String, pos: Int): String? {
    if (pos !in t.indices) return null
    if (!t[pos].isLetterOrDigit()) return null
    var a = pos; var b = pos
    while (a > 0 && (t[a - 1].isLetterOrDigit() || t[a - 1] == '\'')) a--
    while (b < t.length - 1 && (t[b + 1].isLetterOrDigit() || t[b + 1] == '\'')) b++
    return t.substring(a, b + 1).trim('\'').takeIf { it.length > 1 }
}

/**
 * Ink bloom: words that have just arrived land at once, in a lighter ink, and settle to full ink a
 * moment later. Nothing is held back, so the answer is never slower for it.
 */
@Composable
fun InkBloom(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val settled = remember { mutableStateOf(0) }
    LaunchedEffect(text.length) {
        kotlinx.coroutines.delay(if (Motion.still) 0L else 260L)
        settled.value = text.length
    }
    val cut = settled.value.coerceIn(0, text.length)
    val shown = buildAnnotatedString {
        append(text.substring(0, cut))
        withStyle(SpanStyle(color = cs.onSurface.copy(alpha = 0.38f))) { append(text.substring(cut)) }
    }
    Text(shown, modifier, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp), color = cs.onSurface)
}

/** Every answer picks its shape: a short answer with a number is a poster; a done note is a receipt. */
object Shapes {
    private val DONE = Regex("^(done|logged|saved|added|booked|sent|set|paid|noted|reminder set|got it)\\b", RegexOption.IGNORE_CASE)
    private val MD = Regex("[#*`|>\\[\\]]")

    fun poster(t: String): Boolean {
        val s = t.trim()
        return s.length in 2..32 && s.any { it.isDigit() } && !s.contains('\n') && !MD.containsMatchIn(s)
    }

    fun receipt(t: String): Boolean {
        val s = t.trim()
        return s.length in 4..160 && DONE.containsMatchIn(s) && !s.contains("\n\n") && !MD.containsMatchIn(s)
    }
}

/** A poster answer: the number big, pressed into the paper. */
@Composable
fun PosterAnswer(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.padding(vertical = 6.dp, horizontal = 4.dp)) {
        Text(text.trim().trimEnd('.'), style = letterpress(MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp)),
            color = cs.onSurface)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.width(28.dp).height(3.dp)) { drawLine(cs.tertiary, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height, StrokeCap.Round) }
        }
    }
}

/** A receipt's bottom edge: a row of small zigzag teeth, like paper torn from a till. */
class ZigzagShape(private val tooth: Float = 14f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val t = tooth * density.density
        val p = Path()
        val r = 14f * density.density
        p.moveTo(0f, r)
        p.quadraticTo(0f, 0f, r, 0f)
        p.lineTo(size.width - r, 0f)
        p.quadraticTo(size.width, 0f, size.width, r)
        val base = size.height - t / 2
        p.lineTo(size.width, base)
        var x = size.width
        var up = true
        while (x > 0f) {
            x = (x - t / 2).coerceAtLeast(0f)
            p.lineTo(x, if (up) size.height else base)
            up = !up
        }
        p.close()
        return Outline.Generic(p)
    }
}

/**
 * Tear-off receipt: a done note prints as a small receipt. Pull it down to tear it off and keep it;
 * kept receipts gather in the right panel's Receipts.
 */
@Composable
fun ReceiptCard(id: Long, text: String, at: Long, onLong: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    val y = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val kept = id in Harmony.kept
    val shape = remember { ZigzagShape() }
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Surface(shape = shape, color = if (dark) cs.surfaceContainerHigh else Color(0xFFFFFDF8), contentColor = cs.onSurface,
            modifier = Modifier.widthIn(max = 280.dp).creamEdge(shape)
                .graphicsLayer { translationY = y.value; rotationZ = y.value / 60f }
                .pointerInput(id) {
                    detectTapGestures(onLongPress = { onLong() })
                }
                .pointerInput(id, "tear") {
                    detectVerticalDragGestures(onDragEnd = {
                        if (y.value > 90f) Harmony.keep(ctx, id)
                        scope.launch { y.animateTo(0f, tween(Pace.ms(260))) }
                    }) { ch, d -> if (d > 0 || y.value > 0) { ch.consume(); scope.launch { y.snapTo((y.value + d).coerceIn(0f, 160f)) } } }
                }) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("RECEIPT", style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.sp), color = cs.onSurfaceVariant)
                    Box(Modifier.weight(1f))
                    Text(java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)),
                        style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                DashLine(Modifier.padding(vertical = 8.dp))
                Text(text.trim(), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 15.sp, lineHeight = 21.sp))
                if (kept) Text("Kept", style = MaterialTheme.typography.labelSmall, color = cs.tertiary, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun DashLine(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(1.dp)) {
        var x = 0f
        val d = 6.dp.toPx()
        while (x < size.width) { drawLine(c, Offset(x, 0f), Offset(minOf(x + d, size.width), 0f), 1.dp.toPx()); x += d * 2 }
    }
}

/** A margin note in Atlas's handwriting, beside its newest answer: what it is unsure of, or a nudge. */
object Margin {
    fun note(text: String): String? {
        val hedges = Honest.count(text)
        return when {
            hedges >= 2 -> "a few guesses here, check me"
            hedges == 1 -> "one part is a guess"
            text.contains("http") -> "links open in the app"
            text.length > 900 -> "long one, tap a word to ask"
            else -> null
        }
    }
}

@Composable
fun HandNote(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.padding(start = 18.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(18.dp, 12.dp)) {
            val p = Path().apply { moveTo(size.width, size.height * 0.2f); quadraticTo(size.width * 0.2f, size.height * 0.1f, 0f, size.height) }
            drawPath(p, cs.tertiary.copy(alpha = 0.7f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        }
        Text(text, style = MaterialTheme.typography.titleMedium.copy(fontFamily = HandFamily, fontSize = 19.sp), color = cs.tertiary.copy(alpha = 0.9f),
            modifier = Modifier.padding(start = 4.dp).graphicsLayer { rotationZ = -1.5f })
    }
}

/** Threads of thought: the steps Atlas took for an answer, as a faint line of beads under it. Tap to see them. */
@Composable
fun ThoughtLine(steps: List<String>, modifier: Modifier = Modifier) {
    if (steps.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Column(modifier.padding(start = 18.dp, top = 2.dp).clickable { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            steps.take(6).forEach { Box(Modifier.size(5.dp).clip(CircleShape).background(cs.tertiary.copy(alpha = 0.55f))) }
            Text(if (open) "how I got here" else "${steps.size} step${if (steps.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
        }
        if (open) steps.forEachIndexed { i, s ->
            Text("${i + 1}. $s", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Ghost reply: when the words in the box match something asked before, the start of that old answer shows faintly. */
object Ghost {
    fun find(draft: String, msgs: List<com.nizam.app.feature.duet.DMsg>): String? {
        val d = words(draft)
        if (d.size < 3) return null
        var best: Pair<Double, String>? = null
        msgs.forEachIndexed { i, m ->
            if (!m.fromUser) return@forEachIndexed
            val w = words(m.text)
            if (w.isEmpty()) return@forEachIndexed
            val score = (d intersect w).size.toDouble() / (d union w).size
            if (score >= 0.6 && (best == null || score > best!!.first)) {
                val reply = msgs.drop(i + 1).firstOrNull { !it.fromUser && it.text.isNotBlank() }?.text ?: return@forEachIndexed
                best = score to reply
            }
        }
        return best?.second?.lineSequence()?.firstOrNull { it.isNotBlank() }?.replace(Regex("[#*`>]"), "")?.trim()?.take(90)
    }

    private fun words(t: String) = t.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()
}

@Composable
fun GhostLine(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Text("Last time: $text…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant.copy(alpha = 0.7f),
        maxLines = 1, modifier = modifier.padding(horizontal = 24.dp, vertical = 2.dp))
}

/**
 * Pencil charts: a hand-drawn line or bars, in pencil grey, for answers with a few numbers.
 * GenUI block {"t":"pencil","title":"...","kind":"line|bars","labels":[...],"values":[...]}
 */
@Composable
fun PencilChart(b: JSONObject, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val vals = b.optJSONArray("values")?.let { a -> (0 until a.length()).map { a.optDouble(it, 0.0).toFloat() } }.orEmpty()
    val labels = b.optJSONArray("labels")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    if (vals.isEmpty()) return
    val bars = b.optString("kind") == "bars"
    val ink = cs.onSurface.copy(alpha = 0.72f)
    val accent = cs.tertiary
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        b.optString("title").takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.titleSmall.copy(fontFamily = HandFamily, fontSize = 20.sp), color = cs.onSurface)
        }
        Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 8.dp)) {
            val max = (vals.maxOrNull() ?: 1f).coerceAtLeast(0.0001f)
            val min = minOf(0f, vals.minOrNull() ?: 0f)
            val w = size.width; val h = size.height
            val n = vals.size
            fun y(v: Float) = h - (v - min) / (max - min) * h * 0.88f
            val r = java.util.Random(n * 31L)
            fun j() = (r.nextFloat() - 0.5f) * 2.2f
            // the paper's base line, drawn twice by hand
            repeat(2) { drawLine(ink.copy(alpha = 0.35f), Offset(0f + j(), h + j()), Offset(w + j(), h + j()), 1.2f) }
            if (bars) {
                val slot = w / n
                vals.forEachIndexed { i, v ->
                    val x0 = slot * i + slot * 0.2f; val x1 = slot * (i + 1) - slot * 0.2f
                    val top = y(v)
                    val p = Path().apply { moveTo(x0 + j(), h); lineTo(x0 + j(), top + j()); lineTo(x1 + j(), top + j()); lineTo(x1 + j(), h) }
                    drawPath(p, if (i == vals.indexOf(vals.max())) accent else ink, style = Stroke(1.8f, cap = StrokeCap.Round))
                    // hatching
                    var hy = h - 6f
                    while (hy > top + 4f) { drawLine(ink.copy(alpha = 0.18f), Offset(x0 + 3f, hy), Offset(x1 - 3f, hy - 6f), 1f); hy -= 7f }
                }
            } else {
                val step = if (n > 1) w / (n - 1) else w
                repeat(2) { pass ->
                    val p = Path()
                    vals.forEachIndexed { i, v -> val x = step * i + j(); val yy = y(v) + j(); if (i == 0) p.moveTo(x, yy) else p.lineTo(x, yy) }
                    drawPath(p, if (pass == 0) ink else ink.copy(alpha = 0.3f), style = Stroke(if (pass == 0) 2f else 1.2f, cap = StrokeCap.Round))
                }
                val iMax = vals.indexOf(vals.max())
                drawCircle(accent, 5f, Offset(step * iMax, y(vals[iMax])), style = Stroke(2f))
            }
        }
        if (labels.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            labels.take(vals.size).forEach { l ->
                Text(l, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1)
            }
        }
    }
}

/** Flip cards: double-tap a card to turn it over and see where it came from and what it is. */
@Composable
fun FlipCard(back: String, modifier: Modifier = Modifier, front: @Composable () -> Unit) {
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    Box(modifier
        .graphicsLayer { rotationY = turn.value; cameraDistance = 16f * density }
        .pointerInput(back) {
            detectTapGestures(onDoubleTap = { scope.launch { turn.animateTo(if (turn.value < 90f) 180f else 0f, tween(Pace.ms(420))) } })
        }) {
        if (abs(turn.value) <= 90f) front()
        else Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()
            .graphicsLayer { rotationY = 180f }) {
            Column(Modifier.padding(16.dp)) {
                Text("The back of this card", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text(back, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.padding(top = 6.dp))
                Text("Double-tap to turn back", style = MaterialTheme.typography.labelSmall.copy(fontFamily = HandFamily, fontSize = 16.sp),
                    color = cs.tertiary, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}
