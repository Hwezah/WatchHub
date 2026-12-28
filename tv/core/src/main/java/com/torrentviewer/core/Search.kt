package com.torrentviewer.core

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import kotlin.math.roundToLong

/* ---------------------------------------------------------------- titles */

private val SCAFFOLD = Regex(
    """\b(?:19\d{2}|20\d{2}|s\d{1,2}e\d{1,2}|season|complete|\d{3,4}p|2160p|4k|bluray|brrip|bdrip|web[ -]?dl|webrip|hdtv|dvdrip|x26[45]|h ?26[45]|hevc|aac|ac3|dts)\b""",
    RegexOption.IGNORE_CASE,
)

/** "The.Matrix.1999.1080p.BluRay.x264-GRP" → "The Matrix": from the year or first quality tag on is scaffolding. */
fun searchableName(name: String): String = name
    .replace(Regex("""\.[a-z0-9]{2,4}$""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""\[[^\]]*]"""), " ")
    .replace(Regex("[._]+"), " ")
    .split(SCAFFOLD)[0]
    .replace(Regex("""[(\[{].*$"""), "")
    .replace(Regex("""\s+"""), " ")
    .trim()

fun yearOf(name: String): String? = Regex("""\b(19\d{2}|20\d{2})\b""").find(name)?.groupValues?.get(1)

fun isSeries(name: String) =
    Regex("""\bs\d{1,2}\s?e\d{1,2}\b|\b\d{1,2}x\d{2}\b|\bseason\b|\bcomplete series\b""", RegexOption.IGNORE_CASE).containsMatchIn(name)

private fun safeDecode(s: String) = runCatching { URLDecoder.decode(s.replace("%(?![0-9a-fA-F]{2})".toRegex(), "%25"), "UTF-8") }.getOrDefault(s)

/** A label for a magnet, torrent URL or local path before anything else is known. */
fun titleOf(uri: String): String {
    Regex("[?&]dn=([^&]*)").find(uri)?.groupValues?.get(1)?.let { return safeDecode(it.replace('+', ' ')) }
    Regex("btih:([a-z0-9]+)", RegexOption.IGNORE_CASE).find(uri)?.groupValues?.get(1)?.let { return it.take(16) }
    val file = uri.split('/', '\\').last().substringBefore('?')
    return if (file.isNotEmpty()) safeDecode(file) else uri
}

/** Stable hue for a name, so a card keeps its colour between launches. */
fun hueOf(name: String): Int = name.fold(0) { h, c -> (h * 31 + c.code) % 360 }

/* ---------------------------------------------------------------- magnet */

val PUBLIC_TRACKERS = listOf(
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://tracker.openbittorrent.com:6969/announce",
    "udp://explodie.org:6969/announce",
    "wss://tracker.openwebtorrent.com",
)

/** Bare magnets discover peers through DHT alone; trackers give them somewhere to ask at once. */
fun withTrackers(uri: String, trackers: List<String> = PUBLIC_TRACKERS): String {
    if (!uri.lowercase().startsWith("magnet:")) return uri
    val have = Regex("[?&]tr=([^&]+)").findAll(uri).map { safeDecode(it.groupValues[1]) }.toSet()
    val missing = trackers.filter { it !in have }
    return uri + missing.joinToString("") { "&tr=${java.net.URLEncoder.encode(it, "UTF-8")}" }
}

fun isTorrentSource(url: String): Boolean {
    val lower = url.lowercase()
    if (lower.startsWith("magnet:") || lower.startsWith("content://")) return true
    return Regex("^(file|https?):").containsMatchIn(lower) && lower.substringBefore('?').endsWith(".torrent")
}

fun magnetFor(hash: String, name: String) =
    withTrackers("magnet:?xt=urn:btih:$hash&dn=${java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")}")

/**
 * The exact media size of a byte-range HLS playlist, read straight from the text: each segment carries its length in
 * an `#EXT-X-BYTERANGE:<length>[@<offset>]` tag, and the init map in an `#EXT-X-MAP:...BYTERANGE="<length>[@<offset>]"`,
 * so the sizes are already there — no per-segment HEAD needed, which is what the browser otherwise falls back to and
 * which byte-range streams don't answer usefully (every segment is one sub-range of a single big file). Null when the
 * playlist has no byte-range tag at all (an ordinary playlist, sized by a segment HEAD instead).
 */
fun hlsByteRangeTotal(playlist: String): Long? {
    val seg = Regex("""#EXT-X-BYTERANGE:(\d+)""", RegexOption.IGNORE_CASE)
    val map = Regex("""#EXT-X-MAP:[^\r\n]*BYTERANGE="?(\d+)""", RegexOption.IGNORE_CASE)
    var total = 0L
    var any = false
    playlist.lineSequence().forEach { raw ->
        val line = raw.trim()
        seg.find(line)?.let { total += it.groupValues[1].toLong(); any = true }
        map.find(line)?.let { total += it.groupValues[1].toLong(); any = true }
    }
    return if (any) total else null
}

/* -------------------------------------------------------------- episodes */

data class Ep(val season: Int, val episode: Int)

fun episodeTag(season: Int, episode: Int) = "S%02dE%02d".format(season, episode)

/**
 * What picks a file in a pack: the tag, plus the number counted through the
 * show when that differs ("S02E05#29") — see [pickFile].
 */
fun pickTag(season: Int, episode: Int, absolute: Int?) =
    if (absolute != null && absolute != episode) "${episodeTag(season, episode)}#$absolute" else episodeTag(season, episode)

