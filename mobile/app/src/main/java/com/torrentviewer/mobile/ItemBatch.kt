package com.torrentviewer.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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

    /** Every run under way, as [SeasonBatch] keeps them: a scan can be added to, so a stop has to reach them all. */
    private val jobs = mutableListOf<Job>()

    private fun stopJobs() = synchronized(jobs) { jobs.forEach { it.cancel() }; jobs.clear() }

    /** Each plugin's time per item, as a season scan gives per episode: nobody sits watching a collection scan. */
    private const val SCAN_PROVIDER_MS = 150_000L

    /**
     * What the viewer has ticked, by [BatchItem.key]. It lives here rather than in the sheet because it has to hold
     * across everything the sheet does: moving between a show's seasons and its tabs, the scan's own state arriving,
     * even the sheet being closed and opened again. Ticking a season, moving to the next and coming back used to
     * come back to nothing (the owner caught it), and the whole point is to tick several seasons, then Start.
     */
    private val _ticked = MutableStateFlow<Set<String>>(emptySet())
    val ticked: StateFlow<Set<String>> = _ticked

    /** The batch the ticks belong to, so another list's sheet starts afresh instead of inheriting them. */
    private var tickedFor: String? = null

    /**
     * The ticks a batch starts with, set once per [key]: the films, less anything already on the phone. A show's
     * episodes start unticked — a few shows are hundreds of episodes, and Start only asks about what is ticked.
     */
    fun seedTicks(key: String, items: List<BatchItem>, already: Set<String>) {
        if (tickedFor == key) return
        tickedFor = key
        val films = items.filter { it.ep == null && it.key !in already }
        val firstSeasonEps = items.filter { it.ep != null }
            .groupBy { it.title.imdb }
            .values.flatMap { eps ->
                val firstSeason = eps.mapNotNull { it.ep?.season }.filter { it > 0 }.minOrNull()
                    ?: eps.mapNotNull { it.ep?.season }.minOrNull()
                eps.filter { it.ep?.season == firstSeason && it.key !in already }
            }
        _ticked.value = (films + firstSeasonEps).map { it.key }.toSet()
    }

    /** Ticks or unticks [keys] — one row, or a whole season at once. */
    fun tick(keys: Collection<String>, on: Boolean) {
        _ticked.value = if (on) _ticked.value + keys else _ticked.value - keys.toSet()
    }

    /**
     * Starts gathering sources for exactly [items], throwing away any earlier scan. Nothing calls this as a sheet
     * opens (the owner's rule: no sheet goes looking on its own) — it is the Start button, over what is ticked.
     */
    fun begin(key: String, items: List<BatchItem>, again: Boolean = false) {
        // Something Cinemeta wouldn't answer for has no name to search by, so it can't be in the batch.
        val wanted = items.filter { it.title.imdb.isNotEmpty() && it.title.title.isNotEmpty() }.distinctBy { it.key }
        if (wanted.isEmpty()) return
        stopJobs()
        if (again) com.torrentviewer.core.forgetStreams()
        val mine = ItemScan(key, wanted)
        _scan.value = mine
        launchScan(key, mine.at, wanted, again)
    }

    /** More ticked after a scan started: only the new ones are asked about, and what was found already stays. */
    fun add(key: String, items: List<BatchItem>) {
        val now = _scan.value?.takeIf { it.key == key }
        if (now == null) { begin(key, items); return }
        val more = items.filter { i -> i.title.imdb.isNotEmpty() && i.title.title.isNotEmpty() && now.items.none { it.key == i.key } }.distinctBy { it.key }
        if (more.isEmpty()) return
        _scan.value = now.copy(items = now.items + more, paused = false)
        launchScan(key, now.at, more)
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
        val run = AppScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            if (again) com.torrentviewer.mobile.cs.CsPlugins.forgetPages()
            kotlinx.coroutines.coroutineScope {
                for (item in wanted) launch {
                    val hits = gate.withPermit { SeasonBatch.sources(item.title, item.ep, providerMs = SCAN_PROVIDER_MS) { partial -> put(item, partial, final = false) } }
                    put(item, hits, final = true)
                }
            }
        }
        synchronized(jobs) { jobs.removeAll { it.isCompleted }; jobs += run }
    }

    /** Stops the scan and keeps what it found, as [SeasonBatch.stop] does: the items still out are marked answered. */
    fun stop() {
        stopJobs()
        _scan.value = _scan.value?.let { it.copy(finished = it.items.map { item -> item.key }.toSet(), paused = false) }
    }

    /** Held where it is, as [SeasonBatch.pause] holds a season's: the finds stay and [resume] takes up the rest. */
    fun pause() {
        stopJobs()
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
    val scanned by ItemBatch.scan.collectAsState()
    val scan = scanned?.takeIf { it.key == key }
    /** What has been asked about so far (nothing until Start), what each one found, and which are answered. */
    val asked = remember(scan?.items) { scan?.items.orEmpty().map { it.key }.toSet() }
    val found = scan?.found.orEmpty()
    val finished = scan?.finished.orEmpty()
    var filter by remember(key) {
        mutableStateOf(BatchFilter(qualities = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            .sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }.take(1).toSet()))
    }
    val prefs = downloadPrefs()
    var showPlan by remember { mutableStateOf(true) }
    /** Which of these already have a copy on the phone — the film itself, or that very episode. */
    val already = remember(items) {
        items.filter { Downloads.copyOf(it.title.imdb, it.ep?.let { e -> com.torrentviewer.core.Ep(e.season, e.episode) }) != null }.map { it.key }.toSet()
    }
    // What is ticked is kept by [ItemBatch], not here: it has to hold while you move between a show's seasons and
    // its tabs, which is how several seasons are ticked before Start (the owner's ask).
    remember(key, items, already) { ItemBatch.seedTicks(key, items, already) }
    val chosen by ItemBatch.ticked.collectAsState()
    /** Download pressed: the row asks once before a franchise's worth of files is queued. There's no undo. */
    var confirming by remember(key) { mutableStateOf(false) }
    /** The Send button held: the "Download With" sheet over this one, and the app picked in it. */
    var choosing by remember { mutableStateOf(false) }
    var chosenApp by remember { mutableStateOf<Downloader?>(null) }

    /**
     * The plan list's tabs: the films under one, then one per show — rather than a flat stack where three shows'
     * episodes run into each other. Under a show, its seasons are a second row, as the season sheet has.
     */
    val groups = remember(items) {
        val films = items.filter { it.ep == null }
        buildList<Pair<String, List<BatchItem>>> {
            if (films.isNotEmpty()) add("Films · ${films.size}" to films)
            items.filter { it.ep != null }.groupBy { it.title.imdb }.forEach { (_, eps) ->
                add(eps.first().title.title to eps.sortedWith(compareBy({ it.ep?.season ?: 0 }, { it.ep?.episode ?: 0 })))
            }
        }
    }
    var groupAt by remember(key) { mutableStateOf(0) }
    val group = groups.getOrNull(groupAt.coerceIn(0, (groups.size - 1).coerceAtLeast(0)))
    val seasons = remember(group) { group?.second.orEmpty().mapNotNull { it.ep?.season }.distinct().sorted() }
    var seasonAt by remember(key, groupAt) { mutableStateOf(seasons.firstOrNull()) }
    /** The rows on screen: one tab's items, and under a show one season's. Everything ticked still counts. */
    val visible = group?.second.orEmpty().filter { it.ep == null || seasonAt == null || it.ep.season == seasonAt }

    /** What the plan may take: for another app, the links it can actually be handed. */
    fun usableFor(hits: List<Hit>): List<Hit> {
        if (!external) return hits
        return hits.filter { (it.direct || magnetsGo) && (headersGo || it.headers.isEmpty()) }.ifEmpty { hits }
    }

    BottomSheet("Download $name", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = CARD).padding(bottom = 12.dp)) {
            if (items.isEmpty()) {
                EmptyNote("Nothing here to fetch.")
                return@Column
            }
            // Nothing is searched for until this is tapped (the owner's rule): a sheet opened while you are still
            // making up your mind costs nothing, and a show's seasons ticked later cost only those seasons.
            val toScan = items.filter { it.key in chosen && it.key !in asked }
            if (toScan.isNotEmpty()) StartScanLine(
                "Find sources · ${toScan.size} ${if (toScan.size == 1) unit else units}" + if (asked.isEmpty()) "" else " more",
                Modifier.padding(bottom = 12.dp),
            ) { ItemBatch.add(key, toScan) }
            // The count at one end, hold and stop at the other, as a season batch has: a collection is a long scan.
            if (scan != null && !scan.done) ScanLine(
                (if (scan.paused) "Paused · " else "Checking $units · ") + "${scan.checked} of ${scan.items.size}",
                Modifier.padding(bottom = 12.dp),
                paused = scan.paused,
                onPause = { if (scan.paused) ItemBatch.resume() else ItemBatch.pause() },
                onStop = { ItemBatch.stop() },
            )
            val all = prefs.usable(found.values.flatten())
            if (scan != null && scan.done && all.none(::batchable)) EmptyNote("Nothing downloadable was found for these $units.")

            // The same five rows a season has, each offering only what was found and how many films it can fill.
            val options = remember(found, filter, external, headersGo, magnetsGo) {
                val each = found.values.map { hits -> usableFor(prefs.usable(hits)) }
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
                Text("Resolution", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), style = Type.label.copy(color = Ink.faint), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                val chosenRes = filter.qualities.firstOrNull()
                val values = listOf<String?>(null) + allRes
                BarChoices(listOf("Any") + allRes.map { q -> "$q · ${foundMap[q] ?: 0}" }, values.indexOf(chosenRes).takeIf { it >= 0 }) { i ->
                    val picked = values[i]
                    filter = filter.copy(qualities = if (picked == null || filter.qualities == setOf(picked)) emptySet() else setOf(picked))
                    // Only worth asking again once something has been asked at all, and only about what is ticked.
                    if (picked != null && asked.isNotEmpty() && (foundMap[picked] ?: 0) == 0) {
                        say("Looking again for $picked…")
                        ItemBatch.begin(key, items.filter { it.key in chosen }, again = true)
                    }
                }
            }
            FilterRow("Codec", options[1], filter.codec) { filter = filter.copy(codec = it) }
            FilterRow("Format", options[2], filter.format) { filter = filter.copy(format = it) }
            FilterRow("Subtitles", options[3], if (filter.subsOnly) "With subs" else null) { filter = filter.copy(subsOnly = it != null) }
            FilterRow("Source", options[4], filter.source, label = { if (it == "Link") "Direct link" else it }) { filter = filter.copy(source = it) }

            val plan = remember(found, filter, prefs, external, headersGo, magnetsGo, items) {
                items.map { item ->
                    val from = usableFor(found[item.key].orEmpty())
                    item to if (filter == BatchFilter()) seasonPick(from, prefs) else batchPick(from, filter, prefs.direct, prefs)
                }
            }
            val hitOf = remember(plan) { plan.toMap() }
            val picks = plan.mapNotNull { (item, hit) -> hit?.takeIf { item.key in chosen }?.let { item to it } }
            val known = picks.sumOf { it.second.size }
            Text(
                "Matches ${picks.size} of ${chosen.size} ticked $units" +
                    (if (known > 0) " · about ${bytes(known)}" else "") +
                    (if (picks.any { it.second.size == 0L }) " + some of unknown size" else ""),
                Modifier.padding(top = 6.dp), style = Type.body.copy(fontWeight = FontWeight.SemiBold),
            )
            val haveN = items.count { it.key in already && it.key !in chosen }
            if (haveN > 0) Text("$haveN already on your phone, left out", Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.download))
            val missing = plan.filter { it.second == null && it.first.key in finished && it.first.key in chosen }.map { it.first.label }
            if (missing.isNotEmpty()) Text(
                "No match for ${missing.joinToString(", ")}" + if (scan?.done != true) " yet" else "",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // A film is three times an episode, so a franchise runs to a lot: the numbers are said here, before the
            // button, rather than left to a help sheet. Links from plugins expire, which a long queue runs into.
            Text(
                "This is a long scan and a lot of files — links from plugins expire, so the last of them may need a reload in Downloads.",
                Modifier.padding(top = 10.dp), style = Type.meta.copy(color = Ink.warn, fontSize = 12.sp),
            )

            RevealLine(
                "What each one gets", L.drawable.lucide_ic_list_video, showPlan, Modifier.padding(top = 10.dp),
            ) { showPlan = !showPlan }
            if (showPlan && groups.size > 1) BarChoices(groups.map { it.first }, groupAt, Modifier.padding(top = 10.dp)) { groupAt = it }
            // Only what is shown changes — an episode ticked in season 5 stays ticked while you look at season 1.
            if (showPlan && seasons.size > 1) SeasonTabs(seasons, seasonAt, Modifier.padding(top = 10.dp, bottom = 2.dp)) { seasonAt = it }
            // A whole season in one tap, which is what a batch is for: ticking twenty episodes by hand is not.
            if (showPlan && visible.size > 1) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val keys = visible.map { it.key }
                val allOn = keys.all { it in chosen }
                Tap({ ItemBatch.tick(keys, !allOn) }, shape = RoundedCornerShape(4.dp)) {
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(
                            if (allOn) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                            tint = if (allOn) Ink.download else Ink.faint, size = 24.dp,
                        )
                        Text(if (allOn) "  Tick none of these" else "  Tick all ${visible.size} of these", style = Type.meta.copy(color = Ink.muted))
                    }
                }
            }
            if (showPlan) visible.forEach { item ->
                val hit = hitOf[item]
                val t = hit?.let(::traitsOf)
                val on = item.key in chosen
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tap({ ItemBatch.tick(listOf(item.key), !on) }, shape = CircleShape) {
                        Lc(
                            if (on) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                            Modifier.padding(6.dp), tint = if (on) Ink.download else Ink.faint, size = 20.dp,
                        )
                    }
                    Column(Modifier.padding(start = 4.dp)) {
                        // What it is and how it stands on one line, parted by a dot (the owner's ask): two lines per
                        // episode turned a season into a wall of rows you had to scroll past to reach the buttons.
                        // Under a show's tab the name is the tab, so the row names only the episode.
                        val what = if (item.ep == null) item.label else com.torrentviewer.core.episodeTag(item.ep.season, item.ep.episode)
                        val how = when {
                            hit != null -> listOfNotNull(hit.quality, t?.format?.takeIf { it != UNKNOWN }, bytes(hit.size).takeIf { hit.size > 0 }, hit.addon.ifEmpty { null }).joinToString(" · ")
                            item.key !in asked -> if (on) "waiting for Start" else "not ticked"
                            // Why it came back with nothing, not a bare dash: these are the viewer's own rules
                            // ruling it out as often as they are a thing nobody has (the owner's ask).
                            item.key in finished -> "— " + whyNoPick(found[item.key].orEmpty(), usableFor(prefs.usable(found[item.key].orEmpty())), filter, external)
                            else -> "searching…"
                        }
                        // The name holds still and only the grey half slides (the owner's ask): a long release line
                        // is read by dragging it, and a name that moved with it would be the thing you lost.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                what, style = Type.meta.copy(color = if (on) Ink.text else Ink.faint, fontWeight = FontWeight.SemiBold),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (how.isNotEmpty()) Text(
                                "  ·  $how",
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                style = Type.meta.copy(color = Ink.faint), maxLines = 1, softWrap = false,
                            )
                        }
                        if (item.key in already && !on) Text(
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
            LaunchedEffect(chosenApp) { chosenApp?.let { chosenApp = null; send(it) } }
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
            } else if (picks.isEmpty()) {
                // Plain borderless status text with a small dash underneath instead of a heavy boxed button.
                Column(
                    Modifier.padding(top = 18.dp, bottom = 6.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (scan?.done == true) "Nothing matches" else "Nothing matches yet",
                        style = Type.label.copy(color = Ink.muted, fontWeight = FontWeight.Medium),
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.width(28.dp).height(2.dp).clip(RoundedCornerShape(50)).background(Ink.faint.copy(alpha = 0.55f)))
                }
            } else Button(
                "Send $many to Downloader",
                { if (external) send(sendTo) },
                Modifier.padding(top = 16.dp).fillMaxWidth(), icon = if (external) L.drawable.lucide_ic_external_link else R.drawable.ic_download,
                fill = Ink.download,
                onLongClick = { if (external) choosing = true },
            )
            if (external && picks.isNotEmpty()) Text(
                "Long tap for share and download options!",
                Modifier.fillMaxWidth().padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (scan?.done == true) BareButton(
                "Ask Every Source Again", { ItemBatch.begin(key, items.filter { it.key in chosen }, again = true) },
                Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth(), L.drawable.lucide_ic_rotate_cw,
            )
        }
    }
    if (choosing) DownloaderSheet(ExternalDownloaders.sendProbe(), many = true, onPick = { chosenApp = it }, onDismiss = { choosing = false })
}

