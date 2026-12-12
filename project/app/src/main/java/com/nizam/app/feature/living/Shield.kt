package com.nizam.app.feature.living

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Atlas's antivirus, for Atlas's own files and its own browser. The approach of the open-source Hypatia
 * scanner: fingerprint lists of known bad files and bad links are fetched once a day from abuse.ch
 * (MalwareBazaar and URLhaus), and every check happens on the phone. Nothing of the user's is uploaded.
 * A deep ClamAV scan runs on Atlas's Linux computer when that engine is installed.
 * Once a week it also checks whether the open-source libraries Atlas is built on have newer versions.
 */
object Shield {
    private fun dir(c: Context) = File(c.filesDir, "living/shield").apply { mkdirs() }
    fun quarantine(c: Context) = File(dir(c), "quarantine").apply { mkdirs() }
    @Volatile private var hashes: Set<String>? = null
    @Volatile private var badHosts: Set<String>? = null
    @Volatile private var badUrls: Set<String>? = null

    private fun get(url: String): String {
        val con = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 20_000; readTimeout = 60_000; setRequestProperty("User-Agent", "Atlas-Shield/1.0") }
        return con.inputStream.bufferedReader().use { it.readText() }
    }

    /** Fetches today's lists. Called once a day by the shield worker. */
    suspend fun update(c: Context): String = withContext(Dispatchers.IO) {
        var added = 0
        runCatching {
            val fresh = get("https://bazaar.abuse.ch/export/txt/sha256/recent/").lineSequence().map { it.trim().lowercase() }.filter { it.length == 64 && !it.startsWith("#") }.toSet()
            val f = File(dir(c), "hashes.txt")
            val old = if (f.exists()) f.readLines().toHashSet() else HashSet()
            val merged = (old + fresh)
            added = merged.size - old.size
            f.writeText(merged.toList().takeLast(400_000).joinToString("\n"))
        }
        runCatching {
            val urls = get("https://urlhaus.abuse.ch/downloads/text_online/").lineSequence().map { it.trim() }.filter { it.startsWith("http") }.toList()
            File(dir(c), "urls.txt").writeText(urls.joinToString("\n"))
        }
        hashes = null; badHosts = null; badUrls = null
        File(dir(c), "updated").writeText(System.currentTimeMillis().toString())
        "Shield lists updated ($added new bad-file fingerprints)."
    }

    private fun load(c: Context) {
        if (hashes == null) hashes = runCatching { File(dir(c), "hashes.txt").readLines().toHashSet() }.getOrDefault(emptySet())
        if (badUrls == null) {
            val urls = runCatching { File(dir(c), "urls.txt").readLines() }.getOrDefault(emptyList())
            badUrls = urls.toHashSet()
            // a host is only blocked whole when it serves nothing but malware (a bare IP or many listed links)
            badHosts = urls.mapNotNull { runCatching { URL(it).host }.getOrNull() }.groupingBy { it }.eachCount()
                .filter { (h, n) -> n >= 3 || h.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+")) }.keys
        }
    }

    fun badUrl(c: Context, url: String): Boolean = runCatching {
        if (!url.startsWith("http")) return false
        load(c)
        url in badUrls.orEmpty() || URL(url).host in badHosts.orEmpty()
    }.getOrDefault(false)

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    data class Verdict(val safe: Boolean, val why: String)

    /** Checks a file on the phone: known-bad fingerprint, a type pretending to be another, risky double names. */
    fun scan(c: Context, f: File): Verdict {
        if (!f.exists()) return Verdict(true, "missing")
        load(c)
        val h = runCatching { sha256(f) }.getOrDefault("")
        if (h.isNotBlank() && h in hashes.orEmpty()) return Verdict(false, "matches a known malware fingerprint (MalwareBazaar)")
        val head = runCatching { f.inputStream().use { s -> ByteArray(8).also { s.read(it) } } }.getOrDefault(ByteArray(0))
        val ext = f.extension.lowercase()
        val isExe = head.size >= 2 && head[0] == 'M'.code.toByte() && head[1] == 'Z'.code.toByte()
        val isElf = head.size >= 4 && head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()
        if ((isExe || isElf) && ext in setOf("pdf", "epub", "jpg", "jpeg", "png", "mp3", "mp4", "txt", "doc", "docx", "zip")) return Verdict(false, "it says .$ext but is really a program")
        if (Regex("\\.(pdf|jpg|png|doc|docx|mp3|mp4)\\.(exe|apk|scr|bat|js|vbs)$", RegexOption.IGNORE_CASE).containsMatchIn(f.name)) return Verdict(false, "a program dressed up with a double name")
        return Verdict(true, if (h.isBlank()) "checked" else "no known threat")
    }

    /** Scans and, when bad, moves the file away where nothing can open it. */
    fun check(c: Context, f: File): Verdict {
        val v = scan(c, f)
        if (!v.safe) {
            runCatching { f.renameTo(File(quarantine(c), f.name + ".blocked")) }
            Vault.of(c).log("shield", "Blocked ${f.name}: ${v.why}")
        }
        return v
    }

    /** A deeper scan with ClamAV on Atlas's Linux computer, when that engine is installed. */
    suspend fun deep(c: Context, f: File): String {
        val e = Engines.find("clamav") ?: return "ClamAV isn't available."
        Engines.ensure(c, e)?.let { return it }
        val r = Engines.shell(c, "clamscan --no-summary '${Engines.bring(c, f)}'", 900)
        return if (r.out.contains("FOUND")) "ClamAV found a threat: " + r.out.trim().take(200) else "ClamAV found nothing."
    }

    // ---------- weekly: are the libraries Atlas is built on up to date? ----------
    private val LIBS = listOf(
        Triple("https://dl.google.com/dl/android/maven2/androidx/core/core-ktx/maven-metadata.xml", "AndroidX Core", "1.13.1"),
        Triple("https://repo1.maven.org/maven2/net/zetetic/sqlcipher-android/maven-metadata.xml", "SQLCipher", "4.19.1"),
        Triple("https://repo1.maven.org/maven2/org/jsoup/jsoup/maven-metadata.xml", "jsoup", ""),
        Triple("https://dl.google.com/dl/android/maven2/androidx/work/work-runtime-ktx/maven-metadata.xml", "WorkManager", "2.9.1"),
        Triple("https://dl.google.com/dl/android/maven2/androidx/media3/media3-exoplayer/maven-metadata.xml", "Media3", "1.3.1")
    )

    suspend fun libraries(c: Context): String = withContext(Dispatchers.IO) {
        val out = LIBS.mapNotNull { (url, name, have) ->
            if (have.isBlank()) return@mapNotNull null
            val latest = runCatching { Regex("<release>([^<]+)</release>").find(get(url))?.groupValues?.get(1) }.getOrNull() ?: return@mapNotNull null
            if (latest != have) "$name $have → $latest" else null
        }
        val text = if (out.isEmpty()) "Atlas's libraries are up to date." else "Newer versions of libraries Atlas is built on: " + out.joinToString("; ") + ". They go in with the next build."
        Vault.of(c).log("shield", text)
        text
    }
}

class ShieldWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        runCatching { Shield.update(c) }
        val p = c.getSharedPreferences("living_shield", 0)
        if (System.currentTimeMillis() - p.getLong("libs", 0) > 7L * 86_400_000) {
            runCatching { Shield.libraries(c) }
            p.edit().putLong("libs", System.currentTimeMillis()).apply()
        }
        return Result.success()
    }
}
