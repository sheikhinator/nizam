package com.sheikh.orbit

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * The menu. Runs in the main process and never runs a game itself: games run in
 * their own process, so if one ever crashes the menu stays and shows what happened.
 */
class MainActivity : Activity() {

    private val pickFolder = 1
    private val pickApp = 2
    private val pickFirmware = 3

    private lateinit var root: FrameLayout
    private lateinit var files: Files
    private lateinit var settings: Settings
    private lateinit var library: Library
    private var menu: MenuView? = null
    private var editor: ControlsView? = null
    private val sounds by lazy { Sounds() }
    private val ui = Handler(Looper.getMainLooper())
    private var savedReport: String? = null
    private var showingReport = false
    private var games = listOf<Entry>()
    private var apps = listOf<Entry>()
    @Volatile private var scanning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        files = Files(this)
        settings = Settings(this)
        library = Library(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        handleTestIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTestIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        sounds.enabled = settings.sounds
        val crashText = files.crash.takeIf { it.exists() }?.readText().orEmpty()
        if (files.running.exists() && !files.processAlive(":psp")) {
            // The game's process is gone but never said goodbye: it crashed.
            files.running.delete()
            if (crashText.isBlank()) { showReport("The game closed unexpectedly, and left no note.\n"); return }
        }
        if (crashText.isNotBlank()) { showReport(crashText); return }
        if (!showingReport) showMenu()
    }

