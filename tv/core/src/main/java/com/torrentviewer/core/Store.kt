package com.torrentviewer.core

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/* ------------------------------------------------------------------ JSON */

/** org.json hands back "" or "null" for a missing field; this is null. */
fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

fun JSONObject.strings(key: String): List<String> =
    optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.numbers(key: String): Map<Int, Double> =
    optJSONObject(key)?.let { o -> o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.optDouble(k) } }.toMap() }.orEmpty()

private fun Map<Int, Double>.json() = JSONObject().also { o -> forEach { (k, v) -> o.put(k.toString(), v) } }

/* ------------------------------------------------------------------ store */

/**
 * Key/value storage, with the Expo build's keys and JSON shapes so its data imports
 * as-is. Everything a viewer accumulates is namespaced by profile; the first profile
 * keeps the bare keys. The guest writes to memory only and is forgotten on exit.
 */
object Kv {
    private lateinit var prefs: SharedPreferences
    private var profile = ""
    private var guest = false
    private val memory = HashMap<String, String>()
    private lateinit var cacheDir: java.io.File

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("watchly", Context.MODE_PRIVATE)
        cacheDir = java.io.File(context.filesDir, "meta-cache").apply { mkdirs() }
        // What older builds kept here. Once gone this finds nothing.
        prefs.all.keys.filter { it.startsWith("meta:") }.takeIf { it.isNotEmpty() }?.let { old ->
            prefs.edit().apply { old.forEach(::remove) }.apply()
        }
        importExpo(context)
        Secrets.init(context)
        TorBox.load()
    }

    fun useProfile(id: String, isGuest: Boolean) {
        profile = id
        guest = isGuest
        if (isGuest) memory.clear()
    }

    private fun at(key: String) = if (profile.isNotEmpty()) "$key@$profile" else key

    /** The first profile, which has what was here before profiles. */
    val onBareKeys get() = profile.isEmpty()

    /** Per-profile. */
    fun get(key: String): String? = at(key).let { if (guest) memory[it] else prefs.getString(it, null) }

    fun set(key: String, value: String?) {
        val k = at(key)
        if (guest) {
            if (value == null) memory.remove(k) else memory[k] = value
            return
        }
        prefs.edit().apply { if (value == null) remove(k) else putString(k, value) }.apply()
    }

    /** Shared across profiles — the profile list itself, settings, caches. */
    fun global(key: String): String? = prefs.getString(key, null)

    fun setGlobal(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    private fun cacheFile(key: String) =
        java.io.File(cacheDir, java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })

    /**
     * Big and rebuilt from the network: a file each. The prefs rewrite everything they hold on every
     * change, so with shelves in them each saved resume point serialised megabytes on a 2GB TV.
     */
    fun cached(key: String): String? = runCatching {
        cacheFile(key).takeIf { it.exists() }?.also {
            // Touch it so the sweep's least-recently-used order reflects reads, not just writes. The TTL itself is the
            // "at" stamp inside the file, not this mtime, so re-touching never makes a stale copy look fresh.
            it.setLastModified(System.currentTimeMillis())
        }?.readText()
    }.getOrNull()

    fun cache(key: String, value: String) {
        runCatching {
            val file = cacheFile(key)
            val fresh = java.io.File(file.path + ".new").apply { writeText(value) }
            fresh.renameTo(file)
        }
    }

    /** How much the meta-cache holds on disk right now, in bytes. */
    fun metaCacheBytes(): Long = runCatching { cacheDir.listFiles()?.sumOf { it.length() } ?: 0L }.getOrDefault(0L)

    /**
     * Trim the meta-cache to [capBytes] and drop anything abandoned longer than [maxAgeMs], by [cacheEvictions]. Safe
     * to call off the main thread at launch: it only reads file stats and deletes, never touches what a fetch is writing
     * (those land under a ".new" name first). Default cap 64 MB, default age two weeks — twice the browse TTL, so a copy
     * is only evicted by age once it is well past being served stale.
     */
    fun sweepCache(capBytes: Long = 64L * 1024 * 1024, maxAgeMs: Long = 14L * 24 * 60 * 60 * 1000) {
        runCatching {
            val files = cacheDir.listFiles()?.filterNot { it.name.endsWith(".new") } ?: return
            val entries = files.map { CacheEntry(it.name, it.length(), it.lastModified()) }
            val drop = cacheEvictions(entries, System.currentTimeMillis(), capBytes, maxAgeMs).toHashSet()
            files.filter { it.name in drop }.forEach { it.delete() }
        }
    }

    /** Empty the whole meta-cache from disk (the in-memory copies are the caller's to clear). */
    fun clearMetaCache() {
        runCatching { cacheDir.listFiles()?.forEach { it.delete() } }
    }

    fun wipeProfile(id: String) {
        prefs.edit().apply { prefs.all.keys.filter { it.endsWith("@$id") }.forEach(::remove) }.apply()
    }

    fun globalKeys(): Set<String> = prefs.all.keys

    /**
     * Every stored key and its string value across every profile and the device-wide ones: the whole library in one
     * map, for a full backup. Non-string entries (the one-time migration flag) are left out; the big catalogue caches
     * live as files, not here, so they aren't in it. Reads the persisted store even in a guest session.
     */
    fun allEntries(): Map<String, String> = prefs.all.entries.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    /** Writes [entries] back into the persisted store as they are: a full restore. Existing keys are overwritten, others kept. */
    fun putAll(entries: Map<String, String>) {
        prefs.edit().apply { entries.forEach { (k, v) -> putString(k, v) } }.apply()
    }

    /**
     * One-time copy of the React Native build's AsyncStorage (SQLite "RKStorage"),
     * so an in-place upgrade keeps profiles, history and lists. Its cached
     * catalogues are skipped — they refetch.
     */
    private fun importExpo(context: Context) {
        if (prefs.getBoolean("imported-expo", false)) return
        val file = context.getDatabasePath("RKStorage")
        if (file.exists()) {
            runCatching {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT key, value FROM catalystLocalStorage", null).use { c ->
                        val edit = prefs.edit()
                        while (c.moveToNext()) {
                            val key = c.getString(0) ?: continue
                            if (key.startsWith("meta:")) continue
                            c.getString(1)?.let { edit.putString(key, it) }
                        }
                        edit.apply()
                    }
                }
            }
        }
        prefs.edit().putBoolean("imported-expo", true).apply()
    }
}

/* -------------------------------------------------------------- settings */

