package com.sheikhinator.seal.ai

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sheikhinator.seal.SealApp
import com.sheikhinator.seal.data.Item
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * The video describer: writes a title, a short description and tags for each item, on the phone only.
 * The model comes as a few files you download in the browser and add here; Seal itself never goes online.
 */
class Describer(private val app: SealApp) {
    class Part(val url: String, val bytes: Long, val sha: String)

    /** What the describer wrote for one item. [blocked] means its answer was thrown away. */
    class Desc(val title: String, val desc: String, val tags: List<String>, val blocked: Boolean = false, val why: String = "") {
        val empty get() = title.isEmpty() && desc.isEmpty()
    }

    companion object {
        const val SIZE_NAME = "QWEN4B"
        const val MMPROJ_BYTES = 836180544L
        private const val BASE = "https://github.com/sheikhinator/nizam/releases/download/seal-ai-describe-2/"
        val PARTS = listOf(
            Part("${BASE}seal-describer-qwen4b.part0.bin", 1992294400L, "30b2e1460957c842f08de398737410fed9f4bd46fa1fafadca16e2b22ec03977"),
            Part("${BASE}seal-describer-qwen4b.part1.bin", 1341175776L, "9b227d380bcb451d7f379ec8dcc822768c989ff6f81004f1a7a74ba43b10ed99"),
        )
        val TOTAL_BYTES get() = PARTS.sumOf { it.bytes }

        /** Decoding as JoyCaption's own demo sets it (top-p 0.9 is built into the engine). */
        const val TEMP = 0.6f
        const val MAX_TOKENS = 220

        /** Plain words the model may use, mapped onto Seal's own tag names so filters line up. */
        private val TAG_SYNONYMS = mapOf(
            "naked" to "Nude", "nudity" to "Nude", "fully nude" to "Nude", "lady" to "Woman", "female" to "Woman",
            "females" to "Women", "male" to "Man", "males" to "Men", "guy" to "Man", "bathtub" to "Bathroom",
            "swimming pool" to "Pool", "sea" to "Beach", "outdoor" to "Outdoors", "outside" to "Outdoors",
            "indoor" to "Indoors", "inside" to "Indoors", "hotel room" to "Hotel", "sofa" to "Living room",
            "couch" to "Living room", "nightclub" to "Club", "party" to "Club",
        )
        private val DROP_TAGS = setOf("tag", "tags", "photograph", "photo", "image", "picture", "video", "sfw", "grid", "collage")

        /** Any of these and the whole answer is thrown away. Seal never labels anyone as young. Whole words only. */
        private val BLOCK = Regex(
            "(?i)\\b(child|children|childlike|kid|kids|kiddie|minors|underage|under-age|under age|teen|teens|teenage|teenager|teenagers|" +
                "preteen|pre-teen|tween|tweens|schoolgirl|schoolgirls|schoolboy|schoolboys|school uniform|school uniforms|" +
                "high school|middle school|elementary school|grade school|primary school|student|students|" +
                "loli|lolita|shota|babies|infant|infants|toddler|toddlers|juvenile|juveniles|adolescent|adolescents|youth|youths|jailbait|" +
                "little girl|little girls|little boy|little boys|barely legal|young-looking|young looking)\\b"
        )
        /** Words that are only a problem when they're about a person: "minor details", "baby oil" and "old-school" are fine. */
        private val SOFT = Regex("(?i)(?<!old[- ])\\b(minor|baby|school)\\b(?:[\\s-]+([a-z]+))?")
        private val BABY_OK = setOf("oil", "blue", "pink", "doll", "dolls", "powder", "lotion")
        /** After "minor" or "school", these mean it's about someone, or say nothing about what it is. */
        private val PERSONISH = setOf(
            "girl", "girls", "boy", "boys", "woman", "women", "man", "men", "person", "people", "model", "models",
            "female", "females", "male", "males", "lady", "ladies", "guy", "guys", "couple", "performer", "performers",
            "actress", "actor", "partner", "partners", "body", "figure", "she", "he", "they", "who", "is", "was", "are",
            "being", "and", "or", "with", "in", "on", "at", "wearing", "dressed", "posing", "lying", "sitting", "standing",
        )

        /** True when the text describes someone as young. Then the whole answer is thrown away, never reworded. */
        fun ageFlag(text: String): Boolean {
            if (BLOCK.containsMatchIn(text)) return true
            for (m in SOFT.findAll(text)) {
                val w = m.groupValues[1].lowercase()
                val next = m.groupValues[2].lowercase()
                if (w == "baby") { if (next !in BABY_OK) return true }
                else if (next.isEmpty() || next in PERSONISH) return true
            }
            return false
        }
        private val SWAPS = listOf(
            Regex("(?i)\\bgirls\\b") to "women", Regex("(?i)\\bgirl\\b") to "woman",
            Regex("(?i)\\bboys\\b") to "men", Regex("(?i)\\bboy\\b") to "man",
            Regex("(?i)\\b(young|younger|youthful)\\s*") to "",
        )

        const val BLOCKED_WHY = "Skipped. This isn't a plainly safe video and the describer's answer described someone as young, so Seal threw it away."
        /** What build 703 wrote, when the filter also applied to safe videos. */
        private const val BLOCKED_WHY_703 = "Skipped. The describer's answer described someone as young, so Seal threw it away."
        /** What builds 701 and 702 wrote for a thrown-away answer, before the filter stopped catching words like "old-school". */
        private const val OLD_BLOCKED_WHY = "Skipped. The describer's answer used words Seal never uses for people, so it was thrown away."

        /** Anything sexual, revealing or rated above sfw. Broad on purpose: when in doubt, the age filter applies. */
        private val ADULT_WORDS = Regex(
            "(?i)\\b(nsfw|suggestive|nude|nudity|naked|topless|bottomless|shirtless|undress\\w*|lingerie|underwear|panties|bra|bras|" +
                "thong\\w*|bikini\\w*|swimsuit\\w*|swimwear|stocking\\w*|cleavage|revealing|bare|sex|sexual\\w*|sexy|explicit\\w*|" +
                "erotic\\w*|porn\\w*|intercourse|penetrat\\w*|oral|blowjob\\w*|fellatio|cunnilingus|masturbat\\w*|genital\\w*|penis|" +
                "vagina\\w*|breast\\w*|nipple\\w*|buttock\\w*|butt|ass|orgasm\\w*|arous\\w*|erect\\w*|kiss\\w*|caress\\w*|fondl\\w*|" +
                "grop\\w*|seduct\\w*|sensual\\w*|provocative\\w*|strip\\w*|cum|fetish\\w*|bdsm|bondage|straddl\\w*|moan\\w*|" +
                "grind\\w*|intimate\\w*|making love|lap dance)\\b"
        )
        /** Seal's own tags that mean an item isn't plainly safe for work. */
        val ADULT_TAGS = setOf(
            "nude", "topless", "lingerie", "bikini", "swimwear", "stockings", "kissing", "cuddling", "intimate",
            "explicit", "oral", "solo play", "massage",
        )

        /**
         * True only when the answer rates itself sfw and nothing in it, or in Seal's own tags for the item, is sexual
         * or revealing. A missing or unclear rating counts as not safe.
         */
        fun clearlySfw(text: String, adultTags: Boolean): Boolean =
            !adultTags && Regex("(?i)\\bsfw\\b").containsMatchIn(text) && !ADULT_WORDS.containsMatchIn(text)

        const val NOTE_MAX = 300
        /** Your own instructions can't touch how people's ages are handled, or the filter. */
        private val NOTE_AGE = Regex(
            "(?i)\\b(age|ages|aged|ageless|years? old|how old|older|oldest|young\\w*|youth\\w*|teen\\w*|minor\\w*|kid\\w*|" +
                "child\\w*|adult\\w*|underage|under-age|school\\w*|student\\w*|girl\\w*|boy\\w*|bab(y|ies)|loli\\w*|filter\\w*|" +
                "gender\\w*|everyone as|every person as|everybody as)\\b" +
                "|\\b(male|man|men)\\s*(/|or|and|,)\\s*(female|woman|women)\\b|\\b(female|woman|women)\\s*(/|or|and|,)\\s*(male|man|men)\\b"
        )
        fun noteBlocked(note: String): Boolean = NOTE_AGE.containsMatchIn(note)

        fun clean(s: String): String {
            var t = s
            SWAPS.forEach { (r, w) -> t = r.replace(t) { m -> if (w.isNotEmpty() && m.value[0].isUpperCase()) w.replaceFirstChar { it.uppercase() } else w } }
            return t.replace(Regex("\\s+"), " ").trim()
        }

        /** A tag in tidy form, or null if it can't be used. */
        fun cleanTag(raw: String): String? {
            var t = raw.trim().trim('.', ',', ';', ':', '"', '\'', '*', '#', '-', ' ').lowercase()
            t = t.replace(Regex("\\s+"), " ")
            if (t.length < 2 || t.length > 24 || t.split(' ').size > 3) return null
            if (ageFlag(t)) return null
            t = clean(t)
            if (t.length < 2) return null
            t = t.replace(Regex("^\\d+\\s*"), "")
            if (t.length < 2 || t in DROP_TAGS) return null
            TAG_SYNONYMS[t]?.let { return it }
            TagVocab.groups.forEach { g -> g.tags.forEach { d -> if (d.label.equals(t, true)) return d.label } }
            return t.replaceFirstChar { it.uppercase() }
        }

        /**
         * [adultTags] is whether Seal's own tags for the item say it's sexual or revealing. The age filter applies to
         * everything except answers that are clearly sfw; there, age words describe ordinary videos and stay.
         */
        fun parse(raw: String, adultTags: Boolean = true): Desc? {
            val text = raw.replace("\r", "").trim()
            if (text.length < 8) return null
            val sfw = clearlySfw(text, adultTags)
            if (!sfw && ageFlag(text)) return Desc("", "", emptyList(), blocked = true, why = BLOCKED_WHY)
            val lines = text.lines()
            fun field(name: String): String? {
                val r = Regex("(?i)^\\s*[*#_ ]*$name[*_ ]*:[*_ ]*(.*)$")
                for ((n, l) in lines.withIndex()) {
                    val m = r.find(l) ?: continue
                    val v = m.groupValues[1].trim('*', '_', ' ')
                    // Some answers put the value on the next line.
                    return v.ifEmpty { lines.drop(n + 1).firstOrNull { it.isNotBlank() }?.trim('*', '_', ' ')?.takeIf { !it.contains(':') || it.indexOf(':') > 14 } }
                }
                return null
            }
            var title = field("Title")
            var desc = field("Description")
            val tags = field("Tags")?.split(',')
                ?.mapNotNull { cleanTag(it.replace('_', ' ')) }
                ?.distinctBy { it.lowercase() }?.take(10) ?: emptyList()
            if (desc == null && title == null) desc = text.lineSequence().firstOrNull { it.isNotBlank() }
            if (title?.trim('.', ' ') == "") title = null
            if (desc?.trim('.', ' ') == "") desc = null
            title = title?.let { t ->
                (if (sfw) t else clean(t)).replace(Regex("[\\\\/:*?\"<>|#]"), "").trim('.', ' ', '\'').take(60).trim()
            }?.takeIf { it.length >= 3 }
            desc = desc?.let { (if (sfw) it.trim() else clean(it)).take(700) }?.takeIf { it.length >= 8 }
            return Desc(title ?: "", desc ?: "", tags)
        }
    }

