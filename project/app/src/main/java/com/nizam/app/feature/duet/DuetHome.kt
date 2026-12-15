package com.nizam.app.feature.duet

import com.nizam.app.ui.harmony.TimeMap
import com.nizam.app.ui.harmony.RightPanel
import com.nizam.app.ui.harmony.jelly
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.background
import androidx.compose.material3.InputChip
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import com.nizam.app.ui.nav.Routes
import kotlinx.coroutines.launch

private sealed class HomeRow(val key: String) {
    class Day(val label: String, k: String) : HomeRow(k)
    class M(val m: DMsg, val tail: Boolean) : HomeRow("m${m.id}")
}

private data class Space(val label: String, val icon: ImageVector, val route: String)

private val SPACES = listOf(
    Space("Today", Icons.Outlined.WbSunny, Routes.TODAY),
    Space("All of Atlas", Icons.Outlined.Apps, Routes.MODULES),
    Space("Repos", androidx.compose.material.icons.Icons.Outlined.Extension, "repos"),
    Space("Money", Icons.Outlined.AccountBalanceWallet, Routes.FINANCE),
    Space("Gym", Icons.Outlined.FitnessCenter, Routes.GYM),
    Space("Diet", Icons.Outlined.Restaurant, Routes.DIET),
    Space("Diary", Icons.Outlined.Book, Routes.DIARY),
    Space("Knowledge", Icons.Outlined.Lightbulb, Routes.NOTES),
    Space("Books", Icons.Outlined.LocalLibrary, Routes.LIBRARY),
    Space("Planner", Icons.Outlined.EventNote, Routes.PLAN),
    Space("Deen", Icons.Outlined.AutoStories, Routes.DEEN),
    Space("Missions", Icons.Outlined.Flag, Routes.MISSIONS),
    Space("Reach", Icons.Outlined.Hub, "nx/reach"),
    Space("Voice", Icons.Outlined.GraphicEq, Routes.VOICE),
    Space("Chief", Icons.Outlined.Handyman, "nx/chief"),
    Space("Search", Icons.Outlined.Search, Routes.SEARCH),
    Space("Settings", Icons.Outlined.Settings, Routes.SETTINGS)
)

