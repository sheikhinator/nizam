package com.nizam.app.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject

/** The cards a news or sources fence holds; empty when it isn't valid. */
internal fun webItems(body: String): List<JSONObject> = runCatching {
    val a = JSONArray(body.trim()); (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .filter { it.optString("title").isNotBlank() && it.optString("url").startsWith("http") }
}.getOrDefault(emptyList())

/** "2h ago", "yesterday", or "" when the time isn't known. */
internal fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
    if (ms <= 0L) return ""
    val m = ((now - ms) / 60_000).coerceAtLeast(0)
    return when {
        m < 1 -> "just now"
        m < 60 -> "${m}m ago"
        m < 24 * 60 -> "${m / 60}h ago"
        m < 48 * 60 -> "yesterday"
        else -> "${m / (24 * 60)}d ago"
    }
}

/** Headlines in the chat: picture, headline, source and time; a tap opens the story inside Atlas. */
@Composable
internal fun NewsCards(body: String, codeBg: Color) {
    val items = remember(body) { webItems(body) }
    if (items.isEmpty()) return CodeBox("news", body, codeBg)
    var open by remember { mutableStateOf<JSONObject?>(null) }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { n ->
            val shape = com.nizam.app.ui.design.labShape(14.dp)
            Row(Modifier.fillMaxWidth().clip(shape).background(cs.surfaceVariant.copy(alpha = 0.45f)).clickable { open = n }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val img = n.optString("image")
                if (img.startsWith("http")) {
                    coil.compose.AsyncImage(img, null, Modifier.size(56.dp).clip(com.nizam.app.ui.design.labShape(10.dp)).background(cs.surface),
                        contentScale = if (img.contains("favicons")) ContentScale.Fit else ContentScale.Crop)
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(n.optString("title"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val meta = listOf(n.optString("source"), ago(n.optLong("time"))).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
    open?.let { n -> WebReader(n.optString("url"), n.optString("title")) { open = null } }
}

/** Where an answer came from: small chips under it, each opening its page inside Atlas. */
@Composable
internal fun SourceChips(body: String, codeBg: Color) {
    val items = remember(body) { webItems(body) }
    if (items.isEmpty()) return
    var open by remember { mutableStateOf<JSONObject?>(null) }
    val cs = MaterialTheme.colorScheme
    Column {
        Text("Sources, read just now", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { i, s ->
                Text("${i + 1}  " + s.optString("source").ifBlank { s.optString("title") }.take(28),
                    Modifier.clip(com.nizam.app.ui.design.labShape(20.dp)).border(1.dp, cs.outlineVariant, com.nizam.app.ui.design.labShape(20.dp))
                        .clickable { open = s }.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
    open?.let { s -> WebReader(s.optString("url"), s.optString("title")) { open = null } }
}

/** A page opened inside Atlas, full screen, to read. Atlas itself never types or posts anything here. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebReader(url: String, title: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Atlas's own Firefox-engine browser opens it, live in the chat; the plain reader below is for phones it can't run on
    if (com.nizam.app.feature.living.Gecko.supported()) {
        androidx.compose.runtime.LaunchedEffect(url) {
            val ok = runCatching { com.nizam.app.feature.living.Gecko.open(ctx.applicationContext, url) }.getOrDefault(false)
            if (ok) {
                com.nizam.app.feature.living.Gecko.show("atlas", url, title.take(60))
                runCatching { com.nizam.app.feature.duet.DuetScreens.show(com.nizam.app.feature.duet.DuetStore.MAIN, "living/browser") }
            } else runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            onClose()
        }
        return
    }
    var progress by remember { mutableIntStateOf(0) }
    var current by remember { mutableStateOf(url) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Close") }
                    Text(title.ifBlank { current }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Browser") }
                }
                if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
                Box(Modifier.fillMaxSize()) {
                    AndroidView(factory = { c ->
                        WebView(c).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            webChromeClient = object : WebChromeClient() { override fun onProgressChanged(v: WebView?, p: Int) { progress = p } }
                            webViewClient = object : WebViewClient() {
                                override fun doUpdateVisitedHistory(v: WebView?, u: String?, r: Boolean) { if (u != null && u.startsWith("http")) current = u }
                            }
                            loadUrl(url)
                        }
                    }, onRelease = { it.stopLoading(); it.destroy() }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}
