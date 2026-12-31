package com.torrentviewer.mobile

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Type
import com.composables.icons.lucide.R as L

/** The frame a trailer plays in. */
private const val FRAME = 16f / 9f

/**
 * How far a video of aspect ratio [r] must be scaled to fill the 16:9 frame edge to edge — cropping the bars off a
 * trailer that isn't 16:9 (scope 2.39, or a 4:3 pillar-boxed one), at the cost of its far sides. Capped so a very odd
 * ratio can't zoom the picture to nothing.
 */
private fun coverScale(r: Float): Float = (if (r.isFinite() && r in 0.2f..6f) (if (r > FRAME) r / FRAME else FRAME / r) else 1f).coerceIn(1f, 1.7f)

/** A way to fit the picture in the frame: [fill] crops the bars off from the real aspect ratio, [mult] zooms further. */
private data class Zoom(val label: String, val mult: Float, val fill: Boolean)

/**
 * No black bars by default: "Fill" crops a non-16:9 trailer to the frame, worked out from its own aspect ratio. "Fit"
 * shows it as published (any bars with it); "Zoom" crops in further, for bars burned into a 16:9 master's own picture.
 */
private val ZOOMS = listOf(Zoom("Fill", 1f, true), Zoom("Fit", 1f, false), Zoom("Zoom", 1.22f, true))


/**
 * A trailer played here rather than in YouTube: a card floating a few dp off the screen's edges with a
 * thin frame around the video, a zoom for bars baked into the picture, and full screen — sideways, the
 * bars of the system hidden — without reloading the video. The card lives in its own window, so full
 * screen covers the tab bar too.
 */
@Composable
fun TrailerSheet(youtubeId: String, title: String, onDismiss: () -> Unit) {
    var full by remember { mutableStateOf(false) }
    var zoom by remember { mutableIntStateOf(0) }
    val activity = LocalActivity.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // A phone: a sheet on the bottom edge. A tablet or wider: a card in the middle.
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        // Full screen: sideways, and the status and navigation bars out of the way.
        DisposableEffect(full) {
            activity?.requestedOrientation = if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            window?.let { w ->
                val c = WindowInsetsControllerCompat(w, w.decorView)
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (full) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(w, false)
            }
            onDispose { }
        }
        DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT } }
        BackHandler { if (full) full = false else onDismiss() }

        // The same frosted glass the bottom nav can use (Settings → Appearance → Glass): the panel blurs the page behind
        // it when glass is on, else it is the plain surface (the owner's ask).
        val navHaze = LocalNavHaze.current
        val glassMod: Modifier = if (navHaze != null) Modifier.hazeEffect(
            navHaze,
            HazeStyle(
                backgroundColor = Ink.bg,
                tint = HazeTint(Ink.surface.copy(alpha = if (Ink.isDark) 0.80f else 0.55f)),
                blurRadius = 26.dp, noiseFactor = 0.06f,
                fallbackTint = HazeTint(Ink.surface.copy(alpha = if (Ink.isDark) 0.97f else 0.92f)),
            ),
        ) else Modifier.background(Ink.surface)

        Box(
            Modifier.fillMaxSize()
                .background(if (full) Color.Black else Color.Black.copy(alpha = 0.55f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { if (!full) onDismiss() },
            contentAlignment = if (full || wide) Alignment.Center else Alignment.BottomCenter,
        ) {
            Column(
                when {
                    full -> Modifier.fillMaxSize()
                    // Tablet: centred, rounded all round, a little off the edges.
                    wide -> Modifier.padding(24.dp).widthIn(max = 760.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(17.dp)).then(glassMod)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {}
                        .padding(8.dp)
                    // Phone: flush with the bottom edge, top corners rounded; thin padding inside, kept above the gesture bar.
                    else -> Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 17.dp, topEnd = 17.dp)).then(glassMod)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {}
                        .navigationBarsPadding()
                        .padding(8.dp)
                },
            ) {
                if (!full) Row(Modifier.padding(start = 10.dp, bottom = 8.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Trailer", style = Type.title.copy(fontWeight = FontWeight.Bold))
                        Text(title, style = Type.meta.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // For the few trailers whose owner allows YouTube only.
                    Round(L.drawable.lucide_ic_external_link) {
                        runCatching {
                            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$youtubeId")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    Round(L.drawable.lucide_ic_zoom_in) { zoom = (zoom + 1) % ZOOMS.size }
                    Round(L.drawable.lucide_ic_maximize) { full = true }
                    Round(L.drawable.lucide_ic_x, onClick = onDismiss)
                }
                // The same view in both layouts, so going full screen doesn't restart the video. Black from the first
                // frame: the picture's space is there, spinner in it, while the trailer is found.
                Box(
                    (if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))).background(Color.Black),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    TrailerPlayer(youtubeId, ZOOMS[zoom])
                    if (full) Row(Modifier.padding(12.dp)) {
                        Round(L.drawable.lucide_ic_zoom_in, dark = true) { zoom = (zoom + 1) % ZOOMS.size }
                        Round(L.drawable.lucide_ic_minimize, dark = true) { full = false }
                    }
                }
                if (!full && zoom != 0) Text(
                    "Zoom: ${ZOOMS[zoom].label}", Modifier.padding(start = 10.dp, top = 6.dp),
                    style = Type.meta.copy(color = Ink.faint),
                )
            }
        }
    }
}

