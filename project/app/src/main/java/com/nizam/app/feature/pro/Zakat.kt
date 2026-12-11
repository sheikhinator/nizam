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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import java.time.temporal.ChronoUnit

/**
 * Zakat: what you own, whether it reaches the nisab, exactly how much is due, when your zakat year ends, and what you've paid.
 * Replaces Zakat Year Tracker and Zakat on gold & cash. Business zakat stays its own tool.
 * Standard figures: gold nisab 87.48 g (7.5 tola), silver nisab 612.36 g (52.5 tola), rate 2.5%, zakat year one lunar year (354 days).
 */
object Zakat {
    const val TOLA = 11.664
    const val GOLD_NISAB_G = 87.48
    const val SILVER_NISAB_G = 612.36
    const val RATE = 0.025
    const val LUNAR_YEAR_DAYS = 354L

    private fun p(c: Context) = c.getSharedPreferences("zakat", 0)
    fun get(c: Context, k: String) = p(c).getString(k, "").orEmpty()
    fun set(c: Context, k: String, v: String) = p(c).edit().putString(k, v).apply()
    fun payments(c: Context) = JsonStore(c.applicationContext, "pro_zakat_paid")

    val FIELDS = listOf(
        "gold" to "Gold you own (grams)", "silver" to "Silver you own (grams)", "cash" to "Cash at home (Rs)", "bank" to "Money in bank accounts (Rs)",
        "invest" to "Savings, committees paid in, shares, funds (Rs)", "owed" to "Money owed to you that you expect back (Rs)", "stock" to "Goods kept for sale (Rs)",
        "debts" to "Debts and bills due now (Rs)"
    )

    class Result(val goldValue: Double, val silverValue: Double, val wealth: Double, val net: Double, val nisab: Double, val nisabName: String, val above: Boolean, val due: Double)

    fun compute(c: Context): Result {
        fun n(k: String) = num(get(c, k))
        val gp = n("goldRate"); val sp = n("silverRate")
        val gv = n("gold") * gp; val sv = n("silver") * sp
        val wealth = gv + sv + n("cash") + n("bank") + n("invest") + n("owed") + n("stock")
        val net = (wealth - n("debts")).coerceAtLeast(0.0)
        // only gold held and nothing else: the gold nisab applies; otherwise the silver nisab (the more cautious and common one)
        val onlyGold = n("gold") > 0 && wealth - gv < 1.0
        val useGold = get(c, "basis") == "Gold" || onlyGold
        val nisab = if (useGold) GOLD_NISAB_G * gp else SILVER_NISAB_G * sp
        val name = if (useGold) "gold (87.48 g)" else "silver (612.36 g)"
        val above = nisab > 0 && net >= nisab
        return Result(gv, sv, wealth, net, nisab, name, above, if (above) net * RATE else 0.0)
    }

    fun start(c: Context): LocalDate? = runCatching { LocalDate.parse(get(c, "hawl")) }.getOrNull()
    /** The day your current zakat year ends, rolling forward a lunar year at a time. */
    fun dueDate(c: Context): LocalDate? {
        var d = start(c)?.plusDays(LUNAR_YEAR_DAYS) ?: return null
        while (d.isBefore(LocalDate.now().minusDays(30))) d = d.plusDays(LUNAR_YEAR_DAYS)
        return d
    }
    fun paidThisYear(c: Context): Double { val end = dueDate(c) ?: return 0.0; val from = end.minusDays(LUNAR_YEAR_DAYS)
        return payments(c).all().filter { runCatching { !LocalDate.parse(it.optString("date")).isBefore(from) }.getOrDefault(false) }.sumOf { it.optDouble("amount", 0.0) } }
}

