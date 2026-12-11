package com.nizam.app.feature.duet

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONObject

/**
 * What Atlas can see of the user's day from the phone itself, beyond what's typed into its modules:
 * screen time (only when they've already allowed usage access), battery, and the things they keep
 * asking Atlas to do. Nothing here asks for a permission or opens a settings screen.
 */
object DuetSignals {

    /** A few plain lines for the brief and check-ins. Empty when there's nothing to say. */
    fun today(ctx: Context): String = buildString {
        runCatching {
            if (com.nizam.app.feature.phone.PhoneActions2.hasUsageAccess(ctx)) {
                val o = com.nizam.app.feature.phone.PhoneActions2.screenTime(ctx, 1)
                if (o.ok) appendLine("Screen time today: " + o.message.take(400))
            }
        }
        runCatching {
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                if (level >= 0) appendLine("Battery: ${level * 100 / scale}%" + if (plugged) ", charging" else "")
            }
        }
        repeats(ctx).takeIf { it.isNotEmpty() }?.let { r ->
            appendLine("Things they had Atlas do again and again this week: " + r.joinToString("; ") { "${it.first} (${it.second} times)" })
        }
    }.trim()

    private val READS = Regex("^(read_|list_|search_web|read_link|find_tool|use_tool|calculate|where_is|fact_check|screen_time|mcp_tools|mcp_schema|dry_run)")

    /** Actions they've had Atlas run 3 or more times in the last week, most first. */
    fun repeats(ctx: Context): List<Pair<String, Int>> = runCatching {
        val week = System.currentTimeMillis() - 7 * 86_400_000L
        com.nizam.app.feature.brain2.Skills.recent(ctx)
            .filter { it.optLong("t") >= week }
            .map { it.optString("a") }
            .filter { it.isNotBlank() && !READS.containsMatchIn(it) }
            .groupingBy { it }.eachCount()
            .filter { it.value >= 3 }
            .entries.sortedByDescending { it.value }
            .map { it.key to it.value }
    }.getOrDefault(emptyList())

    /**
     * When they keep asking for the same thing, Atlas offers to make it automatic: a suggested task on
     * the Tasks page that sets it up once they start it. Each action is offered once.
     */
    fun offerAutomations(ctx: Context) {
        val prefs = ctx.getSharedPreferences("duet", 0)
        val offered = prefs.getStringSet("auto_offered", emptySet()).orEmpty()
        val r = repeats(ctx).firstOrNull { it.first !in offered } ?: return
        val examples = runCatching {
            com.nizam.app.feature.brain2.Skills.recent(ctx).filter { it.optString("a") == r.first }.take(3)
                .joinToString("; ") { (it.optJSONObject("args") ?: JSONObject()).toString().take(120) }
        }.getOrDefault("")
        val words = r.first.replace('_', ' ')
        DuetBrain.addTask(ctx, "Make \"$words\" automatic",
            "I've asked you to $words ${r.second} times this week (for example: $examples). Set this up so it happens by itself, " +
                "as a saved skill, a schedule or an automatic rule, whichever fits best. Show me exactly what it will do and ask me before turning it on.",
            "suggested")
        prefs.edit().putStringSet("auto_offered", offered + r.first).apply()
    }
}
