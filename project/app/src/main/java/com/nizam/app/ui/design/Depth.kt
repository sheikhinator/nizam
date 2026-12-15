package com.nizam.app.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Atlas in soft 3D: cream blocks lit from the top left, spheres, rings and paths, drawn by hand on a canvas.
 * Every colour comes from the theme, so the same shapes read as cream by day and charcoal, forest or midnight at night.
 * Answers use these for spending, how-things-work diagrams and the day's plan; the home uses them for its mark and tiles.
 */
object Iso {
    /** The three lit faces of a block: top (brightest), the left front and the right front (darkest). */
    data class Faces(val top: Color, val left: Color, val right: Color, val edge: Color)

    fun faces(base: Color, dark: Boolean): Faces = if (dark)
        Faces(lerp(base, Color.White, 0.10f), lerp(base, Color.Black, 0.12f), lerp(base, Color.Black, 0.26f), lerp(base, Color.Black, 0.35f))
    else Faces(lerp(base, Color.White, 0.55f), lerp(base, Color(0xFF8A6A48), 0.10f), lerp(base, Color(0xFF8A6A48), 0.20f), lerp(base, Color(0xFF8A6A48), 0.26f))

    /** The theme's own cream (or night) block, its accent block, and two quiet supporting tones. */
    class Kit(val dark: Boolean, val cream: Faces, val accent: Faces, val gold: Faces, val sage: Faces, val ink: Color, val sub: Color, val accentColor: Color, val ground: Color)

    @Composable
    fun set(): Kit {
        val cs = MaterialTheme.colorScheme
        val dark = cs.background.luminance() < 0.5f
        val base = if (dark) lerp(cs.surface, Color.White, 0.08f) else Color(0xFFF1E6D7)
        return Kit(dark, faces(base, dark), faces(cs.tertiary, dark), faces(Color(0xFFD2A85A), dark), faces(Color(0xFFA9C29A), dark),
            cs.onSurface, cs.onSurfaceVariant, cs.tertiary, if (dark) lerp(cs.surface, Color.White, 0.04f) else Color(0xFFEFE5D8))
    }

    /** The ring's slice colours, in order. */
    fun slices(k: Kit) = listOf(k.accent, k.cream, k.gold, k.sage, faces(lerp(k.accentColor, Color.White, 0.45f), k.dark), faces(Color(0xFFBFAF9C), k.dark))

    private const val C30 = 0.8660254f

    fun iso(x: Float, y: Float, z: Float, o: Offset, s: Float) = Offset(o.x + (x - y) * C30 * s, o.y + (x + y) * 0.5f * s - z * s)

