package com.nizam.app.feature.repos

import com.nizam.app.feature.lens.Hands
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Repos Atlas has taken in. Each one is a small web app kept on the phone, in its own folder, that runs
 * in its own sealed web space. Nothing here is installed on Android: no APK, no install tap, no build.
 *
 *  files/repos/<id>/site/      the module's own files (the repo's real web build, or Atlas's rebuild of it)
 *  files/repos/<id>/data/      what the module saves for itself
 *  files/repos/<id>/history/   earlier copies, so every change can be undone
 */

/** A tool a module offers Atlas: Atlas can call it in chat, and it runs inside the module. */
data class ModTool(val name: String, val about: String, val args: List<String> = emptyList())

/** One thing a module may use. Every module starts sealed: nothing is allowed until you allow it. */
data class ModPerm(val id: String, val label: String, val why: String, val allowed: Boolean = false, val hosts: List<String> = emptyList())

/** A change you asked for, kept so it survives a new version and can be undone. */
data class ModChange(val id: Long, val ask: String, val summary: String, val at: Long, val css: String = "", val js: String = "", val whole: Boolean = false)

data class RepoModule(
    val id: String,
    val repo: String,              // owner/name
    val name: String,
    val about: String,
    /** web: the repo's real web build runs as is · wasm: its WebAssembly build · rebuilt: Atlas rebuilt it from the repo · server: rebuilt panel, its engine needs a server */
    val kind: String,
    val version: String,           // commit or tag it was taken in at
    val latest: String = "",       // newest version seen upstream, when it differs
    val license: String = "",
    val color: String = "#3B5BDB",
    val logo: String = "",         // file name inside the module folder, if Atlas saved the repo's logo
    val entry: String = "index.html",
    val tools: List<ModTool> = emptyList(),
    val perms: List<ModPerm> = emptyList(),
    val changes: List<ModChange> = emptyList(),
    val on: Boolean = true,
    val addedAt: Long = System.currentTimeMillis(),
    val usedAt: Long = 0L,
    val note: String = ""          // what Atlas couldn't do, said plainly (for example "its bot engine needs a computer")
) {
    fun allowed(id: String) = perms.any { it.id == id && it.allowed }
    val kindLabel get() = when (kind) {
        "web" -> "Runs its own code"
        "wasm" -> "Runs its own code (WebAssembly)"
        "server" -> "Rebuilt by Atlas · engine needs a computer"
        else -> "Rebuilt by Atlas from the repo"
    }
}

object RepoStore {
    private val _mods = MutableStateFlow<List<RepoModule>>(emptyList())
    val mods: StateFlow<List<RepoModule>> = _mods
    @Volatile private var root: File? = null

    fun root(c: Context): File = root ?: File(c.applicationContext.filesDir, "repos").apply { mkdirs() }.also { root = it }
    fun dir(c: Context, id: String) = File(root(c), id).apply { mkdirs() }
    fun site(c: Context, id: String) = File(dir(c, id), "site").apply { mkdirs() }
    fun data(c: Context, id: String) = File(dir(c, id), "data").apply { mkdirs() }
    fun history(c: Context, id: String) = File(dir(c, id), "history").apply { mkdirs() }
    fun kept(c: Context) = File(root(c), "_kept").apply { mkdirs() }

    @Synchronized
    fun load(c: Context) {
        if (root != null && _mods.value.isNotEmpty()) return
        val f = File(root(c), "index.json")
        _mods.value = runCatching { JSONArray(f.readText()).let { a -> (0 until a.length()).mapNotNull { runCatching { from(a.getJSONObject(it)) }.getOrNull() } } }.getOrDefault(emptyList())
    }

    fun get(c: Context, id: String): RepoModule? { load(c); return _mods.value.firstOrNull { it.id == id } }

    /** Finds a module by what you'd call it: its name, its repo, or part of either. */
    fun find(c: Context, words: String): RepoModule? {
        load(c)
        val w = words.trim().lowercase().removePrefix("https://github.com/").trimEnd('/')
        if (w.isBlank()) return null
        return _mods.value.firstOrNull { it.id == w || it.repo.lowercase() == w || it.name.lowercase() == w }
            ?: _mods.value.firstOrNull { it.name.lowercase().contains(w) || it.repo.lowercase().contains(w) || w.contains(it.name.lowercase()) }
    }

    @Synchronized
    fun put(c: Context, m: RepoModule) {
        load(c)
        _mods.value = if (_mods.value.any { it.id == m.id }) _mods.value.map { if (it.id == m.id) m else it } else listOf(m) + _mods.value
        save(c)
    }

    fun edit(c: Context, id: String, f: (RepoModule) -> RepoModule): RepoModule? { val m = get(c, id) ?: return null; val n = f(m); put(c, n); return n }

