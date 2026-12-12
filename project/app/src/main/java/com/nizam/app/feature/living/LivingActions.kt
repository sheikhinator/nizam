package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetStore
import org.json.JSONObject
import java.io.File

/** What Atlas can do with its new powers, as actions the agent picks for itself. */
object LivingActions {
    private val NAMES = setOf("web_agent", "web_swarm", "browser_open", "browser_addon", "download", "downloads_list", "file_to_phone", "scan_file",
        "watch", "unwatch", "watches", "research_deep", "team", "minds_round", "connect_mcp", "connect_api", "api_op", "engine", "linux",
        "private_route", "apk_digest", "app_library", "app_install", "app_open", "app_inspired", "export_apk", "studio_make", "studio_run",
        "studio_fix", "studio_undo", "studio_list", "browser_version", "app_update", "brain_recall", "learning_report", "site_skills", "advice_score", "set_goal")
    fun handles(a: String) = a in NAMES

    val CATALOGUE = """Atlas's own powers (hidden; use them yourself whenever they help):
        web_agent      {goal, url?}   use Atlas's own browser by itself: search, read, tap, type, scroll, download. Stops for sign-ins, human checks, payments
        web_swarm      {goal, parts[]}  several browser tabs work on parts of a web job at once
        browser_open   {url}          open a page in Atlas's browser and show it live in chat
        browser_addon  {url}          add a Firefox add-on to Atlas's browser (asks the user first)
        download       {url? | query, type? (book|pdf|table|slides|audio|video), wifi_only?}  free, legal files only; scanned before opening
        downloads_list {}             what's downloading and done
        file_to_phone  {name}         copy a downloaded file to the phone's Downloads folder
        scan_file      {name|path, deep?}  check a file with Atlas's antivirus (deep = ClamAV)
        watch          {kind: page|search|expect, what, url?, every_hours?, by? (YYYY-MM-DD for expect)}  keep an eye on something; speaks only on real changes
        unwatch        {words}   ·   watches {}
        research_deep  {question, background?}  many sources, every claim with its source; background = quick answer now, better one later
        team           {goal, style? (debate|lead|split|redblue|panel)}  the HQ team of mixed AI minds, for big jobs
        minds_round    {question}     ask several different AIs at once and merge their answers (for hard or disputed questions)
        connect_mcp    {name, url, token?}   ·   connect_api {name, openapi_url, auth? (bearer|header)}   ·   api_op {api, op, args, confirmed?}
        engine         {engine?, task, files?[]}  Atlas's Linux engines: ${Engines.ALL.joinToString(", ") { it.id }}
        linux          {cmd}          run a command on Atlas's own Linux computer
        private_route  {on, bridges?} Atlas's private route (Tor) for its browsing, downloads and research
        apk_digest     {path, deep?}  take an APK into the App library (scan, read, learn)
        app_library {}  ·  app_install {app} (asks first)  ·  app_open {app}  ·  app_inspired {of, wishes?} Atlas's OWN app inspired by one (never copies)
        export_apk     {module, name?} package an app Atlas made as a signed APK
        studio_make {idea, kind? (web|android|script|bot|native|windows)}  ·  studio_run {name, args?}  ·  studio_fix {name, problem}  ·  studio_undo {name}  ·  studio_list {}
        browser_version {}            which Firefox engine Atlas's own browser runs. It updates only when Atlas itself updates
        app_update     {app}          an app on the user's PHONE (Firefox, WhatsApp…): says the installed version and opens its Play Store page for the user to tap Update.
                       Atlas can't update phone apps itself. NEVER use linux or package managers for phone apps, and don't suggest switching browsers unasked
        brain_recall {question}  ·  learning_report {}  ·  site_skills {}  ·  advice_score {}  ·  set_goal {goal}"""

    private fun file(c: Context, s: String): File? {
        if (s.isBlank()) return null
        File(s).takeIf { it.isAbsolute && it.exists() }?.let { return it }
        return Downloads.dir(c).listFiles().orEmpty().firstOrNull { it.name.equals(s, true) } ?: Downloads.dir(c).listFiles().orEmpty().firstOrNull { it.name.contains(s, true) }
    }

