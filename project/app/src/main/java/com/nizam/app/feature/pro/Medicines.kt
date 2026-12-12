package com.nizam.app.feature.pro

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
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
import java.time.LocalDate

/**
 * Medicines: your list, today's doses to tick off, stock that counts itself down, refill warnings, adherence and streaks,
 * and questions for your pharmacist. Replaces Medicines, Medicine adherence and Medicine Buddy, keeping their saved entries
 * (it reads the same two stores).
 */
object Meds {
    fun list(c: Context) = JsonStore(c.applicationContext, "nxlog_meds")
    fun doses(c: Context) = JsonStore(c.applicationContext, "nxlog_adherence")

    val WHEN = listOf("Morning", "Noon", "Evening", "Night", "Morning & night", "Three times", "As needed")
    /** Dose slots for a schedule. "As needed" has none. */
    fun slots(w: String): List<String> = when (w) {
        "Morning & night" -> listOf("Morning", "Night")
        "Three times" -> listOf("Morning", "Evening", "Night")
        "As needed" -> emptyList()
        "Morning", "Noon", "Evening", "Night" -> listOf(w)
        else -> listOf("Morning")
    }
    fun perDay(o: JSONObject) = maxOf(1.0, num(o.optString("perday")).takeIf { it > 0 } ?: slots(o.optString("when")).size.toDouble())
    fun daysLeft(o: JSONObject): Int? = o.optString("stock").takeIf { it.isNotBlank() }?.let { (num(it) / perDay(o)).toInt() }

    fun status(c: Context, med: String, slot: String, day: LocalDate = LocalDate.now()): JSONObject? =
        doses(c).all().lastOrNull { it.optString("med").equals(med, true) && it.optString("dose") == slot && it.optString("d") == day.toString() }

    fun mark(c: Context, med: JSONObject, slot: String, st: String) {
        val name = med.optString("name")
        val prev = status(c, name, slot)
        if (prev != null) doses(c).remove(prev.optString("id"))
        doses(c).add(JSONObject().put("med", name).put("dose", slot).put("st", st).put("d", LocalDate.now().toString()))
        com.nizam.app.ui.design.AtlasMemory.note(c, "Medicines", "${st.lowercase()} $name ($slot)", "nx/medicines")
        // stock counts down when a dose is taken (and back up if a "taken" is undone or changed)
        if (med.optString("stock").isNotBlank()) {
            val delta = (if (st == "Taken") -1 else 0) + (if (prev?.optString("st") == "Taken") 1 else 0)
            if (delta != 0) list(c).update(med.optString("id")) { it.put("stock", (num(it.optString("stock")) + delta).coerceAtLeast(0.0).toInt().toString()) }
        }
    }

    /** Share of scheduled doses taken over the last [days] days, and the current streak of fully-taken days. */
    fun adherence(c: Context, days: Int = 7): Pair<Int?, Int> {
        val meds = list(c).all().filter { slots(it.optString("when")).isNotEmpty() }
        if (meds.isEmpty()) return null to 0
        val log = doses(c).all()
        fun taken(d: LocalDate) = meds.sumOf { m -> slots(m.optString("when")).count { s -> log.any { it.optString("med").equals(m.optString("name"), true) && it.optString("dose") == s && it.optString("d") == d.toString() && it.optString("st") != "Missed" } } }
        val due = meds.sumOf { slots(it.optString("when")).size }
        val window = (1..days).map { LocalDate.now().minusDays(it.toLong()) }
        val pct = window.sumOf { taken(it) } * 100 / (due * days)
        var streak = 0; var d = LocalDate.now()
        if (taken(d) < due) d = d.minusDays(1)
        while (streak < 365 && taken(d) >= due) { streak++; d = d.minusDays(1) }
        return pct to streak
    }

