package com.nizam.app.feature.reach

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.SkillsPro
import com.nizam.app.feature.future.AppAgent
import com.nizam.app.feature.next.JsonStore
import org.json.JSONObject

/**
 * The skill curator: once a week, while you're not using it, Atlas reviews the skills it has written and the
 * app-agent recipes it has saved. Failing skills get rewritten from their last run log, duplicates are merged
 * into the most-used one, and skills nobody has used in two months are archived. It never deletes anything:
 * archived skills sit in the archive and come back with one tap. Skills you pin are yours and never touched.
 */
object SkillCurator {
    private fun p(c: Context) = Reach.p(c)
    fun archive(c: Context) = JsonStore(c, "skills_archive")
    fun reports(c: Context) = JsonStore(c, "skills_curator_log")
    fun lastRun(c: Context) = p(c).getLong("cur_last", 0L)
    fun on(c: Context) = p(c).getBoolean("cur_on", true)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean("cur_on", v).apply()
    fun pinned(o: JSONObject) = o.optBoolean("pinned")
    fun setPinned(c: Context, id: String, v: Boolean) { SkillsPro.store(c).update(id) { it.put("pinned", v) }; SkillsPro.version++ }

    private const val DAY = 86_400_000L

    /** From the 15-minute worker; does real work at most once a week. */
    suspend fun tick(c: Context, container: AppContainer) {
        if (!on(c) || System.currentTimeMillis() - lastRun(c) < 7 * DAY) return
        if (SkillsPro.all(c).isEmpty() && AppAgent.recipes(c).isEmpty()) return
        run(c, container)
    }

    suspend fun run(c: Context, container: AppContainer): String {
        p(c).edit().putLong("cur_last", System.currentTimeMillis()).apply()
        val now = System.currentTimeMillis()
        val lines = mutableListOf<String>()
        val skills = SkillsPro.all(c).filterNot { pinned(it) }

        // 1. duplicates: same name → keep the most-used, archive the rest
        skills.groupBy { it.optString("name").lowercase().replace(Regex("[^a-z0-9]"), "") }.values.filter { it.size > 1 }.forEach { same ->
            val keep = same.maxByOrNull { it.optInt("okRuns") * 2 + it.optInt("runs") }!!
            same.filter { it !== keep }.forEach { d -> stash(c, d, "duplicate of “${keep.optString("name")}”"); lines += "Merged a duplicate of “${keep.optString("name")}”" }
        }
        // 2. failing skills: rewrite from the last run log
        SkillsPro.all(c).filterNot { pinned(it) }.filter { it.optInt("failRuns") >= 2 && it.optInt("failRuns") > it.optInt("okRuns") && it.optString("curatedFail") != it.optInt("failRuns").toString() }.take(4).forEach { s ->
            val fixed = runCatching { SkillsPro.repair(container, s) }.getOrNull()
            if (fixed != null && SkillsPro.steps(fixed).isNotEmpty()) {
                fixed.put("runs", s.optInt("runs")).put("okRuns", s.optInt("okRuns")).put("failRuns", 0).put("lastAt", s.optLong("lastAt"))
                    .put("curated", "Rewritten by the curator after ${s.optInt("failRuns")} failed runs")
                SkillsPro.save(c, fixed)
                lines += "Rewrote “${s.optString("name")}” (it kept failing)"
            } else {
                SkillsPro.store(c).update(s.optString("id")) { it.put("curatedFail", s.optInt("failRuns").toString()) }
                lines += "Couldn't fix “${s.optString("name")}” yet — it will try again next week"
            }
        }
        // 3. stale: not used in 60 days (and never really used) → archive
        SkillsPro.all(c).filterNot { pinned(it) }.filter { s ->
            val last = s.optLong("lastAt").takeIf { it > 0 } ?: s.optLong("created")
            last > 0 && now - last > 60 * DAY && s.optInt("okRuns") < 5
        }.forEach { s -> stash(c, s, "unused for two months"); lines += "Archived “${s.optString("name")}” (unused for two months)" }
        // 4. app-agent recipes: keep the 40 most-used
        val recipes = AppAgent.recipes(c)
        if (recipes.size > 40) {
            val keep = recipes.sortedByDescending { it.uses }.take(40)
            val drop = recipes - keep.toSet()
            drop.forEach { r -> archive(c).add(JSONObject().put("kind", "recipe").put("name", r.name).put("uses", r.uses).put("why", "rarely used")
                .put("data", JSONObject().put("name", r.name).put("uses", r.uses)).put("t", now)) }
            AppAgent.saveRecipes(c, keep)
            lines += "Archived ${drop.size} rarely used app recipes"
        }
        SkillsPro.version++
        val summary = if (lines.isEmpty()) "All skills are healthy — nothing to change." else lines.joinToString("\n")
        reports(c).add(JSONObject().put("t", now).put("text", summary))
        if (lines.isNotEmpty()) Reach.tell(c, 5600, "Atlas tidied its skills", summary, "nx/reachcurator")
        return summary
    }

    private fun stash(c: Context, s: JSONObject, why: String) {
        archive(c).add(JSONObject().put("kind", "skill").put("name", s.optString("name")).put("why", why).put("data", s).put("t", System.currentTimeMillis()))
        SkillsPro.delete(c, s.optString("id"))
    }

    fun restore(c: Context, id: String): String {
        val a = archive(c).all().firstOrNull { it.optString("id") == id } ?: return "Not found"
        if (a.optString("kind") == "skill") a.optJSONObject("data")?.let { d -> SkillsPro.save(c, d.put("lastAt", System.currentTimeMillis())) }
        archive(c).remove(id)
        SkillsPro.version++
        return "Restored “${a.optString("name")}”"
    }
}
