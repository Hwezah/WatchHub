package com.torrentviewer.mobile

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.size
import com.torrentviewer.core.awardsOf
import com.torrentviewer.core.WatchedBadge
import com.torrentviewer.core.CertificateBadge
import com.torrentviewer.core.castPhoto
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.Ep
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Facts
import com.torrentviewer.core.Health
import com.torrentviewer.core.Hit
import com.torrentviewer.core.History
import com.torrentviewer.core.latestPerTitle
import com.torrentviewer.core.Ink
import com.torrentviewer.core.LANGS
import com.torrentviewer.core.langName
import com.torrentviewer.core.grain
import com.torrentviewer.core.posterGradient
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Meta
import com.torrentviewer.core.NewEpisodes
import com.torrentviewer.core.OnHits
import com.torrentviewer.core.SavedStore
import com.torrentviewer.core.Scope
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Title
import com.torrentviewer.core.TitleMark
import com.torrentviewer.core.TorBox
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.bytes
import com.torrentviewer.core.episodeTag
import com.torrentviewer.core.episodeProgress
import com.torrentviewer.core.health
import com.torrentviewer.core.heroScrims
import com.torrentviewer.core.quickest
import com.torrentviewer.core.reviewLinks
import com.torrentviewer.core.runtimeSeconds
import com.torrentviewer.core.searchEpisode
import com.torrentviewer.core.absoluteNumbers
import com.torrentviewer.core.continueEpisode
import com.torrentviewer.core.episodesFromReleases
import com.torrentviewer.core.looksLikeSeries
import com.torrentviewer.core.parseEpisode
import com.torrentviewer.core.seasonsIn
import com.torrentviewer.core.searchStreams
import com.torrentviewer.core.Addons
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L
import com.torrentviewer.mobile.R

/** The exact strings quality() returns, best first. */
private val QUALITY_ORDER = listOf("4K", "1440p", "1080p", "720p", "480p", "360p", "CAM")


/** Past this the list is noise; the best are at the top. */
private const val MAX_SOURCES = 60

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

/**
 * One title: the TV's page on a phone. Upright, the backdrop heads the page with the logo
 * on it; turned, it sits behind on the right and the words run down the left, as on the TV.
 */
/** Short-lived in-memory cache of season episode streams (15 min TTL) for instant next-episode & preloaded plays. */
private object SeasonPrefetchCache {
    private const val TTL_MS = 15L * 60L * 1000L
    private data class Entry(val at: Long, val hits: List<Hit>)
    private val map = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private fun filterTag(): String = com.torrentviewer.core.StreamOnly.names().sorted().joinToString("|")
    private fun key(imdb: String, epId: String) = "$imdb|$epId|${filterTag()}"
    fun get(imdb: String, epId: String): List<Hit> {
        val k = key(imdb, epId)
        val e = map[k] ?: return emptyList()
        if (System.currentTimeMillis() - e.at > TTL_MS) {
            map.remove(k)
            return emptyList()
        }
        return e.hits.filter { com.torrentviewer.core.StreamOnly.allows(it.addon) }
    }
    fun put(imdb: String, epId: String, hits: List<Hit>) {
        val allowed = hits.filter { com.torrentviewer.core.StreamOnly.allows(it.addon) }
        if (allowed.isNotEmpty()) map[key(imdb, epId)] = Entry(System.currentTimeMillis(), allowed)
    }
    fun forgetSeason(imdb: String, epIds: Collection<String>) {
        val prefixes = epIds.map { "$imdb|$it|" }
        map.keys.removeIf { k -> prefixes.any { p -> k.startsWith(p) } }
    }
}

