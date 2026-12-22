package com.sheikh.orbit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.SurfaceHolder
import android.view.SurfaceView

/** The PSP screen. Runs the machine on its own thread at 60 frames a second. */
class PspView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {
    private val pixels = IntArray(480 * 272)
    private val bitmap = Bitmap.createBitmap(480, 272, Bitmap.Config.ARGB_8888)
    private val src = Rect(0, 0, 480, 272)
    private val dst = RectF()
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        textSize = 13f * resources.displayMetrics.density
    }

    @Volatile private var running = false
    private var thread: Thread? = null

    /** Keep the PSP's 16:9-ish shape, or fill the whole phone screen. */
    @Volatile var stretch = false

    /** Told when the PSP switches between the XMB and a game, so the right controls show. */
    var onModeChange: (() -> Unit)? = null

    init { holder.addCallback(this) }

    override fun surfaceCreated(h: SurfaceHolder) {
        running = true
        thread = Thread(this, "psp").also { it.start() }
    }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) {}

    override fun surfaceDestroyed(h: SurfaceHolder) {
        running = false
        thread?.join(1000)
        thread = null
    }

    /** Called once, off the UI thread, when the PSP stops or stays black too long. */
    var onTrouble: ((String) -> Unit)? = null
    private var troubleSent = false
    private var blackFrames = 0
    private var stoppedFrames = 0

    override fun run() {
        var next = System.nanoTime()
        while (running) {
            OrbitNative.setInput(Input.buttons(), Input.analogX, Input.analogY)
            val state = OrbitNative.frame(pixels)
            if (state == 3) blackFrames++
            if (state == 1) stoppedFrames++
            if (!troubleSent && (stoppedFrames == 90 || blackFrames == 60 * 25)) {
                troubleSent = true
                onTrouble?.invoke(if (state == 1) "The PSP stopped while starting." else "The PSP is still on a black screen after 25 seconds.")
            }
            val g = OrbitNative.inGame()
            if (g != Input.inGame) { Input.inGame = g; onModeChange?.invoke() }
            bitmap.setPixels(pixels, 0, 480, 0, 0, 480, 272)
            val c = try { holder.lockCanvas() } catch (e: Exception) { null }
            if (c != null) {
                c.drawColor(Color.BLACK)
                val w = c.width.toFloat(); val h = c.height.toFloat()
                if (stretch) dst.set(0f, 0f, w, h) else {
                    val s = minOf(w / 480f, h / 272f)
                    val dw = 480f * s; val dh = 272f * s
                    dst.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
                }
                c.drawBitmap(bitmap, src, dst, picture)
                if (state == 1) {
                    val why = OrbitNative.stopReason()
                    c.drawText("The PSP stopped: $why", 24f, h - 48f, text)
                    c.drawText("Hold three fingers on the screen for the system log.", 24f, h - 24f, text)
                }
                try { holder.unlockCanvasAndPost(c) } catch (_: Exception) {}
            }
            next += 16_666_667L
            val wait = next - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            else next = System.nanoTime()
        }
    }
}
