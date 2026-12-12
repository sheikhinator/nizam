package com.nizam.app.feature.lens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val fmt = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")

/** 7. Hidden hands: everything that acted for you, which AI saw what, and what was stopped. */
@Composable
fun HandsScreen() {
    val all by Hands.all.collectAsState()
    val ctx = LocalContext.current
    var recall by remember { mutableStateOf(ctx.getSharedPreferences("gemini", 0).getBoolean("recall", false)) }
    var who by remember { mutableStateOf<String?>(null) }
    val names = all.groupBy { it.who }.entries.sortedByDescending { it.value.size }.map { it.key }.take(12)
    val shown = all.filter { who == null || it.who == who }.take(300)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Text("Hidden hands", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(Hands.today(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Let Gemini ask Atlas about your life", style = MaterialTheme.typography.bodyMedium)
                    Text("Off: Gemini can only stage reminders and repo tools for your yes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(recall, { recall = it; ctx.getSharedPreferences("gemini", 0).edit().putBoolean("recall", it).apply() })
            }
        }
        if (names.size > 1) item {
            LazyRow(Modifier.padding(bottom = 8.dp)) {
                item { FilterChip(who == null, { who = null }, { Text("Everyone") }, Modifier.padding(end = 6.dp)) }
                items(names) { n -> FilterChip(who == n, { who = if (who == n) null else n }, { Text(n) }, Modifier.padding(end = 6.dp)) }
            }
        }
        if (shown.isEmpty()) item { Text("Nothing has acted for you yet.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 24.dp)) }
        items(shown) { e ->
            Row(Modifier.padding(vertical = 6.dp)) {
                Text(when (e.kind) { "sent" -> "↗"; "refused", "blocked" -> "⦸"; "quiet" -> "◌"; else -> "•" }, modifier = Modifier.padding(end = 10.dp, top = 1.dp),
                    color = if (e.kind == "refused" || e.kind == "blocked") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Column {
                    Text(e.what, style = MaterialTheme.typography.bodyMedium)
                    if (e.detail.isNotBlank()) Text(e.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${e.who} · ${Instant.ofEpochMilli(e.at).atZone(ZoneId.systemDefault()).format(fmt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (all.isNotEmpty()) item { TextButton(onClick = { Hands.clear() }) { Text("Clear this list") } }
    }
}
