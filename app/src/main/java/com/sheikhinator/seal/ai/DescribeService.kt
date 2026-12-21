package com.sheikhinator.seal.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import com.sheikhinator.seal.R
import com.sheikhinator.seal.SealApp

/** Keeps the describer going after you leave Seal, with a plain notification. */
class DescribeService : Service() {
    companion object {
        private const val CHANNEL = "work"
        private const val ID = 7

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, DescribeService::class.java))
        }
    }

    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Background work", NotificationManager.IMPORTANCE_LOW))
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_work)
            .setContentTitle("Working in the background")
            .setOngoing(true)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
        startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (!running) {
            running = true
            Thread({
                val pm = getSystemService(PowerManager::class.java)
                val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "seal:work")
                wl.acquire(6 * 60 * 60 * 1000L)
                try {
                    (application as SealApp).describer.work()
                } finally {
                    if (wl.isHeld) wl.release()
                    running = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }, "seal-describer").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as SealApp).describer.stop()
        super.onDestroy()
    }
}
