package com.nizam.app.feature.duet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

object DuetUi {
    /** Things that have already arrived on screen don't animate in again when you scroll back. */
    val seen: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    val reactions = listOf("👍", "❤️", "😂", "‼️", "❓", "👎")
}

/** Soft arrival: a fade, a small rise and a settle, like a text landing. */
@Composable
fun Appear(key: String, delayMs: Long = 0L, content: @Composable () -> Unit) {
    val already = remember(key) { DuetUi.seen.contains(key) || com.nizam.app.ui.design.Motion.still }
    val a = remember(key) { Animatable(if (already) 1f else 0f) }
    LaunchedEffect(key) {
        DuetUi.seen.add(key)
        if (a.value < 1f) { if (delayMs > 0) delay(delayMs); a.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 320f)) }
    }
    Box(Modifier.graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 18.dp.toPx()
        val s = 0.94f + 0.06f * a.value
        scaleX = s; scaleY = s
    }) { content() }
}

@Composable
fun stateColor(state: String): Color = when (state) {
    "working" -> MaterialTheme.colorScheme.primary
    "review", "input" -> MaterialTheme.colorScheme.tertiary
    "stopped" -> MaterialTheme.colorScheme.error
    "suggested" -> MaterialTheme.colorScheme.secondary
    "resolved" -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.outline
}

@Composable
fun StateBadge(state: String, modifier: Modifier = Modifier) {
    val col = stateColor(state)
    val pulse = if (state == "working" && !com.nizam.app.ui.design.Motion.still) {
        val t = rememberInfiniteTransition(label = "badge")
        t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot").value
    } else 1f
    Row(modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.13f)).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).graphicsLayer { alpha = pulse }.clip(CircleShape).background(col))
        Spacer(Modifier.width(6.dp))
        Text(DuetBrain.label(state), style = MaterialTheme.typography.labelMedium, color = col)
    }
}

/** The small bubble above a message that belongs to a task; a tap opens the task. */
@Composable
fun TaskRef(task: DTask, onOpen: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .clickable(role = Role.Button, onClick = onOpen).padding(start = 8.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.TaskAlt, null, Modifier.size(15.dp), tint = stateColor(task.state))
        Spacer(Modifier.width(6.dp))
        Text(task.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        Spacer(Modifier.width(6.dp))
        Text("· " + DuetBrain.label(task.state), style = MaterialTheme.typography.labelSmall, color = stateColor(task.state))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MsgBubble(m: DMsg, tail: Boolean, onLong: () -> Unit, onLink: ((String) -> Unit)? = null) {
    val user = m.fromUser
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp,
        bottomEnd = if (user && tail) 6.dp else 20.dp, bottomStart = if (!user && tail) 6.dp else 20.dp)
    // Atlas Cream: Atlas writes straight on the page, your messages sit in soft bubbles
    val minimal = com.nizam.app.ui.design.Minimal.on()
    Row(Modifier.fillMaxWidth().padding(vertical = if (minimal && !user) 4.dp else 2.dp), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Box(Modifier.widthIn(max = if (minimal && !user) 600.dp else 310.dp).padding(bottom = if (m.reaction != null) 12.dp else 0.dp)) {
            Surface(
                shape = shape,
                color = when { minimal && user -> MaterialTheme.colorScheme.surfaceVariant; minimal -> androidx.compose.ui.graphics.Color.Transparent
                    user -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.surfaceContainerHigh },
                contentColor = if (user && !minimal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(shape).combinedClickable(onClick = {}, onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong()
                })
            ) {
                Box(Modifier.padding(horizontal = if (minimal && !user) 2.dp else 14.dp, vertical = 10.dp)) {
                    if (user) Text(m.text, style = MaterialTheme.typography.bodyLarge)
                    else com.nizam.app.ui.components.RichText(m.text, onUrl = onLink)
                }
            }
            m.reaction?.let { r ->
                val pop = remember(r) { Animatable(if (com.nizam.app.ui.design.Motion.still) 1f else 0.3f) }
                LaunchedEffect(r) { pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 400f)) }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 2.dp,
                    modifier = Modifier.align(if (user) Alignment.BottomStart else Alignment.BottomEnd).offset(x = if (user) (-6).dp else 6.dp, y = 12.dp)
                        .graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                    Text(r, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
fun TypingBubble() {
    val t = rememberInfiniteTransition(label = "typing")
    Row(Modifier.padding(vertical = 2.dp)) {
        Row(Modifier.clip(RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(3) { i ->
                val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(480), RepeatMode.Reverse, StartOffset(i * 160)), label = "d$i")
                Box(Modifier.size(8.dp).graphicsLayer { alpha = a; translationY = (1f - a) * 3.dp.toPx() }.clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant))
            }
        }
    }
}

/** One of Atlas's own cards: a header, a few lines, facts in a grid, and buttons. */
@Composable
fun CardView(card: DCard, modifier: Modifier = Modifier, onButton: (DButton) -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.widthIn(max = 340.dp).fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(card.header, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            card.sections.forEach { s ->
                Text(s, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            if (card.fields.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                card.fields.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        row.forEach { (l, v) ->
                            Column(Modifier.weight(1f)) {
                                Text(l, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (card.buttons.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    card.buttons.forEach { b ->
                        when (b.style) {
                            "primary" -> Button(onClick = { onButton(b) }) { Text(b.label) }
                            "danger" -> Button(onClick = { onButton(b) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(b.label) }
                            else -> OutlinedButton(onClick = { onButton(b) }) { Text(b.label) }
                        }
                    }
                }
            }
        }
    }
}

/** One-tap replies under the newest message. */
@Composable
fun ChipsRow(key: String, chips: List<String>, onChip: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEachIndexed { i, c ->
            Appear("$key-chip-$i", delayMs = 120L + i * 70L) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable(role = Role.Button) { onChip(c) }) {
                    Text(c, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                }
            }
        }
    }
}

@Composable
fun DuetComposer(draft: String, onDraft: (String) -> Unit, placeholder: String, onSend: () -> Unit, onMic: () -> Unit, onPlus: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
        if (onPlus != null) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onPlus)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, contentDescription = "Tools and spaces") }
            }
            Spacer(Modifier.width(8.dp))
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.weight(1f)) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (draft.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(value = draft, onValueChange = onDraft, maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.width(8.dp))
        AnimatedContent(targetState = draft.isBlank(), transitionSpec = {
            (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut())
        }, label = "sendmic") { empty ->
            Surface(shape = CircleShape, color = if (empty) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primary,
                contentColor = if (empty) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { if (empty) onMic() else onSend() }) {
                Box(contentAlignment = Alignment.Center) {
                    if (empty) Icon(Icons.Filled.Mic, contentDescription = "Speak") else Icon(Icons.Filled.ArrowUpward, contentDescription = "Send")
                }
            }
        }
    }
}

/** "Today", "Yesterday" or the date, between days of messages. */
@Composable
fun DaySeparator(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun dayLabel(at: Long): String {
    val d = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val today = java.time.LocalDate.now()
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern(if (d.year == today.year) "EEEE, d MMMM" else "d MMMM yyyy"))
    }
}

fun timeLabel(at: Long): String = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
    .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
