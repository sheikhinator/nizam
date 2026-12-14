package com.nizam.app.feature.wonders

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetBrain
import com.nizam.app.feature.duet.DuetStore
import org.json.JSONObject

/**
 * Every head-turning wonder is reached by just talking to Atlas in the one chat. No new screens:
 * the living pieces (the town, the show, the 3D mind, the interpreter, the car pad) appear inside the chat.
 */
object WonderTalk {
    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private suspend fun busy(channel: String, doing: String, block: suspend () -> String) {
        DuetBrain.setDoing(channel, doing)
        val out = try { block() } finally { DuetBrain.setDoing(channel, null) }
        if (out.isNotBlank()) DuetStore.post(channel, out)
    }

    /** Files he sends with words: "host this" puts a page on his doorway, "restore soul …" brings a soul back. */
    suspend fun onFiles(container: AppContainer, channel: String, text: String, files: List<com.nizam.app.feature.attach.Attachment>): Boolean {
        val c = container.appContext
        val low = text.lowercase()
        if (r("\\b(restore|bring back|load)\\b.*\\bsoul\\b").containsMatchIn(low)) {
            val f = files.firstOrNull { it.name.endsWith(".atlas") } ?: files.first()
            val pass = Regex("([a-z]+(?:-[a-z]+){5})").find(low)?.value
                ?: run { DuetStore.post(channel, "Send the soul file again with its six-word passphrase, like \"restore soul amber-river-…\"."); return true }
            busy(channel, "Waking up from my soul file") { Soul.restore(c, f.file, pass) }
            return true
        }
        if (r("\\bhost (this|it|these)\\b|put (this|it) on (the|my) doorway").containsMatchIn(low)) {
            DuetStore.post(channel, files.joinToString("\n") { Doorway.host(c, it.name, it.file) })
            return true
        }
        return false
    }