    private fun poly(a: Offset, b: Offset, c: Offset, d: Offset) = Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close() }

    /** A soft shadow pooled on the ground. */
    fun DrawScope.pool(c: Offset, rx: Float, ry: Float, strength: Float = 0.22f) {
        drawOval(Brush.radialGradient(listOf(Color(0xFF5A3E22).copy(alpha = strength), Color(0xFF5A3E22).copy(alpha = strength * 0.3f), Color.Transparent),
            center = c, radius = rx), topLeft = Offset(c.x - rx, c.y - ry), size = Size(rx * 2, ry * 2))
    }

    /** One block: model units x, y (footprint w by d), height h, all multiplied by s pixels, placed from origin o. */
    fun DrawScope.block(o: Offset, x: Float, y: Float, w: Float, d: Float, h: Float, f: Faces, s: Float, shadow: Boolean = true, z0: Float = 0f) {
        fun p(a: Float, b: Float, c: Float) = iso(a, b, c + z0, o, s)
        if (shadow) pool(p(x + w / 2 + w * 0.12f, y + d / 2 + d * 0.12f, -z0), (w + d) * 0.62f * s, (w + d) * 0.3f * s)
        val hair = Stroke(width = 1.2f)
        val left = poly(p(x, y + d, 0f), p(x + w, y + d, 0f), p(x + w, y + d, h), p(x, y + d, h))
        val right = poly(p(x + w, y, 0f), p(x + w, y + d, 0f), p(x + w, y + d, h), p(x + w, y, h))
        val top = poly(p(x, y, h), p(x + w, y, h), p(x + w, y + d, h), p(x, y + d, h))
        drawPath(left, f.left); drawPath(right, f.right)
        drawPath(top, Brush.linearGradient(listOf(lerp(f.top, Color.White, 0.25f), f.top), p(x, y, h), p(x + w, y + d, h)))
        drawPath(left, f.edge.copy(alpha = 0.35f), style = hair); drawPath(right, f.edge.copy(alpha = 0.35f), style = hair); drawPath(top, f.edge.copy(alpha = 0.3f), style = hair)
    }

    /** A lit sphere with its shadow under it. */
    fun DrawScope.sphere(c: Offset, r: Float, base: Color, dark: Boolean, shadow: Boolean = true) {
        if (shadow) pool(Offset(c.x + r * 0.15f, c.y + r * 1.08f), r * 1.15f, r * 0.3f, 0.24f)
        val hi = lerp(base, Color.White, if (dark) 0.35f else 0.85f)
        val edge = lerp(base, Color.Black, if (dark) 0.45f else 0.22f)
        drawCircle(Brush.radialGradient(0f to hi, 0.45f to base, 1f to edge, center = Offset(c.x - r * 0.35f, c.y - r * 0.4f), radius = r * 1.55f), r, c)
        drawOval(Color.White.copy(alpha = if (dark) 0.12f else 0.55f), topLeft = Offset(c.x - r * 0.62f, c.y - r * 0.7f), size = Size(r * 0.55f, r * 0.3f))
    }

    /** A rounded label pill, centred on a point. */
    fun DrawScope.pill(tm: TextMeasurer, text: String, center: Offset, style: TextStyle, bg: Color, line: Color) {
        val r = tm.measure(text, style)
        val w = r.size.width + 22.dp.toPx(); val h = r.size.height + 10.dp.toPx()
        drawRoundRect(bg, Offset(center.x - w / 2, center.y - h / 2), Size(w, h), CornerRadius(h / 2))
        drawRoundRect(line, Offset(center.x - w / 2, center.y - h / 2), Size(w, h), CornerRadius(h / 2), style = Stroke(1.dp.toPx()))
        drawText(r, topLeft = Offset(center.x - r.size.width / 2f, center.y - r.size.height / 2f))
    }

    fun DrawScope.label(tm: TextMeasurer, text: String, at: Offset, style: TextStyle, align: Int = 0) {
        val r = tm.measure(text, style)
        val x = when (align) { -1 -> at.x - r.size.width; 1 -> at.x; else -> at.x - r.size.width / 2f }
        drawText(r, topLeft = Offset(x, at.y - r.size.height / 2f))
    }
}

private fun short(v: Double): String = when {
    v >= 1_000_000 -> "%.1fM".format(v / 1_000_000).replace(".0M", "M")
    v >= 1_000 -> "%.1fk".format(v / 1_000).replace(".0k", "k")
    else -> if (v % 1.0 == 0.0) v.toLong().toString() else "%.1f".format(v)
}

