package com.nizam.app.ui.design

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.ui.style.UiStyle
import com.nizam.app.ui.style.UiStyles
import org.json.JSONObject

/** The new Atlas look, shared by every screen and tool when the Atlas style is on. Colours always come from your theme. */
object AtlasLook {
    @Composable fun on(): Boolean = UiStyles.now() == UiStyle.ATLAS
    @Composable fun card(): Color { val c = MaterialTheme.colorScheme; return if (c.background.luminance() > 0.5f) Color.White else c.surfaceVariant }
}

/** The soft colour wash behind Atlas screens, made from the theme's primary, secondary and tertiary colours. */
@Composable
fun AtlasWash(modifier: Modifier = Modifier.fillMaxSize(), strength: Float = 1f) {
    val cs = MaterialTheme.colorScheme
    val light = cs.background.luminance() > 0.5f
    Canvas(modifier) {
        val w = size.width; val h = size.height.coerceAtMost(w * 2.2f); val a = (if (light) 0.26f else 0.15f) * strength
        drawCircle(Brush.radialGradient(listOf(cs.tertiary.copy(alpha = a), Color.Transparent), Offset(w * 0.12f, h * 0.05f), w * 0.75f), w * 0.75f, Offset(w * 0.12f, h * 0.05f))
        drawCircle(Brush.radialGradient(listOf(cs.primary.copy(alpha = a), Color.Transparent), Offset(w * 0.92f, h * 0.1f), w * 0.7f), w * 0.7f, Offset(w * 0.92f, h * 0.1f))
        drawCircle(Brush.radialGradient(listOf(cs.secondary.copy(alpha = a * 0.7f), Color.Transparent), Offset(w * 0.6f, h * 0.32f), w * 0.8f), w * 0.8f, Offset(w * 0.6f, h * 0.32f))
    }
}

/**
 * What you've done across every Atlas tool, so the one Atlas you talk to on the home screen remembers it:
 * answers you got, things you logged, numbers you worked out. Kept on the phone, newest 300.
 */
object AtlasMemory {
    private fun store(c: Context) = JsonStore(c.applicationContext, "atlas_activity")

    fun note(c: Context, tool: String, what: String, route: String = "") {
        runCatching {
            val s = store(c)
            s.add(JSONObject().put("t", System.currentTimeMillis()).put("tool", tool).put("what", what.replace(Regex("[#*_`>]"), "").replace(Regex("\\s+"), " ").trim().take(240)).put("route", route))
            val all = s.all(); if (all.size > 300) s.save(all.sortedBy { it.optLong("t") }.takeLast(300))
        }
    }

    fun recent(c: Context, n: Int = 20): List<JSONObject> = runCatching { store(c).all().sortedBy { it.optLong("t") }.takeLast(n) }.getOrDefault(emptyList())

    /** Plain lines for the assistant: "2 Dec, Budget planner: …". */
    fun recall(c: Context, n: Int = 14): String = recent(c, n).joinToString("\n") {
        val d = java.time.Instant.ofEpochMilli(it.optLong("t")).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        "${d.dayOfMonth} ${d.month.name.take(3).lowercase()}, ${it.optString("tool")}: ${it.optString("what")}" + (it.optString("route").takeIf { r -> r.isNotBlank() }?.let { r -> " (open $r)" } ?: "")
    }
}
