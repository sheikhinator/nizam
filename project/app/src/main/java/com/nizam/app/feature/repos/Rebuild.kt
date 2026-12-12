package com.nizam.app.feature.repos

import com.nizam.app.feature.lens.Hands
import com.nizam.app.AppContainer
import com.nizam.app.feature.attach.Attachment
import org.json.JSONArray
import org.json.JSONObject

/**
 * Atlas rebuilding a repo it can't run as is: one working web app, made from the repo's README,
 * screenshots and logo, in the repo's own look. Not a template: the layout, colours and words come
 * from that repo. It saves with atlas.set/atlas.get and offers its tools to Atlas with atlas.tool.
 */
object Rebuild {
    data class Built(val html: String, val about: String, val color: String, val tools: List<ModTool>, val perms: JSONArray?, val note: String)

    private const val RULES = """You rebuild open-source apps as one self-contained web page that runs inside Atlas on a phone.
Rules:
- Make it look like THAT app: its own colours, logo, layout, sidebar or tabs, names of its screens and buttons, taken from the screenshots and README. Never a generic template.
- It must really work: real screens, real forms, lists that add and remove, settings that stick. Keep data with atlas.set(key, value) and atlas.get(key) (both synchronous, JSON values).
- Phone first: fits 360px wide, scrolls, big enough to tap. Light and dark follow prefers-color-scheme.
- Everything in one HTML file: inline CSS and JS, no build step. Only load outside code if it is essential, from https://cdn.jsdelivr.net or https://unpkg.com.
- Offer 2 to 6 tools to Atlas, for the app's main jobs, with atlas.tool(name, about, ["arg names"], function(args){ ...; return result }). Results are short text or JSON. Tools change the app's own data and screens; the screen updates when a tool runs.
- If its real engine needs a server (a bot platform, a database server, a model server), rebuild its panel fully, keep what it would send as a queue in the app, and show one honest line saying the engine would need a computer.
- Don't copy secrets, trackers or analytics. Don't invent features the README doesn't describe.
Reply in exactly two fenced blocks: first ```html with the whole page, then ```json with {"about":"one plain sentence","color":"#hex","tools":[{"name":"","about":"","args":[]}],"perms":[{"id":"internet|notify|chat|ai|files|camera|microphone","why":"","hosts":[]}],"note":"what would still need a computer, or empty"}"""

