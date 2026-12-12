package com.nizam.app.feature.duet

import com.nizam.app.ui.nav.OneAtlas
import com.nizam.app.ui.nav.Routes

/**
 * One map from what people say to the Atlas screen they mean.
 *
 * Before this, a request found its screen by loose substring matching, so "api keys" matched
 * "Keystone finder" (keys-tone) and the API key page wasn't in the list at all. Now every screen
 * Atlas has is one entry here, with the names people actually use for it, and matching is by
 * whole words only (with plurals folded: keys = key). An exact name wins outright. Every place
 * that turns words into a screen goes through this: the chat, the [open:] tags the model writes,
 * the next-step buttons, use_tool and the find sheet.
 */
object ScreenMap {

    data class Entry(val route: String, val title: String, val names: List<List<String>>, val titleWords: Set<String>, val words: Set<String>, val core: Boolean, val about: String = "")
    data class Hit(val entry: Entry, val score: Int, val exact: Boolean, val covered: Int)

    // ── words ──────────────────────────────────────────────────────────────────

    private val KEEP = setOf("news", "status", "gas", "bus", "yes", "series", "species", "analysis", "physics", "maths", "this",
        "his", "its", "ios", "plus", "focus", "bonus", "census", "atlas", "us", "is", "was", "has", "does", "less", "glass", "class", "boss", "loss")

    /** Folds plurals so "keys" and "key", "notes" and "note" are the same word. */
    fun stem(w: String): String {
        if (w in KEEP || w.length <= 3) return w
        return when {
            w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "y"
            w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes") -> w.dropLast(2)
            w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is") -> w.dropLast(1)
            else -> w
        }
    }

