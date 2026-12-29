package com.torrentviewer.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.AppScope
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Hit
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import androidx.compose.foundation.shape.CircleShape
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Title
import com.torrentviewer.core.Type
import com.torrentviewer.core.bytes
import com.torrentviewer.core.episodeTag
import com.torrentviewer.core.searchEpisode
import com.torrentviewer.mobile.cs.CsStreams
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.composables.icons.lucide.R as L

/** A season's sources, being gathered: each episode's releases as they come in. */
data class SeasonScan(
    val titleImdb: String,
    /**
     * The seasons this scan covers: one, or every one the show has ("All seasons"). The engine itself works an
     * episode at a time and never cared which season an episode belonged to, so the whole of it is shared — all
     * that changes is how many episodes are in the queue.
     */
    val seasons: List<Int>,
    val episodes: List<Episode>,
    /** By episode id: what each episode has found so far — filled in as its sources answer, not only at the end. */
    val found: Map<String, List<Hit>> = emptyMap(),
    /** Episodes every source has answered for (their ids): their picks are final. */
    val finished: Set<String> = emptySet(),
    /** When the scan started: its links are at least this old, and renewed before they start if too old. */
    val at: Long = System.currentTimeMillis(),
    /** Held by the viewer: nothing is being asked for, but everything found so far is kept and can go on. */
    val paused: Boolean = false,
) {
    val checked get() = finished.size
    val done get() = finished.size >= episodes.size

    /** One season's scan, for the things that only make sense then (a season pack, the sheet's heading). */
    val onlySeason get() = seasons.singleOrNull()
}

/**
 * Batch season downloads: every episode of a season asked for its sources (addons and plugins, as the
 * title page does, a few at a time), then the viewer's filters pick one release per episode from what
 * was found, and those go to the Downloads tab. The scan runs on with the sheet closed, and is kept
 * for the season so reopening the sheet doesn't ask again.
 */
object SeasonBatch {
    /**
     * Episodes asked about at once: two, as when the light Moviesmod files reliably came in. Three (with link checks
     * running alongside) crowded the plugins' ten slots and the phone's connection, and StreamPlay — whose extractors
     * hop through several sites per link — ran out of time before reaching them, leaving 1 GB picks.
     */
    private const val AT_ONCE = 2

    private val _scan = MutableStateFlow<SeasonScan?>(null)
    val scan: StateFlow<SeasonScan?> = _scan

    /**
     * Every run under way. A scan can be added to while it is going ([add]: more episodes ticked in the sheet), so
     * there is more than one, and pausing or stopping has to reach all of them — one `job` only ever cancelled the
     * last batch started, leaving the earlier ones asking.
     */
    private val jobs = mutableListOf<Job>()

    private fun stopJobs() = synchronized(jobs) { jobs.forEach { it.cancel() }; jobs.clear() }

    /** The title the running scan belongs to, kept so [resume] can start asking again without the sheet handing it back. */
    private var held: Title? = null

    /** How long one episode may be asked about: past this, what has come in is what it gets. */
    private const val EPISODE_MS = 60_000L

    /**
     * However good the first answers look, an episode's search runs at least this long: the fast sources (Torrentio)
     * answer in seconds, the plugins with the smaller files later, and a pick made before they're in isn't the smallest.
     */
    private const val EPISODE_MIN_MS = 25_000L

    /**
     * An episode's sources, as the title page finds them — but not waited on to the end ([gather]). Waiting on
     * every plugin (up to minutes each, per episode) made a season take many minutes for links nobody needed.
     */
    // [ep] null is a film (a collection or watch order batch, [FilmBatch]): the same gathering, asking for the title
    // itself rather than one of its episodes. Everything after the search — the link checks, the early stop on a
    // confirmed light pick, the size floors — already knows a film from an episode, so only this line differs.
    suspend fun sources(title: Title, ep: Episode?, providerMs: Long = CsStreams.PROVIDER_MS, onPartial: (List<Hit>) -> Unit = {}): List<Hit> = kotlinx.coroutines.coroutineScope {
        // Links are checked as they arrive, not all at the end: by the time the last site answers, most are known.
        var checking: Job? = null
        var lastCheck = 0L
        val search: suspend (com.torrentviewer.core.OnHits) -> List<Hit> = { onHits ->
            CsStreams.withPlugins(title, ep, onHits, providerMs) { fromAddons ->
                if (ep != null) searchEpisode(title, ep.season, ep.episode, fromAddons)
                else com.torrentviewer.core.searchStreams(title.title, title.imdb, title.year?.take(4), onHits = fromAddons, type = title.type)
            }
        }
        val watch: (List<Hit>) -> Unit = { partial ->
            onPartial(partial)
            val t = System.currentTimeMillis()
            if (checking?.isActive != true && t - lastCheck > 3000) {
                lastCheck = t
                checking = launch { runCatching { LinkProbe.describe(partial) } }
            }
        }
        // Every source, the slow sites too (the owner's rule): the light 720p MKV links are often the last to answer. The
        // one exception, on any network: an episode that already holds a confirmed MoviesMod 720p MKV of 400 MB or less
        // ([confirmed]) stops there — the owner's first site, and nothing later would be meaningfully lighter.
        val all = gatherUntil(EPISODE_CAP_MS, watch, search)
        // The checks under way finish (they're most of the work), then whatever came after them is checked.
        checking?.join()
        // Then whatever is left unchecked, asked for its file name ([LinkProbe]): the light 720p MKVs are what a pick is after.
        LinkProbe.describe(all)
    }

