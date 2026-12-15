@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.nizam.app.ui.harmony

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.R

/**
 * Harmony: one design system for every new look and feature, so they read as one Atlas.
 * Cream paper first, depth only as a light touch, barely any shadow, one ink and one terracotta,
 * one type scale (Inter, or Geist if he picks it). Animations never hold text back: words land at once
 * and only their ink settles.
 */
object Harmony {
    private var loaded = false

    /** Faded words where Atlas is less sure. */
    var honest by mutableStateOf(true)
    /** Old messages step back a little. */
    var readFade by mutableStateOf(true)
    /** Pictures in answers take the cream and ink colours. */
    var duotone by mutableStateOf(true)
    /** The page's light follows the weather outside (from the last weather Atlas already fetched). */
    var weather by mutableStateOf(true)
    /** When he writes in Roman Urdu, Atlas answers in Roman Urdu too. */
    var romanMirror by mutableStateOf(true)

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = c.getSharedPreferences("harmony", 0)
        honest = p.getBoolean("honest", true)
        readFade = p.getBoolean("read_fade", true)
        duotone = p.getBoolean("duotone", true)
        weather = p.getBoolean("weather", true)
        romanMirror = p.getBoolean("roman_mirror", true)
        kept.clear(); kept.addAll(p.getStringSet("kept", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() })
    }

    fun set(c: Context, key: String, v: Boolean) {
        when (key) {
            "honest" -> honest = v
            "read_fade" -> readFade = v
            "duotone" -> duotone = v
            "weather" -> weather = v
            "roman_mirror" -> romanMirror = v
        }
        c.getSharedPreferences("harmony", 0).edit().putBoolean(key, v).apply()
    }

    // ── shared moments between the pieces (all on the one chat screen) ──
    /** Swipe a bubble to answer it: the quoted words wait above the box. */
    var replyTo by mutableStateOf<String?>(null)
    /** Two fingers swiped down anywhere: Atlas slides in. */
    var summon by mutableStateOf(false)
    /** Pinch the chat: zoom out to every day at once. */
    var timeMap by mutableStateOf(false)
    /** The right-hand panel: the glance and the smart collections. */
    var rightPanel by mutableStateOf(false)
    /** A message to scroll to (from the time map, the scrubber or a collection). */
    var jumpTo by mutableStateOf<Long?>(null)
    /** A word tapped in an answer, waiting for what to do with it. */
    var word by mutableStateOf<Pair<String, String>?>(null)
    /** Messages crumbling away (deleted). */
    val crumbling = mutableStateListOf<Long>()
    /** How each answer came about: the steps Atlas took, by message id (this session). */
    val thoughts = mutableStateMapOf<Long, List<String>>()
    /** Receipts torn off and kept. */
    val kept = mutableStateListOf<Long>()

    fun keep(c: Context, id: Long) {
        if (id in kept) return
        kept.add(id)
        c.getSharedPreferences("harmony", 0).edit().putStringSet("kept", kept.map { it.toString() }.toSet()).apply()
    }
}

/** Atlas answers in plain prose here: tap a word to change it, and faded words show where it's less sure. */
val LocalWordTap = staticCompositionLocalOf<((String) -> Unit)?> { null }
val LocalHonest = staticCompositionLocalOf { false }

/** Screen matches your pace: quick taps make motion snappier, slow reading makes it gentler. */
object Pace {
    private val taps = ArrayDeque<Long>()
    @Volatile var k: Float = 1f
        private set

    fun touch() {
        val now = System.currentTimeMillis()
        taps.addLast(now)
        while (taps.size > 8) taps.removeFirst()
        if (taps.size < 4) return
        val gaps = taps.zipWithNext { a, b -> b - a }.filter { it in 1..4000 }
        if (gaps.isEmpty()) return
        val g = gaps.average()
        k = when { g < 320 -> 0.65f; g < 700 -> 0.85f; g > 1800 -> 1.15f; else -> 1f }
    }

    /** A spring's stiffness at this pace (faster pace, stiffer spring). */
    fun stiffness(base: Float): Float = base / (k * k)
    fun ms(base: Int): Int = (base * k).toInt().coerceAtLeast(60)
}

/** Geist, the second typeface he can pick; Caveat, Atlas's handwriting for notes in the margin. */
val GeistFamily = FontFamily(
    Font(R.font.geist, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.geist, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.geist, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.geist, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.geist, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800)))
)

val HandFamily = FontFamily(
    Font(R.font.caveat, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.caveat, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700)))
)

/** Letterpress: a heading pressed lightly into the paper (a hairline of light under it; above it at night). */
@Composable
fun letterpress(style: TextStyle): TextStyle {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return style.copy(shadow = Shadow(color = if (dark) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.95f),
        offset = Offset(0f, if (dark) -1.4f else 1.6f), blurRadius = 0.6f))
}

