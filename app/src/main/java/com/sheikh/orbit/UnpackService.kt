package com.sheikh.orbit

import android.app.Service
import android.content.Intent
import android.os.IBinder
import java.io.File

/**
 * Unpacks the update file in its own process (":worker"), so even a crash while decrypting
 * can't close the app. The result goes into a small status file the setup screen watches.
 */
class UnpackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val path = intent?.getStringExtra("path") ?: run { stopSelf(); return START_NOT_STICKY }
        val files = Files(this)
        OrbitNative.installCrashHandler(files.crash.absolutePath)
        files.unpackState.writeText("running")
        Thread(null, {
            val result = try {
                files.fw.deleteRecursively(); files.fw.mkdirs()
                OrbitNative.unpack(path, files.fw.absolutePath)
            } catch (e: Throwable) {
                "error|${e.message}"
            }
            File(path).delete()
            files.unpackState.writeText(result)
            stopSelf()
        }, "unpack", 64L shl 20).start()
        return START_NOT_STICKY
    }
}
