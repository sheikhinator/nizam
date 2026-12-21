@file:OptIn(ExperimentalFoundationApi::class)

package com.sheikhinator.seal.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sheikhinator.seal.data.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun filterItems(all: List<Item>, filter: Int): List<Item> = when (filter) {
    1 -> all.filter { it.video }
    2 -> all.filter { !it.video }
    else -> all
}

@Composable
fun CollectionScreen(nav: Nav, colId: String) {
    val app = LocalApp.current
    val p = LocalPal.current
    val ctx = LocalContext.current
    val ix by app.vault.index.collectAsState()
    val scope = rememberCoroutineScope()
    val col = ix.cols.firstOrNull { it.id == colId }
    if (col == null) {
        LaunchedEffect(Unit) { nav.openCol = null }
        return
    }
    val all = remember(ix, colId) { ix.itemsIn(colId).sortedByDescending { it.added } }
    val shown = remember(all, nav.colFilter) { filterItems(all, nav.colFilter) }
    val videos = all.count { it.video }
    var selected by remember(colId) { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf("") }

    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(selected.isEmpty()) { nav.openCol = null }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 12.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected.isEmpty()) {
                RoundIcon(Ic.Back, { nav.openCol = null })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Heading(col.name, 28.sp)
                    Sub("${all.size} items · $videos videos · ${all.size - videos} photos")
                }
                RoundIcon(Ic.Edit, { dialog = "renameCol" })
            } else {
                RoundIcon(Ic.Close, { selected = emptySet() })
                Spacer(Modifier.width(12.dp))
                Heading("${selected.size} selected", 26.sp, Modifier.weight(1f))
                RoundIcon(Ic.SelectAll, { selected = if (selected.size == shown.size) emptySet() else shown.map { it.id }.toSet() })
            }
        }
        Segmented(
            listOf("All", "Videos", "Photos"), nav.colFilter, { nav.colFilter = it },
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp).fillMaxWidth(),
        )
        Box(Modifier.weight(1f)) {
            if (all.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Heading("Empty for now", 24.sp)
                    Sub("Use Import to add photos and videos here.", size = 14.sp)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(shown, key = { it.id }) { item ->
                        val on = item.id in selected
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.surface)
                                .combinedClickable(
                                    onClick = {
                                        if (selected.isNotEmpty()) toggle(item.id)
                                        else nav.viewer = ViewerState(colId, nav.colFilter, item.id)
                                    },
                                    onLongClick = { toggle(item.id) },
                                )
                        ) {
                            Thumb(item.id, Modifier.fillMaxSize())
                            if (item.video) {
                                Text(
                                    formatDuration(item.durationMs),
                                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(5.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color.Black.copy(alpha = 0.55f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                            if (col.coverId == item.id) {
                                Icon(
                                    Ic.Cover, "Cover", tint = Color.White,
                                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(16.dp),
                                )
                            }
                            if (selected.isNotEmpty()) {
                                Box(Modifier.fillMaxSize().background(if (on) Color.Black.copy(alpha = 0.35f) else Color.Transparent))
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(if (on) p.accent else Color.Black.copy(alpha = 0.25f))
                                        .border(1.5.dp, Color.White, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (on) Icon(Ic.Check, null, tint = p.onAccent, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (selected.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(p.sheet)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Action("Move", Ic.Move) { dialog = "move" }
                if (selected.size == 1) {
                    Action("Rename", Ic.Edit) { dialog = "renameItem" }
                    Action("Cover", Ic.Cover) {
                        val id = selected.first()
                        selected = emptySet()
                        scope.launch(Dispatchers.IO) { app.vault.setCover(colId, id) }
                    }
                }
                Action("Unhide", Ic.Unhide) { dialog = "unhide" }
                Action("Delete", Ic.Trash, danger = true) { dialog = "delete" }
            }
        }
    }

    when (dialog) {
        "renameCol" -> TextDialog("Rename collection", col.name, "Save", { dialog = "" }) { name ->
            dialog = ""
            scope.launch(Dispatchers.IO) { app.vault.renameCollection(colId, name) }
        }
        "renameItem" -> {
            val item = all.firstOrNull { it.id == selected.firstOrNull() }
            if (item == null) {
                dialog = ""
            } else {
                TextDialog("Rename", item.name, "Save", { dialog = "" }) { name ->
                    dialog = ""
                    selected = emptySet()
                    scope.launch(Dispatchers.IO) { app.vault.renameItem(item.id, name) }
                }
            }
        }
        "move" -> {
            val others = ix.cols.filter { it.id != colId }.sortedBy { it.name.lowercase() }
            ChoiceDialog(
                "Move ${selected.size} to", others.map { it.name }, extra = "New collection",
                onDismiss = { dialog = "" }, onExtra = { dialog = "moveNew" },
            ) { i ->
                val ids = selected
                dialog = ""
                selected = emptySet()
                scope.launch(Dispatchers.IO) { app.vault.moveItems(ids, others[i].id) }
            }
        }
        "moveNew" -> TextDialog("New collection", "", "Move here", { dialog = "" }) { name ->
            val ids = selected
            dialog = ""
            selected = emptySet()
            scope.launch(Dispatchers.IO) {
                val c = app.vault.createCollection(name)
                app.vault.moveItems(ids, c.id)
            }
        }
        "unhide" -> ConfirmDialog(
            "Unhide ${selected.size}?",
            "They're decrypted back into your phone's gallery (Pictures and Movies, in a folder called Restored) and removed from the vault.",
            "Unhide", false, { dialog = "" },
        ) {
            val ids = selected
            dialog = ""
            selected = emptySet()
            scope.launch {
                val n = withContext(Dispatchers.IO) { app.vault.restoreToGallery(ids) }
                Toast.makeText(ctx, "$n moved back to your gallery", Toast.LENGTH_SHORT).show()
            }
        }
        "delete" -> ConfirmDialog(
            "Delete ${selected.size}?",
            "They're erased from the vault for good. This can't be undone.",
            "Delete", true, { dialog = "" },
        ) {
            val ids = selected
            dialog = ""
            selected = emptySet()
            scope.launch(Dispatchers.IO) { app.vault.deleteItems(ids) }
        }
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, danger: Boolean = false, onClick: () -> Unit) {
    val p = LocalPal.current
    val c = if (danger) p.danger else p.text
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = c, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 12.sp, color = c, fontWeight = FontWeight.Medium)
    }
}