data class Settings(
    /** MB buffered before playback starts. */
    val prepareMb: Int = 1,
    /** Attach public trackers to bare magnets so metadata resolves faster. */
    val addTrackers: Boolean = true,
    /** MB of the film allowed on disk before it rolls over at the playhead; 0 is Auto, the free space. */
    val cacheCapMb: Int = 0,
    /** Genres to lead the home page with, in Cinemeta's spelling. */
    val genres: List<String> = emptyList(),
    /** libVLC from the start instead of Media3, which falls back to it on its own anyway. */
    val vlcPlayer: Boolean = false,
    /** Hand play-back to another app on the phone (VLC, MX Player…) when one is installed; WatchHub's own player if not. */
    val playExternal: Boolean = false,
    /** SubDL language code ("EN"): searched online, and a matching built-in track comes on by itself. Empty: off, English search. */
    val subLang: String = "",
    /** Audio track to prefer when a release carries several; empty is the file's default. */
    val audioLang: String = "",
    val subtitles: SubtitleStyle = SubtitleStyle(),
    /** Carried from one video to the next. */
    val playbackRate: Float = 1f,
    /** The player's picture mode, by label ("Best fit"…). */
    val playerScale: String = "Best fit",
    /** Stream by fetching the whole file rather than the next few minutes. */
    val wholeFile: Boolean = false,
    /** "system", "light" or "dark" — the phone's page; the TV is always dark. */
    val themeMode: String = "system",
    /** Jump past an episode's intro by itself, rather than offer the button. */
    val autoSkipIntro: Boolean = false,
    /** The phone's tab bar: "bar" along the bottom edge, or "pill" floating over the page. The TV ignores it. */
    val navStyle: String = "bar",
    /** The flat bar's word labels under each icon (the pill is icons only). On by default. The TV ignores it. */
    val navLabels: Boolean = true,
    /**
     * Show every tab in the bar. Off (default): the compact six — Home, Search, YouTube, Browser, Library, Settings —
     * in one row (Files lives in the Library heading, Addons in Settings). On: all eight, in two rows, as it was.
     */
    val navAllTabs: Boolean = true,
    /**
     * Combine YouTube and Browser into one tab-bar slot (off by default), to free a slot. The slot shows whichever of
     * the two you last used; a long-press on it flips to the other. The TV ignores it.
     */
    val navCombineWeb: Boolean = false,
    /** In the Sources split bar style, long-pressing the Sources circle opens Settings instead of showing a Settings icon. */
    val navCombineSourcesSettings: Boolean = true,
    /** The phone's main buttons' colour, a name from [ACCENT_SHADES]. The TV keeps its red. */
    val accent: String = "Red",
    /**
     * Black-and-white pills: the small chosen things — season tabs, filter pills, resolution rows — drop [accent]
     * for the opposite of the page ([monoPick]), so they turn with the theme. Play and the other main buttons keep
     * their colour (the owner's choice). Off by default; the TV ignores it.
     */
    val monoPills: Boolean = false,
    /**
     * The one stream source a sources list asks, by name — a Stremio addon's or a CloudStream provider's — as picked
     * from the filter pill on the list. Empty (the default, and always on the TV) asks every one of them. It touches
     * streams only: catalogues, Home's rows and search go on using every addon whatever this says.
     */
    val streamSource: String = "",
    /**
     * The phone's Home: the app's own rows (Cinemeta genres, IMDb charts, TMDB suggestions, watch orders) or,
     * off, only the viewer's own — Continue Watching, My List and their addons' catalogues.
     */
    val builtInHome: Boolean = true,
    /** Keep the Continue Watching row off the phone's Home. Off (default): the row shows when there's something to resume. */
    val hideResume: Boolean = false,
    /**
     * The phone's Home hero ([HERO_STYLES]): "slide" (the default) a carousel that slides through several titles; "stack"
     * the same titles as a swipeable fanned deck; "cover" a flanking carousel with the neighbours peeking left and right
     * of the centred poster. The hero is always a carousel now (the owner dropped the single still billboard); each seeds a
     * franchise's "watch order" journeys among the titles ([heroSlides]). A stored "" from an older build reads as "slide".
     */
    val heroStyle: String = "slide",
    /** Addon catalogues kept off Home, by their shelf key ([Addon.shelfKey]); the addon still gives streams. */
    val hiddenShelves: List<String> = emptyList(),
    /**
     * The order Home's addon rows are in, by shelf key, as the viewer arranged them in Settings — it overrides the
     * order an addon lists its own catalogues in. Keys it doesn't name (a catalogue the addon has only just added)
     * follow after, as the addon gives them, so a new list appears at the end rather than shuffling what's set.
     * A row hidden by [hiddenShelves] keeps its place here, so showing it again puts it back where it was.
     */
    val shelfOrder: List<String> = emptyList(),
    /** Addon groups folded shut in Settings → Home, by [Addon.rowKey]; remembered between runs (the owner's ask). */
    val foldedAddons: List<String> = emptyList(),
    /**
     * The phone's one-tap Download: what it prefers, in order, before the lightest file. "" is any.
     * Preferences, not filters — the nearest match is always taken.
     */
    /** The resolution one-tap and season downloads aim for; 1080p by default. The nearest found is taken when there's
     *  none at it. (There is no "Auto" any more — the chooser lists 4K down to 240p.) */
    val dlQuality: String = "1080p",
    val dlCodec: String = "x265",
    val dlFormat: String = "MKV",
    val dlSubs: Boolean = false,
    /** "Torrent", "Link" or "" for either. */
    val dlSource: String = "",
    /** One-tap and season downloads: a direct link before a torrent, unless it's over 1.5× the lightest torrent's size. */
    val dlDirect: Boolean = true,
    /**
     * What Play streams at (Settings → Playback), apart from [dlQuality]: "4K", "1080p", "720p", "480p", or "" for
     * Auto — 1080p on Wi-Fi, 720p on mobile data ([streamTarget]). The nearest is taken when there's none at it.
     */
    val streamQuality: String = "",
    /** What Tube opens a video at ([TUBE_QUALITIES]): "" for Auto (YouTube's adaptive stream), else that height or the nearest. */
    val tubeQuality: String = "",
    /** Plain surfaces throughout: the same colours, no frosted grain ([Ink.plain]). */
    val plainSurfaces: Boolean = false,
    /** Spotify-style colourful multi-hue background gradient preset ("" for off). */
    val bgGradient: String = "",
    /** Eliminate vertical gaps between source cards so they join into one continuous sheet. */
    val joinedSources: Boolean = false,
    /** Full-width YouTube-style episode thumbnails with larger play and action icons. */
    val largeEpisodeCards: Boolean = false,
    /** Track watch progress, episode eye badges, and manual watched state. */
    val trackWatchHistory: Boolean = true,
    /** Require the Lock PIN before manually toggling an episode's watched eye icon. */
    val lockWatchTracking: Boolean = false,
    /** Optional user-hosted sync server URL (blank = local only, zero network calls). */
    val syncServerUrl: String = "",
    /** Optional sync code (6–32 chars, blank = disabled). */
    val syncCode: String = "",
    /** Epoch ms of the last completed cloud sync. */
    val syncLastAt: Long = 0L,
    val pillButtons: Boolean = false,
    val seasonTextTabs: Boolean = false,
    val monoPipes: Boolean = false,
    val streamWaitSeconds: Int = 15,
    /** The phone's AI search: which service ([AiProvider] id, "" for none) and its model ("" for the service's default). */
    val aiProvider: String = "",
    val aiModel: String = "",
    /** The phone's plugins: names looked up over HTTPS ("cloudflare", "google"), past a provider's DNS blocks; "" is the system's. */
    val secureDns: String = "",
    /** The phone's sources lists: torrents with fewer than 10 seeds left out (they rarely finish), unless shown by hand. */
    val hideFewSeeds: Boolean = true,
    /**
     * The phone's releases left out everywhere, never listed or picked for a download: "q:4K", "q:Auto" (no
     * fixed resolution), "c:x264", "c:Unknown", "f:HLS", "f:Other"… — resolution, codec and format.
     */
    val leaveOut: List<String> = emptyList(),
    /**
     * How many file (link) downloads run at once (Settings → Downloads); the rest queue and start as these finish. More
     * can be faster, but some file hosts refuse a phone pulling many at once. 1–8.
     */
    val simultaneousDownloads: Int = 2,
    /** Which resolutions a season batch downloads by default (Settings → Preferred download); empty is the smart per-episode pick. */
    val batchResolutions: Set<String> = emptySet(),
    /**
     * Source rows show the fuller "community" quality chips (resolution, HDR/DV, codec, audio, source) instead of the
     * default plain quality tags (Settings → Appearance). Off by default. The TV ignores it.
     */
    val qualityChips: Boolean = false,
    /** With [qualityChips] on, show the chip set as plain pipe-separated text (colours kept, no plates). Off by default. */
    val badgesPlain: Boolean = false,
    /**
     * Keep finished downloads out of the Gallery and hidden from file managers' default view: the phone app saves them
     * under a dot-prefixed folder (".WatchHub") with a .nomedia marker instead of the shared, visible "Grabber!" folder.
     * Off by default (downloads stay shown, in the shared folder). The TV ignores it.
     */
    val hideDownloads: Boolean = false,
)

/** Subtitle text; [size] is one of [SUB_SIZES]' keys. The Expo build's names and values. */
data class SubtitleStyle(val size: String = "normal", val yellow: Boolean = false, val box: Boolean = false)

