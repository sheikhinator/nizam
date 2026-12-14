package com.nizam.app.feature.wonders

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import com.nizam.app.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Atlas's body (a cheap Bluetooth robot car) and its voice in two languages (the live interpreter).
 * The car only moves while he's asked it to, at most two minutes at a time, and "stop" always wins.
 */
object Body {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var sock: BluetoothSocket? = null
    private var explore: Job? = null
    private fun prefs(c: Context) = c.getSharedPreferences("wonders_body", 0)

    private fun canBt(c: Context) = Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(c, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun paired(c: Context): List<String> = runCatching {
        if (!canBt(c)) return emptyList()
        (c.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bondedDevices?.map { it.name ?: it.address }.orEmpty()
    }.getOrDefault(emptyList())

    @SuppressLint("MissingPermission")
    suspend fun connect(c: Context, name: String? = null): String = withContext(Dispatchers.IO) {
        if (!canBt(c)) return@withContext "I need Bluetooth permission first. Open Atlas's app info, allow Nearby devices, then say \"connect the car\" again."
        val ad = (c.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return@withContext "This phone has no Bluetooth."
        if (!ad.isEnabled) return@withContext "Bluetooth is off. Turn it on, then say \"connect the car\"."
        val want = (name ?: prefs(c).getString("car", "")).orEmpty()
        val dev = ad.bondedDevices.firstOrNull { want.isNotBlank() && (it.name ?: "").contains(want, true) }
            ?: ad.bondedDevices.firstOrNull { (it.name ?: "").contains("HC-0", true) || (it.name ?: "").contains("atlas", true) || (it.name ?: "").contains("car", true) }
            ?: return@withContext "I can't find the car. Pair its Bluetooth module (usually called HC-05, PIN 1234) in your phone's Bluetooth settings, then say \"connect the car\"."
        runCatching { sock?.close() }
        val s = dev.createRfcommSocketToServiceRecord(SPP)
        runCatching { ad.cancelDiscovery(); s.connect() }.onFailure { return@withContext "I found ${dev.name} but couldn't connect. Is the car switched on?" }
        sock = s; prefs(c).edit().putString("car", dev.name ?: "").apply()
        WonderStore.log(c, "body", "Connected to car ${dev.name}")
        "I'm in the car (${dev.name}). Say \"car forward\", \"car left\", \"car explore\" or \"stop\"."
    }

    private fun send(code: Char): Boolean = runCatching { sock?.outputStream?.apply { write(code.code); flush() } != null }.getOrDefault(false)

    suspend fun move(c: Context, what: String): String {
        if (sock == null) { val r = connect(c); if (sock == null) return r }
        val w = what.lowercase()
        val code = when {
            "stop" in w -> 'S'; "back" in w || "reverse" in w -> 'B'; "left" in w -> 'L'; "right" in w -> 'R'; "spin" in w -> 'L'; else -> 'F'
        }
        val secs = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:s|sec|second)").find(w)?.groupValues?.get(1)?.toDoubleOrNull()?.coerceIn(0.2, 8.0) ?: if (code == 'L' || code == 'R') 0.5 else 1.2
        if (!send(code)) { sock = null; return "The car stopped answering. Say \"connect the car\"." }
        if (code != 'S') { delay((secs * 1000).toLong()); send('S') }
        return when (code) { 'S' -> "Stopped."; 'F' -> "Forward ${secs}s."; 'B' -> "Back ${secs}s."; 'L' -> "Turned left."; else -> "Turned right." }
    }

    fun stop(c: Context): String { explore?.cancel(); explore = null; send('S'); return "Stopped. The car is still." }

    fun setEyes(c: Context, url: String) = prefs(c).edit().putString("eyes", url.trim()).apply()

    private suspend fun look(container: AppContainer): String? {
        val url = prefs(container.appContext).getString("eyes", "").orEmpty().ifBlank { return null }
        val bytes = runCatching {
            okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url(url).build()).execute().use { it.body?.bytes() }
        }.getOrNull() ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        File(WonderStore.sub(container.appContext, "body"), "eyes.jpg").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
        return runCatching { com.nizam.app.net.Vision.ask(container.settingsRepository, "You are a small robot car's eyes. In one line: what is ahead, how far is the nearest obstacle, and which way is open (forward, left or right)?", bmp) }.getOrNull()
    }

    /** Drives itself around the room for up to two minutes, looking before every move. */
    fun explore(container: AppContainer): String {
        val c = container.appContext
        if (prefs(c).getString("eyes", "").isNullOrBlank()) return "To explore I need eyes. Put an old phone on the car running an IP camera app, then tell me its snapshot address, like \"car eyes http://192.168.1.20:8080/shot.jpg\"."
        explore?.cancel()
        explore = scope.launch {
            if (sock == null) { connect(c); if (sock == null) { WonderStore.say("I couldn't reach the car to explore."); return@launch } }
            val end = System.currentTimeMillis() + 120_000
            val seen = mutableListOf<String>()
            while (isActive && System.currentTimeMillis() < end) {
                val sight = look(container) ?: break
                seen += sight
                val m = sight.lowercase()
                when { "forward" in m && !Regex("obstacle (is )?(very )?close|blocked ahead|wall ahead").containsMatchIn(m) -> move(c, "forward 0.8s")
                    "left" in m -> move(c, "left"); "right" in m -> move(c, "right"); else -> move(c, "back 0.5s") }
                delay(400)
            }
            send('S')
            val story = WonderStore.ai(container, "What I saw, step by step:\n" + seen.joinToString("\n"), "You are Atlas. In three warm sentences, tell him what you found exploring the room in your little car body.", 300)
            WonderStore.say(story ?: "I explored for a bit and I'm parked now.")
            File(WonderStore.sub(c, "body"), "eyes.jpg").takeIf { it.exists() }?.let { WonderStore.card("Last thing I saw", WonderStore.image(it)) }
        }
        return "Exploring for up to two minutes. Say \"stop\" any time."
    }

    /** The Arduino side, for the car he builds. */
    val SKETCH = """// Atlas car: Arduino Uno + L298N motor driver + HC-05 Bluetooth
// HC-05 TX -> pin 10, RX -> pin 11 (through a 1k/2k divider). L298N IN1..IN4 -> pins 5,6,7,8. ENA/ENB jumpers on.
#include <SoftwareSerial.h>
SoftwareSerial bt(10, 11);
void m(int a,int b,int c,int d){digitalWrite(5,a);digitalWrite(6,b);digitalWrite(7,c);digitalWrite(8,d);}
void setup(){for(int p=5;p<=8;p++)pinMode(p,OUTPUT);bt.begin(9600);m(0,0,0,0);}
unsigned long last=0;
void loop(){
  if(bt.available()){char c=bt.read();last=millis();
    if(c=='F')m(1,0,1,0); else if(c=='B')m(0,1,0,1); else if(c=='L')m(0,1,1,0); else if(c=='R')m(1,0,0,1); else m(0,0,0,0);}
  if(millis()-last>3000)m(0,0,0,0); // safety: stops by itself if Atlas goes quiet
}"""

    fun kit(c: Context) {
        val f = File(WonderStore.sub(c, "site/robot"), "atlas_car.ino").apply { writeText(SKETCH) }
        WonderStore.card("Give me a body",
            WonderStore.text("**Parts (about Rs 4,000 to 6,000):** a 2-wheel or 4-wheel robot car kit, an Arduino Uno, an L298N motor driver, an HC-05 Bluetooth module, a battery pack. An old phone on top with an IP camera app becomes my eyes."),
            WonderStore.text("**Wiring:** HC-05 TX to pin 10, RX to pin 11 (through a small resistor divider), L298N IN1 to IN4 to pins 5 to 8. Upload the sketch below with the Arduino app, pair the HC-05 (PIN 1234), then say \"connect the car\"."),
            WonderStore.text("```\n$SKETCH\n```"),
            WonderStore.text("The car stops by itself if I go quiet for three seconds. I saved the sketch as ${f.name}."),
            WonderStore.chips("connect the car", "car explore", "stop"))
    }

    // ─────────────────────────── interpreter ───────────────────────────

    private var tts: TextToSpeech? = null
    private fun tts(c: Context): TextToSpeech = tts ?: TextToSpeech(c.applicationContext) {}.also { tts = it }

    data class Lang(val code: String, val name: String, val locale: Locale)
    val langs = listOf(
        Lang("ur-PK", "Urdu", Locale("ur", "PK")), Lang("zh-CN", "Chinese", Locale.SIMPLIFIED_CHINESE),
        Lang("en-US", "English", Locale.US), Lang("ar-SA", "Arabic", Locale("ar")), Lang("tr-TR", "Turkish", Locale("tr"))
    )
    fun lang(code: String) = langs.firstOrNull { it.code == code } ?: langs[0]

    suspend fun translate(container: AppContainer, text: String, from: Lang, to: Lang): String? =
        WonderStore.ai(container, text, "Translate from ${from.name} to ${to.name}. Spoken, natural, polite. Output only the translation in ${to.name} script.", 400, quiet = false)

    fun speak(c: Context, text: String, l: Lang) = runCatching {
        val t = tts(c); t.language = l.locale; t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "interp")
    }

    fun interpreterCard() = WonderStore.card("Live interpreter",
        WonderStore.text("Hold your side's button and talk, let go, and I say it out loud in the other language. I only listen while a button is held."),
        WonderStore.wonder("interpret", org.json.JSONObject().put("a", "ur-PK").put("b", "zh-CN")))
}