@Composable
fun DetailScreen(initial: Title, watch: Watch, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit, onOpen: (Title) -> Unit, onPerson: (com.torrentviewer.core.CastMember) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var title by remember(initial.imdb) { mutableStateOf(initial) }
    // The page's picture: the full entry's, as it will end up, rather than the card's and then a swap (the owner's
    // choice). Straight away when it's already in memory, else once it's in, or the card's after [ART_WAIT_MS].
    var art by remember(initial.imdb) { mutableStateOf(initial.wide ?: Meta.peekTitle(initial.imdb, initial.kind)?.wide) }
    LaunchedEffect(initial.imdb) {
        kotlinx.coroutines.delay(ART_WAIT_MS)
        if (art == null) art = title.wide
    }
    /** The episode list's lookups are done: a series still without one is searched as a whole, and its releases name the episodes. */
    var episodesChecked by remember(initial.imdb) { mutableStateOf(false) }
    LaunchedEffect(initial.imdb) {
        // Some addon catalogues list a series as a film; Cinemeta then has no film by that id, but has the series.
        // And TMDB, when it knows the id only as a series: the page opens on its episodes, not a film's sources.
        val initialHintSeries = initial.kind.equals("series", ignoreCase = true) || initial.type.equals("series", ignoreCase = true)
        val normalizedKind = if (initialHintSeries) "tv" else initial.kind
        val isTmdbSeries = normalizedKind == "movie" && com.torrentviewer.core.Tmdb.isSeries(initial.imdb)
        val found = Meta.title(initial.imdb, normalizedKind)?.let { f ->
            if (!f.isSeries && (isTmdbSeries || initialHintSeries || f.type.equals("series", ignoreCase = true))) {
                Meta.title(initial.imdb, "tv")?.takeIf { it.isSeries } ?: f.copy(kind = "tv", type = "series")
            } else f
        } ?: if (normalizedKind == "movie") {
            Meta.title(initial.imdb, "tv")?.takeIf { it.isSeries }
                ?: if (isTmdbSeries) initial.copy(kind = "tv", type = "series") else null
        } else null
        if (found != null) {
            title = found.copy(
                poster = initial.poster ?: found.poster,
                backdrop = initial.backdrop ?: found.backdrop,
            )
        } else if (initialHintSeries && !title.isSeries) {
            title = title.copy(kind = "tv", type = "series")
        }
        if (art == null) art = title.wide
        // When a series opens with no episodes, try Cinemeta's single-request series endpoint FIRST (fast, uncached,
        // bypasses meta-addon stubs), then fall back to TMDB's multi-request season lookup. When episodes already exist
        // without runtime/rating, fill those in from TMDB.
        val t = title
        if (t.isSeries && t.episodes.isEmpty()) {
            val freshEps = Meta.cinemetaEpisodes(t.imdb).ifEmpty {
                com.torrentviewer.core.Tmdb.episodes(t.imdb)
            }
            if (freshEps.isNotEmpty()) {
                title = t.copy(episodes = freshEps)
                // Enrich Cinemeta's episodes with TMDB runtime/rating if missing.
                if (freshEps.any { it.runtime == null || it.rating == null }) {
                    val tmdbMeta = com.torrentviewer.core.Tmdb.episodes(t.imdb)
                    if (tmdbMeta.isNotEmpty()) {
                        title = title.copy(episodes = com.torrentviewer.core.withEpisodeMeta(freshEps, tmdbMeta))
                    }
                }
            }
        } else if (t.isSeries && t.episodes.any { it.runtime == null || it.rating == null }) {
            val tmdbEps = com.torrentviewer.core.Tmdb.episodes(t.imdb)
            if (tmdbEps.isNotEmpty()) {
                title = t.copy(episodes = com.torrentviewer.core.withEpisodeMeta(t.episodes, tmdbEps))
            }
        }
        episodesChecked = true
    }
    // Rating, cast and what's like it. Without a key or a connection the page is as it was.
    val tmdb by produceState<com.torrentviewer.core.TmdbTitle?>(null, initial.imdb) { value = com.torrentviewer.core.Tmdb.title(initial.imdb, initial.kind) }
    // Cinemeta hasn't heard of a brand-new title, so its page would be a bare poster and year. TMDB (fetched just above)
    // does know it, so borrow the plain facts it carries — synopsis, genres, runtime, backdrop — but only the ones the
    // title is still missing, so a full Cinemeta entry is never overwritten with TMDB's.
    LaunchedEffect(tmdb) {
        val m = tmdb ?: return@LaunchedEffect
        val t = title
        val merged = t.copy(
            plot = t.plot ?: m.overview,
            genres = t.genres.ifEmpty { m.genres },
            runtime = t.runtime ?: m.runtime,
            backdrop = t.backdrop ?: m.backdrop,
        )
        if (merged != t) {
            title = merged
            if (art == null) art = merged.wide
        }
    }
    val certificate = tmdb?.certificate
    val release = releaseOf(tmdb, initial.isSeries)
    if (com.torrentviewer.core.Kids.on && com.torrentviewer.core.tooOldForKids(certificate)) {
        TooOldForKids(title, certificate.orEmpty(), onBack)
        return
    }
    val saved by SavedStore.items.collectAsState()
    val history by History.items.collectAsState()
    val inList = saved.any { it.imdb == title.imdb && it.list == "later" }
    val liked = saved.any { it.imdb == title.imdb && it.list == "favorite" }

    val seasons = remember(title.episodes) { title.episodes.map { it.season }.filter { it > 0 }.distinct().sorted() }
    /** Where this series was left: the episode after the last one finished, or the one stopped part-way. */
    // What Stremio has seen counts too: after a reinstall, this phone's own history is empty.
    // And what Simkl and MDBList have seen, from any app that tells them.
    val stremio by com.torrentviewer.core.WatchedEverywhere.collectAsState(com.torrentviewer.core.Stremio.library.value)
    val continueAt = remember(history, title.episodes, stremio) { continueEpisode(title, history, stremio) }
    var season by rememberSaveable(title.imdb) { mutableStateOf<Int?>(null) }
    // Not while the episode list is still loading: that would throw away the season being come back to.
    LaunchedEffect(seasons) {
        if (seasons.isNotEmpty() && (season == null || season !in seasons)) season = continueAt?.season?.takeIf { it in seasons } ?: seasons.first()
    }
    // distinctBy: a catalogue listing an episode twice would crash the list (two rows with one key).
    val episodes = title.episodes.filter { it.season == season }.distinctBy { it.id }
    // Long-running anime: every episode by its number through the show, a hundred at a time.
    val through = title.numberedThrough
    val numbered = remember(title.episodes) {
        if (!through) emptyList() else absoluteNumbers(title.episodes.distinctBy { it.id }).toList()
    }
    val blocks = remember(numbered) { numbered.chunked(100) }
    var block by rememberSaveable(title.imdb) { mutableStateOf(0) }
    // Opens on the hundred the series was left in.
    LaunchedEffect(blocks) {
        if (block == 0) continueAt?.let { c -> blocks.indexOfFirst { b -> b.any { it.first.id == c.id } }.takeIf { it > 0 }?.let { block = it } }
    }
    var numberQuery by rememberSaveable(title.imdb) { mutableStateOf("") }
    val progress = remember(history, title.imdb, stremio, title.episodes) { episodeProgress(history, title.imdb, stremio, title.episodes) }

    var episode by remember(title.imdb) { mutableStateOf<Episode?>(null) }
    // Back from the player: the episode that was picked, once the list is in.
    var episodeId by rememberSaveable(title.imdb) { mutableStateOf<String?>(null) }
    LaunchedEffect(title.episodes) { if (episode == null) episode = title.episodes.find { it.id == episodeId } }
    var hits by remember(title.imdb) { mutableStateOf<List<Hit>?>(null) }
    var busy by remember(title.imdb) { mutableStateOf(false) }
    var quality by remember(title.imdb) { mutableStateOf<String?>(null) }
    /** Which request the visible sources belong to; answers arrive out of order. */
    var ticket by remember { mutableIntStateOf(0) }
    var sourcesJob by remember(initial.imdb) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Torrents under MIN_SEEDS (10) seeds are left out (Settings → Streaming), unless asked for on this page.
    val settingsNow by com.torrentviewer.core.SettingsStore.value.collectAsState()
    var manualWatchedSet by remember(title.imdb) { mutableStateOf(com.torrentviewer.core.WatchCoverage.manualWatchedEpisodes(title.imdb)) }
    val toggleEpisodeWatched: (Episode) -> Unit = { ep ->
        val epKey = Ep(ep.season, ep.episode)
        val applyToggle = {
            if (title.isSeries && title.episodes.isNotEmpty()) {
                val (next, count) = com.torrentviewer.core.WatchCoverage.toggleManualWatchedThrough(
                    title.imdb,
                    epKey,
                    title.episodes.map { Ep(it.season, it.episode) },
                )
                manualWatchedSet = com.torrentviewer.core.WatchCoverage.manualWatchedEpisodes(title.imdb)
                val prior = (count - 1).coerceAtLeast(0)
                val code = "S%02dE%02d".format(ep.season, ep.episode)
                watch.notes.tryEmit(
                    when {
                        next && prior > 0 -> "Marked $code and $prior prior watched"
                        next -> "Marked $code watched"
                        prior > 0 -> "Unmarked $code and $prior prior"
                        else -> "Marked $code unwatched"
                    }
                )
            } else {
                val next = com.torrentviewer.core.WatchCoverage.toggleManualWatched(title.imdb, epKey)
                manualWatchedSet = com.torrentviewer.core.WatchCoverage.manualWatchedEpisodes(title.imdb)
                watch.notes.tryEmit(
                    if (next) "Marked S%02dE%02d watched".format(ep.season, ep.episode)
                    else "Marked S%02dE%02d unwatched".format(ep.season, ep.episode)
                )
            }
        }
        if (settingsNow.lockWatchTracking) {
            if (FilesLock.code() == null) {
                watch.notes.tryEmit("Set a PIN in Settings → Lock first")
            } else if (FilesLock.needed()) {
                FilesLock.askAction { applyToggle() }
            } else {
                applyToggle()
            }
        } else {
            applyToggle()
        }
    }
    val cachedIds by TorBox.cached.collectAsState()
    var showFew by remember(title.imdb) { mutableStateOf(false) }
    // Settings → Streaming's left-out resolutions, codecs and formats: gone from the list, its pills and every download pick.
    // Worked out only when what they depend on changes, not on every redraw: hundreds of sources, each read by several regexes.
    val leaveOut = settingsNow.leaveOut
    val hideFew = settingsNow.hideFewSeeds
    val cachedLower = remember(cachedIds) { cachedIds.mapTo(HashSet()) { c -> c.lowercase() } }
    // distinctBy: a list crashes on two rows with one id, wherever the sources came from.
    /** Settings → Leave out set aside for this title, from the note under the pills. */
    var showLeft by remember(title.imdb) { mutableStateOf(false) }
    /** The season in view being asked for afresh (its pill's ↻). */
    var refetching by remember(title.imdb) { mutableStateOf(false) }
    val kept = remember(hits, leaveOut, cachedLower, showLeft) { hits?.filter { allowed(it, if (showLeft) emptyList() else leaveOut, cachedLower) }?.distinctBy { it.id } }
    // Only the resolutions picked in Settings → Preferred download → Resolutions are shown in the list and its pills (the
    // owner's ask): a known resolution left out is hidden; a source with no stated resolution stays, so a list of mostly
    // unlabelled plugin links isn't gutted. Empty set (Any) shows every resolution, as before.
    val showRes = emptySet<String>()
    val keptShown = remember(kept, showRes) { if (showRes.isEmpty()) kept else kept?.filter { it.quality == null || it.quality in showRes } }
    val resNote = if (showRes.isEmpty()) null else "Only your resolutions (${showRes.sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }.joinToString(", ")}) · Settings → Preferred download"
    // How many Leave out took away: a plugin's "47 links" with far fewer listed was them (the owner asked) — most plugin
    // links don't say their format, and "Other / not stated" left out drops them all.
    val hiddenLeft = remember(hits, leaveOut, cachedLower, showLeft) {
        if (showLeft) 0 else hits.orEmpty().distinctBy { it.id }.count { allowed(it, emptyList(), cachedLower) && !allowed(it, leaveOut, cachedLower) }
    }
    val atQuality = remember(keptShown, quality) { keptShown.orEmpty().filter { quality == null || it.quality == quality } }
    val shown = remember(atQuality, hideFew, showFew, cachedLower) { if (hideFew && !showFew) atQuality.filterNot { fewSeeds(it, cachedLower) } else atQuality }
    val hiddenFew = atQuality.size - shown.size
    var sheet by remember { mutableStateOf(false) }
    /** Download on a film or an episode: its releases, to pick one from. */
    var downloadSheet by remember { mutableStateOf(false) }
    var reviews by remember { mutableStateOf(false) }
    var awardsOpen by remember { mutableStateOf(false) }
    /** The releases' language, by its code; empty is any language. */
    var lang by rememberSaveable(title.imdb) { mutableStateOf("") }
    fun searchLang() = LANGS.find { it.code == lang }
    var pickingLang by remember { mutableStateOf(false) }
    var expanded by remember(title.imdb) { mutableStateOf(false) }
    /** "Download season" open: the season, and its packs (null while still looking). */
    var seasonPacks by remember(title.imdb) { mutableStateOf<Pair<Int, List<Hit>?>?>(null) }
    /** The trailer playing in its card, over the page: its YouTube id. */
    var trailerId by remember(title.imdb) { mutableStateOf<String?>(null) }
    /** The scene-by-scene story open: the film's, or [storyEp]'s. */
    var storyOpen by remember(title.imdb) { mutableStateOf(false) }
    var storyEp by remember(title.imdb) { mutableStateOf<Episode?>(null) }
    /** The batch download sheet's seasons, while it is open: the one in view, or every season the show has. */
    var batchFor by remember(title.imdb) { mutableStateOf<List<Int>?>(null) }
    /** "All seasons" chosen in the Get Batch! sheet rather than the season in view; kept while that sheet is open. */
    var batchAll by remember(title.imdb) { mutableStateOf(false) }
    /** A source's ⬇ asked: where to download it (this app or another), for that source and its episode. */
    var downloadFor by remember(title.imdb) { mutableStateOf<Pair<Hit, Episode?>?>(null) }
    /** A link to save internally: its "Download file" sheet first. */
    var fileFor by remember(title.imdb) { mutableStateOf<Pair<Hit, Episode?>?>(null) }
    /** An episode's ⬇ or a season's Download asked: this app's downloader, or another app's. */
    var askEpisode by remember(title.imdb) { mutableStateOf<Episode?>(null) }
    /** A film's Download in the actions row: internal or external first. */
    var askFilm by remember(title.imdb) { mutableStateOf(false) }
    var askSeason by remember(title.imdb) { mutableStateOf<Int?>(null) }
    /** The batch sheet hands its picks to another app's downloader instead of this one's. */
    var batchExternal by remember(title.imdb) { mutableStateOf(false) }
    /** Where the batch sheet's links go: a tap's default, or the app held-and-picked on the way in. */
    var batchTo by remember(title.imdb) { mutableStateOf<Downloader>(Downloader.Default) }
    /** A source's ⋯ open: the source, and the episode it is for. */
    var actions by remember(title.imdb) { mutableStateOf<Pair<Hit, Episode?>?>(null) }
    val list = rememberLazyListState()
    // The collapsing top bar brings in the title only once the hero picture has scrolled up under it (the owner's
    // ask: at the hero's end, not midway). The hero's own measured height, less the bar's height, is that scroll point;
    // until it's measured a safe default stands in.
    val density = LocalDensity.current
    val topBarPx = WindowInsets.statusBars.getTop(density) + with(density) { 52.dp.roundToPx() }
    var heroPx by remember(initial.imdb) { mutableIntStateOf(0) }

    /** Stops any in-flight source search immediately, keeping whatever links were already found. */
    fun stopLoadingSources() {
        ++ticket
        busy = false
        sourcesJob?.cancel()
        sourcesJob = null
    }

    fun findSources(ep: Episode?): Deferred<List<Hit>> {
        // The filter pill's pick, checked against the sources installed right now. Here rather than once at launch:
        // the plugins finish loading after the first frame, so a pick checked then would look gone and be dropped.
        applyStreamSource()
        sourcesJob?.cancel()
        val mine = ++ticket
        busy = true
        hits = null
        quality = null
        episode = ep
        episodeId = ep?.id
        val run: suspend (OnHits) -> List<Hit> = { onHits ->
            try {
                // The Stremio addons' streams and the CloudStream plugins', side by side.
                com.torrentviewer.mobile.cs.CsStreams.withPlugins(title, ep, onHits) { fromAddons ->
                    if (ep != null) searchEpisode(title, ep.season, ep.episode, fromAddons, searchLang())
                    else searchStreams(title.title, title.imdb, title.year?.take(4), lang = searchLang(), onHits = fromAddons, type = title.type)
                }
            } finally {
                if (mine == ticket) busy = false
            }
        }
        return scope.quickest(run, onHits = { partial -> if (mine == ticket) hits = partial }, graceMs = 1500L).also { d ->
            sourcesJob = d
            scope.launch { val all = d.await(); if (mine == ticket && hits.isNullOrEmpty()) hits = all }
        }
    }

    // Show cached sources immediately on subsequent opens instead of the unloaded message.
    LaunchedEffect(title.imdb, episode?.id) {
        if (hits != null || busy) return@LaunchedEffect
        val epId = episode?.id
        val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SourcesCache.get(title.imdb, epId)
        }
        if (cached.isNotEmpty() && hits == null && !busy && episode?.id == epId) hits = cached
    }

    // Persist loaded sources so returning to this show displays them immediately.
    LaunchedEffect(busy, hits, episode?.id, title.imdb) {
        if (busy) return@LaunchedEffect
        val now = hits ?: return@LaunchedEffect
        if (now.isEmpty()) return@LaunchedEffect
        val epId = episode?.id
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SourcesCache.put(title.imdb, epId, now)
        }
    }

    // Once a search is done, the links that don't say their size are asked (a byte each), so every row shows one.
    LaunchedEffect(busy, ticket) {
        if (busy) return@LaunchedEffect
        val now = hits ?: return@LaunchedEffect
        if (now.none { it.direct && it.size <= 0 && !isPlaylist(it) }) return@LaunchedEffect
        val described = runCatching { LinkProbe.describe(now, sizes = true) }.getOrNull() ?: return@LaunchedEffect
        if (hits === now) hits = described
    }

    /** The sources' ↻: every addon and plugin asked again, not their answers kept from earlier. */
    fun reloadSources(ep: Episode?) {
        if (busy) return
        SourcesCache.forget(title.imdb, ep?.id)
        com.torrentviewer.core.forgetStreams()
        scope.launch {
            com.torrentviewer.mobile.cs.CsPlugins.forgetPages()
            findSources(ep)
        }
    }

    /** We already hold this exact film or episode: say where it is and don't start a second copy. Packs and bare links never match. */
    fun alreadyGrabbed(job: DownloadJob): Boolean {
        if (!Downloads.alreadyHave(job)) return false
        watch.notes.tryEmit("Already downloaded — it's in your Downloads")
        return true
    }

    /** Keep a release on the phone, in the Downloads tab. */
    fun keep(hit: Hit, ep: Episode?) {
        val job = downloadJob(hit, title, ep)
        if (alreadyGrabbed(job)) return
        Downloads.add(job)
        watch.notes.tryEmit("Downloading ${ep?.let { "${title.title} · ${episodeTag(it.season, it.episode)}" } ?: title.title} — see Downloads")
    }

    /** Nothing found; with a language picked, that is the likely reason, so it says so. */
    fun noneFound(what: String) = when {
        !Addons.hasStreams && com.torrentviewer.mobile.cs.CsPlugins.providers().isEmpty() -> Addons.NONE_YET
        lang.isEmpty() -> "No sources found for $what."
        else -> "No $what in ${langName(lang)} — change the language and try again."
    }

    /** An episode's Download: its releases to pick from, as a film's. */
    /**
     * One tap, one download: the release that best fits Settings → Preferred download, from the sources
     * already on screen when they're this one's, else a fresh search — decided as soon as a pick as preferred
     * is in ([SeasonBatch.gather]), or after [QUICK_PICK_MS] with what has come.
     */
    fun quickDownload(ep: Episode?, external: Boolean = false, to: Downloader = Downloader.Default) {
        val prefs = downloadPrefs()
        val what = ep?.let { "${title.title} · ${episodeTag(it.season, it.episode)}" } ?: title.title
        val loaded = hits?.takeIf { !busy && episode?.id == ep?.id }
        if (loaded == null) watch.notes.tryEmit("Finding the best ${prefs.quality.ifEmpty { "source" }} for $what…")
        // Not this page's job: leaving the page mustn't drop a download that was asked for.
        com.torrentviewer.core.AppScope.launch {
            val all = loaded ?: SeasonBatch.gather(QUICK_PICK_MS, QUICK_MIN_MS) { onHits ->
                com.torrentviewer.mobile.cs.CsStreams.withPlugins(title, ep, onHits) { fromAddons ->
                    if (ep != null) searchEpisode(title, ep.season, ep.episode, fromAddons)
                    else searchStreams(title.title, title.imdb, title.year?.take(4), onHits = fromAddons, type = title.type)
                }
            }
            // Torrents are ruled out of the automatic pick unless the viewer set Source to Torrent (the owner's ask):
            // a one-tap download sticks to direct links, so it never silently starts a swarm.
            val savable = allowedHits(all).let { c -> if (prefs.source == "Torrent") c else c.filter { it.direct } }
            // Links that don't say what they are, asked for their file names first: a light 720p MKV among them wins.
            val pick = preferredPick(LinkProbe.describe(savable), prefs)
            if (pick == null) watch.notes.tryEmit(
                if (prefs.source != "Torrent" && allowedHits(all).any { !it.direct }) "No direct link to download $what — open its sources to pick a torrent."
                else "Nothing that can be saved was found for $what.",
            )
            else if (external) {
                ExternalDownloaders.note(openInDownloader(context, pick, what, to), many = false)?.let { watch.notes.tryEmit(it) }
            } else {
                val job = downloadJob(pick, title, ep)
                if (!alreadyGrabbed(job)) {
                    Downloads.add(job)
                    watch.notes.tryEmit("Downloading $what · ${describePick(pick)}")
                }
            }
        }
    }

    /**
     * A film's Download opens the full source-actions sheet (share, copy link, add to queue, download, play, mirrors…)
     * already pointed at the default pick — the smallest direct-download file at the resolution and format set in
     * Settings → Preferred download ([preferredPick] over the direct, savable links). The owner's ask: not a one-tap
     * grab, but that same sheet a source row's ⋯ gives, opened on the preferred link. Only when nothing direct is
     * loaded yet (or there are only torrents) does it fall back to the search-and-pick flow.
     */
    fun grabFilm() {
        val prefs = downloadPrefs()
        val savable = allowedHits((hits?.takeIf { !busy && episode == null }).orEmpty()).filter { it.direct && canSave(it) }
        val best = preferredPick(savable, prefs) ?: savable.firstOrNull()
        if (best != null) actions = best to null else askFilm = true
    }

    /** An episode's ⬇: first, which downloader; then the release Settings → Preferred download picks. */
    fun downloadEpisode(ep: Episode) { askEpisode = ep }

    /**
     * A whole season in one go: the best pack that is that season, else a complete-series
     * pack — the download then takes only that season's episodes out of it.
     */
    /** A season pack is this season alone, or a complete series that holds it; the download takes only this season's episodes. */
    fun packsOf(hits: List<Hit>, s: Int) = hits.filter {
        !it.direct && ((it.scope == Scope.SEASON && parseEpisode(it.release) == null && s in seasonsIn(it.release)) || it.scope == Scope.COMPLETE)
    }

    /** The season's packs, listed to pick one from, as they arrive. */
    fun downloadSeason(s: Int) {
        seasonPacks = s to null
        scope.launch {
            val first = title.episodes.firstOrNull { it.season == s }?.episode ?: 1
            val all = runCatching {
                searchEpisode(title, s, first, { partial -> if (seasonPacks?.first == s) seasonPacks = s to packsOf(partial, s) }, searchLang())
            }.getOrDefault(emptyList())
            if (seasonPacks?.first == s) seasonPacks = s to packsOf(all, s)
        }
    }

    fun keepSeason(hit: Hit, s: Int) {
        seasonPacks = null
        Downloads.add(downloadJob(hit, title).copy(season = s))
        watch.notes.tryEmit("Downloading season $s of ${title.title} — see Downloads")
    }

    // Opening a series' page is seeing what is out: its new-episode count starts again from here.
    LaunchedEffect(title.imdb, title.episodes.size) { NewEpisodes.markSeen(title) }

    // A film has one thing to look for: look once the title is known to be one — not before, as a series a catalogue
    // listed as a film then showed a list of releases first and its episodes (with their pictures) only after.
    // A series with no episode list anywhere is searched as a whole, as a film is.
    // Sources are loaded on demand via the "Load!" button (or restored immediately from SourcesCache).
    // No automatic network fetch on open.
    // Once the whole-title search is in: a "film" whose releases are a series' becomes that series, and a
    // series with no episode list gets one from what its releases name — so either has episodes and a season download.
    LaunchedEffect(busy, title.imdb, title.kind) {
        val found = hits
        if (busy || found.isNullOrEmpty() || episode != null) return@LaunchedEffect
        val names = found.flatMap { listOf(it.release, it.name) }.filter { it.isNotBlank() }
        val t = title
        if (!t.isSeries) {
            if (!looksLikeSeries(found.map { it.release.ifBlank { it.name } })) return@LaunchedEffect
            val series = Meta.title(t.imdb, "tv")?.takeIf { it.isSeries } ?: t.copy(kind = "tv", type = "series")
            val eps = series.episodes.ifEmpty { com.torrentviewer.core.Tmdb.episodes(series.imdb) }.ifEmpty { episodesFromReleases(series.imdb, names) }
            if (eps.isEmpty()) return@LaunchedEffect
            hits = null
            title = series.copy(episodes = eps)
        } else if (t.episodes.isEmpty()) {
            val eps = episodesFromReleases(t.imdb, names)
            if (eps.isNotEmpty()) { hits = null; title = t.copy(episodes = eps) }
        }
    }

    /** What the big button plays: the episode last looked at, where the series was left, or the first of the season. */
    val upNext = episode ?: continueAt ?: if (through) numbered.firstOrNull()?.first else episodes.firstOrNull()

    /**
     * What Play tries, in turn, until one plays: the preferred resolution's (720p) first — in the list's own order, plugin
     * links first — then the rest; never another app's or a dead torrent. A dozen at most.
     */
    // What's downloaded: Play opens a saved copy of the film or an episode rather than streaming it — at once, no data used.
    val savedFiles by Downloads.finished.collectAsState()
    val savedEps = remember(savedFiles, title.imdb) { Downloads.savedEpisodes(title.imdb) + com.torrentviewer.core.WatchCoverage.externalEpisodes(title.imdb) }
    val savedFilm = remember(savedFiles, title.imdb, title.isSeries) { if (title.isSeries) null else Downloads.copyOf(title.imdb, null) }

    /** [f] played from where the title was left (whichever copy played it), or from the start. */
    fun playSaved(f: Finished, fromStart: Boolean = false) {
        stopLoadingSources()
        watch.playFile(f.path, f.label, title, f.poster ?: title.poster, fromStart)
    }

    /** The saved copy of what [item] (Continue Watching's last play of this title) was: its episode, for a series. */
    fun savedCopyOf(item: com.torrentviewer.core.Item): Finished? {
        val ep = if (!title.isSeries) null
        else item.files?.find { it.index == item.lastFileIndex }?.name?.let { com.torrentviewer.core.parseEpisode(it) } ?: item.titleName?.let { com.torrentviewer.core.parseEpisode(it) } ?: return null
        return Downloads.copyOf(title.imdb, ep)
    }

    /** The resolution Play aims for now: the preferred streaming one (Settings → Playback), Auto by the connection. */
    fun streamAim() = Downloads.maxStreamDataSaverQuality()
        ?: com.torrentviewer.core.streamTarget(com.torrentviewer.core.SettingsStore.value.value.streamQuality, Downloads.metered())

    /**
     * The sources Play tries, in order: at the preferred streaming resolution first (not the download one), then the
     * nearest below, then above ([com.torrentviewer.core.streamOrder]); each one that fails gives way to the next.
     *
     * Torrents are ruled out of the default stream unless the viewer set Source to Torrent (the owner's ask): the big
     * Play and the poster tap stick to direct links, so they never silently start a swarm. Tapping a torrent row by
     * hand still plays it — that goes straight through [Watch.stream], not this line.
     */
    fun playLine(hits: List<Hit>): List<Hit> {
        val direct = downloadPrefs().source != "Torrent"
        return com.torrentviewer.core.MirrorHealth.sortByHealth(com.torrentviewer.core.streamOrder(allowedHits(hits).filter { com.torrentviewer.core.StreamOnly.allows(it.addon) && !it.external && !deadTorrent(it) && !placeholderStream(it) && (!direct || it.direct) }, streamAim())).take(12)
    }

    /** The "nothing to play" note, but when the default direct-only line emptied over torrents, points at the sources list. */
    fun noneToStream(ready: List<Hit>, what: String): String =
        if (downloadPrefs().source != "Torrent" && ready.any { !it.external && !deadTorrent(it) && !it.direct })
            "No direct stream for $what — open its sources to pick a torrent."
        else noneFound(what)

    /** What the page's cast icon hands the TV ([CastControl]): the default direct pick on screen, or a note when none. */
    fun castResult(): CastResult = playLine(shown).firstOrNull()
        ?.let { CastTarget(it.uri, it.name, title.title, title.art, 0.0) }
        ?: CastNote(if (busy) "Still finding sources…" else noneToStream(shown, title.title))

    /** [line] played from its first; a note when that isn't at the resolution asked for. */
    fun playFrom(line: List<Hit>, tag: String? = null, ep: Episode? = null, silentNote: Boolean = false) {
        if (!silentNote) {
            com.torrentviewer.core.streamNote(line.firstOrNull(), streamAim())?.let { watch.notes.tryEmit(it) }
        }
        // The page's whole list goes along, for the player's Sources panel (only when it's this episode's).
        watch.streamFirstOf(line, title, tag, ep, among = hits?.takeIf { episode?.id == ep?.id }.orEmpty().ifEmpty { line })
    }

    fun playInstant(ep: Episode?, what: String) {
        val tag = ep?.let { episodeTag(it.season, it.episode) }
        val readyNow = if (ep == null || episode?.id == ep.id) hits.orEmpty() else emptyList()
        val nowLine = playLine(readyNow)
        if (nowLine.isNotEmpty()) {
            playFrom(nowLine, tag, ep)
            return
        }
        applyStreamSource()
        sourcesJob?.cancel()
        val mine = ++ticket
        busy = true
        hits = null
        quality = null
        episode = ep
        episodeId = ep?.id
        var startedHit: Hit? = null
        val instantStartedAt = System.currentTimeMillis()
        val instantAimH = com.torrentviewer.core.resolutionOf(streamAim())
        sourcesJob = scope.launch {
            val all = try {
                com.torrentviewer.mobile.cs.CsStreams.withPlugins(
                    title,
                    ep,
                    onHits = { partial ->
                        if (mine != ticket) return@withPlugins
                        val ordered = com.torrentviewer.core.MirrorHealth.sortByHealth(partial)
                        hits = ordered
                        // Wait once for the target resolution (<= aimH) before starting playback — avoids
                        // wasting data on 1080p/720p and jarring mid-playback switches. Launch immediately
                        // on a match, or fall back quickly after 1.8s / search completion so the first tap always plays.
                        val line = playLine(ordered)
                        val first = line.firstOrNull()
                        if (first != null) {
                            val firstH = com.torrentviewer.core.resolutionOf(first.quality)
                                ?: Regex("(?i)(2160|1440|1080|720|480|360|240)p").find("${first.name} ${first.release}")?.groupValues?.getOrNull(1)?.toIntOrNull()
                            val isMatch = instantAimH == null || (firstH != null && firstH <= instantAimH)
                            val timedOut = System.currentTimeMillis() - instantStartedAt >= 1_800L
                            if (startedHit == null) {
                                if (isMatch || timedOut) {
                                    startedHit = first
                                    playFrom(line, tag, ep, silentNote = !isMatch)
                                }
                            } else {
                                watch.upgradeIfBetter(title.imdb, ep?.id, first, ordered, streamAim(), emitNote = false)
                            }
                        }
                    },
                ) { fromAddons ->
                    if (ep != null) searchEpisode(title, ep.season, ep.episode, fromAddons, searchLang())
                    else searchStreams(title.title, title.imdb, title.year?.take(4), lang = searchLang(), onHits = fromAddons, type = title.type)
                }
            } finally {
                if (mine == ticket) busy = false
            }
            if (mine != ticket) return@launch
            val finalOrdered = com.torrentviewer.core.MirrorHealth.sortByHealth(all)
            if (finalOrdered.isNotEmpty()) hits = finalOrdered
            val finalLine = playLine(finalOrdered)
            val launched = startedHit
            if (launched == null) {
                if (finalLine.isNotEmpty()) playFrom(finalLine, tag, ep)
                else watch.notes.tryEmit(noneToStream(finalOrdered, what))
            } else {
                val best = finalLine.firstOrNull()
                if (best != null) {
                    watch.upgradeIfBetter(title.imdb, ep?.id, best, finalOrdered, streamAim())
                }
            }
        }
    }

    fun playEpisode(ep: Episode) = scope.launch {
        // Downloaded: the saved copy, no search.
        Downloads.copyOf(title.imdb, Ep(ep.season, ep.episode))?.let { playSaved(it); return@launch }
        playInstant(ep, episodeTag(ep.season, ep.episode))
    }

    var activeInlineItem by remember(title.imdb) { mutableStateOf<InlinePlayItem?>(null) }
    var inlineLoadingEp by remember(title.imdb) { mutableStateOf<Ep?>(null) }
    var preloadingSeason by remember(title.imdb) { mutableStateOf<Int?>(null) }
    var preloadedSeasons by remember(title.imdb) { mutableStateOf<Set<Int>>(emptySet()) }
    var seasonWarmedAt by remember(title.imdb) { mutableStateOf<Map<Int, Long>>(emptyMap()) }
    var seasonNeedsReload by remember(title.imdb) { mutableStateOf<Set<Int>>(emptySet()) }
    var seasonTick by remember(title.imdb) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(title.imdb, seasonWarmedAt) {
        if (seasonWarmedAt.isNotEmpty()) {
            while (true) {
                kotlinx.coroutines.delay(30_000L)
                seasonTick = System.currentTimeMillis()
            }
        }
    }
    var preloadJob by remember(title.imdb) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var seasonInfoOpen by remember(title.imdb) { mutableStateOf(false) }

    fun preloadSeason(sNum: Int, fromEp: Int? = null, maxCount: Int? = null, silent: Boolean = false) {
        applyStreamSource()
        val aim = streamAim()
        val aimCapH = Downloads.maxDataSaverHeight()
            ?: Regex("(?i)(2160|1440|1080|720|480|360|240)p").find(aim)?.groupValues?.getOrNull(1)?.toIntOrNull()
        fun epHeight(h: Hit): Int? {
            val hay = "${h.quality.orEmpty()} ${h.name} ${h.release}"
            val m = Regex("(?i)(2160|1440|1080|720|480|360|240)p").find(hay)
                ?: Regex("(?i)4k").find(hay)?.let { return 2160 }
            return m?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        fun rankDirects(raw: List<Hit>): List<Hit> {
            val directs = com.torrentviewer.core.streamOrder(
                allowedHits(raw).filter { com.torrentviewer.core.StreamOnly.allows(it.addon) && !it.external && !placeholderStream(it) && it.direct && it.uri.startsWith("http", ignoreCase = true) },
                aim,
            )
            if (directs.isEmpty() || aimCapH == null) return directs
            val within = directs.filter { val h = epHeight(it); h != null && h <= aimCapH }.sortedByDescending { epHeight(it) ?: 0 }
            val adaptive = directs.filter { epHeight(it) == null }
            val above = directs.filter { val h = epHeight(it); h != null && h > aimCapH }.sortedBy { epHeight(it) ?: Int.MAX_VALUE }
            return (within + adaptive + above).distinctBy { it.uri }
        }
        fun needsPrewarm(epId: String): Boolean {
            val cached = SeasonPrefetchCache.get(title.imdb, epId)
            if (cached.isEmpty()) return true
            val top = rankDirects(cached).take(3)
            return top.isNotEmpty() && top.none { StreamPrewarmCache.get(it.uri)?.alive == true }
        }
        val eps = title.episodes
            .filter { it.season == sNum && (fromEp == null || it.episode >= fromEp) }
            .sortedBy { it.episode }
            .let { if (maxCount != null) it.take(maxCount) else it }
            .filter { needsPrewarm(it.id) }
        if (eps.isEmpty()) {
            if (!silent) {
                val now = System.currentTimeMillis()
                preloadedSeasons = preloadedSeasons + sNum
                if (sNum !in seasonWarmedAt) seasonWarmedAt = seasonWarmedAt + (sNum to now)
                seasonNeedsReload = seasonNeedsReload - sNum
                seasonTick = now
                watch.notes.tryEmit("Season $sNum streams already cached")
            }
            return
        }
        if (!silent) {
            preloadJob?.cancel()
            preloadingSeason = sNum
        }
        val job = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val anyAlive = java.util.concurrent.atomic.AtomicBoolean(false)
            try {
                val sem = kotlinx.coroutines.sync.Semaphore(3)
                kotlinx.coroutines.coroutineScope {
                    eps.forEach { epItem ->
                        launch {
                            sem.acquire()
                            try {
                                var found = SeasonPrefetchCache.get(title.imdb, epItem.id)
                                if (found.isEmpty()) {
                                    found = com.torrentviewer.mobile.cs.CsStreams.withPlugins(title, epItem, {}) { fromAddons ->
                                        searchEpisode(title, epItem.season, epItem.episode, fromAddons, searchLang())
                                    }
                                    if (found.isNotEmpty()) {
                                        SeasonPrefetchCache.put(title.imdb, epItem.id, found)
                                        SourcesCache.put(title.imdb, epItem.id, found)
                                        anyAlive.set(true)
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                            val ts = System.currentTimeMillis()
                                            seasonWarmedAt = seasonWarmedAt + (sNum to ts)
                                            seasonNeedsReload = seasonNeedsReload - sNum
                                            seasonTick = ts
                                        }
                                    }
                                }
                                // Pre-resolve redirects & cache the first 512 KB / .m3u8 playlist for the winning mirror.
                                val candidates = rankDirects(found).take(3)
                                for (cand in candidates) {
                                    val isHls = cand.mime?.contains("mpegurl", ignoreCase = true) == true ||
                                        Regex("(?i)\\.m3u8($|\\?)").containsMatchIn(cand.uri)
                                    val warm = StreamPrewarmCache.prewarm(cand.uri, cand.headers, isHls)
                                    if (warm.alive) { anyAlive.set(true); break }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                sem.release()
                            }
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (anyAlive.get()) {
                    seasonWarmedAt = seasonWarmedAt + (sNum to now)
                    seasonNeedsReload = seasonNeedsReload - sNum
                    if (!silent) preloadedSeasons = preloadedSeasons + sNum
                } else if (!silent) {
                    seasonNeedsReload = seasonNeedsReload + sNum
                    seasonWarmedAt = seasonWarmedAt - sNum
                }
                seasonTick = now
            } finally {
                if (!silent && preloadingSeason == sNum) preloadingSeason = null
            }
        }
        if (!silent) preloadJob = job
    }
    var inlineJob by remember(title.imdb) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var inlinePlayToken by remember(title.imdb) { mutableStateOf(0L) }
    LaunchedEffect(settingsNow.largeEpisodeCards) {
        if (!settingsNow.largeEpisodeCards) {
            inlinePlayToken++
            inlineJob?.cancel()
            inlineJob = null
            InlineEpisodeSlot.stopAll()
            activeInlineItem = null
            inlineLoadingEp = null
        }
    }

    LaunchedEffect(title.imdb) {
        val pending = InlineEpisodeSlot.pendingReturnItem
        if (pending != null && InlineEpisodeSlot.pendingReturnImdb == title.imdb) {
            InlineEpisodeSlot.pendingReturnItem = null
            InlineEpisodeSlot.pendingReturnKey = null
            InlineEpisodeSlot.pendingReturnImdb = null
            activeInlineItem = pending
        }
    }

    DisposableEffect(title.imdb) {
        onDispose {
            inlinePlayToken++
            inlineJob?.cancel()
            // Keep pendingReturnItem intact when expanding into fullscreen so tilt-back can restore it.
            if (!InlineEpisodeSlot.expandedFromInline) {
                InlineEpisodeSlot.stopAll()
            }
            activeInlineItem = null
        }
    }

    fun playEpisodeInline(ep: Episode) {
        if (!settingsNow.largeEpisodeCards) {
            playEpisode(ep)
            return
        }
        val key = Ep(ep.season, ep.episode)
        if (inlineLoadingEp == key) {
            ++inlinePlayToken
            inlineJob?.cancel()
            inlineJob = null
            inlineLoadingEp = null
            stopLoadingSources()
            return
        }
        stopLoadingSources()
        val myToken = ++inlinePlayToken
        inlineJob?.cancel()
        InlineEpisodeSlot.stopAll()
        activeInlineItem = null
        // Downloaded: play the saved copy right inside the episode card frame.
        Downloads.copyOf(title.imdb, key)?.let { saved ->
            inlineLoadingEp = null
            activeInlineItem = InlinePlayItem(
                epId = "${ep.season}x${ep.episode}",
                uri = saved.path,
                isLocal = true,
                hls = false,
                headers = emptyMap(),
                ep = ep,
                onExpand = {
                    InlineEpisodeSlot.stopAll()
                    activeInlineItem = null
                    playSaved(saved)
                },
                onPausedDispose = {
                    if (activeInlineItem?.ep?.season == ep.season && activeInlineItem?.ep?.episode == ep.episode) {
                        activeInlineItem = null
                    }
                },
            )
            return
        }
        inlineLoadingEp = key
        inlineJob = scope.launch {
            try {
                val maxH = Downloads.maxDataSaverHeight()
                    ?: Regex("(?i)(2160|1440|1080|720|480|360|240)p").find(streamAim())?.groupValues?.getOrNull(1)?.toIntOrNull()
                fun parsedHeight(h: Hit): Int? {
                    val hay = "${h.quality.orEmpty()} ${h.name} ${h.release}"
                    val m = Regex("(?i)(2160|1440|1080|720|480|360|240)p").find(hay)
                        ?: Regex("(?i)4k").find(hay)?.let { return 2160 }
                    return m?.groupValues?.getOrNull(1)?.toIntOrNull()
                }
                fun resLabel(h: Hit): String = h.quality?.takeIf { it.isNotBlank() }
                    ?: parsedHeight(h)?.let { "${it}p" }
                    ?: "Auto"
                fun orderDirects(line: List<Hit>): List<Hit> {
                    val directs = line.filter { it.direct && !placeholderStream(it) }
                    if (directs.isEmpty() || maxH == null) return directs
                    // Prefer highest quality <= Data Saver cap, then unknown/HLS (capped by ExoPlayer), then smallest above cap.
                    val within = directs.filter { val h = parsedHeight(it); h != null && h <= maxH }
                        .sortedByDescending { parsedHeight(it) ?: 0 }
                    val adaptive = directs.filter { parsedHeight(it) == null }
                    val above = directs.filter { val h = parsedHeight(it); h != null && h > maxH }
                        .sortedBy { parsedHeight(it) ?: Int.MAX_VALUE }
                    return (within + adaptive + above).distinctBy { it.uri }
                }

                val triedUris = mutableSetOf<String>()
                var notedFallback = false
                var sawAimMatch = false
                var fromPrefetchCache = false
                var activeDeferred: Deferred<List<Hit>>? = null

                fun allDirectsFrom(raw: List<Hit>): List<Hit> {
                    val ordered = orderDirects(com.torrentviewer.core.streamOrder(allowedHits(raw).filter { com.torrentviewer.core.StreamOnly.allows(it.addon) && !it.external && !placeholderStream(it) && it.direct && it.uri.startsWith("http", ignoreCase = true) }, streamAim()))
                    val aliveOnly = ordered.filterNot { StreamPrewarmCache.isDead(it.uri) }
                    return aliveOnly.ifEmpty { ordered }
                }

                fun fallbackTorrentsFrom(raw: List<Hit>): List<Hit> =
                    allowedHits(raw).filter { com.torrentviewer.core.StreamOnly.allows(it.addon) && !it.external && !it.direct && !deadTorrent(it) && !placeholderStream(it) && it.seeders > 0 }
                        .sortedWith(compareByDescending<Hit> { it.seeders })

                fun launchInlineCandidate(candidate: Hit, knownPool: List<Hit>, allLine: List<Hit>) {
                    if (myToken != inlinePlayToken) return
                    triedUris.add(candidate.uri)
                    val aimNow = streamAim()
                    val aimHeightNow = com.torrentviewer.core.resolutionOf(aimNow)
                    val candHeightNow = parsedHeight(candidate)
                    if (aimHeightNow != null && (candHeightNow == aimHeightNow || knownPool.any { parsedHeight(it) == aimHeightNow })) {
                        sawAimMatch = true
                    }
                    if (triedUris.size == 1) {
                        val src = candidate.addon.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                        val warmNow = StreamPrewarmCache.get(candidate.uri)?.alive == true
                        val tag = if (warmNow) " · ready" else if (fromPrefetchCache) " · cached" else ""
                        watch.notes.tryEmit("Playing ${resLabel(candidate)}$src$tag")
                    } else if (!notedFallback && aimHeightNow != null && candHeightNow != null && candHeightNow != aimHeightNow) {
                        notedFallback = true
                        val msg = if (sawAimMatch) {
                            "$aimNow failed — trying ${resLabel(candidate)}"
                        } else {
                            "No $aimNow source — playing ${resLabel(candidate)}"
                        }
                        watch.notes.tryEmit(msg)
                    } else if (!notedFallback && !busy) {
                        com.torrentviewer.core.streamNote(candidate, aimNow)?.let {
                            notedFallback = true
                            val msg = if (sawAimMatch) "$aimNow failed — trying ${resLabel(candidate)}" else it
                            watch.notes.tryEmit(msg)
                        }
                    }
                    val isHls = candidate.mime?.contains("mpegurl", ignoreCase = true) == true ||
                        Regex("(?i)\\.m3u8($|\\?)").containsMatchIn(candidate.uri)
                    activeInlineItem = InlinePlayItem(
                        epId = "${ep.season}x${ep.episode}",
                        uri = candidate.uri,
                        isLocal = false,
                        hls = isHls,
                        headers = candidate.headers,
                        mime = candidate.mime,
                        ep = ep,
                        onExpand = {
                            val keepReturn = InlineEpisodeSlot.pendingReturnItem
                            val keepKey = InlineEpisodeSlot.pendingReturnKey
                            val keepExpanded = InlineEpisodeSlot.expandedFromInline
                            val keepStart = InlineEpisodeSlot.expandStartSeconds
                            InlineEpisodeSlot.stopAll()
                            if (keepExpanded && keepReturn != null) {
                                InlineEpisodeSlot.expandedFromInline = true
                                InlineEpisodeSlot.pendingReturnItem = keepReturn
                                InlineEpisodeSlot.pendingReturnKey = keepKey
                                InlineEpisodeSlot.pendingReturnImdb = title.imdb
                                InlineEpisodeSlot.expandStartSeconds = keepStart
                            }
                            activeInlineItem = null
                            val aim = streamAim()
                            val aimH = com.torrentviewer.core.resolutionOf(aim)
                            val candH = parsedHeight(candidate)
                            val liveAll = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                            val liveLine = playLine((liveAll + allLine).distinctBy { it.uri }).ifEmpty { allLine }
                            val bestNow = liveLine.firstOrNull()
                            val bestH = bestNow?.let { parsedHeight(it) }
                            val switchToAim = aimH != null && candH != null && candH > aimH && bestNow != null && bestH != null && bestH < candH
                            val expandLine = if (switchToAim) liveLine else (listOf(candidate) + liveLine.filterNot { it.uri == candidate.uri })
                            playFrom(expandLine, episodeTag(ep.season, ep.episode), ep)
                        },
                        onPausedDispose = {
                            if (myToken == inlinePlayToken && inlineLoadingEp != key && activeInlineItem?.uri == candidate.uri) {
                                activeInlineItem = null
                            }
                        },
                        onError = {
                            if (myToken == inlinePlayToken && activeInlineItem?.uri == candidate.uri) {
                                // Pull any newly-arrived streams from live hits (not capped at 12) before giving up.
                                val freshHits = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                                val mergedPool = (knownPool + allDirectsFrom(freshHits)).distinctBy { it.uri }
                                val nextCand = mergedPool.firstOrNull { it.uri !in triedUris }
                                if (nextCand != null) {
                                    val updatedLine = (listOf(nextCand) + allLine + mergedPool).distinctBy { it.uri }
                                    launchInlineCandidate(nextCand, mergedPool, updatedLine)
                                } else {
                                    val d = activeDeferred
                                    if (d != null && !d.isCompleted) {
                                        // Set spinner BEFORE clearing player so the card never flashes back to the thumbnail.
                                        inlineLoadingEp = key
                                        activeInlineItem = null
                                        if (!notedFallback) {
                                            notedFallback = true
                                            watch.notes.tryEmit("No ${streamAim()} source found — looking for another…")
                                        }
                                        inlineJob = scope.launch {
                                            try {
                                                val all = d.await()
                                                if (myToken != inlinePlayToken) return@launch
                                                activeDeferred = null
                                                val moreDirects = allDirectsFrom(all)
                                                val morePool = (mergedPool + moreDirects).distinctBy { it.uri }
                                                val afterWait = morePool.firstOrNull { it.uri !in triedUris }
                                                if (afterWait != null) {
                                                    val updatedLine = (playLine(all) + morePool).distinctBy { it.uri }
                                                    launchInlineCandidate(afterWait, morePool, updatedLine)
                                                } else {
                                                    activeInlineItem = null
                                                    val torrents = fallbackTorrentsFrom(all)
                                                    watch.notes.tryEmit(
                                                        if (torrents.isNotEmpty()) "Direct stream failed — tap source icon to play a torrent."
                                                        else noneToStream(all, episodeTag(ep.season, ep.episode))
                                                    )
                                                }
                                            } finally {
                                                if (inlineLoadingEp == key) inlineLoadingEp = null
                                            }
                                        }
                                    } else {
                                        activeInlineItem = null
                                        val rawNow = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                                        val torrents = fallbackTorrentsFrom((rawNow + allLine).distinctBy { it.uri })
                                        watch.notes.tryEmit(
                                            if (torrents.isNotEmpty()) "Direct stream failed — tap source icon to play a torrent."
                                            else noneToStream(allLine, episodeTag(ep.season, ep.episode))
                                        )
                                    }
                                }
                            }
                        },
                    )
                }

                // Use fresh in-memory SeasonPrefetchCache (15 min TTL) when available for instant playback;
                // otherwise fetch live streams as usual.
                applyStreamSource()
                val cachedHits = SeasonPrefetchCache.get(title.imdb, ep.id)
                var pickedLine = if (cachedHits.isNotEmpty()) playLine(cachedHits) else emptyList()
                var directQueue = if (cachedHits.isNotEmpty()) allDirectsFrom(cachedHits) else emptyList()
                fromPrefetchCache = directQueue.isNotEmpty()
                val deferred: Deferred<List<Hit>>? = if (directQueue.isEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        SourcesCache.forget(title.imdb, ep.id)
                    }
                    findSources(ep)
                } else null
                activeDeferred = deferred


                if (directQueue.isEmpty()) {
                    // Wait once for the target resolution (<= aimH) before launching so we don't waste data
                    // starting 1080p/720p only to switch down seconds later. Launches instantly on a match,
                    // or falls back once the full search finishes (!busy) / hits the 10s safety cap.
                    val waitAimH = maxH ?: com.torrentviewer.core.resolutionOf(streamAim())
                    val startedAt = System.currentTimeMillis()
                    val mySearchTicket = ticket
                    while (true) {
                        if (myToken != inlinePlayToken || mySearchTicket != ticket) return@launch
                        val partial = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                        if (partial.isNotEmpty()) {
                            val candLine = playLine(partial)
                            val candDirects = allDirectsFrom(partial)
                            val best = candDirects.firstOrNull()
                            val bestH = best?.let { parsedHeight(it) }
                            val isMatch = best != null && (waitAimH == null || (bestH != null && bestH <= waitAimH))
                            val timedOut = System.currentTimeMillis() - startedAt >= 10_000L
                            if (isMatch || (best != null && (!busy || timedOut))) {
                                pickedLine = candLine
                                directQueue = candDirects
                                if (!busy) SeasonPrefetchCache.put(title.imdb, ep.id, partial)
                                break
                            }
                        }
                        if (deferred == null || (!busy && deferred.isCompleted)) break
                        if (System.currentTimeMillis() - startedAt >= 10_000L) break
                        kotlinx.coroutines.delay(120)
                    }
                    if (directQueue.isEmpty()) {
                        val pool = (if (episode?.id == ep.id) hits.orEmpty() else emptyList())
                            .ifEmpty { deferred?.let { runCatching { it.await() }.getOrNull() }.orEmpty() }
                        if (myToken != inlinePlayToken) return@launch
                        activeDeferred = null
                        pickedLine = playLine(pool)
                        directQueue = allDirectsFrom(pool)
                    }
                }

                if (myToken != inlinePlayToken) return@launch
                val line = pickedLine
                val first = directQueue.firstOrNull()
                if (first != null) {
                    launchInlineCandidate(first, directQueue, line)
                    // Start silent next-2-episode prefetch only AFTER the current episode is launched,
                    // giving the active episode 100% of bandwidth/slots for its first frame.
                    scope.launch {
                        kotlinx.coroutines.delay(800L)
                        preloadSeason(ep.season, fromEp = ep.episode + 1, maxCount = 2, silent = true)
                    }
                    // Background upgrade as remaining addons finish (works inline even after mirror rotation,
                    // and also upgrades the fullscreen Player if the user already expanded).
                    val bgDeferred = deferred
                    val epSlotId = "${ep.season}x${ep.episode}"
                    scope.launch {
                        var appliedBestUri = first.uri
                        fun tryUpgradeWith(pool: List<Hit>, emitNote: Boolean) {
                            if (myToken != inlinePlayToken || pool.isEmpty()) return
                            val aim = streamAim()
                            val aimH = com.torrentviewer.core.resolutionOf(aim)
                            val finalLine = playLine(pool)
                            val finalDirects = allDirectsFrom(pool)
                            val best = finalDirects.firstOrNull() ?: return
                            val bestH = parsedHeight(best)
                            val curInline = activeInlineItem
                            if (curInline?.epId == epSlotId) {
                                val curHit = pool.firstOrNull { it.uri == curInline.uri } ?: first
                                val curH = parsedHeight(curHit)
                                val alreadyAtAim = aimH != null && curH == aimH
                                val isBetter = when {
                                    best.uri == curInline.uri || best.uri == appliedBestUri -> false
                                    alreadyAtAim -> false
                                    aimH != null && bestH == aimH -> true
                                    aimH != null && curH != null && bestH != null && curH > aimH && bestH < curH -> true
                                    aimH != null && curH != null && bestH != null && curH < aimH && bestH in (curH + 1)..aimH -> true
                                    aimH != null && curH == null && bestH != null && bestH <= aimH -> true
                                    else -> false
                                }
                                if (isBetter) {
                                    appliedBestUri = best.uri
                                    SeasonPrefetchCache.put(title.imdb, ep.id, pool)
                                    val src = best.addon.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                    watch.notes.tryEmit("Switched to ${resLabel(best)}$src")
                                    launchInlineCandidate(best, finalDirects, finalLine)
                                }
                            } else {
                                // User expanded to fullscreen Player.kt — let Watch.upgradeIfBetter switch it live.
                                val bestForPlayer = finalLine.firstOrNull() ?: best
                                watch.upgradeIfBetter(title.imdb, ep.id, bestForPlayer, finalLine, aim, emitNote = emitNote)
                            }
                        }
                        val myTicket = ticket
                        val deadline = System.currentTimeMillis() + 45_000L
                        while (System.currentTimeMillis() < deadline) {
                            if (myToken != inlinePlayToken || myTicket != ticket) return@launch
                            val partial = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                            if (partial.isNotEmpty()) tryUpgradeWith(partial, emitNote = false)
                            if (bgDeferred == null || (!busy && bgDeferred.isCompleted)) break
                            kotlinx.coroutines.delay(250)
                        }
                        if (myToken != inlinePlayToken || myTicket != ticket) return@launch
                        val finalPool = (if (episode?.id == ep.id) hits.orEmpty() else emptyList())
                            .ifEmpty { bgDeferred?.let { runCatching { it.await() }.getOrNull() }.orEmpty() }
                        if (finalPool.isNotEmpty()) {
                            SeasonPrefetchCache.put(title.imdb, ep.id, finalPool)
                            tryUpgradeWith(finalPool, emitNote = true)
                            if (!notedFallback) {
                                val curInline = activeInlineItem
                                val curHit = if (curInline?.epId == epSlotId) finalPool.firstOrNull { it.uri == curInline.uri } else null
                                if (curHit != null) {
                                    com.torrentviewer.core.streamNote(curHit, streamAim())?.let {
                                        notedFallback = true
                                        watch.notes.tryEmit(it)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val rawNow = if (episode?.id == ep.id) hits.orEmpty() else emptyList()
                    val fallback = line.ifEmpty { fallbackTorrentsFrom((rawNow + cachedHits).distinctBy { it.uri }) }
                    activeInlineItem = null
                    watch.notes.tryEmit(
                        if (fallback.isNotEmpty()) "No direct stream — tap source icon to play a torrent."
                        else noneToStream(fallback, episodeTag(ep.season, ep.episode))
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myToken == inlinePlayToken) {
                    activeInlineItem = null
                    watch.notes.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't load a stream for ${episodeTag(ep.season, ep.episode)}.")
                }
            } finally {
                if (inlineLoadingEp == key) inlineLoadingEp = null
            }
        }
    }

    val wide = isWide()
    Box(Modifier.fillMaxSize()) {
        if (wide) art?.let { Artwork(it, title.title, Modifier.align(Alignment.TopEnd).fillMaxWidth(0.7f).fillMaxHeight(0.9f).then(if (HeaderEdge.fade) Modifier.heroScrims() else Modifier), fill = false) }

        androidx.compose.runtime.CompositionLocalProvider(LocalRowsScrolling provides list.isScrollInProgress) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = NAV_CLEARANCE), modifier = Modifier.fillMaxSize()) {
            item(key = "head") {
                // On any release here, or on a connected account from another device; a series shows it per episode.
                val finished = history.filter { it.imdb == title.imdb && it.ratio >= com.torrentviewer.core.WATCHED_AT }.maxOfOrNull { it.at }
                val seenIt = !title.isSeries && (finished != null || title.imdb in stremio.films)
                val last = remember(history, title.imdb) { latestPerTitle(history.filter { it.imdb == title.imdb }).firstOrNull() }
                val inResume = last != null && last.ratio > 0.02 && last.ratio < (if (title.isSeries) com.torrentviewer.core.WATCHED_AT else 0.95)
                // The minimal hero (the owner's ask): a big play centred on the poster, upright, for a fresh film and now
                // for a show too — a show's plays its next episode (the first when nothing's been watched), so the old
                // "Play S1:E1" button is gone from the portrait phone.
                val heroPlay = isPortraitPhone() && !inResume && (!title.isSeries || upNext != null)
                var heroLoading by remember(title.imdb) { mutableStateOf(false) }
                val playFilm: () -> Unit = {
                    savedFilm?.let { playSaved(it) } ?: playInstant(null, title.title)
                }
                // What the big poster play does: a show starts its next (or first) episode; a film plays its sources.
                val heroPlayAction: () -> Unit = {
                    if (title.isSeries) {
                        upNext?.let { ep ->
                            heroLoading = true
                            val job = playEpisode(ep)
                            job.invokeOnCompletion { heroLoading = false }
                        }
                    } else playFilm()
                }
                /** The certificate and Watched marks, centred on an upright phone, from the start elsewhere. */
                val badges: @Composable (Modifier) -> Unit = { m ->
                    if (seenIt || certificate != null) Row(
                        m.fillMaxWidth(),
                        horizontalArrangement = if (isPortraitPhone()) Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        certificate?.let { CertificateBadge(it) }
                        if (seenIt) WatchedBadge(finished)
                    }
                }
                // Clean line, upright (Settings → Appearance): as Home's hero — the picture runs down to the Play button,
                // the logo, facts and certificate on its foot.
                val clean = !wide && !HeaderEdge.fade
                if (clean) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        // The title's own poster rather than the wide background art, and a notch taller than it was (0.88 →
                        // 0.80 — not the full 2:3 of a poster, which would eat the page). The background stays the fallback
                        // for a title whose addon carries no poster.
                        Box(Modifier.fillMaxWidth().aspectRatio(0.80f).onGloballyPositioned { heroPx = it.size.height }) {
                            art?.let { Artwork(it, title.title, Modifier.fillMaxSize(), fill = false) }
                            TitleMark(title, Modifier.align(Alignment.BottomCenter).padding(horizontal = EDGE, vertical = 16.dp).widthIn(max = 280.dp), maxHeight = 84.dp, style = Type.display.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), centred = true)
                            if (heroPlay) Tap(heroPlayAction, Modifier.align(Alignment.Center), shape = CircleShape) {
                                Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                                    Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp)
                                }
                            }
                        }
                        // The facts and certificate on the page, under the picture's edge, not over the picture (the owner's choice).
                        Facts(title.copy(genres = title.genres.take(2)), Modifier.padding(start = EDGE, end = EDGE, top = 14.dp), centred = isPortraitPhone(), release = release)
                        badges(Modifier.padding(top = 10.dp))
                    }
                } else if (!wide) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.80f).onGloballyPositioned { heroPx = it.size.height }) {
                        art?.let { Artwork(it, title.title, Modifier.fillMaxSize().heroShade(0.6f), fill = false) }
                        // Centred under the art, which is cropped from its centre.
                        TitleMark(title, Modifier.align(Alignment.BottomCenter).padding(horizontal = EDGE, vertical = 16.dp).widthIn(max = 280.dp), maxHeight = 84.dp, style = Type.display.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), centred = true)
                        if (heroPlay) Tap(heroPlayAction, Modifier.align(Alignment.Center), shape = CircleShape) {
                                Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                                    Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp)
                                }
                            }
                    }
                }
                Column(
                    Modifier.padding(horizontal = EDGE).then(
                        if (wide) Modifier.statusBarsPadding().padding(top = 56.dp).widthIn(max = 460.dp) else if (clean) Modifier else Modifier.padding(top = 14.dp),
                    ),
                ) {
                    if (wide) TitleMark(title, Modifier.widthIn(max = 320.dp).padding(bottom = 12.dp), maxHeight = 80.dp, style = Type.display)
                    if (wide) Facts(title.copy(genres = title.genres.take(2)), release = release)
                    else if (!clean) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Facts(title.copy(genres = title.genres.take(2)), centred = isPortraitPhone(), release = release) }
                    if (!clean) badges(Modifier.padding(top = 12.dp))
                    // The list first, as someone chose its order; TMDB for any other film. A series has its seasons.
                    val inOrder by produceState(com.torrentviewer.core.WatchOrders.of(title.imdb), title.imdb) {
                        if (value == null && !title.isSeries) value = com.torrentviewer.core.Tmdb.orderOf(title.imdb)
                    }
                    Spacer(Modifier.height(if (heroPlay) 2.dp else 16.dp))
                    // Part-way through — whichever release or episode was last played — Resume leads, Start over under it.
                    when {
                        // An episode left at its end credits is watched: Play goes on to the next instead.
                        last != null && last.ratio > 0.02 && last.ratio < (if (title.isSeries) com.torrentviewer.core.WATCHED_AT else 0.95) -> {
                            val resume: () -> Unit = { savedCopyOf(last)?.let { playSaved(it) } ?: watch.resume(last) }
                            val startOver: () -> Unit = {
                                val i = last.lastFileIndex ?: 0
                                History.setPosition(last.uri, i, 0.0)
                                savedCopyOf(last)?.let { playSaved(it, fromStart = true) } ?: watch.resume(History.find(last.uri) ?: last)
                            }
                            if (isPortraitPhone()) {
                                // Portrait phone: the two share one row as equal halves; Resume carries only the time left
                                // beside a play-with-replay-arc that matches Start over's icon (the owner's choice).
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(whereLeft(last) ?: "Resume", resume, Modifier.weight(1f), icon = R.drawable.ic_resume, primary = true, glass = true, tall = true, iconSize = 25.dp)
                                    Button("Start over", startOver, Modifier.weight(1f), icon = R.drawable.ic_start_over, tall = true, iconSize = 22.5.dp)
                                }
                            } else {
                                // Tablet / landscape: full-width stacked, Resume leading with the time on its own button.
                                Button("Resume" + (whereLeft(last)?.let { "  ·  $it" } ?: ""), resume, Modifier.fillMaxWidth(), icon = L.drawable.lucide_ic_play, primary = true, glass = true, tall = true)
                                Button("Start over", startOver, Modifier.fillMaxWidth().padding(top = 8.dp), icon = L.drawable.lucide_ic_rotate_ccw)
                            }
                        }
                        // A film: upright it plays from the big icon centred on the poster above; wide keeps a button.
                        !title.isSeries -> if (!isPortraitPhone()) Button(
                            label = when {
                                savedFilm != null -> com.torrentviewer.core.resumeLabel(title.imdb, history, stremio) ?: "Play Downloaded"
                                shown.isNotEmpty() -> com.torrentviewer.core.resumeLabel(title.imdb, history, stremio) ?: "Play"
                                busy -> "Finding sources…"
                                else -> "No sources"
                            },
                            onClick = playFilm,
                            modifier = Modifier.fillMaxWidth(),
                            icon = L.drawable.lucide_ic_play,
                            primary = true,
                            glass = true,
                            tall = true,
                        )
                        // Portrait plays from the big poster icon above (defaults to S1:E1); wide keeps a labelled button.
                        upNext != null -> if (!isPortraitPhone()) Button(
                            label = if (busy && episode?.id == upNext.id && shown.isEmpty()) "Finding sources…"
                                else {
                                    val which = if (through) "episode ${numbered.find { it.first.id == upNext.id }?.second ?: upNext.episode}" else "S${upNext.season}:E${upNext.episode}"
                                    com.torrentviewer.core.resumeLabel(title.imdb, history, stremio, com.torrentviewer.core.Ep(upNext.season, upNext.episode))
                                        ?.let { "Resume $which" + it.removePrefix("Resume") } ?: "Play $which"
                                },
                            onClick = { playEpisode(upNext) },
                            modifier = Modifier.fillMaxWidth(),
                            icon = L.drawable.lucide_ic_play,
                            primary = true,
                            glass = true,
                            tall = true,
                        )
                    }
                    title.plot?.let { plot ->
                        Tap({ expanded = !expanded }, Modifier.fillMaxWidth().padding(top = 14.dp), RoundedCornerShape(0.dp)) {
                            Text(plot, style = Type.body.copy(color = Ink.text.copy(alpha = 0.85f)), textAlign = if (isPortraitPhone()) TextAlign.Center else null, maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    // The director at the left, and on the same line at the far right the whole story (Wikipedia's plot), the
                    // ending held back: a film's here, an episode's on its row.
                    if (title.directors.isNotEmpty() || !title.isSeries) Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (title.directors.isNotEmpty()) Crew(if (title.isSeries) "Creators" else "Director", title.directors.take(2), tmdb?.directors.orEmpty(), onPerson.takeUnless { com.torrentviewer.core.Kids.on }, Modifier.weight(1f))
                        else Spacer(Modifier.weight(1f))
                        if (!title.isSeries) Tap({ storyEp = null; storyOpen = true }, Modifier.padding(start = 10.dp), RoundedCornerShape(4.dp)) {
                            Row(Modifier.padding(vertical = 6.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Lc(L.drawable.lucide_ic_info, tint = Ink.accent, size = 16.dp)
                                Text("  Full Plot", style = Type.meta.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                    // However many actions there are, they share the width evenly.
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        val share = Modifier.weight(1f)
                        // Green tick for My List, red heart for Like — each fills its disc when on.
                        Action(if (inList) L.drawable.lucide_ic_check else L.drawable.lucide_ic_plus, if (inList) "Listed" else "My Listing", { SavedStore.toggle(title) }, modifier = share, on = inList, onColor = Ink.accent)
                        // A film's Download opens the source-actions sheet (share, copy link, add to queue, download, play…)
                        // on the default pick: the smallest direct-download file at the resolution and format set in
                        // Settings → Preferred download ([grabFilm]).
                        if (!title.isSeries) Action(R.drawable.ic_download, "Download", { grabFilm() }, tint = Ink.download, modifier = share)
                        // Always here: Cinemeta's trailer, else TMDB's, played in the card over the page.
                        Action(L.drawable.lucide_ic_film, "Trailer", {
                            val known = title.trailer
                            if (known != null) trailerId = known
                            else scope.launch {
                                // Cinemeta's, else TMDB's, else YouTube's own search ("<name> <year> official trailer").
                                val found = com.torrentviewer.core.Tmdb.trailer(title.imdb, title.kind)
                                    ?: runCatching { Trailers.search(title.title, title.year?.take(4), title.isSeries) }.getOrNull()
                                if (found != null) trailerId = found else watch.notes.tryEmit("No trailer found for ${title.title}")
                            }
                        }, modifier = share)
                        // Casts the default direct pick at the streaming resolution; absent on phones with no Cast.
                        val hasAwardWin = remember(title.awards) {
                            val raw = title.awards?.trim().orEmpty()
                            if (raw.isEmpty()) false else {
                                val a = awardsOf(raw)
                                (a.wins ?: 0) > 0 || Regex("(?i)\\bwin(s|ner)?\\b|\\bwon\\b").containsMatchIn(raw)
                            }
                        }
                        Action(
                            L.drawable.lucide_ic_trophy,
                            "Awards",
                            { awardsOpen = true },
                            modifier = share,
                            badgeDash = if (hasAwardWin) Ink.imdb else null,
                        )
                        Action(L.drawable.lucide_ic_message_square_text, "Reviews", { reviews = true }, modifier = share)
                    }
                    // No language chip: sources are searched in any language (the owner's choice); the batch sheet's filters narrow them.
                    inOrder?.let { order -> FranchiseRail(order, title.imdb, { onOrder(order) }, onOpen, Modifier.padding(top = 20.dp)) }
                    val people = tmdb?.cast.orEmpty()
                    if (people.isNotEmpty()) PeopleRow(people, onPerson.takeUnless { com.torrentviewer.core.Kids.on })
                    else if (title.cast.isNotEmpty()) CastRow(title.cast, onPerson.takeUnless { com.torrentviewer.core.Kids.on })
                    // Not for kids: recommendations have no rating until they're opened.
                    val similar = tmdb?.similar.orEmpty()
                    if (similar.isNotEmpty() && !com.torrentviewer.core.Kids.on) SimilarRail(similar, onOpen, Modifier.padding(top = 20.dp))
                }
            }

            if (title.isSeries && through) {
                item(key = "numbered") {
                    Column(Modifier.padding(top = 22.dp).widthIn(max = 720.dp)) {
                        Text("Episodes", Modifier.padding(start = EDGE, bottom = 12.dp), style = Type.title.copy(fontWeight = FontWeight.Bold))
                        LazyRow(contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(blocks.indices.toList()) { b ->
                                Chip("${blocks[b].first().second}–${blocks[b].last().second}", b == block && numberQuery.isEmpty(), onClick = { block = b; numberQuery = "" })
                            }
                        }
                        Field(
                            numberQuery, { numberQuery = it.filter(Char::isDigit).take(4) }, "Episode number",
                            Modifier.padding(horizontal = EDGE).padding(top = 10.dp, bottom = 6.dp).fillMaxWidth(),
                            digits = true, leading = L.drawable.lucide_ic_search,
                        )
                    }
                }
                val shown = if (numberQuery.isEmpty()) blocks.getOrNull(block).orEmpty() else numbered.filter { it.second.toString().startsWith(numberQuery) }.take(100)
                items(shown, key = { "ep-" + it.first.id }) { (ep, n) ->
                    EpisodeRow(
                        ep,
                        number = n,
                        fallback = title.wide,
                        busy = busy && episode?.id == ep.id,
                        selected = episode?.id == ep.id,
                        seen = progress[Ep(ep.season, ep.episode)] ?: 0.0,
                        saved = Ep(ep.season, ep.episode) in savedEps,
                        manualWatched = Ep(ep.season, ep.episode) in manualWatchedSet,
                        modifier = Modifier.widthIn(max = 720.dp),
                        inlineItem = if (settingsNow.largeEpisodeCards && activeInlineItem?.ep?.season == ep.season && activeInlineItem?.ep?.episode == ep.episode) activeInlineItem else null,
                        inlineLoading = settingsNow.largeEpisodeCards && inlineLoadingEp == Ep(ep.season, ep.episode),
                        onPlay = { if (settingsNow.largeEpisodeCards) playEpisodeInline(ep) else playEpisode(ep) },
                        onSources = {
                            if (episode?.id != ep.id || hits == null) findSources(ep)
                            sheet = true
                        },
                        onDownload = { downloadEpisode(ep) },
                        onStory = { storyEp = ep; storyOpen = true },
                        onToggleWatched = { toggleEpisodeWatched(ep) },
                    )
                }
            } else if (title.isSeries && seasons.isNotEmpty()) {
                item(key = "seasons") {
                    // A little room under the pills before the episodes, a notch smaller than the gap above them (the owner's ask).
                    Column(Modifier.padding(top = 22.dp, bottom = 0.dp)) {
                        // The heading, with the season's download at the far end of the same line.
                        // A little room under the heading before the season pills (the owner's ask).
                        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE - 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            // One-tap toggle between Large episode cards (menu) and Compact list cards (list), sized to match Get Batch!.
                            Tap(
                                onClick = {
                                    com.torrentviewer.core.SettingsStore.save(
                                        settingsNow.copy(largeEpisodeCards = !settingsNow.largeEpisodeCards)
                                    )
                                },
                                modifier = Modifier.offset(x = (-6).dp),
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                                    Lc(
                                        if (settingsNow.largeEpisodeCards) L.drawable.lucide_ic_menu else L.drawable.lucide_ic_list,
                                        tint = Ink.accent,
                                        size = 20.dp,
                                    )
                                }
                            }
                            Column(Modifier.weight(1f).offset(x = (-6).dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Episodes", style = Type.title.copy(fontWeight = FontWeight.Bold, color = Ink.text.copy(alpha = 0.85f)))
                                    Spacer(Modifier.width(6.dp))
                                    Tap({ seasonInfoOpen = true }, Modifier.offset(y = 0.5.dp), shape = CircleShape) {
                                        Box(
                                            Modifier.size(16.dp).clip(CircleShape).background(Ink.text.copy(alpha = 0.88f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "i",
                                                style = Type.label.copy(
                                                    fontSize = 11.sp,
                                                    lineHeight = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Ink.bg,
                                                ),
                                            )
                                        }
                                    }
                                }
                                val lastDl = remember(savedFiles, savedEps, title.imdb) {
                                    listOfNotNull(
                                        com.torrentviewer.core.WatchCoverage.lastDownloaded(title.imdb),
                                        savedEps.maxWithOrNull(compareBy({ it.season }, { it.episode })),
                                    ).maxWithOrNull(compareBy({ it.season }, { it.episode }))
                                }
                                if (lastDl != null) Text(
                                    "Last downloaded: S%02dE%02d".format(lastDl.season, lastDl.episode),
                                    style = Type.meta.copy(color = Ink.download, fontSize = 11.sp),
                                )
                            }
                            season?.let { s ->
                                // The whole season, episode by episode, with filters over what was found.
                                Tap({ askSeason = s }, shape = RoundedCornerShape(4.dp)) {
                                    Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        // The stacked layers say "all of them" (a whole season), a notch smaller than the words (the owner's choice).
                                        Lc(L.drawable.lucide_ic_layers, tint = Ink.download, size = 20.dp)
                                        Text("  Get Batch!", style = Type.title.copy(fontWeight = FontWeight.Bold, color = Ink.text.copy(alpha = 0.85f)))
                                    }
                                }
                            }
                        }
                        // Pills spread end to end, the one you're on filled with the accent: the same row a batch
                        // plan's seasons use, and the same S01 the episode tags use.
                        // No ↻ beside the season in view (the owner's ask): tapping the season already open is the reload —
                        // its episodes come from TMDB again, its sources from every site, nothing kept from before.
                        val dotStates = seasons.associateWith { s ->
                            when {
                                s in seasonNeedsReload -> SeasonDotState.NEEDS_RELOAD
                                else -> {
                                    val at = seasonWarmedAt[s]
                                    if (at == null) SeasonDotState.IDLE
                                    else {
                                        val ageMs = seasonTick - at
                                        when {
                                            ageMs < 5L * 60L * 1000L -> SeasonDotState.FRESH
                                            ageMs < 15L * 60L * 1000L -> SeasonDotState.STALE
                                            else -> SeasonDotState.NEEDS_RELOAD
                                        }
                                    }
                                }
                            }
                        }
                        SeasonTabs(seasons, season, Modifier.padding(horizontal = EDGE), preloadingSeason = preloadingSeason, seasonDotStates = dotStates, preloadedSeasons = preloadedSeasons, onLongPick = { s -> preloadSeason(s, silent = false) }) { s ->
                            if (s == season) {
                                if (!refetching) {
                                    refetching = true
                                    ticket++
                                    busy = false
                                    hits = null
                                    episode = null
                                    com.torrentviewer.core.forgetStreams()
                                    SeasonPrefetchCache.forgetSeason(title.imdb, title.episodes.filter { it.season == s }.map { it.id })
                                    preloadedSeasons = preloadedSeasons - s
                                    seasonWarmedAt = seasonWarmedAt - s
                                    seasonNeedsReload = seasonNeedsReload - s
                                    scope.launch {
                                        runCatching { com.torrentviewer.mobile.cs.CsPlugins.forgetPages() }
                                        val eps = runCatching { com.torrentviewer.core.Tmdb.episodes(title.imdb) }.getOrNull().orEmpty()
                                        if (eps.isNotEmpty()) title = title.copy(episodes = eps)
                                        watch.notes.tryEmit("Season $s asked for afresh")
                                        refetching = false
                                    }
                                }
                            } else {
                                season = s
                                // Retire whatever search is out: it belongs to the season being left.
                                ticket++
                                busy = false
                                hits = null
                                episode = null
                            }
                        }
                        if (refetching) LoadingLine("Asking for season $season afresh…", Modifier.padding(top = 10.dp))
                    }
                }
                // Ten at a time: a long season is a wall of rows otherwise.
                // Every episode of the season, at once (the owner's choice): no "Show all" to tap through.
                items(episodes, key = { "ep-" + it.id }) { ep ->
                    EpisodeRow(
                        ep,
                        fallback = title.wide,
                        busy = busy && episode?.id == ep.id,
                        selected = episode?.id == ep.id,
                        seen = progress[Ep(ep.season, ep.episode)] ?: 0.0,
                        saved = Ep(ep.season, ep.episode) in savedEps,
                        manualWatched = Ep(ep.season, ep.episode) in manualWatchedSet,
                        modifier = Modifier.widthIn(max = 720.dp),
                        inlineItem = if (settingsNow.largeEpisodeCards && activeInlineItem?.ep?.season == ep.season && activeInlineItem?.ep?.episode == ep.episode) activeInlineItem else null,
                        inlineLoading = settingsNow.largeEpisodeCards && inlineLoadingEp == Ep(ep.season, ep.episode),
                        onPlay = { if (settingsNow.largeEpisodeCards) playEpisodeInline(ep) else playEpisode(ep) },
                        onSources = {
                            if (episode?.id != ep.id || hits == null) findSources(ep)
                            sheet = true
                        },
                        onDownload = { downloadEpisode(ep) },
                        onStory = { storyEp = ep; storyOpen = true },
                        onToggleWatched = { toggleEpisodeWatched(ep) },
                    )
                }
            } else {
                sources(title, episode, kept, shown, busy, quality, { quality = it }, Modifier.widthIn(max = 720.dp), hiddenFew = hiddenFew, onShowFew = { showFew = true }, hiddenLeft = hiddenLeft, onShowLeft = { showLeft = true }, language = searchLang()?.name, onDownload = { downloadFor = it to null }, onMore = { actions = it to null }, onReload = { reloadSources(episode) }, onLoad = { findSources(episode) }, onStop = { stopLoadingSources() }, activeUri = watch.item?.uri, joined = settingsNow.joinedSources, settling = !episodesChecked && title.isSeries) { hit -> stopLoadingSources(); if (com.torrentviewer.core.downloadOnly(hit)) downloadFor = hit to null else watch.stream(hit, title, among = kept.orEmpty()) }
            }
        }
        }
        // Over the art, a round back button; once the page scrolls under it, a solid bar with the name.
        val scrolled by remember { derivedStateOf {
            // At the hero's end: the picture's measured height less the bar, so the title arrives as the picture leaves,
            // not partway up it. Before it's measured, a tall default keeps the title from flashing in early.
            val trigger = if (heroPx > 0) (heroPx - topBarPx).coerceAtLeast(160) else 900
            list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > trigger
        } }
        StatusIconsOverArt(!wide && !scrolled)
        if (scrolled) {
            Row(Modifier.fillMaxWidth().background(Ink.bg).grain().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(L.drawable.lucide_ic_chevron_left, onBack)
                // Upright phone: the name in the middle, as the other pages' titles (the owner's choice).
                val centred = isPortraitPhone()
                Text(
                    title.title, Modifier.weight(1f).padding(horizontal = 12.dp),
                    style = Type.title.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                )
                // The cast icon at the far right, as wide as the back button so a centred name sits in the true middle;
                // an empty 40dp box on phones with no Cast keeps that balance. Casts the same default pick as the big Play.
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    CastControl(resolve = { castResult() }, onNote = { watch.notes.tryEmit(it) }, size = 23.dp)
                }
            }
        } else {
            BackButton(onBack)
        }
    }

    // An episode's releases come up over the page, rather than at the foot of a long list.
    if (sheet) {
        val ep = episode
        BottomSheet(
            ep?.let { "S${it.season}:E${it.episode} · ${it.name}" } ?: "Sources",
            onDismiss = { sheet = false },
            // The reload lives up here now, at the row's far right; an accent bar marks the row's far left.
            rail = Ink.accent,
            trailing = { ReloadPill(busy, { if (busy) stopLoadingSources() else reloadSources(ep) }) },
        ) {
            val epList = rememberLazyListState()
            androidx.compose.runtime.CompositionLocalProvider(LocalRowsScrolling provides epList.isScrollInProgress) {
            LazyColumn(state = epList) {
                sources(title, ep, keptShown, shown, busy, quality, { quality = it }, Modifier, heading = false, hiddenFew = hiddenFew, onShowFew = { showFew = true }, hiddenLeft = hiddenLeft, onShowLeft = { showLeft = true }, resNote = resNote, language = searchLang()?.name, onDownload = { hit -> downloadFor = hit to ep }, onMore = { actions = it to ep }, onReload = { reloadSources(ep) }, onStop = { stopLoadingSources() }, activeUri = watch.item?.uri, joined = settingsNow.joinedSources) { hit ->
                    sheet = false
                    stopLoadingSources()
                    if (com.torrentviewer.core.downloadOnly(hit)) downloadFor = hit to ep
                    else watch.stream(hit, title, ep?.let { episodeTag(it.season, it.episode) }, ep, among = kept.orEmpty())
                }
            }
            }
        }
    }
    // Download lists the releases to pick from, rather than keeping whichever came first.
    if (downloadSheet) {
        val ep = episode
        BottomSheet(
            ep?.let { "Download ${episodeTag(it.season, it.episode)}: pick a release" } ?: "Download: pick a release",
            onDismiss = { downloadSheet = false },
            rail = Ink.accent,
            trailing = { ReloadPill(busy, { if (busy) stopLoadingSources() else reloadSources(ep) }) },
        ) {
            val dlList = rememberLazyListState()
            androidx.compose.runtime.CompositionLocalProvider(LocalRowsScrolling provides dlList.isScrollInProgress) {
            LazyColumn(state = dlList) {
                sources(title, ep, keptShown, shown, busy, quality, { quality = it }, Modifier, heading = false, hiddenFew = hiddenFew, onShowFew = { showFew = true }, hiddenLeft = hiddenLeft, onShowLeft = { showLeft = true }, resNote = resNote, language = searchLang()?.name, activeUri = watch.item?.uri, joined = settingsNow.joinedSources, onDownload = { hit ->
                    downloadSheet = false
                    keep(hit, ep)
                }) { hit ->
                    if (!canSave(hit)) watch.notes.tryEmit("That one can't be saved — pick another source.")
                    else {
                        downloadSheet = false
                        keep(hit, ep)
                    }
                }
            }
            }
        }
    }

    // The trailer plays here, in a card over the page, rather than in YouTube.
    trailerId?.let { id -> TrailerSheet(id, title.title) { trailerId = null } }
    if (seasonInfoOpen) {
        BottomSheet("Season preloading", onDismiss = { seasonInfoOpen = false }, tight = true) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("How to activate", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                    Text(
                        "Long-press any season label or pill to preload all of its episodes in the background. Playing an episode also silently prepares the next two in the background.",
                        style = Type.body.copy(color = Ink.muted),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("What it does", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                    Text(
                        "Searches only your checked Stream sources, checks that mirrors are alive, follows HTTP redirects ahead of time, and caches the opening 512 KB (or HLS playlist) in memory so playback picks your resolution and starts much faster.",
                        style = Type.body.copy(color = Ink.muted),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Dot colors", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                    listOf(
                        Triple(Ink.text, "White", "Not preloaded yet, or just reset."),
                        Triple(Color(0xFF22C55E), "Green", "Fresh — warmed less than 5 minutes ago with a live stream."),
                        Triple(Ink.accent, "Orange", "Stale — 5 to 15 minutes old; still usable, nearing expiry."),
                        Triple(Color(0xFFEF4444), "Red", "Needs reload — older than 15 minutes, or no live stream responded."),
                    ).forEach { (dotCol, label, desc) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(dotCol))
                            Text(
                                "$label — $desc",
                                style = Type.body.copy(color = Ink.muted),
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Why refetch?", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.SemiBold))
                    Text(
                        "Stream and debrid links expire quickly, mirrors can go offline, and the in-memory cache clears after 15 minutes to keep memory usage low. Tap the active season to clear and refetch afresh, or long-press it to re-warm its links.",
                        style = Type.body.copy(color = Ink.muted),
                    )
                }
            }
        }
    }
    if (storyOpen) StorySheet(title, storyEp) { storyOpen = false }

    batchFor?.let { s -> BatchSheet(title, s, say = { watch.notes.tryEmit(it) }, onDismiss = { batchFor = null }, external = batchExternal, sendTo = batchTo) }

    // What one-tap downloads go by, for the choice's line: "720p · x265 · MKV".
    fun preferred(): String = com.torrentviewer.core.SettingsStore.value.value.let { st ->
        listOf(st.dlQuality, st.dlCodec, st.dlFormat, if (st.dlSubs) "subtitles" else "", if (st.dlSource == "Link") "direct link" else st.dlSource.lowercase())
            .filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "the best that can be saved" }
    }
    // Said in green on both choices: the resolution comes from Settings, and that's where to change it.
    fun resolutionNote(): String {
        val q = com.torrentviewer.core.SettingsStore.value.value.dlQuality
        return "Picks ${q.ifEmpty { "the best found" }} · change it in Settings → Preferred Download"
    }
    if (askFilm) DownloadChoice(
        "${title.title} · your preferred ${preferred()}, or the nearest found",
        onInternal = { quickDownload(null) },
        onExternal = { to -> askFilm = false; quickDownload(null, external = true, to = to) },
        onDismiss = { askFilm = false },
        disclaimer = resolutionNote(),
    )
    askEpisode?.let { ep ->
        DownloadChoice(
            "${episodeTag(ep.season, ep.episode)} · picks your preferred ${preferred()}, or the nearest found",
            onInternal = { quickDownload(ep) },
            onExternal = { to -> askEpisode = null; quickDownload(ep, external = true, to = to) },
            onDismiss = { askEpisode = null },
            disclaimer = resolutionNote(),
        )
    }
    askSeason?.let { s ->
        // Only what has aired counts here, as the scan itself counts: offering "73 episodes" for a show half of whose
        // last season hasn't been broadcast would be a number the batch could never reach.
        val airedIn = { x: Int -> com.torrentviewer.core.airedBy(title.episodes.filter { it.season == x }).distinctBy { it.id }.size }
        val here = airedIn(s)
        val everywhere = seasons.sumOf(airedIn)
        // The scope is a choice inside this sheet, not a second sheet or a hidden long-press: it can queue dozens of
        // files, so it should be a thing you see and pick, next to the downloader you're picking anyway.
        val scopes = if (seasons.size > 1) listOf("Season $s · $here", "All seasons ${seasons.size} · $everywhere") else emptyList()
        val picked = if (batchAll && seasons.size > 1) seasons else listOf(s)
        DownloadChoice(
            if (batchAll && seasons.size > 1) "All ${seasons.size} seasons · $everywhere episodes, each your preferred ${preferred()} or the nearest found"
            else "Season $s · every episode gets your preferred ${preferred()}, or the nearest found",
            onInternal = { batchExternal = false; batchFor = picked },
            onExternal = { to -> askSeason = null; batchExternal = true; batchTo = to; batchFor = picked },
            onDismiss = { askSeason = null; batchAll = false },
            internalNote = "Pick the filters, see each episode's file",
            externalNote = "Every episode's link at once",
            probe = ExternalDownloaders.sendProbe(),
            // The whole show is the one choice here that can fill a phone, so it says so before the downloader is picked.
            disclaimer = if (batchAll && seasons.size > 1)
                "$everywhere episodes in one go — the scan takes a while and the files add up. " + resolutionNote()
            else resolutionNote(),
            scopes = scopes,
            scopeAt = if (batchAll) 1 else 0,
            onScope = { batchAll = it == 1 },
        )
    }

    downloadFor?.let { (hit, ep) ->
        DownloadChoice(
            hit, ep?.let { "${title.title} · ${episodeTag(it.season, it.episode)}" } ?: title.title,
            // A link: first the "Download file" sheet (the owner's ask); a torrent straight in.
            onInternal = { if (hit.direct) fileFor = hit to ep else keep(hit, ep) }, say = { watch.notes.tryEmit(it) }, onDismiss = { downloadFor = null },
        )
    }
    fileFor?.let { (hit, ep) ->
        val heading = ep?.let { "${title.title} · ${episodeTag(it.season, it.episode)}" } ?: title.title
        // The picked source first, then the other direct, saveable sources in the shown order: if a link answers with an
        // error the sheet can fall to the next and the viewer picks Add or Download on whichever answers (the owner's ask).
        val choices = remember(hit.uri, kept) {
            // The pick first, then its copies (same file, other mirrors), then other links at the same resolution before
            // any higher one — so "try the next source" never jumps to a 1080p while a 720p copy is untried.
            com.torrentviewer.core.downloadFallbackOrder(hit, kept.orEmpty().filter { it.id != hit.id && canSave(it) }).take(12).map { h ->
                val j = downloadJob(h, title, ep)
                LinkChoice(
                    url = h.uri, name = j.label, headers = h.headers, playlist = isPlaylist(h),
                    subs = com.torrentviewer.mobile.cs.CsStreams.subtitlesFor(h.uri),
                    label = listOfNotNull(h.quality, runCatching { android.net.Uri.parse(h.uri).host?.removePrefix("www.") }.getOrNull()).joinToString(" · "),
                    tag = j,
                )
            }
        }
        DownloadFileSheet(
            choices,
            onSave = { choice, name, referer, paused, subs ->
                val job = choice.tag as DownloadJob
                val headers = if (referer.isEmpty()) job.headers.filterKeys { !it.equals("referer", true) } else job.headers.filterKeys { !it.equals("referer", true) } + ("Referer" to referer)
                val finalJob = job.copy(titleName = if (name != job.label) name else job.titleName, headers = headers, paused = paused)
                if (!alreadyGrabbed(finalJob)) {
                    Downloads.add(finalJob)
                    watch.notes.tryEmit(if (paused) "Added, paused — see Downloads" else "Downloading $heading — see Downloads")
                    if (subs.isNotEmpty()) scope.launch {
                        val n = Downloads.saveSubtitles(subs, heading)
                        if (n > 0) watch.notes.tryEmit("Saved $n subtitle${if (n == 1) "" else "s"} beside it")
                    }
                }
            },
            onDismiss = { fileFor = null },
        )
    }

    // A source's actions, over the episode sheet if that is open.
    actions?.let { (hit, ep) ->
        SourceActions(
            hit = hit,
            heading = ep?.let { "${title.title} · ${episodeTag(it.season, it.episode)}" } ?: title.title,
            all = hits.orEmpty(),
            imdb = title.imdb,
            season = ep?.season,
            episode = ep?.episode,
            mediaType = title.kind,
            onPlay = { h ->
                sheet = false
                stopLoadingSources()
                watch.stream(h, title, ep?.let { episodeTag(it.season, it.episode) }, ep, among = kept.orEmpty())
            },
            onReload = { reloadSources(ep) },
            busy = busy,
            // Internal or external, as every download asks.
            onDownload = { h -> downloadFor = h to ep },
            // Queue it held paused — straight into Downloads, no start (the owner's ask).
            onQueue = { h -> downloadJob(h, title, ep).copy(paused = true).let { if (!alreadyGrabbed(it)) { Downloads.add(it); watch.notes.tryEmit("Queued, paused — see Downloads") } } },
            say = { watch.notes.tryEmit(it) },
            onDismiss = { actions = null },
        )
    }

    // "Download season": the packs to choose from, best first; a tap keeps that one.
    seasonPacks?.let { (s, packs) ->
        BottomSheet("Season $s packs", onDismiss = { seasonPacks = null }) {
            when {
                // The same end-to-end shape as a batch scan's line: what is happening on the left, the way out on the
                // right. Nothing to hold here — the pack search is one round of questions, so there is only a ✕.
                packs == null -> ScanLine("Asking your addons and plugins…", Modifier.padding(horizontal = 20.dp, vertical = 16.dp), onStop = { seasonPacks = null })
                packs.isEmpty() -> EmptyNote(
                    if (lang.isEmpty()) "No season $s pack found yet — download the episodes one by one."
                    else "No season $s pack in ${langName(lang)} — change the language and try again, or download the episodes one by one.",
Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                else -> LazyColumn {
                    val packList = packs.distinctBy { it.id }.take(MAX_SOURCES)
                    val joined = settingsNow.joinedSources
                    itemsIndexed(packList, key = { _, it -> "pack-" + it.id }) { idx, hit ->
                        val shape = when {
                            !joined -> RoundedCornerShape(5.dp)
                            packList.size == 1 -> RoundedCornerShape(18.dp)
                            idx == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                            idx == packList.lastIndex -> RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
                            else -> androidx.compose.ui.graphics.RectangleShape
                        }
                        // Under the pack's own name, not the one episode file the addon pointed into it.
                        Source(
                            hit.copy(name = hit.release),
                            Modifier.padding(start = EDGE, end = EDGE, bottom = if (joined) 0.dp else 8.dp),
                            onDownload = { keepSeason(hit, s) },
                            shape = shape,
                            showDivider = joined && idx < packList.lastIndex,
                            extraTop = if (joined) 5.dp else 0.dp,
                            extraBottom = if (joined) 5.dp else 0.dp,
                        ) { keepSeason(hit, s) }
                    }
                }
            }
        }
    }

    if (pickingLang) {
        Sheet(
            title = "Release language",
            options = listOf(Option("", "Any language")) + LANGS.map { Option(it.code, it.name) },
            selected = lang,
            onPick = {
                pickingLang = false
                lang = it
                // A film looks again by itself; a series, for the episode on show.
                if (title.isSeries) episode?.let(::findSources)
            },
            onDismiss = { pickingLang = false },
        )
    }

    if (reviews) {
        val links = reviewLinks(title)
        var refreshTick by remember { mutableIntStateOf(0) }
        var refreshing by remember { mutableStateOf(false) }
        val extraScores by produceState<Map<String, String>>(emptyMap(), title.imdb, refreshTick) {
            val forced = refreshTick > 0
            if (forced) refreshing = true
            try {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ReviewScores.get(title, force = forced)
                }
            } finally {
                refreshing = false
            }
        }
        val scores = buildMap {
            title.rating?.trim()?.takeIf { it.isNotEmpty() && it.toDoubleOrNull()?.let { n -> n > 0 } != false }?.let { put("IMDb", it) }
            putAll(extraScores)
        }
        BottomSheet(
            "Reviews of ${title.title}",
            onDismiss = { reviews = false },
            trailing = {
                Tap({ if (!refreshing) refreshTick++ }, shape = CircleShape) {
                    Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                        ReloadArrow(refreshing, Ink.accent, 18.dp)
                    }
                }
            },
            tight = true,
        ) {
            links.forEach { (label, url) ->
                val iconUrl = "https://www.google.com/s2/favicons?sz=64&domain=${android.net.Uri.parse(url).host}"
                val score = scores[label]
                Tap({
                    reviews = false
                    openUrl(context, url)
                }, Modifier.fillMaxWidth(), RoundedCornerShape(0.dp)) { pressed ->
                    Row(
                        Modifier.fillMaxWidth().background(if (pressed) Ink.text.copy(alpha = 0.08f) else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        coil3.compose.AsyncImage(iconUrl, label, Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)))
                        Spacer(Modifier.width(10.dp))
                        Text(label, Modifier.weight(1f), style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (score != null) {
                            Spacer(Modifier.width(14.dp))
                            Text(score, style = Type.label.copy(color = Ink.accent, fontWeight = FontWeight.Bold), maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    if (awardsOpen) {
        val raw = title.awards?.trim().orEmpty()
        val a = remember(raw) { if (raw.isNotEmpty()) awardsOf(raw) else null }
        val imdbAwardsUrl = "https://www.imdb.com/title/${title.imdb}/awards/"
        BottomSheet("Awards of ${title.title}", onDismiss = { awardsOpen = false }, tight = true) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (a == null) {
                    Text(
                        "No awards information listed for this title yet.",
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        style = Type.body.copy(color = Ink.muted),
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(46.dp).clip(CircleShape).background(Ink.imdb.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Lc(L.drawable.lucide_ic_trophy, tint = Ink.imdb, size = 24.dp)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                a.headline ?: if (a.wins == null && a.nominations == null) raw else "Awards & Nominations",
                                style = Type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ink.text),
                            )
                            if (a.headline != null && raw != a.headline) {
                                Text(raw, Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.muted))
                            }
                        }
                    }
                    if (a.wins != null || a.nominations != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            a.wins?.let { w ->
                                Box(
                                    Modifier.weight(1f).height(70.dp).clip(RoundedCornerShape(10.dp))
                                        .background(Ink.imdb.copy(alpha = 0.12f)),
                                ) {
                                    Row(
                                        Modifier.align(Alignment.BottomStart).offset(x = (-10).dp).padding(end = 10.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        Text(
                                            "$w",
                                            Modifier.offset(y = 8.dp),
                                            style = Type.display.copy(
                                                color = Ink.imdb,
                                                fontSize = 62.sp,
                                                lineHeight = 62.sp,
                                                fontWeight = FontWeight.Black,
                                                drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5f),
                                            ),
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                        Text(
                                            if (w == 1) "Win" else "Wins",
                                            Modifier.padding(start = 4.dp, bottom = 10.dp),
                                            style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.Medium),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            a.nominations?.let { n ->
                                Box(
                                    Modifier.weight(1f).height(70.dp).clip(RoundedCornerShape(10.dp))
                                        .background(Ink.text.copy(alpha = 0.08f)),
                                ) {
                                    Row(
                                        Modifier.align(Alignment.BottomStart).offset(x = (-10).dp).padding(end = 10.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        Text(
                                            "$n",
                                            Modifier.offset(y = 8.dp),
                                            style = Type.display.copy(
                                                color = Ink.text.copy(alpha = 0.85f),
                                                fontSize = 62.sp,
                                                lineHeight = 62.sp,
                                                fontWeight = FontWeight.Black,
                                                drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5f),
                                            ),
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                        Text(
                                            if (n == 1) "Nom." else "Nominations",
                                            Modifier.padding(start = 4.dp, bottom = 10.dp),
                                            style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.Medium),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Tap({
                awardsOpen = false
                openUrl(context, imdbAwardsUrl)
            }, Modifier.fillMaxWidth(), RoundedCornerShape(0.dp)) { pressed ->
                Row(
                    Modifier.fillMaxWidth().background(if (pressed) Ink.text.copy(alpha = 0.08f) else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    coil3.compose.AsyncImage(
                        "https://www.google.com/s2/favicons?sz=64&domain=www.imdb.com",
                        "IMDb",
                        Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("View full awards on IMDb", Modifier.weight(1f), style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.Medium))
                    Lc(L.drawable.lucide_ic_external_link, tint = Ink.muted, size = 24.dp)
                }
            }
        }
    }
}

/** The releases: a heading, the quality pills, then one row each. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun LazyListScope.sources(
    title: Title,
    episode: Episode?,
    hits: List<Hit>?,
    shown: List<Hit>,
    busy: Boolean,
    quality: String?,
    onQuality: (String?) -> Unit,
    modifier: Modifier,
    heading: Boolean = true,
    /** The language picked, by name: an empty list then says to change it. */
    language: String? = null,
    onDownload: (Hit) -> Unit,
    /** The row's ⋯ / long-press: [SourceActions]. */
    onMore: ((Hit) -> Unit)? = null,
    /** Asks every addon and plugin again: the pill left of All. */
    onReload: (() -> Unit)? = null,
    /** Triggers the first sources load for a series when nothing is loaded yet. */
    onLoad: (() -> Unit)? = null,
    /** Stops an in-flight sources load when the viewer taps Loading!. */
    onStop: (() -> Unit)? = null,
    /** Torrents left out for too few seeds, and how to show them. */
    hiddenFew: Int = 0,
    onShowFew: (() -> Unit)? = null,
    /** Sources Settings → Leave out took away, and how to show them for this title. */
    hiddenLeft: Int = 0,
    onShowLeft: (() -> Unit)? = null,
    /** A line under the pills saying the list is limited to the viewer's Settings resolutions; null when it isn't. */
    resNote: String? = null,
    /** The uri of the release playing right now, so its row shows green as the active one; null when nothing plays. */
    activeUri: String? = null,
    joined: Boolean = com.torrentviewer.core.SettingsStore.value.value.joinedSources,
    /**
     * The title's own details are still coming in, so the search hasn't begun yet. Opened from a genre row the page
     * is cold — Cinemeta, then TMDB's episode list — and for that second or two this section read "Choose an episode"
     * with no episodes above it to choose, which looks like a page that doesn't work (the owner's note).
     */
    settling: Boolean = false,
    onPlay: (Hit) -> Unit,
) {
    val qualities = hits.orEmpty().mapNotNull { it.quality }.distinct().sortedBy { QUALITY_ORDER.indexOf(it).let { i -> if (i < 0) 9 else i } }
    // In the episode sheet the pills and the count stay put at the top, on the sheet's own colour, and only the
    // releases scroll under them; on the page they scroll with it.
    val head: @Composable () -> Unit = {
        // In the sheet: the sheet's own face and grain, so the pills and the loader read as part of its heading, not a
        // grey slab over the results (the owner's choice).
        Column(modifier.then(if (heading) Modifier else Modifier.fillMaxWidth().background(SHEET_FACE).posterGradient().grain()).padding(start = EDGE, end = EDGE, top = if (heading) 26.dp else 4.dp)) {
            // The heading, and at its far right a green reload: these links' tokens expire within minutes.
            if (heading) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                // An accent asterisk before the word, as the mirrors list marks its links (the owner's choice).
                Lc(L.drawable.lucide_ic_asterisk, Modifier.offset(x = (-5.3).dp), tint = Ink.accent, size = 22.dp)
                Text("Sources", Modifier.weight(1f).offset(x = (-5.3).dp), style = Type.title.copy(fontWeight = FontWeight.Bold))
                if (onLoad != null || onReload != null) {
                    val action: (() -> Unit)? = when {
                        busy -> onStop
                        hits == null -> onLoad
                        else -> onReload
                    }
                    val labelText = when {
                        busy -> "  Loading!"
                        hits == null -> "  Load!"
                        else -> "  Reload!"
                    }
                    if (action != null) {
                        Tap(action, shape = RoundedCornerShape(4.dp)) {
                            Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                ReloadArrow(busy, Ink.download, 18.dp)
                                Text(labelText, style = Type.label.copy(color = Ink.download, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    } else if (busy) {
                        Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            ReloadArrow(true, Ink.download, 18.dp)
                            Text(labelText, style = Type.label.copy(color = Ink.download, fontWeight = FontWeight.SemiBold))
                        }
                    }
                }
            }
            if (qualities.size > 1) {
                // Spread across the row like the season pills; with many, 8 dp gaps and a sideways scroll.
                // Words split by coloured bars, the chosen one with a dot (the owner's choice). The reload no longer rides
                // this row (it sat at the far left, squeezing the resolutions): it is the sheet's own, up in the title row.
                val names = listOf<String?>(null) + qualities
                BarChoices(
                    listOf("All") + qualities, names.indexOf(quality).takeIf { it >= 0 },
                    Modifier.padding(bottom = if (resNote != null) 4.dp else 12.dp),
                ) { onQuality(names[it]) }
            }
            // The progress line: centred on an upright phone, from the start elsewhere.
            val centre = if (isPortraitPhone()) Alignment.Center else Alignment.CenterStart
            // The list is limited to the resolutions chosen in Settings; a tap on it jumps there to change them.
            // Centred with the lines under it on an upright phone (the owner's ask), from the start elsewhere.
            if (resNote != null) PathText(
                resNote,
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                style = Type.meta.copy(color = Ink.faint, fontSize = 11.sp),
                textAlign = if (centre == Alignment.Center) TextAlign.Center else TextAlign.Start,
            )
            when {
                busy && shown.isEmpty() -> Box(Modifier.fillMaxWidth(), contentAlignment = centre) {
                    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spinner(size = 32.dp)
                        Text("   Asking your addons and plugins…", style = Type.body)
                    }
                }
                busy -> Box(Modifier.fillMaxWidth(), contentAlignment = centre) { EmptyNote("${shown.size} so far · finding more…", Modifier.padding(bottom = 8.dp)) }
                hits?.isEmpty() == true -> EmptyNote(
                    when {
                        !Addons.hasStreams && com.torrentviewer.mobile.cs.CsPlugins.providers().isEmpty() -> Addons.NONE_YET
                        language != null -> "Nothing found in $language. Change the language and try again."
                        else -> "Nothing found. Try another episode, or add another addon in the Addons tab."
                    },
                )
                // Still being put together: say so, rather than inviting a choice that isn't on the page yet.
                hits == null && episode == null && settling -> Box(Modifier.fillMaxWidth(), contentAlignment = centre) {
                    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spinner(size = 32.dp)
                        Text(if (title.isSeries) "   Loading episodes…" else "   Getting this title ready…", style = Type.body)
                    }
                }
                hits == null && episode == null && title.isSeries -> {
                    val seasonCount = title.episodes.map { it.season }.filter { it > 0 }.distinct().size
                    if (seasonCount > 0) {
                        val sWord = if (seasonCount == 1) "Season" else "Seasons"
                        Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "This Show has $seasonCount $sWord, please tap the Load! text up above to load its Sources here.",
                                style = Type.body.copy(color = Ink.muted),
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        EmptyNote("Choose an episode to see what is available.")
                    }
                }
                hits == null && episode == null && !title.isSeries && !busy -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Tap the Load! text up above to load Sources here.",
                        style = Type.body.copy(color = Ink.muted),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            // What Leave out took away, and a tap to show it for this title.
            if (hiddenLeft > 0 && onShowLeft != null) Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = if (isPortraitPhone()) Alignment.Center else Alignment.CenterStart) {
                PathText(
                    "$hiddenLeft left out by Settings → Leave out · Show",
                    Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onShowLeft).padding(horizontal = 6.dp, vertical = 4.dp),
                    style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.SemiBold),
                )
            }
            // What was left out, and a tap to bring it back.
            if (hiddenFew > 0 && onShowFew != null) Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = if (isPortraitPhone()) Alignment.Center else Alignment.CenterStart) {
                Text(
                    "$hiddenFew torrent${if (hiddenFew == 1) "" else "s"} under $MIN_SEEDS seeds hidden · Show",
                    Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onShowFew).padding(horizontal = 6.dp, vertical = 4.dp),
                    style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
    if (heading) item(key = "sources-head") { head() } else stickyHeader(key = "sources-head") { head() }
    // One row per file: the same file from several sites, servers or addons folded together (the owner's choice), the
    // trusted site's copy shown; the others stay in Play mirror and Download mirror.
    val folded = com.torrentviewer.core.foldCopies(shown.take(MAX_SOURCES)) { trustRank(it) }
    itemsIndexed(folded, key = { _, pair -> "src-" + pair.first.id }) { idx, (hit, copies) ->
        val shape = when {
            !joined -> RoundedCornerShape(5.dp)
            folded.size == 1 -> RoundedCornerShape(18.dp)
            idx == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            idx == folded.lastIndex -> RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
            else -> androidx.compose.ui.graphics.RectangleShape
        }
        Source(
            hit,
            modifier.padding(start = EDGE, end = EDGE, bottom = if (joined) 0.dp else 8.dp),
            runtimeSeconds(title.runtime),
            onDownload = { onDownload(hit) },
            onMore = onMore?.let { more -> { more(hit) } },
            copies = copies.size,
            mirrors = copies.drop(1),
            onMirrorPlay = onPlay,
            onMirrorDownload = onDownload,
            onMirrorMore = onMore,
            active = activeUri != null && hit.uri == activeUri,
            shape = shape,
            showDivider = joined && idx < folded.lastIndex,
            extraTop = if (joined) 5.dp else 0.dp,
            extraBottom = if (joined) 5.dp else 0.dp,
        ) { onPlay(hit) }
    }
}

@Composable
private fun People(label: String, value: String) {
    Row(Modifier.padding(top = 8.dp)) {
        Text("$label: ", style = Type.meta.copy(color = Ink.faint))
        Text(value, style = Type.meta.copy(color = Ink.muted), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** "Director: A, B", each name opening their page once TMDB has told us who they are. Long names wrap to a new line. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Crew(label: String, names: List<String>, known: List<com.torrentviewer.core.CastMember>, onPerson: ((com.torrentviewer.core.CastMember) -> Unit)?, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.FlowRow(modifier) {
        Text("$label: ", Modifier.padding(vertical = 6.dp), style = Type.meta.copy(color = Ink.faint))
        names.forEachIndexed { i, name ->
            if (i > 0) Text(", ", Modifier.padding(vertical = 6.dp), style = Type.meta.copy(color = Ink.faint))
            val person = known.firstOrNull { com.torrentviewer.core.sameName(it.name, name) }
            if (person != null && onPerson != null)
                Text(name, Modifier.clickable { onPerson(person) }.padding(vertical = 6.dp), style = Type.meta.copy(color = Ink.text, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
            else Text(name, Modifier.padding(vertical = 6.dp), style = Type.meta.copy(color = Ink.muted))
        }
    }
}

/** The cast as faces: a round photo over each name, scrolled sideways. Photos arrive one by one; initials until they do. */
@Composable
private fun CastRow(names: List<String>, onPerson: ((com.torrentviewer.core.CastMember) -> Unit)?) {
    Column(Modifier.padding(top = 18.dp)) {
        Text("Cast", Modifier.padding(bottom = 10.dp), style = Type.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
        // Spread across the row when few; 14 dp apart and scrolling when many.
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = spreadArrangement(14.dp)) {
            items(names.take(12)) { name ->
                // TMDB's person by that name (their photo, and their page on a tap), else Wikipedia's photo alone.
                val person by produceState<com.torrentviewer.core.CastMember?>(null, name) { value = com.torrentviewer.core.Tmdb.personNamed(name) }
                val wiki by produceState<String?>(null, name, person) { if (person?.photo == null) value = castPhoto(name) }
                val photo = person?.photo ?: wiki
                val open = person?.takeIf { onPerson != null }
                Column(
                    Modifier.width(72.dp).then(if (open != null) Modifier.clip(RoundedCornerShape(5.dp)).clickable { onPerson?.invoke(open) } else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(Ink.surface2), contentAlignment = Alignment.Center) {
                        Text(name.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = Type.label.copy(fontWeight = FontWeight.Bold, color = Ink.muted))
                        photo?.let { Artwork(it, name, Modifier.fillMaxSize(), fill = false) }
                    }
                    Text(name, Modifier.padding(top = 6.dp), style = Type.meta.copy(fontSize = 12.sp, color = Ink.text, textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Awards as a card: a trophy, the headline prize, and the tally as two pills. */
@Composable
private fun AwardsCard(text: String) {
    val a = remember(text) { awardsOf(text) }
    // An upright phone: the trophy and the words spaced around the card's middle; elsewhere side by side from the start.
    val spread = isPortraitPhone()
    Row(
        Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(6.dp)).frosted(RoundedCornerShape(6.dp)).padding(14.dp),
        horizontalArrangement = if (spread) Arrangement.SpaceAround else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Ink.imdb.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Lc(L.drawable.lucide_ic_trophy, tint = Ink.imdb, size = 22.dp)
        }
        Column(Modifier.weight(1f, fill = !spread).padding(start = 12.dp)) {
            Text(a.headline ?: if (a.wins == null && a.nominations == null) text else "Awards", style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (a.wins != null || a.nominations != null) {
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    a.wins?.let { Pill("$it ${if (it == 1) "win" else "wins"}", Ink.imdb) }
                    a.nominations?.let { Pill("$it ${if (it == 1) "nomination" else "nominations"}", Ink.muted) }
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, tint: Color) {
    Text(text, Modifier.clip(PILL).background(tint.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp), style = Type.meta.copy(fontSize = 12.sp, color = tint, fontWeight = FontWeight.SemiBold))
}

/**
 * Netflix's phone episode row: still on the left, number and name beside it, the synopsis under both. A tap anywhere on
 * it plays the episode (the owner's choice); the ⓘ and sources buttons keep their own taps.
 */
@Composable
private fun EpisodeRow(ep: Episode, number: Int = ep.episode, fallback: String?, busy: Boolean, selected: Boolean, seen: Double, saved: Boolean = false, manualWatched: Boolean = false, modifier: Modifier, inlineItem: InlinePlayItem? = null, inlineLoading: Boolean = false, onPlay: () -> Unit, onSources: () -> Unit, onDownload: () -> Unit, onStory: () -> Unit, onToggleWatched: (() -> Unit)? = null) {
    val rowSettings = com.torrentviewer.core.SettingsStore.value.collectAsState().value
    val large = rowSettings.largeEpisodeCards
    val trackHistory = rowSettings.trackWatchHistory
    val isWatchedNow = (seen >= com.torrentviewer.core.WATCHED_AT) || manualWatched
    val meta = remember(ep.released, ep.runtime, ep.rating) {
        listOfNotNull(
            ep.released?.take(10),
            com.torrentviewer.core.episodeTimeLabel(ep.runtime),
            com.torrentviewer.core.episodeScoreLabel(ep.rating),
        ).joinToString("  |  ")
    }
    val isNew = remember(ep.id, ep.released) { com.torrentviewer.core.airedRecently(ep.released, System.currentTimeMillis()) }
    if (large) {
        Column(modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 12.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                    if (inlineItem != null) {
                        InlineEpisodePlayer(inlineItem, Modifier.fillMaxSize(), poster = ep.thumbnail ?: fallback, posterFallback = fallback)
                    } else {
                        Artwork(ep.thumbnail ?: fallback, ep.name, Modifier.fillMaxSize(), fallback = fallback)
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            if (inlineLoading) {
                                Tap(onPlay, shape = CircleShape) {
                                    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).padding(14.dp), contentAlignment = Alignment.Center) {
                                        DancingDots(color = Color.White)
                                    }
                                }
                            } else {
                                Tap(onPlay, shape = CircleShape) {
                                    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(14.dp)) {
                                        Lc(L.drawable.lucide_ic_play, tint = Color.White, size = 28.dp)
                                    }
                                }
                            }
                        }
                        if (trackHistory && seen > 0.02 && !isWatchedNow) Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).fillMaxWidth(0.98f).height(4.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f)),
                        ) {
                            Box(Modifier.fillMaxWidth(seen.toFloat()).fillMaxHeight().clip(RoundedCornerShape(50)).background(Ink.accent))
                        }
                        if (isNew && !isWatchedNow) Text(
                            "NEW",
                            Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(4.dp)).background(Ink.accent).padding(horizontal = 6.dp, vertical = 2.dp),
                            style = Type.meta.copy(fontSize = 10.sp, color = Ink.onAccent, fontWeight = FontWeight.Bold),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (saved) Lc(L.drawable.lucide_ic_hard_drive, Modifier.padding(end = 6.dp).semantics { contentDescription = "Downloaded" }, tint = Ink.download, size = 14.dp)
                        val titleLine = androidx.compose.ui.text.buildAnnotatedString {
                            append("$number. ${ep.name}")
                            if (meta.isNotEmpty()) {
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.faint, fontSize = 13.sp, fontWeight = FontWeight.Normal))
                                append("  |  $meta")
                                pop()
                            }
                        }
                        Text(titleLine, style = Type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (trackHistory) {
                            Tap(
                                onClick = { onToggleWatched?.invoke() },
                                shape = CircleShape,
                            ) {
                                Box(
                                    Modifier.size(30.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val eyeBg = if (Ink.isDark) {
                                        Color.White.copy(alpha = if (isWatchedNow) 0.14f else 0.12f)
                                    } else {
                                        Color.Black.copy(alpha = if (isWatchedNow) 0.10f else 0.08f)
                                    }
                                    val eyeTint = when {
                                        isWatchedNow -> Ink.good
                                        Ink.isDark -> Color.White
                                        else -> Color.Black.copy(alpha = 0.72f)
                                    }
                                    Box(
                                        Modifier.size(25.dp).clip(CircleShape).background(eyeBg),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Lc(
                                            R.drawable.ic_eye_filled,
                                            Modifier.offset(y = (-0.2).dp),
                                            tint = eyeTint,
                                            size = 15.dp,
                                        )
                                    }
                                }
                            }
                        }
                        Tap(onStory, shape = CircleShape) {
                            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                                Lc(L.drawable.lucide_ic_info, tint = Ink.muted, size = 24.dp)
                            }
                        }
                        Tap(onSources, shape = CircleShape) {
                            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                                Lc(L.drawable.lucide_ic_list_video, Modifier.offset(x = (-2).dp), tint = Ink.muted, size = 24.dp)
                            }
                        }
                    }
                }
                ep.overview?.let { Text(it, Modifier.padding(top = 0.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 13.sp, lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        return
    }
    Tap(onPlay, modifier.fillMaxWidth(), RoundedCornerShape(0.dp)) {
        Column(Modifier.padding(horizontal = EDGE, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(132.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp))) {
                    Box {
                        Artwork(ep.thumbnail ?: fallback, ep.name, Modifier.fillMaxSize(), fallback = fallback)
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                            Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(8.dp)) { Lc(L.drawable.lucide_ic_play, tint = Color.White, size = 16.dp) }
                        }
                        // How far it got, as on Continue watching; watched through says so beside the name instead.
                        if (trackHistory && seen > 0.02 && !isWatchedNow) Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).fillMaxWidth(0.98f).height(3.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f)),
                        ) {
                            Box(Modifier.fillMaxWidth(seen.toFloat()).fillMaxHeight().clip(RoundedCornerShape(50)).background(Ink.accent))
                        }
                        // "NEW" for an episode that aired within the last couple of weeks (where the catalog gives a date),
                        // drawn last so it sits over the art and the dimming, in the accent the viewer chose.
                        val isNew = remember(ep.id, ep.released) { com.torrentviewer.core.airedRecently(ep.released, System.currentTimeMillis()) }
                        if (isNew && !isWatchedNow) Text(
                            "NEW",
                            Modifier.align(Alignment.TopStart).padding(5.dp).clip(RoundedCornerShape(3.dp)).background(Ink.accent).padding(horizontal = 5.dp, vertical = 1.dp),
                            style = Type.meta.copy(fontSize = 9.sp, color = Ink.onAccent, fontWeight = FontWeight.Bold),
                        )
                    }
                }
                // Beside the picture, centred on it (the owner's choice): the name across the whole width, and under it the
                // date · time · rating line with the info and sources buttons at the far right of the same line. The whole
                // block is measured as it's drawn (no draw-only offset on the meta line), so it centres true on the thumbnail.
                // The ⓘ and sources buttons hang about 8dp below the date line's own text (their tap padding), so a column
                // centred on the thumbnail puts the words half that too high. The same 8dp above the name balances it, and
                // the name and date then sit true on the still's middle (the owner's ask).
                Column(Modifier.weight(1f).padding(start = 12.dp, top = 8.dp)) {
                    // A notch smaller and lighter than before (the owner's ask, portrait): 14sp at the label's Medium weight.
                    // Its leading is trimmed to 16sp so the date line sits a notch closer under it, and it keeps to one line —
                    // a long name ends in dots rather than wrapping down onto the date (the owner's ask).
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("$number. ${ep.name}", Modifier.weight(1f), style = Type.label.copy(fontSize = 14.sp, lineHeight = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (trackHistory) {
                            Tap(
                                onClick = { onToggleWatched?.invoke() },
                                modifier = Modifier.padding(start = 6.dp, end = 5.3.dp),
                                shape = CircleShape,
                            ) {
                                val eyeBg = if (Ink.isDark) {
                                    Color.White.copy(alpha = if (isWatchedNow) 0.14f else 0.12f)
                                } else {
                                    Color.Black.copy(alpha = if (isWatchedNow) 0.10f else 0.08f)
                                }
                                val eyeTint = when {
                                    isWatchedNow -> Ink.good
                                    Ink.isDark -> Color.White
                                    else -> Color.Black.copy(alpha = 0.72f)
                                }
                                Box(
                                    Modifier.size(21.dp).clip(CircleShape).background(eyeBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Lc(
                                        R.drawable.ic_eye_filled,
                                        Modifier.offset(y = (-0.2).dp),
                                        tint = eyeTint,
                                        size = 13.dp,
                                    )
                                }
                            }
                        }
                    }
                    // Date · time · rating, right under the name.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            // On the phone: it plays from the saved copy, with no searching and no data.
                            if (saved) Lc(L.drawable.lucide_ic_hard_drive, Modifier.padding(end = 6.dp).semantics { contentDescription = "Downloaded" }, tint = Ink.download, size = 13.dp)
                            // Watched as Stremio is told: an anime's ending song isn't worth waiting through for the tick.
                            // Date | time | rating, all on one line that never wraps — the compact forms (1h:56, R:8.4) keep them fitting.
                            val meta = listOfNotNull(
                                ep.released?.take(10),
                                com.torrentviewer.core.episodeTimeLabel(ep.runtime),
                                com.torrentviewer.core.episodeScoreLabel(ep.rating),
                            ).joinToString("  |  ")
                            if (trackHistory && isWatchedNow) {
                                Lc(L.drawable.lucide_ic_check, tint = Ink.good, size = 13.dp)
                                Text(" Watched" + if (meta.isNotEmpty()) "  ·  " else "", style = Type.meta.copy(color = Ink.good, fontSize = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
                            }
                            if (meta.isNotEmpty()) Text(meta, style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        // The episode's full summary ([StorySheet]). Both buttons are the same size and carry 3dp of extra
                        // padding under them, which lifts the glyphs onto the date line's own optical line — centred on the
                        // text box they read as sitting a notch low, since a digit's box keeps room for descenders. Their
                        // tap padding is 5dp rather than 8dp: it's what made this row tall, which pushed the date line down
                        // away from the name (the owner's ask to close that gap). Still a 30dp target, over the 24dp minimum.
                        Tap(onStory, shape = CircleShape) { Lc(L.drawable.lucide_ic_info, Modifier.padding(5.dp).padding(bottom = 3.dp), tint = Ink.muted, size = 20.dp) }
                        // Every release for this episode, to pick one by hand.
                        Tap(onSources, shape = CircleShape) { Lc(L.drawable.lucide_ic_list_video, Modifier.padding(5.dp).padding(bottom = 3.dp), tint = Ink.muted, size = 20.dp) }
                    }
                }
                // No ⬇ of its own (the owner's choice): the sources' list has one on every release, and the season its Download.
            }
            ep.overview?.let { Text(it, Modifier.padding(top = 3.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Past this a release outruns most home connections. */
private const val HEAVY_MBPS = 40.0
private const val TOO_HEAVY_MBPS = 80.0

/**
 * Whether the list a [Source] sits in is being flung or dragged right now: its name's marquee holds still while it is,
 * so a scroll stays smooth (every visible row animating its name at once was the lag the owner felt). Fed by each list's
 * own scroll state; false (animating) by default, for a row shown outside a scrolling list.
 */
val LocalRowsScrolling = androidx.compose.runtime.compositionLocalOf { false }

/**
 * One release: what it is, how big, and how well it will stream — in words, not a seed count.
 * With [runtimeSeconds], a release too big to stream as it plays says what it needs.
 */
@Composable
fun Source(
    hit: Hit,
    modifier: Modifier = Modifier,
    runtimeSeconds: Double = 0.0,
    onDownload: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    copies: Int = 1,
    mirrors: List<Hit> = emptyList(),
    onMirrorPlay: ((Hit) -> Unit)? = null,
    onMirrorDownload: ((Hit) -> Unit)? = null,
    onMirrorMore: ((Hit) -> Unit)? = null,
    active: Boolean = false,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(5.dp),
    showDivider: Boolean = false,
    extraTop: Dp = 0.dp,
    extraBottom: Dp = 0.dp,
    onClick: () -> Unit,
) {
    var expanded by remember(hit.id) { mutableStateOf(false) }
    val grade = health(hit.seeders)
    // Cached on TorBox: it plays from TorBox's servers, so the swarm's health says nothing.
    val torbox by TorBox.key.collectAsState()
    val cached by TorBox.cached.collectAsState()
    LaunchedEffect(hit.id, torbox) { if (!hit.direct) TorBox.check(hit.id) }
    val instant = !hit.direct && torbox.isNotEmpty() && hit.id.lowercase() in cached
    // A pack's size is many episodes; only a single file's size over the runtime is a bitrate.
    val mbps = if (runtimeSeconds > 0 && hit.size > 0 && (hit.scope == Scope.EPISODE || hit.perFileSize)) hit.size * 8 / runtimeSeconds / 1_000_000 else 0.0
    val tint = when (grade) {
        Health.FAST, Health.GOOD -> Ink.good
        Health.WEAK -> Ink.warn
        Health.DEAD -> Ink.danger
    }
    Tap(onClick, modifier.fillMaxWidth(), shape, onLongClick = onMore) { pressed ->
        val scrolling = LocalRowsScrolling.current
        val isSingleFile = hit.fileIdx != null || com.torrentviewer.core.parseEpisode(hit.name) != null
        val showCompleteIcon = hit.scope == Scope.COMPLETE && !isSingleFile
        val scopeText = when {
            showCompleteIcon -> null
            isSingleFile && hit.kind == "tv" -> Scope.EPISODE.label
            hit.kind == "tv" || hit.scope != Scope.EPISODE -> hit.scope.label
            else -> null
        }
        val restMeta = listOfNotNull(
            scopeText,
            bytes(hit.size).takeIf { hit.size > 0 },
            hit.addon.ifEmpty { null },
            "$copies copies".takeIf { copies > 1 },
        ).joinToString("  ·  ")
        val chipsMode by com.torrentviewer.core.SettingsStore.value.collectAsState()
        val badgesContent: (@Composable () -> Unit) = {
            val fusionPacks by com.torrentviewer.core.FusionStore.packs.collectAsState()
            val fusion = remember(hit.release, fusionPacks) {
                fusionPacks.filter { it.enabled }.takeIf { it.isNotEmpty() }?.let { com.torrentviewer.core.fusionBadgesFor(hit.release, it) }
            }
            when {
                fusion != null -> if (fusion.isNotEmpty()) FusionBadgeRow(fusion, Modifier.padding(top = 4.dp))
                chipsMode.badgesPlain -> {
                    val chips = remember(hit.release) { com.torrentviewer.core.streamChips(hit.release) }
                    if (chips.isNotEmpty()) QualityChips(chips, true, Modifier.padding(top = 4.dp), scrolling = scrolling)
                }
            }
        }
        val titleContent: @Composable () -> Unit = {
            Text(
                hit.name,
                if (scrolling) Modifier else Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000, spacing = androidx.compose.foundation.MarqueeSpacing(28.dp), velocity = 40.dp),
                style = Type.label.copy(fontSize = 14.sp, color = if (active) Ink.good else Ink.text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val metaContent: @Composable (Modifier) -> Unit = { mod ->
            Row(mod, verticalAlignment = Alignment.CenterVertically) {
                if (showCompleteIcon) {
                    Lc(L.drawable.lucide_ic_layers, Modifier.padding(end = 5.dp), tint = Ink.faint, size = 13.dp)
                    if (restMeta.isNotEmpty()) {
                        Text("·  ", style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp))
                    }
                }
                if (restMeta.isNotEmpty()) {
                    Text(restMeta, style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val cardMod = Modifier.fillMaxWidth().then(when {
            pressed -> Modifier.background(Ink.surface2, shape)
            active -> Modifier.background(Ink.good.copy(alpha = 0.14f), shape)
            else -> Modifier.frosted(shape, CARD_FACE)
        })
        if (isPortraitPhone()) {
            // Mobile portrait: 2 compact rows.
            // 1. Title full width
            // 2. Scrollable tags (with file size & source, ESub dropped) + seeds + chevron (copies) + download + options
            val fusionPacks by com.torrentviewer.core.FusionStore.packs.collectAsState()
            val fusion = remember(hit.release, fusionPacks) {
                fusionPacks.filter { it.enabled }.takeIf { it.isNotEmpty() }?.let { com.torrentviewer.core.fusionBadgesFor(hit.release, it) }
            }
            val compactChips = remember(hit.release, hit.size, hit.addon, chipsMode.badgesPlain, fusion) {
                val base = if (fusion == null && chipsMode.badgesPlain) {
                    com.torrentviewer.core.streamChips(hit.release).filterNot {
                        it.kind == com.torrentviewer.core.ChipKind.SUBS && it.label.equals("ESub", ignoreCase = true)
                    }
                } else emptyList()
                buildList {
                    addAll(base)
                    bytes(hit.size).takeIf { hit.size > 0 }?.let {
                        add(com.torrentviewer.core.StreamChip(it, com.torrentviewer.core.ChipKind.SOURCE))
                    }
                    hit.addon.ifEmpty { null }?.let {
                        add(com.torrentviewer.core.StreamChip(it, com.torrentviewer.core.ChipKind.EXTRA))
                    }
                }
            }
            Column(cardMod.padding(end = 4.dp, top = 5.dp + extraTop, bottom = 2.dp + extraBottom)) {
                Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp)) { titleContent() }
                Row(Modifier.fillMaxWidth().padding(start = 14.dp).offset(y = (-2).dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        if (fusion != null && fusion.isNotEmpty()) {
                            FusionBadgeRow(fusion, Modifier.weight(1f, fill = false).padding(end = 6.dp))
                        }
                        if (compactChips.isNotEmpty()) {
                            QualityChips(compactChips, true, Modifier.fillMaxWidth(), scrolling = scrolling)
                        }
                    }
                    if (!hit.direct || hit.external || mbps >= HEAVY_MBPS) {
                        Row(
                            Modifier.padding(start = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (!hit.direct || hit.external) Text(
                                when { hit.external -> "Opens app"; instant -> "Instant"; else -> "${hit.seeders} seed${if (hit.seeders == 1) "" else "s"}" },
                                style = Type.meta.copy(color = if (hit.external) Ink.muted else if (instant) Ink.good else tint, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                                maxLines = 1,
                            )
                            if (instant) Text("TorBox", style = Type.meta.copy(fontSize = 10.sp, color = Ink.faint), maxLines = 1)
                            if (mbps >= HEAVY_MBPS) Text("${mbps.toInt()} Mb/s", style = Type.meta.copy(fontSize = 10.sp, color = if (mbps >= TOO_HEAVY_MBPS) Ink.danger else Ink.warn), maxLines = 1)
                        }
                    }
                    if (mirrors.isNotEmpty()) {
                        Tap({ expanded = !expanded }, Modifier.padding(start = 2.dp), CircleShape) {
                            Lc(
                                if (expanded) R.drawable.ic_chevron_up_thin else R.drawable.ic_chevron_down_thin,
                                Modifier.padding(4.dp),
                                tint = Ink.muted,
                                size = 25.dp,
                            )
                        }
                    }
                    if (onDownload != null && canSave(hit)) Tap(onDownload, Modifier.padding(start = 0.dp), CircleShape) { Lc(R.drawable.ic_download, Modifier.padding(6.dp), tint = Ink.accent, size = 19.dp) }
                    if (onMore != null) Tap(onMore, Modifier.padding(start = 0.dp), CircleShape) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(6.dp), tint = Ink.muted, size = 19.dp) }
                }
                if (expanded && mirrors.isNotEmpty()) {
                    val pipeColors = listOf(Color(0xFFFF4D6D), Color(0xFFFFB703), Color(0xFF00D4AA))
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        mirrors.forEachIndexed { idx, m ->
                            val pipeColor = pipeColors[idx % pipeColors.size]
                            val mFusion = remember(m.release, fusionPacks) {
                                fusionPacks.filter { it.enabled }.takeIf { it.isNotEmpty() }?.let { com.torrentviewer.core.fusionBadgesFor(m.release, it) }
                            }
                            val mChips = remember(m.release, m.size, m.addon, chipsMode.badgesPlain, mFusion) {
                                val base = if (mFusion == null && chipsMode.badgesPlain) {
                                    com.torrentviewer.core.streamChips(m.release).filterNot {
                                        it.kind == com.torrentviewer.core.ChipKind.SUBS && it.label.equals("ESub", ignoreCase = true)
                                    }
                                } else emptyList()
                                buildList {
                                    addAll(base)
                                    bytes(m.size).takeIf { m.size > 0 }?.let {
                                        add(com.torrentviewer.core.StreamChip(it, com.torrentviewer.core.ChipKind.SOURCE))
                                    }
                                    m.addon.ifEmpty { null }?.let {
                                        add(com.torrentviewer.core.StreamChip(it, com.torrentviewer.core.ChipKind.EXTRA))
                                    }
                                }
                            }
                            val mInstant = !m.direct && torbox.isNotEmpty() && m.id.lowercase() in cached
                            val mTint = when (health(m.seeders)) {
                                Health.FAST, Health.GOOD -> Ink.good
                                Health.WEAK -> Ink.warn
                                Health.DEAD -> Ink.danger
                            }
                            val mMbps = if (runtimeSeconds > 0 && m.size > 0 && (m.scope == Scope.EPISODE || m.perFileSize)) m.size * 8 / runtimeSeconds / 1_000_000 else 0.0
                            Tap({ onMirrorPlay?.invoke(m) }, Modifier.fillMaxWidth(), androidx.compose.ui.graphics.RectangleShape) { mPressed ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                                        .background(if (mPressed) Ink.surface2 else Color.Transparent),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.width(3.dp).fillMaxHeight().background(Ink.accent))
                                    Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 4.dp)) {
                                        Box(Modifier.fillMaxWidth().padding(start = 11.dp, end = 10.dp)) {
                                            Text(
                                                m.name,
                                                if (scrolling) Modifier else Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000, spacing = androidx.compose.foundation.MarqueeSpacing(28.dp), velocity = 40.dp),
                                                style = Type.label.copy(fontSize = 14.sp, color = Ink.text),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Row(Modifier.fillMaxWidth().padding(start = 11.dp, top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                                if (mFusion != null && mFusion.isNotEmpty()) {
                                                    FusionBadgeRow(mFusion, Modifier.weight(1f, fill = false).padding(end = 6.dp))
                                                }
                                                if (mChips.isNotEmpty()) {
                                                    QualityChips(mChips, true, Modifier.fillMaxWidth(), scrolling = scrolling)
                                                }
                                            }
                                            if (!m.direct || m.external || mMbps >= HEAVY_MBPS) {
                                                Row(
                                                    Modifier.padding(start = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    if (!m.direct || m.external) Text(
                                                        when { m.external -> "Opens app"; mInstant -> "Instant"; else -> "${m.seeders} seed${if (m.seeders == 1) "" else "s"}" },
                                                        style = Type.meta.copy(color = if (m.external) Ink.muted else if (mInstant) Ink.good else mTint, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                                                        maxLines = 1,
                                                    )
                                                    if (mInstant) Text("TorBox", style = Type.meta.copy(fontSize = 10.sp, color = Ink.faint), maxLines = 1)
                                                    if (mMbps >= HEAVY_MBPS) Text("${mMbps.toInt()} Mb/s", style = Type.meta.copy(fontSize = 10.sp, color = if (mMbps >= TOO_HEAVY_MBPS) Ink.danger else Ink.warn), maxLines = 1)
                                                }
                                            }
                                            if (onMirrorDownload != null && canSave(m)) Tap({ onMirrorDownload(m) }, Modifier.padding(start = 0.dp), CircleShape) { Lc(R.drawable.ic_download, Modifier.padding(6.dp), tint = Ink.accent, size = 19.dp) }
                                            if (onMirrorMore != null) Tap({ onMirrorMore(m) }, Modifier.padding(start = 0.dp), CircleShape) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(6.dp), tint = Ink.muted, size = 19.dp) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else Row(
            cardMod.padding(start = 14.dp, end = 0.dp, top = 11.dp + extraTop, bottom = 11.dp + extraBottom),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                titleContent()
                metaContent(Modifier.padding(top = 2.dp))
                badgesContent()
            }
            Spacer(Modifier.width(10.dp))
            if (!hit.direct || hit.external || mbps >= HEAVY_MBPS) Column(horizontalAlignment = Alignment.End) {
                if (!hit.direct || hit.external) Text(
                    when { hit.external -> "Opens app"; instant -> "Instant"; else -> "${hit.seeders} seed${if (hit.seeders == 1) "" else "s"}" },
                    style = Type.meta.copy(color = if (hit.external) Ink.muted else if (instant) Ink.good else tint, fontWeight = FontWeight.Bold),
                )
                if (instant) Text("TorBox", style = Type.meta.copy(fontSize = 11.sp, color = Ink.faint))
                if (mbps >= HEAVY_MBPS) Text("Needs ${mbps.toInt()} Mb/s", style = Type.meta.copy(fontSize = 11.sp, color = if (mbps >= TOO_HEAVY_MBPS) Ink.danger else Ink.warn))
            }
            if (onDownload != null && canSave(hit)) Tap(onDownload, Modifier.padding(start = 4.dp), CircleShape) { Lc(R.drawable.ic_download, Modifier.padding(8.dp), tint = Ink.accent, size = 20.dp) }
            if (onMore != null) Tap(onMore, Modifier.padding(start = 2.dp), CircleShape) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(8.dp), tint = Ink.muted, size = 20.dp) }
        }
        if (showDivider) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(Ink.text.copy(alpha = 0.08f))
        )
    }
}


/**
 * The fuller "community" quality chips on a source row, each tinted by its kind. One line, never two: now that a name
 * can state its languages, subtitles and cut as well (the owner's ask for more tags), wrapping made some rows twice
 * the height of their neighbours and the list lost its rhythm. Too many to fit instead slide past, the same marquee
 * the plain tag line uses — held still while the list is [scrolling], since a moving row in a moving list is a mess
 * and a marquee per row costs a frame.
 */
@Composable
private fun QualityChips(chips: List<com.torrentviewer.core.StreamChip>, plain: Boolean = false, modifier: Modifier = Modifier, scrolling: Boolean = false) {
    // The core names a kind, not a colour; the UI maps it to an Ink token so both themes stay in hand.
    fun tintOf(kind: com.torrentviewer.core.ChipKind) = when (kind) {
        com.torrentviewer.core.ChipKind.RES -> Ink.accent
        com.torrentviewer.core.ChipKind.HDR -> Ink.warn
        com.torrentviewer.core.ChipKind.CODEC -> Ink.good
        com.torrentviewer.core.ChipKind.AUDIO -> Ink.text
        com.torrentviewer.core.ChipKind.SOURCE -> Ink.muted
        // The three that come after the picture and sound set. Languages take the download green so a Dual Audio
        // release stands out at a glance; subtitles the plain ink, since ESub is the commonest of them all and a
        // loud colour on every row would be noise; the cut and the rest stay faint — they're the least of it.
        com.torrentviewer.core.ChipKind.LANG -> Ink.download
        com.torrentviewer.core.ChipKind.SUBS -> Ink.text
        com.torrentviewer.core.ChipKind.EXTRA -> Ink.faint
    }
    Row(
        if (scrolling) modifier.clipToBounds()
        else modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000, spacing = androidx.compose.foundation.MarqueeSpacing(28.dp), velocity = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(if (plain) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEachIndexed { i, chip ->
            val tint = tintOf(chip.kind)
            if (plain) {
                // Plain: the same labels, their colour kept, but no plate — separated by pipes like the default tags.
                if (i > 0) Text("  |  ", maxLines = 1, softWrap = false, style = Type.meta.copy(fontSize = 10.sp, color = Ink.faint, fontWeight = FontWeight.SemiBold))
                Text(chip.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = Type.meta.copy(fontSize = 11.sp, color = tint, fontWeight = FontWeight.SemiBold))
            } else {
                Text(
                    chip.label,
                    Modifier.clip(RoundedCornerShape(3.dp)).background(tint.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = Type.meta.copy(fontSize = 10.sp, color = tint, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

/** One-tap Download waits this long at most for every source to answer, then takes the best of what has. */
private const val QUICK_PICK_MS = 40_000L

/** One-tap Download waits at least this long, so the plugins' (often smaller) files are in before it picks. */
private const val QUICK_MIN_MS = 15_000L

/** The sources' reload pill: the plain (never chosen) pill look and one arrow, turning while links are still arriving. */
@Composable
private fun ReloadPill(busy: Boolean, onClick: () -> Unit) {
    Tap(onClick, shape = CircleShape) { pressed ->
        Row(
            Modifier.background(Ink.text.copy(alpha = if (pressed) 0.18f else 0.08f)).height(36.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Just the arrow, no word: it turns while links are still coming in.
            ReloadArrow(busy, Ink.muted, 18.dp)
        }
    }
}

/**
 * Whether a film is out at home yet or still in cinemas ("Digital Since …"), for the line under its facts; null for a
 * series (they come out by episode) or when TMDB has no dates.
 */
fun releaseOf(tmdb: com.torrentviewer.core.TmdbTitle?, series: Boolean): String? = tmdb?.takeUnless { series }?.let {
    com.torrentviewer.core.releaseLine(it.cinemas, it.digital, java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
}

private object SourcesCache {
    private const val PREFIX = "sources-v1:"
    private fun key(imdb: String, epId: String?) = "$PREFIX$imdb:${epId ?: "all"}"

    fun get(imdb: String, epId: String?): List<Hit> = runCatching {
        val raw = com.torrentviewer.core.Kv.cached(key(imdb, epId)) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val headers = mutableMapOf<String, String>()
            o.optJSONObject("headers")?.let { h ->
                val keys = h.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    headers[k] = h.optString(k)
                }
            }
            val scopeName = o.optString("scope")
            val scope = com.torrentviewer.core.Scope.entries.firstOrNull { it.name == scopeName }
                ?: com.torrentviewer.core.Scope.COMPLETE
            Hit(
                id = o.optString("id"),
                name = o.optString("name"),
                uri = o.optString("uri"),
                seeders = o.optInt("seeders"),
                leechers = o.optInt("leechers"),
                size = o.optLong("size"),
                quality = o.optString("quality").ifEmpty { null },
                kind = o.optString("kind"),
                scope = scope,
                imdb = o.optString("imdb").ifEmpty { null },
                perFileSize = o.optBoolean("perFileSize"),
                addon = o.optString("addon"),
                external = o.optBoolean("external"),
                headers = headers,
                fileIdx = if (o.has("fileIdx") && !o.isNull("fileIdx")) o.optInt("fileIdx") else null,
                addonUrl = o.optString("addonUrl"),
                release = o.optString("release").ifEmpty { o.optString("name") },
                mime = o.optString("mime").ifEmpty { null },
            )
        }
    }.getOrDefault(emptyList())

    fun put(imdb: String, epId: String?, hits: List<Hit>) {
        runCatching {
            val arr = org.json.JSONArray()
            hits.forEach { hit ->
                val h = org.json.JSONObject()
                hit.headers.forEach { (k, v) -> h.put(k, v) }
                arr.put(
                    org.json.JSONObject()
                        .put("id", hit.id)
                        .put("name", hit.name)
                        .put("uri", hit.uri)
                        .put("seeders", hit.seeders)
                        .put("leechers", hit.leechers)
                        .put("size", hit.size)
                        .put("quality", hit.quality ?: "")
                        .put("kind", hit.kind)
                        .put("scope", hit.scope.name)
                        .put("imdb", hit.imdb ?: "")
                        .put("perFileSize", hit.perFileSize)
                        .put("addon", hit.addon)
                        .put("external", hit.external)
                        .put("headers", h)
                        .put("fileIdx", hit.fileIdx ?: org.json.JSONObject.NULL)
                        .put("addonUrl", hit.addonUrl)
                        .put("release", hit.release)
                        .put("mime", hit.mime ?: "")
                )
            }
            com.torrentviewer.core.Kv.cache(key(imdb, epId), arr.toString())
        }
    }

    fun forget(imdb: String, epId: String?) {
        runCatching { com.torrentviewer.core.Kv.cache(key(imdb, epId), "[]") }
    }
}

private object ReviewScores {
    private const val PREFIX = "reviews-v2:"
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    private fun fetchText(url: String, accept: String = "text/html,application/xhtml+xml"): String? = runCatching {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 5000
            readTimeout = 6000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", accept)
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun jsonLdRating(html: String): String? {
        val match = Regex(""""aggregateRating"\s*:\s*\{[^}]*"ratingValue"\s*:\s*"?([0-9.]+)"?""").find(html)
        return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() && it != "0" }
    }

    private fun slug(name: String, sep: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), sep).trim(sep.first())

    private fun fromMdblist(title: Title, apiKey: String): Map<String, String> = runCatching {
        val type = if (title.isSeries) "show" else "movie"
        val body = fetchText("https://api.mdblist.com/imdb/$type/${title.imdb}?apikey=${android.net.Uri.encode(apiKey)}", "application/json")
            ?: return emptyMap()
        if (body.isBlank()) return emptyMap()
        val ratings = org.json.JSONObject(body).optJSONArray("ratings") ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        for (i in 0 until ratings.length()) {
            val r = ratings.optJSONObject(i) ?: continue
            val src = r.optString("source").lowercase()
            val value = r.opt("value")?.toString()?.takeIf { it.isNotBlank() && it != "null" && it != "0" } ?: continue
            when (src) {
                "tomatoes" -> out["Rotten Tomatoes"] = "$value%"
                "metacritic" -> out["Metacritic"] = value
                "imdb" -> out["IMDb"] = value
                "letterboxd" -> out["Letterboxd"] = value
            }
        }
        out
    }.getOrDefault(emptyMap())

    private fun letterboxdRating(html: String): String? {
        jsonLdRating(html)?.let { return it }
        val metaFwd = Regex(
            """<meta[^>]*name\s*=\s*["']twitter:data2["'][^>]*content\s*=\s*["']([0-9.]+)\s+out\s+of\s+5""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)
        if (!metaFwd.isNullOrBlank() && metaFwd != "0") return metaFwd
        val metaRev = Regex(
            """<meta[^>]*content\s*=\s*["']([0-9.]+)\s+out\s+of\s+5["'][^>]*name\s*=\s*["']twitter:data2["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.getOrNull(1)
        if (!metaRev.isNullOrBlank() && metaRev != "0") return metaRev
        return Regex(""""averageRating"\s*:\s*"?([0-9.]+)"?""")
            .find(html)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotBlank() && it != "0" }
    }

    private fun fromPublicPages(title: Title, existing: Map<String, String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val year = Regex("""\b(19|20)\d{2}\b""").find(title.year.orEmpty())?.value
        // Rotten Tomatoes JSON-LD (try year-suffixed slug if the plain slug has no rating)
        if (!existing.containsKey("Rotten Tomatoes")) {
            val rtKind = if (title.isSeries) "tv" else "m"
            val rtSlug = slug(title.title, "_")
            if (rtSlug.isNotEmpty()) {
                val candidates = listOfNotNull(
                    "https://www.rottentomatoes.com/$rtKind/$rtSlug",
                    year?.let { "https://www.rottentomatoes.com/$rtKind/${rtSlug}_$it" },
                )
                for (url in candidates) {
                    val found = fetchText(url)?.let { jsonLdRating(it) }
                    if (!found.isNullOrBlank()) {
                        out["Rotten Tomatoes"] = "$found%"
                        break
                    }
                }
            }
        }
        // Metacritic JSON-LD (try year-suffixed slug if the plain slug has no rating)
        if (!existing.containsKey("Metacritic")) {
            val mcKind = if (title.isSeries) "tv" else "movie"
            val mcSlug = slug(title.title, "-")
            if (mcSlug.isNotEmpty()) {
                val candidates = listOfNotNull(
                    "https://www.metacritic.com/$mcKind/$mcSlug/",
                    year?.let { "https://www.metacritic.com/$mcKind/$mcSlug-$it/" },
                )
                for (url in candidates) {
                    val found = fetchText(url)?.let { jsonLdRating(it) }
                    if (!found.isNullOrBlank()) {
                        out["Metacritic"] = found
                        break
                    }
                }
            }
        }
        // Letterboxd (films only) via IMDb ID redirect
        if (!title.isSeries && !existing.containsKey("Letterboxd")) {
            fetchText("https://letterboxd.com/imdb/${title.imdb}")?.let { html ->
                letterboxdRating(html)?.let { out["Letterboxd"] = it }
            }
        }
        return out
    }

    fun get(title: Title, force: Boolean = false): Map<String, String> = runCatching {
        val key = "$PREFIX${title.imdb}"
        val cached = if (force) emptyMap() else com.torrentviewer.core.Kv.cached(key)?.let { raw ->
            val o = org.json.JSONObject(raw)
            buildMap {
                o.optString("rt").takeIf { it.isNotBlank() }?.let { put("Rotten Tomatoes", it) }
                o.optString("mc").takeIf { it.isNotBlank() }?.let { put("Metacritic", it) }
                o.optString("lb").takeIf { it.isNotBlank() }?.let { put("Letterboxd", it) }
                o.optString("imdb").takeIf { it.isNotBlank() }?.let { put("IMDb", it) }
            }
        }.orEmpty()

        val needsPublic = !cached.containsKey("Rotten Tomatoes") ||
            !cached.containsKey("Metacritic") ||
            (!title.isSeries && !cached.containsKey("Letterboxd"))
        if (!force && cached.isNotEmpty() && !needsPublic && cached.containsKey("IMDb")) return cached

        val out = cached.toMutableMap()
        val apiKey = com.torrentviewer.core.Secrets.mdblist.value.trim()
        if (apiKey.isNotEmpty()) {
            for ((k, v) in fromMdblist(title, apiKey)) {
                if (!out.containsKey(k)) out[k] = v
            }
        }
        val stillNeedsPublic = !out.containsKey("Rotten Tomatoes") ||
            !out.containsKey("Metacritic") ||
            (!title.isSeries && !out.containsKey("Letterboxd"))
        if (stillNeedsPublic) {
            for ((k, v) in fromPublicPages(title, out)) {
                if (!out.containsKey(k)) out[k] = v
            }
        }
        if (out.isNotEmpty() && (force || out.size > cached.size)) {
            val saved = org.json.JSONObject()
            out["Rotten Tomatoes"]?.let { saved.put("rt", it) }
            out["Metacritic"]?.let { saved.put("mc", it) }
            out["Letterboxd"]?.let { saved.put("lb", it) }
            out["IMDb"]?.let { saved.put("imdb", it) }
            com.torrentviewer.core.Kv.cache(key, saved.toString())
        }
        out
    }.getOrDefault(emptyMap())
}
