package com.nizam.app.feature.duet

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.nizam.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps Atlas awake while tasks are being worked on, so they carry on after the app is closed, and
 * shows a live line in the notification shade with what Atlas is doing. It stops by itself when no
 * task is running.
 */
class DuetWorkService : Service() {

    companion object {
        private const val CHANNEL = "atlas_tasks"
        private const val ID = 5920

        fun start(c: Context) {
            runCatching {
                val i = Intent(c.applicationContext, DuetWorkService::class.java)
                if (Build.VERSION.SDK_INT >= 26) c.applicationContext.startForegroundService(i) else c.applicationContext.startService(i)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ok = runCatching {
            val n = build("Working on your tasks", "Starting…", 0, 0)
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        if (loop?.isActive != true) loop = scope.launch { watch() }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        var idle = 0
        while (true) {
            val ids = DuetBrain.runningIds()
            if (ids.isEmpty()) {
                idle++
                if (idle >= 3) break
            } else {
                idle = 0
                val tasks = ids.mapNotNull { DuetStore.task(it) }
                val first = tasks.firstOrNull()
                if (first != null) {
                    val total = first.steps.size.coerceAtLeast(1)
                    val done = first.steps.count { it.status == "done" || it.status == "skipped" }
                    val step = first.steps.firstOrNull { it.status == "doing" }?.text ?: "Thinking it through"
                    val title = if (tasks.size == 1) first.title else "${tasks.size} tasks running · ${first.title}"
                    runCatching { manager().notify(ID, build(title, step, done, total)) }
                }
            }
            delay(2000)
        }
        runCatching { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) }
        stopSelf()
    }

    private fun manager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun build(title: String, text: String, done: Int, total: Int): android.app.Notification {
        if (Build.VERSION.SDK_INT >= 26) runCatching {
            manager().createNotificationChannel(NotificationChannel(CHANNEL, "Tasks in progress", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("route", "duet/tasks"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(title.take(80))
            .setContentText(AtlasMind.stepLine(text, 120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(AtlasMind.stepLine(text, 300)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .apply { if (total > 0) setProgress(total, done, false) else setProgress(0, 0, true) }
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
