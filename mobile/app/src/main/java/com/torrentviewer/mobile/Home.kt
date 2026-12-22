package com.torrentviewer.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.ADDON_SHELF
import com.torrentviewer.core.ANIME_GENRE
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.Avatar
import com.torrentviewer.core.Facts
import com.torrentviewer.core.History
import com.torrentviewer.core.Ink
import com.torrentviewer.core.grain
import com.torrentviewer.core.Item
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Meta
import com.torrentviewer.core.Net
import com.torrentviewer.core.NewEpisodes
import com.torrentviewer.core.Profile
import com.torrentviewer.core.SavedStore
import com.torrentviewer.core.SettingsStore
import com.torrentviewer.core.Title
import com.torrentviewer.core.TitleMark
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.kindOfGenre
import com.torrentviewer.core.left
import com.torrentviewer.core.latestPerTitle
import com.torrentviewer.core.titleKey
import com.torrentviewer.core.parseEpisode
import com.torrentviewer.core.bytes
import com.torrentviewer.core.playedSize
import com.torrentviewer.core.remoteArt
import com.torrentviewer.core.TOP_SHELF
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L
import com.torrentviewer.mobile.R

data class Shelf(val title: String, val kind: String, val genre: String? = null) {
    val key get() = "$kind:${genre.orEmpty()}"
}

/** The rails every home page ends with, after the viewer's own genres and picks. */
private val SHELVES = listOf(
    Shelf("Trending Movies", "movie"),
    Shelf("Popular Series", "tv"),
    Shelf("Anime", "tv", ANIME_GENRE),
    Shelf("Sci-Fi", "movie", "Sci-Fi"),
    Shelf("Thrillers", "movie", "Thriller"),
    Shelf("Horror", "movie", "Horror"),
    Shelf("Mystery", "movie", "Mystery"),
    Shelf("Action", "movie", "Action"),
    Shelf("Comedy", "movie", "Comedy"),
    Shelf("Crime", "movie", "Crime"),
    Shelf("Animation", "movie", "Animation"),
    Shelf("Fantasy", "movie", "Fantasy"),
    Shelf("Adventure", "movie", "Adventure"),
    Shelf("Documentaries", "movie", "Documentary"),
    Shelf("Drama Series", "tv", "Drama"),
    Shelf("Crime Series", "tv", "Crime"),
)

/** How many titles the hero swipes through (the owner's choice: a fuller pool). */
private const val HEROES = 50
private const val HERO_CACHE_MS = 14L * 24 * 60 * 60 * 1000

/**
 * How long a title's picture waits for its full entry's art before showing the row's: the full entry's is usually
 * another, better one, and showing the row's first meant a visible swap (the owner's choice: start on the better one).
 */
internal const val ART_WAIT_MS = 2500L

/** The viewer's latest titles that suggestions are drawn from, and how many of the best to show. */
private const val FOR_YOU_SEEDS = 4
private const val FOR_YOU_PICKS = 15

private const val CHART_SIZE = 15

/** Survives opening a title, so coming back lands on the same row, same card. */
class HomeState {
    val list = LazyListState()
    val rows = HashMap<String, LazyListState>()
    val loaded = mutableStateMapOf<String, List<Title>>()
    /** Rows fetching their next page, by key. */
    val paging = mutableStateMapOf<String, Boolean>()
    var heroCount by mutableIntStateOf(0)
    val hero = PagerState { heroCount }
    var picks by mutableStateOf<List<Shelf>>(emptyList())
    var forYou by mutableStateOf(com.torrentviewer.core.ForYou())
    var fresh by mutableStateOf<List<NewEpisodes.Fresh>>(emptyList())
    var cachedHeroes by mutableStateOf<List<Title>>(emptyList())
    var heroCacheKey by mutableStateOf("")
    var heroCacheChecked by mutableStateOf(false)
    var heroCacheExpired by mutableStateOf(false)

    fun row(key: String) = rows.getOrPut(key) { LazyListState() }
}

private fun inProgress(item: Item): Boolean {
    val r = item.ratio
    return r > 0.02 && r < 0.95
}

/** "S2:E4 · 18m left" under a Continue Watching card. */
private fun resumeStamp(item: Item): String? {
    val index = item.lastFileIndex ?: return null
    val file = item.files?.find { it.index == index }
    val ep = parseEpisode(file?.name ?: item.title)?.let { "S${it.season}:E${it.episode}" }
    val leftText = item.durations[index]?.let { d -> item.positions[index]?.let { left(d - it) } }
    return listOfNotNull(ep, leftText).joinToString("  ·  ").ifEmpty { null }
}

fun Item.art() = backdrop ?: imdb?.let { "https://images.metahub.space/background/medium/$it/img" } ?: remoteArt(poster)

/** 16:9 cards: under two to a phone's width, the next one peeking so the row says it scrolls. */
@Composable
fun cardWidth() = if (isWide()) 260.dp else 220.dp

/** Home's rows are tall posters: a little over three across a phone held upright. */
@Composable
fun posterWidth() = if (isWide()) 140.dp else 108.dp

/**
 * Between the cards of a row: three and a bit across a phone, the next one peeking in. Tighter than it was at 12dp (the
 * owner's ask) — the posters sit closer, the row reads as one strip, and a little more of the next card peeks in. Every
 * poster row and poster grid in the app reads it, Home's and the rest (Search's rails, a shelf, For You, a person's
 * credits, a watch order), so they stay one rhythm, and the Genres row with them. The hero carousel and the rest of the
 * wide cards (Continue Watching, History's rows) space themselves.
 */
val CARD_GAP = 7.dp

