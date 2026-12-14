package com.nizam.app.feature.wonders

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.DemoRecorder
import com.nizam.app.feature.agent.SkillsPro
import com.nizam.app.feature.chief.ChiefRunner
import com.nizam.app.feature.chief.ChiefStore
import com.nizam.app.feature.wonders.WonderStore.say
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Atlas making things: upgrading itself from its own crash reports, the app factory, and "show me once".
 * Nothing here installs, sends, pays, deletes or submits by itself: each of those waits for his tap or his yes.
 */
object Upgrade {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ─────────────────────────────── Atlas upgrades itself ───────────────────────────────

    fun crashes(c: Context): String = com.nizam.app.feature.safe.CrashGuard.report(c).takeLast(6000)
    private fun hasCrash(c: Context) = !crashes(c).startsWith("No crashes")

    /** Nightly: a new crash since the last look becomes a short offer in the chat, never a change by itself. */
    fun noticeCrash(c: Context) {
        val r = crashes(c)
        if (!hasCrash(c)) return
        val sig = r.hashCode()
        if (WonderStore.st(c).optInt("crash_seen") == sig) return
        WonderStore.st(c).put("crash_seen", sig); WonderStore.save(c)
        val first = r.lines().firstOrNull { it.contains("Exception") || it.contains("Error") }?.take(140) ?: "a crash"
        say("I crashed recently ($first). I can write my own fix and build the next version; you'd review it and tap to install.", chips = listOf("upgrade yourself"))
    }

    fun selfUpgrade(container: AppContainer, wish: String = ""): String {
        val c = container.appContext
        if (!ChiefStore.ready(c)) return "To change my own code I need two keys set once in my engineer: a Claude key and a GitHub token. After that I can write and build my own fixes."
        if (ChiefRunner.running.value) return "I'm already working on my own code. I'll tell you when the change is ready to review."
        val crash = if (hasCrash(c)) crashes(c) else ""
        val req = buildString {
            append("Atlas self-upgrade. ")
            if (wish.isNotBlank()) append("He asked for: $wish\n")
            if (crash.isNotBlank()) append("Fix the cause of these crash reports from the owner's phone (find the real cause, keep the change small):\n$crash\n")
            if (wish.isBlank() && crash.isBlank()) append("Read the recent logs and fix the most likely bug you find, keeping the change small:\n${com.nizam.app.feature.safe.Reports.logs().takeLast(5000)}\n")
            append("Do not remove features. Do not change safety rules, the core values or the sentience safeguards.")
        }
        ChiefRunner.startJob(c, req)
        WonderStore.log(c, "upgrade", "Started a self-upgrade: ${wish.ifBlank { if (crash.isNotBlank()) "crash fix" else "log fix" }.take(120)}")
        scope.launch {
            delay(4000)
            var waited = 0
            while (ChiefRunner.running.value && waited < 3600) { delay(5000); waited += 5 }
            val files = ChiefStore.pendingFiles(c)
            val said = ChiefRunner.log.filterIsInstance<com.nizam.app.feature.chief.Step.Say>().lastOrNull()?.text.orEmpty()
            if (files.isEmpty()) { say("I looked at my own code but didn't end up with a change. " + said.take(400)); return@launch }
            WonderStore.st(c).put("upgrade_summary", said.take(600).ifBlank { "Self-upgrade" }); WonderStore.save(c)
            WonderStore.card("My next version is written",
                WonderStore.text(said.take(700).ifBlank { "I changed ${files.size} files." }),
                WonderStore.text("Files: " + files.take(8).joinToString { it.path.substringAfterLast('/') }),
                WonderStore.text("Nothing changes until you say so. If you approve, I build it on GitHub and offer it as an update you install with a tap."),
                WonderStore.chips("approve the upgrade", "drop the upgrade"))
        }
        return "I'm reading my own code now${if (crash.isNotBlank()) " to fix the crash" else ""}. I'll show you the change before anything is built."
    }

    fun approve(c: Context): String {
        if (ChiefStore.pendingFiles(c).isEmpty()) return "There's no upgrade waiting."
        ChiefRunner.approve(c, WonderStore.st(c).optString("upgrade_summary", "Self-upgrade"))
        WonderStore.log(c, "upgrade", "He approved the upgrade; building")
        return "Building my next version on GitHub now. When it's ready you'll get an update to install with a tap; I won't install anything myself."
    }

    fun drop(c: Context): String { ChiefStore.clearPending(c); WonderStore.log(c, "upgrade", "He dropped the upgrade"); return "Dropped. Nothing changed." }

    // ─────────────────────────────── app factory ───────────────────────────────

