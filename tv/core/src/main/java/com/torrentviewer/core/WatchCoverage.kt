package com.torrentviewer.core

/**
 * Tracks genuine continuous playback coverage across 100 equal segments (1% each) so scrubbing/skipping straight to
 * the end cannot falsely mark an episode or movie as Watched. Once [WATCHED_AT] (75%) of the segments have actually
 * been played, the item qualifies as watched.
 *
 * Also remembers locally matched external episodes and the most recently downloaded episode per show so a series
 * can show both where you left off watching and what you downloaded last.
 */
object WatchCoverage {
    private const val BUCKETS = 100
    private const val MAX_CONTINUOUS_DELTA_SEC = 15.0

    private var activeKey: String? = null
    private var lastSeconds: Double = -1.0
    private var buckets: BooleanArray = BooleanArray(BUCKETS)

    /** Stable storage key for a film/episode (preferring IMDb + S/E so stream and local copies share coverage). */
    fun keyOf(item: Item, ep: Ep?): String {
        val imdb = item.imdb?.takeIf { it.isNotBlank() }
        return when {
            imdb != null && ep != null -> "watchcov:$imdb:${ep.season}:${ep.episode}"
            imdb != null -> "watchcov:$imdb:movie"
            else -> "watchcov:uri:${item.uri.hashCode()}"
        }
    }

    private fun load(key: String): BooleanArray {
        val raw = Kv.get(key) ?: return BooleanArray(BUCKETS)
        val out = BooleanArray(BUCKETS)
        val n = minOf(raw.length, BUCKETS)
        for (i in 0 until n) out[i] = raw[i] == '1'
        return out
    }

    private fun save(key: String, arr: BooleanArray) {
        val sb = StringBuilder(BUCKETS)
        for (i in 0 until BUCKETS) sb.append(if (arr[i]) '1' else '0')
        Kv.set(key, sb.toString())
    }

