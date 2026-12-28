package com.torrentviewer.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import com.torrentviewer.core.grain
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Hit
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.ProgressLine
import com.torrentviewer.core.Title
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.ago
import com.torrentviewer.core.bytes
import com.torrentviewer.core.absoluteNumber
import com.torrentviewer.core.episodeTag
import com.torrentviewer.core.left
import com.torrentviewer.core.pickTag
import com.torrentviewer.core.parseEpisode
import com.torrentviewer.core.speed
import com.composables.icons.lucide.R as L

/**
 * A release to keep, labelled the way History labels a stream of it.
 *
 * A whole season (or series) pack picked without an episode is downloaded as its torrent when the link names it (a
 * debrid link carries the torrent's hash): a link is only ever one file, while the torrent holds every episode — one
 * card with the episodes inside, each saved to Video/Shows/<show>/Season N. Packs with no torrent behind them stay links.
 */
fun downloadJob(hit: Hit, from: Title?, episode: Episode? = null, foundAt: Long = System.currentTimeMillis()): DownloadJob {
    val magnet = if (episode == null && hit.scope != com.torrentviewer.core.Scope.EPISODE && from?.kind != "movie" && hit.direct) magnetOf(hit) else null
    if (magnet != null) return DownloadJob(
        uri = magnet, title = hit.name, titleName = from?.title, poster = from?.poster, imdb = from?.imdb, kind = from?.kind ?: "tv",
        source = hit.addon.ifEmpty { null }, linkName = hit.name, size = hit.size,
        // One season named: its episodes; several, or none named (a complete series): every episode ([WHOLE_PACK]).
        season = com.torrentviewer.core.seasonsIn(hit.name).singleOrNull() ?: WHOLE_PACK,
    )
    return downloadLinkJob(hit, from, episode, foundAt)
}

/** A pack's job wanting every episode in it, whatever its season: not a real season number. */
const val WHOLE_PACK = -1

private fun downloadLinkJob(hit: Hit, from: Title?, episode: Episode?, foundAt: Long) = DownloadJob(
    fetchedAt = if (hit.direct) foundAt else 0,
    link = hit.direct,
    headers = if (hit.direct) hit.headers else emptyMap(),
    playlist = hit.direct && isPlaylist(hit),
    // An "Auto" playlist (several resolutions in one) is saved at the preferred resolution, not its biggest.
    quality = hit.quality ?: com.torrentviewer.core.SettingsStore.value.value.dlQuality.takeIf { hit.direct && isPlaylist(hit) && it.isNotEmpty() },
    wanted = hit.quality,
    source = hit.addon.ifEmpty { null },
    linkName = hit.name,
    size = hit.size,
    epSeason = episode?.season,
    epNumber = episode?.episode,
    uri = hit.uri,
    title = hit.name,
    titleName = if (episode != null && from != null) "${from.title} · ${episodeTag(episode.season, episode.episode)}" else from?.title,
    poster = from?.poster,
    imdb = from?.imdb,
    kind = from?.kind,
    tags = listOfNotNull(episode?.let { pickTag(it.season, it.episode, from?.let { t -> absoluteNumber(t.episodes, it.season, it.episode) }) }),
)

/** What is downloading, and what is kept on this phone to watch without a connection. */
enum class DownloadsTabMode { ALL, ACTIVE, ON_PHONE }

