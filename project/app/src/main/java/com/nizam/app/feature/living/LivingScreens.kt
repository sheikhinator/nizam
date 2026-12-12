package com.nizam.app.feature.living

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nizam.app.AppContainer
import kotlinx.coroutines.launch
import java.io.File

/** The screens Atlas shows inside its replies for its own powers. None of them is a tab or a page of its own. */

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Row2(title: String, detail: String, lead: @Composable () -> Unit = {}, trail: @Composable () -> Unit = {}, onClick: (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = c.surfaceContainerLow, border = BorderStroke(1.dp, c.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).let { if (onClick != null) it.clip(RoundedCornerShape(16.dp)).clickable { onClick() } else it }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            lead()
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            trail()
        }
    }
}

/** Atlas's own browser, live: you watch what Atlas does, and you can scroll or tap in it too. */
@Composable
fun LiveBrowserScreen(tab: String) {
    val ctx = LocalContext.current
    if (!Gecko.supported()) { Hint("Atlas's browser runs on the phone itself."); return }
    val live by Gecko.live.collectAsState()
    var ready by remember(tab) { mutableStateOf(Gecko.session(tab) != null) }
    LaunchedEffect(tab) { if (!ready) ready = Gecko.tab(ctx, tab) != null }
    Column(Modifier.fillMaxSize()) {
        val l = live
        if (l != null && l.tab == tab) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(8.dp))
            Text(l.step.ifBlank { l.url.substringAfter("://").substringBefore('/') }, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val session = if (ready) Gecko.session(tab) else null
        if (session == null) { Hint("Opening the browser…"); return@Column }
        var view by remember { mutableStateOf<org.mozilla.geckoview.GeckoView?>(null) }
        AndroidView(factory = { c -> org.mozilla.geckoview.GeckoView(c).also { v -> runCatching { v.setSession(session) }; view = v } },
            modifier = Modifier.fillMaxSize())
        DisposableEffect(session) { onDispose { runCatching { view?.releaseSession() } } }
    }
}

/** What Atlas has downloaded, with progress, and a way to open each or copy it to the phone. */
@Composable
fun DownloadsScreen() {
    val ctx = LocalContext.current
    val jobs by Downloads.jobs.collectAsState()
    var files by remember { mutableStateOf(Downloads.dir(ctx).listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedByDescending { it.lastModified() }) }
    LaunchedEffect(jobs) { files = Downloads.dir(ctx).listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedByDescending { it.lastModified() } }
    var note by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        val running = jobs.filter { it.state == "running" || it.state == "waiting" }
        items(running, key = { "j" + it.id }) { j ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(j.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (j.pct >= 0) LinearProgressIndicator(progress = { j.pct / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                if (j.note.isNotBlank()) Text(j.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        jobs.filter { it.state == "blocked" || it.state == "failed" }.takeLast(3).let { bad ->
            items(bad, key = { "b" + it.id }) { j -> Row2(j.name, j.note.ifBlank { j.state }) }
        }
        items(files, key = { "f" + it.path }) { f ->
            Row2(f.name, "${Downloads.kindOf(f.name)} · ${size(f.length())}", onClick = { if (!Downloads.open(ctx, f)) note = "Nothing on this phone opens ${f.extension} files." },
                trail = { OutlinedButton(onClick = { note = if (Downloads.toPhone(ctx, f)) "Copied to Downloads/Atlas." else "Android didn't allow the copy." }) { Text("Save") } })
        }
        if (running.isEmpty() && files.isEmpty()) item { Hint("Nothing downloaded yet. Ask Atlas for any free file.") }
        if (note.isNotBlank()) item { Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(8.dp)) }
    }
}

private fun size(b: Long) = when { b > 1_000_000_000 -> "%.1f GB".format(b / 1e9); b > 1_000_000 -> "%.1f MB".format(b / 1e6); else -> "${b / 1000} KB" }

/** The App library: APKs Atlas has digested, what it learned, and Atlas's own versions. */
@Composable
fun AppLibraryScreen(container: AppContainer, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(AppLibrary.all(ctx)) }
    var busy by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        if (list.isEmpty()) item { Hint("Send Atlas an APK in chat and it reads it, checks it and keeps it here.") }
        items(list, key = { it.pkg }) { e ->
            val icon = remember(e.icon) { runCatching { BitmapFactory.decodeFile(e.icon)?.asImageBitmap() }.getOrNull() }
            Row2(e.label, if (open == e.pkg) e.summary else "Version ${e.version} · ${e.screens.size} screens",
                lead = { if (icon != null) Image(icon, null, Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))) else Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) },
                onClick = { open = if (open == e.pkg) null else e.pkg })
            if (open == e.pkg) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (AppLibrary.installed(ctx, e.pkg)) OutlinedButton(onClick = { AppLibrary.launch(ctx, e.pkg) }) { Text("Open") }
                else OutlinedButton(onClick = { busy = AppLibrary.install(ctx, e) }) { Text("Install") }
                Button(onClick = {
                    busy = "Making Atlas's own version…"
                    scope.launch { busy = AppLibrary.inspired(container, e.label); list = AppLibrary.all(ctx) }
                }) { Text("Make my own") }
            }
        }
        if (busy.isNotBlank()) item { Text(busy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(8.dp)) }
    }
}

/** A Firefox add-on waits here for the user's own yes before Atlas's browser gets it. */
@Composable
fun AddonScreen(url: String, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Add this add-on to Atlas's browser?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(url.substringAfter("://").take(120), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("It runs only inside Atlas's own browser, never in your other apps.", style = MaterialTheme.typography.bodyMedium)
        if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.primary)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { result = Gecko.installAddon(ctx, url) } }) { Text("Add it") }
            OutlinedButton(onClick = done) { Text("Not now") }
        }
        Spacer(Modifier.height(4.dp))
    }
}