    /**
     * A pick that needs nothing more: from MoviesMod (the owner's first site, [trustRank]), the preferred resolution and
     * format, a direct file whose size is known and at most [LIGHT_EPISODE_BYTES]. An episode that has one stops asking
     * the slower sites; any other waits for every site, since MoviesMod's files come late through StreamPlay.
     */
    private fun confirmed(hits: List<Hit>, prefs: DownloadPrefs): Boolean {
        // With specific batch resolutions chosen (Settings → Preferred download), the search must not stop early on a
        // pick at some other resolution — the slow sites' releases at the chosen resolution would never be collected, so
        // the batch's filter came up empty (the owner caught 480p showing 0 while a quick 720p ended the scan). Keep
        // asking until the search itself finishes; the filter then has the chosen-resolution releases to pick from.
        if (com.torrentviewer.core.SettingsStore.value.value.batchResolutions.isNotEmpty()) return false
        val pick = seasonPick(hits, prefs) ?: return false
        // Light too: a 1 GB 720p from a quick site stopped the scan before the slow sites' 300 MB ones came in.
        val light = (LIGHT_EPISODE_BYTES * if (pick.kind == "movie") 2.5 else 1.0).toLong()
        return pick.direct && trustRank(pick) == 3 && !isPlaylist(pick) && pick.size in 1..light && onTarget(listOf(pick), prefs, ::seasonPick)
    }

    /**
     * An episode stops early only on a confirmed MoviesMod pick this light (a film: 2.5 times). Any site's used to stop
     * it, and a quick site's 365 MB 720p ended an episode before MoviesMod's 271 MB one came in (the owner caught it).
     */
    private const val LIGHT_EPISODE_BYTES = 400L * 1024 * 1024

    /** [gatherAll], but done as soon as what has come holds a [confirmed] pick (after a short floor for the quick sources). */
    private suspend fun gatherUntil(capMs: Long, onPartial: (List<Hit>) -> Unit, search: suspend (com.torrentviewer.core.OnHits) -> List<Hit>): List<Hit> = runCatching {
        val prefs = downloadPrefs()
        val started = System.currentTimeMillis()
        val latest = java.util.concurrent.atomic.AtomicReference<List<Hit>>(emptyList())
        val enough = kotlinx.coroutines.CompletableDeferred<Unit>()
        var told = 0L
        val job = AppScope.async(kotlinx.coroutines.Dispatchers.Default) {
            search { now ->
                latest.set(now)
                val t = System.currentTimeMillis()
                if (t - told >= 1000) {
                    told = t
                    val seen = allowedHits(now).map(::guessed)
                    runCatching { onPartial(seen) }
                    if (t - started > SAVING_FLOOR_MS && confirmed(seen, prefs)) enough.complete(Unit)
                }
            }
        }
        try {
            allowedHits(
                withTimeoutOrNull(capMs) {
                    kotlinx.coroutines.selects.select<List<Hit>?> {
                        job.onAwait { it }
                        enough.onAwait { null }
                    }
                } ?: latest.get(),
            )
        } finally {
            job.cancel()
        }
    }.getOrDefault(emptyList())

    /** Even with a light pick in hand, an episode is asked about this long: the quick sources' files come in by then. */
    private const val SAVING_FLOOR_MS = 20_000L

    /** The longest one episode's sources are waited on: only a plugin that hangs is ever cut short. */
    private const val EPISODE_CAP_MS = 300_000L

    /** Every answer [search] gives, waited on to the end — or [capMs], with what had come by then. */
    private suspend fun gatherAll(capMs: Long, onPartial: (List<Hit>) -> Unit, search: suspend (com.torrentviewer.core.OnHits) -> List<Hit>): List<Hit> = runCatching {
        val latest = java.util.concurrent.atomic.AtomicReference<List<Hit>>(emptyList())
        var told = 0L
        val job = AppScope.async(kotlinx.coroutines.Dispatchers.Default) {
            search { now ->
                latest.set(now)
                // What has come so far, for the sheet to pick from at once — at most once a second, read by size where
                // a link doesn't say ([guessed]); the file names are asked for at the end.
                val t = System.currentTimeMillis()
                if (t - told >= 1000) {
                    told = t
                    runCatching { onPartial(allowedHits(now).map(::guessed)) }
                }
            }
        }
        try {
            allowedHits(withTimeoutOrNull(capMs) { job.await() } ?: latest.get())
        } finally {
            job.cancel()
        }
    }.getOrDefault(emptyList())

    /**
     * Longer still for an episode with nothing worth taking yet — no pick as preferred, and no light link that may
     * turn out to be one: the slow sites (Moviesmod and the like, through StreamPlay) are where the small files are,
     * and stopping before they answered left that episode with an 11 GB 1080p.
     */
    private const val EPISODE_MORE_MS = 75_000L

    /** A light link that doesn't say what it is: likely the small 720p a pick wants, once [LinkProbe] has asked. */
    private fun promising(hits: List<Hit>) = hits.any { unlabelled(it) && batchable(it) && it.size in 1..LIGHT_BYTES }
    private const val LIGHT_BYTES = 1_500L * 1024 * 1024