/** libVLC's relative font size: the screen height divided by this, so smaller is bigger. */
val SUB_SIZES = linkedMapOf("small" to 20, "normal" to 16, "large" to 12, "huge" to 9)

/** One size up (+1) or down (−1), stopping at the ends. */
fun SubtitleStyle.resized(step: Int): SubtitleStyle {
    val sizes = SUB_SIZES.keys.toList()
    return copy(size = sizes[(sizes.indexOf(size) + step).coerceIn(0, sizes.lastIndex)])
}

/** A size step from the player, kept for the next film too. */
fun SettingsStore.resizeSubtitles(step: Int): SubtitleStyle =
    value.value.let { s -> s.subtitles.resized(step).also { save(s.copy(subtitles = it)) } }

/** 0 is Auto. */
val CACHE_CAPS = listOf(0, 2048, 4096, 8192, 16384)

fun cacheCapLabel(mb: Int) = if (mb == 0) "Auto" else "${mb / 1024} GB"

/** One file in the meta-cache, for the sweep: its name, size in bytes and when it was last read or written. */
data class CacheEntry(val id: String, val bytes: Long, val touchedAt: Long)

/**
 * Which meta-cache files to delete to keep it within bounds, given everything in it. First everything last touched
 * more than [maxAgeMs] ago (long abandoned, past any serve-stale window); then, if what is left still exceeds
 * [capBytes], the least-recently-touched until it fits. Pure, so it is unit-tested; the caller does the deleting.
 */
fun cacheEvictions(entries: List<CacheEntry>, nowMs: Long, capBytes: Long, maxAgeMs: Long): List<String> {
    val old = entries.filter { nowMs - it.touchedAt > maxAgeMs }.map { it.id }.toMutableList()
    val oldSet = old.toHashSet()
    var total = entries.filter { it.id !in oldSet }.sumOf { it.bytes }
    if (capBytes > 0 && total > capBytes) {
        for (e in entries.filter { it.id !in oldSet }.sortedBy { it.touchedAt }) {
            if (total <= capBytes) break
            old += e.id
            total -= e.bytes
        }
    }
    return old
}

internal const val GENRES_KEY = "genres"

object SettingsStore {
    private val _value = MutableStateFlow(Settings())
    val value: StateFlow<Settings> = _value

    /** Again at each change of profile, for its favourite genres. */
    fun load() {
        val device = fromJson(runCatching { JSONObject(Kv.global("settings") ?: "{}") }.getOrDefault(JSONObject()))
        _value.value = device.copy(genres = ownGenres(device.genres))
        // In the same stored object, so it comes back with a restored backup too.
        Addons.load()
    }

    /** Each profile's own. [shared] is the list from when the device had one; the first profile keeps it. */
    private fun ownGenres(shared: List<String>): List<String> =
        Kv.get(GENRES_KEY)?.let { stored -> runCatching { JSONArray(stored).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull() }
            ?: if (Kv.onBareKeys) shared else emptyList()

    /** Also what a backup restores, so nothing in it is trusted to be in range. */
    fun fromJson(o: JSONObject) = Settings(
        prepareMb = o.optInt("prepareMb", 1).coerceAtLeast(1),
        addTrackers = o.optBoolean("addTrackers", true),
        // Renamed from cacheCapMb so the fixed 4 GB everyone had saved gives way to Auto once.
        cacheCapMb = o.optInt("cacheMb", 0).takeIf { it in CACHE_CAPS } ?: 0,
        genres = o.strings("genres"),
        vlcPlayer = o.optBoolean("vlcPlayer", false),
        playExternal = o.optBoolean("playExternal", false),
        subLang = o.optString("subLang", ""),
        audioLang = o.optString("audioLang", ""),
        subtitles = SubtitleStyle(
            size = o.optString("subSize").takeIf { it in SUB_SIZES } ?: "normal",
            yellow = o.optString("subColor") == "yellow",
            box = o.optBoolean("subBackground", false),
        ),
        playbackRate = o.optDouble("playbackRate", 1.0).toFloat().takeIf { it in 0.25f..4f } ?: 1f,
        playerScale = o.optString("playerScale", "Best fit").ifBlank { "Best fit" },
        wholeFile = o.optBoolean("streamWholeFile", false),
        themeMode = o.optString("themeMode").takeIf { it == "light" || it == "dark" || it == "amoled" }?.let { if (it == "dark" && Kv.global("preferAmoled") == "1") "amoled" else it } ?: "system",
        autoSkipIntro = o.optBoolean("autoSkipIntro", false),
        navStyle = o.optString("navStyle").takeIf { it == "pill" || it == "capsule" || it == "split" || it == "split_sources" } ?: "bar",
        navLabels = o.optBoolean("navLabels", true),
        navAllTabs = o.optBoolean("navAllTabs", true),
        navCombineWeb = o.optBoolean("navCombineWeb", false),
        navCombineSourcesSettings = o.optBoolean("navCombineSourcesSettings", true),
        accent = o.optString("accent").takeIf { n -> ACCENT_SHADES.any { it.first == n } } ?: "Red",
        monoPills = o.optBoolean("monoPills", false),
        streamSource = o.optString("streamSource"),
        builtInHome = o.optBoolean("builtInHome", true),
        hideResume = o.optBoolean("hideResume", false),
        heroStyle = o.optString("heroStyle").takeIf { it in HERO_STYLES } ?: "slide",
        hiddenShelves = o.strings("hiddenShelves"),
        shelfOrder = o.strings("shelfOrder"),
        foldedAddons = o.strings("foldedAddons"),
        // An older empty value meant the old "Auto"; migrate it to the 1080p default now that Auto is gone.
        dlQuality = (if (o.has("dlQuality")) o.optString("dlQuality") else "1080p").ifEmpty { "1080p" },
        dlCodec = if (o.has("dlCodec")) o.optString("dlCodec") else "x265",
        dlFormat = if (o.has("dlFormat")) o.optString("dlFormat") else "MKV",
        dlSubs = o.optBoolean("dlSubs"),
        dlSource = o.optString("dlSource"),
        dlDirect = o.optBoolean("dlDirect", true),
        streamQuality = o.optString("streamQuality").takeIf { it in STREAM_QUALITIES }.orEmpty(),
        tubeQuality = o.optString("tubeQuality").takeIf { it in TUBE_QUALITIES }.orEmpty(),
        plainSurfaces = o.optBoolean("plainSurfaces", false),
        bgGradient = o.optString("bgGradient"),
        joinedSources = o.optBoolean("joinedSources", false),
        largeEpisodeCards = o.optBoolean("largeEpisodeCards", false),
        trackWatchHistory = o.optBoolean("trackWatchHistory", true),
        lockWatchTracking = o.optBoolean("lockWatchTracking", false),
        syncServerUrl = o.optString("syncServerUrl"),
        syncCode = o.optString("syncCode"),
        syncLastAt = o.optLong("syncLastAt", 0L),
        pillButtons = o.optBoolean("pillButtons", false),
        seasonTextTabs = o.optBoolean("seasonTextTabs", false),
        monoPipes = o.optBoolean("monoPipes", false),
        streamWaitSeconds = o.optInt("streamWaitSeconds", 15).coerceIn(3, 120),
        aiProvider = o.optString("aiProvider"),
        aiModel = o.optString("aiModel"),
        secureDns = o.optString("secureDns"),
        hideFewSeeds = o.optBoolean("hideFewSeeds", true),
        leaveOut = o.strings("leaveOut"),
        simultaneousDownloads = o.optInt("simultaneousDownloads", 2).coerceIn(1, 8),
        batchResolutions = o.strings("batchResolutions").toSet(),
        qualityChips = o.optBoolean("qualityChips", false),
        badgesPlain = o.optBoolean("badgesPlain", false),
        hideDownloads = o.optBoolean("hideDownloads", false),
    )

    /** Over what is stored, not instead of it: the TV and the phone each keep fields the other never reads. */
    /** Returns "amoled" when Pitch black (AMOLED) was last chosen, otherwise "dark". */
    fun darkMode(): String = if (Kv.global("preferAmoled") == "1") "amoled" else "dark"

    fun save(next: Settings) {
        _value.value = next
        val o = runCatching { JSONObject(Kv.global("settings") ?: "{}") }.getOrDefault(JSONObject())
        o.put("prepareMb", next.prepareMb).put("addTrackers", next.addTrackers)
            .put("cacheMb", next.cacheCapMb).put("vlcPlayer", next.vlcPlayer).put("playExternal", next.playExternal)
            .put("subLang", next.subLang).put("audioLang", next.audioLang)
            .put("subSize", next.subtitles.size).put("subColor", if (next.subtitles.yellow) "yellow" else "white").put("subBackground", next.subtitles.box)
            .put("playbackRate", next.playbackRate.toDouble()).put("playerScale", next.playerScale).put("streamWholeFile", next.wholeFile).put("themeMode", next.themeMode).put("autoSkipIntro", next.autoSkipIntro).put("navStyle", next.navStyle).put("navLabels", next.navLabels).put("navAllTabs", next.navAllTabs).put("navCombineWeb", next.navCombineWeb).put("navCombineSourcesSettings", next.navCombineSourcesSettings).put("accent", next.accent).put("monoPills", next.monoPills).put("streamSource", next.streamSource)
            .put("builtInHome", next.builtInHome).put("hideResume", next.hideResume).put("heroStyle", next.heroStyle).put("hiddenShelves", JSONArray(next.hiddenShelves)).put("shelfOrder", JSONArray(next.shelfOrder)).put("foldedAddons", JSONArray(next.foldedAddons))
            .put("dlQuality", next.dlQuality).put("dlCodec", next.dlCodec).put("dlFormat", next.dlFormat).put("dlSubs", next.dlSubs).put("dlSource", next.dlSource).put("dlDirect", next.dlDirect).put("streamQuality", next.streamQuality).put("tubeQuality", next.tubeQuality).put("plainSurfaces", next.plainSurfaces).put("bgGradient", next.bgGradient).put("joinedSources", next.joinedSources).put("largeEpisodeCards", next.largeEpisodeCards).put("trackWatchHistory", next.trackWatchHistory).put("lockWatchTracking", next.lockWatchTracking).put("syncServerUrl", next.syncServerUrl).put("syncCode", next.syncCode).put("syncLastAt", next.syncLastAt).put("pillButtons", next.pillButtons).put("seasonTextTabs", next.seasonTextTabs).put("monoPipes", next.monoPipes).put("streamWaitSeconds", next.streamWaitSeconds).put("aiProvider", next.aiProvider).put("aiModel", next.aiModel)
            .put("secureDns", next.secureDns).put("hideFewSeeds", next.hideFewSeeds).put("leaveOut", JSONArray(next.leaveOut)).put("simultaneousDownloads", next.simultaneousDownloads).put("batchResolutions", JSONArray(next.batchResolutions.toList())).put("qualityChips", next.qualityChips).put("badgesPlain", next.badgesPlain).put("hideDownloads", next.hideDownloads)
        if (next.themeMode == "amoled") Kv.setGlobal("preferAmoled", "1")
        else if (next.themeMode == "dark") Kv.setGlobal("preferAmoled", "0")
        Kv.setGlobal("settings", o.toString())
        Kv.set(GENRES_KEY, JSONArray(next.genres).toString())
    }
}

/**
 * What the viewer types in that is theirs alone — their SubDL key. AES-GCM under a key that
 * is made in the Android Keystore and never leaves it; only the ciphertext is stored, in a
 * prefs file of its own, out of the settings. If it ever stops decrypting it reads as unset.
 */
object Secrets {
    private const val ALIAS = "watchly-secrets"
    private const val IV = 12
    private lateinit var prefs: SharedPreferences
    private val _subdl = MutableStateFlow("")
    val subdl: StateFlow<String> = _subdl
    private val _mdblist = MutableStateFlow("")
    val mdblist: StateFlow<String> = _mdblist

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("watchly-secrets", Context.MODE_PRIVATE)
        _subdl.value = read("subdl").orEmpty()
        _mdblist.value = read("mdblist").orEmpty()
    }

