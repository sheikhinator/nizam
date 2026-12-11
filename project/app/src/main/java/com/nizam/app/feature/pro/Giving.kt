package com.nizam.app.feature.pro

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.nizam.app.feature.rune.RuneChip
import com.nizam.app.ui.design.AtlasScreen
import com.nizam.app.ui.design.Hub
import org.json.JSONObject
import java.time.LocalDate

/**
 * Giving: every sadaqah, zakat, fidya and gift in one record, a monthly giving goal with progress, totals by kind and cause,
 * and a fitrana calculator. Replaces Giving Record, Giving Journal, Sadaqah Rule Maker and Fitrana Calculator Helper,
 * and keeps the Giving Record's saved entries (same store). Zakat payments from the Zakat tool count here too.
 */
object Giving {
    val KINDS = listOf("Sadaqah", "Zakat", "Fidya", "Fitrana", "Gift", "Other")
    fun store(c: Context) = JsonStore(c.applicationContext, "nxlog_sadaqahgiven")
    private fun p(c: Context) = c.getSharedPreferences("pro_giving", 0)
    fun goal(c: Context) = num(p(c).getString("goal", "").orEmpty())
    fun setGoal(c: Context, v: String) = p(c).edit().putString("goal", v).apply()
    fun fitrRate(c: Context) = p(c).getString("fitr", "").orEmpty()
    fun setFitrRate(c: Context, v: String) = p(c).edit().putString("fitr", v).apply()

    /** All giving, including zakat paid through the Zakat tool, newest first. */
    fun all(c: Context): List<JSONObject> = (store(c).all() + Zakat.payments(c).all().map {
        JSONObject().put("id", "z" + it.optString("id")).put("amt", it.optString("amount")).put("to", it.optString("to").ifBlank { "Zakat" }).put("kind", "Zakat").put("date", it.optString("date")).put("_zakat", true)
    }).sortedByDescending { it.optString("date") }

    fun month(c: Context, d: LocalDate = LocalDate.now()) = all(c).filter { it.optString("date").startsWith(d.toString().take(7)) }.sumOf { num(it.optString("amt")) }
    fun year(c: Context) = all(c).filter { it.optString("date").startsWith(LocalDate.now().year.toString()) }
}

