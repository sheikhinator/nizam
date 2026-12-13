package com.nizam.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer

/**
 * One Atlas: four places (Chat, Today, Tasks, You) and one way into everything else.
 * Screens that did the same job under different names now open the same page, on the right tab.
 * Every old route still works, so no feature, link or notification loses its way in.
 */
object OneAtlas {
    /**
     * One screen. Atlas is the chat and nothing else is shown: no tabs, menus, tool pages or settings.
     * Every tool and screen is still in the app, kept as Atlas's own inner library that it uses for you.
     * The only page it ever shows is the AI key entry, and only when it has no key to think with.
     */
    const val SINGLE = true
    /** Screens Atlas may still show in one-screen mode, because it can't do them for you. */
    val SHOWN = setOf(Routes.KEYS)
    /** Every screen in Atlas as one graph, so a reply in the chat can draw any of them live. Set by the app. */
    var graph: (androidx.navigation.NavGraphBuilder.(androidx.navigation.NavHostController) -> Unit)? = null
    /** True inside a screen drawn in the chat. */
    val LocalInline = androidx.compose.runtime.staticCompositionLocalOf { false }
    /** Where a route really lives: retired routes point at the page that replaced them. */
    fun resolve(route: String): String = ALIAS[route] ?: when (route) {
        Routes.ASK, Routes.ASSISTANT, Routes.AGENT -> Routes.DUET
        Routes.MODULES_CLASSIC, Routes.APPS, Routes.ATLAS_HUB -> Routes.MODULES
        else -> route
    }
    enum class Place(val label: String, val route: String, val on: ImageVector, val off: ImageVector) {
        CHAT("Chat", Routes.DUET, Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline),
        TODAY("Today", Routes.TODAY, Icons.Filled.WbSunny, Icons.Outlined.WbSunny),
        TASKS("Tasks", "duet/tasks", Icons.Filled.TaskAlt, Icons.Outlined.TaskAlt),
        YOU("You", Routes.ME, Icons.Filled.Person, Icons.Outlined.PersonOutline)
    }

    /** Routes that are now the same page as another one. */
    val ALIAS: Map<String, String> = mapOf(
        // every chat opens the one Atlas chat
        Routes.ASK to Routes.DUET, Routes.ASSISTANT to Routes.DUET, Routes.AGENT to Routes.DUET,
        "nx/atlastalk" to Routes.DUET,
        // one search
        "nx/find" to Routes.SEARCH,
        // one list of everything
        Routes.MODULES_CLASSIC to Routes.MODULES, Routes.APPS to Routes.MODULES, Routes.ATLAS_HUB to Routes.MODULES,
    )

    /** Tabs of the merged pages, by the route that opens them. */
    val TASK_TABS = listOf("Atlas", "To-dos", "Habits", "Streaks", "Missions")
    val YOU_TABS = listOf("Overview", "Profile", "Character", "Score")
    val KNOW_TABS = listOf("About you", "Beliefs", "Second brain")
    val BOOK_TABS = listOf("Books", "Islamic library")

    fun place(route: String?): Place? = when (route) {
        Routes.DUET -> Place.CHAT
        Routes.TODAY -> Place.TODAY
        "duet/tasks", Routes.TASKS, Routes.HABITS, Routes.MISSIONS, "tasks/habits" -> Place.TASKS
        Routes.ME, Routes.YOU, Routes.SELF, Routes.PROFILE -> Place.YOU
        else -> null
    }

    fun taskTab(route: String?) = when (route) { Routes.TASKS -> 1; "tasks/habits" -> 2; Routes.HABITS -> 3; Routes.MISSIONS -> 4; else -> 0 }
    fun youTab(route: String?) = when (route) { Routes.PROFILE -> 1; Routes.SELF -> 2; Routes.YOU -> 3; else -> 0 }
    fun knowTab(route: String?) = when (route) { Routes.KNOWSME -> 1; Routes.BRAIN -> 2; else -> 0 }
    fun bookTab(route: String?) = when (route) { Routes.ISLAMLIB, Routes.DAILYPATH -> 1; else -> 0 }
}

/** Opens the page a retired route now lives on, and leaves nothing extra on the back stack. */
@Composable
fun Redirect(to: String, go: (String) -> Unit) {
    if (OneAtlas.LocalInline.current) return
    LaunchedEffect(to) { go(to) }
}

