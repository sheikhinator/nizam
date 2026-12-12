package com.nizam.app.feature.next12

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetBrain
import com.nizam.app.feature.duet.DuetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val whenFmt = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")
internal fun ago(t: Long): String = if (t <= 0) "" else Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(whenFmt)

@Composable
internal fun Lead(title: String, line: String) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
internal fun Empty(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))

@Composable
internal fun Field(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(22.dp), color = c.surfaceContainerHigh, modifier = modifier) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            BasicTextField(value, onValue, textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface), cursorBrush = SolidColor(c.primary), modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun say(c: android.content.Context, text: String) { DuetStore.load(c); DuetBrain.send((c.applicationContext as com.nizam.app.NizamApplication).container, DuetStore.MAIN, text) }

/** 1. Things waiting for their moment. */
@Composable
fun MomentsScreen(container: AppContainer) {
    val c = LocalContext.current
    LaunchedEffect(Unit) { Moments.load(c) }
    val all by Moments.items.collectAsState()
    val open = all.filter { !it.optBoolean("done") }
    val done = all.filter { it.optBoolean("done") }.take(10)
    var ask by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Lead("When the moment comes", "Reminders that wait for the right moment: an app you open, someone who messages, words you say, or a time.") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(ask, { ask = it }, "When I open WhatsApp, remind me to…", Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { if (ask.isNotBlank()) { say(c, ask.trim()); ask = "" } }, enabled = ask.isNotBlank()) { Text("Add") }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (open.isEmpty()) item { Empty("Nothing is waiting. Try \"next time Ali messages, ask about Friday\".") }
        items(open, key = { it.optString("id") }) { o ->
            Card {
                Text(o.optString("what"), style = MaterialTheme.typography.bodyLarge)
                Text(cueLine(o), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Row { TextButton(onClick = { Moments.remove(c, o.optString("id")) }) { Text("Remove") } }
            }
        }
        if (done.isNotEmpty()) {
            item { Text("Already came", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp)) }
            items(done, key = { "d" + it.optString("id") }) { o ->
                Text("${o.optString("what")}  ·  ${ago(o.optLong("firedAt"))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

private fun cueLine(o: JSONObject) = when (o.optString("kind")) {
    "app" -> "When you open ${o.optString("cue")}"
    "person" -> "When ${o.optString("cue")} messages you"
    "words" -> "When you mention \"${o.optString("cue")}\""
    else -> "At " + ago(o.optLong("at"))
}

/** 2. What the silent judge held back, and why. */
@Composable
fun QuietScreen() {
    val c = LocalContext.current
    LaunchedEffect(Unit) { Quiet.load(c) }
    val held by Quiet.items.collectAsState()
    var on by remember { mutableStateOf(Quiet.on(c)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Lead("Kept quiet", "Nudges that could wait. Urgent things, and anything you ask to always hear about, still reach you.") }
        item {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Hold back what can wait", style = MaterialTheme.typography.bodyLarge)
                        Text(if (on) "On" else "Off: every nudge reaches you", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(on, { on = it; Quiet.setOn(c, it) })
                }
            }
        }
        if (held.isEmpty()) item { Empty("Nothing held back yet.") }
        items(held, key = { it.optString("id") }) { o ->
            Card {
                Text(o.optString("title"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (o.optString("body").isNotBlank()) Text(o.optString("body"), style = MaterialTheme.typography.bodyMedium)
                Text("${o.optString("why")} · ${ago(o.optLong("at"))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    val w = o.optString("title").split(' ').filter { it.length > 3 }.take(2).joinToString(" ").ifBlank { o.optString("title").take(20) }
                    Quiet.alwaysTell(c, w); Quiet.remove(c, o.optString("id"))
                }) { Text("Always tell me things like this") }
            }
        }
    }
}

/** 4. The receipt before forgetting, and after. */
@Composable
fun ForgetScreen(container: AppContainer, thing: String) {
    var receipt by remember { mutableStateOf<Forget.Receipt?>(null) }
    var gone by remember { mutableStateOf<Forget.Receipt?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(thing) { receipt = withContext(Dispatchers.IO) { runCatching { Forget.preview(container, thing) }.getOrNull() } }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        val done = gone
        if (done != null) {
            Lead("Forgotten", "${done.total} ${if (done.total == 1) "thing" else "things"} removed, copies included.")
            done.lines.forEach { Text("✓ $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
            Text("Atlas kept no note of what it was.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
            return@Column
        }
        Lead("Forget \"$thing\"", "Everything below goes for good, including copies Atlas made of it.")
        val r = receipt
        when {
            r == null -> CircularProgressIndicator(Modifier.size(24.dp))
            r.total == 0 -> Empty("Nothing Atlas holds mentions that.")
            else -> {
                r.lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
                Spacer(Modifier.height(14.dp))
                Button(onClick = {
                    busy = true
                    scope.launch { gone = withContext(Dispatchers.IO) { runCatching { FeatureActions.forgetNow(container, thing) }.getOrNull() }; busy = false }
                }, enabled = !busy) { Text(if (busy) "Forgetting…" else "Forget ${r.total} ${if (r.total == 1) "thing" else "things"}") }
            }
        }
    }
}

/** 9. Things you own that you can talk to. */
@Composable
fun TwinsScreen(container: AppContainer, go: (String) -> Unit) {
    val c = LocalContext.current
    LaunchedEffect(Unit) { Twins.load(c) }
    val all by Twins.items.collectAsState()
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    val answers = remember { mutableStateOf(mapOf<String, String>()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Lead("Talking things", "Your car, a plant, your bike. Each one keeps what's known about it, and you can ask it.") }
        item {
            Card {
                Field(name, { name = it }, "Its name, like My Civic")
                Spacer(Modifier.height(8.dp))
                Field(kind, { kind = it }, "What it is, like car")
                Spacer(Modifier.height(8.dp))
                Button(onClick = { Twins.make(c, name, kind.ifBlank { "thing" }, ""); name = ""; kind = "" }, enabled = name.isNotBlank()) { Text("Give it a voice") }
            }
        }
        if (all.isEmpty()) item { Empty("No talking things yet.") }
        items(all, key = { it.optString("id") }) { t ->
            val id = t.optString("id")
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { open = if (open == id) null else id }) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Text(t.optString("name").take(1).uppercase(), fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.optString("name"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(t.optString("kind"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (open == id) {
                    val facts = t.optString("facts").lines().filter { it.isNotBlank() }
                    Spacer(Modifier.height(8.dp))
                    if (facts.isEmpty()) Text("Nothing known yet. Tell it something about itself.", style = MaterialTheme.typography.bodySmall)
                    facts.takeLast(6).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    answers.value[id]?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp)) }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field(q, { q = it }, "Ask ${t.optString("name")}", Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            val ask = q; q = ""; busy = true
                            scope.launch {
                                val a = withContext(Dispatchers.IO) { runCatching { Twins.ask(container, t, ask) }.getOrElse { "I couldn't answer just now." } }
                                answers.value = answers.value + (id to a); busy = false
                            }
                        }, enabled = q.isNotBlank() && !busy) { Text("Ask") }
                    }
                    TextButton(onClick = { Twins.remove(c, id) }) { Text("Remove") }
                }
            }
        }
    }
}

/** 10. Your week against what you said matters. */
@Composable
fun ValuesScreen(container: AppContainer) {
    val c = LocalContext.current
    var list by remember { mutableStateOf(Values.get(c)) }
    var add by remember { mutableStateOf("") }
    var week by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) { week = withContext(Dispatchers.IO) { runCatching { Values.week(c) }.getOrDefault(emptyList()) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Lead("Time and what matters", "Name what matters most. Atlas sets your week against it, honestly.") }
        item {
            Card {
                if (list.isEmpty()) Text("Nothing named yet.", style = MaterialTheme.typography.bodyMedium)
                list.forEach { v ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(v, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { Values.set(c, list - v); list = Values.get(c) }) { Text("Remove") }
                    }
                }
                if (list.size < 7) Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(add, { add = it }, "Family, health, deen…", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { Values.set(c, list + add.split(',')); list = Values.get(c); add = "" }, enabled = add.isNotBlank()) { Text("Add") }
                }
            }
        }
        item { Text("Your last 7 days", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)) }
        val w = week
        when {
            w == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            w.isEmpty() -> item { Empty("Atlas couldn't read your calendar, app use or tasks. Allow calendar or usage access to see this.") }
            else -> items(w) { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        }
        if (list.isNotEmpty()) item {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { say(c, "Check my week against what matters to me") }) { Text("Ask Atlas for an honest read") }
        }
    }
}

/** 11. What Atlas learned from getting things wrong. */
@Composable
fun LessonsScreen() {
    val c = LocalContext.current
    LaunchedEffect(Unit) { Lessons.load(c) }
    val all by Lessons.items.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Lead("What Atlas learned", "When something fails or you correct Atlas, the lesson is kept and used next time.") }
        if (all.isEmpty()) item { Empty("No lessons yet. Say \"no, I meant…\" when Atlas gets it wrong.") }
        items(all, key = { it.optString("id") }) { l ->
            Card {
                Text(l.optString("when"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (l.optString("wrong").isNotBlank()) Text("Went wrong: " + l.optString("wrong"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (l.optString("better").isNotBlank()) Text("Next time: " + l.optString("better"), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) { TextButton(onClick = { Lessons.remove(c, l.optString("id")) }) { Text("Drop") } }
            }
        }
    }
}