/** The Atlas mark as a lit cream sphere, slowly breathing. */
@Composable
fun Sphere3DMark(modifier: Modifier = Modifier, diameter: Dp = 200.dp) {
    val k = Iso.set()
    val t = rememberInfiniteTransition(label = "sphere")
    val bob by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Reverse), label = "bob")
    Canvas(modifier.size(diameter, diameter * 1.25f).semantics { contentDescription = "Atlas" }) {
        val r = size.width * 0.42f
        val c = Offset(size.width / 2, r + size.width * 0.06f - bob * 4.dp.toPx())
        drawCircle(Brush.radialGradient(listOf(k.accentColor.copy(alpha = 0.18f), Color.Transparent), c, r * 1.45f), r * 1.45f, c)
        with(Iso) { sphere(c, r, if (k.dark) k.cream.top else Color(0xFFF6EEE3), k.dark) }
        // the A, drawn as two strokes and a terracotta stem, set into the sphere
        val sw = r * 0.085f
        val a = Path().apply {
            moveTo(c.x - r * 0.32f, c.y + r * 0.36f); lineTo(c.x, c.y - r * 0.44f); lineTo(c.x + r * 0.32f, c.y + r * 0.36f)
            moveTo(c.x - r * 0.18f, c.y + r * 0.13f); quadraticBezierTo(c.x, c.y - r * 0.02f, c.x + r * 0.18f, c.y + r * 0.13f)
        }
        drawPath(a, k.ink, style = Stroke(sw, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawLine(k.accentColor, Offset(c.x, c.y + r * 0.04f), Offset(c.x, c.y + r * 0.3f), sw * 0.85f, StrokeCap.Round)
    }
}

/** Small spheres that float slowly around the home. */
@Composable
fun FloatingPebbles(modifier: Modifier) {
    val k = Iso.set()
    val t = rememberInfiniteTransition(label = "pebbles")
    val f by t.animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Reverse), label = "f")
    Canvas(modifier) {
        val w = size.width; val h = size.height; val d = 6.dp.toPx()
        with(Iso) {
            sphere(Offset(w * 0.14f, h * 0.22f - f * d), 18.dp.toPx(), if (k.dark) k.cream.top else Color(0xFFF6EEE3), k.dark)
            sphere(Offset(w * 0.86f, h * 0.14f + f * d), 12.dp.toPx(), k.accentColor, k.dark)
            sphere(Offset(w * 0.9f, h * 0.66f - f * d), 22.dp.toPx(), if (k.dark) k.cream.top else Color(0xFFF6EEE3), k.dark)
            sphere(Offset(w * 0.1f, h * 0.78f + f * d), 9.dp.toPx(), k.accentColor, k.dark)
        }
    }
}

/** A raised tile that sinks when pressed: the home's quick actions. */
@Composable
fun Slab3D(text: String, accent: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val k = Iso.set()
    val tm = rememberTextMeasurer()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val lift by animateFloatAsState(if (pressed) 0.3f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "lift")
    val style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, color = if (accent) Color.White else k.ink)
    Canvas(modifier.fillMaxWidth().height(100.dp).semantics { contentDescription = text }
        .clickable(interactionSource = src, indication = null, onClick = onClick)) {
        val wAll = size.width
        val hMax = 14.dp.toPx(); val h = hMax * lift
        val w = min(wAll / 1.342f, (size.height - hMax - 6.dp.toPx()) / 0.775f); val d = w * 0.55f
        val s = 1f
        val o = Offset((wAll - 1.342f * w) / 2f + d * 0.8660254f, (size.height - (w + d) * 0.5f - hMax) / 2f + hMax)
        with(Iso) {
            block(o, 0f, 0f, w, d, h, if (accent) k.accent else k.cream, s)
            val top = iso(w / 2, d / 2, h, o, s)
            label(tm, text, top, style)
        }
    }
}

