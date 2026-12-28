package com.torrentviewer.core

/*
 * What Play streams: the viewer's preferred streaming resolution (Settings → Playback), apart from the download one.
 * Pure, tested on the JVM.
 */

/** The streaming resolutions offered: "" is Auto. The full common ladder, so low-data choices are there too (the owner's ask). */
val STREAM_QUALITIES = listOf("", "4K", "1080p", "720p", "480p", "360p", "240p", "144p")

/** A resolution's height: "4K" and "2160p" 2160, "720p" 720; null for one not known ("SD", "CAM", none). */
fun resolutionOf(quality: String?): Int? = when {
    quality == null -> null
    quality.equals("4K", ignoreCase = true) || quality.equals("UHD", ignoreCase = true) -> 2160
    else -> Regex("""^(\d{3,4})p$""", RegexOption.IGNORE_CASE).matchEntire(quality.trim())?.groupValues?.get(1)?.toIntOrNull()
}

/** The resolution Play aims for: the one chosen, or for Auto ("") 1080p on Wi-Fi and 720p on mobile data, as YouTube does. */
fun streamTarget(wanted: String, onMobileData: Boolean): String = wanted.ifEmpty { if (onMobileData) "720p" else "1080p" }

/** Seeds enough to stream or download at a good clip: a torrent this healthy may be chosen over a heavier direct link. */
const val FAST_SEEDS = 30

/**
 * [hits] in the order Play tries them for [target] ([streamTarget]). Links lead, but a torrent with a strong swarm
 * (at least [FAST_SEEDS] seeds and a known size) competes with the links instead of waiting behind them: among those,
 * the aimed resolution first (nearest below it, then above), then the lighter file — so a light, high-seed torrent can
 * be picked over a heavier direct link, while a weak or sizeless torrent still falls behind every link.
 */
fun streamOrder(hits: List<Hit>, target: String): List<Hit> {
    val aim = resolutionOf(target)
    fun tier(h: Hit): Int {
        val r = resolutionOf(h.quality)
        return when {
            aim == null || r == null -> 3 * 10_000
            r == aim -> 0
            r < aim -> 10_000 + (aim - r)
            else -> 2 * 10_000 + (r - aim)
        }
    }
    // A link, or a torrent healthy enough to stream, is in the front group; a weak or sizeless torrent is behind them.
    fun front(h: Hit) = if (h.direct || (h.seeders >= FAST_SEEDS && h.size > 0)) 0 else 1
    // Lighter first (less to wait on); a sizeless entry sinks to the back of its group.
    fun weight(h: Hit) = if (h.size > 0) h.size else Long.MAX_VALUE
    return hits.sortedWith(
        compareBy<Hit> { front(it) }.thenBy { tier(it) }.thenBy { weight(it) }.thenByDescending { it.seeders },
    )
}

/** What to tell the viewer when Play couldn't find [target] and plays [playing]'s resolution instead; null when it's a match. */
fun streamNote(playing: Hit?, target: String): String? {
    val aim = resolutionOf(target) ?: return null
    val got = playing?.quality ?: return null
    return if (resolutionOf(got) == aim) null else "No $target source — playing $got"
}

/** The resolutions among [hits], highest first, one label each ("4K" and "2160p" alike), for the player's Sources panel to filter by. */
fun sourceResolutions(hits: List<Hit>): List<String> =
    hits.mapNotNull { h -> h.quality?.takeIf { resolutionOf(it) != null } }.distinctBy { resolutionOf(it) }.sortedByDescending { resolutionOf(it) }

/**
 * [hits] as the player's Sources panel lists them, at [quality] only when one is chosen (null or "": every one):
 * links before torrents (the owner's rule), then the higher resolution, then a link's lighter file (less to wait on;
 * an unknown size after) or a torrent's bigger swarm. Another app's links are left out: the player can't play them.
 */
fun sourceOrder(hits: List<Hit>, quality: String?, preferUri: String? = null): List<Hit> {
    val want = quality?.takeIf { it.isNotEmpty() }?.let(::resolutionOf)
    // Download-only links can't play, so they never belong in the player's list.
    val ordered = hits.filter { !it.external && !downloadOnly(it) && (want == null || resolutionOf(it.quality) == want) }.sortedWith(
        compareByDescending<Hit> { it.direct }
            .thenByDescending { resolutionOf(it.quality) ?: 0 }
            .thenBy { if (it.direct && it.size <= 0) 1 else 0 }
            .thenBy { if (it.direct) it.size else -it.seeders.toLong() },
    )
    // One of each file (the owner's rule for the player's own list): links of the same resolution and the same size (same
    // MB) are the same file from another mirror — keep the actively playing mirror if one of them matches preferUri,
    // otherwise keep the best by the order above.
    fun dedupKey(h: Hit) = if (h.direct && h.size >= 50L * 1024 * 1024) "${resolutionOf(h.quality)}:${h.size / (1024L * 1024L)}" else "id:${h.id}"
    return if (preferUri.isNullOrBlank()) {
        ordered.distinctBy(::dedupKey)
    } else {
        val chosen = ordered.groupBy(::dedupKey).values.map { group ->
            group.firstOrNull { it.uri == preferUri } ?: group.first()
        }.map { it.uri }.toHashSet()
        ordered.filter { it.uri in chosen }.distinctBy(::dedupKey)
    }
}

