package com.nizam.app.feature.duet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import com.nizam.app.AppContainer

@Composable
fun DuetHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowLeft, "Back", Modifier.size(30.dp)) }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

private fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000L
    return when { m < 1 -> "just now"; m < 60 -> "${m}m ago"; m < 24 * 60 -> "${m / 60}h ago"; else -> "${m / (24 * 60)}d ago" }
}

/** The Tasks page: every goal as a card, grouped by where it stands. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuetTasksScreen(container: AppContainer, open: (String) -> Unit, back: () -> Unit, showHeader: Boolean = true, addRequested: Boolean = false, onAddShown: () -> Unit = {}) {
    val ctx = LocalContext.current
    remember { DuetStore.load(ctx); 0 }
    val tasks by DuetStore.tasks.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(addRequested) { if (addRequested) { showAdd = true; onAddShown() } }
    var showResolved by rememberSaveable { mutableStateOf(false) }
    val groups = listOf(
        "Ready for you" to tasks.filter { it.readyForYou },
        "Working" to tasks.filter { it.state == "working" },
        "Stopped" to tasks.filter { it.state == "stopped" },
        "Up next" to tasks.filter { it.state == "upnext" },
        "Suggested" to tasks.filter { it.state == "suggested" }
    )
    val resolved = tasks.filter { it.state == "resolved" }
    Column(Modifier.fillMaxSize()) {
        if (showHeader) DuetHeader("Tasks", back) { IconButton(onClick = { showAdd = true }) { Icon(Icons.Outlined.Add, "New task") } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tasks.none { it.state != "resolved" }) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.TaskAlt, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text("Nothing on your list", style = MaterialTheme.typography.titleMedium)
                    Text("Ask me for something bigger in the chat and it shows up here while I work on it.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 24.dp, end = 24.dp))
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { showAdd = true }) { Text("Add a task") }
                }
            }
            groups.forEach { (label, list) ->
                if (list.isNotEmpty()) {
                    item(key = "h-$label") { SectionLabel(label, list.size) }
                    items(list, key = { it.id }) { t ->
                        Box(Modifier.animateItem()) {
                            Appear("task-${t.id}") {
                                if (t.state == "suggested") SuggestedCard(t, onAdd = {
                                    DuetStore.editTask(t.id) { it.copy(state = "upnext", summary = it.summary.ifBlank { "Waiting to start." }) }
                                    DuetBrain.resume(container, t.id)
                                }, onDismiss = { DuetStore.deleteTask(t.id) })
                                else TaskCard(t) { open("duet/task/${t.id}") }
                            }
                        }
                    }
                }
            }
            if (resolved.isNotEmpty()) {
                item(key = "h-resolved") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { showResolved = !showResolved }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Resolved", resolved.size, Modifier.weight(1f))
                        Text(if (showResolved) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (showResolved) items(resolved, key = { it.id }) { t -> Box(Modifier.animateItem()) { TaskCard(t) { open("duet/task/${t.id}") } } }
            }
            item(key = "end") { Spacer(Modifier.navigationBarsPadding().height(16.dp)) }
        }
    }
    if (showAdd) ModalBottomSheet(onDismissRequest = { showAdd = false }) {
        var text by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("New task", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("Say what you want done, in your own words.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, placeholder = { Text("For example: compare three phone plans under Rs 2,000") })
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (text.isNotBlank()) { val t = DuetBrain.startTask(container, text); DuetStore.post(t.channel, "I've started on ${t.title}.", kind = "taskref", taskId = t.id); showAdd = false } }) { Text("Start now") }
                OutlinedButton(onClick = { if (text.isNotBlank()) { DuetBrain.addTask(ctx, text); showAdd = false } }) { Text("Save for later") }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

@Composable
private fun SectionLabel(label: String, n: Int, modifier: Modifier = Modifier) {
    Row(modifier.padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("$n", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun TaskCard(t: DTask, onOpen: () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onOpen)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StateBadge(t.state)
                Spacer(Modifier.weight(1f))
                Text(ago(t.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.summary.isNotBlank()) Text(t.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            val next = when {
                t.question.isNotBlank() -> t.question
                t.state == "review" && t.outcome.isNotBlank() -> t.outcome
                else -> t.nextStep?.text.orEmpty()
            }
            if (next.isNotBlank() && t.state != "resolved") Text("✱ $next", style = MaterialTheme.typography.bodySmall, color = stateColor(t.state), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            val real = t.steps.drop(1)
            if (real.isNotEmpty() && t.state != "resolved") {
                val p by animateFloatAsState(real.count { it.status == "done" }.toFloat() / real.size, spring(stiffness = 120f), label = "progress")
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                    color = stateColor(t.state), trackColor = stateColor(t.state).copy(alpha = 0.15f))
            }
        }
    }
}

@Composable
private fun SuggestedCard(t: DTask, onAdd: () -> Unit, onDismiss: () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            StateBadge("suggested")
            Spacer(Modifier.height(8.dp))
            Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (t.request != t.title) Text(t.request.removePrefix(t.title).trimStart('.', ' '), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAdd) { Text("Start it") }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

/** A task's own page: where it stands, its steps, what changed, and a conversation just about it. */
@Composable
fun DuetTaskPage(container: AppContainer, id: String, open: (String) -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    remember { DuetStore.load(ctx); 0 }
    val tasks by DuetStore.tasks.collectAsState()
    val all by DuetStore.msgs.collectAsState()
    val typing by DuetBrain.typing.collectAsState()
    val t = tasks.firstOrNull { it.id == id }
    if (t == null) {
        Column(Modifier.fillMaxSize()) {
            DuetHeader("Task", back)
            Text("This task isn't here any more.", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val ch = "task:$id"
    val thread = remember(all, id) { all.filter { it.channel == ch } }
    remember(id) { DuetUi.seen.addAll(thread.map { "m${it.id}" }); 0 }
    var draft by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(thread.size, ch in typing) {
        if (thread.isNotEmpty() || ch in typing) com.nizam.app.ui.design.guard {
            val n = listState.layoutInfo.totalItemsCount
            if (n > 0) runCatching { listState.animateScrollToItem(n - 1) }
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        DuetHeader("", back) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Task actions") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (t.state in setOf("upnext", "stopped", "suggested")) DropdownMenuItem(text = { Text(if (t.state == "stopped") "Resume" else "Start") }, onClick = { menu = false; DuetBrain.resume(container, id) })
                    if (t.state == "working") DropdownMenuItem(text = { Text("Stop") }, onClick = { menu = false; DuetBrain.stop(id) })
                    if (t.state != "resolved") DropdownMenuItem(text = { Text("Mark done") }, onClick = { menu = false; DuetBrain.markDone(id) })
                    if (t.state == "resolved") DropdownMenuItem(text = { Text("Reopen") }, onClick = { menu = false; DuetBrain.reopen(container, id) })
                    DropdownMenuItem(text = { Text("Delete task") }, onClick = { menu = false; DuetStore.deleteTask(id); back() })
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
            item(key = "top") {
                Column {
                    Text(t.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    StateBadge(t.state)
                    if (t.summary.isNotBlank()) Text(t.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                    Spacer(Modifier.height(14.dp))
                }
            }
            if (t.question.isNotBlank()) item(key = "question") {
                Appear("q-$id-${t.question.hashCode()}") {
                    CardView(DCard("Needs you", sections = listOf(t.question), buttons = t.options.mapIndexed { i, o -> DButton("opt:$o", o, if (i == 0) "primary" else "default") }),
                        Modifier.padding(bottom = 14.dp)) { b -> DuetBrain.answer(container, id, b.label) }
                }
            } else if (t.state == "review") item(key = "review") {
                Appear("r-$id") {
                    CardView(DCard("Ready to review", sections = listOfNotNull(t.outcome.ifBlank { null }),
                        buttons = listOf(DButton("done", "Mark done", "primary"))), Modifier.padding(bottom = 14.dp)) { DuetBrain.markDone(id) }
                }
            }
            if (t.steps.isNotEmpty()) item(key = "steps") {
                Column(Modifier.padding(bottom = 14.dp)) {
                    Text("Steps", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                    t.steps.forEach { s -> StepRow(s) }
                }
            }
            if (t.resources.isNotEmpty()) item(key = "resources") {
                Column(Modifier.padding(bottom = 14.dp)) {
                    Text("Resources", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                    t.resources.forEach { r -> Text("• $r", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
            if (t.updates.isNotEmpty()) item(key = "updates") {
                var all2 by remember { mutableStateOf(false) }
                Column(Modifier.padding(bottom = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Updates", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (t.updates.size > 4) Text(if (all2) "Less" else "All ${t.updates.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { all2 = !all2 }.padding(6.dp))
                    }
                    val shown = t.updates.reversed().let { if (all2) it else it.take(4) }
                    shown.forEach { u ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text(ago(u.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
                            Text(u.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (thread.isNotEmpty()) item(key = "conv") {
                Text("Conversation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
            }
            items(thread, key = { "m${it.id}" }) { m ->
                Box(Modifier.animateItem()) {
                    Appear("m${m.id}") {
                        MessageRow(m, true, tasks, onLong = { DuetBrain.react(m.id, "👍") }, open = open,
                            onButton = { b -> if (b.id.startsWith("open:")) open(b.id.removePrefix("open:")) else DuetBrain.press(container, m.id, b) })
                    }
                }
            }
            if (ch in typing) item(key = "typing") { TypingBubble() }
            val last = thread.lastOrNull()
            if (last != null && !last.fromUser && last.chips.isNotEmpty() && ch !in typing) item(key = "chips-${last.id}") {
                ChipsRow("t${last.id}", last.chips) { DuetBrain.sendInTask(container, id, it) }
            }
        }
        DuetComposer(draft, { draft = it }, "Message about this task",
            onSend = { if (draft.isNotBlank()) { DuetBrain.sendInTask(container, id, draft); draft = "" } }, onMic = {}, onPlus = null)
    }
}

@Composable
private fun StepRow(s: DStep) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when (s.status) {
                "done" -> Icon(Icons.Outlined.CheckCircle, "Done", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                "doing" -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                "skipped" -> Icon(Icons.Outlined.Close, "Skipped", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Icon(Icons.Outlined.RadioButtonUnchecked, "Not started", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (s.status == "doing") FontWeight.SemiBold else FontWeight.Normal,
                color = if (s.status == "skipped") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            AnimatedVisibility(s.finding.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text(s.finding, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Suppress("unused")
private val unusedIcon: ImageVector? = null
