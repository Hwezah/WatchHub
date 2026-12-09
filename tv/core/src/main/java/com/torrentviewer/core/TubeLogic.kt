package com.torrentviewer.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * One YouTube video as a list shows it: enough for a card (thumbnail, duration, title, channel, views, age) and to
 * open it again from History or Watch Later without asking YouTube first. [at]: when it was uploaded (ms; 0 unknown),
 * which orders the Subscriptions feed. [seconds]: its length, 0 unknown or live.
 */
data class TubeVideo(
    val id: String,
    val title: String,
    val channel: String = "",
    val channelUrl: String? = null,
    val avatar: String? = null,
    val thumb: String? = null,
    val seconds: Long = 0,
    val views: Long = -1,
    val ago: String? = null,
    val at: Long = 0,
    val live: Boolean = false,
) {
    val url get() = "https://www.youtube.com/watch?v=$id"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("channel", channel).put("channelUrl", channelUrl)
        .put("avatar", avatar).put("thumb", thumb).put("seconds", seconds).put("views", views).put("ago", ago).put("at", at).put("live", live)

    companion object {
        /** Null for a stored entry missing its id (written by a newer or broken build): skipped rather than shown blank. */
        fun from(o: JSONObject): TubeVideo? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            return TubeVideo(
                id, o.optString("title"), o.optString("channel"), o.str("channelUrl"), o.str("avatar"), o.str("thumb"),
                o.optLong("seconds"), o.optLong("views", -1), o.str("ago"), o.optLong("at"), o.optBoolean("live"),
            )
        }
    }
}

/** A channel subscribed to, kept on the phone: its page link, its name, and its picture once seen. */
data class TubeChannel(val url: String, val name: String, val avatar: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("name", name).put("avatar", avatar)

    companion object {
        fun from(o: JSONObject): TubeChannel? = o.optString("url").takeIf { it.isNotBlank() }?.let { TubeChannel(it, o.optString("name").ifBlank { "Channel" }, o.str("avatar")) }
    }
}

/** Videos to and from the JSON array kept in [Kv]; unreadable entries dropped. */
fun tubeVideos(json: String?): List<TubeVideo> =
    runCatching { JSONArray(json ?: return emptyList()) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(TubeVideo::from) } }.orEmpty()

fun tubeVideosJson(videos: List<TubeVideo>): String = JSONArray(videos.map { it.toJson() }).toString()

/** Channels to and from the JSON array kept in [Kv]. */
fun tubeChannels(json: String?): List<TubeChannel> =
    runCatching { JSONArray(json ?: return emptyList()) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(TubeChannel::from) } }.orEmpty()

fun tubeChannelsJson(channels: List<TubeChannel>): String = JSONArray(channels.map { it.toJson() }).toString()

/**
 * The 11-character id in any link YouTube uses for a video: watch?v=, youtu.be/, /shorts/, /live/, /embed/.
 * Null when there is none (a channel or playlist link).
 */
