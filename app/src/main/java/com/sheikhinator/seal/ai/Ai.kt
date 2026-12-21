package com.sheikhinator.seal.ai

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sheikhinator.seal.SealApp
import com.sheikhinator.seal.data.Item
import com.sheikhinator.seal.data.Source
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.exp

/**
 * Everything the AI does, on the phone only: smart covers, titles, tags, search by description,
 * look-alikes, collection suggestions and video highlights. Works only once the model file is added.
 */
class Ai(private val app: SealApp) {
    companion object {
        const val MODEL_URL = "https://github.com/sheikhinator/nizam/releases/download/seal-ai-model-1/seal-ai-model.zip"
        const val MODEL_SHA = "40cfd168d33e486b6bf981eef7d2a97c1fb64d15a51b211d82a23f8aba3c409c"
        const val MODEL_MB = 148
        private val FILES = setOf("vision.onnx", "text.onnx", "vocab.json", "merges.txt")
        internal val GENERIC = listOf(
            Regex("(?i)^(img|vid|pxl|dsc|dscn|dcim|mvimg|screenshot|screen[_ -]?recording|video|image|photo|pic|mov|cap|cam|wa|wp|telegram|tg|snapchat|signal|received|record|rec|clip|file|download)[\\W_]*[\\w\\- ()]*\\.\\w+$"),
            Regex("^[\\d_\\- ().]+\\.\\w+$"),
            Regex("(?i)^[0-9a-f\\-_]{12,}\\.\\w+$"),
        )
    }

    /**
     * What the AI learned about one item. [maybe] holds explicit tags it isn't sure of; they only show once
     * the describer agrees. [key] is the clearest moment of a video.
     */
    class Entry(
        val emb: FloatArray, val tags: List<String>, val highlights: LongArray, val titled: Boolean,
        val maybe: List<String> = emptyList(), val key: Long = -1L, val title: String = "",
    )

    private class Picked(val sure: List<String>, val maybe: List<String>)

    private val dir = File(app.filesDir, "ai")

    /** True once the model file has been added and checked. */
    var ready by mutableStateOf(File(dir, "ok").exists())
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

    /** Bumped whenever tags or vectors change, so screens refresh. */
    var rev by mutableIntStateOf(0)
        private set

    private val data = ConcurrentHashMap<String, Entry>()
    @Volatile private var loaded = false
    /** Saved before the stricter tag rules; retagged once the model is on. */
    @Volatile private var stale = false
    private var clip: Clip? = null
    private var labels: Map<String, FloatArray>? = null
    private var baseline: FloatArray? = null
    private var lastQuery: Pair<String, FloatArray>? = null

    // ---------------- model ----------------

    @Synchronized
    private fun model(): Clip? {
        if (!ready) return null
        clip?.let { return it }
        return try {
            Clip(dir).also { clip = it }
        } catch (e: Throwable) {
            installMsg = "The AI model couldn't start. Add the model file again."
            null
        }
    }

