package com.nizam.app.feature.media

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import com.nizam.app.data.prefs.SettingsRepository
import com.nizam.app.feature.agent.Actions
import com.nizam.app.net.Http
import com.nizam.app.net.WebSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder

/**
 * "Play X" means X plays. Written Dec 15 after "play weeknds latest song" pressed the phone's play key, played nothing,
 * and still showed "Media: play ✓ done".
 *
 * Now Atlas finds the actual song (looking up "latest" on the web first), finds its video, and plays it in a player
 * inside the chat, with Open in YouTube / YouTube Music under it. "On Spotify" hands it to Spotify and checks that
 * music really started. Nothing here says "playing" unless something is.
 */
object MediaPlay {
    data class Ask(val query: String, val latest: Boolean, val service: String)
    data class Found(val id: String, val title: String, val channel: String)
    data class Played(val ok: Boolean, val say: String, val summary: String, val block: String?)

    private val LEAD = Regex("^(?:hey |ok )?(?:atlas[, ]+)?(?:please |pls |plz )?(?:can you |could you |can u |would you )?(?:please |pls )?" +
        "(?:play|put on|start playing|chalao|chala do|chalado|bajao|baja do|lagao|laga do|sunao|suna do)\\s+(.+?)[.!?]*$", RegexOption.IGNORE_CASE)
    private val TAIL = Regex("^(?:please |pls )?(.+?)\\s+(?:play karo|play kar do|play kro|chalao|chala do|chalado|bajao|baja do|lagao|laga do|sunao|suna do)[.!?]*$", RegexOption.IGNORE_CASE)
    private val SERVICE = Regex("\\s+(?:on|in|from|using|with)\\s+(youtube music|yt music|youtube|spotify|soundcloud|apple music)\\b", RegexOption.IGNORE_CASE)
    private val FILLER = Regex("\\b(for me|please|pls|now|the song|song|track|music video|the video|video|audio|ka gaana|ka gana|gaana|gana|wala)\\b", RegexOption.IGNORE_CASE)
    private val LATEST = Regex("\\b(?:latest|newest|most recent|recent|new (?:song|track|single|release|album|gaana|gana))\\b", RegexOption.IGNORE_CASE)
    /** "play" that isn't about music: games, resuming, a list, a voice note. */
    private val NOT_MUSIC = Regex("\\b(game|games|chess|ludo|cricket|football|pubg|with me|a round|my voice note|voice note|recording|it|this|that|again|music|some music|something|anything|songs|my playlist)$|^(it|this|that|again|music|some music|something|anything|songs|along|dead|fair|safe|nice|cool)\\b", RegexOption.IGNORE_CASE)

    /** The song he asked for, or null when the message isn't "play <something>". */
    fun ask(message: String): Ask? {
        val t = message.trim().replace(Regex("\\s+"), " ")
        if (t.length > 140 || t.contains('\n')) return null
        val raw = (LEAD.find(t) ?: TAIL.find(t))?.groupValues?.get(1)?.trim() ?: return null
        val service = SERVICE.find(raw)?.groupValues?.get(1)?.lowercase().orEmpty()
        var q = raw.replace(SERVICE, " ")
        val latest = LATEST.containsMatchIn(q)
        q = q.replace(LATEST, " ").replace(FILLER, " ")
            .replace(Regex("\\b(the|a|an|some|by|of)\\s*$", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("'s\\b|’s\\b"), "").replace(Regex("\\s+"), " ").trim().trim(',', '.', '-')
        // "the new song of taylor swift" leaves "the of taylor swift": for a latest-song search only the artist is kept
        if (latest) q = q.replace(Regex("^(?:(?:the|a|an|some|of|by|from)\\s+)+", RegexOption.IGNORE_CASE), "").trim()
        if (q.isBlank() || q.length < 2 || NOT_MUSIC.containsMatchIn(q)) return null
        return Ask(q, latest, service)
    }

    /** "latest" changes every few weeks: ask the web which song it is now. Falls back to the words he used. */
    suspend fun resolve(ask: Ask, settings: SettingsRepository): String {
        val artist = ask.query
        if (!ask.latest) return ask.query
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val found = withTimeoutOrNull(9_000) {
            runCatching {
                val hits = WebSearch.search("$artist latest single $year new song", 6)
                if (hits.isEmpty()) return@runCatching null
                val text = hits.joinToString("\n") { "- " + it.title + ": " + it.snippet.take(220) }
                com.nizam.app.net.Ai.generate(settings,
                    "Today is " + java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.ENGLISH).format(java.util.Date()) +
                        ". From these search results, what is $artist's most recently released song? Answer with only: Artist - Song title. " +
                        "If you can't tell, answer UNKNOWN.\n\n$text", maxOutputTokens = 30)
                    .lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"', '*', '.')
            }.getOrNull()
        }
        return if (found.isNullOrBlank() || found.contains("UNKNOWN", true) || found.length > 90) "$artist new song $year" else found
    }

    /** The first real video for these words on YouTube (no key needed): id, title and channel. */
    suspend fun findVideo(terms: String): Found? = runCatching {
        val html = Http.getText("https://www.youtube.com/results?search_query=" + URLEncoder.encode(terms, "UTF-8") + "&hl=en", WebSearch.HEADERS)
        firstVideo(html)
    }.getOrNull()

