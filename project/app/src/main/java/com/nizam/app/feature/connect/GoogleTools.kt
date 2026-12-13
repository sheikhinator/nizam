package com.nizam.app.feature.connect

import android.app.Activity
import android.content.Context
import android.util.Base64
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.nizam.app.feature.mcp.McpTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Gmail, Google Calendar and Google Drive, signed in with Google's own permission screen (no password or key in Atlas).
 * Their actions join the connected tools the one Atlas mind can use in chat. Sending mail or adding an event
 * has "send"/"create" in its name, so it waits for the user's yes like every other outside action.
 *
 * Needs a one-time Google Cloud setup by the app's owner: an Android OAuth client for com.nizam.app with the
 * signing key's SHA-1, and the Gmail, Calendar and Drive APIs switched on. Without it Google answers with an error,
 * and the Plugins page says so plainly.
 */
object GoogleTools {
    private val SCOPES = listOf(
        "https://www.googleapis.com/auth/gmail.readonly",
        "https://www.googleapis.com/auth/gmail.send",
        "https://www.googleapis.com/auth/calendar.events",
        "https://www.googleapis.com/auth/drive.readonly"
    )
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build() }
    private val JSON = "application/json".toMediaType()
    @Volatile private var token = ""
    @Volatile private var tokenAt = 0L

    private val _state = MutableStateFlow(0)
    val state: StateFlow<Int> = _state

    private fun prefs(c: Context) = c.getSharedPreferences("google_link", 0)
    fun connected(c: Context) = prefs(c).getBoolean("on", false)
    fun lapsed(c: Context) = prefs(c).getBoolean("lapsed", false)

    fun request(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(SCOPES.map { Scope(it) }).build()

    /** Starts Google's permission screen. Returns a result that may need [AuthorizationResult.getPendingIntent] launched. */
    suspend fun authorize(a: Activity): AuthorizationResult = Identity.getAuthorizationClient(a).authorize(request()).await()

    /** Set while Google's permission screen is open, so Atlas can finish the sign-in on return even if the screen that started it is gone. */
    @Volatile var pending = false

    /** Called when Atlas comes back to the front: if a Google sign-in was open, asks Google again (no screen this time) and keeps the token. */
    suspend fun finishPending(a: Activity) {
        if (!pending) return
        pending = false
        runCatching { authorize(a) }.onSuccess { r -> if (!r.hasResolution()) accept(a.applicationContext, r) }
    }

    /** Keeps the token Google gave and marks Google as connected. */
    fun accept(c: Context, r: AuthorizationResult) {
        val t = r.accessToken.orEmpty()
        if (t.isBlank()) return
        token = t; tokenAt = System.currentTimeMillis()
        prefs(c).edit().putBoolean("on", true).putBoolean("lapsed", false).apply()
        Connectors.version++; _state.value++
    }

    fun disconnect(c: Context) {
        token = ""; tokenAt = 0
        prefs(c).edit().putBoolean("on", false).putBoolean("lapsed", false).apply()
        Connectors.version++; _state.value++
    }

    /** A fresh access token. Google renews it silently while permission still stands; if it asks again, Google needs a Reconnect. */
    private suspend fun bearer(c: Context): String {
        if (token.isNotBlank() && System.currentTimeMillis() - tokenAt < 45 * 60_000L) return token
        val r = runCatching { Identity.getAuthorizationClient(c).authorize(request()).await() }.getOrNull()
        if (r == null || r.hasResolution() || r.accessToken.isNullOrBlank()) {
            prefs(c).edit().putBoolean("lapsed", true).apply(); _state.value++
            throw IllegalStateException("Google needs you to sign in again. Open Plugins and tap Reconnect on Google.")
        }
        token = r.accessToken.orEmpty(); tokenAt = System.currentTimeMillis()
        return token
    }

    // ───────────── the tools ─────────────

    private fun schema(vararg props: Triple<String, String, Boolean>) = JSONObject().put("type", "object").put("properties", JSONObject().apply {
        props.forEach { (k, d, _) -> put(k, JSONObject().put("type", if (k == "max" || k == "days") "integer" else "string").put("description", d)) }
    }).put("required", JSONArray(props.filter { it.third }.map { it.first }))

    fun tools(c: Context): List<McpTool> = if (!connected(c)) emptyList() else listOf(
        McpTool("Google", "google_gmail_search", "Search the user's Gmail. Uses Gmail search words, like from:dana is:unread newer_than:7d. Returns sender, subject, date, snippet and id.",
            schema(Triple("query", "Gmail search words", true), Triple("max", "How many, up to 20", false))),
        McpTool("Google", "google_gmail_read", "Read one Gmail message in full by its id.", schema(Triple("id", "Message id from google_gmail_search", true))),
        McpTool("Google", "google_gmail_send", "Send an email from the user's Gmail. Only after the user approved the exact words and recipients.",
            schema(Triple("to", "Recipient email addresses, comma separated", true), Triple("subject", "Subject line", true), Triple("body", "Plain text body", true))),
        McpTool("Google", "google_calendar_list_events", "List events on the user's main Google Calendar for the next few days.",
            schema(Triple("days", "How many days ahead, default 7", false))),
        McpTool("Google", "google_calendar_create_event", "Add an event to the user's main Google Calendar. start and end are ISO times like 2026-12-14T15:00:00+05:00.",
            schema(Triple("title", "Event title", true), Triple("start", "Start time, ISO 8601 with offset", true), Triple("end", "End time, ISO 8601 with offset", true),
                Triple("attendees", "Guest email addresses, comma separated (optional)", false))),
        McpTool("Google", "google_drive_search", "Find files in the user's Google Drive by name or words inside.",
            schema(Triple("query", "Words to find", true), Triple("max", "How many, up to 20", false)))
    )

    fun owns(name: String) = name.startsWith("google_")

    suspend fun call(c: Context, name: String, a: JSONObject): String = withContext(Dispatchers.IO) {
        val b = bearer(c)
        when (name) {
            "google_gmail_search" -> {
                val max = a.optInt("max", 8).coerceIn(1, 20)
                val list = get(b, "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=$max&q=" + enc(a.optString("query")))
                val ids = list.optJSONArray("messages") ?: JSONArray()
                if (ids.length() == 0) return@withContext "No mail matched."
                (0 until ids.length()).joinToString("\n") { i ->
                    val id = ids.getJSONObject(i).optString("id")
                    val m = get(b, "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date")
                    val h = headers(m)
                    "• ${h["From"].orEmpty()} | ${h["Subject"].orEmpty()} | ${h["Date"].orEmpty()} | ${m.optString("snippet").take(160)} | id=$id"
                }
            }
            "google_gmail_read" -> {
                val m = get(b, "https://gmail.googleapis.com/gmail/v1/users/me/messages/${enc(a.optString("id"))}?format=full")
                val h = headers(m)
                "From: ${h["From"]}\nTo: ${h["To"]}\nDate: ${h["Date"]}\nSubject: ${h["Subject"]}\n\n" + (plainText(m.optJSONObject("payload")) ?: m.optString("snippet")).take(5000)
            }
            "google_gmail_send" -> {
                val to = a.optString("to").trim()
                require(to.isNotBlank()) { "No recipient given" }
                val mime = "To: $to\r\nSubject: ${a.optString("subject")}\r\nContent-Type: text/plain; charset=UTF-8\r\nMIME-Version: 1.0\r\n\r\n${a.optString("body")}"
                val raw = Base64.encodeToString(mime.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                val r = post(b, "https://gmail.googleapis.com/gmail/v1/users/me/messages/send", JSONObject().put("raw", raw))
                "Sent to $to (message ${r.optString("id")})."
            }
            "google_calendar_list_events" -> {
                val days = a.optInt("days", 7).coerceIn(1, 60)
                val now = System.currentTimeMillis()
                val e = get(b, "https://www.googleapis.com/calendar/v3/calendars/primary/events?singleEvents=true&orderBy=startTime&maxResults=50&timeMin=" +
                    enc(iso(now)) + "&timeMax=" + enc(iso(now + days * 86_400_000L)))
                val items = e.optJSONArray("items") ?: JSONArray()
                if (items.length() == 0) "Nothing on the calendar in the next $days days." else (0 until items.length()).joinToString("\n") { i ->
                    val it = items.getJSONObject(i)
                    val s = it.optJSONObject("start")?.let { st -> st.optString("dateTime").ifBlank { st.optString("date") } }.orEmpty()
                    val en = it.optJSONObject("end")?.let { st -> st.optString("dateTime").ifBlank { st.optString("date") } }.orEmpty()
                    "• ${it.optString("summary", "(no title)")} | $s to $en" + (it.optString("location").takeIf { l -> l.isNotBlank() }?.let { l -> " | $l" } ?: "")
                }
            }
            "google_calendar_create_event" -> {
                val ev = JSONObject().put("summary", a.optString("title"))
                    .put("start", JSONObject().put("dateTime", a.optString("start"))).put("end", JSONObject().put("dateTime", a.optString("end")))
                a.optString("attendees").split(',').map { it.trim() }.filter { it.contains('@') }.takeIf { it.isNotEmpty() }?.let { l ->
                    ev.put("attendees", JSONArray(l.map { JSONObject().put("email", it) }))
                }
                val r = post(b, "https://www.googleapis.com/calendar/v3/calendars/primary/events", ev)
                "Added \"${r.optString("summary")}\" to your calendar."
            }
            "google_drive_search" -> {
                val q = a.optString("query").replace("'", "\\'")
                val max = a.optInt("max", 10).coerceIn(1, 20)
                val r = get(b, "https://www.googleapis.com/drive/v3/files?pageSize=$max&fields=" + enc("files(id,name,mimeType,modifiedTime,webViewLink)") +
                    "&q=" + enc("(name contains '$q' or fullText contains '$q') and trashed = false"))
                val f = r.optJSONArray("files") ?: JSONArray()
                if (f.length() == 0) "No files matched." else (0 until f.length()).joinToString("\n") { i ->
                    val it = f.getJSONObject(i)
                    "• ${it.optString("name")} | ${it.optString("mimeType").substringAfterLast('.')} | changed ${it.optString("modifiedTime").take(10)} | ${it.optString("webViewLink")}"
                }
            }
            else -> throw IllegalStateException("No Google tool called $name")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun iso(t: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))

    private fun headers(m: JSONObject): Map<String, String> = m.optJSONObject("payload")?.optJSONArray("headers")?.let { a ->
        (0 until a.length()).associate { a.getJSONObject(it).optString("name") to a.getJSONObject(it).optString("value") }
    }.orEmpty()

    private fun plainText(p: JSONObject?): String? {
        if (p == null) return null
        if (p.optString("mimeType") == "text/plain") p.optJSONObject("body")?.optString("data")?.takeIf { it.isNotBlank() }?.let {
            return String(Base64.decode(it, Base64.URL_SAFE))
        }
        val parts = p.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) plainText(parts.optJSONObject(i))?.let { return it }
        return null
    }

    private fun get(b: String, url: String): JSONObject = http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $b").build()).execute().use { r ->
        val t = r.body?.string().orEmpty()
        if (r.code == 401) { token = "" ; throw IllegalStateException("Google asked to sign in again. Try once more.") }
        if (!r.isSuccessful) throw IllegalStateException("Google said ${r.code}: ${t.take(200)}")
        JSONObject(t)
    }

    private fun post(b: String, url: String, body: JSONObject): JSONObject =
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $b").post(body.toString().toRequestBody(JSON)).build()).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IllegalStateException("Google said ${r.code}: ${t.take(200)}")
            JSONObject(t)
        }
}