@Composable
fun DownloadsScreen(
    watch: Watch,
    onBack: (() -> Unit)?,
    showHeader: Boolean = true,
    header: (@Composable () -> Unit)? = null,
    mode: DownloadsTabMode = DownloadsTabMode.ALL,
) {
    val joined = com.torrentviewer.core.SettingsStore.value.collectAsState().value.joinedSources
    val live by Downloads.live.collectAsState()
    val finished by Downloads.finished.collectAsState()
    var cancelling by remember { mutableStateOf<LiveDownload?>(null) }
    var swapping by remember { mutableStateOf<LiveDownload?>(null) }
    /** A download's card tapped: its every action ([DownloadOptionsSheet]). */
    var options by remember { mutableStateOf<LiveDownload?>(null) }
    var batchMenu by remember { mutableStateOf<Pair<String, List<LiveDownload>>?>(null) }
    var batchConfirmDelete by remember { mutableStateOf<Pair<String, List<LiveDownload>>?>(null) }
    /** "On this phone" opened by its chevron. */
    var showSaved by rememberSaveable { mutableStateOf(false) }
    /** Open, and not locked since: the lock timing out or (Immediately) another page shuts it again. */
    val showActive = mode != DownloadsTabMode.ON_PHONE
    val showOnPhone = mode != DownloadsTabMode.ACTIVE
    val savedShown = if (mode == DownloadsTabMode.ON_PHONE) true else showSaved  // expanded directly in its own tab
    var deleting by remember { mutableStateOf<Finished?>(null) }
    /** A saved file's ⋮ tapped: its every action ([FinishedOptionsSheet]). */
    var finishedOptions by remember { mutableStateOf<Finished?>(null) }
    var binOpen by remember { mutableStateOf(false) }
    val binItems by Downloads.bin.collectAsState()
    /** A film's or episode's ⓘ tapped: its story. */
    var story by remember { mutableStateOf<Finished?>(null) }
    var deletingAll by remember { mutableStateOf(false) }
    /** Downloads swiped off the list, held so Undo can bring them back before they're really stopped. */
    val held = remember { androidx.compose.runtime.mutableStateListOf<String>() }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = NAV_CLEARANCE)) {
        // Inside the Library, its heading and tabs; opened on its own, a heading with a close.
        if (showHeader) item {
            if (header != null) Column { header() }
            else Heading("Downloads") {
                if (onBack != null) Tap(onBack, shape = CircleShape) { Lc(L.drawable.lucide_ic_x, Modifier.padding(8.dp), tint = Ink.muted, size = 22.dp) }
            }
        }
        val isEmptyForMode = when (mode) {
            DownloadsTabMode.ACTIVE -> live.isEmpty()
            DownloadsTabMode.ON_PHONE -> finished.isEmpty()
            DownloadsTabMode.ALL -> live.isEmpty() && finished.isEmpty()
        }
        if (isEmptyForMode) item {
            val centred = isPortraitPhone()
            val emptyMsg = when (mode) {
                DownloadsTabMode.ACTIVE -> "Nothing downloading right now."
                DownloadsTabMode.ON_PHONE -> "Nothing saved on this phone yet. Download from a title's page to watch offline."
                DownloadsTabMode.ALL -> "Nothing downloaded yet. Download from a title's page, and it plays here without a connection."
            }
            Text(
                emptyMsg,
                Modifier.fillMaxWidth().padding(top = 18.dp, start = if (centred) 12.dp else 0.dp, end = if (centred) 12.dp else 0.dp),
                style = Type.body.copy(color = Ink.faint, textAlign = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start),
            )
        }
        if (showActive && live.isNotEmpty()) item {
            Label("Downloading")
            Text("Swipe a row — right to pause or resume, left to remove", Modifier.padding(top = 2.dp, bottom = 8.dp), style = Type.meta.copy(color = Ink.faint))
            // All of them at once: pause, carry on, or stop and delete (asked first).
            SpreadRow(Modifier.padding(bottom = 12.dp)) {
                Chip("Pause All", false, onClick = { live.forEach { if (it.state != DlState.PAUSED && it.state != DlState.FAILED) Downloads.pause(it.job.uri) } }, icon = R.drawable.ic_pause_bars, compact = true)
                Chip("Resume All", false, onClick = {
                    live.forEach { if (it.state == DlState.PAUSED) Downloads.resume(it.job.uri) else if (it.state == DlState.FAILED) Downloads.retry(it.job.uri) }
                }, icon = L.drawable.lucide_ic_play, compact = true)
                Chip("Delete All", false, onClick = { deletingAll = true }, icon = L.drawable.lucide_ic_trash_2, compact = true)
            }
        }
        // Newest first (the owner's choice): group multiple episodes of the same show & season into a clean foldable folder
        // (e.g. "Silo: S01") instead of listing every episode flat at the top.
        val visibleLive = if (!showActive) emptyList() else live.asReversed().filter { it.job.uri !in held }
        val liveGroups = visibleLive.groupBy { row -> activeGroupKey(row) }.values.toList()
        itemsIndexed(liveGroups, key = { _, g -> if (g.size == 1) "live-" + g.first().job.uri else "grp-" + activeGroupKey(g.first()) }) { idx, group ->
            val cardShape = joinedCardShape(joined, idx, liveGroups.size)
            val cardGap = if (joined) 0.dp else 8.dp
            val cardDiv = joined && idx < liveGroups.lastIndex
            val renderActive: @Composable (LiveDownload) -> Unit = { row ->
                val running = row.state != DlState.PAUSED && row.state != DlState.FAILED
                val inFolder = group.size > 1
                SwipeRow(
                    backing = if (inFolder) DL_CARD else cardShape,
                    inset = if (inFolder) 8.dp else cardGap,
                    onRight = { if (running) Downloads.pause(row.job.uri) else if (row.state == DlState.FAILED) Downloads.retry(row.job.uri, byHand = true) else Downloads.resume(row.job.uri) },
                    rightIcon = if (running) R.drawable.ic_pause_bars else L.drawable.lucide_ic_play,
                    rightTint = if (running) Ink.warn else Ink.good,
                    onLeft = {
                        held.add(row.job.uri)
                        UndoHold.start("Removed ${row.job.label}", undo = { held.remove(row.job.uri) }, commit = { Downloads.cancel(row.job.uri); held.remove(row.job.uri) })
                    },
                    leftIcon = L.drawable.lucide_ic_trash_2, leftTint = Ink.danger,
                ) {
                    ActiveRow(
                        row,
                        onPause = { Downloads.pause(row.job.uri) },
                        onResume = { Downloads.resume(row.job.uri) },
                        onRetry = { Downloads.retry(row.job.uri, byHand = true) },
                        onCancel = { cancelling = row },
                        onSwap = { swapping = row },
                        onWanted = { index, on -> Downloads.setWanted(row.job.uri, index, on) },
                        onOrder = { Downloads.setOrder(row.job.uri, it) },
                        onOptions = { options = row },
                        shape = if (inFolder) DL_CARD else cardShape,
                        bottomGap = if (inFolder) 8.dp else cardGap,
                        showDivider = !inFolder && cardDiv,
                        extraTop = if (!inFolder && joined) 6.dp else 0.dp,
                        extraBottom = if (!inFolder && joined) 6.dp else 0.dp,
                        joinedBlock = !inFolder && joined,
                    )
                }
            }
            if (group.size == 1) {
                renderActive(group.first())
            } else {
                val bTitle = activeGroupTitle(group.first())
                ActiveFolderGroup(
                    groupKey = activeGroupKey(group.first()),
                    title = bTitle,
                    rows = group,
                    onOptions = { batchMenu = bTitle to group },
                    renderRow = renderActive,
                    shape = cardShape,
                    bottomGap = cardGap,
                    showDivider = cardDiv,
                    extraTop = if (joined) 6.dp else 0.dp,
                    extraBottom = if (joined) 6.dp else 0.dp,
                )
            }
        }
        // What's on the phone, folded away until its chevron opens it (the owner's choice).
        if (showOnPhone && finished.isNotEmpty()) item {
            if (mode == DownloadsTabMode.ON_PHONE) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Label("On this phone  ·  ${bytes(finished.sumOf { it.size })}")
                    if (binItems.isNotEmpty()) {
                        Tap({ binOpen = true }, Modifier.align(Alignment.CenterEnd), shape = CircleShape) {
                            Lc(L.drawable.lucide_ic_trash_2, Modifier.padding(6.dp), tint = Ink.muted, size = 22.dp)
                        }
                    }
                }
            } else {
                Tap({ showSaved = !showSaved }, Modifier.fillMaxWidth(), RoundedCornerShape(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).padding(start = 14.dp)) { Label("On this phone  ·  ${bytes(finished.sumOf { it.size })}") }
                        if (binItems.isNotEmpty()) Tap({ binOpen = true }, shape = CircleShape) {
                            Lc(L.drawable.lucide_ic_trash_2, Modifier.padding(6.dp), tint = Ink.muted, size = 22.dp)
                        }
                        Lc(if (savedShown) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, Modifier.padding(end = 14.dp), tint = Ink.muted, size = 30.dp)
                    }
                }
            }
        }
        if (showOnPhone && savedShown && finished.isNotEmpty()) item {
            Text("Swipe a file — right to play, left for Bin or Delete", Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp).padding(bottom = 6.dp), style = Type.meta.copy(color = Ink.faint), textAlign = TextAlign.Center)
        }
        // A show's episodes fold under one card; the most recently finished show first.
        val shows = if (!showOnPhone || !savedShown) emptyList() else finished.groupBy { it.imdb ?: it.label.substringBefore(" · ") }.values.sortedByDescending { g -> g.maxOf { it.at } }
        itemsIndexed(shows, key = { _, it -> "done-" + it.first().path }) { idx, group ->
            val cardShape = joinedCardShape(joined, idx, shows.size)
            val cardGap = if (joined) 0.dp else 8.dp
            val cardDiv = joined && idx < shows.lastIndex
            val dlContext = LocalContext.current
            val play: (Finished) -> Unit = { f ->
                if (canPlayFinished(f)) {
                    val from = f.imdb?.let { Title(it, f.kind ?: "movie", f.label.substringBefore(" · "), poster = f.poster) }
                    watch.playFile(f.path, f.label, from, f.poster)
                } else {
                    openExternalFile(dlContext, f.file, f.label)
                }
            }
            if (group.size == 1) {
                val f = group[0]
                // Right to play (runs on the swipe); left holds open to reveal a red delete (the bin-with-an-X), which
                // runs only when tapped — moved to the Bin, held with Undo. The Bin itself lives on the heading above.
                SwipeRow(
                    onRight = { play(f) }, rightIcon = if (canPlayFinished(f)) L.drawable.lucide_ic_play else R.drawable.ic_arrow_up_right, rightTint = Ink.good,
                    onLeft = { val e = Downloads.toBin(f); UndoHold.start("Deleted \"${f.label}\"", undo = { Downloads.restoreFromBin(e) }, commit = { Downloads.eraseBin(e) }) },
                    leftIcon = R.drawable.ic_trash_x, leftTint = Ink.danger,
                    backing = cardShape, inset = cardGap,
                ) {
                    FinishedRow(f, f.label, poster = true, { play(f) }, { deleting = f }, onStory = storyOf(f) { story = it }, onOptions = { finishedOptions = f }, shape = cardShape, bottomGap = cardGap, showDivider = cardDiv, extraTop = if (joined) 10.dp else 0.dp, extraBottom = if (joined) 10.dp else 0.dp)
                }
            } else ShowGroup(group.sortedBy { it.label }, play, onStory = { story = it }, onOptions = { finishedOptions = it }, shape = cardShape, bottomGap = cardGap, showDivider = cardDiv, extraTop = if (joined) 6.dp else 0.dp, extraBottom = if (joined) 6.dp else 0.dp) { deleting = it }
        }
    }

    batchMenu?.let { (bTitle, bRows) ->
        val ctx = LocalContext.current
        val activeCount = bRows.count { it.state != DlState.PAUSED && it.state != DlState.FAILED }
        val failedCount = bRows.count { it.state == DlState.FAILED }
        val batchImdb = bRows.firstOrNull()?.job?.imdb
        val batchShow = activeShowName(bRows.first())
        val finishedInBatch = remember(finished, batchImdb, batchShow) {
            finished.filter { f ->
                (batchImdb != null && f.imdb == batchImdb) ||
                    f.label.substringBefore(" · ").equals(batchShow, ignoreCase = true)
            }.sortedBy { it.label }
        }
        val playFinished: (Finished) -> Unit = { f ->
            val from = f.imdb?.let { Title(it, f.kind ?: "tv", f.label.substringBefore(" · "), poster = f.poster) }
            watch.playFile(f.path, f.label, from, f.poster)
        }
        val opts = buildList {
            add(
                Option(
                    "toggle",
                    if (activeCount > 0) "Pause all" else "Resume all",
                    "${bRows.size} episodes in this batch",
                    icon = if (activeCount > 0) R.drawable.ic_pause_bars else L.drawable.lucide_ic_play,
                ),
            )
            if (failedCount > 0) {
                add(Option("retry", "Retry failed", "$failedCount failed", icon = L.drawable.lucide_ic_refresh_cw))
            }
            add(
                Option(
                    "play_batch",
                    "Play batch",
                    if (finishedInBatch.isEmpty()) "No finished episodes yet" else "${finishedInBatch.size} ready to play",
                    icon = L.drawable.lucide_ic_play,
                ),
            )
            add(
                Option(
                    "cast_batch",
                    "Cast batch",
                    if (finishedInBatch.isEmpty()) "No finished episodes yet" else "Send ${finishedInBatch.first().label} to TV",
                    icon = L.drawable.lucide_ic_cast,
                ),
            )
            add(Option("share", "Share batch", "Share episode list", icon = L.drawable.lucide_ic_share_2))
            add(Option("delete", "Delete batch…", "Stop and remove all ${bRows.size} episodes", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger))
        }
        Sheet("$bTitle · ${bRows.size} episodes", opts, null, onPick = { pick ->
            batchMenu = null
            when (pick) {
                "toggle" -> if (activeCount > 0) {
                    bRows.forEach { if (it.state != DlState.PAUSED && it.state != DlState.FAILED) Downloads.pause(it.job.uri) }
                } else {
                    bRows.forEach {
                        if (it.state == DlState.PAUSED) Downloads.resume(it.job.uri)
                        else if (it.state == DlState.FAILED) Downloads.retry(it.job.uri, byHand = true)
                    }
                }
                "retry" -> bRows.forEach { if (it.state == DlState.FAILED) Downloads.retry(it.job.uri, byHand = true) }
                "play_batch" -> {
                    val ready = finishedInBatch.firstOrNull { canPlayFinished(it) }
                    if (ready != null) playFinished(ready)
                    else watch.notes.tryEmit("No finished episodes in $bTitle yet.")
                }
                "cast_batch" -> {
                    val ready = finishedInBatch.firstOrNull { canPlayFinished(it) }
                    if (ready != null) {
                        watch.notes.tryEmit("Ready to cast: ${ready.label} — tap Cast inside the player.")
                        playFinished(ready)
                    } else {
                        watch.notes.tryEmit("No finished episodes in $bTitle to cast yet.")
                    }
                }
                "share" -> {
                    val text = buildString {
                        appendLine(bTitle)
                        bRows.sortedBy { it.job.label }.forEach { r ->
                            appendLine("• ${r.job.label}")
                        }
                    }.trim()
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, bTitle)
                        putExtra(android.content.Intent.EXTRA_TEXT, text)
                    }
                    runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Share batch")) }
                }
                "delete" -> batchConfirmDelete = bTitle to bRows
            }
        }, onDismiss = { batchMenu = null })
    }
    batchConfirmDelete?.let { (bTitle, bRows) ->
        Sheet(
            title = "Delete $bTitle (${bRows.size} episodes)?",
            options = listOf(
                Option(true, "Stop and delete batch", "Finished files stay on this phone", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
                Option(false, "Keep batch", icon = R.drawable.ic_download, iconTint = Ink.download),
            ),
            selected = null,
            onPick = { yes ->
                if (yes) bRows.forEach { Downloads.cancel(it.job.uri) }
                batchConfirmDelete = null
            },
            onDismiss = { batchConfirmDelete = null },
        )
    }
    // Asked first: what has arrived is thrown away.
    swapping?.let { row ->
        Sheet(
            title = "Use a different source for ${row.job.label}?",
            options = listOf(
                Option(true, "Find a different source", "Stops this one, deletes what arrived, and never picks it again", icon = L.drawable.lucide_ic_shuffle, iconTint = Ink.download),
                Option(false, "Keep this one", icon = R.drawable.ic_download),
            ),
            selected = null,
            onPick = {
                if (it) Downloads.differentSource(row.job.uri)
                swapping = null
            },
            onDismiss = { swapping = null },
        )
    }
    cancelling?.let { row ->
        Sheet(
            title = "Stop downloading ${row.job.label}?",
            options = listOf(Option(true, "Stop and delete what has arrived", "Files already saved stay on this phone", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger), Option(false, "Keep downloading", icon = R.drawable.ic_download, iconTint = Ink.download)),
            selected = null,
            onPick = {
                if (it) Downloads.cancel(row.job.uri)
                cancelling = null
            },
            onDismiss = { cancelling = null },
        )
    }
    if (deletingAll) Sheet(
        title = "Stop and delete all ${live.size} downloads?",
        options = listOf(Option(true, "Stop and delete them all", "Files already saved stay on this phone", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger), Option(false, "Keep downloading", icon = R.drawable.ic_download, iconTint = Ink.download)),
        selected = null,
        onPick = {
            if (it) live.forEach { row -> Downloads.cancel(row.job.uri) }
            deletingAll = false
        },
        onDismiss = { deletingAll = false },
    )
    story?.let { f -> FileStorySheet(f.file, f, emptyList()) { story = null } }
    options?.let { row ->
        // The live row, not the one tapped: its state moves on while the sheet is up.
        val now = live.find { it.job.uri == row.job.uri } ?: row
        DownloadOptionsSheet(now, onCancel = { options = null; cancelling = now }, onSwap = { options = null; swapping = now }, onDismiss = { options = null })
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    // A saved file's choices: share it, move it to the Bin (recoverable), delete it for good, or keep it. Both deletes
    // are held for a few seconds with an Undo strip, and the file goes to the Bin first either way, so nothing is lost by
    // a slip (the owner's ask, as Grabber's).
    deleting?.let { f ->
        Sheet(
            title = f.label,
            options = listOf(
                Option("share", "Share", "Send the file to another app", icon = L.drawable.lucide_ic_share_2),
                Option("bin", "Move to Bin", "Keep it in the Bin to restore later", icon = L.drawable.lucide_ic_trash_2),
                Option("delete", "Delete permanently", bytes(f.size), icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
                Option("keep", "Keep it", icon = L.drawable.lucide_ic_check),
            ),
            selected = null,
            onPick = {
                when (it) {
                    "share" -> shareFile(context, f.file, f.label)
                    "bin" -> { val e = Downloads.toBin(f); UndoHold.start("Moved \"${f.label}\" to the Bin", undo = { Downloads.restoreFromBin(e) }, commit = {}) }
                    "delete" -> { val e = Downloads.toBin(f); UndoHold.start("Deleted \"${f.label}\"", undo = { Downloads.restoreFromBin(e) }, commit = { Downloads.eraseBin(e) }) }
                }
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
    finishedOptions?.let { f ->
        FinishedOptionsSheet(
            f,
            onPlay = {
                if (canPlayFinished(f)) {
                    val from = f.imdb?.let { Title(it, f.kind ?: "movie", f.label.substringBefore(" · "), poster = f.poster) }
                    watch.playFile(f.path, f.label, from, f.poster)
                } else {
                    openExternalFile(context, f.file, f.label)
                }
            },
            onDelete = { deleting = f },
            onDismiss = { finishedOptions = null },
        )
    }
    if (binOpen) BinSheet { binOpen = false }
    }
}

/** Every download card's shape: well rounded, as Grabber's list is (the owner's choice). */
private val DL_CARD = RoundedCornerShape(14.dp)

private fun joinedCardShape(joined: Boolean, index: Int, count: Int): androidx.compose.ui.graphics.Shape = when {
    !joined -> DL_CARD
    count <= 1 -> RoundedCornerShape(18.dp)
    index == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    index == count - 1 -> RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
    else -> androidx.compose.ui.graphics.RectangleShape
}




private fun fileExt(name: String): String {
    val clean = name.substringBefore('?').substringBefore('#')
    val dot = clean.lastIndexOf('.')
    return if (dot >= 0 && dot < clean.length - 1) clean.substring(dot + 1).lowercase() else ""
}

private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "flv", "3gp", "wmv")
private val AUDIO_EXTS = setOf("mp3", "m4a", "flac", "wav", "ogg", "opus", "aac", "wma")
private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "heic")
private val APK_EXTS = setOf("apk", "apks", "xapk", "aab")
private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
private val APK_WORD = Regex("(?i)(?:\\.(?:apk|apks|xapk|aab)|\\b(?:apk|apks|xapk)\\b)")

internal fun isApkFile(name: String, label: String = ""): Boolean {
    if (fileExt(name) in APK_EXTS || fileExt(label) in APK_EXTS) return true
    return APK_WORD.containsMatchIn(name) || APK_WORD.containsMatchIn(label)
}

private fun isMediaFile(name: String): Boolean {
    val ext = fileExt(name)
    return ext in VIDEO_EXTS || ext in AUDIO_EXTS
}

internal fun downloadIconOf(name: String, fallbackUri: String = "", pack: Boolean = false): Int {
    if (pack) return L.drawable.lucide_ic_layers
    if (isApkFile(name, fallbackUri)) return R.drawable.ic_android_apk
    val ext = fileExt(name).ifEmpty { fileExt(fallbackUri) }
    return when {
        ext in VIDEO_EXTS -> L.drawable.lucide_ic_film
        ext in AUDIO_EXTS -> L.drawable.lucide_ic_music
        ext in IMAGE_EXTS -> L.drawable.lucide_ic_image
        ext in ARCHIVE_EXTS -> L.drawable.lucide_ic_folder
        else -> L.drawable.lucide_ic_file_text
    }
}

private fun finishedExt(f: Finished): String =
    fileExt(f.file.name).ifEmpty { fileExt(f.label) }

internal fun canPlayFinished(f: Finished): Boolean {
    if (isApkFile(f.file.name, f.label)) return false
    if (f.imdb != null) return true
    val ext = finishedExt(f)
    return ext in VIDEO_EXTS || ext in AUDIO_EXTS
}

private fun mimeTypeOf(file: java.io.File, label: String = ""): String {
    if (isApkFile(file.name, label)) return "application/vnd.android.package-archive"
    val ext = fileExt(file.name).ifEmpty { fileExt(label) }
    return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
}

internal fun openExternalFile(context: android.content.Context, file: java.io.File, label: String = "") {
    runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val type = mimeTypeOf(file, label)
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (type == "application/vnd.android.package-archive") {
            context.startActivity(view)
        } else {
            context.startActivity(android.content.Intent.createChooser(view, file.name).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }.onFailure {
        val label = file.extension.uppercase().ifBlank { "this file" }
        android.widget.Toast.makeText(context, "No app here opens $label.", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** A download card's badge in place of a poster: a film strip (or the batch layers for a pack) in the accent. */
@Composable
private fun FilmBadge(icon: Int = L.drawable.lucide_ic_film) {
    // A bare icon in the accent, no disc behind it (the owner's choice), a notch bigger.
    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
        Lc(icon, tint = Ink.accent, size = if (icon == R.drawable.ic_android_apk) 32.dp else 26.dp)
    }
}

/** Crisp neon-green circular progress ring (no percentage text or glow halo), replacing stripes on active downloads. */
@Composable
private fun ProgressRing(ratio: Float, failed: Boolean = false, resolving: Boolean = false, size: Dp = 22.dp) {
    val clamped = ratio.coerceIn(0f, 1f)
    val sweep = when {
        clamped > 0f -> (360f * clamped).coerceAtLeast(8f)
        resolving -> 45f
        else -> 0f
    }
    val trackColor = Ink.text.copy(alpha = 0.11f)
    val arcColor = if (failed) Ink.danger else Color(0xFF00F07A)
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(size)) {
            val strokePx = 2.4.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - strokePx, this.size.height - strokePx)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            // Background track
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
            if (sweep > 0f) {
                // Crisp punchy green arc (no outer halo layer)
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                )
            }
        }
    }
}

/** A saved file: a card of its own ([card]), or a plain line inside its show's card. */
@Composable
private fun FinishedRow(f: Finished, name: String, poster: Boolean, onPlay: () -> Unit, onDelete: () -> Unit, onStory: (() -> Unit)? = null, onOptions: (() -> Unit)? = null, shape: androidx.compose.ui.graphics.Shape = DL_CARD, bottomGap: Dp = 8.dp, showDivider: Boolean = false, extraTop: Dp = 0.dp, extraBottom: Dp = 0.dp) {
    val card = poster
    Tap(onPlay, Modifier.fillMaxWidth().padding(bottom = bottomGap), if (card) shape else RoundedCornerShape(5.dp), onLongClick = onDelete) {
        Row(
            (if (card) Modifier.frosted(shape, CARD_FACE).padding(start = 16.dp, end = 6.dp, top = 10.dp + extraTop, bottom = 10.dp + extraBottom) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val badgeIcon = if (f.imdb != null) L.drawable.lucide_ic_film else downloadIconOf(f.file.name, f.label)
            if (card) FilmBadge(badgeIcon)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(name, Modifier.basicMarquee(), style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                Text("${bytes(f.size)}  ·  ${ago(f.at)}", Modifier.padding(top = 2.dp), style = Type.meta.copy(fontSize = 12.sp))
            }
            // A film's or an episode's story (not YouTube's or the Browser's files): its ⓘ, before Play.
            if (onStory != null) Tap(onStory, shape = CircleShape) { Lc(L.drawable.lucide_ic_info, Modifier.padding(8.dp), tint = Ink.muted, size = 20.dp) }
            val canPlay = canPlayFinished(f)
            Lc(if (canPlay) L.drawable.lucide_ic_play else R.drawable.ic_arrow_up_right, Modifier.padding(start = 4.dp), tint = Ink.text, size = if (canPlay) 20.dp else 26.dp)
            // Its every choice (share, open elsewhere, properties, delete) behind one ⋮, as a running download has — only
            // where a caller wired it ([onOptions]); otherwise the plain delete below is all the row offers.
            if (onOptions != null) Tap(onOptions, shape = CircleShape) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(8.dp), tint = Ink.muted, size = 20.dp) }
            else Tap(onDelete, shape = CircleShape) { Lc(L.drawable.lucide_ic_trash_2, Modifier.padding(10.dp), tint = Ink.muted, size = 20.dp) }
        }
        if (card && showDivider) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(Ink.text.copy(alpha = 0.10f))
        )
    }
}

