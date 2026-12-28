package com.torrentviewer.core

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { IDLE, INSPECTING, PLAYING }

/**
 * A TorBox stream whose picture hasn't moved in this long goes to Watchly's own engine. No error
 * comes for it: a video the device can't decode left VLC silent, the film never starting. 45 s, not
 * 20: VLC reads an MKV's index at the end, then buffers seconds of a large remux over HTTPS first,
 * which outlasted 20 s on the TV while peers (whose start and end are fetched before the timer) played.
 * Calibration knob: shorter gives up on slow-starting streams, longer leaves a dead one on screen.
 */
const val TORBOX_STALL_MS = 45_000L

/** What the viewer is told then: the swarm may stall the same way if the video is the trouble. */
const val TORBOX_STALL_NOTE = "TorBox didn't start — trying peers. If this won't play either, this release's video may not suit this device: try another."

/** "136 min" → 8160 s: the only duration a never-played torrent has, and bitrate needs one. */
fun runtimeSeconds(runtime: String?): Double =
    Regex("(\\d+)\\s*min", RegexOption.IGNORE_CASE).find(runtime.orEmpty())?.groupValues?.get(1)?.toDouble()?.times(60) ?: 0.0

/** A path to a video on disk — a finished download — rather than a magnet, URL or .torrent. */
fun isLocalVideo(uri: String) =
    (uri.startsWith("/") || uri.startsWith("file://")) && uri.substringAfterLast('.', "").lowercase() in setOf("mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "flv", "mpg", "mpeg")

private fun bitrateOf(bytes: Long, seconds: Double) = if (bytes > 0 && seconds > 0) bytes / seconds else 0.0

/**
 * One stream at a time: resolve a torrent's files, pick the one meant, play it.
 * The player mounts as soon as `play` starts; the engine announces `ready` later.
 */
class Watch(val engine: TorrentStream) {
    var phase by mutableStateOf(Phase.IDLE)
        private set
    var item by mutableStateOf<Item?>(null)
        private set
    var meta by mutableStateOf<TorrentMeta?>(null)
        private set
    var playingIndex by mutableIntStateOf(0)
        private set
    /** What is playing, for the player's title, logo, synopsis and episode stills. */
    var title by mutableStateOf<Title?>(null)
        private set
    /** Bumped on every play, so the player resets per file. */
    var playId by mutableIntStateOf(0)
        private set
    /** A torrent whose names cannot say which file was asked for. */
    var choose by mutableStateOf<Pair<Item, TorrentMeta>?>(null)
    /** "TorBox" while the playing file streams from there; null is the swarm (or a file on disk). */
    var via by mutableStateOf<String?>(null)
        private set
    /** Asking TorBox for a link, before the swarm is tried — for the loading screen. */
    var askingTorBox by mutableStateOf(false)
        private set

    val notes = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Links for another app to open — a YouTube video, an addon's page: the app shell starts them. */
    val opens = MutableSharedFlow<String>(extraBufferCapacity = 1)

    private var source: String? = null
    /** Bumped by every open and exit, so a file list that lands after backing out is dropped. */
    private var gen = 0
    /**
     * [meta]'s files are numbered as TorBox listed them. libtorrent can number them otherwise
     * (it counts padding files), so the swarm is never handed one of these indices — see [swarmIndex].
     */
    private var torboxIndexed = false

    fun fail(message: String) {
        Log.w("watch", message)
        // Play lined up others: the next is tried instead of giving up.
        if (tryNext(message)) return
        notes.tryEmit(message)
        phase = Phase.IDLE
    }

    /**
     * The releases found for what is playing — Play's list, or the one a release was picked from — for the player's
     * Sources panel to switch between. Kept per title and episode: the panel searches afresh when they aren't this one's.
     */
    var sources by mutableStateOf<SourceList?>(null)
        private set

    /** The player's Sources panel found the releases itself (the play came without a list): kept for its next look. */
    fun keepSources(list: SourceList) {
        sources = list
    }

    /**
     * The player's Sources panel: [hit] instead of the release playing, from [seconds] in — the same spot, whichever
     * release plays it. A link is given the spot outright; a torrent takes it from the title's place ([carried]).
     */
    fun switchTo(hit: Hit, from: Title?, episode: Episode?, seconds: Double) {
        fallbacks = emptyList()
        open(hit, from, episode?.let { episodeTag(it.season, it.episode) }, episode, at = seconds)
    }

    /** What Play lined up after the release it opened, best first: tried in turn while one won't play. */
    private var fallbacks: List<Hit> = emptyList()
    private var fallbackTitle: Title? = null
    private var fallbackTag: String? = null
    private var fallbackEpisode: Episode? = null
    /** How many of the lined-up releases have been tried, for the note. */
    private var tried = 0

    /**
     * Play: the first of [hits] — and should it not play (an error, a dead link, a file no player opens), the next,
     * and the next, rather than backing out. A release picked by hand is played alone ([stream]).
     */
    private var currentHit: Hit? = null

    fun streamFirstOf(hits: List<Hit>, from: Title?, tag: String? = null, episode: Episode? = null, among: List<Hit> = hits) {
        val first = hits.firstOrNull() ?: return
        currentHit = first
        sources = SourceList(from?.imdb, episode?.id, among)
        fallbacks = hits.drop(1)
        fallbackTitle = from
        fallbackTag = tag
        fallbackEpisode = episode
        tried = 1
        open(first, from, tag, episode)
    }

    /**
     * The release playing failed with [reason]: the next one Play lined up, from the same spot in the film (the
     * place is the title's, whichever release plays it). False when none is left.
     */
    fun tryNext(reason: String): Boolean {
        currentHit?.let { MirrorHealth.recordFailure(it) }
        val next = fallbacks.firstOrNull() ?: run {
            currentHit = null
            return false
        }
        currentHit = next
        fallbacks = fallbacks.drop(1)
        tried++
        engine.note("play: ${reason.take(120)} — trying source $tried")
        notes.tryEmit("That source didn't play — trying another (${next.quality ?: "next"}, ${fallbacks.size} more after it)")
        open(next, fallbackTitle, fallbackTag, fallbackEpisode)
        return true
    }

    /**
     * Switches the active stream to [better] after background resolution finishes with a closer
     * match for [target] (Data Saver cap or explicit user resolution).
     * Matches by title + episode instead of the initial URI, so it still upgrades cleanly even
     * if [tryNext] already rotated onto a different fallback mirror while addons were loading.
     */
    fun upgradeIfBetter(titleImdb: String, episodeId: String?, better: Hit, allHits: List<Hit>, target: String, emitNote: Boolean = true) {
        val from = fallbackTitle ?: return
        if (from.imdb != titleImdb || fallbackEpisode?.id != episodeId) return
        sources = SourceList(from.imdb, fallbackEpisode?.id, allHits)
        val cur = currentHit
        val aim = resolutionOf(target)
        val curRes = resolutionOf(cur?.quality)
        val bestRes = resolutionOf(better.quality)
        val alreadyOnTarget = aim != null && curRes == aim
        val bestIsBetter = when {
            cur == null -> true
            cur.uri == better.uri -> false
            alreadyOnTarget -> false
            aim != null && bestRes == aim -> true
            aim != null && curRes != null && bestRes != null && curRes > aim && bestRes < curRes -> true
            aim != null && curRes != null && bestRes != null && curRes < aim && bestRes in (curRes + 1)..aim -> true
            else -> false
        }
        if (bestIsBetter) {
            fallbacks = allHits.filter { it.uri != better.uri }.take(11)
            currentHit = better
            val res = better.quality?.takeIf { it.isNotBlank() }
                ?: Regex("(?i)(2160|1440|1080|720|480|360|240)p").find("${better.name} ${better.release}")?.value
                ?: "Auto"
            val src = better.addon.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            notes.tryEmit("Switched to $res$src")
            open(better, from, fallbackTag, fallbackEpisode)
        } else if (emitNote && aim != null && curRes != aim) {
            streamNote(cur, target)?.let { notes.tryEmit(it) }
        }
    }

    private fun uriOf(raw: String) = if (SettingsStore.value.value.addTrackers) withTrackers(raw) else raw

    private suspend fun inspect(target: Item): TorrentMeta? {
        val ticket = ++gen
        source = uriOf(target.uri)
        item = target
        meta = null
        phase = Phase.INSPECTING
        // A release TorBox has cached lists its files at once; the swarm can take a minute.
        TorBox.meta(target.uri)?.let { found ->
            if (ticket != gen) return null
            torboxIndexed = true
            meta = found
            return found
        }
        return try {
            val found = withContext(Dispatchers.IO) { engine.inspect(source!!, 60) }
            if (ticket != gen) return null
            torboxIndexed = false
            meta = found
            found
        } catch (e: Exception) {
            if (ticket != gen) return null
            fail(e.message ?: "Couldn't open that torrent.")
            item = null
            null
        }
    }

    private fun remember(uri: String, found: TorrentMeta, index: Int) {
        History.patch(uri) {
            it.copy(
                torrentName = found.name,
                lastFileIndex = index,
                files = found.files.map { f -> StoredFile(f.index, f.name, f.size, f.isVideo, f.isSubtitle, f.path) },
                torboxFiles = torboxIndexed,
            )
        }
        item = History.find(uri) ?: item
    }

    /**
     * The swarm's own index for the file TorBox numbered [index], by size and name. From then
     * on this release goes by the swarm's numbering: the file list and every saved spot move over.
     */
    private suspend fun swarmIndex(uri: String, index: Int): Int {
        val want = meta?.files?.find { it.index == index } ?: return index
        val real = withContext(Dispatchers.IO) { engine.inspect(uri, 60) }
        fun twin(f: TorrentFile) = real.files.filter { it.size == f.size }.let { same -> same.find { it.name == f.name } ?: same.singleOrNull() }
        val moved = meta?.files.orEmpty().mapNotNull { f -> twin(f)?.let { f.index to it.index } }.toMap()
        val at = moved[index] ?: throw TorrentException("Couldn't find ${want.name} in the torrent.")
        val key = item?.uri
        if (key != null) History.patch(key) {
            fun <T> Map<Int, T>.renumbered() = entries.mapNotNull { (k, v) -> moved[k]?.let { it to v } }.toMap()
            it.copy(
                files = real.files.map { f -> StoredFile(f.index, f.name, f.size, f.isVideo, f.isSubtitle, f.path) },
                torrentName = real.name,
                lastFileIndex = at,
                positions = it.positions.renumbered(),
                durations = it.durations.renumbered(),
                byteAts = it.byteAts.renumbered(),
                subtitles = it.subtitles.renumbered(),
                torboxFiles = false,
            )
        }
        torboxIndexed = false
        meta = real
        playingIndex = at
        item = key?.let(History::find) ?: item
        return at
    }

    /** A chosen release becomes a stream. `tag` (S01E02) picks the file inside a pack. */
    fun stream(hit: Hit, from: Title?, tag: String? = null, episode: Episode? = null, among: List<Hit> = emptyList()): kotlinx.coroutines.Job {
        // A release picked by hand is played alone: no line-up behind it. The list it was picked from, for the player.
        fallbacks = emptyList()
        if (among.isNotEmpty()) sources = SourceList(from?.imdb, episode?.id, among)
        return open(hit, from, tag, episode)
    }

    /** [stream] without touching the line-up: Play's first release, and each next one tried. */
    private fun open(hit: Hit, from: Title?, tag: String? = null, episode: Episode? = null, at: Double? = null) = AppScope.launch {
        if (hit.external) {
            opens.tryEmit(hit.uri)
            return@launch
        }
        title = from
        val fresh = History.put(
            Item(
                uri = hit.uri,
                title = hit.name,
                at = System.currentTimeMillis(),
                // Played straight from search: the index's own IMDb tag, so Stremio can still place it.
                imdb = from?.imdb ?: hit.imdb,
                kind = from?.kind ?: hit.imdb?.let { hit.kind },
                poster = from?.poster,
                backdrop = from?.backdrop,
                titleName = if (episode != null && from != null) "${from.title} · ${episodeTag(episode.season, episode.episode)}" else from?.title,
                seeders = hit.seeders.takeIf { !hit.direct },
                addon = hit.addonUrl.takeIf { hit.direct && it.isNotEmpty() },
            ),
        )
        // Switched to from the player ([switchTo]): a link starts where the last release was left.
        if (hit.direct && at != null && at > 0) History.setPosition(fresh.uri, 0, at)
        if (hit.direct) return@launch playLink(fresh, hit.name, hit.size, hit.headers, hit.mime)
        val found = inspect(fresh) ?: return@launch
        if (found.files.none { it.isVideo }) return@launch fail("This torrent holds no video.")
        // A pack of anime names its files by the number through the show: let that pick too.
        val pick = if (episode != null && from != null) pickTag(episode.season, episode.episode, absoluteNumber(from.episodes, episode.season, episode.episode)) else tag
        // The file the addon meant, by the torrent's own numbering; TorBox numbers its listing its own way,
        // so there the names lead and the addon's index only settles what they can't.
        val index = if (!torboxIndexed) pickEpisodeFile(found.files, pick, episode?.let { Ep(it.season, it.episode) }, hit.fileIdx)
        else pickFile(found.files, pick) ?: hit.fileIdx?.takeIf { i -> found.files.any { it.index == i && it.isVideo } }
        if (index == null) {
            phase = Phase.IDLE
            choose = fresh to found
            return@launch
        }
        remember(fresh.uri, found, index)
        val started = carried(fresh.uri, found, index)
        val size = found.files.find { it.index == index }?.size ?: 0
        val runtime = runtimeSeconds((from ?: title)?.runtime)
        play(index, started.resumeRatio(index, runtime), bitrateOf(size, started.durations[index] ?: runtime))
    }

    /**
     * One spot per title on this device, whichever release opens it: this release's own, unless another
     * release of the title was played since — then that one's. Never played here at all: Stremio's.
     */
    private fun carried(uri: String, found: TorrentMeta, index: Int): Item {
        val now = History.find(uri) ?: return item!!
        val name = found.files.find { it.index == index }?.name ?: return now
        val own = (now.positions[index] ?: 0.0) > 0.0
        val (at, duration) = carryOver(History.items.value, now, name, if (own) now.playedAt(index) else -1L)
            ?: return if (own) now else fromStremio(now, index, name)
        History.setPosition(uri, index, at)
        // Its own byte spot was for its own old time: the new time is all that's known now.
        History.patch(uri) { it.copy(byteAts = it.byteAts - index) }
        duration?.let { History.setDuration(uri, index, it) }
        return (History.find(uri) ?: now).also { item = it }
    }

    /**
     * Nothing here has played this title — a reinstall, another device — but Stremio kept where it
     * was paused: the very second, or its percent of the runtime when that's all there is.
     */
    private fun fromStremio(now: Item, index: Int, name: String): Item {
        val imdb = now.imdb ?: return now
        val ep = if (now.kind == "movie") null else (episodeOfFile(title?.episodes.orEmpty(), name)?.let { Ep(it.season, it.episode) } ?: parseEpisode(name) ?: return now)
        val library = Stremio.library.value
        val at = library.pausedSeconds(imdb, ep) ?: run {
            val percent = library.pausedAt(imdb, ep) ?: return now
            val runtime = runtimeSeconds(title?.runtime).takeIf { it > 0 } ?: return now
            runtime * percent / 100
        }
        History.setPosition(now.uri, index, at)
        return (History.find(now.uri) ?: now).also { item = it }
    }

    /**
     * A finished download: a file on disk and no torrent. It goes into History like any
     * other, so it resumes from Continue Watching too; the player is handed its path as
     * though the engine had just announced it.
     */
    // [fromStart]: Start over — from the beginning, not where the title was left.
    fun playFile(path: String, label: String, from: Title? = null, poster: String? = null, fromStart: Boolean = false) = AppScope.launch {
        val file = java.io.File(path.removePrefix("file://"))
        if (!file.exists()) return@launch fail("That file is gone — it may have been deleted or the card removed.")
        gen++
        source = null
        val stored = StoredFile(0, file.name, file.length(), true, false, file.path)
        val target = History.put(
            Item(
                uri = file.path, title = label, at = System.currentTimeMillis(), torrentName = label, files = listOf(stored),
                lastFileIndex = 0, imdb = from?.imdb, kind = from?.kind, poster = poster ?: from?.poster, backdrop = from?.backdrop, titleName = label,
            ),
        )
        title = from
        item = target
        // The full entry — logo, episodes — whatever the caller had to hand.
        target.imdb?.let { id -> launch { Meta.title(id, target.kind ?: "movie")?.let { if (item?.uri == target.uri) title = it } } }
        val local = TorrentMeta(label, listOf(TorrentFile(0, file.path, file.name, file.length(), true, false)))
        meta = local
        playingIndex = 0
        // Where the title was last left, whichever copy played it (a stream, before this one was downloaded); or the start.
        if (fromStart) History.setPosition(file.path, 0, 0.0) else runCatching { carried(file.path, local, 0) }
        via = null
        torboxIndexed = false
        engine.progress.value = null
        engine.ready.value = Ready(android.net.Uri.fromFile(file).toString(), file.name, emptyList())
        playId++
        phase = Phase.PLAYING
    }

    /**
     * Play a video opened from outside WatchHub ("Open with WatchHub" / default Android video player)
     * directly from its `content://` or `file://` URI, keeping full anti-skip 3/4 watch tracking.
     */
    fun playExternalUri(uriString: String, displayName: String, from: Title? = null, size: Long = 0L) = AppScope.launch {
        gen++
        source = null
        val stored = StoredFile(0, displayName, size, true, false, uriString)
        val target = History.put(
            Item(
                uri = uriString, title = displayName, at = System.currentTimeMillis(), torrentName = displayName,
                files = listOf(stored), lastFileIndex = 0, imdb = from?.imdb, kind = from?.kind,
                poster = from?.poster, backdrop = from?.backdrop, titleName = displayName,
            ),
        )
        title = from
        item = target
        target.imdb?.let { id -> launch { Meta.title(id, target.kind ?: "movie")?.let { if (item?.uri == target.uri) title = it } } }
        val local = TorrentMeta(displayName, listOf(TorrentFile(0, uriString, displayName, size, true, false)))
        meta = local
        playingIndex = 0
        runCatching { carried(uriString, local, 0) }
        via = null
        torboxIndexed = false
        engine.progress.value = null
        engine.ready.value = Ready(uriString, displayName, emptyList())
        playId++
        phase = Phase.PLAYING
    }

    /**
     * A link that plays as it is — an addon's debrid stream, a file on the viewer's own server:
     * one file, no torrent, so the engine only has to let go of whatever it was streaming.
     */
    // [headers] and [mime] are kept on the History item, so Continue Watching resumes such a link too —
    // while it lasts: a plugin's link often carries a token that expires within hours.
    private suspend fun playLink(target: Item, name: String, size: Long, headers: Map<String, String> = emptyMap(), mime: String? = null) {
        val ticket = ++gen
        withContext(Dispatchers.IO) { engine.stop() }
        if (ticket != gen) return
        source = null
        History.patch(target.uri) { it.copy(torrentName = name, lastFileIndex = 0, files = listOf(StoredFile(0, name, size, true, false, name)), headers = headers, mime = mime) }
        item = History.find(target.uri) ?: target
        meta = TorrentMeta(name, listOf(TorrentFile(0, name, name, size, true, false)))
        playingIndex = 0
        via = null
        torboxIndexed = false
        engine.progress.value = null
        // A link that needs headers can't go to a Cast receiver, which won't send them.
        engine.ready.value = Ready(target.uri, name, emptyList(), lanUrl = target.uri.takeIf { headers.isEmpty() }, headers = headers, mime = mime)
        playId++
        phase = Phase.PLAYING
    }

    /** Continue watching: the stored file list goes straight to the engine. */
    fun resume(picked: Item) = AppScope.launch {
        if (isLocalVideo(picked.uri)) {
            playFile(picked.uri, picked.label, poster = picked.poster)
            return@launch
        }
        // Played again: to the front of Continue watching.
        val target = History.put(picked.copy(at = System.currentTimeMillis()))
        // Art and synopsis for the player, without holding up the stream.
        title = null
        item = target
        target.imdb?.let { id -> launch { Meta.title(id, target.kind ?: "movie")?.let { if (item?.uri == target.uri) title = it } } }
        if (isDirectLink(target.uri)) {
            val hash = linkHash(target.uri)
            if (hash != null && !Addons.stillServes(target.uri, target.addon)) return@launch fromPeers(target, hash)
            return@launch playLink(target, target.torrentName ?: target.label, target.files?.firstOrNull()?.size ?: 0, target.headers, target.mime)
        }
        val known = target.lastFileIndex
        if (known != null && !target.files.isNullOrEmpty() && target.torrentName != null) {
            ++gen
            source = uriOf(target.uri)
            item = target
            val stored = TorrentMeta(target.torrentName, target.files.map { TorrentFile(it.index, it.path ?: it.name, it.name, it.size, it.isVideo, it.isSubtitle) })
            meta = stored
            torboxIndexed = target.torboxFiles
            val size = target.files.find { it.index == known }?.size ?: 0
            // An older release's row resumes where the title was last left, not where that release was.
            val started = carried(target.uri, stored, known)
            play(known, started.resumeRatio(known, runtimeSeconds(title?.runtime)), bitrateOf(size, started.durations[known] ?: 0.0))
            return@launch
        }
        val found = inspect(target) ?: return@launch
        val index = known ?: pickFile(found.files)
        if (index == null) {
            phase = Phase.IDLE
            choose = target to found
            return@launch
        }
        remember(target.uri, found, index)
        val size = found.files.find { it.index == index }?.size ?: 0
        val started = carried(target.uri, found, index)
        play(index, started.resumeRatio(index, runtimeSeconds(title?.runtime)), bitrateOf(size, started.durations[index] ?: 0.0))
    }

    /**
     * Resume on an addon's debrid link whose addon is gone — Torrentio with TorBox removed for plain
     * Torrentio: the link only asks that service again ("no active subscription"). The same release
     * (the info hash in the link) from peers instead, from the same spot; the dead link's row goes.
     */
    private suspend fun fromPeers(old: Item, hash: String) {
        notes.tryEmit("The addon behind that link was removed — streaming the same release from peers.")
        val name = old.torrentName ?: old.title
        val fresh = History.put(
            Item(
                uri = magnetFor(hash, name), title = name, at = System.currentTimeMillis(), imdb = old.imdb, kind = old.kind,
                poster = old.poster, backdrop = old.backdrop, titleName = old.titleName,
            ),
        )
        val found = inspect(fresh) ?: return
        if (found.files.none { it.isVideo }) return fail("This torrent holds no video.")
        val index = found.files.find { it.isVideo && it.name == name }?.index
            ?: pickFile(found.files, parseEpisode(name)?.let { episodeTag(it.season, it.episode) })
        if (index == null) {
            phase = Phase.IDLE
            choose = fresh to found
            return
        }
        remember(fresh.uri, found, index)
        val started = carried(fresh.uri, found, index)
        History.drop(old.uri, engine)
        val size = found.files.find { it.index == index }?.size ?: 0
        play(index, started.resumeRatio(index, runtimeSeconds(title?.runtime)), bitrateOf(size, started.durations[index] ?: 0.0))
    }

    /** From the "which file?" sheet. */
    fun pick(target: Item, found: TorrentMeta, index: Int) {
        choose = null
        source = uriOf(target.uri)
        item = target
        meta = found
        remember(target.uri, found, index)
        val started = carried(target.uri, found, index)
        val size = found.files.find { it.index == index }?.size ?: 0
        play(index, started.resumeRatio(index, runtimeSeconds(title?.runtime)), bitrateOf(size, started.durations[index] ?: 0.0))
    }

    /**
     * TorBox's link failed mid-film: the same file from Watchly's own engine, from where it got to.
     * False when it wasn't playing from TorBox — then the failure is the player's to report.
     */
    fun leaveTorBox(seconds: Double, note: String = "TorBox stopped — streaming from peers instead."): Boolean {
        if (via == null || phase != Phase.PLAYING) return false
        val current = item ?: return false
        if (seconds > 0) savePosition(seconds)
        engine.note("torbox: leaving at ${seconds.toInt()}s — $note")
        notes.tryEmit(note)
        val started = History.find(current.uri) ?: current
        val size = meta?.files?.find { it.index == playingIndex }?.size ?: 0
        play(playingIndex, started.resumeRatio(playingIndex), bitrateOf(size, started.durations[playingIndex] ?: 0.0), torbox = false)
        return true
    }

    /** [torbox] false goes straight to the swarm: TorBox already failed this file. */
    private fun play(index: Int, startRatio: Double, bitrate: Double, torbox: Boolean = true) {
        val uri = source ?: return
        // Cleared here, not on the engine thread: the player mounts this frame and must
        // not open the previous file's URL while engine.play() is still starting.
        engine.ready.value = null
        engine.progress.value = null
        playingIndex = index
        playId++
        phase = Phase.PLAYING
        via = null
        val ticket = playId
        val s = SettingsStore.value.value
        val file = meta?.files?.find { it.index == index }
        AppScope.launch {
            try {
                if (torbox && file != null && TorBox.on && magnetHash(uri) != null) {
                    askingTorBox = true
                    engine.note("torbox: asking for ${file.name}")
                    val link = try {
                        TorBox.link(uri, file.path, file.size)
                    } catch (e: Exception) {
                        engine.note("torbox: failed — ${e.message}; peers instead")
                        if (ticket == playId) notes.tryEmit("TorBox: ${e.message?.trimEnd('.') ?: "no link"} — streaming from peers instead.")
                        null
                    } finally {
                        if (ticket == playId) askingTorBox = false
                    }
                    if (ticket != playId || phase != Phase.PLAYING) return@launch
                    engine.note(if (link != null) "torbox: playing from ${link.substringBefore('?').take(80)}" else "torbox: not cached; peers instead")
                    if (link != null) {
                        // Whatever the swarm was streaming before (the last episode) goes.
                        withContext(Dispatchers.IO) { engine.stop() }
                        if (ticket != playId || phase != Phase.PLAYING) return@launch
                        via = "TorBox"
                        engine.ready.value = Ready(link, file.name, emptyList(), lanUrl = link)
                        return@launch
                    }
                }
                val at = if (torboxIndexed) swarmIndex(uri, index) else index
                if (ticket != playId || phase != Phase.PLAYING) return@launch
                withContext(Dispatchers.IO) { engine.play(uri, at, PlayOptions(s.prepareMb, startRatio, bitrate, s.cacheCapMb)) }
            } catch (e: Exception) {
                if (ticket == playId) fail(e.message ?: "Couldn't start that stream.")
            }
        }
    }

    val next: TorrentFile? get() = meta?.files?.let { nextEpisode(it, playingIndex) }
    val prev: TorrentFile? get() = meta?.files?.let { prevEpisode(it, playingIndex) }

    /** Same torrent, another file: no inspect, and it starts from the top. */
    fun playSibling(to: TorrentFile?) {
        val current = item ?: return
        to ?: return
        History.setPosition(current.uri, to.index, 0.0)
        item = History.find(current.uri) ?: current
        play(to.index, 0.0, bitrateOf(to.size, current.durations[to.index] ?: 0.0))
    }

    /** The Cinemeta episode a file in this pack is, for its name and still. */
    fun episodeOf(file: TorrentFile?): Episode? {
        val f = file ?: return null
        // A pack's folder or own name may be where the season is said: "Show Season 2/[Group] Show - 05.mkv".
        val folder = listOfNotNull(f.path.substringBeforeLast('/', ""), meta?.name).joinToString(" ")
        return episodeOfFile(title?.episodes ?: return null, f.name, folder)
    }

    /** The file of this torrent that is [ep]: the largest, as a pack's extras can carry its number too. */
    fun fileOf(ep: Episode): TorrentFile? = meta?.files?.filter { it.isVideo && episodeOf(it)?.id == ep.id }?.maxByOrNull { it.size }

    /**
     * The episode [file] is, for the player's heading and Up Next: by its name, else — one file, such as an
     * addon's link named "1080p" — the episode it was played as.
     */
    fun playingEpisode(file: TorrentFile?): Episode? {
        episodeOf(file)?.let { return it }
        if (file == null || meta?.files.orEmpty().size > 1) return null
        val at = item?.titleName?.let(::parseEpisode) ?: return null
        return title?.episodes?.find { it.season == at.season && it.episode == at.episode }
    }

    val playingFile: TorrentFile? get() = meta?.files?.find { it.index == playingIndex }

    fun savePosition(seconds: Double) {
        val at = item ?: return
        val duration = History.find(at.uri)?.durations?.get(playingIndex) ?: 0.0
        // Record continuous playback segments so skipping/scrubbing straight to the end never marks Watched.
        val covered = if (duration > 0.0) {
            val ep = if (at.kind == "movie") null else playingEp(at)
            WatchCoverage.record(at, ep, seconds, duration)
        } else 0.0
        // Nothing on disk to measure when it streams from a link.
        History.setPosition(at.uri, playingIndex, seconds, if (via != null || source == null) -1.0 else playheadRatio(engine.readRatio(), aheadSeconds, duration))
        markWatched(at, seconds, covered)
    }

    /** How far past the picture the player has read, as it last said. */
    var aheadSeconds = 0.0

    /** The resume point was measured in bytes, so the engine is already aimed better than the running time could. */
    fun startIsMeasured() = item?.let { History.find(it.uri)?.byteAts?.containsKey(playingIndex) } == true

    /** The episode the playing file is, by Cinemeta's list or its name; null for a film or a file that can't say. */
    private fun playingEp(at: Item): Ep? {
        if (at.kind == "movie") return null
        val name = playingFile?.name ?: return null
        // A link named only "1080p": the episode it was played as.
        return episodeOf(playingFile)?.let { Ep(it.season, it.episode) } ?: parseEpisode(name)
            ?: at.titleName?.takeIf { meta?.files.orEmpty().size <= 1 }?.let(::parseEpisode)
    }

    /** Closed part-way: Stremio keeps the spot, for a reinstall or another device. Finished goes as watched instead. */
    private fun pauseOnStremio() {
        val at = item ?: return
        if (marked == playId) return
        val now = History.find(at.uri) ?: return
        val of = now.durations[playingIndex]?.takeIf { it > 0 } ?: return
        val seconds = now.positions[playingIndex] ?: return
        val r = seconds / of
        if (r < 0.02 || r >= WATCHED_AT) return
        val ep = playingEp(at)
        if (at.kind != "movie" && ep == null) return
        Stremio.pause(at, ep, seconds, of)
    }

    /** The play that has gone to Stremio, so a film is marked once however often its position is saved. */
    private var marked = -1

    /** [WATCHED_AT] in is watched: the credits are not worth waiting for. */
    private fun markWatched(at: Item, seconds: Double, covered: Double = 0.0) {
        if (marked == playId) return
        val of = History.find(at.uri)?.durations?.get(playingIndex) ?: return
        // Require genuinely watched coverage >= WATCHED_AT (75%), preventing seek/skip false positives.
        if (of <= 0 || covered < WATCHED_AT) return
        marked = playId
        val ep = if (at.kind == "movie") null else playingEp(at) ?: return
        Stremio.watched(at, ep?.season, ep?.episode)
        WATCH_TRACKERS.forEach { it.watched(at, ep?.season, ep?.episode) }
    }

    fun saveDuration(seconds: Double) = item?.let { History.setDuration(it.uri, playingIndex, seconds) }

    fun saveSubs(subs: List<SavedSub>) = item?.let { History.setSubs(it.uri, playingIndex, subs) }

    fun savedSubs(): List<SavedSub> = item?.let { History.find(it.uri)?.subtitles?.get(playingIndex) }.orEmpty()

    fun startAt(): Double = item?.let { History.find(it.uri)?.positions?.get(playingIndex) } ?: 0.0

    fun exit() {
        fallbacks = emptyList()
        pauseOnStremio()
        WatchCoverage.resetSession()
        gen++
        phase = Phase.IDLE
        item = null
        meta = null
        source = null
        via = null
        askingTorBox = false
        AppScope.launch(Dispatchers.IO) { engine.stop() }
    }

    /** Back out of "Opening…" before the file list arrives. */
    fun cancel() {
        if (phase == Phase.INSPECTING) exit()
    }
}

/**
 * The releases found for one title ([imdb]) and episode ([episodeId], null for a film), as the player's Sources panel
 * offers them.
 */
data class SourceList(val imdb: String?, val episodeId: String?, val hits: List<Hit>)
