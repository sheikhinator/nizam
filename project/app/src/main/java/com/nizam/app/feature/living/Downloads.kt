package com.nizam.app.feature.living

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * Downloads of anything publicly and legally available: books, papers, manuals, datasets, music under free
 * licences, apps from their makers. In the background, with progress, resuming where a broken download
 * stopped, Wi-Fi only when asked. Every file is scanned by the shield before it can be opened. APKs are
 * kept, never installed without a yes. Pirated copies are never looked for.
 */
object Downloads {
    data class Job(val id: Long, val url: String, val name: String, val path: String, val total: Long, val done: Long,
                   val state: String, val note: String = "") {
        val pct get() = if (total > 0) (done * 100 / total).toInt() else -1
        val kind get() = kindOf(name)
    }

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun dir(c: Context) = File(c.filesDir, "living/downloads").apply { mkdirs() }

    private fun upsert(j: Job) { _jobs.value = _jobs.value.filter { it.id != j.id } + j }

    fun kindOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "pdf"; "epub", "mobi", "azw3", "fb2" -> "book"
        "jpg", "jpeg", "png", "webp", "gif", "svg" -> "image"
        "mp3", "m4a", "ogg", "flac", "wav", "opus" -> "audio"
        "mp4", "mkv", "webm", "mov" -> "video"
        "csv", "xlsx", "xls", "tsv", "parquet", "json" -> "table"
        "zip", "7z", "tar", "gz", "rar" -> "archive"
        "apk", "xapk", "apks" -> "apk"
        "txt", "md", "srt", "html", "xml" -> "text"
        "doc", "docx", "odt" -> "document"
        "ppt", "pptx", "odp" -> "slides"
        else -> "file"
    }

    private fun onWifi(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private fun nameFrom(url: String, disposition: String?): String {
        disposition?.let { d -> Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.let { return clean(URLDecoder.decode(it, "UTF-8")) } }
        val last = url.substringBefore('?').substringAfterLast('/').ifBlank { "download" }
        return clean(runCatching { URLDecoder.decode(last, "UTF-8") }.getOrDefault(last))
    }

    private fun clean(n: String) = n.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { "download" }

    private fun unique(c: Context, name: String): File {
        var f = File(dir(c), name); var i = 1
        while (f.exists()) { f = File(dir(c), name.substringBeforeLast('.') + " ($i)" + (if (name.contains('.')) "." + name.substringAfterLast('.') else "")); i++ }
        return f
    }

    /** Starts a download in the background and returns at once. */
    fun start(c: Context, url: String, name: String? = null, wifiOnly: Boolean = false): Job {
        val id = System.currentTimeMillis()
        val j = Job(id, url, name ?: nameFrom(url, null), "", -1, 0, "waiting")
        upsert(j)
        scope.launch { fetch(c, url, name, wifiOnly, id) }
        return j
    }

    /** Downloads now and waits. Resumes a part-file left by an earlier try. */
    suspend fun fetch(c: Context, url: String, name: String? = null, wifiOnly: Boolean = false, id: Long = System.currentTimeMillis()): Job = withContext(Dispatchers.IO) {
        if (Shield.badUrl(c, url)) return@withContext Job(id, url, name ?: "file", "", -1, 0, "blocked", "That link is on the list of known malware links.").also { upsert(it) }
        if (wifiOnly && !onWifi(c)) return@withContext Job(id, url, name ?: "file", "", -1, 0, "waiting", "Waiting for Wi-Fi.").also { upsert(it) }
        var job = Job(id, url, name ?: nameFrom(url, null), "", -1, 0, "running")
        upsert(job)
        try {
            val part = File(dir(c), ".part-" + Integer.toHexString(url.hashCode()))
            val have = if (part.exists()) part.length() else 0L
            val con = (URL(url).openConnection(NetRoute.proxy()) as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0")
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            val code = con.responseCode
            if (code >= 400) throw IllegalStateException("The site said $code.")
            val resumed = code == 206
            val finalName = name ?: nameFrom(con.url.toString(), con.getHeaderField("Content-Disposition"))
            val total = (con.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L).let { if (it > 0 && resumed) it + have else it }
            job = job.copy(name = finalName, total = total, done = if (resumed) have else 0)
            upsert(job)
            con.inputStream.use { input ->
                java.io.FileOutputStream(part, resumed).use { out ->
                    val b = ByteArray(1 shl 16); var done = job.done; var tick = 0L
                    while (true) {
                        val n = input.read(b); if (n < 0) break
                        out.write(b, 0, n); done += n
                        if (done - tick > 256 * 1024) { tick = done; job = job.copy(done = done); upsert(job) }
                    }
                    job = job.copy(done = done)
                }
            }
            finish(c, job, part)
        } catch (e: Exception) {
            job.copy(state = "failed", note = e.message ?: "The download broke off. Ask again and it picks up where it stopped.").also { upsert(it) }
        }
    }

    /** A download the browser started (a site's own Download button). */
    fun saveStream(c: Context, url: String, name: String?, body: InputStream, length: Long) {
        val id = System.currentTimeMillis()
        scope.launch {
            var job = Job(id, url, name ?: nameFrom(url, null), "", length, 0, "running")
            upsert(job)
            runCatching {
                val part = File(dir(c), ".part-$id")
                body.use { input -> part.outputStream().use { out -> val b = ByteArray(1 shl 16); var d = 0L
                    while (true) { val n = input.read(b); if (n < 0) break; out.write(b, 0, n); d += n; if (d % (512 * 1024) < n) { job = job.copy(done = d); upsert(job) } }
                    job = job.copy(done = d) } }
                finish(c, job, part)
            }.onFailure { upsert(job.copy(state = "failed", note = it.message ?: "failed")) }
        }
    }

    private fun finish(c: Context, job0: Job, part: File): Job {
        val f = unique(c, job0.name)
        part.renameTo(f)
        val v = Shield.check(c, f)
        val job = if (!v.safe) job0.copy(path = "", state = "blocked", note = "Atlas's shield stopped it: ${v.why}.")
        else job0.copy(path = f.path, state = "done", note = if (job0.kind == "apk") "Saved. Apps are never installed without your yes." else "")
        upsert(job)
        Vault.of(c).let { vault ->
            if (job.state == "done") { val n = vault.touch("file", f.name, "Downloaded from ${job.url}"); vault.link(n, vault.touch("site", runCatching { URL(job.url).host }.getOrDefault("web")), "from") }
            vault.log("download", "${job.state}: ${job.name}")
        }
        return job
    }

    /** Opens a downloaded file in the app that handles its type. */
    fun open(c: Context, f: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** Copies a file to the phone's own Downloads folder, when the user asks. */
    fun toPhone(c: Context, f: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 29) return false
        val values = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, f.name); put(MediaStore.Downloads.RELATIVE_PATH, "Download/Atlas") }
        val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        c.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        true
    }.getOrDefault(false)

    /**
     * Finds a free, legal copy of what's asked for: Project Gutenberg and the Internet Archive for books and
     * public-domain works, then the open web for files the makers share themselves. Returns a direct link and where it's from.
     */
    suspend fun findPublic(query: String, type: String = ""): Pair<String, String>? = withContext(Dispatchers.IO) {
        fun json(url: String) = runCatching { JSONObject((URL(url).openConnection(NetRoute.proxy()) as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; setRequestProperty("User-Agent", "Atlas/1.0") }.inputStream.bufferedReader().readText()) }.getOrNull()
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        if (type.isBlank() || type == "book") {
            json("https://gutendex.com/books/?search=$q")?.optJSONArray("results")?.optJSONObject(0)?.let { b ->
                val f = b.optJSONObject("formats")
                val link = listOf("application/epub+zip", "application/pdf", "text/plain; charset=utf-8", "text/plain; charset=us-ascii").firstNotNullOfOrNull { f?.optString(it)?.takeIf { s -> s.isNotBlank() } }
                if (link != null) return@withContext link to "Project Gutenberg (public domain): ${b.optString("title")}"
            }
            json("https://archive.org/advancedsearch.php?q=$q+AND+mediatype%3Atexts+AND+(licenseurl%3A*creativecommons*+OR+collection%3Aopensource+OR+collection%3Aamericana)&fl%5B%5D=identifier&fl%5B%5D=title&rows=1&output=json")
                ?.optJSONObject("response")?.optJSONArray("docs")?.optJSONObject(0)?.let { d ->
                    val id = d.optString("identifier")
                    val files = json("https://archive.org/metadata/$id")?.optJSONArray("files")
                    if (files != null) for (i in 0 until files.length()) {
                        val n = files.optJSONObject(i)?.optString("name").orEmpty()
                        if (n.endsWith(".pdf", true) || n.endsWith(".epub", true)) return@withContext "https://archive.org/download/$id/${java.net.URLEncoder.encode(n, "UTF-8").replace("+", "%20")}" to "Internet Archive (free licence): ${d.optString("title")}"
                    }
                }
        }
        val ext = when (type) { "book", "pdf", "" -> "pdf"; "table" -> "csv"; "slides" -> "pptx"; else -> type }
        com.nizam.app.net.WebSearch.search("$query filetype:$ext", 8).firstOrNull { h ->
            h.url.substringBefore('?').endsWith(".$ext", true) && !Regex("libgen|z-lib|zlibrary|pdfdrive|torrent|warez|crack", RegexOption.IGNORE_CASE).containsMatchIn(h.url)
        }?.let { return@withContext it.url to it.title }
        null
    }

    fun summary(): String {
        val l = _jobs.value.takeLast(6)
        if (l.isEmpty()) return "No downloads yet."
        return l.joinToString("\n") { j -> "${j.name}: " + when (j.state) { "running" -> if (j.pct >= 0) "${j.pct}%" else "downloading"; "done" -> "done"; else -> j.state + (if (j.note.isNotBlank()) " (${j.note})" else "") } }
    }
}
