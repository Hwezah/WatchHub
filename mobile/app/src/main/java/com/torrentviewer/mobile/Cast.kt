package com.torrentviewer.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.common.images.WebImage
import com.composables.icons.lucide.R as L
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Type
import kotlinx.coroutines.launch
import java.io.File

/** The default media receiver: plays a URL, no receiver app of our own. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** Null without Play services — no Cast on this phone, and nothing to show for it. */
fun castContext(context: Context): CastContext? = runCatching {
    @Suppress("DEPRECATION")
    CastContext.getSharedInstance(context)
}.getOrNull()

/**
 * The Cast button. MediaRouter's device chooser is an AppCompat dialog, so the button gets an AppCompat context of its
 * own — [Theme.Watchly.CastButton], which carries mediaRouteTheme so the chooser renders dark and red to match the app.
 */
fun castButton(context: Context): MediaRouteButton =
    MediaRouteButton(ContextThemeWrapper(context, com.torrentviewer.mobile.R.style.Theme_Watchly_CastButton)).also {
        runCatching { CastButtonFactory.setUpMediaRouteButton(context.applicationContext, it) }
    }

private fun mimeOf(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "mkv" -> "video/x-matroska"
    "webm" -> "video/webm"
    "avi" -> "video/x-msvideo"
    else -> "video/mp4"
}

fun castRequest(url: String, name: String, title: String, art: String?, atSeconds: Double): MediaLoadRequestData {
    val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
        putString(MediaMetadata.KEY_TITLE, title)
        art?.let { addImage(WebImage(Uri.parse(it))) }
    }
    val info = MediaInfo.Builder(url).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED).setContentType(mimeOf(name)).setMetadata(meta).build()
    return MediaLoadRequestData.Builder().setMediaInfo(info).setCurrentTime((atSeconds * 1000).toLong()).setAutoplay(true).build()
}

/**
 * Hand what is playing to another app — VLC, MX Player, anything that opens video. A stream
 * is an http address any app on the phone can fetch; a downloaded file goes as content://
 * with a read grant, as Android refuses file:// across apps. Position in VLC's convention.
 */
fun openExternally(context: Context, url: String, name: String, atSeconds: Double): Boolean {
    val local = url.startsWith("file://") || url.startsWith("/")
    val data = if (local) {
        val file = File(Uri.parse(url).path ?: url.removePrefix("file://"))
        runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", file) }.getOrNull() ?: return false
    } else {
        Uri.parse(url)
    }
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(data, mimeOf(name))
        putExtra("title", name)
        if (atSeconds > 0) {
            putExtra("position", (atSeconds * 1000).toLong())
            putExtra("from_start", false)
        }
        if (local) {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The chooser is a second intent; the grant travels with the clip.
            clipData = android.content.ClipData.newRawUri(name, data)
        }
    }
    val chooser = Intent.createChooser(view, "Play with").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (local) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { context.startActivity(chooser) }.isSuccess
}

/**
 * Whether an app other than WatchHub can open [url] as video. The chooser shows even with no player, so "Play in
 * another app" checks this first and keeps the stream in WatchHub's own player when the phone has no other one.
 */
fun hasOtherPlayer(context: Context, url: String, name: String): Boolean = runCatching {
    val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mimeOf(name))
    context.packageManager.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        .any { it.activityInfo.packageName != context.packageName }
}.getOrDefault(false)

/** What [CastControl] hands the TV, or a note to show when there is nothing castable. */
sealed interface CastResult
data class CastTarget(val url: String, val name: String, val title: String, val art: String?, val atSeconds: Double) : CastResult
data class CastNote(val text: String) : CastResult

/**
 * The cast icon on a title page (the owner's ask): tapping it opens the device chooser when nothing is connected and,
 * as soon as a receiver is connected, runs [resolve] — the same resolve-then-pick the big Play uses, at the viewer's
 * streaming resolution — and hands that URL to the TV. A session already connected casts at once. The default media
 * receiver fetches the URL itself, so the pick must be a direct link ([playLine] already rules out torrents, whose
 * loopback server isn't reachable off the phone); a torrent-only title comes back as a [CastNote] instead.
 *
 * Renders nothing when the phone has no Cast (no Play services). [label] gives the actions-row tile its caption; the
 * top-banner passes null for a bare icon.
 */
@Composable
fun CastControl(
    resolve: suspend () -> CastResult,
    onNote: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    size: Dp = 22.dp,
    tint: Color = Ink.text,
) {
    val context = LocalContext.current
    val cast = remember { castContext(context) } ?: return
    val scope = rememberCoroutineScope()
    var connected by remember { mutableStateOf(cast.sessionManager.currentCastSession?.isConnected == true) }
    // Set when the viewer taps to cast before a device is connected: load the moment one connects, then clear.
    var arming by remember { mutableStateOf(false) }
    // A real MediaRouteButton, kept off-screen, so our styled tile can open the system's device chooser.
    val chooser = remember { castButton(context) }

    fun loadNow() = scope.launch {
        val client = cast.sessionManager.currentCastSession?.takeIf { it.isConnected }?.remoteMediaClient
        if (client == null) { onNote("Lost the connection to the Cast device."); return@launch }
        when (val r = resolve()) {
            is CastTarget -> client.load(castRequest(r.url, r.name, r.title, r.art, r.atSeconds))
            is CastNote -> onNote(r.text)
        }
    }

    DisposableEffect(cast) {
        val listener = object : SessionManagerListener<CastSession> {
            override fun onSessionStarted(session: CastSession, sessionId: String) {
                connected = true
                if (arming) { arming = false; loadNow() }
            }
            override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) { connected = true }
            override fun onSessionEnded(session: CastSession, error: Int) { connected = false }
            override fun onSessionSuspended(session: CastSession, reason: Int) { connected = false }
            override fun onSessionStarting(session: CastSession) {}
            override fun onSessionStartFailed(session: CastSession, error: Int) { arming = false }
            override fun onSessionEnding(session: CastSession) {}
            override fun onSessionResuming(session: CastSession, sessionId: String) {}
            override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        }
        cast.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
        onDispose { cast.sessionManager.removeSessionManagerListener(listener, CastSession::class.java); arming = false }
    }

    val onClick: () -> Unit = {
        if (connected) loadNow()
        else { arming = true; chooser.performClick() }
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        // The chooser lives in the tree so performClick can raise its dialog, but it never shows itself.
        AndroidView({ chooser }, Modifier.size(1.dp).alpha(0f))
        if (label != null) Tap(onClick) {
            Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_cast, tint = tint, size = size) }
                Text(label, Modifier.padding(top = 4.dp), style = Type.meta.copy(fontSize = 12.sp, color = Ink.muted, fontWeight = FontWeight.Medium), maxLines = 1)
            }
        } else Tap(onClick) { Box(Modifier.padding(6.dp)) { Lc(L.drawable.lucide_ic_cast, tint = tint, size = size) } }
    }
}