    override fun onDestroy() { super.onDestroy(); sounds.release() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    private fun immersive() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    // ================= the menu =================

    private fun showMenu() {
        if (menu == null || menu!!.parent == null) {
            root.removeAllViews()
            val m = MenuView(this)
            m.sounds = sounds
            m.onChoose = { it.entry?.load() }
            root.addView(m, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            menu = m
            m.cats += Category("Settings", 0)
            m.cats += Category("Games", 1)
            m.cats += Category("My apps", 2)
            m.cats += Category("Network", 3)
            buildAll()
            m.setCategory(settings.lastCategory.coerceIn(0, 3), sound = false)
            m.requestFocus()
        } else buildAll()
        rescan()
    }

    /** Rebuilds the Settings list so linked choices (4K mode and its parts) show their new values. */
    private fun refreshSettings() {
        val m = menu ?: return
        m.post { m.cats[0].items = settingsItems(); m.refresh() }
    }

    private fun buildAll() {
        val m = menu ?: return
        m.cats[0].items = settingsItems()
        m.cats[1].items = gameItems()
        m.cats[2].items = appItems()
        m.cats[3].items = networkItems()
        m.refresh()
        m.current()?.entry?.load()
    }

    private fun rescan() {
        if (scanning) return
        scanning = true
        Thread {
            val folder = settings.gamesFolder?.let { Uri.parse(it) }
            val g = try { if (folder != null && hasAccess(folder)) library.scanFolder(folder) else emptyList() } catch (e: Exception) { emptyList() }
            val a = try { library.scanMemoryStick() } catch (e: Exception) { emptyList() }
            g.take(8).forEach { it.load() }; a.take(8).forEach { it.load() }
            runOnUiThread {
                scanning = false
                games = g; apps = a
                menu?.let { it.cats[1].items = gameItems(); it.cats[2].items = appItems(); it.refresh(); it.current()?.entry?.load() }
            }
        }.start()
    }

    private fun hasAccess(u: Uri) = contentResolver.persistedUriPermissions.any { it.uri == u && it.isReadPermission }

    private fun gameItems(): List<Item> {
        val out = ArrayList<Item>()
        resumeItem()?.let { out += it }
        val folder = settings.gamesFolder?.let { Uri.parse(it) }
        if (folder == null || !hasAccess(folder)) {
            out += Item("Choose your games folder", "Pick the folder on your phone where your PSP games (.iso, .cso, .pbp) are", glyph = "+") { pickGamesFolder() }
            return out
        }
        if (games.isEmpty()) out += Item(if (scanning) "Looking for games..." else "No games found in that folder", "Games are .iso, .cso or .pbp files", glyph = "?") {}
        for (g in games) out += Item(g.title, sizeText(g.size), entry = g) { launch(g) }
        out += Item("Change games folder", folderName(folder), glyph = "+") { pickGamesFolder() }
        out += Item("Look for new games", "", glyph = "~") { rescan(); toast("Looking for games...") }
        return out
    }

    private fun appItems(): List<Item> {
        val out = ArrayList<Item>()
        resumeItem()?.let { out += it }
        for (a in apps) out += Item(a.title, "On this PSP's memory stick", entry = a) { appMenu(a) }
        out += Item("Add an app", "A homebrew .pbp, or a .zip with its folder inside", glyph = "+") { openPicker(pickApp) }
        return out
    }

    private fun resumeItem(): Item? {
        if (!files.running.exists() || !files.processAlive(":psp")) return null
        return Item("Back to your game", "It's paused where you left it", glyph = ">") {
            startActivity(Intent(this, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    private fun settingsItems(): List<Item> {
        val res = listOf("1x (480x272, like the PSP)", "2x (960x544, sharp)", "3x (1440x816)", "4x (1920x1088, Full HD)",
            "5x (2400x1360)", "6x (2880x1632)", "7x (3360x1904)", "8x (3840x2176, 4K mode)")
        val tex = listOf("Off", "Smooth", "Strong")
        val fourK = settings.resolution == 8 && settings.sharpFilter && settings.textureUpscale == 2
        val fs = listOf("Off", "Skip 1", "Skip 2", "Skip 3", "Automatic")
        val fsChoice = if (settings.autoFrameskip) 4 else settings.frameskip.coerceIn(0, 3)
        val shape = listOf("PSP shape", "Fill the screen")
        val btn = listOf("Shown in games", "Always shown", "Hidden (gamepad or triggers)")
        val confirm = listOf("Cross", "Circle")
        val model = listOf("PSP-2000 / 3000", "PSP-1000")
        val langs = listOf("Automatic", "English", "Japanese", "French", "Spanish", "German", "Italian", "Dutch", "Portuguese", "Russian", "Korean", "Chinese Traditional", "Chinese Simplified")
        val onOff = listOf("On", "Off")
        val fontsReady = File(files.flash0, "font").isDirectory
        return listOf(
            Item("4K mode", if (fourK) "On: 8x picture, sharp filter, strong textures" else "Off. Heavy: GTA-size games may slow down",
                glyph = "4", options = onOff, choice = if (fourK) 0 else 1) {
                if (it.choice == 0) { settings.resolution = 8; settings.sharpFilter = true; settings.textureUpscale = 2 }
                else { settings.resolution = 2; settings.sharpFilter = false; settings.textureUpscale = 0 }
                refreshSettings()
            },
            Item("Remaster", if (settings.remaster) "AI textures, glow, depth and richer colour. Textures get sharper the more you play" else "Off",
                glyph = "✦", options = listOf("Off", "Light", "Normal", "Strong"), choice = settings.remasterLevel) { settings.remasterLevel = it.choice; refreshSettings() },
            Item("Picture sharpness", res[(settings.resolution - 1).coerceIn(0, 7)], glyph = "R", options = res, choice = (settings.resolution - 1).coerceIn(0, 7)) { settings.resolution = it.choice + 1; refreshSettings() },
            Item("Sharp upscale filter", onOff[if (settings.sharpFilter) 0 else 1], glyph = "U", options = onOff, choice = if (settings.sharpFilter) 0 else 1) { settings.sharpFilter = it.choice == 0; refreshSettings() },
            Item("Texture upscaling", tex[settings.textureUpscale.coerceIn(0, 2)], glyph = "T", options = tex, choice = settings.textureUpscale.coerceIn(0, 2)) { settings.textureUpscale = it.choice; refreshSettings() },
            Item("Frame skipping", fs[fsChoice], glyph = "F", options = fs, choice = fsChoice) {
                if (it.choice == 4) { settings.autoFrameskip = true; settings.frameskip = 1 } else { settings.autoFrameskip = false; settings.frameskip = it.choice }
            },
            Item("Screen shape", shape[if (settings.stretch) 1 else 0], glyph = "S", options = shape, choice = if (settings.stretch) 1 else 0) { settings.stretch = it.choice == 1 },
            Item("On-screen buttons", btn[settings.buttonMode], glyph = "B", options = btn, choice = settings.buttonMode) { settings.buttonMode = it.choice },
            Item("Move the buttons", "Drag them where your thumbs like them", glyph = "M") { openEditor() },
            Item("Confirm button", confirm[if (settings.confirmCircle) 1 else 0], glyph = "X", options = confirm, choice = if (settings.confirmCircle) 1 else 0) { settings.confirmCircle = it.choice == 1 },
            Item("PSP model", model[if (settings.model1000) 1 else 0], glyph = "P", options = model, choice = if (settings.model1000) 1 else 0) { settings.model1000 = it.choice == 1 },
            Item("Game language", settings.language, glyph = "L", options = langs, choice = langs.indexOf(settings.language).coerceAtLeast(0)) { settings.language = langs[it.choice] },
            Item("Nickname", settings.nickname, glyph = "N") { askNickname(it) },
            Item("Menu sounds", onOff[if (settings.sounds) 0 else 1], glyph = "♪", options = onOff, choice = if (settings.sounds) 0 else 1) {
                settings.sounds = it.choice == 0; sounds.enabled = settings.sounds
            },
            Item("Real PSP system fonts", if (fontsReady) "Set up from your 6.61 file" else "Optional: take them from your own 6.61 update file", glyph = "A") {
                if (fontsReady) toast("Fonts are already set up from your file.") else openPicker(pickFirmware)
            },
            Item("Last game's log", "For when a game misbehaves", glyph = "i") { showLogPage() },
            Item("About", "Orbit ${versionName()} · runs games with PPSSPP's core (GPL)", glyph = "©") { showAbout() },
        )
    }

    private fun networkItems(): List<Item> {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "Not connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Connected through Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Connected through mobile data"
            else -> "Connected"
        }
        val onOff = listOf("Off", "On")
        return listOf(
            Item("Phone internet", net, glyph = "W") { buildAll() },
            Item("Online and ad hoc play", if (settings.adhoc) "On: games can play together over the internet" else "Off", glyph = "@", options = onOff, choice = if (settings.adhoc) 1 else 0) {
                settings.adhoc = it.choice == 1
                it.sub = if (settings.adhoc) "On: games can play together over the internet" else "Off"
            },
            Item("Internet browser", "Open the web", glyph = "e") { startActivity(Intent(this, BrowserActivity::class.java)) },
            Item("PlayStation Store", "Sony shut the PSP store down, so it can't be reached", glyph = "$") {
                toast("Sony closed the PSP online store, so no app can reach it any more.")
            },
        )
    }

    private fun sizeText(b: Long) = if (b >= 1 shl 30) "%.1f GB".format(b / 1073741824.0) else "%.0f MB".format(b / 1048576.0)

    private fun folderName(u: Uri) = try {
        android.provider.DocumentsContract.getTreeDocumentId(u).substringAfter(':').ifBlank { "Phone storage" }
    } catch (e: Exception) { "" }

    override fun onPause() {
        super.onPause()
        menu?.let { settings.lastCategory = it.cat }
    }

    // ================= starting a game =================

    private fun launch(e: Entry) {
        // One game at a time: a different game ends the paused one first.
        if (files.processAlive(":psp")) killGame()
        files.crash.delete()
        val i = Intent(this, GameActivity::class.java).putExtra("name", e.name)
        if (e.path != null) i.putExtra("path", e.path) else i.setData(Uri.parse(e.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(i)
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun killGame() {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        am.runningAppProcesses?.firstOrNull { it.processName == "$packageName:psp" }?.let { android.os.Process.killProcess(it.pid) }
        files.running.delete()
        Thread.sleep(250)
    }

    private fun appMenu(a: Entry) {
        AlertDialog.Builder(this).setTitle(a.title)
            .setItems(arrayOf("Start", "Remove from My apps")) { _, which ->
                if (which == 0) launch(a) else {
                    AlertDialog.Builder(this).setMessage("Remove ${a.title} and its files from this PSP's memory stick?")
                        .setPositiveButton("Remove") { _, _ ->
                            val f = File(a.path!!)
                            if (f.name == "EBOOT.PBP") f.parentFile?.deleteRecursively() else f.delete()
                            rescan()
                        }.setNegativeButton("Keep", null).show()
                }
            }.show()
    }

    // ================= settings helpers =================

    private fun askNickname(item: Item) {
        val edit = EditText(this).apply { setText(settings.nickname); setSingleLine(); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("Nickname").setView(edit)
            .setPositiveButton("OK") { _, _ ->
                val n = edit.text.toString().trim().take(24).ifBlank { "Sheikh" }
                settings.nickname = n; item.sub = n
            }.setNegativeButton("Cancel", null).show()
    }

    private fun openEditor() {
        val c = ControlsView(this)
        c.inGameScreen = true
        c.buttonMode = ControlsView.ButtonMode.ALWAYS
        c.load(settings.layout)
        c.setBackgroundColor(Color.argb(235, 8, 14, 28))
        c.onEditDone = { settings.layout = c.save(); root.removeView(c); editor = null; menu?.requestFocus() }
        c.editMode = true
        editor = c
        root.addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showAbout() {
        val body = """
            Orbit ${versionName()}

            A PSP for your phone with its own menu. Games run on the core of PPSSPP (https://www.ppsspp.org),
            free software under the GNU GPL version 2 or later. Its source code, and this app's, are at
            https://github.com/sheikhinator/nizam (branch psp-xmb).

            Remaster's AI textures use ncnn (Tencent, BSD 3-Clause) and the realesr-animevideov3
            network from Real-ESRGAN (Xintao Wang and others, BSD 3-Clause). Their licences are in the app.

            No Sony software, fonts or pictures are inside this app. If you choose to, the app can take the
            PSP system fonts from your own 6.61 update file.

            Sony has shut down the PSP's online store and services.
        """.trimIndent()
        showPage("About", "", body, listOf(button("Close") { closePage() }))
    }

    private fun showLogPage() {
        val log = files.tail(files.pspLog, 400).ifBlank { "No game has run yet." }
        showPage("Last game's log", "Copy, Share or Save it and send it to Claude.", log, listOf(
            button("Copy") { ReportTools.copy(this, log) }, button("Share") { ReportTools.share(this, log) },
            button("Save") { ReportTools.save(this, log) }, button("Close") { closePage() }))
    }

    private var page: View? = null
    private fun showPage(title: String, sub: String, body: String, buttons: List<View>) {
        closePage()
        val p = ReportTools.page(this, title, sub, body, buttons)
        page = p
        root.addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private fun closePage() { page?.let { root.removeView(it) }; page = null; menu?.requestFocus() }

    // ================= when a game went wrong =================

    private fun showReport(note: String) {
        showingReport = true
        val report = buildString {
            append("Orbit ").append(versionName()).append(", Android ").append(android.os.Build.VERSION.RELEASE)
                .append(", ").append(android.os.Build.MODEL).append("\n\n")
            append(note.trim()).append("\n")
            if (!note.contains("--- PSP system log ---")) {
                val log = files.tail(files.pspLog, 300)
                val key = ReportTools.keyLines(log)
                if (key.isNotBlank()) append("\nMost important lines:\n").append(key).append("\n")
                if (log.isNotBlank()) append("\n--- PSP system log ---\n").append(log).append("\n")
            }
        }
        val title = if (note.startsWith("The game didn't start")) "The game didn't start" else "The game closed unexpectedly"
        root.removeAllViews(); menu = null
        root.addView(ReportTools.page(this, title,
            "The app itself is fine. Copy, Share or Save this report and send it to Claude. It's also saved in your Downloads folder.",
            report, listOf(
                button("Copy report") { ReportTools.copy(this, report) },
                button("Share") { ReportTools.share(this, report) },
                button("Save to Downloads") { ReportTools.save(this, report) },
                button("Back to the menu") { files.crash.delete(); showingReport = false; showMenu() })),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (savedReport != report) { savedReport = report; ReportTools.saveQuietly(this, report) }
    }

    private fun versionName(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    // ================= picking files =================

    private fun pickGamesFolder(startAt: Uri? = null) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (startAt != null) i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, startAt)
        @Suppress("DEPRECATION")
        startActivityForResult(i, pickFolder)
    }

    private fun openPicker(code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        @Suppress("DEPRECATION")
        startActivityForResult(i, code)
    }

    @Deprecated("Activity result API kept simple on purpose")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            pickFolder -> {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                settings.gamesFolder = uri.toString()
                games = emptyList(); buildAll(); rescan()
                toast("Looking for games in that folder...")
            }
            pickApp -> {
                val name = displayName(uri) ?: "app.pbp"
                toast("Adding $name...")
                Thread {
                    val msg = try { library.addApp(uri, name) } catch (e: Exception) { "Couldn't add that file: ${e.message}" }
                    runOnUiThread { toast(msg); rescan() }
                }.start()
            }
            pickFirmware -> installFonts { contentResolver.openInputStream(uri)!! }
        }
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    /** Optional: unpacks his own 6.61 update, only to take the PSP's system fonts from it. */
    private fun installFonts(open: () -> InputStream) {
        toast("Checking the file...")
        Thread {
            val tmp = File(cacheDir, "update.pbp")
            try {
                val md5 = MessageDigest.getInstance("MD5")
                val head = ByteArray(0x28); var headLen = 0; var total = 0L
                open().use { input -> tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        if (headLen < head.size) { val c = minOf(n, head.size - headLen); System.arraycopy(buf, 0, head, headLen, c); headLen += c }
                        md5.update(buf, 0, n); out.write(buf, 0, n); total += n
                    }
                } }
                val kind = FirmwareCheck.identify(head, headLen, total, md5.digest().joinToString("") { "%02x".format(it) })
                if (!kind.ok) { tmp.delete(); runOnUiThread { toast(kind.message) }; return@Thread }
                files.unpackState.delete()
                runOnUiThread {
                    toast("Taking the fonts from your file. This takes a minute...")
                    startService(Intent(this, UnpackService::class.java).putExtra("path", tmp.absolutePath))
                    ui.postDelayed({ watchUnpack(System.currentTimeMillis()) }, 800)
                }
            } catch (e: Exception) {
                tmp.delete(); runOnUiThread { toast("Couldn't read that file: ${e.message}") }
            }
        }.start()
    }

    private fun watchUnpack(started: Long) {
        val state = files.unpackState.takeIf { it.exists() }?.readText().orEmpty()
        when {
            state.startsWith("ok|") -> {
                // Keep only the fonts; nothing else from the update is used.
                val fonts = File(files.flash0, "font")
                if (fonts.isDirectory) {
                    val keep = File(filesDir, "fonts-tmp"); keep.deleteRecursively(); fonts.renameTo(keep)
                    files.fw.deleteRecursively(); File(files.flash0, ".").mkdirs(); keep.renameTo(File(files.flash0, "font"))
                    File(CoreFiles.system(this), "PPSSPP/flash0/font").deleteRecursively()
                    toast("System fonts set up from your file.")
                } else toast("That file had no fonts in it.")
                buildAll()
            }
            state.startsWith("error|") -> toast("That file didn't unpack: ${state.removePrefix("error|")}")
            System.currentTimeMillis() - started > 4000 && !files.processAlive(":worker") -> toast("The unpacker stopped. The fonts were not set up.")
            else -> ui.postDelayed({ watchUnpack(started) }, 500)
        }
    }

    // ================= keys =================

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (editor == null && page == null && menu != null && menu!!.key(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Back closes what's open; on the menu it leaves the app")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            editor != null -> { editor!!.editMode = false; settings.layout = editor!!.save(); root.removeView(editor); editor = null }
            page != null -> closePage()
            menu?.back() == true -> {}
            else -> super.onBackPressed()
        }
    }

    /** Hooks for the automatic test on a virtual phone. Only in test builds. */
    private fun handleTestIntent(i: Intent?) {
        if (i == null || (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        // Turns 4K mode on or off before a test game starts.
        if (i.hasExtra("test4k")) {
            val on = i.getBooleanExtra("test4k", false); i.removeExtra("test4k")
            settings.resolution = if (on) 8 else 2; settings.sharpFilter = on; settings.textureUpscale = if (on) 2 else 0
        }
        if (i.hasExtra("testRemaster")) {
            settings.remaster = i.getBooleanExtra("testRemaster", false); i.removeExtra("testRemaster")
        }
        // Opens the phone's own folder picker, as "Choose your games folder" does.
        i.getStringExtra("testPickFolder")?.let { start ->
            i.removeExtra("testPickFolder")
            pickGamesFolder(Uri.parse(start)); return
        }
        // Starts the first game found in the chosen folder, the way a tap on it does.
        if (i.getBooleanExtra("testPlayFirst", false)) {
            i.removeExtra("testPlayFirst")
            Thread {
                val folder = settings.gamesFolder?.let { Uri.parse(it) }
                val g = if (folder != null && hasAccess(folder)) library.scanFolder(folder) else emptyList()
                runOnUiThread { if (g.isEmpty()) toast("Test: no games in the folder") else launch(g.first()) }
            }.start()
            return
        }
        // Starts a game by path with no copy (used to check a missing file gets a message).
        i.getStringExtra("testPath")?.let { p ->
            i.removeExtra("testPath")
            launch(Entry(File(p).name, File(p).nameWithoutExtension, p, null, null, 0)); return
        }
        val path = i.getStringExtra("testGame") ?: return
        i.removeExtra("testGame")
        val f = File(path)
        // A test game is copied in first, like an app he added.
        val dest = File(CoreFiles.saves(this), "ISO/${f.name}")
        try { f.copyTo(dest, overwrite = true) } catch (e: Exception) { toast("Test copy failed: ${e.message}"); return }
        launch(Entry(f.name, f.nameWithoutExtension, dest.absolutePath, null, null, dest.length()))
    }

    // ================= small helpers =================

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat(); setStroke(dp(1), Color.argb(200, 255, 255, 255)); setColor(Color.argb(40, 255, 255, 255))
        }
        setPadding(dp(20), dp(8), dp(20), dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        setOnClickListener { onClick() }
    }
}

/** Tells what kind of file was picked, before any unpacking. */
object FirmwareCheck {
    class Kind(val ok: Boolean, val message: String)

    // MD5 sums of the 6.61 update files, used only to name the file that was picked.
    private const val STANDARD_661 = "6be8878f475ac5b1a499b95ab2f7d301"
    private const val GO_661 = "fd0f7d0798b4f6e6d32ef95836740527"

    fun identify(head: ByteArray, len: Int, size: Long, md5: String): Kind {
        fun starts(s: String) = len >= s.length && s.indices.all { head[it] == s[it].code.toByte() }
        return when {
            md5 == GO_661 -> Kind(false, "This is the 6.61 update for the PSP Go. Please pick the one for standard PSP models (PSP-1000, 2000, 3000 and Street).")
            starts("SCEUF") -> Kind(false, "This is a PlayStation 3 or PS Vita system update (PUP), not a PSP one. Please pick the PSP 6.61 EBOOT.PBP.")
            !starts("\u0000PBP") -> Kind(false, "This file isn't a PSP system update. Please pick the PSP 6.61 EBOOT.PBP (about 31 MB).")
            size < 5_000_000 -> Kind(false, "This PBP is too small to be a system update. It may be a game or an app. Please pick the PSP 6.61 update.")
            md5 == STANDARD_661 -> Kind(true, "Found the official PSP 6.61 update for standard PSP models.")
            else -> Kind(true, "This is a PSP update file, but not the exact 6.61 file I know. Trying it anyway.")
        }
    }
}