/** Bars standing on a plate, tallest first lit in the accent: "where did my money go". */
@Composable
fun Bars3D(items: List<Pair<String, Double>>, modifier: Modifier = Modifier, unit: String = "") {
    if (items.isEmpty()) return
    val k = Iso.set()
    val tm = rememberTextMeasurer()
    val grow = remember { Animatable(0f) }
    LaunchedEffect(items) { grow.snapTo(0f); grow.animateTo(1f, tween(900)) }
    val ty = MaterialTheme.typography
    val valueStyle = ty.labelMedium.copy(fontWeight = FontWeight.SemiBold, color = k.ink)
    val nameStyle = ty.labelSmall.copy(color = k.sub)
    val top = items.maxOf { it.second }.coerceAtLeast(1.0)
    val n = items.size.coerceAtMost(7)
    Canvas(modifier.fillMaxWidth().height(340.dp).semantics { contentDescription = items.joinToString { "${it.first} ${short(it.second)}" } }) {
        val gap = 1.45f; val bw = 1f
        val span = (n - 1) * gap + bw
        val plate = 0.35f
        // as wide as fits, but never so deep that the bars have no room to stand up
        val s = min(size.width * 0.78f / ((span + bw) * 0.8660254f), size.height * 0.4f / ((span + bw + plate * 2) * 0.5f))
        val o = Offset((size.width - (span + bw + plate * 2) * 0.8660254f * s) / 2f + (bw + plate * 2) * 0.8660254f * s, size.height - (span + bw + plate * 2) * 0.5f * s - 46.dp.toPx())
        val maxH = (o.y - 54.dp.toPx()) / s
        with(Iso) {
            block(o, -plate, -plate, span + plate * 2, bw + plate * 2, 0.08f, Iso.Faces(k.ground, lerp(k.ground, Color.Black, 0.05f), lerp(k.ground, Color.Black, 0.09f), lerp(k.ground, Color.Black, 0.12f)), s, shadow = true)
            items.take(n).forEachIndexed { i, (name, v) ->
                val x = i * gap
                val h = ((v / top).toFloat() * maxH * grow.value).coerceAtLeast(0.12f)
                val f = if (v == top) k.accent else if (i % 3 == 2) k.gold else k.cream
                block(o, x, 0f, bw, bw, h, f, s, shadow = false, z0 = 0.08f)
                val tip = iso(x + bw / 2, bw / 2, h + 0.08f, o, s)
                if (grow.value > 0.6f) pill(tm, (if (unit.isNotBlank()) "$unit " else "") + short(v), Offset(tip.x, tip.y - 20.dp.toPx()), valueStyle,
                    if (k.dark) lerp(k.cream.top, Color.Black, 0.2f) else Color(0xFFFFFDF9), k.cream.edge.copy(alpha = 0.5f))
                val foot = iso(x + bw / 2, bw + plate + 0.15f, 0f, o, s)
                rotate(-30f, foot) { label(tm, name.take(11), Offset(foot.x - 2.dp.toPx(), foot.y + 2.dp.toPx()), nameStyle, align = -1) }
            }
        }
    }
}

/** A ring standing in 3D, its slices lifted a little: the share of a whole. */
@Composable
fun Donut3D(items: List<Pair<String, Double>>, centre: String, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val k = Iso.set()
    val tm = rememberTextMeasurer()
    val total = items.sumOf { it.second }.coerceAtLeast(0.0001)
    val palette = Iso.slices(k)
    val centreStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = k.ink)
    Canvas(modifier.size(220.dp, 170.dp).semantics { contentDescription = items.joinToString { "${it.first} ${(it.second / total * 100).toInt()}%" } }) {
        val cx = size.width / 2; val rx = size.width * 0.46f; val ry = rx * 0.56f; val cy = ry + 6.dp.toPx()
        val thick = 16.dp.toPx(); val inner = 0.52f
        fun slice(a0: Float, sweep: Float, dy: Float): Path = Path().apply {
            val out = Rect(cx - rx, cy - ry + dy, cx + rx, cy + ry + dy)
            val inn = Rect(cx - rx * inner, cy - ry * inner + dy, cx + rx * inner, cy + ry * inner + dy)
            arcTo(out, a0, sweep, true); arcTo(inn, a0 + sweep, -sweep, false); close()
        }
        val angles = ArrayList<Triple<Float, Float, Iso.Faces>>()
        var a = -90f
        items.forEachIndexed { i, (_, v) -> val sw = (v / total * 360.0).toFloat(); angles.add(Triple(a, sw, palette[i % palette.size])); a += sw }
        with(Iso) { pool(Offset(cx, cy + thick + ry * 0.55f), rx * 1.05f, ry * 0.5f, 0.18f) }
        var dy = thick
        while (dy > 0f) { angles.forEach { (s0, sw, f) -> drawPath(slice(s0, sw, dy), f.right) }; dy -= 1.5f }
        angles.forEach { (s0, sw, f) -> drawPath(slice(s0 + 0.6f, (sw - 1.2f).coerceAtLeast(0.5f), 0f), f.top) }
        with(Iso) { label(tm, centre, Offset(cx, cy), centreStyle) }
    }
}

/**
 * How something works, as blocks on a plate joined by a road: up to five steps, numbered, the tapped one lit.
 */