    /** Copies the downloaded model file in, after checking it is exactly the Seal model. */
    fun install(uri: Uri) {
        if (installing) return
        installing = true
        installMsg = "Checking the file…"
        app.io.launch {
            val tmp = File(app.cacheDir, "model.zip")
            val stage = File(app.filesDir, "ai.tmp")
            try {
                val md = MessageDigest.getInstance("SHA-256")
                (app.contentResolver.openInputStream(uri) ?: error("can't open")).use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            md.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                    }
                }
                val sha = md.digest().joinToString("") { "%02x".format(it) }
                if (sha != MODEL_SHA) {
                    installMsg = "That isn't the Seal AI model file. Tap Get AI model and download it again."
                    return@launch
                }
                installMsg = "Adding the model…"
                stage.deleteRecursively()
                stage.mkdirs()
                ZipInputStream(tmp.inputStream().buffered()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.name in FILES) File(stage, e.name).outputStream().use { z.copyTo(it) }
                    }
                }
                if (FILES.any { !File(stage, it).exists() }) {
                    installMsg = "The model file is incomplete. Download it again."
                    return@launch
                }
                synchronized(this@Ai) {
                    clip?.close()
                    clip = null
                    labels = null
                    dir.deleteRecursively()
                    stage.renameTo(dir)
                    File(dir, "ok").writeText(sha)
                    ready = true
                }
                installMsg = null
                kick()
            } catch (e: Exception) {
                installMsg = "Couldn't add the model. Try again."
            } finally {
                tmp.delete()
                stage.deleteRecursively()
                installing = false
            }
        }
    }

    /** Removes the model. What it already learned stays. */
    fun remove() {
        synchronized(this) {
            clip?.close()
            clip = null
            labels = null
            dir.deleteRecursively()
            ready = false
        }
        rev++
    }

    // ---------------- stored results (encrypted with the vault key) ----------------

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(data) {
            if (loaded) return
            runCatching {
                val bytes = app.vault.loadSecret("ai") ?: return@runCatching
                DataInputStream(ByteArrayInputStream(bytes)).use { d ->
                    val ver = d.readInt()
                    if (ver != 1 && ver != 2) return@runCatching
                    stale = ver == 1
                    repeat(d.readInt()) {
                        val id = d.readUTF()
                        val emb = FloatArray(d.readInt()) { d.readFloat() }
                        val tags = List(d.readInt()) { d.readUTF() }
                        val hl = LongArray(d.readInt()) { d.readLong() }
                        val titled = d.readBoolean()
                        if (ver == 2) {
                            val maybe = List(d.readInt()) { d.readUTF() }
                            val key = d.readLong()
                            val title = d.readUTF()
                            data[id] = Entry(emb, tags, hl, titled, maybe, key, title)
                        } else {
                            data[id] = Entry(emb, tags, hl, titled)
                        }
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
                d.writeUTF(id)
                d.writeInt(e.emb.size)
                e.emb.forEach { d.writeFloat(it) }
                d.writeInt(e.tags.size)
                e.tags.forEach { d.writeUTF(it) }
                d.writeInt(e.highlights.size)
                e.highlights.forEach { d.writeLong(it) }
                d.writeBoolean(e.titled)
                d.writeInt(e.maybe.size)
                e.maybe.forEach { d.writeUTF(it) }
                d.writeLong(e.key)
                d.writeUTF(e.title)
            }
        }
        app.vault.saveSecret("ai", bos.toByteArray())
    }

    fun entry(id: String): Entry? {
        ensureLoaded()
        return data[id]
    }

    /** Explicit tags and the describer words that confirm them. */
    private val confirm = mapOf(
        "Nude" to Regex("(?i)\\b(nude|naked|bare|undressed)"),
        "Topless" to Regex("(?i)\\b(topless|breasts?|bare chest|nude|naked)"),
        "Explicit" to Regex("(?i)\\b(sex|intercourse|penetrat|explicit|thrust)"),
        "Oral" to Regex("(?i)\\b(oral|blowjob|fellatio|cunnilingus)"),
        "Solo play" to Regex("(?i)\\b(masturbat|touching (her|him|them)sel|finger|vibrator|toy)"),
        "Intimate" to Regex("(?i)\\b(intimate|sex|making love|kiss|embrac|caress)"),
    )

    /** Every tag an item has: the sure AI tags and the describer's, minus any you removed, plus your own. */
    fun tagsOf(id: String): List<String> {
        val e = entry(id)
        val d = app.describer.result(id)
        val out = LinkedHashMap<String, String>()
        e?.tags?.forEach { out[it.lowercase()] = it }
        if (e != null && d != null) {
            val text = d.title + " " + d.desc + " " + d.tags.joinToString(" ")
            e.maybe.filter { confirm[it]?.containsMatchIn(text) == true }.forEach { out[it.lowercase()] = it }
        }
        d?.tags?.forEach { if (it.lowercase() !in out) out[it.lowercase()] = it }
        val hidden = app.userTags.hiddenOn(id)
        hidden.forEach { out.remove(it) }
        app.userTags.addedTo(id).forEach { out[it.lowercase()] = it }
        return out.values.toList()
    }

    /** True if a typed search matches the item's tags, title or description. */
    fun matches(id: String, q: String): Boolean {
        if (tagsOf(id).any { it.contains(q, true) }) return true
        val d = app.describer.result(id) ?: return false
        return d.desc.contains(q, true) || d.title.contains(q, true)
    }

    /** True if the item still has a name the AI may replace: a camera name, or one the AI gave it. */
    fun isAutoName(item: Item): Boolean {
        if (GENERIC.any { it.matches(item.name) }) return true
        val e = entry(item.id) ?: return false
        if (!e.titled) return false
        val base = item.name.substringBeforeLast('.')
        return base == e.title || base == titleFor(e.tags)
    }

    /** Notes that the describer named this item. */
    fun markTitled(id: String, title: String) {
        ensureLoaded()
        val e = data[id]
        if (e != null) data[id] = Entry(e.emb, e.tags, e.highlights, true, e.maybe, e.key, title)
        persistSafe()
    }

    /** Lets screens refresh after the describer or your tags change. */
    fun touch() { rev++ }

    private fun persistSafe() = runCatching { persist() }

    // ---------------- going through the vault ----------------

    /** Looks at every item the AI hasn't seen yet, in the background. */
    fun kick() {
        if (!ready) { app.describer.kick(); return }
        if (working) return
        working = true
        app.io.launch {
            try {
                ensureLoaded()
                val items = app.vault.index.value.items
                val ids = items.map { it.id }.toSet()
                val gone = data.keys.filter { it !in ids }
                gone.forEach { data.remove(it) }
                if (gone.isNotEmpty()) app.userTags.forget(gone)
                if (stale && model() != null) {
                    for ((id, e) in data.entries.toList()) {
                        val p = tagsFor(e.emb)
                        data[id] = Entry(e.emb, p.sure, e.highlights, e.titled, p.maybe, e.key, e.title)
                    }
                    stale = false
                    persist()
                }
                val list = items.filter { !data.containsKey(it.id) }
                todo = list.size
                done = 0
                if (list.isNotEmpty() && model() != null) {
                    for ((n, item) in list.withIndex()) {
                        if (!ready) break
                        runCatching { look(item) }
                        done = n + 1
                        if ((n + 1) % 15 == 0) {
                            persist()
                            rev++
                        }
                    }
                }
                if (list.isNotEmpty() || gone.isNotEmpty()) persist()
            } catch (_: Throwable) {
            } finally {
                todo = 0
                working = false
                rev++
                app.describer.kick()
            }
        }
    }

    private fun look(item: Item) {
        val c = model() ?: return
        if (!item.video) {
            val bmp = app.vault.photo(item.id, 448) ?: app.vault.thumb(item.id) ?: return
            finish(item, c.image(bmp), LongArray(0), -1L)
            return
        }
        val d = item.durationMs
        if (d <= 0) {
            val bmp = app.vault.thumb(item.id) ?: return
            finish(item, c.image(bmp), LongArray(0), -1L)
            return
        }
        val n = if (d < 20_000) 4 else 8
        val frames = (0 until n).mapNotNull { i ->
            val t = d * (2 * i + 1) / (2 * n)
            app.vault.frameAt(item.id, t, 360, fast = true)?.let { Triple(t, it, c.image(it)) }
        }
        if (frames.isEmpty()) {
            val bmp = app.vault.thumb(item.id) ?: return
            finish(item, c.image(bmp), LongArray(0), -1L)
            return
        }
        val mean = FloatArray(frames[0].third.size)
        frames.forEach { f -> for (i in mean.indices) mean[i] += f.third[i] }
        Clip.norm(mean)
        val quality = frames.map { quality(it.second) }
        // Smart cover: the clearest, best-lit frame.
        if (app.prefs.smartCovers) {
            val best = quality.indices.maxByOrNull { quality[it] } ?: 0
            app.vault.frameAt(item.id, frames[best].first, 720, fast = false)?.let { app.vault.setThumb(item.id, it) }
        }
        // Highlights: up to four frames that differ most from each other.
        val picked = mutableListOf(quality.indices.maxByOrNull { quality[it] } ?: 0)
        while (picked.size < minOf(4, frames.size)) {
            val next = frames.indices.filter { it !in picked }.maxByOrNull { i ->
                picked.minOf { j -> 1f - Clip.dot(frames[i].third, frames[j].third) }
            } ?: break
            picked += next
        }
        val hl = picked.map { frames[it].first }.sorted().toLongArray()
        val key = frames[picked[0]].first
        frames.forEach { it.second.recycle() }
        finish(item, mean, hl, key)
    }

    /** Sharp and well-lit scores high. */
    private fun quality(b: Bitmap): Float {
        val s = 64
        val small = Bitmap.createScaledBitmap(b, s, s, true)
        val px = IntArray(s * s)
        small.getPixels(px, 0, s, 0, 0, s, s)
        val lum = FloatArray(s * s) { i ->
            val c = px[i]
            (0.299f * ((c shr 16) and 0xff) + 0.587f * ((c shr 8) and 0xff) + 0.114f * (c and 0xff)) / 255f
        }
        var lap = 0f
        for (y in 1 until s - 1) for (x in 1 until s - 1) {
            val i = y * s + x
            val v = 4 * lum[i] - lum[i - 1] - lum[i + 1] - lum[i - s] - lum[i + s]
            lap += v * v
        }
        val mean = lum.average().toFloat()
        val light = (1f - abs(mean - 0.5f) * 1.6f).coerceAtLeast(0.05f)
        return lap * light
    }

    private fun finish(item: Item, emb: FloatArray, hl: LongArray, key: Long) {
        val p = tagsFor(emb)
        var titled = false
        var given = ""
        // The describer writes better titles; only name it here if the describer isn't on.
        if (app.prefs.aiTitles && !app.describer.ready && GENERIC.any { it.matches(item.name) }) {
            val title = titleFor(p.sure)
            if (title != null) {
                val ext = item.name.substringAfterLast('.', "").let { if (it.isNotEmpty() && it.length <= 5) ".$it" else "" }
                app.vault.renameItem(item.id, title + ext)
                titled = true
                given = title
            }
        }
        data[item.id] = Entry(emb, p.sure, hl, titled, p.maybe, key, given)
    }

    // ---------------- tags and titles ----------------

    @Synchronized
    private fun labelVectors(): Map<String, FloatArray>? {
        labels?.let { return it }
        val c = model() ?: return null
        val m = HashMap<String, FloatArray>()
        for (g in TagVocab.groups) for (t in g.tags) {
            val acc = FloatArray(512)
            t.prompts.forEach { p -> val v = c.text(p); for (i in acc.indices) if (i < v.size) acc[i] += v[i] }
            m[t.label] = Clip.norm(acc)
        }
        baseline = c.text(TagVocab.BASELINE)
        labels = m
        return m
    }

    private fun tagsFor(emb: FloatArray): Picked {
        val lv = labelVectors() ?: return Picked(emptyList(), emptyList())
        val base = baseline?.let { Clip.dot(emb, it) } ?: 0.2f
        val out = mutableListOf<String>()
        val maybe = mutableListOf<String>()
        fun add(label: String, p: Float) {
            if (label in confirm && p <= 0.8f) maybe += label else out += label
        }
        for (g in TagVocab.groups) {
            val sims = g.tags.map { Clip.dot(emb, lv.getValue(it.label)) }
            val mx = sims.max()
            val exps = sims.map { exp(100f * (it - mx)) }
            val sum = exps.sum()
            val prob = exps.map { it / sum }
            if (g.single) {
                val i = sims.indices.maxBy { sims[it] }
                if (prob[i] > 0.55f && sims[i] > base) add(g.tags[i].label, prob[i])
            } else {
                g.tags.indices
                    .filter { prob[it] > 0.35f && sims[it] > base + 0.02f }
                    .sortedByDescending { sims[it] }
                    .take(2)
                    .forEach { add(g.tags[it].label, prob[it]) }
            }
        }
        return Picked(out, maybe)
    }

    private fun titleFor(tags: List<String>): String? {
        val scene = TagVocab.groups[0].tags.map { it.label }.firstOrNull { it in tags }
        val main = (TagVocab.groups[3].tags + TagVocab.groups[2].tags).map { it.label }.firstOrNull { it in tags }
            ?: TagVocab.groups[1].tags.map { it.label }.firstOrNull { it in tags }
        return when {
            main != null && scene != null -> "$main, ${scene.lowercase()}"
            main != null -> main
            scene != null -> scene
            else -> null
        }
    }

    /** Tags in use among [ids], most common first. */
    fun tagsIn(ids: Collection<String>): List<String> {
        ensureLoaded()
        val count = HashMap<String, Int>()
        ids.forEach { id -> tagsOf(id).forEach { count[it] = (count[it] ?: 0) + 1 } }
        return count.entries.sortedByDescending { it.value }.take(16).map { it.key }
    }

    // ---------------- search by description ----------------

    /** Items among [ids] that look like [query], best first, with their scores. */
    fun search(query: String, ids: Collection<String>): Map<String, Float> {
        val q = query.trim()
        if (q.length < 3 || !ready) return emptyMap()
        ensureLoaded()
        val v = lastQuery?.takeIf { it.first == q }?.second ?: (model()?.text(q) ?: return emptyMap()).also { lastQuery = q to it }
        val scored = ids.mapNotNull { id -> data[id]?.let { id to Clip.dot(it.emb, v) } }
        if (scored.isEmpty()) return emptyMap()
        val best = scored.maxOf { it.second }
        val cut = maxOf(0.215f, best - 0.05f)
        return scored.filter { it.second >= cut }.sortedByDescending { it.second }.toMap()
    }

    // ---------------- look-alikes ----------------

    /** Groups of near-identical items; the first in each group is the one to keep. */
    fun lookAlikes(items: List<Item>): List<List<Item>> {
        ensureLoaded()
        val list = items.filter { data.containsKey(it.id) }
        val parent = IntArray(list.size) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var y = x
            while (parent[y] != r) { val n = parent[y]; parent[y] = r; y = n }
            return r
        }
        val embs = list.map { data.getValue(it.id).emb }
        for (i in list.indices) for (j in i + 1 until list.size) {
            if (list[i].video != list[j].video) continue
            if (Clip.dot(embs[i], embs[j]) >= 0.955f) {
                val a = find(i)
                val b = find(j)
                if (a != b) parent[b] = a
            }
        }
        return list.indices.groupBy { find(it) }.values
            .filter { it.size > 1 }
            .map { g -> g.map { list[it] }.sortedByDescending { it.size } }
            .sortedByDescending { it.size }
    }

    // ---------------- collection suggestion ----------------

    /** The collection these files fit best, if one clearly fits. */
    fun suggest(sources: List<Source>): String? {
        if (!ready) return null
        ensureLoaded()
        val c = model() ?: return null
        val ix = app.vault.index.value
        val cents = ix.cols.mapNotNull { col ->
            val es = ix.itemsIn(col.id).mapNotNull { data[it.id]?.emb }
            if (es.size < 2) null else {
                val m = FloatArray(es[0].size)
                es.forEach { e -> for (i in m.indices) m[i] += e[i] }
                col.id to Clip.norm(m)
            }
        }
        if (cents.size < 2) return null
        val vs = sources.take(5).mapNotNull { s -> runCatching { previewOf(s) }.getOrNull()?.let { c.image(it) } }
        if (vs.isEmpty()) return null
        val m = FloatArray(vs[0].size)
        vs.forEach { e -> for (i in m.indices) m[i] += e[i] }
        Clip.norm(m)
        val best = cents.maxBy { Clip.dot(m, it.second) }
        return if (Clip.dot(m, best.second) >= 0.6f) best.first else null
    }

    private fun previewOf(s: Source): Bitmap? = if (s.mime.startsWith("video/")) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(app, s.uri)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            r.getScaledFrameAtTime(d * 500L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
        } finally {
            r.release()
        }
    } else {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, s.uri)) { dec, info, _ ->
            dec.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 360))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
}
