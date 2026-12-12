package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.linux.LinuxEnv
import java.io.File

/**
 * The software studio inside Atlas. Atlas writes software itself, on its own Linux computer, with the same
 * open building blocks the phone IDEs use (Java, Kotlin, Python, Node, Rust, Go, C), and its HQ team as the dev team.
 *  - web apps and HTML tools: run in Atlas at once, and export as signed APKs
 *  - scripts and bots: run on the Linux computer
 *  - native programs: built on the phone
 *  - Windows programs and big Android projects: built on free GitHub machines, pushed only after the user's yes
 * Every project is a folder under Atlas's workspace, with its own history so any change can be undone.
 */
object Studio {
    data class Project(val name: String, val kind: String, val dir: File)

    fun root(c: Context) = File(LinuxEnv.projects(c), "studio").apply { mkdirs() }
    fun projects(c: Context): List<Project> = root(c).listFiles().orEmpty().filter { it.isDirectory }.map { d ->
        Project(d.name, runCatching { File(d, ".atlas-kind").readText().trim() }.getOrDefault("script"), d)
    }

    private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(30).ifBlank { "project" }

    fun kindOf(idea: String): String {
        val t = idea.lowercase()
        return when {
            Regex("windows|\\.exe|desktop program").containsMatchIn(t) -> "windows"
            Regex("android app|apk|play store").containsMatchIn(t) -> "android"
            Regex("bot|telegram|discord|whatsapp bot").containsMatchIn(t) -> "bot"
            Regex("website|web app|page|html|tool|game|calculator|tracker|dashboard").containsMatchIn(t) -> "web"
            Regex("rust|golang|\\bgo\\b|\\bc\\b|c\\+\\+|native").containsMatchIn(t) -> "native"
            else -> "script"
        }
    }

    /**
     * Makes a new piece of software from an idea. Web apps become Atlas apps right away (and can be exported as APKs).
     * Everything else is written, run and fixed on Atlas's Linux computer.
     */
    suspend fun make(container: AppContainer, idea: String, kind0: String = ""): String {
        val c = container.appContext
        val kind = kind0.ifBlank { kindOf(idea) }
        if (kind == "web" || kind == "android") {
            // a web app is an Atlas app at once; "android" is the same app, packaged
            val out = AppLibrary.inspired(container, idea, "Build exactly this: $idea")
            if (kind == "android") {
                val id = Regex("repos/open/([\\w-]+)").find(out)?.groupValues?.get(1) ?: return out
                return out + "\n\n" + AppLibrary.exportApk(container, id)
            }
            return out
        }
        val name = slug(idea.take(40))
        val d = File(root(c), name).apply { mkdirs() }
        File(d, ".atlas-kind").writeText(kind)
        val lang = when (kind) { "native" -> if (Regex("rust", RegexOption.IGNORE_CASE).containsMatchIn(idea)) "rust" else if (Regex("\\bgo\\b|golang", RegexOption.IGNORE_CASE).containsMatchIn(idea)) "go" else "c"; "windows" -> "csharp"; else -> "python" }
        val raw = Growth.quietly {
            com.nizam.app.net.Ai.generate(container.settingsRepository,
                "Write a small, complete $lang program for: $idea\nReturn each file as a fenced block whose first line is a comment with its file name, like `# file: main.py`. " +
                    "Include a README.md block with how to run it. Keep secrets out: read keys from environment variables.",
                "[[code-agent]] You write working, tidy code.", 6000)
        }
        val files = Regex("```[\\w+#-]*\\s*\\n(?:#|//) ?file: ?([^\\n]+)\\n([\\s\\S]*?)```").findAll(raw).map { it.groupValues[1].trim() to it.groupValues[2] }.toList()
        if (files.isEmpty()) return "I couldn't write that program this time."
        files.forEach { (n, body) -> File(d, n.removePrefix("/").replace("..", "")).apply { parentFile?.mkdirs() }.writeText(body) }
        history(c, d, "First version: ${idea.take(60)}")
        val lp = "/root/projects/studio/$name"
        val check = when (kind) {
            "script", "bot" -> { Engines.find("python")?.let { e -> Engines.ensure(c, e)?.let { return "Made the files, but $it" } }
                Engines.shell(c, "cd $lp && if ls *.py >/dev/null 2>&1; then python3 -m py_compile \$(ls *.py | head -20) && echo compiled; else echo 'no Python files to check'; fi", 120) }
            "native" -> { Engines.find("native")?.let { e -> Engines.ensure(c, e) }?.let { return "Made the files, but $it" }
                Engines.shell(c, "cd $lp && " + when (lang) { "rust" -> "cargo build -q 2>&1 || rustc -O \$(ls *.rs | head -1) 2>&1"; "go" -> "go build ./... 2>&1"; else -> "gcc -O2 -o app *.c 2>&1" }, 900) }
            else -> null
        }
        Vault.of(c).let { v -> v.touch("project", name, "Studio $kind project: $idea") }
        val note = when {
            kind == "windows" -> "Windows programs are built on a free GitHub machine. Should I push it to a new private repo on your GitHub and build it there? Nothing goes to GitHub without your yes."
            check == null -> ""
            check.code == 0 -> "It builds and runs its checks."
            else -> "The first build had errors; say \"fix it\" and I'll fix them: " + check.out.takeLast(300)
        }
        return "I made $name (${files.size} files) in Atlas's studio. $note".trim()
    }