/** Duotone: a picture redrawn in the page's ink and cream, mixed gently with its own colours. */
@Composable
fun duotone(): ColorFilter? {
    if (!Harmony.duotone) return null
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    val lo = if (dark) cs.background else cs.onSurface
    val hi = if (dark) cs.onSurface else cs.background
    val mix = 0.55f
    fun row(l: Float, h: Float, i: Int): FloatArray {
        val d = h - l
        val r = floatArrayOf(0.299f * d, 0.587f * d, 0.114f * d, 0f, l * 255f)
        // blend with the identity row so the picture keeps a little of itself
        return FloatArray(5) { j -> mix * r[j] + (1 - mix) * (if (j == i) 1f else 0f) }
    }
    val m = row(lo.red, hi.red, 0) + row(lo.green, hi.green, 1) + row(lo.blue, hi.blue, 2) + floatArrayOf(0f, 0f, 0f, 1f, 0f)
    return ColorFilter.colorMatrix(ColorMatrix(m))
}

/**
 * The one card surface: cream clay toned right down (a whisper of shadow) and edge light (a hairline
 * of light along the top edge, fading down the sides). Used by cards, receipts and the composer.
 */
fun Modifier.creamEdge(shape: Shape, lift: Boolean = true): Modifier = composed {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val light = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.95f)
    (if (lift && !dark) Modifier.shadow(1.5.dp, shape, clip = false, ambientColor = Color(0x14000000), spotColor = Color(0x1A3A2A1A)) else Modifier)
        .then(this)
        .border(1.dp, Brush.verticalGradient(0f to light, 0.45f to light.copy(alpha = 0f)), shape)
}

/** Honest type: the words where Atlas hedges, and the rest of that clause, in a lighter shade. */
object Honest {
    private val HEDGE = Regex("(?i)\\b(maybe|perhaps|probably|possibly|likely|roughly|approximately|i think|i believe|i guess|i'm not sure|not sure|might|could be|seems?|i'm fairly sure|usually|around (?=\\d)|about (?=\\d)|shayad|lagta hai)")

    fun count(text: String): Int = HEDGE.findAll(text).count()

    fun mark(a: AnnotatedString, faded: Color): AnnotatedString {
        val t = a.text
        val hits = HEDGE.findAll(t).toList()
        if (hits.isEmpty()) return a
        return buildAnnotatedString {
            append(a)
            hits.forEach { m ->
                val start = m.range.first
                var end = t.indexOfAny(charArrayOf('.', ',', ';', '!', '?', '\n', ':'), m.range.last + 1)
                if (end < 0) end = t.length
                end = minOf(end, start + 80)
                if (end > start) addStyle(SpanStyle(color = faded), start, end)
            }
        }
    }
}

/** Roman Urdu: Urdu written in English letters, the way he texts. */
object RomanUrdu {
    private val W = setOf("hai", "hain", "kya", "kyun", "kyu", "nahi", "nahin", "mein", "mujhe", "mujhay", "tum", "aap", "ap", "karo", "karna", "kar", "hoga",
        "ka", "ki", "ke", "ko", "yaar", "acha", "achha", "theek", "thik", "kal", "aaj", "bhai", "bata", "batao", "chahiye", "sab", "kuch", "kaise", "kaisa",
        "abhi", "phir", "wala", "wali", "bohat", "bahut", "zyada", "hun", "hoon", "raha", "rahi", "gaya", "gayi", "yeh", "ye", "woh", "wo", "jaldi", "sahi",
        "matlab", "mera", "meri", "tera", "teri", "apna", "kab", "kahan", "kitna", "kitne", "lekin", "aur", "bhi", "na", "haan", "jee", "ji", "dekho", "chalo")

    fun looks(t: String): Boolean {
        val ws = t.lowercase().split(Regex("[^a-z']+")).filter { it.isNotBlank() }
        if (ws.size < 2) return false
        val n = ws.count { it in W }
        return n >= 2 && n * 3 >= ws.size
    }

    const val NOTE = "He wrote in Roman Urdu. Answer in Roman Urdu too (Urdu in English letters, the way Pakistanis text), short and natural."
}

/**
 * Brain sized to the question: a quick question goes to the quickest models first, a big one (why, plan,
 * compare, write, code, long) to the stronger ones first. Both still race for the first word, so replies stay instant.
 */
object BrainSize {
    @Volatile var lastAsk: String = ""
    private val BIG = Regex("(?i)\\b(why|explain|compare|plan|strategy|analy[sz]e|design|write|draft|code|debug|essay|research|pros and cons|step by step|in detail|detailed|reason|calculate|forecast|review|summari[sz]e)\\b")

    fun big(q: String): Boolean = q.length > 220 || q.count { it == '\n' } >= 2 || BIG.containsMatchIn(q)

    /** Small, fast models by their names. */
    fun light(model: String): Boolean {
        val m = model.lowercase()
        return listOf("lite", "mini", "8b", "instant", "small", "nano", "haiku", "20b", "1b", "3b", "7b", "free").any { it in m }
    }

    /** Reorders the endpoints for the question; the order inside each group (their health) stays. */
    fun <E> order(list: List<E>, model: (E) -> String): List<E> {
        val q = lastAsk
        if (q.isBlank() || list.size < 2) return list
        val wantBig = big(q)
        return list.sortedBy { e -> val l = light(model(e)); if (wantBig) (if (l) 1 else 0) else (if (l) 0 else 1) }
    }
}
