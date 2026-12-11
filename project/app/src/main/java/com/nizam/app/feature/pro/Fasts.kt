package com.nizam.app.feature.pro

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.feature.omni.O
import com.nizam.app.feature.rune.RuneChip
import com.nizam.app.ui.design.AtlasScreen
import com.nizam.app.ui.design.Hub
import com.nizam.app.ui.design.rememberWorkScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField

/**
 * Fasts: log a fast in one tap, see this year's count, qaza fasts left (shared with the Qaza tracker), the next sunnah fasts
 * worked out from the Hijri calendar, and a sehri/iftar health plan. Replaces Fasting log, Fasting health plan and
 * Fasting-Day Hydration, keeping the Fasting log's saved entries (same store).
 */
object Fasts {
    val KINDS = listOf("Ramadan", "Qaza", "Monday/Thursday", "White days", "Arafah", "Ashura", "Shawwal six", "Other nafl")
    fun store(c: Context) = JsonStore(c.applicationContext, "nxlog_fasting")
    private fun qaza(c: Context) = c.getSharedPreferences("qaza", 0)
    fun qazaLeft(c: Context) = qaza(c).getInt("Roza", 0)

    fun log(c: Context, kind: String, day: LocalDate = LocalDate.now(), note: String = "") {
        store(c).add(JSONObject().put("kind", kind).put("d", day.toString()).put("note", note))
        com.nizam.app.ui.design.AtlasMemory.note(c, "Fasts", "fasted ($kind) on $day", "nx/fasts")
        if (kind == "Qaza") { val q = qaza(c); if (q.getInt("Roza", 0) > 0) q.edit().putInt("Roza", q.getInt("Roza", 0) - 1).putInt("made", q.getInt("made", 0) + 1).apply() }
    }
    fun unlog(c: Context, o: JSONObject) {
        store(c).remove(o.optString("id"))
        if (o.optString("kind") == "Qaza") { val q = qaza(c); q.edit().putInt("Roza", q.getInt("Roza", 0) + 1).putInt("made", (q.getInt("made", 0) - 1).coerceAtLeast(0)).apply() }
    }

    private fun hijri(d: LocalDate) = runCatching { HijrahDate.from(d) }.getOrNull()
    /** What sunnah or obligatory fast falls on [d], if any. */
    fun kindOn(d: LocalDate): String? {
        val h = hijri(d)
        val month = h?.get(ChronoField.MONTH_OF_YEAR); val day = h?.get(ChronoField.DAY_OF_MONTH)
        return when {
            month == 9 -> "Ramadan"
            month == 10 && day == 1 -> null // Eid al-Fitr: no fasting
            month == 12 && day == 9 -> "Arafah"
            month == 12 && day in 10..13 -> null // Eid al-Adha and tashreeq days
            month == 1 && (day == 9 || day == 10) -> "Ashura"
            day in 13..15 -> "White days"
            month == 10 && day in 2..30 -> "Shawwal six"
            d.dayOfWeek == DayOfWeek.MONDAY || d.dayOfWeek == DayOfWeek.THURSDAY -> "Monday/Thursday"
            else -> null
        }
    }
    fun upcoming(n: Int = 6): List<Pair<LocalDate, String>> =
        generateSequence(LocalDate.now().plusDays(1)) { it.plusDays(1) }.take(60).mapNotNull { d -> kindOn(d)?.let { d to it } }.take(n).toList()
}

