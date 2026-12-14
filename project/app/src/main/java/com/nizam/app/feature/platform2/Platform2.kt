package com.nizam.app.feature.platform2

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.nizam.app.AppContainer
import com.nizam.app.feature.dynamic.ModuleTemplateExchange
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.feature.notify.Notifications
import com.nizam.app.feature.nx.PlanEngine
import com.nizam.app.feature.nx.ScreenSpec
import com.nizam.app.feature.nx.Share
import com.nizam.app.ui.design.GoalRibbon
import com.nizam.app.ui.design.Hub
import com.nizam.app.ui.design.InsightLine
import com.nizam.app.ui.design.Panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Moves your logs between your own devices as one passphrase-encrypted file. Nothing goes through a server. */
object SyncBundle {
    private const val MAGIC = "ATLASSYNC1"
    private fun key(pass: String, salt: ByteArray) = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pass.toCharArray(), salt, 120_000, 256)).encoded, "AES")

    /** Plain (non-sealed) saved logs and trackers only: sealed ones are tied to this phone's secure hardware key. */
    fun stores(c: Context): List<String> = c.filesDir.listFiles().orEmpty().map { it.name }.filter { (it.startsWith("nxlog_") || it.startsWith("nx_")) && it.endsWith(".json") }.map { it.removeSuffix(".json") }

    fun export(c: Context, pass: String): File {
        require(pass.length >= 6) { "Use a passphrase of at least 6 characters." }
        val o = JSONObject(); var n = 0
        stores(c).forEach { name -> val s = JsonStore(c, name); val l = s.all(); if (s.lastReadError == null && l.isNotEmpty()) { o.put(name, JSONArray(l)); n++ } }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }; val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val ct = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(pass, salt), GCMParameterSpec(128, iv)) }.doFinal(o.toString().toByteArray())
        val f = File(c.cacheDir, "share").apply { mkdirs() }.let { File(it, "atlas-sync-${LocalDate.now()}.atlassync") }
        f.writeBytes(MAGIC.toByteArray() + salt + iv + ct); return f
    }

    /** Adds records the other device has that this one lacks (matched by id); never deletes or overwrites. Returns records added. */
    fun import(c: Context, uri: Uri, pass: String): Int {
        val raw = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't open the file.")
        require(raw.size > MAGIC.length + 28 && String(raw, 0, MAGIC.length) == MAGIC) { "That isn't an Atlas sync file." }
        val salt = raw.copyOfRange(MAGIC.length, MAGIC.length + 16); val iv = raw.copyOfRange(MAGIC.length + 16, MAGIC.length + 28)
        val plain = runCatching { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(pass, salt), GCMParameterSpec(128, iv)) }.doFinal(raw, MAGIC.length + 28, raw.size - MAGIC.length - 28) }.getOrElse { error("Wrong passphrase or damaged file.") }
        val o = JSONObject(String(plain)); var added = 0
        o.keys().forEach { name ->
            if (!name.matches(Regex("[A-Za-z0-9_-]{1,64}")) || !(name.startsWith("nxlog_") || name.startsWith("nx_"))) return@forEach
            val s = JsonStore(c, name); if (s.lastReadError != null) return@forEach
            val have = s.all().map { it.optString("id") }.toSet(); val a = o.getJSONArray(name)
            val fresh = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("id") !in have }
            if (fresh.isNotEmpty()) { s.save(s.all() + fresh); added += fresh.size }
        }
        return added
    }
}