    /**
     * What [search] finds, for a download pick: it stops once what's in already holds a pick as preferred
     * ([goodEnough]) and [minMs] has passed, or after [limitMs], with what has come in. The search is its own job, not the caller's child:
     * a plugin stuck in a slow request is cancelled and left behind, not waited for — waiting on it is what made
     * a time limit here mean nothing.
     */
    suspend fun gather(limitMs: Long, minMs: Long = 0, moreMs: Long = 0, search: suspend (com.torrentviewer.core.OnHits) -> List<Hit>): List<Hit> = runCatching {
        val started = System.currentTimeMillis()
        val prefs = downloadPrefs()
        val latest = java.util.concurrent.atomic.AtomicReference<List<Hit>>(emptyList())
        val enough = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = AppScope.async(kotlinx.coroutines.Dispatchers.Default) {
            search { now ->
                latest.set(now)
                if (!enough.isCompleted && goodEnough(allowedHits(now), prefs)) enough.complete(Unit)
            }
        }
        try {
            val all = withTimeoutOrNull(limitMs) {
                kotlinx.coroutines.selects.select<List<Hit>?> {
                    job.onAwait { it }
                    enough.onAwait { null }
                }
            }
            // Good enough early: still given the rest of [minMs], for the slower sources' (often smaller) files.
            val left = minMs - (System.currentTimeMillis() - started)
            var more = if (all == null && left > 0) withTimeoutOrNull(left) { job.await() } else null
            // Out of time with nothing worth taking: the slow sources get [moreMs] more, a look every two seconds.
            if (all == null && more == null && moreMs > 0 && !enough.isCompleted) {
                val until = System.currentTimeMillis() + moreMs
                while (System.currentTimeMillis() < until && !job.isCompleted && !enough.isCompleted && !promising(allowedHits(latest.get()))) kotlinx.coroutines.delay(2000)
                if (job.isCompleted) more = runCatching { job.await() }.getOrNull()
            }
            allowedHits(all ?: more ?: latest.get())
        } finally {
            job.cancel()
        }
    }.getOrDefault(emptyList())

    /**
     * Starts gathering the sources for exactly [episodes] of [seasons], throwing away whatever a previous scan of
     * this show held. Nothing calls this as a sheet opens any more (the owner's rule: no sheet goes looking on its
     * own) — it is the Start button, and the episodes are the ones ticked at that moment. The gate below lets two
     * through at a time, so the early ones are answered and can be queued while the later ones are still out.
     */
    fun begin(title: Title, seasons: List<Int>, episodes: List<Episode>, again: Boolean = false) {
        val wanted = episodes.distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.episode }))
        if (wanted.isEmpty()) return
        stopJobs()
        // Asked again: from the sites themselves, not answers or pages kept from the last scan.
        if (again) com.torrentviewer.core.forgetStreams()
        val mine = SeasonScan(title.imdb, seasons, wanted)
        _scan.value = mine
        held = title
        launchScan(title, seasons, mine.at, wanted, again)
    }

    /**
     * More episodes ticked after a scan has started: only the new ones are asked about, and everything already found
     * stays. Tick a season you didn't want at first and you pay for that season, not for the whole show again.
     */
    fun add(title: Title, seasons: List<Int>, episodes: List<Episode>) {
        val now = _scan.value?.takeIf { it.titleImdb == title.imdb && it.seasons == seasons }
        if (now == null) { begin(title, seasons, episodes); return }
        val more = episodes.filter { e -> now.episodes.none { it.id == e.id } }
            .distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.episode }))
        if (more.isEmpty()) return
        held = title
        _scan.value = now.copy(episodes = now.episodes + more, paused = false)
        launchScan(title, seasons, now.at, more)
    }

    /**
     * The scanning itself, apart from [begin] so [resume] can start it again over what is left. [at] is the scan it
     * belongs to: an answer that comes back after the scan was replaced is dropped rather than written into the new one.
     */
    private fun launchScan(title: Title, seasons: List<Int>, at: Long, episodes: List<Episode>, again: Boolean = false) {
        val gate = Semaphore(AT_ONCE)
        /** [hits] added to what [ep] has ([mergedHits]: a link once seen stays); [final] marks it answered, else asked again. */
        fun put(ep: Episode, hits: List<Hit>, final: Boolean) = synchronized(this@SeasonBatch) {
            // This scan's only: one cancelled for a new one ("Ask Every Source Again") never writes into it.
            _scan.value = _scan.value?.takeIf { it.titleImdb == title.imdb && it.seasons == seasons && it.at == at }?.let {
                it.copy(found = it.found + (ep.id to mergedHits(it.found[ep.id].orEmpty(), hits)), finished = if (final) it.finished + ep.id else it.finished - ep.id)
            }
        }
        // Off the main thread: ranking and filtering hundreds of releases per episode there made the app stutter.
        val run = AppScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            if (again) com.torrentviewer.mobile.cs.CsPlugins.forgetPages()
            kotlinx.coroutines.coroutineScope {
                for (ep in episodes) launch {
                    // Each answer shown as it comes: the sheet picks from it at once, and swaps in better ones as they arrive.
                    val hits = gate.withPermit { sources(title, ep, providerMs = SCAN_PROVIDER_MS) { partial -> put(ep, partial, final = false) } }
                    put(ep, hits, final = true)
                }
            }
            // A second look, one episode at a time, for each that didn't get a MoviesMod or MoviesDrive file
            // ([wantsTrustedAgain]): with nothing else running and each plugin given longer, StreamPlay reaches the sites it
            // ran out of time for (the owner's E03 fell to HDHub's 515 MB over MoviesDrive's 394 MB). What comes is added
            // to what the episode had; it shows "still looking" meanwhile.
            val prefs = downloadPrefs()
            for (ep in episodes) {
                ensureActive()
                val had = _scan.value?.takeIf { it.at == at }?.found?.get(ep.id) ?: break
                if (!wantsTrustedAgain(had, prefs)) continue
                put(ep, emptyList(), final = false)
                val more = sources(title, ep, providerMs = SECOND_LOOK_MS) { partial -> put(ep, partial, final = false) }
                ensureActive()
                put(ep, more, final = true)
            }
        }
        synchronized(jobs) { jobs.removeAll { it.isCompleted }; jobs += run }
    }

    /**
     * Each plugin's time per episode in a season scan, against a minute on a title page: nobody sits waiting on a season,
     * and the owner's rule is that its sources come through in full before the picks are made — StreamPlay's MoviesMod and
     * MoviesDrive links hop through several sites and came in after a minute. A plugin done sooner is done sooner.
     */
    private const val SCAN_PROVIDER_MS = 150_000L

    /**
     * The episodes the viewer has ticked off, by id. Kept here rather than in the sheet so it holds across moving
     * between seasons, the scan's own state arriving, and the sheet being closed and opened again — a tick made in
     * season 5 is still there when you come back to it, which is the whole point of a plan over a whole show.
     */
    private val _skipped = MutableStateFlow<Set<String>>(emptySet())
    val skipped: StateFlow<Set<String>> = _skipped

    /** Which show and seasons those ticks belong to, so another show's sheet starts afresh. */
    private var skippedFor: String? = null

    /** The ticks a sheet starts with, once per show and seasons: everything in, less what is already on the phone. */
    fun seedSkips(key: String, episodes: List<Episode>, already: Set<com.torrentviewer.core.Ep>) {
        if (skippedFor == key || episodes.isEmpty()) return
        skippedFor = key
        val firstSeason = episodes.filter { it.season > 0 }.minOfOrNull { it.season } ?: episodes.minOfOrNull { it.season }
        _skipped.value = episodes.filter { it.season != firstSeason || com.torrentviewer.core.Ep(it.season, it.episode) in already }.map { it.id }.toSet()
    }

    /** Ticks [ids] back in, or off ([off]) — one episode, or a whole season at once. */
    fun skip(ids: Collection<String>, off: Boolean) {
        _skipped.value = if (off) _skipped.value + ids else _skipped.value - ids.toSet()
    }

    /** Each plugin's time on the second look ([begin]), with nothing else running: longer still. */
    private const val SECOND_LOOK_MS = 240_000L


    /**
     * Stops the scan where it is and keeps what it found. A whole show runs for a long time, and once the episodes
     * worth having are in there's no reason to sit through the rest (the owner's ask). The episodes still being
     * looked for are marked answered, so the sheet settles: their rows read "—" instead of "searching…", the plan
     * stops changing under the filters, and Ask Every Source Again comes back for a second try.
     */
    fun stop() {
        stopJobs()
        // Everything marked answered, so nothing in the sheet is still waiting on a source: the plan is whatever had
        // come in by now, and the ✕ is one tap rather than one per episode still in flight.
        _scan.value = _scan.value?.let { it.copy(finished = it.episodes.map { ep -> ep.id }.toSet(), paused = false) }
    }

    /**
     * Held where it is: the asking stops, but every release found so far stays, so the sheet can still be picked from
     * and [resume] can take up the episodes that never got an answer. Cheaper than stopping and scanning afresh — a
     * whole show is dozens of searches, and the owner wanted a way to pause one without losing it.
     */
    fun pause() {
        stopJobs()
        _scan.value = _scan.value?.copy(paused = true)
    }

    /** Takes up a paused scan, asking only about the episodes that never finished. */
    fun resume() {
        val now = _scan.value?.takeIf { it.paused } ?: return
        val title = held ?: return
        val left = now.episodes.filter { it.id !in now.finished }
        if (left.isEmpty()) {
            _scan.value = now.copy(paused = false, finished = now.episodes.map { it.id }.toSet())
            return
        }
        _scan.value = now.copy(paused = false)
        launchScan(title, now.seasons, now.at, left)
    }

    /** Queues every picked release; how many went. */
    fun download(title: Title, picks: List<Pair<Episode, Hit>>, paused: Boolean = false): Int {
        val at = _scan.value?.at ?: System.currentTimeMillis()
        // [paused]: added to the Downloads tab without starting — each waits for its ▶.
        picks.forEach { (ep, hit) -> Downloads.add(downloadJob(hit, title, ep, foundAt = at).copy(paused = paused)) }
        return picks.size
    }
}

