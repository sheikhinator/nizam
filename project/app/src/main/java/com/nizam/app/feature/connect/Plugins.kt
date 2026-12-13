package com.nizam.app.feature.connect

import android.content.Context
import com.nizam.app.feature.mcp.Mcp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * One list of everything Atlas can plug into, the way Duet's Plugins page shows it:
 *  - google: Gmail, Calendar and Drive through Google's own sign-in
 *  - remote: remote MCP servers that sign in with one tap (curated "Start here", plus the public MCP registry)
 *  - service: Atlas's own catalogue of 290+ services (keys and MCP URLs pasted once)
 */
data class Plugin(
    val id: String,
    val name: String,
    val line: String,
    /** the filter it sits under: Files, Email, Calendar, Work, Code, Design, Messaging, Money, More */
    val group: String,
    /** google | remote | service */
    val kind: String,
    val url: String = "",
    val service: Service? = null,
    val start: Boolean = false,
    val emoji: String = ""
)

enum class PlugState { OFF, ON, LAPSED }

object Plugins {
    val GROUPS = listOf("All", "Connected", "Files", "Email", "Calendar", "Work", "Code", "Design", "Messaging", "Money", "More")

    /** Picked by hand: services whose remote MCP servers sign in by themselves, plus three that need no sign-in. None of them pay. */
    val START: List<Plugin> = listOf(
        Plugin("gmail", "Gmail", "Find, read and send your email", "Email", "google", start = true),
        Plugin("gcal", "Google Calendar", "See your days and add events", "Calendar", "google", start = true),
        Plugin("gdrive", "Google Drive", "Find your files and docs", "Files", "google", start = true),
        Plugin("notion", "Notion", "Search and update your pages", "Work", "remote", "https://mcp.notion.com/mcp", start = true),
        Plugin("linear", "Linear", "Read and update your issues", "Work", "remote", "https://mcp.linear.app/mcp", start = true),
        Plugin("atlassian", "Jira and Confluence", "Tickets and team pages", "Work", "remote", "https://mcp.atlassian.com/v1/sse", start = true),
        Plugin("asana", "Asana", "Your projects and tasks", "Work", "remote", "https://mcp.asana.com/sse", start = true),
        Plugin("monday", "monday.com", "Boards and items", "Work", "remote", "https://mcp.monday.com/mcp", start = true),
        Plugin("intercom", "Intercom", "Customer chats and tickets", "Work", "remote", "https://mcp.intercom.com/mcp", start = true),
        Plugin("canva", "Canva", "Find and make designs", "Design", "remote", "https://mcp.canva.com/mcp", start = true),
        Plugin("webflow", "Webflow", "Your sites and their pages", "Design", "remote", "https://mcp.webflow.com/sse", start = true),
        Plugin("sentry", "Sentry", "App errors and what caused them", "Code", "remote", "https://mcp.sentry.dev/mcp", start = true),
        Plugin("vercel", "Vercel", "Your deployments and projects", "Code", "remote", "https://mcp.vercel.com", start = true),
        Plugin("huggingface", "Hugging Face", "Models, datasets and spaces", "Code", "remote", "https://huggingface.co/mcp", start = true),
        Plugin("context7", "Context7", "Up-to-date docs for code libraries", "Code", "remote", "https://mcp.context7.com/mcp", start = true),
        Plugin("deepwiki", "DeepWiki", "Ask about any public code project", "Code", "remote", "https://mcp.deepwiki.com/mcp", start = true)
    )

    private fun groupOf(cat: String) = when (cat) {
        "Productivity", "CRM", "Support", "Marketing", "Knowledge", "Automation" -> "Work"
        "Developer", "AI", "Websites", "Web" -> "Code"
        "Files" -> "Files"; "Email" -> "Email"; "Messaging", "Social" -> "Messaging"; "Money", "Commerce", "Shopping" -> "Money"
        else -> "More"
    }

    /** The catalogue's services that can be connected (keys, MCP URLs, hubs), as plugins. */
    fun services(c: Context): List<Plugin> = Connectors.services(c).filter { it.kind in setOf("api", "mcp", "hub") }.map { s ->
        Plugin("svc:${s.id}", s.name, plainBlurb(s), groupOf(s.cat), "service", service = s, emoji = s.emoji)
    }

    fun state(c: Context, p: Plugin): PlugState = when (p.kind) {
        "google" -> when { !GoogleTools.connected(c) -> PlugState.OFF; GoogleTools.lapsed(c) -> PlugState.LAPSED; else -> PlugState.ON }
        "remote" -> when {
            McpAuth.lapsed(p.url) -> PlugState.LAPSED
            Mcp.servers(c).any { it.url == p.url } -> PlugState.ON
            else -> PlugState.OFF
        }
        else -> if (p.service != null && Connectors.isConnected(c, p.service)) PlugState.ON else PlugState.OFF
    }