    suspend fun make(container: AppContainer, p: TakeIn.Plan, shots: List<Attachment>, logoFile: String?): Built {
        val prompt = buildString {
            append("Rebuild this GitHub repo as described.\n\nRepo: ${p.repo}\nAbout: ${p.facts.about}\n")
            append("Languages: ${p.facts.languages.joinToString()}\nTopics: ${p.facts.topics.joinToString()}\n")
            if (logoFile != null) append("Its logo is saved next to the page as \"$logoFile\": use <img src=\"$logoFile\"> where the app shows its logo.\n")
            if (shots.isNotEmpty()) append("The attached pictures are the repo's own screenshots: match their look closely.\n")
            append("\nREADME:\n").append(p.facts.readme.take(14000))
        }
        var out = ""
        for (attempt in 0..1) {
            out = runCatching {
                com.nizam.app.net.Streaming.reply(container.settingsRepository, prompt + if (attempt == 1) "\n\nThe last reply had no ```html block. Reply with the two blocks only." else "",
                    system = RULES, maxTokens = 16000, attachments = if (attempt == 0) shots else emptyList()) { }
            }.getOrElse {
                // a model that can't see pictures: the same ask with words only
                runCatching { com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, system = RULES + " [[group]]", maxOutputTokens = 16000) }.getOrDefault("")
            }
            if (html(out) != null) break
        }
        val page = html(out) ?: throw IllegalStateException("The AI didn't make a working page. A model with a bigger output (GPT-6.3 Astra or Gemini) does this best.")
        val j = json(out.substringAfter(page.takeLast(40), out)) ?: JSONObject()
        return Built(page, j.optString("about"), j.optString("color", "#3B5BDB").takeIf { it.startsWith("#") } ?: "#3B5BDB",
            RepoStore.toolsFrom(j.optJSONArray("tools")), j.optJSONArray("perms"), j.optString("note").take(220))
    }

    /** The page inside a ```html block, or a bare document. */
    fun html(s: String): String? {
        Regex("```html\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.trim()?.takeIf { it.contains("<") && it.length > 200 }?.let { return it }
        val a = s.indexOf("<!DOCTYPE", ignoreCase = true).takeIf { it >= 0 } ?: s.indexOf("<html", ignoreCase = true).takeIf { it >= 0 } ?: return null
        val b = s.lastIndexOf("</html>", ignoreCase = true)
        return if (b > a) s.substring(a, b + 7) else null
    }

    /** The first JSON object in a reply, fenced or not. */
    fun json(s: String): JSONObject? {
        Regex("```json\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.let { runCatching { return JSONObject(it.trim()) } }
        val a = s.indexOf('{'); val b = s.lastIndexOf('}')
        return if (a >= 0 && b > a) runCatching { JSONObject(s.substring(a, b + 1)) }.getOrNull() else null
    }
}

/**
 * Changing a module by asking in chat. A rebuilt module gets its page rewritten; one that runs its own
 * code gets a small layer of CSS and JS put on top, so a new version of the repo keeps your change.
 * Nothing changes until you've seen before and after and tapped Apply. Every change can be undone.
 */
object RepoChange {
    data class Proposal(val module: RepoModule, val change: ModChange, val newPage: String?)

    suspend fun propose(c: android.content.Context, container: AppContainer, m: RepoModule, ask: String): Proposal {
        val site = RepoStore.site(c, m.id)
        val id = System.currentTimeMillis()
        if (m.kind == "rebuilt" || m.kind == "server") {
            val now = java.io.File(site, m.entry).readText()
            val out = com.nizam.app.net.Ai.generate(container.settingsRepository,
                "Change this app as asked, keeping everything else exactly as it is (its look, data keys, atlas.tool tools).\n\nAsked: $ask\n\nThe page now:\n```html\n${now.take(90000)}\n```\n\nReply with ```html (the whole new page) then one line starting SUMMARY: saying what changed, plainly.",
                system = "You edit single-file web apps precisely. [[group]]", maxOutputTokens = 16000)
            val page = Rebuild.html(out) ?: throw IllegalStateException("The change didn't come back as a page. Try saying it another way.")
            val summary = Regex("SUMMARY:\\s*(.+)").find(out)?.groupValues?.get(1)?.trim()?.take(160) ?: ask.take(120)
            return Proposal(m, ModChange(id, ask, summary, id, whole = true), page)
        }
        // runs its own code: a layer on top, written against what its page shows now
        val shown = runCatching { ModuleRuntime.call(c, m, "read_screen", JSONObject()).second }.getOrDefault("")
        val start = runCatching { java.io.File(site, m.entry).readText().take(12000) }.getOrDefault("")
        val out = com.nizam.app.net.Ai.generate(container.settingsRepository,
            "This web app runs as it is. Make the asked change as a small layer on top: CSS, and JS that runs after the page loads (use a MutationObserver if the app draws itself later). Don't break the app.\n\nAsked: $ask\n\nWhat its screen shows:\n$shown\n\nIts start page:\n$start\n\nReply with JSON only: {\"css\":\"\",\"js\":\"\",\"summary\":\"what changes, plainly\"}",
            system = "You write careful CSS and JS overlays for existing web apps. [[group]]", maxOutputTokens = 3000)
        val j = Rebuild.json(out) ?: throw IllegalStateException("The change didn't come back. Try saying it another way.")
        return Proposal(m, ModChange(id, ask, j.optString("summary", ask).take(160), id, css = j.optString("css").take(40000), js = j.optString("js").take(40000)), null)
    }

    /** A copy of the module with the change in it, for the After side. */
    fun preview(c: android.content.Context, p: Proposal): RepoModule {
        if (p.newPage == null) return p.module.copy(changes = p.module.changes + p.change)
        java.io.File(RepoStore.site(c, p.module.id), "__after.html").writeText(p.newPage)
        return p.module.copy(entry = "__after.html")
    }

    fun apply(c: android.content.Context, p: Proposal) {
        val site = RepoStore.site(c, p.module.id)
        if (p.newPage != null) {
            java.io.File(site, p.module.entry).copyTo(java.io.File(RepoStore.history(c, p.module.id), "${p.change.id}.html"), overwrite = true)
            java.io.File(site, p.module.entry).writeText(p.newPage)
            java.io.File(site, "__after.html").delete()
        }
        RepoStore.edit(c, p.module.id) { it.copy(changes = it.changes + p.change) }
        ModuleRuntime.drop(p.module.id)
        Hands.note(p.module, "Changed: ${p.change.summary}")
    }

    fun discard(c: android.content.Context, p: Proposal) { java.io.File(RepoStore.site(c, p.module.id), "__after.html").delete() }

    /** Takes a change back. For a rewritten page, the page goes back to how it was before it, and later rewrites go with it. */
    fun undo(c: android.content.Context, m: RepoModule, ch: ModChange) {
        if (ch.whole) {
            val before = java.io.File(RepoStore.history(c, m.id), "${ch.id}.html")
            if (before.exists()) before.copyTo(java.io.File(RepoStore.site(c, m.id), m.entry), overwrite = true)
            val later = m.changes.filter { it.whole && it.id >= ch.id }.map { it.id }.toSet()
            later.forEach { java.io.File(RepoStore.history(c, m.id), "$it.html").delete() }
            RepoStore.edit(c, m.id) { it.copy(changes = it.changes.filterNot { x -> x.id in later }) }
        } else RepoStore.edit(c, m.id) { it.copy(changes = it.changes.filterNot { x -> x.id == ch.id }) }
        ModuleRuntime.drop(m.id)
        Hands.note(m, "Undid: ${ch.summary}")
    }

    /** Is there a newer version of the repo? Keeps the answer on the module. */
    suspend fun checkUpdate(c: android.content.Context, m: RepoModule): Boolean {
        val f = GitHub.facts(m.repo)
        val now = (if (m.kind == "web" || m.kind == "wasm") (f.pagesSha.ifBlank { f.sha }) else f.sha).take(12)
        val newer = now.isNotBlank() && now != m.version
        RepoStore.edit(c, m.id) { it.copy(latest = if (newer) now else "") }
        return newer
    }

    /**
     * Brings in the new version and keeps your changes: a layer change is put on top again as it is;
     * a rewrite is asked for again on the new page.
     */
    suspend fun update(c: android.content.Context, container: AppContainer, m: RepoModule, onStep: (Int, String) -> Unit): RepoModule {
        val plan = TakeIn.plan(m.repo)
        val fresh = TakeIn.run(c, container, plan, onStep)
        var mod = m.copy(version = fresh.version, latest = "", tools = (m.tools + fresh.tools).distinctBy { it.name }, kind = fresh.kind,
            perms = fresh.perms.map { p -> m.perms.firstOrNull { it.id == p.id }?.let { old -> p.copy(allowed = old.allowed) } ?: p },
            changes = m.changes.filterNot { it.whole })
        java.io.File(RepoStore.dir(c, m.id), "pending.json").delete()
        RepoStore.put(c, mod)
        for (ch in m.changes.filter { it.whole }) {
            onStep(5, "Putting back your change: ${ch.summary}")
            runCatching { val p = propose(c, container, mod, ch.ask); apply(c, p); mod = RepoStore.get(c, m.id) ?: mod }
        }
        Hands.note(mod, "Updated to ${mod.version.take(7)}, your changes kept")
        return mod
    }
}
