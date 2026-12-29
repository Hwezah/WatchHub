package com.torrentviewer.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * A franchise. [films] is release order; [story], when not empty, the order events happen in. [more]:
 * another is on the way. [fromTmdb]: not from the list, so its page has to credit TMDB. [genres]: its
 * films', once [WatchOrders.tag] has them.
 */
data class WatchOrder(val id: String, val name: String, val films: List<String>, val story: List<String> = emptyList(), val more: Boolean = false, val fromTmdb: Boolean = false, val genres: List<String> = emptyList()) {
    /** Medium posters straight from the id: a card needs no title loaded first. */
    fun posters(count: Int = 3) = films.take(count).map { "https://images.metahub.space/poster/medium/$it/img" }

    /** The first film's backdrop, behind the card. */
    val art get() = "https://images.metahub.space/background/medium/${films.first()}/img"

    /** "spider man", "spiderman" and "Spider-Man" are one name: only letters and digits count. */
    fun matches(query: String): Boolean {
        fun squash(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
        return squash(query) in squash(name)
    }
}

/** A hand-kept list in watch-orders.json: no key, works offline, and the order is one a person chose. */
object WatchOrders {
    val all: List<WatchOrder> by lazy {
        val text = WatchOrders::class.java.getResourceAsStream("/watch-orders.json")!!.bufferedReader().use { it.readText() }
        parseWatchOrders(text)
    }

    /** The first order a film belongs to, for the link on its page. */
    fun of(imdb: String): WatchOrder? = all.firstOrNull { imdb in it.films }

    private const val GENRES = "order-genres"
    /** Cinemeta often gives one film a single genre: The Dark Knight's first is only Crime. */
    private const val FILMS_ASKED = 2
    private const val AT_ONCE = 4
    /** Home gets to load first: on a 2GB TV this was competing with it for the CPU. */
    private const val SETTLE_MS = 5_000L

    private fun keptGenres() = runCatching { JSONObject(Kv.cached(GENRES) ?: "{}") }.getOrDefault(JSONObject())

    private fun withGenres(kept: JSONObject) = all.map { it.copy(genres = kept.strings(it.id)) }

    // What was kept is there from the first frame: the TV ranks its row once, as it comes on screen.
    private val _tagged by lazy { MutableStateFlow(withGenres(keptGenres())) }

    /** [all] with the genres known so far. */
    val tagged: StateFlow<List<WatchOrder>> get() = _tagged

