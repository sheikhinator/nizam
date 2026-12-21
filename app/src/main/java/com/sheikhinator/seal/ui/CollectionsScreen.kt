@file:OptIn(ExperimentalFoundationApi::class)

package com.sheikhinator.seal.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sheikhinator.seal.data.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val SORTS = listOf("Recently opened", "Name", "Newest", "Most items")

@Composable
fun CollectionsScreen(nav: Nav) {
    val app = LocalApp.current
    val p = LocalPal.current
    val prefs = app.prefs
    val ix by app.vault.index.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Shelf?>(null) }
    var renameFor by remember { mutableStateOf<Shelf?>(null) }
    var deleteFor by remember { mutableStateOf<Shelf?>(null) }

    val counts = remember(ix) { ix.items.groupingBy { it.colId }.eachCount() }
    val cols = remember(ix, query, prefs.sort) {
        val f = ix.cols.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
        when (prefs.sort) {
            1 -> f.sortedBy { it.name.lowercase() }
            2 -> f.sortedByDescending { it.created }
            3 -> f.sortedByDescending { counts[it.id] ?: 0 }
            else -> f.sortedByDescending { it.used }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading("Collections")
                Sub("${ix.cols.size} collections · ${ix.items.size} items")
            }
            RoundIcon(Ic.Plus, { creating = true }, filled = true)
        }
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(p.surface)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Search, null, tint = p.sub, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search collections", color = p.sub, fontSize = 15.sp)
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = TextStyle(fontFamily = Sans, fontSize = 15.sp, color = p.text),
                    cursorBrush = SolidColor(p.text), modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Row(
            Modifier
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { prefs.putSort((prefs.sort + 1) % SORTS.size) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Sort, null, tint = p.sub, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Sub(SORTS[prefs.sort.coerceIn(0, SORTS.size - 1)])
        }

        if (ix.cols.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Heading("Nothing here yet", 24.sp)
                Spacer(Modifier.height(8.dp))
                Sub("Make a collection, then import photos and videos into it.", size = 14.sp)
                Spacer(Modifier.height(20.dp))
                PillButton("New collection", { creating = true }, icon = Ic.Plus)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(cols, key = { it.id }) { c ->
                    val cover = ix.cover(c)
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .combinedClickable(
                                onClick = {
                                    scope.launch(Dispatchers.IO) { app.vault.touchCollection(c.id) }
                                    nav.colFilter = 0
                                    nav.colQuery = ""; nav.colTag = null
                                    nav.openCol = c.id
                                },
                                onLongClick = { menuFor = c },
                            )
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.86f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(p.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cover != null) Thumb(cover.id, Modifier.fillMaxSize(), blur = prefs.blurThumbs)
                            else Icon(Ic.Lock, null, tint = p.sub, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                        Sub("${counts[c.id] ?: 0} items", Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
        }
    }

    if (creating) {
        TextDialog("New collection", "", "Create", { creating = false }) { name ->
            creating = false
            scope.launch(Dispatchers.IO) { app.vault.createCollection(name) }
        }
    }
    menuFor?.let { c ->
        ChoiceDialog(c.name, listOf("Rename", "Delete"), onDismiss = { menuFor = null }) { i ->
            menuFor = null
            if (i == 0) renameFor = c else deleteFor = c
        }
    }
    renameFor?.let { c ->
        TextDialog("Rename", c.name, "Save", { renameFor = null }) { name ->
            renameFor = null
            scope.launch(Dispatchers.IO) { app.vault.renameCollection(c.id, name) }
        }
    }
    deleteFor?.let { c ->
        val n = counts[c.id] ?: 0
        ConfirmDialog(
            "Delete ${c.name}?",
            if (n == 0) "This collection is empty." else "This erases the $n items inside it for good. They are not put back in your gallery.",
            "Delete", true, { deleteFor = null },
        ) {
            deleteFor = null
            scope.launch(Dispatchers.IO) { app.vault.deleteCollection(c.id) }
        }
    }
}
