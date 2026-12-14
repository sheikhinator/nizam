package com.nizam.app.ui.design

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * Atlas Cream: a quiet, minimal look. A warm cream page, white cards, ink text and no
 * background art, glass or moving sky. Chats read like a messenger: Atlas writes on the page,
 * your messages sit in soft bubbles.
 */
object Minimal {
    const val KIT = "Atlas Cream"
    val STYLE = Style.S(kit = KIT, corners = "Round", card = "Solid", glass = 0f, bg = "Plain", cornerScale = 0.9f,
        expressive = false, glow = false, nav = "Minimal", tilt = false, art = false, island = false, hubIcons = "Flat", motion = "Calm")

    fun active() = Style.s.kit == KIT

    @Composable
    fun on(): Boolean = Style.s.kit == KIT

    /** Switches an existing install to the cream look once. Every other look stays in Settings. */
    suspend fun applyOnce(c: Context, setPalette: suspend (String) -> Unit) {
        val p = c.getSharedPreferences("look", 0)
        // duet_v1: the charcoal and cream look of the new icons, once more for everyone
        // preview_v1: the look from the Dec 14 preview screens, made the default once for everyone
        if (p.getBoolean("cream_v1", false) && p.getBoolean("duet_v1", false) && p.getBoolean("preview_v1", false)) return
        p.edit().putBoolean("cream_v1", true).putBoolean("duet_v1", true).putBoolean("preview_v1", true).apply()
        Style.load(c)
        Style.set(c, STYLE)
        AmbienceEngine.setOn(c, false)
        setPalette("cream")
    }
}
