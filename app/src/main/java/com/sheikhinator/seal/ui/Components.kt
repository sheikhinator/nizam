@file:OptIn(ExperimentalFoundationApi::class)

package com.sheikhinator.seal.ui

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Heading(text: String, size: TextUnit = 32.sp, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = size, color = LocalPal.current.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Sub(text: String, modifier: Modifier = Modifier, size: TextUnit = 13.sp, color: Color = LocalPal.current.sub) {
    Text(text, modifier = modifier, fontSize = size, color = color)
}

@Composable
fun RoundIcon(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = false, size: Dp = 42.dp, tint: Color? = null) {
    val p = LocalPal.current
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (filled) p.accent else p.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint ?: if (filled) p.onAccent else p.text, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = true, enabled: Boolean = true) {
    val p = LocalPal.current
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (primary) p.accent.copy(alpha = if (enabled) 1f else 0.35f) else p.surface)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val c = if (primary) p.onAccent else p.text
        if (icon != null) {
            Icon(icon, null, tint = c, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = c, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPal.current
    Row(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(p.surface)
            .padding(4.dp)
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (on) p.sheet else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) p.text else p.sub)
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPal.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (sub != null) Sub(sub)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onAccent, checkedTrackColor = p.accent, checkedBorderColor = p.accent,
                uncheckedThumbColor = p.sub, uncheckedTrackColor = p.surface, uncheckedBorderColor = p.line,
            )
        )
    }
}

@Composable
fun ValueRow(title: String, value: String?, onClick: (() -> Unit)? = null, color: Color? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium, color = color ?: LocalPal.current.text)
        if (value != null) Sub(value, size = 14.sp)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPal.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(p.sheet)
            .border(1.dp, p.line.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
    ) { content() }
}

@Composable
fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(LocalPal.current.line.copy(alpha = 0.6f)))
}

@Composable
fun SectionLabel(text: String) {
    Text(text.uppercase(), fontSize = 12.sp, letterSpacing = 1.2.sp, color = LocalPal.current.sub, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = 22.dp, bottom = 8.dp))
}

/** Loads a cover picture from the vault off the main thread. */
@Composable
fun rememberThumb(id: String?): Bitmap? {
    val app = LocalApp.current
    val rev = app.vault.thumbRev
    var bmp by remember(id, rev) { mutableStateOf(id?.let { app.vault.cachedThumb(it) }) }
    LaunchedEffect(id, rev) {
        if (id != null && bmp == null) bmp = withContext(Dispatchers.IO) { app.vault.thumb(id) }
    }
    return bmp
}

@Composable
fun Thumb(id: String?, modifier: Modifier = Modifier, blur: Boolean = false) {
    val bmp = rememberThumb(id) ?: return
    val img = remember(bmp, blur) {
        (if (blur && Build.VERSION.SDK_INT < 31) Bitmap.createScaledBitmap(bmp, 10, 10, true) else bmp).asImageBitmap()
    }
    Image(
        img, null,
        modifier = modifier.then(if (blur && Build.VERSION.SDK_INT >= 31) Modifier.blur(26.dp) else Modifier),
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.High,
    )
}

@Composable
fun TextDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val p = LocalPal.current
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.sheet,
        title = { Heading(title, 24.sp) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(60) }, singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.text, unfocusedBorderColor = p.line, cursorColor = p.text,
                    focusedTextColor = p.text, unfocusedTextColor = p.text,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }) { Text(confirm, fontWeight = FontWeight.SemiBold, color = p.text) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.sub) } },
    )
}

/** Your own instructions for the describer. Empty is fine; instructions about age can't be used. */
@Composable
fun InstructionsDialog(title: String, body: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val p = LocalPal.current
    var text by remember { mutableStateOf(initial) }
    val bad = text.isNotBlank() && com.sheikhinator.seal.ai.Describer.noteBlocked(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.sheet,
        title = { Heading(title, 24.sp) },
        text = {
            Column {
                Text(body, color = p.sub, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(com.sheikhinator.seal.ai.Describer.NOTE_MAX) },
                    placeholder = { Text("Instructions (optional), like \"name the room and the outfit\"", color = p.sub) },
                    minLines = 2, maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.text, unfocusedBorderColor = p.line, cursorColor = p.text,
                        focusedTextColor = p.text, unfocusedTextColor = p.text,
                    ),
                )
                if (bad) Text("Instructions about age can't be used.", color = p.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!bad) onConfirm(text.trim()) }, enabled = !bad) { Text(confirm, fontWeight = FontWeight.SemiBold, color = if (bad) p.sub else p.text) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.sub) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, danger: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val p = LocalPal.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.sheet,
        title = { Heading(title, 24.sp) },
        text = { Text(body, color = p.sub) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm, fontWeight = FontWeight.SemiBold, color = if (danger) p.danger else p.text) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.sub) } },
    )
}

