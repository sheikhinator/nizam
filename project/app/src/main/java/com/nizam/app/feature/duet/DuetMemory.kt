package com.nizam.app.feature.duet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.AgentNote
import kotlinx.coroutines.launch

/** What Atlas knows about you, in plain lines you can read, fix or delete. */
@Composable
fun DuetMemoryScreen(container: AppContainer, back: () -> Unit, showHeader: Boolean = true) {
    val notes by container.agentMemory.notes().collectAsState(initial = emptyList())
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    var adding by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AgentNote?>(null) }
    val groups = listOf(
        "What you told me" to notes.filter { it.kind == "stated" },
        "How you like things done" to notes.filter { it.kind == "procedural" },
        "What I worked out" to notes.filter { it.kind !in setOf("stated", "procedural") }
    )
    Column(Modifier.fillMaxSize()) {
        if (showHeader) DuetHeader("What Atlas knows", back)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "intro") {
                Column {
                    Text("This is what I keep about you between conversations. Tap a line to fix it, or delete what shouldn't be here.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(adding, { adding = it }, modifier = Modifier.weight(1f), placeholder = { Text("Tell me something to remember") }, maxLines = 3)
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            val t = adding.trim()
                            if (t.isNotEmpty()) { scope.launch { runCatching { container.agentMemory.remember(t, "stated") } }; adding = ""; com.nizam.app.ui.components.Feedback.show("Got it: $t".take(80)) }
                        }) { Text("Add") }
                    }
                }
            }
            if (notes.isEmpty()) item(key = "empty") {
                Text("Nothing yet. As we talk, I'll keep what matters here.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
            }
            groups.forEach { (label, list) ->
                if (list.isNotEmpty()) {
                    item(key = "h-$label") { Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp)) }
                    items(list, key = { it.id }) { n ->
                        Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { editing = n }) {
                                Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(n.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                                    IconButton(onClick = {
                                        scope.launch { runCatching { container.agentMemory.forget(n) } }
                                        com.nizam.app.ui.components.Feedback.show("Forgotten", "Undo") { scope.launch { runCatching { container.agentMemory.remember(n.text, n.kind) } } }
                                    }) { Icon(Icons.Outlined.Delete, "Forget", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.navigationBarsPadding().height(16.dp)) }
        }
    }
    editing?.let { n ->
        var text by remember(n.id) { mutableStateOf(n.text) }
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text("Fix this memory") },
            text = { OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), minLines = 2) },
            confirmButton = { TextButton(onClick = {
                val t = text.trim()
                scope.launch { runCatching { container.agentMemory.forget(n); if (t.isNotEmpty()) container.agentMemory.remember(t, if (n.kind == "procedural") "procedural" else "stated") } }
                editing = null
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
}

/** Morning brief, check-ins and quiet hours. */
@Composable
fun DuetSettingsScreen(container: AppContainer, back: () -> Unit) {
    val ctx = LocalContext.current
    var briefOn by remember { mutableStateOf(DuetPrefs.briefOn(ctx)) }
    var checkOn by remember { mutableStateOf(DuetPrefs.checkinsOn(ctx)) }
    var split by remember { mutableStateOf(DuetPrefs.splitBubbles(ctx)) }
    var qs by remember { mutableIntStateOf(DuetPrefs.quietStart(ctx)) }
    var qe by remember { mutableIntStateOf(DuetPrefs.quietEnd(ctx)) }
    var every by remember { mutableIntStateOf(DuetPrefs.checkinHours(ctx)) }
    fun hour(h: Int) = when { h == 0 -> "12 am"; h < 12 -> "$h am"; h == 12 -> "12 pm"; else -> "${h - 12} pm" }
    Column(Modifier.fillMaxSize()) {
        DuetHeader("Brief and check-ins", back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            ToggleRow("Morning brief", "One message when your quiet hours end: what matters today and what needs you.", briefOn) { briefOn = it; DuetPrefs.set(ctx, "brief_on", it) }
            ToggleRow("Check-ins", "A message through the day, only when something needs you.", checkOn) { checkOn = it; DuetPrefs.set(ctx, "checkins_on", it) }
            Stepper("Check in every", "$every hours", { every = (every - 1).coerceAtLeast(1); DuetPrefs.set(ctx, "checkin_hours", every) }, { every = (every + 1).coerceAtMost(12); DuetPrefs.set(ctx, "checkin_hours", every) })
            Spacer(Modifier.height(10.dp))
            Text("Quiet hours", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("No brief, check-ins or task alerts from me in this window.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Stepper("From", hour(qs), { qs = (qs + 23) % 24; DuetPrefs.set(ctx, "quiet_start", qs) }, { qs = (qs + 1) % 24; DuetPrefs.set(ctx, "quiet_start", qs) })
            Stepper("Until", hour(qe), { qe = (qe + 23) % 24; DuetPrefs.set(ctx, "quiet_end", qe) }, { qe = (qe + 1) % 24; DuetPrefs.set(ctx, "quiet_end", qe) })
            Spacer(Modifier.height(10.dp))
            ToggleRow("One thought per bubble", "Split my replies into short texts, the way people text.", split) { split = it; DuetPrefs.set(ctx, "split", it) }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { DuetBrain.briefNow(container); com.nizam.app.ui.components.Feedback.show("Your brief is on its way to the chat"); back() }) { Text("Brief me now") }
                OutlinedButton(onClick = { DuetBrain.checkinNow(container); com.nizam.app.ui.components.Feedback.show("Checking in now"); back() }) { Text("Check in now") }
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { set(!on) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = on, onCheckedChange = set)
    }
}

@Composable
private fun Stepper(label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = minus) { Text("−") }
        Text(value, style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(84.dp).padding(horizontal = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        OutlinedButton(onClick = plus) { Text("+") }
    }
}