/** A source that says it can only be downloaded: "[10Gbps Download Only]", "Direct Download". */
private val DOWNLOAD_ONLY = Regex("""(?i)download[\s._-]*only|direct[\s._-]*download""")

/** Whether [hit] is for saving, not playing: its row opens the download sheet rather than the player (the owner's choice). */
fun downloadOnly(hit: Hit): Boolean = DOWNLOAD_ONLY.containsMatchIn(hit.name)

/** Sizes within this share of each other are taken for one file, as sites state them ("1.4GB", "1.40 GB", "1433 MB"). */
private const val SAME_SIZE = 0.006

/** Whether two links are one file ([foldCopies]): both direct, one resolution, 50 MB or more, sizes within [SAME_SIZE]. */
fun sameFile(a: Hit, b: Hit): Boolean = a.direct && b.direct && a.quality == b.quality &&
    a.size >= 50L * 1024 * 1024 && b.size >= 50L * 1024 * 1024 && kotlin.math.abs(a.size - b.size) <= a.size * SAME_SIZE

/**
 * One row per file (the owner's choice): direct links of the same resolution and, within [SAME_SIZE], the same size are
 * one file served by several sites, servers or addons (HDHub's 1.40 GB four times, CineStream's 514.73 MB three times).
 * Each group in the order its first copy came, as (the copy shown, every copy); the copy shown is the one [rank] puts
 * highest (a trusted site), else the first. Torrents (each its own swarm), links of no size or under 50 MB are their own.
 */
fun foldCopies(hits: List<Hit>, rank: (Hit) -> Int = { 0 }): List<Pair<Hit, List<Hit>>> {
    val groups = mutableListOf<MutableList<Hit>>()
    for (h in hits) {
        val into = groups.firstOrNull { g -> g.first().addon.trim().equals(h.addon.trim(), ignoreCase = true) && sameFile(g.first(), h) }
        if (into != null) into += h else groups += mutableListOf(h)
    }
    return groups.map { g -> (g.maxByOrNull { rank(it) }?.takeIf { rank(it) > rank(g.first()) } ?: g.first()) to g.toList() }
}

/**
 * The order the "Download file" sheet falls through when a link fails (the owner's ask): the [picked] release first,
 * then its copies — the same file from other mirrors — then the rest at the same resolution, lightest first, and only
 * then up the resolution chain (720p's other copies before any 1080p; a lower resolution last). Torrents are left out:
 * this sheet is for direct links. [picked] always leads, whether or not it is in [others]. Sizeless entries sink within
 * their tier.
 */
fun downloadFallbackOrder(picked: Hit, others: List<Hit>): List<Hit> {
    val pool = (listOf(picked) + others).filter { it.direct }.distinctBy { it.uri }
    val base = resolutionOf(picked.quality)
    // −1 the pick and its copies; 0 the same resolution; then up the chain; a lower resolution, then unknown, last.
    fun tier(h: Hit): Int {
        if (h.uri == picked.uri || sameFile(picked, h)) return -1
        val r = resolutionOf(h.quality)
        return when {
            base == null || r == null -> 100_000
            r == base -> 0
            r > base -> 10_000 + (r - base)
            else -> 20_000 + (base - r)
        }
    }
    fun weight(h: Hit) = if (h.size > 0) h.size else Long.MAX_VALUE
    return pool.sortedWith(
        compareBy<Hit> { if (it.uri == picked.uri) 0 else 1 }.thenBy { tier(it) }.thenBy { weight(it) },
    )
}

/** Tube's resolutions (Settings → Playback): "" is Auto, YouTube's own adaptive stream. */
val TUBE_QUALITIES = listOf("", "4K", "1080p", "720p", "480p", "360p", "240p", "144p")

/**
 * Which of [heights] (a video's offered resolutions) Tube opens at for [wanted] ("720p"): that one, else the nearest below
 * (it plays sooner), else the nearest above; null for Auto or nothing offered.
 */
fun tubeHeight(heights: List<Int>, wanted: String): Int? {
    val w = resolutionOf(wanted) ?: return null
    val known = heights.filter { it > 0 }.distinct()
    return known.filter { it == w }.firstOrNull() ?: known.filter { it < w }.maxOrNull() ?: known.filter { it > w }.minOrNull()
}