    /** One line for Atlas and the home screen. */
    fun digest(c: Context): String? {
        val meds = list(c).all(); if (meds.isEmpty()) return null
        val open = meds.sumOf { m -> Meds.slots(m.optString("when")).count { s -> status(c, m.optString("name"), s) == null } }
        val low = meds.filter { (daysLeft(it) ?: 99) <= 5 }.map { it.optString("name") }
        val (pct, _) = adherence(c)
        return "Medicines: ${meds.size} tracked, $open doses still to take today" + (pct?.let { ", $it% taken last 7 days" } ?: "") + (if (low.isNotEmpty()) ", refill soon: ${low.joinToString()}" else "")
    }
}

@Composable
fun MedicinesScreen() {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    val scope = rememberWorkScope()
    var tick by remember { mutableStateOf(0) }
    val meds = remember(tick) { Meds.list(c).all() }
    val (pct, streak) = remember(tick) { Meds.adherence(c) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val slotsToday = remember(tick) { meds.flatMap { med -> Meds.slots(med.optString("when")).map { med to it } }.sortedBy { listOf("Morning", "Noon", "Evening", "Night").indexOf(it.second) } }
    val leftToday = slotsToday.count { (med, s) -> Meds.status(c, med.optString("name"), s) == null }

    AtlasScreen(title = "Medicines", subtitle = "Today's doses, stock that counts down, refills and how well you're keeping up.", hub = Hub.Health) {
        item("stats") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Left today", if (slotsToday.isEmpty()) "–" else "$leftToday of ${slotsToday.size}", if (leftToday == 0) m.primary else m.tertiary, Modifier.weight(1f))
                Stat("Last 7 days", pct?.let { "$it%" } ?: "–", m.primary, Modifier.weight(1f))
                Stat("Full days", if (streak > 0) "$streak in a row" else "–", m.secondary, Modifier.weight(1f))
            }
        }
        val low = meds.filter { (Meds.daysLeft(it) ?: 99) <= 5 }
        if (low.isNotEmpty()) item("low") { Card2 { Text("Refill soon: " + low.joinToString { "${it.optString("name")} (${Meds.daysLeft(it)} day${if (Meds.daysLeft(it) == 1) "" else "s"} left)" }, color = m.error, fontWeight = FontWeight.Medium) } }

        item("todayh") { Text("Today", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), fontWeight = FontWeight.SemiBold) }
        if (slotsToday.isEmpty()) item("none") { Text(if (meds.isEmpty()) "Add your first medicine below." else "Nothing scheduled today; as-needed medicines are listed below.", Modifier.padding(horizontal = 16.dp), color = m.onSurfaceVariant) }
        slotsToday.forEach { (med, s) ->
            item("t" + med.optString("id") + s) {
                val st = Meds.status(c, med.optString("name"), s)?.optString("st")
                Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${med.optString("name")} ${med.optString("dose")}", fontWeight = FontWeight.Medium)
                        Text(s + (med.optString("for").takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + (st?.let { " · $it" } ?: ""), fontSize = 12.sp, color = if (st == "Missed") m.error else m.onSurfaceVariant)
                    }
                    if (st == null) {
                        TextButton({ Meds.mark(c, med, s, "Missed"); tick++ }) { Text("Skip") }
                        Button({ Meds.mark(c, med, s, "Taken"); tick++ }) { Text("Taken") }
                    } else TextButton({ Meds.doses(c).all().filter { it.optString("med").equals(med.optString("name"), true) && it.optString("dose") == s && it.optString("d") == LocalDate.now().toString() }
                        .forEach { Meds.doses(c).remove(it.optString("id")); if (it.optString("st") == "Taken" && med.optString("stock").isNotBlank()) Meds.list(c).update(med.optString("id")) { o -> o.put("stock", (num(o.optString("stock")) + 1).toInt().toString()) } }; tick++ }) { Text("Undo") }
                } }
            }
        }

        item("allh") { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your medicines", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); TextButton({ adding = true; editing = null }) { Text("+ Add") } } }
        if (adding || editing != null) item("form") { MedForm(editing) { tick++; adding = false; editing = null } }
        meds.forEach { med -> item("m" + med.optString("id")) { Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${med.optString("name")} ${med.optString("dose")}", fontWeight = FontWeight.Medium)
                Text(listOfNotNull(med.optString("when"), med.optString("for").takeIf { it.isNotBlank() }, Meds.daysLeft(med)?.let { "${med.optString("stock")} left · $it days" }).joinToString(" · "), fontSize = 12.sp, color = m.onSurfaceVariant)
            }
            if (med.optString("when") == "As needed") TextButton({ Meds.mark(c, med, "As needed " + java.time.LocalTime.now().withSecond(0).withNano(0), "Taken"); tick++ }) { Text("Took one") }
            TextButton({ editing = med; adding = false }) { Text("Edit") }
        } } } }

        item("ask") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ask about your medicines", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(ask, { ask = it }, Modifier.fillMaxWidth(), label = { Text("e.g. can I take these together? what if I miss a dose?") }, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ busy = true; scope.launch {
                        val list = meds.joinToString("; ") { "${it.optString("name")} ${it.optString("dose")} ${it.optString("when")}" }
                        answer = runCatching { O.ai(c, "My medicines: $list.\nQuestion: ${ask.ifBlank { "What should I ask my pharmacist about these, and what are common interactions or timing tips?" }}",
                            "You explain medicines plainly and carefully. Give general information only, flag anything that needs a doctor or pharmacist, and never change doses.", 700) }.getOrElse { "Couldn't reach your AI provider: ${it.message}" }
                        busy = false } }, enabled = !busy && meds.isNotEmpty()) { Text(if (busy) "Thinking…" else "Ask") }
                    OutlinedButton({ ask = ""; answer = "" }) { Text("Clear") }
                }
                if (answer.isNotBlank()) Card2 { Text(answer, fontSize = 14.sp) }
                Text("General information, not medical advice. Check with your doctor or pharmacist.", fontSize = 12.sp, color = m.onSurfaceVariant)
            }
        }
        item("end") { Spacer(Modifier.height(90.dp)) }
    }
}