/**
 * Atlas's home: one conversation, like texting a chief of staff. Bigger jobs become tasks that
 * report back here; the morning brief and check-ins arrive here too. Today stays one tap away.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DuetHome(container: AppContainer, open: (String) -> Unit) {
    val ctx = LocalContext.current
    remember { DuetStore.load(ctx); DuetBrain.welcome(ctx); 0 }
    val all by DuetStore.msgs.collectAsState()
    val tasks by DuetStore.tasks.collectAsState()
    val channels by DuetStore.channels.collectAsState()
    val typing by DuetBrain.typing.collectAsState()
    val streaming by DuetBrain.streaming.collectAsState()
    var channel by rememberSaveable { mutableStateOf(DuetStore.MAIN) }
    if (channels.none { it.id == channel } || com.nizam.app.ui.nav.OneAtlas.SINGLE) channel = DuetStore.MAIN
    val msgs = remember(all, channel) { all.filter { it.channel == channel } }
    // what's already on screen when a channel opens doesn't animate in; new messages do
    remember(channel) { DuetUi.seen.addAll(msgs.map { "m${it.id}" }); 0 }
    val rows = remember(msgs) {
        buildList<HomeRow> {
            var lastDay = ""
            msgs.forEachIndexed { i, m ->
                val d = dayLabel(m.at)
                if (d != lastDay) { add(HomeRow.Day(d, "d${m.id}")); lastDay = d }
                val next = msgs.getOrNull(i + 1)
                add(HomeRow.M(m, next == null || next.fromUser != m.fromUser || next.kind == "card" || next.at - m.at > 5 * 60_000L))
            }
        }
    }
    val woken = remember { androidx.compose.runtime.mutableStateListOf<Long>() }
    val liveScreens = remember(msgs, woken.size) { (msgs.filter { it.kind == "screen" }.takeLast(3).map { it.id } + woken).toSet() }
    var draft by rememberSaveable { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<DMsg?>(null) }
    var showChannels by remember { mutableStateOf(false) }
    var calling by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showSpaces by remember { mutableStateOf(false) }
    var atlasMenu by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var lookSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val uiScope = com.nizam.app.ui.design.rememberSafeScope()
    val clipboard = LocalClipboardManager.current
    val ch = channels.firstOrNull { it.id == channel } ?: channels.first()
    val isTyping = channel in typing
    val partial = streaming[channel].orEmpty().substringBefore("```atlas-ui").substringBefore("``` atlas-ui").trimEnd().let { if (it.endsWith("```")) it.dropLast(3) else it }
    val working = tasks.count { it.state == "working" }
    val ready = tasks.count { it.readyForYou }

    // files to send with the next message: picked from + (Files, Photos, Camera), shown as chips above the box
    var attached by remember { mutableStateOf(listOf<com.nizam.app.feature.attach.Attachment>()) }
    fun addUris(uris: List<android.net.Uri>) { if (uris.isEmpty()) return
        uiScope.launch { val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { uris.mapNotNull { com.nizam.app.feature.attach.Attachments.fromUri(ctx, it) } }
            attached = (attached + got).distinctBy { it.file.path }.take(10) } }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addUris(it) }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { addUris(it) }
    val snap = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        if (bmp != null) uiScope.launch { val a = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nizam.app.feature.attach.Attachments.fromBitmap(ctx, bmp) }; attached = attached + a } }
    val camOk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) snap.launch(null) else com.nizam.app.ui.components.Feedback.show("Atlas needs the camera to take a photo") }
    fun openCamera() { if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) snap.launch(null) else camOk.launch(android.Manifest.permission.CAMERA) }

    fun send(t0: String) {
        val q = com.nizam.app.ui.harmony.Harmony.replyTo
        val t = if (q != null && t0.isNotBlank()) "> ${q.replace("\n", " ")}\n\n$t0" else t0
        com.nizam.app.ui.harmony.Pace.touch()
        if (t.isNotBlank() || attached.isNotEmpty()) { DuetBrain.send(container, channel, t, attached); draft = ""; attached = emptyList(); com.nizam.app.ui.harmony.Harmony.replyTo = null }
    }

    // the live bar: one loop for the app's life; the status-bar copy shows only while Atlas is in the background
    var floatAsk by remember { mutableStateOf(false) }
    var floating by remember { mutableStateOf(DuetPrefs.floating(ctx)) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        LiveBar.start(container)
        if (DuetPrefs.floating(ctx) && LivePillService.canShow(ctx)) LivePillService.start(ctx)
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    LiveBar.foreground = true
                    floating = DuetPrefs.floating(ctx)
                    if (floatAsk && LivePillService.canShow(ctx)) { DuetPrefs.setFloating(ctx, true); floating = true; LivePillService.start(ctx); floatAsk = false }
                }
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> LiveBar.foreground = false
                else -> {}
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    var explainFloat by remember { mutableStateOf(false) }
    fun toggleFloating() {
        if (floating) { DuetPrefs.setFloating(ctx, false); floating = false; LivePillService.stop(ctx) }
        else if (LivePillService.canShow(ctx)) { DuetPrefs.setFloating(ctx, true); floating = true; LivePillService.start(ctx) }
        else explainFloat = true
    }

    val listener = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val spoken = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) draft = if (draft.isBlank()) spoken else "$draft $spoken"
        }
    }
    fun listenOutside() = runCatching {
        listener.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to Atlas"))
    }.onFailure { com.nizam.app.ui.components.Feedback.show("Voice input isn't available on this phone") }

    val ear = rememberEar({ draft }, { draft = it }, fallback = { listenOutside() })
    // reminders, the morning brief and check-ins arrive as notifications: Android 13+ needs a yes for them,
    // asked once, the first time something has a time to remind you of
    val notifyAsk = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val timed by container.taskRepository.all().collectAsState(initial = emptyList())
    androidx.compose.runtime.LaunchedEffect(timed.any { it.due != null && it.completedAt == null }) {
        val pref = ctx.getSharedPreferences("duet", 0)
        if (android.os.Build.VERSION.SDK_INT >= 33 && timed.any { it.due != null && it.completedAt == null } && !pref.getBoolean("asked_notify", false) &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pref.edit().putBoolean("asked_notify", true).apply()
            runCatching { notifyAsk.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    val hearing = ear.hearing
    fun listen() = ear.toggle()

    LaunchedEffect(rows.size, isTyping, partial.length / 80) {
        com.nizam.app.ui.design.guard {
            val n = listState.layoutInfo.totalItemsCount
            if (n > 0) runCatching { listState.animateScrollToItem(n - 1) }
        }
    }

    // the mark at the top moves with what Atlas is doing, and the pill under it says what
    val doing by DuetBrain.doing.collectAsState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var headerH by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val busy = isTyping || working > 0
    var wasBusy by remember { mutableStateOf(false) }
    var justDone by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (wasBusy && !busy) { justDone = true; kotlinx.coroutines.delay(1800); justDone = false }; wasBusy = busy }
    val markState = when { isTyping -> com.nizam.app.ui.style.MarkState.THINKING; working > 0 -> com.nizam.app.ui.style.MarkState.WORKING
        justDone -> com.nizam.app.ui.style.MarkState.DONE; else -> com.nizam.app.ui.style.MarkState.IDLE }
    val offline by com.nizam.app.net.LocalModel.running.collectAsState()
    val status = when { isTyping && offline -> "Answering offline on this phone, which is slower"
        isTyping -> doing[channel] ?: "Thinking it through"
        working > 0 -> com.nizam.app.ui.design.Island.agentBusy ?: "Running ${if (working == 1) "a task" else "$working tasks"}"
        justDone -> "Done"; else -> null }
    var drawer by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(false) }
    // ── harmony: the glance in the top strip, threads of thought, jumps from the time map and collections ──
    remember { com.nizam.app.ui.harmony.Harmony.load(ctx); 0 }
    val nextDue = remember(timed) {
        timed.filter { it.due != null && it.completedAt == null && it.deletedAt == null }.minByOrNull { it.due!! }?.let { t ->
            val d = java.time.Instant.ofEpochMilli(t.due!!).atZone(java.time.ZoneId.systemDefault())
            val today = java.time.LocalDate.now()
            val day = when (d.toLocalDate()) { today -> ""; today.plusDays(1) -> "tomorrow "; else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE ")) }
            "${t.title.take(22)} $day${d.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))}".trim()
        }
    }
    val glance = remember(ready, nextDue) { com.nizam.app.ui.harmony.Glance.line(ready, nextDue, com.nizam.app.ui.harmony.Glance.temp(ctx)) }
    val workTask = tasks.firstOrNull { it.state == "working" && it.steps.isNotEmpty() }
    val progress = workTask?.let { t -> t.steps.count { it.status == "done" }.toFloat() / t.steps.size }
    val stepLog = remember(channel) { androidx.compose.runtime.mutableStateListOf<String>() }
    LaunchedEffect(doing[channel]) { doing[channel]?.let { if (stepLog.lastOrNull() != it) stepLog.add(it) } }
    val newestAtlas = msgs.lastOrNull { !it.fromUser && it.text.isNotBlank() }?.id
    LaunchedEffect(newestAtlas) {
        if (newestAtlas != null && stepLog.isNotEmpty()) { com.nizam.app.ui.harmony.Harmony.thoughts[newestAtlas] = stepLog.toList(); stepLog.clear() }
    }
    LaunchedEffect(com.nizam.app.ui.harmony.Harmony.jumpTo) {
        val id = com.nizam.app.ui.harmony.Harmony.jumpTo ?: return@LaunchedEffect
        val i = rows.indexOfFirst { it is HomeRow.M && it.m.id == id }
        if (i >= 0) runCatching { listState.animateScrollToItem(i) }
        com.nizam.app.ui.harmony.Harmony.jumpTo = null
    }
    val jelly = com.nizam.app.ui.harmony.rememberJelly()
    val sheetUp = drawer || profile || menuFor != null || lookSheet || com.nizam.app.ui.harmony.Harmony.rightPanel || com.nizam.app.ui.harmony.Harmony.timeMap
    val focus by androidx.compose.animation.core.animateDpAsState(if (sheetUp && !com.nizam.app.ui.design.Motion.still) 6.dp else 0.dp, label = "focus")
    val ghost = remember(draft.length / 4, msgs.size) { if (draft.length < 12) null else com.nizam.app.ui.harmony.Ghost.find(draft, msgs) }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) {
        // ── header: the Atlas mark, the channel, and Today / Tasks one tap away ──
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(CircleShape).clickable(enabled = com.nizam.app.ui.nav.OneAtlas.SINGLE) { calling = true }) {
                com.nizam.app.ui.style.AtlasLogo(if (isTyping || working > 0) com.nizam.app.ui.design.PulseState.THINKING else com.nizam.app.ui.design.PulseState.IDLE,
                    diameter = 34.dp)
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { if (com.nizam.app.ui.nav.OneAtlas.SINGLE) atlasMenu = true else showChannels = true }.padding(horizontal = 4.dp, vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ch.id == DuetStore.MAIN) ch.name else "${ch.emoji} ${ch.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) Icon(Icons.Outlined.ExpandMore, "Channels", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val hctx = androidx.compose.ui.platform.LocalContext.current
                val offline = remember(isTyping, working) { !com.nizam.app.net.Router.online(hctx) }
                val onPhone = remember(offline) { offline && com.nizam.app.net.LocalModel.available(hctx) }
                Crossfade(targetState = when { isTyping -> "Typing…"; working > 0 -> "Working on $working task${if (working == 1) "" else "s"}"; ready > 0 -> "$ready ready for you"
                    onPhone -> "Offline, answering on this phone"; offline -> "Offline"; else -> "Here for you" }, label = "status") { s ->
                    Text(s, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
            if (com.nizam.app.ui.nav.OneAtlas.SINGLE) IconButton(onClick = { finding = true }) { Icon(Icons.Outlined.Search, "Find a tool") }
            if (com.nizam.app.ui.nav.OneAtlas.SINGLE) Box {
                IconButton(onClick = { atlasMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(expanded = atlasMenu, onDismissRequest = { atlasMenu = false }) {
                DropdownMenuItem(text = { Text(if (floating) "Turn off the live pill over other apps" else "Live pill over other apps") },
                    leadingIcon = { Icon(Icons.Outlined.NotificationsActive, null) }, onClick = { atlasMenu = false; toggleFloating() })
                DropdownMenuItem(text = { Text("Look and colours") }, leadingIcon = { Icon(Icons.Outlined.Palette, null) }, onClick = { atlasMenu = false; lookSheet = true })
                DropdownMenuItem(text = { Text("Clear chat") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { atlasMenu = false; confirmClear = true })
                }
            }
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) IconButton(onClick = { calling = true }) { Icon(Icons.Outlined.Call, "Talk to Atlas") }
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) IconButton(onClick = { open(Routes.MODULES) }) { Icon(Icons.Outlined.Apps, "All of Atlas") }
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) Box {
                IconButton(onClick = { showMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(text = { Text("What Atlas knows") }, leadingIcon = { Icon(Icons.Outlined.Psychology, null) }, onClick = { showMenu = false; open("duet/memory") })
                    DropdownMenuItem(text = { Text("Brief and check-ins") }, leadingIcon = { Icon(Icons.Outlined.NotificationsActive, null) }, onClick = { showMenu = false; open("duet/settings") })
                    DropdownMenuItem(text = { Text("Channels") }, leadingIcon = { Icon(Icons.Outlined.Tag, null) }, onClick = { showMenu = false; showChannels = true })
                    DropdownMenuItem(text = { Text("Search") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, onClick = { showMenu = false; open(Routes.SEARCH) })
                    DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) }, onClick = { showMenu = false; open(Routes.SETTINGS) })
                }
            }
        }

        }
        if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) {
            LivePill(channel)
            PinnedBar(ctx)
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
        // ── the living page: soft colour that drifts slowly, tinted by the time of day ──
        if (com.nizam.app.ui.design.Minimal.on()) com.nizam.app.ui.harmony.PaperBackdrop()
        // ── the conversation ──
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()
            .then(if (focus > 0.dp && android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(focus) else Modifier)
            .nestedScroll(jelly).then(Modifier.jellyOf(jelly)).pinchToTime(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp + with(density) { headerH.toDp() }, bottom = 8.dp)) {
            items(rows, key = { it.key }) { row ->
                Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                    when (row) {
                        is HomeRow.Day -> DaySeparator(row.label)
                        is HomeRow.M -> Appear(row.key, fold = !row.m.fromUser) { Column {
                            MessageRow(row.m, row.tail, tasks, onLong = { menuFor = row.m }, open = open,
                                onButton = { b ->
                                    if (b.id.startsWith("open:")) {
                                        if (com.nizam.app.ui.nav.OneAtlas.SINGLE) DuetScreens.show(channel, b.id.removePrefix("open:")) else open(b.id.removePrefix("open:"))
                                    } else DuetBrain.press(container, row.m.id, b)
                                }, live = row.m.id in liveScreens, onWake = { woken.add(row.m.id) })
                            if (row.m.id == newestAtlas && !isTyping) {
                                com.nizam.app.ui.harmony.Harmony.thoughts[row.m.id]?.let { com.nizam.app.ui.harmony.ThoughtLine(it) }
                                remember(row.m.text) { com.nizam.app.ui.harmony.Margin.note(row.m.text) }?.let { com.nizam.app.ui.harmony.HandNote(it) }
                            }
                        } }
                    }
                }
            }
            // the calm list home (his pick, Dec 15): only on a quiet chat. Anything he wrote in the last six hours,
            // or any screen opened in that time, clears it; Atlas's own hello doesn't. Home3D is kept, just not shown.
            if (msgs.none { (it.fromUser || it.kind == "screen") && System.currentTimeMillis() - it.at < 6 * 3_600_000L } && woken.isEmpty() && !isTyping && partial.isBlank())
                item(key = "home") {
                    val me by container.settingsRepository.displayName.collectAsState(initial = "")
                    com.nizam.app.ui.harmony.HomeList(me.trim().substringBefore(' ')) { q -> DuetBrain.send(container, channel, q) } }
            if (partial.isNotBlank()) item(key = "streaming") {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Surface(shape = RoundedCornerShape(24.dp), color = atlasBubbleColor(),
                        modifier = Modifier.fillMaxWidth(0.86f)) {
                        Box(Modifier.padding(horizontal = 18.dp, vertical = 11.dp)) {
                            if (partial.none { it == '#' || it == '*' || it == '|' || it == '`' || it == '[' }) com.nizam.app.ui.harmony.InkBloom(partial)
                            else com.nizam.app.ui.components.RichText(partial)
                        }
                    }
                }
            } else if (isTyping) item(key = "typing") { Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { Appear("typing-${rows.size}") {
                Column { doing[channel]?.let { LiveStepLine(it) }; TypingBubble() } } } }
            // the chips of Atlas's newest answer, even when a screen card it showed came after the words
            val last = msgs.takeLastWhile { !it.fromUser }.lastOrNull { it.chips.isNotEmpty() }
            if (last != null && !isTyping && partial.isBlank()) item(key = "chips-${last.id}") {
                ChipsRow("m${last.id}", last.chips) { send(it) }
            }
            // Clear chat lives in the chat itself, under the newest message
            if (msgs.size >= 2 && !isTyping && partial.isBlank()) item(key = "clear") {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                    Surface(onClick = { confirmClear = true }, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Delete, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Text("Clear chat", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(4.dp)) }
        }


        // ── the floating header: round buttons over the chat, the mark in the middle with its status pill ──
        if (com.nizam.app.ui.nav.OneAtlas.SINGLE) Column(Modifier.fillMaxWidth().onSizeChanged { headerH = it.height }
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to MaterialTheme.colorScheme.background, 0.86f to MaterialTheme.colorScheme.background, 1f to MaterialTheme.colorScheme.background.copy(alpha = 0f)))) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                FloatButton(Icons.Outlined.Menu, "Menu", Modifier.align(Alignment.TopStart).padding(top = 4.dp)) { drawer = true }
                Box(Modifier.align(Alignment.TopCenter).headerGestures(onLeft = { com.nizam.app.ui.harmony.Harmony.rightPanel = true }, onRight = { drawer = true })) {
                    com.nizam.app.ui.harmony.MoonOrbit(working, ready, Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(104.dp, 40.dp))
                    com.nizam.app.ui.style.AtlasBubbleWithStatus(markState, status ?: glance, 56.dp, onClick = { calling = true },
                        onPill = { com.nizam.app.ui.harmony.Harmony.rightPanel = true }, progress = if (working > 0) progress else null)
                }
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 0.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp)) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).let { with(com.nizam.app.ui.style.AliveMods) { it.spring { DuetScreens.show(channel, "duet/plugins") } } }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Power, "Connected apps", Modifier.size(20.dp))
                        }
                        val who by container.settingsRepository.displayName.collectAsState(initial = "")
                        val initial = who.trim().firstOrNull()?.uppercase() ?: "A"
                        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).let { with(com.nizam.app.ui.style.AliveMods) { it.spring { profile = true } } },
                            contentAlignment = Alignment.Center) { Text(initial, style = MaterialTheme.typography.titleSmall) }
                    }
                }
            }
            if (status == null && glance == null) Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) { LivePill(channel) }
            PinnedBar(ctx)
            // a short fade under the pill, so messages slide under a solid header instead of showing through it
            Spacer(Modifier.height(12.dp))
        }
        com.nizam.app.ui.harmony.EdgeGlow(busy)
        TimeMap(channel)
        RightPanel(channel, glance)
        }

        if (attached.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            items(attached, key = { it.file.path }) { a ->
                InputChip(selected = false, onClick = { attached = attached - a },
                    label = { Text(a.name, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                    leadingIcon = { Icon(if (a.mime.startsWith("image")) Icons.Outlined.Image else Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = "Remove ${a.name}", modifier = Modifier.size(16.dp)) })
            }
        }
        com.nizam.app.ui.harmony.ReplyQuote()
        if (ghost != null) com.nizam.app.ui.harmony.GhostLine(ghost)
        DuetComposer(draft, { draft = it }, if (attached.isNotEmpty()) "Ask about ${if (attached.size == 1) "this file" else "these files"}" else if (hearing) "Listening…" else if (ch.id == DuetStore.MAIN) "Message Atlas" else "Message ${ch.name}",
            onSend = { send(draft) }, onMic = { listen() }, onPlus = { showSpaces = true },
            onVoice = if (com.nizam.app.ui.nav.OneAtlas.SINGLE) { { calling = true } } else null, hasFiles = attached.isNotEmpty(), listening = hearing)
    }

    // ── the menu: slides in from the left, the way Duet's does ──
    AtlasDrawer(drawer, onClose = { drawer = false }) {
        DrawerRow(Icons.Outlined.ChatBubbleOutline, "Chat") { drawer = false }
        DrawerRow(Icons.Outlined.TaskAlt, "Tasks", if (ready > 0) "$ready ready" else if (working > 0) "$working working" else null) { drawer = false; DuetScreens.show(channel, "duet/tasks") }
        DrawerRow(Icons.Outlined.Search, "Find a tool") { drawer = false; finding = true }
        DrawerRow(Icons.Outlined.AutoAwesome, "Make") { drawer = false; DuetScreens.show(channel, "duet/make") }
        DrawerRow(Icons.Outlined.Power, "Plugins") { drawer = false; DuetScreens.show(channel, "duet/plugins") }
        DrawerRow(Icons.Outlined.Laptop, "Computers") { drawer = false; DuetScreens.show(channel, "duet/computers") }
        DrawerRow(Icons.Outlined.Psychology, "What Atlas knows") { drawer = false; DuetScreens.show(channel, "duet/memory") }
        DrawerRow(Icons.Outlined.WbSunny, "Brief and check-ins") { drawer = false; DuetScreens.show(channel, "duet/settings") }
        DrawerRow(Icons.Outlined.NotificationsActive, if (floating) "Turn off the live pill over other apps" else "Live pill over other apps") { drawer = false; toggleFloating() }
        Spacer(Modifier.weight(1f))
        DrawerRow(Icons.Outlined.Palette, "Look and colours") { drawer = false; lookSheet = true }
        DrawerRow(Icons.Outlined.Settings, "Settings") { drawer = false; profile = true }
    }

    // ── settings as a sheet: the main ones, each opening in the chat ──
    if (profile) ModalBottomSheet(onDismissRequest = { profile = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val who by container.settingsRepository.displayName.collectAsState(initial = "")
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                com.nizam.app.ui.style.AtlasMarkIcon(com.nizam.app.feature.icon.AppIcons.shape(ctx), 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(who.ifBlank { "You" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Settings", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column {
                    SheetRow("App icon") { profile = false; DuetScreens.show(channel, "duet/appicon") }
                    SheetRow("Appearance") { profile = false; DuetScreens.show(channel, Routes.APPEARANCE) }
                    SheetRow("AI key") { profile = false; DuetScreens.show(channel, Routes.KEYS) }
                    SheetRow("Brief and check-ins") { profile = false; DuetScreens.show(channel, "duet/settings") }
                    SheetRow("What Atlas knows") { profile = false; DuetScreens.show(channel, "duet/memory") }
                    SheetRow("All settings", last = true) { profile = false; DuetScreens.show(channel, Routes.SETTINGS) }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }

    if (explainFloat) androidx.compose.material3.AlertDialog(onDismissRequest = { explainFloat = false },
        title = { Text("Show the live pill over other apps?") },
        text = { Text("Android asks you to allow Atlas to \"display over other apps\" first. Turn it on for Atlas on the next screen, then come back.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { explainFloat = false; floatAsk = true
            runCatching { ctx.startActivity(LivePillService.permissionIntent(ctx)) } }) { Text("Open the setting") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { explainFloat = false }) { Text("Not now") } })
    if (confirmClear) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Clear this chat?") },
        text = { Text("The messages go. Your tasks and what Atlas knows about you stay.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { DuetStore.clear(channel); DuetUi.seen.clear(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })

    // ── find any tool: it shows in the chat ──
    if (finding) ModalBottomSheet(onDismissRequest = { finding = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var q by remember { mutableStateOf("") }
        val hits = remember(q) {
            if (q.isBlank()) runCatching { com.nizam.app.ui.screens.hubs.HubRegistry.all.filter { it.top }.map { it.route to it.title to it.blurb } }.getOrDefault(emptyList()).take(14)
            else ScreenMap.search(q, 30, typing = true).map { it.entry.route to it.entry.title to it.entry.about }
        }.distinctBy { it.first.first }
        Column(Modifier.padding(horizontal = 16.dp)) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Find any tool in Atlas") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
            Spacer(Modifier.height(6.dp))
            if (q.isNotBlank() && hits.isEmpty()) Text("Nothing by that name. Try other words, or just ask Atlas.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
            LazyColumn(Modifier.fillMaxWidth().height(440.dp)) {
                items(hits, key = { it.first.first }) { (rt, blurb) ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                        finding = false; DuetScreens.show(channel, rt.first)
                    }.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(rt.second, style = MaterialTheme.typography.bodyLarge)
                        if (blurb.isNotBlank()) Text(blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }

    // ── long-press: tapbacks and actions ──
    menuFor?.let { m ->
        ModalBottomSheet(onDismissRequest = { menuFor = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                DuetUi.reactions.forEachIndexed { i, r ->
                    Appear("react-${m.id}-$i-${System.identityHashCode(m)}", delayMs = i * 40L) {
                        Surface(shape = CircleShape, color = if (m.reaction == r) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(52.dp).clip(CircleShape).let { with(com.nizam.app.ui.style.AliveMods) { it.spring { DuetBrain.react(m.id, r); menuFor = null } } }) {
                            Box(contentAlignment = Alignment.Center) { com.nizam.app.ui.style.AnimatedEmoji(r, 34.dp, loop = true) }
                        }
                    }
                }
            }
            val itemColors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            if (m.text.isNotBlank()) ListItem(headlineContent = { Text("Copy") }, leadingContent = { Icon(Icons.Outlined.ContentCopy, null) }, colors = itemColors,
                modifier = Modifier.clickable { clipboard.setText(AnnotatedString(m.text)); com.nizam.app.ui.components.Feedback.show("Copied"); menuFor = null })
            if (m.text.isNotBlank()) ListItem(headlineContent = { Text("Make it a task") }, leadingContent = { Icon(Icons.Outlined.Bolt, null) }, colors = itemColors,
                modifier = Modifier.clickable {
                    val t = DuetBrain.startTask(container, m.text, channel)
                    DuetStore.post(channel, "I've made that a task and started on it.", kind = "taskref", taskId = t.id)
                    menuFor = null
                })
            if (m.fromUser && m.text.isNotBlank()) ListItem(headlineContent = { Text("Remember this") }, leadingContent = { Icon(Icons.Outlined.Psychology, null) }, colors = itemColors,
                modifier = Modifier.clickable {
                    uiScope.launch { runCatching { container.agentMemory.remember(m.text, "stated") } }
                    com.nizam.app.ui.components.Feedback.show("Got it, I'll remember that"); menuFor = null
                })
            ListItem(headlineContent = { Text("Delete") }, leadingContent = { Icon(Icons.Outlined.Delete, null) }, colors = itemColors,
                modifier = Modifier.clickable {
                    if (m.kind != "card" && m.kind != "screen" && m.kind != "genui" && m.text.isNotBlank()) com.nizam.app.ui.harmony.Harmony.crumbling.add(m.id)
                    else DuetStore.remove(m.id)
                    menuFor = null })
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }

    // ── channels: separate chats per subject ──
    if (calling) DuetCall(container, channel) { calling = false }
    if (lookSheet) com.nizam.app.ui.design.LookSheet { lookSheet = false }

    if (showChannels) ModalBottomSheet(onDismissRequest = { showChannels = false }) {
        var name by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Channels", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("A separate chat for one lasting subject, like a move or a project.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            channels.forEach { c ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { channel = c.id; showChannels = false }.padding(vertical = 10.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(c.emoji, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
                    Spacer(Modifier.width(8.dp))
                    Text(c.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (c.id == channel) Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    if (c.id != DuetStore.MAIN) IconButton(onClick = { DuetStore.deleteChannel(c.id); if (channel == c.id) channel = DuetStore.MAIN }) {
                        Icon(Icons.Outlined.Delete, "Delete channel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it }, label = { Text("New channel") }, singleLine = true, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    if (name.isNotBlank()) {
                        val c = DuetStore.addChannel(name)
                        DuetStore.post(c.id, "This is the ${c.name} channel. Anything about ${c.name} can live here, apart from the main chat.")
                        channel = c.id; name = ""; showChannels = false
                    }
                }) { Text("Create") }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }

    // ── + : every space and tool in Atlas, one tap away ──
    if (showSpaces) ModalBottomSheet(onDismissRequest = { showSpaces = false }) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickAction("Files", Icons.Outlined.Description, Modifier.weight(1f)) { showSpaces = false; pickFiles.launch(arrayOf("*/*")) }
                QuickAction("Photos", Icons.Outlined.Image, Modifier.weight(1f)) { showSpaces = false
                    pickPhotos.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                QuickAction("Camera", Icons.Outlined.PhotoCamera, Modifier.weight(1f)) { showSpaces = false; openCamera() }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickAction("Start a task", Icons.Outlined.Bolt, Modifier.weight(1f)) { draft = "/task "; showSpaces = false }
                QuickAction("Brief me now", Icons.Outlined.WbSunny, Modifier.weight(1f)) { DuetBrain.briefNow(container); channel = DuetStore.MAIN; showSpaces = false }
                QuickAction("Check in", Icons.Outlined.NotificationsActive, Modifier.weight(1f)) { DuetBrain.checkinNow(container); channel = DuetStore.MAIN; showSpaces = false }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                QuickAction("Ask the council", Icons.Outlined.Groups, Modifier.weight(1f)) { draft = "/council "; showSpaces = false }
                QuickAction("New thread", Icons.Outlined.Tag, Modifier.weight(1f)) { showSpaces = false; showChannels = true }
                QuickAction("Standing order", Icons.Outlined.Bolt, Modifier.weight(1f)) { showSpaces = false
                    if (com.nizam.app.ui.nav.OneAtlas.SINGLE) DuetScreens.show(channel, Routes.JARVIS) else open(Routes.JARVIS) }
            }
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) Spacer(Modifier.height(16.dp))
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) Text("Spaces", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (!com.nizam.app.ui.nav.OneAtlas.SINGLE) SPACES.chunked(4).forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEachIndexed { i, s ->
                        Box(Modifier.weight(1f)) {
                            Appear("space-$r-$i-${showSpaces.hashCode()}-${System.identityHashCode(row)}", delayMs = (r * 4 + i) * 22L) {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { showSpaces = false; open(s.route) }.padding(vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(52.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Icon(s.icon, null, tint = MaterialTheme.colorScheme.primary) }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(s.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

/** A round floating button, the kind that sits over the chat in the header. */
@Composable
internal fun FloatButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.size(48.dp).clip(CircleShape).let { with(com.nizam.app.ui.style.AliveMods) { it.spring(onClick) } }) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(22.dp), tint = if (tint == androidx.compose.ui.graphics.Color.Unspecified) androidx.compose.material3.LocalContentColor.current else tint) }
    }
}

/** The left menu: slides in over the chat and pushes nothing. A tap outside closes it. */
@Composable
private fun AtlasDrawer(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val still = com.nizam.app.ui.style.stillMotion()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) shown = true }
    if (!shown) return
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val visible = remember { androidx.compose.animation.core.MutableTransitionState(false) }
        LaunchedEffect(open) { visible.targetState = open }
        LaunchedEffect(visible.currentState, visible.isIdle) { if (visible.isIdle && !visible.currentState && !open) shown = false }
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(interactionSource = null, indication = null, onClick = onClose))
            }
            AnimatedVisibility(visible,
                enter = if (still) fadeIn(androidx.compose.animation.core.tween(0)) else androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 500f)) { -it },
                exit = if (still) fadeOut(androidx.compose.animation.core.tween(0)) else androidx.compose.animation.slideOutHorizontally { -it }) {
                Surface(color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                    modifier = Modifier.fillMaxHeight().fillMaxWidth(0.8f)) {
                    Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 14.dp, top = 6.dp)) {
                            val ctx = LocalContext.current
                            com.nizam.app.ui.style.AtlasMarkIcon(com.nizam.app.feature.icon.AppIcons.shape(ctx), 34.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Atlas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        }
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerRow(icon: ImageVector, label: String, detail: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).let { with(com.nizam.app.ui.style.AliveMods) { it.spring(onClick) } }.padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SheetRow(label: String, last: Boolean = false, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!last) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun QuickAction(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick)) {
        Column(Modifier.padding(12.dp)) {
            Icon(icon, null)
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** One message in the chat, drawn by its kind: a text, a card, a task's report, the brief or a check-in. */
@Composable
fun MessageRow(m: DMsg, tail: Boolean, tasks: List<DTask>, onLong: () -> Unit, open: (String) -> Unit, onButton: (DButton) -> Unit,
               live: Boolean = true, onWake: () -> Unit = {}) {
    if (m.kind == "screen") { DuetScreens.Card(m.payload, live, onClose = { DuetStore.remove(m.id) }, onWake = onWake); return }
    if (m.kind == "genui") { com.nizam.app.feature.genui.GenUi.Render(m); return }
    val task = m.taskId?.let { id -> tasks.firstOrNull { it.id == id } }
    var taskOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = if (tail) 6.dp else 0.dp)) {
        when (m.kind) {
            "brief", "checkin" -> Text((if (m.kind == "brief") "Morning brief" else "Check-in") + " · " + timeLabel(m.at),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp, top = 4.dp))
        }
        if (task != null && !m.fromUser) Box(Modifier.padding(bottom = 4.dp, top = 2.dp)) {
            TaskRef(task) { if (com.nizam.app.ui.nav.OneAtlas.SINGLE) taskOpen = !taskOpen else open("duet/task/${task.id}") }
        }
        if (task != null && taskOpen) DuetScreens.Card("duet/task/${task.id}", true, onClose = { taskOpen = false }) {}
        val card = m.card
        if (m.kind == "card" && card != null) {
            CardView(card, Modifier.padding(vertical = 4.dp), onButton)
        } else if (m.text.isNotBlank()) {
            MsgBubble(m, tail, onLong, onLink = null)
            if (!m.fromUser && m.payload.startsWith("{\"sources\"")) com.nizam.app.feature.genui.GenUi.SourcesRow(m)
        }
        if (tail && m.fromUser) Text(timeLabel(m.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.End).padding(end = 6.dp, top = 2.dp))
    }
}

