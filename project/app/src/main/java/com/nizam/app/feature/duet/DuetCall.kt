package com.nizam.app.feature.duet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.nizam.app.AppContainer
import com.nizam.app.ui.design.PulseState
import com.nizam.app.ui.style.AtlasLogo
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * A live call with Atlas. You talk, Atlas answers out loud, and you can talk over it to cut in.
 * It is the same Atlas as the chat: same memory, same tools, and every turn lands in the chat too,
 * so a call can start a task, log something or look something up.
 */
@Composable
fun DuetCall(container: AppContainer, channel: String, onClose: () -> Unit) {
    val c = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var phase by remember { mutableStateOf("idle") }   // idle · listening · thinking · speaking
    var heard by remember { mutableStateOf("") }
    var said by remember { mutableStateOf("") }
    var muted by remember { mutableStateOf(false) }
    var pendingTurn by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val recognizer = remember { if (SpeechRecognizer.isRecognitionAvailable(c)) SpeechRecognizer.createSpeechRecognizer(c) else null }
    val tts = remember { mutableStateOf<TextToSpeech?>(null) }
    val left = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    val spoken = remember { StringBuilder() }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, runCatching { com.nizam.app.feature.future.Lang.speechTag(c) }.getOrNull() ?: Locale.getDefault().toLanguageTag())

    fun listen() {
        if (muted || recognizer == null || !granted) { if (phase != "thinking") phase = "idle"; return }
        phase = "listening"; heard = ""
        runCatching { recognizer.startListening(intent()) }
    }

    fun speak(text: String) {
        val t = tts.value ?: return
        val clean = AtlasMind.clean(text).replace(Regex("[*#_`>]"), "").replace(Regex("\\n+"), ". ").trim()
        if (clean.isBlank()) return
        t.language = if (clean.any { it in '؀'..'ۿ' }) Locale("ur", "PK") else Locale.getDefault()
        left.incrementAndGet(); phase = "speaking"; spoken.append(' ').append(clean.lowercase())
        t.speak(clean, TextToSpeech.QUEUE_ADD, null, "duet${System.nanoTime()}")
        // keep the ear open so they can talk over Atlas
        if (!muted && recognizer != null) runCatching { recognizer.startListening(intent()) }
    }

    fun interrupt() {
        tts.value?.stop(); left.set(0); spoken.clear(); listen()
    }

    DisposableEffect(Unit) {
        val t = TextToSpeech(c) { }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (left.decrementAndGet() <= 0) { left.set(0); main.post { if (phase == "speaking") listen() } }
            }
            @Deprecated("") override fun onError(id: String?) { onDone(id) }
        })
        tts.value = t
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(type: Int, b: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                val txt = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (phase == "speaking") {
                    // only them, not Atlas's own voice coming back through the mic
                    val ws = txt.lowercase().split(" ").filter { it.length > 2 }
                    if (ws.size >= 3 && ws.count { it in spoken } < ws.size / 2) {
                        tts.value?.stop(); left.set(0); spoken.clear(); phase = "listening"; heard = txt
                    }
                } else heard = txt
            }
            override fun onResults(b: Bundle?) {
                if (phase == "speaking") return
                val text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                heard = ""
                if (text.isBlank()) { listen(); return }
                said = text; phase = "thinking"
                val t0 = System.currentTimeMillis()
                DuetBrain.send(container, channel, text)
                pendingTurn = text to t0
            }
            override fun onError(e: Int) {
                if (phase == "speaking" || phase == "thinking") return
                if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) main.postDelayed({ listen() }, 250)
                else phase = "idle"
            }
        })
        onDispose { runCatching { recognizer?.destroy() }; t.stop(); t.shutdown() }
    }

    // wait for Atlas's answer in the chat, then say it
    LaunchedEffect(pendingTurn) {
        val (_, t0) = pendingTurn ?: return@LaunchedEffect
        var waited = 0
        var quiet = 0
        while (waited < 180_000) {
            delay(300); waited += 300
            val busy = channel in DuetBrain.typing.value
            val fresh = DuetStore.inChannel(channel).filter { !it.fromUser && it.at >= t0 && it.text.isNotBlank() }
            if (!busy && fresh.isNotEmpty()) { quiet += 300; if (quiet >= 900) break } else quiet = 0
        }
        val fresh = DuetStore.inChannel(channel).filter { !it.fromUser && it.at >= t0 && it.text.isNotBlank() }
        if (fresh.isEmpty()) { speak("Sorry, I didn't get an answer back. Try again?") }
        else fresh.forEach { speak(it.text) }
        pendingTurn = null
    }

    LaunchedEffect(granted) { if (granted) listen() else ask.launch(Manifest.permission.RECORD_AUDIO) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(runCatching { com.nizam.app.feature.presence.Presence.atlasName(c) }.getOrDefault("Atlas"),
                    style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 32.dp))
                Crossfade(phase, label = "callPhase") { p ->
                    Text(when (p) {
                        "listening" -> "Listening"
                        "thinking" -> "Working on it"
                        "speaking" -> "Talk over me to cut in"
                        else -> if (!granted) "Allow the microphone to talk" else if (muted) "Muted" else "Tap the light to talk"
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(220.dp).clip(CircleShape).clickable {
                    when {
                        !granted -> ask.launch(Manifest.permission.RECORD_AUDIO)
                        recognizer == null -> com.nizam.app.ui.components.Feedback.show("Speech recognition isn't available on this phone")
                        phase == "speaking" -> interrupt()
                        phase == "idle" -> { muted = false; listen() }
                    }
                }, contentAlignment = Alignment.Center) {
                    AtlasLogo(when (phase) {
                        "listening" -> PulseState.LISTENING
                        "thinking" -> PulseState.THINKING
                        "speaking" -> PulseState.WHISPERING
                        else -> PulseState.IDLE
                    }, diameter = 200.dp)
                }
                Spacer(Modifier.height(28.dp))
                Text(heard.ifBlank { said }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().height(80.dp))
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable {
                        muted = !muted
                        if (muted) { runCatching { recognizer?.cancel() }; if (phase == "listening") phase = "idle" } else listen()
                    }, contentAlignment = Alignment.Center) {
                        Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, contentDescription = if (muted) "Unmute" else "Mute")
                    }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error).clickable {
                        runCatching { recognizer?.cancel() }; tts.value?.stop(); onClose()
                    }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.CallEnd, contentDescription = "End call", tint = MaterialTheme.colorScheme.onError)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