@Composable
private fun MedForm(old: JSONObject?, done: () -> Unit) {
    val c = LocalContext.current
    var name by remember(old) { mutableStateOf(old?.optString("name").orEmpty()) }
    var dose by remember(old) { mutableStateOf(old?.optString("dose").orEmpty()) }
    var whenS by remember(old) { mutableStateOf(old?.optString("when")?.takeIf { it.isNotBlank() } ?: "Morning") }
    var stock by remember(old) { mutableStateOf(old?.optString("stock").orEmpty()) }
    var forWho by remember(old) { mutableStateOf(old?.optString("for").orEmpty()) }
    Card2 { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Medicine") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(dose, { dose = it }, Modifier.weight(1f), label = { Text("Dose (500 mg)") }, singleLine = true)
            OutlinedTextField(stock, { stock = it }, Modifier.weight(1f), label = { Text("Tablets left") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Meds.WHEN.take(4).forEach { RuneChip(it, whenS == it) { whenS = it } } }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Meds.WHEN.drop(4).forEach { RuneChip(it, whenS == it) { whenS = it } } }
        OutlinedTextField(forWho, { forWho = it }, Modifier.fillMaxWidth(), label = { Text("For whom (optional)") }, singleLine = true)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                val o = JSONObject().put("name", name.trim()).put("dose", dose.trim()).put("when", whenS).put("stock", stock.trim()).put("perday", Meds.slots(whenS).size.coerceAtLeast(1).toString()).put("for", forWho.trim())
                if (old == null) Meds.list(c).add(o) else Meds.list(c).update(old.optString("id")) { j -> o.keys().forEach { k -> j.put(k, o.get(k)) } }
                done()
            }, enabled = name.isNotBlank()) { Text(if (old == null) "Add" else "Save") }
            if (old != null) {
                OutlinedButton({ Meds.list(c).update(old.optString("id")) { it.put("stock", (num(it.optString("stock")) + 30).toInt().toString()) }; done() }) { Text("Refilled +30") }
                TextButton({ Meds.list(c).remove(old.optString("id")); done() }) { Text("Delete") }
            }
            TextButton(done) { Text("Cancel") }
        }
    } }
}