@Composable
private fun Round(icon: Int, dark: Boolean = false, onClick: () -> Unit) {
    Tap(onClick, Modifier.padding(start = 4.dp), CircleShape) {
        Box(Modifier.background(if (dark) Color.Black.copy(alpha = 0.45f) else Color.Transparent, CircleShape).padding(9.dp)) {
            Lc(icon, tint = if (dark) Color.White else Ink.text, size = 22.dp)
        }
    }
}

/**
 * The zoom, as a style on the embed's own <video>: scaled from its centre inside the player, which clips it.
 * Re-applied whenever the page (re)loads, since the player builds its video element late.
 */
private fun zoomScript(z: Zoom) = """
(function(mult,fill){
var d=document;window.__whZoom={mult:mult,fill:fill};
function apply(){
var z=window.__whZoom||{mult:1,fill:true};
var s=d.getElementById('wh-zoom');if(!s){s=d.createElement('style');s.id='wh-zoom';(d.head||d.documentElement).appendChild(s);}
var v=d.querySelector('video');var cover=1;
if(z.fill&&v&&v.videoWidth&&v.videoHeight){var r=v.videoWidth/v.videoHeight;var f=16/9;cover=r>f?(r/f):(f/r);if(cover>1.7)cover=1.7;if(cover<1)cover=1;}
var zz=(z.mult*cover);
s.textContent='html,body{background:#000!important;margin:0!important;overflow:hidden!important}'+
'video{transform:scale('+zz+')!important;transform-origin:center center!important;transition:transform .25s ease}'+
'.ytp-chrome-top,.ytp-watermark,.ytp-youtube-button,.ytp-impression-link,.ytp-pause-overlay,.ytp-share-button,.ytp-watch-later-button,'+
'.ytp-cards-button,.ytp-cards-teaser,.ytp-ce-element,.ytp-endscreen-content,.ytp-fullscreen-button,.ytp-overflow-button,.ytp-subtitles-button,'+
'.ytp-remote-button,.ytp-size-button,.ytp-miniplayer-button,.ytp-paid-content-overlay,.ytp-title,.ytp-show-cards-title{display:none!important}';}
if(!window.__whZoomTick){window.__whZoomTick=setInterval(apply,500);}apply();})(${z.mult}, ${z.fill});
""".trimIndent()

/**
 * Everything YouTube draws over the picture — title, channel, its logo, share, settings, suggested videos, its own
 * bar — made invisible and untouchable, whatever it is called this month: every element that isn't the <video> or
 * one of its ancestors. Class names change with each redesign of the embed; the page's shape doesn't. Kept up as
 * the player adds things later. The app draws its own play/pause and scrubber instead ([TrailerControls]).
 */
private const val CLEAN_SCRIPT = """
(function(){if(window.__whClean)return;window.__whClean=1;
function clean(){var v=document.querySelector('video');if(!v)return;v.controls=false;var n=v;
while(n&&n!==document.documentElement){var p=n.parentElement;if(!p)break;
for(var i=0;i<p.children.length;i++){var c=p.children[i];if(c!==n&&c.tagName!=='SCRIPT'&&c.tagName!=='STYLE'&&c.tagName!=='HEAD'){
c.style.setProperty('opacity','0','important');c.style.setProperty('pointer-events','none','important');}}n=p;}}
clean();new MutationObserver(clean).observe(document.documentElement,{childList:true,subtree:true});setInterval(clean,700);})();
"""

