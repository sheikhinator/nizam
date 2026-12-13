package com.nizam.app.feature.duet

import kotlinx.coroutines.launch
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
import androidx.compose.ui.text.withStyle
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
    // the to-dos you add in chat ("add a task to call the bank") live in the to-do list; show them here too, so there is one list
    val todos by container.taskRepository.all().collectAsState(initial = emptyList())
    val openTodos = todos.filter { it.completedAt == null && it.deletedAt == null }.sortedBy { it.due ?: Long.MAX_VALUE }
    val todoScope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        if (showHeader) DuetHeader("Tasks", back) { IconButton(onClick = { showAdd = true }) { Icon(Icons.Outlined.Add, "New task") } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (openTodos.isNotEmpty()) {
                item(key = "todo-head") { Text("Your to-dos", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) }
                items(openTodos.take(30), key = { "todo-${it.id}" }) { t ->
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = false, onCheckedChange = { todoScope.launch { container.taskRepository.toggleComplete(t) } })
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.bodyLarge)
                            t.due?.let { d -> Text(java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(d)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
            if (tasks.none { it.state != "resolved" } && openTodos.isEmpty()) item(key = "empty") {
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
                        Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                            Appear("task-${t.id}") {
                                TaskRow(t, onOpen = { open("duet/task/${t.id}") },
                                    onStart = if (t.state in setOf("upnext", "stopped", "suggested")) ({
                                        if (t.state == "suggested") DuetStore.editTask(t.id) { it.copy(state = "upnext", summary = it.summary.ifBlank { "Waiting to start." }) }
                                        DuetBrain.resume(container, t.id)
                                    }) else null,
                                    onDismiss = if (t.state == "suggested") ({ DuetStore.deleteTask(t.id) }) else null)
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
                if (showResolved) items(resolved, key = { it.id }) { t -> Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { TaskRow(t, onOpen = { open("duet/task/${t.id}") }) } }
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

/**
 * One line per task, the way Duet lists them: a state mark, the title, a small grey line under it with where it
 * stands in its colour and the next step, and a Start button for anything that isn't running yet.
 */
@Composable
fun TaskRow(t: DTask, onOpen: () -> Unit, onStart: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null) {
    val tone = taskTone(t.state)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StepMark(when (t.state) { "resolved" -> "done"; "working", "review", "input" -> "doing"; else -> "todo" })
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (t.state == "resolved") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            val next = when {
                t.state == "resolved" -> ago(t.updatedAt)
                t.question.isNotBlank() -> t.question
                t.state == "review" && t.outcome.isNotBlank() -> t.outcome
                else -> t.nextStep?.text.orEmpty()
            }
            Text(androidx.compose.ui.text.buildAnnotatedString {
                withStyle(androidx.compose.ui.text.SpanStyle(color = tone)) { append(DuetBrain.label(t.state)) }
                if (next.isNotBlank()) append(" · $next")
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onStart != null) {
            Spacer(Modifier.width(10.dp))
            Surface(shape = RoundedCornerShape(50), color = androidx.compose.ui.graphics.Color.Transparent,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)),
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = onStart)) {
                Text("Start", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp))
            }
        }
        if (onDismiss != null) IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.Close, "Dismiss", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Suppress("unused")
private val unusedIcon: ImageVector? = null