@Composable
fun FastsScreen() {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    val scope = rememberWorkScope()
    var tick by remember { mutableStateOf(0) }
    val all = remember(tick) { Fasts.store(c).all().sortedByDescending { it.optString("d") } }
    val year = LocalDate.now().year.toString()
    val thisYear = all.count { it.optString("d").startsWith(year) }
    val today = LocalDate.now().toString()
    val todays = all.firstOrNull { it.optString("d") == today }
    val suggested = remember { Fasts.kindOn(LocalDate.now()) }
    var kind by remember { mutableStateOf(suggested ?: "Other nafl") }
    val upcoming = remember { Fasts.upcoming() }
    var goal by remember { mutableStateOf("Stay energetic") }
    var day by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    AtlasScreen(title = "Fasts", subtitle = "Log fasts, see qaza left, and the next sunnah fasts from the Hijri calendar.", hub = Hub.Deen) {
        item("stats") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("This year", "$thisYear", m.primary, Modifier.weight(1f))
                Stat("Qaza left", "${Fasts.qazaLeft(c)}", if (Fasts.qazaLeft(c) > 0) m.tertiary else m.primary, Modifier.weight(1f))
                Stat("Qaza made up", "${all.count { it.optString("kind") == "Qaza" }}", m.secondary, Modifier.weight(1f))
            }
        }
        item("today") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Today" + (suggested?.let { " · a $it fast day" } ?: ""), fontWeight = FontWeight.SemiBold)
                if (todays != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("You're fasting today (${todays.optString("kind")}). May Allah accept.", Modifier.weight(1f), color = m.primary)
                    TextButton({ Fasts.unlog(c, todays); tick++ }) { Text("Undo") }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Fasts.KINDS.take(4).forEach { RuneChip(it, kind == it) { kind = it } } }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Fasts.KINDS.drop(4).forEach { RuneChip(it, kind == it) { kind = it } } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ Fasts.log(c, kind); tick++ }) { Text("I'm fasting today") }
                        OutlinedButton({ Fasts.log(c, kind, LocalDate.now().minusDays(1)); tick++ }) { Text("Log yesterday") }
                    }
                }
            }
        }
        if (upcoming.isNotEmpty()) item("next") {
            Card2 { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Coming up", fontWeight = FontWeight.SemiBold)
                upcoming.forEach { (d, k) -> Row { Text(d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }.take(3) + " " + d.dayOfMonth + " " + d.month.name.lowercase().replaceFirstChar { it.uppercase() }.take(3), Modifier.weight(1f)); Text(k, color = m.primary) } }
                Text("Hijri dates can be a day off from your local moon sighting.", fontSize = 12.sp, color = m.onSurfaceVariant)
            } }
        }
        item("plan") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sehri, iftar and water plan", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Stay energetic", "Lose weight", "Diabetic-friendly").forEach { RuneChip(it, goal == it) { goal = it } } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Build muscle", "Exam season", "Hot weather").forEach { RuneChip(it, goal == it) { goal = it } } }
                OutlinedTextField(day, { day = it }, Modifier.fillMaxWidth(), label = { Text("Your day (office 9-5, gym after taraweeh, foods you like)") }, minLines = 2)
                Button({ busy = true; scope.launch {
                    plan = runCatching { O.ai(c, "Make a fasting-day plan. Goal: $goal. My day: ${day.ifBlank { "normal office day" }}. Give: sehri (what and how much), iftar in two stages, water schedule between iftar and sehri (aim 2-2.5 litres in glasses at set times), when to exercise, and 3 things to avoid. Pakistani food, short and practical.",
                        "You are a practical nutrition coach who knows Ramadan. Concrete, short, no medical claims; tell diabetics and anyone on medicine to check with their doctor.", 900) }.getOrElse { "Couldn't reach your AI provider: ${it.message}" }
                    busy = false } }, enabled = !busy) { Text(if (busy) "Planning…" else "Make my plan") }
                if (plan.isNotBlank()) Card2 { Text(plan, fontSize = 14.sp) }
            }
        }
        if (all.isNotEmpty()) item("histh") { Text("History", Modifier.padding(start = 16.dp), fontWeight = FontWeight.SemiBold) }
        all.take(60).forEach { o -> item("f" + o.optString("id")) { Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(o.optString("kind"), fontWeight = FontWeight.Medium); Text(o.optString("d") + (o.optString("note").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), fontSize = 12.sp, color = m.onSurfaceVariant) }
            TextButton({ Fasts.unlog(c, o); tick++ }) { Text("✕") }
        } } } }
        item("end") { Spacer(Modifier.height(90.dp)) }
    }
}
