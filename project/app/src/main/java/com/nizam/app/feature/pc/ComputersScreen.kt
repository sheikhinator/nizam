package com.nizam.app.feature.pc

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nizam.app.AppContainer
import com.nizam.app.feature.duet.DuetScreens
import com.nizam.app.feature.duet.DuetStore
import com.nizam.app.feature.mcp.Mcp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Computers, the way Duet lists them: every machine Atlas can work on, each with a dot that says whether it's
 * reachable now. This phone, the Linux PC Atlas runs on the phone, and any computer whose helper is connected
 * on your Wi-Fi.
 */
@Composable
fun ComputersScreen(container: AppContainer) {
    val c = LocalContext.current
    val servers = remember { Mcp.servers(c).filter { it.enabled && local(it.url) } }
    val pcs = remember { runCatching { PcEnv.all(c) }.getOrDefault(emptyList()) }
    val online = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(servers) {
        servers.forEach { s -> online[s.url] = withContext(Dispatchers.IO) { runCatching { Mcp.connect(s); true }.getOrDefault(false) } }
    }
    val cs = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp)) {
        item {
            if (!com.nizam.app.core.LocalEmbedded.current) Text("Computers", style = MaterialTheme.typography.headlineMedium)
            Text("Where Atlas can do work for you. A green dot means it's reachable now.", style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
        }
        item { Machine(Icons.Outlined.PhoneAndroid, "This phone", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL} · Atlas runs here", true) }
        item {
            Machine(Icons.Outlined.DesktopWindows, "Atlas's PC", if (pcs.isEmpty()) "A Linux desktop on this phone. Not set up yet" else "${pcs.size} desktop${if (pcs.size == 1) "" else "s"} on this phone",
                if (pcs.isEmpty()) null else true, action = if (pcs.isEmpty()) "Set up" else "Open") { DuetScreens.show(DuetStore.MAIN, "nx/pc") }
        }
        items(servers, key = { it.url }) { s ->
            Machine(Icons.Outlined.Laptop, s.name.ifBlank { "Your computer" }, s.url.substringAfter("//").substringBefore('/'), online[s.url])
        }
        item {
            Text("Add a computer", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
            Text("Run an MCP helper on your laptop on the same Wi-Fi, then add its address. Atlas can then use the laptop's tools from chat, and asks before it changes anything.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Row(Modifier.padding(top = 12.dp)) {
                Pill("Add its address") { DuetScreens.show(DuetStore.MAIN, com.nizam.app.ui.nav.Routes.PLAYGROUND) }
                Spacer(Modifier.width(8.dp))
                Pill("Show Atlas on my laptop") { DuetScreens.show(DuetStore.MAIN, com.nizam.app.ui.nav.Routes.TOOLS) }
            }
        }
    }
}

/** A server on the home network or on this phone: what Atlas counts as one of your computers. */
private fun local(url: String): Boolean {
    val host = url.substringAfter("//").substringBefore('/').substringBefore(':').lowercase()
    return host == "localhost" || host.endsWith(".local") || host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("127.") ||
        Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.startsWith("100.")
}

@Composable
private fun Machine(icon: ImageVector, name: String, line: String, up: Boolean?, action: String? = null, onAction: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = cs.onSurface)
            Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).size(9.dp).clip(CircleShape)
                .background(when (up) { true -> if (dark) Color(0xFF8CC39A) else Color(0xFF3D7D50); false -> cs.error; null -> cs.outline }))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(when (up) { true -> "Online"; false -> "Can't reach it now"; null -> "" }.let { if (it.isBlank()) line else "$it · $line" },
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (action != null && onAction != null) { Spacer(Modifier.width(10.dp)); Pill(action, onAction) }
    }
}

@Composable
private fun Pill(label: String, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = Color.Transparent, modifier = Modifier.clip(RoundedCornerShape(50))
        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(50)).clickable(onClick = onClick)) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Suppress("unused") private val keepIcon = Icons.Outlined.Computer