@Composable
fun HomeScreen(state: HomeState, watch: Watch, who: Profile, onOpen: (Title) -> Unit, onShelf: (Shelf) -> Unit, onTop: (String) -> Unit, onOrders: () -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit, onProfile: () -> Unit) {
    val history by History.items.collectAsState()
    val saved by SavedStore.items.collectAsState()
    val settings by SettingsStore.value.collectAsState()
    val online by Net.online.collectAsState()

    LaunchedEffect(online, com.torrentviewer.core.Kids.on) { if (!com.torrentviewer.core.Kids.on) com.torrentviewer.core.WatchOrders.tag() }
    // Shelves inferred from what has been watched: the lead pick says so.
    LaunchedEffect(history.size, saved.size, online) {
        val seen = (history.mapNotNull { h -> h.imdb?.let { it to (h.kind ?: "movie") } } + saved.map { it.imdb to it.kind }).take(30)
        state.picks = if (seen.isEmpty()) emptyList() else Meta.watchedGenres(seen).mapIndexed { i, (genre, kind) ->
            Shelf(if (i == 0) "Because you watched ${genre.lowercase()}" else "More ${genre.lowercase()}", kind, genre)
        }
    }
    // What TMDB suggests for the titles this profile last played or saved: not for kids, whose rows are the family ones.
    LaunchedEffect(history.size, saved.size, online, com.torrentviewer.core.Kids.on, settings.builtInHome) {
        val played = history.sortedByDescending { it.at }.mapNotNull { h -> h.imdb?.let { it to (h.kind ?: "movie") } }
        val seeds = (played + saved.map { it.imdb to it.kind }).filter { it.first.startsWith("tt") }.distinctBy { it.first }.take(FOR_YOU_SEEDS)
        // Built-in rows off: no TMDB suggestions either.
        if (seeds.isEmpty() || com.torrentviewer.core.Kids.on || !settings.builtInHome) state.forYou = com.torrentviewer.core.ForYou()
        else Meta.forYou(seeds).takeIf { it.picks.isNotEmpty() }?.let { state.forYou = it }
    }
    // Followed series — watched or saved — with episodes out since their page was last opened.
    LaunchedEffect(history.size, saved.size, online) {
        val shows = history.filter { it.kind == "tv" }.mapNotNull { it.imdb } + saved.filter { it.kind == "tv" }.map { it.imdb }
        state.fresh = runCatching { NewEpisodes.fresh(shows) }.getOrDefault(state.fresh)
    }
    // Built-in rows off: Home is the viewer's own setup alone — their addons' catalogues, in their order.
    val builtIn = settings.builtInHome
    val chosen = if (!builtIn) emptyList() else settings.genres.map { Shelf(if (it == ANIME_GENRE) "Anime" else it, kindOfGenre(it), it) }
    val kids = com.torrentviewer.core.Kids
    val addons by com.torrentviewer.core.Addons.list.collectAsState()
    val personal = state.forYou.picks.isNotEmpty()
    val shelves = remember(chosen, state.picks, kids.on, addons, personal, builtIn, settings.hiddenShelves) {
        if (kids.on) return@remember com.torrentviewer.core.KIDS_SHELVES.map { (title, kind, genre) -> Shelf(title, kind, genre) }
        // The viewer's addons' own lists lead, as on Stremio's board.
        val mine = com.torrentviewer.core.Addons.shelves().filter { it.third !in settings.hiddenShelves }.map { (title, kind, key) -> Shelf(title, kind, key) }
        if (!builtIn) return@remember mine
        val taken = chosen.map { it.key }.toMutableSet()
        // A genre's popular list is no suggestion: it's what TMDB's rows replace, with no key or nothing played.
        val rest = if (personal) emptyList() else state.picks.filter { taken.add(it.key) }
        chosen + mine + rest + SHELVES.filter { it.key !in taken }
    }
    // The charts draw on every genre the viewer chose, or on all of them with none chosen.
    val tops = if (kids.on || !builtIn) emptyList() else listOf("movie", "tv").flatMap { kind ->
        settings.genres.ifEmpty { listOf("") }.map { Shelf("", kind, TOP_SHELF + it) }
    }

    // Top-down, not all at once: a phone on mobile data and a burst of parallel fetches do not mix.
    // A kids profile's rows are filtered again once the family list is in.
    LaunchedEffect(shelves, tops, online, kids.allowed) {
        // The chosen genres first: the hero is made of them.
        val first = maxOf(1, chosen.size)
        for (shelf in shelves.take(first) + tops + shelves.drop(first)) {
            if (state.loaded[shelf.key].isNullOrEmpty() || kids.on) {
                val titles = kids.only(Meta.peekCatalog(shelf.kind, shelf.genre) ?: Meta.catalog(shelf.kind, shelf.genre))
                if (titles.isNotEmpty()) state.loaded[shelf.key] = titles
            }
        }
    }

    // One card per title — its latest episode or release — and only if that one is part-watched.
    val stremio by com.torrentviewer.core.Stremio.library.collectAsState()
    val resumable = latestPerTitle(history).filter { inProgress(it) && !stremio.finishedSince(it) }.take(10)
    // Left part-way somewhere this phone never saw — another device, before a reinstall: Stremio kept the spot.
    val fromStremio = com.torrentviewer.core.Kids.only(stremio.paused.filter { p -> history.none { it.imdb == p.imdb } }.distinctBy { it.imdb }) { Title(it.imdb, it.kind, it.title) }.take(10)
    var menu by remember { mutableStateOf<Item?>(null) }
    var releases by remember { mutableStateOf<List<Item>?>(null) }
    // Nothing already played, seen elsewhere or saved is a suggestion.
    val everywhere by com.torrentviewer.core.WatchedEverywhere.collectAsState(stremio)
    val watched = remember(history, everywhere) { com.torrentviewer.core.watchedFilms(history, everywhere) }
    val known = remember(watched, history, saved) { watched + history.mapNotNull { it.imdb } + saved.map { it.imdb } }
    val picks = state.forYou.picks.filter { it.title.imdb !in known }.take(FOR_YOU_PICKS)
    val because = state.forYou.rails.map { (name, titles) -> name to titles.filter { it.imdb !in known } }.filter { it.second.size >= 3 }
    val charts = tops.groupBy { it.kind }.map { (kind, parts) ->
        val word = if (kind == "tv") "series" else "movies"
        val heading = if (settings.genres.isEmpty()) "Top $word on IMDb" else "Top IMDb $word in your genres"
        Triple(kind, heading, com.torrentviewer.core.mixTop(parts.map { state.loaded[it.key].orEmpty() }, CHART_SIZE))
    }
    // Persistent 50-item hero cache refreshed every 2 weeks so the hero stays varied and instant on launch.
    val heroKey = if (kids.on) "home-hero-kids-v1" else "home-hero-v1:${who.id}"
    LaunchedEffect(heroKey) {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            HeroCache.get(heroKey, HERO_CACHE_MS)
        }
        state.heroCacheKey = heroKey
        if (loaded.isNotEmpty()) {
            state.cachedHeroes = loaded
            state.heroCacheExpired = false
        } else {
            state.cachedHeroes = emptyList()
            state.heroCacheExpired = true
        }
        state.heroCacheChecked = true
    }
    // The hero's pool: what's suggested, each chosen genre, the charts, then every other row (the addons' lists, the
    // built-in ones) — one title from each in turn, so no one list fills it and there's plenty to swipe through.
    val freshHeroes = com.torrentviewer.core.interleave(
        listOf(picks.map { it.title }) + chosen.map { state.loaded[it.key].orEmpty() } + charts.map { it.third } +
            shelves.filter { it !in chosen }.map { state.loaded[it.key].orEmpty() },
    ).filter { it.imdb !in watched }.take(HEROES)
    LaunchedEffect(freshHeroes.size, state.heroCacheChecked, state.heroCacheExpired, heroKey) {
        if (state.heroCacheChecked && state.heroCacheKey == heroKey && state.heroCacheExpired && freshHeroes.size >= 25) {
            val snapshot = freshHeroes
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                HeroCache.put(heroKey, snapshot)
            }
            state.cachedHeroes = snapshot
            state.heroCacheExpired = false
        }
    }
    val heroes = if (state.heroCacheKey == heroKey && state.cachedHeroes.isNotEmpty()) {
        state.cachedHeroes.filter { it.imdb !in watched }.ifEmpty { freshHeroes }
    } else freshHeroes
    // The carousel (opt-in, Settings → Appearance): a sliding or stacked deck of titles with franchise journeys seeded
    // among them. Off (""), a single still billboard of the top pick. Franchises only on the built-in Home, never for kids.
    val carousel = settings.heroStyle.isNotEmpty()
    val tagged by com.torrentviewer.core.WatchOrders.tagged.collectAsState()
    val heroOrders = if (!carousel || kids.on || !builtIn) emptyList()
        else com.torrentviewer.core.homeOrders(tagged, settings.genres.ifEmpty { state.picks.mapNotNull { it.genre } }, watched.toSet(), known.toSet())
    val slides = if (carousel) com.torrentviewer.core.heroSlides(heroes, heroOrders, HEROES)
        else heroes.take(1).map { com.torrentviewer.core.HeroSlide(it) }
    SideEffect { state.heroCount = slides.size }
    // A title shows once, in the first row it lands in: genre rows overlap, and the week's
    // big film otherwise led half the page. "See all" still lists a shelf in full. What's been
    // watched is left out, and so is whatever the rows above already suggest.
    val seen = HashSet(watched)
    picks.mapTo(seen) { it.title.imdb }
    because.forEach { (_, titles) -> titles.mapTo(seen) { it.imdb } }
    charts.forEach { (_, _, titles) -> titles.mapTo(seen) { it.imdb } }
    // The viewer's addons' rows are theirs, shown whole and in the addon's order, as Stremio and Nuvio show them: a
    // "Highly Rated" list that the charts above already cover otherwise emptied out and vanished.
    val rows = shelves.associate { s ->
        val all = state.loaded[s.key].orEmpty()
        s.key to if (s.genre?.startsWith(ADDON_SHELF) == true) all.distinctBy { it.imdb }.also { it.mapTo(seen) { t -> t.imdb } } else all.filter { seen.add(it.imdb) }
    }
    val visible = shelves.filter { state.loaded[it.key].isNullOrEmpty() || rows[it.key].orEmpty().isNotEmpty() }
    // A row scrolled to its end asks for its next page (an addon that pages, Cinemeta's lists), so it keeps going back in time.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun more(shelf: Shelf) {
        if (state.paging[shelf.key] == true || !Meta.pages(shelf.kind, shelf.genre)) return
        state.paging[shelf.key] = true
        scope.launch {
            Meta.more(shelf.kind, shelf.genre)?.let { state.loaded[shelf.key] = kids.only(it) }
            state.paging[shelf.key] = false
        }
    }
    /** An addon's genres for the Genres row, while the shelves come from addons and none is hidden in Settings. */
    val genreTiles = remember(addons, kids.on) { if (kids.on) null else com.torrentviewer.core.Addons.genres() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state.list, contentPadding = PaddingValues(bottom = NAV_CLEARANCE), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "hero") {
                if (slides.isEmpty()) Box(Modifier.fillMaxWidth().height(if (isWide()) 320.dp else 390.dp))
                else when (settings.heroStyle) {
                    "stack" -> HeroStack(slides, onOpen, onOrder)
                    "cover" -> HeroCover(slides, onOpen, onOrder)
                    else -> Hero(state.hero, slides, onOpen, onOrder)
                }
            }
            if (!settings.hideResume && (resumable.isNotEmpty() || fromStremio.isNotEmpty())) item(key = "resume") {
                Rail("Continue Watching") {
                    LazyRow(state = state.row("resume"), contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(resumable, key = { it.uri }) { item ->
                            Column(Modifier.width(posterWidth())) {
                                Tap({
                                    // Played from more than one release: ask which, each resuming where it was left.
                                    val all = history.filter { it.titleKey == item.titleKey }.sortedByDescending { it.at }
                                    if (all.size > 1) releases = all else watch.resume(item)
                                }, Modifier.fillMaxWidth().aspectRatio(2f / 3f), RoundedCornerShape(4.dp), onLongClick = { menu = item }) {
                                    LandscapeCard(remoteArt(item.poster) ?: item.art(), item.label, resumeStamp(item), item.ratio.toFloat())
                                }
                                Text(item.label.substringBefore(" · "), Modifier.padding(top = 6.dp), style = Type.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        // No release to resume from yet: the title opens, and the one picked starts at Stremio's spot.
                        items(fromStremio, key = { "stremio:${it.imdb}" }) { p ->
                            Column(Modifier.width(posterWidth())) {
                                Tap({ onOpen(Title(p.imdb, p.kind, p.title, year = p.year)) }, Modifier.fillMaxWidth().aspectRatio(2f / 3f), RoundedCornerShape(4.dp)) {
                                    LandscapeCard(
                                        "https://images.metahub.space/poster/medium/${p.imdb}/img", p.title,
                                        listOfNotNull(p.ep?.let { "S${it.season}:E${it.episode}" }, "${p.progress.toInt()}%").joinToString("  ·  "),
                                        (p.progress / 100).toFloat(),
                                    )
                                }
                                Text(p.title, Modifier.padding(top = 6.dp), style = Type.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            // An addon's genres (Xperience, AIOMetadata…) as picture tiles, as Nuvio shows them: a tap opens that genre's list.
            genreTiles?.let { (kind, genres) ->
                item(key = "genres") {
                    Rail("Genres") {
                        LazyRow(state = state.row("genres"), contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                            items(genres, key = { it.second }) { (name, key) -> GenreTile(name, kind, key) { onShelf(Shelf(name, kind, key)) } }
                        }
                    }
                }
            }
            // A list by hand isn't sorted for children: their rows stay the family ones.
            if (!com.torrentviewer.core.Kids.on && builtIn) item(key = "orders") {
                // Nothing chosen: what they watch stands in.
                Rail("Watch orders", onMore = onOrders) { WatchOrderRow(settings.genres.ifEmpty { state.picks.mapNotNull { it.genre } }, onOrder) }
            }
            // New Episodes is off (the owner's choice): its row stays in code, unreached. ponytail: revisit if missed.
            if (false && state.fresh.isNotEmpty()) item(key = "fresh") {
                Rail("New Episodes") {
                    LazyRow(state = state.row("fresh"), contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                        items(state.fresh, key = { it.title.imdb }) { f ->
                            TitleCard(
                                f.title.poster ?: f.title.wide, f.title.title, { onOpen(f.title) }, Modifier.width(posterWidth()),
                                info = if (f.count == 1) "1 new episode" else "${f.count} new episodes", badge = "NEW",
                            )
                        }
                    }
                }
            }
            // No My Listing row here (the owner's choice): it lives in Library → My Wishlist.
            if (picks.isNotEmpty()) item(key = "picks") {
                Rail("Picked for you") { PickedRow(state.row("picks"), picks, onOpen) }
            }
            items(charts, key = { "chart:${it.first}" }) { (kind, heading, titles) ->
                Rail(heading, onMore = { onTop(kind) }) {
                    if (titles.isEmpty()) Placeholders() else TopRow(state.row("chart:$kind"), titles, onOpen)
                }
            }
            items(because, key = { "because:${it.first}" }) { (name, titles) ->
                Rail("Because you watched $name") { TitleRow(state.row("because:$name"), titles, onOpen) }
            }
            itemsIndexed(visible, key = { _, s -> s.key }) { _, shelf ->
                val titles = rows[shelf.key].orEmpty()
                Rail(shelf.title, onMore = { onShelf(shelf) }) {
                    if (titles.isEmpty()) Placeholders() else TitleRow(state.row(shelf.key), titles, onOpen, loading = state.paging[shelf.key] == true) { more(shelf) }
                }
            }
        }

        // The status bar's icons: white over the hero's art, the page's own once the rows scroll under them.
        val scrolled by remember { derivedStateOf { state.list.firstVisibleItemIndex > 0 || state.list.firstVisibleItemScrollOffset > 120 } }
        StatusIconsOverArt(!scrolled)
        // No wordmark or avatar over the hero (the owner's choice): the art runs clean to the top. Profiles are
        // switched from Settings.
        if (!online) {
            Text(
                "You're offline — showing what was saved",
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 52.dp).background(Ink.surface2, RoundedCornerShape(5.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                style = Type.meta.copy(color = Ink.text),
            )
        }
    }

    menu?.let { item ->
        Sheet(
            title = item.label,
            options = listOfNotNull(
                item.imdb?.let { Option("info", "Details", icon = L.drawable.lucide_ic_info) },
                Option("remove", "Remove from Continue Watching", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
            ),
            selected = null,
            onPick = {
                menu = null
                when (it) {
                    "info" -> item.imdb?.let { id -> onOpen(Title(id, item.kind ?: "movie", item.titleName?.substringBefore(" · ") ?: item.title, poster = item.poster, backdrop = item.backdrop)) }
                    "remove" -> History.dropTitle(item.titleKey, watch.engine)
                }
            },
            onDismiss = { menu = null },
        )
    }

    releases?.let { all -> ReleasesSheet(all, watch) { releases = null } }
}

/** Every release a title was played from, each with its size and where it was left; picking one resumes it. */
@Composable
fun ReleasesSheet(all: List<Item>, watch: Watch, onDismiss: () -> Unit) {
    Sheet(
        title = all.first().label.substringBefore(" · "),
        options = all.map {
            val name = it.torrentName ?: it.title
            val hint = listOfNotNull(it.playedSize()?.let(::bytes), it.seeders?.let { s -> "$s seeds" }, resumeStamp(it) ?: "Not started")
            Option(it.uri, name, hint.joinToString("  ·  "))
        },
        selected = latestPerTitle(all).first().uri,
        onPick = { uri ->
            onDismiss()
            all.find { it.uri == uri }?.let { watch.resume(it) }
        },
        onDismiss = onDismiss,
    )
}

/**
 * One genre as a wide tile with its first posters fanned like a hand of cards, the genre's name beneath.
 * The posters come from the genre's list (fetched when the tile first shows, cached by Meta as Home's rows are);
 * the first lies upright on top, the next two tilt out behind it. While the list is still loading, or carries no
 * poster art, the tile is a plain dark card with just the name — the row keeps its rhythm either way.
 */
@Composable
private fun GenreTile(name: String, kind: String, key: String, onOpen: () -> Unit) {
    val posters by produceState<List<String>>(emptyList(), key) {
        value = (Meta.peekCatalog(kind, key) ?: Meta.catalog(kind, key)).orEmpty().mapNotNull { it.poster }.distinct().take(4)
    }
    // A fourth poster, if there is one, sits behind as the tile's own art, so it doesn't repeat the fan's top card.
    val back = posters.getOrNull(3) ?: posters.firstOrNull()
    val fan = posters.take(3)
    Tap(onOpen, Modifier.width(220.dp).aspectRatio(16f / 9f), RoundedCornerShape(6.dp)) {
        Box(Modifier.fillMaxSize().background(Ink.surface)) {
            // The back inlay: a genre poster filling the tile, cropped — not a plain panel (the owner's ask).
            back?.let { Artwork(it, name, Modifier.fillMaxSize()) }
            // Fade it to black on the left, under the name, so the text reads cleanly; a lighter foot across the whole tile.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.88f), 0.55f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(scrimDown(0.6f, from = 0.45f)))
            // The fan, moved to the right of the tile (the owner's ask); the tilts grow symmetrically from the top card.
            if (fan.isNotEmpty()) {
                val spread = listOf(0f, -12f, 12f)
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 20.dp), contentAlignment = Alignment.Center) {
                    fan.indices.reversed().forEach { i ->
                        val tilt = spread.getOrElse(i) { 0f }
                        Artwork(
                            fan[i], name,
                            Modifier
                                .offset(x = (tilt * 2.2f).dp, y = if (i == 0) 0.dp else 4.dp)
                                .graphicsLayer { rotationZ = tilt }
                                .size(width = 52.dp, height = 78.dp)
                                .shadow(6.dp, RoundedCornerShape(4.dp))
                                .clip(RoundedCornerShape(4.dp)),
                        )
                    }
                }
            }
            Text(
                sentenceCase(name), Modifier.align(Alignment.BottomStart).padding(12.dp),
                // The app's own type, as its rows' names are: no capitals all through, no spacing out, not heavy.
                style = Type.label.copy(color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "Science Fiction" → "Science fiction": a capital to start with only. A short word in capitals ("TV") stays so. */
private fun sentenceCase(name: String) = name.trim().split(' ')
    .joinToString(" ") { w -> if (w.length <= 3 && w.all { it.isUpperCase() }) w else w.lowercase() }
    .replaceFirstChar { it.uppercase() }

@Composable
private fun Rail(heading: String, onMore: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = EDGE, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // "Because you watched …" names a title in full: two lines rather than cut off.
            Text(heading, Modifier.weight(1f), style = Type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onMore != null) Tap(onMore, shape = CircleShape) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("See all", style = Type.meta)
                    Lc(L.drawable.lucide_ic_chevron_right, tint = Ink.muted, size = 18.dp)
                }
            }
        }
        content()
    }
}

@Composable
private fun Placeholders() {
    Row(Modifier.padding(start = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        repeat(4) { CardPlaceholder(Modifier.width(posterWidth())) }
    }
}

/**
 * A row of posters. With [onEnd], nearing the last few cards asks for more, once each time the end comes into view;
 * a placeholder card stands at the end while [loading].
 */
@Composable
private fun TitleRow(state: LazyListState, titles: List<Title>, onOpen: (Title) -> Unit, loading: Boolean = false, onEnd: (() -> Unit)? = null) {
    if (onEnd != null) {
        val end = androidx.compose.runtime.rememberUpdatedState(onEnd)
        LaunchedEffect(state) {
            androidx.compose.runtime.snapshotFlow { state.layoutInfo.let { i -> i.totalItemsCount > 0 && (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 5 } }
                .collect { near -> if (near) end.value() }
        }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        items(titles, key = { it.imdb }) { t ->
            TitleCard(t.poster ?: t.wide, t.title, { onOpen(t) }, Modifier.width(posterWidth()), info = t.year?.take(4), rating = t.rating)
        }
        if (loading) item(key = "~more~") { CardPlaceholder(Modifier.width(posterWidth())) }
    }
}

/**
 * The TV's billboard, swiped: backdrop, title logo, facts and the two buttons. Portrait
 * stacks the words under the art; landscape sets them beside it, as the TV does.
 */
@Composable
private fun Hero(pager: PagerState, slides: List<com.torrentviewer.core.HeroSlide>, onOpen: (Title) -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit) {
    val heroScope = androidx.compose.runtime.rememberCoroutineScope()
    val count = slides.size
    // Moves on by itself, and waits again after every swipe. One slide (carousel off) never advances.
    LaunchedEffect(pager.settledPage, count) {
        delay(8000)
        if (count > 1) pager.animateScrollToPage((pager.settledPage + 1) % count)
    }
    val wide = isWide()
    // Clean line, upright: the facts and buttons sit under the picture, so the hero grows by their room and the
    // picture keeps its full height (the owner's choice: a tall poster area).
    val height = if (wide) (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    else (LocalConfiguration.current.screenWidthDp * 1.14f).dp + if (HeaderEdge.fade) 0.dp else 158.dp
    Box(Modifier.fillMaxWidth().height(height)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { slides.getOrNull(it)?.title?.imdb ?: it }) { page ->
            val slide = slides.getOrNull(page) ?: return@HorizontalPager
            val start = slide.title
            // The shelf row carries no logo or runtime; the full entry does, and often other, better art. The picture
            // waits a moment for the full entry's ([ART_WAIT_MS]) rather than showing the row's and then swapping it.
            val cached = remember(start.imdb) { Meta.peekTitle(start.imdb, start.kind) }
            var t by remember(start.imdb) { mutableStateOf(cached ?: start) }
            var art by remember(start.imdb) { mutableStateOf(cached?.wide) }
            LaunchedEffect(start.imdb) {
                if (cached != null) return@LaunchedEffect
                val full = async { Meta.title(start.imdb, start.kind) }
                art = (kotlinx.coroutines.withTimeoutOrNull(ART_WAIT_MS) { full.await() } ?: start).wide
                full.await()?.let { t = it }
            }
            // The next title's entry fetched meanwhile, so it opens on its own picture straight away.
            LaunchedEffect(start.imdb) { slides.getOrNull((page + 1) % count)?.title?.let { n -> Meta.title(n.imdb, n.kind) } }
            // Out at home yet, or only in cinemas: as on the title's page (TMDB's answer is kept, so opening it asks again for nothing).
            val tmdb by produceState<com.torrentviewer.core.TmdbTitle?>(null, start.imdb) { value = com.torrentviewer.core.Tmdb.title(start.imdb, start.kind) }
            val release = releaseOf(tmdb, t.isSeries)
            val saved by SavedStore.items.collectAsState()
            val inList = saved.any { it.imdb == t.imdb && it.list == "later" }
            // A franchise slide opens its watch-order page; a plain one opens the title, as Watch does.
            val openTarget: () -> Unit = { slide.order?.let(onOrder) ?: onOpen(t) }
            // The whole billboard is tappable; the buttons keep their own taps.
            val open = Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { openTarget() }
            if (wide) {
                // Fade on (landscape/tablet): the picture fills the width and a black shade down the left carries the white
                // title and facts — no white fade into the page. Fade off keeps the clean look: the picture to one side,
                // its text on the page in the page's ink.
                val shade = HeaderEdge.fade
                Box(open) {
                    art?.let {
                        if (shade) Artwork(it, t.title, Modifier.fillMaxSize().heroShadeSide(), fill = false)
                        else Artwork(it, t.title, Modifier.align(Alignment.TopEnd).fillMaxWidth(0.72f).fillMaxHeight(), fill = false)
                    }
                    slide.order?.let { FranchiseTag(it, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = EDGE + 8.dp, top = 8.dp)) }
                    Column(Modifier.align(Alignment.CenterStart).padding(start = EDGE + 8.dp, top = 40.dp).widthIn(max = 380.dp)) {
                        TitleMark(t, Modifier.widthIn(max = 300.dp), maxHeight = 72.dp, style = Type.display)
                        Facts(t.copy(genres = t.genres.take(2)), Modifier.padding(top = 12.dp), release = release, onDark = shade)
                        t.plot?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.body.copy(color = if (shade) Color.White.copy(alpha = 0.82f) else Ink.text.copy(alpha = 0.78f)), maxLines = 3, overflow = TextOverflow.Ellipsis) }
                        HeroButtons(t, inList, openTarget, slide.order, Modifier.padding(top = 16.dp))
                    }
                }
            } else if (!HeaderEdge.fade) {
                // Clean line (Settings → Appearance): as a title's page lays out — the picture with its logo at its foot,
                // ending on a straight edge, and the facts and buttons below it on the page itself.
                Column(open, horizontalAlignment = Alignment.CenterHorizontally) {
                    // The picture runs down to where the buttons start: the logo and facts sit on its foot.
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        art?.let { Artwork(it, t.title, Modifier.fillMaxSize(), fill = false) }
                        slide.order?.let { FranchiseTag(it, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(EDGE)) }
                        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = EDGE, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.widthIn(max = 280.dp), contentAlignment = Alignment.Center) {
                                TitleMark(t, maxHeight = 84.dp, style = Type.display.copy(textAlign = TextAlign.Center), centred = true)
                            }
                            // The carousel's dots on the poster, under the logo (the owner's choice). Off on a portrait
                            // phone, where they read as clutter and the swipe is plain enough without them (the owner's ask).
                            if (count > 1) HeroTwoDots(
                                onNext = { heroScope.launch { pager.animateScrollToPage((pager.currentPage + 1) % count) } },
                                modifier = Modifier.padding(top = 8.dp),
                                onDark = true,
                            )
                        }
                        // The play on the poster, in the accent (the owner's choice), as a title's page does it.
                        if (isPortraitPhone()) Tap(openTarget, Modifier.align(Alignment.Center), shape = CircleShape) { Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp) }
                    }
                    // The facts on the page, under the picture's edge, not over the picture (the owner's choice).
                    Facts(t.copy(genres = t.genres.take(2)), Modifier.padding(start = EDGE, end = EDGE, top = 14.dp), centred = isPortraitPhone(), release = release)
                    HeroButtons(t, inList, openTarget, slide.order, Modifier.padding(start = EDGE, end = EDGE, top = 14.dp))
                }
            } else {
                Box(open) {
                    art?.let { Artwork(it, t.title, Modifier.fillMaxSize().heroShade(0.35f, topFade = false), fill = false) }
                    if (isPortraitPhone()) Tap(openTarget, Modifier.align(Alignment.Center), shape = CircleShape) { Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp) }
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = EDGE, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.widthIn(max = 280.dp), contentAlignment = Alignment.Center) {
                            TitleMark(t, maxHeight = 84.dp, style = Type.display.copy(textAlign = TextAlign.Center), centred = true)
                        }
                        Facts(t.copy(genres = t.genres.take(2)), Modifier.padding(top = 12.dp), centred = isPortraitPhone(), onDark = true)
                        HeroFootnote(slide.order, release)
                        HeroButtons(t, inList, openTarget, slide.order, Modifier.padding(top = 16.dp))
                    }
                }
            }
        }
        // The clean layout carries its dots on the poster (above); the fade and wide ones keep them at the foot — but
        // not on a portrait phone, where the owner asked for no dots in the header.
        if (count > 1 && (wide || HeaderEdge.fade)) HeroTwoDots(
            onNext = { heroScope.launch { pager.animateScrollToPage((pager.currentPage + 1) % count) } },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
        )
    }
}


