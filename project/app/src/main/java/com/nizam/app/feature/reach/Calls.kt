package com.nizam.app.feature.reach

import android.content.Context
import android.util.Base64
import com.nizam.app.feature.jarvis.Background
import com.nizam.app.feature.next.JsonStore
import com.nizam.app.feature.phone.PhoneActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Atlas phones people for you. Through your Twilio account, Atlas calls a number, says your message in a clear
 * voice, asks one question, records the answer, then transcribes and sums it up for you (in Atlas and on
 * Telegram). Good for "ask the tailor if my suit is ready" or "tell the plumber I'll be late".
 * Every call is your choice: Atlas never phones anyone on its own.
 */
object Calls {
    fun store(c: Context) = JsonStore(c, "reach_calls")
    fun all(c: Context) = store(c).all().sortedByDescending { it.optLong("t") }
    fun ready(c: Context) = Reach.twilio(c) != null && Reach.twilioFrom(c).isNotBlank()

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Normalises a Pakistani or international number to +E.164; looks names up in contacts. */
    fun resolve(c: Context, who: String): Pair<String, String>? {
        val raw = who.trim()
        val digits = raw.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 7 && raw.count { it.isLetter() } == 0) return raw to e164(digits)
        val hit = runCatching { PhoneActions.findNumber(c, raw) }.getOrNull() ?: return null
        return hit.first to e164(hit.second.filter { it.isDigit() || it == '+' })
    }
    private fun e164(n: String): String = when {
        n.startsWith("+") -> n
        n.startsWith("00") -> "+" + n.drop(2)
        n.startsWith("0") -> "+92" + n.drop(1)
        n.startsWith("92") -> "+$n"
        else -> "+$n"
    }

    /** Places the call and follows it in the background. Returns a line to show the user straight away. */
    fun place(c: Context, who: String, message: String, question: String): String {
        val auth = Reach.twilio(c) ?: return "Add your Twilio key first (Settings › API keys › Twilio: AccountSID:AuthToken)."
        val from = Reach.twilioFrom(c).ifBlank { return "Add the Twilio number Atlas calls from (Settings › API keys › Twilio number)." }
        if (message.isBlank() && question.isBlank()) return "Tell me what to say or ask."
        val (name, to) = resolve(c, who) ?: return "I couldn't find a number for “$who”."
        val voice = Reach.p(c).getString("call_voice", "Polly.Aditi").orEmpty()
        val lang = if (voice.startsWith("Polly.Aditi")) "en-IN" else "en-US"
        val intro = Reach.p(c).getString("call_intro", "Hello, this is an automated assistant calling on behalf of my owner.").orEmpty()
        val twiml = buildString {
            append("<Response><Pause length=\"1\"/>")
            append("<Say voice=\"${xml(voice)}\" language=\"$lang\">${xml(intro)}</Say>")
            if (message.isNotBlank()) append("<Say voice=\"${xml(voice)}\" language=\"$lang\">${xml(message)}</Say>")
            if (question.isNotBlank()) {
                append("<Say voice=\"${xml(voice)}\" language=\"$lang\">${xml(question)} Please answer after the beep.</Say>")
                append("<Record maxLength=\"60\" timeout=\"4\" playBeep=\"true\"/>")
            } else append("<Say voice=\"${xml(voice)}\" language=\"$lang\">Thank you. Goodbye.</Say>")
            append("</Response>")
        }
        val rec = store(c).add(JSONObject().put("who", name).put("to", to).put("message", message).put("question", question)
            .put("state", "calling").put("t", System.currentTimeMillis()))
        val app = c.applicationContext
        Background.scope.launch { follow(app, rec.optString("id"), auth, from, to, twiml) }
        return "Calling $name ($to)… I'll report back when they answer."
    }

    private suspend fun follow(c: Context, id: String, auth: Pair<String, String>, from: String, to: String, twiml: String) {
        val base = "https://api.twilio.com/2010-04-01/Accounts/${auth.first}"
        fun upd(f: (JSONObject) -> Unit) = store(c).update(id, f)
        val sid = runCatching {
            JSONObject(Reach.postForm("$base/Calls.json", mapOf("To" to to, "From" to from, "Twiml" to twiml), auth)).optString("sid")
        }.getOrElse { e -> upd { it.put("state", "failed").put("result", "Twilio refused the call: ${e.message?.take(200)}") }; done(c, id); return }
        upd { it.put("sid", sid) }
        var status = "queued"
        for (i in 0 until 60) {   // up to ~5 minutes
            delay(5000)
            status = runCatching { JSONObject(Reach.get("$base/Calls/$sid.json", auth)).optString("status") }.getOrDefault(status)
            upd { it.put("state", status) }
            if (status in setOf("completed", "failed", "busy", "no-answer", "canceled")) break
        }
        if (status != "completed") { upd { it.put("result", when (status) { "busy" -> "The line was busy."; "no-answer" -> "Nobody picked up."; else -> "The call didn't go through ($status)." }) }; done(c, id); return }
        val question = store(c).all().firstOrNull { it.optString("id") == id }?.optString("question").orEmpty()
        if (question.isBlank()) { upd { it.put("result", "Delivered your message.") }; done(c, id); return }
        delay(4000)
        val recSid = runCatching {
            val a = JSONObject(Reach.get("$base/Calls/$sid/Recordings.json", auth)).optJSONArray("recordings")
            if (a != null && a.length() > 0) a.getJSONObject(0).optString("sid") else ""
        }.getOrDefault("")
        if (recSid.isBlank()) { upd { it.put("result", "They picked up but didn't leave an answer.") }; done(c, id); return }
        val audio = runCatching { Reach.bytes("$base/Recordings/$recSid.mp3", auth) }.getOrNull()
        val summary = if (audio == null || audio.size < 800) "They answered, but the recording was empty." else transcribe(c, audio, question)
        upd { it.put("result", summary).put("recording", recSid) }
        done(c, id)
    }

    private suspend fun transcribe(c: Context, audio: ByteArray, question: String): String {
        val container = Background.container(c)
        val key = com.nizam.app.net.Router.keys(container.settingsRepository.geminiApiKey.first()).firstOrNull()
            ?: return "Recorded their answer (open Twilio to listen) — add a Gemini key so I can transcribe it."
        val body = JSONObject().put("contents", org.json.JSONArray().put(JSONObject().put("parts", org.json.JSONArray()
            .put(JSONObject().put("text", "This is a phone answer to the question: \"$question\". It may be in Urdu, Punjabi or English. " +
                "Reply in English with: Answer: <one-line answer>, then Transcript: <what they said, translated if needed>."))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/mp3").put("data", Base64.encodeToString(audio, Base64.NO_WRAP)))))))
        for (model in listOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-3-flash-preview")) {
            val out = runCatching {
                val r = JSONObject(Reach.postJson("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key", body.toString()))
                r.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
            }.getOrDefault("")
            if (out.isNotBlank()) return out.trim()
        }
        return "Recorded their answer, but I couldn't transcribe it right now."
    }

    private fun done(c: Context, id: String) {
        val o = store(c).all().firstOrNull { it.optString("id") == id } ?: return
        Reach.tell(c, 5700 + (id.hashCode() and 0x3F), "Call to ${o.optString("who")}", o.optString("result"), "nx/reachcalls")
    }
}
