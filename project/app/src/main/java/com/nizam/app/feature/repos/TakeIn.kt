package com.nizam.app.feature.repos

import com.nizam.app.feature.lens.Hands
import android.content.Context
import com.nizam.app.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Taking a repo in. Atlas reads the repo, decides how it can run on the phone, and makes a module:
 *  - web:     the repo has a built web app (its gh-pages branch, or dist/, build/, docs/ or a plain index.html). Its real code runs as is.
 *  - wasm:    the same, with a WebAssembly build of its Rust, C or Go code.
 *  - rebuilt: nothing runnable on a phone, so Atlas rebuilds it from the README, screenshots and logo, in the repo's own look.
 *  - server:  like rebuilt, for repos whose engine is a server or a bot (the panel comes over; the engine would need a computer).
 * Nothing is added until you choose what it may use and tap Add.
 */
object TakeIn {
    const val MAX_FILES = 600
    const val MAX_BYTES = 40L * 1024 * 1024

    data class Plan(
        val facts: GitHub.Facts, val kind: String, val ref: String, val folder: String, val files: List<String>, val bytes: Long,
        val pictures: List<String>, val logo: String?, val plain: String
    ) { val repo get() = facts.repo }

    val STEPS_WEB = listOf("Reading the repo", "Checking how it runs", "Bringing in its own code", "Finding what it can do", "Sealing it in its own space")
    val STEPS_REBUILT = listOf("Reading the repo", "Checking how it runs", "Looking at its screenshots and logo", "Rebuilding it in its own look", "Finding what it can do", "Sealing it in its own space")

    fun idFor(repo: String) = repo.substringAfter('/').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(28).ifBlank { "repo" }

    private val SERVERISH = setOf("Python", "Java", "Go", "Rust", "C#", "PHP", "Ruby", "Elixir", "Kotlin", "Scala")
    private val SERVER_WORDS = Regex("\\b(self-host|selfhost|docker|server|bot|deploy|backend|daemon|api server|webhook)\\b", RegexOption.IGNORE_CASE)

    /** How the repo can run here, said plainly. */
    suspend fun plan(repo: String): Plan {
        val f = GitHub.facts(repo)
        val pics = GitHub.pictures(f)
        val logo = GitHub.logo(f)
        // 1. the repo's own built web app on its gh-pages branch
        f.pagesPaths.filter { it.endsWith("index.html") }.minByOrNull { it.count { c -> c == '/' } }?.let { idx ->
            val folder = idx.removeSuffix("index.html").trimEnd('/')
            val files = f.pagesPaths.filter { folder.isEmpty() || it.startsWith("$folder/") }
            val wasm = files.any { it.endsWith(".wasm") }
            val bytes = files.sumOf { f.pagesSizes[it] ?: 0L }
            if (files.size <= MAX_FILES && bytes <= MAX_BYTES)
                return Plan(f, if (wasm) "wasm" else "web", "gh-pages", folder, files, bytes, pics, logo,
                    "It has its own built web app, so its real code runs here as it is${if (wasm) ", WebAssembly included" else ""}.")
        }
        // 2. a built web app kept in the repo
        val hasPkg = "package.json" in f.paths
        val folders = listOf("dist", "build", "docs", "www", "site", "demo", "web", "out", "public", "")
        for (folder in folders) {
            val idx = if (folder.isEmpty()) "index.html" else "$folder/index.html"
            if (idx !in f.paths) continue
            if (hasPkg && (folder == "" || folder == "public" || folder == "web")) continue   // that page needs building first
            val files = f.paths.filter { folder.isEmpty() && !it.startsWith(".") && !it.startsWith("node_modules/") || folder.isNotEmpty() && it.startsWith("$folder/") }
                .filterNot { it.endsWith(".md") && folder.isEmpty() }
            val bytes = files.sumOf { f.sizes[it] ?: 0L }
            if (files.size > MAX_FILES || bytes > MAX_BYTES) continue
            val wasm = files.any { it.endsWith(".wasm") }
            return Plan(f, if (wasm) "wasm" else "web", f.branch, folder, files, bytes, pics, logo,
                "Its web app is already built in the repo, so its real code runs here as it is${if (wasm) ", WebAssembly included" else ""}.")
        }
        // 3. nothing that runs on a phone: Atlas rebuilds it
        val main = f.languages.firstOrNull().orEmpty()
        val server = main in SERVERISH && SERVER_WORDS.containsMatchIn(f.about + " " + f.readme.take(6000))
        val why = when {
            server -> "Its engine is $main code that runs as a server, which a phone can't run. Atlas rebuilds its screens and features in its own look, and says plainly what would still need a computer."
            hasPkg -> "Its web app needs building on a computer first, so Atlas rebuilds it from the repo in its own look instead."
            main.isNotBlank() -> "It's a $main app made for computers, so Atlas rebuilds it from the repo's screenshots, logo and features, in its own look."
            else -> "Atlas rebuilds it from the repo's screenshots, logo and features, in its own look."
        }
        return Plan(f, if (server) "server" else "rebuilt", f.branch, "", emptyList(), 0, pics, logo, why)
    }

