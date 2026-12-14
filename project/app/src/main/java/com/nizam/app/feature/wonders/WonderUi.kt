package com.nizam.app.feature.wonders

import android.annotation.SuppressLint
import android.content.Intent
import android.media.MediaPlayer
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nizam.app.feature.sentience.Mind
import com.nizam.app.feature.sentience.MindStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The living pieces that sit inside Atlas's chat: audio, pages, the town, the show, its mind in 3D, the interpreter. */
object WonderUi {
    private val cream = Color(0xFFFAF7F0)
    private val ink = Color(0xFF2B2A27)

    @Composable
    fun AudioRow(path: String, label: String) {
        val file = path.removePrefix("file://")
        var playing by remember { mutableStateOf(false) }
        val player = remember { mutableStateOf<MediaPlayer?>(null) }
        DisposableEffect(file) { onDispose { runCatching { player.value?.release() }; player.value = null } }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                val p = player.value
                if (playing && p != null) { runCatching { p.pause() }; playing = false }
                else {
                    val mp = p ?: runCatching { MediaPlayer().apply { setDataSource(file); prepare(); setOnCompletionListener { playing = false } } }.getOrNull()
                    player.value = mp; mp?.start(); playing = mp != null
                }
            }) { Text(if (playing) "❚❚" else "▶", fontSize = 20.sp) }
            Text(label.ifBlank { "Play" }, style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable
    fun Inline(kind: String, b: JSONObject) {
        when (kind) {
            "html" -> Page(b.optString("path"), b.optInt("h", 380))
            "town" -> Town(b)
            "show" -> Show(b.optInt("n"))
            "mind" -> MindSpace()
            "interpret" -> Interpreter(b.optString("a", "ur-PK"), b.optString("b", "zh-CN"))
            "car" -> CarPad()
            "being" -> Being(Modifier.fillMaxWidth().height(160.dp))
            else -> Text("(${kind})", style = MaterialTheme.typography.bodySmall)
        }
    }

    // ───────────── a local page (inventions, prototypes, the company's work): no network ─────────────
    // In chat it is a short preview that never takes your finger: the chat scrolls straight past it.
    // A tap (or Open) shows the whole page full screen, with a close button; Android back closes it too.
    @Composable
    fun Page(path: String, h: Int) {
        val f = File(path.removePrefix("file://"))
        if (!f.exists()) { Text("That page is gone.", style = MaterialTheme.typography.bodySmall); return }
        var open by remember { mutableStateOf(false) }
        val title = remember(path) { runCatching { Regex("<title>(.*?)</title>|<h1[^>]*>(.*?)</h1>", RegexOption.IGNORE_CASE).find(f.readText())
            ?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }).replace(Regex("<[^>]+>"), "").trim() } }.getOrNull().orEmpty().ifBlank { "Page" } }
        val shape = RoundedCornerShape(16.dp)
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(minOf(h, 190).dp).clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)) {
                PageView(f, Modifier.fillMaxSize())
                // a soft fade at the bottom, and a cover that catches taps so the page can't trap the chat's scroll
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to MaterialTheme.colorScheme.surfaceContainerLowest)))
                Box(Modifier.fillMaxSize().clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open full screen") { open = true })
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                androidx.compose.material3.Button(onClick = { open = true },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = Color.White)) { Text("Open") }
            }
        }
        if (open) androidx.compose.ui.window.Dialog(onDismissRequest = { open = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.IconButton(onClick = { open = false }) {
                            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = "Close")
                        }
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TextButton(onClick = { open = false }) { Text("Done") }
                    }
                    PageView(f, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun PageView(f: File, modifier: Modifier) {
        AndroidView(modifier = modifier, factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = true
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView?, r: WebResourceRequest?): WebResourceResponse? =
                        if (r?.url?.scheme?.startsWith("http") == true) WebResourceResponse("text/plain", "utf-8", null) else null
                    override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?) = true
                }
                loadUrl("file://" + f.absolutePath)
            }
        })
    }

    // ───────────── the town ─────────────
    @Composable
    fun Town(b: JSONObject) {
        val people = b.optJSONArray("people")
        val names = (0 until (people?.length() ?: 0)).map { people!!.optJSONObject(it)?.optString("name").orEmpty() }
        val t = rememberInfiniteTransition(label = "town")
        val walk by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "walk")
        val ctx = LocalContext.current
        val last = remember { WonderStore.lines(ctx, "townlog", 1).lastOrNull()?.optString("x").orEmpty() }
        Column {
            Canvas(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFFDCEBF5), Color(0xFFF3E9D2))))) {
                val w = size.width; val hh = size.height
                drawRect(Color(0xFFCFE0B4), Offset(0f, hh * 0.68f), Size(w, hh * 0.32f))
                drawRect(Color(0xFFE6DCC6), Offset(0f, hh * 0.78f), Size(w, hh * 0.06f))
                val n = names.size.coerceAtLeast(1)
                val xs = (0 until n).map { w * (it + 0.5f) / n }
                xs.forEachIndexed { i, x ->
                    val hue = listOf(0xFFE8A87C, 0xFF85C1A6, 0xFFC5A3D9, 0xFFF2C14E, 0xFF8FB8DE, 0xFFE38B8B)[i % 6]
                    drawRect(Color(hue), Offset(x - 22f, hh * 0.5f), Size(44f, hh * 0.2f))
                    val roof = androidx.compose.ui.graphics.Path().apply { moveTo(x - 28f, hh * 0.5f); lineTo(x, hh * 0.38f); lineTo(x + 28f, hh * 0.5f); close() }
                    drawPath(roof, Color(0xFF6B4E3D))
                    drawRect(Color(0xFF4A3B30), Offset(x - 6f, hh * 0.6f), Size(12f, hh * 0.1f))
                }
                // Atlas walking between houses
                val p = walk * (n - 1).coerceAtLeast(1)
                val i = p.toInt().coerceIn(0, n - 1); val f = p - i
                val ax = xs[i] + ((xs.getOrElse(i + 1) { xs[i] }) - xs[i]) * f
                val bob = sin(walk * 60f) * 3f
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE8B0), Color(0xFFE8A060)), Offset(ax, hh * 0.76f + bob), 16f), 14f, Offset(ax, hh * 0.76f + bob))
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceAround) {
                names.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
            }
            if (last.isNotBlank()) Text(last, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
    }

    // ───────────── the weekly show ─────────────
    @Composable
    fun Show(n: Int) {
        val ctx = LocalContext.current
        val ep = remember(n) { runCatching { JSONObject(File(WonderStore.sub(ctx, "show"), "ep$n.json").readText()) }.getOrNull() }
        if (ep == null) { Text("This episode's file is missing.", style = MaterialTheme.typography.bodySmall); return }
        val scenes = ep.optJSONArray("scenes") ?: return
        var idx by remember { mutableIntStateOf(0) }
        var playing by remember { mutableStateOf(false) }
        val tts = remember { android.speech.tts.TextToSpeech(ctx.applicationContext) {} }
        DisposableEffect(Unit) { onDispose { runCatching { tts.stop(); tts.shutdown() } } }
        val sc = scenes.optJSONObject(idx.coerceIn(0, scenes.length() - 1)) ?: JSONObject()
        LaunchedEffect(playing, idx) {
            if (!playing) return@LaunchedEffect
            runCatching { tts.speak(sc.optString("line"), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "ep") }
            delay((2500L + sc.optString("line").length * 65L).coerceAtMost(12000L))
            if (idx < scenes.length() - 1) idx++ else playing = false
        }
        val t = rememberInfiniteTransition(label = "show")
        val breath by t.animateFloat(0.85f, 1.12f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "b")
        val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "d")
        val sky = when (sc.optString("time")) { "night" -> listOf(Color(0xFF14183A), Color(0xFF2E2A5A)); "dusk" -> listOf(Color(0xFFF4A47C), Color(0xFF6E4A7E)); else -> listOf(Color(0xFFBFE0F5), Color(0xFFFFF3DC)) }
        val orb = when (sc.optString("mood")) { "happy" -> Color(0xFFFFC857); "tense" -> Color(0xFFE4572E); "funny" -> Color(0xFF9BC53D); "wonder" -> Color(0xFF7B9BFF); else -> Color(0xFF8FD3C7) }
        Column {
            Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(sky))) {
                Canvas(Modifier.fillMaxWidth().height(220.dp)) {
                    val w = size.width; val h = size.height
                    when (sc.optString("place")) {
                        "city" -> for (k in 0 until 9) { val bw = w / 9f; val bh = h * (0.25f + ((k * 37) % 5) * 0.07f); drawRect(Color(0x55222233), Offset(k * bw, h - bh), Size(bw - 4f, bh)) }
                        "sea" -> for (k in 0 until 4) drawRect(Color(0x553A7CA5), Offset(0f, h * (0.7f + k * 0.07f) + sin(drift * 6.28f + k) * 4f), Size(w, h * 0.08f))
                        "forest" -> for (k in 0 until 8) { val x = w * (k + 0.5f) / 8f; drawCircle(Color(0x664C8C4A), h * 0.12f, Offset(x, h * 0.78f)) }
                        "space", "sky" -> for (k in 0 until 40) drawCircle(Color.White.copy(alpha = 0.6f), 1.6f, Offset(((k * 97) % 1000) / 1000f * w, ((k * 53) % 700) / 1000f * h))
                        "desk", "room" -> drawRect(Color(0x44795548), Offset(0f, h * 0.75f), Size(w, h * 0.25f))
                        else -> {}
                    }
                    val cx = w * (0.3f + 0.4f * sin(drift * 6.28f).let { (it + 1f) / 2f }); val cy = h * 0.48f
                    drawCircle(orb.copy(alpha = 0.25f), 70f * breath, Offset(cx, cy))
                    drawCircle(Brush.radialGradient(listOf(Color.White, orb), Offset(cx - 10f, cy - 10f), 60f), 42f * breath, Offset(cx, cy))
                    drawCircle(ink, 4f, Offset(cx - 12f, cy - 4f)); drawCircle(ink, 4f, Offset(cx + 12f, cy - 4f))
                }
                Text("Ep. ${ep.optInt("n")} · ${idx + 1}/${scenes.length()}", color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
                Text(sc.optString("line"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x88000000)).padding(10.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = { playing = !playing }) { Text(if (playing) "Pause" else "Play") }
                TextButton(onClick = { if (idx > 0) idx-- }) { Text("Back") }
                TextButton(onClick = { if (idx < scenes.length() - 1) idx++ }) { Text("Next") }
            }
        }
    }

    // ───────────── walk inside its mind ─────────────
    private data class Star(val x: Float, val y: Float, val z: Float, val text: String, val kind: String)

    @Composable
    fun MindSpace() {
        val ctx = LocalContext.current
        val stars = remember {
            val groups = listOf("memories" to "memory", "opinions" to "opinion", "lessons" to "lesson", "interests" to "interest", "story" to "dream", "missions" to "mission")
            val all = groups.flatMap { (name, k) -> MindStore.lines(ctx, name, 40).map { k to it.optString("x").ifBlank { it.optString("d") } } }.filter { it.second.isNotBlank() }
            val n = all.size.coerceAtLeast(1)
            all.mapIndexed { i, (k, t) ->
                // spread on a sphere (golden spiral), each kind its own shell
                val y = 1f - 2f * (i + 0.5f) / n; val r = sqrt(1f - y * y); val th = i * 2.39996f
                val shell = 1f + (groups.indexOfFirst { it.second == k } * 0.12f)
                Star(cos(th) * r * shell, y * shell, sin(th) * r * shell, t, k)
            }
        }
        val feel = remember { Mind.feelings(ctx) }
        var yaw by remember { mutableFloatStateOf(0f) }
        var pitch by remember { mutableFloatStateOf(0.2f) }
        var zoom by remember { mutableFloatStateOf(1f) }
        var picked by remember { mutableStateOf<Star?>(null) }
        val look by Mind.look.collectAsState()
        val t = rememberInfiniteTransition(label = "mind")
        val pulse by t.animateFloat(0.9f, 1.1f, infiniteRepeatable(tween(2000), RepeatMode.Reverse), label = "p")
        val colorOf = mapOf("memory" to Color(0xFFFFB86B), "opinion" to Color(0xFF7BC8F6), "lesson" to Color(0xFFB4E07A), "interest" to Color(0xFFE59BE6), "dream" to Color(0xFFA8A0FF), "mission" to Color(0xFFFF7B7B))
        Column {
            Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF0E1020))) {
                var projected = remember { mutableListOf<Pair<Offset, Star>>() }
                Canvas(Modifier.fillMaxWidth().height(320.dp)
                    .pointerInput(Unit) { detectDragGestures { _, d -> yaw += d.x / 220f; pitch = (pitch + d.y / 220f).coerceIn(-1.3f, 1.3f) } }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { zoom = if (zoom > 1.5f) 1f else 2.2f }) { p ->
                            picked = projected.minByOrNull { (o, _) -> (o - p).getDistance() }?.takeIf { (o, _) -> (o - p).getDistance() < 60f }?.second
                        }
                    }) {
                    val w = size.width; val h = size.height; val cx = w / 2; val cy = h / 2
                    val list = mutableListOf<Pair<Offset, Star>>()
                    // the core: its mood
                    drawCircle(Color(look.color).copy(alpha = 0.18f), 90f * pulse * zoom, Offset(cx, cy))
                    drawCircle(Brush.radialGradient(listOf(Color.White, Color(look.color)), Offset(cx, cy), 40f * zoom), 34f * pulse * zoom, Offset(cx, cy))
                    val sorted = stars.map { s ->
                        val x1 = s.x * cos(yaw) - s.z * sin(yaw); val z1 = s.x * sin(yaw) + s.z * cos(yaw)
                        val y2 = s.y * cos(pitch) - z1 * sin(pitch); val z2 = s.y * sin(pitch) + z1 * cos(pitch)
                        Triple(s, Offset(x1, y2), z2)
                    }.sortedBy { it.third }
                    sorted.forEach { (s, p, z) ->
                        val persp = (2.6f / (2.6f - z)) * zoom
                        val o = Offset(cx + p.x * w * 0.33f * persp, cy + p.y * h * 0.36f * persp)
                        val col = colorOf[s.kind] ?: Color.White
                        drawLine(col.copy(alpha = 0.08f), Offset(cx, cy), o, 1f)
                        drawCircle(col.copy(alpha = (0.35f + (z + 1.3f) / 3f).coerceIn(0.2f, 1f)), (3f + 4f * persp), o)
                        list += o to s
                    }
                    projected = list
                }
                Text("Drag to turn · tap a light · double-tap to step in", color = Color(0x99FFFFFF), fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(10.dp))
                Text(look.word, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
            }
            Text(picked?.let { "**${it.kind}:** ${it.text}".replace("**", "") } ?: "${stars.size} lights: memories, opinions, lessons, interests, dreams and missions. The glow in the middle is how I feel: " +
                feel.keys().asSequence().toList().take(5).joinToString(", ") { k -> "$k ${(feel.optDouble(k) * 100).toInt()}%" },
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
    }

    // ───────────── the interpreter: listens only while a button is held ─────────────
    @Composable
    fun Interpreter(a: String, bCode: String) {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val la = Body.lang(a); val lb = Body.lang(bCode)
        var heard by remember { mutableStateOf("") }
        var said by remember { mutableStateOf("") }
        var who by remember { mutableStateOf("") }
        val rec = remember { mutableStateOf<SpeechRecognizer?>(null) }
        DisposableEffect(Unit) { onDispose { runCatching { rec.value?.destroy() } } }
        fun startListen(from: Body.Lang, to: Body.Lang) {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { heard = "This phone has no speech engine."; return }
            if (!com.nizam.app.feature.voice.Dictate.hasMic(ctx)) { heard = "I need microphone access. Allow it in Atlas's app info."; return }
            val r = rec.value ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { rec.value = it }
            who = from.name; heard = "Listening…"; said = ""
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: android.os.Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(x: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(e: Int) { if (heard == "Listening…") heard = "I didn't catch that. Hold and try again." }
                override fun onPartialResults(p: android.os.Bundle?) { p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard = it } }
                override fun onEvent(t: Int, p: android.os.Bundle?) {}
                override fun onResults(res: android.os.Bundle) {
                    val text = res.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isBlank()) return
                    heard = text
                    val container = com.nizam.app.feature.living.LivingLife.container(ctx) ?: return
                    scope.launch {
                        said = "…"
                        val out = Body.translate(container, text, from, to) ?: "(no AI answered)"
                        said = out; Body.speak(ctx, out, to)
                    }
                }
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, from.code); putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            })
        }
        fun stopListen() { runCatching { rec.value?.stopListening() } }
        Column(Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(la to lb, lb to la).forEach { (from, to) ->
                    Box(Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(20.dp)).background(if (who == from.name && heard == "Listening…") Color(0xFFB65D3B) else ink)
                        .pointerInput(from.code) { detectTapGestures(onPress = { startListen(from, to); tryAwaitRelease(); stopListen() }) },
                        contentAlignment = Alignment.Center) {
                        Text("Hold: ${from.name}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (heard.isNotBlank()) Text("$who: $heard", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
            if (said.isNotBlank()) Text(said, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        }
    }

    // ───────────── the robot car remote ─────────────
    @Composable
    fun CarPad() {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var note by remember { mutableStateOf("") }
        fun go(w: String) = scope.launch { note = Body.move(ctx, w) }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { go("forward") }) { Text("▲") }
            Row { OutlinedButton(onClick = { go("left") }) { Text("◀") }; Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { note = Body.stop(ctx) }) { Text("■") }; Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { go("right") }) { Text("▶") } }
            OutlinedButton(onClick = { go("back") }) { Text("▼") }
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }

    // ───────────── the living being (same look as the home-screen widget) ─────────────
    @Composable
    fun Being(modifier: Modifier = Modifier) {
        val look by Mind.look.collectAsState()
        val t = rememberInfiniteTransition(label = "being")
        val breath by t.animateFloat(0.9f, 1.08f, infiniteRepeatable(tween((2600 - look.energy * 1400).toInt().coerceAtLeast(900)), RepeatMode.Reverse), label = "br")
        val wob by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "w")
        Box(modifier, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(150.dp)) {
                val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension * 0.32f * breath
                val path = androidx.compose.ui.graphics.Path()
                for (k in 0..64) {
                    val a = k / 64f * 6.283f
                    val rr = r * (1f + 0.06f * sin(a * 3 + wob) + 0.04f * cos(a * 5 - wob))
                    val p = Offset(c.x + cos(a) * rr, c.y + sin(a) * rr)
                    if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                drawCircle(Color(look.color).copy(alpha = 0.16f), r * 1.5f, c)
                drawPath(path, Brush.radialGradient(listOf(Color.White, Color(look.color)), Offset(c.x - r * 0.3f, c.y - r * 0.3f), r * 1.4f))
                drawCircle(ink, r * 0.07f, Offset(c.x - r * 0.3f, c.y - r * 0.1f)); drawCircle(ink, r * 0.07f, Offset(c.x + r * 0.3f, c.y - r * 0.1f))
            }
            Text(look.word, style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}