@Composable
fun Flow3D(steps: List<String>, selected: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    if (steps.isEmpty()) return
    val k = Iso.set()
    val tm = rememberTextMeasurer()
    val st = steps.take(5)
    val numStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, color = Color.White)
    val nameStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, color = k.ink)
    // the slots on the plate, walked in order: back left, back right, front right, front left, middle
    val slots = listOf(0.1f to 0.1f, 0.78f to 0.1f, 0.78f to 0.78f, 0.1f to 0.78f, 0.44f to 0.44f)
    val heights = listOf(1.0f, 0.75f, 0.62f, 0.5f, 0.7f)
    Canvas(modifier.fillMaxWidth().height(300.dp).semantics { contentDescription = st.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString(". ") }
        .pointerInput(st.size) {
            detectTapGestures { p ->
                val w = size.width.toFloat(); val s = w * 0.86f / (2f * 0.8660254f)
                val o = Offset(w / 2, size.height * 0.24f)
                var best = 0; var dist = Float.MAX_VALUE
                st.indices.forEach { i -> val (x, y) = slots[i]; val c = Iso.iso(x + 0.06f, y + 0.06f, 0.1f, o, s); val dd = (c - p).getDistance(); if (dd < dist) { dist = dd; best = i } }
                onPick(best)
            }
        }) {
        val w = size.width; val s = w * 0.86f / (2f * 0.8660254f)
        val o = Offset(w / 2, size.height * 0.24f)
        with(Iso) {
            block(o, -0.06f, -0.06f, 1.12f, 1.12f, 0.03f, Iso.Faces(k.ground, lerp(k.ground, Color.Black, 0.05f), lerp(k.ground, Color.Black, 0.09f), lerp(k.ground, Color.Black, 0.12f)), s)
            // the road between the steps, in order
            val road = Path()
            st.indices.forEach { i -> val (x, y) = slots[i]; val c = iso(x + 0.06f, y + 0.06f, 0.03f, o, s); if (i == 0) road.moveTo(c.x, c.y) else road.lineTo(c.x, c.y) }
            drawPath(road, lerp(k.ground, Color.Black, 0.12f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            drawPath(road, Color.White.copy(alpha = if (k.dark) 0.25f else 0.9f), style = Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))
            // back to front so nearer blocks cover farther ones
            st.indices.sortedBy { slots[it].first + slots[it].second }.forEach { i ->
                val (x, y) = slots[i]
                val f = if (i == selected) k.accent else if (i == st.lastIndex) k.gold else k.cream
                block(o, x - 0.08f, y - 0.08f, 0.28f, 0.28f, 0.3f * heights[i], f, s, z0 = 0.03f)
            }
            st.indices.forEach { i ->
                val (x, y) = slots[i]
                val tip = iso(x + 0.06f, y + 0.06f, 0.3f * heights[i] + 0.03f, o, s)
                val at = Offset(tip.x, tip.y - 24.dp.toPx())
                drawLine(k.sub.copy(alpha = 0.35f), tip, Offset(at.x, at.y + 10.dp.toPx()), 1.dp.toPx())
                val txt = st[i].take(20)
                val r = tm.measure(txt, nameStyle)
                val bw = r.size.width + 44.dp.toPx(); val bh = 28.dp.toPx()
                val left = (at.x - bw / 2).coerceIn(2.dp.toPx(), size.width - bw - 2.dp.toPx())
                drawRoundRect(if (k.dark) lerp(k.cream.top, Color.Black, 0.25f) else Color(0xFFFFFDF9), Offset(left, at.y - bh / 2), Size(bw, bh), CornerRadius(bh / 2))
                drawRoundRect(if (i == selected) k.accentColor else k.cream.edge.copy(alpha = 0.45f), Offset(left, at.y - bh / 2), Size(bw, bh), CornerRadius(bh / 2), style = Stroke(1.dp.toPx()))
                drawCircle(k.accentColor, 9.dp.toPx(), Offset(left + 16.dp.toPx(), at.y))
                label(tm, "${i + 1}", Offset(left + 16.dp.toPx(), at.y), numStyle)
                drawText(r, topLeft = Offset(left + 32.dp.toPx(), at.y - r.size.height / 2f))
            }
        }
    }
}

/** One stop on a day path. */
data class DayStop(val time: String, val text: String, val length: String = "", val big: Boolean = false)

/**
 * The day as a winding cream path of tiles: bigger things stand taller, and a terracotta dot sits on the one happening now.
 */