/**
 * Download a whole season, or every season at once: filters over the sources found for every episode — resolution,
 * codec, format, built-in subtitles, source — each offering only what was found, and what each episode would get.
 * [seasons] is what was chosen on the way in; with more than one the plan groups under season headings, the season
 * pack is left out (a pack covers one season, so it can't stand for the lot) and the download asks before it queues.
 */
@Composable
fun BatchSheet(title: Title, seasons: List<Int>, say: (String) -> Unit, onDismiss: () -> Unit, external: Boolean = false, sendTo: Downloader = Downloader.Default) {
    val season = seasons.firstOrNull() ?: return
    val whole = seasons.size > 1
    /** What the heading, the notes and the toasts call this batch. */
    val what = if (whole) "all seasons" else "season $season"
    val context = androidx.compose.ui.platform.LocalContext.current
    /** The app the links go to passes their headers on (Grabber): links that need a Referer can go too. */
    val headersGo = remember(sendTo) { external && ExternalDownloaders.sendsHeaders(context, sendTo) }
    /** The app the links go to opens torrents (1DM does): magnets can go too. Other apps get only direct links. */
    val magnetsGo = remember(sendTo) { external && ExternalDownloaders.takesMagnets(context, sendTo) }
    val scanned by SeasonBatch.scan.collectAsState()
    val scan = scanned?.takeIf { it.titleImdb == title.imdb && it.seasons == seasons }
    /**
     * Every episode these seasons could fetch, asked about or not: the plan's rows, and what Start goes looking for.
     * Only what has aired — an episode still to come has no release, and the sites answer with something else.
     */
    val allEps = remember(title.imdb, seasons) {
        com.torrentviewer.core.airedBy(title.episodes.filter { it.season in seasons })
            .distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.episode }))
    }
    /** What has actually been asked about (their ids): nothing until Start is tapped. */
    val asked = remember(scan?.episodes) { scan?.episodes.orEmpty().map { it.id }.toSet() }
    val found = scan?.found.orEmpty()
    val finished = scan?.finished.orEmpty()
    // Seeded with the resolution chosen in Settings → Preferred download — the highest, if several — as the one in accent
    // (none set = the smart per-episode pick, "Any"). Single-select here, like the Codec/Format/Source rows below.
    var filter by remember(title.imdb, seasons) {
        mutableStateOf(BatchFilter(qualities = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            .sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }.take(1).toSet()))
    }
    // No filter chosen: each episode gets what Settings → Preferred download would pick for it — the preferred
    // resolution, else the next one up, then codec, format… as preferences, so every episode with anything gets
    // something. A chip tapped below is a hard choice instead: only releases with it.
    val prefs = downloadPrefs()
    // Open from the start: its ticks are how an episode is left out.
    var showPlan by remember { mutableStateOf(true) }
    // Which episodes are ticked off is kept by [SeasonBatch], not here, so moving between seasons keeps them.
    val skipped by SeasonBatch.skipped.collectAsState()
    /** The episodes of this show already saved on the phone, by [Ep]; they start ticked off below. */
    val already = remember(title.imdb, allEps) { Downloads.savedEpisodes(title.imdb) }
    // Whatever is already on the phone is left out from the start. Running a batch twice — after a failure, or when a
    // season was half-fetched — would otherwise queue a second copy of everything already saved, which on a whole show
    // is dozens of wasted downloads. Each is still one tap away in the plan below, so nothing is hidden.
    remember(title.imdb, seasons, allEps, already) { SeasonBatch.seedSkips("${title.imdb}:$seasons", allEps, already) }
    /** Fresh links being fetched before they go to another app. */
    var sending by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** The Send button held: the "Download With" sheet over this one. */
    var choosing by remember { mutableStateOf(false) }
    /** The app picked in that sheet, waiting to be sent to. */
    var chosen by remember { mutableStateOf<Downloader?>(null) }
    /** Download pressed on a whole show: the row asks once before dozens of files are queued. There's no undo. */
    var confirming by remember(seasons) { mutableStateOf(false) }
    /** Which season's episodes the plan below is showing, when every season is in the scan. */
    var planSeason by remember(seasons) { mutableStateOf(seasons.first()) }

    BottomSheet(if (whole) "Download all seasons" else "Download season $season", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = CARD).padding(bottom = 12.dp)) {
            if (allEps.isEmpty()) {
                EmptyNote("Nothing has aired here yet.")
                return@Column
            }
            /** What the plan may take from an episode's releases: for another app, the links that need no headers when there are any. */
            // Grabber takes each link's headers with it, so for Grabber nothing is left out.
            fun usableFor(hits: List<Hit>): List<Hit> {
                if (!external) return hits
                val sendable = hits.filter { (it.direct || magnetsGo) && (headersGo || it.headers.isEmpty()) }
                return sendable.ifEmpty { hits }
            }
            // What a pick may take: the chips count only that, thin torrents left out as in the lists.
            val all = prefs.usable(found.values.flatten())
            // Nothing is searched for until this is tapped (the owner's rule): a whole show is dozens of searches,
            // and a sheet opened to look at the seasons shouldn't spend the data of one.
            val want = allEps.filter { it.id !in skipped }
            val toScan = want.filter { it.id !in asked }
            if (toScan.isNotEmpty()) StartScanLine(
                "Find sources · ${toScan.size} episode${if (toScan.size == 1) "" else "s"}" + if (asked.isEmpty()) "" else " more",
                Modifier.padding(bottom = 12.dp),
            ) { SeasonBatch.add(title, seasons, toScan) }
            // The count at one end, the controls at the other: a scan of every season runs for a long while, and the
            // owner wanted both a way to hold it and a way out of it without closing the sheet and losing the finds.
            if (scan != null && !scan.done) ScanLine(
                (if (scan.paused) "Paused · " else "Checking episodes · ") + "${scan.checked} of ${scan.episodes.size}",
                Modifier.padding(bottom = 12.dp),
                paused = scan.paused,
                onPause = { if (scan.paused) SeasonBatch.resume() else SeasonBatch.pause() },
                onStop = { SeasonBatch.stop() },
            )

            // Said, not returned on: the ticks and the seasons below are still how you ask for something else.
            if (scan != null && scan.done && all.none(::batchable)) EmptyNote("Nothing downloadable was found for these episodes.")

            // Each row offers what the others leave possible; tapping the chosen value again clears it.
            // The rows' choices are counted when the scan or the chips change, not on every redraw.
            // Counted in episodes, from what the plan itself may take (for another app, only links that need no headers):
            // the number on a chip is how many episodes choosing it can fill.
            val options = remember(found, filter, external, headersGo, magnetsGo) {
                val eps = found.values.map { hits -> usableFor(prefs.usable(hits)) }
                listOf(
                    episodeOptions(eps, filter.copy(quality = null, qualities = emptySet())) { it.quality },
                    episodeOptions(eps, filter.copy(codec = null)) { it.codec },
                    episodeOptions(eps, filter.copy(format = null)) { it.format },
                    episodeOptions(eps, filter.copy(subsOnly = false)) { if (it.subs) "With subs" else null },
                    episodeOptions(eps, filter.copy(source = null)) { it.source },
                )
            }
            // Resolution takes several at once (the owner's ask): toggle any number; none on means Any. The batch then
            // takes only episodes with a release at a chosen resolution (a hard filter, seeded from Settings → Preferred
            // download). The chosen resolutions are always shown and ticked — plus any found — even when this season has
            // none of them, with "· 0", so a 480p set in Settings never looks like it reverted to 720p (the owner caught it).
            // Only the resolutions picked in Settings → Preferred download are offered here (the owner's ask): a resolution
            // left out of Settings never shows, even if a source turns one up. The one chosen here is kept too, so a stale
            // pick can't vanish. All are always shown and recoloured — excluding one turns it white instead of hiding it; the
            // chosen one is in accent like the filters below; "· N" is how many the season turned up ("· 0" = none yet). Single-select.
            val foundMap = options[0].toMap()
            val settingsRes = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            val allRes = (settingsRes + filter.qualities).distinct()
                .sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }
            if (allRes.isNotEmpty()) {
                Text("Resolution", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), style = Type.label.copy(color = Ink.faint), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                val chosenRes = filter.qualities.firstOrNull()
                val values = listOf<String?>(null) + allRes
                BarChoices(listOf("Any") + allRes.map { q -> "$q · ${foundMap[q] ?: 0}" }, values.indexOf(chosenRes).takeIf { it >= 0 }) { i ->
                    val picked = values[i]
                    // Tapping the chosen one again clears to Any, like the other filters; otherwise only it is chosen.
                    filter = filter.copy(qualities = if (picked == null || filter.qualities == setOf(picked)) emptySet() else setOf(picked))
                    // Picked a resolution the season hasn't turned up yet: ask every source again, now looking for it.
                    // Only once something has been asked at all, and only about the episodes still ticked.
                    if (picked != null && asked.isNotEmpty() && (foundMap[picked] ?: 0) == 0) { say("Looking again for $picked…"); SeasonBatch.begin(title, seasons, want, again = true) }
                }
            }
            FilterRow("Codec", options[1], filter.codec, label = ::codecLabel) { filter = filter.copy(codec = it) }
            FilterRow("Format", options[2], filter.format) { filter = filter.copy(format = it) }
            FilterRow("Subtitles", options[3], if (filter.subsOnly) "With subs" else null) { filter = filter.copy(subsOnly = it != null) }
            FilterRow("Source", options[4], filter.source, label = { if (it == "Link") "Direct link" else it }) { filter = filter.copy(source = it) }

            // For another app: links that need no headers first, since a shared link can't carry them.
            // Worked out when the scan, the chips or the preferences change, not on every redraw of the sheet.
            val (plan, fallbackIds) = remember(allEps, found, filter, prefs, external, headersGo, magnetsGo) {
                val fb = mutableSetOf<String>()
                // Every episode, from the start: its pick so far, swapped for a better one as its sources answer.
                val rows = allEps.map { ep ->
                    val hits = found[ep.id].orEmpty()
                    val from = usableFor(hits)
                    val strict = if (filter == BatchFilter()) seasonPick(from, prefs) else batchPick(from, filter, prefs.direct, prefs)
                    val picked = strict ?: if (filter != BatchFilter()) {
                        // Rather than leaving the episode empty with "nothing at 720p", fall back to the best available torrent/link.
                        batchPick(from, BatchFilter(), prefs.direct, prefs)?.also { fb.add(ep.id) }
                    } else null
                    ep to picked
                }
                rows to fb.toSet()
            }
            val picks = plan.mapNotNull { (ep, hit) -> hit?.takeIf { ep.id !in skipped }?.let { ep to it } }
            // Only those every source has answered for: the rest are still being looked for.
            // Named S01E04-style with every season in the scan, where a bare "4" would say nothing.
            val missing = plan.filter { it.second == null && it.first.id in finished && it.first.id !in skipped }
                .map { if (whole) episodeTag(it.first.season, it.first.episode) else it.first.episode.toString() }
            val known = picks.sumOf { it.second.size }
            Text(
                "Matches ${picks.size} of ${want.size} ticked episodes" +
                    (if (known > 0) " · about ${bytes(known)}" else "") +
                    (if (picks.any { it.second.size == 0L }) " + some of unknown size" else ""),
                Modifier.padding(top = 6.dp), style = Type.body.copy(fontWeight = FontWeight.SemiBold),
            )
            // Said once at the top rather than only as a note per row: on a whole show this can be most of the list.
            val haveN = plan.count { (ep, _) -> com.torrentviewer.core.Ep(ep.season, ep.episode) in already && ep.id in skipped }
            if (haveN > 0) Text(
                "$haveN already on your phone, left out",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.download),
            )
            if (missing.isNotEmpty()) Text(
                "No match for episode${if (missing.size == 1) "" else "s"} ${missing.joinToString(", ")}" + if (scan?.done != true) " yet" else "",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint),
            )
            Text(
                if (filter == BatchFilter()) "Per episode: your preferred ${listOf(prefs.quality, prefs.codec, prefs.format).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "settings" }} where found, " +
                    "else the next resolution up — then the lightest. Tap a chip above to insist on something."
                else "Per episode: only releases with what you chose above; ${if (filter.codec == null) "HEVC (x265) first, then " else ""}the smallest file — nothing under ${bytes(MIN_EPISODE_BYTES)}.",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
            )

            RevealLine(
                "What each episode gets", L.drawable.lucide_ic_list_video, showPlan, Modifier.padding(top = 10.dp),
            ) { showPlan = !showPlan }
            // A light season pack (a torrent of the whole season at 720p, 450 MB an episode at most): one download instead of eight.
            // Never with every season asked for: a pack covers one season, so taking it would quietly fetch an eighth
            // of what was asked and look like the whole thing was done.
            val pack = remember(found, allEps, prefs, magnetsGo, whole) {
                if (whole || (external && !magnetsGo)) null else lightPack(found.values.flatten(), season, allEps.size, prefs)
            }
            if (pack != null && filter == BatchFilter()) Column(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ink.text.copy(alpha = 0.06f)).padding(12.dp),
            ) {
                Text("Season pack", style = Type.overline.copy(color = Ink.muted))
                Text(
                    listOfNotNull(pack.quality, traitsOf(pack).codec.takeIf { it != UNKNOWN }?.let(::codecLabel), bytes(pack.size), "${pack.seeders} seeds").joinToString(" · ") +
                        " — about ${bytes(pack.size / allEps.size.coerceAtLeast(1))} an episode",
                    Modifier.padding(top = 2.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(pack.release, Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BareButton(
                    if (external) "Send the Pack" else "Download the Pack",
                    {
                        if (external) {
                            ExternalDownloaders.note(openInDownloader(context, pack, "${title.title} · season $season", sendTo), many = false)?.let(say)
                        } else {
                            Downloads.add(downloadJob(pack, title).copy(season = season))
                            say("Downloading season $season as one pack — see Downloads")
                        }
                        onDismiss()
                    },
                    Modifier.padding(top = 10.dp).fillMaxWidth(), L.drawable.lucide_ic_layers,
                )
            }
            // One season at a time behind a row of tabs, rather than all 73 episodes stacked under headings: the
            // stack meant scrolling through seasons you weren't looking at to reach the buttons (the owner's ask).
            // Only what is shown changes: the plan, the counts and the download still cover every season, including
            // the tabs you never open, so an episode ticked off in season 5 stays ticked off.
            if (showPlan && whole) Text(
                "Only Season 1 is pre-marked — tick the seasons or episodes you want.",
                Modifier.padding(top = 10.dp),
                style = Type.meta.copy(color = Ink.warn, fontSize = 12.sp),
            )
            if (showPlan && whole) SeasonTabs(seasons, planSeason, Modifier.padding(top = 8.dp, bottom = 4.dp)) { planSeason = it }
            val shown = if (whole) plan.filter { it.first.season == planSeason } else plan
            // A whole season in or out in one tap, which is what a batch is for: with nothing searched for until
            // Start, leaving a season out is how you keep it from costing anything.
            if (showPlan && shown.size > 1) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val ids = shown.map { it.first.id }
                val allOn = ids.none { it in skipped }
                Tap({ SeasonBatch.skip(ids, allOn) }, shape = RoundedCornerShape(4.dp)) {
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(
                            if (allOn) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                            tint = if (allOn) Ink.download else Ink.faint, size = 24.dp,
                        )
                        Text(if (allOn) "  Tick none of these" else "  Tick all ${shown.size} of these", style = Type.meta.copy(color = Ink.muted))
                    }
                }
            }
            if (showPlan) shown.forEach { (ep, hit) ->
                val t = hit?.let(::traitsOf)
                val on = ep.id !in skipped
                // A tick to keep or leave out each episode, as a pack's episodes have in Downloads.
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Tap({ SeasonBatch.skip(listOf(ep.id), ep.id !in skipped) }, shape = CircleShape) {
                    Lc(
                        if (on) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                        Modifier.padding(6.dp), tint = if (on) Ink.download else Ink.faint, size = 20.dp,
                    )
                }
                // The episode's name holds still and only the grey half slides (the owner's ask): a long release
                // line is read by dragging it, and a name that moved with it would be the thing you lost.
                Text(
                    episodeTag(ep.season, ep.episode), Modifier.padding(start = 4.dp),
                    style = Type.meta.copy(color = if (on) Ink.muted else Ink.faint, fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false,
                )
                Text(
                    "  ·  " + when {
                        hit != null -> listOfNotNull(hit.quality, t?.codec?.takeIf { it != UNKNOWN }?.let(::codecLabel), t?.format?.takeIf { it != UNKNOWN }, bytes(hit.size).takeIf { hit.size > 0 }, hit.addon.ifEmpty { null })
                            .joinToString(" · ")
                        ep.id !in asked -> if (on) "waiting for Start" else "left out"
                        // Which rule ruled it out, not a bare dash: as often the viewer's own as a thing nobody has.
                        ep.id in finished -> "— " + whyNoPick(found[ep.id].orEmpty(), usableFor(prefs.usable(found[ep.id].orEmpty())), filter, external)
                        else -> "searching…"
                    },
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    style = Type.meta.copy(color = Ink.faint), maxLines = 1, softWrap = false,
                )
                }
                // Why this pick, on a line of its own (at the end of the row it was cut off): still looking, its size
                // unconfirmed, or why it isn't the preferred 720p MKV.
                val note = if (hit == null) null else when {
                    // Why this one is ticked off though it found something: it's already on the phone.
                    com.torrentviewer.core.Ep(ep.season, ep.episode) in already && ep.id in skipped -> "already saved — tap to get it again"
                    ep.id !in finished -> "still looking"
                    // A much lighter 720p MKV exists, but only for the app's own downloader (it needs its site's headers, or is a torrent).
                    external && filter == BatchFilter() && onTarget(listOf(hit), prefs, ::seasonPick) &&
                        seasonPick(found[ep.id].orEmpty(), prefs)?.let { it.size > 0 && hit.size > 0 && it.size < hit.size * 0.7 } == true ->
                        "a ${bytes(seasonPick(found[ep.id].orEmpty(), prefs)?.size ?: 0)} one is only for the app's own downloader"
                    ep.id in fallbackIds -> {
                        val wanted = listOfNotNull(filter.qualities.firstOrNull() ?: filter.quality, filter.codec, filter.format).joinToString(" · ")
                        if (wanted.isNotEmpty()) "no $wanted found — best available" else "best available fallback"
                    }
                    filter == BatchFilter() && prefs.quality.isNotEmpty() && !onTarget(listOf(hit), prefs, ::seasonPick) ->
                        // For another app: 720p MKVs that need their site's headers, which a shared link can't carry.
                        if (external && onTarget(found[ep.id].orEmpty(), prefs, ::seasonPick)) "its ${prefs.quality} ${prefs.format} files need the app's own downloader"
                        else "no ${prefs.quality} ${prefs.format} found"
                    hit.size <= 0L -> "size unknown"
                    else -> null
                }
                if (note != null) Text(
                    note, Modifier.padding(start = 38.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }

            val many = "${picks.size} episode${if (picks.size == 1) "" else "s"}"
            // What a whole show costs, said before it is queued rather than in a help sheet nobody opens: how many
            // files, roughly how big, how long the rest of the scan has to run, and that a plugin's links go stale —
            // the last episodes of a long queue often need their links fetched again.
            if (whole) Text(
                "$many across ${seasons.size} seasons" + (if (known > 0) ", about ${bytes(known)}" else "") +
                    ". A scan this size takes a while, and links from plugins expire — later episodes may need a reload in Downloads.",
                Modifier.padding(top = 12.dp), style = Type.meta.copy(color = Ink.warn, fontSize = 12.sp),
            )
            /**
             * Another app's downloader: every pick's link at once, in episode order, as found — straight away, however long
             * ago the scan was (the owner's choice: asking every source again took minutes). Stale links are renewed only
             * when asked, with Ask Every Source Again.
             */
            fun send(to: Downloader) {
                if (sending || picks.isEmpty()) return
                val handed = sendLinks(context, picks.map { it.second }, "${title.title} · $what", to, picks.map { "${title.title} · ${com.torrentviewer.core.episodeTag(it.first.season, it.first.episode)}" })
                ExternalDownloaders.note(handed, many = true)?.let(say)
                if (handed != Handed.Failed) onDismiss()
            }
            // Picked in the "Download With" sheet (drawn over this one, below): sent from here, where the picks are.
            LaunchedEffect(chosen) { chosen?.let { chosen = null; send(it) } }
            if (!external && picks.isNotEmpty()) {
                /** Both buttons do the same thing bar the pause; [paused] rows wait for their ▶ in Downloads. */
                fun queue(paused: Boolean) {
                    SeasonBatch.download(title, picks, paused = paused)
                    say(if (paused) "Added $many of $what to Downloads, paused — tap ▶ there to start" else "Downloading $many of $what — see Downloads")
                    onDismiss()
                }
                // The confirm takes the buttons' own place rather than opening another sheet over this one: the
                // numbers it is asking about are right above it, and a sheet on a sheet would hide them.
                if (confirming) {
                    Text("Queue $many now?", Modifier.padding(top = 16.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                    Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Button("Not yet", { confirming = false }, Modifier.weight(1f), icon = L.drawable.lucide_ic_x, primary = true)
                        Button("Download", { queue(paused = false) }, Modifier.weight(1f), icon = R.drawable.ic_download, fill = Ink.download)
                    }
                } else
                // Add beside Download, the same size: Add puts the episodes in the Downloads tab paused, Download starts them.
                Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Button(
                        // Add queues them paused, so it changes nothing on its own and asks nothing, whole show or not.
                        "Add", { queue(paused = true) },
                        Modifier.weight(1f), icon = L.drawable.lucide_ic_plus, primary = true,
                    )
                    Button(
                        "Download", { if (whole) confirming = true else queue(paused = false) },
                        Modifier.weight(1f), icon = R.drawable.ic_download, fill = Ink.download,
                    )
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
                if (sending) "Getting fresh links…" else "Send $many to Downloader",
                { if (external) send(sendTo) },
                Modifier.padding(top = 16.dp).fillMaxWidth(), icon = if (external) L.drawable.lucide_ic_external_link else R.drawable.ic_download,
                fill = Ink.download,
                onLongClick = { if (external && !sending) choosing = true },
            )
            if (external && picks.isNotEmpty()) Text(
                "Long tap for share and download options!",
                Modifier.fillMaxWidth().padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (scan?.done == true) BareButton("Ask Every Source Again", { SeasonBatch.begin(title, seasons, want, again = true) }, Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth(), L.drawable.lucide_ic_rotate_cw)
        }
    }
    if (choosing) DownloaderSheet(ExternalDownloaders.sendProbe(), many = true, onPick = { chosen = it }, onDismiss = { choosing = false })
}

/**
 * Links found this recently go to another app's downloader as they are: they last well beyond this, and asking
 * every source again only kept the viewer waiting. Older ones are renewed first, since an external app can't.
 */
private const val SEND_AS_FOUND_MS = 30 * 60 * 1000L

private fun codecLabel(c: String) = when (c) {
    "x265" -> "x265 (HEVC)"
    "x264" -> "x264 (AVC)"
    else -> c
}

/** One filter: its name, then Any and each value found with its count, parted by bars ([BarChoices]). */
@Composable
fun FilterRow(name: String, options: List<Pair<String, Int>>, chosen: String?, label: (String) -> String = { it }, onPick: (String?) -> Unit) {
    if (options.isEmpty() && chosen == null) return
    Text(name, Modifier.padding(top = 8.dp, bottom = 6.dp), style = Type.overline.copy(color = Ink.faint))
    // Words split by coloured bars, the chosen one with a dot (the owner's choice: Grabber's look, no pills).
    val values = listOf<String?>(null) + options.map { it.first }
    BarChoices(listOf("Any") + options.map { (value, n) -> "${label(value)} · $n" }, values.indexOf(chosen).takeIf { it >= 0 }) { i ->
        val value = values[i]
        onPick(if (value != null && value == chosen) null else value)
    }
}


/** A button with no fill (the owner's choice for the pack and Ask Every Source Again): an icon and words, centred, that dim while pressed. */
@Composable
fun BareButton(label: String, onClick: () -> Unit, modifier: Modifier, @androidx.annotation.DrawableRes icon: Int) {
    Tap(onClick, modifier, PILL) { pressed ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 11.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Lc(icon, tint = Ink.download.copy(alpha = if (pressed) 0.6f else 1f), size = 22.dp)
            Text(label, Modifier.padding(start = 10.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold, color = Ink.text.copy(alpha = if (pressed) 0.6f else 1f)))
        }
    }
}