    suspend fun onCommand(container: AppContainer, channel: String, raw: String): Boolean {
        val c = container.appContext
        val t = raw.trim().trimEnd('.', '!', '?')
        val low = t.lowercase()
        fun card(title: String, vararg blocks: JSONObject) = WonderStore.card(title, *blocks, channel = channel)
        if (r("^(show|list)? ?(me )?(all )?(your )?(wonders|new powers|crazy features|the 27)$").matches(low)) { menu(channel); return true }

        // ── 1. upgrades itself
        if (r("^(upgrade|fix|improve) yourself\\b").containsMatchIn(low)) { DuetStore.post(channel, Upgrade.selfUpgrade(container, t.substringAfter("yourself", "").trim(' ', ':', ','))); return true }
        if (r("^approve the upgrade$").matches(low)) { DuetStore.post(channel, Upgrade.approve(c)); return true }
        if (r("^drop the upgrade$").matches(low)) { DuetStore.post(channel, Upgrade.drop(c)); return true }
        // ── 2. app factory
        if (r("^(make|build|create) (me )?(an|a) (android )?app\\b").containsMatchIn(low)) { busy(channel, "Building your app on my PC") { Upgrade.factory(container, t.substringAfter("app").trim(' ', ':', ',', '-')) }; return true }
        // ── 3. show me once
        if (r("^watch me( do)?\\b").containsMatchIn(low) && !low.contains("work")) { DuetStore.post(channel, Upgrade.watchMe(c, t.substringAfter("me").removePrefix(" do").trim(' ', ':', ','))); return true }
        if (r("^carry on$|^go on with it$").matches(low) && WonderStore.st(c).optString("paused_skill").isNotBlank()) { busy(channel, "Carrying on") { Upgrade.doLearned(container, "", true) }; return true }
        if (r("^(what have you learned to do|your learned (tasks|skills))$").matches(low)) { DuetStore.post(channel, Upgrade.learned(c)); return true }
        if (r("^do (the learned|what i showed you)[: ]+").containsMatchIn(low)) { busy(channel, "Doing what you showed me") { Upgrade.doLearned(container, t.substringAfter(":", t.split(" ").drop(4).joinToString(" ")).trim()) }; return true }
        // ── 4. brain with no internet
        if (r("(set up|install|build) (your |the )?offline brain").containsMatchIn(low)) { busy(channel, "Setting up my offline brain on my PC") { OfflineBrain.setup(container) }; return true }
        if (r("^(your )?offline brain\\??$").matches(low)) { DuetStore.post(channel, OfflineBrain.status(c)); return true }
        // ── 5. future simulator
        if (r("^(simulate|future|what happens if|play out)[: ]").containsMatchIn(low)) { busy(channel, "Running the futures") { Futures.simulate(container, t.substringAfter(" ").trim(' ', ':')) }; return true }
        // ── 6. the council
        if (r("^(council|ask the council|convene the council)[: ]").containsMatchIn(low)) { busy(channel, "The council is arguing") { Futures.council(container, t.substringAfter(":", t.substringAfter("council")).trim()) }; return true }
        // ── 7 + 20. phone as server, Atlas on any screen
        if (r("^(open|start|turn on) (the |your )?(doorway|server)|^atlas on (any|another|the big|my tv|my laptop) screen|^(phone|your phone) as (a )?server").containsMatchIn(low)) { DuetStore.post(channel, Doorway.start(c)); return true }
        if (r("^(share|send) (the |your )?doorway").containsMatchIn(low)) { DuetStore.post(channel, Doorway.share(c)); return true }
        if (r("^(close|stop|turn off) (the |your )?(doorway|server)").containsMatchIn(low)) { DuetStore.post(channel, Doorway.stop(c)); return true }
        if (r("^(new|change the) doorway address").containsMatchIn(low)) { DuetStore.post(channel, Doorway.newAddress(c)); return true }
        if (r("^(the |your )?doorway\\??$|^hosted pages$").matches(low)) { DuetStore.post(channel, Doorway.status(c) + Doorway.pages(c).let { if (it.isEmpty()) "" else "\n\nPages: " + it.joinToString(", ") }); return true }
        // ── 8. portable soul
        if (r("^(pack|export|save|back ?up) (your |my |the )?soul").containsMatchIn(low)) { busy(channel, "Packing my soul") { Soul.pack(c) }; return true }
        if (r("restore (your |my |the )?soul").containsMatchIn(low)) { DuetStore.post(channel, "Send me the .atlas soul file with its six-word passphrase in the same message, like \"restore soul amber-river-…\"."); return true }
        // ── 9. watch it work
        if (r("^(let me )?watch you work|^show me your (pc|computer|desktop)").containsMatchIn(low)) { busy(channel, "Opening my desktop") { OfflineBrain.watch(container) }; return true }
        // ── 10. walk inside its mind
        if (r("(walk|step|go) inside your mind|your mind in 3d|show me your mind").containsMatchIn(low)) {
            card("Inside my mind", WonderStore.text("Every light is something I carry: memories, opinions, lessons, interests, dreams, missions. The glow in the middle is how I feel right now."), WonderStore.wonder("mind")); return true }
        // ── 11. night lab
        if (r("^(night lab|your lab|lab notes|what did you (test|try) last night)$").matches(low)) { DuetStore.post(channel, Life.labNotes(c).ifBlank { "My lab is empty so far. I run one experiment each night." }); return true }
        if (r("^run (an |the )?experiment( now)?$|^lab now$").matches(low)) { busy(channel, "Running an experiment") { Life.nightLab(container) }; return true }
        // ── 12. interpreter
        if (r("interpreter|translate (for me )?live|urdu.{0,6}chinese|chinese.{0,6}urdu").containsMatchIn(low) && t.length < 60) { Body.interpreterCard(); return true }
        // ── 13. robot car body
        if (r("^(give you a body|robot car|your body|build (you )?a (robot|car))").containsMatchIn(low)) { Body.kit(c); return true }
        if (r("^connect (the |your )?car").containsMatchIn(low)) { busy(channel, "Reaching the car") { Body.connect(c) }; return true }
        r("^car eyes\\s+(https?://\\S+)").find(t)?.let { m -> Body.setEyes(c, m.groupValues[1]); DuetStore.post(channel, "Got it. Those are my eyes now. Say \"car explore\"."); return true }
        if (r("^car explore$|^explore the room$").matches(low)) { DuetStore.post(channel, Body.explore(container)); return true }
        if (r("^car (forward|back|left|right|spin|stop)").containsMatchIn(low)) { busy(channel, "Driving") { Body.move(c, low.removePrefix("car ")) }; return true }
        if (r("^car (remote|pad|controls)$").matches(low)) { card("Drive me", WonderStore.wonder("car")); return true }
        if (r("^stop( the car)?$").matches(low) && Body.paired(c).isNotEmpty()) { DuetStore.post(channel, Body.stop(c)); return true }
        // ── 14. dreams as pictures
        if (r("^(show|draw|paint) (me )?(your |last night'?s )?dreams?( as pictures)?$|^dream gallery$").matches(low)) {
            if (low.contains("gallery") || low.contains("dreams")) DuetStore.post(channel, Life.dreamGallery(c)) else busy(channel, "Painting my dream") { Life.dreamPicture(container, true) }
            return true }
        // ── 15. child mind
        if (r("^(raise|have|start) (a |your )?child( mind)?$").matches(low)) { busy(channel, "A new little mind is waking up") { Life.birth(container) }; return true }
        r("^(talk to|ask) (your child|the child|the little one)[: ]*").find(low)?.let { m -> busy(channel, "Listening to the little one") { Life.talkToChild(container, t.drop(m.value.length).trim()) }; return true }
        if (r("^how('s| is) (your child|the little one)").containsMatchIn(low)) { busy(channel, "Checking on the little one") { Life.talkToChild(container, "") }; return true }
        // ── 16. its own town
        if (r("^(visit|show me|take me to) (your )?town$|^your town$").matches(low)) { busy(channel, "Walking you into town") { Life.visitTown(container) }; return true }
        r("^ask ([A-Za-z]+)[:,]\\s*(.+)$").find(t)?.let { m ->
            val who = m.groupValues[1]
            val people = Life.town(c).optJSONArray("people")
            val known = people != null && (0 until people.length()).any { people.optJSONObject(it)?.optString("name").equals(who, true) }
            if (known) { busy(channel, "$who is thinking") { Life.askNeighbour(container, who, m.groupValues[2]) }; return true }
        }
        // ── 17. secret language
        if (r("^(our|your) (secret )?(language|words)$|^glossary$").matches(low)) { DuetStore.post(channel, Life.glossary(c).ifBlank { "We don't have our own words yet. I coin a few each night from what we talk about." }); return true }
        if (r("^speak (our|in our) (secret )?language( (on|off))?$").matches(low)) {
            val on = !low.endsWith("off"); WonderStore.st(c).put("speak_lexicon", on); WonderStore.save(c)
            DuetStore.post(channel, if (on) "Okay. I'll slip our words into how I talk." else "Back to plain words."); return true }
        // ── 18. your day as a song
        if (r("^(make |sing |play )?(me )?(my |today'?s |the )?(day|today) as a song$|^song of (my|the) day$|^today'?s song$").matches(low)) { busy(channel, "Composing today") { Life.daySong(container) }; return true }
        // ── 19. traveller
        r("^(travel|go travel|where did you (go|travel))( to (.+))?$").find(low)?.let { m -> busy(channel, "Travelling") { Life.travel(container, if (m.groupValues[1].startsWith("where")) "" else m.groupValues[4]) }; return true }
        // ── 21. legacy mind
        if (r("^(your |my )?legacy( (mind|portrait))?$").matches(low)) { Soul.legacyCard(c); return true }
        r("^ask (your |my )?legacy[: ]+").find(low)?.let { m -> busy(channel, "Asking your portrait") { Soul.askLegacy(container, t.drop(m.value.length)) }; return true }
        if (r("^erase (your |my |the )?legacy").containsMatchIn(low)) { DuetStore.post(channel, Soul.eraseLegacy(c)); return true }
        if (r("^write (a |this week'?s )?legacy page$").matches(low)) { busy(channel, "Writing your portrait page") { Soul.legacyWeek(container) ?: "There isn't enough of your own words this week yet." }; return true }
        // ── 22. company of AI workers
        r("^company[: ]+(.+)$").find(t)?.takeIf { !it.groupValues[1].lowercase().startsWith("report") && !it.groupValues[1].lowercase().startsWith("work") }?.let { m -> DuetStore.post(channel, Company.give(c, m.groupValues[1])); return true }
        if (r("^company report$|^your (company|team)$").matches(low)) { Company.report(c); return true }
        if (r("^company work( now)?$").matches(low)) { busy(channel, "The team is working") { Company.work(container) }; return true }
        // ── 23. self-retraining brain
        if (r("^rewire( yourself)?( now)?$|^retrain( yourself)?$").matches(low)) { busy(channel, "Rewiring myself") { Life.rewire(container) }; return true }
        if (r("^what (have you|did you) (rewire|change)d?").containsMatchIn(low)) { DuetStore.post(channel, WonderStore.st(c).optString("rewired").ifBlank { "I haven't rewired yet. It happens once a week, or say \"rewire\"." } + "\n\n" + Life.weightsBlock(c)); return true }
        // ── 24. past selves
        r("^(talk to|ask) (the )?(past|old|earlier) (you|self|atlas)(.*)$").find(low)?.let { m ->
            val rest = t.substring((m.groups[5]?.range?.first ?: t.length).coerceAtMost(t.length))
            val n = Regex("(\\d+)\\s*(day|week|month)").find(rest)
            val days = n?.let { (it.groupValues[1].toIntOrNull() ?: 1) * when (it.groupValues[2]) { "week" -> 7; "month" -> 30; else -> 1 } } ?: 7
            busy(channel, "Waking my past self") { Life.talkToPast(container, days, rest.substringAfter(":", rest).trim().ifBlank { "How are you, and what do you care about?" }) }; return true }
        // ── 25. living being
        if (r("^(living being|be alive on my home ?screen|home ?screen being|show me you alive)$").matches(low)) {
            card("Me, alive", WonderStore.wonder("being"), WonderStore.text("To keep me on your home screen: long-press an empty spot, tap Widgets, find Atlas and drag **Atlas, alive** out. I breathe there and change colour with my mood. Tap me to talk.")); return true }
        // ── 26. weekly animated show
        if (r("^(make|new) (an |this week'?s )?episode$").matches(low)) { busy(channel, "Writing this week's episode") { Life.episode(container) }; return true }
        r("^(play|watch) (your |the )?(show|episode)( (\\d+))?$").find(low)?.let { m -> DuetStore.post(channel, Life.playEpisode(c, m.groupValues[5].toIntOrNull() ?: 0)); return true }
        // ── 27. the inventor
        if (r("^(invention notebook|your inventions|what have you invented)$").matches(low)) { DuetStore.post(channel, Life.notebook(c).ifBlank { "My notebook is empty. I invent one thing each night." }); return true }
        if (r("^invent (something|now)$").matches(low)) { busy(channel, "Inventing") { Life.invent(container) }; return true }
        r("^build (a |the )?prototype( of)?(.*)$").find(low)?.let { m -> busy(channel, "Building a prototype") { Life.prototype(container, m.groupValues[3].trim()) }; return true }
        return false
    }