@Composable
fun ZakatScreen() {
    val c = LocalContext.current
    val m = MaterialTheme.colorScheme
    var tick by remember { mutableStateOf(0) }
    val values = remember { mutableStateOf(Zakat.FIELDS.associate { it.first to Zakat.get(c, it.first) } + listOf("goldRate", "silverRate", "hawl").associateWith { Zakat.get(c, it) }) }
    fun put(k: String, v: String) { Zakat.set(c, k, v); values.value = values.value + (k to v); tick++ }
    var standard by remember { mutableStateOf(Zakat.get(c, "basis").ifBlank { "Silver" }.lowercase()) }
    var payAmt by remember { mutableStateOf("") }; var payTo by remember { mutableStateOf("") }
    val r = remember(tick, standard) { Zakat.compute(c) }
    val due = remember(tick) { Zakat.dueDate(c) }
    val paid = remember(tick) { Zakat.paidThisYear(c) }
    val pays = remember(tick) { Zakat.payments(c).all().sortedByDescending { it.optString("date") } }
    val numKb = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    AtlasScreen(title = "Zakat", subtitle = "What you own, whether it reaches the nisab, what's due and when.", hub = Hub.Deen) {
        item("stats") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Zakat due", if (r.nisab <= 0) "–" else rs(r.due), if (r.above) m.primary else m.onSurfaceVariant, Modifier.weight(1.2f))
                Stat("Paid this year", rs(paid), m.tertiary, Modifier.weight(1.1f))
                Stat(if (due == null) "Year ends" else "Due in", due?.let { val n = ChronoUnit.DAYS.between(LocalDate.now(), it); if (n >= 0) "$n days" else "${-n} days ago" } ?: "–", m.secondary, Modifier.weight(1f))
            }
        }
        item("verdict") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (r.nisab <= 0) Text("Enter today's ${if (standard == "gold") "gold" else "silver"} price below to check the nisab.", color = m.onSurfaceVariant)
                else {
                    Text(if (r.above) "Your zakatable wealth of ${rs(r.net)} is above the nisab of ${rs(r.nisab)} (${r.nisabName}). Zakat at 2.5% is ${rs(r.due)}."
                        else "Your zakatable wealth of ${rs(r.net)} is below the nisab of ${rs(r.nisab)} (${r.nisabName}), so no zakat is due on it.", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    if (r.above && paid > 0) Text(if (paid >= r.due) "You've paid it all for this year." else "Still to pay: ${rs(r.due - paid)}.", color = if (paid >= r.due) m.primary else m.onSurface)
                    Text("Gold ${rs(r.goldValue)} · silver ${rs(r.silverValue)} · total before debts ${rs(r.wealth)}", fontSize = 12.sp, color = m.onSurfaceVariant)
                }
            }
        }
        item("prices") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Today's prices", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(values.value["goldRate"].orEmpty(), { put("goldRate", it) }, Modifier.weight(1f), label = { Text("Gold Rs / gram") }, singleLine = true, keyboardOptions = numKb)
                    OutlinedTextField(values.value["silverRate"].orEmpty(), { put("silverRate", it) }, Modifier.weight(1f), label = { Text("Silver Rs / gram") }, singleLine = true, keyboardOptions = numKb)
                }
                Text("Per tola, divide the tola rate by 11.664.", fontSize = 12.sp, color = m.onSurfaceVariant)
                Text("Nisab by", fontSize = 13.sp, color = m.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { RuneChip("Silver (common, cautious)", standard == "silver") { standard = "silver"; Zakat.set(c, "basis", "Silver"); tick++ }; RuneChip("Gold", standard == "gold") { standard = "gold"; Zakat.set(c, "basis", "Gold"); tick++ } }
            }
        }
        item("own") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("What you own", fontWeight = FontWeight.SemiBold)
                Zakat.FIELDS.forEach { (k, label) -> OutlinedTextField(values.value[k].orEmpty(), { put(k, it) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, keyboardOptions = numKb) }
                Text("Your home, car, clothes and household things are not counted. Saved automatically, on this phone only.", fontSize = 12.sp, color = m.onSurfaceVariant)
            }
        }
        item("year") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your zakat year", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(values.value["hawl"].orEmpty(), { put("hawl", it.trim()) }, Modifier.fillMaxWidth(), label = { Text("Date your wealth first reached the nisab (2026-03-14)") }, singleLine = true,
                    isError = values.value["hawl"].orEmpty().isNotBlank() && Zakat.start(c) == null)
                Row { TextButton({ put("hawl", LocalDate.now().toString()) }) { Text("It's today") } }
                due?.let { Text("This year ends on $it (one lunar year of 354 days, then every year after).", fontSize = 13.sp, color = m.onSurfaceVariant) }
            }
        }
        item("pay") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Record a payment", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(payAmt, { payAmt = it }, Modifier.weight(1f), label = { Text("Amount (Rs)") }, singleLine = true, keyboardOptions = numKb)
                    OutlinedTextField(payTo, { payTo = it }, Modifier.weight(1.3f), label = { Text("To (optional)") }, singleLine = true)
                }
                Button({ Zakat.payments(c).add(JSONObject().put("date", LocalDate.now().toString()).put("amount", num(payAmt)).put("to", payTo.trim())); payAmt = ""; payTo = ""; tick++ }, enabled = num(payAmt) > 0) { Text("Save payment") }
            }
        }
        pays.take(30).forEach { o -> item("p" + o.optString("id")) { Card2 { Row {
            Column(Modifier.weight(1f)) { Text(rs(o.optDouble("amount", 0.0)) + (o.optString("to").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), fontWeight = FontWeight.Medium); Text(o.optString("date"), fontSize = 12.sp, color = m.onSurfaceVariant) }
            TextButton({ Zakat.payments(c).remove(o.optString("id")); tick++ }) { Text("✕") } } } } }
        item("note") { Text("These are the standard figures most scholars use. For your own case (business, shared property, unclear debts), ask a scholar you trust.", Modifier.padding(16.dp), fontSize = 12.sp, color = m.onSurfaceVariant) }
        item("end") { Spacer(Modifier.height(90.dp)) }
    }
}
