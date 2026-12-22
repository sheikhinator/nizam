package com.sheikh.orbit

import android.app.Application
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter

/** Runs first in every process of the app: catches crashes and writes them down. */
class OrbitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val files = Files(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                files.crash.appendText("App crash in ${processLabel()} (thread ${t.name}):\n$sw\n")
            } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
    }

    private fun processLabel(): String {
        val n = if (Build.VERSION.SDK_INT >= 28) getProcessName() else packageName
        return when {
            n.endsWith(":psp") -> "the PSP screen"
            n.endsWith(":worker") -> "the unpacker"
            else -> "the main screen"
        }
    }
}
