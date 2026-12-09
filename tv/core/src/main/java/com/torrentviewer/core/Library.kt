package com.torrentviewer.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/* ------------------------------------------------------------- languages */

/**
 * A language the viewer can prefer. [code] is SubDL's; [match] is how a player names a
 * track — "English", "Track 2 - [English]", "eng" — so the English name and the ISO 639-2
 * codes. No two-letter codes: "it" and "no" are words, and would match a commentary.
 */
data class Lang(val code: String, val name: String, val match: Regex)

/**
 * Word edges spelled out rather than `\b`: on Java 19+ `\b` only knows ASCII letters, so "Српски" never
 * matched in unit tests, while Android's ICU regex is Unicode-aware. These lookarounds read the same on both.
 */
private fun lang(code: String, name: String, words: String) =
    Lang(code, name, Regex("(?<![\\p{L}\\p{N}_])($words)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE))

val LANGS = listOf(
    lang("EN", "English", "english|eng"),
    lang("ES", "Spanish", "spanish|español|espanol|spa|castellano|latino"),
    lang("FR", "French", "french|français|francais|fre|fra"),
    lang("DE", "German", "german|deutsch|ger|deu"),
    lang("IT", "Italian", "italian|italiano|ita"),
    lang("PT", "Portuguese", "portuguese|português|portugues|por"),
    lang("BR_PT", "Portuguese (Brazil)", "brazil\\w*|pt-br|pob"),
    lang("RU", "Russian", "russian|rus"),
    lang("AR", "Arabic", "arabic|ara"),
    lang("HI", "Hindi", "hindi|hin"),
    lang("TR", "Turkish", "turkish|tur"),
    lang("NL", "Dutch", "dutch|nederlands|dut|nld"),
    lang("PL", "Polish", "polish|polski|pol"),
    // ISO 639-2 has old codes for these too (scr, scc), still in some files' track names.
    lang("HR", "Croatian", "croatian|hrvatski|hrv|scr"),
    lang("SR", "Serbian", "serbian|srpski|српски|srp|scc"),
    lang("BS", "Bosnian", "bosnian|bosanski|bos"),
    lang("JA", "Japanese", "japanese|jpn"),
    lang("KO", "Korean", "korean|kor"),
    lang("ZH", "Chinese", "chinese|mandarin|chi|zho"),
    lang("ID", "Indonesian", "indonesian|ind"),
    lang("VI", "Vietnamese", "vietnamese|vie"),
    lang("TH", "Thai", "thai|tha"),
    lang("FA", "Persian", "persian|farsi|fas"),
    lang("HE", "Hebrew", "hebrew|heb"),
    lang("EL", "Greek", "greek|gre|ell"),
    lang("SV", "Swedish", "swedish|swe"),
    lang("RO", "Romanian", "romanian|rum|ron"),
    lang("TA", "Tamil", "tamil|tam"),
    lang("TE", "Telugu", "telugu|tel"),
    lang("ML", "Malayalam", "malayalam|mal"),
    lang("BN", "Bengali", "bengali|bangla|ben"),
)

fun langName(code: String) = LANGS.find { it.code == code }?.name ?: code

/**
 * The track in [code]'s language, preferring a full one: "forced" subtitles only cover
 * the foreign lines and a commentary is not the film — a match only when nothing else is.
 */
fun trackForLang(tracks: List<Track>, code: String): Track? {
    val lang = LANGS.find { it.code == code } ?: return null
    val hits = tracks.filter { lang.match.containsMatchIn(it.name) }
    return hits.firstOrNull { !Regex("\\b(forced|commentary|signs)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.name) } ?: hits.firstOrNull()
}

/* ---------------------------------------------------------------- backup */

/**
 * The library as one JSON file. Two shapes, and [restore] reads either:
 *  - **Full (v2, this app):** every key the app stores — all profiles, device settings, addons, CloudStream repos and
 *    plugins, YouTube session, My List, history and resume points, searches, home genres, intros, the lot. This is what
 *    the phone's Back up button writes, so a restore brings the whole app back on a new phone, not just one profile.
 *  - **Library (v1, Watchly/Expo):** the handful of library keys for the profile in use, kept so a phone can still send
 *    pieces to a TV ([GROUPS], [export]) and so an old Watchly backup still restores.
 *
 * Out of both: finished downloads (they name files on this phone's disk), the catalogue caches (they refetch), and the
 * Keystore vault of API and debrid keys ([Secrets]) — those can't leave the phone's hardware keystore, so a restored
 * phone re-enters its TorBox/SubDL keys once. Nothing sensitive is written into the plain backup file.
 */
object Backup {
    /** Per profile; settings are the device's. The v1 (Watchly) set, used for sending pieces to a TV. */
    private val PROFILE_KEYS = listOf("torrent-history", "saved", "searches", "episodes", "intros", "aired-counts", GENRES_KEY)
    private const val SETTINGS = "settings"

    /** What a phone can pick to send to a TV: a label, and the keys it covers. */
    val GROUPS = linkedMapOf(
        "Settings and addons" to setOf(SETTINGS),
        "History and resume points" to setOf("torrent-history", "intros"),
        "My List, searches and home genres" to setOf("saved", "searches", "episodes", "aired-counts", GENRES_KEY),
    )

    /** The v1 library export, for sending to a TV. [only]: just those keys; null is every v1 key. */
    fun export(now: Long = System.currentTimeMillis(), only: Set<String>? = null): String {
        val data = JSONObject()
        PROFILE_KEYS.filter { only == null || it in only }.forEach { k -> Kv.get(k)?.let { data.put(k, it) } }
        if (only == null || SETTINGS in only) Kv.global(SETTINGS)?.let { data.put(SETTINGS, it) }
        return JSONObject().put("app", "watchly").put("version", 1).put("at", now).put("data", data).toString()
    }

    /**
     * The full backup: every stored key across every profile and the device, as one file. This is what the phone backs
     * up, so [restore] of it rebuilds the whole app. Secrets stay out (see the object's note).
     */
    fun exportAll(now: Long = System.currentTimeMillis()): String {
        val prefs = JSONObject()
        Kv.allEntries().forEach { (k, v) -> prefs.put(k, v) }
        return JSONObject().put("app", "watchhub").put("version", 2).put("at", now).put("prefs", prefs).toString()
    }

    /** Only known keys, and only values that are JSON themselves: a picked v1 file is untrusted. */
    fun parse(text: String): List<Pair<String, String>> {
        val file = runCatching { JSONObject(text) }.getOrNull()
        val data = file?.optJSONObject("data")
        if (file?.optString("app") != "watchly" || data == null) throw IllegalArgumentException("That file is not a Watchly backup")
        val pairs = (PROFILE_KEYS + SETTINGS).mapNotNull { k ->
            val v = data.opt(k) as? String ?: return@mapNotNull null
            val json = runCatching { org.json.JSONTokener(v).nextValue() }.getOrNull()
            if (json is JSONObject || json is org.json.JSONArray) k to v else null
        }
        if (pairs.isEmpty()) throw IllegalArgumentException("That backup is empty")
        return pairs
    }

    /**
     * Restores either shape, chosen by the file itself. A full (v2) file replaces every key it holds; a v1 file restores
     * its library keys into the profile in use. Returns how many keys came back. The caller reloads any screen-level
     * stores it owns (CloudStream, YouTube) — this reloads the ones that live in core.
     */
    fun restore(text: String): Int {
        val file = runCatching { JSONObject(text) }.getOrNull() ?: throw IllegalArgumentException("That file isn't a backup")
        if (file.optInt("version") >= 2 && file.optString("app") == "watchhub") {
            val prefs = file.optJSONObject("prefs") ?: throw IllegalArgumentException("That backup is empty")
            // A picked file is untrusted: take only string values, as the store holds.
            val entries = prefs.keys().asSequence().mapNotNull { k -> (prefs.opt(k) as? String)?.let { k to it } }.toMap()
            if (entries.isEmpty()) throw IllegalArgumentException("That backup is empty")
            Kv.putAll(entries)
            reloadCore()
            return entries.size
        }
        // An older Watchly (v1) backup: the library keys for the profile in use.
        val pairs = parse(text)
        pairs.forEach { (k, v) -> if (k == SETTINGS) Kv.setGlobal(k, v) else Kv.set(k, v) }
        reloadCore()
        return pairs.size
    }

    /** Re-reads the core singletons from the store after a restore so the change shows without a restart. */
    private fun reloadCore() {
        Profiles.load()
        History.load()
        SavedStore.load()
        SettingsStore.load()
        // The addons live inside the settings JSON.
        Addons.load()
        TorBox.load()
    }
}

/* ---------------------------------------------------------- new episodes */

/**
 * Followed series with episodes out since they were last looked at: a count of aired
 * episodes per show, taken the first time a show is seen and again whenever its page
 * opens. Checked when Home builds, off the metadata's day-long cache.
 */
object NewEpisodes {
    private const val KEY = "aired-counts"
    /** Each show is one /meta request on a cold cache. */
    private const val MAX_SHOWS = 25

    data class Fresh(val title: Title, val count: Int)

    private val _freshShows = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The followed shows (by imdb) that have episodes out since last seen, for a "NEW" tag on their cards wherever they
     * appear. Filled each time Home checks [fresh], and a show drops out the moment its page is opened ([markSeen]).
     */
    val freshShows: StateFlow<Set<String>> = _freshShows

    private fun day() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** Specials (season 0) are not new episodes, and Cinemeta lists episodes ahead of their air date. */
    fun airedCount(t: Title, now: Long = System.currentTimeMillis()): Int {
        val fmt = day()
        return t.episodes.count { e ->
            e.season > 0 && e.released?.take(10)?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }?.let { it <= now } == true
        }
    }

    /** Which titles moved past their baseline, and the baselines to keep. */
    fun compare(titles: List<Title>, known: Map<String, Int>, now: Long = System.currentTimeMillis()): Pair<List<Fresh>, Map<String, Int>> {
        val fresh = mutableListOf<Fresh>()
        val next = known.toMutableMap()
        for (t in titles) {
            if (t.episodes.isEmpty()) continue
            val aired = airedCount(t, now)
            val seen = known[t.imdb]
            if (seen == null) next[t.imdb] = aired else if (aired > seen) fresh += Fresh(t, aired - seen)
        }
        return fresh to next
    }

    private fun read(): Map<String, Int> = runCatching {
        val o = JSONObject(Kv.get(KEY) ?: "{}")
        o.keys().asSequence().associateWith { o.optInt(it) }
    }.getOrDefault(emptyMap())

    private fun write(counts: Map<String, Int>) = Kv.set(KEY, JSONObject(counts).toString())

    suspend fun fresh(imdbs: List<String>): List<Fresh> {
        val ids = imdbs.distinct().take(MAX_SHOWS)
        if (ids.isEmpty()) return emptyList()
        val titles = ids.mapNotNull { Meta.title(it, "tv") }
        val known = read()
        val (fresh, next) = compare(titles, known)
        if (next.size != known.size) write(next)
        _freshShows.value = fresh.map { it.title.imdb }.toSet()
        return fresh
    }

    /** Seen what is out. Only with the full episode list — a shelf row has none, and a zero baseline would make every episode new. */
    fun markSeen(t: Title) {
        if (!t.isSeries || t.episodes.isEmpty()) return
        val known = read()
        val aired = airedCount(t)
        if (known[t.imdb] != aired) write(known + (t.imdb to aired))
        // Opened, so it's no longer new to the viewer: drop its tag at once.
        if (t.imdb in _freshShows.value) _freshShows.value = _freshShows.value - t.imdb
    }
}