/** Checks your GitHub releases for a newer Atlas build and installs it. Builds are compared by their number (build-N). */
object Updater {
    data class Info(val tag: String, val published: Long, val url: String, val notes: String, val size: Long, val number: Int = 0, val sha: String = "", val branch: String = "")
    private const val API = "https://api.github.com/repos/sheikhinator/nizam/releases?per_page=10"
    fun installedAt(c: Context): Long = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime }.getOrDefault(0L)
    val myBuild: Int get() = com.nizam.app.BuildConfig.BUILD_NUMBER

    /** Why the last check went the way it did, in plain words (shown on the Updates screen). */
    @Volatile var lastProblem: String = ""

    /**
     * The newest builds with an APK, newest first. GitHub's API allows only 60 checks an hour per network without a
     * token, and phone networks share one address between many people, so when the API says no this falls back to
     * the public release page, which has no such limit.
     */
    suspend fun recent(c: Context): List<Info> = withContext(Dispatchers.IO) {
        lastProblem = ""
        val api = runCatching { fromApi(c) }
        api.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        val why = api.exceptionOrNull()?.message.orEmpty()
        lastProblem = when {
            why.contains("403") || why.contains("429") || why.contains("rate limit", true) -> "GitHub's check limit for your network was used up, so I read the release page instead."
            why.contains("401") -> "The GitHub token saved in Atlas was refused, so I read the public release page instead."
            why.isNotBlank() -> "GitHub's API didn't answer (${why.take(80)}), so I read the release page instead."
            else -> ""
        }
        val page = runCatching { fromPage() }
        page.getOrNull()?.let { return@withContext listOf(it) }
        lastProblem = "Couldn't reach GitHub: " + (page.exceptionOrNull()?.message ?: why).take(120)
        throw IllegalStateException(lastProblem)
    }

    /** No API: github.com/…/releases/latest redirects to the newest build's page; its APK has a fixed download address. */
    private fun fromPage(): Info {
        val base = "https://github.com/sheikhinator/nizam/releases"
        val conn = (URL("$base/latest").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "Atlas/1.0") }
        val code = conn.responseCode
        val loc = conn.getHeaderField("Location").orEmpty()
        conn.disconnect()
        val tag = loc.substringAfter("/releases/tag/", "").substringBefore('?').trim()
        if (tag.isBlank()) throw IllegalStateException("GitHub $code: no newest build found")
        val apk = "$base/download/$tag/Atlas.apk"
        // size and publish time, best effort
        val size = runCatching { (URL(apk).openConnection() as HttpURLConnection).run {
            requestMethod = "HEAD"; instanceFollowRedirects = true; connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "Atlas/1.0")
            contentLengthLong.also { disconnect() } } }.getOrDefault(-1L)
        val html = runCatching { (URL("$base/tag/$tag").openConnection() as HttpURLConnection).run {
            connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "Atlas/1.0"); inputStream.bufferedReader().use { it.readText() } } }.getOrDefault("")
        val published = Regex("datetime=\"(\\d{4}-\\d\\d-\\d\\dT[0-9:]+Z)\"").find(html)?.groupValues?.get(1)
            ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        return Info(tag, published, apk, "", size, tag.substringAfter("build-", "").toIntOrNull() ?: 0,
            Regex("at ([0-9a-f]{7})").find(html)?.groupValues?.get(1).orEmpty(), Regex("Built from ([^ <]+) at").find(html)?.groupValues?.get(1).orEmpty())
    }

    private suspend fun fromApi(c: Context): List<Info> {
        val token = com.nizam.app.feature.chief.ChiefStore.githubToken(c)
        val arr = JSONArray(com.nizam.app.net.Http.getJson(API, mapOf("Accept" to "application/vnd.github+json") + (if (token.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $token"))))
        return (0 until arr.length()).map { arr.getJSONObject(it) }.filter { !it.optBoolean("draft") }.mapNotNull { r ->
            val asset = r.optJSONArray("assets")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } } ?: return@mapNotNull null
            val body = r.optString("body")
            Info(r.optString("tag_name"), Instant.parse(r.optString("published_at")).toEpochMilli(),
                if (token.isBlank()) asset.optString("browser_download_url") else asset.optString("url"), body.take(600), asset.optLong("size"),
                r.optString("tag_name").substringAfter("build-", "").toIntOrNull() ?: 0,
                Regex("at ([0-9a-f]{7})").find(body)?.groupValues?.get(1).orEmpty(),
                Regex("Built from ([^ ]+) at").find(body)?.groupValues?.get(1).orEmpty())
        }.sortedByDescending { if (it.number > 0) it.number.toLong() else it.published }
    }

    /** For the daily check: Stable waits 24 hours after a build; Beta takes it at once. */
    suspend fun latest(c: Context): Info? {
        val beta = Labs.on(c, "beta_updates")
        return recent(c).firstOrNull { beta || System.currentTimeMillis() - it.published >= 24 * 3_600_000L }
    }

    fun newer(c: Context, i: Info) = if (myBuild > 0 && i.number > 0) i.number > myBuild else i.published > installedAt(c) + 120_000L

    suspend fun download(c: Context, i: Info, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(c.cacheDir, "update").apply { mkdirs() }
        val f = File(dir, "Atlas-${i.tag.ifBlank { "latest" }}.apk")
        // already fetched this exact build: no need to download it again
        if (i.size > 0 && f.length() == i.size) { progress(100); return@withContext f }
        dir.listFiles().orEmpty().filter { it != f }.forEach { it.delete() }
        if (i.url.contains("api.github.com")) {
            // private repository: the asset API needs the token, and the redirect to storage must not carry it (OkHttp handles that)
            val token = com.nizam.app.feature.chief.ChiefStore.githubToken(c)
            val req = okhttp3.Request.Builder().url(i.url).header("Accept", "application/octet-stream").header("Authorization", "Bearer $token").build()
            okhttp3.OkHttpClient.Builder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("GitHub ${resp.code} while downloading the update.")
                val total = resp.body!!.contentLength().takeIf { it > 0 } ?: i.size
                resp.body!!.byteStream().use { input -> f.outputStream().use { out -> val buf = ByteArray(1 shl 16); var done = 0L
                    while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; if (total > 0) progress((done * 100 / total).toInt()) } } }
            }
            if (i.size > 0 && f.length() != i.size) { f.delete(); throw IllegalStateException("The download was cut off. Tap Update now again.") }; return@withContext f
        }
        val conn = (URL(i.url).openConnection() as HttpURLConnection).apply { instanceFollowRedirects = true; connectTimeout = 20_000; readTimeout = 60_000 }
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: i.size
        conn.inputStream.use { input -> f.outputStream().use { out -> val buf = ByteArray(1 shl 16); var done = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; if (total > 0) progress((done * 100 / total).toInt()) } } }
        if (i.size > 0 && f.length() != i.size) { f.delete(); throw IllegalStateException("The download was cut off. Tap Update now again.") }
        f
    }

    fun install(c: Context, f: File) {
        if (!c.packageManager.canRequestPackageInstalls()) { c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        val uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Daily from the worker: one quiet notification when something newer is out. */
    suspend fun tick(c: Context) {
        val p = c.getSharedPreferences("updater", 0); val today = LocalDate.now().toString()
        if (p.getString("day", "") == today) return; p.edit().putString("day", today).apply()
        val i = runCatching { latest(c) }.getOrNull() ?: return
        if (newer(c, i) && p.getString("told", "") != i.tag) { p.edit().putString("told", i.tag).apply()
            Notifications.post(c, Notifications.CHANNEL_NUDGE, 7800, "New Atlas version ready", "${i.tag} is out. Open You › Updates to install.") }
    }
}

/** Questions you ask while offline wait here and are answered when the connection returns. */
object AiQueue {
    private fun store(c: Context) = JsonStore(c, "nx_aiqueue")
    fun add(c: Context, prompt: String) = store(c).add(JSONObject().put("q", prompt).put("t", System.currentTimeMillis()).put("a", ""))
    fun all(c: Context) = store(c).all().sortedByDescending { it.optLong("t") }
    fun waiting(c: Context) = runCatching { store(c).all().count { it.optString("a").isBlank() } }.getOrDefault(0)
    suspend fun tick(c: Context, container: AppContainer) {
        if (waiting(c) == 0 || !com.nizam.app.net.Router.online(c)) return
        val s = store(c)
        s.all().filter { it.optString("a").isBlank() }.take(3).forEach { o ->
            val a = runCatching { com.nizam.app.net.Ai.generate(container.settingsRepository, o.optString("q"), null, 900) }.getOrNull() ?: return@forEach
            s.update(o.optString("id")) { it.put("a", a) }
            Notifications.post(c, Notifications.CHANNEL_NUDGE, 7810 + (o.optString("id").hashCode() and 0x3f), "Answer ready", o.optString("q").take(60))
        }
    }
}

@Composable
private fun SyncScreen() {
    val c = LocalContext.current
    var pass by remember { mutableStateOf("") }; var status by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u: Uri? -> if (u != null) status = runCatching { "Added ${SyncBundle.import(c, u, pass)} records from the other device." }.getOrElse { "Didn't work: ${it.message}" } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Move your logs and trackers between your own phone, tablet or a second phone. Export on one, send the file to yourself (Drive, email, Bluetooth), import on the other. Both need the same passphrase. Records are only ever added, never overwritten. Sealed data (like the baby log) stays on its phone.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(pass, { pass = it }, label = { Text("Passphrase") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            TextButton(enabled = pass.length >= 6, onClick = { status = runCatching { val f = SyncBundle.export(c, pass); Share.file(c, f, "application/octet-stream"); "Exported ${f.length() / 1024} KB." }.getOrElse { "Didn't work: ${it.message}" } }) { Text("Export from this phone") }
            TextButton(enabled = pass.length >= 6, onClick = { pick.launch("*/*") }) { Text("Import a file") }
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun UpdatesScreen() {
    val c = LocalContext.current; val scope = com.nizam.app.ui.design.rememberSafeScope()
    val cs = MaterialTheme.colorScheme
    var builds by remember { mutableStateOf<List<Updater.Info>>(emptyList()) }
    var status by remember { mutableStateOf("Checking GitHub…") }; var pct by remember { mutableStateOf(-1) }
    var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf("") }
    var tokenOpen by remember { mutableStateOf(false) }; var token by remember { mutableStateOf("") }
    val when_ = remember { java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy · h:mm a").withZone(java.time.ZoneId.systemDefault()) }
    fun date(ms: Long) = if (ms <= 0) "—" else when_.format(Instant.ofEpochMilli(ms))
    fun mb(b: Long) = if (b <= 0) "—" else "%.0f MB".format(b / 1_048_576.0)
    fun check() = scope.launch {
        status = "Checking GitHub…"; error = ""
        val r = runCatching { Updater.recent(c) }
        builds = r.getOrDefault(emptyList())
        status = r.fold({ l -> val top = l.firstOrNull()
            when { top == null -> "No builds published yet."; Updater.newer(c, top) -> "New build ready"; else -> "You're up to date" } },
            { e -> (e.message ?: "Couldn't reach GitHub.").ifBlank { "Couldn't reach GitHub." } + " Check your internet and tap Check again." })
        if (r.isSuccess && Updater.lastProblem.isNotBlank()) error = Updater.lastProblem
    }
    fun update(i: Updater.Info) = scope.launch {
        busy = true; error = ""; pct = 0
        runCatching { val f = Updater.download(c, i) { pct = it }; pct = 100; Updater.install(c, f) }
            .onSuccess { status = "Downloaded — tap Install on Android's prompt" }
            .onFailure { error = it.message ?: "Download failed"; pct = -1 }
        busy = false
    }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { check() } }
    val latest = builds.firstOrNull()
    val isNew = latest != null && Updater.newer(c, latest)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ── status hero ──
        androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
            color = if (isNew) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(status, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (latest != null) Text(if (isNew) "build-${Updater.myBuild.takeIf { it > 0 } ?: "?"} → ${latest.tag}" else "Atlas ${latest.tag} is the newest build",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                if (latest != null) {
                    androidx.compose.material3.Button(enabled = !busy, onClick = { update(latest) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(when { busy && pct in 0..99 -> "Downloading… $pct%"; busy -> "Working…"; isNew -> "Update now"; else -> "Reinstall ${latest.tag}" })
                    }
                    if (busy && pct in 0..99) androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                    if (busy && pct in 0..99) Text("${mb(latest.size * pct / 100)} of ${mb(latest.size)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                if (error.isNotBlank()) Text(error, color = cs.error, style = MaterialTheme.typography.bodySmall)
            }
        }

        // ── tally: this phone vs GitHub ──
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BuildCard("ON THIS PHONE", Updater.myBuild.takeIf { it > 0 }?.let { "build-$it" } ?: "Older build",
                listOf("Installed" to date(Updater.installedAt(c)), "Built" to date(com.nizam.app.BuildConfig.BUILD_TIME), "Commit" to com.nizam.app.BuildConfig.BUILD_SHA), Modifier.weight(1f))
            BuildCard("LATEST ON GITHUB", latest?.tag ?: "—",
                listOf("Published" to date(latest?.published ?: 0), "Size" to mb(latest?.size ?: 0), "Commit" to (latest?.sha?.ifBlank { "—" } ?: "—")), Modifier.weight(1f), highlight = isNew)
        }
        latest?.notes?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
            Text("What's in ${latest.tag}: $it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }

        // ── recent builds ──
        if (builds.size > 1) {
            Text("RECENT BUILDS", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            builds.take(8).forEach { b ->
                val mine = b.number > 0 && b.number == Updater.myBuild
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.tag + if (mine) "  ·  installed" else "", fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal, color = if (mine) cs.primary else cs.onSurface)
                        Text("${date(b.published)} · ${mb(b.size)}" + (b.notes.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() && !it.startsWith("Built from") }?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Row { TextButton(enabled = !busy, onClick = { check() }) { Text("Check again") }
            TextButton(onClick = { tokenOpen = !tokenOpen }) { Text("Private repo token") } }
        if (tokenOpen) {
            Text("Only needed if you make the nizam repo private: a fine-grained GitHub token with Contents: Read-only on nizam. Stored encrypted on this phone.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            OutlinedTextField(token, { token = it }, label = { Text(if (com.nizam.app.feature.chief.ChiefStore.githubToken(c).isBlank()) "Paste token" else "Token saved — paste to replace") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            TextButton(enabled = token.isNotBlank(), onClick = { com.nizam.app.feature.chief.ChiefStore.setGithubToken(c, token); token = ""; tokenOpen = false; check() }) { Text("Save token") }
        }
        Text("Your data stays when you update — every build is signed with the same key. Daily check: ${if (Labs.on(c, "beta_updates")) "Beta (tells you about new builds at once)" else "Stable (tells you a day after a build)"}, change it in Labs.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun BuildCard(label: String, title: String, rows: List<Pair<String, String>>, modifier: Modifier, highlight: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.Surface(modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        color = cs.surfaceVariant.copy(alpha = 0.45f), border = androidx.compose.foundation.BorderStroke(1.dp, if (highlight) cs.primary else cs.outlineVariant.copy(alpha = 0.5f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = if (highlight) cs.primary else cs.onSurface)
            rows.forEach { (k, v) -> Text("$k  $v", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
        }
    }
}

@Composable
private fun AppReport() {
    val c = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val groups = remember(tick) {
        fun size(f: File): Long = if (f.isFile) f.length() else f.listFiles().orEmpty().sumOf { size(it) }
        val files = c.filesDir.listFiles().orEmpty()
        fun sum(pred: (File) -> Boolean) = files.filter(pred).sumOf { size(it) }
        listOf("Logs & trackers" to sum { it.name.startsWith("nxlog_") || it.name.startsWith("nx_") }, "Podcasts & downloads" to sum { it.name == "podcasts" || it.name == "playlists" },
            "Made files (Deliverables)" to sum { it.name == "deliverables" }, "Photos & capsules" to sum { it.name == "daily" || it.name == "capsules" }, "Offline AI & libraries" to sum { it.name.contains("model", true) || it.name.contains("islam", true) || it.name.contains("library", true) },
            "Everything else in files" to sum { true } - sum { it.name.startsWith("nxlog_") || it.name.startsWith("nx_") || it.name in setOf("podcasts", "playlists", "deliverables", "daily", "capsules") || it.name.contains("model", true) || it.name.contains("islam", true) || it.name.contains("library", true) },
            "Cache" to size(c.cacheDir), "Databases" to size(c.getDatabasePath("x").parentFile ?: c.filesDir)).sortedByDescending { it.second }
    }
    val total = groups.sumOf { it.second }.coerceAtLeast(1)
    val bat = remember { c.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Atlas is using ${"%.1f".format(total / 1_048_576.0)} MB on this phone.", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        groups.forEach { (n, b) -> Column { Row { Text(n, Modifier.weight(1f)); Text("${"%.1f".format(b / 1_048_576.0)} MB", style = MaterialTheme.typography.bodySmall) }; GoalRibbon(b.toFloat() / total) } }
        TextButton(onClick = { c.cacheDir.listFiles().orEmpty().forEach { it.deleteRecursively() }; tick++ }) { Text("Clear cache") }
        bat?.let { Text("Battery ${it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)}% · ${it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0} °C", style = MaterialTheme.typography.bodySmall) }
        InsightLine("Podcasts and made files are the usual big ones. Delete old downloads from their screens to free space.")
    }
}

private val WHATS_NEW = listOf(
    "Four tabs: Today, Ask, Life, You. Ask joins search, chat, quick commands and Atlas's powers.",
    "Modes: Atlas switches between Morning, Work, Worship, Night and more by prayer time, calendar and charger. Change it from the strip on Today.",
    "Dashboards for Today, Money, Health, Deen, Study, AI and System, with gauges, trends and heatmaps. Set sound and motion in Look & sound.",
    "Suites have an Overview and an All tools tab. Every tool is still there.",
    "New: goals, time ledger, forecasts, cause & effect, no-spend challenge, bank statement import, parcel tracker, wardrobe, insurance and many more logs.",
    "Safety: notification inbox with digests, weekly encrypted backup, safe mode after crashes, profiles, hide-amounts and guest mode.")

/** The recent changes, written into the app at build time from the commit history (newest first). */
object Changelog {
    data class Entry(val at: Long, val sha: String, val text: String)
    fun read(c: Context): List<Entry> = runCatching {
        c.assets.open("changelog.txt").bufferedReader().readLines().mapNotNull { l ->
            val p = l.split('|', limit = 3); if (p.size < 3 || p[2].isBlank()) null else Entry((p[0].toLongOrNull() ?: 0L) * 1000, p[1], p[2].trim())
        }
    }.getOrDefault(emptyList())
}

@Composable
private fun WhatsNew() {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val prefs = remember { c.getSharedPreferences("whatsnew", 0) }
    val lastSeen = remember { prefs.getLong("seenChange", 0L) }
    val log = remember { Changelog.read(c) }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard {
        prefs.edit().putLong("seen", Updater.installedAt(c)).putLong("seenChange", log.firstOrNull()?.at ?: 0L).apply() } }
    val day = remember { java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM").withZone(java.time.ZoneId.systemDefault()) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("You're on " + (Updater.myBuild.takeIf { it > 0 }?.let { "build-$it" } ?: "this build"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Built ${java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a").withZone(java.time.ZoneId.systemDefault()).format(Instant.ofEpochMilli(com.nizam.app.BuildConfig.BUILD_TIME))}",
                    style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.8f))
                val fresh = log.count { it.at > lastSeen }
                if (lastSeen > 0 && fresh > 0) Text("$fresh new change${if (fresh == 1) "" else "s"} since you last looked", style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold, color = cs.primary, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (log.isEmpty()) WHATS_NEW.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        log.groupBy { day.format(Instant.ofEpochMilli(it.at)) }.entries.take(14).forEach { (d, items) ->
            Text(d.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            items.forEach { e ->
                val isNew = lastSeen > 0 && e.at > lastSeen
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(if (isNew) "✨" else "•", color = cs.primary, modifier = Modifier.padding(end = 10.dp))
                    Text(e.text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (isNew) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                }
            }
        }
        Text("How each suite works", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        listOf("Tap the refresh button on any screen to tidy Atlas up and check for a new build — Update now installs it.",
            "Overview shows live figures and your most used tools; All tools lists everything, grouped. Tap 📍 on a tool to pin it to Today.",
            "Hide a tool you never use from You › Tidy my tools; search still finds it.", "If Atlas ever crashes twice, it opens in Safe mode with a one-tap check.").forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
    }
}
fun whatsNewUnseen(c: Context) = Updater.installedAt(c) > c.getSharedPreferences("whatsnew", 0).getLong("seen", 0L) + 1000L && c.getSharedPreferences("wizard", 0).getBoolean("done", false)

@Composable
private fun CalendarSync(container: AppContainer) {
    val c = LocalContext.current; val scope = com.nizam.app.ui.design.rememberSafeScope()
    var events by remember { mutableStateOf<List<PlanEngine.Block>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { events = runCatching { PlanEngine.events(c) }.getOrDefault(emptyList()) } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Atlas reads today's events from your calendar. To put your tasks on the calendar, export them as a calendar file (opens in Google Calendar and others).", style = MaterialTheme.typography.bodyMedium)
        Text("Today", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (events.isEmpty()) Text("No events found (or calendar access isn't allowed).", style = MaterialTheme.typography.bodySmall)
        events.forEach { Text("%02d:%02d–%02d:%02d  %s".format(it.startMin / 60, it.startMin % 60, it.endMin / 60, it.endMin % 60, it.label), style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = { scope.launch { status = runCatching {
            val tasks = container.taskRepository.all().first().filter { it.completedAt == null && it.due != null }
            val zone = java.time.ZoneId.systemDefault(); val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")
            val ics = buildString { append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Atlas//EN\r\n")
                tasks.forEach { t -> val d = Instant.ofEpochMilli(t.due!!).atZone(zone).toLocalDate()
                    append("BEGIN:VEVENT\r\nUID:atlas-${t.id}@atlas\r\nDTSTAMP:${java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").format(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC))}\r\nDTSTART;VALUE=DATE:${fmt.format(d)}\r\nDTEND;VALUE=DATE:${fmt.format(d.plusDays(1))}\r\nSUMMARY:${t.title.replace(",", "\\,").replace("\n", " ")}\r\nEND:VEVENT\r\n") }
                append("END:VCALENDAR\r\n") }
            val f = File(File(c.cacheDir, "share").apply { mkdirs() }, "atlas-tasks.ics"); f.writeText(ics); Share.file(c, f, "text/calendar"); "Exported ${tasks.size} tasks." }.getOrElse { "Didn't work: ${it.message}" } } }) { Text("Export tasks to calendar (.ics)") }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AtlasApps(container: AppContainer) {
    val c = LocalContext.current; val scope = com.nizam.app.ui.design.rememberSafeScope()
    var specs by remember { mutableStateOf(emptyList<com.nizam.app.feature.dynamic.ModuleSpec>()) }
    var paste by remember { mutableStateOf("") }; var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { specs = container.dynamicRepository.specs().first().filter { !it.builtIn } } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Share a tracker you made as a single piece of text. A friend pastes it below and gets the same tracker (fields only, none of your data).", style = MaterialTheme.typography.bodyMedium)
        if (specs.isEmpty()) Text("You haven't made any custom trackers yet. Ask Atlas to build one, then share it from here.", style = MaterialTheme.typography.bodySmall)
        specs.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${s.emoji} ${s.name}", Modifier.weight(1f)); TextButton(onClick = { Share.text(c, ModuleTemplateExchange.encode(s), "Atlas app: ${s.name}") }) { Text("Share") } } }
        OutlinedTextField(paste, { paste = it }, label = { Text("Paste an Atlas app") }, modifier = Modifier.fillMaxWidth())
        TextButton(enabled = paste.isNotBlank(), onClick = { scope.launch { status = runCatching { val pv = ModuleTemplateExchange.parse(paste.trim()); container.dynamicRepository.addSpec(ModuleTemplateExchange.toModuleSpec(pv, 99)); paste = ""; "Added “${pv.name}”." }.getOrElse { "Couldn't import: ${it.message}" } } }) { Text("Add to my trackers") }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun QueueScreen() {
    val c = LocalContext.current
    var list by remember { mutableStateOf(AiQueue.all(c)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Questions asked while offline wait here and are answered when you're back online.", style = MaterialTheme.typography.bodyMedium)
        if (list.isEmpty()) Text("Nothing queued.", style = MaterialTheme.typography.bodySmall)
        list.forEach { o -> Column(Modifier.padding(vertical = 4.dp)) { Text(o.optString("q"), fontWeight = FontWeight.SemiBold)
            Text(o.optString("a").ifBlank { "⏳ waiting for a connection" }, style = MaterialTheme.typography.bodySmall) } }
        TextButton(onClick = { JsonStore(c, "nx_aiqueue").save(emptyList()); list = emptyList() }) { Text("Clear") }
    }
}

@Composable
private fun LanguagesScreen() {
    val c = LocalContext.current
    var cur by remember { mutableStateOf(com.nizam.app.feature.future.Lang.mode(c)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("The language Atlas writes in and listens for. Mixed speech (Urdu, English and Roman Urdu together) is understood in every mode.", style = MaterialTheme.typography.bodyMedium)
        com.nizam.app.feature.future.Lang.MODES.forEach { (k, l) -> TextButton(onClick = { com.nizam.app.feature.future.Lang.set(c, k); cur = k }) { Text((if (cur == k) "✓ " else "") + l, fontWeight = if (cur == k) FontWeight.Bold else FontWeight.Normal) } }
        Text("Menus and buttons stay in English or your chosen app language; AI answers and spoken replies follow this setting.", style = MaterialTheme.typography.bodySmall)
    }
}

object Platform2Specs {
    val all = listOf(
        ScreenSpec("devicesync", "Sync between my devices", "Move logs between your phones as one encrypted file, no server", Icons.Outlined.Sync, Hub.Tools, "sync devices phone tablet laptop encrypted bundle export import merge transfer") { _, _ -> SyncScreen() },
        ScreenSpec("updates", "Updates", "Check for a new Atlas build and install it, with Stable and Beta channels", Icons.Outlined.SystemUpdate, Hub.Tools, "update upgrade new version apk install release channel beta stable") { _, _ -> UpdatesScreen() },
        ScreenSpec("appreport", "Speed, storage & battery", "What Atlas uses on this phone, by area, with a one-tap cache clear", Icons.Outlined.Speed, Hub.Tools, "storage battery speed report usage cache clear space size where") { _, _ -> AppReport() },
        ScreenSpec("whatsnew", "What's new & how it works", "A short tour of this version and each suite", Icons.Outlined.NewReleases, Hub.Tools, "whats new help tour guide how it works release notes tips") { _, _ -> WhatsNew() },
        ScreenSpec("calendarsync", "Calendar & tasks", "See today's events and export your tasks to your calendar", Icons.Outlined.CalendarMonth, Hub.Work, "calendar sync events tasks export ics google calendar") { c, _ -> CalendarSync(c) },
        ScreenSpec("atlasapps", "Atlas Apps (share trackers)", "Share a custom tracker as text, or add one a friend sent you", Icons.Outlined.Apps, Hub.Create, "atlas apps share tracker template import export module friends") { c, _ -> AtlasApps(c) },
        ScreenSpec("offlinequeue", "Offline question queue", "Questions asked offline wait here and are answered when you're back online", Icons.Outlined.CloudQueue, Hub.Tools, "offline queue waiting questions ai later no internet") { _, _ -> QueueScreen() },
        ScreenSpec("languages", "Languages", "English, Urdu, Roman Urdu, Punjabi, Sindhi, Pashto, Saraiki and Arabic for AI replies and voice", Icons.Outlined.Language, Hub.Tools, "language urdu punjabi sindhi pashto saraiki arabic roman english voice translate") { _, _ -> LanguagesScreen() },
    )
}

/** Any saved log or tracker as a spreadsheet file. */
@Composable
private fun ExportLogs() {
    val c = LocalContext.current
    val titles = remember { com.nizam.app.feature.nx.Nx.all.associate { it.id to it.title } }
    val names = remember { c.filesDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith("nxlog_") && it.endsWith(".json") }.map { it.removePrefix("nxlog_").removeSuffix(".json") }.sorted() }
    var status by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Pick a log to export as a CSV file for a spreadsheet. Sealed logs (baby, insurance) are skipped because they can only be read inside Atlas.", style = MaterialTheme.typography.bodySmall)
        if (names.isEmpty()) Text("No logs saved yet.")
        names.forEach { n -> TextButton(onClick = { status = runCatching {
            val s = JsonStore(c, "nxlog_$n"); val l = s.all(); require(s.lastReadError == null && l.isNotEmpty()) { "That log is empty or sealed." }
            val cols = l.flatMap { o -> o.keys().asSequence().toList() }.distinct().filter { it != "id" }
            val csv = (listOf(cols.joinToString(",")) + l.map { o -> cols.joinToString(",") { "\"" + o.optString(it).replace("\"", "\"\"") + "\"" } }).joinToString("\n")
            val f = File(File(c.cacheDir, "share").apply { mkdirs() }, "$n.csv"); f.writeText(csv); Share.file(c, f, "text/csv"); "Exported ${l.size} rows." }.getOrElse { "Didn't work: ${it.message}" } }) { Text(titles[n] ?: n) } }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

/** A photo from your gallery behind the Today header. Stays on this phone; a dark overlay keeps the text readable. */
object TodayPhoto {
    fun uri(c: Context): Uri? = c.getSharedPreferences("todayphoto", 0).getString("uri", null)?.let { Uri.parse(it) }
    fun set(c: Context, u: Uri?) = c.getSharedPreferences("todayphoto", 0).edit().apply { if (u == null) remove("uri") else putString("uri", u.toString()) }.apply()
}

@Composable
private fun TodayPhotoScreen() {
    val c = LocalContext.current
    var cur by remember { mutableStateOf(TodayPhoto.uri(c)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) { runCatching { c.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; TodayPhoto.set(c, u); cur = u } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Choose a photo for the top of Today. It stays on this phone.", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { pick.launch(arrayOf("image/*")) }) { Text(if (cur == null) "Choose a photo" else "Change photo") }
        if (cur != null) TextButton(onClick = { TodayPhoto.set(c, null); cur = null }) { Text("Remove photo") }
    }
}

object Platform3Specs {
    val all = listOf(
        ScreenSpec("exportlogs", "Export my logs (CSV)", "Any log or tracker as a spreadsheet file", Icons.Outlined.FileDownload, Hub.Tools, "export csv logs spreadsheet excel download data backup tracker") { _, _ -> ExportLogs() },
        ScreenSpec("todayphoto", "Today header photo", "Put a photo of your choice behind the top of Today", Icons.Outlined.Image, Hub.Tools, "today header photo wallpaper picture background personalise") { _, _ -> TodayPhotoScreen() },
    )
}