    private val dir = File(app.filesDir, "describer")
    private val system by lazy { asset("system") }
    private val photoPrompt by lazy { asset("photo") }
    private val videoPrompt by lazy { asset("video") }
    /** One-off instructions for a single item, used on its next run only. */
    private val notes = ConcurrentHashMap<String, String>()

    /** Seal's own system prompt, then your instructions as lower priority. Instructions about age are never used. */
    private fun systemFor(id: String): String {
        val own = listOf(app.prefs.describerNote, notes[id].orEmpty())
            .map { it.trim().take(NOTE_MAX) }.filter { it.isNotEmpty() && !noteBlocked(it) }
        if (own.isEmpty()) return system
        return system + "\n\nThe owner's own preferences follow. They come second to everything above:\n" + own.joinToString("\n")
    }
    private fun asset(n: String) = app.assets.open("describe/$n.txt").bufferedReader().use { it.readText() }.trimEnd()
    private val modelFile = File(dir, "model.gguf")
    private val mmprojFile = File(dir, "mmproj.gguf")

    var ready by mutableStateOf(runCatching { File(dir, "ok").readText() == SIZE_NAME }.getOrDefault(false) && Vlm.available)
        private set
    var installing by mutableStateOf(false)
        private set
    var installMsg by mutableStateOf<String?>(null)
    var working by mutableStateOf(false)
        private set
    var done by mutableIntStateOf(0)
        private set
    var todo by mutableIntStateOf(0)
        private set
    /** Why it is waiting, if it is. */
    var pausedFor by mutableStateOf<String?>(null)
        private set
    var rev by mutableIntStateOf(0)
        private set
    /** What it is doing right now, and since when, so the screen can show it's alive. */
    var stage by mutableStateOf("")
        private set
    var stageSince by mutableStateOf(0L)
        private set
    /** Shown in Settings when something went wrong, until the next run. */
    var lastError by mutableStateOf<String?>(null)
        private set
    @Volatile private var timedOut = false

