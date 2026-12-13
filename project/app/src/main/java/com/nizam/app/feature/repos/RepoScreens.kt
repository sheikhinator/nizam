package com.nizam.app.feature.repos

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.nizam.app.AppContainer
import com.nizam.app.feature.lens.Hands
import com.nizam.app.ui.components.Feedback
import kotlinx.coroutines.launch
import java.io.File

private fun hex(s: String, fallback: Color = Color(0xFF3B5BDB)) = runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(fallback)

private fun likely(lang: String) = when (lang) {
    "JavaScript", "TypeScript", "HTML", "CSS", "Vue", "Svelte", "Astro" -> "Likely runs its own code"
    "Rust", "Go", "C", "C++", "Zig" -> "May run as WebAssembly"
    "" -> "Atlas will check"
    else -> "Atlas rebuilds it"
}

/** A module's own logo, or its first letter in its own colour. */
@Composable
fun ModLogo(m: RepoModule, size: Int = 44) {
    val c = LocalContext.current
    val f = remember(m.id, m.logo) { if (m.logo.isBlank()) null else File(RepoStore.dir(c, m.id), m.logo).takeIf { it.exists() } }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)).background(hex(m.color).copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        if (f != null) AsyncImage(model = f, contentDescription = null, modifier = Modifier.size((size - 8).dp))
        else Text(m.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = hex(m.color), fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Badge(text: String, tone: Color) {
    Surface(shape = RoundedCornerShape(50), color = tone.copy(alpha = 0.12f)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = tone, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun Section(title: String) =
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))

@Composable
private fun Pill(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, icon: @Composable (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = c.surfaceContainerHigh, modifier = modifier) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            icon?.let { it(); Spacer(Modifier.width(8.dp)) }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                BasicTextField(value, onValue, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface),
                    cursorBrush = SolidColor(c.primary), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * The repo library: the repos you've taken in, then the market, on one scrolling screen with no tabs.
 * Paste any GitHub link to take that repo in.
 */
@Composable
fun ReposScreen(container: AppContainer, go: (String) -> Unit) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    remember { RepoStore.load(c); 0 }
    val mods by RepoStore.mods.collectAsState()
    var link by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("For you") }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf<String?>(null) }
    val found = remember { mutableStateListOf<GitHub.Found>() }
    LaunchedEffect(cat, q) {
        if (q.isNotBlank()) kotlinx.coroutines.delay(450)
        loading = true; err = null
        runCatching { GitHub.search(q, if (q.isBlank()) cat else null) }
            .onSuccess { found.clear(); found.addAll(it) }
            .onFailure { err = if (it.message?.contains("403") == true) "GitHub asks Atlas to wait a minute before searching again." else "Couldn't reach GitHub. The phone may be offline." }
        loading = false
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        item {
            if (!com.nizam.app.core.LocalEmbedded.current) Text("Your repos", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(if (mods.isEmpty()) "Nothing taken in yet. Pick one below or paste a link." else "${mods.size} taken in. Each runs in its own sealed space, and Atlas can use their tools in chat.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
        }
        items(mods, key = { it.id }) { m -> LibraryRow(container, m, go); Spacer(Modifier.height(8.dp)) }
        item {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Take in any repo", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("Paste a GitHub link. Atlas checks how it can run before anything comes in.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill(link, { link = it }, "github.com/owner/repo", Modifier.weight(1f)) { Icon(Icons.Outlined.Link, null, Modifier.size(18.dp)) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { val s = GitHub.slug(link); if (s == null) Feedback.show("That doesn't look like a GitHub repo link") else { link = ""; go("repos/takein?repo=" + android.net.Uri.encode(s)) } },
                            enabled = link.isNotBlank()) { Text("Check") }
                    }
                }
            }
        }
        item {
            Section("Market")
            Pill(q, { q = it }, "Search public repos", Modifier.fillMaxWidth()) { Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)) }
            Spacer(Modifier.height(8.dp))
            if (q.isBlank()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(GitHub.CATEGORIES.keys.toList()) { k -> FilterChip(selected = cat == k, onClick = { cat = k }, label = { Text(k) }) }
            }
            Spacer(Modifier.height(6.dp))
            if (loading) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 12.dp)) }
        }
        if (!loading) items(found, key = { "f-" + it.repo }) { f ->
            val have = mods.any { it.repo.equals(f.repo, true) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { go(if (have) "repos/page/${TakeIn.idFor(f.repo)}" else "repos/takein?repo=" + android.net.Uri.encode(f.repo)) }
                .padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = f.avatar, contentDescription = null, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.repo.substringAfter('/'), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (f.about.isNotBlank()) Text(f.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Outlined.Star, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(" " + if (f.stars >= 1000) "%.1fk".format(f.stars / 1000.0) else "${f.stars}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (f.language.isNotBlank()) Text("  ·  ${f.language}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        if (have) Badge("Taken in", Color(0xFF2B8A3E)) else Badge(likely(f.language), MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
    }
}

@Composable
private fun LibraryRow(container: AppContainer, m: RepoModule, go: (String) -> Unit) {
    val c = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { go("repos/page/${m.id}") }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModLogo(m)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(m.about.ifBlank { m.kindLabel }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!m.on) Badge("Off", MaterialTheme.colorScheme.onSurfaceVariant) else Badge("On", Color(0xFF2B8A3E))
                    if (m.latest.isNotBlank()) Badge("Update ready", Color(0xFFE67700))
                    if (m.perms.none { it.allowed }) Badge("Sealed", MaterialTheme.colorScheme.primary)
                    if (m.changes.isNotEmpty()) Badge("Changed by you", Color(0xFF7048E8))
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More for ${m.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; go("repos/open/${m.id}") }, leadingIcon = { Icon(Icons.Outlined.OpenInNew, null) })
                    DropdownMenuItem(text = { Text("Change it") }, onClick = { menu = false; go("repos/page/${m.id}?change=1") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) })
                    DropdownMenuItem(text = { Text(if (m.on) "Turn off" else "Turn on") }, onClick = { menu = false
                        RepoStore.edit(c, m.id) { it.copy(on = !it.on) }; if (m.on) ModuleRuntime.drop(m.id); Hands.note(m, if (m.on) "Turned off" else "Turned on") },
                        leadingIcon = { Icon(Icons.Outlined.PowerSettingsNew, null) })
                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; go("repos/page/${m.id}?delete=1") },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) })
                }
            }
        }
    }
}

