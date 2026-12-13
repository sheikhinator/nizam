package com.nizam.app.feature.connect

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.nizam.app.AppContainer
import kotlinx.coroutines.launch

private tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** Why Google's sign-in didn't open, in plain words. */
private fun googleWhy(e: Throwable): String {
    val code = (e as? ApiException)?.statusCode
    if (e.message.orEmpty().contains("UNREGISTERED_ON_API_CONSOLE")) return "Google doesn't know this copy of Atlas yet. It needs a one-time Google Cloud setup with Atlas's package name and signing key."
    return when (code) {
        10 -> "Google sign-in isn't set up for Atlas yet. It needs a one-time Google Cloud setup with Atlas's package name and signing key."
        12501, 16 -> "Google sign-in was closed before it finished."
        7 -> "Couldn't reach Google. Check the connection and try again."
        else -> "Google sign-in didn't open: " + com.nizam.app.ui.components.Feedback.friendly(e).take(120)
    }
}

/**
 * Plugins, laid out the way Duet does it: a title with an "N connected" capsule, filter chips, a "Start here" list where
 * each app has one line and a Connect button, more apps below (the public MCP registry and Atlas's own catalogue),
 * and a search pill at the bottom. Connected apps become tools the one Atlas mind can use in chat; anything that
 * sends, pays or deletes still waits for a yes.
 */
@Composable
fun PluginsScreen(container: AppContainer) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    val v = Connectors.version
    val authV by McpAuth.version.collectAsState()
    val gV by GoogleTools.state.collectAsState()
    remember { McpAuth.init(c); 0 }
    var group by remember { mutableStateOf(com.nizam.app.ui.nav.MergedTabs.filter["plugins"] ?: "All") }
    androidx.compose.runtime.LaunchedEffect(group) { com.nizam.app.ui.nav.MergedTabs.filter["plugins"] = group }
    var q by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<Service?>(null) }
    val busy = remember { mutableStateListOf<String>() }
    val registry = remember { mutableStateListOf<Plugin>() }
    var registryLoading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val got = runCatching { Plugins.registry(c) }.getOrDefault(emptyList())
        registry.clear(); registry.addAll(got); registryLoading = false
    }
    val services = remember(v) { Plugins.services(c) }

    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        busy.remove("google"); GoogleTools.pending = false
        runCatching { Identity.getAuthorizationClient(c).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { r -> GoogleTools.accept(c, r); note = if (GoogleTools.connected(c)) "Gmail, Calendar and Drive are connected. Ask me about them in chat." else "Google didn't give Atlas access." }
            .onFailure { note = googleWhy(it) }
    }

    detail?.let { s -> Detail(container, s) { detail = null }; return }

    val states = remember(v, authV, gV, registry.size) { (Plugins.START + registry + services).associate { it.id to Plugins.state(c, it) } }
    fun st(p: Plugin) = states[p.id] ?: PlugState.OFF
    // free data feeds that need no key work for everyone, so they're built in, not something you connected
    fun builtIn(p: Plugin) = p.service?.let { it.kind == "api" && it.fields.isEmpty() } == true
    val connected = (Plugins.START + registry + services).filter { st(it) != PlugState.OFF && !builtIn(it) }.distinctBy { if (it.kind == "google") "google" else it.id }
    fun fits(p: Plugin) = (q.isBlank() || p.name.contains(q, true) || p.line.contains(q, true)) && when (group) {
        "All" -> true
        "Connected" -> st(p) != PlugState.OFF
        else -> p.group == group
    }

    fun connect(p: Plugin) {
        note = null
        when (p.kind) {
            "google" -> {
                val act = c.activity() ?: run { note = "Open Atlas itself to sign in to Google."; return }
                busy.add("google")
                scope.launch {
                    runCatching { GoogleTools.authorize(act) }.onSuccess { r ->
                        if (r.hasResolution()) r.pendingIntent?.let { pi -> GoogleTools.pending = true; googleLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build()) } ?: busy.remove("google")
                        else { GoogleTools.accept(c, r); busy.remove("google"); note = "Gmail, Calendar and Drive are connected." }
                    }.onFailure { busy.remove("google"); note = googleWhy(it) }
                }
            }
            "remote" -> {
                busy.add(p.id)
                scope.launch {
                    note = when (val r = McpAuth.begin(c, p.name, p.url)) {
                        is McpAuth.Start.Ready -> "${p.name} is connected. Its tools are ready in chat."
                        McpAuth.Start.Browser -> "Finish signing in to ${p.name} on its page, then come back here."
                        is McpAuth.Start.Failed -> r.why
                    }
                    busy.remove(p.id)
                }
            }
            else -> detail = p.service
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp)) {
            item(key = "head") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!com.nizam.app.core.LocalEmbedded.current) Text("Plugins", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f)) else androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    ConnectedCapsule(connected) { group = "Connected" }
                }
                Text("Connect your apps and Atlas can use them in chat. It asks you before it sends, pays or deletes anything.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            }
            item(key = "chips") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    items(Plugins.GROUPS) { g -> FilterPill(g, g == group) { group = g } }
                }
            }
            item(key = "note") {
                AnimatedVisibility(note != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(note.orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(Icons.Outlined.Close, "Dismiss", Modifier.size(18.dp).clickable { note = null })
                    }
                }
            }
            val start = Plugins.START.filter { fits(it) }
            if (start.isNotEmpty()) {
                item(key = "lab-start") { Label(if (group == "Connected") "Connected" else "Start here") }
                items(start, key = { it.id }) { p -> PluginRow(p, st(p), p.id in busy || (p.kind == "google" && "google" in busy), { connect(p) }, { Plugins.disconnect(c, p); note = "${p.name} is disconnected." }) }
            }
            val reg = registry.filter { fits(it) }.distinctBy { it.id }.let { if (q.isBlank() && group == "All") it.take(30) else it }
            if (reg.isNotEmpty() || (registryLoading && group == "All")) {
                item(key = "lab-reg") { Label("More apps that sign in with one tap") }
                if (registryLoading) item(key = "reg-loading") {
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                        Text("Looking up the public directory", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(reg, key = { it.id }) { p -> PluginRow(p, st(p), p.id in busy, { connect(p) }, { Plugins.disconnect(c, p); note = "${p.name} is disconnected." }) }
            }
            val svc = services.filter { fits(it) }.distinctBy { it.id }.let { if (q.isBlank() && group == "All") it.filter { s -> s.service?.popular == true }.take(30) else it }
            if (svc.isNotEmpty()) {
                item(key = "lab-svc") { Label("Connect with a key") }
                items(svc, key = { it.id }) { p -> PluginRow(p, st(p), false, { connect(p) }, { Plugins.disconnect(c, p); note = "${p.name} is disconnected." }) }
            }
            if (start.isEmpty() && reg.isEmpty() && svc.isEmpty() && !registryLoading) item(key = "none") {
                Text(if (group == "Connected") "Nothing is connected yet. Tap Connect on an app above." else "Nothing matches that.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 18.dp))
            }
        }
        SearchPill(q, { q = it }, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp, top = 4.dp))
    }
}

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
private fun FilterPill(label: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.clip(RoundedCornerShape(50)).then(if (on) Modifier.background(cs.onSurface) else Modifier.border(1.dp, cs.onSurface.copy(alpha = 0.22f), RoundedCornerShape(50)))
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.surface else cs.onSurface)
    }
}