    /** Each franchise's genres, from its first films. Asked for once and kept: a film's genres don't change. */
    suspend fun tag() = withContext(Dispatchers.Default) {
        val kept = keptGenres()
        val missing = all.filterNot { kept.has(it.id) }
        if (missing.isEmpty()) return@withContext
        delay(SETTLE_MS)
        missing.chunked(AT_ONCE).forEach { batch ->
            batch.map { o ->
                async { o.id to o.films.take(FILMS_ASKED).flatMap { Meta.genresOf(it) }.distinct() }
            }.awaitAll().filter { it.second.isNotEmpty() }.forEach { (id, genres) -> kept.put(id, JSONArray(genres)) }
            Kv.cache(GENRES, kept.toString())
        }
        _tagged.value = withGenres(kept)
    }
}

fun parseWatchOrders(json: String): List<WatchOrder> =
    JSONObject(json).getJSONArray("orders").objects().map {
        WatchOrder(it.getString("id"), it.getString("name"), it.strings("films"), it.strings("story"), it.optBoolean("more"))
    }

/**
 * Franchises for one viewer: those [begun] and not finished, then [genres] taking turns, so one with many
 * franchises can't crowd out the others, then the rest. Those all [seen] go last.
 */
fun rankOrders(orders: List<WatchOrder>, genres: List<String>, seen: Set<String> = emptySet(), begun: Set<String> = emptySet()): List<WatchOrder> {
    val open = orders.filterNot { o -> o.films.all { it in seen } }
    val going = open.filter { o -> o.films.any { it in begun } }
    val chosen = turns(genres.map { g -> open.filter { g in it.genres } })
    return (going + chosen + open + orders).distinct()
}

/** The row on Home: only what fits the viewer; everything when nothing does, or the genres haven't come yet. */
fun homeOrders(orders: List<WatchOrder>, genres: List<String>, seen: Set<String>, begun: Set<String>, size: Int = 12): List<WatchOrder> {
    val ranked = rankOrders(orders, genres, seen, begun)
    val fits = ranked.filter { o -> !o.films.all { it in seen } && (o.genres.any { it in genres } || o.films.any { it in begun }) }
    return (if (genres.isEmpty() || orders.all { it.genres.isEmpty() }) ranked else fits.ifEmpty { ranked }).take(size)
}

/**
 * The Home hero's styles ([Settings.heroStyle]): "slide" a sliding carousel, "stack" a swipeable fanned deck, "cover" a
 * flanking carousel (the neighbours peek left and right of the centred poster). No still single-billboard any more
 * (the owner's choice: the hero is always a carousel); a stored "" falls back to "slide".
 */
val HERO_STYLES = listOf("slide", "stack", "cover")

/**
 * A Home hero slide: a [title] to show, and when [order] isn't null a franchise's "watch order" journey — the slide
 * wears its lead film's art and logo, but a tap opens the order's page, not that one film.
 */
data class HeroSlide(val title: Title, val order: WatchOrder? = null)

/**
 * The hero's slides for the carousel ([Settings.heroStyle]): a franchise journey seeded in every [perFranchise]
 * title slides, so the orders are spread through the billboard rather than clustered or swamping it. A film that is
 * already a franchise's lead isn't shown twice (de-duped by imdb, the franchise slide winning), and the whole thing
 * is capped at [max]. A franchise's lead film stands in as its [Title] — the hero loads the full entry by imdb anyway.
 */
fun heroSlides(titles: List<Title>, orders: List<WatchOrder>, max: Int, perFranchise: Int = 3): List<HeroSlide> {
    val franchises = orders.mapNotNull { o -> o.films.firstOrNull()?.let { HeroSlide(Title(it, "movie", o.name), o) } }
    val plain = titles.map { HeroSlide(it) }
    val out = ArrayList<HeroSlide>(max)
    val seen = HashSet<String>()
    fun add(s: HeroSlide) { if (seen.add(s.title.imdb)) out += s }
    var f = 0
    var t = 0
    while (out.size < max && (f < franchises.size || t < plain.size)) {
        if (f < franchises.size) add(franchises[f++])
        var n = 0
        while (n < perFranchise && t < plain.size) { add(plain[t++]); n++ }
    }
    return out.take(max)
}

/** A TMDB collection: what is out, oldest first, by TMDB id; [more] when a part has no date yet or one still to come. */
data class TmdbCollection(val name: String, val parts: List<Int>, val more: Boolean)

/** [today] as yyyy-MM-dd, which sorts as it reads. */
fun parseCollection(json: String, today: String): TmdbCollection {
    val o = JSONObject(json)
    val parts = o.getJSONArray("parts").objects()
    val out = parts.filter { it.optString("release_date").let { d -> d.isNotBlank() && d <= today } }.sortedBy { it.optString("release_date") }
    return TmdbCollection(o.optString("name").removeSuffix(" Collection"), out.map { it.optInt("id") }, out.size < parts.size)
}

/**
 * Any film's collection, for what the list doesn't have. Release order only, and films only: TMDB has
 * no collections of series. A few small calls the first time, then a week from what was kept, an
 * answer of none included.
 */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private const val KEEP_MS = 7 * 24 * 60 * 60 * 1000L

    /** From the app's build; empty leaves this out. */
    var key = ""

    /** Either kind of TMDB credential works: the short API key (a query parameter), or the long "Read Access Token" (a bearer header). */
    private suspend fun get(path: String) =
        if (key.startsWith("eyJ")) Net.get("$API$path", 15_000, quiet = true, headers = mapOf("Authorization" to "Bearer $key", "Accept" to "application/json"))
        else Net.get("$API$path${if ('?' in path) '&' else '?'}api_key=$key", 15_000, quiet = true)