/**
 * A finished download's actions (the owner's ask, as a running download has): play it, open or share the file, its
 * properties, delete. A saved file holds no original link, so there is no Copy link or Redownload here.
 */
@Composable
fun FinishedOptionsSheet(f: Finished, onPlay: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var props by remember { mutableStateOf(false) }
    if (props) return FinishedPropertiesSheet(f, onDismiss)
    fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    val options = buildList {
        val canPlay = canPlayFinished(f)
        add(Option("play", if (canPlay) "Play" else if (isApkFile(f.file.name, f.label)) "Install APK" else "Open", icon = if (canPlay) L.drawable.lucide_ic_play else R.drawable.ic_arrow_up_right))
        add(Option("open", "Open in another app", "VLC, MX Player, a gallery…", icon = L.drawable.lucide_ic_external_link))
        add(Option("share", "Share file", icon = L.drawable.lucide_ic_share_2))
        add(Option("props", "Properties", "Name, size, folder, when", icon = L.drawable.lucide_ic_info))
        add(Option("delete", "Delete…", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger))
    }
    Sheet(f.label, options, null, onPick = { pick ->
        when (pick) {
            "play" -> onPlay()
            "open" -> openExternalFile(context, f.file, f.label)
            "share" -> shareFile(context, f.file, f.label)
            "props" -> { props = true; return@Sheet }
            "delete" -> onDelete()
        }
        onDismiss()
    }, onDismiss = onDismiss)
}