/** "3 connected" with the first few apps' tiles overlapping, like Duet's capsule. */
@Composable
private fun ConnectedCapsule(list: List<Plugin>, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val shown = list.take(3)
            if (shown.isEmpty()) Spacer(Modifier.width(6.dp))
            Box(Modifier.width(if (shown.isEmpty()) 0.dp else (24 + (shown.size - 1) * 14).dp).height(24.dp)) {
                shown.forEachIndexed { i, p -> Tile(p, 24.dp, Modifier.offset(x = (i * 14).dp).border(1.5.dp, MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), circle = true) }
            }
            if (shown.isNotEmpty()) Spacer(Modifier.width(8.dp))
            AnimatedContent(list.size, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "count") { n ->
                Text("$n connected", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private val TILE_TONES = listOf(0xFF3E5C76, 0xFF6B4E71, 0xFF4F6D4A, 0xFF8A5A3B, 0xFF51606F, 0xFF7A4B4B, 0xFF3F6B6B, 0xFF5C5A7A)

/** A square app tile: the service's own emoji where the catalogue has one, else its first letter on a muted colour. */
@Composable
private fun Tile(p: Plugin, size: Dp, modifier: Modifier = Modifier, circle: Boolean = false) {
    val tone = Color(TILE_TONES[Math.floorMod(p.name.hashCode(), TILE_TONES.size)])
    val shape = if (circle) CircleShape else RoundedCornerShape(size * 0.28f)
    Box(modifier.size(size).clip(shape).background(if (p.emoji.isNotBlank()) MaterialTheme.colorScheme.surfaceContainerHighest else tone), contentAlignment = Alignment.Center) {
        if (p.emoji.isNotBlank()) Text(p.emoji, style = if (size < 30.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium)
        else Text(p.name.trim().take(1).uppercase(), color = Color(0xFFF6EEE3), fontWeight = FontWeight.SemiBold,
            style = if (size < 30.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PluginRow(p: Plugin, state: PlugState, busy: Boolean, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Tile(p, 46.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.line, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Box {
            when {
                busy -> Box(Modifier.size(width = 92.dp, height = 36.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                state == PlugState.ON -> Row(Modifier.clip(RoundedCornerShape(50)).clickable { menu = true }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant); Spacer(Modifier.width(4.dp))
                    Text("Connected", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                }
                state == PlugState.LAPSED -> Surface(shape = RoundedCornerShape(50), border = BorderStroke(1.dp, if (dark) Color(0xFFE3A93C) else Color(0xFFA66A12)), color = Color.Transparent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onConnect)) {
                    Text("Reconnect", style = MaterialTheme.typography.labelLarge, color = if (dark) Color(0xFFE3A93C) else Color(0xFFA66A12), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                else -> Surface(shape = RoundedCornerShape(50), border = BorderStroke(1.dp, cs.onSurface.copy(alpha = 0.25f)), color = Color.Transparent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onConnect)) {
                    Text(if (p.kind == "service") "Set up" else "Connect", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Disconnect") }, onClick = { menu = false; onDisconnect() })
            }
        }
    }
}

@Composable
private fun SearchPill(q: String, onQ: (String) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50)).background(cs.surfaceContainerHigh).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Search plugins", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
            BasicTextField(q, onQ, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.onSurface), modifier = Modifier.fillMaxWidth())
        }
        if (q.isNotEmpty()) Icon(Icons.Outlined.Close, "Clear", Modifier.size(18.dp).clickable { onQ("") }, tint = cs.onSurfaceVariant)
    }
}