/** Default 2-dot pagination for the Home Hero: a longer active pill on the left, a tappable next dot on the right. */
@Composable
private fun HeroTwoDots(onNext: () -> Unit, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val activeColor = if (onDark) Color.White else Ink.text
    val idleColor = if (onDark) Color.White.copy(alpha = 0.45f) else Ink.text.copy(alpha = 0.42f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(vertical = 8.dp).padding(end = 4.dp).width(24.dp).height(8.dp).clip(CircleShape).background(activeColor))
        Tap(onNext, shape = CircleShape) {
            Box(Modifier.padding(horizontal = 4.dp, vertical = 8.dp).size(10.dp).clip(CircleShape).background(idleColor))
        }
        Tap(onNext, shape = CircleShape) {
            Box(Modifier.padding(horizontal = 4.dp, vertical = 8.dp).size(10.dp).clip(CircleShape).background(idleColor))
        }
    }
}

/**
 * The stacked-deck hero (Settings → Appearance → "Stacked cards"): the front slide as a rounded card, a few more fanned
 * behind it so they peek at the foot, and arrows to step through. The deck advances by itself and waits after a tap, as
 * the sliding carousel does. Its own index, not the shared [PagerState], drives it — the deck is drawn by hand, not a pager.
 */
@Composable
private fun HeroStack(slides: List<com.torrentviewer.core.HeroSlide>, onOpen: (Title) -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit) {
    val count = slides.size
    var idx by remember(count) { mutableIntStateOf(0) }
    val cur = idx.coerceIn(0, count - 1)
    // Moves on by itself every 8s, and waits again after every step. One card never advances.
    LaunchedEffect(cur, count) { delay(8000); if (count > 1) idx = (cur + 1) % count }
    val wide = isWide()
    val height = if (wide) (LocalConfiguration.current.screenHeightDp * 0.78f).dp
    else (LocalConfiguration.current.screenWidthDp * 1.10f).dp + if (HeaderEdge.fade) 0.dp else 150.dp
    val depth = minOf(3, count - 1)
    val peek = 12.dp
    val cardH = height - peek * depth
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.fillMaxWidth().height(height).statusBarsPadding()) {
        // The cards behind, deepest first so the front lands on top: each pushed down a notch and drawn a touch narrower,
        // so the next one peeks below the front (the owner's choice: a swipe reveals the card below).
        for (j in depth downTo 1) {
            val s = slides[(cur + j) % count].title
            val bg = s.wide ?: "https://images.metahub.space/background/medium/${s.imdb}/img"
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = peek * j).fillMaxWidth(1f - j * 0.05f).height(cardH)
                    .clip(RoundedCornerShape(16.dp)).background(Ink.surface),
            ) {
                Artwork(bg, s.title, Modifier.fillMaxSize(), fill = false)
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.35f + j * 0.12f)))
            }
        }
        // The front card: full width, no side margin (the owner's choice). A horizontal swipe steps the deck — no arrows
        // any more — and a plain tap plays it. [HeroCard] consumes the swipe so it never also fires the tap or the list scroll.
        HeroCard(
            slides[cur], Modifier.align(Alignment.TopCenter).fillMaxWidth().height(cardH), onOpen, onOrder,
            onStep = { d -> if (count > 1) idx = ((cur + d) % count + count) % count },
        )
    }
    if (count > 1) HeroTwoDots(
        onNext = { idx = (cur + 1) % count },
        modifier = Modifier.padding(top = 6.dp),
    )
    }
}