    /** This run's answers: a film's page is often opened twice, going back and forth. */
    private val titles = java.util.concurrent.ConcurrentHashMap<String, TmdbTitle>()
    private val idCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Numeric TMDB id for an IMDb id (cached in memory); null when no TMDB key or not found. */
    suspend fun idOf(imdb: String, isSeries: Boolean): Int? {
        if (key.isEmpty()) return null
        val cacheKey = "$imdb|$isSeries"
        idCache[cacheKey]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching {
                val found = JSONObject(get("/find/$imdb?external_source=imdb_id"))
                fun first(list: String) = found.optJSONArray(list)?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
                val id = if (isSeries) first("tv_results") ?: first("movie_results")
                    else first("movie_results") ?: first("tv_results")
                if (id != null) idCache[cacheKey] = id
                id
            }.getOrNull()
        }
    }

    /** A title's rating, cast and recommendations; null with no key, when TMDB doesn't know it, or can't be reached. */
    suspend fun title(imdb: String, kind: String): TmdbTitle? {
        if (key.isEmpty()) return null
        titles[imdb]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching {
                val found = JSONObject(get("/find/$imdb?external_source=imdb_id"))
                fun first(list: String) = found.optJSONArray(list)?.optJSONObject(0)?.optInt("id")
                // As asked; else as the other kind — a special or a mini-series some catalogues file as a film, or the reverse.
                val asked = kind == "tv"
                val askedId = first(if (asked) "tv_results" else "movie_results")
                val tv = if (askedId != null) asked else !asked
                val id = askedId ?: first(if (tv) "tv_results" else "movie_results") ?: return@withContext null
                val json = get(if (tv) "/tv/$id?append_to_response=credits,content_ratings,recommendations" else "/movie/$id?append_to_response=credits,release_dates,recommendations")
                parseTmdbTitle(json, if (tv) "tv" else "movie").also { titles[imdb] = it }
            }.getOrNull()
        }
    }

    /** Whether TMDB knows [imdb] only as a series (and not as a film); false with no key or no answer. */
    suspend fun isSeries(imdb: String): Boolean {
        if (key.isEmpty()) return false
        return withContext(Dispatchers.Default) {
            runCatching {
                val found = JSONObject(get("/find/$imdb?external_source=imdb_id"))
                (found.optJSONArray("tv_results")?.length() ?: 0) > 0 && (found.optJSONArray("movie_results")?.length() ?: 0) == 0
            }.getOrDefault(false)
        }
    }

    private val trailers = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * A YouTube trailer for a title Cinemeta has none for: TMDB's videos, an official trailer first, then any
     * trailer, then a teaser. Null with no key, nothing found, or no answer.
     */
    suspend fun trailer(imdb: String, kind: String): String? {
        if (key.isEmpty()) return null
        trailers[imdb]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching {
                val tv = kind == "tv"
                val id = JSONObject(get("/find/$imdb?external_source=imdb_id"))
                    .optJSONArray(if (tv) "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id") ?: return@withContext null
                // A series' trailers usually hang on its seasons, not the show: the newest season's, then the first's.
                val seasons = if (tv) parseTmdbSeasons(get("/tv/$id")).let { listOfNotNull(it.maxOrNull(), it.minOrNull()).distinct() } else emptyList()
                (pickTrailer(get(if (tv) "/tv/$id/videos?include_video_language=en,null" else "/movie/$id/videos?include_video_language=en,null"))
                    ?: seasons.firstNotNullOfOrNull { s -> runCatching { pickTrailer(get("/tv/$id/season/$s/videos?include_video_language=en,null")) }.getOrNull() })
                    ?.also { trailers[imdb] = it }
            }.getOrNull()
        }
    }

    private val episodeLists = java.util.concurrent.ConcurrentHashMap<String, List<Episode>>()

    /**
     * A series' aired episodes, every season, for one Cinemeta has no list for yet (a new show): without
     * them the page can't offer episodes or a season download. Empty with no key, unknown, or no answer.
     */
    suspend fun episodes(imdb: String): List<Episode> {
        if (key.isEmpty()) return emptyList()
        episodeLists[imdb]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching {
                val id = if (imdb.startsWith("tmdb:")) {
                    imdb.removePrefix("tmdb:").toIntOrNull()
                } else {
                    JSONObject(get("/find/$imdb?external_source=imdb_id")).optJSONArray("tv_results")?.optJSONObject(0)?.optInt("id")
                } ?: return@withContext emptyList()
                val today = isoNow().take(10)
                parseTmdbSeasons(get("/tv/$id")).flatMap { s -> runCatching { parseTmdbSeason(get("/tv/$id/season/$s"), imdb, today) }.getOrDefault(emptyList()) }
                    .also { if (it.isNotEmpty()) episodeLists[imdb] = it }
            }.getOrDefault(emptyList())
        }
    }

    private val byName = java.util.concurrent.ConcurrentHashMap<String, CastMember>()

    /**
     * A cast member known only by name (TMDB had no cast for the title): the person TMDB has by that name, an
     * actor first — so their photo shows and their page opens. Null with no key, no match, or no answer.
     */
    suspend fun personNamed(name: String): CastMember? {
        if (key.isEmpty()) return null
        byName[name]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching {
                parsePersonSearch(get("/search/person?query=${java.net.URLEncoder.encode(name, "UTF-8")}"), name)?.also { byName[name] = it }
            }.getOrNull()
        }
    }

    private val people = java.util.concurrent.ConcurrentHashMap<Int, TmdbPerson>()

    /** Already asked for this run: going back to a person's page lands where it was, not on an empty one. */
    fun knownPerson(id: Int): TmdbPerson? = people[id]

    suspend fun person(id: Int): TmdbPerson? {
        if (key.isEmpty()) return null
        people[id]?.let { return it }
        return withContext(Dispatchers.Default) {
            runCatching { parseTmdbPerson(get("/person/$id?append_to_response=combined_credits")).also { people[id] = it } }.getOrNull()
        }
    }

    /** What the app knows a card by; null if TMDB has none for it, and it can't be opened. */
    suspend fun imdbOf(card: TmdbCard): String? =
        runCatching { JSONObject(get("/${card.kind}/${card.id}/external_ids")).str("imdb_id") }.getOrNull()

    private fun slot(imdb: String) = "tmdb-order:$imdb"

    private fun keep(imdb: String, order: WatchOrder?) = Kv.setGlobal(
        slot(imdb),
        JSONObject().put("at", System.currentTimeMillis()).apply {
            order?.let { put("id", it.id).put("name", it.name).put("films", JSONArray(it.films)).put("more", it.more) }
        }.toString(),
    )

    /** The order this film belongs to, or null for none, for no key, and when TMDB can't be reached. */
    suspend fun orderOf(imdb: String): WatchOrder? {
        if (key.isEmpty()) return null
        runCatching { JSONObject(Kv.global(slot(imdb)) ?: "") }.getOrNull()?.takeIf { System.currentTimeMillis() - it.optLong("at") < KEEP_MS }?.let { kept ->
            return if (kept.has("id")) WatchOrder(kept.getString("id"), kept.getString("name"), kept.strings("films"), more = kept.optBoolean("more"), fromTmdb = true) else null
        }
        return withContext(Dispatchers.Default) { runCatching { fetch(imdb).also { keep(imdb, it) } }.getOrNull() }
    }

    private suspend fun fetch(imdb: String): WatchOrder? {
        val movie = JSONObject(get("/find/$imdb?external_source=imdb_id")).optJSONArray("movie_results")?.optJSONObject(0)?.optInt("id") ?: return null
        val collection = JSONObject(get("/movie/$movie")).optJSONObject("belongs_to_collection")?.optInt("id") ?: return null
        val found = parseCollection(get("/collection/$collection"), isoNow().take(10))
        val films = coroutineScope {
            found.parts.map { part -> async { runCatching { JSONObject(get("/movie/$part/external_ids")).str("imdb_id") }.getOrNull() } }.awaitAll()
        }.filterNotNull()
        return WatchOrder("tmdb-$collection", found.name, films, more = found.more, fromTmdb = true).takeIf { films.size >= 2 && imdb in films }
    }
}

