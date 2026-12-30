package com.nizam.app.feature.icon

/** The Korū marks, in the 108-unit space launcher icons use. The launcher XML is made from these same paths. */
object AtlasGlyphs {
    data class Glyph(val key: String, val name: String, val lines: List<String>, val accentLines: List<String>, val accentFills: List<String>, val accentWidth: Float = 3.6f)
    const val CHARCOAL = 0xFF2B2A28
    const val CREAM = 0xFFF6EEE3
    const val TERRACOTTA = 0xFFC96F4A

    val ALL = listOf(
        Glyph("dawn", "Dawn", listOf("M32,62 L76,62", "M41,70 L67,70"), listOf("M42,54 a12,12 0 0,1 24,0"), listOf()),
        Glyph("floating", "Floating", listOf("M54,30 L76,64 L32,64 Z", "M54,30 L60,64"), listOf(), listOf("M41,76 a13,3.2 0 1,0 26,0 a13,3.2 0 1,0 -26,0 Z")),
        Glyph("ring", "Ring", listOf("M54,39 L67,62 L41,62 Z", "M54,39 L58,62"), listOf("M27,54 a27,27 0 1,0 54,0 a27,27 0 1,0 -54,0 Z"), listOf(), 2.6f),
        Glyph("peak", "Peak and star", listOf("M30,72 L54,40 L78,72"), listOf(), listOf("M50,28 a4,4 0 1,0 8,0 a4,4 0 1,0 -8,0 Z")),
        Glyph("layers", "Layers", listOf("M34,47 L54,35 L74,47", "M34,59 L54,47 L74,59"), listOf("M34,71 L54,59 L74,71"), listOf()),
        Glyph("ship", "Ship", listOf("M54,28 L71,66 L54,57 L37,66 Z"), listOf("M54,63 L54,78"), listOf()),
        Glyph("halo", "Halo", listOf("M54,46 L72,76 L36,76 Z", "M54,46 L59,76"), listOf("M40,38 Q54,26 68,38"), listOf()),
    )

    fun find(key: String?): Glyph? = ALL.firstOrNull { it.key == key }
}
