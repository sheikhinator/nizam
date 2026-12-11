package com.nizam.app.feature.reach

import android.content.Context
import com.nizam.app.feature.notify.Notifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Atlas Reach: everything that lets Atlas act outside its own screens — the Telegram line, Atlas in group
 * chats, phone calls, the login keyring and spending limits, the skill curator, the soul, loose ends and
 * your judgment. Shared helpers live here.
 */
object Reach {
    fun p(c: Context) = c.getSharedPreferences("reach", 0)

    // keys (set in Settings › API keys, or built in from the GitHub secrets ATLAS_KEY_TELEGRAM / _TWILIO / _TWILIO_FROM)
    fun telegramToken(c: Context) = p(c).getString("tg_token", "").orEmpty().trim()
    fun twilio(c: Context): Pair<String, String>? = p(c).getString("twilio", "").orEmpty().trim().split(':', limit = 2)
        .takeIf { it.size == 2 && it[0].isNotBlank() && it[1].isNotBlank() }?.let { it[0].trim() to it[1].trim() }
    fun twilioFrom(c: Context) = p(c).getString("twilio_from", "").orEmpty().trim()

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }

    suspend fun get(url: String, auth: Pair<String, String>? = null): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url)
        auth?.let { b.header("Authorization", Credentials.basic(it.first, it.second)) }
        http.newCall(b.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(200)}")
            body
        }
    }

    suspend fun bytes(url: String, auth: Pair<String, String>? = null): ByteArray = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url)
        auth?.let { b.header("Authorization", Credentials.basic(it.first, it.second)) }
        http.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun postForm(url: String, form: Map<String, String>, auth: Pair<String, String>? = null): String = withContext(Dispatchers.IO) {
        val fb = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val b = Request.Builder().url(url).post(fb)
        auth?.let { b.header("Authorization", Credentials.basic(it.first, it.second)) }
        http.newCall(b.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(240)}")
            body
        }
    }

    suspend fun postJson(url: String, json: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).post(json.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(240)}")
            body
        }
    }

    /** Tells the owner something: a notification, and a Telegram message too when the line is paired. */
    fun tell(c: Context, id: Int, title: String, body: String, route: String? = null) {
        runCatching { Notifications.post(c, Notifications.CHANNEL_NUDGE, id, title, body, route) }
        runCatching { Line.sendLater(c, "*$title*\n$body") }
    }
}