/** A list of choices in a dialog. */
@Composable
fun ChoiceDialog(title: String, choices: List<String>, extra: String? = null, onDismiss: () -> Unit, onExtra: () -> Unit = {}, onPick: (Int) -> Unit) {
    val p = LocalPal.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.sheet,
        title = { Heading(title, 24.sp) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(choices.indices.toList()) { i ->
                    Text(
                        choices[i],
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(i) }
                            .padding(horizontal = 8.dp, vertical = 13.dp),
                        fontSize = 16.sp,
                    )
                }
                if (extra != null) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onExtra)
                                .padding(horizontal = 8.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ic.Plus, null, tint = p.text, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(extra, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.sub) } },
    )
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Size, length, date and where a video was left off. */
@Composable
fun InfoDialog(item: com.sheikhinator.seal.data.Item, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val p = LocalPal.current
    val fmt = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    val entry by produceState<com.sheikhinator.seal.ai.Ai.Entry?>(null, item.id, app.ai.rev) {
        value = withContext(Dispatchers.IO) { app.ai.entry(item.id) }
    }
    val frames by produceState<List<Pair<Long, ImageBitmap>>>(emptyList(), item.id, entry) {
        val hl = entry?.highlights
        if (item.video && hl != null && hl.isNotEmpty()) {
            value = withContext(Dispatchers.IO) {
                hl.toList().mapNotNull { t -> app.vault.frameAt(item.id, t, 480, fast = true)?.let { t to it.asImageBitmap() } }
            }
        }
    }
    val tagRev = app.userTags.rev + app.describer.rev
    val tagList by produceState(emptyList<String>(), item.id, app.ai.rev, tagRev) {
        value = withContext(Dispatchers.IO) { app.ai.tagsOf(item.id) }
    }
    val desc by produceState<com.sheikhinator.seal.ai.Describer.Desc?>(null, item.id, tagRev) {
        value = withContext(Dispatchers.IO) { app.describer.result(item.id) }
    }
    val why by produceState<String?>(null, item.id, tagRev) {
        value = withContext(Dispatchers.IO) { app.describer.reasonFor(item.id) }
    }
    var addingTag by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    if (asking) InstructionsDialog(
        if (why != null) "Retry" else "New title and description",
        "Anything you'd like the describer to do for this one? Leave it empty to just run it again.",
        "", "Start", { asking = false },
    ) { note -> asking = false; app.describer.redo(item.id, note) }
    var cur by remember { mutableIntStateOf(0) }
    LaunchedEffect(frames.size) {
        while (frames.size > 1) {
            delay(1100)
            cur = (cur + 1) % frames.size
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.sheet,
        title = { Text(desc?.title?.takeIf { it.isNotBlank() } ?: item.name, fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = p.text) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (entry?.titled == true) Sub("Title by AI, rename it any time", Modifier.padding(bottom = 8.dp))
                desc?.desc?.takeIf { it.isNotBlank() }?.let { d ->
                    Text(d, color = p.text, fontSize = 15.sp, modifier = Modifier.padding(bottom = 12.dp))
                }
                if (frames.isNotEmpty()) {
                    val f = frames[cur.coerceIn(0, frames.size - 1)]
                    Row(Modifier.fillMaxWidth()) {
                        Text("Highlights", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(formatDuration(f.first), color = p.sub)
                    }
                    Spacer(Modifier.height(8.dp))
                    Image(
                        f.second, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                TagChips(tagList, onRemove = { t -> app.io.launch { app.userTags.remove(item.id, t); app.ai.touch() } }, onAdd = { addingTag = true })
                if (app.describer.ready && why != null && desc?.desc.isNullOrBlank() && !app.describer.redoing(item.id)) {
                    Text("No description: $why", color = p.sub, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                }
                if (app.describer.ready) {
                    val busy = tagRev >= 0 && app.describer.redoing(item.id)
                    TextButton(onClick = { if (!busy) asking = true }, enabled = !busy, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text(if (busy) "Writing a new title and description…" else if (why != null) "Retry" else "New title and description", color = p.sub, fontWeight = FontWeight.SemiBold)
                    }
                } else Spacer(Modifier.height(12.dp))
                if (desc?.title?.isNotBlank() == true) InfoLine("File", item.name)
                InfoLine("Type", if (item.video) "Video" else "Photo")
                InfoLine("Size", formatBytes(item.size))
                if (item.video && item.durationMs > 0) InfoLine("Length", formatDuration(item.durationMs))
                InfoLine("Added", fmt.format(java.util.Date(item.added)))
                if (item.video && item.pos > 0) {
                    InfoLine("Left off at", formatDuration(item.pos))
                    Spacer(Modifier.height(10.dp))
                    PillButton("Start from the beginning", {
                        app.io.launch { app.vault.setProgress(item.id, 0L) }
                        onDismiss()
                    }, primary = false)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = p.text, fontWeight = FontWeight.SemiBold) } },
    )
    if (addingTag) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        TextDialog("Add a tag", "", "Add", { addingTag = false }) { t ->
            addingTag = false
            app.io.launch {
                val ok = app.userTags.add(item.id, t)
                app.ai.touch()
                if (!ok) withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(ctx, "That tag can't be used. Keep it to 1 to 3 words.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

/** An item's tags; tap the x to remove one for good, or add your own. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TagChips(tags: List<String>, onRemove: (String) -> Unit, onAdd: () -> Unit) {
    val p = LocalPal.current
    Text("Tags", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEach { t ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.surface)
                    .border(1.dp, p.line, RoundedCornerShape(16.dp))
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
                Icon(
                    Ic.Close, "Remove $t", tint = p.sub,
                    modifier = Modifier.size(18.dp).clip(CircleShape).clickable { onRemove(t) }.padding(2.dp),
                )
            }
        }
        Text(
            "+ Add tag", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.text,
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, p.line, RoundedCornerShape(16.dp))
                .clickable(onClick = onAdd)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, color = LocalPal.current.sub, modifier = Modifier.width(96.dp))
        Text(value, fontWeight = FontWeight.Medium)
    }
}
