package com.sheikh.orbit

import android.app.ActivityManager
import android.content.Context
import java.io.File

/** Where everything lives in the app's own storage. */
class Files(val ctx: Context) {
    val fw get() = File(ctx.filesDir, "fw")
    val flash0 get() = File(fw, "F0")
    val memoryStick get() = File(ctx.filesDir, "ms0")
    /** Notes left by a crash in any of the app's processes. */
    val crash get() = File(ctx.filesDir, "crash.txt")
    /** The PSP's system log, written line by line while it runs. */
    val pspLog get() = File(ctx.filesDir, "psp-log.txt")
    /** Exists while the PSP screen is showing. Still there afterwards means the PSP died. */
    val running get() = File(ctx.filesDir, "psp-running")
    /** Status of the unpacker: running, ok|..., or error|... */
    val unpackState get() = File(ctx.filesDir, "unpack-state.txt")
    val exitFlag get() = File(ctx.filesDir, "power-off")

    fun firmwareReady() = File(flash0, "vsh/etc/version.txt").exists()

    fun processAlive(suffix: String): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val name = ctx.packageName + suffix
        return am.runningAppProcesses?.any { it.processName == name } == true
    }

    fun tail(f: File, lines: Int): String {
        if (!f.exists()) return ""
        val all = try { f.readLines() } catch (e: Exception) { return "" }
        return all.takeLast(lines).joinToString("\n")
    }
}
