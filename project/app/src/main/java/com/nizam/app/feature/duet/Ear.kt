package com.nizam.app.feature.duet

import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.nizam.app.ui.components.Feedback

/** The chat's mic: whether it is listening now, and a tap that starts or stops it. */
class Ear(val hearing: Boolean, val toggle: () -> Unit)

/**
 * The mic listens inside Atlas, so the words land in the box as they're spoken and never get lost on the way
 * back from another app. Google's own mic screen ([fallback]) is only for phones with no speech engine.
 */
@Composable
fun rememberEar(draft: () -> String, onDraft: (String) -> Unit, fallback: () -> Unit = {}): Ear {
    val ctx = LocalContext.current
    var hearing by remember { mutableStateOf(false) }
    val rec = remember { mutableStateOf<SpeechRecognizer?>(null) }
    val get by rememberUpdatedState(draft)
    val set by rememberUpdatedState(onDraft)
    val other by rememberUpdatedState(fallback)
    DisposableEffect(Unit) { onDispose { runCatching { rec.value?.destroy() } } }

    fun start(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return false
        runCatching { rec.value?.destroy() }
        val r = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx) }.getOrNull() ?: return false
        rec.value = r
        val base = get().trim()
        fun put(t: String) { if (t.isNotBlank()) set(if (base.isBlank()) t else "$base $t") }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: android.os.Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(code: Int) {
                hearing = false
                Feedback.show(when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that. Tap the mic and try again."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Atlas needs the microphone to hear you."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "The mic needs the internet on this phone. Try again when you're online."
                    else -> "The mic stopped before it heard you. Tap it to try again."
                })
            }
            override fun onResults(b: android.os.Bundle) {
                hearing = false
                b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { put(it) }
            }
            override fun onPartialResults(b: android.os.Bundle) {
                b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { put(it) }
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, com.nizam.app.feature.future.Lang.speechTag() ?: java.util.Locale.getDefault().toLanguageTag())
        return runCatching { r.startListening(intent); hearing = true }.isSuccess
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok || !start()) other()
    }
    return Ear(hearing) {
        if (hearing) { runCatching { rec.value?.stopListening() }; hearing = false }
        else if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            runCatching { ask.launch(android.Manifest.permission.RECORD_AUDIO) }.onFailure { other() }
        else if (!start()) other()
    }
}
