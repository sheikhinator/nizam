package com.nizam.app.ui.harmony

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.feature.genui.GenUiPlus
import com.nizam.app.feature.genui.KeptTools
import com.nizam.app.feature.icon.AtlasGlyphs
import com.nizam.app.ui.style.AtlasBubble
import com.nizam.app.ui.style.MarkState

/**
 * The calm home Sheikh picked (option 3, "List"): his real Atlas mark, a greeting, and plain rows
 * with thin lines like a notebook. No spheres, slabs or floating shapes. Kept calculators follow as rows.
 */
@Composable
fun HomeList(name: String, onAsk: (String) -> Unit) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var kept by remember { mutableStateOf(KeptTools.all(c)) }
    var open by remember { mutableIntStateOf(-1) }
    val hour = remember { java.time.LocalTime.now().hour }
    val hello = when (hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    val accent = Color(AtlasGlyphs.TERRACOTTA)
    val line = cs.outlineVariant.copy(alpha = 0.6f)
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 28.dp, bottom = 12.dp).animateContentSize()) {
        Box(Modifier.size(52.dp).clip(CircleShape)) { AtlasBubble(MarkState.IDLE, 52.dp) }
        Spacer(Modifier.height(18.dp))
        Text(if (name.isBlank()) hello else "$hello, $name", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("What should we sort out first?", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(22.dp))
        val rows = listOf(
            Triple("day", "Plan my day", "Plan my day"),
            Triple("spend", "Spend check", "Show where my money went this month"),
            Triple("focus", "Focus for an hour", "Help me focus for the next hour"),
            Triple("new", "Catch me up", "Catch me up on what changed today"))
        HorizontalDivider(color = line, thickness = 0.8.dp)
        rows.forEach { (k, label, ask) ->
            Row(Modifier.fillMaxWidth().clickable { onAsk(ask) }.padding(vertical = 17.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(22.dp)) { glyph(k, accent) }
                Spacer(Modifier.width(16.dp))
                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Canvas(Modifier.size(14.dp)) { chevron(cs.onSurfaceVariant) }
            }
            HorizontalDivider(color = line, thickness = 0.8.dp)
        }
        kept.forEachIndexed { i, t ->
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == i) -1 else i }.padding(vertical = 17.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(22.dp)) { glyph("tool", accent) }
                    Spacer(Modifier.width(16.dp))
                    Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (open == i) Text("Remove", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(end = 14.dp).clickable { KeptTools.remove(c, t.id); kept = KeptTools.all(c); open = -1 })
                    Text(if (open == i) "Close" else "Open", style = MaterialTheme.typography.labelLarge, color = accent)
                }
                if (open == i) { GenUiPlus.Calc(t.block, t.id, 0); Spacer(Modifier.height(10.dp)) }
                HorizontalDivider(color = line, thickness = 0.8.dp)
            }
        }
    }
}

private fun DrawScope.chevron(col: Color) {
    val w = size.width; val h = size.height; val s = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round)
    drawLine(col, Offset(w * 0.32f, h * 0.15f), Offset(w * 0.68f, h * 0.5f), s.width, StrokeCap.Round)
    drawLine(col, Offset(w * 0.68f, h * 0.5f), Offset(w * 0.32f, h * 0.85f), s.width, StrokeCap.Round)
}

/** Small one-colour line icons, drawn rather than loaded so they stay crisp and light. */
private fun DrawScope.glyph(kind: String, col: Color) {
    val w = size.width; val h = size.height; val sw = 1.7.dp.toPx(); val st = Stroke(sw, cap = StrokeCap.Round)
    when (kind) {
        "day" -> {
            drawRoundRect(col, Offset(w * 0.06f, h * 0.18f), Size(w * 0.88f, h * 0.76f), androidx.compose.ui.geometry.CornerRadius(w * 0.16f), style = st)
            drawLine(col, Offset(w * 0.06f, h * 0.42f), Offset(w * 0.94f, h * 0.42f), sw)
            drawLine(col, Offset(w * 0.3f, h * 0.04f), Offset(w * 0.3f, h * 0.28f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.7f, h * 0.04f), Offset(w * 0.7f, h * 0.28f), sw, StrokeCap.Round)
        }
        "spend" -> {
            drawCircle(col, w * 0.44f, center, style = st)
            drawLine(col, Offset(w * 0.5f, h * 0.24f), Offset(w * 0.5f, h * 0.76f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.34f, h * 0.4f), Offset(w * 0.62f, h * 0.4f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.38f, h * 0.6f), Offset(w * 0.66f, h * 0.6f), sw, StrokeCap.Round)
        }
        "focus" -> { drawCircle(col, w * 0.44f, center, style = st); drawCircle(col, w * 0.16f, center) }
        "new" -> {
            drawRoundRect(col, Offset(w * 0.04f, h * 0.18f), Size(w * 0.92f, h * 0.64f), androidx.compose.ui.geometry.CornerRadius(w * 0.1f), style = st)
            drawLine(col, Offset(w * 0.06f, h * 0.22f), Offset(w * 0.5f, h * 0.54f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.5f, h * 0.54f), Offset(w * 0.94f, h * 0.22f), sw, StrokeCap.Round)
        }
        else -> {
            drawRoundRect(col, Offset(w * 0.14f, h * 0.06f), Size(w * 0.72f, h * 0.88f), androidx.compose.ui.geometry.CornerRadius(w * 0.12f), style = st)
            drawLine(col, Offset(w * 0.3f, h * 0.3f), Offset(w * 0.7f, h * 0.3f), sw, StrokeCap.Round)
            for (r in 0..1) for (k in 0..1) drawCircle(col, w * 0.06f, Offset(w * (0.36f + 0.28f * k), h * (0.56f + 0.2f * r)))
        }
    }
}
