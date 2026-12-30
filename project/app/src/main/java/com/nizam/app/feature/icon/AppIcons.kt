package com.nizam.app.feature.icon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Launcher icon variants, the way Telegram and Meta's apps do it: one activity-alias per look, and
 * exactly one enabled at a time. The shape never changes — only its colour.
 *
 * Android removes and re-adds the launcher entry when this switches, so the icon can take a few
 * seconds to update, and some launchers need a moment or a restart.
 */
data class IconVariant(val key: String, val name: String, val ink: Long, val background: Long, val shape: String = "diamond")

object AppIcons {
    val VARIANTS = listOf(
        // The Korū marks: charcoal badge, cream lines, a terracotta touch. Dawn is the default icon (Ship was, before the rename).
        IconVariant("default", "Dawn", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "dawn"),
        IconVariant("ship", "Ship", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "ship"),
        IconVariant("floating", "Floating", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "floating"),
        IconVariant("ring", "Ring", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "ring"),
        IconVariant("peak", "Peak and star", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "peak"),
        IconVariant("layers", "Layers", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "layers"),
        IconVariant("halo", "Halo", AtlasGlyphs.CREAM, AtlasGlyphs.CHARCOAL, "halo"),
        // the first diamond, kept
        IconVariant("classic", "Original", 0xFFE0603A, 0xFF0B0F1A),
        IconVariant("gold", "Gold", 0xFFD4A24C, 0xFF141008),
        IconVariant("crimson", "Crimson", 0xFFD7263D, 0xFF12060A),
        IconVariant("mono", "Monochrome", 0xFFEDEFF5, 0xFF0B0F1A),
        IconVariant("emerald", "Emerald", 0xFF4FC3A1, 0xFF06140F),
        IconVariant("ivory", "Ivory", 0xFF1A1814, 0xFFF3EEE2),
        IconVariant("violet", "Violet", 0xFF9B8CD6, 0xFF0E0A18)
    )

    /** Presets plus every generated ink × background combo. */
    val ALL: List<IconVariant> get() = VARIANTS + IconCombos.VARIANTS

    private fun alias(c: Context, key: String) =
        ComponentName(c, "com.nizam.app.IconAlias" + key.replaceFirstChar { it.uppercase() })

