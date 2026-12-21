package com.sheikhinator.seal.data

import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import com.sheikhinator.seal.SealApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Runs imports in the background so they keep going if you leave the screen. */
class Importer(private val app: SealApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var running by mutableStateOf(false)
        private set
    var done by mutableIntStateOf(0)
        private set
    var total by mutableIntStateOf(0)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)

    /** The system's "allow Seal to delete these?" prompt, waiting to be shown. */
    var pendingDelete by mutableStateOf<IntentSender?>(null)

    fun describeAll(uris: List<Uri>): List<Source> = uris.mapNotNull { app.vault.describe(it) }

    /** Every photo and video inside a picked folder, including sub-folders. */
    fun scanFolder(tree: Uri): List<Source> {
        val root = DocumentFile.fromTreeUri(app, tree) ?: return emptyList()
        val out = mutableListOf<Source>()
        fun walk(d: DocumentFile, depth: Int) {
            if (depth > 8) return
            for (f in d.listFiles()) {
                if (f.isDirectory) walk(f, depth + 1)
                else {
                    val mime = f.type ?: ""
                    if (mime.startsWith("image/") || mime.startsWith("video/")) {
                        out += Source(f.uri, f.name ?: "file", mime, f.length(), doc = f)
                    }
                }
            }
        }
        walk(root, 0)
        return out
    }

    fun run(sources: List<Source>, colId: String, removeOriginals: Boolean, colName: String) {
        if (running || sources.isEmpty()) return
        running = true
        total = sources.size
        done = 0
        progress = 0f
        message = null
        scope.launch {
            val ok = mutableListOf<Source>()
            var failed = 0
            var dupes = 0
            val allBytes = sources.sumOf { maxOf(it.size, 0L) }.coerceAtLeast(1L)
            var before = 0L
            for (s in sources) {
                try {
                    val added = app.vault.import(s, colId) { b ->
                        val p = ((before + b).toFloat() / allBytes).coerceIn(0f, 1f)
                        if (p - progress > 0.004f) progress = p
                    }
                    if (added == null) dupes++
                    ok += s
                } catch (e: Exception) {
                    failed++
                }
                before += maxOf(s.size, 0L)
                s.tempFile?.delete()
                done++
            }
            progress = 1f

            var removed = 0
            val media = mutableListOf<Uri>()
            if (removeOriginals) {
                for (s in ok) {
                    if (s.tempFile != null) continue
                    val doc = s.doc
                    if (doc != null) {
                        if (runCatching { doc.delete() }.getOrDefault(false)) removed++
                    } else {
                        val m = if (s.uri.authority == MediaStore.AUTHORITY) s.uri else runCatching { MediaStore.getMediaUri(app, s.uri) }.getOrNull()
                        if (m != null) media += m
                        else if (runCatching { DocumentsContract.deleteDocument(app.contentResolver, s.uri) }.getOrDefault(false)) removed++
                    }
                }
            }
            val parts = mutableListOf("${ok.size - dupes} added to $colName")
            if (dupes > 0) parts += "$dupes already in the vault, skipped"
            if (failed > 0) parts += "$failed couldn't be read"
            if (removed > 0) parts += "$removed originals removed"
            message = parts.joinToString(". ") + "."
            if (media.isNotEmpty()) {
                pendingDelete = runCatching {
                    MediaStore.createDeleteRequest(app.contentResolver, media).intentSender
                }.getOrNull()
            }
            running = false
            app.ai.kick()
        }
    }
}