/** What a saved file is: its name, size, when it finished, the folder it's in, and the title it came from. */
@Composable
private fun FinishedPropertiesSheet(f: Finished, onDismiss: () -> Unit) {
    val lines = listOfNotNull(
        "Name" to f.file.name,
        "Size" to bytes(f.size),
        "Saved" to ago(f.at),
        "Folder" to (f.file.parent ?: f.path),
        f.titleName?.let { "Title" to it },
        f.kind?.let { "Kind" to it },
    )
    BottomSheet("Properties", onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            lines.forEach { (k, v) ->
                Text(k, Modifier.padding(top = 8.dp), style = Type.overline.copy(color = Ink.faint))
                Text(v, style = Type.meta.copy(color = Ink.text), maxLines = 4)
            }
        }
    }
}

/** A show's downloaded episodes under one card, folded until tapped. */
@Composable
private fun ShowGroup(episodes: List<Finished>, onPlay: (Finished) -> Unit, onStory: (Finished) -> Unit = {}, onOptions: (Finished) -> Unit = {}, shape: androidx.compose.ui.graphics.Shape = DL_CARD, bottomGap: Dp = 8.dp, showDivider: Boolean = false, extraTop: Dp = 0.dp, extraBottom: Dp = 0.dp, onDelete: (Finished) -> Unit) {
    val first = episodes.first()
    var open by rememberSaveable(first.imdb ?: first.label) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(bottom = bottomGap)) {
    Column(Modifier.fillMaxWidth().clip(shape).frosted(shape, CARD_FACE).padding(start = 16.dp, end = 6.dp, top = 8.dp + extraTop, bottom = 8.dp + extraBottom)) {
        Tap({ open = !open }, Modifier.fillMaxWidth(), RoundedCornerShape(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // A show's saved episodes are a batch: the layers badge (the owner's choice).
                FilmBadge(L.drawable.lucide_ic_layers)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(first.label.substringBefore(" · "), Modifier.basicMarquee(), style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                    Text("${episodes.size} episodes  ·  ${bytes(episodes.sumOf { it.size })}", style = Type.meta.copy(fontSize = 12.sp))
                }
                Lc(if (open) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, Modifier.padding(8.dp), tint = Ink.muted, size = 30.dp)
            }
        }
        if (open) Column(Modifier.padding(top = 8.dp)) {
            val bySeason = episodes.groupBy { seasonOfLabel(it.label) }
            val hasSeasons = bySeason.keys.any { it != null }
            if (!hasSeasons) {
                episodes.forEach { f -> FinishedRow(f, f.label.substringAfter(" · "), poster = false, { onPlay(f) }, { onDelete(f) }, onStory = storyOf(f, onStory), onOptions = { onOptions(f) }) }
            } else {
                bySeason.entries.sortedBy { it.key ?: 999 }.forEach { (sn, list) ->
                    val sLabel = sn?.let { if (it == 0) "Specials" else "S${it.toString().padStart(2, '0')}" } ?: "Other"
                    var sOpen by rememberSaveable("${first.imdb ?: first.label}:$sLabel") { mutableStateOf(bySeason.size == 1) }
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Tap({ sOpen = !sOpen }, Modifier.fillMaxWidth(), RoundedCornerShape(6.dp)) {
                            Row(Modifier.padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(sLabel, Modifier.weight(1f), style = Type.label.copy(color = Ink.accent, fontWeight = FontWeight.SemiBold))
                                Text("${list.size} ep  ·  ${bytes(list.sumOf { it.size })}", style = Type.meta.copy(color = Ink.faint, fontSize = 11.sp))
                                Lc(if (sOpen) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, Modifier.padding(start = 6.dp), tint = Ink.muted, size = 30.dp)
                            }
                        }
                        if (sOpen) list.forEach { f -> FinishedRow(f, f.label.substringAfter(" · "), poster = false, { onPlay(f) }, { onDelete(f) }, onStory = storyOf(f, onStory), onOptions = { onOptions(f) }) }
                    }
                }
            }
        }
    }
    if (showDivider) Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(Ink.text.copy(alpha = 0.10f))
    )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(top = 6.dp, bottom = 10.dp), style = Type.overline.copy(fontSize = 12.sp))
}

