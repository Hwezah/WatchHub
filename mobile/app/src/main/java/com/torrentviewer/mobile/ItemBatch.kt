package com.torrentviewer.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.AppScope
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Hit
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Title
import com.torrentviewer.core.Type
import com.torrentviewer.core.bytes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.composables.icons.lucide.R as L

/**
 * One thing a mixed batch can fetch: a film ([ep] null), or one episode of a series. My Listing holds both, so a
 * batch over it is a list of these rather than a list of titles — and the engine already takes either.
 */
data class BatchItem(val title: Title, val ep: Episode? = null) {
    /** Its own id in a scan: a title alone for a film, the episode too for a series. */
    val key get() = if (ep == null) title.imdb else "${title.imdb}:${ep.id}"

    /** What a row calls it: the film's name, or the show's with the episode it would get. */
    val label get() = if (ep == null) title.title else "${title.title} · ${com.torrentviewer.core.episodeTag(ep.season, ep.episode)}"
}

/** A collection's items, being gathered: each one's releases as they come in, by [BatchItem.key]. */
data class ItemScan(
    /** The watch order, collection or list this is for, so a scan left running isn't mistaken for another one's. */
    val key: String,
    val items: List<BatchItem>,
    val found: Map<String, List<Hit>> = emptyMap(),
    /** Items every source has answered for: their picks are final. */
    val finished: Set<String> = emptySet(),
    val at: Long = System.currentTimeMillis(),
    /** Held by the viewer, as a season scan can be: nothing is being asked for, but the finds are kept. */
    val paused: Boolean = false,
) {
    val checked get() = finished.size
    val done get() = finished.size >= items.size
}

/**
 * Batch downloads for a collection or watch order — the Marvel films in order, a trilogy, a TMDB collection — the
 * same idea as [SeasonBatch] with films in place of episodes. The gathering itself is [SeasonBatch.sources] with no
 * episode: one engine, so the link checks, the early stop on a light confirmed pick and the size floors (a film's
 * are three times an episode's) are the ones already tuned against real swarms.
 */
object ItemBatch {
    /** Items asked about at once, as a season's episodes are: more crowds the plugins' own slots and they time out. */
    private const val AT_ONCE = 2

    private val _scan = MutableStateFlow<ItemScan?>(null)
    val scan: StateFlow<ItemScan?> = _scan
    private var job: Job? = null

    /** Each plugin's time per item, as a season scan gives per episode: nobody sits watching a collection scan. */
    private const val SCAN_PROVIDER_MS = 150_000L

    /** Starts gathering [items]' sources, unless that's already under way or done for this collection. */
    fun begin(key: String, items: List<BatchItem>, again: Boolean = false) {
        val now = _scan.value
        if (!again && now != null && now.key == key && now.items.map { it.key } == items.map { it.key }) return
        // Something Cinemeta wouldn't answer for has no name to search by, so it can't be in the batch.
        val wanted = items.filter { it.title.imdb.isNotEmpty() && it.title.title.isNotEmpty() }.distinctBy { it.key }
        job?.cancel()
        if (again) com.torrentviewer.core.forgetStreams()
        val mine = ItemScan(key, wanted)
        _scan.value = mine
        launchScan(key, mine.at, wanted, again)
    }

