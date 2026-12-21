package com.sheikhinator.seal.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import com.sheikhinator.seal.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LOCKS = listOf(0 to "Instantly", 60 to "After 1 minute", 300 to "After 5 minutes")

/** Swaps the home-screen icon between Seal and a plain Notes icon. */
fun applyDisguise(ctx: Context, on: Boolean) {
    val pm = ctx.packageManager
    val pkg = ctx.packageName
    val notes = ComponentName(pkg, "com.sheikhinator.seal.LauncherNotes")
    val seal = ComponentName(pkg, "com.sheikhinator.seal.LauncherSeal")
    val show = if (on) notes else seal
    val hide = if (on) seal else notes
    pm.setComponentEnabledSetting(show, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    pm.setComponentEnabledSetting(hide, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
}

@Composable
fun SettingsScreen(act: FragmentActivity) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val p = LocalPal.current
    val ix by app.vault.index.collectAsState()
    val scope = rememberCoroutineScope()
    var changingPin by remember { mutableStateOf(false) }
    val size by produceState(0L, ix) { value = withContext(Dispatchers.IO) { app.vault.totalBytes() } }
    val bio = remember { canUseFingerprint(act) }
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp)
    ) {
        Heading("Settings", modifier = Modifier.padding(start = 4.dp))

        SectionLabel("Security")
        Card {
            ValueRow("Change PIN", null, { changingPin = true })
            Divider()
            if (bio) {
                SwitchRow("Fingerprint unlock", null, prefs.fingerprint) { on ->
                    if (on) askFingerprint(act, "Turn on fingerprint") { prefs.setFingerprint(true) }
                    else prefs.setFingerprint(false)
                }
                Divider()
            }
            ValueRow("Auto-lock", LOCKS.firstOrNull { it.first == prefs.autoLock }?.second ?: "Instantly", {
                val i = LOCKS.indexOfFirst { it.first == prefs.autoLock }
                prefs.setAutoLock(LOCKS[(i + 1) % LOCKS.size].first)
            })
            Divider()
            SwitchRow("Block screenshots", "Also hides the app in the recent apps view", prefs.blockScreenshots) { prefs.setBlockScreenshots(it) }
            Divider()
            SwitchRow("Disguise icon", "Shows as Notes on your home screen", prefs.disguise) { on ->
                runCatching { applyDisguise(ctx, on) }
                    .onSuccess {
                        prefs.setDisguise(on)
                        Toast.makeText(ctx, if (on) "Icon changed to Notes" else "Icon changed back to Seal", Toast.LENGTH_SHORT).show()
                    }
            }
        }

        SectionLabel("Look")
        Card {
            SwitchRow("Blur collection covers", "Covers stay blurred until you open a collection", prefs.blurThumbs) { prefs.setBlurThumbs(it) }
            Divider()
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                androidx.compose.material3.Text("Theme")
                Spacer(Modifier.height(10.dp))
                Segmented(
                    listOf("Cream", "Dark"), if (prefs.theme == ThemeMode.DARK) 1 else 0,
                    { prefs.setTheme(if (it == 1) ThemeMode.DARK else ThemeMode.CREAM) },
                    Modifier.fillMaxWidth(),
                )
            }
        }

        SectionLabel("Storage")
        Card {
            ValueRow("Vault size", formatBytes(size))
            Divider()
            ValueRow("Items", "${ix.items.size} in ${ix.cols.size} collections")
            Divider()
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                androidx.compose.material3.Text("Fully offline")
                Sub("Seal has no internet permission. Files are locked with AES-256, and the key never leaves this phone's secure hardware.")
            }
        }

        SectionLabel("Lock now")
        Card { ValueRow("Lock the vault", null, { app.locked = true }) }

        Sub("Seal $version", Modifier.padding(start = 6.dp, top = 20.dp))
        Spacer(Modifier.height(24.dp))
    }

    if (changingPin) {
        Dialog(onDismissRequest = { changingPin = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ChangePin(onDone = { msg ->
                changingPin = false
                if (msg != null) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            })
        }
    }
}

@Composable
private fun ChangePin(onDone: (String?) -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(0) }
    var fresh by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(prefs.waitLeft()) }
    LaunchedEffect(wait > 0) {
        while (wait > 0) {
            delay(500)
            wait = prefs.waitLeft()
        }
    }

    val title = listOf("Current PIN", "New PIN", "Repeat new PIN")[stage]
    val sub = error ?: when {
        wait > 0 -> "Too many tries. Wait ${(wait + 999) / 1000}s."
        stage == 0 -> "Enter the PIN you use now"
        stage == 1 -> "4 to 8 digits"
        else -> "Type it once more"
    }
    PinPad(
        title = title, sub = sub, subIsError = error != null || wait > 0,
        autoLength = if (stage == 0) prefs.pinLength else 0,
        enabled = !busy && wait == 0L, showBio = false, onBio = {},
        onCancel = { onDone(null) },
        onSubmit = { pin, clear ->
            when (stage) {
                0 -> {
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.Default) { prefs.checkPin(pin) }
                        busy = false
                        clear()
                        if (ok) {
                            stage = 1; error = null
                        } else {
                            error = "Wrong PIN"; wait = prefs.waitLeft()
                        }
                    }
                }
                1 -> {
                    fresh = pin; stage = 2; error = null; clear()
                }
                else -> {
                    if (pin != fresh) {
                        stage = 1; error = "Those didn't match. Try again."; clear()
                    } else {
                        busy = true
                        scope.launch {
                            withContext(Dispatchers.Default) { prefs.setPin(pin) }
                            busy = false
                            onDone("PIN changed")
                        }
                    }
                }
            }
        },
    )
}