/** Films seen through: played here past [WATCHED_AT], or marked on a connected account. */
fun watchedFilms(history: List<Item>, library: StremioLibrary): Set<String> =
    library.films + history.filter { it.ratio >= WATCHED_AT }.mapNotNull { it.imdb }

/** The first in [order] not seen yet; null once all of them are. */
fun nextUp(order: List<String>, seen: Set<String>): String? = order.firstOrNull { it !in seen }

/** "3 films", then how far along, or that more are coming. */
fun orderLine(order: WatchOrder, seen: Set<String>): String {
    val done = order.films.count { it in seen }
    return listOfNotNull(
        "${order.films.size} films",
        "$done watched".takeIf { done > 0 },
        "more coming".takeIf { order.more },
    ).joinToString("  ·  ")
}

/** "19h 12m": what the order adds up to. */
fun totalRuntime(titles: List<Title>): String? {
    val minutes = titles.sumOf { (runtimeSeconds(it.runtime) / 60).toInt() }
    return if (minutes > 0) "${minutes / 60}h ${minutes % 60}m" else null
}

/** TMDB's /videos answer → the best YouTube key: an official trailer, then any trailer, then a teaser. */
fun pickTrailer(json: String): String? {
    val videos = runCatching { JSONObject(json).optJSONArray("results")?.objects() }.getOrNull().orEmpty()
        .filter { it.optString("site").equals("YouTube", true) && !it.str("key").isNullOrBlank() }
    fun rank(v: JSONObject) = when {
        v.optString("type") == "Trailer" && v.optBoolean("official") -> 0
        v.optString("type") == "Trailer" -> 1
        v.optString("type") == "Teaser" -> 2
        else -> 9
    }
    return videos.filter { rank(it) < 9 }.minByOrNull(::rank)?.str("key")
}
