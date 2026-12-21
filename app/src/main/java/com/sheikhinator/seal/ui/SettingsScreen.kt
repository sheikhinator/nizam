package com.sheikhinator.seal.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.font.FontWeight
import com.sheikhinator.seal.ai.Ai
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
fun SettingsScreen(act: FragmentActivity, onLookAlikes: () -> Unit = {}) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val p = LocalPal.current
    val ix by app.vault.index.collectAsState()
    val scope = rememberCoroutineScope()
    var changingPin by remember { mutableStateOf(false) }
    var removingAi by remember { mutableStateOf(false) }
    val ai = app.ai
    val modelPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app.holdLock = false
        if (uri != null) ai.install(uri)
    }
    val desc = app.describer
    var removingDesc by remember { mutableStateOf(false) }
    var redoingAll by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf(false) }
    val descPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        app.holdLock = false
        if (uris.isNotEmpty()) desc.install(uris)
    }
    val notifAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.holdLock = false }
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

        SectionLabel("On-device AI")
        Card {
            if (!ai.ready) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    androidx.compose.material3.Text("Set up AI once", fontWeight = FontWeight.SemiBold)
                    Sub("Runs only on this phone. Seal itself never gets internet, before or after. Until then, everything else works as normal.")
                }
                Divider()
                ValueRow("1. Get AI model", "${Ai.MODEL_MB} MB", {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Ai.MODEL_URL))) }
                        .onFailure { Toast.makeText(ctx, "No browser found", Toast.LENGTH_SHORT).show() }
                })
                Divider()
                ValueRow("2. Add the model file", if (ai.installing) "Adding…" else "From Downloads", {
                    if (!ai.installing) {
                        app.holdLock = true
                        modelPick.launch(arrayOf("*/*"))
                    }
                })
            } else {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    androidx.compose.material3.Text("AI is on", fontWeight = FontWeight.SemiBold)
                    Sub(
                        if (ai.working && ai.todo > 0) "Getting to know your vault, ${ai.done} of ${ai.todo}"
                        else "Runs only on this phone, fully offline."
                    )
                }
                Divider()
                ValueRow("Find look-alikes", null, onLookAlikes)
                Divider()
                SwitchRow("Smart covers", "Picks the clearest frame of new videos", prefs.smartCovers) { prefs.putSmartCovers(it) }
                Divider()
                SwitchRow("AI titles", "Names files that arrive as IMG_ or VID_", prefs.aiTitles) { prefs.putAiTitles(it) }
                Divider()
                ValueRow("Remove AI model", null, { removingAi = true })
            }
            ai.installMsg?.let { msg ->
                Divider()
                Sub(msg, Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
            }
        }

        SectionLabel("Video describer")
        Card {
            val parts = com.sheikhinator.seal.ai.Describer.PARTS
            val gb = "%.1f GB".format(com.sheikhinator.seal.ai.Describer.TOTAL_BYTES / 1e9)
            if (!desc.ready) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    androidx.compose.material3.Text("Titles, descriptions and tags", fontWeight = FontWeight.SemiBold)
                    Sub("Writes what's in each video, on this phone only. Seal stays offline. Download the files once in your browser, then add them here.")
                }
                Divider()
                val n = desc.nextPart.coerceIn(0, maxOf(0, parts.size - 1))
                ValueRow(
                    if (parts.size > 1) "1. Get file ${n + 1} of ${parts.size}" else "1. Get the describer",
                    if (parts.isEmpty()) "Coming soon" else gb,
                    {
                        if (parts.isNotEmpty()) {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(parts[n].url))) }
                                .onSuccess { if (parts.size > 1) desc.nextPart = (n + 1) % parts.size }
                                .onFailure { Toast.makeText(ctx, "No browser found", Toast.LENGTH_SHORT).show() }
                        }
                    },
                )
                Divider()
                ValueRow(if (parts.size > 1) "2. Add all ${parts.size} files" else "2. Add the file", if (desc.installing) "Adding…" else "From Downloads", {
                    if (!desc.installing) {
                        app.holdLock = true
                        descPick.launch(arrayOf("*/*"))
                    }
                })
            } else {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                    var elapsed by remember { mutableStateOf(0L) }
                    LaunchedEffect(desc.stageSince, desc.working) {
                        while (desc.working) {
                            elapsed = (System.currentTimeMillis() - desc.stageSince) / 1000
                            kotlinx.coroutines.delay(1000)
                        }
                    }
                    androidx.compose.material3.Text("Describer is on", fontWeight = FontWeight.SemiBold)
                    Sub(
                        when {
                            desc.pausedFor != null -> desc.pausedFor!!
                            desc.working && desc.todo > 0 -> "Item ${minOf(desc.done + 1, desc.todo)} of ${desc.todo} · ${desc.itemPct}%, all ${desc.batchPct}%" +
                                (if (desc.lastSecs > 0) "\nAbout ${desc.lastSecs}s each on this phone" else "") +
                                (if (desc.stage.isNotEmpty()) "\n${desc.stage}, ${elapsed}s" else "")
                            desc.lastError != null -> desc.lastError!!
                            else -> desc.missingCount().let { n ->
                                if (n > 0) "Done. $n ${if (n == 1) "item has" else "items have"} no description. Open its Info to see why and try again."
                                else "All caught up. New videos get described as they come in."
                            }
                        }
                    )
                    if (desc.working && desc.todo > 0) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { desc.batchPct / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            color = p.text, trackColor = p.surface,
                        )
                    }
                }
                Divider()
                SwitchRow("Only while charging", "Waits for a charger before describing", prefs.describeOnCharge) {
                    prefs.putDescribeOnCharge(it)
                    if (!it) desc.kick()
                }
                Divider()
                if (!desc.working) {
                    ValueRow("Describe now", null, {
                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            app.holdLock = true
                            notifAsk.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                        desc.kick()
                    })
                } else {
                    ValueRow("Pause", null, { desc.stop() })
                }
                Divider()
                ValueRow("Instructions", prefs.describerNote.ifBlank { "None" }.let { if (it.length > 24) it.take(22) + "…" else it }, { editingNote = true })
                Divider()
                ValueRow("Redo all titles and descriptions", null, { redoingAll = true })
                Divider()
                ValueRow("Remove describer", null, { removingDesc = true })
            }
            desc.installMsg?.let { msg ->
                Divider()
                Sub(msg, Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
            }
        }

        SectionLabel("Security")
        Card {
            ValueRow("Change PIN", null, { changingPin = true })
            Divider()
            if (bio) {
                SwitchRow("Fingerprint unlock", null, prefs.fingerprint) { on ->
                    if (on) askFingerprint(act, "Turn on fingerprint") { prefs.putFingerprint(true) }
                    else prefs.putFingerprint(false)
                }
                Divider()
            }
            ValueRow("Auto-lock", LOCKS.firstOrNull { it.first == prefs.autoLock }?.second ?: "Instantly", {
                val i = LOCKS.indexOfFirst { it.first == prefs.autoLock }
                prefs.putAutoLock(LOCKS[(i + 1) % LOCKS.size].first)
            })
            Divider()
            SwitchRow("Block screenshots", "Also hides the app in the recent apps view", prefs.blockScreenshots) { prefs.putBlockScreenshots(it) }
            Divider()
            SwitchRow("Disguise icon", "Shows as Notes on your home screen", prefs.disguise) { on ->
                runCatching { applyDisguise(ctx, on) }
                    .onSuccess {
                        prefs.putDisguise(on)
                        Toast.makeText(ctx, if (on) "Icon changed to Notes" else "Icon changed back to Seal", Toast.LENGTH_SHORT).show()
                    }
            }
        }

        SectionLabel("Look")
        Card {
            SwitchRow("Blur collection covers", "Covers stay blurred until you open a collection", prefs.blurThumbs) { prefs.putBlurThumbs(it) }
            Divider()
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                androidx.compose.material3.Text("Theme")
                Spacer(Modifier.height(10.dp))
                Segmented(
                    listOf("Cream", "Dark"), if (prefs.theme == ThemeMode.DARK) 1 else 0,
                    { prefs.putTheme(if (it == 1) ThemeMode.DARK else ThemeMode.CREAM) },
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

    if (removingAi) {
        ConfirmDialog(
            "Remove AI model?", "Frees ${Ai.MODEL_MB} MB. Your covers, titles and tags stay. You can add the model again any time.",
            "Remove", true, { removingAi = false },
        ) {
            removingAi = false
            ai.remove()
        }
    }
    if (editingNote) InstructionsDialog(
        "Instructions", "Used every time the describer runs, after Seal's own rules.",
        prefs.describerNote, "Save", { editingNote = false },
    ) { prefs.putDescriberNote(it); editingNote = false }
    if (redoingAll) {
        ConfirmDialog(
            "Redo all titles and descriptions?", "Runs in the background for every video. Names you typed yourself and tags you added or removed stay as they are.",
            "Start", false, { redoingAll = false },
        ) {
            redoingAll = false
            desc.redoAll()
        }
    }
    if (removingDesc) {
        ConfirmDialog(
            "Remove describer?", "Frees about ${"%.1f".format(com.sheikhinator.seal.ai.Describer.TOTAL_BYTES / 1e9)} GB. Titles, descriptions and tags it already wrote stay.",
            "Remove", true, { removingDesc = false },
        ) {
            removingDesc = false
            desc.remove()
        }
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
