package com.nizam.app.ui.style

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

/**
 * The living cream look: small, calm motion that never waits on anything.
 * Every piece here only draws; none of it holds up a reply. With Reduce motion, or the phone's
 * animations off, it all holds still.
 */
object Alive {
    /** Emoji that have a moving version in assets/emoji (Noto Animated Emoji, CC BY 4.0). */
    val codes: Map<String, String> = linkedMapOf(
        "❤️" to "2764_fe0f", "❤" to "2764_fe0f", "😂" to "1f602", "😮" to "1f62e", "👍" to "1f44d", "👎" to "1f44e",
        "🔥" to "1f525", "🙏" to "1f64f", "🎉" to "1f389", "✅" to "2705", "😊" to "1f60a", "🔔" to "1f514",
        "✨" to "2728", "🌛" to "1f31b", "🌟" to "1f31f", "‼️" to "203c_fe0f", "‼" to "203c_fe0f", "❓" to "2753"
    )
    fun has(e: String) = codes.containsKey(e.trim())

    /** The text without a trailing emoji that can move, and that emoji; or null when it doesn't end in one. */
    fun trailing(text: String): Pair<String, String>? {
        val t = text.trimEnd()
        // longest keys first, so "❤️" wins over "❤"
        for (k in codes.keys.sortedByDescending { it.length }) if (t.endsWith(k)) {
            val rest = t.dropLast(k.length).trimEnd()
            return rest to k
        }
        return null
    }

    /** True when the whole message is one to three moving emoji, nothing else. */
    fun only(text: String): List<String>? {
        var t = text.trim(); val out = mutableListOf<String>()
        while (t.isNotEmpty() && out.size <= 3) {
            val k = codes.keys.sortedByDescending { it.length }.firstOrNull { t.startsWith(it) } ?: return null
            out += k; t = t.removePrefix(k).trimStart()
        }
        return if (out.isNotEmpty() && out.size <= 3 && t.isEmpty()) out else null
    }
}

/** Presses that give: the thing dips a little under your finger and springs back when you let go. */
fun Modifier.springClick(role: Role = Role.Button, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val still = stillMotion()
    val s by animateFloatAsState(if (pressed && !still) 0.88f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
    this.graphicsLayer { scaleX = s; scaleY = s }.clickable(interactionSource = src, indication = androidx.compose.material3.ripple(), enabled = enabled, role = role, onClick = onClick)
}

/** Just the dip and spring, for things that already have their own click. */
fun Modifier.springPress(src: MutableInteractionSource): Modifier = composed {
    val pressed by src.collectIsPressedAsState()
    val still = stillMotion()
    val s by animateFloatAsState(if (pressed && !still) 0.88f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
    this.graphicsLayer { scaleX = s; scaleY = s }
}

/**
 * The page behind the chat: two soft patches of colour that drift very slowly, tinted by the time
 * of day. Butter in the morning, plain cream at noon, peach at dusk. Dark mode stays plain charcoal.
 */
@Composable
fun AliveSky(modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    if (bg.luminance() < 0.5f) return
    val still = stillMotion()
    val hour = remember { java.time.LocalTime.now().hour }
    val (a, b) = when (hour) {
        in 5..10 -> Color(0xFFF6EBC8) to Color(0xFFF3EEDC)
        in 11..15 -> Color(0xFFF1E6DC) to Color(0xFFF3EFE9)
        in 16..20 -> Color(0xFFF7D9C6) to Color(0xFFF1E2D6)
        else -> Color(0xFFEDE4D8) to Color(0xFFF1EBE2)
    }
    val drift = if (still) 0f else {
        val t = rememberInfiniteTransition(label = "sky")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(24000, easing = LinearEasing), RepeatMode.Reverse), label = "drift").value
    }
    Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val p = drift
        drawRect(Brush.radialGradient(listOf(a.copy(alpha = 0.85f), a.copy(alpha = 0f)),
            center = Offset(w * (0.25f + 0.12f * p), h * (0.38f + 0.06f * p)), radius = w * 0.9f))
        drawRect(Brush.radialGradient(listOf(b.copy(alpha = 0.9f), b.copy(alpha = 0f)),
            center = Offset(w * (0.8f - 0.1f * p), h * (0.65f - 0.08f * p)), radius = w * 1.0f))
    }
}

/**
 * A soft glow in Atlas's mood colour that breathes around the mark, and a thin outer ring that
 * swells and fades with it. Put it before any clip, so it can spill past the mark's edge.
 */
fun Modifier.moodGlow(color: Color): Modifier = composed {
    val still = stillMotion()
    val k = if (still) 0.5f else {
        val t = rememberInfiniteTransition(label = "glow")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "g").value
    }
    this.drawBehind {
        val wave = (sin(k * 2f * PI.toFloat()) + 1f) / 2f
        val r = size.minDimension / 2f
        val big = r * (1.55f + 0.12f * wave)
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.26f - 0.10f * wave), color.copy(alpha = 0f)), center = center, radius = big), radius = big)
        drawCircle(color.copy(alpha = 0.30f - 0.18f * wave), radius = r * (1.14f + 0.08f * wave), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.04f))
    }
}

/**
 * One emoji that moves: plays once, then rests on its last frame. Phones older than Android 9, and
 * Reduce motion, get the plain still emoji.
 */
@Composable
fun AnimatedEmoji(emoji: String, size: Dp, modifier: Modifier = Modifier, loop: Boolean = false, play: Boolean = true) {
    val ctx = LocalContext.current
    val code = Alive.codes[emoji.trim()]
    val still = stillMotion()
    if (code == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { PlainEmoji(emoji, size, modifier); return }
    val drawable by produceState<AnimatedImageDrawable?>(null, code) {
        value = withContext(Dispatchers.IO) {
            runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(ctx.assets, "emoji/$code.webp")) as? AnimatedImageDrawable }.getOrNull()
        }
    }
    val d = drawable
    if (d == null) { PlainEmoji(emoji, size, modifier); return }
    AndroidView(factory = { c -> ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, modifier = modifier.size(size),
        update = { v ->
            if (v.drawable !== d) {
                d.repeatCount = if (loop) AnimatedImageDrawable.REPEAT_INFINITE else 0
                v.setImageDrawable(d)
                if (!still && play) d.start()
            }
        })
}

@Composable
private fun PlainEmoji(emoji: String, size: Dp, modifier: Modifier) {
    val fs = with(LocalDensity.current) { (size * 0.78f).toSp() }
    Box(modifier.size(size), contentAlignment = Alignment.Center) { Text(emoji, fontSize = fs) }
}

/** For call sites that name the spring by its holder: `with(AliveMods) { modifier.spring { ... } }`. */
object AliveMods {
    fun Modifier.spring(onClick: () -> Unit): Modifier = this.springClick(onClick = onClick)
}
