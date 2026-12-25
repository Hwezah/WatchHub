package com.torrentviewer.mobile

import android.content.res.Configuration
import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Type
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
    val onPausedDispose: (() -> Unit)? = null,
)

/** Ensures only one inline episode player plays at a time: starting another auto-pauses the previous one. */
object InlineEpisodeSlot {
    var activeId by mutableStateOf<String?>(null)
        private set
    private var pauseCurrent: (() -> Unit)? = null
    /** Tracks episodes paused (or scrolled away while paused) so LazyColumn recycling never auto-resumes them. */
    private val pausedIds = mutableSetOf<String>()
    private val savedPositions = mutableMapOf<String, Long>()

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

    fun markPaused(id: String, paused: Boolean) {
        if (paused) pausedIds.add(id) else pausedIds.remove(id)
    }

    fun isPaused(id: String): Boolean = id in pausedIds

    fun savePosition(id: String, posMs: Long) {
        if (posMs > 0L) savedPositions[id] = posMs
    }

    fun positionOf(id: String): Long = savedPositions[id] ?: 0L

    fun stopAll() {
        pauseCurrent?.invoke()
        activeId = null
        pauseCurrent = null
        pausedIds.clear()
        savedPositions.clear()
    }
}

private data class MiniTrack(
    val group: Tracks.Group,
    val index: Int,
    val label: String,
    val selected: Boolean,
)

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
 * - Enforces Data Saver resolution cap when enabled.
 * - Stops playback when backgrounded (no background playback for episodes; YouTube keeps its own service).
 * - Includes compact Audio & Subtitles picker icon left of fullscreen toggle, auto-hiding in sync with controls.
 * - Full scrubbing & double-tap seeking via TrailerControls.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun InlineEpisodePlayer(item: InlinePlayItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Always key slot state by season/episode so addons with duplicate ep.id never collide.
    val slotKey = "${item.ep.season}x${item.ep.episode}"
    val trackSelector = remember(slotKey, item.uri) {
        DefaultTrackSelector(context).apply {
            Downloads.maxDataSaverHeight()?.let { maxH ->
                setParameters(buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, maxH))
            }
        }
    }
    val player = remember(slotKey, item.uri) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 30_000, 1_000, 2_000)
            .build()
        ExoPlayer.Builder(context).setTrackSelector(trackSelector).setLoadControl(loadControl).build().apply {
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
            // Set playWhenReady BEFORE prepare() so a paused episode never emits a single play frame on scroll-back.
            playWhenReady = !InlineEpisodeSlot.isPaused(slotKey)
            val resumePos = InlineEpisodeSlot.positionOf(slotKey)
            if (resumePos > 0L) seekTo(resumePos)
            prepare()
        }
    }

    var playing by remember(player) { mutableStateOf(!InlineEpisodeSlot.isPaused(slotKey)) }
    var shown by remember(player) { mutableStateOf(false) }
    var buffering by remember(player) { mutableStateOf(true) }
    var ratio by remember(player) { mutableStateOf(16f / 9f) }
    var controlsVisible by remember(player) { mutableStateOf(false) }
    var tracksOpen by remember(player) { mutableStateOf(false) }
    var audioTracks by remember(player) { mutableStateOf<List<MiniTrack>>(emptyList()) }
    var textTracks by remember(player) { mutableStateOf<List<MiniTrack>>(emptyList()) }

    fun refreshTracks(tracks: Tracks) {
        val aud = mutableListOf<MiniTrack>()
        val sub = mutableListOf<MiniTrack>()
        tracks.groups.forEach { g ->
            for (i in 0 until g.length) {
                val fmt = g.getTrackFormat(i)
                val lang = fmt.language?.takeIf { it.isNotBlank() && it != "und" }
                val label = fmt.label?.takeIf { it.isNotBlank() }
                    ?: lang?.let { java.util.Locale(it).getDisplayLanguage(java.util.Locale.getDefault()).ifBlank { it } }
                    ?: "Track ${i + 1}"
                val mt = MiniTrack(g, i, label, g.isTrackSelected(i))
                when (g.type) {
                    C.TRACK_TYPE_AUDIO -> aud.add(mt)
                    C.TRACK_TYPE_TEXT -> sub.add(mt)
                }
            }
        }
        audioTracks = aud
        textTracks = sub
    }

    val expandToFull: () -> Unit = {
        tracksOpen = false
        val posSec = (player.currentPosition / 1000.0).coerceAtLeast(0.0)
        if (posSec > 0.5) {
            runCatching { com.torrentviewer.core.History.setPosition(item.uri, 0, posSec) }
        }
        player.playWhenReady = false
        InlineEpisodeSlot.release(slotKey)
        item.onExpand()
    }

    // Stop inline episode playback immediately when the app goes to background or screen locks.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                player.playWhenReady = false
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // Claim the single active slot — pauses any previously playing inline episode immediately.
    LaunchedEffect(player, slotKey) {
        InlineEpisodeSlot.claim(slotKey) {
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

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                InlineEpisodeSlot.markPaused(slotKey, !playWhenReady)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying) {
                    InlineEpisodeSlot.claim(slotKey) { player.playWhenReady = false }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
        }
        player.addListener(listener)
        onDispose {
            val wasPaused = !player.playWhenReady
            InlineEpisodeSlot.savePosition(slotKey, player.currentPosition)
            InlineEpisodeSlot.markPaused(slotKey, wasPaused)
            player.removeListener(listener)
            InlineEpisodeSlot.release(slotKey)
            player.release()
            // If scrolled off-screen while paused, reset cleanly to the poster so it never shows a black loader or auto-resumes.
            if (wasPaused) item.onPausedDispose?.invoke()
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

        // Exact YouTube frame controls & icons reused from TrailerSheet.kt (play/pause, rewind/forward, scrubbing bar).
        if (shown) {
            val frameSource = remember(item.uri, item.isLocal, item.headers, item.hls) {
                if (item.hls) null else SeekFrameSource(item.uri, item.isLocal, item.headers)
            }
            TrailerControls(
                playback = remember(player) { ExoPlayback(player) },
                keepVisible = tracksOpen,
                onVisibilityChanged = { controlsVisible = it },
                frameSource = frameSource,
            )
        }

        // Top-right action icons (Audio & Subtitles left of fullscreen toggle), auto-hiding in sync with controls.
        val showTopIcons = controlsVisible || tracksOpen || !shown
        AnimatedVisibility(
            visible = showTopIcons,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val hasActiveSub = textTracks.any { it.selected }
                Tap(
                    onClick = { tracksOpen = !tracksOpen },
                    shape = CircleShape,
                ) {
                    Lc(
                        R.drawable.ic_captions_thin,
                        Modifier.padding(6.5.dp),
                        tint = if (tracksOpen || hasActiveSub) Ink.accent else Color.White,
                        size = 27.dp,
                    )
                }
                Tap(expandToFull, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_maximize, Modifier.padding(10.dp), tint = Color.White, size = 20.dp)
                }
            }
        }

        // Compact low-clutter Audio & Subtitles overlay sized for the inline thumbnail frame.
        if (tracksOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable { tracksOpen = false }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.84f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xE6121214))
                        .clickable { /* consume click inside panel */ },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Text(
                            "Audio",
                            style = Type.meta.copy(color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                        Spacer(Modifier.height(4.dp))
                        if (audioTracks.isEmpty()) {
                            Text("Default", style = Type.meta.copy(color = Color.White, fontSize = 11.sp))
                        } else {
                            audioTracks.forEach { t ->
                                Text(
                                    text = (if (t.selected) "• " else "") + t.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = Type.meta.copy(
                                        color = if (t.selected) Ink.accent else Color.White.copy(alpha = 0.88f),
                                        fontSize = 11.5.sp,
                                        fontWeight = if (t.selected) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            trackSelector.setParameters(
                                                trackSelector.buildUponParameters()
                                                    .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)),
                                            )
                                            refreshTracks(player.currentTracks)
                                        }
                                        .padding(vertical = 5.dp, horizontal = 4.dp),
                                )
                            }
                        }
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.12f)))
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Text(
                            "Subtitles",
                            style = Type.meta.copy(color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                        Spacer(Modifier.height(4.dp))
                        val noneSelected = textTracks.none { it.selected }
                        Text(
                            text = (if (noneSelected) "• " else "") + "Off",
                            style = Type.meta.copy(
                                color = if (noneSelected) Ink.accent else Color.White.copy(alpha = 0.88f),
                                fontSize = 11.5.sp,
                                fontWeight = if (noneSelected) FontWeight.Bold else FontWeight.Normal,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    trackSelector.setParameters(
                                        trackSelector.buildUponParameters()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                            .clearOverridesOfType(C.TRACK_TYPE_TEXT),
                                    )
                                    refreshTracks(player.currentTracks)
                                }
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                        )
                        textTracks.forEach { t ->
                            Text(
                                text = (if (t.selected) "• " else "") + t.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = Type.meta.copy(
                                    color = if (t.selected) Ink.accent else Color.White.copy(alpha = 0.88f),
                                    fontSize = 11.5.sp,
                                    fontWeight = if (t.selected) FontWeight.Bold else FontWeight.Normal,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        trackSelector.setParameters(
                                            trackSelector.buildUponParameters()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)),
                                        )
                                        refreshTracks(player.currentTracks)
                                    }
                                    .padding(vertical = 5.dp, horizontal = 4.dp),
                            )
                        }
                    }
                    }
                    Tap(
                        onClick = { tracksOpen = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 4.dp),
                        shape = CircleShape,
                    ) {
                        Box(
                            Modifier.size(34.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Lc(L.drawable.lucide_ic_x, tint = Color.White, size = 20.dp)
                        }
                    }
                }
            }
        }

        if (!shown || buffering) {
            DancingDots(color = Color.White)
        }
    }
}
