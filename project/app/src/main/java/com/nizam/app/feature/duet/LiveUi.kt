package com.nizam.app.feature.duet

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The screen pinned to the top of the chat: one at a time, kept across restarts. */
object Pins {
    private val _route = MutableStateFlow<String?>(null)
    val route: StateFlow<String?> = _route
    private var loaded = false
    fun load(c: Context) { if (!loaded) { loaded = true; _route.value = DuetPrefs.pinned(c) } }
    fun pin(c: Context, r: String) { DuetPrefs.setPinned(c, r); DuetPrefs.setPinOpen(c, true); _route.value = r }
    fun unpin(c: Context) { DuetPrefs.setPinned(c, null); _route.value = null }
}

/** "5 min", "1 h 20 min": how long until something, for the pill. */
internal fun untilText(at: Long, now: Long): String {
    val m = ((at - now) / 60_000L).coerceAtLeast(0)
    return when {
        at <= now -> "now"
        m < 1 -> "${((at - now) / 1000).coerceAtLeast(1)} s"
        m < 60 -> "$m min"
        else -> "${m / 60} h${if (m % 60 > 0) " ${m % 60} min" else ""}"
    }
}

/**
 * The live pill at the top of the chat. Collapsed, a small dark pill with the one thing that matters now
 * (a task working, the next prayer, a timer) and "+2" for the rest. Tap it and it opens into a list; tap a
 * row and Atlas shows that screen in the chat. When nothing is live, it isn't there.
 */
@Composable
fun LivePill(channel: String, modifier: Modifier = Modifier) {
    val items by LiveBar.items.collectAsState()
    var open by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val loud = items.filter { it.loud }
    if (items.isEmpty()) return
    val top = loud.firstOrNull() ?: items.first()
    val pulse = rememberInfiniteTransition(label = "pill")
    val dot by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot")
    // the same quiet surface as the bubbles, so it reads in both themes; the dot is the icon's terracotta
    val ink = MaterialTheme.colorScheme.surfaceContainerHigh; val on = MaterialTheme.colorScheme.onSurface; val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val still = com.nizam.app.ui.style.stillMotion()
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(if (open) 24.dp else 40.dp), color = ink, shadowElevation = 3.dp,
            modifier = Modifier.widthIn(max = if (open) 520.dp else 330.dp).animateContentSize(if (still) androidx.compose.animation.core.snap() else
                androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))) {
            Column {
                Row(Modifier.clickable { open = !open }.padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (items.any { it.busy }) Box(Modifier.size(7.dp).alpha(if (still) 1f else dot).clip(CircleShape).background(Color(0xFFC96F4A)))
                    Text(top.icon, style = MaterialTheme.typography.labelLarge, color = on)
                    Text(top.label + if (top.at > 0) " · ${untilText(top.at, now)}" else "", style = MaterialTheme.typography.labelLarge,
                        color = on, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (items.size > 1 && !open) Text("+${items.size - 1}", style = MaterialTheme.typography.labelMedium, color = soft)
                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Close" else "Show what's live",
                        Modifier.size(16.dp), tint = soft)
                }
                AnimatedVisibility(open, enter = expandVertically(if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 380f)) + fadeIn(),
                    exit = shrinkVertically(if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(stiffness = 500f)) + fadeOut()) {
                    Column(Modifier.padding(bottom = 6.dp)) {
                        items.forEach { item ->
                            Row(Modifier.fillMaxWidth().clickable { open = false; DuetScreens.show(channel, item.route) }
                                .padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.icon, color = on, modifier = Modifier.width(26.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.label, style = MaterialTheme.typography.bodyMedium, color = on, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (item.detail.isNotBlank() && !item.detail.equals(item.label, ignoreCase = true)) Text(item.detail, style = MaterialTheme.typography.labelSmall, color = soft,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (item.at > 0) Text(untilText(item.at, now), style = MaterialTheme.typography.labelMedium, color = soft)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A screen pinned above the chat: stays live while you talk, folds to one line, and the cross unpins it. */
@Composable
fun PinnedBar(ctx: Context) {
    remember { Pins.load(ctx); 0 }
    val route by Pins.route.collectAsState()
    val r = route ?: return
    var open by remember(r) { mutableStateOf(DuetPrefs.pinOpen(ctx)) }
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), color = c.background, border = BorderStroke(1.dp, c.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).animateContentSize()) {
        Column {
            Row(Modifier.fillMaxWidth().background(c.surfaceContainerLow).clickable { open = !open; DuetPrefs.setPinOpen(ctx, open) }
                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("📌", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                Text(DuetScreens.title(r), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Fold" else "Unfold",
                    Modifier.size(18.dp), tint = c.onSurfaceVariant)
                IconButton(onClick = { Pins.unpin(ctx) }) { Icon(Icons.Outlined.Close, "Unpin", Modifier.size(18.dp)) }
            }
            if (open) Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))) {
                androidx.compose.runtime.CompositionLocalProvider(com.nizam.app.core.LocalEmbedded provides true) {
                    DuetScreens.Live(r, Modifier.fillMaxSize())
                }
            }
        }
    }
}
