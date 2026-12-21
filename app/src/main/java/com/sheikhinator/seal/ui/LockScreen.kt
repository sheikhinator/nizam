package com.sheikhinator.seal.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.sheikhinator.seal.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun canUseFingerprint(act: FragmentActivity): Boolean =
    BiometricManager.from(act).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

fun askFingerprint(act: FragmentActivity, title: String, onOk: () -> Unit) {
    val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setNegativeButtonText("Use PIN")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .build()
    prompt.authenticate(info)
}

/** Unlock, or set a PIN on first run. */
@Composable
fun LockScreen(act: FragmentActivity) {
    val app = LocalApp.current
    val prefs = app.prefs
    val setup = !prefs.hasPin
    var first by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(prefs.waitLeft()) }
    val scope = rememberCoroutineScope()
    val useBio = !setup && prefs.fingerprint && canUseFingerprint(act)

    LaunchedEffect(Unit) {
        if (useBio) askFingerprint(act, "Unlock Seal") { app.locked = false }
    }
    LaunchedEffect(wait > 0) {
        while (wait > 0) {
            delay(500)
            wait = prefs.waitLeft()
        }
    }

    val title = when {
        !setup -> "Welcome back"
        first == null -> "Create a PIN"
        else -> "Repeat your PIN"
    }
    val sub = when {
        wait > 0 -> "Too many tries. Wait ${(wait + 999) / 1000}s."
        error != null -> error!!
        !setup -> "Enter your PIN to open the vault"
        first == null -> "4 to 8 digits. It can't be recovered, so keep it safe."
        else -> "Type it once more to confirm"
    }

    PinPad(
        title = title,
        sub = sub,
        subIsError = error != null || wait > 0,
        autoLength = if (setup) 0 else prefs.pinLength,
        enabled = !busy && wait == 0L,
        showBio = useBio,
        onBio = { askFingerprint(act, "Unlock Seal") { app.locked = false } },
        onSubmit = { pin, clear ->
            if (setup) {
                if (pin.length < 4) {
                    error = "Use at least 4 digits"; clear()
                } else if (first == null) {
                    first = pin; error = null; clear()
                } else if (first == pin) {
                    busy = true
                    scope.launch {
                        withContext(Dispatchers.Default) { prefs.setPin(pin) }
                        busy = false
                        app.locked = false
                    }
                } else {
                    first = null; error = "Those didn't match. Start again."; clear()
                }
            } else {
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.Default) { prefs.checkPin(pin) }
                    busy = false
                    if (ok) app.locked = false
                    else {
                        error = "Wrong PIN"; clear(); wait = prefs.waitLeft()
                    }
                }
            }
        },
    )
}

/**
 * Number pad. With [autoLength] > 0 it submits as soon as that many digits are typed;
 * otherwise it shows a Continue button.
 */
@Composable
fun PinPad(
    title: String,
    sub: String,
    subIsError: Boolean,
    autoLength: Int,
    enabled: Boolean,
    showBio: Boolean,
    onBio: () -> Unit,
    onSubmit: (String, () -> Unit) -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    val p = LocalPal.current
    var pin by remember { mutableStateOf("") }
    val clear = { pin = "" }
    fun press(d: String) {
        if (!enabled || pin.length >= 8) return
        pin += d
        if (autoLength > 0 && pin.length == autoLength) onSubmit(pin, clear)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(44.dp)) {
            if (onCancel != null) RoundIcon(Ic.Close, onCancel, Modifier.align(Alignment.CenterStart))
        }
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.ic_seal_fg), null, modifier = Modifier.size(96.dp), colorFilter = if (p.dark) ColorFilter.tint(p.text) else null)
        Spacer(Modifier.height(8.dp))
        Heading(title, 30.sp)
        Spacer(Modifier.height(8.dp))
        Text(sub, color = if (subIsError) p.danger else p.sub, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.height(16.dp)) {
            val slots = maxOf(if (autoLength > 0) autoLength else 4, pin.length)
            for (i in 0 until slots) {
                val on = i < pin.length
                Box(
                    Modifier
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(if (on) p.text else Color.Transparent)
                        .border(1.5.dp, if (on) p.text else p.line, CircleShape)
                )
            }
        }
        Spacer(Modifier.weight(1f))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "bio", "0", "del")
        for (r in 0 until 4) {
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                for (c in 0 until 3) {
                    val k = keys[r * 3 + c]
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(if (k.length == 1) p.surface else Color.Transparent)
                            .clickable(enabled = enabled && (k != "bio" || showBio)) {
                                when (k) {
                                    "del" -> if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                    "bio" -> onBio()
                                    else -> press(k)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (k) {
                            "del" -> Icon(Ic.Backspace, "Delete", tint = p.text, modifier = Modifier.size(24.dp))
                            "bio" -> if (showBio) Icon(Ic.Finger, "Fingerprint", tint = p.text, modifier = Modifier.size(28.dp))
                            else -> Text(k, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Box(Modifier.height(56.dp), contentAlignment = Alignment.Center) {
            if (autoLength == 0 && pin.length >= 4) {
                PillButton("Continue", { onSubmit(pin, clear) }, enabled = enabled)
            }
        }
    }
}
