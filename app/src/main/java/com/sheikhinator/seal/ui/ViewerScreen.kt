package com.sheikhinator.seal.ui

import android.graphics.ImageDecoder
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sheikhinator.seal.data.Item
import com.sheikhinator.seal.player.EncDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult

@Composable
fun ViewerScreen(nav: Nav, v: ViewerState) {
    val app = LocalApp.current
    val ix by app.vault.index.collectAsState()
    val items = remember(ix, v) {
        val ids = v.ids
        if (ids != null) {
            val byId = ix.items.associateBy { it.id }
            ids.mapNotNull { byId[it] }
        } else filterItems(ix.itemsIn(v.colId).sortedByDescending { it.added }, v.filter, v.query)
    }
    BackHandler { nav.viewer = null }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { nav.viewer = null }
        return
    }
    val start = remember(v) { items.indexOfFirst { it.id == v.startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var infoFor by remember { mutableStateOf<Item?>(null) }
    var coverFor by remember { mutableStateOf<Item?>(null) }
    val ctx = LocalContext.current
    val photoPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app.holdLock = false
        val target = pendingCover
        pendingCover = null
        if (uri != null && target != null) app.io.launch {
            val bmp = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
                    dec.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 720))
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            if (bmp != null) app.vault.setThumb(target, bmp)
        }
    }
    LaunchedEffect(pager.currentPage) { zoomed = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !zoomed,
            key = { items[it].id },
        ) { page ->
            val item = items[page]
            if (item.video) {
                VideoPage(item, active = pager.currentPage == page, chrome = chrome, onTap = { chrome = !chrome })
            } else {
                PhotoPage(item, zoomed = zoomed && pager.currentPage == page, onZoom = { zoomed = it }, onTap = { chrome = !chrome })
            }
        }
        if (chrome) {
            val cur = items.getOrNull(pager.currentPage)
            val curDesc by produceState<String?>(null, cur?.id, app.describer.rev) {
                value = cur?.let { c -> withContext(Dispatchers.IO) { app.describer.result(c.id)?.desc?.takeIf { it.isNotBlank() } } }
            }
            var descOpen by remember(cur?.id) { mutableStateOf(false) }
            androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f))) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).pointerInput(Unit) { detectTapGestures { nav.viewer = null } },
                    contentAlignment = Alignment.Center,
                ) { Icon(Ic.Back, "Back", tint = Color.White, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.width(8.dp))
                val curTitle by produceState<String?>(null, cur?.id, app.describer.rev) {
                    value = cur?.let { c -> withContext(Dispatchers.IO) { app.describer.titleOf(c.id) } }
                }
                Text(curTitle ?: cur?.name ?: "", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${pager.currentPage + 1} / ${items.size}", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                if (cur != null) {
                    Spacer(Modifier.width(6.dp))
                    BarIcon(if (cur.fav) Ic.StarOn else Ic.Star, "Favorite") {
                        app.io.launch { app.vault.setFavorite(setOf(cur.id), !cur.fav) }
                    }
                    if (cur.video) BarIcon(Ic.Cover, "Cover") { coverFor = cur }
                    BarIcon(Ic.Info, "Info") { infoFor = cur }
                }
            }
            curDesc?.let { d ->
                Text(
                    d, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp,
                    maxLines = if (descOpen) 12 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(cur?.id) { detectTapGestures { descOpen = !descOpen } }
                        .padding(start = 60.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            }
        }
    }
    infoFor?.let { InfoDialog(it) { infoFor = null } }
    coverFor?.let { item ->
        ChoiceDialog("Video cover", listOf("Use this frame", "Choose a photo"), onDismiss = { coverFor = null }) { i ->
            coverFor = null
            if (i == 0) {
                val at = lastVideoPos
                app.io.launch {
                    val bmp = app.vault.frameAt(item.id, at)
                    if (bmp != null) app.vault.setThumb(item.id, bmp)
                }
                Toast.makeText(ctx, "Cover updated", Toast.LENGTH_SHORT).show()
            } else {
                pendingCover = item.id
                app.holdLock = true
                photoPick.launch(arrayOf("image/*"))
            }
        }
    }
}

/** Remembers which video a picked photo is meant for while the picker is open. */
private var pendingCover: String? = null

/** The current video position, shared with the cover picker. */
private var lastVideoPos: Long = 0L

@Composable
private fun BarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).pointerInput(icon) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(21.dp)) }
}

@Composable
private fun PhotoPage(item: Item, zoomed: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    val app = LocalApp.current
    val img by produceState<ImageBitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = app.vault.readBytes(item.id)
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { dec, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    var s = 1
                    while (longest / (s * 2) >= 2560) s *= 2
                    dec.setTargetSampleSize(s)
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(zoomed) {
        if (!zoomed) {
            scale = 1f; offset = Offset.Zero
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) onZoom(false) else {
                            scale = 2.5f; onZoom(true)
                        }
                    },
                )
            }
            .then(
                if (zoomed) Modifier.pointerInput("zoom" + item.id) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset += pan
                        if (scale <= 1.01f) onZoom(false)
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        val b = img
        if (b == null) Thumb(item.id, Modifier.fillMaxSize())
        else Image(
            b, item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPage(item: Item, active: Boolean, chrome: Boolean, onTap: () -> Unit) {
    if (!active) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Thumb(item.id, Modifier.fillMaxSize())
        }
        return
    }
    val ctx = LocalContext.current
    val app = LocalApp.current
    val player = remember(item.id) {
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(EncDataSource.factory(app.vault)))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(EncDataSource.uriFor(item.id)))
                val d = item.durationMs
                if (item.pos > 0 && (d <= 0 || item.pos < d * 0.97)) seekTo(item.pos)
                prepare()
                playWhenReady = true
            }
    }
    fun saveSpot() {
        val d = player.duration
        val at = player.currentPosition
        val ended = player.playbackState == Player.STATE_ENDED || (d > 0 && at >= d * 0.97)
        val spot = if (ended) 0L else at
        app.io.launch { app.vault.setProgress(item.id, spot) }
    }
    DisposableEffect(player) {
        onDispose {
            saveSpot()
            player.release()
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                player.pause()
                saveSpot()
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(item.durationMs) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying || (player.playWhenReady && player.playbackState != Player.STATE_ENDED)
            if (dragging == null) pos = player.currentPosition
            lastVideoPos = player.currentPosition
            if (player.duration > 0) dur = player.duration
            delay(250)
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onTap() } })
        if (chrome) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .pointerInput(player) {
                        detectTapGestures {
                            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                            if (player.isPlaying) player.pause() else player.play()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (playing) Ic.Pause else Ic.Play, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Slider(
                    value = dragging ?: if (dur > 0) pos.toFloat() / dur else 0f,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo((it * dur).toLong()) }
                        dragging = null
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White, activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                    ),
                )
                Row {
                    val shownPos = dragging?.let { (it * dur).toLong() } ?: pos
                    Text(formatDuration(shownPos), color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(dur), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
        }
    }
}