/** One stacked-hero card: the slide's full entry (logo, facts) over its picture, a franchise tag when it's a journey. */
@Composable
private fun HeroCard(slide: com.torrentviewer.core.HeroSlide, modifier: Modifier, onOpen: (Title) -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit, onStep: (Int) -> Unit) {
    val start = slide.title
    val cached = remember(start.imdb) { Meta.peekTitle(start.imdb, start.kind) }
    var t by remember(start.imdb) { mutableStateOf(cached ?: start) }
    var art by remember(start.imdb) { mutableStateOf(cached?.wide) }
    LaunchedEffect(start.imdb) {
        if (cached != null) return@LaunchedEffect
        val full = async { Meta.title(start.imdb, start.kind) }
        art = (kotlinx.coroutines.withTimeoutOrNull(ART_WAIT_MS) { full.await() } ?: start).wide
        full.await()?.let { t = it }
    }
    val tmdb by produceState<com.torrentviewer.core.TmdbTitle?>(null, start.imdb) { value = com.torrentviewer.core.Tmdb.title(start.imdb, start.kind) }
    val release = releaseOf(tmdb, t.isSeries)
    val openTarget: () -> Unit = { slide.order?.let(onOrder) ?: onOpen(t) }
    // The latest stepper, so the gesture (set up once) always moves from the current card, not the one it was built on.
    val step = androidx.compose.runtime.rememberUpdatedState(onStep)
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(Ink.surface)
            // Tap and swipe share this one node, so there is no parent/child race. The horizontal drag is consumed, so a
            // swipe reaches neither the tap (play) nor the Home list's vertical scroll — only a real tap plays. The travel
            // is kept in a local that resets each drag, so there is no cross-card state to go stale.
            .pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = { acc = 0f },
                    onDragEnd = { if (acc <= -48f) step.value(1) else if (acc >= 48f) step.value(-1) },
                    onDragCancel = { acc = 0f },
                ) { change, amount -> acc += amount; change.consume() }
            }
            .clickable(remember { MutableInteractionSource() }, indication = null) { openTarget() },
    ) {
        art?.let { Artwork(it, t.title, Modifier.fillMaxSize().heroShade(0.4f, topFade = false), fill = false) }
        // The big round play on the poster, in the accent — the same billboard play the sliding hero uses, not a labelled
        // "Watch" pill (the owner's choice: the big in-hero play, on the stacked card too).
        Tap(openTarget, Modifier.align(Alignment.Center), shape = CircleShape) { Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp) }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = 280.dp), contentAlignment = Alignment.Center) {
                TitleMark(t, maxHeight = 76.dp, style = Type.display.copy(textAlign = TextAlign.Center), centred = true)
            }
            Facts(t.copy(genres = t.genres.take(2)), Modifier.padding(top = 10.dp), centred = true, onDark = true)
            HeroFootnote(slide.order, release)
        }
    }
}