/** Which episode a file name belongs to, or null. Up to four digits: long-running anime is released as S01E1071. */
fun parseEpisode(name: String): Ep? {
    val found = SXE.find(name) ?: NXN.find(name)
    return found?.let { Ep(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
}

// Compiled once: these run per release, hundreds of times a search, and a compile each
// time held the TV's main thread past the five-second ANR.
// "S01E02v2" is a fixed re-release of the same episode: its version mark doesn't hide the S/E.
private val SXE = Regex("""\bs(\d{1,2})[ ._-]*e(\d{1,4})(?:v\d)?\b""", RegexOption.IGNORE_CASE)
private val NXN = Regex("""\b(\d{1,2})x(\d{1,2})\b""", RegexOption.IGNORE_CASE)
private val ABSOLUTE = listOf(
    Regex("""(?:^|[\s_\])])-[\s_]*(\d{1,4})(?:v\d)?(?=[\s_.\[(]|$)""", RegexOption.IGNORE_CASE),
    Regex("""\b(?:episode|ep|e)[ ._-]?(\d{1,4})(?:v\d)?\b""", RegexOption.IGNORE_CASE),
    Regex("""(?:^|[\s_])\[(\d{1,4})(?:v\d)?]"""), // "Jujutsu Kaisen S2 [29]"
    // "[yibis]_One_Piece_588_[720p]": a bare number right before the tags (not "Season 12 [1080p]").
    Regex("""(?<!season[\s_]{0,3})[\s_](\d{2,4})(?:v\d)?[\s_]*(?=[\[(]|$)""", RegexOption.IGNORE_CASE),
)
private const val SPAN_MARK = """(?:s\d{1,2}[ ._-]*e|ep?)?"""
private val SPAN = Regex("""(?<![\w.])$SPAN_MARK(\d{1,4})\s*[-~–]\s*$SPAN_MARK(\d{1,4})(?![\w.])""", RegexOption.IGNORE_CASE)
private val SEASON_RANGES = listOf(
    Regex("""\bs(\d{1,2})\s*[-–]\s*s?(\d{1,2})\b""", RegexOption.IGNORE_CASE),
    Regex("""\bseasons?[ ._-]*(\d{1,2})\s*[-–]\s*s?(\d{1,2})\b""", RegexOption.IGNORE_CASE),
)
private val SEASON_ONES = listOf(
    Regex("""\bs(\d{1,2})(?=e\d{1,4}(?:v\d)?\b|\b)""", RegexOption.IGNORE_CASE),
    Regex("""\bseasons?[ ._-]*(\d{1,2})\b""", RegexOption.IGNORE_CASE),
)

/**
 * The episode number of a release that names no season — how anime is released:
 * "[SubsPlease] One Piece - 1071 (1080p)", "One Piece E1071", "Naruto Shippuden Episode 145".
 * Usually counted straight through the show; see [absoluteNumber].
 */
fun parseAbsolute(name: String): Int? {
    if (parseEpisode(name) != null) return null
    val m = ABSOLUTE.firstNotNullOfOrNull { it.find(name) } ?: return null
    return m.groupValues[1].toInt().takeIf { it in 1..1899 }
}

/** "Show (01-24) [Batch]", "Show EP1144-EP1155", "Show S01E1144-E1155": the episodes a batch claims. */
fun episodeSpan(name: String): IntRange? {
    val m = SPAN.find(name) ?: return null
    val from = m.groupValues[1].toInt()
    val to = m.groupValues[2].toInt()
    return if (from < to && to < 1900) from..to else null
}

/**
 * Does a batch hold this episode? Null when it is no batch. Without a season label the
 * span counts through the show; "S01E1144-E1155" is either that season's or, as season 1
 * of a show listed in arcs, the running number.
 */
fun spanHolds(name: String, season: Int, episode: Int, absolute: Int?): Boolean? {
    val span = episodeSpan(name) ?: return null
    val claims = seasonsIn(name)
    if (claims.isEmpty()) return (absolute ?: episode) in span
    return season in claims && episode in span || 1 in claims && absolute != null && absolute in span
}

/**
 * Is [name] episode [episode] of [season] ([absolute] counting through the show)?
 * Null when it names no single episode. [folder] is where season labels may live instead.
 */
fun namesEpisode(name: String, season: Int, episode: Int, absolute: Int?, folder: String = ""): Boolean? {
    parseEpisode(name)?.let { return it.season == season && it.episode == episode || it.season == 1 && it.episode == absolute }
    val n = parseAbsolute(name) ?: return null
    // "- 29" is the 29th of the show. A season label decides which season:
    // "Season 2 - 05" is the fifth of season 2, "S2 [29]" the 29th overall.
    val claims = seasonsIn("$folder $name")
    return if (claims.isEmpty()) n == (absolute ?: episode) else season in claims && (n == episode || n == absolute)
}

/** Which seasons a release name claims; ranges first, then single tokens. */
fun seasonsIn(name: String): List<Int> {
    val out = sortedSetOf<Int>()
    for (r in SEASON_RANGES) for (m in r.findAll(name)) {
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toInt()
        for (i in minOf(a, b)..maxOf(a, b)) out.add(i)
    }
    if (out.isNotEmpty()) return out.toList()
    // The bare token allows no separator, so "Ocean's 8" is not season 8.
    for (r in SEASON_ONES) for (m in r.findAll(name)) out.add(m.groupValues[1].toInt())
    return out.toList()
}

/** The one season a name says by a token of its own: "Show S2 - 05" is season 2, not seasons 2 to 5. Null for none, or several. */
fun seasonSaid(name: String): Int? = SEASON_ONES.flatMap { r -> r.findAll(name).map { it.groupValues[1].toInt() }.toList() }.distinct().singleOrNull()

enum class Scope(val label: String) { EPISODE("Episode"), SEASON("Season pack"), COMPLETE("Complete series") }

fun scopeOf(name: String): Scope {
    val i = RegexOption.IGNORE_CASE
    if (Regex("""\bs\d{1,2}\s?e\d{1,2}\s*[-–]\s*e?\d{1,2}\b""", i).containsMatchIn(name)) return Scope.SEASON
    if (Regex("""\bs\d{1,2}\s?e\d{1,4}(?:v\d)?\b|\b\d{1,2}x\d{2}\b""", i).containsMatchIn(name)) return Scope.EPISODE
    // "Show S2 [29]", "Show Season 2 - 05": one anime episode, not the season pack its label suggests.
    if (parseAbsolute(name) != null) return Scope.EPISODE
    if (Regex("""\bseasons?\s*\d{1,2}\s*[-–]\s*\d{1,2}\b|\ball seasons\b|\bcomplete series\b""", i).containsMatchIn(name)) return Scope.COMPLETE
    Regex("""\bs(\d{1,2})\s*[-–]\s*s?(\d{1,2})\b""", i).find(name)?.let {
        if (it.groupValues[1].toInt() != it.groupValues[2].toInt()) return Scope.COMPLETE
    }
    if (Regex("""\bs\d{1,2}\b|\bseason\s*\d{1,2}\b""", i).containsMatchIn(name)) return Scope.SEASON
    return Scope.EPISODE
}

/* ------------------------------------------------------------------ hits */

/** One stream an addon offered: a torrent, or a link that plays as it is. */
data class Hit(
    /** The info hash for a torrent, so two addons' copies are one row; else the link. */
    val id: String,
    val name: String,
    /** A magnet, or the http(s) link itself — a debrid service's, or the viewer's own server's. */
    val uri: String,
    val seeders: Int,
    val leechers: Int,
    val size: Long,
    val quality: String?,
    val kind: String,
    val scope: Scope,
    val imdb: String?,
    /** An addon's size is the one file it found, even inside a pack. */
    val perFileSize: Boolean = false,
    /** The addon it came from, by name. */
    val addon: String = "",
    /** Not ours to play: a YouTube video or a page the addon sends to another app. */
    val external: Boolean = false,
    /** What the link's server wants with every request (an addon's `proxyHeaders`). */
    val headers: Map<String, String> = emptyMap(),
    /** The file the addon meant, by the torrent's own numbering — for when names can't say. */
    val fileIdx: Int? = null,
    /** The manifest link of the addon it came from: a debrid link only plays while that addon (and its key) is still added. */
    val addonUrl: String = "",
    /** The release's own name: a season pack's, where [name] is the one file in it the addon meant. */
    val release: String = name,
    /** The stream's MIME type when its link can't say (a CloudStream HLS link with no .m3u8); null to guess. */
    val mime: String? = null,
) {
    /** Plays straight from its link: no swarm, no seeders to count. */
    val direct get() = !external && isDirectLink(uri)
}

/** The info hash a debrid link names in its path (Torrentio's ".../resolve/torbox/<key>/<hash>/..."), if any. */
fun linkHash(link: String): String? =
    link.substringBefore('?').split('/').firstOrNull { Regex("^[0-9a-fA-F]{40}$").matches(it) }?.lowercase()

/** A video served over http(s), as opposed to a magnet, a .torrent or a path. */
fun isDirectLink(uri: String) = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(uri) && !isTorrentSource(uri)

private val HASH = Regex("^[0-9a-fA-F]{40}$")

// Compiled once: run on every release name. Word edges are letters and digits only, so "4KHDHub" (a site's
// name) isn't 4K and "1080p" in "h264.1080p" is still found.
private val Q4K = Regex("""(?<![a-z0-9])(2160p|4k|uhd)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q1440 = Regex("""(?<![a-z0-9])(1440p|2k)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q1080 = Regex("""(?<![a-z0-9])1080[pi](?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q720 = Regex("""(?<![a-z0-9])720p(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q480 = Regex("""(?<![a-z0-9])(480p|540p|576p)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q360 = Regex("""(?<![a-z0-9])360p(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val Q240 = Regex("""(?<![a-z0-9])(240p|144p)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val QCAM = Regex("""(?<![a-z0-9])(cam|camrip|hdcam|hdts|telesync|telecine|hdtc)(?![a-z0-9])""", RegexOption.IGNORE_CASE)

/**
 * A release's resolution from its name: the best one it states (a name listing "2160p" and "1080p" is the 4K),
 * and CAM for a cinema recording whatever its pixels. Null when it says none.
 */
fun quality(name: String): String? = when {
    QCAM.containsMatchIn(name) -> "CAM"
    Q4K.containsMatchIn(name) -> "4K"
    Q1440.containsMatchIn(name) -> "1440p"
    Q1080.containsMatchIn(name) -> "1080p"
    Q720.containsMatchIn(name) -> "720p"
    Q480.containsMatchIn(name) -> "480p"
    Q360.containsMatchIn(name) -> "360p"
    Q240.containsMatchIn(name) -> "240p"
    else -> null
}

// The feature tags a release names beyond its resolution. Word edges are letters and digits only, so "dv" catches
// " DV " and ".DV." but not "DVDRip", and "HDR" in "HDR10+" is read as HDR10+, not plain HDR.
private val T_DV = Regex("""(?<![a-z0-9])(dolby.?vision|dovi|dv)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val T_HDR10P = Regex("""(?<![a-z0-9])(hdr10\+|hdr10plus)""", RegexOption.IGNORE_CASE)
private val T_HDR = Regex("""(?<![a-z0-9])hdr(?:10)?(?![a-z0-9+])""", RegexOption.IGNORE_CASE)
private val T_HEVC = Regex("""(?<![a-z0-9])(hevc|x265|h\.?265)(?![a-z0-9])""", RegexOption.IGNORE_CASE)

/**
 * The extra quality features a release's name states, beyond its resolution ([quality]): Dolby Vision, then HDR10+
 * or plain HDR, then HEVC — in that display order, each at most once. Empty when it names none, so a row can show
 * "DV · HEVC" without repeating the resolution the pills already sort by.
 */
fun streamTags(name: String): List<String> {
    val out = ArrayList<String>(3)
    if (T_DV.containsMatchIn(name)) out += "DV"
    when {
        T_HDR10P.containsMatchIn(name) -> out += "HDR10+"
        T_HDR.containsMatchIn(name) -> out += "HDR"
    }
    if (T_HEVC.containsMatchIn(name)) out += "HEVC"
    return out
}

// The fuller "community" chip set, beyond the DV/HDR/HEVC tags above: codec, audio and source, each bounded by word
// edges so a token inside a word (the "web" in "webserver") isn't matched.
private val C_AV1 = Regex("""(?<![a-z0-9])av1(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val C_X264 = Regex("""(?<![a-z0-9])(x264|h\.?264|avc)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
// Audio codecs: only a leading word edge — channel digits often follow ("DDP5.1", "TrueHD.7.1", "DTS-HD"), so no
// trailing guard, which would otherwise reject them.
private val A_ATMOS = Regex("""(?<![a-z0-9])atmos""", RegexOption.IGNORE_CASE)
private val A_TRUEHD = Regex("""(?<![a-z0-9])true.?hd""", RegexOption.IGNORE_CASE)
private val A_DTS = Regex("""(?<![a-z0-9])dts""", RegexOption.IGNORE_CASE)
private val A_DDP = Regex("""(?<![a-z0-9])(ddp|dd\+|eac3|e[-.]ac[-.]?3)""", RegexOption.IGNORE_CASE)
private val S_REMUX = Regex("""(?<![a-z0-9])remux(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val S_BLURAY = Regex("""(?<![a-z0-9])(blu.?ray|bdrip|brrip|bd25|bd50)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val S_WEB = Regex("""(?<![a-z0-9])(web.?dl|web.?rip|webrip|web)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val S_HDTV = Regex("""(?<![a-z0-9])hdtv(?![a-z0-9])""", RegexOption.IGNORE_CASE)

// What a release brags about after the picture and the sound: how many audio tracks it carries, whether subtitles are
// baked in, and the cut. Indian and South-East Asian release groups lean on these — "[BluRay ESub English]",
// "Dual Audio", "MSub" — and until now the row threw every one of them away (the owner asked for ESub by name).
private val L_DUAL = Regex("""(?<![a-z0-9])dual(?:[-. ]?audio)?(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val L_MULTI = Regex("""(?<![a-z0-9])multi(?:[-. ]?(?:audio|lang\w*))?(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val L_DUB = Regex("""(?<![a-z0-9])(?:dubbed|dub)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
// "ESub" and "MSub" are the scene's shorthand for English-only and multi-language subtitles; the long forms are spelt
// out too. Tried most specific first, so "English Subs" isn't read as the bare "Sub".
private val U_ESUB = Regex("""(?<![a-z0-9])(?:e[-. ]?subs?|eng(?:lish)?[-. ]?(?:sub(?:s|bed)?|title[sd]?|subtitle[sd]?))(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val U_MSUB = Regex("""(?<![a-z0-9])(?:m[-. ]?subs?|multi[-. ]?(?:sub(?:s|bed)?|subtitle[sd]?))(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val U_SUB = Regex("""(?<![a-z0-9])(?:subs?|subbed|subtitle[sd]?|hard[-. ]?subs?|soft[-. ]?subs?)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val X_10BIT = Regex("""(?<![a-z0-9])10[-. ]?bits?(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val X_IMAX = Regex("""(?<![a-z0-9])imax(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val X_CUT = Regex("""(?<![a-z0-9])(?:extended|uncut|unrated|director'?s[-. ]?cut)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val X_PROPER = Regex("""(?<![a-z0-9])(?:proper|repack)(?![a-z0-9])""", RegexOption.IGNORE_CASE)

/** What a [StreamChip] describes, so the UI can tint each kind without the core knowing any colours. */
enum class ChipKind { RES, HDR, CODEC, AUDIO, SOURCE, LANG, SUBS, EXTRA }

/** One quality chip from a release name: its [label] to show, and its [kind] for the UI to colour. */
data class StreamChip(val label: String, val kind: ChipKind)

/**
 * The full set of quality chips a release's name states, in display order: resolution, dynamic range (DV / HDR10+ /
 * HDR), codec (HEVC / AV1 / x264), the most notable audio (Atmos / TrueHD / DTS / DDP), the source (REMUX / BluRay
 * / WEB / HDTV), the audio languages (Dual / MULTi / Dub), the subtitles (ESub / MSub / Sub) and then the cut and the
 * rest (10bit, IMAX, Extended, PROPER). One chip per category, except the last, which may add two — a name rarely
 * states more, and the row scrolls its chips rather than wrapping them. This is the opt-in "community badges" view;
 * the default row uses [streamTags]. Empty when the name states nothing recognisable.
 */
fun streamChips(name: String): List<StreamChip> {
    val out = ArrayList<StreamChip>(6)
    quality(name)?.let { out += StreamChip(it, ChipKind.RES) }
    if (T_DV.containsMatchIn(name)) out += StreamChip("DV", ChipKind.HDR)
    when {
        T_HDR10P.containsMatchIn(name) -> out += StreamChip("HDR10+", ChipKind.HDR)
        T_HDR.containsMatchIn(name) -> out += StreamChip("HDR", ChipKind.HDR)
    }
    when {
        T_HEVC.containsMatchIn(name) -> out += StreamChip("HEVC", ChipKind.CODEC)
        C_AV1.containsMatchIn(name) -> out += StreamChip("AV1", ChipKind.CODEC)
        C_X264.containsMatchIn(name) -> out += StreamChip("x264", ChipKind.CODEC)
    }
    when {
        A_ATMOS.containsMatchIn(name) -> out += StreamChip("Atmos", ChipKind.AUDIO)
        A_TRUEHD.containsMatchIn(name) -> out += StreamChip("TrueHD", ChipKind.AUDIO)
        A_DTS.containsMatchIn(name) -> out += StreamChip("DTS", ChipKind.AUDIO)
        A_DDP.containsMatchIn(name) -> out += StreamChip("DDP", ChipKind.AUDIO)
    }
    when {
        S_REMUX.containsMatchIn(name) -> out += StreamChip("REMUX", ChipKind.SOURCE)
        S_BLURAY.containsMatchIn(name) -> out += StreamChip("BluRay", ChipKind.SOURCE)
        S_WEB.containsMatchIn(name) -> out += StreamChip("WEB", ChipKind.SOURCE)
        S_HDTV.containsMatchIn(name) -> out += StreamChip("HDTV", ChipKind.SOURCE)
    }
    // Subtitles read before the languages: "Multi.Sub" is a subtitle claim, and MULTi beside MSub would say it twice.
    val subs = when {
        U_ESUB.containsMatchIn(name) -> "ESub"
        U_MSUB.containsMatchIn(name) -> "MSub"
        U_SUB.containsMatchIn(name) -> "Sub"
        else -> null
    }
    when {
        L_DUAL.containsMatchIn(name) -> out += StreamChip("Dual", ChipKind.LANG)
        subs != "MSub" && L_MULTI.containsMatchIn(name) -> out += StreamChip("MULTi", ChipKind.LANG)
        L_DUB.containsMatchIn(name) -> out += StreamChip("Dub", ChipKind.LANG)
    }
    subs?.let { out += StreamChip(it, ChipKind.SUBS) }
    // The only category that may show more than one: a name saying "IMAX Extended 10bit" means all three, and they
    // are what tells two otherwise identical releases apart. Capped at two so one wordy name can't fill the row.
    val extras = ArrayList<String>(2)
    if (X_10BIT.containsMatchIn(name)) extras += "10bit"
    if (X_IMAX.containsMatchIn(name)) extras += "IMAX"
    if (X_CUT.containsMatchIn(name)) extras += "Extended"
    if (X_PROPER.containsMatchIn(name)) extras += "PROPER"
    extras.take(2).forEach { out += StreamChip(it, ChipKind.EXTRA) }
    return out
}

private val SIZE_IN_NAME = Regex("""(?<![a-z0-9.])(\d{1,4}(?:\.\d{1,3})?)\s?(TB|GB|MB)(?![a-z])""", RegexOption.IGNORE_CASE)

/**
 * A size written in a link's name ("[964.83MB]", "💾 8.46 GB"): plugins give no size of their own, and without
 * one their links can't be sorted by weight or chosen as the lightest. 0 when none is written, or it isn't
 * plausible for a video (under 1 MB). Mbps figures ("6Mbps") aren't sizes.
 */
/**
 * A plugin link's name on one line: some (PenguPlay) write five lines with an emoji each, which a one-line row
 * squashes into "720pHLSH.264". Lines are joined with " · " and their leading emoji dropped.
 */
fun oneLineName(name: String): String = name.lines()
    .map { it.trim().replace(LEADING_SYMBOLS, "").trim() }
    .filter { it.isNotEmpty() }
    .joinToString(" · ")

private val LEADING_SYMBOLS = Regex("""^[^\p{L}\p{N}\[(]+""")

fun sizeInName(name: String): Long {
    val m = SIZE_IN_NAME.find(name) ?: return 0
    val n = m.groupValues[1].toDoubleOrNull() ?: return 0
    val bytes = when (m.groupValues[2].uppercase()) {
        "TB" -> n * (1L shl 40)
        "GB" -> n * (1L shl 30)
        else -> n * (1L shl 20)
    }.toLong()
    return if (bytes >= 1L shl 20) bytes else 0
}

enum class Health(val label: String) { FAST("Fast"), GOOD("Good"), WEAK("Weak"), DEAD("No seeds") }

fun health(seeders: Int) = when {
    seeders >= 100 -> Health.FAST
    seeders >= 20 -> Health.GOOD
    seeders >= 1 -> Health.WEAK
    else -> Health.DEAD
}

private val SEEDERS = Regex("""\x{1F464}\s*(\d+)""")
/** "💾 51.3 GB"; never "💾3Mbps", a bitrate some addons put where the size usually goes. */
private val SIZE = Regex("""\x{1F4BE}\s*([\d.]+)\s*(TB|GB|MB|KB)(?![a-z])""", RegexOption.IGNORE_CASE)
private val UNIT = mapOf("kb" to 1024.0, "mb" to 1024.0 * 1024, "gb" to 1024.0 * 1024 * 1024, "tb" to 1024.0 * 1024 * 1024 * 1024)

/**
 * An addon's streams, every shape the Stremio protocol has: a torrent by `infoHash` (with its
 * `fileIdx` and `sources` trackers), a `url` that plays as it is (with any `proxyHeaders`), and a
 * `ytId` or `externalUrl` handed to another app. The numbers most addons give sit inside the display
 * text — "name\n👤 84 💾 51.3 GB ⚙️ 1337x" — and `behaviorHints` carry the file's real name and size.
 * ponytail: archive (`rarUrls`…) and `nzbUrl` streams are skipped; few addons send them yet.
 */
fun toStreamHits(streams: JSONArray, kind: String, addon: String = "", addonUrl: String = ""): List<Hit> = streams.objects().mapNotNull { s ->
    val hash = s.optString("infoHash").lowercase().takeIf { HASH.matches(it) }
    val url = s.str("url")?.takeIf { isDirectLink(it) || isTorrentSource(it) }
    val outside = s.str("ytId")?.let { "https://www.youtube.com/watch?v=$it" } ?: s.str("externalUrl")
    if (hash == null && url == null && outside == null) return@mapNotNull null
    val hints = s.optJSONObject("behaviorHints")
    val text = (s.str("title") ?: s.str("description")).orEmpty()
    val label = s.optString("name").replace('\n', ' ').trim()
    val first = text.lineSequence().firstOrNull()?.trim().orEmpty()
    val name = hints?.str("filename") ?: first.ifEmpty { label }
    if (name.isEmpty()) return@mapNotNull null
    // Torrentio and the like name the one file they found and put the release on the first line:
    // "Show.S01.1080p" over "Show.S01E01.mkv" is a season pack, whatever the file says.
    val release = first.takeIf { it.isNotEmpty() && it != name && scopeOf(it) != Scope.EPISODE } ?: name
    val size = hints?.optLong("videoSize")?.takeIf { it > 0 }
        ?: SIZE.find(text)?.let { (it.groupValues[1].toDouble() * (UNIT[it.groupValues[2].lowercase()] ?: 0.0)).roundToLong() } ?: 0L
    val trackers = s.strings("sources").filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }
    val headers = hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")
        ?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty()
    Hit(
        id = hash ?: url ?: outside!!, name = name,
        uri = when {
            hash != null -> withTrackers(magnetFor(hash, name), trackers)
            url != null -> url
            else -> outside!!
        },
        seeders = SEEDERS.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0, leechers = 0, size = size,
        quality = quality(name) ?: quality("$label $text"), kind = kind, scope = scopeOf(release), imdb = null, perFileSize = true, addon = addon,
        external = hash == null && url == null, headers = if (url != null) headers else emptyMap(),
        fileIdx = s.optInt("fileIdx", -1).takeIf { hash != null && it >= 0 },
        addonUrl = addonUrl, release = release,
    )
}

/** A pasted magnet or http(s) video link as a stream of its own: a file on the viewer's own server, say. */
fun linkHit(text: String): Hit? {
    val s = text.trim()
    if (!s.startsWith("magnet:?", ignoreCase = true) && !Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(s)) return null
    val name = titleOf(s)
    return Hit(magnetHash(s) ?: s, name, s, 0, 0, 0, quality(name), if (isSeries(name)) "tv" else "movie", scopeOf(name), null, addon = "Link")
}

/** Same torrent from two addons is one row — keep the bigger swarm and the known size. */
fun merge(lists: List<List<Hit>>): List<Hit> {
    val best = LinkedHashMap<String, Hit>()
    for (hit in lists.flatten()) {
        val seen = best[hit.id]
        if (seen == null) {
            best[hit.id] = hit
            continue
        }
        val bigger = if (hit.size > seen.size) hit else seen
        best[hit.id] = (if (hit.seeders > seen.seeders) hit else seen).copy(
            seeders = maxOf(hit.seeders, seen.seeders),
            size = bigger.size,
            perFileSize = bigger.perFileSize,
        )
    }
    return best.values.toList()
}

/** Links first — they play at once — then seeders over leechers, other apps' last; a name matching every word typed doubles. */
fun rank(hits: List<Hit>, query: String = ""): List<Hit> {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun score(h: Hit): Double {
        val full = words.isNotEmpty() && words.all { h.name.lowercase().contains(it) }
        return (h.seeders + h.leechers / 4.0) * if (full) 2 else 1
    }
    return hits.sortedWith(compareByDescending<Hit> { it.direct }.thenBy { it.external }.thenByDescending(::score))
}

/** Links first, then this season's pack, then loose episodes, whole-series dumps last. */
fun rankEpisode(hits: List<Hit>, query: String = "", season: Int? = null): List<Hit> {
    val (links, ordered) = rank(hits, query).partition { it.direct }
    fun thisPack(h: Hit): Boolean {
        if (h.seeders < 1 || h.scope != Scope.SEASON) return false
        val c = seasonsIn(h.release)
        return c.size <= 1 && (season == null || c.isEmpty() || season in c)
    }
    fun one(h: Hit) = h.scope == Scope.EPISODE && h.seeders >= 1
    return links + ordered.filter(::thisPack) + ordered.filter(::one) + ordered.filter { !thisPack(it) && !one(it) }
}

typealias OnHits = (List<Hit>) -> Unit

/* ---------------------------------------------------------------- search */

private const val SOURCE_MS = 12000L
private const val PLAY_GRACE_MS = 2000L

private suspend fun source(name: String, ms: Long, job: suspend () -> List<Hit>): List<Hit> {
    val t = System.currentTimeMillis()
    val out = withTimeoutOrNull(ms) { runCatching { withContext(Dispatchers.IO) { job() } }.getOrNull() }
    Log.i("releases", "$name ${System.currentTimeMillis() - t}ms n=${out?.size ?: "FAIL"}")
    return out.orEmpty()
}

/**
 * Every enabled addon that streams [type] for [id], at once; [onHits] hears the merged, ranked list
 * each time one answers, so the page fills as they land. One addon being unreachable is the normal case.
 */
/**
 * The one source a stream search may ask, by name — an addon's or a CloudStream provider's — as picked from the
 * filter pill on a sources list. Null, the default and the only thing the TV ever sets, asks every source.
 *
 * It is here rather than read from [Settings] because the phone must check the pick against the sources actually
 * installed ([askedSources]) before it takes effect, and the plugins' names live in the phone app, not in core.
 */
object StreamOnly {
    var name: String? = null
    fun names(): List<String> = name?.split('|')?.filter { it.isNotBlank() }.orEmpty()
    fun allows(source: String): Boolean {
        val picked = names()
        return picked.isEmpty() || source in picked
    }
}

/**
 * The pick that actually counts, out of the sources [available] right now: null — meaning ask them all — when the
 * viewer has picked none, or when the one they picked is no longer there (its plugin removed, its addon turned off
 * since). Without that second check a stale pick would filter every source away and the list would stay empty for
 * good, with nothing on screen to say why.
 */
fun usedSources(available: List<String>, picked: String?): List<String> =
    picked?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() && it in available }?.distinct().orEmpty()

fun usedSource(available: List<String>, picked: String?): String? =
    usedSources(available, picked).takeIf { it.isNotEmpty() }?.joinToString("|")

/** The stream sources a search will ask: the one picked, or every one of them ([usedSource]). */
fun askedSources(available: List<String>, picked: String?): List<String> =
    usedSource(available, picked)?.let { listOf(it) } ?: available

private suspend fun fromAddons(type: String, id: String, lang: Lang?, onHits: OnHits?, order: (List<Hit>) -> List<Hit>): List<Hit> {
    val kind = kindOfType(type)
    val bags = mutableListOf<List<Hit>>()
    // A language is picked by name ("Hindi"), and only streams that say it count.
    fun now() = synchronized(bags) { order(merge(bags.toList())) }.let { all -> if (lang == null) all else all.filter { lang.match.containsMatchIn(it.name) } }
    // Off the main thread: ranking reruns on every addon that lands, and on a TV that froze the remote.
    withContext(Dispatchers.Default) {
        // With one source picked on the sources list, the others aren't even asked: the point of the pill is a
        // shorter wait as well as a shorter list. Nothing picked ([StreamOnly]) asks them all, as it always did.
        val only = StreamOnly.name
        for (a in Addons.serving("stream", type, id).filter { StreamOnly.allows(it.name) }) launch {
            val hits = source(a.name, SOURCE_MS) { toStreamHits(a.get("stream", type, id).optJSONArray("streams") ?: JSONArray(), kind, a.name, a.url) }
            if (hits.isEmpty()) return@launch
            synchronized(bags) { bags.add(hits) }
            onHits?.invoke(now())
        }
    }
    return withContext(Dispatchers.Default) { now() }
}

/**
 * A film's streams from the viewer's addons. Without an id, [title] is looked up by name first;
 * a link pasted instead — a magnet, or a video on the viewer's own server — is the one stream.
 */
suspend fun searchStreams(title: String, imdb: String? = null, year: String? = null, lang: Lang? = null, type: String = "movie", onHits: OnHits? = null): List<Hit> {
    linkHit(title)?.let { return listOf(it).also { one -> onHits?.invoke(one) } }
    if (imdb != null) return fromAddons(type, imdb, lang, onHits) { rank(it, title) }
    val (found, episode) = typedTarget(title, year) ?: return emptyList()
    return if (episode != null) fromAddons(found.type, "${found.imdb}:${episode.first}:${episode.second}", lang, onHits) { rankEpisode(it, found.title, episode.first) }
    else fromAddons("movie", found.imdb, lang, onHits) { rank(it, episodeAsked(title)?.first ?: title) }
}

/**
 * What typed text names, for a streams search: the title — found by the same forgiving search the Titles view uses
 * (typos, "the", numbers, a year), a series when an episode is named — and for a series its episode (season to
 * number): the one named, else S01E01, since addons and plugins list a series' streams per episode.
 */
suspend fun typedTarget(text: String, year: String? = null): Pair<Title, Pair<Int, Int>?>? {
    val asked = episodeAsked(text)
    val name = asked?.first ?: text
    val ranked = Meta.searchEverywhere(listOfNotNull(name, year).joinToString(" "), withAddons = false)
    val found = (if (asked != null) ranked.firstOrNull { it.isSeries } else ranked.firstOrNull())
        ?: Meta.resolve(listOfNotNull(name, year).joinToString(" "))
        ?: return null
    return found to if (found.isSeries) (asked?.let { it.second to it.third } ?: (1 to 1)) else null
}

/*
 * An episode named in typed text, however it's written: "s1e1", "S01 E01", "s01.e01", "s1ep1", "s1 ep 1", "1x01",
 * "season 1 episode 1", "season 2 ep 3"; a season alone ("s2", "season 2") is its first episode; an episode alone
 * ("ep 3", "episode 3", "e3") is in season 1. Each needs a word edge, so "Se7en" or "1917" name none.
 */
private val SEASON_EPISODE = Regex("""(?<![\p{L}\p{N}])(?:s|season)\s*[.\-_]?\s*(\d{1,2})\s*[.\-_,:]?\s*(?:e|ep|episode|x)\s*[.\-_]?\s*(\d{1,4})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
private val CROSS = Regex("""(?<![\p{L}\p{N}])(\d{1,2})\s*x\s*(\d{1,4})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
// Alone, a bare "s"/"e" must touch its number: "Ocean's 8" isn't season 8.
private val SEASON_ONLY = Regex("""(?<![\p{L}\p{N}])(?:s|season\s*[.\-_]?\s*)(\d{1,2})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
private val EPISODE_ONLY = Regex("""(?<![\p{L}\p{N}])(?:e|(?:ep|episode)\s*[.\-_]?\s*)(\d{1,4})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

/** Release tags that mark where a scene name's real title ends: resolution, source, codec, audio, and the like. */
private val RELEASE_TAG = Regex(
    """(?i)(?<![\p{L}\p{N}])(2160p|1080p|720p|480p|360p|4k|uhd|web[-.\s]?dl|web[-.\s]?rip|webrip|web|bluray|blu[-.\s]?ray|brrip|bdrip|bdremux|hdrip|dvdrip|dvdscr|hdtv|hdcam|cam|ts|telesync|x264|x265|h[.\s]?264|h[.\s]?265|hevc|avc|xvid|divx|aac|ac3|eac3|dd[p+]?5|dts(?:[-.\s]?hd)?|truehd|atmos|remux|hdr10\+?|hdr|dv|dolby|imax|proper|repack|extended|unrated|multi|dual|dubbed|subbed)(?![\p{L}\p{N}])""",
)

/**
 * A readable name from a scene/release filename, for a download that has no clean title from metadata:
 * "The.Movie.2021.1080p.WEBRip.x264-GRP.mkv" → "The Movie 2021". Dots, underscores and brackets become spaces, the
 * name is cut at the first release tag (resolution, source, codec…), and a trailing group or stray punctuation is
 * dropped. Deliberately cautious: it never reorders words or guesses a year, so a title is tidied, never mangled.
 * Falls back to the spaced input (or the raw input) when nothing recognisable is found.
 */
fun cleanReleaseName(raw: String): String {
    val video = setOf("mkv", "mp4", "avi", "m4v", "ts", "mov", "wmv", "flv", "webm", "mpg", "mpeg", "m2ts")
    val base = raw.substringAfterLast('/').substringAfterLast('\\').let { n ->
        if (n.substringAfterLast('.', "").lowercase() in video) n.substringBeforeLast('.') else n
    }
    val spaced = base.replace(Regex("""[._\[\]()]+"""), " ").replace(Regex("""\s+"""), " ").trim()
    val cut = RELEASE_TAG.find(spaced)?.let { spaced.substring(0, it.range.first) } ?: spaced
    val tidy = cut.trim().trimEnd('-', '–', '—', '.', ',', ':', ';', '|', ' ').trim()
    return tidy.ifBlank { spaced.ifBlank { raw } }
}

/** "dope thief s01e03" → the name, season 1, episode 3; null when no episode or season is named. */
fun episodeAsked(query: String): Triple<String, Int, Int>? {
    fun rest(m: MatchResult) = query.removeRange(m.range).replace(Regex("""\s+"""), " ").trim().trimEnd('-', '–', ':', ',').trim()
    val hit = SEASON_EPISODE.find(query)?.let { m -> Triple(m, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
        ?: CROSS.find(query)?.let { m -> Triple(m, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
        ?: SEASON_ONLY.find(query)?.let { m -> Triple(m, m.groupValues[1].toInt(), 1) }
        ?: EPISODE_ONLY.find(query)?.let { m -> Triple(m, 1, m.groupValues[1].toInt()) }
        ?: return null
    val name = rest(hit.first)
    if (name.length < 2 || hit.second < 1 || hit.third < 1) return null
    return Triple(name, hit.second, hit.third)
}

private val episodeMemo = java.util.concurrent.ConcurrentHashMap<String, List<Hit>>()

/** Forget the episodes' kept answers: links in them can expire, and a retry needs fresh ones. */
fun forgetStreams() = episodeMemo.clear()

/**
 * Does release [name] say it is this episode? Null when it names none (a season pack): a batch
 * holds it or not, a single release names it or another one.
 */
fun releaseIs(name: String, season: Int, episode: Int, absolute: Int?): Boolean? =
    spanHolds(name, season, episode, absolute) ?: namesEpisode(name, season, episode, absolute)

/**
 * The addons number a long anime their own way, and can sit one off the episode list: asked for
 * 1001, they answer with "- 1002". [own] (the answers for this episode's id) keeps all but the
 * releases naming another episode; [near] (the neighbours' answers) gives those naming this one.
 * If that leaves nothing, [own] as it was.
 */
fun sameEpisode(own: List<Hit>, near: List<Hit>, season: Int, episode: Int, absolute: Int): List<Hit> {
    val kept = merge(listOf(own.filter { releaseIs(it.name, season, episode, absolute) != false }, near.filter { releaseIs(it.name, season, episode, absolute) == true }))
    return kept.ifEmpty { own }
}

/**
 * Every stream the addons have for one episode, by the episode's own id ("tt0944947:1:2", or an
 * anime catalogue's): packs included, since a pack streams just as well — only the one file is fetched.
 * Long anime also asks for the episodes either side, and keeps only releases numbered as this one ([sameEpisode]).
 */
suspend fun searchEpisode(title: Title, season: Int, episode: Int, onHits: OnHits? = null, lang: Lang? = null): List<Hit> {
    val own = title.episodes.find { it.season == season && it.episode == episode }
    val id = own?.id ?: "${title.imdb}:$season:$episode"
    val key = "$id:${lang?.code}"
    episodeMemo[key]?.let { return it }
    val order: (List<Hit>) -> List<Hit> = { rankEpisode(it, title.title, season) }
    val numbers = if (own != null && title.numberedThrough) absoluteNumbers(title.episodes) else emptyMap()
    val absolute = own?.let { numbers[it] }
    val hits = if (absolute == null) fromAddons(title.type, id, lang, onHits, order) else {
        val near = numbers.filterValues { it == absolute - 1 || it == absolute + 1 }.keys.map { it.id }.filter { it != id }.distinct()
        val bags = java.util.concurrent.ConcurrentHashMap<String, List<Hit>>()
        fun now() = order(sameEpisode(bags[id].orEmpty(), near.flatMap { bags[it].orEmpty() }, season, episode, absolute))
        coroutineScope {
            for (each in listOf(id) + near) launch {
                bags[each] = fromAddons(title.type, each, lang, { bags[each] = it; onHits?.invoke(now()) }) { it }
            }
        }
        withContext(Dispatchers.Default) { now() }
    }
    return hits.also { if (it.isNotEmpty()) episodeMemo[key] = it }
}

/**
 * The answer as soon as it is good enough to act on: [PLAY_GRACE_MS] after the first
 * rows land, or when the search ends if sooner. [onHits] keeps hearing every update.
 */
/**
 * Tracks mirrors/addons that repeatedly fail or time out during playback/resolution.
 * After 2 consecutive failures a source enters a 10-minute cooldown and sorts behind healthy sources.
 */
object MirrorHealth {
    private const val FAIL_THRESHOLD = 2
    private const val COOLDOWN_MS = 10 * 60_000L
    private val failures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val cooldownUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun keyFor(hit: Hit): String {
        val raw = hit.uri.trim()
        if (raw.isNotEmpty()) {
            val u = runCatching { java.net.URI(raw) }.getOrNull()
            val host = u?.host?.lowercase().orEmpty()
            val path = u?.path?.lowercase().orEmpty()
            if (host.isNotEmpty()) return "$host$path"
            return raw.lowercase()
        }
        return hit.addon.trim().lowercase()
    }

    fun recordFailure(sourceKey: String) {
        val k = sourceKey.trim().lowercase()
        if (k.isEmpty()) return
        val count = (failures[k] ?: 0) + 1
        failures[k] = count
        if (count >= FAIL_THRESHOLD) cooldownUntil[k] = System.currentTimeMillis() + COOLDOWN_MS
    }

    fun recordFailure(hit: Hit) = recordFailure(keyFor(hit))

    fun recordSuccess(sourceKey: String) {
        val k = sourceKey.trim().lowercase()
        if (k.isEmpty()) return
        failures.remove(k)
        cooldownUntil.remove(k)
    }

    fun recordSuccess(hit: Hit) = recordSuccess(keyFor(hit))

    fun isCoolingDown(sourceKey: String): Boolean {
        val k = sourceKey.trim().lowercase()
        if (k.isEmpty()) return false
        val until = cooldownUntil[k] ?: return false
        if (System.currentTimeMillis() < until) return true
        cooldownUntil.remove(k)
        failures.remove(k)
        return false
    }

    fun isCoolingDown(hit: Hit): Boolean = isCoolingDown(keyFor(hit))

    fun sortByHealth(hits: List<Hit>): List<Hit> {
        if (hits.size <= 1 || cooldownUntil.isEmpty()) return hits
        val (healthy, cooling) = hits.partition { !isCoolingDown(it) }
        return if (cooling.isEmpty()) hits else healthy + cooling
    }
}

fun CoroutineScope.quickest(run: suspend (OnHits) -> List<Hit>, onHits: OnHits, graceMs: Long = PLAY_GRACE_MS): Deferred<List<Hit>> {
    val result = CompletableDeferred<List<Hit>>()
    var latest = emptyList<Hit>()
    launch {
        var timer: Job? = null
        val all = try {
            run { hits ->
                val ordered = MirrorHealth.sortByHealth(hits)
                latest = ordered
                onHits(ordered)
                if (ordered.isNotEmpty() && timer == null) timer = launch { delay(graceMs); result.complete(latest) }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            latest
        }
        timer?.cancel()
        result.complete(MirrorHealth.sortByHealth(all))
    }
    return result
}

/* ------------------------------------------------------------------ pick */

/** Sample, trailer and extras folders sit beside the feature in a lot of releases. */
private val JUNK = Regex("""\b(sample|trailer|extras?|featurette|behind[. _-]?the[. _-]?scenes)\b""", RegexOption.IGNORE_CASE)

/** "Show/Season 2/Show - 05.mkv" → "Show/Season 2": where a pack's season labels live. */
private fun folderOf(f: TorrentFile) = f.path.removeSuffix(f.name).trimEnd('/', '\\')

/**
 * The one file a viewer meant: the tagged episode inside a pack ("S02E05", or
 * "S02E05#29" from [pickTag]), else the biggest video. Null when there is no
 * video, or a pack's names cannot say which episode.
 */
fun pickFile(files: List<TorrentFile>, tag: String? = null): Int? {
    val videos = files.filter { it.isVideo && !JUNK.containsMatchIn(it.name) }
    if (videos.isEmpty()) return null
    if (tag != null) {
        val m = Regex("^s(\\d+)e(\\d+)(?:#(\\d+))?$", RegexOption.IGNORE_CASE).find(tag)
        var match = emptyList<TorrentFile>()
        if (m != null) {
            val season = m.groupValues[1].toInt()
            val episode = m.groupValues[2].toInt()
            val absolute = m.groupValues[3].toIntOrNull()
            match = videos.filter { namesEpisode(it.name, season, episode, absolute, folderOf(it)) == true }
            // A pack of one season numbered from 1 with no season label anywhere: "- 05" is the fifth.
            if (match.isEmpty() && videos.all { seasonsIn(it.path).isEmpty() }) match = videos.filter { parseAbsolute(it.name) == episode }
        }
        if (match.isNotEmpty()) return match.maxBy { it.size }.index
        if (videos.size > 1) return null
    }
    return videos.maxBy { it.size }.index
}

/**
 * Which file of an addon's torrent plays [ep]. [fileIdx] is the file the addon itself searched out, and
 * wins — but for a name that says this very S/E. Our count through the show (anime, "One Piece - 723")
 * comes from Cinemeta's seasons and can be an episode off the addon's: by it, the next episode opened
 * the one just watched, at the spot it was left.
 */
fun pickEpisodeFile(files: List<TorrentFile>, tag: String?, ep: Ep?, fileIdx: Int?): Int? {
    val byAddon = fileIdx?.takeIf { i -> files.any { it.index == i && it.isVideo } }
    val byName = pickFile(files, tag)
    if (byAddon == null) return byName
    if (byName != null && ep != null && files.find { it.index == byName }?.name?.let(::parseEpisode) == ep) return byName
    return byAddon
}

/** Where a file sits in the show: SxxEyy, else its running number (in its folder's season, if labelled). */
private fun episodeKey(f: TorrentFile): Ep? =
    parseEpisode(f.name) ?: parseAbsolute(f.name)?.let { Ep(seasonsIn(f.path).firstOrNull() ?: 0, it) }

/** The episode [step] places from the one playing, in broadcast order, same torrent only. */
fun siblingEpisode(files: List<TorrentFile>, index: Int, step: Int): TorrentFile? {
    val playing = files.find { it.index == index } ?: return null
    val here = episodeKey(playing) ?: return null
    // One file per episode, the largest: a pack's extras can carry its numbers. Chernobyl's 28MB
    // "Elements of Chernobyl Episode 1" sat between the episodes, so Next opened episode 1 again.
    val ordered = files.filter { it.isVideo && !JUNK.containsMatchIn(it.name) }
        .mapNotNull { f -> episodeKey(f)?.let { f to it } }
        .groupBy { it.second }.values.map { same -> same.maxBy { it.first.size } }
        .sortedWith(compareBy({ it.second.season }, { it.second.episode }))
    val at = ordered.indexOfFirst { it.second == here }
    if (at < 0) return null
    return ordered.getOrNull(at + step)?.first
}

fun nextEpisode(files: List<TorrentFile>, index: Int) = siblingEpisode(files, index, 1)
fun prevEpisode(files: List<TorrentFile>, index: Int) = siblingEpisode(files, index, -1)

/* ---------------------------------------------------------------- format */

/** 75 → "1:15", 3675 → "1:01:15" */
fun clock(seconds: Double): String {
    val t = maxOf(0L, seconds.toLong())
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}

fun speed(bytes: Int): String = if (bytes > 1_000_000) "%.1f MB/s".format(bytes / 1e6) else "${(bytes / 1e3).toInt()} kB/s"

/** Coarse "how much is left" — seconds are noise next to a progress bar. */
fun left(seconds: Double): String {
    val mins = (maxOf(0.0, seconds) / 60).let { Math.round(it) }
    return when {
        mins < 1 -> "almost done"
        mins < 60 -> "${mins}m left"
        else -> "${mins / 60}h ${mins % 60}m left"
    }
}

fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
    val mins = (now - ms) / 60_000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "${mins}m ago"
        mins < 1440 -> "${mins / 60}h ago"
        else -> "${mins / 1440}d ago"
    }
}

fun bytes(n: Long): String = when {
    n >= 1L shl 30 -> "%.2f GB".format(n / (1L shl 30).toDouble())
    n >= 1L shl 20 -> "%.0f MB".format(n / (1L shl 20).toDouble())
    n >= 1L shl 10 -> "%.0f KB".format(n / (1L shl 10).toDouble())
    else -> "$n B"
}

/* ------------------------------------------------------------- subtitles */

data class Sub(val release: String, val name: String, val language: String, val url: String, val season: Int?, val episode: Int?) {
    val label get() = "$language · ${release.ifEmpty { name }}"
}

/** SubDL: no download quota and a plain name search; it only serves zips. */
object SubDl {
    private const val API = "https://api.subdl.com/api/v1/subtitles"
    private const val FILES = "https://dl.subdl.com"

    fun toSubs(rows: JSONArray): List<Sub> = rows.objects().filter { it.str("url") != null }.map { r ->
        val url = r.optString("url")
        Sub(
            release = r.str("release_name") ?: r.optString("name"),
            name = r.str("name") ?: r.optString("release_name"),
            language = (r.str("language") ?: r.optString("lang")).uppercase(),
            url = if (url.startsWith("http")) url else "$FILES$url",
            // Guarded: a film would otherwise claim to be S0E0.
            season = r.str("season")?.toIntOrNull(),
            episode = r.str("episode")?.toIntOrNull(),
        )
    }

    suspend fun search(query: String, key: String, imdb: String?, season: Int?, episode: Int?, type: String?, language: String = "EN"): List<Sub> {
        val params = mutableListOf("api_key" to key, "languages" to language.ifBlank { "EN" }, "subs_per_page" to "30")
        when {
            imdb != null -> params += "imdb_id" to imdb
            query.isNotBlank() -> params += "film_name" to query
            else -> return emptyList()
        }
        type?.let { params += "type" to it }
        season?.let { params += "season_number" to it.toString() }
        episode?.let { params += "episode_number" to it.toString() }
        val body = JSONObject(Net.get("$API?" + params.joinToString("&") { (k, v) -> "$k=${enc(v)}" }))
        // A rejected key comes back as 200 with status: false.
        if (body.has("status") && !body.optBoolean("status", true)) throw IllegalStateException(body.optString("error", "SubDL refused the request"))
        return toSubs(body.optJSONArray("subtitles") ?: JSONArray())
    }
}

/**
 * A subtitles addon's answer. Languages are mostly three letters ("eng", "ger"); [LANGS] already
 * knows them, so they come back as the app's codes. The release fields are OpenSubtitles' own extras.
 */
fun toAddonSubs(body: JSONObject): List<Sub> = (body.optJSONArray("subtitles") ?: JSONArray()).objects().mapNotNull { r ->
    val url = r.str("url") ?: return@mapNotNull null
    val lang = r.optString("lang")
    val file = r.str("subtitleFileName")
    val release = r.str("movieReleaseName") ?: file?.substringBeforeLast('.').orEmpty()
    Sub(
        release = release,
        name = file ?: release,
        language = LANGS.find { it.match.containsMatchIn(lang) }?.code ?: lang.uppercase(),
        url = url,
        season = r.optInt("season").takeIf { it > 0 },
        episode = r.optInt("episode").takeIf { it > 0 },
    )
}

/**
 * Subtitles for what is playing: from every subtitles addon the viewer added, and SubDL's too when there is a [subdlKey].
 * Without an IMDb id the file's name is looked up first. In [language] (English when unset) —
 * or every language when there are none in it — one per release, and those whose release
 * shares the most words with [fileName] first: a subtitle cut for the same release keeps its timing.
 * Throws only when every source failed.
 */
suspend fun findSubtitles(
    query: String,
    imdb: String?,
    season: Int?,
    episode: Int?,
    type: String?,
    language: String,
    subdlKey: String,
    fileName: String,
): List<Sub> = coroutineScope {
    val lang = language.ifBlank { "EN" }
    val id = imdb ?: Meta.resolve(fileName.ifBlank { query })?.imdb
    val kind = if (season != null && episode != null) "series" else "movie"
    val video = id?.let { if (kind == "series") "$it:$season:$episode" else it }
    val sources = (
        video?.let { v -> Addons.serving("subtitles", kind, v).map { a -> async { a.name to runCatching { toAddonSubs(a.get("subtitles", kind, v)) } } } }.orEmpty() +
            listOfNotNull(subdlKey.takeIf { it.isNotBlank() }?.let { key -> async { "SubDL" to runCatching { SubDl.search(query, key, id, season, episode, type, lang) } } })
        ).map { it.await() }
    sources.forEach { (name, r) ->
        r.onSuccess { Log.i("Subtitles", "$name: ${it.size} for $id S${season}E$episode") }
            .onFailure { Log.w("Subtitles", "$name failed for $id", it) }
    }
    if (sources.isEmpty()) Log.w("Subtitles", "No IMDb id for \"$query\", nothing to search")
    if (sources.isNotEmpty() && sources.all { it.second.isFailure }) throw sources.first().second.exceptionOrNull()!!
    rankSubtitles(sources.flatMap { it.second.getOrDefault(emptyList()) }, lang, fileName)
}

fun rankSubtitles(subs: List<Sub>, language: String, fileName: String): List<Sub> {
    fun words(s: String) = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 }.toSet()
    val playing = words(fileName)
    val mine = subs.filter { it.language.equals(language, ignoreCase = true) }
    return mine.ifEmpty { subs }
        .distinctBy { (it.language + it.release).lowercase().ifEmpty { it.url } }
        .sortedByDescending { (words(it.release) intersect playing).size }
}

private val SEASON_MARK = Regex("""\bs\d{1,2}(?:e\d{1,4})?\b|\bseasons?[ ._-]?\d{1,2}\b|\b\d{1,2}x\d{2}\b""", RegexOption.IGNORE_CASE)

/**
 * Whether a "film"'s releases are really a series' (S01E02, S01, Season 1 in most names): some addon
 * catalogues list a series as a movie, and its page would then miss its episodes and season download.
 */
fun looksLikeSeries(names: List<String>): Boolean {
    if (names.isEmpty()) return false
    val marked = names.count { SEASON_MARK.containsMatchIn(it) }
    return marked >= 2 && marked * 2 >= names.size
}
