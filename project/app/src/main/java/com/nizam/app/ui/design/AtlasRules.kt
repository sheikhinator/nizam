package com.nizam.app.ui.design

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.ui.theme.AtlasPalette
import com.nizam.app.ui.theme.paletteFor

/**
 * Atlas's design rulebook: one short set of rules every screen Atlas draws follows, so cards, answers and tools
 * all look like they came from the same hand. The same rules go to the AI when it makes a screen for an answer.
 */
object AtlasRules {
    data class Rule(val name: String, val text: String)

    val RULES = listOf(
        Rule("One font, three sizes", "Inter everywhere: a title, body text and small labels. Nothing in between."),
        Rule("Everything lines up", "One left edge per card, 18 dp in. Numbers sit on the right and line up."),
        Rule("Round and soft", "Cards have 28 dp corners and a hairline edge. Buttons and tags are fully round."),
        Rule("One accent", "Terracotta (or the night tone's accent) marks the one thing to look at. Everything else is ink and cream."),
        Rule("Say it plainly", "Short words, sentence case, no jargon, no exclamation marks."),
        Rule("Show, then tell", "A number, a chart or a tool first, one line of words under it."),
        Rule("Calm movement", "Things grow in, never bounce around. Motion shows a change, not decoration."),
    )

    const val PROMPT = """Design rules for any screen you add: titles in sentence case, at most 5 words; labels 1 to 3 words; one idea per block;
numbers short (Rs 12,400, 3 h, 40%); at most one main button; no emojis inside screens; keep text under each picture to one short line."""
}

/** Which day and night tones the cream look uses. The palette itself stays "cream" so nothing else changes. */
object AtlasTone {
    var light by mutableStateOf("cream")
        private set
    var dark by mutableStateOf("cream_night")
        private set
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = c.getSharedPreferences("look", 0)
        light = p.getString("tone_light", "cream") ?: "cream"
        dark = p.getString("tone_dark", "cream_night") ?: "cream_night"
    }

    fun setLight(c: Context, key: String) { light = key; c.getSharedPreferences("look", 0).edit().putString("tone_light", key).apply() }
    fun setDark(c: Context, key: String) { dark = key; c.getSharedPreferences("look", 0).edit().putString("tone_dark", key).apply() }

    /** Swaps the plain cream or charcoal palette for the chosen tone. */
    fun adjust(p: AtlasPalette): AtlasPalette = when (p.key) {
        "cream" -> if (light != "cream") paletteFor(light) else p
        "cream_night" -> if (dark != "cream_night") paletteFor(dark) else p
        else -> p
    }

    val LIGHTS = listOf("cream", "cream_cloud")
    val DARKS = listOf("cream_night", "cream_forest", "cream_midnight", "cream_ink")
}

/** "Look and colours": the rulebook, and the day and night tones, in one sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookSheet(onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
        LookBody(Modifier.navigationBarsPadding())
    }
}

@Composable
fun LookBody(modifier: Modifier = Modifier) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    AtlasTone.load(c)
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Look and colours", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Text("Day", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AtlasTone.LIGHTS.forEach { k -> ToneTile(paletteFor(k), AtlasTone.light == k, Modifier.weight(1f)) { AtlasTone.setLight(c, k) } }
        }
        Text("Night", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AtlasTone.DARKS.forEach { k -> ToneTile(paletteFor(k), AtlasTone.dark == k, Modifier.weight(1f)) { AtlasTone.setDark(c, k) } }
        }
        com.nizam.app.ui.harmony.FontRow()
        Spacer(Modifier.height(4.dp))
        Text("How Atlas draws things", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        AtlasRules.RULES.forEachIndexed { i, r ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(cs.tertiaryContainer), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onTertiaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                    Text(r.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToneTile(p: AtlasPalette, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(18.dp)).border(if (on) 2.dp else 1.dp, if (on) cs.tertiary else cs.outlineVariant, RoundedCornerShape(18.dp))
        .clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().height(64.dp).background(p.surface).padding(10.dp)) {
            Surface(shape = RoundedCornerShape(10.dp), color = p.card, modifier = Modifier.fillMaxWidth().height(28.dp).align(Alignment.BottomStart)) {}
            Box(Modifier.size(12.dp).clip(CircleShape).background(p.accent).align(Alignment.TopEnd))
        }
        Text(p.label, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
    }
}

@Suppress("unused") private val keepColor = Color.Unspecified
