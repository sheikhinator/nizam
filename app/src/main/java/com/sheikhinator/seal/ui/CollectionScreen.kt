@file:OptIn(ExperimentalFoundationApi::class)

package com.sheikhinator.seal.ui

import android.widget.Toast
import kotlinx.coroutines.delay
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun filterItems(all: List<Item>, filter: Int, query: String = ""): List<Item> {
    val f = when (filter) {
        1 -> all.filter { it.video }
        2 -> all.filter { !it.video }
        3 -> all.filter { it.fav }
        else -> all
    }
    val q = query.trim()
    return if (q.isEmpty()) f else f.filter { it.name.contains(q, ignoreCase = true) }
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
    var searching by remember(colId) { mutableStateOf(nav.colQuery.isNotEmpty()) }
    val ai = app.ai
    val tagRev = app.userTags.rev + app.describer.rev
    val tags = remember(all, ai.rev, tagRev, searching) { if (searching) ai.tagsIn(all.map { it.id }) else emptyList() }
    val aiHits by produceState(emptyMap<String, Float>(), nav.colQuery, all, ai.ready) {
        val q = nav.colQuery.trim()
        value = emptyMap()
        if (q.length >= 3 && ai.ready) {
            delay(350)
            value = withContext(Dispatchers.Default) { runCatching { ai.search(q, all.map { it.id }) }.getOrDefault(emptyMap()) }
        }
    }
    val shown = remember(all, nav.colFilter, nav.colQuery, nav.colTag, aiHits, ai.rev, tagRev) {
        val base = filterItems(all, nav.colFilter, "")
        val tag = nav.colTag
        val tagged = if (tag != null) base.filter { tag in ai.tagsOf(it.id) } else base
        val q = nav.colQuery.trim()
        if (q.isEmpty()) tagged else {
            val byName = tagged.filter { it.name.contains(q, true) || ai.matches(it.id, q) }
            val nameIds = byName.map { it.id }.toSet()
            byName + tagged.filter { it.id in aiHits && it.id !in nameIds }.sortedByDescending { aiHits[it.id] ?: 0f }
        }
    }
    val videos = all.count { it.video }
    var selected by remember(colId) { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf("") }

    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(selected.isEmpty()) {
        if (searching) {
            searching = false; nav.colQuery = ""; nav.colTag = null
        } else {
            nav.openCol = null
        }
    }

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
                RoundIcon(Ic.Search, {
                    searching = !searching
                    if (!searching) nav.colQuery = ""; nav.colTag = null
                })
                Spacer(Modifier.width(8.dp))
                RoundIcon(Ic.Edit, { dialog = "renameCol" })
            } else {
                RoundIcon(Ic.Close, { selected = emptySet() })
                Spacer(Modifier.width(12.dp))
                Heading("${selected.size} selected", 26.sp, Modifier.weight(1f))
                RoundIcon(Ic.SelectAll, { selected = if (selected.size == shown.size) emptySet() else shown.map { it.id }.toSet() })
            }
        }
        if (searching) {
            Row(
                Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(p.surface)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ic.Search, null, tint = p.sub, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (nav.colQuery.isEmpty()) Text(if (ai.ready) "Search or describe it" else "Search by file name", color = p.sub, fontSize = 15.sp)
                    BasicTextField(
                        value = nav.colQuery, onValueChange = { nav.colQuery = it }, singleLine = true,
                        textStyle = TextStyle(fontFamily = Sans, fontSize = 15.sp, color = p.text),
                        cursorBrush = SolidColor(p.text), modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (searching && ai.ready) {
            Sub("Describe what you want, like \"beach at sunset\". AI finds it.", Modifier.padding(start = 22.dp, end = 16.dp, top = 8.dp))
        }
        if (searching && tags.isNotEmpty()) {
            Row(
                Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tags.forEach { t ->
                    val on = nav.colTag == t
                    Text(
                        t, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (on) p.onAccent else p.text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (on) p.accent else p.sheet)
                            .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(16.dp))
                            .clickable { nav.colTag = if (on) null else t }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
        Segmented(
            listOf("All", "Videos", "Photos", "Favorites"), nav.colFilter, { nav.colFilter = it },
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp).fillMaxWidth(),
        )
        Box(Modifier.weight(1f)) {
            if (all.isNotEmpty() && shown.isEmpty()) {
                Sub(
                    if (nav.colQuery.isNotBlank() || nav.colTag != null) "Nothing matches." else if (nav.colFilter == 3) "Tap and hold an item, then the star, to add favorites." else "Nothing here.",
                    Modifier.align(Alignment.Center).padding(36.dp), size = 14.sp,
                )
            }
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
                val titles by produceState(emptyMap<String, String>(), shown, app.describer.rev) {
                    value = withContext(Dispatchers.IO) {
                        shown.mapNotNull { i -> app.describer.titleOf(i.id)?.let { i.id to it } }.toMap()
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(shown, key = { it.id }) { item ->
                        val on = item.id in selected
                        Column {
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.surface)
                                .combinedClickable(
                                    onClick = {
                                        if (selected.isNotEmpty()) toggle(item.id)
                                        else nav.viewer = ViewerState(colId, nav.colFilter, item.id, nav.colQuery, shown.map { it.id })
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
                            if (item.video && item.pos > 0 && item.durationMs > 0) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth((item.pos.toFloat() / item.durationMs).coerceIn(0.03f, 1f))
                                        .height(3.dp)
                                        .background(p.rose)
                                )
                            }
                            if (item.fav) {
                                Icon(
                                    Ic.StarOn, "Favorite", tint = Color.White,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).size(14.dp),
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
                        Text(
                            titles[item.id] ?: item.name.substringBeforeLast('.'),
                            fontSize = 11.sp, color = p.sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 3.dp, bottom = 2.dp),
                        )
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
                val allFav = selected.isNotEmpty() && all.filter { it.id in selected }.all { it.fav }
                Action(if (allFav) "Unstar" else "Star", if (allFav) Ic.StarOn else Ic.Star) {
                    val ids = selected
                    selected = emptySet()
                    scope.launch(Dispatchers.IO) { app.vault.setFavorite(ids, !allFav) }
                }
                Action("Move", Ic.Move) { dialog = "move" }
                if (selected.size == 1) {
                    Action("Info", Ic.Info) { dialog = "info" }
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
        "info" -> {
            val item = all.firstOrNull { it.id == selected.firstOrNull() }
            if (item == null) {
                dialog = ""
            } else {
                InfoDialog(item) { dialog = "" }
            }
        }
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
