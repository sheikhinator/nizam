package com.sheikh.orbit

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * A game, full screen. Runs in its own process (":psp"): quitting a game ends the process,
 * so every game starts fresh, and a crash in a game can never take the menu with it.
 */
class GameActivity : Activity(), SurfaceHolder.Callback, Choreographer.FrameCallback {

    companion object {
        /** One game per process. */
        @Volatile private var started = false
        private var gameFd = -1
        private var gameName = ""
        private var gameKey = ""
    }

    private lateinit var root: FrameLayout
    private lateinit var files: Files
    private lateinit var settings: Settings
    private lateinit var screen: SurfaceView
    private lateinit var controls: ControlsView
    private var panel: View? = null
    /** Fast forward: 1 = normal speed. Off every time a game starts. */
    private var speed = 1
    private var noteView: TextView? = null
    private val ui = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var running = false
    private var warnedSlow = false

    // Gamepad stick, separate from the touch stick.
    private var padX = 128; private var padY = 128

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        files = Files(this)
        settings = Settings(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)

        screen = SurfaceView(this)
        screen.holder.addCallback(this)
        controls = ControlsView(this)
        controls.inGameScreen = true
        controls.buttonMode = ControlsView.ButtonMode.values()[settings.buttonMode]
        controls.load(settings.layout)
        controls.onPanel = { showPanel() }
        controls.onEditDone = { settings.layout = controls.save() }
        Input.inGame = true
        root.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        if (!started) startGame(intent) else Player.setPaused(false)
    }

    private fun startGame(i: Intent) {
        val path = gamePath(i)
        if (path == null) {
            reportTrouble("The game file couldn't be opened. It may have been moved or deleted, or the games folder needs choosing again in Games.")
            return
        }
        try {
            CoreFiles.prepare(this)
        } catch (e: Exception) {
            reportTrouble("Couldn't prepare the player's files: ${e.message}"); return
        }
        Player.setLogFile(files.pspLog.absolutePath)
        Player.addLog("Starting $gameName")
        val ok = Player.start(CoreFiles.corePath(this), CoreFiles.system(this).absolutePath,
            CoreFiles.saves(this).absolutePath, path, gameFd, settings.coreOptions(), settings.nickname)
        if (!ok) { reportTrouble("The player couldn't start."); return }
        Player.setStretch(settings.stretch)
        if (settings.remaster) Remaster.start(this)
        started = true
        startedAt = System.currentTimeMillis()
        files.running.writeText(gameKey)
        ui.postDelayed(::poll, 400)
    }

    /**
     * The game's name for the core. A game on the memory stick is a plain file path. A game
     * picked from a folder belongs to the phone's file picker, and Android doesn't let other
     * apps open it again by path, so we open it here once and hand the open file to the
     * player ([gameFd]); the core then reads it under a made-up name.
     */
    private fun gamePath(i: Intent): String? {
        gameName = i.getStringExtra("name") ?: "game"
        i.getStringExtra("path")?.let { gameKey = it; gameFd = -1; return it }
        val uri = i.data ?: return null
        gameKey = uri.toString()
        return try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return null
            gameFd = pfd.detachFd()   // the player owns it now, for as long as the game runs
            val ext = gameName.substringAfterLast('.', "iso").lowercase()
            val dir = File(filesDir, "links").also { it.mkdirs() }
            dir.listFiles()?.forEach { it.delete() }   // old links from earlier builds
            File(dir, "game.$ext").absolutePath
        } catch (e: Exception) {
            Player.addLog("Opening the game failed: ${e.message}")
            null
        }
    }

    // ---------- watching the game ----------

    private fun poll() {
        if (isFinishing) return
        val s = Player.readStatus()
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            try { File(filesDir, "play-status.txt").writeText(Player.status()) } catch (_: Exception) {}
        if (s.note.isNotBlank()) note(s.note)
        when (s.phase) {
            2 -> { reportTrouble(s.why.ifBlank { "The game couldn't start." }); return }
            3 -> { quitGame(); return }
            1 -> running = true
            else -> if (System.currentTimeMillis() - startedAt > 40_000) {
                reportTrouble("The game took too long to start."); return
            }
        }
        if (running && s.pictures == 0L && !warnedSlow && System.currentTimeMillis() - startedAt > 20_000) {
            warnedSlow = true
            note("Still loading. If the screen stays black, open the panel and choose System log.")
        }
        ui.postDelayed(::poll, 500)
    }

    private fun note(s: String) {
        noteView?.let { root.removeView(it) }
        val t = TextView(this).apply {
            text = s; setTextColor(Color.WHITE); textSize = 13f
            setBackgroundColor(Color.argb(170, 0, 0, 0)); setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        root.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        noteView = t
        ui.postDelayed({ if (noteView === t) { root.removeView(t); noteView = null } }, 4000)
    }

    private fun reportTrouble(why: String) {
        val log = try { Player.log() } catch (e: Throwable) { "" }
        val text = "The game didn't start.\n$why\nGame: $gameName\n\n" +
            (ReportTools.keyLines(log).takeIf { it.isNotBlank() }?.let { "Most important lines:\n$it\n\n" } ?: "") +
            "--- PSP system log ---\n" + log.ifBlank { "(no log lines)" } + "\n"
        files.crash.writeText(text)
        leave()
    }

    private fun quitGame() { files.crash.delete(); leave() }

    /** Back to the menu, and end this process so the next game starts clean. */
    private fun leave() {
        files.running.delete()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        ui.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
    }

    // ---------- screen and input ----------

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { Player.setSurface(holder.surface) }
    override fun surfaceDestroyed(holder: SurfaceHolder) { Player.setSurface(null) }

    override fun onResume() {
        super.onResume()
        if (panel == null) Player.setPaused(false)
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onPause() {
        super.onPause()
        Player.setPaused(true)
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        val touchStick = Input.analogX != 128 || Input.analogY != 128
        val x = if (touchStick) Input.analogX else padX
        val y = if (touchStick) Input.analogY else padY
        Player.setInput(if (panel == null) Input.buttons() else 0, x, y)
        Choreographer.getInstance().postFrameCallback(this)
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

    private fun keyBits(code: Int): Int = Keys.bits(code)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val b = keyBits(keyCode)
        if (b != 0 && panel == null) { Input.keys = Input.keys or b; controls.poke(); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val b = keyBits(keyCode)
        if (b != 0) { Input.keys = Input.keys and b.inv(); return true }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK) && e.action == MotionEvent.ACTION_MOVE) {
            padX = (128 + e.getAxisValue(MotionEvent.AXIS_X) * 127).toInt().coerceIn(0, 255)
            padY = (128 + e.getAxisValue(MotionEvent.AXIS_Y) * 127).toInt().coerceIn(0, 255)
            // Triggers that report as axes.
            var k = Input.keys and (Psp.L or Psp.R).inv()
            if (maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.4f) k = k or Psp.L
            if (maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.4f) k = k or Psp.R
            val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            k = k and (Psp.UP or Psp.DOWN or Psp.LEFT or Psp.RIGHT).inv()
            if (hx < -0.5f) k = k or Psp.LEFT; if (hx > 0.5f) k = k or Psp.RIGHT
            if (hy < -0.5f) k = k or Psp.UP; if (hy > 0.5f) k = k or Psp.DOWN
            Input.keys = k
            controls.poke()
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    @Deprecated("Back opens the game panel")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            controls.editMode -> { controls.editMode = false; settings.layout = controls.save() }
            panel != null -> closePanel()
            else -> showPanel()
        }
    }

    // ---------- the game panel (back, or three fingers for two seconds) ----------

    private fun showPanel() {
        if (panel != null) return
        Player.setPaused(true)
        Input.touch = 0; Input.keys = 0
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(215, 6, 12, 24)); setPadding(dp(32), dp(12), dp(32), dp(12)); isClickable = true
        }
        fun row(vararg v: View) { box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; v.forEach { addView(it) } }) }
        box.addView(TextView(this).apply {
            text = gameName.substringBeforeLast('.'); textSize = 19f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); setPadding(0, 0, 0, dp(8))
        })
        val modes = listOf("Buttons: shown", "Buttons: always", "Buttons: hidden")
        val modeBtn = button(modes[settings.buttonMode]) {}
        modeBtn.setOnClickListener {
            val m = (settings.buttonMode + 1) % 3; settings.buttonMode = m
            controls.buttonMode = ControlsView.ButtonMode.values()[m]; modeBtn.text = modes[m]; controls.invalidate()
        }
        val shapeBtn = button(if (settings.stretch) "Screen: fill" else "Screen: PSP shape") {}
        shapeBtn.setOnClickListener {
            settings.stretch = !settings.stretch; Player.setStretch(settings.stretch)
            shapeBtn.text = if (settings.stretch) "Screen: fill" else "Screen: PSP shape"
        }
        fun ffText() = if (speed == 1) "Fast forward: off" else "Fast forward: ${speed}x"
        val ffBtn = button(ffText()) {}
        ffBtn.setOnClickListener {
            speed = when (speed) { 1 -> 2; 2 -> 3; else -> 1 }
            Player.setSpeed(speed); ffBtn.text = ffText()
        }
        row(button("Resume") { closePanel() }, button("Save state") { state(true) }, button("Load state") { state(false) })
        row(ffBtn)
        row(button("Move buttons") { closePanel(); Player.setPaused(true); controls.editMode = true }, modeBtn, shapeBtn)
        row(button("System log") { showLog() }, button("Quit game") { quitGame() })
        panel = box
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closePanel() {
        panel?.let { root.removeView(it) }; panel = null
        if (!controls.editMode) Player.setPaused(false)
    }

    private fun stateFile() = File(CoreFiles.states(this), gameKey.hashCode().toUInt().toString(16) + ".state")

    private fun state(save: Boolean) {
        val f = stateFile()
        if (!save && !f.exists()) { toast("No saved state for this game yet."); return }
        closePanel()
        Thread {
            val r = if (save) Player.saveState(f.absolutePath) else Player.loadState(f.absolutePath)
            runOnUiThread {
                if (r.startsWith("ok")) toast(if (save) "State saved." else "State loaded.")
                else toast("Couldn't ${if (save) "save" else "load"} the state: ${r.substringAfter('|')}")
            }
        }.start()
    }

    private fun showLog() {
        val log = Player.log()
        val wrap = ReportTools.page(this, "System log", "Copy, Share or Save it and send it to Claude.", log, listOf(
            button("Copy") { ReportTools.copy(this, log) }, button("Share") { ReportTools.share(this, log) },
            button("Save") { ReportTools.save(this, log) }, button("Close") { panel?.let { root.removeView(it) }; panel = null; showPanel() }))
        panel?.let { root.removeView(it) }
        panel = wrap
        root.addView(wrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat(); setStroke(dp(1), Color.argb(200, 255, 255, 255)); setColor(Color.argb(40, 255, 255, 255))
        }
        setPadding(dp(20), dp(6), dp(20), dp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(6), dp(5), dp(6), dp(5)) }
        setOnClickListener { onClick() }
    }
}

/** Phone and gamepad keys to PSP buttons. The GT 50 Pro's shoulder triggers are L and R. */
object Keys {
    fun bits(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2 -> Psp.L
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2 -> Psp.R
        KeyEvent.KEYCODE_BUTTON_A -> Psp.CROSS
        KeyEvent.KEYCODE_BUTTON_B -> Psp.CIRCLE
        KeyEvent.KEYCODE_BUTTON_X -> Psp.SQUARE
        KeyEvent.KEYCODE_BUTTON_Y -> Psp.TRIANGLE
        KeyEvent.KEYCODE_BUTTON_START -> Psp.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Psp.SELECT
        KeyEvent.KEYCODE_DPAD_UP -> Psp.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Psp.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Psp.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Psp.RIGHT
        else -> 0
    }
}