    fun disconnect(c: Context, p: Plugin) {
        when (p.kind) {
            "google" -> GoogleTools.disconnect(c)
            "remote" -> { McpAuth.forget(p.url); Mcp.save(c, Mcp.servers(c).filter { it.url != p.url }); Connectors.version++ }
            else -> p.service?.let { Connectors.disconnect(c, it) }
        }
    }

    // ───────────── the public MCP registry ─────────────

    private val http by lazy { OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build() }
    private const val REGISTRY = "https://registry.modelcontextprotocol.io/v0/servers"

    /** Remote servers from the public MCP registry, kept for a day. Servers that only run on a computer are left out. */
    suspend fun registry(c: Context, force: Boolean = false): List<Plugin> = withContext(Dispatchers.IO) {
        val f = File(c.filesDir, "mcp_registry.json")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600_000L
        val raw = if (fresh && !force) runCatching { JSONArray(f.readText()) }.getOrNull() else null
        val list = raw ?: fetchRegistry()?.also { runCatching { f.writeText(it.toString()) } } ?: runCatching { JSONArray(f.readText()) }.getOrNull() ?: JSONArray()
        val known = START.map { it.url }.toSet()
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { o ->
            val url = o.optString("url")
            if (url in known) null else Plugin("reg:" + o.optString("id"), o.optString("name"), o.optString("line"), guessGroup(o.optString("name") + " " + o.optString("line")), "remote", url)
        }.distinctBy { it.url }.distinctBy { it.id }
    }

    private fun guessGroup(t: String): String {
        val s = t.lowercase()
        return when {
            Regex("\\b(mail|inbox|email)\\b").containsMatchIn(s) -> "Email"
            Regex("\\b(calendar|schedule|meeting)").containsMatchIn(s) -> "Calendar"
            Regex("\\b(file|drive|storage|document|docs|pdf)").containsMatchIn(s) -> "Files"
            Regex("\\b(design|figma|image|video|canva)").containsMatchIn(s) -> "Design"
            Regex("\\b(code|github|git|deploy|api|database|sql|dev|cloud|log)").containsMatchIn(s) -> "Code"
            Regex("\\b(slack|chat|message|discord|telegram|whatsapp)").containsMatchIn(s) -> "Messaging"
            Regex("\\b(pay|payment|invoice|bank|crypto|wallet|finance|stock)").containsMatchIn(s) -> "Money"
            Regex("\\b(task|project|ticket|crm|team|notes|wiki|issue)").containsMatchIn(s) -> "Work"
            else -> "More"
        }
    }

    /** Reads up to three pages. Handles both shapes the registry has used ({servers:[{server:{…}}]} and {servers:[{…}]}). */
    private fun fetchRegistry(): JSONArray? = runCatching<JSONArray?> {
        val out = JSONArray()
        var cursor = ""
        repeat(3) {
            val url = "$REGISTRY?limit=100" + if (cursor.isNotBlank()) "&cursor=" + java.net.URLEncoder.encode(cursor, "UTF-8") else ""
            val body = http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching if (out.length() > 0) out else null
                JSONObject(r.body?.string().orEmpty())
            }
            val arr = body.optJSONArray("servers") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val s = e.optJSONObject("server") ?: e
                val remotes = s.optJSONArray("remotes") ?: continue
                val remote = (0 until remotes.length()).mapNotNull { remotes.optJSONObject(it) }
                    .firstOrNull { r -> r.optString("url").startsWith("https://") && !r.optString("url").contains('{') && r.optString("type") in setOf("streamable-http", "sse", "http") }
                    ?: continue
                // servers that need a pasted header are left out; one-tap sign-in or no sign-in only
                if ((remote.optJSONArray("headers")?.length() ?: 0) > 0) continue
                val id = s.optString("name")
                val title = s.optString("title").ifBlank { id.substringAfterLast('/').replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() } }
                out.put(JSONObject().put("id", id).put("name", title).put("line", s.optString("description").take(100)).put("url", remote.optString("url")))
            }
            cursor = body.optJSONObject("metadata")?.let { m -> m.optString("nextCursor").ifBlank { m.optString("next_cursor") } }.orEmpty()
            if (cursor.isBlank()) return@runCatching out
        }
        out
    }.getOrNull()
}

/** A plain line for a service: never the raw web calls kept in its notes for the model. */
internal fun plainBlurb(s: Service): String {
    val first = s.notes.lineSequence().firstOrNull().orEmpty().trim()
    val raw = Regex("^(GET|POST|PUT|PATCH|DELETE)\\s|/[a-z0-9_]+[/?]", RegexOption.IGNORE_CASE).containsMatchIn(first)
    if (first.isNotBlank() && !raw) return first.take(90)
    return when (s.cat) {
        "Money" -> if (s.fields.isEmpty()) "Live prices and rates, free and read-only" else "Your money in ${s.name}"
        "Commerce" -> "Your orders and products"
        "CRM" -> "Your contacts and deals"
        "Files" -> "Find and read your files"
        else -> "Use ${s.name} from chat"
    }
}