    /** Blank forgets it. */
    fun setSubdl(key: String) {
        val k = key.trim()
        write("subdl", k.ifEmpty { null })
        _subdl.value = k
    }

    /** Blank forgets it. */
    fun setMdblist(key: String) {
        val k = key.trim()
        write("mdblist", k.ifEmpty { null })
        _mdblist.value = k
    }

    /** Anything else kept the same way — Stremio's tokens, one entry per profile. Null forgets it. */
    fun get(name: String): String? = read(name)

    fun put(name: String, value: String?) = write(name, value)

    private fun keystoreKey(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val spec = android.security.keystore.KeyGenParameterSpec.Builder(
            ALIAS, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private fun write(name: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(name).apply()
            return
        }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, keystoreKey()) }
        val blob = cipher.iv + cipher.doFinal(value.toByteArray())
        prefs.edit().putString(name, android.util.Base64.encodeToString(blob, android.util.Base64.NO_WRAP)).apply()
    }

    private fun read(name: String): String? = runCatching {
        val blob = android.util.Base64.decode(prefs.getString(name, null) ?: return null, android.util.Base64.NO_WRAP)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(javax.crypto.Cipher.DECRYPT_MODE, keystoreKey(), javax.crypto.spec.GCMParameterSpec(128, blob, 0, IV)) }
        String(cipher.doFinal(blob, IV, blob.size - IV))
    }.getOrNull()
}

/* -------------------------------------------------------------- profiles */

/** [kids]: sees only family titles, and can't search torrents or open magnets itself — see [Kids]. */
data class Profile(val id: String, val name: String, val colour: String, val icon: String? = null, val pin: String? = null, val kids: Boolean = false) {
    val isGuest get() = id == GUEST.id
}

val GUEST = Profile("guest", "Guest", "#5b6472")

/** A fixed set, so profiles are told apart by colour as much as by name. */
val COLOURS = listOf("#e50914", "#2b8cff", "#f5a623", "#3ecf8e", "#a855f7", "#ff6b6b")

object Profiles {
    private val _list = MutableStateFlow<List<Profile>>(emptyList())
    val list: StateFlow<List<Profile>> = _list

    fun load() {
        _list.value = runCatching {
            JSONArray(Kv.global("profiles") ?: "[]").objects().map {
                Profile(it.optString("id"), it.optString("name"), it.str("colour") ?: COLOURS[0], it.str("icon"), it.str("pin"), it.optBoolean("kids"))
            }
        }.getOrDefault(emptyList())
    }

    private fun write(next: List<Profile>) {
        _list.value = next
        Kv.setGlobal(
            "profiles",
            JSONArray(next.map { JSONObject().put("id", it.id).put("name", it.name).put("colour", it.colour).put("icon", it.icon).put("pin", it.pin).put("kids", it.kids) }).toString(),
        )
    }

    /** The very first takes the bare keys, so a library from before profiles survives. */
    fun add(name: String, icon: String, colour: String, kids: Boolean = false): Profile {
        val list = _list.value
        val profile = Profile(
            id = if (list.isEmpty()) "" else "p${System.currentTimeMillis().toString(36)}",
            name = name.trim().ifBlank { "Me" },
            colour = colour,
            icon = icon,
            kids = kids,
        )
        write(list + profile)
        return profile
    }

    fun edit(id: String, name: String, icon: String, colour: String, kids: Boolean) =
        write(_list.value.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }, icon = icon, colour = colour, kids = kids) else it })

    /** Four digits sets a lock; anything else clears it. A lock, not security. */
    fun setPin(id: String, pin: String) {
        val clean = pin.filter(Char::isDigit).take(4)
        write(_list.value.map { if (it.id == id) it.copy(pin = clean.takeIf { c -> c.length == 4 }) else it })
    }

    fun remove(id: String) {
        write(_list.value.filter { it.id != id })
        Kv.wipeProfile(id)
        Stremio.forget(id)
        WATCH_TRACKERS.forEach { it.forget(id) }
    }
}

