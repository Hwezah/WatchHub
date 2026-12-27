package com.torrentviewer.mobile

import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.grain
import com.composables.icons.lucide.R as L

/**
 * The Browser tab, laid out as the Grabber app's (same owner): a bar with the tabs' count, the address, what the
 * page has to download (green, with a count) and ⋮; the page under it, on the app's frosted background. Downloads
 * go to the app's own downloader (Grabber!/Browser/Video, Audio…) or to the Grabber app, and "Grab this page's video"
 * hands the page to yt-dlp in the Snaptube-style format sheet.
 */
@Composable
fun BrowserScreen(watch: Watch? = null) {
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    var typing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var tabsOpen by remember { mutableStateOf(false) }
    /** "bookmarks" or "history" while that list is open. */
    var places by remember { mutableStateOf<String?>(null) }
    var liveOptions by remember { mutableStateOf<LiveDownload?>(null) }
    var cancellingLive by remember { mutableStateOf<LiveDownload?>(null) }
    var swappingLive by remember { mutableStateOf<LiveDownload?>(null) }
    var finishedOptions by remember { mutableStateOf<Finished?>(null) }
    var deletingFinished by remember { mutableStateOf<Finished?>(null) }
    val playFinished: (Finished) -> Unit = { f ->
        if (canPlayFinished(f) && watch != null) {
            val from = f.imdb?.let { com.torrentviewer.core.Title(it, f.kind ?: "movie", f.label.substringBefore(" · "), poster = f.poster) }
            watch.playFile(f.path, f.label, from, f.poster)
        } else {
            openExternalFile(context, f.file, f.label)
        }
    }
    LaunchedEffect(Unit) { Browser.load() }
    LaunchedEffect(Ink.isDark) { Browser.syncTheme() }
    // A VPN config just taken in from a page: the sheet opens, its VPN switch at the top, the note under the title.
    LaunchedEffect(Browser.vpnAdded) { if (Browser.vpnAdded > 0) menu = true }
    LaunchedEffect(Browser.url, typing, Browser.current) { if (!typing) input = Browser.url }
    val shown = LocalShown.current
    // Back: the page before; on a tab's first page that a link of another tab opened, that tab closes and its opener shows.
    val browserUnlocked = !FilesLock.needed() || FilesLock.shareBypass
    BackHandler(shown && browserUnlocked && (Browser.canBack || Browser.tab.opener != null) && !Browser.fullScreen) { Browser.back() }
    BackHandler(shown && browserUnlocked && Browser.fullScreen) { Browser.exitFull?.invoke() }
    val site = Browser.url.isNotBlank() && Media.looksLikeSite(Browser.url)
    val browserLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(browserLifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val w = Browser.tab.web ?: return@LifecycleEventObserver
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    runCatching {
                        w.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(e){e.pause();});", null)
                        w.onPause()
                    }
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    runCatching { w.onResume() }
                }
                else -> {}
            }
        }
        browserLifecycle.addObserver(observer)
        onDispose { browserLifecycle.removeObserver(observer) }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(Ink.bg).grain()) {
        // Steady top chrome above the page (same clean layout as YouTube's header): the URL pill never overlaps the
        // site's own navbar, and hiding/showing never resizes the WebView or causes scroll flickering.
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE, top = 10.dp, bottom = 8.dp)
                    .height(58.dp).frosted(RoundedCornerShape(50)).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Tabs: a squircle with how many are open.
                Tap({ tabsOpen = true }, Modifier.size(42.dp), RoundedCornerShape(8.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        // Incognito: the mask in place of the count, so it's plain which kind of tab this is.
                        if (Browser.tab.incognito) Lc(L.drawable.lucide_ic_venetian_mask, tint = Ink.accent, size = 28.dp)
                        else Box(Modifier.size(30.dp).border(1.6.dp, Ink.text, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                            Text("${Browser.tabs.size}", style = Type.meta.copy(color = Ink.text, fontWeight = FontWeight.Bold))
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                BareInput(
                    input, { input = it }, "Search or type an address", Modifier.weight(1f).padding(horizontal = 4.dp),
                    keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, onFocus = { typing = it },
                    // Go on the keyboard: a changed address opens it; the same address (or a blank box with a page up)
                    // reloads, so Go always refreshes — and reload revives a dead page rather than leaving it black.
                    onSubmit = {
                        val t = input.trim()
                        if (t.isNotEmpty() && t != Browser.url) Browser.go(t) else Browser.reload()
                        focus.clearFocus()
                    },
                )
                // The clear X, bigger in every box (the owner's choice).
                if (input.isNotEmpty()) Tap({ input = "" }, Modifier.size(width = 32.dp, height = 46.dp), CircleShape) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_x, tint = Ink.text, size = 24.dp) }
                }
                // What this page has that can be downloaded, with a count.
                Tap({ picking = true }, Modifier.size(width = 34.dp, height = 46.dp), CircleShape) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val liveDls by Downloads.live.collectAsState()
                        val isDownloading = liveDls.any { !it.job.paused && (it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING) }
                        val baseTint = if (Browser.found.isNotEmpty() || site) Ink.download else Ink.text
                        AnimatedDownloadIcon(downloading = isDownloading, arrowTint = baseTint, bowlTint = if (isDownloading) Ink.download else baseTint)
                        if (Browser.found.isNotEmpty()) Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 0.dp).size(17.dp).clip(CircleShape).background(Ink.download),
                            contentAlignment = Alignment.Center,
                        ) { Text("${Browser.found.size.coerceAtMost(99)}", style = Type.meta.copy(fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)) }
                    }
                }
                Tap({ menu = true }, Modifier.size(width = 28.dp, height = 46.dp), CircleShape) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_ellipsis_vertical, tint = Ink.text, size = 24.dp) }
                }
            }
            // A thin loading strip flush under the bar: the page's progress in the accent on a faint white track, so
            // there's always a clear sign a page is still coming (the owner's ask). A sliver stays until it's done.
            if (Browser.loading) Box(Modifier.fillMaxWidth().padding(horizontal = EDGE + 14.dp).height(3.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f))) {
                Box(Modifier.fillMaxWidth((Browser.progress / 100f).coerceIn(0.04f, 1f)).height(3.dp).background(Ink.accent))
            }
            // A jump to another site was stopped: say where, with a way through.
            Browser.tab.stopped?.let { to ->
                Row(Modifier.fillMaxWidth().frosted(RoundedCornerShape(0.dp)).padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Stopped a jump to ${android.net.Uri.parse(to).host.orEmpty().removePrefix("www.")}", Modifier.weight(1f), style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Tap({ Browser.openStopped() }, Modifier.height(40.dp), RoundedCornerShape(6.dp)) {
                        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { Text("Open Anyway", style = Type.meta.copy(color = Ink.accent, fontWeight = FontWeight.SemiBold)) }
                    }
                    BarIcon(L.drawable.lucide_ic_x) { Browser.tab.stopped = null }
                }
            }
        }

        // The page occupies the remaining space cleanly beneath the top chrome.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx -> android.widget.FrameLayout(ctx).apply { tag = "page" } },
                update = { frame ->
                    Browser.rebuilt // a crashed page's tab gets its new view here
                    val w = Browser.view(frame.context, Browser.tab)
                    if (w.parent !== frame) {
                        (w.parent as? android.view.ViewGroup)?.removeView(w)
                        frame.removeAllViews()
                        frame.addView(w, android.view.ViewGroup.LayoutParams(-1, -1))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            // Nothing open yet: the bare frosted page and one line; bookmarks live in ⋮ → Bookmarks only (the owner's choice).
            if (Browser.url.isEmpty()) Box(Modifier.fillMaxSize().background(Ink.bg).grain()) {
                EmptyNote(
                    if (Browser.tab.incognito) "Incognito. Pages you visit here aren't kept in history" +
                        if (Browser.trulyPrivate) ", and their cookies and sign-ins are forgotten when you close the last incognito tab." else ". This phone's WebView can't keep sign-ins apart: they're shared with your other tabs."
                    else "Search or type an address above. Videos a page plays show up under the green download mark.",
                    Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                )
            }
            // While a link is entered and no frame has painted yet, show a spinner instead of a silent black rectangle.
            if (Browser.url.isNotEmpty() && !Browser.painted && Browser.failed == null && Browser.loading) {
                Box(Modifier.fillMaxSize().background(Ink.bg), contentAlignment = Alignment.Center) {
                    Spinner(size = 36.dp)
                }
            }
            // The main page failed to load: over the blank WebView, say why with a Try Again — so a dropped connection
            // or a dead site reads as a problem to retry, not a silent white page with the address still in the bar.
            Browser.failed?.let { why ->
                Box(Modifier.fillMaxSize().background(Ink.bg).grain(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Lc(L.drawable.lucide_ic_cloud_off, tint = Ink.muted, size = 34.dp)
                        Text(
                            why, Modifier.padding(top = 14.dp), style = Type.body.copy(color = Ink.text),
                            textAlign = TextAlign.Center,
                        )
                        Tap({ Browser.retry() }, Modifier.padding(top = 18.dp), RoundedCornerShape(10.dp)) {
                            Row(Modifier.frosted(RoundedCornerShape(10.dp)).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Lc(L.drawable.lucide_ic_rotate_cw, tint = Ink.accent, size = 16.dp)
                                Text("  Try Again", style = Type.label.copy(color = Ink.accent, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }
            }
            // Pull-to-refresh: a ring that eases down and fills as the page is drawn down from its top; released past the
            // line it reloads (the owner's ask to bring it back). Driven by [Browser.pullProgress] from the page's own touch,
            // since the WebView takes the touches itself.
            val pull = Browser.pullProgress
            if (pull > 0.02f) Box(
                Modifier.align(Alignment.TopCenter).padding(top = (8 + 26 * pull.coerceAtMost(1.4f)).dp)
                    .size(34.dp).clip(CircleShape).frosted(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    progress = { pull.coerceIn(0.05f, 1f) },
                    modifier = Modifier.size(21.dp), color = Ink.accent, strokeWidth = 2.dp,
                    trackColor = Color.White.copy(alpha = 0.25f),
                )
            }
        }
    }

    // The VPN switch beside the title (the owner's choice), then the page's bookmark mark.
    // A globe heads it in place of the word (the owner's choice), leaving the line to the buttons.
    if (menu) BottomSheet("", { menu = false }, leading = { Lc(L.drawable.lucide_ic_globe, tint = Ink.text, size = 24.dp) }, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Back, forward and reload between the title and the VPN switch (the owner's choice).
            listOf(
                L.drawable.lucide_ic_chevron_left to { Browser.back() },
                L.drawable.lucide_ic_arrow_right to { Browser.forward() },
                L.drawable.lucide_ic_rotate_cw to { Browser.reload() },
            ).forEach { (icon, go) ->
                Tap({ go(); menu = false }, Modifier.size(40.dp), CircleShape) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Lc(icon, tint = Ink.text, size = 21.dp) }
                }
            }
            Spacer(Modifier.width(6.dp))
            VpnSwitch(onNoConfig = { Browser.note = "Add a VPN config first: Settings → VPN" })
            if (Browser.url.isNotEmpty()) {
                val marked = Browser.isBookmarked(Browser.url)
                Tap({ Browser.toggleBookmark(Browser.url, Browser.title) }, Modifier.size(44.dp), CircleShape) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_bookmark, tint = if (marked) Ink.accent else Ink.text, size = 22.dp) }
                }
            }
        }
    }) {
        // The menu's choices as rows, not buttons (the owner's choice); redirect-blocking is a toggle.
        Column(Modifier.padding(bottom = 16.dp)) {
            Browser.note?.let { PathText(it, Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), style = Type.meta.copy(color = Ink.faint)) }
            // In incognito, a new tab is incognito too (the owner's choice).
            SheetAction(if (Browser.tab.incognito) "New Incognito Tab" else "New Tab", { Browser.newTab(incognito = Browser.tab.incognito); menu = false }, icon = if (Browser.tab.incognito) L.drawable.lucide_ic_venetian_mask else L.drawable.lucide_ic_plus)
            SheetAction("Close Tab", { Browser.close(Browser.current); menu = false }, icon = L.drawable.lucide_ic_x)
            SheetAction("Bookmarks", { menu = false; places = "bookmarks" }, icon = L.drawable.lucide_ic_bookmark)
            SheetAction("History", { menu = false; places = "history" }, icon = L.drawable.lucide_ic_history)
            if (Browser.url.isNotBlank()) {
                val here = Browser.siteOf(android.net.Uri.parse(Browser.url).host)
                val allowed = here in Browser.allowJumps
                SheetToggle(
                    "Block redirects on $here", !allowed,
                    { block -> if (block) Browser.allowJumps.remove(here) else Browser.allowJumps.add(here) },
                    icon = L.drawable.lucide_ic_shield, hint = "Stop this site jumping you to another",
                )
            }
        }
    }

    places?.let { which ->
        val list = if (which == "bookmarks") Browser.bookmarks else Browser.history
        BottomSheet(if (which == "bookmarks") "Bookmarks" else "History", { places = null }) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                if (list.isEmpty()) EmptyNote(if (which == "bookmarks") "No bookmarks yet. Open ⋮ on a page and tap the bookmark." else "Pages you visit show up here.")
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    list.toList().forEach { p ->
                        PlaceRow(p, onOpen = { Browser.go(p.url); places = null }) { if (which == "bookmarks") Browser.removeBookmark(p) else Browser.removeVisit(p) }
                    }
                }
                if (which == "history" && list.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Button("Clear History", { Browser.clearHistory() }, Modifier.fillMaxWidth(), icon = L.drawable.lucide_ic_trash_2)
                }
            }
        }
    }

    // The incognito mask on the heading's line, at the far end (the owner's choice): a new incognito tab.
    if (tabsOpen) BottomSheet("Tabs", { tabsOpen = false }, trailing = {
        Tap({ Browser.newTab(incognito = true); tabsOpen = false }, shape = CircleShape) {
            Lc(L.drawable.lucide_ic_venetian_mask, Modifier.padding(8.dp), tint = Ink.text, size = 24.dp)
        }
    }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Browser.tabs.forEachIndexed { i, t ->
                    val on = i == Browser.current
                    Tap({ Browser.select(i); tabsOpen = false }, Modifier.fillMaxWidth(), RoundedCornerShape(8.dp)) {
                        Row(Modifier.background(if (on) Ink.text.copy(alpha = 0.07f) else Color.Transparent).padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Lc(if (t.incognito) L.drawable.lucide_ic_venetian_mask else L.drawable.lucide_ic_globe, tint = if (on) Ink.accent else Ink.muted, size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title.ifBlank { if (t.url.isBlank()) (if (t.incognito) "Incognito Tab" else "New Tab") else t.url }, style = Type.label.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (t.url.isNotBlank()) Text(t.url, style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            BarIcon(L.drawable.lucide_ic_x, size = 24.dp) { Browser.close(i) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // In incognito, a new tab is incognito too (the owner's choice); a normal tab is one tap away in the list.
            val privateTab = Browser.tab.incognito
            Button(if (privateTab) "New Incognito Tab" else "New Tab", { Browser.newTab(incognito = privateTab); tabsOpen = false }, Modifier.fillMaxWidth(), icon = if (privateTab) L.drawable.lucide_ic_venetian_mask else L.drawable.lucide_ic_plus)
        }
    }

    if (picking) BottomSheet("Downloads", { picking = false }) {
        val liveDls by Downloads.live.collectAsState()
        val finishedDls by Downloads.finished.collectAsState()
        val foundList = Browser.found.toList()
        val recentFinished = remember(finishedDls) { finishedDls.sortedByDescending { it.at }.take(20) }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            if (foundList.isEmpty() && liveDls.isEmpty() && recentFinished.isEmpty()) {
                EmptyNote("Nothing downloading or loaded on this page yet.")
            }
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (liveDls.isNotEmpty()) {
                    Text("Active downloads", Modifier.padding(top = 2.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.faint))
                    liveDls.sortedByDescending { !it.job.paused && (it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING) }.forEach { d ->
                        val active = !d.job.paused && (d.state == DlState.DOWNLOADING || d.state == DlState.RESOLVING)
                        val lower = d.job.label.lowercase()
                        val iconRes = when {
                            lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk") -> R.drawable.ic_android_apk
                            lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".flac") || lower.endsWith(".wav") -> L.drawable.lucide_ic_music
                            lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".avi") -> L.drawable.lucide_ic_film
                            else -> L.drawable.lucide_ic_file_text
                        }
                        val pct = (d.ratio * 100f).toInt().coerceIn(0, 100)
                        val meta = buildString {
                            append("$pct%  ·  ${d.state.label}")
                            if (active && d.speed > 0) append("  ·  ${com.torrentviewer.core.bytes(d.speed.toLong())}/s")
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                Lc(iconRes, tint = if (active) Ink.download else Ink.muted, size = if (iconRes == R.drawable.ic_android_apk) 26.dp else 22.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.job.label, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(meta, style = Type.meta.copy(color = if (active) Ink.download else Ink.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Tap(
                                { if (d.job.paused) Downloads.resume(d.job.uri) else Downloads.pause(d.job.uri) },
                                Modifier.size(36.dp),
                                CircleShape,
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Lc(if (d.job.paused) L.drawable.lucide_ic_play else R.drawable.ic_pause_bars, tint = Ink.text, size = 18.dp)
                                }
                            }
                            Tap({ liveOptions = d }, Modifier.size(36.dp), CircleShape) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Lc(L.drawable.lucide_ic_ellipsis_vertical, tint = Ink.muted, size = 19.dp)
                                }
                            }
                        }
                    }
                }
                if (foundList.isNotEmpty()) {
                    Text("On this page", Modifier.padding(top = if (liveDls.isNotEmpty()) 12.dp else 2.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.faint))
                    foundList.forEach { s ->
                        val title = Browser.niceTitle(s.title, Browser.title, s.url)
                        val startDownload = {
                            if (s.kind == "Stream (DASH)") {
                                picking = false
                                Browser.offer(s)
                            } else {
                                Downloads.addWeb(
                                    s.url,
                                    title,
                                    Browser.headersFor(s),
                                    hls = "HLS" in s.kind,
                                    page = s.page.ifBlank { Browser.url },
                                )
                            }
                        }
                        Tap({ picking = false; Browser.offer(s) }, Modifier.fillMaxWidth(), RoundedCornerShape(6.dp)) {
                            Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                    Lc(
                                        when {
                                            "Stream" in s.kind || "HLS" in s.kind || s.kind == "Video" -> L.drawable.lucide_ic_film
                                            s.kind == "Audio" -> L.drawable.lucide_ic_music
                                            s.kind == "Torrent" -> L.drawable.lucide_ic_magnet
                                            else -> L.drawable.lucide_ic_file_text
                                        },
                                        tint = Ink.download, size = 24.dp,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(s.kind, style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                                    Text(s.detail.ifBlank { s.url.substringBefore('?').substringAfterLast('/').ifBlank { s.url } }, style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Tap(startDownload, Modifier.size(38.dp), CircleShape) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Lc(R.drawable.ic_download, tint = Ink.download, size = 21.dp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (recentFinished.isNotEmpty()) {
                    Text("Finished", Modifier.padding(top = if (foundList.isNotEmpty() || liveDls.isNotEmpty()) 12.dp else 2.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.faint))
                    recentFinished.forEach { f ->
                        val iconRes = if (f.imdb != null) L.drawable.lucide_ic_film else downloadIconOf(f.file.name, f.label)
                        val canPlay = canPlayFinished(f)
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                Lc(iconRes, tint = Ink.accent, size = if (iconRes == R.drawable.ic_android_apk) 28.dp else 22.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.label, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${com.torrentviewer.core.bytes(f.size)}  ·  ${com.torrentviewer.core.ago(f.at)}", style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Tap({ picking = false; playFinished(f) }, Modifier.size(36.dp), CircleShape) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Lc(if (canPlay) L.drawable.lucide_ic_play else R.drawable.ic_arrow_up_right, tint = Ink.text, size = if (canPlay) 19.dp else 26.dp)
                                }
                            }
                            Tap({ finishedOptions = f }, Modifier.size(36.dp), CircleShape) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Lc(L.drawable.lucide_ic_ellipsis_vertical, tint = Ink.muted, size = 19.dp)
                                }
                            }
                        }
                    }
                }
            }
            if (Browser.tab.blocked > 0) Text("${Browser.tab.blocked} ads and trackers blocked on this page", Modifier.padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint))
        }
    }

    liveOptions?.let { row ->
        val currentLive by Downloads.live.collectAsState()
        val now = currentLive.find { it.job.uri == row.job.uri } ?: row
        DownloadOptionsSheet(now, onCancel = { liveOptions = null; cancellingLive = now }, onSwap = { liveOptions = null; swappingLive = now }, onDismiss = { liveOptions = null })
    }

    swappingLive?.let { row ->
        Sheet(
            title = "Use a different source for ${row.job.label}?",
            options = listOf(
                Option(true, "Find a different source", "Stops this one, deletes what arrived, and never picks it again", icon = L.drawable.lucide_ic_shuffle, iconTint = Ink.download),
                Option(false, "Keep this one", icon = R.drawable.ic_download),
            ),
            selected = null,
            onPick = {
                if (it) Downloads.differentSource(row.job.uri)
                swappingLive = null
            },
            onDismiss = { swappingLive = null },
        )
    }

    cancellingLive?.let { row ->
        Sheet(
            title = "Stop downloading ${row.job.label}?",
            options = listOf(
                Option(true, "Stop and delete what has arrived", "Files already saved stay on this phone", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
                Option(false, "Keep downloading", icon = R.drawable.ic_download, iconTint = Ink.download),
            ),
            selected = null,
            onPick = {
                if (it) Downloads.cancel(row.job.uri)
                cancellingLive = null
            },
            onDismiss = { cancellingLive = null },
        )
    }

    finishedOptions?.let { f ->
        FinishedOptionsSheet(
            f,
            onPlay = { picking = false; playFinished(f) },
            onDelete = { deletingFinished = f },
            onDismiss = { finishedOptions = null },
        )
    }

    deletingFinished?.let { f ->
        Sheet(
            title = f.label,
            options = listOf(
                Option("share", "Share", "Send the file to another app", icon = L.drawable.lucide_ic_share_2),
                Option("bin", "Move to Bin", "Keep it in the Bin to restore later", icon = L.drawable.lucide_ic_trash_2),
                Option("delete", "Delete permanently", com.torrentviewer.core.bytes(f.size), icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
                Option("keep", "Keep it", icon = L.drawable.lucide_ic_check),
            ),
            selected = null,
            onPick = {
                when (it) {
                    "share" -> shareFile(context, f.file, f.label)
                    "bin" -> { val e = Downloads.toBin(f); UndoHold.start("Moved \"${f.label}\" to the Bin", undo = { Downloads.restoreFromBin(e) }, commit = {}) }
                    "delete" -> { val e = Downloads.toBin(f); UndoHold.start("Deleted \"${f.label}\"", undo = { Downloads.restoreFromBin(e) }, commit = { Downloads.eraseBin(e) }) }
                }
                deletingFinished = null
            },
            onDismiss = { deletingFinished = null },
        )
    }

    Browser.offer?.let { o ->
        if (!o.direct) SaveSheet(o.url, o.title, null, o.headers, onDone = { Browser.offer = null })
        else {
            val grabber = remember { Media.hasGrabber(context) }
            val hls = "HLS" in o.kind
            Sheet(
                title = o.title.take(70),
                options = listOfNotNull(
                    if (o.kind == "Stream (DASH)") null else Option("here", "Download Here", if (hls) "Joined into one video · Grabber!/Browser/Video" else "To Grabber! in this app", icon = R.drawable.ic_download, iconTint = Ink.download),
                    if (o.kind == "Stream (DASH)") null else Option("queue", "Add to Queue", "Line it up — won't start until you say", icon = L.drawable.lucide_ic_list_plus),
                    if (o.kind == "Video" || hls || o.kind == "Stream (DASH)") Option("formats", "More Formats", "MP3, M4A, Opus… or another height", icon = L.drawable.lucide_ic_music) else null,
                    if (grabber) Option("grabber", "Send to Grabber", "The Grabber app downloads it", icon = L.drawable.lucide_ic_external_link) else null,
                    Option("copy", "Copy Link", icon = L.drawable.lucide_ic_copy),
                ),
                selected = null,
                onPick = {
                    when (it) {
                        "here" -> { Downloads.addWeb(o.url, o.title, o.headers, hls, page = o.page); Browser.offer = null }
                        "queue" -> { Downloads.addWeb(o.url, o.title, o.headers, hls, page = o.page, queue = true); Browser.offer = null }
                        "formats" -> Browser.offer = o.copy(direct = false)
                        "grabber" -> { Media.sendToGrabber(context, o.url, o.title); Browser.offer = null }
                        "copy" -> {
                            runCatching {
                                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("link", o.url))
                            }
                            Browser.offer = null
                        }
                    }
                },
                onDismiss = { Browser.offer = null },
            )
        }
    }
    }
}

/** A small icon button in the bar and the lists. */
@Composable
private fun BarIcon(icon: Int, size: androidx.compose.ui.unit.Dp = 20.dp, onClick: () -> Unit) {
    Tap(onClick, Modifier.size(42.dp), CircleShape) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Lc(icon, tint = Ink.text, size = size) }
    }
}

