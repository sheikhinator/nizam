package com.nizam.app.feature.duet

import com.nizam.app.AppContainer
import com.nizam.app.feature.agent.Actions
import com.nizam.app.feature.nx.AiSpec
import com.nizam.app.feature.nx.CalcSpec
import com.nizam.app.feature.nx.ChatSpec
import com.nizam.app.feature.nx.K
import com.nizam.app.feature.nx.LogSpec
import com.nizam.app.feature.nx.Nx
import org.json.JSONObject

/**
 * One mind, every tool. Atlas's tools are spread over its spaces: the agent's own actions, the AI
 * writers, the characters, the logs, the calculators and the hand-built screens. The agent loop already
 * had find_tool and use_tool, but the model only reached for them when it guessed a tool existed. This
 * puts the tools that fit each message straight into the prompt, searches all of them (actions included),
 * and lets the characters and calculators run from the chat too.
 */
object AtlasMind {

    data class Tool(val id: String, val kind: String, val title: String, val desc: String, val hay: String)

    val tools: List<Tool> by lazy { build() }

    val count: Int get() = tools.size

    private val toks: Map<String, Pair<Set<String>, Set<String>>> by lazy {
        tools.associate { it.id to (ScreenMap.tokens(it.title).toSet() to ScreenMap.tokens(it.hay).toSet()) }
    }

    private fun build(): List<Tool> {
        val out = LinkedHashMap<String, Tool>()
        runCatching {
            com.nizam.app.feature.omni.Kernel.functions.filter { it.kind == "action" }.forEach { f ->
                // its arguments ride along, so an action found with find_tool can be called right away
                if (f.name !in out) out[f.name] = Tool(f.name, "action", f.name.replace('_', ' '), "{" + f.params.joinToString(", ") + "} " + f.desc,
                    (f.name.replace('_', ' ') + " " + f.desc).lowercase())
            }
        }
        runCatching {
            Nx.all.forEach { s ->
                if (s is LogSpec && s.sealed) return@forEach
                val kind = when (s) {
                    is AiSpec -> "writer"
                    is ChatSpec -> "character"
                    is LogSpec -> "log"
                    is CalcSpec -> "calculator"
                    else -> "screen"
                }
                if (s.id !in out) out[s.id] = Tool(s.id, kind, s.title, s.blurb,
                    (s.id.replace('_', ' ') + " " + s.title + " " + s.blurb + " " + s.words).lowercase())
            }
        }
        // every page in Atlas, so the mind can show any of them inside a reply
        runCatching {
            com.nizam.app.ui.screens.hubs.HubRegistry.all.forEach { f ->
                if (f.route !in out && !f.route.startsWith("nx/")) out[f.route] = Tool(f.route, "screen", f.title, f.blurb,
                    (f.route.replace('/', ' ').replace('_', ' ') + " " + f.title + " " + f.blurb + " " + f.words).lowercase())
            }
        }
        return out.values.toList()
    }

    /** The id to draw a tool's screen with: a hand-built page is its own route, every other tool lives under nx/. */
    fun routeOf(t: Tool) = if (com.nizam.app.feature.nx.Nx.find(t.id) != null) "nx/${t.id}" else t.id

    /** One screen: the mind can show any Atlas screen inside its reply. Tells it how, with the screens that fit. */
    fun screenNote(message: String): String {
        val fit = runCatching { ScreenMap.forPrompt(message, 6) }.getOrDefault(emptyList())
        return buildString {
            append("Atlas has one screen: this chat. Never tell the user to open a tab, page, menu or setting, because they can't; ")
            append("do it with your tools, or show the screen yourself. To show an Atlas screen live inside your reply, where they can ")
            append("scroll, tap and type, end the reply with [open:ID], with an ID from these lists only. Show one when they ask to see something, or when a screen ")
            append("answers better than words (a chart, a list, a form, a setting). Changing a setting: show its screen. You can't see what a screen holds, ")
            append("so say in a line what it is for and never describe or make up what's on it.")
            if (fit.isNotEmpty()) append("\nScreens that fit this message: " + fit.joinToString("; ") { "${it.route} (${it.title})" })
            append("\nOthers: settings (Settings), keys (AI key: API keys and AI providers), today (Today), duet/settings (brief and check-ins), duet/memory (what you know about them).")
        }
    }

