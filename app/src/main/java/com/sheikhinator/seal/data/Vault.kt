package com.sheikhinator.seal.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import com.sheikhinator.seal.crypto.Chunked
import com.sheikhinator.seal.crypto.Keys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.SecretKey

data class Shelf(
    val id: String,
    val name: String,
    val coverId: String? = null,
    val created: Long = System.currentTimeMillis(),
    val used: Long = System.currentTimeMillis(),
)

data class Item(
    val id: String,
    val colId: String,
    val name: String,
    val video: Boolean,
    val mime: String,
    val size: Long,
    val durationMs: Long,
    val added: Long,
)

data class VaultIndex(val cols: List<Shelf> = emptyList(), val items: List<Item> = emptyList()) {
    fun itemsIn(colId: String) = items.filter { it.colId == colId }
    fun cover(c: Shelf): Item? =
        items.firstOrNull { it.id == c.coverId } ?: items.filter { it.colId == c.id }.maxByOrNull { it.added }
}

/** A file picked for import. */
data class Source(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val tempFile: File? = null,
    val doc: androidx.documentfile.provider.DocumentFile? = null,
)

/**
 * The encrypted store. Everything on disk under files/vault is AES-256-GCM:
 *   index.bin  - collections and item list (JSON, encrypted)
 *   blobs/<id> - the photo or video
 *   thumbs/<id> - a small cover picture
 */
class Vault(private val ctx: Context) {
    private val root = File(ctx.filesDir, "vault").apply { mkdirs() }
    private val blobs = File(root, "blobs").apply { mkdirs() }
    private val thumbs = File(root, "thumbs").apply { mkdirs() }
    private val indexFile = File(root, "index.bin")
    private val key: SecretKey = Keys.dataKey(ctx)
    private val lock = Any()

    private val _index = MutableStateFlow(load())
    val index: StateFlow<VaultIndex> = _index

    private val thumbCache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // ---------------- index ----------------

    private fun load(): VaultIndex {
        if (!indexFile.exists()) return VaultIndex()
        return try {
            val json = Chunked.Reader(indexFile, key, "index").use { String(it.readAll()) }
            val o = JSONObject(json)
            val cols = o.getJSONArray("cols").let { a ->
                (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    Shelf(
                        c.getString("id"), c.getString("name"),
                        if (c.isNull("cover")) null else c.optString("cover"),
                        c.optLong("created"), c.optLong("used")
                    )
                }
            }
            val items = o.getJSONArray("items").let { a ->
                (0 until a.length()).map { i ->
                    val t = a.getJSONObject(i)
                    Item(
                        t.getString("id"), t.getString("col"), t.getString("name"), t.getBoolean("video"),
                        t.optString("mime"), t.optLong("size"), t.optLong("dur"), t.optLong("added")
                    )
                }
            }
            VaultIndex(cols, items)
        } catch (e: Exception) {
            VaultIndex()
        }
    }

    private fun save(ix: VaultIndex) {
        val o = JSONObject()
        o.put("v", 1)
        o.put("cols", JSONArray().apply {
            ix.cols.forEach { c ->
                put(JSONObject().put("id", c.id).put("name", c.name).put("cover", c.coverId ?: JSONObject.NULL)
                    .put("created", c.created).put("used", c.used))
            }
        })
        o.put("items", JSONArray().apply {
            ix.items.forEach { t ->
                put(JSONObject().put("id", t.id).put("col", t.colId).put("name", t.name).put("video", t.video)
                    .put("mime", t.mime).put("size", t.size).put("dur", t.durationMs).put("added", t.added))
            }
        })
        val tmp = File(root, "index.tmp")
        Chunked.encryptBytes(o.toString().toByteArray(), tmp, key, "index")
        tmp.renameTo(indexFile)
    }

    private fun update(f: (VaultIndex) -> VaultIndex) = synchronized(lock) {
        val n = f(_index.value)
        save(n)
        _index.value = n
    }

    // ---------------- collections ----------------

    fun createCollection(name: String): Shelf {
        val c = Shelf(Keys.randomId(), name.trim().ifEmpty { "Untitled" })
        update { it.copy(cols = it.cols + c) }
        return c
    }