fun youtubeId(url: String): String? =
    Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/live/|/embed/)([\w-]{11})""").find(url)?.groupValues?.get(1)

/**
 * The channel's lasting address, so the same channel added twice (by its /channel/UC… link and by an @handle that
 * redirects there, or with a trailing slash) is one subscription: the UC id when the link has it, else the link
 * without its query and trailing slash, lower-cased.
 */
fun channelKey(url: String): String =
    Regex("""/channel/(UC[\w-]{22})""").find(url)?.groupValues?.get(1) ?: url.substringBefore('?').trimEnd('/').lowercase(Locale.ROOT)

/** "74k", "1.2M", "999": a count the way YouTube writes it under a video. */
fun compactCount(n: Long): String = when {
    n < 0 -> ""
    n < 1_000 -> n.toString()
    n < 10_000 -> trimmed(n / 1_000.0) + "k"
    n < 1_000_000 -> "${n / 1_000}k"
    n < 10_000_000 -> trimmed(n / 1_000_000.0) + "M"
    n < 1_000_000_000 -> "${n / 1_000_000}M"
    else -> trimmed(n / 1_000_000_000.0) + "B"
}

/** One decimal, rounded down (1.27 → "1.2", as YouTube does), and none when it's 0 ("3", not "3.0"). */
private fun trimmed(x: Double): String {
    val tenths = (x * 10).toLong()
    return if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
}

/** "1:53:09", "4:05", "0:42": a video's length on its thumbnail. Empty for 0 (unknown, or live). */
fun clockText(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
}

/** The grey line under a video's title: "Blue Rock TV • 74k views • 13 days ago", leaving out what isn't known. */
fun tubeLine(v: TubeVideo): String = listOfNotNull(
    v.channel.takeIf { it.isNotBlank() },
    if (v.live) "Live" else v.views.takeIf { it >= 0 }?.let { "${compactCount(it)} ${if (it == 1L) "view" else "views"}" },
    v.ago?.takeIf { it.isNotBlank() },
).joinToString(" • ")

/**
 * Subscriptions from Google Takeout's subscriptions.csv ("Channel Id,Channel Url,Channel Title" — the header is
 * in the account's language, so it is recognised by its UC id column, not by its words). Quoted titles with commas
 * are kept whole. Rows without a channel link are skipped.
 */
fun parseTakeoutSubscriptions(csv: String): List<TubeChannel> =
    csv.lineSequence().map { it.trim().removePrefix("﻿") }.filter { it.isNotEmpty() }.mapNotNull { line ->
        val cells = csvCells(line)
        val id = cells.firstOrNull { Regex("""^UC[\w-]{22}$""").matches(it) }
        val url = cells.firstOrNull { it.startsWith("http") && "youtube.com" in it } ?: id?.let { "https://www.youtube.com/channel/$it" } ?: return@mapNotNull null
        val name = cells.lastOrNull { it != id && it != url && it.isNotBlank() } ?: "Channel"
        TubeChannel(url.replace("http://", "https://"), name)
    }.distinctBy { channelKey(it.url) }.toList()

/** One CSV line's cells: commas inside quotes kept, doubled quotes ("") read as one. */
private fun csvCells(line: String): List<String> {
    val cells = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> { cells += cell.toString().trim(); cell.clear() }
            else -> cell.append(c)
        }
        i++
    }
    cells += cell.toString().trim()
    return cells
}

/**
 * Subscriptions from NewPipe's export ({"subscriptions": [{"service_id": 0, "url": …, "name": …}]}): YouTube's
 * (service 0) only. Empty when the text isn't one.
 */
fun parseNewPipeSubscriptions(json: String): List<TubeChannel> {
    val list = runCatching { JSONObject(json).optJSONArray("subscriptions") }.getOrNull() ?: return emptyList()
    return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        .filter { it.optInt("service_id", 0) == 0 }
        .mapNotNull { o -> o.optString("url").takeIf { "youtube.com" in it }?.let { TubeChannel(it, o.optString("name").ifBlank { "Channel" }) } }
        .distinctBy { channelKey(it.url) }
}

/** Either export: NewPipe's JSON when the file is JSON, Takeout's CSV otherwise. */
fun parseSubscriptions(text: String): List<TubeChannel> =
    if (text.trimStart().startsWith("{")) parseNewPipeSubscriptions(text) else parseTakeoutSubscriptions(text)

/**
 * The Home feed: the newest videos from subscriptions (newest first, at most [perChannel] from any one channel so a
 * channel that uploads ten a day doesn't fill it), then trending ones not already there. Either part can be empty —
 * no subscriptions yet: trending alone.
 */
fun homeFeed(fromSubs: List<TubeVideo>, trending: List<TubeVideo>, perChannel: Int = 3): List<TubeVideo> {
    val counts = HashMap<String, Int>()
    val subs = fromSubs.sortedByDescending { it.at }.filter { v ->
        val key = v.channelUrl?.let(::channelKey) ?: v.channel
        val n = counts.merge(key, 1, Int::plus) ?: 1
        n <= perChannel
    }
    val seen = subs.mapTo(HashSet()) { it.id }
    return subs + trending.filter { seen.add(it.id) }
}

/** Several lists woven together one from each in turn, duplicates (by id) kept only the first time. */
fun interleave(lists: List<List<TubeVideo>>): List<TubeVideo> {
    val seen = HashSet<String>()
    val out = ArrayList<TubeVideo>()
    val longest = lists.maxOfOrNull { it.size } ?: 0
    for (i in 0 until longest) for (l in lists) l.getOrNull(i)?.let { if (seen.add(it.id)) out += it }
    return out
}

/** "5 hours ago", "13 days ago", "1 month ago", "2 years ago": how YouTube says when a video came out. */
fun agoText(at: Long, now: Long = System.currentTimeMillis()): String {
    val s = ((now - at) / 1000).coerceAtLeast(0)
    fun say(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    return when {
        s < 60 -> "Just now"
        s < 3600 -> say(s / 60, "minute")
        s < 86_400 -> say(s / 3600, "hour")
        s < 7 * 86_400 -> say(s / 86_400, "day")
        s < 30 * 86_400 -> say(s / (7 * 86_400), "week")
        s < 365 * 86_400 -> say(s / (30 * 86_400), "month")
        else -> say(s / (365 * 86_400), "year")
    }
}

/**
 * One video read as an episode of a series: the series name as the title shows it, a [key] that groups episodes of
 * the same series however their titles are punctuated, and where it sits ([season], 0 when none is stated, then
 * [number]). Parsed by [tubeEpisode]; used to list the episodes that follow one in Up Next.
 */
data class TubeEpisode(val series: String, val key: String, val season: Int, val number: Int)

/**
 * "SxxEyy", the only marker that carries a season. Tried first by [tubeEpisode], so a stated season is kept rather
 * than the title being read as a plain numbered episode.
 */
private val SEASON_EPISODE = Regex("""\bS(\d{1,3})\s*[\s·:xX-]?\s*E(\d{1,4})\b""", RegexOption.IGNORE_CASE)

/** "episode" as sorted letters, for [looksLikeEpisode] to compare a word against. */
private val EPISODE_SPELLING = "episode".toList().sorted()

/**
 * "Episode 43" with the word spelled loosely: group 1 is the word, group 2 the number. The word itself is only
 * accepted once [looksLikeEpisode] agrees, so this pattern can be generous without reading "Epic 5" as an episode.
 */
private val EPISODE_WORD = Regex("""\b(ep[a-z]{1,7})\.?\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE)