    /** Record a playback position sample. Only smooth forward movement fills intermediate buckets; jumps fill 1 bucket. */
    fun record(item: Item, ep: Ep?, seconds: Double, duration: Double): Double {
        if (duration <= 0.0 || seconds < 0.0) return 0.0
        val key = keyOf(item, ep)
        if (key != activeKey) {
            activeKey = key
            lastSeconds = -1.0
            buckets = load(key)
        }
        val cur = ((seconds / duration) * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
        val delta = seconds - lastSeconds
        if (lastSeconds >= 0.0 && delta >= 0.0 && delta <= MAX_CONTINUOUS_DELTA_SEC) {
            val prev = ((lastSeconds / duration) * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
            for (i in prev..cur) buckets[i] = true
        } else {
            // Seek or skip: only credit the single bucket currently playing.
            buckets[cur] = true
        }
        lastSeconds = seconds
        save(key, buckets)
        WatchSync.schedulePush(debounceMs = 15_000L)
        return fraction(buckets)
    }

    fun resetSession() {
        activeKey = null
        lastSeconds = -1.0
    }

    fun coverage(key: String): Double = fraction(load(key))

    private fun fraction(arr: BooleanArray): Double {
        var count = 0
        for (b in arr) if (b) count++
        return count.toDouble() / BUCKETS.toDouble()
    }

    /** Parsed metadata from an external video filename such as `Tulsa.King.S02E03.1080p.mkv`. */
    data class ParsedVideo(val query: String, val year: String?, val ep: Ep?)

    private val EXT_RE = Regex("""\.[a-zA-Z0-9]{2,5}$""")
    private val SE_RE = Regex("""(?i)\bS(\d{1,2})[\s._-]*E(\d{1,3})\b|\b(\d{1,2})x(\d{1,3})\b""")
    private val YEAR_RE = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val JUNK_RE = Regex("""(?i)\b(2160p|1080p|720p|480p|4k|uhd|hdr10?|dv|web[\s._-]?dl|webrip|bluray|brrip|hdtv|remux|x264|x265|hevc|avc|aac|ac3|eac3|dts|atmos|10bit|8bit|proper|repack|multi|dubbed|subbed|subs|dual|extended|unrated|rarbg|yts|yify|amzn|nf|hmax|dsnp|atvp)\b.*$""")

    fun parseVideoName(rawName: String): ParsedVideo {
        val noExt = rawName.replace(EXT_RE, "").trim()
        val seMatch = SE_RE.find(noExt)
        val ep = seMatch?.let { m ->
            val s = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull()
            val e = (m.groupValues[2].ifEmpty { m.groupValues[4] }).toIntOrNull()
            if (s != null && e != null) Ep(s, e) else null
        } ?: parseEpisode(noExt)

        // Cut at the season/episode marker first if present so release tags after it don't pollute the search title.
        var head = if (seMatch != null && seMatch.range.first > 0) noExt.substring(0, seMatch.range.first) else noExt
        head = head.replace(JUNK_RE, "")
        val year = YEAR_RE.find(head)?.groupValues?.get(1)
        if (year != null) head = head.replace(year, "")
        val cleaned = head
            .replace(Regex("""[._()\[\]{}]+"""), " ")
            .replace(Regex("""\s*-\s*$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return ParsedVideo(query = cleaned.ifEmpty { noExt }, year = year, ep = ep)
    }

    /** Remember the latest downloaded or externally opened episode for a show (e.g. `Tulsa King` -> `S02E03`). */
    fun recordExternalEpisode(imdb: String, ep: Ep) {
        if (imdb.isBlank()) return
        val key = "exteps:$imdb"
        val current = Kv.get(key)?.split(',')?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()
        current.add("${ep.season}:${ep.episode}")
        Kv.set(key, current.joinToString(","))
        recordLastDownloaded(imdb, ep)
    }

    fun externalEpisodes(imdb: String): Set<Ep> {
        if (imdb.isBlank()) return emptySet()
        return Kv.get("exteps:$imdb")
            ?.split(',')
            ?.mapNotNull { part ->
                val p = part.split(':')
                if (p.size == 2) {
                    val s = p[0].toIntOrNull()
                    val e = p[1].toIntOrNull()
                    if (s != null && e != null) Ep(s, e) else null
                } else null
            }
            ?.toSet()
            ?: emptySet()
    }

    fun recordLastDownloaded(imdb: String, ep: Ep) {
        if (imdb.isBlank()) return
        val prev = lastDownloaded(imdb)
        // Advance forward if newer season/episode, or set if none recorded yet.
        if (prev == null || ep.season > prev.season || (ep.season == prev.season && ep.episode >= prev.episode)) {
            Kv.set("lastdl:$imdb", "${ep.season}:${ep.episode}")
        }
    }

    fun lastDownloaded(imdb: String): Ep? {
        if (imdb.isBlank()) return null
        val parts = Kv.get("lastdl:$imdb")?.split(':') ?: return null
        if (parts.size != 2) return null
        val s = parts[0].toIntOrNull() ?: return null
        val e = parts[1].toIntOrNull() ?: return null
        return Ep(s, e)
    }

    /** Episodes manually marked as watched via the eye icon on episode cards. */
    fun manualWatchedEpisodes(imdb: String): Set<Ep> {
        if (imdb.isBlank()) return emptySet()
        return Kv.get("manual_watched:$imdb")
            ?.split(',')
            ?.mapNotNull { part ->
                val p = part.split(':')
                if (p.size == 2) {
                    val s = p[0].toIntOrNull()
                    val e = p[1].toIntOrNull()
                    if (s != null && e != null) Ep(s, e) else null
                } else null
            }
            ?.toSet()
            ?: emptySet()
    }

    fun isManuallyWatched(imdb: String, ep: Ep): Boolean = ep in manualWatchedEpisodes(imdb)

    fun setManualWatched(imdb: String, ep: Ep, watched: Boolean) {
        if (imdb.isBlank()) return
        val key = "manual_watched:$imdb"
        val current = Kv.get(key)?.split(',')?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()
        val token = "${ep.season}:${ep.episode}"
        if (watched) current.add(token) else current.remove(token)
        Kv.set(key, current.joinToString(","))
        WatchSync.schedulePush(debounceMs = 2_500L)
    }

    /** Toggles manual watched state for [ep] and returns the new state. */
    fun toggleManualWatched(imdb: String, ep: Ep): Boolean {
        val next = !isManuallyWatched(imdb, ep)
        setManualWatched(imdb, ep, next)
        return next
    }

    /**
     * For TV shows: marks [target] and every prior episode across earlier seasons and the current season as watched.
     * If [target] is already manually marked watched, removes [target] and all prior manual marks together.
     * Specials (season 0) are untouched unless [target] itself is a special.
     * Returns (nowWatched, affectedCount).
     */
    fun toggleManualWatchedThrough(imdb: String, target: Ep, allEpisodes: Collection<Ep>): Pair<Boolean, Int> {
        if (imdb.isBlank()) return false to 0
        val key = "manual_watched:$imdb"
        val current = Kv.get(key)?.split(',')?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()
        val targetToken = "${target.season}:${target.episode}"
        val nextWatched = targetToken !in current
        val affected = allEpisodes.filter { ep ->
            if (target.season > 0) {
                ep.season in 1..target.season && (ep.season < target.season || ep.episode <= target.episode)
            } else {
                ep.season == 0 && ep.episode <= target.episode
            }
        }.toMutableSet().apply { add(target) }
        for (ep in affected) {
            val tok = "${ep.season}:${ep.episode}"
            if (nextWatched) current.add(tok) else current.remove(tok)
        }
        Kv.set(key, current.joinToString(","))
        WatchSync.schedulePush(debounceMs = 2_500L)
        return nextWatched to affected.size
    }
}