/** The four places, at the bottom: quiet, flat and labelled, like a messenger. */
@Composable
fun PlaceBar(current: OneAtlas.Place?, badge: Int, onSelect: (OneAtlas.Place) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(c.background)) {
        HorizontalDivider(color = c.outlineVariant.copy(alpha = 0.6f))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceAround) {
            OneAtlas.Place.entries.forEach { p ->
                val sel = p == current
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Tab) { onSelect(p) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        Icon(if (sel) p.on else p.off, contentDescription = p.label, modifier = Modifier.size(24.dp),
                            tint = if (sel) c.onBackground else c.onSurfaceVariant)
                        if (p == OneAtlas.Place.TASKS && badge > 0) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(RoundedCornerShape(4.dp)).background(c.error))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(p.label, style = MaterialTheme.typography.labelSmall, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) c.onBackground else c.onSurfaceVariant)
                }
            }
        }
    }
}

/** A title, a row of plain text tabs, and the chosen tab's page below. */
/** The tab last picked on each merged page, kept while Atlas runs. */
object MergedTabs { val picked = HashMap<String, Int>(); val start = HashMap<String, Int>(); val filter = HashMap<String, String>() }

@Composable
fun MergedPage(title: String, tabs: List<String>, start: Int, action: (@Composable (Int) -> Unit)? = null, page: @Composable (Int) -> Unit) {
    // the card and its full-height view are two places on screen: they share the last tab you picked, so opening full height keeps it
    var tab by rememberSaveable(title) { mutableIntStateOf((MergedTabs.picked[title]?.takeIf { MergedTabs.start[title] == start } ?: start).coerceIn(0, tabs.lastIndex)) }
    LaunchedEffect(start) { if (MergedTabs.start[title] != start) { MergedTabs.start[title] = start; tab = start.coerceIn(0, tabs.lastIndex) } }
    LaunchedEffect(tab) { MergedTabs.picked[title] = tab }
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            action?.invoke(tab)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEachIndexed { i, t ->
                val sel = i == tab
                Text(t, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (sel) c.background else c.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) c.onBackground else c.surfaceVariant)
                        .clickable(role = Role.Tab) { tab = i }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            androidx.compose.runtime.CompositionLocalProvider(com.nizam.app.core.LocalEmbedded provides true) { page(tab) }
        }
    }
}

@Composable
fun OneTasks(container: AppContainer, start: Int, open: (String) -> Unit, back: () -> Unit) {
    var adding by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    MergedPage("Tasks", OneAtlas.TASK_TABS, start, action = { t ->
        if (t == 0) IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "New task") }
    }) { t ->
        when (t) {
            0 -> com.nizam.app.feature.duet.DuetTasksScreen(container, open, back, showHeader = false, addRequested = adding, onAddShown = { adding = false })
            1 -> com.nizam.app.ui.screens.tasks.TasksScreen(container, embedded = true, startTab = 0)
            2 -> com.nizam.app.ui.screens.tasks.TasksScreen(container, embedded = true, startTab = 1)
            3 -> com.nizam.app.feature.next.HabitsScreen()
            else -> com.nizam.app.feature.missions.MissionsScreen(container)
        }
    }
}

@Composable
fun OneYou(container: AppContainer, start: Int, open: (String) -> Unit) {
    MergedPage("You", OneAtlas.YOU_TABS, start) { t ->
        when (t) {
            0 -> com.nizam.app.ui.screens.me.MeScreen(container, open)
            1 -> com.nizam.app.feature.profile.ProfileScreen(container)
            2 -> com.nizam.app.feature.self.SelfScreen(container)
            else -> com.nizam.app.feature.finale.FinaleScreen(container)
        }
    }
}

@Composable
fun OneKnows(container: AppContainer, start: Int, back: () -> Unit) {
    MergedPage("What Atlas knows", OneAtlas.KNOW_TABS, start) { t ->
        when (t) {
            0 -> com.nizam.app.feature.duet.DuetMemoryScreen(container, back, showHeader = false)
            1 -> com.nizam.app.feature.brain2.PersonalModelScreen()
            else -> com.nizam.app.feature.brain.BrainScreen(container)
        }
    }
}

@Composable
fun OneLibrary(container: AppContainer, start: Int, islamTab: Int = 5) {
    MergedPage("Library", OneAtlas.BOOK_TABS, start) { t ->
        if (t == 0) com.nizam.app.feature.library.LibraryScreen(container)
        else com.nizam.app.feature.deen.library.LibraryScreen(container, islamTab)
    }
}