    fun tokens(s: String): List<String> =
        s.lowercase().replace("&", " and ").replace("'", "").split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }.map { stem(it) }

    /** Words that only frame the ask ("show me my", "open the … page"), never what's asked for. */
    private val FRAME = setOf("show", "open", "see", "view", "display", "go", "goto", "take", "bring", "pull", "up", "me", "my", "mine",
        "the", "a", "an", "to", "of", "for", "in", "on", "at", "please", "pls", "plz", "can", "could", "you", "u", "i", "want", "wanna",
        "need", "let", "lets", "where", "wheres", "is", "are", "page", "screen", "tab", "section", "tool", "app", "atlas", "now", "just", "quick",
        "quickly", "dikhao", "dikha", "kholo", "khol", "mera", "meri", "mere", "de", "dein", "and", "with", "here", "there",
        "get", "find", "launch", "start")

    private fun content(s: String) = tokens(s).filter { it !in FRAME && it.length >= 2 }

    // ── the catalogue ──────────────────────────────────────────────────────────

    /** The screens people ask for most, with the plain names they use. These win over everything else. */
    private val CORE: List<Triple<String, String, String>> = listOf(
        Triple(Routes.KEYS, "AI key", "api key|api keys|ai key|ai keys|key|keys|my key|add key|add a key|add api key|change key|change api key|new key|gemini key|groq key|openrouter key|openai key|claude key|anthropic key|deepseek key|mistral key|tmdb key|api|token|tokens|provider|providers|ai provider|ai providers|ai settings|model key|switch provider"),
        Triple(Routes.MODELS, "Offline models", "offline model|offline models|local model|local models|download model|download a model|offline ai|local ai|llm|on device ai"),
        Triple(Routes.SETTINGS, "Settings", "settings|setting|app settings|preferences|options|config|configuration"),
        Triple(Routes.APPEARANCE, "Appearance", "appearance|theme|themes|dark mode|light mode|colours|colors|font|font size|look"),
        Triple("duet/settings", "Brief and check-ins", "brief|morning brief|check in|check ins|checkins|notifications|quiet hours|brief time|check in settings"),
        Triple("duet/memory", "What Atlas knows", "memory|my memory|memories|what you know about me|what do you know about me|what you know|forget|knowledge about me"),
        Triple("duet/plugins", "Plugins", "plugins|plugin|connectors|connector|connect apps|connect an app|connected apps|integrations|connect gmail|connect google|connect notion|connect calendar|connect drive"),
        Triple("duet/make", "Make", "make page|things you made|what you made|made for me|my creations|creations|make something"),
        Triple("repos", "Your repos", "repos|repo|my repos|repo library|repository|repositories|github|github repos|repo market|market|marketplace|take in a repo|apps from github|modules from github|open source apps"),
        Triple("atlas/hands", "Hidden hands", "hidden hands|who acted|what acted for me|activity|what did you do|what left my phone|privacy log|agent log|who did what|which ai saw"),
        Triple("atlas/moments", "When the moment comes", "when the moment comes|intentions|remind me when|reminders when|prospective|moments|cues"),
        Triple("atlas/quiet", "Kept quiet", "kept quiet|quiet log|what you didnt tell me|held back|nudges you held|silent"),
        Triple("atlas/values", "Time and what matters", "values|what matters|time vs values|my values|where my time goes|time audit|priorities check"),
        Triple("atlas/twins", "Talking things", "twins|talking things|my things|object twins|my car|my plant|my bike|things that talk"),
        Triple("atlas/lessons", "What Atlas learned", "lessons|mistakes|what you learned|learned from mistakes|corrections"),
        Triple("duet/computers", "Computers", "computers|my computers|my laptop|connect my laptop|connected computers|my devices"),
        Triple("duet/appicon", "App icon", "app icon|icon|icons|change icon|change app icon|home screen icon|launcher icon|logo|app logo|change logo"),
        Triple("duet/tasks", "Tasks", "tasks|task|my tasks|todo|todos|to do|to dos|to do list|todo list|task list|tasks page"),
        Triple(Routes.TODAY, "Today", "today|my day|dashboard|overview|home|day view|todays plan"),
        Triple(Routes.FINANCE, "Money", "money|finance|finances|spending|spend|expenses|expense|budget|budgets|transactions|transaction|balance|accounts|income"),
        Triple(Routes.PRAYER, "Prayer", "prayer|prayers|prayer times|prayer time|namaz|salah|salat|azan|adhan|qibla"),
        Triple(Routes.QURAN, "Quran", "quran|quran pak|surah|ayah|tilawat"),
        Triple(Routes.HADITH, "Hadith", "hadith|hadees|ahadith"),
        Triple(Routes.DUAS, "Duas", "dua|duas|supplication|supplications"),
        Triple(Routes.ISLAMICCAL, "Islamic calendar", "islamic calendar|hijri|hijri date|islamic date|ramadan"),
        Triple(Routes.MASJIDS, "Masjids", "masjid|masjids|mosque|mosques|nearby mosque"),
        Triple(Routes.NOTES, "Notes", "notes|note|my notes|notebook"),
        Triple(Routes.DIARY, "Diary", "diary|journal|journaling|my diary"),
        Triple(Routes.HABITS, "Habits", "habits|habit|habit tracker|streaks|streak"),
        Triple(Routes.MISSIONS, "Missions", "missions|mission|goals|goal"),
        Triple(Routes.GYM, "Gym", "gym|workout|workouts|exercise|training|fitness"),
        Triple(Routes.DIET, "Diet", "diet|food|calories|calorie|meals|meal|nutrition|macros"),
        Triple(Routes.WEATHER, "Weather", "weather|forecast|temperature|rain"),
        Triple(Routes.MAPS, "Maps", "map|maps|directions|navigate|navigation|traffic|places"),
        Triple(Routes.TIMER, "Timer", "timer|timers|stopwatch|countdown|alarm"),
        Triple(Routes.NEWS, "News", "news|headlines|latest news"),
        Triple(Routes.MUSIC, "Music", "music|songs|song|player|playlist"),
        Triple(Routes.PODCASTS, "Podcasts", "podcast|podcasts"),
        Triple(Routes.IPTV, "Live TV", "tv|live tv|iptv|channels"),
        Triple(Routes.CINEMA, "Cinema", "cinema|movies|movie|films|film|watch something"),
        Triple(Routes.SECURITY, "Privacy and security", "privacy|security|app lock|lock|privacy and security|pin lock|fingerprint"),
        Triple(Routes.PASSWORDS, "Passwords", "passwords|password|password manager|logins"),
        Triple(Routes.VAULT, "Vault", "vault|private vault|secret vault|hidden files"),
        Triple(Routes.SUBSCRIPTIONS, "Subscriptions", "subscriptions|subscription|recurring payments"),
        Triple(Routes.DEBTS, "Debts", "debts|debt|loans|loan|who owes me|what i owe|udhaar"),
        Triple(Routes.SPLITS, "Splits", "split|splits|split bill|split the bill|shared expenses"),
        Triple(Routes.RATES, "Rates", "rates|exchange rate|exchange rates|currency|dollar rate|gold rate|conversion"),
        Triple(Routes.COMMITTEES, "Committees", "committee|committees|bc|kameti"),
        Triple(Routes.RECEIPTS, "Receipts", "receipts|receipt"),
        Triple(Routes.BILLSCAN, "Bill scan", "bill scan|scan bill|scan a bill|bills|electricity bill"),
        Triple(Routes.PRICEWATCH, "Price watch", "price watch|price alert|price alerts|price tracker"),
        Triple(Routes.MEDICINES, "Medicines", "medicines|medicine|meds|pills|medication"),
        Triple(Routes.EMERGENCY, "Emergency", "emergency|sos|emergency contacts"),
        Triple(Routes.DOCEXPIRY, "Document expiry", "document expiry|documents|doc expiry|expiry dates|passport expiry|id expiry"),
        Triple(Routes.VEHICLE, "Vehicle", "vehicle|car|bike|fuel|petrol|mileage|service log"),
        Triple(Routes.PETS, "Pets", "pets|pet care|my pet"),
        Triple(Routes.COMPANION, "Companion", "companion|buddy|creature"),
        Triple(Routes.INVENTORY, "Inventory", "inventory|stock|my stuff|things i own"),
        Triple(Routes.TRAVELPLAN, "Travel plan", "travel|trip|trips|travel plan|itinerary"),
        Triple(Routes.LOADSHEDDING, "Load shedding", "load shedding|loadshedding|power cuts|electricity schedule"),
        Triple(Routes.FREETIMES, "Free times", "free time|free times|when am i free|free slots|calendar|schedule"),
        Triple(Routes.MEETING, "Meeting", "meeting|meetings|meeting notes"),
        Triple(Routes.LIBRARY, "Library", "library|books|book|reading"),
        Triple(Routes.COURSES, "Courses", "courses|course|classes"),
        Triple(Routes.LEARNING, "Learning", "learning|learn|study|flashcards"),
        Triple(Routes.LANGUAGE, "Language", "language|languages|learn a language|vocabulary"),
        Triple(Routes.SCAN, "Scanner", "scanner|scan|document scanner|ocr|scan text"),
        Triple(Routes.QRSTUDIO, "QR studio", "qr|qr code|qr codes|barcode"),
        Triple(Routes.CALC, "Calculator", "calculator|calc|calculate"),
        Triple(Routes.BROWSER, "Browser", "browser|web browser|internet"),
        Triple(Routes.SEARCH, "Search", "search|search atlas"),
        Triple(Routes.COUNCIL, "Council", "council|advisors|advisers"),
        Triple(Routes.PROFILE, "Profile", "profile|my profile|about me"),
        Triple(Routes.ACTIVITY, "Activity", "activity|screen time|usage"),
        Triple(Routes.CAPTURE, "Capture", "capture|quick capture|inbox"),
        Triple(Routes.VOICE_JOURNAL, "Voice journal", "voice journal|voice notes|voice note"),
        Triple(Routes.CALM, "Mind", "calm|meditate|meditation|breathe|breathing|relax|sleep sounds"),
        Triple(Routes.WHEREIS, "Find my things", "where did i put|lost item|lost items|where are my things|find my things"),
        Triple(Routes.QUOTES, "Quotes", "quotes|quote|quote of the day"),
        Triple(Routes.PLAYGROUND, "Playground", "playground|mcp playground|test a tool"),
        Triple(Routes.APPSTORE, "App store", "app store|appstore|install apps"),
        Triple(Routes.MODULES, "All of Atlas", "all of atlas|everything|all tools|tools list|all features|features|modules")
    )

    /** Screens that are open to the model but never shown as a match: hidden pages and pages merged into others. */
    private val HIDDEN = setOf("hv", Routes.DUET, Routes.ASK, Routes.ASSISTANT, Routes.AGENT)

    private fun entry(route: String, title: String, names: List<String>, words: String, core: Boolean, about: String) = Entry(
        route, title, names.map { content(it) }.filter { it.isNotEmpty() }.distinct(),
        tokens(title).toSet(), tokens(words).toSet(), core, about)

    val entries: List<Entry> by lazy { build() }
    private val byRoute: Map<String, Entry> by lazy { entries.associateBy { it.route } }

    private fun build(): List<Entry> {
        val out = LinkedHashMap<String, Entry>()
        fun add(route0: String, title: String, names: List<String>, words: String, core: Boolean = false, about: String = "") {
            val route = OneAtlas.resolve(route0)
            if (route.isBlank() || route in HIDDEN || route.contains('{')) return
            val new = entry(route, title, names + title, words, core, about)
            val old = out[route]
            out[route] = if (old == null) new else old.copy(
                names = (old.names + new.names).distinct(),
                words = old.words + new.words + new.titleWords,
                core = old.core || core, about = old.about.ifBlank { about })
        }
        CORE.forEach { (r, t, n) -> add(r, t, n.split('|'), "", core = true) }
        runCatching { com.nizam.app.ui.screens.search.DESTINATIONS.forEach { d -> add(d.route, d.name, listOf(d.name), d.words) } }
        runCatching { com.nizam.app.ui.screens.hubs.HubRegistry.all.forEach { f -> add(f.route, f.title, listOf(f.title), f.blurb + " " + f.words, about = f.blurb) } }
        runCatching {
            com.nizam.app.feature.nx.Nx.all.forEach { s ->
                if (s is com.nizam.app.feature.nx.LogSpec && s.sealed) return@forEach
                add(com.nizam.app.feature.nx.Nx.route(s.id), s.title, listOf(s.title, s.id.replace('_', ' ')), s.blurb + " " + s.words, about = s.blurb)
            }
        }
        runCatching { com.nizam.app.feature.future.Powers.ALL.forEach { p -> add("power/${p.id}", p.name, listOf(p.name), p.blurb + " " + p.words, about = p.blurb) } }
        return out.values.toList()
    }

    // ── matching ───────────────────────────────────────────────────────────────

    private fun containsRun(hay: List<String>, run: List<String>): Boolean {
        if (run.isEmpty() || run.size > hay.size) return false
        for (i in 0..hay.size - run.size) if (hay.subList(i, i + run.size) == run) return true
        return false
    }

    private fun score(e: Entry, q: List<String>, qset: Set<String>, typing: String?): Hit? {
        var exact = false
        var phrase = 0
        e.names.forEach { n ->
            if (n == q) exact = true
            else if (n.size >= 1 && containsRun(q, n)) phrase = maxOf(phrase, n.size)
        }
        val nameWords = e.names.flatten().toSet()
        var s = 0
        var covered = 0
        qset.forEach { w ->
            // while typing in the find sheet, the word being typed may be the start of a word ("pass" for passwords)
            val part = typing != null && w == typing
            val inName = w in nameWords || w in e.titleWords || (part && (nameWords.any { it.startsWith(w) } || e.titleWords.any { it.startsWith(w) }))
            val inWords = w in e.words || (part && e.words.any { it.startsWith(w) })
            if (inName) s += 3 else if (inWords) s += 1
            if (inName || inWords) covered++
        }
        if (covered == 0 && !exact) return null
        s += phrase * 8
        if (exact) s += 100
        if (e.core) s += 2
        return Hit(e, s, exact, covered)
    }

    /** Screens that fit the words, best first. Whole words only, so "keys" never finds "Keystone". */
    fun search(text: String, limit: Int = 12, typing: Boolean = false): List<Hit> {
        val q = content(text)
        if (q.isEmpty()) return emptyList()
        val qset = q.toSet()
        val part = if (typing && !text.endsWith(" ")) text.lowercase().split(Regex("[^a-z0-9]+")).lastOrNull { it.isNotBlank() }?.takeIf { it.length >= 2 }?.let { stem(it) } else null
        return entries.mapNotNull { score(it, q, qset, part) }
            .filter { it.exact || it.score >= 3 }
            .sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.entry.core }.thenBy { it.entry.title.length })
            .take(limit)
    }

    /** The one screen the words name, or null when it isn't clear. */
    fun best(text: String): Entry? {
        val hits = search(text, 2)
        val top = hits.firstOrNull() ?: return null
        if (top.exact) return top.entry
        val q = content(text).toSet()
        val second = hits.getOrNull(1)
        val clear = top.covered == q.size && (second == null || top.score > second.score)
        return if (clear) top.entry else null
    }

    private val QUESTION = setOf("why", "how", "when", "who", "which", "whats", "what", "explain", "fix", "help", "wrong", "error",
        "should", "does", "did", "will", "would", "kya", "kaise", "kyun", "kab")
    private val ACT = setOf("add", "make", "create", "write", "set", "remind", "delete", "remove", "send", "call", "buy", "log",
        "record", "plan", "change", "update", "edit", "turn", "enable", "disable", "book", "pay", "move", "rename", "save")

    /**
     * When a short message only names a screen ("api keys", "show my money", "open notes"), the chat
     * shows that screen straight away and doesn't ask the model, which could only guess at it.
     * A question or an ask to do something still goes to the model.
     */
    fun direct(text: String): Entry? {
        val raw = text.trim().trimEnd('?', '!', '.')
        val all = tokens(raw)
        if (all.isEmpty() || all.size > 6) return null
        if (all.any { it in QUESTION || it in ACT }) return null
        val q = content(raw)
        if (q.isEmpty() || q.size > 4) return null
        val hit = search(raw, 2).firstOrNull() ?: return null
        // only when the words are one of the screen's own names
        return if (hit.exact) hit.entry else null
    }

    /** A route Atlas can draw. */
    fun known(route: String): Boolean {
        val r = route.substringBefore('?')
        if (r in byRoute) return true
        if (r.startsWith("duet/task/") || r == "tasks/habits") return true
        if (r.startsWith("repos/page/") || r.startsWith("repos/open/") || r.startsWith("repos/change/") || r == "repos/takein" || r == "atlas/forget") return true
        if (r == "living/browser" || r == "living/downloads" || r == "living/library" || r == "living/addon") return true
        if (r.startsWith("nx/")) return com.nizam.app.feature.nx.Nx.find(r.removePrefix("nx/")) != null
        if (r.startsWith("power/")) return runCatching { com.nizam.app.feature.future.Powers.ALL.any { it.id == r.removePrefix("power/") } }.getOrDefault(false)
        if (r.startsWith("module/") || r.startsWith("module-settings/") || r.startsWith("hub/")) return r.substringAfter('/').isNotBlank()
        return false
    }

    /** A route the model or a step named, made right: a real route as it is, otherwise the screen its words mean. */
    fun fix(route: String): String? {
        val r = OneAtlas.resolve(route.trim().removePrefix("/"))
        if (r.isBlank()) return null
        if (known(r)) return r
        if (com.nizam.app.feature.nx.Nx.find(r) != null) return com.nizam.app.feature.nx.Nx.route(r)
        return best(r.replace('/', ' ').replace('_', ' ').replace('-', ' '))?.route
    }

    fun title(route: String): String? = byRoute[route.substringBefore('?')]?.title

    /** Ids for the model's prompt: the screens that fit, with the plain list it can always use. */
    fun forPrompt(message: String, limit: Int = 6): List<Entry> = search(message, limit).map { it.entry }
}
