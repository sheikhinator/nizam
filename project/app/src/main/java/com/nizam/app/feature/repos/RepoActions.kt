package com.nizam.app.feature.repos

import android.content.Context
import android.net.Uri
import com.nizam.app.AppContainer
import com.nizam.app.feature.lens.Hands
import org.json.JSONObject

/** What Atlas can do with repos when you ask in chat. Anything that brings code in, changes or deletes a repo opens the screen where you tap to do it. */
object RepoActions {
    private val NAMES = setOf("find_repos", "list_repos", "repo_show", "repo_open", "repo_change", "repo_switch", "repo_delete", "repo_update", "module_tool")
    fun handles(a: String) = a in NAMES

    /** The repos in Atlas and their tools, for the AI's instructions. */
    fun promptBlock(c: Context): String {
        RepoStore.load(c)
        val on = RepoStore.mods.value.filter { it.on }
        if (on.isEmpty()) return ""
        return "\n\nRepos in Atlas (use with module_tool {module, tool, args}):\n" + on.joinToString("\n") { m ->
            "  ${m.name}: ${m.about.take(80)}. Tools: " + (m.tools.joinToString("; ") { t -> "${t.name}{${t.args.joinToString(", ")}} ${t.about.take(60)}" } + "; read_screen{}; find_text{words}").trimStart(';', ' ')
        }
    }

    private fun mod(c: Context, args: JSONObject): RepoModule? = RepoStore.find(c, args.optString("module").ifBlank { args.optString("repo").ifBlank { args.optString("name") } })

    suspend fun run(container: AppContainer, action: String, args: JSONObject): Pair<Boolean, String> {
        val c = container.appContext
        RepoStore.load(c)
        return when (action) {
            "find_repos" -> {
                val q = args.optString("query").ifBlank { args.optString("words") }
                val found = runCatching { GitHub.search(q, limit = 6) }.getOrElse { return false to "GitHub didn't answer. The phone may be offline, or GitHub wants a minute." }
                if (found.isEmpty()) return true to "No public repos matched \"$q\"."
                true to found.joinToString("\n") { f -> "${f.repo}: ${f.about.take(90)} (${f.stars} stars, ${f.language.ifBlank { "no language listed" }})" } +
                    "\nTo take one in, use repo_show with its owner/name. [open:repos]"
            }
            "list_repos" -> {
                val all = RepoStore.mods.value
                if (all.isEmpty()) true to "No repos taken in yet. [open:repos]"
                else true to all.joinToString("\n") { m -> "${m.name} (${if (m.on) "on" else "off"}, ${m.kindLabel.lowercase()}): tools ${m.tools.joinToString { it.name }.ifBlank { "read_screen, find_text" }}" } + " [open:repos]"
            }
            "repo_show" -> {
                val s = GitHub.slug(args.optString("repo").ifBlank { args.optString("query") }) ?: return false to "That isn't a GitHub repo name. Use owner/name."
                RepoStore.find(c, s)?.takeIf { it.repo.equals(s, true) }?.let { return true to "${it.name} is already in Atlas. [open:repos/page/${it.id}]" }
                true to "Here's what taking in $s would do. Nothing comes in until you tap Take it in. [open:repos/takein?repo=${Uri.encode(s)}]"
            }
            "repo_open" -> mod(c, args)?.let { m -> if (!m.on) false to "${m.name} is turned off. [open:repos/page/${m.id}]" else true to "Opened ${m.name}. [open:repos/open/${m.id}]" }
                ?: (false to "No repo called \"${args.optString("module")}\" is in Atlas.")
            "repo_change" -> mod(c, args)?.let { m ->
                val ask = args.optString("ask").ifBlank { args.optString("change") }
                if (ask.isBlank()) false to "Say what to change about ${m.name}."
                else true to "Making that change to ${m.name} on a copy. You'll see before and after, and it changes only when you tap Apply. [open:repos/change/${m.id}?ask=${Uri.encode(ask)}]"
            } ?: (false to "No repo called \"${args.optString("module")}\" is in Atlas.")
            "repo_switch" -> mod(c, args)?.let { m ->
                val on = args.optBoolean("on", !m.on)
                RepoStore.edit(c, m.id) { it.copy(on = on) }; if (!on) ModuleRuntime.drop(m.id)
                Hands.note(m, if (on) "Turned on" else "Turned off")
                true to "${m.name} is ${if (on) "on" else "off"}."
            } ?: (false to "No repo called \"${args.optString("module")}\" is in Atlas.")
            "repo_delete" -> mod(c, args)?.let { m -> true to "Here's what deleting ${m.name} would remove. It goes only when you tap Delete. [open:repos/page/${m.id}?delete=1]" }
                ?: (false to "No repo called \"${args.optString("module")}\" is in Atlas.")
            "repo_update" -> mod(c, args)?.let { m ->
                val newer = runCatching { RepoChange.checkUpdate(c, m) }.getOrElse { return false to "Couldn't reach GitHub to check." }
                true to (if (newer) "A newer ${m.name} is out. Updating keeps your changes; tap Update on its page." else "${m.name} is the newest version.") + " [open:repos/page/${m.id}]"
            } ?: (false to "No repo called \"${args.optString("module")}\" is in Atlas.")
            "module_tool" -> {
                val m = mod(c, args) ?: return false to "No repo called \"${args.optString("module")}\" is in Atlas."
                val tool = args.optString("tool").trim()
                if (tool.isBlank()) return false to "Which of ${m.name}'s tools? It has: ${m.tools.joinToString { it.name }.ifBlank { "read_screen, find_text" }}."
                val a = args.optJSONObject("args") ?: JSONObject()
                val (ok, said) = ModuleRuntime.call(c, m, tool, a)
                Hands.add(m.name, if (ok) "did" else "refused", "Atlas used its tool $tool" + if (ok) "" else ": $said")
                ok to "${m.name} · $tool: $said"
            }
            else -> false to "Unknown repo action."
        }
    }
}