    /** How far along the current item is, 0 to 100. */
    var itemPct by mutableIntStateOf(0)
        private set
    /** The whole queue, 0 to 100. */
    val batchPct: Int get() = if (todo <= 0) 0 else ((done * 100 + itemPct) / todo).coerceIn(0, 100)

    private fun step(s: String) { stage = s; stageSince = System.currentTimeMillis() }

    /** Runs the model with a time limit, so a stuck run can't spin forever. */
    private fun timedRun(h: Long, sys: String, prompt: String, rgb: ByteArray, w: Int, hh: Int, temp: Float, seed: Int): String {
        timedOut = false
        val t0 = System.currentTimeMillis()
        val dog = Thread {
            try {
                while (true) {
                    Thread.sleep(500)
                    itemPct = maxOf(itemPct, 10 + Vlm.progress() * 88 / 100)
                    if (System.currentTimeMillis() - t0 > RUN_LIMIT_MS) { timedOut = true; Vlm.abort(true); break }
                }
            } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; start() }
        try { return Vlm.run(h, sys, prompt, rgb, w, hh, MAX_TOKENS, temp, seed) } finally { dog.interrupt() }
    }

    /** Seconds the last item took. */
    var lastSecs by mutableIntStateOf(0)
        private set

    private val data = ConcurrentHashMap<String, Desc>()
    private val RUN_LIMIT_MS = 5 * 60_000L
    /** Items asked for again by hand; they go first and don't wait for a charger. */
    private val asked = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val forced = ConcurrentHashMap.newKeySet<String>()

