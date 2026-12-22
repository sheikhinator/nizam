package com.sheikh.orbit

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * The quiet front door. Runs in the main process and never runs PSP code itself:
 * it shows the one-time setup, starts the PSP screen (its own process), and if the
 * PSP ever dies it shows what happened, ready to copy.
 */
class MainActivity : Activity() {

    private val pickFirmware = 1
    private lateinit var root: FrameLayout
    private lateinit var files: Files
    private var status: TextView? = null
    private var busy = false
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("orbit", MODE_PRIVATE) }
    private val model get() = prefs.getInt("model", 3000)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        files = Files(this)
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
        if (busy) return
        val crashText = files.crash.takeIf { it.exists() }?.readText().orEmpty()
        val diedWhileShowing = files.running.exists() && !files.processAlive(":psp")
        when {
            crashText.isNotBlank() || diedWhileShowing -> showCrash(crashText, diedWhileShowing)
            files.exitFlag.exists() -> { files.exitFlag.delete(); finishAndRemoveTask() }
            files.firmwareReady() -> launchPsp()
            else -> showSetup()
        }
    }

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

    private fun launchPsp(testCrash: Boolean = false) {
        root.removeAllViews()
        startActivity(Intent(this, PspActivity::class.java).putExtra("testCrash", testCrash))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    // ---------- one-time setup ----------

    private fun page(): LinearLayout {
        root.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0A1730.toInt(), 0xFF1B3A6B.toInt(), 0xFF0A1730.toInt()))
            setPadding(dp(40), dp(20), dp(40), dp(20))
        }
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return box
    }

    private fun showSetup(message: String = "") {
        val box = page()
        box.addView(text("Set up your PSP", 26f))
        box.addView(text("Choose the official PSP 6.61 system update file on your phone (EBOOT.PBP, about 31 MB). " +
            "It is unpacked once, inside this app. After that the PSP starts straight up every time.", 15f).apply {
            setPadding(0, dp(12), 0, dp(18)); maxWidth = dp(600)
        })
        val modelBtn = button("Model: PSP-$model") {}
        modelBtn.setOnClickListener {
            val next = when (model) { 1000 -> 2000; 2000 -> 3000; else -> 1000 }
            prefs.edit().putInt("model", next).apply()
            modelBtn.text = "Model: PSP-$next"
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(button("Choose the update file") { if (!busy) openPicker() })
        row.addView(modelBtn)
        box.addView(row)
        status = text(message, 14f).apply { setPadding(0, dp(16), 0, 0); setTextColor(0xFFBFD6FF.toInt()); maxWidth = dp(600) }
        box.addView(status)
    }

    private fun say(s: String) = runOnUiThread { status?.text = s }

    /** Checks the file really is a PSP update before anything heavy happens. */
    private fun checkAndInstall(open: () -> InputStream) {
        busy = true
        say("Checking the file...")
        Thread {
            val tmp = File(cacheDir, "update.pbp")
            try {
                val md5 = MessageDigest.getInstance("MD5")
                val head = ByteArray(0x28)
                var headLen = 0
                var total = 0L
                open().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (headLen < head.size) {
                                val c = minOf(n, head.size - headLen)
                                System.arraycopy(buf, 0, head, headLen, c); headLen += c
                            }
                            md5.update(buf, 0, n); out.write(buf, 0, n); total += n
                        }
                    }
                }
                val hash = md5.digest().joinToString("") { "%02x".format(it) }
                val kind = FirmwareCheck.identify(head, headLen, total, hash)
                if (!kind.ok) {
                    tmp.delete(); runOnUiThread { busy = false; say(kind.message) }
                    return@Thread
                }
                say(kind.message + "\nUnpacking and decrypting. This takes a minute...")
                files.unpackState.delete()
                files.crash.delete()
                runOnUiThread {
                    startService(Intent(this, UnpackService::class.java).putExtra("path", tmp.absolutePath))
                    val started = System.currentTimeMillis()
                    ui.postDelayed({ watchUnpack(started) }, 800)
                }
            } catch (e: Exception) {
                tmp.delete()
                runOnUiThread { busy = false; say("Couldn't read that file: ${e.message}") }
            }
        }.start()
    }

    private fun watchUnpack(started: Long) {
        val state = files.unpackState.takeIf { it.exists() }?.readText().orEmpty()
        when {
            state.startsWith("ok|") -> {
                busy = false
                val parts = state.split('|')
                val v = parts.getOrElse(1) { "" }
                val cfg = when (model) { 1000 -> "pspbtcnf.bin"; 2000 -> "pspbtcnf_02g.bin"; else -> "pspbtcnf_03g.bin" }
                when {
                    !files.firmwareReady() -> showSetup("The update unpacked, but it has no system version file. Pick the official PSP update.")
                    !File(files.flash0, "kd/$cfg").exists() -> showSetup("This update has no start-up list for the PSP-$model. Try another model, or the standard 6.61 file.")
                    else -> {
                        prefs.edit().putString("fwVersion", v).apply()
                        Toast.makeText(this, "PSP system $v unpacked (${parts.getOrElse(2) { "?" }} files).", Toast.LENGTH_LONG).show()
                        launchPsp()
                    }
                }
            }
            state.startsWith("error|") -> {
                busy = false
                showSetup("That file didn't unpack: ${state.removePrefix("error|")} Make sure it is the official PSP update EBOOT.PBP.")
            }
            System.currentTimeMillis() - started > 4000 && !files.processAlive(":worker") -> {
                busy = false
                val note = files.crash.takeIf { it.exists() }?.readText().orEmpty()
                showCrash(note.ifBlank { "The unpacker stopped while working on the file." }, false, duringUnpack = true)
            }
            else -> ui.postDelayed({ watchUnpack(started) }, 500)
        }
    }

    // ---------- if something went wrong ----------

    private fun showCrash(note: String, diedWhileShowing: Boolean, duringUnpack: Boolean = false) {
        files.running.delete()
        val report = buildString {
            append("PSP (Orbit) ").append(versionName()).append(", Android ").append(android.os.Build.VERSION.RELEASE)
                .append(", ").append(android.os.Build.MODEL).append("\n")
            append("Firmware: ").append(prefs.getString("fwVersion", "not set up")).append(", model PSP-").append(model).append("\n\n")
            if (note.isNotBlank()) append(note.trim()).append("\n")
            else if (diedWhileShowing) append("The PSP closed while it was on screen, and left no crash note.\n")
            val log = if (note.contains("--- PSP system log ---")) "" else files.tail(files.pspLog, 300)
            val key = ReportTools.keyLines(log)
            if (key.isNotBlank()) append("\nMost important lines:\n").append(key).append("\n")
            if (log.isNotBlank()) append("\n--- PSP system log ---\n").append(log).append("\n")
        }
        val box = page()
        val title = when {
            duringUnpack -> "The unpacker stopped"
            note.startsWith("The PSP didn't start") -> "The PSP didn't start"
            else -> "The PSP closed unexpectedly"
        }
        box.addView(text(title, 22f))
        box.addView(text("The app itself is fine. Copy, Share or Save this report and send it to Claude.", 14f).apply {
            setPadding(0, dp(6), 0, dp(8))
        })
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(Color.WHITE)
            text = report; setTextIsSelectable(true); setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xFF101826.toInt())
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(button("Copy report") { ReportTools.copy(this, report) })
        row.addView(button("Share") { ReportTools.share(this, report) })
        row.addView(button("Save to Downloads") { ReportTools.save(this, report) })
        if (files.firmwareReady()) row.addView(button("Start the PSP again") { files.crash.delete(); launchPsp() })
        row.addView(button("Set up again") { files.crash.delete(); files.fw.deleteRecursively(); showSetup() })
        box.addView(row)
    }

    private fun versionName(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    // ---------- file picking ----------

    private fun openPicker() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        @Suppress("DEPRECATION")
        startActivityForResult(i, pickFirmware)
    }

    @Deprecated("Activity result API kept simple on purpose")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode == RESULT_OK && requestCode == pickFirmware) {
            busy = true
            checkAndInstall { contentResolver.openInputStream(uri)!! }
        }
    }

    /** Hooks for the automatic tests on a virtual phone. Only in test builds. */
    private fun handleTestIntent(i: Intent?) {
        if (i == null || (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val path = i.getStringExtra("testFirmware")
        if (path != null) {
            i.removeExtra("testFirmware")
            showSetup()
            checkAndInstall { File(path).inputStream() }
        }
        if (i.getBooleanExtra("testCrash", false)) {
            i.removeExtra("testCrash")
            busy = true   // keep onResume from launching a second PSP
            launchPsp(testCrash = true)
            ui.postDelayed({ busy = false }, 1500)
        }
    }

    // ---------- small helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat(); setStroke(dp(1), Color.argb(200, 255, 255, 255)); setColor(Color.argb(40, 255, 255, 255))
        }
        setPadding(dp(20), dp(8), dp(20), dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(6), dp(6), dp(6), dp(6))
        }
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
