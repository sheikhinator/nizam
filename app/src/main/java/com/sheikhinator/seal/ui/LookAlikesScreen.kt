package com.sheikhinator.seal.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sheikhinator.seal.data.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Near-identical photos and clips, grouped, with one button to clear the extras. */
@Composable
fun LookAlikesScreen(nav: Nav) {
    val app = LocalApp.current
    val p = LocalPal.current
    var reload by remember { mutableStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val keep = remember { mutableStateMapOf<Int, String>() }
    BackHandler { nav.lookAlikes = false }
    DisposableEffect(Unit) { onDispose { nav.lookAlikes = false } }

    val groups by produceState<List<List<Item>>?>(null, reload, app.ai.rev) {
        value = withContext(Dispatchers.Default) { app.ai.lookAlikes(app.vault.index.value.items) }
    }
    val extras = groups?.flatMapIndexed { gi, g -> g.filter { it.id != (keep[gi] ?: g[0].id) } } ?: emptyList()

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        RoundIcon(Ic.Back, { nav.lookAlikes = false })
        Heading("Look-alikes", modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        val g = groups
        when {
            g == null -> {
                Sub("Comparing your vault…", Modifier.padding(start = 4.dp, top = 4.dp))
                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent)
                }
            }
            g.isEmpty() -> Sub(
                if (app.ai.working) "Still getting to know your vault. Check back in a bit." else "No look-alikes found.",
                Modifier.padding(start = 4.dp, top = 4.dp),
            )
            else -> {
                Sub(
                    "${g.size} groups · ${extras.size} extra copies · ${formatBytes(extras.sumOf { it.size })}",
                    Modifier.padding(start = 4.dp, top = 4.dp),
                )
                LazyColumn(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(g) { gi, group ->
                        val kept = keep[gi] ?: group[0].id
                        Card {
                            Column(Modifier.padding(14.dp)) {
                                Row {
                                    Text("Group ${gi + 1}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Sub("${group.size} look alike")
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    group.forEach { item ->
                                        val isKept = item.id == kept
                                        Box(
                                            Modifier
                                                .size(96.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .border(if (isKept) 3.dp else 0.dp, if (isKept) p.text else Color.Transparent, RoundedCornerShape(12.dp))
                                                .clickable { keep[gi] = item.id }
                                        ) {
                                            Thumb(item.id, Modifier.fillMaxSize())
                                            if (isKept) {
                                                Text(
                                                    "Keep", color = p.onAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(10.dp)).background(p.accent)
                                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            } else {
                                                Box(
                                                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape).background(p.danger),
                                                    contentAlignment = Alignment.Center,
                                                ) { Icon(Ic.Trash, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Sub("Tap any picture to switch which one stays.", Modifier.padding(vertical = 8.dp).align(Alignment.CenterHorizontally))
                PillButton(
                    if (deleting) "Removing…" else "Remove ${extras.size} extra copies",
                    { confirm = true }, Modifier.fillMaxWidth(), enabled = !deleting && extras.isNotEmpty(),
                )
            }
        }
    }
    if (confirm) {
        ConfirmDialog(
            "Remove ${extras.size} copies?", "They're deleted from the vault for good. One of each group stays.", "Remove", true,
            { confirm = false },
        ) {
            confirm = false
            deleting = true
            val ids = extras.map { it.id }.toSet()
            app.io.launch {
                app.vault.deleteItems(ids)
                keep.clear()
                deleting = false
                reload++
            }
        }
    }
}
