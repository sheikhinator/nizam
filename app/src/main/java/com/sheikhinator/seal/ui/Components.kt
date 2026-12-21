@file:OptIn(ExperimentalFoundationApi::class)

package com.sheikhinator.seal.ui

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
    var bmp by remember(id) { mutableStateOf(id?.let { app.vault.cachedThumb(it) }) }
    LaunchedEffect(id) {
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