/** Taking a repo in, step by step: what Atlas will do, the work, what it may use, then added. */
@Composable
fun TakeInScreen(container: AppContainer, repo: String, go: (String) -> Unit, back: () -> Unit) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    var plan by remember(repo) { mutableStateOf<TakeIn.Plan?>(null) }
    var err by remember(repo) { mutableStateOf<String?>(null) }
    var stage by remember(repo) { mutableStateOf("look") } // look | work | perms | done
    var step by remember { mutableStateOf(0) }
    val lines = remember { mutableStateListOf<String>() }
    var made by remember { mutableStateOf<RepoModule?>(null) }
    val already = remember(repo) { RepoStore.find(c, repo)?.takeIf { it.repo.equals(repo, true) } }
    LaunchedEffect(repo) {
        if (already != null) return@LaunchedEffect
        runCatching { TakeIn.plan(repo) }.onSuccess { plan = it }.onFailure {
            err = when {
                it.message?.contains("404") == true -> "There's no public repo at github.com/$repo."
                it.message?.contains("403") == true -> "GitHub asks Atlas to wait a minute. Try again shortly."
                else -> "Couldn't read the repo. The phone may be offline."
            }
        }
    }
    if (already != null) { LaunchedEffect(Unit) { go("repos/page/${already.id}") }; return }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        err?.let { Text(it, color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(12.dp)); OutlinedButton(onClick = back) { Text("Back") }; return@Column }
        val p = plan ?: run {
            Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Reading github.com/$repo…") }
            return@Column
        }
        AnimatedContent(stage, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "takein") { s ->
            when (s) {
                "look" -> LazyColumn {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (p.logo != null) AsyncImage(p.logo, null, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)))
                            else Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                Text(TakeIn.prettyName(p).take(1), style = MaterialTheme.typography.titleLarge) }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(TakeIn.prettyName(p), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                Text("github.com/${p.repo}" + (if (p.facts.license.isNotBlank()) " · ${p.facts.license}" else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (p.facts.about.isNotBlank()) Text(p.facts.about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                        Section("What Atlas will do")
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(Modifier.padding(14.dp)) {
                                Badge(when (p.kind) { "web" -> "Runs its own code"; "wasm" -> "Runs its own code (WebAssembly)"; "server" -> "Rebuilt · engine needs a computer"; else -> "Rebuilt in its own look" }, MaterialTheme.colorScheme.primary)
                                Text(p.plain, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                                if (p.files.isNotEmpty()) Text("${p.files.size} files, about ${"%.1f".format(p.bytes / 1048576.0)} MB, kept on your phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                                Text("It starts sealed: no internet, no notifications, nothing of yours, until you allow it. No app gets installed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                        if (p.pictures.isNotEmpty()) {
                            Section("From its README")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(p.pictures.take(4)) { u ->
                                AsyncImage(u, null, Modifier.height(150.dp).width(240.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) } }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row {
                            OutlinedButton(onClick = back) { Text("Not now") }
                            Spacer(Modifier.width(10.dp))
                            Button(onClick = {
                                stage = "work"; lines.clear()
                                scope.launch {
                                    runCatching { TakeIn.run(c, container, p) { i, line -> step = i; lines.add(line) } }
                                        .onSuccess { made = it; stage = "perms" }
                                        .onFailure { err = it.message ?: "It didn't come through."; TakeIn.discard(c, TakeIn.idFor(p.repo)) }
                                }
                            }, modifier = Modifier.weight(1f)) { Text("Take it in") }
                        }
                    }
                }
                "work" -> Column {
                    Text("Taking in ${TakeIn.prettyName(p)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(14.dp))
                    val steps = if (p.kind == "web" || p.kind == "wasm") TakeIn.STEPS_WEB else TakeIn.STEPS_REBUILT
                    steps.forEachIndexed { i, t ->
                        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            when {
                                i < step -> Icon(Icons.Outlined.CheckCircle, null, tint = Color(0xFF2B8A3E), modifier = Modifier.size(20.dp))
                                i == step -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else -> Box(Modifier.size(18.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(t, style = MaterialTheme.typography.bodyLarge, color = if (i <= step) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    lines.lastOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)) }
                }
                "perms" -> {
                    val m0 = made ?: return@AnimatedContent
                    var m by remember { mutableStateOf(m0) }
                    LazyColumn {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) { ModLogo(m, 48); Spacer(Modifier.width(12.dp))
                                Column { Text("What ${m.name} may use", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                    Text("All off. Turn on only what you want. You can change this any time.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                            Spacer(Modifier.height(10.dp))
                        }
                        items(m.perms, key = { it.id }) { perm ->
                            PermRow(perm) { on -> m = m.copy(perms = m.perms.map { if (it.id == perm.id) it.copy(allowed = on) else it }) }
                        }
                        item {
                            Text("Always: it keeps its own data in its own space, and can't see your files, other repos or anything in Atlas.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
                            if (m.tools.isNotEmpty()) { Section("Tools Atlas can use in chat"); m.tools.forEach { ToolLine(it) } }
                            if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE67700), modifier = Modifier.padding(top = 10.dp))
                            Spacer(Modifier.height(16.dp))
                            Row {
                                OutlinedButton(onClick = { TakeIn.discard(c, m.id); back() }) { Text("Don't add") }
                                Spacer(Modifier.width(10.dp))
                                Button(onClick = { TakeIn.add(c, m); made = m; stage = "done" }, modifier = Modifier.weight(1f)) { Text("Add to Atlas") }
                            }
                        }
                    }
                }
                else -> {
                    val m = made ?: return@AnimatedContent
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                        ModLogo(m, 72)
                        Spacer(Modifier.height(14.dp))
                        Text("${m.name} is in Atlas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(if (m.tools.isEmpty()) "Open it any time from your repos." else "Ask me in chat to use it, like \"${example(m)}\".",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp))
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { go("repos/open/${m.id}") }) { Text("Open ${m.name}") }
                        TextButton(onClick = { go("repos") }) { Text("Your repos") }
                    }
                }
            }
        }
    }
}

private fun example(m: RepoModule): String = m.tools.firstOrNull()?.let { t -> "${t.about.ifBlank { t.name.replace('_', ' ') }.trimEnd('.').replaceFirstChar { it.lowercase() }} with ${m.name}" } ?: "open ${m.name}"

@Composable
private fun PermRow(p: ModPerm, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.label, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(p.why.takeIf { it.isNotBlank() }, if (p.hosts.isNotEmpty()) "Sites: " + p.hosts.take(5).joinToString() + if (p.hosts.size > 5) " and ${p.hosts.size - 5} more" else "" else null)
            if (sub.isNotEmpty()) Text(sub.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(p.allowed, onChange)
    }
}

@Composable
private fun ToolLine(t: ModTool) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text(t.name.replace('_', ' '), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.width(130.dp))
        Text(t.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
    }
}

/** A repo's own page: open, change, turn off; your changes with undo; a new version that keeps them; what it may use; its tools; delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoPage(container: AppContainer, id: String, go: (String) -> Unit, back: () -> Unit, startChange: Boolean = false, startDelete: Boolean = false) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    val mods by RepoStore.mods.collectAsState()
    remember { RepoStore.load(c); 0 }
    val m = mods.firstOrNull { it.id == id }
    if (m == null) { Text("That repo isn't in Atlas any more.", modifier = Modifier.padding(16.dp)); return }
    var askChange by remember { mutableStateOf(startChange) }
    var askDelete by remember { mutableStateOf(startDelete) }
    var editPerms by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf<String?>(null) }
    var changeWords by remember { mutableStateOf("") }
    LaunchedEffect(id) { runCatching { RepoChange.checkUpdate(c, m) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModLogo(m, 56); Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(m.kindLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (m.about.isNotBlank()) Text(m.about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go("repos/open/${m.id}") }, enabled = m.on, modifier = Modifier.weight(1f)) { Text("Open") }
                OutlinedButton(onClick = { askChange = true }, modifier = Modifier.weight(1f)) { Text("Change it") }
                OutlinedButton(onClick = { RepoStore.edit(c, m.id) { it.copy(on = !it.on) }; if (m.on) ModuleRuntime.drop(m.id); Hands.note(m, if (m.on) "Turned off" else "Turned on") },
                    modifier = Modifier.weight(1f)) { Text(if (m.on) "Turn off" else "Turn on") }
            }
            if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE67700), modifier = Modifier.padding(top = 10.dp))
        }
        item {
            Section("Your changes")
            if (m.changes.isEmpty()) Text("None yet. Tap Change it, or just ask me in chat, like \"make ${m.name} darker\".", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(m.changes.reversed(), key = { "ch-${it.id}" }) { ch ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ch.summary, style = MaterialTheme.typography.bodyMedium)
                    Text("You asked: \"${ch.ask.take(80)}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { RepoChange.undo(c, m, ch) }) { Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Undo") }
            }
        }
        item {
            Section("Version")
            Text("You have ${m.version.take(7).ifBlank { "the first copy" }}" + if (m.latest.isNotBlank()) ". A newer one (${m.latest.take(7)}) is out." else ", the newest.",
                style = MaterialTheme.typography.bodyMedium)
            if (m.latest.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                if (updating != null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(updating!!, style = MaterialTheme.typography.bodySmall) }
                else OutlinedButton(onClick = {
                    updating = "Starting"
                    scope.launch { runCatching { RepoChange.update(c, container, m) { _, l -> updating = l } }
                        .onSuccess { Feedback.show("${m.name} is up to date. Your changes are kept.") }.onFailure { Feedback.show("The update didn't come through: ${it.message?.take(80)}") }
                        updating = null }
                }) { Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Update and keep my changes") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp)) {
                Text("What it may use", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { editPerms = !editPerms }) { Text(if (editPerms) "Done" else "Edit") }
            }
            if (!editPerms) {
                val on = m.perms.filter { it.allowed }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(6.dp))
                    Text(if (on.isEmpty()) "Nothing. It's sealed." else on.joinToString { it.label }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (editPerms) items(m.perms, key = { "p-" + it.id }) { perm ->
            PermRow(perm) { v -> RepoStore.edit(c, m.id) { x -> x.copy(perms = x.perms.map { if (it.id == perm.id) it.copy(allowed = v) else it }) }
                Hands.note(m, (if (v) "Allowed: " else "No longer allowed: ") + perm.label.lowercase()); ModuleRuntime.drop(m.id) }
        }
        item {
            if (m.tools.isNotEmpty()) { Section("Tools Atlas can use in chat"); m.tools.forEach { ToolLine(it) } }
            Section("From")
            Text("github.com/${m.repo}" + (if (m.license.isNotBlank()) " · ${m.license}" else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { askDelete = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete ${m.name}")
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }

    if (askChange) ModalBottomSheet(onDismissRequest = { askChange = false }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Change ${m.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Say it plainly. You'll see before and after, and nothing changes until you tap Apply.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Pill(changeWords, { changeWords = it }, "like \"bigger buttons and a dark look\"", Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Button(onClick = { val w = changeWords.trim(); askChange = false; changeWords = ""; go("repos/change/${m.id}?ask=" + android.net.Uri.encode(w)) },
                enabled = changeWords.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Show me") }
        }
    }

    if (askDelete) ModalBottomSheet(onDismissRequest = { askDelete = false }) {
        var keep by remember { mutableStateOf(true) }
        val goes = remember(m) { RepoStore.whatGoes(c, m) }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { ModLogo(m, 40); Spacer(Modifier.width(10.dp))
                Text("Delete ${m.name}?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            Text("This goes from your phone:", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            goes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep a copy of its data", style = MaterialTheme.typography.bodyLarge)
                    Text("What it saved stays in Atlas, so you could take it in again later.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(keep, { keep = it })
            }
            Spacer(Modifier.height(16.dp))
            Row {
                OutlinedButton(onClick = { askDelete = false }, modifier = Modifier.weight(1f)) { Text("Keep it") }
                Spacer(Modifier.width(10.dp))
                Button(onClick = {
                    val kept = RepoStore.delete(c, m.id, keep); ModuleWeb.forget(m.id)
                    Hands.add(m.name, "did", "Deleted from Atlas" + if (kept != null) ", its data kept" else "")
                    Feedback.show("${m.name} is gone" + if (kept != null) ". Its data is kept." else "."); askDelete = false; go("repos")
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), modifier = Modifier.weight(1f)) { Text("Delete") }
            }
        }
    }
}

/** A module's web view, sealed, kept alive while it's on screen. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ModuleView(m: RepoModule, modifier: Modifier = Modifier, preview: RepoModule? = null) {
    val c = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(m.id, preview?.entry, preview?.changes?.size) { onDispose { web?.destroy(); web = null } }
    AndroidView(modifier = modifier, factory = { ctx ->
        val shown = preview ?: m
        ModuleWeb.make(ctx, shown, ModuleWeb.Bridge(ctx.applicationContext, m.id), shownAs = preview) { url ->
            Feedback.show("${m.name} tried to open ${android.net.Uri.parse(url).host}. Modules stay in their own space.")
            Hands.add(m.name, "blocked", "Tried to open ${android.net.Uri.parse(url).host}. Stopped.")
        }.also { w -> web = w; w.loadUrl(ModuleWeb.origin(m.id) + "/" + shown.entry) }
    })
}

/** A module, open, in its own look. */
@Composable
fun ModuleScreen(container: AppContainer, id: String, go: (String) -> Unit) {
    val c = LocalContext.current
    val mods by RepoStore.mods.collectAsState()
    remember { RepoStore.load(c); 0 }
    val m = mods.firstOrNull { it.id == id } ?: run { Text("That repo isn't in Atlas any more.", modifier = Modifier.padding(16.dp)); return }
    if (!m.on) {
        Column(Modifier.padding(16.dp)) { Text("${m.name} is turned off."); TextButton(onClick = { go("repos/page/${m.id}") }) { Text("Its page") } }
        return
    }
    LaunchedEffect(id) { RepoStore.edit(c, id) { it.copy(usedAt = System.currentTimeMillis()) } }
    ModuleView(m, Modifier.fillMaxSize())
}

/** Before and after for a change you asked for. Nothing changes until Apply. */
@Composable
fun ChangeScreen(container: AppContainer, id: String, ask: String, go: (String) -> Unit, back: () -> Unit) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    val m = remember(id) { RepoStore.get(c, id) } ?: run { Text("That repo isn't in Atlas any more.", modifier = Modifier.padding(16.dp)); return }
    var prop by remember(id, ask) { mutableStateOf<RepoChange.Proposal?>(null) }
    var err by remember(id, ask) { mutableStateOf<String?>(null) }
    var showAfter by remember { mutableStateOf(true) }
    LaunchedEffect(id, ask) { runCatching { RepoChange.propose(c, container, m, ask) }.onSuccess { prop = it }.onFailure { err = it.message ?: "The change didn't come back." } }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("\"$ask\"", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp)); TextButton(onClick = back) { Text("Back") }; return@Column }
        val p = prop ?: run {
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Making the change on a copy…") }
            return@Column
        }
        Text(p.change.summary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !showAfter, onClick = { showAfter = false }, label = { Text("Before") })
            FilterChip(selected = showAfter, onClick = { showAfter = true }, label = { Text("After") })
        }
        val after = remember(p) { RepoChange.preview(c, p) }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(16.dp))) {
            if (showAfter) ModuleView(m, Modifier.fillMaxSize(), preview = after) else ModuleView(m, Modifier.fillMaxSize())
        }
        Row {
            OutlinedButton(onClick = { RepoChange.discard(c, p); back() }, modifier = Modifier.weight(1f)) { Text("Discard") }
            Spacer(Modifier.width(10.dp))
            Button(onClick = { RepoChange.apply(c, p); Feedback.show("Done. You can undo it on ${m.name}'s page."); go("repos/page/${m.id}") }, modifier = Modifier.weight(1f)) { Text("Apply") }
        }
    }
}