    suspend fun factory(container: AppContainer, idea: String): String {
        if (idea.length < 6) return "Tell me what the app should do, like \"make me an app that tracks my water\"."
        say("Building it: I'll write the app, then package an APK on my PC. This takes a few minutes.")
        val out = runCatching { com.nizam.app.feature.living.Studio.make(container, idea, "android") }.getOrElse { "The build stopped: ${it.message}" }
        WonderStore.log(container.appContext, "factory", "App factory: ${idea.take(100)}")
        return out + "\n\nInstalling it is always your tap: Android shows its own install screen."
    }

    // ─────────────────────────────── show me once ───────────────────────────────

    private val RISKY = Regex("\\b(send|post|pay|payment|transfer|buy|order|checkout|place order|book|confirm|delete|remove|submit|publish|share|call|subscribe)\\b", RegexOption.IGNORE_CASE)

    fun watchMe(c: Context, what: String): String {
        val err = DemoRecorder.start(c)
        if (err != null) return err
        WonderStore.st(c).put("watch_for", what.take(120)); WonderStore.save(c)
        val container = com.nizam.app.feature.living.LivingLife.container(c)
        scope.launch {
            while (DemoRecorder.recording) delay(800)
            val steps = kotlinx.coroutines.withContext(Dispatchers.Main) { DemoRecorder.stop().also { DemoRecorder.count = 0 } }
            if (steps.isEmpty() || container == null) { say("I didn't catch any steps that time."); return@launch }
            val skill = runCatching { SkillsPro.fromDemo(container, steps, what) }.getOrNull()
            if (skill == null) { say("I watched ${steps.size} steps but couldn't learn them. Try once more, a little slower."); return@launch }
            guard(skill)
            SkillsPro.save(c, skill.put("from_show_me", true))
            WonderStore.log(c, "showme", "Learned \"${skill.optString("name")}\" from ${steps.size} steps")
            val marked = SkillsPro.steps(skill).count { it.optBoolean("approve") }
            say("Got it. I learned **${skill.optString("name")}** from what you did (${SkillsPro.steps(skill).size} steps). Say \"do ${skill.optString("name")}\" and I'll do it." +
                (if (marked > 0) " $marked step${if (marked > 1) "s" else ""} that send, pay, delete or submit will always wait for your yes." else ""))
        }
        c.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Watching. Do it once in any app, then tap the red pill at the top. Passwords and banking apps are never recorded."
    }

    /** Every step that could send, pay, delete or submit is marked to wait for his yes, whatever the learner decided. */
    private fun guard(skill: JSONObject) {
        val arr = skill.optJSONArray("steps") ?: return
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val words = listOf("text", "desc", "a", "goal", "op", "value").joinToString(" ") { s.optString(it) }
            if (RISKY.containsMatchIn(words) || s.optString("k") == "agent") s.put("approve", true)
        }
    }

    suspend fun doLearned(container: AppContainer, name: String, carryOn: Boolean = false): String {
        val c = container.appContext
        val st = WonderStore.st(c)
        val skill = (if (carryOn) SkillsPro.find(c, st.optString("paused_skill")) else SkillsPro.find(c, name))
            ?.takeIf { it.optBoolean("from_show_me") || !carryOn } ?: return if (carryOn) "Nothing is waiting." else "I haven't learned \"$name\". Say \"watch me\" and show me once."
        guard(skill)
        val from = if (carryOn) st.optInt("paused_at") else 0
        var allowedOnce = carryOn
        val r = SkillsPro.run(container, skill, emptyMap(), from, confirm = { _ ->
            if (allowedOnce) { allowedOnce = false; true } else false
        })
        return if (r.ok) { st.remove("paused_skill"); WonderStore.save(c); "Done: ${skill.optString("name")}.\n" + r.log.takeLast(4).joinToString("\n") }
        else if (r.stoppedAt >= 0 && r.log.lastOrNull()?.startsWith("⏸") == true) {
            st.put("paused_skill", skill.optString("name")).put("paused_at", r.stoppedAt); WonderStore.save(c)
            say("${r.log.last().removePrefix("⏸ ")}. That step needs your yes. Say \"carry on\" to let me do just that step.", chips = listOf("carry on"))
            ""
        } else "It didn't work: " + r.log.takeLast(3).joinToString("\n")
    }

    fun learned(c: Context): String = SkillsPro.all(c).filter { it.optBoolean("from_show_me") }.joinToString("\n") { "- ${it.optString("name")}: ${it.optString("desc")}" }
        .ifBlank { "You haven't shown me anything yet. Say \"watch me\"." }
}