/** The plainer markers, tried after the two above. Word boundaries keep "ep" out of "recap" and "part" out of "apart". */
private val PLAIN_MARKERS = listOf(
    Regex("""\bep\.?\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE),
    Regex("""\bpart\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE),
    Regex("""\bpt\.?\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE),
    Regex("""\bchapter\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE),
    Regex("""#(\d{1,4})\b"""),
)

/**
 * Whether [word] is "episode", however the uploader spelled it: exactly, or any rearrangement of its letters
 * ("epsiode", "eposide", "episdoe") — the transpositions people actually type, and a whole channel can carry the same
 * one ("Gwookya Biri Epsiode 43"). A missed marker drops the series out of Up Next, which is why this is forgiving.
 *
 * Judged by letters and length, so "epic", "epilogue" and "episodes" never pass. ponytail: a dropped or added letter
 * ("epsode", "episodee") still misses; revisit if such titles turn up.
 */
fun looksLikeEpisode(word: String): Boolean {
    val w = word.lowercase(Locale.ROOT)
    return w.startsWith("ep") && w.length == EPISODE_SPELLING.size && w.toList().sorted() == EPISODE_SPELLING
}

/** Separators to peel off a series name once the episode marker is cut out of the title. */
private val TITLE_TRIM = charArrayOf(' ', '-', '–', '—', ':', '|', '.', ',', '(', ')', '[', ']', '{', '}', '#', '•', '·', '"', '\'')

/** The series name read from [title] with the marker at [range] removed: the words before the marker, or — when the
 *  marker opens the title — the words after it. */
private fun seriesName(title: String, range: IntRange): String {
    fun clean(s: String) = s.trim().trim(*TITLE_TRIM).trim()
    // ponytail: when the show name sits after the marker ("Episode 5: Some Subtitle") the subtitle becomes the key,
    // so differently-subtitled episodes won't group. Rare (most series lead with the show name) and Up Next only
    // lists, never auto-plays, so a stray suggestion is low harm. Revisit if users report missed series.
    return clean(title.substring(0, range.first)).ifBlank { clean(title.substring(range.last + 1)) }
}

/** A series name reduced to a match key: lower-case, punctuation to single spaces, trimmed ("The Boys!" == "the boys"). */
fun seriesKey(name: String): String =
    name.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()

/**
 * [title] read as one episode of a series, or null when no episode marker is found (a one-off video). The number must
 * be 1..9999, so a year ("...of 2024") or a huge count isn't mistaken for an episode.
 */