/**
 * Batch over My Listing or Favourites, which hold films and series side by side. Each show brings **every episode it
 * has aired** (the owner's rule: no "next episode" anywhere — this is for batch downloads), and the sheet puts the
 * films under one tab and each show under its own, with its seasons as a second row. Nothing is searched for until
 * Start is tapped there, so a list of five shows costs nothing to open. Which of the two groups goes in is picked on
 * the way through, since wanting the films and not the shows (or the reverse) is the common case.
 *
 * It resolves each saved title first — a saved row knows only a name and an id, not the episodes — and shows that
 * as it goes rather than opening on an empty sheet.
 */
@Composable
fun ListBatchFlow(name: String, listed: List<Title>, watch: com.torrentviewer.core.Watch, onDismiss: () -> Unit) {
    /** Each saved title's full entry, filled in as it answers, so the count climbs instead of sitting at nothing. */
    val full by androidx.compose.runtime.produceState(emptyMap<String, Title>(), listed) {
        value = emptyMap()
        kotlinx.coroutines.coroutineScope {
            listed.forEach { t ->
                launch {
                    val got = com.torrentviewer.core.Meta.title(t.imdb, t.kind) ?: return@launch
                    // A series with no episode list yet gets TMDB's, as a title page does: without it the show has
                    // no episodes to offer, and it would silently drop out of the batch.
                    val withEps = if (got.isSeries && got.episodes.isEmpty()) {
                        com.torrentviewer.core.Tmdb.episodes(got.imdb).takeIf { it.isNotEmpty() }?.let { got.copy(episodes = it) } ?: got
                    } else got
                    value = value + (t.imdb to withEps)
                }
            }
        }
    }
    val ready = full.size >= listed.size
    // A film is itself; a show brings every episode it has aired — specials (season 0) aside, and nothing still to
    // come, which has no release anyway. Which of them get fetched is ticked in the sheet, season by season.
    val films = remember(full) { full.values.filter { !it.isSeries }.map { BatchItem(it) } }
    val shows = remember(full) { full.values.filter { it.isSeries }.sortedBy { it.title } }
    val showEps = remember(shows) {
        shows.flatMap { t ->
            com.torrentviewer.core.airedBy(t.episodes.filter { it.season > 0 })
                .distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.episode })).map { BatchItem(t, it) }
        }
    }
    /** 0 films, 1 shows, 2 both. Both by default: the list as a whole is what was asked for. */
    var scope by remember { mutableStateOf(2) }
    var asking by remember { mutableStateOf(true) }
    var external by remember { mutableStateOf(false) }
    var sendTo by remember { mutableStateOf<Downloader>(Downloader.Default) }
    val picked = when (scope) {
        0 -> films
        1 -> showEps
        else -> films + showEps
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
            "$name · ${films.size + shows.size} to pick from, each your preferred resolution or the nearest found",
            onInternal = { external = false; asking = false },
            onExternal = { to -> external = true; sendTo = to; asking = false },
            // Only a real dismissal closes the flow: picking a downloader leaves [asking] false and the batch sheet
            // takes over here, in the same composable, rather than this whole thing being taken off the screen.
            onDismiss = { if (asking) onDismiss() },
            internalNote = "Pick the filters, see each file",
            externalNote = "Every link at once",
            probe = ExternalDownloaders.sendProbe(),
            // Said here, where the choice is made: a show brings its whole episode list, and nothing is searched
            // for until you tap Start in the next sheet — so this choice costs nothing on its own.
            disclaimer = if (shows.isEmpty()) "Resolutions come from Settings → Preferred download."
            else "Each show brings every episode it has aired — tick the seasons you want, then tap Start. Resolutions come from Settings → Preferred download.",
            // "Shows", not episodes: the number is how many shows are in the list, not how many episodes come of
            // it — reading it as episodes made 20 films beside 3 look like a strange batch. How many episodes each
            // show is offering is the season rows in the sheet, which is where it belongs.
            scopes = if (films.isEmpty() || shows.isEmpty()) emptyList()
            else listOf("Films · ${films.size}", "Shows · ${shows.size}", "Both · ${films.size + shows.size}"),
            scopeAt = scope,
            onScope = { scope = it },
        )
    } else ItemBatchSheet(
        name, "list:$name:$scope", picked,
        say = { watch.notes.tryEmit(it) }, onDismiss = onDismiss, external = external, sendTo = sendTo,
        unit = when (scope) { 0 -> "film"; 1 -> "episode"; else -> "item" },
    )
}
