package com.nizam.app.ui.harmony

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import com.nizam.app.ui.design.Motion

/**
 * The one background behind the chat: cream paper with a fine grain, and two soft patches of colour
 * that drift very slowly (aurora, toned right down). Their tint follows the time of day and the
 * weather Atlas last read. No light rays or beams, by his word. Night is plain ink with grain.
 */
@Composable
fun PaperBackdrop(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bg = MaterialTheme.colorScheme.background
    val dark = bg.luminance() < 0.5f
    val still = Motion.still
    val hour = remember { java.time.LocalTime.now().hour }
    val sky = remember { if (Harmony.weather) ctx.getSharedPreferences("ambience", 0).getString("w", null) else null }
    val (a, b) = if (dark) Color(0xFF2A2F3D) to Color(0xFF2C2620) else when (sky) {
        "rain", "storm" -> Color(0xFFE4E3DD) to Color(0xFFE9E6DF)
        "cloudy", "fog" -> Color(0xFFEDE9E1) to Color(0xFFF0ECE4)
        "snow" -> Color(0xFFF1F1EE) to Color(0xFFF4F2EC)
        else -> when (hour) {
            in 5..10 -> Color(0xFFF6EBC8) to Color(0xFFF3EEDC)
            in 11..15 -> Color(0xFFF1E6DC) to Color(0xFFF3EFE9)
            in 16..20 -> Color(0xFFF7D9C6) to Color(0xFFF1E2D6)
            else -> Color(0xFFEDE4D8) to Color(0xFFF1EBE2)
        }
    }
    val drift = if (still) 0f else {
        val t = rememberInfiniteTransition(label = "paper")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse), label = "drift").value
    }
    val grain = remember(dark) { grainTile(dark) }
    val brush = remember(grain) { ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)) }
    Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val p = drift
        val strength = if (dark) 0.55f else 0.85f
        drawRect(Brush.radialGradient(listOf(a.copy(alpha = strength), a.copy(alpha = 0f)),
            center = Offset(w * (0.25f + 0.12f * p), h * (0.36f + 0.06f * p)), radius = w * 0.9f))
        drawRect(Brush.radialGradient(listOf(b.copy(alpha = strength), b.copy(alpha = 0f)),
            center = Offset(w * (0.8f - 0.1f * p), h * (0.66f - 0.08f * p)), radius = w * 1.0f))
        drawRect(brush, alpha = if (dark) 0.22f else 0.38f)
    }
}

/** A small tile of paper fibres and specks, drawn once and repeated. */
private fun grainTile(dark: Boolean): ImageBitmap {
    val n = 128
    val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
    val r = java.util.Random(7)
    for (y in 0 until n) for (x in 0 until n) {
        val v = r.nextInt(100)
        val a = when { v < 4 -> 110; v < 20 -> 48; else -> 0 }
        val c = if (dark) 255 else if (r.nextBoolean()) 60 else 120
        bmp.setPixel(x, y, android.graphics.Color.argb(a, c, c - 10, c - 20))
    }
    return bmp.asImageBitmap()
}

/** Edge light while Atlas works: the four edges of the screen breathe a faint terracotta, then go. */
@Composable
fun EdgeGlow(active: Boolean, modifier: Modifier = Modifier) {
    if (!active) return
    val tint = MaterialTheme.colorScheme.tertiary
    val k = if (Motion.still) 0.5f else {
        val t = rememberInfiniteTransition(label = "edge")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse), label = "e").value
    }
    Canvas(modifier.fillMaxSize()) {
        val e = size.minDimension * 0.06f
        val c = tint.copy(alpha = 0.10f + 0.10f * k)
        drawRect(Brush.verticalGradient(listOf(c, Color.Transparent), startY = 0f, endY = e))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, c), startY = size.height - e, endY = size.height))
        drawRect(Brush.horizontalGradient(listOf(c, Color.Transparent), startX = 0f, endX = e))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c), startX = size.width - e, endX = size.width))
    }
}