/**
 * One download as a card. A pack folds its episodes away under a count; opened, they are
 * listed in episode order, each with its own progress and a circle to skip it or put it back.
 */
@Composable
private fun ActiveRow(row: LiveDownload, onPause: () -> Unit, onResume: () -> Unit, onRetry: () -> Unit, onCancel: () -> Unit, onSwap: () -> Unit, onWanted: (Int, Boolean) -> Unit, onOrder: (Boolean) -> Unit, onOptions: () -> Unit = {}, shape: androidx.compose.ui.graphics.Shape = DL_CARD, bottomGap: Dp = 8.dp, showDivider: Boolean = false, extraTop: Dp = 0.dp, extraBottom: Dp = 0.dp, joinedBlock: Boolean = false) {
    val pct = (row.ratio * 100).toInt()
    val pack = row.files.size > 1
    val wanted = row.files.filter { it.wanted }
    var open by rememberSaveable(row.job.uri) { mutableStateOf(false) }
    /** Seasons unfolded in a multi-season pack; the one downloading now starts open. */
    var openSeasons by remember(row.job.uri) {
        mutableStateOf(setOf(row.files.firstOrNull { it.wanted && !it.saved }?.let { parseEpisode(it.name)?.season }))
    }
    // How far it has come, as a fill across the whole card from the left (the owner's choice: no strip, a shorter card),
    // in a shade between the card's and the page's — under the grain, so it reads as part of the card. Eased, not jumping.
    val done by androidx.compose.animation.core.animateFloatAsState(if (row.ratio.isNaN()) 0f else row.ratio.coerceIn(0f, 1f), label = "filled")
    // The strips and the fill in the accent (the owner's choice), toned into the card so its words stay clear.
    val fill = androidx.compose.ui.graphics.lerp(CARD_FACE, Ink.accent, 0.35f)
    // Paused (any download), a broken link, or one being fetched afresh (not one queued behind the others): the card as
    // upright strips (the owner's choice: vertical, not diagonal), so what isn't downloading reads apart at a glance —
    // each strip a part of the file, filled as far as that part has come, as a download over several connections shows
    // its threads (the owner's idea): uneven where the parts are, in order where the file fills from the start.
    val striped = row.state == DlState.PAUSED ||
        row.job.link && (row.state == DlState.FAILED || row.state == DlState.RESOLVING && row.error?.startsWith("Waiting for its turn") != true)
    val known by androidx.compose.runtime.produceState<List<Float>?>(null, striped, row.state, row.done) {
        value = if (striped) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Downloads.partsDone(row.job) } else null
    }
    val strips = known ?: com.torrentviewer.core.inOrderMap(row.ratio, 24)
    /** The card's own row's height: stripes and fill stop there. */
    var headPx by remember { mutableIntStateOf(0) }
    // Grabber's look (the owner's choice): a well-rounded card, a film badge where the poster was.
    Box(Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(bottom = bottomGap)) {
    Column(
        Modifier.fillMaxWidth().clip(shape).background(CARD_FACE)
            .grain()
            // The card itself, tapped: every action for this download (the owner's ask, as 1DM's list).
            .clickable(onClick = onOptions)
            // With the right-hand icons pulled up in line with the text, the card has room for a little less above and below.
            .padding(start = 16.dp, end = CARD - 2.dp, top = 8.dp + extraTop, bottom = 8.dp + extraBottom),
    ) {
        Row(Modifier.onSizeChanged { headPx = it.height }, verticalAlignment = Alignment.CenterVertically) {
            // Punchy green progress ring in place of the left icon (no percentage text inside).
            ProgressRing(ratio = done, failed = row.state == DlState.FAILED, resolving = row.state == DlState.RESOLVING && row.job.link)
            // Beside the badge, centred on it (the owner's choice): the name and how it's going.
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp)) {
                // One line; a name too long for it scrolls slowly across (the owner's choice), a short one stays still.
                Text(row.job.label, Modifier.basicMarquee(), style = Type.label.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), maxLines = 1)
                // A link being renewed says nothing (the owner's choice): the spinner beside it is enough.
                val status = when (row.state) {
                        // A link being renewed says so briefly, so a long search isn't a silent spinner.
                        DlState.RESOLVING -> if (row.job.link) row.error?.let {
                            when {
                                it.startsWith("Waiting for its turn") -> "Queued — starts when one finishes"
                                it.startsWith("Got a fresh link") -> "Starting…"
                                it.contains("link", true) -> "Finding another source…"
                                else -> it
                            }
                        } else "Finding peers…"
                        // As Grabber words it: what it's doing, then how much of how much (and the rate while it runs).
                        DlState.DOWNLOADING -> listOfNotNull(if (row.speed > 0) speed(row.speed) else "$pct%", sizes(row), "${row.peers} peers".takeIf { !row.job.link && row.total == 0L }).joinToString(" · ")
                        DlState.PAUSED -> listOfNotNull("Paused", sizes(row) ?: "$pct%").joinToString(" · ")
                        DlState.WIFI -> listOfNotNull("Waiting for Wi-Fi", sizes(row) ?: "$pct%").joinToString(" · ")
                        DlState.FAILED -> row.error ?: "Failed"
                    }
                // One line; a longer message scrolls across, as a long title does.
                if (status != null) Text(
                    status,
                    Modifier.padding(top = 1.dp).basicMarquee(),
                    style = Type.meta.copy(fontSize = 12.sp, color = if (row.state == DlState.FAILED) Ink.danger else Ink.muted),
                    maxLines = 1,
                )
            }
            // At the far right: what the file is ("720p | MKV | x265"), split by pipes, to judge a size that looks wrong
            // for its resolution — and under it the buttons (the owner's choice).
            Column(horizontalAlignment = Alignment.End) {
                if (row.job.tags3.isNotEmpty()) Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        row.job.tags3.forEachIndexed { i, tag ->
                            // A pipe between them in the accent (the owner's choice), not a dot.
                            if (i > 0) withStyle(androidx.compose.ui.text.SpanStyle(color = Ink.accent)) { append("  |  ") }
                            append(tag)
                        }
                    },
                    Modifier.padding(end = 8.dp),
                    style = Type.meta.copy(fontSize = 12.sp, color = Ink.muted, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    row.state == DlState.PAUSED -> Tap(onResume, shape = CircleShape) { Lc(L.drawable.lucide_ic_play, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), tint = Ink.text, size = 20.dp) }
                    // Failed: ↻ asks the sources again for the next fresh link at this resolution.
                    row.state == DlState.FAILED -> Tap(onRetry, shape = CircleShape) { ReloadArrow(false, Ink.download, 20.dp, Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
                    // Queued behind the others: nothing is happening to it yet, so no spinner — it can be paused like a running one.
                    row.state == DlState.RESOLVING && row.error?.startsWith("Waiting for its turn") == true ->
                        Tap(onPause, shape = CircleShape) { Lc(R.drawable.ic_pause_bars, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), tint = Ink.text, size = 20.dp) }
                    // Looking for a fresh link: a small spinner where the button was.
                    row.state == DlState.RESOLVING && row.job.link -> Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { com.torrentviewer.core.Spinner(size = 28.dp) }
                    row.state == DlState.WIFI -> Unit
                    else -> Tap(onPause, shape = CircleShape) { Lc(R.drawable.ic_pause_bars, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), tint = Ink.text, size = 20.dp) }
                }
                // Every link's own actions (1DM-style), beside the ✕ (the owner's ask): pause/resume, force start, refresh
                // the link, update it, copy, rename, properties, delete — whatever fits the row's state.
                Tap(onOptions, shape = CircleShape) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), tint = Ink.muted, size = 20.dp) }
                // Inside the card's padding (the owner's choice: a notch of room from the edge).
                Tap(onCancel, shape = CircleShape) { Lc(L.drawable.lucide_ic_x, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), tint = Ink.muted, size = 22.dp) }
                // A pack's episodes fold under the card from here (the owner's choice), right of the ✕.
                if (pack) Tap({ open = !open }, shape = CircleShape) {
                    Lc(if (open) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, Modifier.padding(horizontal = 3.dp, vertical = 1.dp), tint = Ink.muted, size = 30.dp)
                }
                }
            }
        }
        if (row.state == DlState.WIFI || pack) Column {
        // Waiting is a choice the viewer can overrule for this one download.
        if (row.state == DlState.WIFI) Chip("Use mobile data", false, onClick = onResume, Modifier.padding(top = 10.dp))
        // Fastest / In order live in Settings → Downloads now, for every download, not on each card.

        if (pack) {
            if (open) {
                Text("Episodes  ·  ${wanted.size} of ${row.files.size} chosen", Modifier.padding(top = 14.dp, bottom = 8.dp), style = Type.meta.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                // No All / None (the owner's choice): each episode is ticked on its own row.
                val next = wanted.firstOrNull { !it.saved }?.index
                // Seasons as their own groups: a complete-series pack is a hundred lines otherwise.
                val seasons = row.files.groupBy { parseEpisode(it.name)?.season }
                if (seasons.size <= 1) {
                    row.files.forEach { f -> EpisodeLine(f, isNext = f.index == next && row.state == DlState.DOWNLOADING) { onWanted(f.index, !f.wanted) } }
                } else {
                    seasons.forEach { (season, files) ->
                        SeasonGroup(
                            season,
                            files,
                            expanded = season in openSeasons,
                            onExpand = { openSeasons = if (season in openSeasons) openSeasons - season else openSeasons + season },
                            onWanted = onWanted,
                        ) { f -> EpisodeLine(f, isNext = f.index == next && row.state == DlState.DOWNLOADING) { onWanted(f.index, !f.wanted) } }
                    }
                }
            }
        }
        }
    }
    if (showDivider) Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(Ink.text.copy(alpha = 0.10f))
    )
    }
}