/**
 * The "Coverflow" hero (Settings → Appearance → Home hero): one wide poster held in the centre, with the next and the
 * previous slide tucked part-way *behind* it so only a sliver of each sneaks out at the sides, like a carousel. The
 * neighbours are shrunk and drained to grey; the centre is full size, full colour and lifted on a soft shadow. A swipe
 * glides the next poster into the middle, where it grows and gains colour while the old one slides back, greys and drops
 * behind. The pager loops, so there is always a card on both sides — even the first one (the owner's ask: a shuffle, no
 * dead edge). Each card still plays on a tap.
 */
@Composable
private fun HeroCover(slides: List<com.torrentviewer.core.HeroSlide>, onOpen: (Title) -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit) {
    val heroScope = androidx.compose.runtime.rememberCoroutineScope()
    val count = slides.size
    if (count == 0) return
    val loop = count > 1
    // Looping is a huge page count read modulo the slides, started in the middle so it runs either way for a very long
    // time before it could reach an end. A single slide can't loop, so it stays one page.
    val pageCount = if (loop) count * 1000 else 1
    val pager = rememberPagerState(initialPage = if (loop) (pageCount / 2).let { it - it % count } else 0) { pageCount }
    LaunchedEffect(pager.settledPage, loop) {
        delay(8000)
        if (loop) pager.animateScrollToPage(pager.settledPage + 1)
    }
    val wide = isWide()
    val height = if (wide) (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    else (LocalConfiguration.current.screenWidthDp * 1.10f).dp + if (HeaderEdge.fade) 0.dp else 150.dp
    val screenW = LocalConfiguration.current.screenWidthDp
    // The centre card is wide (the owner's ask); the side padding is the strip its tucked-behind neighbours sneak through.
    // Wider again at 0.88, so the centre covers more of each neighbour and the sliver either side is narrower.
    val cardW = (screenW * 0.88f).dp
    val sidePad = ((screenW.dp - cardW) / 2).coerceAtLeast(0.dp)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    HorizontalPager(
        pager, Modifier.fillMaxWidth().height(height).statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = sidePad), pageSpacing = 0.dp,
        beyondViewportPageCount = 1,
        key = { it },
    ) { page ->
        val slide = slides[((page % count) + count) % count]
        // Signed distance from the centre: 0 centred, +1 one step right, -1 one step left; fractional mid-swipe.
        val offset = ((page - pager.currentPage) - pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
        val dist = kotlin.math.abs(offset)
        HeroCoverCard(
            slide, 1f - dist, onOpen, onOrder,
            Modifier.fillMaxSize()
                // The centred card draws on top; each neighbour sits behind it.
                .zIndex(1f - dist)
                .graphicsLayer {
                    // Neighbours stay close to full height (0.93), not shrunk to 0.80 — against this tall card a bigger
                    // shrink left them as short stubs with dark gaps top and bottom; the owner wants them nearly as tall as
                    // the centre, so their rounded top and bottom corners read as a full card peeking (their reference).
                    val s = androidx.compose.ui.util.lerp(0.93f, 1f, 1f - dist)
                    scaleX = s
                    scaleY = s
                    // Pull each neighbour inward so the wide centre overlaps it and only a sliver sneaks out — a real
                    // coverflow tuck, not two cards sitting apart with a gap. At 0.64 a neighbour's far edge ran past the
                    // screen, so the pager cut it square and the sliver read as a flat strip (the owner's note). At 0.91 the
                    // whole card lands inside the screen, so its outer corners curve away top and bottom like the centre's.
                    translationX = -offset * size.width * 0.91f
                    // No shadow under the cards. The 20dp one the centre used to ride spilled past the card's foot and
                    // its outer edge read as a faint grey band under the dots — invisible on a near-black page, plain on
                    // warm paper (the owner caught it there). The tuck and the drained neighbours carry the depth instead.
                    shadowElevation = 0f
                    shape = RoundedCornerShape(16.dp)
                    clip = false
                },
        )
    }
        // Dots under the carousel, one per slide (the loop's page read modulo the slides), the current one filled.
        val active = ((pager.currentPage % count) + count) % count
        if (loop) HeroTwoDots(
            onNext = { heroScope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
            modifier = Modifier.padding(top = 8.dp),
        )
        // The centred card's synopsis, under the carousel (below the art, not on it — the owner's ask). A crossfade swaps
        // it as the centre changes, so the text follows whichever card you've landed on.
        androidx.compose.animation.Crossfade(slides[active], label = "heroSynopsis") { s -> HeroSynopsis(s) }
    }
}

/**
 * The centred Coverflow card's synopsis, shown under the carousel (below the art, not on it — the owner's ask). It loads
 * the plot the way the card loads its picture: the cached title first, then the full /meta fills it in. No plot, no row.
 */
@Composable
private fun HeroSynopsis(slide: com.torrentviewer.core.HeroSlide) {
    val start = slide.title
    val cached = remember(start.imdb) { Meta.peekTitle(start.imdb, start.kind) }
    var plot by remember(start.imdb) { mutableStateOf((cached ?: start).plot) }
    LaunchedEffect(start.imdb) {
        if (!plot.isNullOrBlank()) return@LaunchedEffect
        Meta.title(start.imdb, start.kind)?.plot?.let { plot = it }
    }
    val text = plot?.trim().orEmpty()
    if (text.isEmpty()) return
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 16.dp).padding(horizontal = EDGE),
        style = Type.body.copy(textAlign = TextAlign.Center),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One Coverflow card: the slide's picture (grey at a neighbour, full colour at the centre by [saturation]), logo, facts and the big round play; a tap plays it. */
@Composable
private fun HeroCoverCard(slide: com.torrentviewer.core.HeroSlide, saturation: Float, onOpen: (Title) -> Unit, onOrder: (com.torrentviewer.core.WatchOrder) -> Unit, modifier: Modifier) {
    val start = slide.title
    val cached = remember(start.imdb) { Meta.peekTitle(start.imdb, start.kind) }
    var t by remember(start.imdb) { mutableStateOf(cached ?: start) }
    var art by remember(start.imdb) { mutableStateOf(cached?.wide) }
    LaunchedEffect(start.imdb) {
        if (cached != null) return@LaunchedEffect
        val full = async { Meta.title(start.imdb, start.kind) }
        art = (kotlinx.coroutines.withTimeoutOrNull(ART_WAIT_MS) { full.await() } ?: start).wide
        full.await()?.let { t = it }
    }
    val tmdb by produceState<com.torrentviewer.core.TmdbTitle?>(null, start.imdb) { value = com.torrentviewer.core.Tmdb.title(start.imdb, start.kind) }
    val release = releaseOf(tmdb, t.isSeries)
    val openTarget: () -> Unit = { slide.order?.let(onOrder) ?: onOpen(t) }
    // Full colour at the centre, grey at a neighbour; it fades through as the card slides in or out.
    val filter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
        androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(saturation.coerceIn(0f, 1f)) },
    )
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Ink.surface).clickable(remember { MutableInteractionSource() }, indication = null) { openTarget() }) {
        art?.let { Artwork(it, t.title, Modifier.fillMaxSize(), fill = false, colorFilter = filter) }
        // A shadow cast up from the foot of the card, not a fade into the surface: the art stays visible and the facts
        // sit on a darkened base. (bottomScrim ate the art's alpha, so the bottom read as a flat tint — the owner's note.)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.5f).background(
                Brush.verticalGradient(
                    0f to Color.Transparent, 0.4f to Color.Black.copy(alpha = 0.35f),
                    0.75f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black.copy(alpha = 0.9f),
                ),
            ),
        )
        Tap(openTarget, Modifier.align(Alignment.Center), shape = CircleShape) { Lc(R.drawable.ic_play_round, Modifier.padding(12.dp), tint = Color.White, size = 112.dp) }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = 280.dp), contentAlignment = Alignment.Center) {
                TitleMark(t, maxHeight = 76.dp, style = Type.display.copy(textAlign = TextAlign.Center), centred = true)
            }
            Facts(t.copy(genres = t.genres.take(2)), Modifier.padding(top = 10.dp), centred = true, onDark = true)
            HeroFootnote(slide.order, release)
        }
    }
}

