package com.nizam.app.feature.safe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.util.Base64
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nizam.app.feature.chief.ChiefStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Problem reports. One tap on the report button sends the screen, the last steps and recent logs as an
 * issue in a PRIVATE repo of the user's own ("atlas-reports"), using the GitHub token they already saved in
 * Atlas. Crashes go the same way on their own at the next start. No chat text, files or account data are sent.
 */
object Reports {
    const val REPO = "atlas-reports"
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The screen the user is on, kept by the app's navigation. */
    @Volatile var route: String? = null

    // ---------- steps ----------
    private val crumbs = ArrayDeque<String>()
    /** Records one step (a screen opened, an action run). Never the content of a message. */
    fun crumb(step: String) {
        val line = java.time.LocalTime.now().withNano(0).toString() + "  " + step.take(120)
        synchronized(crumbs) { if (crumbs.lastOrNull()?.substringAfter("  ") != step.take(120)) { crumbs.addLast(line); while (crumbs.size > 30) crumbs.removeFirst() } }
    }
    fun crumbsText(): String = synchronized(crumbs) { crumbs.joinToString("\n") }.ifBlank { "(no steps recorded)" }

    // ---------- screen ----------
    fun capture(view: View): ByteArray? = runCatching {
        val root = view.rootView
        if (root.width <= 0 || root.height <= 0) return null
        val scale = minOf(1f, 900f / root.width)
        val bmp = Bitmap.createBitmap((root.width * scale).roundToInt(), (root.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { scale(scale, scale); root.draw(this) }
        ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 78, out); bmp.recycle(); out.toByteArray() }
    }.getOrNull()

