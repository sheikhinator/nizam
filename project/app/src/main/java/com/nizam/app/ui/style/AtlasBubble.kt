package com.nizam.app.ui.style

import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nizam.app.feature.icon.AppIcons
import com.nizam.app.feature.icon.AtlasGlyphs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What Atlas is doing, as the mark shows it. */
enum class MarkState { IDLE, THINKING, WORKING, DONE }

private val parsed = HashMap<String, Path>()
private fun path(d: String): Path = parsed.getOrPut(d) { PathParser().parsePathString(d).toPath() }

/** The animation's phase for one frame: how the glyph sits, how bright its accent is, what moves around it. */
class MarkMotion(
    val scale: Float = 1f, val lift: Float = 0f, val tilt: Float = 0f, val accent: Float = 1f,
    val sweep: Float = -1f, val orbit: Float = -1f, val ring: Float = 0f, val trail: Float = 1f
)

/**
 * Draws one of the six Atlas marks inside a round badge of this canvas's size: the launcher's 66-unit
 * safe zone fills the circle, exactly as the home-screen icon looks.
 */
fun DrawScope.drawAtlasMark(glyph: AtlasGlyphs.Glyph, m: MarkMotion = MarkMotion(), badge: Color = Color(AtlasGlyphs.CHARCOAL),
                            cream: Color = Color(AtlasGlyphs.CREAM), accent: Color = Color(AtlasGlyphs.TERRACOTTA)) {
    val d = size.minDimension
    val r = d / 2f
    val c = Offset(size.width / 2f, size.height / 2f)
    drawCircle(badge, r, c)
    // a done flash: a terracotta ring that widens and fades
    if (m.ring > 0f) drawCircle(accent.copy(alpha = (1f - m.ring) * 0.8f), r * (0.72f + 0.26f * m.ring), c, style = Stroke(d * 0.035f))
    // thinking: a short terracotta arc runs round the rim
    if (m.sweep >= 0f) drawArc(accent.copy(alpha = 0.9f), m.sweep * 360f - 90f, 70f, false,
        topLeft = Offset(c.x - r * 0.9f, c.y - r * 0.9f), size = Size(r * 1.8f, r * 1.8f), style = Stroke(d * 0.045f, cap = StrokeCap.Round))
    // working: a small dot orbits the mark
    if (m.orbit >= 0f) {
        val a = m.orbit * 2f * PI.toFloat() - PI.toFloat() / 2f
        drawCircle(accent, d * 0.045f, Offset(c.x + cos(a) * r * 0.86f, c.y + sin(a) * r * 0.86f))
    }
    val k = d / 66f
    translate(c.x - r, c.y - r + m.lift * k) {
        scale(k, Offset.Zero) {
            translate(-21f, -21f) {
                scale(m.scale, Offset(54f, 54f)) { rotate(m.tilt, Offset(54f, 54f)) {
                    val line = Stroke(3.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    glyph.lines.forEach { drawPath(path(it), cream, style = line) }
                    val acc = accent.copy(alpha = m.accent.coerceIn(0f, 1f))
                    glyph.accentLines.forEach { p ->
                        // the ship's trail and similar short accents grow and shrink with the trail value
                        if (m.trail < 1f && glyph.key == "ship") clipTrail(p, m.trail, acc) else
                            drawPath(path(p), acc, style = Stroke(glyph.accentWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    glyph.accentFills.forEach { drawPath(path(it), acc) }
                } }
            }
        }
    }
}

private fun DrawScope.clipTrail(d: String, t: Float, col: Color) {
    // "M54,63 L54,78": draw from the top down to a length set by t
    val nums = Regex("-?[0-9.]+").findAll(d).map { it.value.toFloat() }.toList()
    if (nums.size < 4) { drawPath(path(d), col, style = Stroke(3.6f, cap = StrokeCap.Round)); return }
    val (x1, y1, x2, y2) = nums
    drawLine(col, Offset(x1, y1), Offset(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t), 3.6f, StrokeCap.Round)
}

/** Whether to hold still: Atlas's own Reduce motion, or the phone's animations turned off. */
@Composable
fun stillMotion(): Boolean {
    val ctx = LocalContext.current
    val sys = remember { runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) }
    return com.nizam.app.ui.design.Motion.still || sys == 0f
}

/**
 * The selected Atlas icon in a round floating bubble, moving with what Atlas is doing.
 * Idle it breathes. Thinking it leans and an arc runs round it. Working a dot circles it. Done it springs and settles.
 */
@Composable
fun AtlasBubble(state: MarkState, size: Dp, modifier: Modifier = Modifier, shape: String? = null) {
    val ctx = LocalContext.current
    val key = shape ?: remember(AppIcons.current(ctx)) { AppIcons.shape(ctx) }
    val glyph = AtlasGlyphs.find(key) ?: AtlasGlyphs.ALL.first { it.key == "ship" }
    val still = stillMotion()
    val t = rememberInfiniteTransition(label = "mark")
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "breathe")
    val fast by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "fast")
    val sway by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "sway")
    val settle = remember { Animatable(1f) }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(state, still) {
        if (state == MarkState.DONE && !still) {
            settle.snapTo(0.78f); flash.snapTo(0f)
            kotlinx.coroutines.coroutineScope {
                launch { settle.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)) }
                launch { flash.animateTo(1f, tween(700)) }
            }
        } else { settle.snapTo(1f); flash.snapTo(0f) }
    }
    val wave = sin(breathe * 2f * PI.toFloat())
    val motion = when {
        still -> MarkMotion()
        state == MarkState.THINKING -> MarkMotion(scale = 1f + 0.02f * wave, tilt = 6f * sway, accent = 0.55f + 0.45f * ((sway + 1f) / 2f), sweep = fast,
            trail = 0.35f + 0.65f * ((sway + 1f) / 2f))
        state == MarkState.WORKING -> MarkMotion(scale = 1f + 0.03f * wave, lift = -1.2f * wave, orbit = fast, trail = 0.5f + 0.5f * ((sway + 1f) / 2f))
        state == MarkState.DONE -> MarkMotion(scale = settle.value, ring = flash.value)
        else -> MarkMotion(scale = 1f + 0.035f * wave, lift = -1f * wave, accent = 0.8f + 0.2f * wave)
    }
    Surface(shape = CircleShape, color = Color(AtlasGlyphs.CHARCOAL), shadowElevation = 6.dp, modifier = modifier.size(size)) {
        Canvas(Modifier.size(size)) { drawAtlasMark(glyph, motion) }
    }
}

