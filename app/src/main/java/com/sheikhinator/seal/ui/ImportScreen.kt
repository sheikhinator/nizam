package com.sheikhinator.seal.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sheikhinator.seal.data.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ImportScreen(nav: Nav) {
    val app = LocalApp.current
    val p = LocalPal.current
    val ctx = LocalContext.current
    val prefs = app.prefs
    val imp = app.importer
    val ix by app.vault.index.collectAsState()
    val scope = rememberCoroutineScope()

    var targetId by remember { mutableStateOf(prefs.lastCollection) }
    val target = ix.cols.firstOrNull { it.id == targetId } ?: ix.cols.maxByOrNull { it.used }
    var picking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var cameraMenu by remember { mutableStateOf(false) }
    var camFile by remember { mutableStateOf<File?>(null) }
    var camVideo by remember { mutableStateOf(false) }

    fun start(sources: List<Source>, removeOriginals: Boolean) {
        val t = target ?: return
        prefs.putLastCollection(t.id)
        imp.run(sources, t.id, removeOriginals, t.name)
    }

    var suggestion by remember { mutableStateOf<Pair<List<Source>, String>?>(null) }

    /** Starts an import, first asking the AI whether another collection fits better. */
    fun begin(sources: List<Source>) {
        val t = target ?: return
        if (!app.ai.ready || ix.cols.size < 2) {
            start(sources, prefs.deleteOriginals)
            return
        }
        scope.launch {
            imp.message = "Looking at your files…"
            val sug = withContext(Dispatchers.Default) { runCatching { app.ai.suggest(sources) }.getOrNull() }
            imp.message = null
            if (sug != null && sug != t.id && ix.cols.any { it.id == sug }) suggestion = sources to sug
            else start(sources, prefs.deleteOriginals)
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        app.holdLock = false
        if (uris.isNotEmpty()) scope.launch {
            val s = withContext(Dispatchers.IO) { imp.describeAll(uris) }
            begin(s)
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        app.holdLock = false
        if (tree != null) scope.launch {
            val s = withContext(Dispatchers.IO) { imp.scanFolder(tree) }
            if (s.isEmpty()) imp.message = "No photos or videos in that folder."
            else begin(s)
        }
    }
    fun onShot(ok: Boolean) {
        app.holdLock = false
        val f = camFile ?: return
        camFile = null
        if (ok && f.exists() && f.length() > 0) {
            val mime = if (camVideo) "video/mp4" else "image/jpeg"
            start(listOf(Source(Uri.fromFile(f), f.name, mime, f.length(), tempFile = f)), false)
        } else f.delete()
    }
    val photoCam = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> onShot(ok) }
    val videoCam = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok -> onShot(ok) }

    fun camUri(video: Boolean): Uri {
        val dir = File(ctx.cacheDir, "cam").apply { mkdirs() }
        val f = File(dir, "cap_${System.currentTimeMillis()}" + if (video) ".mp4" else ".jpg")
        camFile = f
        camVideo = video
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp)
    ) {
        Heading("Import", modifier = Modifier.padding(start = 4.dp))
        Sub("Everything is encrypted on this phone. Nothing leaves it.", Modifier.padding(start = 4.dp, top = 2.dp))

        SectionLabel("Into")
        Card {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { if (ix.cols.isEmpty()) naming = true else picking = true }
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(p.surface)) {
                    if (target != null) ix.cover(target)?.let { Thumb(it.id, Modifier.fillMaxSize(), blur = prefs.blurThumbs) }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(target?.name ?: "Make a collection first", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Sub(if (target != null) "${ix.itemsIn(target.id).size} items · tap to change" else "Tap to name one")
                }
            }
        }

        SectionLabel("From")
        val ready = target != null && !imp.running
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SourceTile("Gallery", "Pick photos and videos", Ic.Photo, ready, Modifier.weight(1f)) {
                app.holdLock = true
                gallery.launch(arrayOf("image/*", "video/*"))
            }
            SourceTile("Folder", "Take a whole folder", Ic.Folder, ready, Modifier.weight(1f)) {
                app.holdLock = true
                folder.launch(null)
            }
            SourceTile("Camera", "Shoot straight in", Ic.Camera, ready, Modifier.weight(1f)) { cameraMenu = true }
        }

        Spacer(Modifier.height(14.dp))
        Card {
            SwitchRow(
                "Delete originals after import",
                "Removes them from your gallery once they're safely encrypted. Android asks you to confirm.",
                prefs.deleteOriginals,
            ) { prefs.putDeleteOriginals(it) }
        }

        if (imp.running || imp.message != null) {
            SectionLabel(if (imp.running) "Encrypting" else "Done")
            Card {
                Column(Modifier.padding(18.dp)) {
                    if (imp.running) {
                        Text("${minOf(imp.done + 1, imp.total)} of ${imp.total}", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { imp.progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = p.accent, trackColor = p.surface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Sub("You can leave this screen. It keeps going.")
                    } else {
                        Text(imp.message ?: "", fontWeight = FontWeight.Medium)
                        if (target != null) {
                            Spacer(Modifier.height(12.dp))
                            PillButton("Open ${target.name}", {
                                imp.message = null
                                nav.colFilter = 0
                                nav.colQuery = ""; nav.colTag = null
                                nav.openCol = target.id
                                nav.tab = Tab.COLLECTIONS
                            }, primary = false)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (picking) {
        val sorted = ix.cols.sortedByDescending { it.used }
        ChoiceDialog(
            "Import into", sorted.map { it.name }, extra = "New collection",
            onDismiss = { picking = false }, onExtra = { picking = false; naming = true },
        ) { i ->
            picking = false
            targetId = sorted[i].id
            prefs.putLastCollection(sorted[i].id)
        }
    }
    suggestion?.let { (sources, sid) ->
        val sc = ix.cols.firstOrNull { it.id == sid }
        if (sc == null) {
            suggestion = null
        } else {
            ChoiceDialog(
                "Suggested by AI", listOf("Put them in ${sc.name}", "Keep them in ${target?.name ?: "this collection"}"),
                onDismiss = { suggestion = null },
            ) { i ->
                suggestion = null
                if (i == 0) {
                    targetId = sid
                    prefs.putLastCollection(sid)
                    imp.run(sources, sid, prefs.deleteOriginals, sc.name)
                } else {
                    start(sources, prefs.deleteOriginals)
                }
            }
        }
    }
    if (naming) {
        TextDialog("New collection", "", "Create", { naming = false }) { name ->
            naming = false
            scope.launch {
                val c = withContext(Dispatchers.IO) { app.vault.createCollection(name) }
                targetId = c.id
                prefs.putLastCollection(c.id)
            }
        }
    }
    if (cameraMenu) {
        ChoiceDialog("Camera", listOf("Take a photo", "Record a video"), onDismiss = { cameraMenu = false }) { i ->
            cameraMenu = false
            app.holdLock = true
            try {
                if (i == 0) photoCam.launch(camUri(false)) else videoCam.launch(camUri(true))
            } catch (e: Exception) {
                app.holdLock = false
                imp.message = "No camera app found."
            }
        }
    }
}

@Composable
private fun SourceTile(title: String, sub: String, icon: ImageVector, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPal.current
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(p.sheet)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(14.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) p.accent else p.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (enabled) p.onAccent else p.sub, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Sub(sub, size = 12.sp)
    }
}
