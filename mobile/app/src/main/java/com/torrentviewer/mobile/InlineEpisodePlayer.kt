package com.torrentviewer.mobile

import com.torrentviewer.core.Artwork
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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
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
    val mime: String? = null,
    val ep: Episode,
    val onExpand: () -> Unit,
    val onPausedDispose: (() -> Unit)? = null,
    val onError: (() -> Unit)? = null,
)

/**
 * In-memory pre-warm cache for season-preloaded episode streams:
 * - Resolves HTTP/HTTPS redirects ahead of time so ExoPlayer skips redirect hops.
 * - Pre-fetches the first 512 KB of progressive streams (or up to 256 KB of an HLS .m3u8 playlist)
 *   so ExoPlayer can probe headers and start decoding instantly from RAM.
 * - Flags dead links (4xx/5xx or timeout) so Detail.kt can skip straight to a working mirror.
 */
internal object StreamPrewarmCache {
    private const val TTL_MS = 15L * 60L * 1000L
    private const val MAX_ENTRIES = 24
    private const val PROG_BYTES = 512 * 1024 // 512 KB
    private const val HLS_BYTES = 256 * 1024  // 256 KB

    data class WarmEntry(
        val at: Long,
        val originalUrl: String,
        val resolvedUrl: String,
        val alive: Boolean,
        val firstChunk: ByteArray?,
        val totalLength: Long,
        val isHls: Boolean,
    )