/** A bookmark or a visited page: its title and address; tap to open, ✕ to remove. */
@Composable
private fun PlaceRow(p: Place, onOpen: () -> Unit, onRemove: (() -> Unit)?) {
    Tap(onOpen, Modifier.fillMaxWidth(), RoundedCornerShape(8.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.title, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.url.removePrefix("https://").removePrefix("http://").removePrefix("www."), style = Type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onRemove != null) BarIcon(L.drawable.lucide_ic_x, size = 24.dp, onClick = onRemove)
        }
    }
}


/**
 * Matches `ic_download.xml` (24x24 viewport, stroke 2.0 round caps) with two separately tinted parts:
 * while something is actively downloading, the bowl turns download green and the arrow gently drops
 * down into it; once finished, both smoothly settle back to the default tint and position.
 */
@Composable
private fun AnimatedDownloadIcon(downloading: Boolean, arrowTint: Color, bowlTint: Color, size: androidx.compose.ui.unit.Dp = 24.dp) {
    val bowlColor by androidx.compose.animation.animateColorAsState(bowlTint, androidx.compose.animation.core.tween(280), label = "dlBowl")
    val arrowColor by androidx.compose.animation.animateColorAsState(arrowTint, androidx.compose.animation.core.tween(280), label = "dlArrow")
    val bounce = if (downloading) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "dlBounce")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 2.0f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "dlArrowY",
        ).value
    } else 0f
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
            width = 2.0f * sx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
        val dy = bounce * sy
        // Arrow shaft + head (M12,0.5 L12,13 and M6,8.5 L12,14.5 L18,8.5)
        drawLine(
            color = arrowColor,
            start = androidx.compose.ui.geometry.Offset(12f * sx, 0.5f * sy + dy),
            end = androidx.compose.ui.geometry.Offset(12f * sx, 13f * sy + dy),
            strokeWidth = 2.0f * sx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        val head = androidx.compose.ui.graphics.Path().apply {
            moveTo(6f * sx, 8.5f * sy + dy)
            lineTo(12f * sx, 14.5f * sy + dy)
            lineTo(18f * sx, 8.5f * sy + dy)
        }
        drawPath(head, color = arrowColor, style = stroke)
        // Bowl below (M4,17 Q12,23 20,17)
        val bowl = androidx.compose.ui.graphics.Path().apply {
            moveTo(4f * sx, 17f * sy)
            quadraticBezierTo(12f * sx, 23f * sy, 20f * sx, 17f * sy)
        }
        drawPath(bowl, color = bowlColor, style = stroke)
    }
}