/**
 * One season of a pack: a circle that keeps or skips the whole season, its name, how many
 * of its chosen episodes are saved, and a fold to show or hide them.
 */
@Composable
private fun SeasonGroup(
    season: Int?,
    files: List<DlFile>,
    expanded: Boolean,
    onExpand: () -> Unit,
    onWanted: (Int, Boolean) -> Unit,
    episode: @Composable (DlFile) -> Unit,
) {
    val chosen = files.filter { it.wanted }
    val all = chosen.size == files.size
    val saved = chosen.count { it.saved }
    Column(Modifier.padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // All on → skip what is not saved yet; anything off → take the whole season.
            Tap({ files.filter { if (all) !it.saved else !it.wanted }.forEach { onWanted(it.index, !all) } }, shape = CircleShape) {
                Lc(
                    if (chosen.isEmpty()) L.drawable.lucide_ic_circle else if (all) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle_dashed,
                    Modifier.padding(6.dp),
                    tint = if (chosen.isEmpty()) Ink.faint else Ink.accent,
                    size = 20.dp,
                )
            }
            Tap(onExpand, Modifier.weight(1f), RoundedCornerShape(4.dp)) {
                Row(Modifier.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(season?.let { if (it == 0) "Specials" else "S${it.toString().padStart(2, '0')}" } ?: "Other files", Modifier.weight(1f), style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                    Text(
                        if (chosen.isEmpty()) "Skipped" else "$saved of ${chosen.size} saved",
                        Modifier.padding(end = 6.dp),
                        style = Type.meta.copy(fontSize = 12.sp, color = if (chosen.isNotEmpty() && saved == chosen.size) Ink.good else Ink.faint),
                    )
                    Lc(if (expanded) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, tint = Ink.muted, size = 30.dp)
                }
            }
        }
        if (expanded) Column(Modifier.padding(start = 12.dp)) { files.forEach { episode(it) } }
    }
}

