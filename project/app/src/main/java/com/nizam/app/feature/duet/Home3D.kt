package com.nizam.app.feature.duet

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nizam.app.feature.genui.GenUiPlus
import com.nizam.app.feature.genui.KeptTools
import com.nizam.app.ui.design.FloatingPebbles
import com.nizam.app.ui.design.Slab3D
import com.nizam.app.ui.design.Sphere3DMark

/**
 * The fresh home: the Atlas mark as a cream sphere, a greeting, three raised tiles to start the day,
 * and any calculators you kept from answers. It shows when the chat is empty or quiet since the morning.
 */
@Composable
fun Home3D(name: String, onAsk: (String) -> Unit) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var kept by remember { mutableStateOf(KeptTools.all(c)) }
    var open by remember { mutableIntStateOf(-1) }
    val hour = remember { java.time.LocalTime.now().hour }
    val hello = when (hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp).animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
            FloatingPebbles(Modifier.matchParentSize())
            Sphere3DMark(diameter = 170.dp)
        }
        Text(if (name.isBlank()) hello else "$hello, $name", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text("What should we sort out first?", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slab3D("Plan my day", accent = true, modifier = Modifier.weight(1f)) { onAsk("Plan my day") }
            Slab3D("Spend check", accent = false, modifier = Modifier.weight(1f)) { onAsk("Show where my money went this month") }
            Slab3D("Focus", accent = false, modifier = Modifier.weight(1f)) { onAsk("Help me focus for the next hour") }
        }
        if (kept.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("Your tools", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp))
            kept.forEachIndexed { i, t ->
                Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerLowest, border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.clickable { open = if (open == i) -1 else i }.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(if (open == i) "Close" else "Open", style = MaterialTheme.typography.labelLarge, color = cs.tertiary)
                            if (open == i) { Spacer(Modifier.width(14.dp))
                                Text("Remove", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                                    modifier = Modifier.clickable { KeptTools.remove(c, t.id); kept = KeptTools.all(c); open = -1 }) }
                        }
                        if (open == i) { Spacer(Modifier.height(10.dp)); GenUiPlus.Calc(t.block, t.id, 0) }
                    }
                }
            }
        }
    }
}
