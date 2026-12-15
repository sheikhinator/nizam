package com.nizam.app.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

/** Videos already started once, so scrolling back to an old player doesn't start it again. */
internal object PlayerMemory { val started = java.util.Collections.synchronizedSet(mutableSetOf<String>()) }

/** What the player fence holds; null when it isn't a playable video. */
internal fun playerOf(body: String): JSONObject? = runCatching { JSONObject(body.trim()) }.getOrNull()
    ?.takeIf { Regex("^[A-Za-z0-9_-]{11}$").matches(it.optString("id")) }

/** The page the chat player loads: YouTube's own embed, played inside Atlas. */
internal fun playerHtml(id: String, autoplay: Boolean): String =
    "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<style>html,body{margin:0;height:100%;background:#000}iframe{border:0;width:100%;height:100%}</style></head><body>" +
        "<iframe src=\"https://www.youtube-nocookie.com/embed/$id?autoplay=${if (autoplay) 1 else 0}&playsinline=1&rel=0&modestbranding=1\" " +
        "referrerpolicy=\"strict-origin-when-cross-origin\" allow=\"autoplay; encrypted-media; picture-in-picture; fullscreen\" allowfullscreen></iframe></body></html>"

/** "Play X": the song itself, inside the chat, with its cover, title and a way out to YouTube or YouTube Music. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PlayerCard(body: String, codeBg: Color) {
    val p = remember(body) { playerOf(body) } ?: return CodeBox("player", body, codeBg)
    val id = p.optString("id")
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val fresh = System.currentTimeMillis() - p.optLong("at", 0L) < 120_000
    var playing by remember(id) { mutableStateOf(fresh && id !in PlayerMemory.started) }
    if (playing) PlayerMemory.started += id
    fun open(url: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    val shape = com.nizam.app.ui.design.labShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(cs.surfaceVariant.copy(alpha = 0.5f))) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            if (playing) {
                AndroidView(factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webChromeClient = WebChromeClient()
                        setBackgroundColor(android.graphics.Color.BLACK)
                        // YouTube wants to know which app embeds it; the app's own address is that identity
                        loadDataWithBaseURL("https://" + c.packageName, playerHtml(id, true), "text/html", "utf-8", null)
                    }
                }, onRelease = { it.stopLoading(); it.loadUrl("about:blank"); it.destroy() }, modifier = Modifier.fillMaxSize())
            } else {
                coil.compose.AsyncImage("https://i.ytimg.com/vi/$id/hqdefault.jpg", p.optString("title"),
                    Modifier.fillMaxSize().clickable { playing = true }, contentScale = ContentScale.Crop)
                Box(Modifier.align(Alignment.Center).size(58.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable { playing = true },
                    contentAlignment = Alignment.Center) { Text("▶", color = Color.White, fontSize = 24.sp) }
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) {
            Text(p.optString("title"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val ch = p.optString("channel").removeSuffix(" - Topic")
            if (ch.isNotBlank()) Text(ch, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            TextButton(onClick = { playing = !playing }) { Text(if (playing) "Stop" else "Play") }
            TextButton(onClick = { playing = false; open("https://music.youtube.com/watch?v=$id") }) { Text("YouTube Music") }
            TextButton(onClick = { playing = false; open("https://www.youtube.com/watch?v=$id") }) { Text("YouTube") }
        }
    }
}