    /** The gathering itself, apart from [begin] so [resume] can start it again over the items that never answered. */
    private fun launchScan(key: String, at: Long, wanted: List<BatchItem>, again: Boolean = false) {
        val gate = Semaphore(AT_ONCE)
        fun put(item: BatchItem, hits: List<Hit>, final: Boolean) = synchronized(this@ItemBatch) {
            _scan.value = _scan.value?.takeIf { it.key == key && it.at == at }?.let {
                it.copy(found = it.found + (item.key to mergedHits(it.found[item.key].orEmpty(), hits)), finished = if (final) it.finished + item.key else it.finished - item.key)
            }
        }
        // Off the main thread, as a season's is: ranking hundreds of releases per item there makes the app stutter.
        job = AppScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            if (again) com.torrentviewer.mobile.cs.CsPlugins.forgetPages()
            kotlinx.coroutines.coroutineScope {
                for (item in wanted) launch {
                    val hits = gate.withPermit { SeasonBatch.sources(item.title, item.ep, providerMs = SCAN_PROVIDER_MS) { partial -> put(item, partial, final = false) } }
                    put(item, hits, final = true)
                }
            }
        }
    }

    /** Stops the scan and keeps what it found, as [SeasonBatch.stop] does: the items still out are marked answered. */
    fun stop() {
        job?.cancel()
        _scan.value = _scan.value?.let { it.copy(finished = it.items.map { item -> item.key }.toSet(), paused = false) }
    }

    /** Held where it is, as [SeasonBatch.pause] holds a season's: the finds stay and [resume] takes up the rest. */
    fun pause() {
        job?.cancel()
        _scan.value = _scan.value?.copy(paused = true)
    }

    /** Takes up a paused scan, asking only about the items that never finished. */
    fun resume() {
        val now = _scan.value?.takeIf { it.paused } ?: return
        val left = now.items.filter { it.key !in now.finished }
        if (left.isEmpty()) {
            _scan.value = now.copy(paused = false, finished = now.items.map { it.key }.toSet())
            return
        }
        _scan.value = now.copy(paused = false)
        launchScan(now.key, now.at, left)
    }

    /** Queues every picked release; how many went. Each item is its own download, named after what it is. */
    fun download(picks: List<Pair<BatchItem, Hit>>, paused: Boolean = false): Int {
        val at = _scan.value?.at ?: System.currentTimeMillis()
        picks.forEach { (item, hit) -> Downloads.add(downloadJob(hit, item.title, item.ep, foundAt = at).copy(paused = paused)) }
        return picks.size
    }
}

/**
 * Download a whole collection or list: the same filters a season has — resolution, codec, format, built-in
 * subtitles, source — over the sources found for every item, with what each one would get. Anything already saved
 * on the phone starts ticked off, and the download asks once before queueing, since these are a lot of files.
 * [unit] is what one of them is called in the words here: a collection's are films, a list's are a mixture.
 */
