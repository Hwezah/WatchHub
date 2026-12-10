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

/** A collection's films, being gathered: each film's releases as they come in, by its imdb id. */
data class FilmScan(
    /** The watch order or collection this is for, so a scan left running isn't mistaken for another one's. */
    val key: String,
    val films: List<Title>,
    val found: Map<String, List<Hit>> = emptyMap(),
    /** Films every source has answered for: their picks are final. */
    val finished: Set<String> = emptySet(),
    val at: Long = System.currentTimeMillis(),
) {
    val checked get() = finished.size
    val done get() = finished.size >= films.size
}

/**
 * Batch downloads for a collection or watch order — the Marvel films in order, a trilogy, a TMDB collection — the
 * same idea as [SeasonBatch] with films in place of episodes. The gathering itself is [SeasonBatch.sources] with no
 * episode: one engine, so the link checks, the early stop on a light confirmed pick and the size floors (a film's
 * are three times an episode's) are the ones already tuned against real swarms.
 */
object FilmBatch {
    /** Films asked about at once, as a season's episodes are: more crowds the plugins' own slots and they time out. */
    private const val AT_ONCE = 2

    private val _scan = MutableStateFlow<FilmScan?>(null)
    val scan: StateFlow<FilmScan?> = _scan
    private var job: Job? = null

    /** Each plugin's time per film, as a season scan gives per episode: nobody sits watching a collection scan. */
    private const val SCAN_PROVIDER_MS = 150_000L

    /** Starts gathering [films]' sources, unless that's already under way or done for this collection. */
    fun begin(key: String, films: List<Title>, again: Boolean = false) {
        val now = _scan.value
        if (!again && now != null && now.key == key && now.films.map { it.imdb } == films.map { it.imdb }) return
        // A film Cinemeta wouldn't answer for has no name to search by, so it can't be in the batch.
        val wanted = films.filter { it.imdb.isNotEmpty() && it.title.isNotEmpty() }.distinctBy { it.imdb }
        job?.cancel()
        if (again) com.torrentviewer.core.forgetStreams()
        val mine = FilmScan(key, wanted)
        _scan.value = mine
        val gate = Semaphore(AT_ONCE)
        fun put(film: Title, hits: List<Hit>, final: Boolean) = synchronized(this@FilmBatch) {
            _scan.value = _scan.value?.takeIf { it.key == key && it.at == mine.at }?.let {
                it.copy(found = it.found + (film.imdb to mergedHits(it.found[film.imdb].orEmpty(), hits)), finished = if (final) it.finished + film.imdb else it.finished - film.imdb)
            }
        }
        // Off the main thread, as a season's is: ranking hundreds of releases per film there makes the app stutter.
        job = AppScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            if (again) com.torrentviewer.mobile.cs.CsPlugins.forgetPages()
            kotlinx.coroutines.coroutineScope {
                for (film in wanted) launch {
                    val hits = gate.withPermit { SeasonBatch.sources(film, null, providerMs = SCAN_PROVIDER_MS) { partial -> put(film, partial, final = false) } }
                    put(film, hits, final = true)
                }
            }
        }
    }

    /** Stops the scan and keeps what it found, as [SeasonBatch.stop] does: the films still out are marked answered. */
    fun stop() {
        job?.cancel()
        _scan.value = _scan.value?.let { it.copy(finished = it.films.map { film -> film.imdb }.toSet()) }
    }

    /** Queues every picked release; how many went. Each film is its own download, named after the film. */
    fun download(picks: List<Pair<Title, Hit>>, paused: Boolean = false): Int {
        val at = _scan.value?.at ?: System.currentTimeMillis()
        picks.forEach { (film, hit) -> Downloads.add(downloadJob(hit, film, foundAt = at).copy(paused = paused)) }
        return picks.size
    }
}

/**
 * Download a whole collection: the same filters a season has — resolution, codec, format, built-in subtitles,
 * source — over the sources found for every film, with what each film would get. Films already saved on the phone
 * start ticked off, and the download asks once before queueing, since a franchise is a lot of files at once.
 */