    fun logs(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "250", "-v", "time", "--pid=${android.os.Process.myPid()}").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText(); p.waitFor(); text
    }.getOrDefault("").takeLast(24_000)

    // ---------- GitHub ----------
    private fun call(token: String, method: String, url: String, body: JSONObject? = null): Pair<Int, String> {
        val b = Request.Builder().url(url).header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Atlas-Reports").header("Authorization", "Bearer $token")
        val req = when (method) {
            "POST" -> b.post(body.toString().toRequestBody(JSON))
            "PUT" -> b.put(body.toString().toRequestBody(JSON))
            else -> b.get()
        }.build()
        return http.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
    }

    /** The owner of the private reports repo, making the repo the first time. Returns (owner, null) or (null, why not). */
    private fun ensureRepo(c: Context, token: String): Pair<String?, String?> {
        val prefs = c.getSharedPreferences("atlas_reports", 0)
        var login = prefs.getString("login", "").orEmpty()
        if (login.isBlank()) {
            val (code, body) = call(token, "GET", "https://api.github.com/user")
            if (code != 200) return null to "GitHub didn't accept the token saved in Atlas ($code)."
            login = JSONObject(body).optString("login"); prefs.edit().putString("login", login).apply()
        }
        val (code, body) = call(token, "GET", "https://api.github.com/repos/$login/$REPO")
        if (code == 200) {
            return if (JSONObject(body).optBoolean("private")) login to null
            else null to "Your $REPO repo on GitHub is public, so I didn't send the report. Make it private and tap Send again."
        }
        val (mk, _) = call(token, "POST", "https://api.github.com/user/repos",
            JSONObject().put("name", REPO).put("private", true).put("auto_init", true).put("description", "Atlas problem reports (private)"))
        if (mk in 200..299) { Thread.sleep(1500); return login to null }
        return null to "Your GitHub token can't make the private reports repo ($mk). Make a private repo called $REPO on GitHub, then tap Send again."
    }

    /** Sends one report. Returns a plain line for the user. */
    fun send(c: Context, title: String, note: String, shot: ByteArray?, route: String?, extra: String = ""): String {
        val token = ChiefStore.githubToken(c)
        if (token.isBlank()) return "Add your GitHub token first, then tap Send."
        return runCatching {
            val (owner, why) = ensureRepo(c, token)
            if (owner == null) return why ?: "I couldn't reach GitHub."
            val id = System.currentTimeMillis()
            var shotLine = "(no screenshot)"
            if (shot != null) {
                val (code, body) = call(token, "PUT", "https://api.github.com/repos/$owner/$REPO/contents/shots/$id.jpg",
                    JSONObject().put("message", "Screenshot $id").put("content", Base64.encodeToString(shot, Base64.NO_WRAP)))
                if (code in 200..299) {
                    val path = JSONObject(body).optJSONObject("content")?.optString("path") ?: "shots/$id.jpg"
                    shotLine = "![screen](https://github.com/$owner/$REPO/blob/main/$path?raw=true)\n`$path`"
                }
            }
            val md = buildString {
                append(note.ifBlank { "(no note)" }).append("\n\n")
                append("**Build:** ").append(com.nizam.app.BuildConfig.VERSION_NAME)
                append("  **Phone:** ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE)
                append("\n**Screen:** ").append(route ?: "unknown").append("\n\n")
                append("### Screen\n").append(shotLine).append("\n\n")
                append("### Steps\n```text\n").append(crumbsText()).append("\n```\n\n")
                if (extra.isNotBlank()) append("### Crash\n```text\n").append(extra.take(12_000)).append("\n```\n\n")
                append("### Logs\n```text\n").append(logs().replace("```", "'''")).append("\n```\n")
            }.take(64_000)
            val (code, body) = call(token, "POST", "https://api.github.com/repos/$owner/$REPO/issues", JSONObject().put("title", title.take(120)).put("body", md))
            if (code in 200..299) "Sent. Report #${JSONObject(body).optInt("number")} is in your private $REPO repo."
            else "GitHub didn't take the report ($code)."
        }.getOrElse { "I couldn't reach GitHub: ${it.message?.take(80)}" }
    }

    /** At start: sends crashes recorded since the last one sent, with no tap. */
    fun sendCrashes(c: Context) = scope.launch {
        runCatching {
            if (ChiefStore.githubToken(c).isBlank()) return@launch
            val log = CrashGuard.report(c)
            if (!log.first().isDigit()) return@launch
            val prefs = c.getSharedPreferences("atlas_reports", 0)
            val last = prefs.getString("crash_sent", "").orEmpty()
            val entries = log.split("\n\n").filter { it.isNotBlank() }
            val fresh = entries.takeWhile { it.lineSequence().first() != last }.take(5)
            if (fresh.isEmpty()) return@launch
            val head = fresh.first().lineSequence().first()
            val title = "[crash] " + head.substringAfter("] ").take(100)
            val r = send(c, title, "Atlas stopped unexpectedly (${fresh.size} crash${if (fresh.size > 1) "es" else ""} since the last report). Sent automatically.", null, null, fresh.joinToString("\n\n"))
            if (r.startsWith("Sent")) prefs.edit().putString("crash_sent", head).apply()
        }
    }
}