    /** Fetches a file's bytes as they are (Http only does text). */
    private fun bytes(url: String, cap: Long = MAX_BYTES): ByteArray {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 60000; setRequestProperty("User-Agent", "Atlas") }
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { ins -> val buf = ByteArray(32 * 1024); var n: Int; var total = 0L
                while (ins.read(buf).also { n = it } > 0) { total += n; if (total > cap) throw IllegalStateException("too big"); out.write(buf, 0, n) } }
            return out.toByteArray()
        } finally { c.disconnect() }
    }

    /**
     * Does the take-in into the module's folder and returns the module, not yet added (sealed, off).
     * onStep gets the step number and a line about it.
     */
    suspend fun run(c: Context, container: AppContainer, p: Plan, onStep: (Int, String) -> Unit): RepoModule = withContext(Dispatchers.IO) {
        val id = idFor(p.repo)
        val dir = File(RepoStore.root(c), id)
        if (RepoStore.get(c, id) == null) dir.deleteRecursively()
        val site = RepoStore.site(c, id)
        onStep(0, "Read ${p.repo}: ${p.facts.languages.take(3).joinToString().ifBlank { "no code language listed" }}")
        onStep(1, p.plain)
        var logoFile = ""
        p.logo?.let { u -> runCatching { val b = bytes(u, 2_000_000); val name = "atlas-logo." + u.substringAfterLast('.').substringBefore('?').lowercase().take(4)
            File(RepoStore.dir(c, id), name).writeBytes(b); logoFile = name } }
        val module: RepoModule
        if (p.kind == "web" || p.kind == "wasm") {
            onStep(2, "Bringing in ${p.files.size} files")
            val gate = Semaphore(6)
            var done = 0
            coroutineScope {
                p.files.map { path -> async {
                    gate.withPermit {
                        val rel = if (p.folder.isEmpty()) path else path.removePrefix("${p.folder}/")
                        val out = File(site, rel)
                        if (!out.canonicalPath.startsWith(site.canonicalPath)) return@withPermit
                        out.parentFile?.mkdirs()
                        runCatching { out.writeBytes(bytes(GitHub.rawUrl(p.repo, p.ref, path))) }
                        synchronized(this@TakeIn) { done++; if (done % 15 == 0 || done == p.files.size) onStep(2, "Brought in $done of ${p.files.size} files") }
                    }
                } }.awaitAll()
            }
            if (!File(site, "index.html").exists()) throw IllegalStateException("Its start page didn't come through. The phone may be offline.")
            onStep(3, "Looking at what it does")
            val about = describe(container, p)
            module = RepoModule(id, p.repo, prettyName(p), about.optString("about", p.facts.about).take(160), p.kind,
                version = (if (p.ref == "gh-pages") p.facts.pagesSha else p.facts.sha).take(12), license = p.facts.license,
                color = about.optString("color", "#3B5BDB"), logo = logoFile, tools = RepoStore.toolsFrom(about.optJSONArray("tools")),
                perms = Perms.from(site, about.optJSONArray("perms")), on = false)
            onStep(4, "Sealed: nothing allowed yet")
        } else {
            onStep(2, if (p.pictures.isEmpty()) "No screenshots in the README, so its words and logo set the look" else "Looking at ${p.pictures.size} screenshots${if (p.logo != null) " and its logo" else ""}")
            val shots = p.pictures.take(3).mapIndexedNotNull { i, u -> runCatching {
                val b = bytes(u, 4_000_000)
                val ext = u.substringAfterLast('.').substringBefore('?').lowercase().let { if (it in setOf("png", "jpg", "jpeg", "webp", "gif")) it else "png" }
                val f = File(c.cacheDir, "repo-shot-$id-$i.$ext").apply { writeBytes(b) }
                com.nizam.app.feature.attach.Attachment(f.name, "image/" + (if (ext == "jpg") "jpeg" else ext), f, f.length())
            }.getOrNull() }
            onStep(3, "Rebuilding ${prettyName(p)} in its own look")
            val built = Rebuild.make(container, p, shots, logoFile.takeIf { it.isNotBlank() })
            File(site, "index.html").writeText(built.html)
            if (logoFile.isNotBlank()) File(RepoStore.dir(c, id), logoFile).copyTo(File(site, logoFile), overwrite = true)
            onStep(4, "It offers ${built.tools.size} ${if (built.tools.size == 1) "tool" else "tools"} to Atlas")
            module = RepoModule(id, p.repo, prettyName(p), built.about.ifBlank { p.facts.about }.take(160), p.kind, version = p.facts.sha.take(12),
                license = p.facts.license, color = built.color, logo = logoFile, tools = built.tools, perms = Perms.from(site, built.perms), on = false,
                note = built.note)
            onStep(5, "Sealed: nothing allowed yet")
        }
        File(RepoStore.dir(c, id), "pending.json").writeText(JSONObject().put("repo", p.repo).toString())
        module
    }

    fun prettyName(p: Plan) = p.facts.name.replace('-', ' ').replace('_', ' ').let { n -> if (n.any { it.isUpperCase() }) n else n.split(' ').joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } } }

    /** For a module whose own code runs: a plain line about it, its colour, and tools Atlas can lean on. */
    private suspend fun describe(container: AppContainer, p: Plan): JSONObject {
        val ask = """Here is a GitHub repo's README. Reply with JSON only:
{"about":"one plain sentence on what it is for","color":"#hex of its main brand colour if the README shows one, else #3B5BDB",
 "tools":[], "perms":[{"id":"internet","why":"plain reason","hosts":["example.com"]}]}
Leave tools empty: this app runs as it is. List in perms only what it truly needs among internet, notify, files, camera, microphone.

Repo: ${p.repo}
About: ${p.facts.about}
README:
${p.facts.readme.take(9000)}"""
        val out = runCatching { com.nizam.app.net.Ai.generate(container.settingsRepository, ask, system = "You read repos carefully and reply with JSON only. [[group]]", maxOutputTokens = 700) }.getOrDefault("")
        return Rebuild.json(out) ?: JSONObject()
    }

    /** Puts a module that was taken in into the library, with what you chose it may use. */
    fun add(c: Context, m: RepoModule) {
        File(RepoStore.dir(c, m.id), "pending.json").delete()
        RepoStore.put(c, m.copy(on = true, addedAt = System.currentTimeMillis()))
        Hands.note(m, "Added to Atlas. Allowed: " + (m.perms.filter { it.allowed }.joinToString { it.label.lowercase() }.ifBlank { "nothing" }))
    }

    /** You backed out before adding: its files go. */
    fun discard(c: Context, id: String) { if (RepoStore.get(c, id) == null) File(RepoStore.root(c), id).deleteRecursively() }
}

