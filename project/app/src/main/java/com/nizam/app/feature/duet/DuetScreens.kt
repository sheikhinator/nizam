package com.nizam.app.feature.duet

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nizam.app.ui.nav.OneAtlas
import com.nizam.app.ui.nav.Routes

/**
 * One screen: Atlas's tools have no pages of their own to go to. When a screen helps, Atlas shows it
 * inside its reply, live: you scroll, tap and type in it right there in the chat, or open it full height.
 */
object DuetScreens {
    private const val START = "inline_start"

    /** A plain name for a screen, from the tool list. */
    fun title(route: String): String {
        val r = route.substringBefore('?')
        if (r == Routes.JARVIS) return "Standing orders"
        runCatching { ScreenMap.title(r) }.getOrNull()?.let { return it }
        runCatching { com.nizam.app.ui.screens.hubs.HubRegistry.all.firstOrNull { it.route == r }?.title }.getOrNull()?.let { return it }
        val t = runCatching { AtlasMind.titleFor(r) }.getOrDefault("Open")
        if (t != "Open") return t
        // a tool folded into another one keeps the name it was opened by ("Giving Record", not "Sadaqahgiven")
        if (r.startsWith("nx/")) runCatching {
            val id = r.removePrefix("nx/")
            (com.nizam.app.feature.nx.Nx.all.firstOrNull { it.id == id } ?: com.nizam.app.feature.nx.Nx.find(id))?.title
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        if (r == Routes.KEYS) return "AI key"
        if (r.startsWith("duet/task/")) return "Task"
        if (r == "atlas/forget") return "Forget"
        when (r) {
            "living/browser" -> return "Atlas's browser"
            "living/downloads" -> return "Downloads"
            "living/library" -> return "App library"
            "living/addon" -> return "Browser add-on"
        }
        if (r.startsWith("repos/")) {
            val ctx = com.nizam.app.feature.duet.DuetStore.ctx
            val id = r.substringAfter("repos/").substringAfter('/')
            val name = ctx?.let { com.nizam.app.feature.repos.RepoStore.get(it, id)?.name } ?: id.replace('-', ' ').replaceFirstChar { it.uppercase() }
            return when {
                r.startsWith("repos/takein") -> "Take in " + (Regex("repo=([^&]+)").find(route)?.groupValues?.get(1)?.let { android.net.Uri.decode(it).substringAfter('/') } ?: "a repo")
                r.startsWith("repos/open/") -> name
                r.startsWith("repos/change/") -> "Change $name"
                else -> name
            }
        }
        return r.substringAfterLast('/').replace('_', ' ').replace('-', ' ').replaceFirstChar { it.uppercase() }
    }

    /** Shows a screen as a reply in the chat. A screen that's already the newest message isn't shown twice. */
    fun show(channel: String, route: String) {
        val want = OneAtlas.resolve(route.trim())
        if (want.isBlank() || want == Routes.DUET || want.startsWith("duet?")) return
        // only a screen Atlas really has; a made-up id becomes the screen its words mean, or nothing
        val r = ScreenMap.fix(want) ?: return
        val last = DuetStore.inChannel(channel).lastOrNull()
        if (last != null && last.kind == "screen" && last.payload == r) return
        DuetStore.post(channel, title(r), kind = "screen", payload = r)
    }

    /** Words that mean "show me": only then does a screen Atlas mentions in passing get drawn. */
    private val SHOW = Regex("\\b(show|open|see|view|display|dikhao|dikha|let me|where('?s| is)|chart|graph|screen)\\b", RegexOption.IGNORE_CASE)
    fun asked(text: String) = SHOW.containsMatchIn(text)

    /** A live copy of any Atlas screen, drawn with the app's own screen graph. */
    @Composable
    fun Live(route: String, modifier: Modifier = Modifier, onBackGone: (Boolean) -> Unit = {}, nav: androidx.navigation.NavHostController = rememberNavController()) {
        val graph = OneAtlas.graph
        var failed by remember(route) { mutableStateOf(false) }
        if (graph == null || failed) {
            Box(modifier.padding(16.dp), contentAlignment = Alignment.Center) {
                Text(if (failed) "I couldn't draw that screen here." else "Getting it ready…",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return
        }
        val entry by nav.currentBackStackEntryAsState()
        LaunchedEffect(entry) { onBackGone(nav.previousBackStackEntry != null) }
        androidx.compose.runtime.CompositionLocalProvider(OneAtlas.LocalInline provides true) {
        NavHost(nav, startDestination = START, modifier = modifier,
            enterTransition = { fadeIn() }, exitTransition = { fadeOut() }, popEnterTransition = { fadeIn() }, popExitTransition = { fadeOut() }) {
            composable(START) {
                LaunchedEffect(route) {
                    runCatching { nav.navigate(route) { popUpTo(START) { inclusive = true } } }.onFailure { failed = true }
                }
            }
            graph(nav)
        }
        }
    }

    /** The screen as a reply: a card with the live screen in it, and a button to open it full height. */
    @Composable
    fun Card(route: String, live: Boolean, onClose: (() -> Unit)? = null, onWake: () -> Unit) {
        var full by remember { mutableStateOf(false) }
        var canBack by remember { mutableStateOf(false) }
        val nav = rememberNavController()
        val c = MaterialTheme.colorScheme
        Surface(shape = RoundedCornerShape(22.dp), color = c.background, border = BorderStroke(1.dp, c.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column {
                Row(Modifier.fillMaxWidth().background(c.surfaceContainerLow).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (live && canBack) IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.size(20.dp)) }
                    else Spacer(Modifier.width(12.dp))
                    Text(title(route), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    val pctx = androidx.compose.ui.platform.LocalContext.current
                    val pinned by Pins.route.collectAsState()
                    IconButton(onClick = { if (pinned == route) Pins.unpin(pctx) else Pins.pin(pctx, route) }) {
                        Icon(if (pinned == route) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (pinned == route) "Unpin" else "Pin to the top", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { if (!live) onWake(); full = true }) { Icon(Icons.Outlined.OpenInFull, "Open full height", Modifier.size(18.dp)) }
                    if (onClose != null) IconButton(onClick = { if (pinned == route) Pins.unpin(pctx); onClose() }) { Icon(Icons.Outlined.Close, "Close and remove from chat", Modifier.size(18.dp)) }
                }
                if (live && !full) Box(Modifier.fillMaxWidth().height(460.dp).clip(RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp))) {
                    androidx.compose.runtime.CompositionLocalProvider(com.nizam.app.core.LocalEmbedded provides true) {
                        Live(route, Modifier.fillMaxSize(), onBackGone = { canBack = it }, nav = nav)
                    }
                } else if (!live) Text("Tap to show it again", style = MaterialTheme.typography.bodySmall, color = c.primary,
                    modifier = Modifier.fillMaxWidth().clickable { onWake() }.padding(horizontal = 16.dp, vertical = 14.dp))
                else Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Text("Open full height", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }
        }
        if (full) Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            // shared motion: the card grows into the full page from where it sat, instead of jumping
            val grow = remember { androidx.compose.animation.core.Animatable(if (com.nizam.app.ui.design.Motion.still) 1f else 0f) }
            androidx.compose.runtime.LaunchedEffect(Unit) { grow.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.86f,
                stiffness = com.nizam.app.ui.harmony.Pace.stiffness(420f))) }
            Surface(Modifier.fillMaxSize().graphicsLayer {
                val k = grow.value
                scaleX = 0.92f + 0.08f * k; scaleY = 0.80f + 0.20f * k; alpha = 0.4f + 0.6f * k
                shape = RoundedCornerShape((28f * (1f - k)).dp); clip = k < 1f
            }, color = c.background) {
                Column(Modifier.statusBarsPadding()) {
                    var fullBack by remember { mutableStateOf(false) }
                    val fullNav = rememberNavController()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (fullBack) fullNav.popBackStack() else full = false }) {
                            Icon(if (fullBack) Icons.AutoMirrored.Outlined.ArrowBack else Icons.Outlined.Close, if (fullBack) "Back" else "Close")
                        }
                        Text(title(route), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    }
                    Live(route, Modifier.weight(1f).fillMaxWidth(), onBackGone = { fullBack = it }, nav = fullNav)
                }
            }
        }
    }
}