@Suppress("unused")
@Composable
private fun Hidden(v: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(v, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { content() }


// ── harmony gestures on the one chat screen ──

/** Jelly edges: the chat stretches a little past its ends and springs back. */
private fun Modifier.jellyOf(j: com.nizam.app.ui.harmony.JellyEdge): Modifier = this.then(Modifier.jelly(j))

/** Pinch the chat in with two fingers: zoom out to every day at once. */
private fun Modifier.pinchToTime(): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var start = 0f
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val pts = e.changes.filter { it.pressed }
            if (pts.isEmpty()) break
            if (pts.size == 2) {
                val d = (pts[0].position - pts[1].position).getDistance()
                if (start == 0f) start = d
                else if (start > 0f && d < start * 0.6f) { com.nizam.app.ui.harmony.Harmony.timeMap = true; start = -1f }
            }
        }
    }
}

/**
 * The Atlas mark: hold it and drag down to scrub back through the days; swipe it left for the right
 * panel (the glance and collections), right for the menu.
 */
private fun Modifier.headerGestures(onLeft: () -> Unit, onRight: () -> Unit): Modifier = this
    .pointerInput("scrub") {
        var dy = 0f
        detectDragGesturesAfterLongPress(onDragStart = { dy = 0f }) { ch, d ->
            dy += d.y
            if (dy > 40.dp.toPx() && !com.nizam.app.ui.harmony.Harmony.timeMap) { com.nizam.app.ui.harmony.Harmony.timeMap = true; ch.consume() }
        }
    }
    .pointerInput("swipe") {
        var dx = 0f
        detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
            if (dx < -56.dp.toPx()) onLeft() else if (dx > 56.dp.toPx()) onRight()
        }) { ch, d -> dx += d; ch.consume() }
    }
