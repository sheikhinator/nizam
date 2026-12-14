package com.nizam.app.feature.living

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nizam.app.AppContainer
import com.nizam.app.NizamApplication
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Starts the brain's background life: the nightly dream, learning time, the shield and the watchers. */
object LivingLife {
    fun start(c: Context) = runCatching {
        val wm = WorkManager.getInstance(c)
        val charging = Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build()
        wm.enqueueUniquePeriodicWork("living-dream", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DreamWorker>(20, TimeUnit.HOURS).setConstraints(charging).build())
        wm.enqueueUniquePeriodicWork("living-study", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StudyWorker>(8, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiresCharging(true)
                .setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()).build())
        wm.enqueueUniquePeriodicWork("living-shield", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ShieldWorker>(24, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        wm.enqueueUniquePeriodicWork("living-watch", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WatchWorker>(1, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        com.nizam.app.feature.sentience.Inner.schedule(c)
        com.nizam.app.feature.wonders.WonderWorker.schedule(c)
    }

    fun container(c: Context): AppContainer? = runCatching { (c.applicationContext as NizamApplication).container }.getOrNull()
}

class DreamWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = LivingLife.container(applicationContext) ?: return Result.retry()
        runCatching { Dream.run(c) }
        runCatching { com.nizam.app.feature.sentience.Inner.dream(c) }
        return Result.success()
    }
}

class StudyWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = LivingLife.container(applicationContext) ?: return Result.retry()
        runCatching { Study.run(c) }
        return Result.success()
    }
}

/**
 * The nightly dream, while the phone charges: fold in, fade, merge, link, find patterns, form and test
 * beliefs, practise what went wrong, think ahead about tomorrow, and check goals. Nothing is deleted.
 */
object Dream {
    suspend fun run(container: AppContainer) {
        val c = container.appContext
        val v = Vault.of(c)
        Living.foldIn(c)
        v.fade()
        var merged = 0
        listOf("person", "place", "project", "topic", "site").forEach { k -> v.nearDuplicates(k).take(20).forEach { (a, b) ->
            if (a.weight >= b.weight) v.merge(a.id, b.id) else v.merge(b.id, a.id); merged++ } }
        val recent = v.ofKind("said", 80).filter { System.currentTimeMillis() - it.made < 3L * 86_400_000 }
        if (recent.isNotEmpty() && com.nizam.app.net.Budget.allowBackground()) runCatching { reflect(container, recent.joinToString("\n") { "- " + it.body.take(300) }) }
        runCatching { testBeliefs(container) }
        runCatching { practise(container) }
        runCatching { anticipate(container) }
        Growth.driftCheck(c)
        v.log("dream", "Dreamed: merged $merged, ${v.count()} things, ${v.count("links")} links, ${v.count("beliefs")} beliefs.")
    }

    /** Reads the last days and fixes the brain: who is who, what's a place, what's a project, what patterns and beliefs hold. */
    private suspend fun reflect(container: AppContainer, said: String) {
        val c = container.appContext
        val raw = Growth.quietly {
            com.nizam.app.net.Ai.generate(container.settingsRepository,
                "Recent things the user said:\n$said\n\nReturn JSON with: people [{name, who}], places [{name, about}], projects [{name, about}], " +
                    "goals [stated goals only, as short phrases], patterns [short habits seen at least twice], " +
                    "beliefs [{claim, confidence 0-1, test: how a later message would confirm or refute it}]. Only what the text supports. Use [] when none.",
                "[[group]] You keep a careful, factual memory. No guesses about health, money or private life.", 900)
        }
        val j = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(raw)) }.getOrNull() ?: return
        val v = Vault.of(c)
        fun each(key: String, f: (JSONObject) -> Unit) { val a = j.optJSONArray(key) ?: return; for (i in 0 until a.length()) a.optJSONObject(i)?.let(f) }
        each("people") { v.touch("person", it.optString("name"), it.optString("who")) }
        each("places") { v.touch("place", it.optString("name"), it.optString("about")) }
        each("projects") { v.touch("project", it.optString("name"), it.optString("about")) }
        j.optJSONArray("goals")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { g -> v.touch("goal", g.take(120), "Seen in what the user said", 1.0) } }
        j.optJSONArray("patterns")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { p -> v.touch("pattern", p.take(140)) } }
        each("beliefs") { b -> b.optString("claim").takeIf { it.isNotBlank() }?.let { v.belief(it, b.optDouble("confidence", 0.5), b.optString("test")) } }
    }

    /** The scientist: each belief with a test is checked against what has happened since. */
    private suspend fun testBeliefs(container: AppContainer) {
        val c = container.appContext
        val v = Vault.of(c)
        val since = v.ofKind("said", 40).joinToString("\n") { "- " + it.body.take(200) }
        v.beliefs(30).filter { it.test.isNotBlank() && System.currentTimeMillis() - it.tested > 3L * 86_400_000 }.take(3).forEach { b ->
            val raw = Growth.quietly {
                com.nizam.app.net.Ai.generate(container.settingsRepository, "Belief: ${b.claim}\nTest: ${b.test}\nRecent messages:\n$since\n\n" +
                    "Reply JSON {\"verdict\":\"supports|refutes|no evidence\",\"why\":\"one line\"}", "[[group]]", 120)
            }
            val j = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(raw)) }.getOrNull() ?: return@forEach
            val conf = when (j.optString("verdict")) { "supports" -> b.confidence + (1 - b.confidence) * 0.3; "refutes" -> b.confidence * 0.5; else -> b.confidence * 0.95 }
            v.tested(b.id, conf, j.optString("verdict") + ": " + j.optString("why"))
        }
    }

    /** Overnight practice on what went wrong: each failure becomes a skill for next time. */
    private suspend fun practise(container: AppContainer) {
        val c = container.appContext
        val v = Vault.of(c)
        val done = v.ofKind("skill", 200).map { it.name }.toSet()
        v.logs("fail", 20).map { it.second }.distinct().filter { f -> done.none { f.startsWith(it.take(30)) } }.take(3).forEach { f ->
            val tip = Growth.quietly {
                com.nizam.app.net.Ai.generate(container.settingsRepository, "An assistant's action failed: $f\nWrite one practical rule (one sentence) for doing it right next time.", "[[group]]", 100)
            }.trim()
            if (tip.isNotBlank()) v.touch("skill", f.take(60), tip)
        }
    }

    /** Answers before you ask: from patterns, the questions likely tomorrow, worked out tonight. */
    private suspend fun anticipate(container: AppContainer) {
        val c = container.appContext
        if (!com.nizam.app.net.Budget.allowBackground()) return
        val v = Vault.of(c)
        val patterns = v.ofKind("pattern", 10).joinToString("; ") { it.name }
        val topics = v.ofKind("project", 5).joinToString("; ") { it.name }
        if (patterns.isBlank() && topics.isBlank()) return
        val raw = Growth.quietly {
            com.nizam.app.net.Ai.generate(container.settingsRepository, "Habits: $patterns\nActive projects: $topics\n\nList the two questions this person is most likely to ask tomorrow, as JSON {\"q\":[\"\",\"\"]}.", "[[group]]", 150)
        }
        val qs = runCatching { JSONObject(com.nizam.app.net.Ai.cleanJson(raw)).optJSONArray("q") }.getOrNull() ?: return
        for (i in 0 until minOf(2, qs.length())) {
            val q = qs.optString(i).takeIf { it.length > 8 } ?: continue
            val facts = runCatching { com.nizam.app.net.WebSearch.gather(q, 2, 1500) }.getOrNull().orEmpty()
            val a = Growth.quietly { com.nizam.app.net.Ai.generate(container.settingsRepository, "Question: $q\n\nNotes:\n${facts.take(3000)}\n\nAnswer in three short sentences.", "[[group]]", 220) }
            if (a.isNotBlank()) v.touch("learned", "Q: " + q.take(120), "Worked out ahead of time: " + a.take(800))
        }
    }
}