/* --------------------------------------------------------------- history */

data class StoredFile(val index: Int, val name: String, val size: Long, val isVideo: Boolean, val isSubtitle: Boolean, val path: String?)

data class SavedSub(val path: String, val label: String)

/** One torrent ever opened, and where each of its files was left. */
data class Item(
    /** Magnet, URL or local .torrent path — the identity. */
    val uri: String,
    val title: String,
    /** Last opened, ms. */
    val at: Long,
    val torrentName: String? = null,
    val files: List<StoredFile>? = null,
    val lastFileIndex: Int? = null,
    /** Seconds, per file index. */
    val positions: Map<Int, Double> = emptyMap(),
    val durations: Map<Int, Double> = emptyMap(),
    /** Where the player was reading at the resume point, 0–1 of the file's bytes. */
    val byteAts: Map<Int, Double> = emptyMap(),
    val subtitles: Map<Int, List<SavedSub>> = emptyMap(),
    val imdb: String? = null,
    val kind: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    /** "The Matrix", not "The.Matrix.1999.1080p.BluRay.x264-GRP". */
    val titleName: String? = null,
    /** The swarm when this release was picked from search; null if opened another way. */
    val seeders: Int? = null,
    /** [files] are numbered as TorBox listed them, not as libtorrent does — see [Watch]. */
    val torboxFiles: Boolean = false,
    /** When each file's spot was last saved, ms: which of a title's releases was played last. */
    val played: Map<Int, Long> = emptyMap(),
    /** For an addon's debrid link: the manifest link of the addon it came from — see [Addons.stillServes]. */
    val addon: String? = null,
    /** What a direct link's server wants with every request (proxyHeaders, a plugin's Referer), so it resumes too. */
    val headers: Map<String, String> = emptyMap(),
    /** A direct link's MIME type when the link can't say (HLS without .m3u8). */
    val mime: String? = null,
) {
    val label get() = titleName ?: title

    /** When this file was last played; an entry from before this was kept says when it was opened. */
    fun playedAt(index: Int): Long = played[index] ?: at

    /** When anything in it was last played. */
    val lastPlayed: Long get() = lastFileIndex?.let(::playedAt) ?: at

    /** 0–1 through the last file played. */
    val ratio: Double
        get() {
            val i = lastFileIndex ?: return 0.0
            val at = positions[i] ?: return 0.0
            val of = durations[i] ?: return 0.0
            return if (of > 0) at / of else 0.0
        }

    /**
     * [runtime] stands in for a file not played far enough to know its length, as a release the
     * spot was carried over to: at 0 an 86GB resume aimed at the start, and only went for its spot
     * 35s in, once the player had loaded.
     */
    fun resumeRatio(index: Int, runtime: Double = 0.0): Double {
        val p = positions[index] ?: return 0.0
        val d = durations[index]?.takeIf { it > 0 } ?: runtime
        if (p <= 0 || d <= 0) return 0.0
        // Measured beats guessed: a 4K MKV resumed at 39% of its time was at 32%
        // of its bytes, so the time guess pre-buffered the wrong spot for 44s.
        return (byteAts[index] ?: (p / d)).coerceIn(0.0, 0.99)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("uri", uri).put("title", title).put("at", at)
        .put("torrentName", torrentName)
        .put("files", files?.let { fs ->
            JSONArray(fs.map { JSONObject().put("index", it.index).put("name", it.name).put("size", it.size).put("isVideo", it.isVideo).put("isSubtitle", it.isSubtitle).put("path", it.path) })
        })
        .put("lastFileIndex", lastFileIndex)
        .put("positions", positions.json())
        .put("durations", durations.json())
        .put("byteAts", byteAts.json())
        .put("subtitles", JSONObject().also { o ->
            subtitles.forEach { (k, v) -> o.put(k.toString(), JSONArray(v.map { JSONObject().put("path", it.path).put("label", it.label) })) }
        })
        .put("imdb", imdb).put("kind", kind).put("poster", poster).put("backdrop", backdrop).put("titleName", titleName)
        .put("seeders", seeders).put("torboxFiles", torboxFiles).put("addon", addon).put("mime", mime)
        .put("headers", JSONObject().also { o -> headers.forEach { (k, v) -> o.put(k, v) } })
        .put("played", JSONObject().also { o -> played.forEach { (k, v) -> o.put(k.toString(), v) } })

    companion object {
        fun from(o: JSONObject) = Item(
            uri = o.getString("uri"),
            title = o.optString("title"),
            at = o.optLong("at"),
            torrentName = o.str("torrentName"),
            files = o.optJSONArray("files")?.objects()?.map {
                StoredFile(it.optInt("index"), it.optString("name"), it.optLong("size"), it.optBoolean("isVideo"), it.optBoolean("isSubtitle"), it.str("path"))
            },
            lastFileIndex = if (o.has("lastFileIndex") && !o.isNull("lastFileIndex")) o.optInt("lastFileIndex") else null,
            positions = o.numbers("positions"),
            durations = o.numbers("durations"),
            byteAts = o.numbers("byteAts"),
            subtitles = o.optJSONObject("subtitles")?.let { s ->
                s.keys().asSequence().mapNotNull { k ->
                    k.toIntOrNull()?.let { i -> i to (s.optJSONArray(k)?.objects()?.map { SavedSub(it.optString("path"), it.optString("label")) }.orEmpty()) }
                }.toMap()
            }.orEmpty(),
            imdb = o.str("imdb"),
            kind = o.str("kind"),
            poster = o.str("poster"),
            backdrop = o.str("backdrop"),
            titleName = o.str("titleName"),
            seeders = if (o.has("seeders") && !o.isNull("seeders")) o.optInt("seeders") else null,
            torboxFiles = o.optBoolean("torboxFiles", false),
            addon = o.str("addon"),
            headers = o.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty(),
            mime = o.str("mime"),
            played = o.optJSONObject("played")?.let { p -> p.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to p.optLong(k) } }.toMap() }.orEmpty(),
        )
    }
}

/**
 * What a history entry is *of*: the title (by IMDb id, else the name before " · S01E02"),
 * so two releases of one film, or a show's episodes from several torrents, are one title.
 */
val Item.titleKey: String get() = imdb ?: titleName?.substringBefore(" · ")?.lowercase() ?: uri

/**
 * One entry per title, newest first — one card per film or show, wherever it was played from.
 * Of a title's entries, the one played last: a second release opened and closed at once must
 * not hide where the first one was left, nor an older one where the newest was.
 */
fun latestPerTitle(items: List<Item>): List<Item> =
    items.sortedByDescending { it.lastPlayed }.groupBy { it.titleKey }.values
        .map { group -> group.firstOrNull { it.ratio > 0.0 } ?: group.first() }
        .sortedByDescending { it.at }

/**
 * Where to start [fileName] of [target]: the spot another release of the same title (and, for a
 * series, the same episode) was left, if one was played after [since] — this release's own last
 * play, or -1 when it never was. One spot per title on a device, whichever release opens it.
 * In seconds, with that release's duration. By time, not bytes — releases differ in size.
 */
