package com.nizam.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import com.nizam.app.feature.duet.DuetScreens
import com.nizam.app.feature.nx.Nx
import com.nizam.app.ui.nav.NizamApp
import com.nizam.app.ui.nav.OneAtlas
import com.nizam.app.ui.nav.Routes
import com.nizam.app.ui.screens.hubs.HubRegistry
import com.nizam.app.ui.theme.NizamTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * Opens every screen the way the chat draws it, then presses every button on it, one at a time,
 * starting from a fresh copy of the screen each time. It writes down:
 *  - crash:   a screen that won't open, or a button that crashes Atlas
 *  - dead:    a button that changed nothing anyone could see (no new screen, dialog, message, toast or state)
 *  - layout:  words broken in the middle, buttons that overlap, things that spill past the screen edge,
 *             buttons too small to hit, and icon buttons with no name
 * Run: AUDIT_SHARD=0 AUDIT_SHARDS=1 gradle testDebugUnitTest --tests 'com.nizam.app.TapAudit'
 * Results land in app/build/audit/tap_*.txt
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TapAudit(private val route: String) {

    companion object {
        private const val MAX_TAPS = 45
        private const val BUDGET_MS = 45_000L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params(): List<Array<Any>> {
            val shard = System.getenv("AUDIT_SHARD")?.toIntOrNull() ?: 0
            val shards = System.getenv("AUDIT_SHARDS")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val only = System.getenv("AUDIT_ROUTES")?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
            val all = only ?: (
                runCatching { com.nizam.app.feature.duet.ScreenMap.entries.map { it.route } }.getOrDefault(emptyList()) +
                runCatching { HubRegistry.all.map { it.route } }.getOrDefault(emptyList()) +
                runCatching { Nx.all.map { "nx/${it.id}" } }.getOrDefault(emptyList()) +
                listOf("duet/plugins", "duet/make", "duet/computers", "duet/tasks", "duet/appicon"))
                .map { it.substringBefore('?') }
                .filter { it.isNotBlank() && '{' !in it && it != Routes.DUET }
                .distinct().sorted()
            return all.filterIndexed { i, _ -> i % shards == shard }.map { arrayOf<Any>(it) }
        }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val seen = HashSet<String>()

    /** Robolectric loads each test in its own class loader, so results go straight to files. */
    private fun log(kind: String, line: String) {
        if (!seen.add("$kind|$line")) return
        val dir = File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }
        synchronized(TapAudit::class.java) { File(dir, "tap_$kind.txt").appendText("$route | $line\n") }
    }

    private fun where(t: Throwable): String {
        val root = generateSequence(t) { it.cause }.last()
        val frames = root.stackTrace.filter { it.className.startsWith("com.nizam.app") }.take(3)
            .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }.ifBlank { "-" }
        return "${root.javaClass.simpleName}: ${root.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(150)} | $frames"
    }

    private fun settle(frames: Int) {
        repeat(frames) {
            rule.mainClock.advanceTimeBy(100)
            ShadowLooper.idleMainLooper()
        }
    }

    private val all = SemanticsMatcher("any") { true }
    /** Buttons a person can press: a greyed-out button is skipped, since it can't be pressed on the phone either. */
    private val pressable = hasClickAction() and isEnabled()

    /** A fingerprint of what the screen looks like, so a press that only changes colours still counts. */
    private fun pixels(): Int = runCatching {
        val pm = rule.onAllNodes(isRoot())[0].captureToImage().toPixelMap()
        var h = 17
        var y = 0
        while (y < pm.height) { var x = 0; while (x < pm.width) { h = h * 31 + pm[x, y].hashCode(); x += 6 }; y += 6 }
        h
    }.getOrDefault(0)


    private fun label(n: SemanticsNode): String {
        val c = n.config
        val t = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        val d = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        val e = c.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        return listOf(d, t, e).filter { it.isNotBlank() }.joinToString(" / ").replace('\n', ' ').take(60).ifBlank { "(button with no name)" }
    }

    /** Everything a person could notice on the screen, so a press that changes nothing can be told apart. */
    private fun signature(): String = runCatching {
        val roots = rule.onAllNodes(isRoot()).fetchSemanticsNodes().size
        roots.toString() + "#" + rule.onAllNodes(all, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).joinToString("|") { n ->
            val c = n.config
            listOf(
                c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
                c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
                c.getOrNull(SemanticsProperties.EditableText)?.text,
                c.getOrNull(SemanticsProperties.ToggleableState)?.name,
                c.getOrNull(SemanticsProperties.Selected)?.toString(),
                c.getOrNull(SemanticsProperties.StateDescription),
                c.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current?.toString()
            ).joinToString(",") { it.orEmpty() }
        }
    }.getOrDefault("?")

    private fun inHorizontalScroll(n: SemanticsNode): Boolean {
        var p: SemanticsNode? = n
        while (p != null) {
            if (p.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null) return true
            if (p.config.getOrNull(SemanticsProperties.CollectionInfo)?.let { it.columnCount > 1 && it.rowCount <= 1 } == true) return true
            p = p.parent
        }
        return false
    }

    /** Words broken mid-word, overlapping buttons, buttons past the edge, tiny buttons and nameless icons. */
    private fun layoutChecks(stage: String) {
        val density = rule.density.density
        val width = rule.activity.window.decorView.width.toFloat()
        val nodes = runCatching { rule.onAllNodes(all, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false) }.getOrDefault(emptyList())
        for (n in nodes) {
            val act = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: continue
            val out = ArrayList<TextLayoutResult>()
            runCatching { act(out) }
            val r = out.firstOrNull() ?: continue
            val text = r.layoutInput.text.text
            for (line in 0 until r.lineCount - 1) {
                val end = runCatching { r.getLineEnd(line, visibleEnd = false) }.getOrDefault(-1)
                if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) {
                    val a = text.substring(0, end).takeLastWhile { it.isLetterOrDigit() || it == '-' }
                    val b = text.substring(end).takeWhile { it.isLetterOrDigit() || it == '-' }
                    log("layout", "$stage: word broken across lines \"$a|$b\" in \"${text.take(50).replace('\n', ' ')}\"")
                    break
                }
            }
        }
        val clicks = runCatching { rule.onAllNodes(hasClickAction()).fetchSemanticsNodes(atLeastOneRootRequired = false) }.getOrDefault(emptyList())
        for (n in clicks) {
            val b = n.boundsInWindow
            if (b.width <= 0f || b.height <= 0f) continue
            // cut off by the edge of a list or the screen: only part of it shows, so its size says nothing
            if (b.width < n.size.width - 2 || b.height < n.size.height - 2) continue
            if (b.right <= 0f || b.left >= width) continue
            val name = label(n)
            if (!inHorizontalScroll(n) && (b.left < -2f || b.right > width + 2f))
                log("layout", "$stage: \"$name\" spills past the screen edge (${(b.left / density).toInt()}..${(b.right / density).toInt()}dp of ${(width / density).toInt()}dp)")
            val wDp = b.width / density; val hDp = b.height / density
            if (wDp < 28f || hDp < 24f) log("layout", "$stage: \"$name\" is too small to tap (${wDp.toInt()}×${hDp.toInt()}dp)")
            if (name == "(button with no name)") log("layout", "$stage: a button with no words and no name at ${(b.left / density).toInt()},${(b.top / density).toInt()}dp")
        }
        for (i in clicks.indices) for (j in i + 1 until clicks.size) {
            val a = clicks[i].boundsInWindow; val b = clicks[j].boundsInWindow
            if (a.width <= 0f || b.width <= 0f) continue
            if (a.width < clicks[i].size.width - 2 || a.height < clicks[i].size.height - 2 || b.width < clicks[j].size.width - 2 || b.height < clicks[j].size.height - 2) continue
            val x = a.intersect(b)
            if (x.width <= 0f || x.height <= 0f) continue
            if (contains(a, b) || contains(b, a)) continue
            val small = minOf(a.width * a.height, b.width * b.height)
            if (x.width * x.height > small * 0.25f)
                log("layout", "$stage: \"${label(clicks[i])}\" and \"${label(clicks[j])}\" overlap")
        }
    }

    private fun contains(a: Rect, b: Rect) = a.left <= b.left + 1 && a.top <= b.top + 1 && a.right >= b.right - 1 && a.bottom >= b.bottom - 1

    @Test fun taps() {
        try { body() } catch (t: Throwable) {
            // a screen whose animation never stops can't be pressed by a test robot; on a phone it's fine
            if (generateSequence(t) { it.cause }.any { it.javaClass.simpleName.contains("AppNotIdle") || it.javaClass.simpleName.contains("IdlingResourceTimeout") })
                log("note", "keeps moving and never settles, so the robot couldn't press its buttons")
            else log("crash", "on this screen: ${where(t)}")
        }
    }

    private fun body() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        Thread.setDefaultUncaughtExceptionHandler { _, e -> errors.add(e) }
        val started = System.currentTimeMillis()
        File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }.resolve("tap_start.txt").appendText(route + "\n")
        val gen = mutableIntStateOf(0)
        try {
            val container = AppContainer(app)
            rule.mainClock.autoAdvance = false
            rule.setContent {
                NizamTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        // the app registers its screens the first time it's drawn; after that each screen is drawn on its own
                        var ready by remember { mutableStateOf(OneAtlas.graph != null) }
                        if (!ready) { NizamApp(container); LaunchedEffect(Unit) { ready = true } }
                        else key(gen.intValue) { DuetScreens.Live(route, Modifier.fillMaxSize()) }
                    }
                }
            }
            settle(20)
        } catch (t: Throwable) {
            log("crash", "opening the screen: ${where(t)}"); return
        }
        errors.firstOrNull()?.let { log("crash", "opening the screen: ${where(it)}"); errors.clear() }
        if (runCatching { rule.onAllNodes(SemanticsMatcher("failed") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "I couldn't draw that screen here." } == true })
                .fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)) { log("crash", "the screen didn't open"); return }
        layoutChecks("on open")

        val total = runCatching { rule.onAllNodes(pressable).fetchSemanticsNodes().size }.getOrDefault(0)
        File(File(System.getProperty("user.dir"), "build/audit").apply { mkdirs() }, "tap_ok.txt").appendText("$route | $total buttons\n")
        var broken = 0
        for (i in 0 until minOf(total, MAX_TAPS)) {
            if (System.currentTimeMillis() - started > BUDGET_MS) { log("note", "pressed $i of $total buttons before the time limit"); break }
            val nodes = runCatching { rule.onAllNodes(pressable).fetchSemanticsNodes() }.getOrDefault(emptyList())
            if (i >= nodes.size) break
            val name = label(nodes[i])
            // bring it on screen first, the way a person scrolls to it, so the picture shows what the press changes
            runCatching { rule.onAllNodes(pressable)[i].performScrollTo(); settle(2) }
            val before = signature()
            val look = pixels()
            val asked = runCatching { Shadows.shadowOf(rule.activity).lastRequestedPermission }.getOrNull()
            val toasts = ShadowToast.shownToastCount()
            runCatching { Shadows.shadowOf(app).clearNextStartedActivities() }
            runCatching { Shadows.shadowOf(rule.activity).clearNextStartedActivities() }
            var crashed = false
            try {
                rule.onAllNodes(pressable)[i].performSemanticsAction(SemanticsActions.OnClick)
                settle(8)
            } catch (t: Throwable) { crashed = true; log("crash", "pressing \"$name\": ${where(t)}") }
            errors.firstOrNull()?.let { crashed = true; log("crash", "pressing \"$name\": ${where(it)}"); errors.clear() }
            if (!crashed) {
                val intent = runCatching { Shadows.shadowOf(app).nextStartedActivity ?: Shadows.shadowOf(rule.activity).nextStartedActivity }.getOrNull()
                val after = signature()
                if (after == before && ShadowToast.shownToastCount() == toasts && intent == null && pixels() == look && runCatching { Shadows.shadowOf(rule.activity).lastRequestedPermission }.getOrNull() === asked) log("dead", "\"$name\" changed nothing on screen")
                else layoutChecks("after \"$name\"")
            } else broken++
            if (broken >= 4) { log("note", "stopped after 4 crashes"); break }
            // start the next press from a fresh copy of the screen
            runCatching { gen.intValue++; settle(10) }.onFailure { log("crash", "redrawing after \"$name\": ${where(it)}"); return }
            errors.clear()
        }
    }
}