/** Where the video is, for the app's own bar: "[seconds, length, paused]", or null before there is a video. */
private const val STATE_SCRIPT = "(function(){var v=document.querySelector('video');return v?JSON.stringify([v.currentTime||0,v.duration||0,v.paused]):null;})()"

/**
 * Play or pause. A video YouTube hasn't started yet (autoplay refused) has nothing to play: its own start
 * button is pressed for it — hidden, but still there.
 */
private const val TOGGLE_SCRIPT = """
(function(){var v=document.querySelector('video');if(!v)return;
if(v.readyState===0||!v.currentSrc){var b=document.querySelector('.ytp-large-play-button,.ytp-cued-thumbnail-overlay,[aria-label*="Play"],[aria-label*="play"]');if(b){b.click();return;}}
if(v.paused)v.play();else v.pause();})();
"""

internal fun clock(seconds: Float): String = seconds.toInt().let { if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60) }

/** What the controls drive: the app's own player, or YouTube's page as the fallback. */
internal interface TrailerPlayback {
    /** Where it is, handed to [onState] as (seconds, length, paused); a page answers later. */
    fun poll(onState: (Float, Float, Boolean) -> Unit)
    fun toggle()
    fun seek(seconds: Float)
}

/** YouTube's embed page driven by script. */
private class WebPlayback(private val web: WebView) : TrailerPlayback {
    override fun poll(onState: (Float, Float, Boolean) -> Unit) = web.evaluateJavascript(STATE_SCRIPT) { raw ->
        // evaluateJavascript hands a JSON string of the script's result: a quoted "[..]" here.
        runCatching { org.json.JSONArray(org.json.JSONTokener(raw).nextValue() as String) }.getOrNull()?.let {
            onState(it.optDouble(0).toFloat(), it.optDouble(1).toFloat().takeIf { d -> d.isFinite() } ?: 0f, it.optBoolean(2))
        }
    }

    override fun toggle() = web.evaluateJavascript(TOGGLE_SCRIPT, null)
    override fun seek(seconds: Float) = web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.currentTime=$seconds;})()", null)
}

/** The app's own player. */
internal class ExoPlayback(private val player: androidx.media3.exoplayer.ExoPlayer) : TrailerPlayback {
    override fun poll(onState: (Float, Float, Boolean) -> Unit) {
        val length = player.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: 0L
        onState(player.currentPosition / 1000f, length / 1000f, !player.playWhenReady)
    }

    override fun toggle() {
        // At its end: from the start again.
        if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
            player.seekTo(0)
            player.playWhenReady = true
        } else player.playWhenReady = !player.playWhenReady
    }

    override fun seek(seconds: Float) = player.seekTo((seconds * 1000).toLong())
}

/**
 * The trailer, in the app's own player ([Trailers]: YouTube's streams read on the phone, as Nuvio plays them) — each
 * of its ways tried in turn if one won't play — and YouTube's embed page only when none will.
 */
@Composable
private fun TrailerPlayer(id: String, zoom: Zoom) {
    var ways by remember(id) { mutableStateOf<List<TrailerStream>?>(null) }
    var web by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        val found = runCatching { Trailers.streams(id) }
            .onFailure { android.util.Log.w("trailer", "streams for $id: ${it.message}") }.getOrDefault(emptyList())
        if (found.isEmpty()) web = true else ways = found
    }
    val found = ways
    when {
        web -> YouTubeView(id, zoom)
        found == null -> Waiting(id)
        else -> NativeTrailer(found, zoom) { web = true }
    }
}

/** A spinner while the trailer is found; after a while, a way out. */
@Composable
private fun Waiting(id: String) {
    var slow by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        kotlinx.coroutines.delay(10_000)
        slow = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            com.torrentviewer.core.Spinner(size = 36.dp)
            if (slow) Text(
                "Taking long — the ↗ button above opens it in YouTube", Modifier.padding(top = 12.dp, start = 24.dp, end = 24.dp),
                style = Type.meta.copy(color = Color.White.copy(alpha = 0.7f), textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            )
        }
    }
}