/** An episode in a pack: a circle to keep or skip it, its tag, a thin bar, and where it stands. */
@Composable
private fun EpisodeLine(f: DlFile, isNext: Boolean, onToggle: () -> Unit) {
    val ep = parseEpisode(f.name)?.let { "S${it.season}:E${it.episode}" } ?: f.name
    val pct = if (f.size > 0) (f.done * 100 / f.size).toInt() else 0
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // A saved episode is on the phone already; there is nothing to skip.
        Tap({ if (!f.saved) onToggle() }, shape = CircleShape) {
            Lc(
                when {
                    f.saved -> L.drawable.lucide_ic_circle_check
                    f.wanted -> L.drawable.lucide_ic_circle_check
                    else -> L.drawable.lucide_ic_circle
                },
                Modifier.padding(6.dp),
                tint = when {
                    f.saved -> Ink.good
                    f.wanted -> Ink.accent
                    else -> Ink.faint
                },
                size = 20.dp,
            )
        }
        Text(ep, Modifier.width(64.dp).padding(start = 4.dp), style = Type.meta.copy(color = if (f.wanted) Ink.text else Ink.faint, fontWeight = FontWeight.SemiBold), maxLines = 1)
        // The room the line had, kept (the owner's choice): no line now, only the percentage at the end.
        Spacer(Modifier.weight(1f).padding(horizontal = 8.dp))
        Text(
            when {
                f.saved -> "Saved"
                !f.wanted -> "Skipped"
                isNext -> "$pct%  ·  next"
                else -> "$pct%"
            },
            Modifier.width(84.dp),
            style = Type.meta.copy(fontSize = 12.sp, color = if (f.saved) Ink.good else Ink.faint, textAlign = TextAlign.End),
            maxLines = 1,
        )
    }
}