    /** Reads YouTube's results page: the first ordinary video (not a Short, not an ad). */
    fun firstVideo(html: String): Found? {
        html.split("\"videoRenderer\":{").drop(1).forEach { chunk ->
            val id = Regex("^\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(chunk)?.groupValues?.get(1) ?: return@forEach
            val title = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(chunk)?.groupValues?.get(1)?.let(::unescape) ?: return@forEach
            val channel = Regex("\"(?:ownerText|longBylineText)\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(chunk)?.groupValues?.get(1)?.let(::unescape).orEmpty()
            return Found(id, title, channel)
        }
        return null
    }

    private fun unescape(s: String): String = runCatching { JSONObject("{\"s\":\"$s\"}").getString("s") }.getOrDefault(s)

    /** The in-chat player, drawn by the chat from this fence. */
    fun block(f: Found, query: String, at: Long = System.currentTimeMillis()): String =
        "```player\n" + JSONObject().put("id", f.id).put("title", f.title).put("channel", f.channel).put("q", query).put("at", at) + "\n```"

    /** Does what "play X" asks and says only what really happened. */
    suspend fun play(context: Context, ask: Ask, settings: SettingsRepository): Played {
        val terms = resolve(ask, settings)
        if (ask.service == "spotify" || ask.service == "apple music" || ask.service == "soundcloud") return inApp(context, ask.service, terms)
        val f = findVideo(terms) ?: findVideo(ask.query)
        if (f == null) {
            // no video found (offline, or YouTube changed its page): hand it to a music app and check it really plays
            val app = inApp(context, if (ask.service.isNotBlank()) ask.service else "youtube music", terms)
            return if (app.ok) app else Played(false, "I couldn't find \"$terms\" just now, so nothing is playing. " +
                "It may be the connection; ask me again in a moment.", "Couldn't find \"$terms\"", null)
        }
        val who = if (f.channel.isBlank()) "" else " (${f.channel.removeSuffix(" - Topic").removeSuffix("VEVO").trim()})"
        val note = if (ask.latest && terms != ask.query && !terms.contains(" new song ")) "Latest I found: $terms. " else ""
        return Played(true, "${note}Playing **${f.title}**$who here in the chat. Tap Open in YouTube Music if you'd rather keep it going in the background.",
            "Found \"${f.title}\" and started it in the chat player", block(f, terms))
    }

    /** Hands a search to a music app ("play from search") and checks that sound really started. */
    suspend fun inApp(context: Context, service: String, terms: String): Played {
        val pkg = when (service) {
            "spotify" -> "com.spotify.music"
            "youtube music", "yt music" -> "com.google.android.apps.youtube.music"
            "soundcloud" -> "com.soundcloud.android"
            "apple music" -> "com.apple.android.music"
            else -> null
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.isMusicActive
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(android.app.SearchManager.QUERY, terms)
            if (pkg != null) setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        val name = service.ifBlank { "a music app" }.replaceFirstChar { it.uppercase() }
        if (!started) {
            val web = when (service) {
                "spotify" -> "https://open.spotify.com/search/" + Uri.encode(terms)
                else -> "https://music.youtube.com/search?q=" + Uri.encode(terms)
            }
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return Played(false, "$name isn't on this phone, so I opened a search for \"$terms\". Nothing is playing yet; tap the song there.",
                "$name not installed; opened a search for \"$terms\", nothing playing", null)
        }
        val playing = waitFor(5_000) { audio.isMusicActive && !before || audio.isMusicActive && before }
        return if (playing) Played(true, "Playing \"$terms\" in $name.", "Music is playing in $name: \"$terms\"", null)
        else Played(false, "I opened $name with \"$terms\", but it hasn't started playing. Tap the song there.",
            "Opened $name with \"$terms\", nothing playing yet", null)
    }

    /** The phone's play/pause/next keys, checked: "done" only when the music really changed. */
    suspend fun mediaKey(context: Context, command: String): Actions.Result {
        val audio = context.getSystemService(AudioManager::class.java)
        val c = command.lowercase().trim()
        val code = when (c) {
            "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "back", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val before = audio.isMusicActive
        runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        return when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY ->
                if (waitFor(1_500) { audio.isMusicActive }) Actions.Result(true, "Music is playing")
                else Actions.Result(false, "Pressed play, but nothing started: no music app had a song paused. Ask for a song by name and I'll play it")
            KeyEvent.KEYCODE_MEDIA_PAUSE ->
                if (!before) Actions.Result(true, "Nothing was playing") else if (waitFor(1_500) { !audio.isMusicActive }) Actions.Result(true, "Music paused")
                else Actions.Result(false, "Pressed pause, but the music is still playing")
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                if (before || waitFor(1_500) { audio.isMusicActive }) Actions.Result(true, if (code == KeyEvent.KEYCODE_MEDIA_NEXT) "Skipped to the next song" else "Went back a song")
                else Actions.Result(false, "Nothing is playing, so there's nothing to skip")
            else -> {
                val after = waitFor(1_500) { audio.isMusicActive != before }
                if (after) Actions.Result(true, if (before) "Music paused" else "Music is playing")
                else Actions.Result(false, if (before) "Pressed pause, but the music is still playing" else "Pressed play, but nothing started: no music app had a song paused")
            }
        }
    }

    private suspend fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        var waited = 0L
        while (waited < ms) { if (runCatching(ok).getOrDefault(false)) return true; delay(250); waited += 250 }
        return runCatching(ok).getOrDefault(false)
    }

    /** The player fence the last play action made, added to the reply by the agent so the card shows. */
    @Volatile private var pending: String? = null
    fun hold(block: String?) { pending = block }
    fun take(): String? = pending.also { pending = null }
}