fun carryOver(items: List<Item>, target: Item, fileName: String, since: Long = -1L): Pair<Double, Double?>? {
    // Anime goes by its bare number ("One Piece - 1125"): without it, every such file was
    // "no episode" alike, and 1125 opened where 1124 was left.
    fun episodeOf(name: String): Any? = parseEpisode(name) ?: parseAbsolute(name)
    val ep = episodeOf(fileName)
    // A series file that says no episode can't be matched to anything.
    if (ep == null && target.kind == "tv") return null
    // Any file of another release that is this one — a pack's episode, not only the last it played.
    val (donor, i) = items.filter { it.uri != target.uri && it.titleKey == target.titleKey }.flatMap { d ->
        val files = if (ep == null) d.files?.filter { it.index == d.lastFileIndex } else d.files?.filter { episodeOf(it.name) == ep }
        files.orEmpty().filter { (d.positions[it.index] ?: 0.0) > 0.0 }.map { d to it.index }
    }.maxByOrNull { (d, i) -> d.playedAt(i) }?.takeIf { (d, i) -> d.playedAt(i) > since } ?: return null
    val duration = donor.durations[i]
    // Watched through is not a place to start a new copy from.
    if (duration != null && donor.positions[i]!! >= duration * 0.95) return null
    return donor.positions[i]!! to duration
}

/**
 * The episode a file in [list] is: by its S/E, else by its number. "Show S2 - 05" — or "- 05" in a
 * "Show Season 2" [folder] — is the fifth of season 2; a number past that season's end, or with no
 * season said ("One Piece - 1071", "Show S2 [29]"), counts through the show.
 */
fun episodeOfFile(list: List<Episode>, name: String, folder: String = ""): Episode? {
    parseEpisode(name)?.let { at -> return list.find { it.season == at.season && it.episode == at.episode } }
    val n = parseAbsolute(name) ?: return null
    (seasonSaid(name) ?: seasonSaid(folder))?.let { s ->
        list.find { it.season == s && it.episode == n }?.let { return it }
    }
    return absoluteNumbers(list).entries.find { it.value == n }?.key
}

/**
 * Which episode file [index] of this release is. A release of one file is the episode it was played as
 * ([Item.titleName] says, "Show · S02E05"), whatever its name — an addon's link is often only "1080p".
 * Otherwise its name, its folder or the release's name, and its number through [episodes].
 */
fun Item.episodeAt(index: Int, episodes: List<Episode>): Ep? {
    if (files.orEmpty().size <= 1) titleName?.let(::parseEpisode)?.let { return it }
    val file = files?.find { it.index == index }
    val name = file?.name ?: title
    parseEpisode(name)?.let { return it }
    val folder = listOfNotNull(file?.path?.substringBeforeLast('/', ""), torrentName).joinToString(" ")
    return episodes.takeIf { it.isNotEmpty() }?.let { episodeOfFile(it, name, folder) }?.let { Ep(it.season, it.episode) }
}

/**
 * "Resume · 40m left" when [imdb] — or its episode [ep] — was left part-way, here or on Stremio
 * (a reinstall, another device); null when Play is the word. Pressing either resumes: [Watch] carries
 * the spot over. The time left only when it is known.
 */
fun resumeLabel(imdb: String, items: List<Item>, stremio: StremioLibrary, ep: Ep? = null): String? {
    val local = latestPerTitle(items.filter { it.imdb == imdb }).firstOrNull()?.takeIf { it.ratio > 0.02 && it.ratio < 0.95 }
        ?.takeIf { item -> ep == null || item.files?.find { it.index == item.lastFileIndex }?.name?.let(::parseEpisode) == ep }
    val leftSeconds = if (local != null) {
        val i = local.lastFileIndex!!
        (local.durations[i] ?: 0.0) - (local.positions[i] ?: 0.0)
    } else {
        val p = stremio.paused.find { it.imdb == imdb && it.ep == ep } ?: return null
        p.seconds?.takeIf { p.progress > 0 }?.let { it / (p.progress / 100) - it }
    }
    return "Resume" + (leftSeconds?.takeIf { it > 0 }?.let { "  ·  ${left(it)}" } ?: "")
}

/**
 * What a series' Play button offers: the episode last played if it was left part-way,
 * else the one after it. Null when nothing of [title] was played, or it was the last.
 */
fun continueEpisode(title: Title, items: List<Item>, stremio: StremioLibrary = StremioLibrary()): Episode? {
    val last = items.filter { it.imdb == title.imdb }.sortedByDescending { it.at }.firstNotNullOfOrNull { item ->
        val i = item.lastFileIndex ?: return@firstNotNullOfOrNull null
        item.episodeAt(i, title.episodes)?.let { at -> title.episodes.find { it.season == at.season && it.episode == at.episode } }?.let { it to item }
    } ?: return stremioContinue(title, stremio)
    val (ep, item) = last
    val i = item.lastFileIndex!!
    // Watched as Stremio is told: an episode left at its end credits is done, and Play goes on to the next.
    val done = item.durations[i]?.let { d -> d > 0 && (item.positions[i] ?: 0.0) >= d * WATCHED_AT } ?: false
    if (!done) return ep
    val inOrder = title.episodes.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.episode }))
    return inOrder.getOrNull(inOrder.indexOf(ep) + 1)
}

/** Nothing played here: Stremio's paused episode (newest first), else the one after the furthest it has as watched. */
private fun stremioContinue(title: Title, stremio: StremioLibrary): Episode? {
    stremio.paused.firstOrNull { it.imdb == title.imdb && it.ep != null }?.ep?.let { p ->
        title.episodes.find { it.season == p.season && it.episode == p.episode }?.let { return it }
    }
    val seen = stremio.episodes[title.imdb]?.takeIf { it.isNotEmpty() } ?: return null
    val inOrder = title.episodes.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.episode }))
    val furthest = inOrder.indexOfLast { Ep(it.season, it.episode) in seen }
    return if (furthest < 0) null else inOrder.getOrNull(furthest + 1)
}

/**
 * How far through each episode of [imdb] anyone got, 0–1 — the furthest of every release it was
 * played from, and of what Stremio has: watched is 1, paused its percent. A file is placed by its
 * name, its season and its number among [episodes] (anime), or — a release of one file, such as an
 * addon's link named "1080p" — by the episode it was played as: see [Item.episodeAt].
 */
fun episodeProgress(items: List<Item>, imdb: String, stremio: StremioLibrary = StremioLibrary(), episodes: List<Episode> = emptyList()): Map<Ep, Double> {
    val out = mutableMapOf<Ep, Double>()
    stremio.episodes[imdb]?.forEach { out[it] = 1.0 }
    for (p in stremio.paused) if (p.imdb == imdb && p.ep != null) out[p.ep] = maxOf(out[p.ep] ?: 0.0, p.progress / 100)
    for (item in items) if (item.imdb == imdb) for (file in item.files.orEmpty()) {
        val ep = item.episodeAt(file.index, episodes) ?: continue
        val at = item.positions[file.index] ?: continue
        val of = item.durations[file.index]?.takeIf { it > 0 } ?: continue
        out[ep] = maxOf(out[ep] ?: 0.0, (at / of).coerceIn(0.0, 1.0))
    }
    return out
}

/** Watched through, as Stremio is told: an anime's ending song isn't worth waiting through for the tick. */
fun isWatched(progress: Double) = progress >= WATCHED_AT

/**
 * Every episode of [season] that is out [today] (yyyy-MM-dd) has been watched through: the tick on a
 * season in a list. One not out yet doesn't hold it back, and a season with nothing out has none.
 */
/**
 * The episodes already out by [today] ("2026-11-17"): one with a later date is announced, not aired, and a season's
 * download must not go looking for it — the sites answer with a pack or another episode's file instead.
 * One with no date counts as out.
 */
fun airedBy(episodes: List<Episode>, today: String = isoNow().take(10)): List<Episode> =
    episodes.filter { it.released.isNullOrBlank() || it.released.take(10) <= today }

fun seasonWatched(episodes: List<Episode>, season: Int, seen: Map<Ep, Double>, today: String = isoNow().take(10)): Boolean {
    val out = episodes.filter { it.season == season && (it.released.isNullOrBlank() || it.released.take(10) <= today) }
    return out.isNotEmpty() && out.all { isWatched(seen[Ep(it.season, it.episode)] ?: 0.0) }
}

/**
 * What is fetched before the player gets the URL, in the order it will ask: the header, then for a
 * resume the file's last piece, then the resume point. A seek can't happen until the player has
 * read the index at the very end: left until after the start, that piece alone cost 10–12s, one
 * wait after another, where fetched here it comes in alongside the others.
 */
