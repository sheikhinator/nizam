package com.nizam.app.feature.duet

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * A task's own conversation, laid out the way Duet does it: a floating pill at the top names the task and where it
 * stands ("Needs input · 26 updates") between a round back button and a round check; the chat about this task
 * scrolls under it; a small chip over the input says what Atlas is doing right now; and a tap on the pill opens
 * the details sheet with the summary, the checklist and the decisions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuetTaskPage(container: AppContainer, id: String, open: (String) -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    remember { DuetStore.load(ctx); 0 }
    val tasks by DuetStore.tasks.collectAsState()
    val all by DuetStore.msgs.collectAsState()
    val typing by DuetBrain.typing.collectAsState()
    val doing by DuetBrain.doing.collectAsState()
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
    var details by rememberSaveable { mutableStateOf(false) }
    var headerH by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    LaunchedEffect(thread.size, ch in typing, t.question) {
        if (thread.isNotEmpty() || ch in typing) com.nizam.app.ui.design.guard {
            val n = listState.layoutInfo.totalItemsCount
            if (n > 0) runCatching { listState.animateScrollToItem(n - 1) }
        }
    }
    // the step chip: what the mind says it's doing, else the step that's under way
    val now = doing[ch] ?: if (t.state == "working") (t.nextStep?.text ?: "Working on it") else null

    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp + with(density) { headerH.toDp() }, bottom = 8.dp)) {
                if (thread.isEmpty()) item(key = "start") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 18.dp)) {
                        if (t.request.isNotBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(shape = RoundedCornerShape(24.dp), color = userBubbleColor()) {
                                Text(t.request, color = onUserBubbleColor(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp))
                            }
                        }
                        Text(t.summary.ifBlank { "Tap the title at the top for the plan and what's changed." }, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
                    }
                }
                items(thread, key = { "m${it.id}" }) { m ->
                    Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                        Appear("m${m.id}") {
                            MessageRow(m, true, tasks, onLong = { DuetBrain.react(m.id, "👍") }, open = open,
                                onButton = { b -> if (b.id.startsWith("open:")) open(b.id.removePrefix("open:")) else DuetBrain.press(container, m.id, b) })
                        }
                    }
                }
                if (ch in typing) item(key = "typing") { TypingBubble() }
                if (t.question.isNotBlank()) item(key = "question") {
                    Appear("q-$id-${t.question.hashCode()}") {
                        CardView(DCard(t.question, buttons = t.options.map { o -> DButton("opt:$o", o) }), Modifier.padding(vertical = 8.dp)) { b -> DuetBrain.answer(container, id, b.label) }
                    }
                } else if (t.state == "review") item(key = "review") {
                    Appear("r-$id") {
                        CardView(DCard("Ready for you to look at", sections = listOfNotNull(t.outcome.ifBlank { null }),
                            buttons = listOf(DButton("done", "Mark done", "primary"))), Modifier.padding(vertical = 8.dp)) { DuetBrain.markDone(id) }
                    }
                }
                val last = thread.lastOrNull()
                if (last != null && !last.fromUser && last.chips.isNotEmpty() && ch !in typing && t.question.isBlank()) item(key = "chips-${last.id}") {
                    ChipsRow("t${last.id}", last.chips) { DuetBrain.sendInTask(container, id, it) }
                }
            }
            // the floating header: back · the task pill · mark done, with the chat fading under it
            val bg = MaterialTheme.colorScheme.background
            Row(Modifier.fillMaxWidth().onSizeChanged { headerH = it.height }
                .background(Brush.verticalGradient(0f to bg, 0.7f to bg.copy(alpha = 0.85f), 1f to Color.Transparent))
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FloatButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = back)
                Spacer(Modifier.width(8.dp))
                TaskHeaderPill(t, Modifier.weight(1f)) { details = true }
                Spacer(Modifier.width(8.dp))
                val doneTone = taskTone("resolved")
                FloatButton(Icons.Outlined.Check, if (t.state == "resolved") "Reopen" else "Mark done",
                    tint = if (t.state == "resolved") doneTone else Color.Unspecified) {
                    if (t.state == "resolved") DuetBrain.reopen(container, id) else DuetBrain.markDone(id)
                }
            }
        }
        StepChip(now, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp))
        val ear = rememberEar({ draft }, { draft = it })
        DuetComposer(draft, { draft = it }, if (ear.hearing) "Listening…" else "Add a reply",
            onSend = { if (draft.isNotBlank()) { DuetBrain.sendInTask(container, id, draft); draft = "" } }, onMic = { ear.toggle() }, onPlus = null)
    }

    if (details) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(onDismissRequest = { details = false }, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            TaskDetails(t,
                onRefresh = {
                    if (t.state in setOf("upnext", "stopped")) DuetBrain.resume(container, id)
                    else Toast.makeText(ctx, if (t.state == "working") "Atlas is on it right now" else "This is up to date", Toast.LENGTH_SHORT).show()
                },
                onClose = { details = false },
                menu = { close ->
                    if (t.state in setOf("upnext", "stopped", "suggested")) DropdownMenuItem(text = { Text(if (t.state == "stopped") "Resume" else "Start") }, onClick = { close(); DuetBrain.resume(container, id) })
                    if (t.state == "working") DropdownMenuItem(text = { Text("Stop") }, onClick = { close(); DuetBrain.stop(id) })
                    if (t.state != "resolved") DropdownMenuItem(text = { Text("Mark done") }, onClick = { close(); DuetBrain.markDone(id) })
                    if (t.state == "resolved") DropdownMenuItem(text = { Text("Reopen") }, onClick = { close(); DuetBrain.reopen(container, id) })
                    DropdownMenuItem(text = { Text("Delete task") }, onClick = { close(); details = false; DuetStore.deleteTask(id); back() })
                })
        }
    }
}