    /** Removes a module and its files. With keepData, its own saved data is copied out first; the copy's folder is returned. */
    @Synchronized
    fun delete(c: Context, id: String, keepData: Boolean): File? {
        val m = get(c, id) ?: return null
        var kept: File? = null
        if (keepData) {
            val src = data(c, id)
            if (src.listFiles()?.isNotEmpty() == true) {
                kept = File(kept(c), "${m.name.replace(Regex("[^A-Za-z0-9]+"), "-")}-${System.currentTimeMillis() / 1000}")
                src.copyRecursively(kept, overwrite = true)
            }
        }
        File(root(c), id).deleteRecursively()
        _mods.value = _mods.value.filterNot { it.id == id }
        save(c)
        ModuleRuntime.drop(id)
        return kept
    }

    /** Everything a delete would remove, said plainly, for the delete sheet. */
    fun whatGoes(c: Context, m: RepoModule): List<String> {
        fun size(f: File) = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        fun mb(b: Long) = if (b < 1024 * 1024) "${(b / 1024).coerceAtLeast(1)} KB" else "%.1f MB".format(b / 1048576.0)
        val site = site(c, m.id); val data = data(c, m.id); val hist = history(c, m.id)
        val dataFiles = data.walkTopDown().count { it.isFile }
        return listOfNotNull(
            "Its files (${mb(size(site))})",
            if (dataFiles > 0) "What it saved ($dataFiles ${if (dataFiles == 1) "item" else "items"}, ${mb(size(data))})" else "What it saved (nothing yet)",
            if (m.tools.isNotEmpty()) "Its ${m.tools.size} ${if (m.tools.size == 1) "tool" else "tools"} in chat: ${m.tools.joinToString { it.name }}" else null,
            if (m.changes.isNotEmpty()) "Your ${m.changes.size} ${if (m.changes.size == 1) "change" else "changes"}" else null,
            if (hist.listFiles()?.isNotEmpty() == true) "Its earlier copies" else null,
            if (m.perms.any { it.allowed }) "What you allowed it: ${m.perms.filter { it.allowed }.joinToString { it.label.lowercase() }}" else null
        )
    }

    private fun save(c: Context) {
        val a = JSONArray(); _mods.value.forEach { a.put(to(it)) }
        val f = File(root(c), "index.json"); val tmp = File(root(c), "index.json.tmp")
        tmp.writeText(a.toString()); tmp.renameTo(f)
    }

    fun toolsJson(list: List<ModTool>) = JSONArray().apply { list.forEach { put(JSONObject().put("name", it.name).put("about", it.about).put("args", JSONArray(it.args))) } }
    fun toolsFrom(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
        val n = o.optString("name").trim().replace(Regex("[^A-Za-z0-9_]"), "_").take(40)
        if (n.isBlank()) null else ModTool(n, o.optString("about").take(200), o.optJSONArray("args")?.let { x -> (0 until x.length()).map { x.optString(it) }.filter { it.isNotBlank() } } ?: emptyList())
    } }

    private fun to(m: RepoModule) = JSONObject()
        .put("id", m.id).put("repo", m.repo).put("name", m.name).put("about", m.about).put("kind", m.kind).put("version", m.version)
        .put("latest", m.latest).put("license", m.license).put("color", m.color).put("logo", m.logo).put("entry", m.entry)
        .put("tools", toolsJson(m.tools))
        .put("perms", JSONArray().apply { m.perms.forEach { put(JSONObject().put("id", it.id).put("label", it.label).put("why", it.why).put("allowed", it.allowed).put("hosts", JSONArray(it.hosts))) } })
        .put("changes", JSONArray().apply { m.changes.forEach { put(JSONObject().put("id", it.id).put("ask", it.ask).put("summary", it.summary).put("at", it.at).put("css", it.css).put("js", it.js).put("whole", it.whole)) } })
        .put("on", m.on).put("addedAt", m.addedAt).put("usedAt", m.usedAt).put("note", m.note)

    private fun from(o: JSONObject) = RepoModule(
        id = o.getString("id"), repo = o.optString("repo"), name = o.optString("name"), about = o.optString("about"), kind = o.optString("kind", "rebuilt"),
        version = o.optString("version"), latest = o.optString("latest"), license = o.optString("license"), color = o.optString("color", "#3B5BDB"),
        logo = o.optString("logo"), entry = o.optString("entry", "index.html"), tools = toolsFrom(o.optJSONArray("tools")),
        perms = o.optJSONArray("perms")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { p ->
            ModPerm(p.optString("id"), p.optString("label"), p.optString("why"), p.optBoolean("allowed"), p.optJSONArray("hosts")?.let { h -> (0 until h.length()).map { h.optString(it) } } ?: emptyList()) } } } ?: emptyList(),
        changes = o.optJSONArray("changes")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { x ->
            ModChange(x.optLong("id"), x.optString("ask"), x.optString("summary"), x.optLong("at"), x.optString("css"), x.optString("js"), x.optBoolean("whole")) } } } ?: emptyList(),
        on = o.optBoolean("on", true), addedAt = o.optLong("addedAt"), usedAt = o.optLong("usedAt"), note = o.optString("note")
    )
}