internal fun prerollTargets(first: Int, start: Int, count: Int, last: Int): List<Int> =
    (listOf(first) + (if (start != first) listOf(last) else emptyList()) + (start until start + count))
        .filter { it <= last }.distinct()

/**
 * When the player can open. It has work of its own before the first picture (the header, the index,
 * a seek), so it starts on that as soon as the header is here, while the rest still arrives. A new
 * start also waits for the viewer's buffer; a resume's spot is fetched meanwhile, and the player
 * blocks on it if it gets there first.
 */
internal fun readyToOpen(head: Long, headNeed: Long, start: Long, startNeed: Long, resuming: Boolean): Boolean =
    head >= headNeed && (resuming || start >= startNeed)

/**
 * The width of a narrow fetch: the one in use ([held]) until [wanted] is more than a quarter off it.
 * Wanted follows the download rate, and each new width re-applies the zone, which clears every deadline:
 * a 4K film went 15..24, 15..25, 15..26 and so on, 53 times in two minutes. Calibration knob.
 */
internal fun steadyWidth(held: Int, wanted: Int): Int =
    if (held > 0 && wanted >= held * 3 / 4 && wanted <= held * 5 / 4) held else wanted

/** One connected peer: what it has been asked for, and what it is delivering. */
internal data class PeerLoad(val ip: String, val queued: Int, val bytesPerSecond: Int)

/** Below this a peer holding requests may be sitting on them. Calibration knob: higher drops peers that were only slow. */
private const val STALLED_BYTES_PER_SECOND = 32 * 1024
/** And it must be this far behind the swarm's typical peer. Calibration knob, as above. */
private const val STALLED_SHARE = 4
private const val MAX_DROPPED_AT_ONCE = 4
/** Never thin a small swarm: the holder of a rare piece may be all there is. A torrent with 17 peers went down to 9. */
private const val MIN_PEERS_KEPT = 40

/**
 * Whom to drop when a piece hangs on its last blocks, slowest first. Asking again can't take a block
 * from a peer that holds it: a 2MB piece of a 2GB film sat 14s on its last two blocks at 2MB/s with
 * 94 peers connected. Dropped, a peer's requests go back to the swarm at once. [connected] is how
 * many are really there: [peers] also holds those still being dialled, 176 for 32 connected.
 *
 * Slow is measured against the swarm. Holding requests means a peer has unchoked us, so in a thin
 * swarm these are the very peers sending the film: at 470kB/s from 61 peers every one is under
 * 32KB/s, and dropping 20 of them left 13 peers at 155kB/s for a minute.
 */
internal fun stalledPeers(peers: List<PeerLoad>, connected: Int): List<String> {
    val sending = peers.map { it.bytesPerSecond }.filter { it > 0 }.sorted()
    val typical = sending.getOrElse(sending.size / 2) { 0 }
    val floor = minOf(STALLED_BYTES_PER_SECOND, typical / STALLED_SHARE)
    return peers.filter { it.queued > 0 && it.bytesPerSecond < floor }
        .sortedBy { it.bytesPerSecond }
        .take(minOf(MAX_DROPPED_AT_ONCE, connected - MIN_PEERS_KEPT).coerceAtLeast(0))
        .map { it.ip }
        .distinct()
}

/** A seek lands on the keyframe before the spot, and those can be seconds apart. */
private const val KEYFRAME_SECONDS = 5.0

/**
 * The byte the picture is at, from the one the player is reading: it reads up to 30s or 64MB ahead
 * of what is on screen. Saved as read, a resume fetched pieces 4 past where the seek landed.
 * [read] below 0 is nothing measured.
 */
fun playheadRatio(read: Double, aheadSeconds: Double, duration: Double): Double =
    if (read < 0 || duration <= 0) read else (read - (aheadSeconds + KEYFRAME_SECONDS) / duration).coerceAtLeast(0.0)

/** Prefer a real http(s) URL over a missing or local one. */
/** The size of the file last played from this release — what it took, not the whole pack. */
fun Item.playedSize(): Long? = files?.find { it.index == lastFileIndex }?.size?.takeIf { it > 0 }

/** "1h 19m left", "Watched", or null before it has a position — under a release in a list. */
fun Item.leftLabel(): String? {
    val i = lastFileIndex ?: return null
    val of = durations[i]?.takeIf { it > 0 } ?: return null
    val at = positions[i] ?: return null
    return if (at / of >= 0.95) "Watched" else left(of - at)
}

fun remoteArt(vararg urls: String?): String? = urls.firstOrNull { it != null && Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it) }

object History {
    private const val KEY = "torrent-history"
    private const val MAX = 50
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items

    fun load() {
        _items.value = runCatching { JSONArray(Kv.get(KEY) ?: "[]").objects().map(Item::from) }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun write(items: List<Item>) {
        val capped = items.take(MAX)
        _items.value = capped
        Kv.set(KEY, JSONArray(capped.map { it.toJson() }).toString())
    }

    fun find(uri: String) = _items.value.find { it.uri == uri }

    /** Insert or move to the top, keeping what was known; a sibling episode lends its art. */
    @Synchronized
    fun put(item: Item): Item {
        val rest = _items.value
        val prev = rest.find { it.uri == item.uri }
        val kin = rest.find { x ->
            x.uri != item.uri && remoteArt(x.poster) != null &&
                ((item.imdb != null && x.imdb == item.imdb) || (prev?.imdb != null && x.imdb == prev.imdb) || (item.titleName != null && x.titleName == item.titleName))
        }
        val merged = (prev ?: item).copy(
            title = item.title,
            at = item.at,
            poster = remoteArt(item.poster, prev?.poster, kin?.poster),
            backdrop = remoteArt(item.backdrop, prev?.backdrop, kin?.backdrop),
            imdb = item.imdb ?: prev?.imdb ?: kin?.imdb,
            kind = item.kind ?: prev?.kind ?: kin?.kind,
            titleName = item.titleName ?: prev?.titleName ?: kin?.titleName,
            seeders = item.seeders ?: prev?.seeders,
            addon = item.addon ?: prev?.addon,
        )
        write(listOf(merged) + rest.filter { it.uri != item.uri })
        return merged
    }

    @Synchronized
    fun patch(uri: String, change: (Item) -> Item) = write(_items.value.map { if (it.uri == uri) change(it) else it })

    /** `byteAt` < 0 (no open reader, e.g. on close) keeps the last one seen. */
    fun setPosition(uri: String, index: Int, seconds: Double, byteAt: Double = -1.0) = patch(uri) {
        it.copy(
            lastFileIndex = index,
            positions = it.positions + (index to seconds),
            byteAts = if (byteAt >= 0) it.byteAts + (index to byteAt) else it.byteAts,
            played = it.played + (index to System.currentTimeMillis()),
        )
    }

    fun setDuration(uri: String, index: Int, seconds: Double) = patch(uri) { it.copy(durations = it.durations + (index to seconds)) }

    fun setSubs(uri: String, index: Int, subs: List<SavedSub>) = patch(uri) { it.copy(subtitles = it.subtitles + (index to subs)) }

    fun drop(uri: String, engine: TorrentStream) {
        find(uri)?.let { gone -> engine.deleteSubtitles(gone.subtitles.values.flatten().map { it.path }) }
        write(_items.value.filter { it.uri != uri })
    }

    /** A saved file moved to [to] (into the Grabber! folders): its entry follows it, so Continue Watching still opens it. */
    fun moved(from: String, to: String) {
        val items = _items.value
        if (items.none { it.uri == from }) return
        write(items.map { if (it.uri == from) it.copy(uri = to) else it })
    }

    /**
     * A saved file or folder moved or renamed [from] → [to] (the Files tab): every entry played from in it follows it
     * there, its file paths too, so Continue Watching still opens it.
     */
    @Synchronized
    fun movedTree(from: String, to: String) {
        val items = _items.value
        val next = items.map { item ->
            val uri = rebased(item.uri.removePrefix("file://"), from, to) ?: return@map item
            item.copy(uri = uri, files = item.files?.map { f -> f.path?.let { p -> rebased(p.removePrefix("file://"), from, to) }?.let { f.copy(path = it) } ?: f })
        }
        if (next != items) write(next)
    }

    /** Every entry of one title — each torrent it was played from — with their subtitles. */
    fun dropTitle(key: String, engine: TorrentStream) = _items.value.filter { it.titleKey == key }.forEach { drop(it.uri, engine) }

    fun clear(engine: TorrentStream) {
        engine.deleteSubtitles(_items.value.flatMap { it.subtitles.values.flatten() }.map { it.path })
        write(emptyList())
    }
}

/* ----------------------------------------------------------------- saved */

data class Saved(
    val imdb: String,
    val kind: String,
    val title: String,
    val poster: String?,
    val year: String?,
    val rating: String?,
    val list: String,
    val at: Long,
) {
    fun asTitle() = Title(imdb = imdb, kind = kind, title = title, year = year, rating = rating, poster = poster)
}

/** "later" — My List. */
object SavedStore {
    private const val KEY = "saved"
    private val _items = MutableStateFlow<List<Saved>>(emptyList())
    val items: StateFlow<List<Saved>> = _items

