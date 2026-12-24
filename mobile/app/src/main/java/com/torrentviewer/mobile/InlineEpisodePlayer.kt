package com.torrentviewer.mobile

import android.content.res.Configuration
import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Lc
import com.composables.icons.lucide.R as L

/** One episode queued for inline playback inside its 16:9 large thumbnail card. */
data class InlinePlayItem(
    val epId: String,
    val uri: String,
    val isLocal: Boolean,
    val hls: Boolean,
    val headers: Map<String, String>,
    val ep: Episode,
    val onExpand: () -> Unit,
)

/** Ensures only one inline episode player plays at a time: starting another auto-pauses the previous one. */
object InlineEpisodeSlot {
    var activeId by mutableStateOf<String?>(null)
        private set
    private var pauseCurrent: (() -> Unit)? = null

    fun claim(id: String, pause: () -> Unit) {
        if (activeId != null && activeId != id) {
            pauseCurrent?.invoke()
        }
        activeId = id
        pauseCurrent = pause
    }

    fun release(id: String) {
        if (activeId == id) {
            activeId = null
            pauseCurrent = null
        }
    }

    fun stopAll() {
        pauseCurrent?.invoke()
        activeId = null
        pauseCurrent = null
    }
}

/** Small white dancing dots loader (same wave as Player.kt) used inside the inline episode frame while loading/buffering. */
@Composable
internal fun DancingDots(color: Color = Color.White, modifier: Modifier = Modifier) {
    val glide = rememberInfiniteTransition(label = "inlineDots")
    val phase by glide.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { i ->
            val t = ((phase - i / 3f) % 1f + 1f) % 1f
            val lift = kotlin.math.sin((t * 2 * Math.PI).toFloat()).coerceAtLeast(0f)
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer { translationY = -lift * 7.dp.toPx() }
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.35f + 0.65f * lift)),
            )
        }
    }
}

/**
 * Inline episode player for large 16:9 episode thumbnails.
 * Uses the exact same YouTube frame controls and icons as `TubePage` (`TrailerControls` + `lucide_ic_maximize`).
 * Shows small dancing dots while loading/buffering instead of a circular spinner.
 * Expands to the full-screen in-app player on tapping expand or rotating horizontal while playing.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun InlineEpisodePlayer(item: InlinePlayItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = remember(item.epId, item.uri) {
        ExoPlayer.Builder(context).build().apply {
            val mediaItem = MediaItem.fromUri(
                if (item.isLocal) Uri.fromFile(java.io.File(item.uri)) else Uri.parse(item.uri),
            )
            val source = if (item.isLocal) {
                ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context)).createMediaSource(mediaItem)
            } else {
                val http = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(item.headers)
                if (item.hls) HlsMediaSource.Factory(http).createMediaSource(mediaItem)
                else ProgressiveMediaSource.Factory(http).createMediaSource(mediaItem)
            }
            setMediaSource(source)
            prepare()
            playWhenReady = true
        }
    }

    var playing by remember(player) { mutableStateOf(true) }
    var shown by remember(player) { mutableStateOf(false) }
    var buffering by remember(player) { mutableStateOf(true) }
    var ratio by remember(player) { mutableStateOf(16f / 9f) }

    val expandToFull: () -> Unit = {
        player.playWhenReady = false
        InlineEpisodeSlot.release(item.epId)
        item.onExpand()
    }

    // Claim the single active slot — pauses any previously playing inline episode immediately.
    LaunchedEffect(player, item.epId) {
        InlineEpisodeSlot.claim(item.epId) {
            player.playWhenReady = false
        }
    }

    // Turning the phone horizontal while playing expands straight into the full-screen in-app player.
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(isLandscape) {
        if (isLandscape && playing) {
            expandToFull()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    ratio = size.width * size.pixelWidthHeightRatio / size.height
                }
            }

            override fun onRenderedFirstFrame() {
                shown = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying) {
                    InlineEpisodeSlot.claim(item.epId) { player.playWhenReady = false }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            InlineEpisodeSlot.release(item.epId)
            player.release()
        }
    }

    BoxWithConstraints(
        modifier.background(Color.Black).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val container = constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1)
        val scale = if (ratio > 0f && container > 0f) {
            maxOf(container / ratio, ratio / container).takeIf { it.isFinite() } ?: 1f
        } else {
            1f
        }

        AndroidView(
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
            modifier = Modifier
                .aspectRatio(ratio)
                .graphicsLayer { scaleX = scale; scaleY = scale },
            onRelease = { player.clearVideoTextureView(it) },
        )

        // Exact YouTube frame controls & icons reused from TrailerSheet.kt (play/pause, rewind/forward, thin red seekbar).
        if (shown) {
            TrailerControls(remember(player) { ExoPlayback(player) })
        }

        // Exact YouTube top-right expand icon (same drawable, size, and padding as TubePage.kt).
        Tap(expandToFull, Modifier.align(Alignment.TopEnd).padding(4.dp), shape = CircleShape) {
            Lc(L.drawable.lucide_ic_maximize, Modifier.padding(10.dp), tint = Color.White, size = 20.dp)
        }

        if (!shown || buffering) {
            DancingDots(color = Color.White)
        }
    }
}
