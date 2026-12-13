package com.nizam.app.feature.duet

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.nizam.app.MainActivity
import kotlin.math.abs

/**
 * The live bar floating over other apps: a small dark pill that shows what's live (the next prayer,
 * a timer, a task running). Off until the person turns it on in the chat. Drag it anywhere, hold it
 * to shrink it to a dot so it covers nothing, tap to open Atlas, drag it to the bottom edge to turn it off.
 * A foreground service, because Android removes background overlays within minutes.
 */
class LivePillService : Service() {
    private var pill: TextView? = null
    private var small = false
    private val wm by lazy { getSystemService(WindowManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { DuetPrefs.setFloating(this, false); stopSelf(); return START_NOT_STICKY }
        startForeground()
        if (pill == null && Settings.canDrawOverlays(this)) show()
        current = this
        update()
        return START_STICKY
    }

    private fun startForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("live_pill", "Floating live pill", NotificationManager.IMPORTANCE_MIN))
        val stop = PendingIntent.getService(this, 3, Intent(this, LivePillService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "live_pill")
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle("Atlas live pill is on")
            .setContentText("It floats over your apps. Drag it to the bottom edge to turn it off.")
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(9, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        val view = TextView(this).apply {
            textSize = 13f; setTextColor(0xFFF6EEE3.toInt()); gravity = Gravity.CENTER; compoundDrawablePadding = dp(8)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(220)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(40).toFloat(); setColor(0xF22B2A28.toInt()) }
            elevation = dp(8).toFloat(); contentDescription = "Atlas live pill"
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = dp(10) }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt(); params.y = startY + (e.rawY - downY).toInt()
                    runCatching { wm.updateViewLayout(v, params) }; true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                    when {
                        moved < 20 && e.eventTime - e.downTime > 500 -> { small = !small; update() }   // hold: shrink to a dot, or grow back
                        moved < 20 -> runCatching { startActivity((packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
                        e.rawY > resources.displayMetrics.heightPixels * 0.9f -> { DuetPrefs.setFloating(this, false); stopSelf() }
                    }
                    true
                }
                else -> false
            }
        }
        if (inApp) view.visibility = android.view.View.GONE
        runCatching { wm.addView(view, params); pill = view }
    }

    fun update() {
        val v = pill ?: return
        val top = LiveBar.items.value.firstOrNull { it.loud } ?: LiveBar.items.value.firstOrNull()
        // the chosen Atlas mark leads the pill, as it does in the app
        val badge = runCatching { resources.getIdentifier("ic_atlas_badge_" + com.nizam.app.feature.icon.AppIcons.shape(this), "drawable", packageName) }.getOrDefault(0)
        if (badge != 0) runCatching { getDrawable(badge)?.apply { setBounds(0, 0, dp(22), dp(22)) }?.let { v.setCompoundDrawablesRelative(it, null, null, null) } }
        v.text = when {
            small -> if (badge != 0) "" else top?.icon ?: "✦"
            top != null -> "${top.icon}  ${top.label}"
            else -> "Atlas"
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        pill?.let { runCatching { wm.removeView(it) } }; pill = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var current: LivePillService? = null
        private val main = Handler(Looper.getMainLooper())

        fun canShow(c: Context) = Settings.canDrawOverlays(c)
        fun start(c: Context) = runCatching { c.startForegroundService(Intent(c, LivePillService::class.java)) }
        fun stop(c: Context) = runCatching { c.startService(Intent(c, LivePillService::class.java).setAction("stop")) }
        /** Called by the live bar's loop: the pill shows the newest live item. */
        fun refresh(c: Context) { val s = current ?: return; main.post { s.update() } }
        /** Atlas is on screen: the pill steps aside so it never covers Atlas's own header, and comes back when you leave. */
        @Volatile var inApp = false
        fun inApp(on: Boolean) { inApp = on; val s = current ?: return; main.post { s.pill?.visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE } }
        fun permissionIntent(c: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${c.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