/** What a module may use. The page's own code is read for what it reaches, so the list is honest, not only what the AI guessed. */
object Perms {
    val LABELS = linkedMapOf(
        "internet" to "Reach the internet",
        "notify" to "Send you notifications",
        "chat" to "Write in your chat",
        "ai" to "Use Atlas's AI",
        "files" to "Open files you pick",
        "camera" to "Use the camera",
        "microphone" to "Use the microphone",
        "gemini" to "Let Gemini use its tools"
    )

    private val SKIP = setOf("www.w3.org", "w3.org", "schema.org", "github.com", "raw.githubusercontent.com", "reactjs.org", "react.dev", "fb.me",
        "developer.mozilla.org", "vuejs.org", "svelte.dev", "npms.io", "npmjs.com", "www.npmjs.com", "localhost", "example.com", "www.example.com", "json-schema.org",
        "creativecommons.org", "opensource.org", "tc39.es", "goo.gl", "bit.ly", "momentjs.com", "lodash.com", "underscorejs.org", "jquery.com", "html.spec.whatwg.org", "unpkg.com")

    /** Sites the module's own code reaches, read from its files. */
    fun hostsIn(site: File): List<String> {
        val re = Regex("https?://([a-z0-9.-]+\\.[a-z]{2,})(?=[/\"'`:?)])", RegexOption.IGNORE_CASE)
        val count = HashMap<String, Int>()
        site.walkTopDown().filter { it.isFile && it.length() < 6_000_000 && it.extension.lowercase() in setOf("js", "mjs", "html", "htm", "json") }.take(300).forEach { f ->
            runCatching { re.findAll(f.readText()).forEach { val h = it.groupValues[1].lowercase(); if (h !in SKIP && !h.endsWith(".atlas.local")) count[h] = (count[h] ?: 0) + 1 } }
        }
        return count.entries.sortedByDescending { it.value }.map { it.key }.take(12)
    }

