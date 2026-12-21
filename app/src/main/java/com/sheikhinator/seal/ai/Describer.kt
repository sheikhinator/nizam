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
    class Desc(val title: String, val desc: String, val tags: List<String>, val blocked: Boolean = false)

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

        /** Any of these and the whole answer is thrown away. Seal never labels anyone as young. */
        private val BLOCK = Regex(
            "(?i)\\b(child|children|childlike|kid|kids|kiddie|minor|minors|underage|under-age|under age|teen|teens|teenage|teenager|teenagers|" +
                "preteen|pre-teen|tween|tweens|schoolgirl|schoolgirls|schoolboy|schoolboys|school uniform|school|student|students|" +
                "loli|lolita|shota|baby|babies|infant|infants|toddler|toddlers|juvenile|adolescent|adolescents|youth|jailbait|" +
                "little girl|little girls|little boy|little boys|barely legal|young-looking|young looking)\\b"
        )
        private val SWAPS = listOf(
            Regex("(?i)\\bgirls\\b") to "women", Regex("(?i)\\bgirl\\b") to "woman",
            Regex("(?i)\\bboys\\b") to "men", Regex("(?i)\\bboy\\b") to "man",
            Regex("(?i)\\b(young|younger|youthful)\\s*") to "",
        )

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
            if (BLOCK.containsMatchIn(t)) return null
            t = clean(t)
            if (t.length < 2) return null
            t = t.replace(Regex("^\\d+\\s*"), "")
            if (t.length < 2 || t in DROP_TAGS) return null
            TAG_SYNONYMS[t]?.let { return it }
            TagVocab.groups.forEach { g -> g.tags.forEach { d -> if (d.label.equals(t, true)) return d.label } }
            return t.replaceFirstChar { it.uppercase() }
        }

        fun parse(raw: String): Desc? {
            val text = raw.replace("\r", "").trim()
            if (text.length < 8) return null
            if (BLOCK.containsMatchIn(text)) return Desc("", "", emptyList(), blocked = true)
            fun field(name: String) = Regex("(?im)^\\s*\\**$name\\**\\s*:\\s*(.+)$").find(text)?.groupValues?.get(1)?.trim()
            var title = field("Title")
            var desc = field("Description")
            val tags = field("Tags")?.split(',')
                ?.mapNotNull { cleanTag(it.replace('_', ' ')) }
                ?.distinctBy { it.lowercase() }?.take(10) ?: emptyList()
            if (desc == null && title == null) desc = text.lineSequence().firstOrNull { it.isNotBlank() }
            if (title?.trim('.', ' ') == "") title = null
            if (desc?.trim('.', ' ') == "") desc = null
            title = title?.let { t ->
                clean(t).replace(Regex("[\\\\/:*?\"<>|#]"), "").trim('.', ' ', '\'').take(60).trim()
            }?.takeIf { it.length >= 3 }
            desc = desc?.let { clean(it).take(700) }?.takeIf { it.length >= 8 }
            return Desc(title ?: "", desc ?: "", tags)
        }
    }

    private val dir = File(app.filesDir, "describer")
    private val system by lazy { asset("system") }
    private val photoPrompt by lazy { asset("photo") }
    private val videoPrompt by lazy { asset("video") }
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
    private fun timedRun(h: Long, prompt: String, rgb: ByteArray, w: Int, hh: Int, temp: Float, seed: Int): String {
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
        try { return Vlm.run(h, system, prompt, rgb, w, hh, MAX_TOKENS, temp, seed) } finally { dog.interrupt() }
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
                    if (d.readInt() != 1) return@runCatching
                    repeat(d.readInt()) {
                        val id = d.readUTF()
                        data[id] = Desc(d.readUTF(), d.readUTF(), List(d.readInt()) { d.readUTF() }, d.readBoolean())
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
            d.writeInt(1)
            d.writeInt(snap.size)
            for ((id, e) in snap) {
                d.writeUTF(id); d.writeUTF(e.title); d.writeUTF(e.desc)
                d.writeInt(e.tags.size); e.tags.forEach { d.writeUTF(it) }
                d.writeBoolean(e.blocked)
            }
        }
        app.vault.saveSecret("desc", bos.toByteArray())
    }

    fun result(id: String): Desc? {
        ensureLoaded()
        return data[id]?.takeIf { !it.blocked }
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
        return items.filter { !data.containsKey(it.id) }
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
    fun redo(id: String) {
        if (!ready) return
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
        var h = 0L
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val heat = PowerManager.OnThermalStatusChangedListener { s -> if (s >= PowerManager.THERMAL_STATUS_MODERATE) Vlm.abort(true) }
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
                step(if (item.video) "Taking frames from the video" else "Reading the photo")
                val shot = runCatching { frameFor(item) }.getOrNull()
                if (shot == null) {
                    data[item.id] = Desc("", "", emptyList())
                } else {
                    val (frame, isGrid) = shot
                    val (rgb, w, hh) = toRgb(frame, if (isGrid) 640 else 512)
                    frame.recycle()
                    val prompt = if (isGrid) videoPrompt else photoPrompt
                    itemPct = 10
                    step("Looking and writing")
                    var out = timedRun(h, prompt, rgb, w, hh, TEMP, 7)
                    // The small model sometimes just echoes the format; one more go with a little variety fixes most.
                    if (!stopAsked && out.isNotBlank() && parse(out)?.let { it.title.isEmpty() && it.desc.isEmpty() && !it.blocked } == true) {
                        step("Trying once more")
                        out = timedRun(h, prompt, rgb, w, hh, TEMP, 11)
                    }
                    if (stopAsked) break
                    if (timedOut) {
                        lastError = "It took over 5 minutes on \"${item.name}\" and stopped. This phone may be too slow for this describer."
                        data[item.id] = Desc("", "", emptyList())
                        forced.remove(item.id)
                        persist(); rev++
                        break
                    }
                    if (out.isBlank()) {
                        // Cut short, usually by heat. Try this one again.
                        if (hot()) continue
                        data[item.id] = Desc("", "", emptyList())
                    } else {
                        val d = parse(out) ?: Desc("", "", emptyList())
                        data[item.id] = d
                        if (!d.blocked && d.title.isNotEmpty()) rename(item, d.title)
                    }
                }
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
                runCatching { app.vault.frameAt(item.id, (item.durationMs * f).toLong(), 512, fast = true) }.getOrNull()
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
        return (app.vault.frameAt(item.id, at, 768, fast = false) ?: app.vault.thumb(item.id))?.let { it to false }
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
