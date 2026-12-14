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
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.luminance
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ChatBubbleOutline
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
import kotlinx.coroutines.launch
import com.nizam.app.ui.style.springClick
import com.nizam.app.ui.style.springPress
import com.nizam.app.ui.style.AnimatedEmoji
import com.nizam.app.ui.style.Alive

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

/** Atlas's grey bubble, and your terracotta one. */
@Composable
fun atlasBubbleColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) MaterialTheme.colorScheme.surfaceContainerHigh
    else MaterialTheme.colorScheme.surfaceVariant
@Composable
fun userBubbleColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
    androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.background, 0.42f) else MaterialTheme.colorScheme.tertiary
@Composable
fun onUserBubbleColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFF6EEE3) else Color.White

/** The small line above a message that belongs to a task, the way Duet links a reply to its task; a tap opens the task. */
@Composable
fun TaskRef(task: DTask, onOpen: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onOpen).padding(start = 6.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(task.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        Text(" · " + DuetBrain.label(task.state), style = MaterialTheme.typography.labelMedium, color = stateColor(task.state), maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MsgBubble(m: DMsg, tail: Boolean, onLong: () -> Unit, onLink: ((String) -> Unit)? = null) {
    val user = m.fromUser
    val haptic = LocalHapticFeedback.current
    // Duet's way: round bubbles on both sides, yours a terracotta pill on the right, Atlas's grey on the left
    val shape = RoundedCornerShape(24.dp)
    val minimal = false
    Row(Modifier.fillMaxWidth().padding(vertical = if (minimal && !user) 4.dp else 2.dp), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Box(Modifier.widthIn(max = if (user) 300.dp else 340.dp).padding(bottom = if (m.reaction != null) 12.dp else 0.dp)) {
            Surface(
                shape = shape,
                color = if (user) userBubbleColor() else atlasBubbleColor(),
                contentColor = if (user) onUserBubbleColor() else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(shape).combinedClickable(onClick = {}, onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong()
                })
            ) {
                Box(Modifier.padding(horizontal = 18.dp, vertical = 11.dp)) {
                    // Atlas's emoji move: a message that is only emoji shows them big, and one emoji at the end of a
                    // short reply sits under the words, larger, playing once and then resting
                    val solo = if (user) null else remember(m.text) { Alive.only(m.text) }
                    val tail = if (user || solo != null || m.text.length > 400) null else remember(m.text) { Alive.trailing(m.text) }
                    // play once, the first time it lands; scrolling back shows it resting
                    val fresh = remember(m.id) { DuetUi.seen.add("emoji-${m.id}") }
                    if (user) Text(m.text, style = MaterialTheme.typography.bodyLarge)
                    else if (solo != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { solo.forEach { AnimatedEmoji(it, 56.dp, play = fresh) } }
                    else if (tail != null && tail.first.isNotBlank()) Column {
                        com.nizam.app.ui.components.RichText(tail.first, onUrl = onLink)
                        AnimatedEmoji(tail.second, 44.dp, Modifier.padding(top = 6.dp), play = fresh)
                    }
                    else com.nizam.app.ui.components.RichText(m.text, onUrl = onLink)
                }
            }
            m.reaction?.let { r ->
                val pop = remember(r) { Animatable(if (com.nizam.app.ui.design.Motion.still) 1f else 0.3f) }
                LaunchedEffect(r) { pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 400f)) }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 2.dp,
                    modifier = Modifier.align(if (user) Alignment.BottomStart else Alignment.BottomEnd).offset(x = if (user) (-6).dp else 6.dp, y = 12.dp)
                        .graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                    AnimatedEmoji(r, 22.dp, Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
fun TypingBubble() {
    // three small dots in the cream look's colours, hopping one after another; brief, since replies come fast
    val t = rememberInfiniteTransition(label = "typing")
    val still = com.nizam.app.ui.design.Motion.still
    val cols = listOf(Color(0xFFC45F3C), Color(0xFFB8862F), Color(0xFF5E8C5A))
    Row(Modifier.padding(vertical = 2.dp)) {
        Row(Modifier.clip(RoundedCornerShape(24.dp)).background(atlasBubbleColor())
            .padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { i ->
                val h by t.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Restart, StartOffset(i * 150)), label = "d$i")
                // a hop in the first third of each beat, then rest
                val up = if (still) 0f else if (h < 0.33f) kotlin.math.sin(h / 0.33f * Math.PI.toFloat()) else 0f
                Box(Modifier.size(8.dp).graphicsLayer { translationY = -up * 6.dp.toPx() }.clip(CircleShape).background(cols[i]))
            }
        }
    }
}

/** One of Atlas's own cards: a header, a few lines, facts in a grid, and buttons. */
@Composable
fun CardView(card: DCard, modifier: Modifier = Modifier, onButton: (DButton) -> Unit) {
    // the preview look: an off-white card on the cream page, a hairline edge, one terracotta action
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.widthIn(max = 360.dp).fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(card.header, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    card.buttons.forEach { b ->
                        when (b.style) {
                            "primary" -> Button(onClick = { onButton(b) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = Color.White)) { Text(b.label) }
                            "danger" -> Button(onClick = { onButton(b) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(b.label) }
                            else -> OutlinedButton(onClick = { onButton(b) }, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) { Text(b.label) }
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
                Surface(shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.clip(RoundedCornerShape(50)).springClick { onChip(c) }) {
                    Text(c, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                }
            }
        }
    }
}

@Composable
fun DuetComposer(draft: String, onDraft: (String) -> Unit, placeholder: String, onSend: () -> Unit, onMic: () -> Unit, onPlus: (() -> Unit)?,
                 onVoice: (() -> Unit)? = null, hasFiles: Boolean = false, listening: Boolean = false) {
    // One pill, the way Duet's input looks: + on the left, the words, a mic, then the round voice button (send once you've typed)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pill = if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest
    Surface(shape = RoundedCornerShape(30.dp), color = pill, shadowElevation = if (dark) 0.dp else 2.dp,
        border = if (dark) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onPlus != null) Box(Modifier.size(40.dp).clip(CircleShape).springClick(onClick = onPlus), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            else Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).padding(vertical = 8.dp, horizontal = 4.dp)) {
                if (draft.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(value = draft, onValueChange = onDraft, maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.tertiary), modifier = Modifier.fillMaxWidth())
            }
            if (draft.isBlank() && !hasFiles) Box(Modifier.size(40.dp).clip(CircleShape).springClick(onClick = onMic), contentAlignment = Alignment.Center) {
                // while Atlas listens, two soft rings pulse out from the mic
                if (listening && !com.nizam.app.ui.design.Motion.still) {
                    val lt = rememberInfiniteTransition(label = "listen")
                    repeat(2) { i ->
                        val p by lt.animateFloat(0f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Restart, StartOffset(i * 600)), label = "w$i")
                        val ringCol = MaterialTheme.colorScheme.tertiary
                        androidx.compose.foundation.Canvas(Modifier.size(40.dp)) {
                            drawCircle(ringCol.copy(alpha = (1f - p) * 0.5f), radius = size.minDimension / 2f * (0.45f + 0.55f * p), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        }
                    }
                }
                Icon(Icons.Outlined.Mic, contentDescription = "Speak", tint = if (listening) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AnimatedContent(targetState = draft.isBlank() && !hasFiles, transitionSpec = {
                (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut())
            }, label = "sendvoice") { empty ->
                val face = if (dark) Color(0xFFF6EEE3) else Color(0xFF262522)
                val ink = if (dark) Color(0xFF262522) else Color(0xFFF6EEE3)
                // the send arrow lifts off when you send, then drops back in
                val lift = remember { Animatable(0f) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Surface(shape = CircleShape, color = if (empty) face else MaterialTheme.colorScheme.tertiary,
                    contentColor = if (empty) ink else Color.White,
                    modifier = Modifier.size(44.dp).clip(CircleShape).springClick {
                        if (empty) (onVoice ?: onMic)() else {
                            if (!com.nizam.app.ui.design.Motion.still) scope.launch { lift.snapTo(0f); lift.animateTo(1f, tween(320)); lift.snapTo(-1f); lift.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
                            onSend()
                        }
                    }) {
                    Box(contentAlignment = Alignment.Center) {
                        if (empty) Icon(Icons.Outlined.GraphicEq, contentDescription = "Talk with Atlas")
                        else Icon(Icons.Filled.ArrowUpward, contentDescription = "Send", modifier = Modifier.graphicsLayer {
                            translationY = -lift.value * 22.dp.toPx(); alpha = 1f - kotlin.math.abs(lift.value) * 0.9f })
                    }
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