/** The colour of a task's state, the way Duet tints the line under the title. */
@Composable
fun taskTone(state: String): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (state) {
        "review", "input" -> if (dark) Color(0xFFE3A93C) else Color(0xFFA66A12)
        "working" -> if (dark) Color(0xFF8DB3E8) else Color(0xFF3B6AAE)
        "stopped" -> if (dark) Color(0xFFE58A80) else Color(0xFFB3423A)
        "resolved" -> if (dark) Color(0xFF8CC39A) else Color(0xFF3D7D50)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private fun updatesWord(n: Int) = if (n == 1) "1 update" else "$n updates"

@Composable
private fun TaskHeaderPill(t: DTask, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp,
        modifier = modifier.height(56.dp).clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClickLabel = "Task details", onClick = onClick)) {
        Row(Modifier.padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.Notes, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val tone = taskTone(t.state)
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                AnimatedContent(t.state to t.updates.size, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "stateLine") { (st, n) ->
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(color = tone)) { append(DuetBrain.label(st)) }
                        if (n > 0) withStyle(SpanStyle(color = muted)) { append(" · " + updatesWord(n)) }
                    }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** "Running a command": a small outlined chip over the input that says what Atlas is doing right now. */
@Composable
private fun StepChip(text: String?, modifier: Modifier = Modifier) {
    val still = com.nizam.app.ui.style.stillMotion()
    AnimatedVisibility(text != null, modifier = modifier,
        enter = if (still) fadeIn(tween(0)) else fadeIn() + slideInVertically(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) { it / 2 },
        exit = if (still) fadeOut(tween(0)) else fadeOut() + slideOutVertically { it / 2 }) {
        var shown by remember { mutableStateOf(text.orEmpty()) }
        if (text != null) shown = text
        Row(Modifier.clip(RoundedCornerShape(50)).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Terminal, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            AnimatedContent(shown, transitionSpec = { (fadeIn(tween(200)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(140)) }, label = "step") { s ->
                Text(s, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun lastUpdated(at: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val today = Calendar.getInstance()
    val same = then.get(Calendar.YEAR) == today.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    return SimpleDateFormat(if (same) "HH:mm" else "d MMM, HH:mm", Locale.getDefault()).format(Date(at))
}

/**
 * The details sheet: title with refresh, more and close; the summary; when it last changed; "What Atlas is doing"
 * as a checklist (grey check done, amber half circle under way, dotted circle not started); a wavy line; then the
 * decisions and updates, newest first.
 */
@Composable
fun TaskDetails(t: DTask, onRefresh: () -> Unit, onClose: () -> Unit, menu: @Composable (close: () -> Unit) -> Unit) {
    var more by remember { mutableStateOf(false) }
    var everything by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 10.dp, bottom = 28.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(t.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).padding(top = 6.dp, end = 6.dp))
            IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, "Refresh") }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) { menu { more = false } }
            }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close") }
        }
        Column(Modifier.padding(end = 12.dp)) {
            val summary = t.summary.ifBlank { t.outcome.ifBlank { t.request.take(280) } }
            if (summary.isNotBlank()) Text(AtlasMind.stepLine(summary, 600), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
            Text("Last updated " + lastUpdated(t.updatedAt), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))

            Text("What Atlas is doing", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 26.dp, bottom = 8.dp))
            if (t.steps.isEmpty()) Text("Atlas hasn't laid out the steps yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            t.steps.forEach { s -> ChecklistRow(s) }

            WavyLine(Modifier.fillMaxWidth().padding(vertical = 22.dp).height(10.dp))

            Text("Decisions and updates", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 8.dp))
            val lines = buildList {
                if (t.question.isNotBlank()) add(t.question)
                addAll(t.updates.reversed().map { it.text })
            }
            if (lines.isEmpty()) Text("Nothing decided yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            (if (everything) lines else lines.take(8)).forEach { l ->
                Row(Modifier.padding(vertical = 5.dp)) {
                    Box(Modifier.padding(top = 9.dp, start = 4.dp, end = 14.dp).size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
                    Text(l, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (lines.size > 8) Text(if (everything) "Show fewer" else "Show all ${lines.size}", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { everything = !everything }.padding(vertical = 8.dp, horizontal = 4.dp))
        }
    }
}

@Composable
private fun ChecklistRow(s: DStep) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        StepMark(s.status, Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(s.text, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (s.status == "doing") FontWeight.SemiBold else FontWeight.Normal,
                color = when (s.status) { "done", "skipped" -> muted; "doing" -> MaterialTheme.colorScheme.onSurface; else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f) })
            AnimatedVisibility(s.finding.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text(s.finding, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** Done: a grey disc with a check. Under way: an amber ring, half filled. Not started: a dotted ring. */
@Composable
fun StepMark(status: String, modifier: Modifier = Modifier) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val amber = taskTone("input")
    val bg = MaterialTheme.colorScheme.surfaceContainerLow
    Box(modifier.size(22.dp), contentAlignment = Alignment.Center) {
        when (status) {
            "done" -> {
                Box(Modifier.size(21.dp).clip(CircleShape).background(grey.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Check, "Done", Modifier.size(14.dp), tint = bg)
                }
            }
            "skipped" -> Icon(Icons.Outlined.Close, "Skipped", Modifier.size(18.dp), tint = grey)
            "doing" -> Canvas(Modifier.size(21.dp)) {
                val sw = 2.dp.toPx()
                val r = size.minDimension / 2 - sw / 2
                drawCircle(amber, radius = r, style = Stroke(sw))
                val inner = r - sw * 1.6f
                drawArc(amber, startAngle = -90f, sweepAngle = 180f, useCenter = true,
                    topLeft = Offset(center.x - inner, center.y - inner), size = Size(inner * 2, inner * 2))
            }
            else -> Canvas(Modifier.size(21.dp)) {
                val sw = 1.6.dp.toPx()
                drawCircle(grey.copy(alpha = 0.8f), radius = size.minDimension / 2 - sw / 2,
                    style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.2.dp.toPx(), 2.6.dp.toPx()))))
            }
        }
    }
}

/** The thin wavy line between the checklist and the decisions. */
@Composable
fun WavyLine(modifier: Modifier = Modifier) {
    val col = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    Canvas(modifier) {
        val wave = 14.dp.toPx()
        val amp = 2.6.dp.toPx()
        val mid = size.height / 2
        val p = Path().apply {
            moveTo(0f, mid)
            var x = 0f
            while (x <= size.width) { lineTo(x, mid + amp * sin(2 * PI * x / wave).toFloat()); x += 1.5f }
        }
        drawPath(p, col, style = Stroke(1.4.dp.toPx()))
    }
}
