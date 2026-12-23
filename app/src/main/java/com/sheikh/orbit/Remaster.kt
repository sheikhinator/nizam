package com.sheikh.orbit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import java.io.File
import java.nio.ByteBuffer

/**
 * Remaster's AI textures. It runs on two spare processor cores at low priority, never on the
 * graphics chip, so the game keeps its full speed. While a game plays, the core saves each new texture it meets
 * (memory stick PSP/TEXTURES/<game>/new/). This makes each one bigger and sharper with a
 * small upscaling network on the phone, puts it next to the game's other textures, and
 * asks the core to swap the new ones in. Runs quietly in the background, one at a time.
 */
object Remaster {
    @JvmStatic external fun init(modelDir: String, allowGpu: Boolean): String
    @JvmStatic external fun upscale(rgba: ByteArray, w: Int, h: Int, scale: Int): ByteArray?

    private val loaded: Boolean = try { System.loadLibrary("orbitai"); true } catch (e: Throwable) { false }
    @Volatile private var worker: Thread? = null
    @Volatile var done = 0; private set

    /** Textures bigger than this on either side are left as they are (they are rarely blurry). */
    private const val MAX_SIDE = 512
    private const val MODELS = "remaster"

    fun start(ctx: Context) {
        if (worker != null) return
        if (!loaded) { Player.addLog("Remaster: AI upscaling isn't in this build"); return }
        val app = ctx.applicationContext
        worker = Thread({ run(app) }, "remaster").apply { isDaemon = true; start() }
    }

    fun stop() { worker?.interrupt(); worker = null }

    private fun models(ctx: Context): File {
        val dir = File(ctx.filesDir, MODELS).apply { mkdirs() }
        for (name in ctx.assets.list(MODELS) ?: emptyArray()) {
            val f = File(dir, name)
            if (f.exists() && f.length() > 0) continue
            ctx.assets.open("$MODELS/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        return dir
    }

    private fun run(ctx: Context) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val how = try { init(models(ctx).absolutePath, false) } catch (e: Throwable) { "error|${e.message}" }
        Player.addLog("Remaster: AI upscaler $how")
        if (how.startsWith("error")) { worker = null; return }
        val root = File(CoreFiles.saves(ctx), "PSP/TEXTURES")
        val failed = HashSet<String>()
        var reloads = 0
        var sinceReload = 0
        var lastReload = System.currentTimeMillis()
        try {
            while (!Thread.currentThread().isInterrupted) {
                val now = System.currentTimeMillis()
                // Only files the core finished writing a moment ago.
                val waiting = root.listFiles()?.flatMap { game ->
                    File(game, "new").listFiles { f -> f.name.endsWith(".png") && now - f.lastModified() > 1500 }?.toList() ?: emptyList()
                }?.filter { it.path !in failed } ?: emptyList()
                for (f in waiting.take(16)) {
                    if (Thread.currentThread().isInterrupted) break
                    if (one(f, File(f.parentFile!!.parentFile, f.name))) { done++; sinceReload++ } else failed += f.path
                }
                // Swap the new textures in: soon after the first ones, then in batches.
                val quiet = waiting.isEmpty()
                if (sinceReload > 0 && (quiet || sinceReload >= 24) && now - lastReload > 8000) {
                    reloads++
                    Player.setOption("ppsspp_texture_reload", reloads.toString())
                    Player.addLog("Remaster: upscaled $done textures, swapping them in")
                    sinceReload = 0; lastReload = now
                }
                if (quiet) Thread.sleep(3000)
            }
        } catch (e: InterruptedException) {
        } catch (e: Throwable) {
            Player.addLog("Remaster: stopped (${e.message})")
        }
    }

    /** Upscales one saved texture into `dest`. The saved one is removed when done. */
    private fun one(src: File, dest: File): Boolean {
        val opts = BitmapFactory.Options().apply { inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = BitmapFactory.decodeFile(src.path, opts) ?: return false
        val w = bmp.width; val h = bmp.height
        if (w > MAX_SIDE || h > MAX_SIDE || w < 4 || h < 4) { bmp.recycle(); src.delete(); return true }
        val scale = if (maxOf(w, h) <= 128) 4 else 2
        val inBuf = ByteBuffer.allocate(w * h * 4)
        bmp.copyPixelsToBuffer(inBuf); bmp.recycle()
        val out = upscale(inBuf.array(), w, h, scale) ?: return false
        val big = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
        big.isPremultiplied = false
        big.copyPixelsFromBuffer(ByteBuffer.wrap(out))
        val tmp = File(dest.path + ".part")
        tmp.outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
        big.recycle()
        if (!tmp.renameTo(dest)) { tmp.delete(); return false }
        src.delete()
        return true
    }
}