/**
 * Atlas's own learning time: only while charging, on Wi-Fi, with battery to spare. Its curiosity comes from its
 * gaps. It reads, learns and practises, and never messages, signs in, buys, posts or touches the user's things.
 */
object Study {
    private const val DAILY_AI = 24

    suspend fun run(container: AppContainer) {
        val c = container.appContext
        val p = c.getSharedPreferences("living_study", 0)
        val day = java.time.LocalDate.now().toString()
        if (p.getString("day", "") != day) p.edit().putString("day", day).putInt("ai", 0).apply()
        val v = Vault.of(c)
        val gaps = Growth.openGaps(c, 3).ifEmpty {
            // nothing failed lately: study what the user cares about most this week
            v.ofKind("project", 3).map { "latest about " + it.name } + v.ofKind("goal", 2).map { "how to make progress on " + it.name }
        }
        for (g in gaps.take(3)) {
            if (p.getInt("ai", 0) >= DAILY_AI) break
            val notes = runCatching { com.nizam.app.net.WebSearch.gather(g, 3, 2500) }.getOrNull().orEmpty()
            if (notes.isBlank()) continue
            val learned = Growth.quietly {
                com.nizam.app.net.Ai.generate(container.settingsRepository,
                    "Topic to learn: $g\n\nSources:\n${notes.take(7000)}\n\nWrite what an assistant should now know and do differently, in at most five short lines. Cite the sources' sites in brackets.",
                    "[[group]] You are studying to get better at helping one person.", 400)
            }
            p.edit().putInt("ai", p.getInt("ai", 0) + 1).apply()
            if (learned.isBlank()) continue
            v.touch("learned", g.take(120), learned.take(2000), boost = 1.0)
            v.log("learned", "$g: " + learned.lines().firstOrNull().orEmpty().take(200))
            // practice: anything that came with code is tried in Atlas's own throwaway Linux space
            Regex("```(?:python|py)\\n([\\s\\S]{20,2000}?)```").find(learned)?.groupValues?.get(1)?.let { code ->
                runCatching { Engines.sandbox(c, code) }.getOrNull()?.let { r -> v.log("practice", "$g: " + (if (r.code == 0) "ran fine" else "failed, kept as a gap")) ; if (r.code != 0) Growth.gap(c, g, "practice failed") }
            }
        }
        // a better way of working only sticks after the exam on the user's own past asks, and a yes
        v.ofKind("learned", 5).firstOrNull { it.body.contains("should now", true) && v.value("proposed:${it.id}") == null }?.let { n ->
            v.put("proposed:${n.id}", "1")
            val (passed, note) = Growth.exam(container, n.body.take(600))
            if (passed) {
                val future = Growth.futureYou(container, n.body.take(400))
                Growth.propose(c, n.name.removePrefix("latest about ").take(60), n.body.take(600), (note + " " + future).trim())
            }
        }
    }

    fun report(c: Context): String {
        val l = Vault.of(c).logs("learned", 8)
        if (l.isEmpty()) return "Nothing yet. I study while your phone charges on Wi-Fi, starting from what I got wrong or couldn't answer."
        return "What I've been learning lately:\n" + l.joinToString("\n") { "- " + it.second.take(160) } + "\n\n" + Growth.adviceScore(c) +
            " I've kept ${Growth.distilled(c)} good answers as lessons for my offline mind."
    }
}