    fun renameCollection(id: String, name: String) = update { ix ->
        ix.copy(cols = ix.cols.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })
    }

    fun touchCollection(id: String) = update { ix ->
        ix.copy(cols = ix.cols.map { if (it.id == id) it.copy(used = System.currentTimeMillis()) else it })
    }

    fun setCover(colId: String, itemId: String) = update { ix ->
        ix.copy(cols = ix.cols.map { if (it.id == colId) it.copy(coverId = itemId) else it })
    }

    fun deleteCollection(id: String) {
        val doomed = _index.value.itemsIn(id).map { it.id }
        doomed.forEach { wipeFiles(it) }
        update { ix -> ix.copy(cols = ix.cols.filter { it.id != id }, items = ix.items.filter { it.colId != id }) }
    }

    // ---------------- items ----------------

    fun renameItem(id: String, name: String) = update { ix ->
        ix.copy(items = ix.items.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })
    }

    fun moveItems(ids: Set<String>, toCol: String) = update { ix ->
        ix.copy(items = ix.items.map { if (it.id in ids) it.copy(colId = toCol) else it })
    }

    fun deleteItems(ids: Set<String>) {
        ids.forEach { wipeFiles(it) }
        update { ix ->
            ix.copy(
                items = ix.items.filter { it.id !in ids },
                cols = ix.cols.map { if (it.coverId != null && it.coverId in ids) it.copy(coverId = null) else it }
            )
        }
    }

    private fun wipeFiles(id: String) {
        File(blobs, id).delete()
        File(thumbs, id).delete()
        thumbCache.remove(id)
    }

    fun openReader(id: String) = Chunked.Reader(File(blobs, id), key, id)

    fun readBytes(id: String): ByteArray = openReader(id).use { it.readAll() }

    fun totalBytes(): Long = (blobs.listFiles()?.sumOf { it.length() } ?: 0L) +
            (thumbs.listFiles()?.sumOf { it.length() } ?: 0L)

    fun cachedThumb(id: String): Bitmap? = thumbCache.get(id)

    /** Decrypts a cover picture. Call off the main thread. */
    fun thumb(id: String): Bitmap? {
        thumbCache.get(id)?.let { return it }
        val f = File(thumbs, id)
        if (!f.exists()) return null
        return try {
            val bytes = Chunked.Reader(f, key, "t:$id").use { it.readAll() }
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp != null) thumbCache.put(id, bmp)
            bmp
        } catch (e: Exception) {
            null
        }
    }

    // ---------------- import ----------------

    fun describe(uri: Uri): Source? {
        val cr = ctx.contentResolver
        var name = uri.lastPathSegment ?: "file"
        var size = -1L
        try {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (_: Exception) {
        }
        val mime = cr.getType(uri) ?: guessMime(name)
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) return null
        return Source(uri, name, mime, size)
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Encrypts one file into the vault. Returns the new item. */
    fun import(src: Source, colId: String, onBytes: (Long) -> Unit): Item {
        val id = Keys.randomId()
        val video = src.mime.startsWith("video/")
        val cr = ctx.contentResolver
        var duration = 0L
        // Cover picture first, straight from the original.
        val thumbBmp: Bitmap? = try {
            if (video) {
                MediaMetadataRetriever().let { r ->
                    try {
                        r.setDataSource(ctx, src.uri)
                        duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        r.getScaledFrameAtTime(
                            minOf(1_000_000L, duration * 500L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480
                        ) ?: r.frameAtTime
                    } finally {
                        r.release()
                    }
                }
            } else {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, src.uri)) { dec, info, _ ->
                    val s = maxOf(1, minOf(info.size.width, info.size.height) / 480)
                    dec.setTargetSampleSize(s)
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }
        } catch (e: Exception) {
            null
        }
        val out = File(blobs, id)
        val size = (cr.openInputStream(src.uri) ?: error("Can't open ${src.name}")).use { input ->
            Chunked.encrypt(input.buffered(1 shl 20), out, key, id, onBytes)
        }
        if (thumbBmp != null) {
            val bos = ByteArrayOutputStream()
            centerCrop(thumbBmp, 480).compress(Bitmap.CompressFormat.JPEG, 82, bos)
            Chunked.encryptBytes(bos.toByteArray(), File(thumbs, id), key, "t:$id")
        }
        val item = Item(id, colId, src.name, video, src.mime, size, duration, System.currentTimeMillis())
        update { ix ->
            ix.copy(
                items = ix.items + item,
                cols = ix.cols.map { if (it.id == colId) it.copy(used = System.currentTimeMillis()) else it }
            )
        }
        return item
    }

    private fun centerCrop(b: Bitmap, max: Int): Bitmap {
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        return if (side > max) Bitmap.createScaledBitmap(sq, max, max, true) else sq
    }

    // ---------------- unhide (back to the gallery) ----------------

    /** Decrypts items back into the phone's gallery, then removes them from the vault. */
    fun restoreToGallery(ids: Set<String>): Int {
        val cr = ctx.contentResolver
        var done = 0
        val items = _index.value.items.filter { it.id in ids }
        for (t in items) {
            try {
                val collection = if (t.video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, t.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, t.mime)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (t.video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Restored"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = cr.insert(collection, values) ?: continue
                cr.openOutputStream(uri)?.use { os -> openReader(t.id).use { it.copyTo(os) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                done++
                deleteItems(setOf(t.id))
            } catch (_: Exception) {
            }
        }
        return done
    }
}