    /**
     * Earlier builds put the default icon on MainActivity itself, so picking another icon switched
     * MainActivity off and every "open Atlas" (the live pill, notifications, shortcuts) crashed.
     * Turn it back on and re-apply the chosen icon once.
     */
    fun repair(c: Context) {
        val p = c.getSharedPreferences("icon", 0)
        if (p.getBoolean("fix_main_v1", false)) return
        runCatching {
            c.packageManager.setComponentEnabledSetting(ComponentName(c, "com.nizam.app.MainActivity"),
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            apply(c, current(c))
        }
        p.edit().putBoolean("fix_main_v1", true).apply()
    }

    fun current(c: Context) = c.getSharedPreferences("icon", 0).getString("variant", "default")!!

    /** The marks, in the order they're shown. */
    val MARKS: List<IconVariant> get() = VARIANTS.filter { it.shape != "diamond" }.sortedBy { listOf("dawn", "floating", "ring", "peak", "layers", "ship", "halo").indexOf(it.shape) }

    /** The mark Atlas draws for itself in the app: the home-screen one, or Dawn when the icon is a coloured diamond. */
    fun shape(c: Context): String = find(current(c))?.shape?.takeIf { it != "diamond" } ?: "dawn"

    private val SHAPE_WORDS = mapOf(
        "dawn" to "default", "sun" to "default", "sunrise" to "default", "horizon" to "default",
        "ship" to "ship", "arrow" to "ship", "rocket" to "ship", "floating" to "floating", "float" to "floating", "shadow" to "floating",
        "ring" to "ring", "circle" to "ring", "peak" to "peak", "star" to "peak", "mountain" to "peak", "layers" to "layers",
        "layer" to "layers", "stack" to "layers", "chevrons" to "layers", "halo" to "halo", "arc" to "halo",
        "original" to "classic", "classic" to "classic", "diamond" to "classic", "old" to "classic")

    fun find(key: String): IconVariant? = ALL.firstOrNull { it.key == key }

    /** Enables the chosen alias and disables the rest — leaving none enabled would hide Atlas entirely. */
    fun apply(c: Context, key: String): Boolean {
        val chosen = find(key) ?: return false
        val pm = c.packageManager
        runCatching {
            pm.setComponentEnabledSetting(alias(c, chosen.key),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        }.onFailure { return false }
        // switching the old icon off while Atlas is open closes Atlas (Android drops the window of a switched-off launcher entry);
        // so the old one goes off when you leave Atlas, in settle()
        c.getSharedPreferences("icon", 0).edit().putString("variant", chosen.key).putBoolean("settle", true).apply()
        return true
    }

    /** Turns off every icon but the chosen one. Called when Atlas goes to the background. */
    fun settle(c: Context) {
        val p = c.getSharedPreferences("icon", 0)
        if (!p.getBoolean("settle", false)) return
        val chosen = find(current(c)) ?: return
        val pm = c.packageManager
        runCatching {
            ALL.filter { it.key != chosen.key }.forEach {
                // skip ones already off: 80+ package-manager writes per switch is needlessly slow
                val component = alias(c, it.key)
                val state = pm.getComponentEnabledSetting(component)
                val on = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && it.key == "default")
                if (on) pm.setComponentEnabledSetting(component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }
        p.edit().putBoolean("settle", false).apply()
    }

    // Colour words → ink / background keys. Order in the sentence decides the role: the first colour
    // is the mark, the second the background ("gold on black", "red and black").
    private val INK_WORDS = linkedMapOf(
        "coral" to "coral", "original" to "coral", "gold" to "gold", "yellow" to "gold", "amber" to "gold",
        "crimson" to "crimson", "red" to "crimson", "blood" to "crimson", "white" to "white",
        "emerald" to "emerald", "green" to "emerald", "violet" to "violet", "purple" to "violet",
        "sky" to "sky", "blue" to "sky", "teal" to "teal", "cyan" to "teal", "turquoise" to "teal",
        "rose" to "rose", "pink" to "rose", "orange" to "orange", "lime" to "lime", "silver" to "silver",
        "grey" to "silver", "gray" to "silver", "black" to "black", "navy" to "navy"
    )
    private val BG_WORDS = linkedMapOf(
        "midnight" to "midnight", "black" to "black", "dark" to "black", "charcoal" to "charcoal",
        "grey" to "charcoal", "gray" to "charcoal", "navy" to "navy", "blue" to "navy", "wine" to "wine",
        "red" to "wine", "maroon" to "wine", "burgundy" to "wine", "forest" to "forest", "green" to "forest",
        "cream" to "cream", "ivory" to "cream", "beige" to "cream", "white" to "white", "light" to "cream"
    )

    /** Matches a spoken description to a variant: "make the icon gold", "red and black", "gold on navy". */
    fun match(text: String): IconVariant? {
        val t = text.lowercase()
        Regex("[a-z]+").findAll(t).map { it.value }.firstNotNullOfOrNull { SHAPE_WORDS[it] }?.let { k -> find(k)?.let { return it } }
        ALL.firstOrNull { t.trim() == it.key || t.trim() == it.name.lowercase() }?.let { return it }
        // Colour words in the order they appear
        val words = Regex("[a-z]+").findAll(t).map { it.value }
            .filter { it in INK_WORDS || it in BG_WORDS }.distinct().toList()
        if (words.size >= 2) {
            val ink = INK_WORDS[words[0]]
            val bg = BG_WORDS[words[1]]
            if (ink != null && bg != null) {
                find(IconCombos.key(ink, bg))?.let { return it }
                // unreadable pairing — try it the other way round ("black and gold" → gold on black)
                val ink2 = INK_WORDS[words[1]]; val bg2 = BG_WORDS[words[0]]
                if (ink2 != null && bg2 != null) find(IconCombos.key(ink2, bg2))?.let { return it }
            }
        }
        return VARIANTS.firstOrNull { Regex("\\b" + Regex.escape(it.key) + "\\b").containsMatchIn(t) || Regex("\\b" + Regex.escape(it.name.lowercase()) + "\\b").containsMatchIn(t) }
            ?: when {
                t.contains("red") || t.contains("blood") -> VARIANTS.first { it.key == "crimson" }
                t.contains("black") && t.contains("white") -> VARIANTS.first { it.key == "mono" }
                t.contains("green") -> VARIANTS.first { it.key == "emerald" }
                t.contains("purple") -> VARIANTS.first { it.key == "violet" }
                t.contains("white") || t.contains("light") || t.contains("cream") -> VARIANTS.first { it.key == "ivory" }
                t.contains("yellow") || t.contains("amber") -> VARIANTS.first { it.key == "gold" }
                t.contains("reset") || t.contains("default") -> VARIANTS.first { it.key == "default" }
                else -> words.firstOrNull()?.let { w -> INK_WORDS[w]?.let { find(IconCombos.key(it, "midnight")) } }
            }
    }
}