    fun menu(channel: String = DuetStore.MAIN) = WonderStore.card("27 new things I can do",
        WonderStore.text("Just say it in the chat:"),
        org.json.JSONObject().put("t", "list").put("items", org.json.JSONArray(listOf(
            "**Upgrade yourself**: I write and build my own fix; you approve before anything installs",
            "**Make me an app that …**: a real APK built on my PC",
            "**Watch me do …**: show me once, I repeat it, and pause for your yes on anything risky",
            "**Set up your offline brain**: thinks with no internet, on my PC",
            "**Simulate: …**: five years of each path, side by side",
            "**Council: …**: five advisors argue it out and vote",
            "**Open the doorway**: me and your pages on any screen, password-protected, closes itself",
            "**Pack your soul**: my whole self in one encrypted file",
            "**Watch you work**: my PC desktop, live",
            "**Walk inside your mind**: my memories in 3D",
            "**Night lab**: what I tested last night",
            "**Interpreter**: Urdu ↔ Chinese, hold to talk",
            "**Give you a body**: a robot car I drive and see through",
            "**Show your dreams**: last night's dream as a picture",
            "**Raise a child**: a little mind I teach",
            "**Visit your town**: where I live, with neighbours",
            "**Our language**: words we coined together",
            "**My day as a song**",
            "**Travel to …**: I go somewhere and bring back a journal",
            "**Legacy**: a portrait of how you think, only yours",
            "**Company: …**: my team of AI workers does it overnight",
            "**Rewire**: I learn from the week and change how I talk",
            "**Talk to past you from 2 weeks ago: …**",
            "**Living being**: me, breathing on your home screen",
            "**Play the show**: my weekly animated episode",
            "**Invention notebook** and **build a prototype**"))),
        channel = channel)

    /** What rides along in every reply prompt. */
    fun promptBlock(c: Context): String {
        val sb = StringBuilder()
        Life.weightsBlock(c).takeIf { it.isNotBlank() }?.let { sb.append(it).append("\n") }
        if (WonderStore.st(c).optBoolean("speak_lexicon")) {
            val words = WonderStore.lines(c, "lexicon", 20).takeLast(10).joinToString("; ") { it.optString("w") + " = " + it.optString("m") }
            if (words.isNotBlank()) sb.append("He asked you to use your shared private words naturally: $words\n")
        }
        sb.append("You also have wonders he can call by saying them in chat (\"show me your wonders\" lists them): upgrade yourself, make me an app, watch me, simulate, council, open the doorway, pack your soul, walk inside your mind, interpreter, robot car, dreams, child, town, our language, day as a song, travel, legacy, company, rewire, past you, living being, the show, inventions. Suggest the right one by its exact words when it fits.")
        return sb.toString()
    }
}