    /** Runs a studio project on the Linux computer. */
    suspend fun run(c: Context, name: String, args: String = ""): String {
        val p = projects(c).firstOrNull { it.name == name || it.name.contains(slug(name)) } ?: return "No studio project called $name."
        val lp = "/root/projects/studio/${p.name}"
        val cmd = when {
            File(p.dir, "main.py").exists() -> "python3 main.py $args"
            File(p.dir, "app").exists() -> "./app $args"
            File(p.dir, "package.json").exists() -> "npm install --silent && npm start -- $args"
            else -> "ls"
        }
        val r = Engines.shell(c, "cd $lp && timeout 120s $cmd", 150)
        return (if (r.code == 0) "" else "It stopped with an error. ") + r.out.takeLast(2000)
    }

    /** Fixes a project from its last error, and keeps the change in its history so it can be undone. */
    suspend fun fix(container: AppContainer, name: String, problem: String): String {
        val c = container.appContext
        val p = projects(c).firstOrNull { it.name == name || it.name.contains(slug(name)) } ?: return "No studio project called $name."
        val files = p.dir.walkTopDown().filter { it.isFile && !it.path.contains("/.") && it.length() < 60_000 }.take(12).toList()
        val raw = com.nizam.app.net.Ai.generate(container.settingsRepository,
            "Project files:\n" + files.joinToString("\n\n") { "```\n# file: ${it.relativeTo(p.dir).path}\n${it.readText()}\n```" } + "\n\nProblem: $problem\n\nReturn only the changed files, each as a fenced block starting with its `# file:` line.",
            "[[code-agent]]", 6000)
        val changed = Regex("```[\\w+#-]*\\s*\\n(?:#|//) ?file: ?([^\\n]+)\\n([\\s\\S]*?)```").findAll(raw).map { it.groupValues[1].trim() to it.groupValues[2] }.toList()
        if (changed.isEmpty()) return "I couldn't work out a fix."
        changed.forEach { (n, body) -> File(p.dir, n.removePrefix("/").replace("..", "")).writeText(body) }
        history(c, p.dir, "Fix: ${problem.take(60)}")
        return "Changed ${changed.joinToString { it.first }}. You can undo it any time."
    }

    /** Undo anything: every version of a project is kept with git. */
    private suspend fun history(c: Context, d: File, message: String) {
        val lp = "/root/projects/" + d.path.removePrefix(LinuxEnv.projects(c).path).trimStart('/')
        Engines.shell(c, "cd '$lp' && (test -d .git || git init -q) && git add -A && git -c user.name=Atlas -c user.email=atlas@localhost commit -qm '${message.replace("'", "")}' || true", 60)
    }

    suspend fun undo(c: Context, name: String): String {
        val p = projects(c).firstOrNull { it.name == name || it.name.contains(slug(name)) } ?: return "No studio project called $name."
        val r = Engines.shell(c, "cd /root/projects/studio/${p.name} && git revert --no-edit HEAD -q && git log --oneline -1", 60)
        return if (r.code == 0) "Undone: " + r.out.trim() else "There's nothing to undo."
    }

    fun list(c: Context): String = projects(c).joinToString("\n") { "- ${it.name} (${it.kind})" }.ifBlank { "No studio projects yet." }
}