    fun load() {
        _items.value = runCatching {
            JSONArray(Kv.get(KEY) ?: "[]").objects().map {
                Saved(it.optString("imdb"), it.optString("kind", "movie"), it.optString("title"), it.str("poster"), it.str("year"), it.str("rating"), it.optString("list", "later"), it.optLong("at"))
            }.sortedByDescending { it.at }
        }.getOrDefault(emptyList())
    }

    fun has(imdb: String, list: String = "later") = _items.value.any { it.imdb == imdb && it.list == list }

    fun toggle(title: Title, list: String = "later") {
        val all = _items.value
        val without = all.filter { !(it.imdb == title.imdb && it.list == list) }
        val adding = without.size == all.size
        val next = if (adding) {
            listOf(Saved(title.imdb, title.kind, title.title, title.poster, title.year, title.rating, list, System.currentTimeMillis())) + without
        } else {
            without
        }
        _items.value = next
        // My List is the Stremio library, when an account is signed in.
        if (list == "later") Stremio.setInLibrary(title, adding)
        Kv.set(
            KEY,
            JSONArray(next.map {
                JSONObject().put("imdb", it.imdb).put("kind", it.kind).put("title", it.title).put("poster", it.poster)
                    .put("year", it.year).put("rating", it.rating).put("list", it.list).put("at", it.at)
            }).toString(),
        )
    }
}

/* ---------------------------------------------------------------- intros */

/** Where an episode's opening titles sit, in seconds: from IntroDB, or marked on this phone before. */
data class Intro(val start: Double, val end: Double) {
    /** Inside the intro, with a moment's lead so the button is up as it starts. */
    fun covers(at: Double) = at >= start - 2 && at < end - 1
}

/**
 * Files Media3 couldn't decode on this device, so they open in VLC from then on instead of
 * spending seconds failing in Media3 first. By name and size: the same whether it streams from
 * peers or TorBox, or arrives by another magnet. The device's, not a profile's — it is what this
 * device's decoders can do. The newest 300 are kept.
 */
object NeedsVlc {
    private const val KEY = "needs-vlc"
    private const val MOST = 300

    private fun all(): List<String> = runCatching { Kv.global(KEY)?.let { JSONArray(it).let { a -> (0 until a.length()).map(a::getString) } } }.getOrNull().orEmpty()

    fun key(name: String, size: Long) = "$size:$name"

    fun has(name: String, size: Long) = key(name, size) in all()

    fun add(name: String, size: Long) {
        val k = key(name, size)
        val next = (listOf(k) + all().filter { it != k }).take(MOST)
        Kv.setGlobal(KEY, JSONArray(next).toString())
    }
}

/**
 * The Expo build's "intros" key: one window per show (imdb id, else its name).
 * ponytail: a cold open that varies in length lands a little early or late; per-episode
 * detection (audio fingerprinting) is the upgrade if that matters.
 */
object Intros {
    private const val KEY = "intros"

    private fun all(): JSONObject = runCatching { JSONObject(Kv.get(KEY) ?: "{}") }.getOrDefault(JSONObject())

    fun get(show: String): Intro? = all().optJSONObject(show)?.let { Intro(it.optDouble("start"), it.optDouble("end")) }

    fun set(show: String, intro: Intro) = Kv.set(KEY, all().put(show, JSONObject().put("start", intro.start).put("end", intro.end)).toString())
}

/**
 * Community-submitted intro windows by IMDb id, from IntroDB (introdb.app) and TheIntroDB
 * (theintrodb.org), neither needing a key. Each has what the other lacks: of 90 episodes tried
 * they timed 51 and 57, and 72 between them. TheIntroDB also has films, with no season asked for.
 */
object IntroDb {
    private const val BASE = "https://api.introdb.app"
    private const val THE_INTRO_DB = "https://api.theintrodb.org/v2/media"
    private val cache = HashMap<String, Intro>()

    private suspend fun ask(url: String, parse: (String) -> Intro?): Intro? =
        runCatching { parse(Net.get(url, timeoutMs = 8000, quiet = true)) }.getOrNull()

    suspend fun intro(imdb: String, season: Int? = null, episode: Int? = null): Intro? {
        if (!imdb.startsWith("tt")) return null
        val key = "$imdb:$season:$episode"
        synchronized(cache) { cache[key]?.let { return it } }
        val at = if (season == null) "" else "&season=$season&episode=$episode"
        val found = (if (season == null) null else ask("$BASE/segments?imdb_id=${enc(imdb)}$at", ::parseIntroDb))
            ?: ask("$THE_INTRO_DB?imdb_id=${enc(imdb)}$at", ::parseTheIntroDb)
        if (found != null) synchronized(cache) { cache[key] = found }
        return found
    }
}

/** The first "intro" of a TheIntroDB answer. A start of null is the very beginning; an end of null isn't a window. */
fun parseTheIntroDb(json: String): Intro? {
    val seg = runCatching { JSONObject(json).optJSONArray("intro")?.optJSONObject(0) }.getOrNull() ?: return null
    if (seg.isNull("end_ms")) return null
    val start = if (seg.isNull("start_ms")) 0.0 else seg.optDouble("start_ms") / 1000
    val end = seg.optDouble("end_ms") / 1000
    return if (start >= 0 && end > start) Intro(start, end) else null
}

/** The "intro" segment of a /segments answer, in seconds (start_sec, else start_ms). */
fun parseIntroDb(json: String): Intro? {
    val seg = runCatching { JSONObject(json).optJSONObject("intro") }.getOrNull() ?: return null
    fun seconds(name: String): Double? = when {
        seg.has("${name}_sec") && !seg.isNull("${name}_sec") -> seg.optDouble("${name}_sec")
        seg.has("${name}_ms") && !seg.isNull("${name}_ms") -> seg.optDouble("${name}_ms") / 1000
        else -> null
    }?.takeIf { it.isFinite() }
    val start = seconds("start") ?: return null
    val end = seconds("end") ?: return null
    return if (start >= 0 && end > start) Intro(start, end) else null
}

/* -------------------------------------------------------------- searches */

object Searches {
    private const val KEY = "searches"
    private const val MAX = 8

    fun load(): List<String> = runCatching {
        JSONArray(Kv.get(KEY) ?: "[]").let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
    }.getOrDefault(emptyList()).take(MAX)

    fun remember(query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return load()
        val next = (listOf(q) + load().filter { !it.equals(q, ignoreCase = true) }).take(MAX)
        Kv.set(KEY, JSONArray(next).toString())
        return next
    }

    fun clear(): List<String> {
        Kv.set(KEY, null)
        return emptyList()
    }
}