/**
 * [ways] played by Media3, the first that plays kept; [onGiveUp] when none will. The picture keeps its own shape
 * inside the frame, scaled by [zoom] from its centre and clipped.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun NativeTrailer(ways: List<TrailerStream>, zoom: Zoom, onGiveUp: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val player = remember {
        androidx.media3.exoplayer.ExoPlayer.Builder(ctx)
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(10_000, 30_000, 500, 1_200)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .build().apply {
            // A phone-sized picture: YouTube's stream offers 1080p and more, at twice the data and more.
            trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 720).build()
        }
    }
    var which by remember { mutableIntStateOf(0) }
    var ratio by remember { mutableStateOf(16f / 9f) }
    var playing by remember { mutableStateOf(false) }
    val giveUp = androidx.compose.runtime.rememberUpdatedState(onGiveUp)
    LaunchedEffect(which) {
        val way = ways.getOrNull(which) ?: return@LaunchedEffect giveUp.value()
        fun source(url: String) = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setUserAgent(Trailers.userAgent(url)).setAllowCrossProtocolRedirects(true).let { http ->
                val item = androidx.media3.common.MediaItem.fromUri(url)
                if (way.hls) androidx.media3.exoplayer.hls.HlsMediaSource.Factory(http).createMediaSource(item)
                else androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(http).createMediaSource(item)
            }
        val video = source(way.video)
        // A picture-only stream and its sound, played as one.
        player.setMediaSource(way.audio?.let { androidx.media3.exoplayer.source.MergingMediaSource(video, source(it)) } ?: video)
        player.prepare()
        player.playWhenReady = true
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.w("trailer", "way ${which + 1} of ${ways.size}: ${error.errorCodeName}")
                which++
            }

            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onRenderedFirstFrame() {
                playing = true
            }
        }
        player.addListener(listener)
        val lifeObs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE || event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                player.playWhenReady = false
            }
        }
        lifecycle.addObserver(lifeObs)
        onDispose {
            lifecycle.removeObserver(lifeObs)
            player.removeListener(listener)
            player.release()
        }
    }
    // Fill the frame with no bars by default: the picture keeps its own shape, scaled from its centre until the shorter
    // side reaches the frame's edge (the bars cropped), then clipped. "Fit" turns that off to show it as published.
    val scale = if (zoom.fill) coverScale(ratio) * zoom.mult else zoom.mult
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c -> android.view.TextureView(c).also { player.setVideoTextureView(it) } },
            modifier = Modifier.aspectRatio(ratio).graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        )
        if (playing) TrailerControls(remember(player) { ExoPlayback(player) })
        else com.torrentviewer.core.Spinner(size = 36.dp)
    }
}

/**
 * The app's own controls over the trailer: a tap on the picture shows them and plays or pauses; a thin bar to
 * scrub, with the time. Gone again a few seconds into playing.
 */
/** Source descriptor for seek-bar preview frame extraction. */
data class SeekFrameSource(
    val uri: String,
    val isLocal: Boolean,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Lightweight, cached frame extractor using Android's MediaMetadataRetriever.
 * Works best on local files and progressive HTTP streams; safely returns null for HLS/unsupported sources.
 */
internal class SeekFrameLoader(
    private val source: SeekFrameSource,
    private val targetWidth: Int,
    private val targetHeight: Int,
) {
    private val retriever = MediaMetadataRetriever()
    private var prepared = false
    private var failed = false
    private val cache = LinkedHashMap<Int, Bitmap?>(24, 0.75f, true)

    @Synchronized
    private fun ensurePrepared(): Boolean {
        if (prepared) return true
        if (failed) return false
        return runCatching {
            val cleanUri = source.uri.trim()
            if (cleanUri.isEmpty() || cleanUri.contains(".m3u8", ignoreCase = true) || cleanUri.contains(".mpd", ignoreCase = true)) {
                failed = true
                return false
            }
            if (source.isLocal) {
                val path = if (cleanUri.startsWith("file://")) android.net.Uri.parse(cleanUri).path ?: cleanUri else cleanUri
                retriever.setDataSource(path)
            } else {
                val hdrs = LinkedHashMap<String, String>(source.headers)
                if (hdrs.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    hdrs["User-Agent"] = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
                }
                retriever.setDataSource(cleanUri, hdrs)
            }
            prepared = true
            true
        }.getOrElse { err ->
            android.util.Log.w("SeekThumb", "setDataSource failed for ${source.uri.take(80)}: ${err.message}")
            failed = true
            false
        }
    }

    suspend fun frameAt(seconds: Float): Bitmap? = withContext(Dispatchers.IO) {
        val bucket = (seconds.coerceAtLeast(0f) / 2f).toInt()
        synchronized(cache) {
            if (cache.containsKey(bucket)) return@withContext cache[bucket]
        }
        if (!ensurePrepared()) return@withContext null
        val timeUs = (bucket * 2L) * 1_000_000L
        fun grab(option: Int): Bitmap? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, option, targetWidth, targetHeight)
            } else {
                retriever.getFrameAtTime(timeUs, option)?.let { bm ->
                    Bitmap.createScaledBitmap(bm, targetWidth, targetHeight, true)
                }
            }
        }.getOrNull()
        val raw = grab(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: grab(MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)
        synchronized(cache) {
            cache[bucket] = raw
            if (cache.size > 32) {
                val first = cache.keys.firstOrNull()
                if (first != null) cache.remove(first)
            }
        }
        raw
    }

    fun release() {
        runCatching { retriever.release() }
    }
}