/** A still mark, for pickers and lists. */
@Composable
fun AtlasMarkIcon(shape: String, size: Dp, modifier: Modifier = Modifier) {
    val glyph = AtlasGlyphs.find(shape) ?: return
    Canvas(modifier.size(size)) { drawAtlasMark(glyph) }
}

/**
 * The bubble with a status pill under it, the way the live status sits under the mark. The pill slides
 * down with a spring when Atlas starts on something, its words change as the work moves, and it folds
 * away a moment after Atlas is done.
 */
@Composable
fun AtlasBubbleWithStatus(state: MarkState, status: String?, size: Dp, onClick: () -> Unit, modifier: Modifier = Modifier,
    onPill: (() -> Unit)? = null, progress: Float? = null) {
    val still = stillMotion()
    androidx.compose.foundation.layout.Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // the mood ring: Atlas's mood colours a thin ring around the mark, and its energy sets how strongly it shows
        val mood by com.nizam.app.feature.sentience.Mind.look.collectAsState()
        val ring by androidx.compose.animation.animateColorAsState(Color(mood.color), androidx.compose.animation.core.tween(1600), label = "mood")
        Box(Modifier.size(size).moodGlow(ring).border(1.5.dp, ring.copy(alpha = 0.10f + 0.30f * mood.energy.coerceIn(0f, 1f)), CircleShape).clip(CircleShape).clickable(onClick = onClick)) { AtlasBubble(state, size) }
        AnimatedVisibility(!status.isNullOrBlank(),
            enter = if (still) fadeIn(tween(0)) else slideInVertically(spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)) { -it } + fadeIn() +
                expandHorizontally(spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), expandFrom = Alignment.CenterHorizontally),
            exit = if (still) fadeOut(tween(0)) else slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { -it / 2 } + fadeOut() +
                shrinkHorizontally(shrinkTowards = Alignment.CenterHorizontally)) {
            var last by remember { mutableStateOf(status.orEmpty()) }
            if (!status.isNullOrBlank()) last = status
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 0.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).let { m -> if (onPill != null) m.clickable(onClick = onPill) else m }) {
                // the one top strip: Atlas's status, or the glance, with a thin line for how far a task has got
                Box {
                Row(Modifier.drawBehind {
                    if (progress != null) {
                        val h = 2.dp.toPx()
                        drawRect(Color(AtlasGlyphs.TERRACOTTA).copy(alpha = 0.55f), topLeft = androidx.compose.ui.geometry.Offset(0f, this.size.height - h),
                            size = androidx.compose.ui.geometry.Size(this.size.width * progress.coerceIn(0f, 1f), h))
                    }
                }.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state == MarkState.WORKING || state == MarkState.THINKING) {
                        val t = rememberInfiniteTransition(label = "dot")
                        val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
                        Box(Modifier.size(7.dp)) {
                            Canvas(Modifier.size(7.dp)) { drawCircle(Color(AtlasGlyphs.TERRACOTTA).copy(alpha = if (still) 1f else a)) }
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    AnimatedContent(last, transitionSpec = {
                        if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else (slideInVertically(spring(dampingRatio = 0.8f)) { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                    }, label = "status") { s ->
                        Text(s, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                }
            }
        }
    }
}