/** The report button: always on screen, small, at the right edge. Drag it up or down to move it. */
@Composable
fun ReportButton(modifier: Modifier = Modifier, route: () -> String? = { Reports.route }) {
    val c = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefs = remember { c.getSharedPreferences("atlas_reports", 0) }
    var dy by remember { mutableFloatStateOf(prefs.getFloat("dy", 0f)) }
    var open by remember { mutableStateOf(false) }
    var shot by remember { mutableStateOf<ByteArray?>(null) }
    var where by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }

    AnimatedVisibility(!open, modifier = modifier) {
        Box(
            Modifier.offset { IntOffset(0, dy.roundToInt()) }
                .padding(end = 2.dp)
                .size(30.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .pointerInput(Unit) {
                    detectVerticalDragGestures(onDragEnd = { prefs.edit().putFloat("dy", dy).apply() }) { _, d -> dy = (dy + d).coerceIn(-900f, 900f) }
                }
                .clickable {
                    shot = Reports.capture(view); where = route(); result = ""; note = ""; open = true
                },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Outlined.Flag, "Report a problem", Modifier.size(16.dp), tint = if (Repair.state == "on") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (open) {
        val needToken = ChiefStore.githubToken(c).isBlank()
        AlertDialog(
            onDismissRequest = { if (!busy) open = false },
            title = { Text("Report a problem") },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Sends this screen, your last steps and Atlas's recent logs to your private $REPO_NAME repo on GitHub. Your chats and files aren't sent.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(note, { note = it }, label = { Text("What went wrong? (optional)") }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), minLines = 2)
                    if (needToken) OutlinedTextField(token, { token = it }, label = { Text("GitHub token") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (busy) CircularProgressIndicator(Modifier.padding(top = 12.dp).size(22.dp), strokeWidth = 2.dp)
                    if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
                    RepairPanel()
                }
            },
            confirmButton = {
                if (result.startsWith("Sent")) TextButton(onClick = { open = false }) { Text("Done") }
                else TextButton(enabled = !busy, onClick = {
                    if (needToken && token.isNotBlank()) ChiefStore.setGithubToken(c, token)
                    busy = true; result = ""
                    scope.launch {
                        val title = "[report] " + note.lineSequence().firstOrNull().orEmpty().ifBlank { "Screen: ${where ?: "unknown"}" }
                        result = withContext(Dispatchers.IO) { Reports.send(c, title, note, shot, where) }
                        busy = false
                    }
                }) { Text("Send") }
            },
            dismissButton = { if (!result.startsWith("Sent")) TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") } }
        )
    }
}

private const val REPO_NAME = Reports.REPO


/** Repair mode's switch, its address and how long it stays on. */
@Composable
private fun RepairPanel() {
    val c = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text("Repair mode", style = MaterialTheme.typography.titleSmall)
        when (Repair.state) {
            "on" -> {
                val until = java.time.Instant.ofEpochMilli(Repair.endsAt).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0)
                Text("On until $until. Connector address:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(Repair.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                }
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = {
                        val cm = c.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Atlas repair address", Repair.address))
                    }) { Text("Copy address") }
                    TextButton(onClick = { Repair.stop(c) }) { Text("Turn off") }
                }
                if (Repair.check.isNotBlank()) Text(Repair.check, style = MaterialTheme.typography.bodySmall,
                    color = if (Repair.check.startsWith("Relay works")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Text(if (Repair.last.isBlank()) "Nothing has reached Atlas yet." else "Last request: " + Repair.last,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            "starting" -> {
                Text(Repair.detail, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                TextButton(onClick = { Repair.stop(c) }) { Text("Cancel") }
            }
            else -> {
                var relay by remember { mutableStateOf(Repair.relay(c)) }
                var saved by remember { mutableStateOf(Repair.relay(c)) }
                var addr by remember { mutableStateOf(Repair.addressFor(c)) }
                Text((if (Repair.state == "failed") Repair.detail + " " else "") +
                    "Lets Claude see and use Atlas's own screens and logs for ${Repair.MINUTES} minutes. Not your other apps or files.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                if (saved.isBlank()) {
                    OutlinedTextField(relay, { relay = it }, label = { Text("Relay address") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    TextButton(enabled = relay.isNotBlank(), onClick = { Repair.setRelay(c, relay); saved = Repair.relay(c); addr = Repair.addressFor(c) }) { Text("Save relay") }
                } else {
                    Text("Connector address (stays the same):", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(addr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    androidx.compose.foundation.layout.Row {
                        TextButton(onClick = { Repair.start(c) }) { Text("Turn on") }
                        TextButton(onClick = {
                            val cm = c.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Atlas repair address", addr))
                        }) { Text("Copy") }
                        TextButton(onClick = { Repair.newAddress(c); addr = Repair.addressFor(c) }) { Text("New address") }
                    }
                }
            }
        }
    }
}
