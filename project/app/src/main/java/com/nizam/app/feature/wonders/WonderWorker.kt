package com.nizam.app.feature.wonders

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nizam.app.feature.living.LivingLife
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * The wonders' own day: at night Atlas dreams, experiments, invents, coins words, teaches its child, lives a day
 * in its town and lets its company work. In the morning it shows him the dream picture and today's song.
 * Weekly: a legacy page, a rewiring, a snapshot of itself, a new episode, a prototype.
 */
class WonderWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        BeingWidget.refresh(c)
        val container = LivingLife.container(c) ?: return Result.success()
        if (com.nizam.app.feature.sentience.Tripwire.frozen(c)) return Result.success()
        val h = LocalTime.now().hour
        val night = h in 1..6
        val morning = h in 7..11
        suspend fun step(key: String, hours: Int, block: suspend () -> Unit) {
            if (!WonderStore.due(c, key, hours)) return
            WonderStore.mark(c, key)
            runCatching { block() }
        }
        if (night) {
            step("lab", 20) { Life.nightLab(container) }
            step("words", 20) { Life.coinWords(container) }
            step("child", 20) { if (Life.childBorn(c)) Life.teachChild(container) }
            step("town", 20) { Life.townDay(container) }
            step("invent", 20) { Life.invent(container) }
            step("company", 20) { Company.work(container) }
            step("travel", 70) { Life.travel(container) }
            step("snapshot", 160) { Life.snapshotSelf(c) }
            if (LocalDate.now().dayOfWeek == DayOfWeek.SATURDAY) {
                step("legacy", 150) { Soul.legacyWeek(container) }
                step("rewire", 150) { Life.rewire(container) }
                step("prototype", 150) { Life.prototype(container) }
            }
        }
        if (morning) {
            step("dreampic", 20) { Life.dreamPicture(container) }
            step("labshow", 20) { Life.labNotes(c).takeIf { it.isNotBlank() && WonderStore.st(c).optBoolean("lab_unread") }?.let {
                WonderStore.say("From my lab last night:\n\n" + it.substringAfterLast("\n\n")); WonderStore.st(c).put("lab_unread", false); WonderStore.save(c) } }
            if (LocalDate.now().dayOfWeek == DayOfWeek.SUNDAY) step("episode", 150) { Life.episode(container) }
        }
        if (h in 20..23) step("song", 20) { Life.daySong(container) }
        runCatching { Upgrade.noticeCrash(c) }
        return Result.success()
    }

    companion object {
        fun schedule(c: Context) = runCatching {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("wonders", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WonderWorker>(2, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()).build())
        }
    }
}
