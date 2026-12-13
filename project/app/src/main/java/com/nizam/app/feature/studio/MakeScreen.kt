package com.nizam.app.feature.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Make, the way Duet shows it: what kind of thing to make as round pills, one input to describe it, what's being
 * made right now, and everything Atlas has made as a grid of thumbnails you can open and share.
 */
@Composable
fun MakeScreen(container: AppContainer) {
    val c = LocalContext.current
    val shelf by Deliverables.shelf.collectAsState()
    val jobs by Deliverables.jobs.collectAsState()
    var open by remember { mutableStateOf<Deliverables.Item?>(null) }
    var text by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(Deliverables.Kind.AUTO) }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { withContext(Dispatchers.IO) { Deliverables.load(c) } } }
    open?.let { item -> Viewer(container, item, onBack = { open = null }); return }
    val cs = MaterialTheme.colorScheme

    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                if (!com.nizam.app.core.LocalEmbedded.current) Text("Make", style = MaterialTheme.typography.headlineMedium)
                Text("Say what you need and Atlas makes the real file: a document, a deck, a picture, a sheet or a small app.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Deliverables.Kind.entries) { k ->
                        val on = k == kind
                        Box(Modifier.clip(RoundedCornerShape(50)).then(if (on) Modifier.background(cs.onSurface) else Modifier.border(1.dp, cs.onSurface.copy(alpha = 0.22f), RoundedCornerShape(50)))
                            .clickable { kind = k }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text("${k.emoji}  ${k.label}", style = MaterialTheme.typography.labelLarge, color = if (on) cs.surface else cs.onSurface)
                        }
                    }
                }
                Text(kind.hint, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainerHigh).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        if (text.isEmpty()) Text("Describe it like you would to a person", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
                        BasicTextField(text, { text = it }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.onSurface),
                            maxLines = 5, modifier = Modifier.fillMaxWidth())
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).background(if (text.isBlank()) cs.onSurface.copy(alpha = 0.12f) else cs.tertiary)
                        .clickable(enabled = text.isNotBlank()) { Deliverables.order(container, text.trim(), kind); text = "" }, contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "Make it", tint = if (text.isBlank()) cs.onSurfaceVariant else cs.onTertiary)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (jobs.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text("Being made now", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
            items(jobs.values.toList(), key = { "j" + it.id }, span = { GridItemSpan(maxLineSpan) }) { j -> JobCard(j) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(if (shelf.isEmpty()) "Nothing made yet. What you make shows up here." else "Made for you · ${shelf.size}",
                style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        }
        items(shelf, key = { it.id }) { item -> ShelfTile(c, item) { open = item } }
    }
}