@Composable
internal fun rememberSeekFrameLoader(source: SeekFrameSource?, widthDp: Dp, heightDp: Dp): SeekFrameLoader? {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val wPx = with(density) { widthDp.roundToPx() }.coerceAtLeast(64)
    val hPx = with(density) { heightDp.roundToPx() }.coerceAtLeast(36)
    val loader = remember(source?.uri, source?.isLocal, wPx, hPx) {
        source?.let { SeekFrameLoader(it, wPx, hPx) }
    }
    DisposableEffect(loader) {
        onDispose { loader?.release() }
    }
    return loader
}

@Composable
internal fun SeekThumbnailCard(
    bitmap: Bitmap?,
    label: String,
    thumbWidth: Dp,
    thumbHeight: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (bitmap != null) {
            Box(
                Modifier
                    .width(thumbWidth)
                    .height(thumbHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black)
                    .border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(6.dp)),
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            label,
            Modifier
                .padding(top = if (bitmap != null) 4.dp else 0.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.78f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            style = Type.meta.copy(color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
        )
    }
}

@Composable
internal fun TrailerControls(
    playback: TrailerPlayback?,
    keepVisible: Boolean = false,
    onVisibilityChanged: ((Boolean) -> Unit)? = null,
    frameSource: SeekFrameSource? = null,
) {
    var at by remember { mutableStateOf(0f) }
    var length by remember { mutableStateOf(0f) }
    var paused by remember { mutableStateOf(false) }
    /** While a finger is on the bar: where it is, so the thumb doesn't jump back to the video's own time. */
    var dragging by remember { mutableStateOf<Float?>(null) }
    /** Guard so asynchronous ExoPlayer seeks don't snap back to the old position on the next 300ms poll. */
    var seekGuardUntil by remember { mutableLongStateOf(0L) }
    var shownAt by remember { mutableStateOf(0L) }
    var visible by remember { mutableStateOf(false) }
    // A brief seek flash after a double tap: -1 rewound, +1 jumped ahead; cleared after a moment.
    var seekFlash by remember { mutableStateOf(0) }
    val thumbW = 96.dp
    val thumbH = 54.dp
    val frameLoader = rememberSeekFrameLoader(frameSource, thumbW, thumbH)
    var previewBitmap by remember(frameLoader) { mutableStateOf<Bitmap?>(null) }

    val latestDrag = rememberUpdatedState(dragging)
    val isDragging = dragging != null
    LaunchedEffect(isDragging, frameLoader) {
        if (!isDragging || frameLoader == null) {
            previewBitmap = null
            return@LaunchedEffect
        }
        var lastBucket = -1
        while (true) {
            val target = latestDrag.value ?: break
            val bucket = (target.coerceAtLeast(0f) / 2f).toInt()
            if (bucket != lastBucket) {
                lastBucket = bucket
                val bm = frameLoader.frameAt(target)
                if (bm != null) previewBitmap = bm
            }
            kotlinx.coroutines.delay(140)
        }
    }

    LaunchedEffect(playback) {
        while (true) {
            playback?.poll { now, total, stopped ->
                if (dragging == null && System.currentTimeMillis() > seekGuardUntil) {
                    at = now
                }
                if (total > 0f) length = total
                paused = stopped
            }
            val nextVis = keepVisible || paused || dragging != null || System.currentTimeMillis() - shownAt < 3000
            if (nextVis != visible) {
                visible = nextVis
                onVisibilityChanged?.invoke(nextVis)
            }
            kotlinx.coroutines.delay(300)
        }
    }
    LaunchedEffect(seekFlash) { if (seekFlash != 0) { kotlinx.coroutines.delay(500); seekFlash = 0 } }
    // Current time read live inside the gesture, so a double tap seeks from where the video is now.
    val liveAt = rememberUpdatedState(dragging ?: at)
    val liveLength = rememberUpdatedState(length)
    Box(
        Modifier.fillMaxSize().pointerInput(playback) {
            detectTapGestures(
                onDoubleTap = { o ->
                    // Left third rewinds 10s, right third jumps 10s ahead, the middle plays or pauses — as the big player.
                    val third = size.width / 3f
                    when {
                        liveLength.value <= 0f -> playback?.toggle()
                        o.x < third -> {
                            val to = (liveAt.value - 10f).coerceAtLeast(0f)
                            playback?.seek(to)
                            at = to
                            seekGuardUntil = System.currentTimeMillis() + 1500L
                            seekFlash = -1
                        }
                        o.x > third * 2 -> {
                            val to = (liveAt.value + 10f).coerceAtMost(liveLength.value)
                            playback?.seek(to)
                            at = to
                            seekGuardUntil = System.currentTimeMillis() + 1500L
                            seekFlash = 1
                        }
                        else -> playback?.toggle()
                    }
                    shownAt = System.currentTimeMillis()
                    if (!visible) { visible = true; onVisibilityChanged?.invoke(true) }
                },
                onTap = {
                    // Hidden: the first tap only shows them. Shown: it plays or pauses.
                    if (visible) playback?.toggle()
                    shownAt = System.currentTimeMillis()
                    if (!visible) { visible = true; onVisibilityChanged?.invoke(true) }
                },
            )
        },
    ) {
        if (seekFlash != 0) Box(
            Modifier.align(if (seekFlash < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 40.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(14.dp),
        ) {
            Lc(if (seekFlash < 0) L.drawable.lucide_ic_rewind else L.drawable.lucide_ic_fast_forward, tint = Color.White, size = 26.dp)
        }
        if (visible && length > 0f) {
            if (dragging == null) {
                Box(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(14.dp)) {
                    Lc(if (paused) L.drawable.lucide_ic_play else R.drawable.ic_pause_bars, tint = Color.White, size = 28.dp)
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(clock(dragging ?: at), style = Type.meta.copy(color = Color.White))
                ThinBar(
                    value = (dragging ?: at).coerceIn(0f, length),
                    length = length,
                    scrubbing = dragging != null,
                    previewBitmap = previewBitmap,
                    thumbWidth = thumbW,
                    thumbHeight = thumbH,
                    onDrag = {
                        dragging = it
                        shownAt = System.currentTimeMillis()
                    },
                    onDone = { to ->
                        playback?.seek(to)
                        at = to
                        seekGuardUntil = System.currentTimeMillis() + 1500L
                        dragging = null
                        shownAt = System.currentTimeMillis()
                    },
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                Text(clock(length), style = Type.meta.copy(color = Color.White))
            }
        }
    }
}

/**
 * The trailer / inline scrubber: a thin line, red as far as it has played, with a short upright line where it is.
 * Uses a single awaitEachGesture so taps and drags never compete or leak through to the parent play/pause handler.
 */
@Composable
private fun ThinBar(
    value: Float,
    length: Float,
    scrubbing: Boolean,
    previewBitmap: Bitmap?,
    thumbWidth: Dp,
    thumbHeight: Dp,
    onDrag: (Float) -> Unit,
    onDone: (Float) -> Unit,
    modifier: Modifier,
) {
    val latestLength = rememberUpdatedState(length)
    val latestOnDrag = rememberUpdatedState(onDrag)
    val latestOnDone = rememberUpdatedState(onDone)
    fun at(x: Float, width: Int) = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f) * latestLength.value
    BoxWithConstraints(modifier.height(28.dp), contentAlignment = Alignment.CenterStart) {
        val barWidth = maxWidth
        val frac = if (length > 0f) (value / length).coerceIn(0f, 1f) else 0f
        androidx.compose.foundation.Canvas(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var last = at(down.position.x, size.width)
                        latestOnDrag.value(last)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            last = at(change.position.x, size.width)
                            latestOnDrag.value(last)
                        }
                        latestOnDone.value(last)
                    }
                },
        ) {
            val y = size.height / 2
            val line = 3.dp.toPx()
            val x = size.width * frac
            drawLine(Color.White.copy(alpha = 0.3f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), line)
            drawLine(Ink.accent, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(x, y), line)
            val half = 8.dp.toPx()
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(x, y - half), androidx.compose.ui.geometry.Offset(x, y + half), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        }
        if (scrubbing) {
            val cardW = thumbWidth
            val targetX = (barWidth * frac - cardW / 2).coerceIn(0.dp, (barWidth - cardW).coerceAtLeast(0.dp))
            SeekThumbnailCard(
                bitmap = previewBitmap,
                label = clock(value),
                thumbWidth = thumbWidth,
                thumbHeight = thumbHeight,
                modifier = Modifier.align(Alignment.BottomStart).offset(x = targetX, y = -(32.dp)).wrapContentHeight(Alignment.Bottom, unbounded = true),
            )
        }
    }
}

/**
 * YouTube's embed page, opened directly — not inside an iframe of a made-up youtube.com page, which YouTube
 * now refuses ("Error 152/153"): it wants every embed to name the app it plays in, so the request carries
 * this app's identity (https://<package>) as Referer and origin, as YouTube's rules for apps ask.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeView(id: String, zoom: Zoom) {
    var web by remember { mutableStateOf<WebView?>(null) }
    /** The player's page has arrived: until then a spinner, and after a while a way out. */
    var loaded by remember(id) { mutableStateOf(false) }
    var slow by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        kotlinx.coroutines.delay(10_000)
        slow = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val current = androidx.compose.runtime.rememberUpdatedState(zoom)
    AndroidView(
        factory = { ctx ->
            val origin = "https://${ctx.packageName}"
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(AndroidColor.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                webChromeClient = WebChromeClient()
                // The page engine lost (Android ending it for memory, the Browser ending a hung page): the sheet stays, with
                // the way out to YouTube, instead of the whole app closing.
                webViewClient = object : SurvivingClient({ web = null; loaded = false; slow = true }) {
                    // As soon as the page starts drawing, YouTube's extra buttons are hidden; again when it has finished.
                    override fun onPageCommitVisible(view: WebView, url: String?) {
                        view.evaluateJavascript(zoomScript(current.value), null)
                        view.evaluateJavascript(CLEAN_SCRIPT, null)
                        loaded = true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        view.evaluateJavascript(zoomScript(current.value), null)
                        view.evaluateJavascript(CLEAN_SCRIPT, null)
                        loaded = true
                    }
                }
                val url = "https://www.youtube.com/embed/$id?autoplay=1&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&fs=0&cc_load_policy=0&disablekb=1" +
                    "&origin=${java.net.URLEncoder.encode(origin, "UTF-8")}&widget_referrer=${java.net.URLEncoder.encode(origin, "UTF-8")}"
                loadUrl(url, mapOf("Referer" to "$origin/"))
                web = this
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
    // Over the page: the taps are the app's, never YouTube's (its links out, its menus).
    if (loaded) TrailerControls(remember(web) { web?.let(::WebPlayback) })
    if (!loaded) Column(horizontalAlignment = Alignment.CenterHorizontally) {
        com.torrentviewer.core.Spinner(size = 36.dp)
        if (slow) Text(
            "Taking long — the ↗ button above opens it in YouTube", Modifier.padding(top = 12.dp, start = 24.dp, end = 24.dp),
            style = Type.meta.copy(color = Color.White.copy(alpha = 0.7f), textAlign = androidx.compose.ui.text.style.TextAlign.Center),
        )
    }
    }
    // A new zoom scales the playing video in place, rather than reloading it.
    LaunchedEffect(zoom) { web?.evaluateJavascript(zoomScript(zoom), null) }
    DisposableEffect(Unit) {
        onDispose {
            web?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
        }
    }
}