@Composable
fun Timeline3D(stops: List<DayStop>, now: Int, modifier: Modifier = Modifier) {
    if (stops.isEmpty()) return
    val k = Iso.set()
    val tm = rememberTextMeasurer()
    val ty = MaterialTheme.typography
    val timeStyle = ty.labelSmall.copy(color = k.sub, fontWeight = FontWeight.Medium)
    val nameStyle = ty.titleSmall.copy(fontWeight = FontWeight.SemiBold, color = k.ink)
    val nowStyle = nameStyle.copy(color = k.accentColor)
    val lenStyle = ty.labelSmall.copy(color = k.sub)
    val list = stops.take(8)
    val rowH = 84.dp
    Canvas(modifier.fillMaxWidth().height(rowH * list.size + 24.dp).semantics { contentDescription = list.joinToString(". ") { "${it.time} ${it.text}" } }) {
        val w = size.width; val step = rowH.toPx()
        val xs = listOf(w * 0.16f, w * 0.26f)
        val centres = list.indices.map { Offset(xs[it % 2], 44.dp.toPx() + it * step) }
        // the path, with a darker underside so it reads as raised
        val path = Path().apply {
            moveTo(centres[0].x, centres[0].y)
            for (i in 1 until centres.size) { val a = centres[i - 1]; val b = centres[i]; cubicTo(a.x, a.y + step * 0.5f, b.x, b.y - step * 0.5f, b.x, b.y) }
        }
        translate(0f, 6.dp.toPx()) { drawPath(path, k.cream.edge.copy(alpha = 0.6f), style = Stroke(22.dp.toPx(), cap = StrokeCap.Round)) }
        drawPath(path, k.cream.left, style = Stroke(22.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path, Color.White.copy(alpha = if (k.dark) 0.18f else 0.7f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 10f))))
        val tileW = min(w * 0.15f, 62.dp.toPx())
        with(Iso) {
            list.forEachIndexed { i, st ->
                val c = centres[i]
                val h = (if (st.big) 34.dp else 14.dp).toPx()
                val f = if (i == now) k.accent else if (st.big) k.gold else k.cream
                val bw = tileW; val bd = tileW * 0.66f
                val o = Offset(c.x - (bw - bd) / 2f * 0.8660254f, c.y - (bw + bd) / 4f + h)
                block(o, 0f, 0f, bw, bd, h, f, 1f)
                if (i == now) { val topC = iso(bw / 2, bd / 2, h, o, 1f); sphere(Offset(topC.x, topC.y - 11.dp.toPx()), 9.dp.toPx(), k.accentColor, k.dark, shadow = false) }
                val tx = w * 0.26f + tileW * 0.72f + 16.dp.toPx()
                val al = 1
                label(tm, st.time, Offset(tx, c.y - 16.dp.toPx()), timeStyle, al)
                label(tm, st.text.take(26), Offset(tx, c.y + 2.dp.toPx()), if (i == now) nowStyle else nameStyle, al)
                if (st.length.isNotBlank()) label(tm, st.length, Offset(tx, c.y + 20.dp.toPx()), lenStyle, al)
            }
        }
    }
}

/** Where "now" sits in a list of HH:mm times: the last one that has started. -1 before the first. */
fun nowIndex(times: List<String>, nowMinutes: Int = java.time.LocalTime.now().let { it.hour * 60 + it.minute }): Int {
    val mins = times.map { t -> Regex("(\\d{1,2})[:.](\\d{2})\\s*([ap]m)?").find(t.lowercase())?.let { m ->
        var h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt(); val ap = m.groupValues[3]
        if (ap == "pm" && h < 12) h += 12; if (ap == "am" && h == 12) h = 0; h * 60 + mm } ?: -1 }
    var idx = -1
    mins.forEachIndexed { i, m -> if (m in 0..nowMinutes) idx = i }
    return idx
}

/** The trig helpers stay here so a future wobble or orbit can use them. */
internal fun orbit(c: Offset, r: Float, deg: Float) = Offset(c.x + r * cos(Math.toRadians(deg.toDouble())).toFloat(), c.y + r * sin(Math.toRadians(deg.toDouble())).toFloat())
