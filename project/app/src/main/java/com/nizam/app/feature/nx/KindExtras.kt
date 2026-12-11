package com.nizam.app.feature.nx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.ui.design.Group
import org.json.JSONObject
import java.time.LocalDate

/**
 * What every log gets beyond its list: a 12-week calendar of the days you logged (so habits and streaks are visible at a glance),
 * and, for any log with a choice field (kind, mood, status, category…), how your entries split across it over the last 90 days.
 */
@Composable
fun LogKindCards(spec: LogSpec, list: List<JSONObject>, modifier: Modifier = Modifier) {
    val m = MaterialTheme.colorScheme
    val tint = spec.hub.tint()
    val today = LocalDate.now()
    val days = remember(list) { list.map { EngineX.dayOf(it, spec) }.groupingBy { it }.eachCount() }
    val start = today.minusDays(7L * 12 - 1).let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }
    val max = (days.values.maxOrNull() ?: 1).coerceAtLeast(1)
    Group(modifier) {
        val last30 = (0..29).count { days.containsKey(today.minusDays(it.toLong())) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Last 12 weeks", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text("$last30 of the last 30 days", fontSize = 12.sp, color = m.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            var d = start
            while (!d.isAfter(today)) {
                val weekStart = d
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in 0 until 7) { val day = weekStart.plusDays(k.toLong()); val n = days[day] ?: 0
                        Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(3.dp)).background(when {
                            day.isAfter(today) -> m.surface.copy(alpha = 0f)
                            n == 0 -> m.surfaceVariant
                            else -> tint.copy(alpha = 0.3f + 0.7f * n / max)
                        })) }
                }
                d = d.plusDays(7)
            }
        }
        // how entries split over a choice field
        val choice = spec.fields.firstOrNull { it.kind == K.CHOICE }
        if (choice != null) {
            val recent = list.filter { !EngineX.dayOf(it, spec).isBefore(today.minusDays(90)) }
            val split = recent.groupingBy { it.optString(choice.key).ifBlank { "—" } }.eachCount().toList().sortedByDescending { it.second }.take(6)
            if (split.size >= 2) {
                Text("${choice.label}, last 90 days", Modifier.padding(top = 14.dp, bottom = 6.dp), fontWeight = FontWeight.SemiBold)
                val top = split.first().second.coerceAtLeast(1)
                split.forEach { (k, n) -> Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(k, Modifier.width(110.dp), fontSize = 13.sp, maxLines = 1)
                    Box(Modifier.weight(1f).height(10.dp)) { Box(Modifier.fillMaxWidth(n / top.toFloat()).height(10.dp).clip(RoundedCornerShape(5.dp)).background(tint.copy(alpha = 0.7f))) }
                    Text("  $n", fontSize = 13.sp, color = m.onSurfaceVariant)
                } }
            }
        }
    }
}

/** A calculator's results side by side as bars, so the sizes compare at a glance. */
@Composable
fun CalcBars(spec: CalcSpec, results: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val vals = results.mapNotNull { (l, v) -> v.replace(Regex("[^0-9.\\-]"), "").toDoubleOrNull()?.takeIf { it > 0 }?.let { l to it } }
    if (vals.size < 2) return
    val max = vals.maxOf { it.second }
    val m = MaterialTheme.colorScheme
    Group(modifier) {
        Text("At a glance", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
        vals.forEachIndexed { i, (l, v) -> Column(Modifier.padding(vertical = 4.dp)) {
            Text(l, fontSize = 12.5.sp, color = m.onSurfaceVariant)
            Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0.02f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp))
                .background(if (i == vals.lastIndex) spec.hub.tint() else spec.hub.tint().copy(alpha = 0.45f)))
        } }
    }
}