@Composable
fun FilmBatchSheet(
    name: String,
    key: String,
    films: List<Title>,
    say: (String) -> Unit,
    onDismiss: () -> Unit,
    external: Boolean = false,
    sendTo: Downloader = Downloader.Default,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    /** The app the links go to passes their headers on (Grabber): links that need a Referer can go too. */
    val headersGo = remember(sendTo) { external && ExternalDownloaders.sendsHeaders(context, sendTo) }
    /** The app the links go to opens torrents (1DM does): magnets can go too. */
    val magnetsGo = remember(sendTo) { external && ExternalDownloaders.takesMagnets(context, sendTo) }
    LaunchedEffect(key, films) { FilmBatch.begin(key, films) }
    val scanned by FilmBatch.scan.collectAsState()
    val scan = scanned?.takeIf { it.key == key }
    var filter by remember(key) {
        mutableStateOf(BatchFilter(qualities = com.torrentviewer.core.SettingsStore.value.value.batchResolutions
            .sortedByDescending { com.torrentviewer.core.resolutionOf(it) ?: 0 }.take(1).toSet()))
    }
    val prefs = downloadPrefs()
    var showPlan by remember { mutableStateOf(true) }
    /** Films ticked off by hand (their imdb ids): left out of the download and the send. */
    var skipped by remember(key) { mutableStateOf(emptySet<String>()) }
    /** Download pressed: the row asks once before a franchise's worth of files is queued. There's no undo. */
    var confirming by remember(key) { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Downloader?>(null) }
    /** Which of these films already have a copy on the phone; they start ticked off. */
    val already = remember(scan?.films) { scan?.films.orEmpty().filter { Downloads.copyOf(it.imdb, null) != null }.map { it.imdb }.toSet() }
    var seeded by remember(key) { mutableStateOf(false) }
    // What is already saved is left out from the start, as a season's episodes are: running a collection batch twice
    // would otherwise fetch a second copy of every film already on the phone. One tap below puts any of them back.
    LaunchedEffect(already) {
        if (seeded || scan?.films.isNullOrEmpty()) return@LaunchedEffect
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
            // The count at one end, a stop at the other, as a season batch has: a collection is a long scan.
            if (!scan.done) Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                LoadingLine("Checking films · ${scan.checked} of ${scan.films.size}", Modifier.weight(1f))
                Tap({ FilmBatch.stop() }, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_x, Modifier.padding(6.dp), tint = Ink.muted, size = 20.dp)
                }
            }
            val all = prefs.usable(scan.found.values.flatten())
            if (scan.done && all.none(::batchable)) {
                EmptyNote("Nothing downloadable was found for these films.")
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
                    if (picked != null && (foundMap[picked] ?: 0) == 0) { say("Looking again for $picked…"); FilmBatch.begin(key, films, again = true) }
                }
            }
            FilterRow("Codec", options[1], filter.codec) { filter = filter.copy(codec = it) }
            FilterRow("Format", options[2], filter.format) { filter = filter.copy(format = it) }
            FilterRow("Subtitles", options[3], if (filter.subsOnly) "With subs" else null) { filter = filter.copy(subsOnly = it != null) }
            FilterRow("Source", options[4], filter.source, label = { if (it == "Link") "Direct link" else it }) { filter = filter.copy(source = it) }

            val plan = remember(scan, filter, prefs, external, headersGo, magnetsGo) {
                scan.films.map { film ->
                    val from = usableFor(scan.found[film.imdb].orEmpty())
                    film to if (filter == BatchFilter()) seasonPick(from, prefs) else batchPick(from, filter, prefs.direct, prefs)
                }
            }
            val picks = plan.mapNotNull { (film, hit) -> hit?.takeIf { film.imdb !in skipped }?.let { film to it } }
            val known = picks.sumOf { it.second.size }
            Text(
                "Matches ${picks.size} of ${scan.films.size} films" +
                    (if (known > 0) " · about ${bytes(known)}" else "") +
                    (if (picks.any { it.second.size == 0L }) " + some of unknown size" else ""),
                Modifier.padding(top = 6.dp), style = Type.body.copy(fontWeight = FontWeight.SemiBold),
            )
            val haveN = plan.count { (film, _) -> film.imdb in already && film.imdb in skipped }
            if (haveN > 0) Text("$haveN already on your phone, left out", Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.download))
            val missing = plan.filter { it.second == null && it.first.imdb in scan.finished }.map { it.first.title }
            if (missing.isNotEmpty()) Text(
                "No match for ${missing.joinToString(", ")}" + if (!scan.done) " yet" else "",
                Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // A film is three times an episode, so a franchise runs to a lot: the numbers are said here, before the
            // button, rather than left to a help sheet. Links from plugins expire, which a long queue runs into.
            Text(
                "A collection is a long scan and a lot of files — links from plugins expire, so the last of them may need a reload in Downloads.",
                Modifier.padding(top = 10.dp), style = Type.meta.copy(color = Ink.warn, fontSize = 12.sp),
            )

            Button(
                if (showPlan) "Hide what each film gets" else "Show what each film gets", { showPlan = !showPlan },
                Modifier.padding(top = 14.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_list_video, tall = true,
            )
            if (showPlan) plan.forEach { (film, hit) ->
                val t = hit?.let(::traitsOf)
                val on = hit != null && film.imdb !in skipped
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tap({ if (hit != null) skipped = if (film.imdb in skipped) skipped - film.imdb else skipped + film.imdb }, shape = CircleShape) {
                        Lc(
                            if (on) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle,
                            Modifier.padding(6.dp), tint = if (on) Ink.download else Ink.faint, size = 20.dp,
                        )
                    }
                    Column(Modifier.padding(start = 4.dp)) {
                        Text(film.title, style = Type.meta.copy(color = if (on) Ink.text else Ink.faint, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (hit == null) (if (film.imdb in scan.finished) "—" else "searching…") else
                                listOfNotNull(hit.quality, t?.format?.takeIf { it != UNKNOWN }, bytes(hit.size).takeIf { hit.size > 0 }, hit.addon.ifEmpty { null }).joinToString(" · "),
                            style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (film.imdb in already && film.imdb in skipped) Text(
                            "already saved — tap to get it again", style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
                        )
                    }
                }
            }

            val many = "${picks.size} film${if (picks.size == 1) "" else "s"}"
            fun send(to: Downloader) {
                if (picks.isEmpty()) return
                val handed = sendLinks(context, picks.map { it.second }, name, to, picks.map { it.first.title })
                ExternalDownloaders.note(handed, many = true)?.let(say)
                if (handed != Handed.Failed) onDismiss()
            }
            LaunchedEffect(chosen) { chosen?.let { chosen = null; send(it) } }
            if (!external && picks.isNotEmpty()) {
                fun queue(paused: Boolean) {
                    FilmBatch.download(picks, paused = paused)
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
            if (scan.done) BareButton("Ask Every Source Again", { FilmBatch.begin(key, films, again = true) }, Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth(), L.drawable.lucide_ic_rotate_cw)
        }
    }
    if (choosing) DownloaderSheet(ExternalDownloaders.sendProbe(), many = true, onPick = { chosen = it }, onDismiss = { choosing = false })
}