    private val client by lazy {
        okhttp3.OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private val byUrl = java.util.concurrent.ConcurrentHashMap<String, WarmEntry>()

    private fun fresh(e: WarmEntry?): WarmEntry? {
        if (e == null) return null
        if (System.currentTimeMillis() - e.at > TTL_MS) {
            byUrl.remove(e.originalUrl)
            byUrl.remove(e.resolvedUrl)
            return null
        }
        return e
    }

    fun get(url: String): WarmEntry? = fresh(byUrl[url])

    fun resolve(url: String): String {
        val e = get(url)
        return if (e != null && e.alive && e.resolvedUrl.isNotBlank()) e.resolvedUrl else url
    }

    fun isDead(url: String): Boolean {
        val e = get(url)
        return e != null && !e.alive
    }

    private fun trimIfNeeded() {
        val now = System.currentTimeMillis()
        byUrl.entries.removeIf { now - it.value.at > TTL_MS }
        val distinct = byUrl.values.distinctBy { it.originalUrl }
        if (distinct.size > MAX_ENTRIES) {
            distinct.sortedBy { it.at }.take(distinct.size - MAX_ENTRIES).forEach { old ->
                byUrl.remove(old.originalUrl)
                byUrl.remove(old.resolvedUrl)
            }
        }
    }

    private fun put(entry: WarmEntry) {
        trimIfNeeded()
        byUrl[entry.originalUrl] = entry
        if (entry.resolvedUrl != entry.originalUrl) {
            byUrl[entry.resolvedUrl] = entry
        }
    }

    private fun parseTotalLength(response: okhttp3.Response): Long {
        // Content-Range: bytes 0-524287/123456789
        val cr = response.header("Content-Range")
        if (cr != null) {
            val slash = cr.lastIndexOf('/')
            if (slash >= 0) {
                val totalStr = cr.substring(slash + 1).trim()
                if (totalStr != "*") totalStr.toLongOrNull()?.let { return it }
            }
        }
        val cl = response.header("Content-Length")?.toLongOrNull()
        return if (cl != null && cl > 0L) cl else -1L
    }

    fun prewarm(url: String, headers: Map<String, String>, isHls: Boolean): WarmEntry {
        get(url)?.let { return it }
        return try {
            val reqBuilder = okhttp3.Request.Builder().url(url)
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
            }
            if (!isHls) {
                reqBuilder.header("Range", "bytes=0-${PROG_BYTES - 1}")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val resolved = resp.request.url.toString()
                val ok = resp.code in 200..299
                if (!ok) {
                    return WarmEntry(
                        at = System.currentTimeMillis(),
                        originalUrl = url,
                        resolvedUrl = resolved,
                        alive = false,
                        firstChunk = null,
                        totalLength = -1L,
                        isHls = isHls,
                    ).also(::put)
                }
                val cap = if (isHls) HLS_BYTES else PROG_BYTES
                val stream = resp.body?.byteStream()
                val out = java.io.ByteArrayOutputStream()
                if (stream != null) {
                    val buf = ByteArray(16 * 1024)
                    while (out.size() < cap) {
                        val toRead = minOf(buf.size, cap - out.size())
                        val n = stream.read(buf, 0, toRead)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                val bytes = out.toByteArray().takeIf { it.isNotEmpty() }
                val contentType = resp.header("Content-Type").orEmpty()
                val reallyHls = isHls || contentType.contains("mpegurl", ignoreCase = true) || resolved.contains(".m3u8", ignoreCase = true)
                val totalLen = if (resp.code == 206) {
                    parseTotalLength(resp)
                } else {
                    val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (reallyHls && bytes != null && (cl <= 0L || cl == bytes.size.toLong())) bytes.size.toLong()
                    else if (cl > 0L) cl
                    else -1L
                }
                WarmEntry(
                    at = System.currentTimeMillis(),
                    originalUrl = url,
                    resolvedUrl = resolved,
                    alive = true,
                    firstChunk = bytes,
                    totalLength = totalLen,
                    isHls = reallyHls,
                ).also(::put)
            }
        } catch (_: Throwable) {
            WarmEntry(
                at = System.currentTimeMillis(),
                originalUrl = url,
                resolvedUrl = url,
                alive = false,
                firstChunk = null,
                totalLength = -1L,
                isHls = isHls,
            ).also(::put)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class PrewarmDataSource(
    private val upstream: DataSource,
    private val warm: StreamPrewarmCache.WarmEntry?,
) : DataSource {
    private var activeSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var servingCache = false
    private var cachePos = 0
    private var cacheLimit = 0
    private var upstreamOpened = false
    private var totalRemaining = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        activeSpec = dataSpec
        currentUri = dataSpec.uri
        upstreamOpened = false
        servingCache = false

        val chunk = warm?.takeIf { it.alive }?.firstChunk
        val matchesTarget = warm != null && (
            dataSpec.uri.toString() == warm.resolvedUrl ||
                dataSpec.uri.toString() == warm.originalUrl
            )
        if (matchesTarget && chunk != null && dataSpec.position < chunk.size.toLong() && dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET) {
            servingCache = true
            cachePos = dataSpec.position.toInt()
            val maxEnd = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(chunk.size.toLong(), dataSpec.position + dataSpec.length).toInt()
            } else {
                chunk.size
            }
            cacheLimit = maxEnd
            val total = warm.totalLength
            totalRemaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                total > 0L && total >= dataSpec.position -> total - dataSpec.position
                else -> C.LENGTH_UNSET.toLong()
            }
            return totalRemaining
        }

        val len = upstream.open(dataSpec)
        upstreamOpened = true
        return len
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (servingCache) {
            val chunk = warm?.firstChunk ?: return C.RESULT_END_OF_INPUT
            val avail = cacheLimit - cachePos
            if (avail > 0) {
                val n = minOf(length, avail)
                System.arraycopy(chunk, cachePos, buffer, offset, n)
                cachePos += n
                if (totalRemaining != C.LENGTH_UNSET.toLong()) totalRemaining -= n
                return n
            }
            // Cached prefix exhausted: stop if this was an exact read (e.g., full HLS playlist or bounded range).
            if (totalRemaining == 0L) return C.RESULT_END_OF_INPUT
            val spec = activeSpec ?: return C.RESULT_END_OF_INPUT
            if (warm.totalLength > 0L && cachePos.toLong() >= warm.totalLength) return C.RESULT_END_OF_INPUT
            servingCache = false
            val nextLen = if (spec.length != C.LENGTH_UNSET.toLong()) {
                spec.length - (cachePos.toLong() - spec.position)
            } else {
                C.LENGTH_UNSET.toLong()
            }
            if (nextLen == 0L) return C.RESULT_END_OF_INPUT
            val tailSpec = spec.buildUpon()
                .setPosition(cachePos.toLong())
                .setLength(nextLen)
                .build()
            upstream.open(tailSpec)
            upstreamOpened = true
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = if (upstreamOpened) upstream.uri else currentUri

    override fun close() {
        servingCache = false
        activeSpec = null
        currentUri = null
        if (upstreamOpened) {
            upstreamOpened = false
            upstream.close()
        }
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val warm: StreamPrewarmCache.WarmEntry?,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = PrewarmDataSource(upstreamFactory.createDataSource(), warm)
    }
}

/**
 * Hosts the single live inline ExoPlayer across LazyColumn scroll recycling.
 * - Scrolling a playing card off-screen keeps its ExoPlayer alive (zero rewind, zero re-buffering, zero dancing dots).
 * - Scrolling back simply re-attaches the new TextureView to the running player.
 * - stopAll() releases the player when switching episodes, expanding to fullscreen, or leaving the Detail page.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object InlineEpisodeSlot {
    var activeId by mutableStateOf<String?>(null)
        private set
    /** One-shot playback position (in seconds) handed to fullscreen Player when expanding from inline. */
    @Volatile var expandStartSeconds: Double? = null
    /** True while fullscreen Player was launched from an inline episode card (enables tilt-back to inline). */
    @Volatile var expandedFromInline: Boolean = false
    /** Saved inline item to restore when tilting back from fullscreen to portrait. */
    @Volatile var pendingReturnItem: InlinePlayItem? = null
    @Volatile var pendingReturnKey: String? = null
    @Volatile var pendingReturnImdb: String? = null
    private var hostedKey: String? = null
    private var hostedUri: String? = null
    private var hostedPlayer: ExoPlayer? = null
    private var hostedSelector: DefaultTrackSelector? = null
    var hostedShown: Boolean = false
    var hostedRatio: Float = 16f / 9f
    private val pausedIds = mutableSetOf<String>()
    private val savedPositions = mutableMapOf<String, Long>()

    fun obtain(
        context: android.content.Context,
        slotKey: String,
        item: InlinePlayItem,
    ): Pair<ExoPlayer, DefaultTrackSelector> {
        val existing = hostedPlayer
        val existingSel = hostedSelector
        if (existing != null && existingSel != null && hostedKey == slotKey && hostedUri == item.uri) {
            activeId = slotKey
            return existing to existingSel
        }
        // Different episode or URI: tear down any previous player cleanly and ensure the new candidate auto-plays.
        val isUriSwitch = hostedKey == slotKey && hostedUri != item.uri
        releaseHosted()
        if (isUriSwitch) pausedIds.remove(slotKey)
        val appCtx = context.applicationContext
        val selector = DefaultTrackSelector(appCtx).apply {
            Downloads.maxDataSaverHeight()?.let { maxH ->
                setParameters(buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, maxH))
            }
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 500, 1_200)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(4_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(item.headers)
        val warmEntry = if (item.isLocal) null else StreamPrewarmCache.get(item.uri)
        val effectiveUri = if (item.isLocal) item.uri else (warmEntry?.takeIf { it.alive && it.resolvedUrl.isNotBlank() }?.resolvedUrl ?: item.uri)
        val remoteFactory = if (warmEntry != null && warmEntry.alive) PrewarmDataSource.Factory(http, warmEntry) else http
        val dataSourceFactory = if (item.isLocal) DefaultDataSource.Factory(appCtx) else DefaultDataSource.Factory(appCtx, remoteFactory)
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val renderers = DefaultRenderersFactory(appCtx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val player = ExoPlayer.Builder(appCtx, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, extractors))
            .setTrackSelector(selector)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .build()
            .apply {
                val uri = if (item.isLocal) Uri.fromFile(java.io.File(item.uri)) else Uri.parse(effectiveUri)
                val mediaItem = MediaItem.Builder()
                    .setUri(uri)
                    .apply {
                        val effectiveMime = item.mime ?: if (item.hls) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null
                        effectiveMime?.let(::setMimeType)
                    }
                    .build()
                setMediaItem(mediaItem)
                playWhenReady = !isPaused(slotKey)
                val resumePos = positionOf(slotKey)
                if (resumePos > 0L) seekTo(resumePos)
                prepare()
            }
        hostedKey = slotKey
        hostedUri = item.uri
        hostedPlayer = player
        hostedSelector = selector
        hostedShown = false
        hostedRatio = 16f / 9f
        activeId = slotKey
        return player to selector
    }

    private fun releaseHosted() {
        hostedPlayer?.let { p ->
            hostedKey?.let { k -> savePosition(k, p.currentPosition) }
            runCatching {
                p.playWhenReady = false
                p.stop()
                p.clearMediaItems()
                p.release()
            }
        }
        hostedPlayer = null
        hostedSelector = null
        hostedKey = null
        hostedUri = null
        hostedShown = false
        hostedRatio = 16f / 9f
    }

    fun isCurrent(slotKey: String, uri: String): Boolean = hostedKey == slotKey && hostedUri == uri

    fun releaseIfPaused(slotKey: String) {
        val p = hostedPlayer ?: return
        if (hostedKey == slotKey && !p.playWhenReady) {
            markPaused(slotKey, true)
            savePosition(slotKey, p.currentPosition)
            releaseHosted()
            if (activeId == slotKey) activeId = null
        }
    }

    fun claim(id: String) {
        activeId = id
    }

    fun release(id: String) {
        if (hostedKey == id) {
            releaseHosted()
        }
        if (activeId == id) {
            activeId = null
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
        releaseHosted()
        activeId = null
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
fun InlineEpisodePlayer(item: InlinePlayItem, modifier: Modifier = Modifier, poster: String? = null, posterFallback: String? = null) {
    val context = LocalContext.current
    // Always key slot state by season/episode so addons with duplicate ep.id never collide.
    val slotKey = "${item.ep.season}x${item.ep.episode}"
    val (player, trackSelector) = remember(slotKey, item.uri) {
        InlineEpisodeSlot.obtain(context, slotKey, item)
    }

    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var shown by remember(player) { mutableStateOf(InlineEpisodeSlot.hostedShown) }
    var buffering by remember(player) { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var ratio by remember(player) { mutableStateOf(InlineEpisodeSlot.hostedRatio) }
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
            InlineEpisodeSlot.expandStartSeconds = posSec
            runCatching { com.torrentviewer.core.History.setPosition(item.uri, 0, posSec) }
        }
        InlineEpisodeSlot.expandedFromInline = true
        InlineEpisodeSlot.pendingReturnItem = item
        InlineEpisodeSlot.pendingReturnKey = slotKey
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
        InlineEpisodeSlot.claim(slotKey)
    }

    // YouTube-style tilt-to-fullscreen using OrientationEventListener (works even though Detail is portrait-locked).
    // Respects the phone's system Auto-rotate setting and debounces 350ms so hand wobble doesn't trigger it.
    val latestPlaying = androidx.compose.runtime.rememberUpdatedState(playing)
    val latestShown = androidx.compose.runtime.rememberUpdatedState(shown)
    val latestExpand = androidx.compose.runtime.rememberUpdatedState(expandToFull)
    val latestOnError = androidx.compose.runtime.rememberUpdatedState(item.onError)
    DisposableEffect(context, slotKey) {
        val mountedAt = System.currentTimeMillis()
        var seenPortrait = false
        var landscapeSince = 0L
        var fired = false
        val listener = object : android.view.OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN || fired) return
                val isPortraitAngle = orientation in 0..35 || orientation in 325..360
                if (isPortraitAngle) {
                    seenPortrait = true
                    landscapeSince = 0L
                    return
                }
                val now = System.currentTimeMillis()
                // Never auto-fullscreen on initial mount or before the user has been in portrait with a rendered frame.
                if (!seenPortrait || !latestShown.value || !latestPlaying.value || now - mountedAt < 1500L) {
                    landscapeSince = 0L
                    return
                }
                val autoRotate = runCatching {
                    android.provider.Settings.System.getInt(
                        context.contentResolver,
                        android.provider.Settings.System.ACCELEROMETER_ROTATION,
                        0,
                    ) != 0
                }.getOrDefault(false)
                if (!autoRotate) {
                    landscapeSince = 0L
                    return
                }
                val isLandAngle = orientation in 65..115 || orientation in 245..295
                if (isLandAngle) {
                    if (landscapeSince == 0L) landscapeSince = now
                    else if (now - landscapeSince >= 700L) {
                        fired = true
                        latestExpand.value()
                    }
                } else {
                    landscapeSince = 0L
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }

    // If a stream stalls before rendering its very first frame, fall through to the next available source.
    LaunchedEffect(player, item.uri) {
        kotlinx.coroutines.delay(18_000L)
        if (InlineEpisodeSlot.activeId == slotKey && !latestShown.value && player.playbackState != Player.STATE_READY) {
            latestOnError.value?.invoke()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    val r = size.width * size.pixelWidthHeightRatio / size.height
                    ratio = r
                    InlineEpisodeSlot.hostedRatio = r
                }
            }

            override fun onRenderedFirstFrame() {
                shown = true
                InlineEpisodeSlot.hostedShown = true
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
                    InlineEpisodeSlot.claim(slotKey)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }

            override fun onPlayerError(error: PlaybackException) {
                if (InlineEpisodeSlot.activeId == slotKey) {
                    latestOnError.value?.invoke()
                }
            }
        }
        // Refresh tracks immediately when re-attaching after scroll-back.
        refreshTracks(player.currentTracks)
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            // Keep ExoPlayer ALIVE if playing while scrolled off-screen; only release + reset to poster if paused.
            // Guard with isCurrent so switching to a fallback candidate never triggers onPausedDispose for the new stream.
            if (!player.playWhenReady && InlineEpisodeSlot.isCurrent(slotKey, item.uri)) {
                InlineEpisodeSlot.releaseIfPaused(slotKey)
                item.onPausedDispose?.invoke()
            }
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

        androidx.compose.runtime.key(player) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                update = { tv -> player.setVideoTextureView(tv) },
                modifier = Modifier
                    .aspectRatio(ratio)
                    .graphicsLayer { scaleX = scale; scaleY = scale },
                onRelease = { player.clearVideoTextureView(it) },
            )
        }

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

        if (!shown && (poster != null || posterFallback != null)) {
            Artwork(poster ?: posterFallback, "", Modifier.fillMaxSize(), fallback = posterFallback)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
        }
        if (!shown || buffering) {
            DancingDots(color = Color.White)
        }
    }
}