    fun browserVersion(): String = runCatching {
        "Atlas's own browser runs the Firefox engine ${org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION}. It updates when Atlas gets a new build, so there's nothing to install separately."
    }.getOrDefault("Atlas's browser engine isn't on this build.")

    /** A phone app's installed version, and its Play Store page opened so the user can tap Update. */
    fun appUpdate(c: Context, name: String): Pair<Boolean, String> {
        val pm = c.packageManager
        val want = name.trim().lowercase()
        val known = mapOf("firefox" to "org.mozilla.firefox", "chrome" to "com.android.chrome", "whatsapp" to "com.whatsapp", "edge" to "com.microsoft.emmx")
        val pkg = known[want] ?: runCatching {
            pm.getInstalledApplications(0).firstOrNull { pm.getApplicationLabel(it).toString().lowercase() == want }?.packageName
        }.getOrNull() ?: want.takeIf { it.contains('.') }
            ?: return false to "I couldn't find an app called $name on this phone."
        val version = runCatching { pm.getPackageInfo(pkg, 0).versionName }.getOrNull()
        val opened = runCatching {
            c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pkg")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }.getOrElse {
            runCatching { c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
        }
        val have = if (version != null) "You have version $version installed." else "It isn't installed on this phone."
        return true to (have + if (opened) " I opened its Play Store page: tap Update there if it shows one. Android only lets you install app updates yourself." else " The Play Store didn't open.")
    }

    suspend fun run(container: AppContainer, action: String, args: JSONObject): Pair<Boolean, String> {
        val c = container.appContext
        return when (action) {
            "web_agent" -> WebAgent.run(container, args.optString("goal"), args.optString("url")).let { o ->
                o.ok to (o.text + if (o.files.isNotEmpty()) "\nSaved: " + o.files.joinToString { File(it).name } + " [open:living/downloads]" else "") }
            "web_swarm" -> {
                val parts = args.optJSONArray("parts")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                if (parts.isEmpty()) false to "Name the parts to split the job into." else true to WebAgent.swarm(container, args.optString("goal"), parts)
            }
            "browser_open" -> if (Gecko.open(c, args.optString("url"))) true to "Opened. [open:living/browser]" else false to "Atlas's browser couldn't open that (or the shield blocked it)."
            "browser_addon" -> { LivingHooks.ask(c, "addon", args, "Add the Firefox add-on at ${args.optString("url")} to Atlas's browser?"); true to "Asked the user to confirm the add-on." }
            "download" -> {
                val url = args.optString("url").ifBlank {
                    val found = Downloads.findPublic(args.optString("query"), args.optString("type")) ?: return false to "I couldn't find a free, legal copy of \"${args.optString("query")}\"."
                    found.first
                }
                val j = Downloads.fetch(c, url, wifiOnly = args.optBoolean("wifi_only"))
                when (j.state) {
                    "done" -> true to "Downloaded ${j.name} (${j.kind}). It passed the antivirus check. [open:living/downloads]"
                    "blocked" -> false to j.note
                    "waiting" -> true to j.note
                    else -> false to "The download failed: ${j.note}"
                }
            }
            "downloads_list" -> true to Downloads.summary() + " [open:living/downloads]"
            "file_to_phone" -> file(c, args.optString("name"))?.let { f -> if (Downloads.toPhone(c, f)) true to "Copied ${f.name} to Downloads/Atlas." else false to "Android didn't allow the copy." } ?: (false to "No such download.")
            "scan_file" -> file(c, args.optString("name").ifBlank { args.optString("path") })?.let { f ->
                val v = Shield.check(c, f)
                val deep = if (args.optBoolean("deep") && v.safe) " " + Shield.deep(c, f) else ""
                true to (if (v.safe) "${f.name}: ${v.why}." else "${f.name} was blocked: ${v.why}.") + deep
            } ?: (false to "I can't find that file.")
            "watch" -> {
                val kind = args.optString("kind").ifBlank { if (args.optString("url").isNotBlank()) "page" else "search" }
                val by = args.optString("by").takeIf { it.isNotBlank() }?.let { runCatching { java.time.LocalDate.parse(it).atTime(20, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
                Watchers.add(c, kind, args.optString("what"), args.optString("url"), args.optInt("every_hours", 6), by)
                true to "Watching: ${args.optString("what")}. I'll only speak up when something changes that matters."
            }
            "unwatch" -> Watchers.remove(c, args.optString("words")).let { n -> true to if (n > 0) "Stopped $n watch${if (n > 1) "es" else ""}." else "Nothing matched." }
            "watches" -> true to Watchers.list(c)
            "research_deep" -> if (args.optBoolean("background")) {
                Research.slowTrack(container, args.optString("question"), args.optString("quick"))
                true to "Researching it properly in the background; I'll post if it changes the answer."
            } else Research.deep(container, args.optString("question")).let { r -> true to r.text.take(6000) }
            "team" -> true to Team.call(container, args.optString("goal"), args.optString("style"))
            "minds_round" -> true to Team.round(container, args.optString("question"))
            "connect_mcp" -> true to Connector.addMcp(c, args.optString("name"), args.optString("url"), args.optString("token"))
            "connect_api" -> true to Connector.importOpenApi(c, args.optString("name"), args.optString("openapi_url"), args.optString("auth", "bearer"))
            "api_op" -> {
                val a = args.optJSONObject("args") ?: JSONObject()
                if (!args.optBoolean("confirmed")) {
                    val r = Connector.call(c, args.optString("api"), args.optString("op"), a, false)
                    if (r.second.startsWith("That would change")) { LivingHooks.ask(c, "api_op", args, r.second.substringBefore(". Ask") + ". Should I do it?"); true to "Asked the user first." } else r
                } else false to "Changes wait for the user's own yes in chat."
            }
            "engine" -> {
                val files = args.optJSONArray("files")?.let { a -> (0 until a.length()).mapNotNull { file(c, a.optString(it)) } }.orEmpty()
                Engines.run(container, args.optString("engine"), args.optString("task"), files).let { d ->
                    d.ok to (d.text + if (d.files.isNotEmpty()) "\nMade: " + d.files.joinToString { it.name } else "") }
            }
            "linux" -> Engines.shell(c, args.optString("cmd"), 300).let { r -> (r.code == 0) to r.out.takeLast(3000).ifBlank { "Done." } }
            "private_route" -> true to if (args.optBoolean("on", true)) NetRoute.on(c, args.optBoolean("bridges")) else NetRoute.off(c)
            "apk_digest" -> true to AppLibrary.digest(container, args.optString("path").ifBlank { file(c, args.optString("name"))?.path.orEmpty() }, args.optBoolean("deep"))
            "app_library" -> true to AppLibrary.summary(c) + " [open:living/library]"
            "app_install" -> AppLibrary.get(c, args.optString("app"))?.let { e ->
                LivingHooks.ask(c, "app_install", JSONObject().put("app", e.pkg), "Install ${e.label} on your phone? Android will ask you once more."); true to "Asked the user first."
            } ?: (false to "That app isn't in the library.")
            "app_open" -> AppLibrary.get(c, args.optString("app"))?.let { e -> if (AppLibrary.launch(c, e.pkg)) true to "Opened ${e.label}." else false to "${e.label} isn't installed yet." } ?: (false to "That app isn't in the library.")
            "app_inspired" -> true to AppLibrary.inspired(container, args.optString("of"), args.optString("wishes"))
            "export_apk" -> true to AppLibrary.exportApk(container, args.optString("module"), args.optString("name"))
            "studio_make" -> true to Studio.make(container, args.optString("idea"), args.optString("kind"))
            "studio_run" -> true to Studio.run(c, args.optString("name"), args.optString("args"))
            "studio_fix" -> true to Studio.fix(container, args.optString("name"), args.optString("problem"))
            "studio_undo" -> true to Studio.undo(c, args.optString("name"))
            "studio_list" -> true to Studio.list(c)
            "browser_version" -> true to browserVersion()
            "app_update" -> appUpdate(c, args.optString("app"))
            "brain_recall" -> true to Living.recall(c, args.optString("question"), 3000).ifBlank { "Nothing linked to that yet." }
            "learning_report" -> true to Study.report(c)
            "site_skills" -> true to SiteSkills.list(c)
            "advice_score" -> true to Growth.adviceScore(c)
            "set_goal" -> { Growth.goal(c, args.optString("goal")); true to "Noted as a goal: ${args.optString("goal")}." }
            else -> false to "Unknown action."
        }.also { (ok, text) -> if (!ok) { Growth.gap(c, "$action: ${args.toString().take(120)}", text.take(120)); Vault.of(c).log("fail", "$action: ${text.take(160)}") } }
    }
}

/** Things that wait for the user's yes in chat, and the chat hooks of the living brain. */
object LivingHooks {
    private fun p(c: Context) = c.getSharedPreferences("living_hooks", 0)

    fun ask(c: Context, kind: String, args: JSONObject, question: String) {
        p(c).edit().putString("pending", JSONObject().put("kind", kind).put("args", args).put("at", System.currentTimeMillis()).toString()).apply()
        DuetStore.load(c)
        DuetStore.post(DuetStore.MAIN, question, chips = listOf("Yes, do it", "Not now"))
    }

    private val KEY = Regex("^\\s*key for ([\\w .-]{1,40}?)\\s*:\\s*(\\S{8,})\\s*$", RegexOption.IGNORE_CASE)
    fun isApiKey(text: String) = KEY.matches(text)
    /** A key for a connected API goes into the lockbox, never into the chat or memory. */
    fun saveKey(c: Context, text: String): String {
        val m = KEY.find(text) ?: return "That didn't look like a key."
        val name = m.groupValues[1].trim()
        val api = Connector.apis(c).firstOrNull { it.name.equals(name, true) }?.name ?: name
        Lockbox.put(c, "api:$api", m.groupValues[2])
        return "Got it. The key for $api is locked away on this phone and kept out of the chat."
    }

    private val YES = Regex("^(yes|yes,? do it|do it|go ahead|haan|han|ok do it|install it|add it)[.! ]*$", RegexOption.IGNORE_CASE)

    /** Handles the user's answer to a waiting yes, an APK sent in chat, or a brain proposal. True when handled. */
    suspend fun onUser(container: AppContainer, channel: String, text: String): Boolean {
        val c = container.appContext
        val raw = p(c).getString("pending", null)
        if (raw == null) {
            if (Growth.answer(c, text)) { DuetStore.post(channel, if (text.trim().equals("use it", true)) "Done, I'll work that way from now on." else "Okay, I'll leave it."); return true }
            return false
        }
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        if (System.currentTimeMillis() - j.optLong("at") > 30 * 60_000L) { p(c).edit().remove("pending").apply(); return false }
        val t = text.trim()
        val no = t.equals("not now", true) || t.equals("no", true)
        if (!YES.matches(t) && !no) return false
        p(c).edit().remove("pending").apply()
        if (no) { DuetStore.post(channel, "Okay, I won't."); return true }
        val args = j.optJSONObject("args") ?: JSONObject()
        val out = when (j.optString("kind")) {
            "addon" -> Gecko.installAddon(c, args.optString("url"))
            "app_install" -> AppLibrary.get(c, args.optString("app"))?.let { AppLibrary.install(c, it) } ?: "That app isn't in the library any more."
            "api_op" -> Connector.call(c, args.optString("api"), args.optString("op"), args.optJSONObject("args") ?: JSONObject(), true).second
            else -> "Done."
        }
        DuetStore.post(channel, out)
        return true
    }

    /** APKs sent in chat go straight to the APK digestor. True when every file was an APK. */
    suspend fun onFiles(container: AppContainer, channel: String, files: List<com.nizam.app.feature.attach.Attachment>): Boolean {
        val apks = files.filter { it.name.endsWith(".apk", true) }
        if (apks.isEmpty()) return false
        apks.forEach { a -> DuetStore.post(channel, AppLibrary.digest(container, a.file.path, deep = false)) }
        return apks.size == files.size
    }
}