@Composable
fun GivingScreen() {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    var tick by remember { mutableStateOf(0) }
    val entries = remember(tick) { Giving.all(c) }
    val thisMonth = remember(tick) { Giving.month(c) }
    val yearList = remember(tick) { Giving.year(c) }
    var goal by remember { mutableStateOf(Giving.goal(c).takeIf { it > 0 }?.toLong()?.toString().orEmpty()) }
    var amt by remember { mutableStateOf("") }; var to by remember { mutableStateOf("") }; var kind by remember { mutableStateOf("Sadaqah") }
    var people by remember { mutableStateOf("") }; var rate by remember { mutableStateOf(Giving.fitrRate(c)) }
    val numKb = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    val g = num(goal)

    AtlasScreen(title = "Giving", subtitle = "Sadaqah, zakat, fidya and gifts in one record, with a monthly goal.", hub = Hub.Deen) {
        item("stats") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("This month", rs(thisMonth), m.primary, Modifier.weight(1f))
                Stat("This year", rs(yearList.sumOf { num(it.optString("amt")) }), m.tertiary, Modifier.weight(1f))
                Stat("Times given", "${yearList.size}", m.secondary, Modifier.weight(0.8f))
            }
        }
        item("goal") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(goal, { goal = it; Giving.setGoal(c, it) }, Modifier.fillMaxWidth(), label = { Text("Monthly giving goal (Rs)") }, singleLine = true, keyboardOptions = numKb)
                if (g > 0) {
                    LinearProgressIndicator(progress = { (thisMonth / g).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    val left = LocalDate.now().lengthOfMonth() - LocalDate.now().dayOfMonth
                    Text(if (thisMonth >= g) "Goal reached this month. MashaAllah." else "${rs(g - thisMonth)} to go, $left day${if (left == 1) "" else "s"} left in the month.", fontSize = 13.sp, color = m.onSurfaceVariant)
                }
            }
        }
        item("add") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Record giving", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(amt, { amt = it }, Modifier.weight(1f), label = { Text("Amount (Rs)") }, singleLine = true, keyboardOptions = numKb)
                    OutlinedTextField(to, { to = it }, Modifier.weight(1.4f), label = { Text("To whom / what cause") }, singleLine = true)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Giving.KINDS.take(3).forEach { RuneChip(it, kind == it) { kind = it } } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Giving.KINDS.drop(3).forEach { RuneChip(it, kind == it) { kind = it } } }
                Button({
                    if (kind == "Zakat") Zakat.payments(c).add(JSONObject().put("date", LocalDate.now().toString()).put("amount", num(amt)).put("to", to.trim()))
                    else Giving.store(c).add(JSONObject().put("amt", amt.trim()).put("to", to.trim()).put("kind", kind).put("date", LocalDate.now().toString()))
                    amt = ""; to = ""; tick++
                }, enabled = num(amt) > 0) { Text("Save") }
            }
        }
        val byKind = yearList.groupBy { it.optString("kind").ifBlank { "Other" } }.mapValues { e -> e.value.sumOf { num(it.optString("amt")) } }.toList().sortedByDescending { it.second }
        val byCause = yearList.groupBy { it.optString("to").trim().lowercase().ifBlank { "unspecified" } }.mapValues { e -> e.value.sumOf { num(it.optString("amt")) } }.toList().sortedByDescending { it.second }.take(5)
        if (byKind.isNotEmpty()) item("split") {
            Card2 { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("This year by kind", fontWeight = FontWeight.SemiBold)
                byKind.forEach { (k, v) -> Row { Text(k, Modifier.weight(1f)); Text(rs(v)) } }
                Text("Top causes", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold)
                byCause.forEach { (k, v) -> Row { Text(k.replaceFirstChar { it.uppercase() }, Modifier.weight(1f)); Text(rs(v)) } }
            } }
        }
        item("fitr") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fitrana", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(people, { people = it }, Modifier.weight(1f), label = { Text("People in family") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(rate, { rate = it; Giving.setFitrRate(c, it) }, Modifier.weight(1.2f), label = { Text("Rate per person (Rs)") }, singleLine = true, keyboardOptions = numKb)
                }
                val total = num(people) * num(rate)
                if (total > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fitrana: ${rs(total)}", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = m.primary)
                    TextButton({ Giving.store(c).add(JSONObject().put("amt", total.toLong().toString()).put("to", "Fitrana for ${people.trim()}").put("kind", "Fitrana").put("date", LocalDate.now().toString())); tick++ }) { Text("Record as given") }
                }
                Text("Pay before Eid prayer, for everyone you support, children included. Use the rate your local masjid or scholar announces (it differs for wheat, dates, raisins).", fontSize = 12.sp, color = m.onSurfaceVariant)
            }
        }
        if (entries.isNotEmpty()) item("histh") { Text("History", Modifier.padding(start = 16.dp, top = 8.dp), fontWeight = FontWeight.SemiBold) }
        entries.take(60).forEach { o -> item("e" + o.optString("id")) { Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(rs(num(o.optString("amt"))) + " · " + o.optString("to").ifBlank { o.optString("kind") }, fontWeight = FontWeight.Medium); Text(o.optString("kind") + " · " + o.optString("date"), fontSize = 12.sp, color = m.onSurfaceVariant) }
            TextButton({ if (o.optBoolean("_zakat")) Zakat.payments(c).remove(o.optString("id").removePrefix("z")) else Giving.store(c).remove(o.optString("id")); tick++ }) { Text("✕") }
        } } } }
        item("end") { Spacer(Modifier.height(90.dp)) }
    }
}