    private val STOP = setOf("the", "and", "for", "with", "that", "this", "you", "your", "can", "please", "what", "how",
        "want", "need", "make", "give", "tell", "about", "from", "into", "have", "are", "was", "will", "just", "like", "some",
        "atlas", "mujhe", "kya", "hai", "aur", "kar", "karo", "mera", "meri")

    private fun words(q: String) = q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in STOP }.distinct()

    /** Best matches for what the user said, across every tool and action. */
    fun search(query: String, limit: Int = 12, actions: Boolean = true): List<Tool> {
        // whole words only, with plurals folded: "keys" is "key", and never the start of "keystone"
        val ws = words(query).map { ScreenMap.stem(it) }.distinct()
        if (ws.isEmpty()) return emptyList()
        return tools.asSequence()
            .filter { actions || it.kind != "action" }
            .map { t ->
                val (title, hay) = toks.getValue(t.id)
                var score = 0
                ws.forEach { w ->
                    if (w in title) score += 3
                    else if (w in hay) score += 1
                }
                t to score
            }
            .filter { it.second > 1 }
            .sortedByDescending { it.second }
            .take(limit).map { it.first }.toList()
    }

    private fun line(t: Tool) =
        (if (t.kind == "action") "action ${t.id} ${t.desc}" else "${t.id} (${t.kind}) ${t.title}: ${t.desc}").take(220)

    /** Goes into the agent's prompt: the tools that fit this message, and how to reach the rest. */
    fun promptBlock(message: String): String {
        val picked = search(message, 12, actions = false)
        return buildString {
            appendLine()
            appendLine("ALL OF ATLAS: you have $count tools and actions, not just the list above. Use any tool with")
            appendLine("use_tool {id, request} (a calculator also takes args with its inputs). Search the rest with find_tool {query}.")
            appendLine("Prefer a matching tool over answering from scratch when it fits.")
            appendLine("YOUR OWN PARTS: \"your PC\", \"Atlas's PC\" or \"your computer\" means your own Linux desktop computer inside Atlas (the distro set up on Atlas's PC), never the user's computer.")
            appendLine("It is yours to use freely: pc_status to see it, pc_command to run commands on it (files, installs, downloads, scripts), use_pc to work on its screen (browse the web, use apps), pc_start / pc_stop to turn it on or off. Use it whenever a task is easier on a real computer.")
            appendLine("Your wonders (future simulator, council, doorway, soul, travel, company, show, inventions and the rest) run with the wonder action, {\"say\": their chat words}.")
            appendLine("Never say what is installed or running on it from memory: check with pc_status or a read-only pc_command (ls, df, ps), or say plainly that you haven't checked. run_command is the separate Atlas Terminal, not your PC.")
            appendLine("\"Updates\" on its own means new Atlas builds (the Updates screen), not Linux packages; talk about Linux packages only when they say Linux, packages or apk.")
            appendLine("Never state a fact about their phone, files or accounts that a tool didn't just show you.")
            appendLine("Say each thing once: never repeat a list or a paragraph in the same reply. Number lists as 1. 2. 3., never with emoji numbers.")
            if (com.nizam.app.ui.nav.OneAtlas.SINGLE) appendLine(screenNote(message).lines().take(1).joinToString())
            if (picked.isNotEmpty()) {
                appendLine("Tools that fit this message:")
                picked.forEach { appendLine(line(it)) }
            }
        }
    }

    fun find(query: String): String {
        val hits = search(query, 15)
        val screens = runCatching { ScreenMap.search(query, 5) }.getOrDefault(emptyList())
        val shown = if (screens.isEmpty()) "" else "\nScreens you can show with [open:ID]: " + screens.joinToString("; ") { "${it.entry.route} (${it.entry.title})" }
        return if (hits.isEmpty() && screens.isEmpty()) "No tool matched \"$query\". Try other words."
        else "Tools for \"$query\" (use_tool {id, request}; actions are called directly):\n" + hits.joinToString("\n") { line(it) } + shown
    }

    /** A character answers as itself. */
    suspend fun talk(c: AppContainer, s: ChatSpec, request: String, args: JSONObject): Actions.Result {
        val given = args.optJSONObject("args") ?: JSONObject()
        val setup = s.setup.associate { f -> f.key to given.optString(f.key).ifBlank { f.default } }
        if (request.isBlank()) return Actions.Result(false, "Tell ${s.title} what to say to it.")
        val out = com.nizam.app.feature.omni.O.ai(c.appContext, request, s.persona(setup), 900, s.web)
        return Actions.Result(out.isNotBlank(), "${s.title} says: ${out.take(1800)}")
    }

    /** A calculator works it out on the phone. Inputs come from args, or are read out of the request. */
    suspend fun calc(c: AppContainer, s: CalcSpec, request: String, args: JSONObject): Actions.Result {
        var given = args.optJSONObject("args") ?: JSONObject()
        if (s.inputs.none { given.has(it.key) } && request.isNotBlank()) {
            val ask = "Fill these calculator inputs from the user's words. Reply with JSON only, keys exactly as given, " +
                "plain numbers (no units).\nInputs: " + s.inputs.joinToString("; ") { f ->
                    "${f.key} = ${f.label}" + if (f.kind == K.CHOICE) " (one of ${f.options.joinToString("/")})" else ""
                } + "\nUser: $request"
            given = runCatching {
                JSONObject(com.nizam.app.net.Ai.cleanJson(
                    com.nizam.app.net.Ai.generate(c.settingsRepository, ask, maxOutputTokens = 300)))
            }.getOrDefault(JSONObject())
        }
        val vars = s.inputs.associate { f ->
            val raw = given.optString(f.key).ifBlank { f.default }
            f.key.lowercase() to (if (f.kind == K.CHOICE) f.options.indexOfFirst { it.equals(raw, true) }.coerceAtLeast(0).toDouble()
            else runCatching { com.nizam.app.feature.brain2.Calc.eval(raw) }.getOrDefault(0.0))
        }
        val used = s.inputs.joinToString(", ") { f -> "${f.label} ${given.optString(f.key).ifBlank { f.default }}" }
        val res = s.outputs.joinToString("; ") { (label, expr) ->
            label + " = " + runCatching { com.nizam.app.feature.brain2.Calc.fmt(com.nizam.app.feature.brain2.Calc.eval(expr, vars)) }.getOrElse { "?" }
        }
        return Actions.Result(true, "${s.title} with $used: $res [open:nx/${s.id}]")
    }

    private val OPEN = Regex("\\[open:([^\\]]+)]")

    /** Screens a step offered to open, so the chat can show buttons for them. */
    fun opens(text: String): List<String> = OPEN.findAll(text).map { it.groupValues[1] }.distinct().toList()

    fun clean(text: String): String = text.replace(OPEN, "")
        .replace(Regex("(?m)^(\\s*)([0-9])\\uFE0F?\\u20E3\\s*"), "$1$2. ")   // 1️⃣ keycaps become plain "1."
        .replace("\uD83D\uDD1F", "10.").trim()

    /**
     * One plain line for a "What I did" card: no markdown marks, tables read as "Version: Firefox 162.0",
     * and a long report cut at a word with "…" instead of in the middle of a date.
     */
    fun stepLine(text: String, max: Int = 150): String {
        val lines = clean(text).lines().map { it.trim() }.filter { it.isNotEmpty() }
            .filterNot { Regex("^\\|?\\s*:?-{2,}").containsMatchIn(it) }          // table rule rows
            .mapNotNull { l ->
                if (l.startsWith("|")) {
                    val cells = l.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }
                    if (cells.size >= 2 && !cells[0].equals("item", true)) cells[0] + ": " + cells.drop(1).joinToString(", ") else null
                } else l
            }
            .map { it.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^[-*•]\\s+"), "").replace(Regex("\\*\\*|__|`"), "").replace(Regex("\\[(\\d+)]"), "").trim() }
            .filter { it.isNotEmpty() }
        val joined = lines.joinToString(". ") { it.trimEnd('.', ':') }.replace(Regex("\\s+"), " ")
        if (joined.length <= max) return joined
        val cut = joined.take(max).substringBeforeLast(' ').trimEnd(',', ';', ':', '.', '(')
        return "$cut…"
    }

    fun titleFor(route: String): String =
        (tools.firstOrNull { it.id == route.removePrefix("nx/") && it.kind != "action" } ?: tools.firstOrNull { it.id == route && it.kind == "screen" })?.title ?: "Open"
}