fun tubeEpisode(title: String): TubeEpisode? {
    val t = title.trim()
    // "SxxEyy" first, so a stated season is kept; then "Episode 43" however it is spelled; then the plainer markers,
    // in their own order (so "Episode 5" wins over a later "#1").
    SEASON_EPISODE.find(t)?.let { m ->
        episodeAt(t, m.range, m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { return it }
    }
    EPISODE_WORD.findAll(t).firstOrNull { looksLikeEpisode(it.groupValues[1]) }?.let { m ->
        episodeAt(t, m.range, 0, m.groupValues[2].toInt())?.let { return it }
    }
    for (re in PLAIN_MARKERS) {
        val m = re.find(t) ?: continue
        episodeAt(t, m.range, 0, m.groupValues[1].toInt())?.let { return it }
    }
    return null
}

/**
 * The episode a marker at [range] states, or null when it names no real episode — a number outside 1..9999 (a year,
 * "...of 2024", or a huge count) or a title that leaves no series name behind. Null lets the caller try the next marker.
 */
private fun episodeAt(title: String, range: IntRange, season: Int, number: Int): TubeEpisode? {
    if (number !in 1..9999) return null
    val series = seriesName(title, range).ifBlank { title }
    val key = seriesKey(series)
    return if (key.isBlank()) null else TubeEpisode(series, key, season, number)
}

/**
 * From [candidates], the episodes of the same series as [current] that come after it, in order (by season then
 * number), one video per episode (a channel may re-upload), never [current] itself. Empty when [current] isn't
 * episodic. Pure: the caller supplies the pool (a playlist's videos, or the uploader's), this picks and orders.
 */
fun followingEpisodes(current: TubeVideo, candidates: List<TubeVideo>): List<TubeVideo> {
    val cur = tubeEpisode(current.title) ?: return emptyList()
    val ordered = candidates.asSequence()
        .filter { it.id != current.id }
        .mapNotNull { v -> tubeEpisode(v.title)?.let { v to it } }
        .filter { (_, e) -> e.key == cur.key && (e.season > cur.season || (e.season == cur.season && e.number > cur.number)) }
        .sortedWith(compareBy({ it.second.season }, { it.second.number }))
        .toList()
    val seenOrdinal = HashSet<Pair<Int, Int>>()
    val seenId = HashSet<String>()
    return ordered.filter { (v, e) -> seenOrdinal.add(e.season to e.number) && seenId.add(v.id) }.map { it.first }
}

/** The signed-in YouTube account: its name, @handle and picture. */
data class TubeAccount(val name: String, val handle: String?, val photo: String?)

/**
 * The account from YouTube's account menu (InnerTube "account/account_menu"): the first activeAccountHeaderRenderer
 * anywhere in the answer, so a reshuffle of the wrapping doesn't lose it. Null when there's none (signed out).
 */
fun parseAccountMenu(json: String): TubeAccount? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val header = findObject(root, "activeAccountHeaderRenderer") ?: return null
    fun text(o: JSONObject?): String? = o?.optString("simpleText")?.takeIf { it.isNotBlank() }
        ?: o?.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() } }?.takeIf { it.isNotBlank() }
    val name = text(header.optJSONObject("accountName")) ?: return null
    val photo = header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")?.let { t -> (0 until t.length()).mapNotNull { t.optJSONObject(it) }.maxByOrNull { it.optInt("width") }?.optString("url") }
    return TubeAccount(name, text(header.optJSONObject("channelHandle")), photo?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("//")) "https:$it" else it })
}

/** The first object under [key] anywhere inside [o], depth first. */
private fun findObject(o: Any?, key: String): JSONObject? = when (o) {
    is JSONObject -> o.optJSONObject(key) ?: o.keys().asSequence().firstNotNullOfOrNull { findObject(o.opt(it), key) }
    is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findObject(o.opt(it), key) }
    else -> null
}

/** The largest of yt-dlp's "thumbnails". */
private fun bestThumb(o: JSONObject): String? = o.optJSONArray("thumbnails")?.let { t ->
    (0 until t.length()).mapNotNull { t.optJSONObject(it) }.maxByOrNull { it.optInt("height") * 10_000 + it.optInt("width") }?.optString("url")
}?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("//")) "https:$it" else it }

/**
 * Videos from yt-dlp's flat listing of a feed (`-J --flat-playlist`, e.g. the signed-in Subscriptions feed): each
 * entry with an 11-character id. Shorts are left out, as everywhere in Tube.
 */
fun parseFlatVideos(json: String): List<TubeVideo> {
    val entries = runCatching { JSONObject(json).optJSONArray("entries") }.getOrNull() ?: return emptyList()
    return (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }.mapNotNull { e ->
        val url = e.optString("url")
        val id = e.optString("id").takeIf { it.length == 11 } ?: youtubeId(url) ?: return@mapNotNull null
        if ("/shorts/" in url) return@mapNotNull null
        TubeVideo(
            id, e.optString("title"), e.optString("channel").ifBlank { e.optString("uploader") }, e.str("channel_url") ?: e.str("uploader_url"), null, bestThumb(e),
            e.optDouble("duration", 0.0).toLong().coerceAtLeast(0), e.optLong("view_count", -1), null, e.optLong("timestamp", 0) * 1000, e.optString("live_status") == "is_live",
        )
    }
}

/** Channels from yt-dlp's flat listing of the signed-in "feed/channels" page: each entry a channel link. */
fun parseFlatChannels(json: String): List<TubeChannel> {
    val entries = runCatching { JSONObject(json).optJSONArray("entries") }.getOrNull() ?: return emptyList()
    return (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }.mapNotNull { e ->
        val url = e.str("url") ?: e.str("channel_url") ?: e.str("id")?.takeIf { it.startsWith("UC") }?.let { "https://www.youtube.com/channel/$it" } ?: return@mapNotNull null
        TubeChannel(url, e.optString("title").ifBlank { e.optString("channel") }.ifBlank { "Channel" }, bestThumb(e))
    }.distinctBy { channelKey(it.url) }
}