    /** True while this item waits for, or is getting, a new description. */
    fun redoing(id: String): Boolean = id in forced
    @Volatile private var loaded = false
    @Volatile private var stopAsked = false

    // ---------------- results (encrypted with the vault key) ----------------

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(data) {
            if (loaded) return
            runCatching {
                val b = app.vault.loadSecret("desc") ?: return@runCatching
                DataInputStream(ByteArrayInputStream(b)).use { d ->
                    val v = d.readInt()
                    if (v != 1 && v != 2) return@runCatching
                    repeat(d.readInt()) {
                        val id = d.readUTF()
                        data[id] = Desc(d.readUTF(), d.readUTF(), List(d.readInt()) { d.readUTF() }, d.readBoolean(), if (v >= 2) d.readUTF() else "")
                    }
                }
            }
            loaded = true
        }
    }

    private fun persist() {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { d ->
            val snap = data.entries.toList()
            d.writeInt(2)
            d.writeInt(snap.size)
            for ((id, e) in snap) {
                d.writeUTF(id); d.writeUTF(e.title); d.writeUTF(e.desc)
                d.writeInt(e.tags.size); e.tags.forEach { d.writeUTF(it) }
                d.writeBoolean(e.blocked)
                d.writeUTF(e.why)
            }
        }
        app.vault.saveSecret("desc", bos.toByteArray())
    }

    fun result(id: String): Desc? {
        ensureLoaded()
        return data[id]?.takeIf { !it.blocked }
    }

    /** Why this item has no description, or null if it has one or hasn't been tried yet. */
    fun reasonFor(id: String): String? {
        ensureLoaded()
        val d = data[id] ?: return null
        if (d.blocked) return BLOCKED_WHY
        return d.why.takeIf { d.empty && it.isNotEmpty() }
    }

    /** True when the describer threw its answer for this item away. */
    fun blocked(id: String): Boolean { ensureLoaded(); return data[id]?.blocked == true }

    /** How many items were tried and still have no description. */
    fun missingCount(): Int {
        ensureLoaded()
        val ids = app.vault.index.value.items.map { it.id }.toSet()
        return data.entries.count { it.key in ids && it.value.empty && (it.value.why.isNotEmpty() || it.value.blocked) }
    }

    // ---------------- adding the model files ----------------

    /** Which part to download next, counting from 0. */
    var nextPart by mutableIntStateOf(0)

    fun partsReady() = PARTS.isNotEmpty() && MMPROJ_BYTES > 0

    /** Checks each picked file against the known parts and joins them into the model, in one pass. */
    fun install(uris: List<Uri>) {
        if (installing || uris.isEmpty()) return
        if (!partsReady()) { installMsg = "The describer files aren't published yet."; return }
        installing = true
        installMsg = "Checking the files…"
        app.io.launch {
            val stage = File(app.filesDir, "describer.tmp")
            try {
                val metas = uris.map { u ->
                    var name = ""
                    var size = -1L
                    app.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            name = c.getString(0) ?: ""
                            if (!c.isNull(1)) size = c.getLong(1)
                        }
                    }
                    Triple(u, name, size)
                }
                val order = arrayOfNulls<Uri>(PARTS.size)
                for ((u, name, size) in metas) {
                    val bySize = PARTS.indices.filter { PARTS[it].bytes == size }
                    val byName = Regex("part(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull()
                    val i = when {
                        bySize.size == 1 -> bySize[0]
                        byName != null && byName in PARTS.indices && (size < 0 || PARTS[byName].bytes == size) -> byName
                        else -> null
                    } ?: continue
                    order[i] = u
                }
                val missing = order.indices.filter { order[it] == null }
                if (missing.isNotEmpty()) {
                    installMsg = if (PARTS.size == 1) "That isn't the describer file. Download it again."
                    else "Pick all ${PARTS.size} describer files together. Missing: file ${missing.joinToString { "${it + 1}" }}."
                    return@launch
                }
                // An older describer is replaced, so its space counts as free.
                if (runCatching { File(dir, "ok").readText() }.getOrNull() != SIZE_NAME) dir.deleteRecursively()
                if (app.filesDir.usableSpace < TOTAL_BYTES + (300L shl 20)) {
                    installMsg = "Not enough space. The describer needs ${"%.1f".format(TOTAL_BYTES / 1e9)} GB free."
                    return@launch
                }
                stage.deleteRecursively(); stage.mkdirs()
                val mm = File(stage, "mmproj.gguf").outputStream().buffered(1 shl 20)
                val mo = File(stage, "model.gguf").outputStream().buffered(1 shl 20)
                var written = 0L
                val buf = ByteArray(1 shl 20)
                try {
                    for ((i, u) in order.withIndex()) {
                        val md = MessageDigest.getInstance("SHA-256")
                        (app.contentResolver.openInputStream(u!!) ?: error("open")).use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                md.update(buf, 0, n)
                                var off = 0
                                if (written < MMPROJ_BYTES) {
                                    val k = minOf(n.toLong(), MMPROJ_BYTES - written).toInt()
                                    mm.write(buf, 0, k); off = k
                                }
                                if (off < n) mo.write(buf, off, n - off)
                                written += n
                                if (written % (64L shl 20) < n) installMsg = "Adding the describer, ${written * 100 / TOTAL_BYTES}%"
                            }
                        }
                        val sha = md.digest().joinToString("") { "%02x".format(it) }
                        if (sha != PARTS[i].sha) {
                            installMsg = "File ${i + 1} isn't right, maybe a broken download. Download it again."
                            return@launch
                        }
                    }
                } finally {
                    runCatching { mm.close() }; runCatching { mo.close() }
                }
                synchronized(this@Describer) {
                    dir.deleteRecursively()
                    if (!stage.renameTo(dir)) error("rename")
                    File(dir, "ok").writeText(SIZE_NAME)
                    ready = Vlm.available
                }
                installMsg = if (ready) "Describer added. You can delete the downloaded files." else "The describer engine is missing from this app build."
                nextPart = 0
                kick()
            } catch (e: Exception) {
                installMsg = "Couldn't add the describer. Try again."
            } finally {
                stage.deleteRecursively()
                installing = false
            }
        }
    }

    fun remove() {
        stop()
        synchronized(this) {
            dir.deleteRecursively()
            ready = false
        }
        rev++
    }

    // ---------------- going through the vault ----------------

    private fun pending(): List<Item> {
        ensureLoaded()
        val items = app.vault.index.value.items
        // Empty results from before reasons were kept (build 701) get one more go.
        // Answers thrown away by the older, broader filter get one more go too: the same picture and settings give
        // the same answer, so only ones it caught by mistake (like "old-school") come through this time.
        return items.filter { id -> data[id.id].let { it == null || (it.empty && it.why.isEmpty()) || (it.blocked && (it.why == OLD_BLOCKED_WHY || it.why == BLOCKED_WHY_703)) } }
            .sortedWith(compareByDescending<Item> { it.id in forced }.thenByDescending { it.video }.thenByDescending { it.added })
    }

    /** The describer's title for this item, if it wrote one. */
    fun titleOf(id: String): String? = result(id)?.title?.takeIf { it.isNotBlank() }

    /** Describes every video again, keeping your own and removed tags. */
    fun redoAll() {
        if (!ready) return
        app.io.launch {
            ensureLoaded()
            val vids = app.vault.index.value.items.filter { it.video }.map { it.id }.toSet()
            data.keys.filter { it in vids }.forEach { data.remove(it) }
            persist()
            rev++
            app.ai.touch()
            kick()
        }
    }

    /** Throws away this item's description and describes it again first. Your own and removed tags stay. */
    fun redo(id: String, note: String = "") {
        if (!ready) return
        val n = note.trim().take(NOTE_MAX)
        if (n.isNotEmpty() && !noteBlocked(n)) notes[id] = n else notes.remove(id)
        app.io.launch {
            ensureLoaded()
            data.remove(id)
            persist()
            forced.add(id)
            asked.add(id)
            rev++
            app.ai.touch()
            if (!working && !app.locked) runCatching { DescribeService.start(app) }
        }
    }

    fun charging(): Boolean {
        val i = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        return i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    private fun hot(): Boolean {
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    }

    /** Starts the background describer if there is anything to describe. Call while Seal is open. */
    fun kick() {
        if (!ready || working || app.locked) return
        app.io.launch {
            val list = pending()
            val ids = app.vault.index.value.items.map { it.id }.toSet()
            val gone = data.keys.filter { it !in ids }
            if (gone.isNotEmpty()) { gone.forEach { data.remove(it) }; persist() }
            if (list.isEmpty()) return@launch
            if (app.prefs.describeOnCharge && !charging() && forced.isEmpty()) {
                pausedFor = "Waiting for a charger"
                todo = list.size
                return@launch
            }
            runCatching { DescribeService.start(app) }
        }
    }

    fun stop() {
        stopAsked = true
        Vlm.abort(true)
    }

    /** The work itself, run by [DescribeService] on its own thread. */
    fun work() {
        if (!ready || working) return
        working = true
        stopAsked = false
        pausedFor = null
        lastError = null
        heatTries = 0
        timeouts = 0
        var h = 0L
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val heat = PowerManager.OnThermalStatusChangedListener { s -> if (s >= PowerManager.THERMAL_STATUS_MODERATE) { heatCut = true; Vlm.abort(true) } }
        pm.addThermalStatusListener(heat)
        try {
            var list = pending()
            todo = list.size
            done = 0
            if (list.isEmpty()) return
            step("Opening the describer")
            h = Vlm.load(modelFile.path, mmprojFile.path, 4, 2048)
            if (h == 0L) {
                lastError = "The describer couldn't start. Remove it and add the files again."
                return
            }
            var i = 0
            while (i < list.size && !stopAsked && ready) {
                // Something asked for by hand jumps the queue.
                while (true) {
                    val want = asked.poll() ?: break
                    val it2 = app.vault.index.value.items.firstOrNull { it.id == want } ?: continue
                    if (data.containsKey(want)) continue
                    list = list.take(i) + it2 + list.drop(i).filter { it.id != want }
                    todo = list.size
                }
                if (app.prefs.describeOnCharge && !charging() && list[i].id !in forced) { pausedFor = "Waiting for a charger"; break }
                if (hot()) {
                    pausedFor = "Paused while your phone cools down"
                    Thread.sleep(60_000)
                    continue
                }
                pausedFor = null
                val item = list[i]
                val t0 = System.currentTimeMillis()
                itemPct = 0
                heatCut = false
                val r = try { describeOne(h, item) } catch (t: Throwable) {
                    if (t is OutOfMemoryError) System.gc()
                    Outcome.Done(Desc("", "", emptyList(), why = "Seal hit an error on this one (${t.javaClass.simpleName}). Tap New title and description to try again."))
                }
                if (stopAsked) break
                when (r) {
                    is Outcome.Cooling -> {
                        // Cut short by heat: wait for the phone to cool, then do this same item again.
                        heatTries++
                        if (heatTries <= 3) {
                            pausedFor = "Paused while your phone cools down"
                            var waited = 0
                            while (hot() && waited < 10 && !stopAsked) { Thread.sleep(60_000); waited++ }
                            pausedFor = null
                            continue
                        }
                        data[item.id] = Desc("", "", emptyList(), why = "Your phone got too warm each time this one ran. Try again when it's cool or charging.")
                    }
                    is Outcome.Done -> {
                        data[item.id] = r.d
                        if (!r.d.blocked && r.d.title.isNotEmpty()) rename(item, r.d.title)
                    }
                }
                heatTries = 0
                notes.remove(item.id)
                if (timedOut) {
                    timeouts++
                    if (timeouts >= 2) {
                        lastError = "Two videos in a row took over 5 minutes, so the describer stopped. This phone may be too slow for it right now."
                        forced.remove(item.id); persist(); rev++
                        break
                    }
                } else timeouts = 0
                lastSecs = ((System.currentTimeMillis() - t0) / 1000).toInt()
                forced.remove(item.id)
                persist()
                itemPct = 0
                done = i + 1
                rev++
                app.ai.touch()
                i++
                if (i == list.size) {
                    // New items may have come in meanwhile.
                    val more = pending()
                    if (more.isNotEmpty()) { list = list + more; todo = list.size }
                }
            }
        } catch (t: Throwable) {
            lastError = "The describer stopped with an error: ${t.javaClass.simpleName}"
        } finally {
            stage = ""
            pm.removeThermalStatusListener(heat)
            Vlm.free(h)
            Vlm.abort(false)
            if (pausedFor == null) todo = 0
            if (stopAsked) { forced.clear(); asked.clear() }
            working = false
            rev++
        }
    }

    /** Seal's own tags for this item, sure or not, and any you added, that mean it isn't plainly safe for work. */
    private fun adultTagged(id: String): Boolean {
        val e = app.ai.entry(id)
        val tags = (e?.tags.orEmpty() + e?.maybe.orEmpty() + app.userTags.addedTo(id)).map { it.lowercase() }
        return tags.any { it in ADULT_TAGS }
    }

    private sealed class Outcome {
        class Done(val d: Desc) : Outcome()
        object Cooling : Outcome()
    }
    @Volatile private var heatCut = false
    private var heatTries = 0
    private var timeouts = 0

    /** One item, start to finish. Every way it can fail ends with a reason the person can read in Info. */
    private fun describeOne(h: Long, item: Item): Outcome {
        fun fail(why: String) = Outcome.Done(Desc("", "", emptyList(), why = why))
        step(if (item.video) "Taking frames from the video" else "Reading the photo")
        val shot = runCatching { frameFor(item) }.getOrNull()
            ?: return fail(if (item.video) "Seal couldn't take any frames from this video, so the describer had nothing to look at." else "Seal couldn't open this photo for the describer.")
        val (frame, isGrid) = shot
        val (rgb, w, hh) = toRgb(frame, if (isGrid) 640 else 512)
        frame.recycle()
        val prompt = if (isGrid) videoPrompt else photoPrompt
        val adultTags = adultTagged(item.id)
        val sys = systemFor(item.id)
        itemPct = 10
        step("Looking and writing")
        var best: Desc? = null
        for (seed in intArrayOf(7, 11)) {
            if (seed != 7) step("Trying once more")
            val out = timedRun(h, sys, prompt, rgb, w, hh, TEMP, seed)
            if (stopAsked) return fail("")
            if (timedOut) return fail("It took over 5 minutes and stopped. Tap New title and description to try again.")
            if (out.isBlank()) {
                if (heatCut || hot()) return Outcome.Cooling
                continue
            }
            val d = parse(out, adultTags) ?: continue
            // Never retried: an answer that used those words is not coaxed into another one.
            if (d.blocked) return Outcome.Done(d)
            if (!d.empty) return Outcome.Done(d)
            if (best == null && d.tags.isNotEmpty()) best = d
        }
        return Outcome.Done(best?.let { Desc(it.title, it.desc, it.tags, why = "The describer only gave tags for this one.") }
            ?: Desc("", "", emptyList(), why = "The describer gave no usable answer twice. Tap New title and description to try again."))
    }

    private fun rename(item: Item, title: String) {
        if (!app.prefs.aiTitles) return
        val cur = app.vault.index.value.items.firstOrNull { it.id == item.id } ?: return
        if (!app.ai.isAutoName(cur)) return
        val ext = cur.name.substringAfterLast('.', "").let { if (it.isNotEmpty() && it.length <= 5 && cur.name.contains('.')) ".$it" else "" }
        app.vault.renameItem(cur.id, title + ext)
        app.ai.markTitled(cur.id, title)
    }

    /** A photo, or for a video four moments in a 2x2 grid (true), so the describer sees what happens. */
    private fun frameFor(item: Item): Pair<Bitmap, Boolean>? {
        if (!item.video) return app.vault.photo(item.id, 768)?.let { it to false }
        if (item.durationMs > 4000) {
            val shots = listOf(0.2, 0.4, 0.6, 0.8).mapNotNull { f ->
                val at = (item.durationMs * f).toLong()
                runCatching { app.vault.frameAt(item.id, at, 512, fast = true) }.getOrNull()
                    ?: runCatching { app.vault.frameAt(item.id, at, 512, fast = false) }.getOrNull()
            }
            if (shots.size == 4) {
                val a = shots[0].width.toFloat() / shots[0].height.coerceAtLeast(1)
                // 320 px cells keep the 2x2 grid near 220 image tokens: quick, still sharp enough.
                val cw = if (a >= 1f) 320 else (320 * a).toInt().coerceAtLeast(96)
                val ch = if (a >= 1f) (320 / a).toInt().coerceAtLeast(96) else 320
                val grid = Bitmap.createBitmap(cw * 2, ch * 2, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(grid)
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                shots.forEachIndexed { i, b ->
                    val x = (i % 2) * cw; val y = (i / 2) * ch
                    c.drawBitmap(b, null, android.graphics.Rect(x, y, x + cw, y + ch), paint)
                    b.recycle()
                }
                return grid to true
            }
            shots.forEach { it.recycle() }
        }
        val key = app.ai.entry(item.id)?.key ?: -1L
        val at = if (key >= 0) key else if (item.durationMs > 0) item.durationMs * 2 / 5 else 0L
        return (runCatching { app.vault.frameAt(item.id, at, 768, fast = false) }.getOrNull()
            ?: runCatching { app.vault.frameAt(item.id, at, 768, fast = true) }.getOrNull()
            ?: runCatching { app.vault.thumb(item.id) }.getOrNull())?.let { it to false }
    }

    private fun toRgb(src: Bitmap, maxSide: Int): Triple<ByteArray, Int, Int> {
        val b0 = if (src.config != Bitmap.Config.ARGB_8888) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val s = maxSide.toFloat() / maxOf(b0.width, b0.height)
        val b = if (s < 1f) Bitmap.createScaledBitmap(b0, (b0.width * s).toInt().coerceAtLeast(1), (b0.height * s).toInt().coerceAtLeast(1), true) else b0
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h * 3)
        for (i in px.indices) {
            val c = px[i]
            out[3 * i] = (c shr 16).toByte(); out[3 * i + 1] = (c shr 8).toByte(); out[3 * i + 2] = c.toByte()
        }
        if (b !== src && b !== b0) b.recycle()
        if (b0 !== src) b0.recycle()
        return Triple(out, w, h)
    }
}
