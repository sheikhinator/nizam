package com.sheikh.orbit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipInputStream

/** One game or app in the menu. Either [path] (a file in the app) or [uri] (in his games folder) is set. */
class Entry(val name: String, val title: String, val path: String?, val uri: String?, val iconFile: String?, val size: Long) {
    var icon: Bitmap? = null
    fun load() { if (icon == null && iconFile != null) icon = try { BitmapFactory.decodeFile(iconFile) } catch (e: Exception) { null } }
}

/** Finds games in his chosen folder, and apps on the app's own memory stick, with their real titles and pictures. */
class Library(private val ctx: Context) {
    private val exts = setOf("iso", "cso", "pbp", "elf", "prx", "chd", "zso")
    private val cacheFile = File(ctx.filesDir, "library.json")
    private val iconDir = File(ctx.filesDir, "icons").also { it.mkdirs() }
    private val known = HashMap<String, JSONObject>()

    init {
        try {
            val a = JSONArray(cacheFile.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { known[it.getString("key")] = it }
        } catch (_: Exception) {}
    }

    private fun save() { try { cacheFile.writeText(JSONArray(known.values.toList()).toString()) } catch (_: Exception) {} }

    /** Games in the picked folder (and its folders, three levels deep). */
    fun scanFolder(tree: Uri): List<Entry> {
        val out = ArrayList<Entry>()
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        walk(tree, DocumentsContract.getDocumentId(root), 0, out)
        save()
        return out.sortedBy { it.title.lowercase() }
    }

    private fun walk(tree: Uri, docId: String, depth: Int, out: MutableList<Entry>) {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val dirs = ArrayList<String>()
        try {
            ctx.contentResolver.query(kids, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0); val name = c.getString(1) ?: continue; val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { dirs += id; continue }
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in exts) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val size = c.getLong(3); val mod = c.getLong(4)
                    out += entryFor(name, null, uri, size, mod)
                }
            }
        } catch (_: Exception) {}
        if (depth < 3) for (d in dirs) walk(tree, d, depth + 1, out)
    }

    /** Apps on the memory stick: PSP/GAME/<folder>/EBOOT.PBP, plus loose images in ISO/. */
    fun scanMemoryStick(): List<Entry> {
        val out = ArrayList<Entry>()
        CoreFiles.myApps(ctx).listFiles()?.forEach { dir ->
            val eboot = File(dir, "EBOOT.PBP")
            if (eboot.isFile) out += entryFor(dir.name + ".pbp", eboot, null, eboot.length(), eboot.lastModified())
        }
        File(CoreFiles.saves(ctx), "ISO").listFiles()?.forEach { f ->
            if (f.isFile && f.extension.lowercase() in exts) out += entryFor(f.name, f, null, f.length(), f.lastModified())
        }
        save()
        return out.sortedBy { it.title.lowercase() }
    }

    private fun entryFor(name: String, file: File?, uri: Uri?, size: Long, mod: Long): Entry {
        val key = (file?.absolutePath ?: uri.toString()) + "|" + size + "|" + mod
        val j = known[key] ?: run {
            val info = try {
                val r: Reader? = if (file != null) FileInputStream(file).let { s -> ChannelReader(s.channel, s) }
                else ctx.contentResolver.openFileDescriptor(uri!!, "r")?.let { pfd ->
                    val s = FileInputStream(pfd.fileDescriptor); ChannelReader(s.channel) { s.close(); pfd.close() }
                }
                r?.use { GameInfo.read(it, name) }
            } catch (e: Exception) { null }
            var iconPath: String? = null
            info?.icon?.let { bytes ->
                val f = File(iconDir, key.hashCode().toUInt().toString(16) + ".png")
                try { f.writeBytes(bytes); iconPath = f.absolutePath } catch (_: Exception) {}
            }
            val o = JSONObject().put("key", key).put("title", info?.title?.takeIf { it.isNotBlank() } ?: prettyName(name))
            iconPath?.let { o.put("icon", it) }
            known[key] = o
            o
        }
        return Entry(name, j.optString("title", prettyName(name)), file?.absolutePath, uri?.toString(), j.optString("icon").ifBlank { null }, size)
    }

    private fun prettyName(n: String) = n.substringBeforeLast('.').replace('_', ' ').trim()

    /** Copies an app he picked onto the memory stick. A .zip is unpacked; a lone .pbp gets its own folder. */
    fun addApp(uri: Uri, name: String): String {
        val lower = name.lowercase()
        val apps = CoreFiles.myApps(ctx)
        when {
            lower.endsWith(".pbp") -> {
                val folder = File(apps, safe(name.substringBeforeLast('.')).ifBlank { "APP" }).also { it.mkdirs() }
                copy(uri, File(folder, "EBOOT.PBP"))
                return "Added ${name.substringBeforeLast('.')} to My apps."
            }
            lower.endsWith(".iso") || lower.endsWith(".cso") -> {
                copy(uri, File(CoreFiles.saves(ctx), "ISO/${safe(name.substringBeforeLast('.'))}.${lower.substringAfterLast('.')}"))
                return "Added ${name.substringBeforeLast('.')} to My apps."
            }
            lower.endsWith(".zip") -> {
                val tmp = File(ctx.cacheDir, "add.zip"); copy(uri, tmp)
                try {
                    // Find where EBOOT.PBP sits, so the app's folder keeps its own files around it.
                    var ebootDir: String? = null
                    ZipInputStream(tmp.inputStream()).use { z ->
                        while (true) { val e = z.nextEntry ?: break
                            if (!e.isDirectory && e.name.substringAfterLast('/').equals("EBOOT.PBP", true)) {
                                val d = e.name.substringBeforeLast('/', ""); if (ebootDir == null || d.length < ebootDir!!.length) ebootDir = d }
                        }
                    }
                    val base = ebootDir ?: return "That zip has no EBOOT.PBP inside, so it isn't a PSP app."
                    val parent = base.substringBeforeLast('/', "")
                    val folderName = safe(base.substringAfterLast('/').ifBlank { name.substringBeforeLast('.') })
                    val target = File(apps, folderName)
                    ZipInputStream(tmp.inputStream()).use { z ->
                        while (true) { val e = z.nextEntry ?: break
                            if (!e.name.startsWith(if (base.isEmpty()) "" else "$base/") && base.isNotEmpty()) continue
                            val rel = if (base.isEmpty()) e.name else e.name.removePrefix("$base/")
                            if (rel.isEmpty() || rel.contains("..")) continue
                            val out = File(target, rel)
                            if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { z.copyTo(it) } }
                        }
                    }
                    if (parent.isNotEmpty()) {} // the folders above the app's own are not needed
                    return "Added $folderName to My apps."
                } finally { tmp.delete() }
            }
            else -> return "That file isn't a PSP app. Pick a .pbp, .iso, .cso or a .zip with an EBOOT.PBP inside."
        }
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9 _.-]"), "_").trim().take(60)

    private fun copy(uri: Uri, to: File) {
        to.parentFile?.mkdirs()
        ctx.contentResolver.openInputStream(uri)!!.use { i -> to.outputStream().use { i.copyTo(it) } }
    }
}
