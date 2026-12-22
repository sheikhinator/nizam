package com.sheikh.orbit

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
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

/**
 * The PSP itself. Runs in its own process (":psp"), so if the emulated system ever
 * crashes, only this screen goes; the app comes back and shows what happened.
 */
class PspActivity : Activity() {

    private val pickApp = 2

    private lateinit var root: FrameLayout
    private lateinit var files: Files
    private var psp: PspView? = null
    private var controls: ControlsView? = null
    private var panel: View? = null
    private val prefs by lazy { getSharedPreferences("orbit", MODE_PRIVATE) }

    private val flash0 get() = files.flash0
    private val memoryStick get() = files.memoryStick
    private val model get() = prefs.getInt("model", 3000)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        files = Files(this)
        OrbitNative.installCrashHandler(files.crash.absolutePath)
        OrbitNative.setLogFile(files.pspLog.absolutePath)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        makeMemoryStick()
        if (!files.firmwareReady()) { finish(); return }
        startPsp()
        maybeTestCrash(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        maybeTestCrash(intent)
    }

    /** Test builds only: crash the PSP part on purpose, to prove the app survives it. */
    private fun maybeTestCrash(i: Intent?) {
        if (i?.getBooleanExtra("testCrash", false) == true &&
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            root.postDelayed({ OrbitNative.testCrash() }, 2000)
        }
    }

    override fun onStart() { super.onStart(); files.running.writeText("1") }

    override fun onStop() { super.onStop(); files.running.delete() }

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

    /** The memory stick lives in the app's own storage, laid out like a real PSP's. */
    private fun makeMemoryStick() {
        for (d in listOf("PSP/GAME", "PSP/SAVEDATA", "PSP/PHOTO", "PSP/SYSTEM", "ISO", "MUSIC", "PICTURE", "VIDEO", "seplugins"))
            File(memoryStick, d).mkdirs()
    }

    // ---------- the PSP ----------