/**
 * The line under a hero card's facts: the franchise pill beside the release date. The pill used to float in the card's
 * top corner, away from everything it belongs with — it is one more fact about the slide, so it rides this line (the
 * owner's ask). With no order it is the release line exactly as [Facts] would have drawn it, which is why the release
 * is passed here instead of to [Facts].
 */
@Composable
private fun HeroFootnote(order: com.torrentviewer.core.WatchOrder?, release: String?) {
    if (order == null && release == null) return
    Row(
        Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        order?.let { FranchiseTag(it) }
        release?.let { Text(it, style = Type.meta.copy(color = Color.White.copy(alpha = 0.9f)), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A small pill over a franchise slide's art, so the billboard reads as a journey, not one film. */
@Composable
private fun FranchiseTag(order: com.torrentviewer.core.WatchOrder, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(100)).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Lc(L.drawable.lucide_ic_list_ordered, tint = Color.White, size = 13.dp)
        Text("Watch order · ${order.films.size} films", style = Type.meta.copy(color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 11.sp))
    }
}

@Composable
private fun HeroButtons(t: Title, inList: Boolean, onPlay: () -> Unit, order: com.torrentviewer.core.WatchOrder?, modifier: Modifier) {
    if (isPortraitPhone()) {
        // Upright: no button here now (the owner's ask). The big add-to-list plus was redundant — My List lives on the
        // title page, and the hero opens on a tap — so the art runs clean with just the facts beneath it.
        return
    }
    // Tablet / landscape: the pair of buttons as before. A franchise slide's lead button opens the order instead.
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val each = Modifier.widthIn(min = 132.dp)
        Button(if (order != null) "Watch order" else "Watch", onPlay, each, icon = L.drawable.lucide_ic_play, primary = true, glass = true)
        // Wide enough for "In My List", and the details screen's toggle: a green disc springs in behind the tick.
        Button(
            if (inList) "In My Listing" else "My Listing", { SavedStore.toggle(t) }, each,
            icon = if (inList) L.drawable.lucide_ic_check else L.drawable.lucide_ic_plus, on = inList, glass = true,
        )
    }
}

private object HeroCache {
    fun get(key: String, maxAgeMs: Long): List<Title> = runCatching {
        val raw = com.torrentviewer.core.Kv.cached(key) ?: return emptyList()
        val root = org.json.JSONObject(raw)
        val at = root.optLong("at", 0L)
        if (at <= 0L || System.currentTimeMillis() - at > maxAgeMs) return emptyList()
        val arr = root.optJSONArray("items") ?: return emptyList()
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val genres = o.optJSONArray("genres")?.let { g -> List(g.length()) { idx -> g.optString(idx) } }.orEmpty()
            Title(
                imdb = o.optString("imdb"),
                kind = o.optString("kind", "movie"),
                title = o.optString("title"),
                year = o.optString("year").ifEmpty { null },
                rating = o.optString("rating").ifEmpty { null },
                genres = genres,
                poster = o.optString("poster").ifEmpty { null },
                plot = o.optString("plot").ifEmpty { null },
                backdrop = o.optString("backdrop").ifEmpty { null },
                logo = o.optString("logo").ifEmpty { null },
                runtime = o.optString("runtime").ifEmpty { null },
                type = o.optString("type").ifEmpty { if (o.optString("kind", "movie") == "movie") "movie" else "series" },
            )
        }.filter { it.imdb.isNotBlank() && it.title.isNotBlank() }
    }.getOrDefault(emptyList())

    fun put(key: String, titles: List<Title>) {
        runCatching {
            val arr = org.json.JSONArray()
            titles.forEach { t ->
                arr.put(
                    org.json.JSONObject()
                        .put("imdb", t.imdb)
                        .put("kind", t.kind)
                        .put("title", t.title)
                        .put("year", t.year ?: "")
                        .put("rating", t.rating ?: "")
                        .put("genres", org.json.JSONArray(t.genres))
                        .put("poster", t.poster ?: "")
                        .put("plot", t.plot ?: "")
                        .put("backdrop", t.backdrop ?: "")
                        .put("logo", t.logo ?: "")
                        .put("runtime", t.runtime ?: "")
                        .put("type", t.type)
                )
            }
            val root = org.json.JSONObject()
                .put("at", System.currentTimeMillis())
                .put("items", arr)
            com.torrentviewer.core.Kv.cache(key, root.toString())
        }
    }
}
