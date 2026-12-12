package com.nizam.app.feature.duet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.nizam.app.AppContainer
import com.nizam.app.MainActivity
import com.nizam.app.ui.nav.Routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What's live right now, in one place, for the live bar: the pill at the top of the chat, the
 * live notification in the status bar when Atlas is in the background, and the optional floating
 * pill over other apps. Tasks running, tasks waiting on you, the next prayer, a timer, music,
 * a screen recording. All three surfaces read the same list.
 */
object LiveBar {

    data class Item(
        val key: String, val icon: String, val label: String, val detail: String, val route: String,
        /** when it ends or happens, for a countdown; 0 when it has none */
        val at: Long = 0L,
        /** worth showing in the collapsed pill; a quiet item only shows when the pill is opened */
        val loud: Boolean = true,
        /** a green dot: something is working */
        val busy: Boolean = false,
    )

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items

    /** Atlas is on screen: the status-bar copy steps aside, because the pill shows it. */
    @Volatile var foreground = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var prayer: Pair<String, Long>? = null
    private var prayerAt = 0L

    private val clock = DateTimeFormatter.ofPattern("h:mm a")
    private fun timeOf(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().format(clock)

    /** Starts the one loop that keeps the list fresh, once for the app's life. */
    fun start(c: AppContainer) {
        // opening the chat shows what's live at once, not a second later
        runCatching { _items.value = build(c.appContext, System.currentTimeMillis()) }
        if (job?.isActive == true) return
        job = scope.launch {
            var last = ""
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now - prayerAt > 60_000L || (prayer?.second ?: 0L) < now) { prayer = nextPrayer(c); prayerAt = now }
                val list = runCatching { build(c.appContext, now) }.getOrDefault(emptyList())
                _items.value = list
                // the status bar copy changes only when what's live changes; the countdown runs by itself
                val sig = (if (foreground) "fg" else "bg") + list.filter { it.loud && it.key != "tasks" }.joinToString("|") { it.key + it.label.filter { ch -> !ch.isDigit() } + it.at }
                if (sig != last) { last = sig; runCatching { mirror(c.appContext, list) } }
                runCatching { LivePillService.refresh(c.appContext) }
                delay(1000)
            }
        }
    }

    /** The next prayer and when it is, from the saved location and method. */
    suspend fun nextPrayer(c: AppContainer): Pair<String, Long>? = runCatching {
        val s = c.settingsRepository
        val lat = s.latitude.first(); val lng = s.longitude.first()
        val method = runCatching { com.nizam.app.feature.prayer.PrayerTimes.Method.valueOf(s.prayerMethod.first()) }
            .getOrElse { com.nizam.app.feature.prayer.PrayerTimes.Method.KARACHI }
        val hanafi = s.hanafiAsr.first()
        val now = LocalDateTime.now()
        var found: Pair<String, Long>? = null
        for (d in 0L..1L) {
            if (found != null) break
            val date = LocalDate.now().plusDays(d)
            val t = com.nizam.app.feature.prayer.PrayerTimes.calculate(date, lat, lng, method, hanafi)
            for ((name, hours) in listOf("Fajr" to t.fajr, "Dhuhr" to t.dhuhr, "Asr" to t.asr, "Maghrib" to t.maghrib, "Isha" to t.isha)) {
                if (hours.isNaN()) continue
                val at = date.atStartOfDay().plusSeconds((hours * 3600).toLong())
                if (at.isAfter(now)) { found = name to at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); break }
            }
        }
        found
    }.getOrNull()

    private fun build(c: Context, now: Long): List<Item> {
        val out = mutableListOf<Item>()
        // a screen recording or live subtitles first: they're private, so you should always see them
        if (runCatching { com.nizam.app.feature.nx.ScreenRecordService.running }.getOrDefault(false))
            out += Item("rec", "⏺", "Recording screen", "Tap to stop it", "nx/recorder", busy = true)
        if (runCatching { com.nizam.app.feature.nx.LiveSubsService.running }.getOrDefault(false))
            out += Item("subs", "💬", "Live subtitles", "On", "nx/livesubs", busy = true)
        val tasks = DuetStore.tasks.value
        val working = tasks.filter { it.state == "working" }
        if (working.isNotEmpty()) {
            val first = working.first()
            val step = first.steps.firstOrNull { it.status == "doing" }?.text ?: "Working on it"
            out += Item("tasks", "✦", if (working.size == 1) first.title.take(34) else "${working.size} tasks running", step.take(80), "duet/tasks", busy = true)
        }
        runCatching {
            com.nizam.app.feature.living.Gecko.live.value?.let { l ->
                out += Item("browser", "◎", "Atlas is browsing", l.step.ifBlank { l.url.substringAfter("://").substringBefore('/') }.take(80), "living/browser?tab=${l.tab}", busy = true)
            }
            val dl = com.nizam.app.feature.living.Downloads.jobs.value.filter { it.state == "running" }
            if (dl.isNotEmpty()) {
                val f = dl.first()
                out += Item("downloads", "↓", if (dl.size == 1) f.name.take(34) else "${dl.size} downloads", if (f.pct >= 0) "${f.pct}%" else "Downloading", "living/downloads", busy = true)
            }
        }
        val ready = tasks.filter { it.readyForYou }
        if (ready.isNotEmpty()) out += Item("ready", "✋", "${ready.size} ready for you", ready.take(3).joinToString(" · ") { it.title.take(30) }, "duet/tasks")
        runCatching { com.nizam.app.ui.design.Island.agentBusy }.getOrNull()?.let { out += Item("agent", "✦", it.take(34), "Atlas is working", Routes.DUET, busy = true) }
        val timerEnds = runCatching { com.nizam.app.ui.design.FocusTimer.endsAt }.getOrDefault(0L)
        if (timerEnds > now) {
            val left = timerEnds - now
            out += Item("timer", "⏱", "${left / 60000}:${"%02d".format(left / 1000 % 60)}", "Timer ends at ${timeOf(timerEnds)}", Routes.TIMER, at = timerEnds)
        }
        prayer?.let { (name, at) ->
            val mins = ((at - now) / 60000).toInt()
            if (at > now) out += Item("prayer", "🕌", if (mins < 60) name else "$name at ${timeOf(at)}",
                "$name at ${timeOf(at)}", Routes.PRAYER, at = at, loud = mins <= 30)
        }
        runCatching {
            val track = com.nizam.app.feature.music.MusicPlayback.current
            if (track != null && com.nizam.app.feature.music.MusicPlayback.isPlaying) out += Item("music", "♪", track.title.take(30), "Playing", Routes.MUSIC)
        }
        return out
    }

    // ── the status bar ──

    private const val CHANNEL = "live_bar"
    private const val ID = 4711

    /** A live notification while Atlas is in the background, so what's running shows next to the clock. */
    fun mirror(c: Context, list: List<Item>) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val shown = list.filter { it.loud && it.key != "tasks" }   // running tasks already have their own live notification
        if (foreground || shown.isEmpty() || !DuetPrefs.liveBar(c)) { nm.cancel(ID); return }
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Live bar", NotificationManager.IMPORTANCE_LOW).apply {
            description = "What's live right now: the next prayer, a timer, tasks waiting on you"; setShowBadge(false)
        })
        val top = shown.first()
        val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle("${top.icon} ${top.label}")
            .setContentText(if (shown.size > 1) shown.drop(1).joinToString(" · ") { "${it.icon} ${it.label}" } else top.detail)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
        if (top.at > System.currentTimeMillis()) {
            // the countdown runs on its own, even if Atlas is closed
            b.setWhen(top.at).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            b.setTimeoutAfter(top.at - System.currentTimeMillis() + 60_000L)
        }
        // Android 16's live updates: the chip next to the clock. Set by name, so older phones skip it.
        if (Build.VERSION.SDK_INT >= 36) runCatching {
            b.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true)
            b.javaClass.getMethod("setShortCriticalText", String::class.java).invoke(b, top.label.take(12))
        }
        runCatching { nm.notify(ID, b.build()) }
    }
}