/** "20.1 MB of 718 MB", as Grabber says it; null before the size is known. */
private fun sizes(row: LiveDownload): String? = if (row.total > 0) "${bytes(row.done)} of ${bytes(row.total)}" else null

/** A saved file's ⓘ, for a film or an episode of the catalogue only (it has an IMDb id): YouTube's and the Browser's files have none. */
private fun storyOf(f: Finished, open: (Finished) -> Unit): (() -> Unit)? = if (f.imdb?.startsWith("tt") == true) ({ open(f) }) else null

/** [file] handed to another app (a chat, Drive, another player): through the app's file provider, read-only. */
fun shareFile(context: android.content.Context, file: java.io.File, title: String) {
    runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(type).putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .putExtra(android.content.Intent.EXTRA_SUBJECT, title).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(android.content.Intent.createChooser(send, "Share $title").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun seasonOfLabel(label: String): Int? {
    val parsed = parseEpisode(label)?.season
    if (parsed != null) return parsed
    val m = Regex("\\bS(\\d{1,2})\\b", RegexOption.IGNORE_CASE).find(label)
    return m?.groupValues?.get(1)?.toIntOrNull()
}

private fun activeShowName(row: LiveDownload): String {
    val raw = row.job.label
    return if (raw.contains(" · ")) raw.substringBefore(" · ").trim() else raw.trim()
}

private fun activeGroupKey(row: LiveDownload): String {
    val season = row.job.epSeason ?: seasonOfLabel(row.job.label)
    return if (season != null) {
        val base = row.job.imdb ?: activeShowName(row).lowercase()
        "$base:S${season.toString().padStart(2, '0')}"
    } else {
        "single:" + row.job.uri
    }
}

private fun activeGroupTitle(row: LiveDownload): String {
    val season = row.job.epSeason ?: seasonOfLabel(row.job.label)
    val show = activeShowName(row)
    return if (season != null) "$show: S${season.toString().padStart(2, '0')}" else show
}

@Composable
private fun ActiveFolderGroup(
    groupKey: String,
    title: String,
    rows: List<LiveDownload>,
    onOptions: () -> Unit,
    renderRow: @Composable (LiveDownload) -> Unit,
    shape: androidx.compose.ui.graphics.Shape = DL_CARD,
    bottomGap: Dp = 8.dp,
    showDivider: Boolean = false,
    extraTop: Dp = 0.dp,
    extraBottom: Dp = 0.dp,
) {
    var open by rememberSaveable(groupKey) { mutableStateOf(false) }
    val activeCount = rows.count { it.state != DlState.PAUSED && it.state != DlState.FAILED }
    val failedCount = rows.count { it.state == DlState.FAILED }
    val pctAvg = rows.map { r -> if (r.total > 0) (r.done * 100L / r.total).toInt() else 0 }.average().toInt()
    val statusText = when {
        activeCount > 0 -> "$activeCount downloading  ·  $pctAvg%"
        failedCount > 0 -> "$failedCount failed  ·  $pctAvg%"
        else -> "Paused  ·  $pctAvg%"
    }
    fun toggleAll() {
        if (activeCount > 0) {
            rows.forEach { if (it.state != DlState.PAUSED && it.state != DlState.FAILED) Downloads.pause(it.job.uri) }
        } else {
            rows.forEach {
                if (it.state == DlState.PAUSED) Downloads.resume(it.job.uri)
                else if (it.state == DlState.FAILED) Downloads.retry(it.job.uri, byHand = true)
            }
        }
    }
    Box(Modifier.fillMaxWidth().padding(bottom = bottomGap)) {
    Column(
        Modifier.fillMaxWidth().clip(shape).frosted(shape, CARD_FACE)
            .padding(top = 8.dp + extraTop, bottom = 8.dp + extraBottom),
    ) {
        Tap({ open = !open }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), RoundedCornerShape(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilmBadge(L.drawable.lucide_ic_layers)
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
                    Text(title, Modifier.basicMarquee(), style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                    Text("${rows.size} episodes  ·  $statusText", style = Type.meta.copy(fontSize = 12.sp, color = Ink.muted))
                }
                Tap(::toggleAll, shape = CircleShape) {
                    Lc(
                        if (activeCount > 0) R.drawable.ic_pause_bars else L.drawable.lucide_ic_play,
                        Modifier.padding(8.dp),
                        tint = Ink.text,
                        size = 20.dp,
                    )
                }
                Tap(onOptions, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(8.dp), tint = Ink.muted, size = 20.dp)
                }
                Lc(if (open) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin, Modifier.padding(4.dp), tint = Ink.muted, size = 28.dp)
            }
        }
        if (open) {
            Column(Modifier.padding(top = 8.dp)) {
                rows.forEach { row -> renderRow(row) }
            }
        }
    }
    if (showDivider) Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(Ink.text.copy(alpha = 0.10f))
    )
    }
}

