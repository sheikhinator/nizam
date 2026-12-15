package com.nizam.app.ui.harmony

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.nizam.app.ui.design.Motion
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The one send-and-think animation (send morph + mercury drop + gooey shapes merged): three drops of
 * terracotta that pull apart and run back together, joined by a liquid neck when they are close.
 * The same drops sit inside the send button while Atlas thinks.
 */
@Composable
fun GooeyDots(modifier: Modifier = Modifier, size: Dp = 44.dp, color: Color = MaterialTheme.colorScheme.tertiary) {
    val k = if (Motion.still) 0.25f else {
        val t = rememberInfiniteTransition(label = "goo")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(Pace.ms(1400), easing = LinearEasing)), label = "g").value
    }
    Canvas(modifier.size(size, size * 0.45f)) {
        val h = this.size.height; val w = this.size.width
        val r = h * 0.26f
        val cy = h / 2f
        val ph = k * 2f * PI.toFloat()
        val xs = listOf(0, 1, 2).map { i -> w / 2f + (i - 1) * w * 0.30f * (0.55f + 0.45f * sin(ph + i * 0.9f)) }
        val rs = listOf(0, 1, 2).map { i -> r * (0.82f + 0.18f * sin(ph * 2 + i)) }
        for (i in 0 until 2) {
            val d = abs(xs[i + 1] - xs[i])
            if (d < r * 3.2f) {
                val neck = (1f - d / (r * 3.2f)) * r * 1.3f
                drawLine(color, Offset(xs[i], cy), Offset(xs[i + 1], cy), strokeWidth = neck, cap = StrokeCap.Round)
            }
        }
        xs.forEachIndexed { i, x -> drawCircle(color, rs[i], Offset(x, cy)) }
    }
}

/** Crumble delete: the bubble breaks up and drifts down before it goes from the chat. */
fun Modifier.crumbly(id: Long, onGone: () -> Unit): Modifier = composed {
    val a = remember(id) { Animatable(0f) }
    val going = id in Harmony.crumbling
    LaunchedEffect(going) {
        if (going) {
            if (!Motion.still) a.animateTo(1f, tween(Pace.ms(520), easing = FastOutSlowInEasing))
            Harmony.crumbling.remove(id)
            onGone()
        }
    }
    val p = a.value
    if (p == 0f) this else this
        .graphicsLayer {
            alpha = 1f - p
            translationY = p * 60f
            rotationZ = p * -4f
            scaleX = 1f - 0.12f * p
            scaleY = 1f - 0.2f * p
            compositingStrategy = CompositingStrategy.Offscreen
        }
        .drawWithContent {
            drawContent()
            // bites taken out of the edge, growing as it crumbles
            val n = 9
            for (i in 0 until n) {
                val x = size.width * (i + 0.5f) / n
                val rr = size.height * 0.22f * p * (0.6f + 0.4f * ((i * 37) % 5) / 5f)
                drawCircle(Color.Black, rr, Offset(x, if (i % 2 == 0) 0f else size.height), blendMode = BlendMode.Clear)
            }
        }
}

/** Foil moment: one sheen of light runs across a win (a finished task, a goal met), once. */
fun Modifier.foilOnce(on: Boolean, key: Any): Modifier = composed {
    if (!on || Motion.still) return@composed this
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(1100, easing = LinearEasing)) }
    val p = a.value
    if (p >= 1f) this else this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val x = -size.width * 0.4f + size.width * 1.8f * p
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color(0x33E6C9A8), Color.Transparent),
                start = Offset(x - size.width * 0.25f, 0f), end = Offset(x + size.width * 0.25f, size.height)), blendMode = BlendMode.SrcAtop)
        }
}

/**
 * Jelly edges: pulling past the top or bottom of the chat stretches it a little, like jelly, and it
 * springs back when you let go. Read the stretch with [JellyEdge.scale].
 */
class JellyEdge(private val scope: kotlinx.coroutines.CoroutineScope) : NestedScrollConnection {
    val pull = Animatable(0f)
    val scale: Float get() = 1f + (abs(pull.value) / 2400f).coerceAtMost(0.05f)
    val fromTop: Boolean get() = pull.value > 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (Motion.still || source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        scope.launch { pull.snapTo(pull.value + available.y * 0.5f) }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (pull.value != 0f) pull.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
        return Velocity.Zero
    }
}

@Composable
fun rememberJelly(): JellyEdge {
    val scope = rememberCoroutineScope()
    return remember { JellyEdge(scope) }
}

fun Modifier.jelly(j: JellyEdge): Modifier = this.graphicsLayer {
    val s = j.scale
    scaleY = s
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, if (j.fromTop) 0f else 1f)
}

/**
 * Swipe a bubble sideways to answer it: it follows your finger with a springy pull, gives a small
 * tick at the point where it will count, and springs back. The quoted words wait above the box.
 */
fun Modifier.swipeToAnswer(text: String, fromRight: Boolean): Modifier = composed {
    val x = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val limit = with(LocalDensity.current) { 72.dp.toPx() }
    var ticked = false
    this
        .graphicsLayer { translationX = x.value }
        .pointerInput(text) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    if (abs(x.value) >= limit) Harmony.replyTo = text.take(140)
                    scope.launch { x.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = Pace.stiffness(Spring.StiffnessMedium))) }
                    ticked = false
                },
                onDragCancel = { scope.launch { x.animateTo(0f) } }
            ) { ch, d ->
                val dir = if (fromRight) -1f else 1f
                if (d * dir <= 0f && x.value == 0f) return@detectHorizontalDragGestures
                ch.consume()
                val pulled = x.value + d * (1f - (abs(x.value) / (limit * 2.2f)).coerceIn(0f, 0.85f))
                scope.launch { x.snapTo(if (dir > 0) pulled.coerceIn(0f, limit * 1.6f) else pulled.coerceIn(-limit * 1.6f, 0f)) }
                if (!ticked && abs(pulled) >= limit) { ticked = true; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            }
        }
}

/** Origami reply: a new Atlas answer unfolds from its top edge, like a folded note opening. */
fun Modifier.unfold(p: Float): Modifier = this.graphicsLayer {
    rotationX = -58f * (1f - p)
    cameraDistance = 14f * density
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
}

/** Distance between two points (for the summon and pinch gestures). */
internal fun dist(a: Offset, b: Offset): Float = hypot(a.x - b.x, a.y - b.y)