    private fun uses(site: File, words: List<String>) = site.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("js", "mjs", "html", "htm") && it.length() < 6_000_000 }.take(300)
        .any { f -> runCatching { val t = f.readText(); words.any { t.contains(it) } }.getOrDefault(false) }

    /** The full list for a module, all off. */
    fun from(site: File, asked: JSONArray?): List<ModPerm> {
        val want = LinkedHashMap<String, ModPerm>()
        asked?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; val id = o.optString("id"); val label = LABELS[id] ?: continue
            want[id] = ModPerm(id, label, o.optString("why").take(160), false, o.optJSONArray("hosts")?.let { h -> (0 until h.length()).map { h.optString(it).lowercase() }.filter { it.isNotBlank() } } ?: emptyList()) } }
        val hosts = hostsIn(site)
        if (hosts.isNotEmpty()) want["internet"] = (want["internet"] ?: ModPerm("internet", LABELS["internet"]!!, "Its code reaches these sites.")).let { it.copy(hosts = (it.hosts + hosts).distinct().take(12)) }
        if (uses(site, listOf("Notification(", "atlas.notify"))) want.getOrPut("notify") { ModPerm("notify", LABELS["notify"]!!, "It can send reminders.") }
        if (uses(site, listOf("atlas.say"))) want.getOrPut("chat") { ModPerm("chat", LABELS["chat"]!!, "It can post a line in your chat.") }
        if (uses(site, listOf("atlas.ask"))) want.getOrPut("ai") { ModPerm("ai", LABELS["ai"]!!, "It asks Atlas's AI for help. That uses your AI key.") }
        if (uses(site, listOf("type=\"file\"", "type='file'", "showOpenFilePicker"))) want.getOrPut("files") { ModPerm("files", LABELS["files"]!!, "It can open a file you choose.") }
        if (uses(site, listOf("getUserMedia"))) {
            if (uses(site, listOf("video"))) want.getOrPut("camera") { ModPerm("camera", LABELS["camera"]!!, "It can use the camera while open.") }
            if (uses(site, listOf("audio"))) want.getOrPut("microphone") { ModPerm("microphone", LABELS["microphone"]!!, "It can use the microphone while open.") }
        }
        want.getOrPut("gemini") { ModPerm("gemini", LABELS["gemini"]!!, "Gemini on your phone may call its tools through Atlas. Each call still waits for your OK.") }
        return want.values.toList()
    }
}