    private fun startPsp() {
        root.removeAllViews()
        val view = PspView(this)
        val ctl = ControlsView(this)
        ctl.buttonMode = ControlsView.ButtonMode.values()[prefs.getInt("buttonMode", 0)]
        ctl.load(prefs.getString("layout_default", null))
        ctl.onPanel = { showPanel() }
        ctl.onEditDone = { prefs.edit().putString("layout_default", ctl.save()).apply() }
        view.stretch = prefs.getBoolean("stretch", false)
        view.onModeChange = { ctl.postInvalidate() }
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(ctl, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        psp = view; controls = ctl
        Thread(null, {
            val ok = OrbitNative.boot(flash0.absolutePath, model)
            if (!ok) runOnUiThread { reportFailedStart() }
        }, "psp-boot", 64L shl 20).start()
    }

    // ---------- the hidden panel (three fingers, two seconds) ----------

    private fun showPanel() {
        if (panel != null) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(215, 6, 12, 24))
            setPadding(dp(32), dp(16), dp(32), dp(16))
            isClickable = true
        }
        fun section(vararg views: View) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            views.forEach { row.addView(it) }
            box.addView(row)
        }
        box.addView(text("PSP panel", 20f, true).apply { setPadding(0, 0, 0, dp(10)) })
        val ctl = controls
        val modeNames = listOf("In games only", "Always", "Never")
        val modeBtn = button("Buttons: ${modeNames[prefs.getInt("buttonMode", 0)]}") {}
        modeBtn.setOnClickListener {
            val m = (prefs.getInt("buttonMode", 0) + 1) % 3
            prefs.edit().putInt("buttonMode", m).apply()
            ctl?.buttonMode = ControlsView.ButtonMode.values()[m]
            modeBtn.text = "Buttons: ${modeNames[m]}"
            ctl?.invalidate()
        }
        section(button("Add apps") { openPicker(pickApp, arrayOf("*/*")) },
            button("Move buttons") { closePanel(); ctl?.editMode = true })
        section(modeBtn, button(if (psp?.stretch == true) "Screen: Fill" else "Screen: PSP shape") {
            val s = !(psp?.stretch ?: false); psp?.stretch = s
            prefs.edit().putBoolean("stretch", s).apply(); closePanel()
        })
        section(button("System log") { showLog() },
            button("Restart PSP") { closePanel(); restartPsp() })
        section(button("Power off") { powerOff() },
            button("Set up again") { closePanel(); setupAgain() },
            button("Close") { closePanel() })
        panel = box
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closePanel() { panel?.let { root.removeView(it) }; panel = null }

    private fun showLog(heading: String? = null) {
        closePanel()
        val log = OrbitNative.log().ifBlank { files.tail(files.pspLog, 400) }
        val key = ReportTools.keyLines(log)
        val body = (heading?.let { "$it\n\n" } ?: "") +
            (if (key.isNotBlank()) "Most important lines:\n$key\n\n--- full log ---\n" else "") + log
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(Color.WHITE)
            text = body
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.argb(235, 4, 8, 16)); addView(tv) }
        val wrap = FrameLayout(this)
        wrap.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(button("Copy") { ReportTools.copy(this, body) })
        btns.addView(button("Share") { ReportTools.share(this, body) })
        btns.addView(button("Save") { ReportTools.save(this, body) })
        btns.addView(button("Close") { closePanel() })
        wrap.addView(btns, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        panel = wrap
        root.addView(wrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Hands a failed start to the main screen, which shows the full report. */
    private fun reportFailedStart() {
        // The log held in memory here is the surest copy, so hand it over whole.
        val log = try { OrbitNative.log() } catch (e: Throwable) { "" }
        val text = "The PSP didn't start.\n\n" +
            (ReportTools.keyLines(log).takeIf { it.isNotBlank() }?.let { "Most important lines:\n$it\n\n" } ?: "") +
            "--- PSP system log ---\n" + log.ifBlank { "(the PSP wrote no log lines)" } + "\n"
        files.crash.writeText(text)
        ReportTools.saveQuietly(this, text)
        files.running.delete()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** A clean restart: a fresh process, like holding the power switch. */
    private fun restartPsp() {
        files.running.delete()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun powerOff() {
        files.exitFlag.writeText("1")
        files.running.delete()
        finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun setupAgain() {
        files.running.delete()
        files.fw.deleteRecursively()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    // ---------- adding apps ----------

    private fun addApp(uri: Uri) {
        Thread {
            try {
                val name = displayName(uri) ?: "app.pbp"
                val lower = name.lowercase()
                val dest = when {
                    lower.endsWith(".pbp") -> {
                        val folder = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_ -]"), "_").ifBlank { "APP" }
                        File(memoryStick, "PSP/GAME/$folder").also { it.mkdirs() }.let { File(it, "EBOOT.PBP") }
                    }
                    lower.endsWith(".iso") || lower.endsWith(".cso") -> File(memoryStick, "ISO/$name")
                    lower.endsWith(".prx") -> File(memoryStick, "seplugins/$name")
                    else -> File(memoryStick, "PSP/GAME/$name")
                }
                contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { i.copyTo(it) } }
                runOnUiThread { toast("Added $name to the memory stick.") }
            } catch (e: Exception) {
                runOnUiThread { toast("Couldn't add that file: ${e.message}") }
            }
        }.start()
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun openPicker(code: Int, types: Array<String>) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, types)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, code)
    }

    @Deprecated("Activity result API kept simple on purpose")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            pickApp -> { closePanel(); addApp(uri) }
        }
    }

    // ---------- triggers, gamepads and the back gesture ----------

    private fun keyBits(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2 -> Psp.L
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2 -> Psp.R
        KeyEvent.KEYCODE_BUTTON_A -> Psp.CROSS
        KeyEvent.KEYCODE_BUTTON_B -> Psp.CIRCLE
        KeyEvent.KEYCODE_BUTTON_X -> Psp.SQUARE
        KeyEvent.KEYCODE_BUTTON_Y -> Psp.TRIANGLE
        KeyEvent.KEYCODE_BUTTON_START -> Psp.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Psp.SELECT
        KeyEvent.KEYCODE_BUTTON_MODE -> Psp.HOME
        KeyEvent.KEYCODE_DPAD_UP -> Psp.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Psp.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Psp.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Psp.RIGHT
        else -> 0
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val b = keyBits(keyCode)
        if (b != 0 && psp != null) { Input.keys = Input.keys or b; controls?.poke(); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val b = keyBits(keyCode)
        if (b != 0 && psp != null) { Input.keys = Input.keys and b.inv(); return true }
        return super.onKeyUp(keyCode, event)
    }

    @Deprecated("Back works as the PSP's circle button")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            panel != null -> closePanel()
            controls?.editMode == true -> { controls?.editMode = false; controls?.let { prefs.edit().putString("layout_default", it.save()).apply() } }
            psp != null -> Input.tap(Psp.CIRCLE)
            else -> {}
        }
    }

    // ---------- small helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, bold: Boolean) = TextView(this).apply {
        text = s; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat(); setStroke(dp(1), Color.argb(200, 255, 255, 255)); setColor(Color.argb(40, 255, 255, 255))
        }
        setPadding(dp(22), dp(8), dp(22), dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(8), dp(6), dp(8), dp(6))
        }
        setOnClickListener { onClick() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