@Composable
fun ItemBatchSheet(
    name: String,
    key: String,
    items: List<BatchItem>,
    say: (String) -> Unit,
    onDismiss: () -> Unit,
    external: Boolean = false,
    sendTo: Downloader = Downloader.Default,
    unit: String = "item",
) {
    val units = unit + "s"
    val context = androidx.compose.ui.platform.LocalContext.current
    /** The app the links go to passes their headers on (Grabber): links that need a Referer can go too. */
    val headersGo = remember(sendTo) { external && ExternalDownloaders.sendsHeaders(context, sendTo) }
    /** The app the links go to opens torrents (1DM does): magnets can go too. */
    val magnetsGo = remember(sendTo) { external && ExternalDownloaders.takesMagnets(context, sendTo) }
    LaunchedEffect(key, items) { ItemBatch.begin(key, items) }
    val scanned by ItemBatch.scan.collectAsState()
    val scan = scanned?.takeIf { it.key == key }
    var filter by remember(key) {
        mutableStateOf(BatchFilter(qualities = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            .sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }.take(1).toSet()))
    }
    val prefs = downloadPrefs()
    var showPlan by remember { mutableStateOf(true) }
    /** Items ticked off by hand (their keys): left out of the download and the send. */
    var skipped by remember(key) { mutableStateOf(emptySet<String>()) }
    /** Download pressed: the row asks once before a franchise's worth of files is queued. There's no undo. */
    var confirming by remember(key) { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Downloader?>(null) }
    /** Which of these already have a copy on the phone — the film itself, or that very episode; ticked off. */
    val already = remember(scan?.items) {
        scan?.items.orEmpty().filter { Downloads.copyOf(it.title.imdb, it.ep?.let { e -> com.torrentviewer.core.Ep(e.season, e.episode) }) != null }.map { it.key }.toSet()
    }
    var seeded by remember(key) { mutableStateOf(false) }
    // What is already saved is left out from the start, as a season's episodes are: running a collection batch twice
    // would otherwise fetch a second copy of every film already on the phone. One tap below puts any of them back.
    LaunchedEffect(already) {
        if (seeded || scan?.items.isNullOrEmpty()) return@LaunchedEffect
        seeded = true
        skipped = already
    }

    BottomSheet("Download $name", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = CARD).padding(bottom = 12.dp)) {
            if (scan == null) {
                LoadingLine("Starting…", Modifier.padding(bottom = 12.dp))
                return@Column
            }
            /** What the plan may take: for another app, the links it can actually be handed. */
            fun usableFor(hits: List<Hit>): List<Hit> {
                if (!external) return hits
                return hits.filter { (it.direct || magnetsGo) && (headersGo || it.headers.isEmpty()) }.ifEmpty { hits }
            }
            // The count at one end, hold and stop at the other, as a season batch has: a collection is a long scan.
            if (!scan.done) ScanLine(
                (if (scan.paused) "Paused · " else "Checking $units · ") + "${scan.checked} of ${scan.items.size}",
                Modifier.padding(bottom = 12.dp),
                paused = scan.paused,
                onPause = { if (scan.paused) ItemBatch.resume() else ItemBatch.pause() },
                onStop = { ItemBatch.stop() },
            )
            val all = prefs.usable(scan.found.values.flatten())
            if (scan.done && all.none(::batchable)) {
                EmptyNote("Nothing downloadable was found for these $units.")
                return@Column
            }

            // The same five rows a season has, each offering only what was found and how many films it can fill.
            val options = remember(scan, filter, external, headersGo, magnetsGo) {
                val each = scan.found.values.map { hits -> usableFor(prefs.usable(hits)) }
                listOf(
                    episodeOptions(each, filter.copy(quality = null, qualities = emptySet())) { it.quality },
                    episodeOptions(each, filter.copy(codec = null)) { it.codec },
                    episodeOptions(each, filter.copy(format = null)) { it.format },
                    episodeOptions(each, filter.copy(subsOnly = false)) { if (it.subs) "With subs" else null },
                    episodeOptions(each, filter.copy(source = null)) { it.source },
                )
            }
            val foundMap = options[0].toMap()
            val settingsRes = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            val allRes = (settingsRes + filter.qualities).distinct().sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }
            if (allRes.isNotEmpty()) {
                Text("Resolution", Modifier.padding(top = 8.dp, bottom = 6.dp), style = Type.overline.copy(color = Ink.faint))
                val chosenRes = filter.qualities.firstOrNull()
                val values = listOf<String?>(null) + allRes
                BarChoices(listOf("Any") + allRes.map { q -> "$q · ${foundMap[q] ?: 0}" }, values.indexOf(chosenRes).takeIf { it >= 0 }) { i ->
                    val picked = values[i]
                    filter = filter.copy(qualities = if (picked == null || filter.qualities == setOf(picked)) emptySet() else setOf(picked))
                    if (picked != null && (foundMap[picked] ?: 0) == 0) { say("Looking again for $picked…"); ItemBatch.begin(key, items, again = true) }
                }
            }
            FilterRow("Codec", options[1], filter.codec) { filter = filter.copy(codec = it) }
            FilterRow("Format", options[2], filter.format) { filter = filter.copy(format = it) }
            FilterRow("Subtitles", options[3], if (filter.subsOnly) "With subs" else null) { filter = filter.copy(subsOnly = it != null) }
            FilterRow("Source", options[4], filter.source, label = { if (it == "Link") "Direct link" else it }) { filter = filter.copy(source = it) }

            val plan = remember(scan, filter, prefs, external, headersGo, magnetsGo) {
                scan.items.map { item ->
                    val from = usableFor(scan.found[item.key].orEmpty())
                    item to if (filter == BatchFilter()) seasonPick(from, prefs) else batchPick(from, filter, prefs.direct, prefs)
                }
            }
            val picks = plan.mapNotNull { (item, hit) -> hit?.takeIf { item.key !in skipped }?.let { item to it } }
            val known = picks.sumOf { it.second.size }
            Text(
                "Matches ${picks.size} of ${scan.items.size} $units" +
                    (if (known > 0) " · about ${bytes(known)}" else "") +
                    (if (picks.any { it.second.size == 0L }) " + some of unknown size" else ""),
                Modifier.padding(top = 6.dp), style = Type.body.copy(fontWeight = FontWeight.SemiBold),
            )
            val haveN = plan.count { (item, _) -> item.key in already && item.key in skipped }
            if (haveN > 0) Text("$haveN already on your phone, left out", Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.download))
            val missing = plan.filter { it.second == null && it.first.key in scan.finished }.map { it.first.label }
            if (missing.isNotEmpty()) Text(
                "No match for ${missing.joinToString(", ")}" + if (!scan.done) " yet" else "",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // A film is three times an episode, so a franchise runs to a lot: the numbers are said here, before the
            // button, rather than left to a help sheet. Links from plugins expire, which a long queue runs into.
            Text(
                "This is a long scan and a lot of files — links from plugins expire, so the last of them may need a reload in Downloads.",
                Modifier.padding(top = 10.dp), style = Type.meta.copy(color = Ink.warn, fontSize = 12.sp),
            )

            Button(
                if (showPlan) "Hide what each one gets" else "Show what each one gets", { showPlan = !showPlan },
                Modifier.padding(top = 14.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_list_video, tall = true,
            )
            if (showPlan) plan.forEach { (item, hit) ->
                val t = hit?.let(::traitsOf)
                val on = hit != null && item.key !in skipped
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tap({ if (hit != null) skipped = if (item.key in skipped) skipped - item.key else skipped + item.key }, shape = CircleShape) {
                        Lc(
                            if (on) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                            Modifier.padding(6.dp), tint = if (on) Ink.download else Ink.faint, size = 20.dp,
                        )
                    }
                    Column(Modifier.padding(start = 4.dp)) {
                        Text(item.label, style = Type.meta.copy(color = if (on) Ink.text else Ink.faint, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (hit == null) (if (item.key in scan.finished) "—" else "searching…") else
                                listOfNotNull(hit.quality, t?.format?.takeIf { it != UNKNOWN }, bytes(hit.size).takeIf { hit.size > 0 }, hit.addon.ifEmpty { null }).joinToString(" · "),
                            style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (item.key in already && item.key in skipped) Text(
                            "already saved — tap to get it again", style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
                        )
                    }
                }
            }

            val many = "${picks.size} $unit${if (picks.size == 1) "" else "s"}"
            fun send(to: Downloader) {
                if (picks.isEmpty()) return
                val handed = sendLinks(context, picks.map { it.second }, name, to, picks.map { it.first.label })
                ExternalDownloaders.note(handed, many = true)?.let(say)
                if (handed != Handed.Failed) onDismiss()
            }
            LaunchedEffect(chosen) { chosen?.let { chosen = null; send(it) } }
            if (!external && picks.isNotEmpty()) {
                fun queue(paused: Boolean) {
                    ItemBatch.download(picks, paused = paused)
                    say(if (paused) "Added $many of $name to Downloads, paused — tap ▶ there to start" else "Downloading $many of $name — see Downloads")
                    onDismiss()
                }
                // The confirm stands in the buttons' own place, so the numbers it asks about stay in view.
                if (confirming) {
                    Text("Queue $many now?", Modifier.padding(top = 16.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                    Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Button("Not yet", { confirming = false }, Modifier.weight(1f), icon = L.drawable.lucide_ic_x, primary = true)
                        Button("Download", { queue(paused = false) }, Modifier.weight(1f), icon = R.drawable.ic_download, fill = Ink.download)
                    }
                } else Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    // Add queues them paused, so it starts nothing and asks nothing.
                    Button("Add", { queue(paused = true) }, Modifier.weight(1f), icon = L.drawable.lucide_ic_plus, primary = true)
                    Button("Download", { confirming = true }, Modifier.weight(1f), icon = R.drawable.ic_download, fill = Ink.download)
                }
            } else Button(
                if (picks.isEmpty()) "Nothing matches" else "Send $many to Downloader",
                { if (picks.isNotEmpty() && external) send(sendTo) },
                Modifier.padding(top = 16.dp).fillMaxWidth(), icon = if (external) L.drawable.lucide_ic_external_link else R.drawable.ic_download,
                fill = Ink.download.takeIf { picks.isNotEmpty() },
                onLongClick = { if (external && picks.isNotEmpty()) choosing = true },
            )
            if (external && picks.isNotEmpty()) Text(
                "Long tap for share and download options!",
                Modifier.fillMaxWidth().padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (scan.done) BareButton("Ask Every Source Again", { ItemBatch.begin(key, items, again = true) }, Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth(), L.drawable.lucide_ic_rotate_cw)
        }
    }
    if (choosing) DownloaderSheet(ExternalDownloaders.sendProbe(), many = true, onPick = { chosen = it }, onDismiss = { choosing = false })
}

/**
 * Batch over My Listing or Favourites, which hold films and series side by side. A series can't be taken whole here
 * — a list of five shows is thousands of episodes — so each one contributes the **one episode you'd watch next**
 * (where you stopped, or its first), which is what a list like this is for: filling the phone with what comes next.
 * The films come as themselves. Which of the two groups goes in is picked on the way through, since wanting the
 * films and not the episodes (or the reverse) is the common case.
 *
 * It resolves each saved title first — a saved row knows only a name and an id, not the episodes — and shows that
 * as it goes rather than opening on an empty sheet.
 */
@Composable
fun ListBatchFlow(name: String, listed: List<Title>, watch: com.torrentviewer.core.Watch, onDismiss: () -> Unit) {
    val history by com.torrentviewer.core.History.items.collectAsState()
    val stremio by com.torrentviewer.core.WatchedEverywhere.collectAsState(com.torrentviewer.core.Stremio.library.value)
    /** Each saved title's full entry, filled in as it answers, so the count climbs instead of sitting at nothing. */
    val full by androidx.compose.runtime.produceState(emptyMap<String, Title>(), listed) {
        value = emptyMap()
        kotlinx.coroutines.coroutineScope {
            listed.forEach { t ->
                launch {
                    val got = com.torrentviewer.core.Meta.title(t.imdb, t.kind) ?: return@launch
                    // A series with no episode list yet gets TMDB's, as a title page does: without it there is no
                    // "next episode" to fetch, and the show would silently drop out of the batch.
                    val withEps = if (got.isSeries && got.episodes.isEmpty()) {
                        com.torrentviewer.core.Tmdb.episodes(got.imdb).takeIf { it.isNotEmpty() }?.let { got.copy(episodes = it) } ?: got
                    } else got
                    value = value + (t.imdb to withEps)
                }
            }
        }
    }
    val ready = full.size >= listed.size
    // A film is itself; a series is wherever you left it, else its first episode. Only what has aired, so a show
    // you are up to date with contributes nothing rather than an episode that doesn't exist yet.
    val films = remember(full) { full.values.filter { !it.isSeries }.map { BatchItem(it) } }
    val nextEps = remember(full, history, stremio) {
        full.values.filter { it.isSeries }.mapNotNull { t ->
            val aired = com.torrentviewer.core.airedBy(t.episodes.filter { it.season > 0 })
            val next = com.torrentviewer.core.continueEpisode(t, history, stremio)?.takeIf { e -> aired.any { it.id == e.id } }
                ?: aired.minWithOrNull(compareBy({ it.season }, { it.episode }))
            next?.let { BatchItem(t, it) }
        }
    }
    /** 0 films, 1 next episodes, 2 both. Both by default: the list as a whole is what was asked for. */
    var scope by remember { mutableStateOf(2) }
    var asking by remember { mutableStateOf(true) }
    var external by remember { mutableStateOf(false) }
    var sendTo by remember { mutableStateOf<Downloader>(Downloader.Default) }
    val picked = when (scope) {
        0 -> films
        1 -> nextEps
        else -> films + nextEps
    }
    if (asking) {
        // Still reading the list: a sheet that says so, rather than counts that climb under the viewer's thumb while
        // they are choosing — a scope tapped against "3 films" that turns into "11 films" is a tap they didn't make.
        if (!ready) BottomSheet("Download $name", onDismiss) {
            Column(Modifier.padding(horizontal = CARD).padding(bottom = 20.dp)) {
                // The same shape as a scan's line, with only the way out: this is a short read of the list's details,
                // so there's nothing worth holding half-done — a ✕ here simply closes the sheet.
                ScanLine("Reading your list · ${full.size} of ${listed.size}", onStop = onDismiss)
            }
        } else DownloadChoice(
            "$name · ${picked.size} to get, each your preferred resolution or the nearest found",
            onInternal = { external = false; asking = false },
            onExternal = { to -> external = true; sendTo = to; asking = false },
            // Only a real dismissal closes the flow: picking a downloader leaves [asking] false and the batch sheet
            // takes over here, in the same composable, rather than this whole thing being taken off the screen.
            onDismiss = { if (asking) onDismiss() },
            internalNote = "Pick the filters, see each file",
            externalNote = "Every link at once",
            probe = ExternalDownloaders.sendProbe(),
            // Said here, where the choice is made: a series in a list gives one episode, not the whole show.
            disclaimer = if (nextEps.isEmpty()) "Resolutions come from Settings → Preferred download."
            else "Each series gives the one episode you'd watch next, not the whole show. Resolutions come from Settings → Preferred download.",
            // "Shows", not "Next episodes": the number is how many shows are in the list, not how many episodes come
            // of it, and reading it as episodes made 20 films beside 3 look like a strange batch. What one show gives
            // is the green line under the tiles, which is where it belongs.
            scopes = if (films.isEmpty() || nextEps.isEmpty()) emptyList()
            else listOf("Films · ${films.size}", "Shows · ${nextEps.size}", "Both · ${films.size + nextEps.size}"),
            scopeAt = scope,
            onScope = { scope = it },
        )
    } else ItemBatchSheet(
        name, "list:$name:$scope", picked,
        say = { watch.notes.tryEmit(it) }, onDismiss = onDismiss, external = external, sendTo = sendTo,
        unit = when (scope) { 0 -> "film"; 1 -> "episode"; else -> "item" },
    )
}
