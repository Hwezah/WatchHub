@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.torrentviewer.mobile

import com.torrentviewer.core.posterGradient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.torrentviewer.core.Updates
import com.torrentviewer.core.savedPicture
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.torrentviewer.core.Backup
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.ProgressLine
import com.torrentviewer.core.latestPerTitle
import com.torrentviewer.core.left
import com.torrentviewer.core.remoteArt
import com.torrentviewer.core.titleKey
import com.torrentviewer.core.LANGS
import com.torrentviewer.core.Phase
import com.torrentviewer.core.SUB_SIZES
import com.torrentviewer.core.langName
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torrentviewer.core.EMOJI_ICONS
import com.torrentviewer.core.Avatar
import com.torrentviewer.core.CACHE_CAPS
import com.torrentviewer.core.cacheCapLabel
import com.torrentviewer.core.COLOURS
import com.torrentviewer.core.GENRES
import com.torrentviewer.core.GUEST
import com.torrentviewer.core.Hit
import com.torrentviewer.core.History
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Item
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Meta
import com.torrentviewer.core.Profile
import com.torrentviewer.core.Profiles
import com.torrentviewer.core.SavedStore
import com.torrentviewer.core.Searches
import com.torrentviewer.core.Secrets
import com.torrentviewer.core.Stremio
import com.torrentviewer.core.TorBox
import com.torrentviewer.core.Kv
import com.torrentviewer.core.Kids
import com.torrentviewer.core.Addons
import com.torrentviewer.core.bytes
import com.torrentviewer.core.playedSize
import com.torrentviewer.core.DeviceCode
import com.torrentviewer.core.Settings
import com.torrentviewer.core.SettingsStore
import com.torrentviewer.core.Sort
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Title
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.ago
import com.torrentviewer.core.AvatarImage
import com.torrentviewer.core.Avatars
import androidx.compose.foundation.border
import com.torrentviewer.core.colorOf
import com.torrentviewer.core.parseEpisode
import com.torrentviewer.core.searchStreams
import com.torrentviewer.core.fromLastYears
import com.torrentviewer.core.sortTitles
import com.torrentviewer.core.ADDON_SHELF
import com.torrentviewer.core.TOP_SHELF
import com.torrentviewer.core.imdbScore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

/** Poster columns: three across a phone held upright, more turned sideways ([PosterGrid]). */
private val POSTER = PosterGrid

private fun subOf(t: Title): String {
    val kindLabel = when (t.kind.lowercase()) {
        "channel", "live", "livetv", "live tv" -> "Live TV"
        "tv", "series" -> "Series"
        "movie", "film" -> "Film"
        else -> if (t.isSeries) "Series" else t.kind.replaceFirstChar { it.uppercase() }.ifBlank { "Live TV" }
    }
    return listOfNotNull(kindLabel, if (kindLabel == "Live TV") null else t.year?.take(4)).joinToString("  ·  ")
}

/* -------------------------------------------------------------- catalog */

/** App-wide: whether "See all" lists leave out cartoons and anime (Settings → No Animation Results). */
private const val NO_ANIMATION = "noAnimation"

/** How far back an addon's list shows in "See all": what's recent, not a century of film. */
private const val RECENT_YEARS = 10

/** How much of a list is read before its order shows: enough for the top of every year. */
private const val FIRST_ORDER = 400

/**
 * How much of a list is read to put it in order, the rest after [FIRST_ORDER] while the grid is up: a list ranked by
 * rating across all years ("Highly Rated") holds only a few dozen of any one year in its first 400. Past this, later
 * pages still come as the grid is scrolled. ponytail: a list of thousands is cut here; raise it if a year still runs short.
 */
private const val WHOLE_LIST = 2000

/**
 * A whole shelf as a grid, with the phone's four orders. An addon's list opens newest first, a year at a time and each
 * year's best rated first, the whole list read for it; the built-in shelves open as they're ranked.
 */
@Composable
fun CatalogScreen(shelf: Shelf, onOpen: (Title) -> Unit, onBack: () -> Unit) {
    // A Genres tile's list: Movies and Shows tabs, each kind's own browse list in that genre (Xperience keeps them apart).
    val kinds = remember(shelf.genre) { shelf.genre?.let { com.torrentviewer.core.Addons.genreKinds(it) } }
    var tab by rememberSaveable(shelf.genre) { mutableStateOf(shelf.kind) }
    val kind = if (kinds != null) tab else shelf.kind
    val genreKey = if (kinds != null) kinds[tab] else shelf.genre
    /** A tab with no list of that genre (no "Horror" among series): nothing to fetch, rather than every show there is. */
    val missing = kinds != null && genreKey == null
    var sort by rememberSaveable { mutableStateOf(if (genreKey?.startsWith(ADDON_SHELF) == true) Sort.YEAR else Sort.POPULAR) }
    var filterOpen by remember { mutableStateOf(false) }
    var selectedCountries by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var selectedRatings by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val activeFilterCount = selectedCountries.size + selectedRatings.size
    // Top rated is the genre's real best, not just its fifty most popular reordered. An addon's list is only itself.
    val source = if (sort == Sort.RATING && genreKey?.startsWith(ADDON_SHELF) != true) TOP_SHELF + genreKey.orEmpty() else genreKey
    var titles by remember(source, kind) { mutableStateOf(if (missing) emptyList() else Meta.peekCatalog(kind, source)) }
    LaunchedEffect(source, kind) { if (!missing && titles.isNullOrEmpty()) titles = Meta.catalog(kind, source) }
    // An addon's film list shows its last ten years only (the owner's choice: it runs back to silent films); the built-in
    // shelves are this week's popular and IMDb's best, whatever their age. Series carry only their debut year, so the
    // same window wrongly drops shows that began earlier but are still airing (a Thriller series from 2014, say) and
    // empties the Shows grid — so it applies to films only; series show the whole addon list, newest debut first.
    val recentOnly = genreKey?.startsWith(ADDON_SHELF) == true && kind == "movie"
    val thisYear = remember { java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) }
    // Cartoons and anime hidden when asked (Settings → No Animation Results) — not in a list that is them.
    val drawnList = shelf.title.contains("Anim", true) || genreKey.orEmpty().contains("Anim", true)
    val noAnimation = remember { com.torrentviewer.core.Kv.global(NO_ANIMATION) == "1" }
    var countryMap by remember(kind, source) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var resolvingCountries by remember(kind, source) { mutableStateOf(false) }
    LaunchedEffect(selectedCountries, titles, kind, source) {
        if (selectedCountries.isEmpty()) {
            resolvingCountries = false
            return@LaunchedEffect
        }
        val missingCountries = titles.orEmpty().filter {
            it.country.isNullOrBlank() && it.imdb.startsWith("tt") && it.imdb !in countryMap
        }
        if (missingCountries.isEmpty()) {
            resolvingCountries = false
            return@LaunchedEffect
        }
        resolvingCountries = true
        try {
            val sem = kotlinx.coroutines.sync.Semaphore(6)
            val updates = java.util.concurrent.ConcurrentHashMap<String, String>()
            kotlinx.coroutines.coroutineScope {
                missingCountries.forEach { t ->
                    launch {
                        sem.acquire()
                        try {
                            val c = Meta.countryOf(t.imdb, t.kind).orEmpty()
                            updates[t.imdb] = c
                            if (updates.size % 4 == 0 || updates.size == missingCountries.size) {
                                countryMap = countryMap + updates
                            }
                        } finally {
                            sem.release()
                        }
                    }
                }
            }
            if (updates.isNotEmpty()) countryMap = countryMap + updates
        } finally {
            resolvingCountries = false
        }
    }
    val hasAnyCountry = remember(titles, countryMap) {
        titles.orEmpty().any { !it.country.isNullOrBlank() } || countryMap.values.any { it.isNotBlank() }
    }
    val shown = remember(titles, sort, noAnimation, selectedCountries, selectedRatings, countryMap) {
        Kids.only(titles.orEmpty())
            .let { if (recentOnly) fromLastYears(it, RECENT_YEARS, thisYear) else it }
            .let { if (noAnimation && !drawnList) com.torrentviewer.core.withoutAnimation(it) else it }
            .let { list ->
                if (selectedCountries.isEmpty()) list
                else list.filter { t ->
                    val c = t.country?.takeIf { it.isNotBlank() } ?: countryMap[t.imdb].orEmpty()
                    c.isNotBlank() && selectedCountries.any { want ->
                        val aliases = when (want) {
                            "United States" -> listOf("United States", "USA", "U.S.")
                            "United Kingdom" -> listOf("United Kingdom", "UK", "U.K.", "Great Britain")
                            "South Korea" -> listOf("South Korea", "Korea")
                            else -> listOf(want)
                        }
                        aliases.any { c.contains(it, ignoreCase = true) }
                    }
                }
            }
            .let { list ->
                if (selectedRatings.isEmpty()) list
                else list.filter { t ->
                    val r = t.rating?.trim()?.toDoubleOrNull() ?: return@filter false
                    selectedRatings.any { band ->
                        when (band) {
                            "4-5" -> r >= 4.0 && r < 5.0
                            "5-6" -> r >= 5.0 && r < 6.0
                            "6-7" -> r >= 6.0 && r < 7.0
                            "7-8" -> r >= 7.0 && r < 8.0
                            "8-9" -> r >= 8.0 && r < 9.0
                            "9-10" -> r >= 9.0 && r <= 10.0
                            else -> true
                        }
                    }
                }
            }
            .let { sortTitles(it, sort) }
    }
    val grid = rememberLazyGridState()
    /** A longer list in, never a shorter one: a scroll's page and the ordering's can finish in either order. */
    fun grow(next: List<Title>?) {
        if (next != null && next.size > (titles?.size ?: 0)) titles = next
    }
    // Put in an order of its own (by year, rating, name): the list read first, a few pages at once, so a year isn't
    // done before its later pages came. Hidden until [FIRST_ORDER] are in; then shown while the rest, up to
    // [WHOLE_LIST], slots into place (the grid keeps its place by the card at the top). The catalogue's own order
    // needs only what's scrolled to.
    var filling by remember(source) { mutableStateOf(false) }
    var topping by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, sort, titles != null) {
        if (sort == Sort.POPULAR || titles == null || missing) {
            filling = false
            topping = false
            return@LaunchedEffect
        }
        filling = (titles?.size ?: 0) < FIRST_ORDER
        topping = !filling
        try {
            while ((titles?.size ?: 0) < WHOLE_LIST && Meta.pages(kind, source)) {
                val next = Meta.more(kind, source, batch = 4) ?: break
                grow(next)
                if (filling && (titles?.size ?: 0) >= FIRST_ORDER) {
                    filling = false
                    topping = true
                }
            }
        } finally {
            // Also when another order is picked mid-way, which starts this afresh.
            filling = false
            topping = false
        }
    }
    // Near the foot of the grid, the list's next page (an addon that pages, Cinemeta's lists): newest-first lists go on
    // back in time rather than stopping at the first answer's twenty-odd.
    var loading by remember(source) { mutableStateOf(false) }
    LaunchedEffect(grid, source) {
        androidx.compose.runtime.snapshotFlow { grid.layoutInfo.let { i -> i.totalItemsCount > 1 && (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 9 } }
            .collect { near ->
                if (near && !missing && !loading && !filling && !topping && titles != null && Meta.pages(kind, source)) {
                    loading = true
                    grow(Meta.more(kind, source))
                    loading = false
                }
            }
    }
    val swipeModifier = if (kinds != null) {
        Modifier.horizontalTabSwipe(
            key = tab,
            onSwipeLeft = { if (tab != "tv") tab = "tv" },
            onSwipeRight = { if (tab != "movie") tab = "movie" },
        )
    } else Modifier
    Box(Modifier.fillMaxSize().then(swipeModifier)) {
        LazyVerticalGrid(
            POSTER,
            state = grid,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = NAV_CLEARANCE),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Heading(shelf.title, Modifier.padding(start = 48.dp, end = if (isPortraitPhone()) 48.dp else 0.dp), centred = isPortraitPhone())
                    // No line under these (the owner's choice): the chosen one has the red dot beside it instead.
                    if (kinds != null) TextTabs(listOf("Movies", "Shows"), if (tab == "tv") 1 else 0, dotAt = if (tab == "tv") 1 else 0, underline = false) { tab = if (it == 1) "tv" else "movie" }
                    // End to end, like the app's other pill rows. No A–Z here (the owner's choice); No Animation is in Settings.
                    SpreadRow(min = 6.dp) {
                        Sort.entries.filter { it != Sort.TITLE }.forEach { s -> Chip(s.label, s == sort, onClick = { sort = s }, compact = true) }
                        Chip(
                            "Sort",
                            activeFilterCount > 0,
                            onClick = { filterOpen = true },
                            icon = L.drawable.lucide_ic_sliders_horizontal,
                            compact = true,
                        )
                    }
                    // The rest of the list still coming in, each title to its year: centred on an upright phone (the owner's rule).
                    if (resolvingCountries && !topping) Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (isPortraitPhone()) Arrangement.Center else Arrangement.Start,
                    ) {
                        Spinner(size = 24.dp)
                        Text("Checking countries…", Modifier.padding(start = 8.dp), style = Type.meta)
                    }
                    if (topping) Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (isPortraitPhone()) Arrangement.Center else Arrangement.Start,
                    ) {
                        Spinner(size = 24.dp)
                        Text("Adding the rest of the list · ${titles?.size ?: 0} titles", Modifier.padding(start = 8.dp), style = Type.meta)
                    }
                }
            }
            if (titles == null) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { Spinner(size = 36.dp) } }
            else if (filling) item(span = { GridItemSpan(maxLineSpan) }) {
                // The order shows once the list is all in, rather than titles jumping about as each page lands.
                Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spinner(size = 36.dp)
                    Text("Putting the list in order · ${titles?.size ?: 0} titles", Modifier.padding(top = 12.dp), style = Type.meta)
                }
            }
            else if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyNote(if (kinds != null && genreKey == null) "No ${if (tab == "tv") "shows" else "films"} in this genre." else "Nothing on this shelf right now.")
            }
            if (!filling) items(shown, key = { it.imdb }) { t -> PosterCard(t, { onOpen(t) }, sub = subOf(t)) }
            // Read to its end: how many it held, so a short year is the list's, not the app's.
            if (!filling && !topping && !loading && sort != Sort.POPULAR && shown.isNotEmpty() && !Meta.pages(kind, source)) item(key = "~end~", span = { GridItemSpan(maxLineSpan) }) {
                Text(if (recentOnly) "All ${shown.size} titles from the last $RECENT_YEARS years in this list" else "All ${shown.size} titles in this list", Modifier.fillMaxWidth().padding(vertical = 16.dp), style = Type.meta, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            if (loading) item(key = "~more~", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { Spinner(size = 28.dp) } }
        }
        BackButton(onBack)
    }
    if (filterOpen) {
        CatalogFilterSheet(
            selectedCountries = selectedCountries,
            selectedRatings = selectedRatings,
            hasCountryData = hasAnyCountry,
            onChangeCountries = { selectedCountries = it },
            onChangeRatings = { selectedRatings = it },
            onClear = { selectedCountries = emptySet(); selectedRatings = emptySet() },
            onDismiss = { filterOpen = false },
        )
    }
}

private val FILTER_COUNTRIES = listOf(
    "United States", "United Kingdom", "Canada", "Australia",
    "France", "Germany", "Spain", "Italy", "Ireland", "New Zealand",
    "South Korea", "Japan", "China", "India", "Thailand",
    "Turkey", "Brazil", "Mexico", "Nigeria", "South Africa",
)

private val FILTER_RATINGS = listOf(
    "4-5" to "4 – 5",
    "5-6" to "5 – 6",
    "6-7" to "6 – 7",
    "7-8" to "7 – 8",
    "8-9" to "8 – 9",
    "9-10" to "9 – 10",
)

@Composable
private fun CatalogFilterSheet(
    selectedCountries: Set<String>,
    selectedRatings: Set<String>,
    hasCountryData: Boolean,
    onChangeCountries: (Set<String>) -> Unit,
    onChangeRatings: (Set<String>) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) } // 0 = Countries, 1 = Ratings
    BottomSheet("Filter", onDismiss) {
        // Two text-only tabs with a dot on the left of the active tab, swipeable left/right.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).horizontalTabSwipe(
                key = tab,
                onSwipeLeft = { if (tab == 0) tab = 1 },
                onSwipeRight = { if (tab == 1) tab = 0 },
            ),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("Countries", "Ratings").forEachIndexed { i, label ->
                    val on = tab == i
                    Tap({ tab = i }, shape = RoundedCornerShape(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            if (on) {
                                Box(
                                    Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(Ink.accent),
                                )
                            }
                            Text(
                                label,
                                style = Type.label.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (on) Ink.text else Ink.muted,
                                ),
                            )
                        }
                    }
                }
            }
            if (tab == 0 && !hasCountryData) {
                Text(
                    "Looks up each title's country in the background and caches it on your phone.",
                    Modifier.padding(bottom = 8.dp),
                    style = Type.meta.copy(color = Ink.muted, fontSize = 12.sp),
                )
            }
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tab == 0) {
                    lazyItems(FILTER_COUNTRIES, key = { it }) { c ->
                        val checked = c in selectedCountries
                        Tap(
                            onClick = { onChangeCountries(if (checked) selectedCountries - c else selectedCountries + c) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(c, style = Type.label.copy(color = if (checked) Ink.text else Ink.muted))
                                if (checked) Lc(L.drawable.lucide_ic_check, tint = Ink.accent, size = 18.dp)
                            }
                        }
                    }
                } else {
                    lazyItems(FILTER_RATINGS, key = { it.first }) { (key, label) ->
                        val checked = key in selectedRatings
                        Tap(
                            onClick = { onChangeRatings(if (checked) selectedRatings - key else selectedRatings + key) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("IMDb $label", style = Type.label.copy(color = if (checked) Ink.text else Ink.muted))
                                if (checked) Lc(L.drawable.lucide_ic_check, tint = Ink.accent, size = 18.dp)
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tap(onClick = onClear, shape = RoundedCornerShape(6.dp)) { pressed ->
                    val tint = if (pressed) Ink.accent else Ink.muted
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Lc(L.drawable.lucide_ic_x, tint = tint, size = 18.dp)
                        Text("Clear", style = Type.label.copy(color = tint, fontWeight = FontWeight.SemiBold))
                    }
                }
                Box(Modifier.width(1.dp).height(18.dp).background(Ink.stroke))
                Tap(onClick = onDismiss, shape = RoundedCornerShape(6.dp)) { pressed ->
                    val tint = if (pressed) Ink.accent else Ink.text
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Lc(L.drawable.lucide_ic_check, tint = tint, size = 18.dp)
                        Text("Done", style = Type.label.copy(color = tint, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}

/* --------------------------------------------------------------- search */

/** "2020s"… and before 1990 one bucket; the year a title's releaseInfo starts with. */
private val DECADES = listOf(2020 to "2020s", 2010 to "2010s", 2000 to "2000s", 1990 to "1990s", 0 to "Before 1990")

private fun decadeOf(t: Title) = t.year?.take(4)?.toIntOrNull()?.let { if (it < 1990) 0 else it / 10 * 10 }

/**
 * Search is a place to discover, not just a box. With nothing typed it browses: two sideways rails, Trending Films and
 * Popular Series, under any recent searches. Type two letters and those rails become the results — films in one row,
 * series in the next. A description ("the one where a man relives the same day") goes to the viewer's AI, whose guesses
 * ride above as their own rail. No filters and no release search here (the owner's choice): a title's own page is where
 * releases are found; this page is for finding the title.
 */
@Composable
fun SearchScreen(watch: Watch, onOpen: (Title) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Title>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var recents by remember { mutableStateOf(Searches.load()) }
    // The browse rails, fetched once (and again when kids mode flips, so a kids profile never keeps grown-up shelves).
    // A cached shelf shows at once; otherwise it fills when the fetch lands.
    var trendingFilms by remember { mutableStateOf<List<Title>?>(null) }
    var popularSeries by remember { mutableStateOf<List<Title>?>(null) }
    LaunchedEffect(Kids.on) {
        trendingFilms = null
        popularSeries = null
        trendingFilms = Kids.only(Meta.peekCatalog("movie", null) ?: Meta.catalog("movie", null))
        popularSeries = Kids.only(Meta.peekCatalog("tv", null) ?: Meta.catalog("tv", null))
    }
    // AI search: a description also goes to the viewer's AI, whose guesses show above the usual results. Only with a
    // service and key set (Settings → AI Search), never for kids.
    val aiReady by com.torrentviewer.core.AiSearch.ready.collectAsState()
    var aiTitles by remember { mutableStateOf<List<Title>?>(null) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query, aiReady) {
        val q = query.trim()
        aiTitles = null
        aiNote = null
        aiBusy = false
        if (Kids.on || !aiReady || !com.torrentviewer.core.looksLikeDescription(q) || com.torrentviewer.core.episodeAsked(q) != null) return@LaunchedEffect
        // Longer than the title search's pause: a description is still being typed, and each ask costs the viewer.
        delay(900)
        aiBusy = true
        runCatching { com.torrentviewer.core.AiSearch.suggest(q) { partial -> aiTitles = partial } }
            .onSuccess { aiTitles = it; if (it.isEmpty()) aiNote = "The AI's guesses aren't in the catalogue — try more detail" }
            .onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) aiNote = e.message ?: "AI search failed" }
        aiBusy = false
    }
    val aiShown = aiBusy || aiNote != null || !aiTitles.isNullOrEmpty()

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = null
            busy = false
            return@LaunchedEffect
        }
        delay(400)
        busy = true
        // Forgiving: spelling, "the", numbers, a year after the name; a second round with parts of it when nothing
        // close came back. Results show as soon as the first round is in.
        results = Kids.only(Meta.searchEverywhere(q) { first -> if (first.isNotEmpty()) results = Kids.only(first) })
        busy = false
    }
    val typed = query.trim()
    val browsing = typed.length < 2
    // The results, split the owner's way: films in one rail, series in the next.
    val films = results?.filter { it.kind == "movie" }
    val series = results?.filter { it.kind != "movie" }
    val nothingFound = results != null && results!!.isEmpty()

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(top = 0.dp, bottom = NAV_CLEARANCE),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(key = "head") {
            Column(Modifier.padding(horizontal = EDGE)) {
                Heading("Search")
                Field(
                    query,
                    { query = it },
                    "Movies, shows, anime",
                    Modifier.fillMaxWidth(),
                    leading = L.drawable.lucide_ic_search,
                    height = 50.dp,
                    onSubmit = { recents = Searches.remember(query) },
                    trailing = {
                        when {
                            busy -> Spinner(size = 28.dp)
                            query.isNotEmpty() -> Tap({ query = "" }, shape = CircleShape) { Lc(L.drawable.lucide_ic_x, Modifier.padding(4.dp), tint = Ink.muted, size = 24.dp) }
                        }
                    },
                )
                // What AI search can do, said once where a search starts: centred on an upright phone.
                if (!Kids.on && query.isBlank()) {
                    val portrait = isPortraitPhone()
                    PathText(
                        "Can't remember the name? Describe it — “a man relives the same day over and over” — and AI suggests titles." +
                            if (aiReady) "" else " Set it up in Settings → AI Search.",
                        Modifier.fillMaxWidth().padding(top = 16.dp, start = if (portrait) 12.dp else 0.dp, end = if (portrait) 12.dp else 0.dp),
                        style = Type.meta.copy(color = Ink.faint),
                        textAlign = if (portrait) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
                    )
                }
            }
        }
        // Recent searches, only while browsing (they'd be noise over results).
        if (browsing && recents.isNotEmpty()) item(key = "recents") {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = EDGE).padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent searches", Modifier.weight(1f), style = Type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
                    Tap({ recents = Searches.clear() }, shape = PILL) { Text("Clear", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = Type.meta) }
                }
                // Edge chips sit flush against the left/right container walls with flat outer edges and rounded inner edges;
                // middle chips (and single-item rows) are full pills centered between them.
                val leftEdgeShape = RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 50.dp, bottomEnd = 50.dp)
                val rightEdgeShape = RoundedCornerShape(topStart = 50.dp, bottomStart = 50.dp, topEnd = 0.dp, bottomEnd = 0.dp)
                val fullPillShape = RoundedCornerShape(50.dp)
                androidx.compose.ui.layout.Layout(
                    modifier = Modifier.fillMaxWidth(),
                    content = {
                        recents.forEach { r ->
                            Tap({ query = r }, shape = RoundedCornerShape(0.dp)) { pressed ->
                                Row(
                                    Modifier
                                        .widthIn(max = 180.dp)
                                        .background(if (pressed) Ink.text.copy(alpha = 0.18f) else QUIET_FILL)
                                        .height(44.dp)
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Lc(L.drawable.lucide_ic_history, tint = Ink.muted, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        r,
                                        style = Type.label.copy(fontSize = 14.sp, color = Ink.muted, fontWeight = FontWeight.Medium),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val hGap = 8.dp.roundToPx()
                    val vGap = 8.dp.roundToPx()
                    val maxW = constraints.maxWidth
                    val itemConstraints = constraints.copy(minWidth = 0, maxWidth = maxW)
                    val measured = measurables.mapIndexed { i, m -> Triple(m, m.maxIntrinsicWidth(44.dp.roundToPx()).coerceAtMost(180.dp.roundToPx()), i) }
                    val remaining = measured.toMutableList()
                    val rowSpecs = mutableListOf<List<Pair<androidx.compose.ui.layout.Measurable, Int>>>()
                    while (remaining.isNotEmpty()) {
                        val first = remaining.removeAt(0)
                        val cur = mutableListOf(first)
                        var curW = first.second
                        var idx = 0
                        while (idx < remaining.size) {
                            val cand = remaining[idx]
                            if (curW + hGap + cand.second <= maxW) {
                                cur.add(cand)
                                curW += hGap + cand.second
                                remaining.removeAt(idx)
                            } else {
                                idx++
                            }
                        }
                        if (cur.size == 1) {
                            // Stretch a lone chip to fill nicely when there's room, keeping crisp full pill look.
                            rowSpecs.add(listOf(cur[0].first to cur[0].second))
                        } else {
                            val gaps = hGap * (cur.size - 1)
                            val extra = (maxW - gaps - cur.sumOf { it.second }).coerceAtLeast(0)
                            val share = extra / cur.size
                            var rem = extra % cur.size
                            rowSpecs.add(cur.map { (m, w) ->
                                val add = share + if (rem > 0) { rem--; 1 } else 0
                                m to (w + add)
                            })
                        }
                    }
                    val rows = rowSpecs.map { spec ->
                        spec.map { (m, w) ->
                            m.measure(itemConstraints.copy(minWidth = w, maxWidth = w))
                        }
                    }
                    val totalH = rows.sumOf { row -> row.maxOfOrNull { it.height } ?: 0 } +
                        (rows.size - 1).coerceAtLeast(0) * vGap
                    layout(maxW, totalH) {
                        var y = 0
                        for (row in rows) {
                            val rowH = row.maxOfOrNull { it.height } ?: 0
                            if (row.size == 1) {
                                val pl = row[0]
                                val x = ((maxW - pl.width) / 2).coerceAtLeast(0)
                                pl.placeRelativeWithLayer(x, y) {
                                    shape = fullPillShape
                                    clip = true
                                }
                            } else {
                                var x = 0
                                row.forEachIndexed { idx, pl ->
                                    val pillShape = when (idx) {
                                        0 -> leftEdgeShape
                                        row.lastIndex -> rightEdgeShape
                                        else -> fullPillShape
                                    }
                                    pl.placeRelativeWithLayer(x, y) {
                                        shape = pillShape
                                        clip = true
                                    }
                                    x += pl.width + hGap
                                }
                            }
                            y += rowH + vGap
                        }
                    }
                }
            }
        }

        if (browsing) {
            // Discovery: two rails to wander, as the home page's shelves.
            item(key = "browse-films") { SearchRail("Trending Films", trendingFilms, onOpen) }
            item(key = "browse-series") { SearchRail("Popular Series", popularSeries, onOpen) }
        } else {
            // The AI's guesses, where it was asked, as their own rail above the plain results.
            if (!Kids.on && aiShown) item(key = "ai") {
                Column {
                    Row(Modifier.padding(start = EDGE, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_sparkles, tint = Ink.accent, size = 18.dp)
                        Text("  AI Suggestions", Modifier.weight(1f), style = Type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
                        if (aiBusy) Spinner(size = 28.dp)
                    }
                    aiNote?.let { note ->
                        PathText(note, Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE, bottom = 8.dp), style = Type.meta.copy(color = Ink.muted))
                    }
                    if (!aiTitles.isNullOrEmpty()) RailRow(aiTitles!!, onOpen)
                }
            }
            if (nothingFound && !aiShown) item(key = "empty") {
                Text(
                    "Nothing found for “$typed”",
                    Modifier.fillMaxWidth().padding(horizontal = EDGE),
                    style = headingStyle("Nothing found for “$typed”", isPortraitPhone()),
                )
            } else {
                item(key = "films") { SearchRail("Films", films, onOpen, hideWhenEmpty = true) }
                item(key = "series") { SearchRail("Series", series, onOpen, hideWhenEmpty = true) }
            }
        }
    }
}

/**
 * One titled rail on the Search page: the heading, then a sideways row of posters. While the titles are still null it
 * shows gently pulsing placeholders; an empty result ([hideWhenEmpty]) drops the rail entirely so a films-only or
 * series-only search shows just the one row.
 */
@Composable
private fun SearchRail(heading: String, titles: List<Title>?, onOpen: (Title) -> Unit, hideWhenEmpty: Boolean = false) {
    if (hideWhenEmpty && titles != null && titles.isEmpty()) return
    Column {
        Text(heading, Modifier.padding(start = EDGE, end = EDGE, bottom = 10.dp), style = Type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
        if (titles == null) {
            Row(Modifier.padding(start = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                repeat(4) { CardPlaceholder(Modifier.width(posterWidth())) }
            }
        } else {
            RailRow(titles, onOpen)
        }
    }
}

/** The sideways row of posters a [SearchRail] is built from, its own scroll remembered as the list is rebuilt. */
@Composable
private fun RailRow(titles: List<Title>, onOpen: (Title) -> Unit) {
    LazyRow(state = rememberLazyListState(), contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        lazyItems(titles, key = { it.imdb }) { t ->
            PosterCard(t, { onOpen(t) }, Modifier.width(posterWidth()), sub = subOf(t))
        }
    }
}

/**
 * A results heading is bold; "Nothing found…" and the like are a quiet note, not a headline — in the middle on an
 * upright phone ([centred], the owner's choice), as the app's other empty notes are.
 */
private fun headingStyle(text: String, centred: Boolean = false) =
    if (text.startsWith("No")) Type.label.copy(fontWeight = FontWeight.Normal, color = Ink.muted, textAlign = if (centred) TextAlign.Center else TextAlign.Start)
    else Type.title.copy(fontWeight = FontWeight.Bold)

/* -------------------------------------------------------------- library */

private enum class Shelfs(val label: String) { HISTORY("History"), LATER("My Listing"), FAVORITE("Favourites") }

private enum class LibrarySection(val label: String) { WISHLIST("My Wishlist"), DOWNLOADS("Downloading"), ON_PHONE("Local") }

/**
 * The Library's two tabs, spread across the width: plain words, the chosen one bright with a line under it
 * (a little below the word, as wide as it); a red dot by Downloads while one is running.
 */
@Composable
private fun LibraryTabs(on: LibrarySection, running: Boolean, onPick: (LibrarySection) -> Unit) =
    TextTabs(LibrarySection.entries.map { it.label }, on.ordinal, dotAt = on.ordinal, underline = false, ends = true, bottomPadding = 6.dp) { onPick(LibrarySection.entries[it]) }

/**
 * Tabs as plain words spread across the width, the chosen one bright with a red line under it as wide as the word;
 * a red dot beside the one at [dotAt]. The Library's Wishlist / Downloads, a genre's Movies / Shows.
 */
private fun Modifier.horizontalTabSwipe(
    key: Any?,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier = this.pointerInput(key) {
    val threshold = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var last = down.position
        while (true) {
            val event = awaitPointerEvent()
            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
            last = ch.position
            if (!ch.pressed) {
                val dx = last.x - down.position.x
                val dy = last.y - down.position.y
                if (kotlin.math.abs(dx) > threshold && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f) {
                    if (dx < 0f) onSwipeLeft() else onSwipeRight()
                }
                break
            }
        }
    }
}

@Composable
fun TextTabs(labels: List<String>, chosen: Int, dotAt: Int? = null, underline: Boolean = true, busyAt: Int? = null, ends: Boolean = false, bottomPadding: androidx.compose.ui.unit.Dp = 16.dp, onPick: (Int) -> Unit) {
    // [ends]: the first at the left edge and the last at the right, rather than spread evenly.
    Row(Modifier.fillMaxWidth().padding(bottom = bottomPadding), horizontalArrangement = if (ends) Arrangement.SpaceBetween else Arrangement.SpaceEvenly) {
        labels.forEachIndexed { i, label ->
            val on = i == chosen
            Column(
                Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).clip(RoundedCornerShape(4.dp))
                    .then(Modifier.clickable { onPick(i) }).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = Type.title.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Ink.text else Ink.muted))
                    if (i == dotAt) Box(Modifier.padding(start = 6.dp).size(7.dp).clip(CircleShape).background(Ink.accent))
                    // Something going on behind a tab not chosen (a download running): a green dot.
                    else if (i == busyAt) Box(Modifier.padding(start = 6.dp).size(7.dp).clip(CircleShape).background(Ink.download))
                }
                if (underline) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (on) Ink.accent else Color.Transparent))
            }
        }
    }
}

/** Everything played (the only way back to a magnet watched once), and the two saved lists. */
@Composable
fun LibraryScreen(watch: Watch, me: Profile, onOpen: (Title) -> Unit, onDownloads: () -> Unit, onFiles: () -> Unit) {
    val downloading by Downloads.live.collectAsState()
    /** The Library's two halves: what is watched and wanted, and what is on (or coming to) this phone. */
    // Downloads first (the owner's choice), and back to it whenever something new is sent to download.
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(LibrarySection.WISHLIST) }
    val pager = rememberPagerState(initialPage = section.ordinal) { LibrarySection.entries.size }
    var seenDownloads by remember { mutableStateOf(downloading.size) }
    LaunchedEffect(downloading.size) {
        if (downloading.size > seenDownloads) {
            section = LibrarySection.DOWNLOADS
            pager.animateScrollToPage(LibrarySection.DOWNLOADS.ordinal)
        }
        seenDownloads = downloading.size
    }
    LaunchedEffect(pager.currentPage) {
        val next = LibrarySection.entries[pager.currentPage]
        if (section != next) section = next
    }
    // Leaving Downloads for the Wishlist locks it again, as leaving the tab does (the owner's choice).
    LaunchedEffect(section) { if (section == LibrarySection.WISHLIST) FilesLock.relock() }
    val shown = LocalShown.current
    LaunchedEffect(shown) { if (!shown && FilesLock.asking == Tab.LIBRARY) FilesLock.dismiss() }

    val stremio by Stremio.connected.collectAsState()
    val stremioLibrary by Stremio.library.collectAsState()
    /** Per profile; the guest is offered nothing it would lose on exit. */
    var stremioLater by remember(me.id) { mutableStateOf(me.isGuest || Kv.get(STREMIO_LATER) != null) }
    val history by History.items.collectAsState()
    val saved by SavedStore.items.collectAsState()
    // History's chip is gone (the owner's choice: Home's Continue Watching row has what's part-watched); its list is
    // kept here in code, unreached. ponytail: finished titles and "From Stremio" have no list now; revisit if missed.
    val shelf = Shelfs.LATER
    var menu by remember { mutableStateOf<Item?>(null) }
    /** Get Batch! on this shelf: the whole list at once ([ListBatchFlow]). */
    var batching by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var releases by remember { mutableStateOf<List<Item>?>(null) }
    // One row per title, however many torrents it was played from: its latest one.
    val items = latestPerTitle(history)
    // After a reinstall this phone's history is empty; what Stremio has still belongs here.
    val fromStremio = remember(stremioLibrary, history, Kids.on, Kids.allowed) { Kids.only(stremioLibrary.notIn(history)) { Title(it.imdb, it.kind, it.title) } }
    val sources = history.groupingBy { it.titleKey }.eachCount()
    val listed = saved.filter { it.list == if (shelf == Shelfs.FAVORITE) "favorite" else "later" }.map { it.asTitle() }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().posterGradient().padding(horizontal = EDGE)) {
            Heading("Library") {
                if (section == LibrarySection.WISHLIST && shelf == Shelfs.HISTORY && items.isNotEmpty()) Tap({ clearing = true }, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_trash_2, Modifier.padding(8.dp), tint = Ink.muted, size = 20.dp)
                }
                if (section == LibrarySection.WISHLIST && listed.isNotEmpty()) Tap({ batching = true }, shape = CircleShape) {
                    Lc(L.drawable.lucide_ic_layers, Modifier.padding(6.dp), tint = Ink.download, size = 26.dp)
                }
                FilesButton(onFiles)
                AddLinkPlus()
            }
            LibraryTabs(section, downloading.isNotEmpty()) { target ->
                section = target
                scope.launch { pager.animateScrollToPage(target.ordinal) }
            }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
            when (LibrarySection.entries[page]) {
                LibrarySection.DOWNLOADS -> {
                    if (FilesLock.needed()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LockPrompt("Downloads are locked.", Modifier.tapToUnlock(Tab.LIBRARY).padding(24.dp)) }
                    } else {
                        DownloadsScreen(watch, onBack = null, showHeader = false, mode = DownloadsTabMode.ACTIVE)
                    }
                }
                LibrarySection.ON_PHONE -> {
                    if (FilesLock.needed()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LockPrompt("Saved files are locked.", Modifier.tapToUnlock(Tab.LIBRARY).padding(24.dp)) }
                    } else {
                        DownloadsScreen(watch, onBack = null, showHeader = false, mode = DownloadsTabMode.ON_PHONE)
                    }
                }
                LibrarySection.WISHLIST -> {
                    LazyVerticalGrid(
                        if (shelf == Shelfs.HISTORY) GridCells.Adaptive(340.dp) else POSTER,
                        state = rememberLazyGridState(),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = NAV_CLEARANCE),
                        horizontalArrangement = Arrangement.spacedBy(if (shelf == Shelfs.HISTORY) 10.dp else CARD_GAP),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (Stremio.available && !stremio && !stremioLater) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                StremioSection(me, onLater = {
                                    Kv.set(STREMIO_LATER, "1")
                                    stremioLater = true
                                })
                            }
                        }
                        if (stremio) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("✓ Signed in to Stremio — your library and where you stopped are below", Modifier.padding(bottom = 10.dp), style = Type.meta.copy(color = Ink.faint))
                        }
                        if (shelf == Shelfs.HISTORY) {
                            if (items.isEmpty() && fromStremio.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyNote("Nothing here yet. Anything you play turns up in this list.", Modifier.padding(top = 16.dp)) }
                            items(items, key = { it.titleKey }) { item ->
                                HistoryRow(item, sources[item.titleKey] ?: 1, onPlay = {
                                    val all = history.filter { it.titleKey == item.titleKey }.sortedByDescending { it.at }
                                    if (all.size > 1) releases = all else watch.resume(item)
                                }, onMore = { menu = item })
                            }
                            if (fromStremio.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                                Text("From Stremio", Modifier.padding(top = 18.dp), style = Type.title.copy(fontWeight = FontWeight.Bold))
                            }
                            items(fromStremio, key = { "stremio:${it.imdb}" }) { s -> StremioRow(s) { onOpen(Title(s.imdb, s.kind, s.title, year = s.year)) } }
                        } else {
                            if (listed.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyNote(if (shelf == Shelfs.LATER) "Titles you add to My Listing wait here." else "Titles you like collect here.", Modifier.padding(top = 16.dp))
                            }
                            items(listed, key = { it.imdb }) { t -> PosterCard(t, { onOpen(t) }, sub = subOf(t)) }
                        }
                    }
                }
            }
        }
    }

    menu?.let { item ->
        val name = item.titleName?.substringBefore(" · ") ?: item.label
        Sheet(
            title = name,
            options = listOfNotNull(
                Option("play", "Resume", icon = L.drawable.lucide_ic_play),
                item.imdb?.let { Option("info", "Details", icon = L.drawable.lucide_ic_info) },
                Option("remove", "Remove from Library", if ((sources[item.titleKey] ?: 1) > 1) "With every release it was played from" else null, icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
            ),
            selected = null,
            onPick = {
                menu = null
                when (it) {
                    "play" -> watch.resume(item)
                    "info" -> item.imdb?.let { id -> onOpen(Title(id, item.kind ?: "movie", name, poster = item.poster, backdrop = item.backdrop)) }
                    "remove" -> History.dropTitle(item.titleKey, watch.engine)
                }
            },
            onDismiss = { menu = null },
        )
    }
    if (batching) ListBatchFlow(shelf.label, listed, watch) { batching = false }
    releases?.let { all -> ReleasesSheet(all, watch) { releases = null } }
    if (clearing) {
        Sheet(
            title = "Clear everything you have played?",
            options = listOf(
                Option(true, "Clear all", "Resume points and downloaded subtitles go too", icon = L.drawable.lucide_ic_trash_2, iconTint = Ink.danger),
                Option(false, "Cancel", icon = L.drawable.lucide_ic_x),
            ),
            selected = null,
            onPick = {
                if (it) History.clear(watch.engine)
                clearing = false
            },
            onDismiss = { clearing = false },
        )
    }
}

/** Where a title was left: "S1:E3 · 23m left", "Watched", or nothing yet. */
fun whereLeft(item: Item): String? {
    val index = item.lastFileIndex
    val ep = index?.let { i -> item.files?.find { it.index == i } }?.let { parseEpisode(it.name) }?.let { "S${it.season}:E${it.episode}" }
    val r = item.ratio
    val state = when {
        r >= 0.95 -> "Watched"
        r > 0.0 -> index?.let { i -> item.durations[i]?.let { d -> item.positions[i]?.let { left(d - it) } } }
        else -> null
    }
    return listOfNotNull(ep, state).joinToString("  ·  ").ifEmpty { null }
}

/**
 * A title Stremio has that this phone never played — a reinstall, another device. No release to resume,
 * so it opens the title; one picked there starts where Stremio says it was paused.
 */
@Composable
private fun StremioRow(s: com.torrentviewer.core.Seen, onOpen: () -> Unit) {
    val paused = com.torrentviewer.core.Stremio.library.collectAsState().value.paused.find { it.imdb == s.imdb }
    Tap(onOpen, Modifier.fillMaxWidth(), RoundedCornerShape(6.dp)) { pressed ->
        // The poster runs to the card's top, bottom and left edges (the owner's choice: a shorter card); 2 dp on the right.
        Row((if (pressed) Modifier.background(Ink.surface2) else Modifier.frosted(RoundedCornerShape(6.dp))).padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(88.dp).height(96.dp)) {
                Artwork("https://images.metahub.space/poster/medium/${s.imdb}/img", s.title, Modifier.fillMaxSize())
                paused?.let { ProgressLine((it.progress / 100).toFloat(), Modifier.align(Alignment.BottomStart), height = 3.dp) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(s.title, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                val state = when {
                    paused != null -> listOfNotNull(s.last, "${paused.progress.toInt()}% in").joinToString("  ·  ")
                    s.kind == "movie" -> "Watched"
                    else -> s.last?.let { "Last watched $it" } ?: "Watched"
                }
                Text(state, Modifier.padding(top = 3.dp), style = Type.meta.copy(color = if (paused == null) Ink.good else Ink.text.copy(alpha = 0.8f)), maxLines = 1)
                Text(listOfNotNull(s.year?.take(4), "on Stremio").joinToString("  ·  "), Modifier.padding(top = 2.dp), style = Type.meta.copy(fontSize = 12.sp, color = Ink.faint), maxLines = 1)
            }
            Lc(L.drawable.lucide_ic_chevron_right, tint = Ink.muted, size = 22.dp)
        }
    }
}

/** One title in the Library: its poster with the progress along the foot, where it was left, when, and a menu. */
@Composable
private fun HistoryRow(item: Item, releases: Int, onPlay: () -> Unit, onMore: () -> Unit) {
    Tap(onPlay, Modifier.fillMaxWidth(), RoundedCornerShape(6.dp), onLongClick = onMore) { pressed ->
        // The poster runs to the card's top, bottom and left edges (the owner's choice: a shorter card). The ⋮'s dots are
        // a thin line in the middle of a 20dp icon: 4dp at the end keeps them clear of the card's edge.
        Row(
            Modifier.background(if (pressed) Ink.surface2 else Ink.surface).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(88.dp).height(96.dp)) {
                Artwork(remoteArt(item.poster) ?: item.art(), item.label, Modifier.fillMaxSize())
                if (item.ratio > 0) ProgressLine(item.ratio.toFloat(), Modifier.align(Alignment.BottomStart), height = 3.dp)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.titleName?.substringBefore(" · ") ?: item.label, style = Type.label.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                whereLeft(item)?.let { Text(it, Modifier.padding(top = 3.dp), style = Type.meta.copy(color = if (item.ratio >= 0.95) Ink.good else Ink.text.copy(alpha = 0.8f)), maxLines = 1) }
                Text(
                    listOfNotNull(ago(item.at), item.playedSize()?.let(::bytes), if (releases > 1) "$releases releases" else null).joinToString("  ·  "),
                    Modifier.padding(top = 2.dp),
                    style = Type.meta.copy(fontSize = 12.sp, color = Ink.faint),
                    maxLines = 1,
                )
            }
            // A bare ▷, no disc behind it (the owner's choice), as on the downloading cards.
            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                Lc(L.drawable.lucide_ic_play, tint = Ink.text, size = 22.dp)
            }
            // Tall tap room above and below, little beside: the card's edge is right there.
            Tap(onMore, shape = RoundedCornerShape(5.dp)) { Lc(L.drawable.lucide_ic_ellipsis_vertical, Modifier.padding(start = 6.dp, top = 12.dp, bottom = 12.dp), tint = Ink.muted, size = 20.dp) }
        }
    }
}

/* ------------------------------------------------------------- settings */


/** Three horizontal dots that start stacked as one and spring apart whenever a Settings page opens. */
@Composable
private fun SettingsPipes(key: String, modifier: Modifier = Modifier) {
    val mono = SettingsStore.value.collectAsState().value.monoPipes
    val spread = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) {
        spread.snapTo(0f)
        kotlinx.coroutines.delay(90)
        spread.animateTo(
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = 0.58f,
                stiffness = 220f,
            ),
        )
    }
    val dotSize = 8.dp
    val step = 13.dp * spread.value // 8.dp dot + 5.dp moderate gap when fully separated
    Box(
        modifier.width(40.dp).height(30.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset(x = -step)
                .size(dotSize)
                .background(if (mono) Ink.text else Color(0xFFFF4D6D), CircleShape),
        )
        Box(
            Modifier
                .size(dotSize)
                .background(if (mono) Ink.text else Color(0xFFFFB703), CircleShape),
        )
        Box(
            Modifier
                .offset(x = step)
                .size(dotSize)
                .background(if (mono) Ink.text else Color(0xFF00D4AA), CircleShape),
        )
    }
}

@Composable
fun SettingsScreen(watch: Watch, who: Profile, onSwitchProfile: () -> Unit, onAddons: () -> Unit) {
    val settings by SettingsStore.value.collectAsState()
    val profiles by Profiles.list.collectAsState()
    val me = profiles.find { it.id == who.id } ?: who
    var pin by remember { mutableStateOf("") }
    /** The PIN as it stands, typed to change or remove it. */
    var current by remember { mutableStateOf("") }
    /** "audio" or "subs" while that language list is up. */
    var picking by remember { mutableStateOf<String?>(null) }
    val subdl by Secrets.subdl.collectAsState()
    val mdblist by Secrets.mdblist.collectAsState()
    var mdblistInput by remember { mutableStateOf("") }
    /** A SubDL key being typed or pasted, until Save. */
    var key by remember { mutableStateOf("") }
    val torbox by TorBox.key.collectAsState()
    var torboxKey by remember { mutableStateOf("") }
    /** The account the saved key opens, or why it doesn't; null while asking. */
    var torboxAccount by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(torbox) {
        torboxAccount = null
        if (torbox.isNotEmpty()) torboxAccount = runCatching { TorBox.account() }.getOrElse { "Not working: ${it.message}" }
    }
    fun set(next: Settings) = SettingsStore.save(next)
    /** The page open, by its title; null is the list of them. */
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    /** A setting's ⓘ sheet: its title and full explanation, or null when closed. */
    var info by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** The Fusion badge URLs import sheet (Appearance), open or not; hoisted here so it overlays the whole screen. */
    var showFusionBadges by remember { mutableStateOf(false) }
    val update by Updates.release.collectAsState()
    val appContext = LocalContext.current
    /** Something to read under Last crash report: looked at again each time the list comes back. */
    val crashed = remember(page) { CrashGuard.anything(appContext) }
    BackHandler(page != null && LocalShown.current) { page = null }
    // The list keeps its own place, for coming back to; a page always opens at its top.
    val listScroll = rememberScrollState()
    val pageScroll = rememberScrollState()
    LaunchedEffect(page) { if (page != null) pageScroll.scrollTo(0) }

    // Its foot scrolls up clear of the tab bar, as every page's does (the owner's choice).
    androidx.compose.runtime.CompositionLocalProvider(LocalSettingInfo provides { t, b -> info = t to b }) {
    Column(Modifier.fillMaxSize().verticalScroll(if (page == null) listScroll else pageScroll).padding(horizontal = EDGE).padding(bottom = NAV_CLEARANCE)) {
        if (page == null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { Heading("Settings") }
                SettingsPipes("main", Modifier.statusBarsPadding().padding(end = 6.dp, top = 8.dp))
            }
            Field(query, { query = it }, "Search settings", Modifier.fillMaxWidth().padding(bottom = 12.dp), leading = L.drawable.lucide_ic_search, height = 50.dp)
            SettingsList(
                listOfNotNull(
                    // Stays here until it is installed, "Not now" or not: the card is the one that goes away.
                    update?.let { r ->
                        listOf(
                            Entry(R.drawable.ic_download, "Update available", "Version ${r.version}  ·  ${bytes(r.size)}", "new version upgrade", Ink.accent) {
                                // Already fetched in the background: straight to the installer. Still coming: said so.
                                when {
                                    Updates.ready.value == r -> Updates.installReady(appContext)
                                    Updates.progress.value != null -> watch.notes.tryEmit("Still downloading — Install shows at the top when it's ready")
                                    else -> Updates.download(appContext, r) { watch.notes.tryEmit(it) }
                                }
                            },
                        )
                    },
                    listOf(
                        Entry(L.drawable.lucide_ic_user, "Account", "Profile, PIN and Stremio account", "lock sign in addons") { page = "Account" },
                        Entry(L.drawable.lucide_ic_users, "Switch profile", "Change to a different profile", onClick = onSwitchProfile),
                    ),
                    listOf(
                        Entry(L.drawable.lucide_ic_house, "Home screen", "Built-in rows, and which addon catalogues show", "metadata tmdb catalog rows") { page = "Home screen" },
                        Entry(L.drawable.lucide_ic_palette, "Appearance", "Theme, navigation and home screen genres", "light dark pill bar tabs") { page = "Appearance" },
                    ),
                    listOf(
                        Entry(L.drawable.lucide_ic_play, "Playback & Streaming", "Quality, subtitles, buffer, cache & trackers", "streaming playback cache magnet buffer trackers vlc media3 skip intro audio resolution quality 720p 1080p 480p") { page = "Playback & Streaming" },
                        Entry(R.drawable.ic_download, "Downloads", "Data saver, quality, network & storage", "wi-fi sd card battery 720p x265 hevc mkv mp4 quality codec data saver") { page = "Downloads" },
                        Entry(L.drawable.lucide_ic_youtube, "YouTube", "Sign-in and the mini player", "youtube google login sign in account subscriptions tube mini player") { page = "YouTube" },
                        Entry(L.drawable.lucide_ic_shield, "VPN", "WireGuard: Mullvad, Proton… for this app or the whole phone", "vpn wireguard mullvad proton privacy") { page = "VPN" },
                        Entry(L.drawable.lucide_ic_globe, "Browser", "Search engine, ads, pop-ups, redirects", "google duckduckgo bing brave ads popups redirects dark cookies") { page = "Browser" },
                        Entry(L.drawable.lucide_ic_shield, "Secure DNS", "For plugins: look sites up past your provider's blocks", "doh dns over https cloudflare google blocked network") { page = "Secure DNS" },
                    ),
                    listOfNotNull(
                        // Addons was its own tab; it lives here now (hidden for a kids profile, as the tab was).
                        if (Kids.on) null else Entry(L.drawable.lucide_ic_puzzle, "Addons", "Stremio addons and CloudStream plugins", "addons sources stremio cloudstream plugins repo repository streams", onClick = onAddons),
                        Entry(L.drawable.lucide_ic_link, "Integrations", "Simkl and MDBList", "tracking watched sync") { page = "Integrations" },
                        Entry(L.drawable.lucide_ic_settings, "Services", "SubDL and TorBox keys", "subtitles api") { page = "Services" },
                        Entry(L.drawable.lucide_ic_sparkles, "AI Search", "Describe a film or show; your AI names it", "ai claude gemini chatgpt openai deepseek openrouter describe") { page = "AI Search" },
                    ),
                    listOf(
                        Entry(L.drawable.lucide_ic_history, "Backup", "Save or restore your library", "export import") { page = "Backup" },
                        Entry(L.drawable.lucide_ic_sparkles, "Welcome tour", "See the first-run tour again", "onboarding") { tourAgain = true },
                        Entry(L.drawable.lucide_ic_refresh_cw, "Check for updates", "You have version ${BuildConfig.VERSION_NAME}", "new version upgrade") {
                            watch.notes.tryEmit("Checking for a newer build…")
                            Updates.checkPhoneBuild(BuildConfig.VERSION_CODE, "WatchHub-phone-", force = true) { watch.notes.tryEmit(it) }
                        },
                    ),
                    listOf(
                        Entry(L.drawable.lucide_ic_lock, "Lock", "A code before Library and Files", "pin password code private downloads") { page = "Lock" },
                        Entry(L.drawable.lucide_ic_eye, "Watch history", "Tracking, watched badges and PIN lock", "watched eye progress history lock") { page = "Watch history" },
                        Entry(L.drawable.lucide_ic_file_text, "Last crash report", if (crashed) "Something failed — open to read and share it" else "Nothing has gone wrong", "crash error bug log") { page = "Last crash report" },
                        Entry(L.drawable.lucide_ic_scale, "Legal notice", "WatchHub is a media player only", "disclaimer copyright dmca") { page = "Legal notice" },
                        Entry(L.drawable.lucide_ic_shield, "Privacy policy", "What stays here and what is sent", "data") { page = "Privacy policy" },
                        Entry(L.drawable.lucide_ic_file_text, "Terms and conditions", "The rules for using WatchHub", "agreement licence") { page = "Terms and conditions" },
                    ),
                ),
                query,
            )
            Text(
                "Version ${BuildConfig.VERSION_NAME} · built " +
                    java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.US).format(java.util.Date(BuildConfig.BUILD_TIME)),
                Modifier.padding(start = 4.dp, top = 4.dp),
                style = Type.meta.copy(color = Ink.faint),
            )
            Text(
                "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                Modifier.padding(start = 4.dp, top = 6.dp),
                style = Type.meta.copy(color = Ink.faint, fontSize = 11.sp),
            )
        } else {
            BackTitle(page.orEmpty(), { page = null }, Modifier.statusBarsPadding().padding(start = 6.dp, end = 6.dp, top = 18.dp, bottom = 14.dp), trailing = { SettingsPipes(page.orEmpty()) })
        }

        if (page == "Last crash report") Panel {
            val context = LocalContext.current
            var report by remember { mutableStateOf(CrashGuard.report(context)) }
            val text = report
            if (text == null) EmptyNote("Nothing has gone wrong since this was last cleared.", Modifier.padding(bottom = 18.dp))
            else {
                Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Share", false, onClick = {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
                        runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share report").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, icon = L.drawable.lucide_ic_share_2)
                    Chip("Clear", false, onClick = { CrashGuard.clear(context); report = null }, icon = L.drawable.lucide_ic_x)
                }
                Text(text, Modifier.padding(bottom = 18.dp), style = Type.meta.copy(color = Ink.muted, fontSize = 11.sp))
            }
        }
        if (page == "Lock") Panel { LockSettings { watch.notes.tryEmit(it) } }
        if (page == "Watch history") Panel {
            ToggleSection(
                "Track watch history",
                "Show progress bars and watched eye icons on episodes.",
                settings.trackWatchHistory,
                info = "When turned on, episodes show an eye icon top-left that turns green once watched (automatically past 75% or tapped manually).",
            ) {
                set(settings.copy(trackWatchHistory = it))
            }
            ToggleSection(
                "Lock watch tracking",
                "Ask for your Lock PIN before manually marking an episode watched or unwatched.",
                settings.lockWatchTracking,
                info = "Uses your existing PIN from Settings → Lock so accidental taps don't change your watched progress.",
            ) {
                set(settings.copy(lockWatchTracking = it))
                if (it && FilesLock.code() == null) {
                    watch.notes.tryEmit("Set a PIN in Settings → Lock to activate")
                }
            }
            var syncUrlDraft by remember(settings.syncServerUrl) { mutableStateOf(settings.syncServerUrl) }
            var syncCodeDraft by remember(settings.syncCode) { mutableStateOf(settings.syncCode) }
            var syncing by remember { mutableStateOf(false) }
            val syncScope = rememberCoroutineScope()
            val syncConfigured = com.torrentviewer.core.WatchSync.isConfigured(settings)
            val syncLastLabel = remember(settings.syncLastAt) {
                if (settings.syncLastAt <= 0L) "Not synced yet"
                else {
                    val fmt = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
                    "Last synced: ${fmt.format(java.util.Date(settings.syncLastAt))}"
                }
            }
            Section(
                "Cloud sync",
                "Sync watched badges, progress, and resume points across reinstalls or devices using your own Cloudflare Worker. Leave blank to keep everything local.",
                info = "WatchHub never ships a shared server or database. Paste your own Worker URL and pick a sync code (6–32 characters). When either field is empty, zero network requests are made.",
            ) {
                Text("Sync server URL", style = Type.meta.copy(color = Ink.muted, fontSize = 11.sp), modifier = Modifier.padding(bottom = 6.dp))
                Field(syncUrlDraft, { syncUrlDraft = it.trim() }, "https://your-worker.workers.dev", Modifier.fillMaxWidth(), height = 44.dp)
                Spacer(Modifier.height(12.dp))
                Text("Sync code", style = Type.meta.copy(color = Ink.muted, fontSize = 11.sp), modifier = Modifier.padding(bottom = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(syncCodeDraft, { syncCodeDraft = it.trim().uppercase() }, "WH-XXXX-XXXX", Modifier.weight(1f), height = 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Button("Generate", {
                        syncCodeDraft = com.torrentviewer.core.WatchSync.generateCode()
                    }, icon = L.drawable.lucide_ic_sparkles)
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        if (syncing) "Syncing…" else "Save & Sync",
                        {
                            if (syncing) return@Button
                            val cleanUrl = com.torrentviewer.core.WatchSync.normalizeUrl(syncUrlDraft)
                            val cleanCode = com.torrentviewer.core.WatchSync.normalizeCode(syncCodeDraft)
                            if (cleanUrl.isEmpty() || cleanCode.isEmpty()) {
                                watch.notes.tryEmit("Enter both a server URL and sync code")
                                return@Button
                            }
                            if (!(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://"))) {
                                watch.notes.tryEmit("Server URL must start with https://")
                                return@Button
                            }
                            if (cleanCode.length !in 6..32) {
                                watch.notes.tryEmit("Sync code must be 6–32 characters")
                                return@Button
                            }
                            syncUrlDraft = cleanUrl
                            syncCodeDraft = cleanCode
                            set(settings.copy(syncServerUrl = cleanUrl, syncCode = cleanCode))
                            syncing = true
                            syncScope.launch {
                                when (val res = com.torrentviewer.core.WatchSync.syncNow()) {
                                    is com.torrentviewer.core.WatchSync.Result.Ok -> watch.notes.tryEmit(res.message)
                                    is com.torrentviewer.core.WatchSync.Result.Error -> watch.notes.tryEmit(res.message)
                                    com.torrentviewer.core.WatchSync.Result.Disabled -> Unit
                                }
                                syncing = false
                            }
                        },
                        icon = L.drawable.lucide_ic_refresh_cw,
                    )
                    if (syncConfigured) {
                        Button(
                            "Clear",
                            {
                                syncUrlDraft = ""
                                syncCodeDraft = ""
                                set(settings.copy(syncServerUrl = "", syncCode = "", syncLastAt = 0L))
                                watch.notes.tryEmit("Cloud sync turned off")
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (syncConfigured) syncLastLabel else "Local only — no sync server configured",
                    style = Type.meta.copy(color = Ink.faint, fontSize = 11.sp),
                )
            }
        }
        if (page == "Legal notice") Panel { LegalText(com.torrentviewer.core.Legal.NOTICE) }
        if (page == "Privacy policy") Panel { LegalText(com.torrentviewer.core.Legal.PRIVACY) }
        if (page == "Terms and conditions") Panel { LegalText(com.torrentviewer.core.Legal.TERMS) }

        if (page == "Integrations") Panel {
            Text("What you finish here is marked watched on your accounts, and what they have watched shows here. You sign in on each service's own page, so your password never comes to WatchHub.", Modifier.padding(bottom = 18.dp), style = Type.meta.copy(color = Ink.faint))
            com.torrentviewer.core.WATCH_TRACKERS.forEach { TrackerSection(it) }
            var traktId by remember { mutableStateOf(com.torrentviewer.core.Trakt.clientId) }
            var traktSecret by remember { mutableStateOf(com.torrentviewer.core.Trakt.clientSecret) }
            Section(
                "Trakt API keys",
                "Optional: paste your own free Trakt Client ID & Secret (from trakt.tv/oauth/applications) to enable Trakt sync. Stored encrypted on this phone.",
                info = "Create a free application on trakt.tv with redirect URI urn:ietf:wg:oauth:2.0:oob, then paste the Client ID and Client Secret here.",
            ) {
                Field(traktId, { traktId = it.trim() }, "Trakt Client ID", Modifier.fillMaxWidth(), height = 44.dp)
                Spacer(Modifier.height(8.dp))
                Field(traktSecret, { traktSecret = it.trim() }, "Trakt Client Secret", Modifier.fillMaxWidth(), secret = true, height = 44.dp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button("Save Trakt keys", {
                        com.torrentviewer.core.Trakt.saveCredentials(traktId, traktSecret)
                        watch.notes.tryEmit(if (com.torrentviewer.core.Trakt.available) "Trakt enabled — tap Connect above" else "Enter both Client ID and Secret")
                    }, icon = L.drawable.lucide_ic_lock_keyhole)
                    if (com.torrentviewer.core.Trakt.available) {
                        Button("Clear", {
                            com.torrentviewer.core.Trakt.disconnect()
                            com.torrentviewer.core.Trakt.saveCredentials("", "")
                            traktId = ""
                            traktSecret = ""
                            watch.notes.tryEmit("Trakt keys cleared")
                        })
                    }
                }
            }
        }

        if (page == "Account") Panel {
        Section(
            "Profile",
            when {
                me.isGuest -> "Guest keeps nothing — history and My List go when the app closes."
                profiles.isEmpty() -> "One library on this phone. Add profiles to keep a library, My List and resume points each."
                else -> "Library, My List and resume points belong to this profile."
            },
            info = "A profile is a separate library on this phone: its own watch history, My List, resume points and settings. Switch " +
                "profile swaps all of that over. Guest keeps nothing once the app closes — use it to watch without leaving a trace. " +
                "Add profiles to give each person, or each taste, their own space.",
        ) {
            // The avatar and Switch profile on one grey strip, at its two ends (the owner's choice).
            Row(
                Modifier.fillMaxWidth().clip(PILL).background(Ink.surface).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Avatar(me, 44.dp)
                Button(if (profiles.isEmpty()) "Add profiles" else "Switch profile", onSwitchProfile, icon = L.drawable.lucide_ic_users)
            }
        }

        // Only a saved profile can carry a lock; the phone's owner before profiles has nowhere to keep one.
        if (!me.isGuest && profiles.any { it.id == me.id }) {
            Section(
                "Profile PIN",
                if (me.pin != null) "Asked for before this profile opens. Remove it to unlock."
                else "Four digits, asked for before this profile opens. A lock for a shared phone — not a password.",
                info = "A four-digit code asked for before this profile opens — a light lock for a shared phone, not real security. " +
                    "Changing or removing it asks for the current PIN first, so someone holding the phone can't simply lift it.",
            ) {
                // A lock that anyone holding the phone could lift is no lock: changing or removing it
                // asks for the PIN there is now.
                val locked = me.pin != null
                val unlocked = !locked || current == me.pin
                if (locked) {
                    Text("Current PIN", Modifier.padding(bottom = 6.dp), style = Type.overline)
                    Field(current, { current = it.filter(Char::isDigit).take(4) }, "* * * *", Modifier.fillMaxWidth(), secret = true, digits = true)
                    Text("New PIN", Modifier.padding(top = 14.dp, bottom = 6.dp), style = Type.overline)
                }
                // The digits and Set side by side; Remove on its own line, so nothing is cut short on a narrow phone.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(pin, { pin = it.filter(Char::isDigit).take(4) }, "* * * *", Modifier.weight(1f), secret = true, digits = true)
                    Spacer(Modifier.width(10.dp))
                    Button(if (locked) "Change PIN" else "Set PIN", {
                        when {
                            !unlocked -> watch.notes.tryEmit("Enter the current PIN first")
                            pin.length != 4 -> watch.notes.tryEmit("Enter four digits for the new PIN")
                            else -> {
                                Profiles.setPin(me.id, pin)
                                pin = ""
                                current = ""
                                watch.notes.tryEmit("PIN set for ${me.name}")
                            }
                        }
                    }, Modifier.weight(1f), icon = L.drawable.lucide_ic_lock, tall = true)
                }
                if (locked) Button("Remove PIN", {
                    if (unlocked) {
                        Profiles.setPin(me.id, "")
                        current = ""
                        watch.notes.tryEmit("PIN removed")
                    } else watch.notes.tryEmit(if (current.length < 4) "Enter the current PIN to remove it" else "That's not the PIN")
                }, Modifier.padding(top = 10.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_lock_open, tall = true)
            }
        }

        // With the profile: the connection is this profile's.
        if (Stremio.available) StremioSection(me)
        }

        if (page == "Playback & Streaming") Panel {
        var streamSaver by remember { mutableStateOf(Downloads.dataSaver) }
        var streamSaverRes by remember { mutableStateOf(Downloads.dataSaverResolution) }

        Text("DATA SAVER", Modifier.padding(bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        ToggleSection(
            "Data Saver (Streaming)",
            "Limits both mini and fullscreen playback to $streamSaverRes (unless you manually pick a higher-res source). Overrides Streaming resolution below.",
            streamSaver,
            bottomGap = if (streamSaver) 6.dp else 22.dp,
        ) {
            streamSaver = it
            Downloads.dataSaver = it
        }
        if (streamSaver) {
            Box(Modifier.padding(bottom = 18.dp)) {
                PipeChoices(listOf("240p" to "240p", "360p" to "360p", "480p" to "480p", "720p" to "720p"), streamSaverRes) { sel ->
                    streamSaverRes = sel
                    Downloads.dataSaverResolution = sel
                }
            }
        }

        Text("QUALITY & PLAYER", Modifier.padding(top = 8.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        // What Play picks for a film or an episode, apart from what Download picks (Settings → Preferred download).
        Box(Modifier.alpha(if (streamSaver) 0.38f else 1f)) {
            Section(
                "Streaming resolution",
                if (streamSaver) "Overridden by Data Saver (Streaming) — capped at $streamSaverRes. Turn it off above to change this."
                else "What the Play buttons stream: this resolution first, then the nearest found. Auto: 1080p on Wi-Fi, 720p on data.",
                info = "This is the resolution WatchHub streams at when you press Play or when a title auto-plays. It is separate from " +
                    "the Download resolution, so you can stream high and download light (or the other way round).\n\n" +
                    "It only picks from the resolutions you allow under Preferred download → Resolutions. Within those, Play looks for a " +
                    "source at this resolution; if none is found it takes the nearest one below, then the nearest above, and the sources " +
                    "sheet shows a note when it had to move.\n\n" +
                    "Auto streams 1080p on Wi-Fi and 720p on mobile data, to balance quality against your data allowance.",
            ) {
                PipeChoices(com.torrentviewer.core.STREAM_QUALITIES.map { it to it.ifEmpty { "Auto" } }, settings.streamQuality) {
                    if (!streamSaver) set(settings.copy(streamQuality = it))
                }
            }
        }

        // Tube's own: what a YouTube video opens at (the owner's choice), Auto among them.
        Section(
            "YouTube Resolution",
            "What YouTube videos open at: that resolution, else the nearest below, else above. Auto lets YouTube adapt to the connection.",
            info = "Sets the resolution YouTube videos start at in WatchHub's mini player. If that exact resolution isn't offered for a " +
                "video, the nearest one below is used, then the nearest above. Auto hands the choice to YouTube, which adapts the " +
                "quality up and down as your connection changes — the lightest on data, sharper on Wi-Fi.",
        ) {
            PipeChoices(com.torrentviewer.core.TUBE_QUALITIES.map { it to it.ifEmpty { "Auto" } }, settings.tubeQuality) { set(settings.copy(tubeQuality = it)) }
        }
        // Two-way choices are switches here, as Grabber's settings are (the owner's choice); three or more stay chips.
        Section(
            "Preload season streams",
            "Long-press a season label (like Season 1) on a show page to cache all its episode links in the background for instant playback. Playing an episode also caches the next two automatically.",
        ) {}

        ToggleSection(
            "Skip intros automatically",
            "Where an episode's intro is known, jump past it by itself; off shows a Skip intro button instead. Once per episode — seek back to watch it.",
            settings.autoSkipIntro,
            info = "When an episode's intro timing is known, WatchHub jumps past the intro on its own so you go straight into the episode. " +
                "Turn it off to get a Skip intro button instead, which you tap when you want to. Either way it acts once per episode, so " +
                "you can always seek back to watch the intro if you'd like.",
        ) {
            set(settings.copy(autoSkipIntro = it))
        }

        ToggleSection(
            "Play in another app",
            "Opens each video in a player you have on the phone (VLC, MX Player…); WatchHub's own player if none is installed. Resume, Up Next and automatic subtitles work only in WatchHub's player.",
            settings.playExternal,
            info = "When on, Play hands the video to another app on your phone — VLC, MX Player, or whatever opens video — through Android's " +
                "\"Play with\" picker (choose Always to stop it asking each time). If no other player is installed, or the hand-off can't be made, " +
                "WatchHub plays it in its own player instead.\n\nAn outside player can't report back where you stopped, so Continue Watching's resume " +
                "point, Up Next and automatic subtitle loading only work when you watch in WatchHub's own player.",
        ) {
            set(settings.copy(playExternal = it))
        }


        Text("AUDIO & SUBTITLES", Modifier.padding(top = 18.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        Section(
            "Languages",
            "A matching track comes on by itself when a video opens; picking one yourself wins. Online subtitle search looks in the subtitle language.",
            info = "Audio: when a video opens, WatchHub turns on the audio track in this language if the file has one. Subtitles: it turns on " +
                "a matching subtitle track, and online subtitle searches look in this language first.\n\nThese are only defaults — whatever " +
                "you choose by hand while watching always wins, and is remembered for that title.",
        ) {
            SpreadRow {
                Chip("Audio: " + if (settings.audioLang.isEmpty()) "file's default" else langName(settings.audioLang), settings.audioLang.isNotEmpty(), onClick = { picking = "audio" })
                Chip("Subtitles: " + if (settings.subLang.isEmpty()) "off" else langName(settings.subLang), settings.subLang.isNotEmpty(), onClick = { picking = "subs" })
            }
        }

        Section(
            "Subtitle style",
            "Size, colour and a box behind the words. Media3 shows a change on the next line; VLC (when a file needs it) from the next video.",
            info = "Sets how subtitles look: their size, and the Yellow and Box switches below. On the default player (Media3) a change " +
                "shows from the next line of dialogue; on VLC — used only when a file needs it — it shows from the next video you open.",
        ) {
            val style = settings.subtitles
            PipeChoices(SUB_SIZES.keys.map { it to it.replaceFirstChar(Char::uppercase) }, style.size) { set(settings.copy(subtitles = style.copy(size = it))) }
        }
        ToggleSection("Yellow subtitles", "Off for white.", settings.subtitles.yellow, info = "Shows subtitles in yellow instead of white. Yellow can be easier to read over bright or pale scenes; off keeps them white.") { set(settings.copy(subtitles = settings.subtitles.copy(yellow = it))) }
        ToggleSection("Box behind subtitles", "A dark band behind the words, for bright scenes.", settings.subtitles.box, info = "Puts a dark band behind the subtitle text so it stays readable over bright backgrounds. Off shows the words with no background.") { set(settings.copy(subtitles = settings.subtitles.copy(box = it))) }

        Text("BUFFER & STORAGE", Modifier.padding(top = 18.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        Section("Buffer before playing", "Larger starts slower but is steadier on a weak swarm.",
            info = "How much of a torrent to gather before playback starts. A larger buffer takes a little longer to begin but is steadier " +
                "on a weak or slow swarm, so it's less likely to pause and rebuffer. A smaller one starts faster on a healthy swarm.",
        ) {
            PipeChoices(listOf(1, 4, 8, 16).map { it.toString() to "$it MB" }, settings.prepareMb.toString()) { set(settings.copy(prepareMb = it.toInt())) }
        }

        Section(
            "Storage for one film",
            "How much of a film may sit on this phone at once. When it fills, what you've watched is let go to make room. Auto uses the free space, keeping a few GB spare.",
            info = "While streaming a torrent, WatchHub keeps a rolling window of the film on the phone. This caps that window: once it " +
                "fills, the parts you've already watched are dropped to make room for what's ahead, so a long film never fills your " +
                "storage. Auto sizes it to the free space and keeps a few GB spare. It doesn't limit downloads, which are kept in full.",
        ) {
            PipeChoices(CACHE_CAPS.map { it.toString() to cacheCapLabel(it) }, settings.cacheCapMb.toString()) { set(settings.copy(cacheCapMb = it.toInt())) }
        }

        Section("Cached pages", "Home rows, genres and charts kept on the phone so they open at once. Trimmed on its own; clear it to free space now.",
            info = "To open instantly, WatchHub keeps the browse lists it has fetched — catalogues, genres, their filtered views and the top " +
                "charts — on the phone for about a week. It is trimmed automatically at launch (old and least-used lists first), so it never " +
                "grows without bound. Clearing it now frees that space; the lists simply refetch the next time you open them. It is separate " +
                "from the film storage above and does not touch your profiles, downloads or addons.",
        ) {
            var size by remember { mutableStateOf(com.torrentviewer.core.Kv.metaCacheBytes()) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (size > 0) com.torrentviewer.core.bytes(size) else "Empty", Modifier.weight(1f), style = Type.meta.copy(color = Ink.muted))
                Tap(
                    { com.torrentviewer.core.Kv.clearMetaCache(); com.torrentviewer.core.Meta.clearMemory(); size = 0; watch.notes.tryEmit("Cached pages cleared") },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_trash_2, tint = Ink.danger, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear!", style = Type.label.copy(fontWeight = FontWeight.SemiBold, color = Ink.text))
                    }
                }
            }
        }


        Text("SOURCES & TRACKERS", Modifier.padding(top = 18.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        // Left out everywhere: tapped ones (red) never show, and a download never picks them.
        Text("Leave out", style = Type.title.copy(fontWeight = FontWeight.Bold))
        Text(
            "Tapped ones never show in sources lists or Search, and downloads never pick them. Careful with \"Not stated\": " +
                "many plugin links don't say their codec or format.",
            Modifier.padding(top = 4.dp, bottom = 6.dp), style = Type.meta.copy(color = Ink.faint),
        )
        LEAVE_OUT.forEach { (heading, choices) ->
            Text(heading, Modifier.padding(top = 8.dp, bottom = 6.dp), style = Type.overline.copy(color = Ink.faint))
            PillRow {
                choices.forEach { (key, label) ->
                    val out = key in settings.leaveOut
                    Chip(label, out, onClick = { set(settings.copy(leaveOut = if (out) settings.leaveOut - key else settings.leaveOut + key)) }, icon = if (out) L.drawable.lucide_ic_x else null, compact = true)
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        ToggleSection(
            "Hide torrents under $MIN_SEEDS seeds", "Torrents with $DEAD_SEEDS to ${MIN_SEEDS - 1} seeds are left out of the sources lists and never picked for a download: they rarely finish. A tap under the list still shows them. Under $DEAD_SEEDS seeds they never show.",
            settings.hideFewSeeds,
            info = "Seeds are the people sharing a torrent; the more there are, the faster and more reliably it plays. This hides the " +
                "barely-alive ones (under $MIN_SEEDS seeds) from sources lists and never auto-picks them, since they often stall. You can " +
                "still reveal them with a tap under the list. The truly dead (under $DEAD_SEEDS) are never shown.",
        ) { set(settings.copy(hideFewSeeds = it)) }
        ToggleSection("Extra trackers", "Attach public trackers to bare magnet links so they resolve faster.", settings.addTrackers,
            info = "Trackers are servers that help a torrent find the people sharing it. Some magnet links carry none or only a few; this " +
                "attaches a list of well-known public trackers to them so they find peers and start playing sooner. No effect on links " +
                "that already name their own trackers.",
        ) {
            set(settings.copy(addTrackers = it))
        }
        }

        if (page == "Services") Panel {
        Section(
            "SubDL key",
            if (subdl.isNotEmpty()) "Saved, encrypted on this phone — Find subtitles searches SubDL too. Enter another to replace it."
            else "A free key from subdl.com adds its subtitles to Find subtitles. It stays encrypted on this phone.",
            info = "SubDL is a subtitle site. Add a free API key from subdl.com and Find subtitles (in the player) searches SubDL as well " +
                "as your addons, so there's more to choose from in more languages. The key is stored encrypted on this phone and is left " +
                "out of backups — re-enter it once after a restore.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(key, { key = it.trim() }, if (subdl.isNotEmpty()) "••••••••••••" else "Your SubDL API key", Modifier.weight(1f), secret = true, height = 44.dp)
                Spacer(Modifier.width(10.dp))
                Button("Save", {
                    if (key.isEmpty()) watch.notes.tryEmit("Paste your SubDL key first")
                    else {
                        Secrets.setSubdl(key)
                        key = ""
                        watch.notes.tryEmit("SubDL key saved")
                    }
                }, icon = L.drawable.lucide_ic_lock_keyhole)
            }
            if (subdl.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                Button("Remove key", {
                    Secrets.setSubdl("")
                    watch.notes.tryEmit("SubDL key removed")
                })
            }
        }

        Section(
            "MDBList key (Reviews)",
            if (mdblist.isNotEmpty()) "Saved, encrypted on this phone — Reviews pulls Rotten Tomatoes, Metacritic & Letterboxd from MDBList."
            else "Optional free key from mdblist.com for reliable Rotten Tomatoes, Metacritic & Letterboxd scores. Without one, WatchHub tries public page metadata.",
            info = "MDBList aggregates IMDb, Rotten Tomatoes, Metacritic, and Letterboxd ratings from one free API key. Stored encrypted on this phone.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(mdblistInput, { mdblistInput = it.trim() }, if (mdblist.isNotEmpty()) "••••••••••••" else "Your MDBList API key", Modifier.weight(1f), secret = true, height = 44.dp)
                Spacer(Modifier.width(10.dp))
                Button("Save", {
                    if (mdblistInput.isEmpty()) watch.notes.tryEmit("Paste your MDBList key first")
                    else {
                        Secrets.setMdblist(mdblistInput)
                        mdblistInput = ""
                        watch.notes.tryEmit("MDBList key saved")
                    }
                }, icon = L.drawable.lucide_ic_lock_keyhole)
            }
            if (mdblist.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                Button("Remove key", {
                    Secrets.setMdblist("")
                    watch.notes.tryEmit("MDBList key removed")
                })
            }
        }

        Section(
            "TorBox",
            if (torbox.isNotEmpty()) "Releases TorBox has cached say Instant, and play from its servers — no peers to wait for, seek anywhere. Anything else streams from the swarm as before."
            else "With a torbox.app API key, releases TorBox has cached play from its servers instead of from peers. The key is under Settings on torbox.app, and stays encrypted on this phone.",
            info = "TorBox is a debrid service: it keeps popular releases on its own fast servers. With an API key, any release it has " +
                "cached plays straight from TorBox instead of from torrent peers — marked Instant, no waiting to connect, and you can " +
                "seek anywhere at once. Releases it hasn't cached stream from the swarm as usual. The key is stored encrypted on this " +
                "phone and left out of backups.",
        ) {
            if (torbox.isNotEmpty()) {
                Text(
                    torboxAccount ?: "Checking the key…",
                    Modifier.padding(bottom = 10.dp),
                    style = Type.meta.copy(color = if (torboxAccount?.startsWith("Not working") == true) Ink.danger else Ink.muted),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(torboxKey, { torboxKey = it.trim() }, if (torbox.isNotEmpty()) "••••••••••••" else "Your TorBox API key", Modifier.weight(1f), secret = true, height = 44.dp)
                Spacer(Modifier.width(10.dp))
                Button("Save", {
                    if (torboxKey.isEmpty()) watch.notes.tryEmit("Paste your TorBox key first")
                    else {
                        TorBox.setKey(torboxKey)
                        torboxKey = ""
                        watch.notes.tryEmit("TorBox key saved")
                    }
                }, icon = L.drawable.lucide_ic_lock_keyhole)
            }
            if (torbox.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                Button("Remove key", {
                    TorBox.setKey("")
                    watch.notes.tryEmit("TorBox key removed")
                })
            }
        }
        }

        if (page == "Downloads") Panel {
        var dlSaver by remember { mutableStateOf(Downloads.downloadDataSaver) }
        var dlSaverRes by remember { mutableStateOf(Downloads.downloadDataSaverResolution) }

        Text("DATA SAVER", Modifier.padding(bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        ToggleSection(
            "Data Saver (Downloads)",
            "Limits downloads to $dlSaverRes and trims season scans on mobile data. Overrides Download resolution below.",
            dlSaver,
            bottomGap = if (dlSaver) 6.dp else 22.dp,
        ) {
            dlSaver = it
            Downloads.downloadDataSaver = it
        }
        if (dlSaver) {
            Box(Modifier.padding(bottom = 18.dp)) {
                PipeChoices(listOf("240p" to "240p", "360p" to "360p", "480p" to "480p", "720p" to "720p"), dlSaverRes) { sel ->
                    dlSaverRes = sel
                    Downloads.downloadDataSaverResolution = sel
                }
            }
        }

        Text("PREFERRED DOWNLOAD", Modifier.padding(top = 8.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        Text(
            "One-tap and season downloads pick one release for you: your resolution (or the next one up), a single file before HLS, " +
                "a healthy swarm (20+ seeds), then your codec, format, subtitles and source, then the lightest. Nothing under 25 MB is picked.",
            Modifier.padding(bottom = 10.dp), style = Type.meta.copy(color = Ink.faint),
        )
        Box(Modifier.alpha(if (dlSaver) 0.38f else 1f)) {
            Section(
                "Download resolution",
                if (dlSaver) "Overridden by Data Saver (Downloads) — capped at $dlSaverRes. Turn it off above to change this."
                else "What one-tap and season downloads grab: this resolution first, or the next one up.",
                info = "The resolution the one-tap Download button grabs on films and episodes, and the one each episode gets in a season download. " +
                    "It is separate from Streaming resolution (Settings → Playback & Streaming), so you can stream high and keep lighter files on the phone.",
            ) {
                PipeChoices(
                    listOf("4K" to "4K", "1080p" to "1080p", "720p" to "720p", "480p" to "480p", "360p" to "360p", "240p" to "240p", "144p" to "144p"),
                    settings.dlQuality,
                ) { if (!dlSaver) set(settings.copy(dlQuality = it)) }
            }
        }
        PipeRow(
            "Codec", listOf("" to "Any", "x265" to "x265 (HEVC)", "x264" to "x264 (AVC)", "AV1" to "AV1"), settings.dlCodec,
            info = "Which video codec a download prefers. x265 (HEVC) and AV1 make smaller files at the same quality but need a newer phone to " +
                "play smoothly; x264 (AVC) is the most compatible and plays anywhere.",
        ) { set(settings.copy(dlCodec = it)) }
        PipeRow(
            "Format", listOf("" to "Any", "MKV" to "MKV", "MP4" to "MP4"), settings.dlFormat,
            info = "The container a download prefers. MP4 plays on almost anything and casts most reliably; MKV holds more (multiple audio and " +
                "subtitle tracks) but some players and TVs are fussier about it.",
        ) { set(settings.copy(dlFormat = it)) }
        PipeRow(
            "Subtitles", listOf("" to "Any", "subs" to "With subs"), if (settings.dlSubs) "subs" else "",
            info = "With subs prefers a release that already carries subtitles, so they're saved beside the video.",
        ) { set(settings.copy(dlSubs = it == "subs")) }
        PipeRow(
            "Source", listOf("" to "Any", "Torrent" to "Torrent", "Link" to "Direct link"), settings.dlSource,
            info = "Where a download prefers to come from. Direct link starts at once with no seeders to wait on, but links can expire; Torrent " +
                "keeps working as long as the swarm is healthy.",
        ) { set(settings.copy(dlSource = it)) }

        Text("NETWORK & STORAGE", Modifier.padding(top = 8.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.accent))
        // Each setting here reads title first, then its description, then the control (the owner's ask: the old layout
        // put the description above the title, so it wasn't clear which was which).
        Section("Network", "How downloads use the network and the phone.",
            info = "How downloads use the network and the phone. Wi-Fi only pauses downloads on mobile data and resumes them when Wi-Fi " +
                "returns (you can still let one through from its row). Download in order fills each file from the start so you can watch while " +
                "it loads, at some cost in speed. Connections sets how many parts a direct link " +
                "is pulled over at once — more is faster unless a site refuses. The last chip sets how many files download at once; the rest " +
                "queue. Allow Background Downloads keeps them going with the screen off, and on phones with an SD card you can save there instead.",
        ) {
            var sdCard by remember { mutableStateOf(Downloads.sdCard) }
            var wifiOnly by remember { mutableStateOf(Downloads.wifiOnly) }
            SettingBody("Wi-Fi only", "Wi-Fi only holds a download on mobile data — it waits, and carries on when Wi-Fi is back. Use mobile data on a waiting download to let that one through.") {
                Toggle(wifiOnly, { wifiOnly = it; Downloads.wifiOnly = it })
            }
            var sequential by remember { mutableStateOf(Downloads.sequential) }
            SettingBody("Download in order", "Fastest takes pieces from wherever the swarm has them. In order fills each file from the start, so you can watch it while it downloads — but it is slower.") {
                Toggle(sequential, { sequential = it; Downloads.sequential = it })
            }
            // Direct links: how many connections at once, as 1DM's threads.
            var connections by remember { mutableStateOf(Downloads.connections) }
            SettingTitle("Connections")
            Text(
                "Direct links are fetched over several connections at once, each a part of the file — as 1DM does. More is faster; " +
                    "if a site slows down or refuses, try fewer. Torrents aren't affected.",
                Modifier.padding(top = 4.dp, bottom = 8.dp), style = Type.meta.copy(color = Ink.faint),
            )
            Box(Modifier.padding(bottom = 20.dp)) {
                PipeChoices(listOf(1, 8, 16, 32, 64).map { it.toString() to if (it == 1) "1 connection" else "$it" }, connections.toString()) { sel ->
                    val n = sel.toInt(); connections = n; Downloads.connections = n
                }
            }
            // How many files download at once; the rest queue (the owner's ask: download several without a throttle).
            var atOnce by remember { mutableStateOf(com.torrentviewer.core.SettingsStore.value.value.simultaneousDownloads) }
            SettingTitle("Simultaneous downloads")
            Text(
                "How many files download at once. The rest wait their turn and start as these finish. More can be faster, " +
                    "though some sites refuse a phone pulling many files at once.",
                Modifier.padding(top = 4.dp, bottom = 8.dp), style = Type.meta.copy(color = Ink.faint),
            )
            Box(Modifier.padding(bottom = 20.dp)) {
                PipeChoices(listOf(1, 2, 3, 4, 6).map { it.toString() to "$it" }, atOnce.toString()) { sel ->
                    val n = sel.toInt(); atOnce = n
                    com.torrentviewer.core.SettingsStore.value.value.let { com.torrentviewer.core.SettingsStore.save(it.copy(simultaneousDownloads = n)) }
                }
            }
            // Re-read on return from the system prompt.
            val context = LocalContext.current
            var unrestricted by remember { mutableStateOf(Downloads.unrestricted(context)) }
            LifecycleResumeEffect(Unit) {
                unrestricted = Downloads.unrestricted(context)
                onPauseOrDispose { }
            }
            SettingBody(
                "Allow background downloads",
                "Battery saving can slow or stop downloads with the screen off. Let WatchHub run in the background to keep them going.",
            ) {
                Toggle(unrestricted, { on ->
                    if (on) {
                        Downloads.askUnrestricted(context)
                    } else {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                })
            }
            // Hide finished downloads from the Gallery and file managers (the owner's ask): shown by default, in the shared folder.
            SettingBody(
                "Hide downloads",
                "Keep finished downloads out of the Gallery and hidden from file managers' default view — kept on the phone, " +
                    "in a dot-folder (.Grabber!) that most file managers show only with “Show hidden” on." +
                    if (Downloads.live.value.any { it.state != DlState.PAUSED && it.state != DlState.FAILED } || watch.phase != Phase.IDLE) " Switchable once nothing is downloading or playing." else "",
                info = "When on, WatchHub saves finished films and episodes under a hidden folder (.Grabber!) with a .nomedia marker, so " +
                    "they don't appear in your Gallery or Photos and file managers leave them out of the default listing — they're still on " +
                    "the phone, reachable by turning on “Show hidden files”.\n\n" +
                    "Flipping this moves the downloads you already have between the visible folder (Grabber!, shared with the Grabber app) and " +
                    "the hidden one. The move is instant and reversible, but while hiding is on the Grabber app won't list those files. Off keeps " +
                    "downloads shown, in the shared Grabber! folder. New downloads follow whichever way this is set.",
            ) {
                Toggle(settings.hideDownloads, { on ->
                    if (Downloads.live.value.any { it.state != DlState.PAUSED && it.state != DlState.FAILED } || watch.phase != Phase.IDLE) watch.notes.tryEmit("Finish or stop downloads and playback first.")
                    else {
                        set(settings.copy(hideDownloads = on))
                        com.torrentviewer.core.AppScope.launch {
                            val moved = Downloads.migrateHidden(on)
                            watch.notes.tryEmit(
                                if (on) (if (moved) "Downloads hidden and moved to the hidden folder." else "New downloads will be hidden.")
                                else (if (moved) "Downloads shown again in the shared folder." else "New downloads will be shown."),
                            )
                        }
                    }
                })
            }
            if (Downloads.hasCard) {
                Text(
                    "Save to the SD card's app folder instead of the phone. Files there go if the app is uninstalled." +
                        if (Downloads.busy || watch.phase != Phase.IDLE) " Switchable once nothing is downloading or playing." else "",
                    Modifier.padding(top = 14.dp, bottom = 8.dp), style = Type.meta.copy(color = Ink.faint),
                )
                PipeChoices(listOf("phone" to "Phone", "sd" to "SD card"), if (sdCard) "sd" else "phone") { sel ->
                    val card = sel == "sd"
                    if (Downloads.busy || watch.phase != Phase.IDLE) watch.notes.tryEmit("Finish or stop downloads and playback first.")
                    else {
                        sdCard = card
                        Downloads.sdCard = card
                    }
                }
            }
        }
        }


        if (page == "AI Search") Panel {
        Text(
            "Type a description in Search — “heist film where they enter people's dreams” — and the AI you choose here names " +
                "what it might be; its guesses show above the usual results. Bring your own key: requests go from this phone " +
                "straight to that service and are charged to your account there. Descriptions of four words or more are sent; titles aren't.",
            Modifier.padding(bottom = 18.dp), style = Type.meta.copy(color = Ink.faint),
        )
        PrefRow("Service", listOf("" to "Off") + com.torrentviewer.core.AiProvider.entries.map { it.id to it.label }, settings.aiProvider,
            info = "Picks which AI service powers natural-language search (\"feel-good 90s sci-fi with a twist\"). Off hides AI search. " +
                "Choosing one reveals a box for that service's API key; search runs on your own key and nothing is sent until you use it.") {
            set(settings.copy(aiProvider = it, aiModel = ""))
            com.torrentviewer.core.AiSearch.refresh()
        }
        com.torrentviewer.core.AiProvider.of(settings.aiProvider)?.let { p ->
            var aiKey by remember(p) { mutableStateOf("") }
            var aiModel by remember(p) { mutableStateOf(settings.aiModel) }
            var saved by remember(p) { mutableStateOf(com.torrentviewer.core.AiSearch.hasKey(p)) }
            Section(
                "${p.label} key",
                if (saved) "Saved, encrypted on this phone. Enter another to replace it."
                else "Create one at ${p.keyFrom}. It stays encrypted on this phone.",
                info = "Your own API key for ${p.label}. AI search runs on this key, so requests go from this phone straight to ${p.label} and " +
                    "are billed to your account there — WatchHub never sees it. Create a key at ${p.keyFrom}. The key is stored encrypted on " +
                    "this phone and left out of backups, so you re-enter it once after a restore.",
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(aiKey, { aiKey = it.trim() }, if (saved) "••••••••••••" else "Your ${p.label} API key", Modifier.weight(1f), secret = true, height = 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Button("Save", {
                        if (aiKey.isEmpty()) watch.notes.tryEmit("Paste your ${p.label} key first")
                        else {
                            com.torrentviewer.core.AiSearch.setKey(p, aiKey)
                            aiKey = ""
                            saved = true
                            watch.notes.tryEmit("${p.label} key saved")
                        }
                    }, icon = L.drawable.lucide_ic_lock_keyhole)
                }
                if (saved) {
                    var testing by remember(p) { mutableStateOf(false) }
                    val testScope = rememberCoroutineScope()
                    // Side by side, sharing the width.
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(if (testing) "Testing…" else "Test Key", {
                            if (!testing) {
                                testing = true
                                testScope.launch {
                                    runCatching { com.torrentviewer.core.AiSearch.test(p) }
                                        .onSuccess { m -> watch.notes.tryEmit("${p.label} key works · $m") }
                                        .onFailure { e -> watch.notes.tryEmit(e.message ?: "${p.label} didn't answer") }
                                    testing = false
                                }
                            }
                        }, Modifier.weight(1f), icon = L.drawable.lucide_ic_check)
                        Button("Remove Key", {
                            com.torrentviewer.core.AiSearch.setKey(p, "")
                            saved = false
                            watch.notes.tryEmit("${p.label} key removed")
                        }, Modifier.weight(1f), icon = L.drawable.lucide_ic_trash_2)
                    }
                }
            }
            Section(
                "Model",
                "Leave empty and the app uses ${com.torrentviewer.core.AiSearch.modelInUse(p)} — if the service ever retires it, the app asks " +
                    "which models your key can use and switches to the newest. Type a model name to use that one instead.",
                info = "Which model the AI service uses for search. Leave it empty to let WatchHub pick a sensible default and move to a " +
                    "newer one by itself if that model is ever retired. Type a model name only if you want a specific one your key can use.",
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(aiModel, { aiModel = it.trim() }, p.defaultModel, Modifier.weight(1f), height = 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Button("Save", {
                        set(settings.copy(aiModel = aiModel))
                        watch.notes.tryEmit(if (aiModel.isEmpty()) "Using ${p.defaultModel}" else "Using $aiModel")
                    })
                }
            }
        }
        }

        if (page == "VPN") Panel {
            Section("VPN", "A WireGuard connection inside the app, from Proton VPN (free or paid), Mullvad or another provider. Android asks once for leave.",
                info = "Routes WatchHub's traffic through a WireGuard VPN you provide — import a .conf from Proton VPN (free or paid), " +
                    "Mullvad or another provider. \"Only WatchHub\" keeps the rest of the phone off the VPN. \"Block ads across the phone\" " +
                    "filters ad and tracker domains for every app; it's off by default and shares the phone's single VPN slot. Android asks " +
                    "for permission the first time it's switched on.",
            ) {
                VpnSettings { watch.notes.tryEmit(it) }
            }
        }
        if (page == "YouTube") Panel {
            Section("Account", "Signed in, Tube's Home starts with your own subscriptions and downloads can save videos shown only to signed-in accounts. The session stays on this phone.",
                info = "Sign in to YouTube on Google's own page. Then Tube's Home leads with your real subscriptions, and WatchHub can save " +
                    "videos YouTube only shows signed-in accounts. The sign-in stays on this phone — nothing leaves it but YouTube's own " +
                    "requests — and you can sign out here at any time.",
            ) {
                YouTubeAccountCard()
            }
            ToggleSection("Mini Player", "A video you drop down keeps playing in a strip above the tab bar; drag it anywhere, tap it to open the video again.", TubeSession.miniEnabled,
                info = "When on, swiping a YouTube video down shrinks it to a small strip that keeps playing above the tab bar while you use " +
                    "the rest of the app. Drag it anywhere, tap it to reopen the full video, or flick it away to close. Off closes the " +
                    "video instead of shrinking it.",
            ) {
                TubeSession.useMiniPlayer(it)
            }
        }
        if (page == "Browser") Panel {
            // The Grabber app's browser settings, for the Browser tab.
            Section("Search Engine", "Where words typed in the Browser's address bar are searched.",
                info = "Which search engine handles plain words typed into the Browser's address bar; a full web address still opens " +
                    "directly. Pick whichever you prefer for privacy or results.",
            ) {
                var engine by remember { mutableStateOf(Browser.engine) }
                PipeChoices(Browser.ENGINES.map { it.first to it.first }, engine) { engine = it; Browser.engine = it }
            }
            Section("Pages", "How pages behave in the Browser tab.",
                info = "Per-page behaviour for the Browser tab. Block Ads drops requests to ad and tracker networks. Web pages follow the app's dark theme automatically — " +
                    "light sites to match the app's dark theme. Block Pop-ups discards windows a page opens on its own while still letting a " +
                    "tapped link open a new tab. Block Redirects stops pages jumping to ad or betting sites and offers an Open Anyway bar. " +
                    "Spot Videos and Files watches what a page loads and offers it to download.",
            ) {
                @Composable
                fun row(title: String, hint: String, get: () -> Boolean, set: (Boolean) -> Unit) {
                    var on by remember { mutableStateOf(get()) }
                    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(title, style = Type.label.copy(fontWeight = FontWeight.SemiBold))
                            Text(hint, style = Type.meta.copy(color = Ink.faint))
                        }
                        Toggle(on, { on = it; set(it) })
                    }
                }
                row("Block Ads", "Drops requests to ad and tracker networks", { Browser.blockAds }, { Browser.blockAds = it })
                row("Block Pop-ups", "Windows a page opens by itself are dropped; a tapped link to a real page opens in a new tab", { Browser.blockPopups }, { Browser.blockPopups = it })
                row("Block Redirects", "Stops pages jumping to ad and betting sites; a bar offers Open Anyway", { Browser.blockRedirects }, { Browser.blockRedirects = it })
                row("Spot Videos and Files", "Watches what pages load and offers it to download", { Browser.sniffMedia }, { Browser.sniffMedia = it })
            }
            val count by AdBlock.count.collectAsState()
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            SettingBody(
                "Ad Blocking",
                "StevenBlack's and AdGuard's lists of ad, tracker, pop-up and video-ad sites (updated weekly), leftover ad boxes hidden, pop-up ads caught without leaving the page, video ads skipped, and YouTube's ads removed before they play.",
                info = "WatchHub blocks ads using StevenBlack's and AdGuard's public lists of ad, tracker, pop-up and video-ad sites, " +
                    "refreshed about once a week. On top of the lists it hides leftover ad boxes, catches pop-up ads without leaving the " +
                    "page, skips video ads and strips YouTube's ads before they play. Update Now fetches the latest lists straight away.",
            ) {
                Tap({
                    if (!busy) { busy = true; scope.launch { runCatching { AdBlock.update() }.onFailure { watch.notes.tryEmit(it.message ?: "Couldn't update the blocklist") }; busy = false } }
                }, shape = RoundedCornerShape(4.dp)) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_refresh_cw, tint = Ink.text, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(if (busy) "Updating…" else "Update Now", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.Medium), maxLines = 1)
                    }
                }
            }
            Text(
                if (count > 0) "${"%,d".format(count)} sites blocked" + (AdBlock.updatedAt().takeIf { it > 0 }?.let { " · updated ${com.torrentviewer.core.ago(it)}" } ?: "") else "Not downloaded yet",
                Modifier.padding(bottom = 14.dp),
                style = Type.label.copy(fontWeight = FontWeight.SemiBold),
            )
            SettingBody(
                "Browsing Data",
                "Forget cookies, sign-ins, the cache and history.",
                info = "Clears the Browser tab's cookies, saved sign-ins, cached files and page history in one step. Use it to sign out of " +
                    "everything or start fresh; it doesn't touch your WatchHub profiles, addons or downloads.",
            ) {
                Tap({ Browser.clearData(); watch.notes.tryEmit("Browsing data cleared") }, shape = RoundedCornerShape(4.dp)) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lc(L.drawable.lucide_ic_trash_2, tint = Ink.danger, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear", style = Type.label.copy(color = Ink.text, fontWeight = FontWeight.Medium), maxLines = 1)
                    }
                }
            }
        }
        if (page == "Secure DNS") Panel {
        Text(
            "Many internet providers block streaming sites by their names, so plugins find few links or none. Auto (the " +
                "default) uses your phone's lookup and, for any site it can't find, asks Cloudflare or Google over HTTPS instead — " +
                "as CloudStream's own setting does. Cloudflare or Google uses that one for every site; Off never does. Only the plugins' traffic is affected.",
            Modifier.padding(bottom = 18.dp), style = Type.meta.copy(color = Ink.faint),
        )
        PrefRow("Provider", com.torrentviewer.mobile.cs.SECURE_DNS, settings.secureDns,
            info = "How plugins look up site names. Auto uses the phone's own lookup first and only asks Cloudflare or Google over HTTPS " +
                "for a site the phone can't resolve — this gets past providers that block streaming sites by name, as CloudStream does. " +
                "Pick Cloudflare or Google to send every lookup there; Off never does. Only the plugins' traffic is affected.",
        ) {
            set(settings.copy(secureDns = it))
            com.torrentviewer.mobile.cs.SecureDns.clear()
        }
        }

        if (page == "Home screen") Panel {
        ToggleSection(
            "Built-in rows",
            "The app's own rows — genres from Cinemeta, IMDb charts, TMDB's picks for you, watch orders. Off, Home is " +
                "only your setup: Continue Watching, My List and your addons' catalogues (Xperience, AIO…) in your addon order.",
            settings.builtInHome,
            info = "When on, Home carries WatchHub's own rows — Cinemeta genres, IMDb charts, TMDB's picks for you and watch orders — " +
                "alongside yours. Turn it off to see only what you set up: Continue Watching, My List and your addons' own catalogues, in " +
                "your addon order. It changes what Home shows, never what you can search or open.",
        ) { set(settings.copy(builtInHome = it)) }
        ToggleSection(
            "Continue Watching row",
            "The row of part-watched films and episodes near the top of Home. Off, it's hidden — your progress is still kept, " +
                "and you can pick titles back up from their own pages or your library.",
            !settings.hideResume,
            info = "Shows the Continue Watching row on Home — the titles you've started but not finished, newest first, each resuming where " +
                "you stopped. Turn it off to keep Home clear of it; nothing is forgotten, and any title still resumes from its own page or " +
                "from your library.",
        ) { set(settings.copy(hideResume = !it)) }
        val addons by Addons.list.collectAsState()
        val withRows = addons.filter { a -> a.on && a.catalogs.any { !it.required && it.showInHome } }
        Section(
            "Addon catalogues on Home",
            if (withRows.isEmpty()) "None of your addons has a catalogue." else
                "Hide an addon's rows (HdHub's, PenguPlay's…) and keep its streams. The arrows set the order on Home.",
            info = "Each switch here hides one addon's catalogue rows from Home without disabling the addon — its streams still show on a " +
                "title's page. Use it to tidy Home when an addon adds rows you don't browse. The arrows set the order the rows appear in: " +
                "on a catalogue they move it among its own addon's, on an addon's name they move the whole addon — the same order the " +
                "Addons tab drags. Your order overrides whatever order the addon itself lists its catalogues in, and a hidden row keeps " +
                "its place, so switching it back on puts it where it was. Tap an addon's name to fold its list away.",
        ) {
            withRows.forEachIndexed { i, a ->
                val folded = a.rowKey in settings.foldedAddons
                // The addon's own heading: its name at a readable size, then ↑ ↓ to move the whole addon among the
                // others — the same order the Addons tab drags, so the two can't disagree — and a chevron at the far
                // right that folds its catalogues away. A tap anywhere on the row folds it, as the Downloads page's
                // "On this phone" heading does. Which groups are folded is kept between runs (the owner's ask).
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {
                            set(settings.copy(foldedAddons = if (folded) settings.foldedAddons - a.rowKey else settings.foldedAddons + a.rowKey))
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(a.name, Modifier.weight(1f), style = Type.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Over the neighbour shown here, not one place in the whole addon list: an addon without any
                    // catalogue isn't on this page, and stepping onto it would look like the tap did nothing.
                    MoveArrows(
                        canUp = i > 0, canDown = i < withRows.lastIndex,
                        onUp = { Addons.move(a.url, addons.indexOf(withRows[i - 1]) - addons.indexOf(a)) },
                        onDown = { Addons.move(a.url, addons.indexOf(withRows[i + 1]) - addons.indexOf(a)) },
                    )
                    Lc(
                        if (folded) L.drawable.lucide_ic_chevron_down else L.drawable.lucide_ic_chevron_up,
                        Modifier.padding(start = 6.dp), tint = Ink.muted, size = 26.dp,
                    )
                }
                if (!folded) {
                    // In the viewer's own order, not the addon's — the same order Home draws them in.
                    val rows = a.catalogs.filter { !it.required && it.showInHome }
                    val keys = rows.map { a.shelfKey(it) }
                    val byKey = rows.associateBy { a.shelfKey(it) }
                    val inOrder = com.torrentviewer.core.orderedKeys(keys, settings.shelfOrder)
                    inOrder.forEachIndexed { at, key ->
                        val c = byKey[key] ?: return@forEachIndexed
                        val shown = key !in settings.hiddenShelves
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${c.name} · ${com.torrentviewer.core.typeLabel(c.type)}", Modifier.weight(1f), style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Within this addon only. A hidden row keeps its place, so switching it back on puts it
                            // where it was rather than at the end.
                            MoveArrows(
                                canUp = at > 0, canDown = at < inOrder.lastIndex,
                                onUp = { set(settings.copy(shelfOrder = com.torrentviewer.core.movedKey(keys, settings.shelfOrder, key, up = true))) },
                                onDown = { set(settings.copy(shelfOrder = com.torrentviewer.core.movedKey(keys, settings.shelfOrder, key, up = false))) },
                            )
                            Toggle(shown, { on ->
                                set(settings.copy(hiddenShelves = if (on) settings.hiddenShelves - key else settings.hiddenShelves + key))
                            })
                        }
                    }
                }
            }
        }
        }

        if (page == "Appearance") Panel {
        ToggleSection("Follow the phone's theme", "Light or dark as the phone is set. The player stays dark either way.", settings.themeMode == "system",
            info = "When on, WatchHub switches between its light and dark looks to match the phone's own setting, including on a schedule the " +
                "phone runs. Turn it off to pin the app to light or dark yourself with the switch below. The video player stays dark either way.",
        ) {
            set(settings.copy(themeMode = if (it) "system" else if (Ink.isDark) SettingsStore.darkMode() else "light"))
        }
        if (settings.themeMode != "system") ToggleSection("Dark theme", "Near-black pages; off for warm paper.", settings.themeMode == "dark" || settings.themeMode == "amoled",
            info = "Pins the app to its dark look (near-black pages) when on, or its light look (warm paper) when off. This only shows while " +
                "\"Follow the phone's theme\" is off; with that on, the phone decides instead.",
        ) {
            set(settings.copy(themeMode = if (it) SettingsStore.darkMode() else "light"))
        }
        if (settings.themeMode == "dark" || settings.themeMode == "amoled") ToggleSection("Pitch black (AMOLED)", "True black (#000000) pages for OLED screens.", settings.themeMode == "amoled",
            info = "Uses true pitch-black pages with darker cards for maximum contrast and OLED battery savings.",
        ) {
            set(settings.copy(themeMode = if (it) "amoled" else "dark"))
        }

        ToggleSection("Plain surfaces", "The same colours throughout, without the frosted grain over cards, sheets, buttons and the tab bar.", settings.plainSurfaces,
            info = "Turns off the subtle frosted grain WatchHub paints over cards, sheets, buttons and the tab bar, so those surfaces use one " +
                "flat colour. A cleaner, simpler look that can also feel a touch faster on older phones.",
        ) {
            set(settings.copy(plainSurfaces = it))
        }

        ToggleSection("Colourful backgrounds", "Soft Spotify-style multi-colour gradients behind pages in both dark and light themes.", settings.bgGradient.isNotEmpty(),
            info = "Blends rich multi-colour ambient gradients behind full-screen pages — moody in dark mode, airy pastel in light mode.",
        ) { on ->
            set(settings.copy(bgGradient = if (on) com.torrentviewer.core.BG_GRADIENTS.first() else ""))
        }
        if (settings.bgGradient.isNotEmpty()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = EDGE).padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.torrentviewer.core.BG_GRADIENTS.forEach { preset ->
                val on = settings.bgGradient == preset
                val swatch = com.torrentviewer.core.bgGradientSwatch(preset) ?: listOf(Ink.accent, Ink.accent)
                Tap({ set(settings.copy(bgGradient = preset)) }, shape = CircleShape) {
                    Box(
                        Modifier.size(38.dp).border(2.dp, if (on) Ink.text else Color.Transparent, CircleShape).padding(4.dp)
                            .background(androidx.compose.ui.graphics.Brush.linearGradient(swatch), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Lc(
                            L.drawable.lucide_ic_check,
                            tint = if (preset == "Tropical" || preset == "Solar") Color(0xFF141414) else Color.White,
                            size = 16.dp,
                        )
                    }
                }
            }
        }

        ToggleSection("Joined cards", "Remove gaps between source and download cards so they flow together as one continuous sheet.", settings.joinedSources,
            info = "When turned on, source and download cards sit flush against each other with a thin hairline divider instead of separate floating blocks.",
        ) {
            set(settings.copy(joinedSources = it))
        }

        ToggleSection("Large episode cards", "Show full-width YouTube-style episode thumbnails with a bigger play button and action icons.", settings.largeEpisodeCards,
            info = "Switches episode rows from compact side thumbnails to large full-width 16:9 cards with bigger play, info, and sources icons.",
        ) {
            set(settings.copy(largeEpisodeCards = it))
        }

        Section(
            "Season selector",
            "Choose S01 pills or plain text (Season 1, Season 2…) with an asterisk marking the active season.",
        ) {
            PipeChoices(listOf("pills" to "Pills", "text" to "Text"), if (settings.seasonTextTabs) "text" else "pills") {
                set(settings.copy(seasonTextTabs = it == "text"))
            }
        }

        Section(
            "Button shape",
            "Choose boxy rounded corners or full pills for all buttons and season selectors.",
        ) {
            PipeChoices(listOf("boxy" to "Boxy", "pills" to "Pills"), if (settings.pillButtons) "pills" else "boxy") {
                set(settings.copy(pillButtons = it == "pills"))
            }
        }

        Section(
            "Settings bars",
            "The three vertical bars at the top of Settings: coloured or black & white.",
        ) {
            PipeChoices(listOf("colour" to "Colour", "mono" to "Mono"), if (settings.monoPipes) "mono" else "colour") {
                set(settings.copy(monoPipes = it == "mono"))
            }
        }

        Section("Button Colour", "Play, Watch and the app's other main buttons and highlights: ${settings.accent}.",
            info = "The accent colour used for Play, Watch and the app's other main buttons and highlights. Pick any of the shades shown; the " +
                "choice applies everywhere across the app and is saved for this phone.",
        ) {
            // Two rows of six: twelve in one would crowd an upright phone.
            com.torrentviewer.core.ACCENT_SHADES.chunked(6).forEachIndexed { row, shades ->
            SpreadRow(if (row > 0) Modifier.padding(top = 10.dp) else Modifier) {
                shades.forEach { (name, argb) ->
                    val on = settings.accent == name
                    Tap({ set(settings.copy(accent = name)) }, shape = CircleShape) {
                        Box(
                            Modifier.size(38.dp).border(2.dp, if (on) Ink.text else Color.Transparent, CircleShape).padding(4.dp)
                                .background(Color(argb), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Lc(L.drawable.lucide_ic_check, tint = if (com.torrentviewer.core.readsDark(argb)) Color(0xFF141414) else Color.White, size = 16.dp) }
                    }
                }
            }
            }
        }

        ToggleSection("Black and white pills", "Season tabs, filter pills and resolution rows in plain black and white, turning with the theme.", settings.monoPills,
            info = "On, the small chosen things — season tabs, filter pills, the resolution rows in a sources sheet — drop the button colour " +
                "for plain black and white, and turn with the theme: near-white on the dark pages, near-black on the light ones. Play, Watch " +
                "and the app's other main buttons keep their colour either way.",
        ) {
            set(settings.copy(monoPills = it))
        }

        ToggleSection("Show every tab", "On (default): all eight tabs in two rows. Off: single-row bar with your chosen style below.", settings.navAllTabs,
            info = "On (the default), every tab sits in the full two-row bar. Off switches to a compact single-row bar — choose Bar, Pill, Capsule, Split, or Sources below.",
        ) {
            set(settings.copy(navAllTabs = it))
        }

        if (!settings.navAllTabs) {
            val styleDesc = when (settings.navStyle) {
                "pill" -> "A floating squircle pill that hides as you scroll."
                "capsule" -> "A floating full capsule pill stretched across the bottom."
                "split" -> "Rounded capsule bar with Search in its own round button on the right."
                "split_sources" -> "Long-press the Sources bars for Settings. Search moves inside the bar; the right circle shows 3 animated Sources bars."
                else -> "Classic flat bar fixed along the bottom edge."
            }
            Section(
                "Bar style",
                styleDesc,
                info = "Bar: fixed bottom bar. Pill: floating squircle. Capsule: stretched rounded pill. Split: Search as a separate round button. Sources: Home long-press opens Settings, Search sits inside the bar, and the right circle opens Sources with 3 animated bars.",
            ) {
                PipeChoices(
                    listOf("bar" to "Bar", "pill" to "Pill", "capsule" to "Capsule", "split" to "Split", "split_sources" to "Sources"),
                    settings.navStyle,
                ) { next ->
                    set(settings.copy(navStyle = next))
                }
            }
        }
        if (settings.navStyle == "bar" && !settings.navAllTabs) ToggleSection("Tab labels", "The word under each icon in the bottom bar. Off for icons only.", settings.navLabels,
            info = "Shows the name under each icon in the fixed bottom bar. Off leaves just the icons, for a cleaner look. The floating " +
                "pill is always icons only, so this applies when the bar sits along the bottom (Floating tab bar off).",
        ) {
            set(settings.copy(navLabels = it))
        }

        // Hidden while "Show every tab" is on: the two rows have a slot for all eight, so combining would only leave an
        // empty square beside the gear (the owner caught it). The choice is kept, not cleared — it applies again as soon
        // as the bar drops to its one row of six.
        if (!settings.navAllTabs) ToggleSection("Combine YouTube & Browser", "One tab-bar slot for both; long-press it to switch between them.", settings.navCombineWeb,
            info = "On, YouTube and Browser share a single slot in the tab bar, freeing room. The slot shows whichever of the two you " +
                "last opened; press and hold it to switch to the other. Off (the default), each keeps its own slot. It applies only to the " +
                "six-tab row: with Show every tab on, both keep their own slot, since there's room for all eight.",
        ) {
            set(settings.copy(navCombineWeb = it))
        }

        if (!settings.navAllTabs && settings.navStyle == "split_sources") ToggleSection("Combine Sources & Settings", "On: Sources circle also opens Settings on long-press. Off: Sources returns to its floating pill.", settings.navCombineSourcesSettings,
            info = "On (default in the Sources bar style), Settings lives inside the right Sources circle — tap for Sources, press and hold " +
                "for Settings. Off, Settings returns to the bar, Search moves back to the right circle, and Sources returns to its floating pill.",
        ) {
            set(settings.copy(navCombineSourcesSettings = it))
        }

        Section("Tab Bar Look", "Frosted: the bar's own colour with grain. Glass: what scrolls behind shows through, blurred. Gradient: no bar — plain icons over a dark fade.",
            info = "How the tab bar's background is drawn. Frosted paints the bar in its own colour with the app's subtle grain. Glass lets " +
                "whatever scrolls behind the bar show through, blurred — this needs Android 12 or later and falls back to Frosted on older phones. " +
                "Gradient drops the bar's background altogether: the page runs to the bottom edge and the icons sit plainly over it, with a soft " +
                "black fade rising from the foot of the screen so they stay legible against whatever scrolls past.",
        ) {
            BarChoices(NavGlass.CHOICES, NavGlass.CHOICES.indexOf(NavGlass.style)) { NavGlass.choose(NavGlass.CHOICES[it]) }
        }
        Section("Active Tab", "The chosen tab in the bottom bar: ${NavActive.style}.",
            info = "How the tab you're on is marked in the bottom bar — Frosted Grey, Subtle, Accent, or Mono (pure white pill with a black " +
                "icon in dark mode, and pure black pill with a white icon in light mode). Pick the style you find easiest to read at a glance.",
        ) {
            BarChoices(NavActive.CHOICES, NavActive.CHOICES.indexOf(NavActive.style)) { NavActive.choose(NavActive.CHOICES[it]) }
        }
        Section("Active Tab Icon", "The chosen tab's icon: in the button colour, or plain white.",
            info = "Whether the icon of the tab you're on is tinted in your button colour or left plain white. A small touch that pairs with " +
                "the Active Tab style above.",
        ) {
            BarChoices(NavActive.ICONS, NavActive.ICONS.indexOf(NavActive.icon)) { NavActive.chooseIcon(NavActive.ICONS[it]) }
        }
        Section("Home hero", "The big picture at the top of Home: ${when (settings.heroStyle) { "stack" -> "Stacked"; "cover" -> "Coverflow"; else -> "Slide" }}.",
            info = "How the top of Home behaves. Slide is a carousel that moves through several titles by itself and on a swipe. Stacked shows the " +
                "same titles as a fanned deck you swipe to step through, the next card peeking below. Coverflow centres one poster with its " +
                "neighbours peeking left and right, gliding as you swipe. All three fold in your \"watch order\" franchises as journeys you can open.",
        ) {
            val styles = listOf("slide" to "Slide", "stack" to "Stacked", "cover" to "Coverflow")
            BarChoices(styles.map { it.second }, styles.indexOfFirst { it.first == settings.heroStyle }.coerceAtLeast(0)) {
                set(settings.copy(heroStyle = styles[it].first))
            }
        }
        ToggleSection("Fade header pictures", "The big pictures at the top of Home and of a title's page fade into the page; off for a clean straight line.", HeaderEdge.fade,
            info = "On, the large picture at the top of Home and of a title's page melts softly into the page below it. Off, the picture ends " +
                "on a clean straight edge. Purely a visual preference.",
        ) {
            HeaderEdge.choose(it)
        }
        ToggleSection(
            "In App badges", "Plain coloured text badges separated by pipes. Turns off Fusion badges when enabled.", settings.badgesPlain,
            info = "Shows built-in quality labels (resolution, HDR/DV, codec, audio, source) as plain coloured text separated by pipes. " +
                "Turning this on automatically disables active Fusion badge packs so only one badge style shows at a time.",
        ) { on ->
            if (on) {
                com.torrentviewer.core.FusionStore.packs.value.filter { it.enabled }.forEach {
                    com.torrentviewer.core.FusionStore.setEnabled(it.url, false)
                }
            }
            set(settings.copy(badgesPlain = on, qualityChips = on))
        }
        // Community "Fusion" badge packs (Nuvio's format): while one is on, its pre-styled pictures show on source rows
        // and In App badges turn off automatically.
        Section(
            "Fusion badge URLs",
            "Import Nuvio-style badge packs; while one is on, their pictures replace the chips above on source rows.",
            info = "Community badge packs in Nuvio's \"Fusion\" format: each is a JSON file of pre-styled picture badges " +
                "and the release-name rules that pick them. Import up to three by URL; while a pack is on, a source row " +
                "shows its matched pictures (resolution, HDR, codec, audio, source) in place of the chips above, and with " +
                "no pack imported the chips show. The pictures are code and images from whoever made the pack, so only import URLs you trust.",
        ) {
            FusionManageButton { showFusionBadges = true }
        }

        // "Genres on the home screen" is gone from here (the owner's choice); the choice already made still stands.
        // Read by the lists opened from Home (a genre's, a row's "See all"); kept app-wide, as the phone's taste.
        var noAnimation by remember { mutableStateOf(com.torrentviewer.core.Kv.global(NO_ANIMATION) == "1") }
        ToggleSection("No Animation Results", "Cartoons and anime are left out of the genre lists and every row's See all. Animation's own list still shows them.", noAnimation,
            info = "On, cartoons and anime are left out of the genre lists and every row's \"See all\", so those lists stay live-action. The " +
                "Animation genre's own list still shows them. This is kept for the whole phone, across profiles.",
        ) {
            noAnimation = it
            com.torrentviewer.core.Kv.setGlobal(NO_ANIMATION, if (it) "1" else null)
        }
        }

        if (page == "Backup") Panel {
        Section(
            "Everything",
            "Every profile, your settings, addons, CloudStream repos and plugins, YouTube sign-in, My List, history and " +
                "resume points, searches, home genres and intro marks — all in one file. Left out: your downloads (files on " +
                "this phone) and your API/debrid keys (kept in the phone's secure keystore, so re-enter those once).",
            info = "Back up writes one JSON file holding every profile, your settings, addons, CloudStream repos and plugins, YouTube " +
                "sign-in, My List, history and resume points, searches, home genres and intro marks — everything but your downloaded files " +
                "and your API/debrid keys (those live in the phone's secure keystore, so you re-enter them once after a restore). Restore " +
                "reads such a file back; reopen the app afterwards to finish applying it. Keep the file safe — it carries your sign-ins.",
        ) {
            val context = LocalContext.current
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                uri ?: return@rememberLauncherForActivityResult
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(Backup.exportAll().toByteArray()) } }
                    .onSuccess { watch.notes.tryEmit("Backup saved") }
                    .onFailure { watch.notes.tryEmit("Couldn't write the backup: ${it.message}") }
            }
            val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri ?: return@rememberLauncherForActivityResult
                runCatching {
                    // A full backup is still well under a megabyte; cap the read so a wrong pick can't fill memory.
                    val text = context.contentResolver.openInputStream(uri)?.use { String(it.readNBytesCompat(8 shl 20)) } ?: error("Couldn't read that file")
                    val n = Backup.restore(text)
                    // These stores live in the phone app, not in core, so reload them here too; the rest reloaded in restore().
                    runCatching { com.torrentviewer.mobile.cs.CsStore.load() }
                    runCatching { Tube.load() }
                    n
                }.onSuccess { watch.notes.tryEmit("Restored $it parts — reopen the app to finish applying") }
                    .onFailure { watch.notes.tryEmit(it.message ?: "Couldn't restore that backup") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Button("Back up", { save.launch("watchhub-backup-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.json") }, Modifier.weight(1f), icon = R.drawable.ic_download)
                Button("Restore", { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, Modifier.weight(1f), icon = L.drawable.lucide_ic_history)
            }
        }
        }
    }
    }

    // The Fusion badge URLs import sheet (Appearance → Fusion badge URLs), over the whole screen as every other sheet.
    if (showFusionBadges) FusionBadgesSheet(watch) { showFusionBadges = false }

    // The ⓘ next to any setting: its full explanation, up from the bottom as every other sheet.
    info?.let { (t, b) ->
        BottomSheet(t, onDismiss = { info = null }) {
            Text(
                b,
                Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp).navigationBarsPadding(),
                style = Type.body.copy(color = Ink.muted, lineHeight = 22.sp),
            )
        }
    }

    picking?.let { which ->
        val audio = which == "audio"
        Sheet(
            title = if (audio) "Audio language" else "Subtitle language",
            options = listOf(Option("", if (audio) "The file's default" else "Off")) + LANGS.map { Option(it.code, it.name) },
            selected = if (audio) settings.audioLang else settings.subLang,
            onPick = {
                set(if (audio) settings.copy(audioLang = it) else settings.copy(subLang = it))
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** InputStream.readNBytes is API 33; a cap keeps a wrong pick from filling memory. */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Copy, answered as My List is: a green disc springs in behind a tick that pops, then it is copy again. */
@Composable
private fun CopyButton(onCopy: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    val disc by androidx.compose.animation.core.animateFloatAsState(
        if (copied) 1f else 0f,
        if (copied) androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 420f) else androidx.compose.animation.core.tween(180),
        label = "disc",
    )
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        pop.animateTo(1f, androidx.compose.animation.core.keyframes { durationMillis = 360; 0.72f at 100; 1.15f at 230; 1f at 360 })
        delay(1500)
        copied = false
    }
    Tap({
        onCopy()
        copied = true
    }, shape = CircleShape) {
        Box(Modifier.padding(8.dp).size(28.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(28.dp).graphicsLayer {
                    scaleX = disc
                    scaleY = disc
                    alpha = disc.coerceIn(0f, 1f)
                }.clip(CircleShape).background(Ink.good),
            )
            Lc(
                if (copied) L.drawable.lucide_ic_check else L.drawable.lucide_ic_copy,
                Modifier.graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                },
                tint = androidx.compose.ui.graphics.lerp(Ink.muted, Color.White, disc.coerceIn(0f, 1f)),
                size = 18.dp,
            )
        }
    }
}

/** The Library's Stremio card was put off with "Not now"; Settings still offers it. */
private const val STREMIO_LATER = "stremio:later"

/**
 * Sign in to Stremio by its link code, as on the TV — but a phone has a browser, so Sign in opens
 * link.stremio.com with the code in it, where the viewer signs in and approves; no password comes
 * here. This notices the approval when the viewer comes back, then brings the account's addons.
 * [onLater] makes it the Library's card, with a Not now; without it, a Settings section.
 */
@Composable
fun StremioSection(me: Profile, onLater: (() -> Unit)? = null) {
    val live by Stremio.connected.collectAsState()
    /** Bumped by connect and disconnect: a profile not being watched has no flow to say so. */
    var changed by remember { mutableStateOf(0) }
    val connected = remember(me.id, live, changed) { Stremio.isConnected(me.id) }
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current

    /** For typing it on another device. Android 13+ says "Copied" itself. */
    fun copy(text: String) {
        context.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("Stremio code", text))
        if (android.os.Build.VERSION.SDK_INT < 33) note = "Code copied"
    }

    fun connect() {
        note = null
        job?.cancel()
        job = scope.launch {
            try {
                val c = Stremio.start()
                code = c
                // Straight to Stremio with the code filled in; the code stays here for another device.
                runCatching { browser.openUri(c.uriComplete) }
                if (Stremio.await(c, me.id)) changed++ else note = "That code ran out — sign in again for a new one."
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) note = e.message ?: "Couldn't reach Stremio."
            } finally {
                code = null
            }
        }
    }

    val email by Stremio.email.collectAsState()
    val hint = when {
        connected -> "Signed in${email?.takeIf { me.id == Stremio.profileId }?.let { " as $it" }.orEmpty()} — your Stremio library and where you stopped are here, My List is your library there, and what you finish is marked watched."
        me.isGuest -> "Your Stremio library, Continue Watching and addons here. As Guest it's forgotten when the app closes."
        else -> "Your Stremio library, Continue Watching and addons here, kept in step both ways. Sign in on Stremio's own page — your password never comes to WatchHub."
    }
    val body: @Composable () -> Unit = {
        val c = code
        if (c != null) {
            Text(
                "Sign in and approve on the page that opened. Or open ${c.uriComplete.removePrefix("https://")} on another device.",
                style = Type.meta.copy(color = Ink.faint),
            )
            // The code and its copy on a line of their own: beside Open Stremio, a narrow card cut both.
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.userCode, style = Type.display, maxLines = 1)
                CopyButton { copy(c.userCode) }
            }
        }
        when {
            // Stacked: side by side, a narrow card cut "Sign out" to "Sign …".
            connected -> Column {
                Button("Import addons", {
                    note = "Bringing your addons…"
                    scope.launch {
                        note = runCatching { Stremio.importAddons() }.fold(
                            { if (it == 0) "Every addon is here already" else "Added $it addon${if (it == 1) "" else "s"} — see the Addons tab" },
                            { it.message ?: "Couldn't reach Stremio" },
                        )
                    }
                }, Modifier.fillMaxWidth(), icon = L.drawable.lucide_ic_puzzle, primary = true)
                // The other way: the account's list made this phone's, for every device that signs in after.
                Button("Send my addons to Stremio", {
                    note = "Sending your addons…"
                    scope.launch {
                        note = runCatching { Stremio.pushAddons() }.fold(
                            { "Your Stremio account now has this phone's $it addon${if (it == 1) "" else "s"}" },
                            { it.message ?: "Couldn't reach Stremio" },
                        )
                    }
                }, Modifier.padding(top = 10.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_upload)
                Button("Sign out", {
                    Stremio.disconnect(me.id)
                    changed++
                }, Modifier.padding(top = 10.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_link)
            }
            // The buttons share the card's width.
            c != null -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button("Open Stremio", { runCatching { browser.openUri(c.uriComplete) } }, Modifier.weight(1f), icon = L.drawable.lucide_ic_link, primary = true)
                Button("Cancel", { job?.cancel() }, Modifier.weight(1f))
            }
            else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The card's heading already says Stremio, and a dialog is narrow: "Not now" was cut to "Not …".
                Button(if (onLater != null) "Sign in" else "Sign in to Stremio", ::connect, Modifier.weight(1f), icon = L.drawable.lucide_ic_link, primary = true, tall = true)
                onLater?.let { Button("Not now", it, Modifier.weight(1f)) }
            }
        }
        note?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint)) }
    }
    if (onLater == null) Section("Stremio account", hint, content = body)
    else Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).background(Ink.surface, RoundedCornerShape(8.dp)).padding(CARD)) {
        Text("Bring your Stremio library", style = Type.title.copy(fontWeight = FontWeight.Bold))
        Text(hint, Modifier.padding(top = 4.dp, bottom = 6.dp), style = Type.meta.copy(color = Ink.faint))
        body()
    }
}

/* --------------------------------------------------------------- addons */

/**
 * The Addons tab: where everything played comes from. Add one by its link (or an addon site's
 * Install button, which opens here), then switch, order or remove each. Order is the order asked.
 */
@Composable
fun AddonsScreen(watch: Watch, onBack: (() -> Unit)? = null) {
    val addons by Addons.list.collectAsState()
    val nuvioRepos by com.torrentviewer.mobile.nuvio.NuvioPlugins.repos.collectAsState()
    var link by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun add() {
        if (adding) return
        if (link.isEmpty()) {
            watch.notes.tryEmit("Paste an addon link first")
            return
        }
        adding = true
        scope.launch {
            runCatching { "Added ${Addons.add(link).name}" }
                .recoverCatching {
                    val repo = com.torrentviewer.mobile.nuvio.NuvioPlugins.addRepo(link)
                    "Added ${repo.name} (${repo.scrapers.size} Nuvio plugins)"
                }
                .onSuccess { link = ""; watch.notes.tryEmit(it) }
                .onFailure { watch.notes.tryEmit(it.message ?: "Couldn't add that addon") }
            adding = false
        }
    }
    // Stremio addons, or CloudStream plugins: two kinds of source, one tab.
    var plugins by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .horizontalTabSwipe(
                key = plugins,
                onSwipeLeft = { if (!plugins) plugins = true },
                onSwipeRight = { if (plugins) plugins = false },
            )
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = EDGE)
            .padding(bottom = NAV_CLEARANCE),
    ) {
        // Reached from Settings now: a back arrow to return there (as a tab, on wide screens, it keeps the plain title).
        if (onBack != null) BackTitle("Addons", onBack, Modifier.statusBarsPadding().padding(top = 18.dp, bottom = 10.dp)) else Heading("Addons")
        // End to end: each the page's margin from its edge, the space between them.
        // On an upright phone the two share the width, half each (as Search's Titles / Streams); elsewhere side by side.
        val half = isPortraitPhone()
        Row(if (half) Modifier.fillMaxWidth().padding(bottom = 16.dp) else Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("Stremio/Nuvio", !plugins, onClick = { plugins = false }, if (half) Modifier.weight(1f) else Modifier, tall = true)
            Chip("CloudStream", plugins, onClick = { plugins = true }, if (half) Modifier.weight(1f) else Modifier, tall = true)
        }
        if (plugins) {
            PluginsSection(watch)
            return@Column
        }
        Text(
            "Streams, subtitles and extra catalogues come from addons — public ones, your debrid service's, or your own media server's. WatchHub comes with none.",
            Modifier.padding(bottom = 18.dp), style = Type.meta.copy(color = Ink.faint),
        )
        Group("Add an Addon/Plugin") {
            Column(Modifier.padding(bottom = 18.dp)) {
                Field(link, { link = it.trim() }, "https://…/manifest.json", Modifier.fillMaxWidth(), onSubmit = ::add, leading = L.drawable.lucide_ic_link)
                Button(if (adding) "Adding…" else "Add addon", ::add, Modifier.padding(top = 10.dp).fillMaxWidth(), icon = L.drawable.lucide_ic_plus, primary = true, tall = true)
                Text(
                    "Or tap Install on an addon's site and pick WatchHub.",
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        if (addons.isEmpty() && nuvioRepos.isEmpty()) {
            Text("No addons yet", Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.faint))
            EmptyNote("Add one to find streams for every film and episode. Without any, only links you paste in Search will play.")
            return@Column
        }
        // Installed Addons vs Plugins text tabs with underlines and accent asterisk on active.
        var showNuvio by rememberSaveable { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf("") }
        var type by rememberSaveable { mutableStateOf<String?>(null) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 44.dp).padding(top = 6.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("Addons" to false, "Plugins" to true).forEach { (label, isNuvio) ->
                val active = showNuvio == isNuvio
                Row(
                    Modifier.clickable { showNuvio = isNuvio },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Lc(
                        L.drawable.lucide_ic_asterisk,
                        Modifier.offset(x = 3.dp),
                        tint = if (active) Ink.accent else Ink.faint,
                        size = 25.dp,
                    )
                    Column(
                        Modifier.width(IntrinsicSize.Max),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            label,
                            style = Type.title.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) Ink.accent else Ink.faint,
                            ),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.5.dp)
                                .background(if (active) Ink.accent else Ink.faint.copy(alpha = 0.35f)),
                        )
                    }
                }
            }
        }
        Field(
            query, { query = it },
            if (showNuvio) "Search installed plugins" else "Search installed addons",
            Modifier.fillMaxWidth(), leading = L.drawable.lucide_ic_search,
            trailing = { if (query.isNotEmpty()) Tap({ query = "" }, shape = CircleShape) { Lc(L.drawable.lucide_ic_x, Modifier.padding(4.dp), tint = Ink.muted, size = 24.dp) } },
        )
        if (!showNuvio) {
            val types = addons.flatMap { a -> a.resources.flatMap { it.types } + a.catalogs.map { it.type } }.distinct()
            Row(Modifier.padding(top = 12.dp, bottom = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("All · ${addons.size}", type == null, onClick = { type = null })
                types.forEach { t -> Chip(com.torrentviewer.core.typeLabel(t), type == t, onClick = { type = t }) }
            }
            val shown = addons.filter { a ->
                (query.isBlank() || a.name.contains(query.trim(), ignoreCase = true)) &&
                    (type == null || a.resources.any { type in it.types } || a.catalogs.any { it.type == type })
            }
            if (shown.isEmpty()) EmptyNote(if (addons.isEmpty()) "No addons installed yet." else "No installed addon matches.")
            shown.forEach { a ->
                val at = addons.indexOf(a)
                AddonCard(a, first = at == 0, last = at == addons.lastIndex, onRemoved = { watch.notes.tryEmit("Uninstalled ${a.name}") })
            }
        } else {
            Spacer(Modifier.height(14.dp))
            val matchingRepos = nuvioRepos.filter { r ->
                query.isBlank() || r.name.contains(query.trim(), ignoreCase = true)
            }
            if (matchingRepos.isEmpty()) EmptyNote(if (nuvioRepos.isEmpty()) "No plugins installed yet." else "No installed plugin matches.")
            matchingRepos.forEach { repo ->
                val count = repo.scrapers.size
                val host = runCatching { java.net.URI(repo.url).host.orEmpty() }.getOrDefault(repo.url)
                Column(
                    Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).frosted(RoundedCornerShape(9.dp)).padding(CARD),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(Ink.text.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Lc(L.drawable.lucide_ic_puzzle, tint = Ink.muted, size = 24.dp)
                        }
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    repo.name,
                                    Modifier.weight(1f, fill = false),
                                    style = Type.title.copy(fontWeight = FontWeight.Bold, color = if (repo.on) Ink.text else Ink.faint),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text("v${repo.version}", Modifier.padding(start = 8.dp), style = Type.meta.copy(color = Ink.faint))
                            }
                            Text(
                                "$count ${if (count == 1) "plugin" else "plugins"}",
                                Modifier.padding(top = 2.dp),
                                style = Type.meta.copy(color = Ink.faint),
                            )
                        }
                    }
                    if (host.isNotBlank()) {
                        Text(host, Modifier.padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        LabeledToggle("Installed", true, { on ->
                            if (!on) {
                                com.torrentviewer.mobile.nuvio.NuvioPlugins.removeRepo(repo.url)
                                watch.notes.tryEmit("Removed ${repo.name}")
                            }
                        })
                        Spacer(Modifier.weight(1f))
                        LabeledToggle("On", repo.on, { on ->
                            com.torrentviewer.mobile.nuvio.NuvioPlugins.toggleRepo(repo.url, on)
                        })
                    }
                }
            }
        }
    }
}

/**
 * One addon, as Stremio lists it: logo, name with a tick while it is on, the types it serves and its
 * version, what it says it does, then Uninstall — with its switch and place in the order beside it.
 */
@Composable
private fun AddonCard(a: com.torrentviewer.core.Addon, first: Boolean, last: Boolean, onRemoved: () -> Unit) {
    val m = remember(a.manifest) { runCatching { org.json.JSONObject(a.manifest) }.getOrNull() }
    val types = remember(a) { (a.resources.flatMap { it.types } + a.catalogs.map { it.type }).distinct().joinToString(", ") { com.torrentviewer.core.typeLabel(it) } }
    Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).frosted(RoundedCornerShape(9.dp)).padding(CARD)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(Ink.text.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                Lc(L.drawable.lucide_ic_puzzle, tint = Ink.muted, size = 24.dp)
                m?.optString("logo")?.takeIf { it.startsWith("http") }?.let { Artwork(it, a.name, Modifier.fillMaxSize(), fill = false) }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name, Modifier.weight(1f, fill = false), style = Type.title.copy(fontWeight = FontWeight.Bold, color = if (a.on) Ink.text else Ink.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (a.on) Lc(L.drawable.lucide_ic_circle_check, Modifier.padding(start = 8.dp), tint = Ink.muted, size = 16.dp)
                }
                Text(types.ifEmpty { a.offers }, Modifier.padding(top = 2.dp), style = Type.meta.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            m?.optString("version")?.takeIf { it.isNotBlank() }?.let {
                Text("v$it", Modifier.padding(start = 8.dp, top = 2.dp), style = Type.label.copy(fontWeight = FontWeight.SemiBold, color = Ink.muted))
            }
        }
        m?.optString("description")?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.padding(top = 14.dp), style = Type.body.copy(color = Ink.muted), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        // The host only: the rest of the link can be the viewer's own key.
        Text(a.host, Modifier.padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            // Switches (the owner's choice): installed — off uninstalls it — and on or paused.
            LabeledToggle("Installed", true, { on -> if (!on) { Addons.remove(a.url); onRemoved() } })
            Spacer(Modifier.weight(1f))
            LabeledToggle("On", a.on, { Addons.toggle(a.url) })
            if (!first) Tap({ Addons.move(a.url, -1) }, shape = CircleShape) { Lc(L.drawable.lucide_ic_chevron_up, Modifier.padding(8.dp), tint = Ink.muted, size = 22.dp) }
            if (!last) Tap({ Addons.move(a.url, 1) }, shape = CircleShape) { Lc(L.drawable.lucide_ic_chevron_down, Modifier.padding(8.dp), tint = Ink.muted, size = 22.dp) }
        }
    }
}

/** A heading and a card holding the settings that belong together. */
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(title, Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp), style = Type.overline.copy(color = Ink.faint))
    Panel(content)
}

/** The card itself. */
@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = 22.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).frosted(RoundedCornerShape(9.dp)).padding(start = CARD, end = CARD, top = CARD + 2.dp)) { content() }
}

/** One line of the settings list; [words] are what else it answers to in the search. */
private class Entry(@androidx.annotation.DrawableRes val icon: Int, val title: String, val hint: String, val words: String = "", val tint: Color? = null, val onClick: () -> Unit) {
    fun matches(query: String) = listOf(title, hint, words).any { it.contains(query, ignoreCase = true) }
}

/** The settings as cards of rows; searching runs them together into one card of what matches. */
@Composable
private fun SettingsList(groups: List<List<Entry>>, query: String) {
    val q = query.trim()
    val shown = if (q.isEmpty()) groups else listOf(groups.flatten().filter { it.matches(q) }).filter { it.isNotEmpty() }
    if (shown.isEmpty()) EmptyNote("No settings match", Modifier.padding(start = 4.dp, bottom = 12.dp))
    shown.forEach { group ->
        Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).frosted(RoundedCornerShape(12.dp)).padding(vertical = 4.dp)) {
            group.forEach { e ->
                Tap(e.onClick, Modifier.fillMaxWidth(), RoundedCornerShape(8.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(Ink.text.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Lc(e.icon, tint = e.tint ?: Ink.text, size = 18.dp)
                        }
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(e.title, style = Type.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.hint, style = Type.meta.copy(color = Ink.faint), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A tracking account: its logo, and Connect, which opens its own page with the code filled in. */
@Composable
private fun TrackerSection(t: com.torrentviewer.core.Tracker) {
    val connected by t.connected.collectAsState()
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val browser = androidx.compose.ui.platform.LocalUriHandler.current

    fun connect() {
        note = null
        job?.cancel()
        job = scope.launch {
            try {
                val c = t.start()
                code = c
                runCatching { browser.openUri(c.uriComplete) }
                if (!t.await(c)) note = "That didn't go through — connect again for a new code."
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) note = e.message ?: "Couldn't reach ${t.name}."
            } finally {
                code = null
            }
        }
    }

    Column(Modifier.padding(bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // By its domain, from Google's favicon service, as the review sites are.
            Artwork(
                "https://www.google.com/s2/favicons?sz=64&domain=${t.site}", t.name,
                Modifier.size(38.dp).clip(RoundedCornerShape(6.dp)), scale = androidx.compose.ui.layout.ContentScale.Fit, fill = false,
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.name, style = Type.body.copy(fontWeight = FontWeight.SemiBold))
                Text(
                    when {
                        !t.available -> "Not set up in this build"
                        connected -> "Connected"
                        code != null -> "Waiting for your approval…"
                        else -> "Not connected"
                    },
                    style = Type.meta.copy(color = if (connected) Ink.good else Ink.faint),
                )
            }
            when {
                !t.available -> Unit
                connected -> Button("Disconnect", { t.disconnect() }, compact = true)
                code != null -> Button("Cancel", { job?.cancel() }, compact = true)
                else -> Button("Connect", ::connect, primary = true, compact = true)
            }
        }
        code?.let { c ->
            Tap({ runCatching { browser.openUri(c.uriComplete) } }, Modifier.padding(top = 8.dp)) {
                Text("Approve on the page that opened, or open it again. Code ${c.userCode}", style = Type.meta.copy(color = Ink.faint))
            }
        }
        note?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.meta.copy(color = Ink.faint)) }
    }
}

/** Opens the full-explanation sheet for a setting; set up once by [SettingsScreen], read by every [InfoDot]. */
private val LocalSettingInfo = androidx.compose.runtime.staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

/** A small ⓘ beside a setting's name: tapped, it opens a sheet explaining what the setting does in full (the owner's ask). */
@Composable
private fun InfoDot(title: String, info: String) {
    val open = LocalSettingInfo.current
    Tap({ open(title, info) }, Modifier.semantics { contentDescription = "About $title" }, CircleShape) {
        Lc(L.drawable.lucide_ic_info, Modifier.padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp), tint = Ink.faint, size = 17.dp)
    }
}

/** A setting's bold title with an ⓘ when [info] is given, so the short excerpt stays and the full story is a tap away. */
@Composable
private fun SettingTitle(name: String, info: String? = null, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = Type.title.copy(fontWeight = FontWeight.Bold))
        if (info != null) InfoDot(name, info)
    }
}

/**
 * A setting that reads title-first (the owner's ask): the bold title and its control share the top row, the description
 * close below. For settings whose description would otherwise sit above the title and read as the one before it.
 */
@Composable
private fun SettingBody(title: String, hint: String, info: String? = null, control: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingTitle(title, info, Modifier.weight(1f))
            control()
        }
        Text(hint, Modifier.padding(top = 4.dp), style = Type.meta.copy(color = Ink.faint))
    }
}

/** A small over-line header (for sub-sections inside a page) with an optional ⓘ. */
@Composable
private fun OverlineTitle(name: String, info: String? = null, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = Type.overline.copy(color = Ink.faint))
        if (info != null) InfoDot(name, info)
    }
}

/** A single row of pills that scrolls sideways when they don't fit, instead of wrapping onto more rows (the owner's ask). */
@Composable
private fun PillRow(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** One preference: its name (and an optional ⓘ), then a chip per value, the chosen one lit. */
@Composable
private fun PrefRow(name: String, options: List<Pair<String, String>>, chosen: String, info: String? = null, onPick: (String) -> Unit) {
    // Pipe-separated words, like every other chooser in Settings (the owner's ask: no pills anywhere).
    SettingTitle(name, info, Modifier.padding(bottom = 4.dp))
    Box(Modifier.padding(bottom = 20.dp)) { PipeChoices(options, chosen, onPick) }
}

/**
 * The streaming and download filters shown as plain words split by thin pipes instead of pills (the owner's ask):
 * `720p | 480p | 360p`, the chosen word lit in the accent colour. Packed from the left and scrolling sideways.
 */
@Composable
private fun PipeChoices(options: List<Pair<String, String>>, chosen: String, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, (value, label) ->
            if (i > 0) Text("|", Modifier.padding(horizontal = 12.dp), style = Type.label.copy(color = Ink.faint))
            val on = chosen == value
            Text(
                label,
                Modifier.clip(RoundedCornerShape(6.dp)).clickable { onPick(value) }.padding(vertical = 6.dp, horizontal = 2.dp),
                style = Type.label.copy(color = if (on) Ink.accent else Ink.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
                maxLines = 1, softWrap = false,
            )
        }
    }
}

/** A filter row as pipe-split words: its name (and an optional ⓘ), then [PipeChoices]. A drop-in for [PrefRow] where pills aren't wanted. */
@Composable
private fun PipeRow(name: String, options: List<Pair<String, String>>, chosen: String, info: String? = null, onPick: (String) -> Unit) {
    SettingTitle(name, info, Modifier.padding(bottom = 4.dp))
    Box(Modifier.padding(bottom = 20.dp)) { PipeChoices(options, chosen, onPick) }
}

/** An on/off setting: its name and what it does on the left (with an optional ⓘ), the switch on the right. */
@Composable
private fun ToggleSection(title: String, hint: String, checked: Boolean, info: String? = null, bottomGap: androidx.compose.ui.unit.Dp = 22.dp, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = bottomGap), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            SettingTitle(title, info)
            Text(hint, Modifier.padding(top = 4.dp), style = Type.meta.copy(color = Ink.faint))
        }
        Toggle(checked, onChange)
    }
}

@Composable
private fun Section(title: String, hint: String, info: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = 22.dp)) {
        SettingTitle(title, info)
        Text(hint, Modifier.padding(top = 4.dp, bottom = 6.dp), style = Type.meta.copy(color = Ink.faint))
        content()
    }
}

/* ------------------------------------------------------------- profiles */

private sealed interface ProfilesMode {
    data object Pick : ProfilesMode
    data object Manage : ProfilesMode
    data class Edit(val profile: Profile?) : ProfilesMode
    data class Pin(val profile: Profile) : ProfilesMode
}

/** Who's watching — asked only when the phone can't tell: several profiles, or a locked one. */
@Composable
fun ProfilesScreen(profiles: List<Profile>, onPick: (Profile) -> Unit, onCancel: (() -> Unit)?, onRemoved: (Profile) -> Unit) {
    var mode by remember { mutableStateOf<ProfilesMode>(if (profiles.isEmpty()) ProfilesMode.Edit(null) else ProfilesMode.Pick) }
    BackHandler(mode != ProfilesMode.Pick || onCancel != null) {
        when {
            mode != ProfilesMode.Pick && profiles.isNotEmpty() -> mode = ProfilesMode.Pick
            onCancel != null -> onCancel()
        }
    }
    // The editor scrolls its own form so Save stays on screen; the rest scroll whole.
    val scroll = if (mode is ProfilesMode.Edit) Modifier else Modifier.verticalScroll(rememberScrollState())
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().then(scroll).padding(horizontal = EDGE, vertical = 24.dp), contentAlignment = Alignment.Center) {
        when (val m = mode) {
            ProfilesMode.Pick, ProfilesMode.Manage -> Picker(
                profiles, m == ProfilesMode.Manage, onCancel,
                open = { p ->
                    when {
                        m == ProfilesMode.Manage -> mode = ProfilesMode.Edit(p)
                        p.pin != null -> mode = ProfilesMode.Pin(p)
                        else -> onPick(p)
                    }
                },
                onAdd = { mode = ProfilesMode.Edit(null) },
                onManage = { mode = if (m == ProfilesMode.Manage) ProfilesMode.Pick else ProfilesMode.Manage },
                onGuest = { onPick(GUEST) },
            )
            is ProfilesMode.Edit -> Editor(
                m.profile,
                canCancel = profiles.isNotEmpty() || onCancel != null,
                onSave = { name, icon, colour, kids ->
                    if (m.profile == null) onPick(Profiles.add(name, icon, colour, kids))
                    else {
                        Profiles.edit(m.profile.id, name, icon, colour, kids)
                        mode = ProfilesMode.Pick
                    }
                },
                onDelete = {
                    m.profile?.let {
                        Profiles.remove(it.id)
                        onRemoved(it)
                    }
                    mode = ProfilesMode.Pick
                },
                onCancel = { if (profiles.isEmpty()) onCancel?.invoke() else mode = ProfilesMode.Pick },
            )
            is ProfilesMode.Pin -> PinPad(m.profile, onOk = { onPick(m.profile) }, onBack = { mode = ProfilesMode.Pick })
        }
    }
}

@Composable
private fun Picker(
    profiles: List<Profile>,
    managing: Boolean,
    onCancel: (() -> Unit)?,
    open: (Profile) -> Unit,
    onAdd: () -> Unit,
    onManage: () -> Unit,
    onGuest: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (managing) "Manage profiles" else "Who's watching?", style = Type.display, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        FlowRow(Modifier.widthIn(max = 520.dp), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            profiles.forEach { p ->
                Tile(p.name, { open(p) }) {
                    Avatar(p, 96.dp)
                    if (managing || p.pin != null) Badge(if (managing) L.drawable.lucide_ic_pencil else L.drawable.lucide_ic_lock)
                }
            }
            if (!managing) Tile("Guest", onGuest) { Avatar(GUEST, 96.dp) }
            if (!managing && profiles.size < 6) Tile("Add profile", onAdd) {
                Box(Modifier.size(96.dp).background(Ink.surface, CircleShape), contentAlignment = Alignment.Center) { Lc(L.drawable.lucide_ic_plus, tint = Ink.muted, size = 36.dp) }
            }
        }
        Spacer(Modifier.height(36.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profiles.isNotEmpty()) Button(if (managing) "Done" else "Manage", onManage, Modifier.width(210.dp), icon = if (managing) L.drawable.lucide_ic_check else L.drawable.lucide_ic_user_round, faint = true, iconSize = 28.dp, textSize = 17.sp, tall = true)
            if (onCancel != null && !managing) Button("Back", onCancel)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Badge(icon: Int) {
    // In the middle of the round avatar (the owner's choice): at a corner, the circle cut it off.
    Box(Modifier.align(Alignment.Center).size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
        Lc(icon, tint = Color.White, size = 18.dp)
    }
}

@Composable
private fun Tile(name: String, onClick: () -> Unit, face: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(100.dp)) {
        Tap(onClick, shape = CircleShape) { Box { face() } }
        Text(name, Modifier.padding(top = 10.dp), style = Type.label.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Editor(profile: Profile?, canCancel: Boolean, onSave: (String, String, String, Boolean) -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(profile?.name.orEmpty()) }
    var icon by remember { mutableStateOf(profile?.let { it.icon ?: Avatars.of(it).id } ?: EMOJI_ICONS[0]) }
    var colour by remember { mutableStateOf(profile?.colour ?: COLOURS[0]) }
    var kids by remember { mutableStateOf(profile?.kids ?: false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    /** The address being typed; null while that box is closed. */
    var link by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun usePicture(data: Any) {
        failed = false
        loading = true
        scope.launch {
            val saved = savedPicture(context, data)
            loading = false
            if (saved != null) {
                icon = saved
                link = null
            } else failed = true
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::usePicture) }
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(Profile("preview", name.ifBlank { "?" }, colour, icon), 110.dp)
            Text(if (profile == null) "Add a profile" else "Edit profile", Modifier.padding(top = 18.dp), style = Type.display)
            Text(if (profile == null) "Its own library, My List and resume points." else "Change the name, the face or the colour.", Modifier.padding(top = 4.dp, bottom = 18.dp), style = Type.meta, textAlign = TextAlign.Center)
            Field(name, { name = it.take(20) }, "Name", Modifier.fillMaxWidth())
            Text("ICON", Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp), style = Type.overline)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EMOJI_ICONS.forEach { a ->
                    Tap({ icon = a }, Modifier.size(54.dp), RoundedCornerShape(8.dp)) {
                        Box {
                            AvatarImage(a, colorOf(colour), 54.dp)
                            if (a == icon) Box(Modifier.matchParentSize().border(3.dp, Ink.accent, RoundedCornerShape(8.dp)))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("From phone", { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, icon = L.drawable.lucide_ic_image, compact = true)
                Button("From URL", { link = if (link == null) "" else null }, icon = L.drawable.lucide_ic_link, compact = true)
            }
            link?.let { typed ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(typed, { link = it }, "Link to an image", Modifier.weight(1f), onSubmit = { usePicture(typed.trim()) })
                    Button(if (loading) "Loading" else "Use", { if (!loading) usePicture(typed.trim()) }, primary = true, compact = true)
                }
            }
            if (failed) Text("Couldn't load that picture.", Modifier.fillMaxWidth().padding(top = 8.dp), style = Type.meta.copy(color = Ink.danger))
            Text("COLOUR", Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp), style = Type.overline)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                COLOURS.forEach { c ->
                    Tap({ colour = c }, Modifier.size(40.dp), CircleShape) {
                        Box(Modifier.background(colorOf(c)), contentAlignment = Alignment.Center) { if (c == colour) Lc(L.drawable.lucide_ic_check, tint = Color.White, size = 18.dp) }
                    }
                }
            }
            Text("KIDS", Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp), style = Type.overline)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Kids profile", kids, onClick = { kids = true }, icon = if (kids) L.drawable.lucide_ic_check else null)
                Chip("Everything", !kids, onClick = { kids = false })
            }
            Text(
                if (kids) "Family films and series only. No addons, stream search or links from other apps — give your own profile a PIN so it stays that way."
                else "Every title, addons and stream search included.",
                Modifier.fillMaxWidth().padding(top = 8.dp),
                style = Type.meta.copy(color = Ink.faint),
            )
            // A profile not saved yet has no id to keep a connection under.
            if (profile != null && Stremio.available) Box(Modifier.fillMaxWidth().padding(top = 24.dp)) { StremioSection(profile) }
        }
        // Save, Cancel and Delete on one row (the owner's choice); the delete is just the bin and "Profile" — no "Delete"
        // word, the bin says it.
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Save", { onSave(name, icon, colour, kids) }, Modifier.weight(1f), icon = L.drawable.lucide_ic_check, primary = true, compact = true)
            if (canCancel) Button("Cancel", onCancel, Modifier.weight(1f), compact = true)
            if (profile != null) Button("Profile", onDelete, Modifier.weight(1f), icon = L.drawable.lucide_ic_trash_2, compact = true)
        }
    }
}

/**
 * A locked profile's PIN, and nothing else on the page (the owner's choice): the phone's back returns to Who's
 * watching, where Guest opens without one.
 */
@Composable
private fun PinPad(profile: Profile, onOk: () -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    // Focused as it opens, so the green cursor blinks between the stars and the keypad comes up at once.
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { repeat(6) { kotlinx.coroutines.delay(70); runCatching { focus.requestFocus() } } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar(profile, 96.dp)
        Text(profile.name, Modifier.padding(top = 14.dp), style = Type.display)
        Text(if (wrong) "That's not the PIN. Try again." else "Enter your PIN to open this profile.", Modifier.padding(top = 6.dp, bottom = 20.dp), style = Type.body.copy(color = if (wrong) Ink.danger else Ink.muted), textAlign = TextAlign.Center)
        Field(pin, { v ->
            val digits = v.filter(Char::isDigit).take(4)
            pin = digits
            wrong = false
            // Opens on the fourth digit — nobody wants to reach for OK after a PIN.
            if (digits.length == 4) {
                if (digits == profile.pin) onOk() else {
                    wrong = true
                    pin = ""
                }
            }
        }, "* * * *", Modifier.width(220.dp), secret = true, digits = true, bare = true, focus = focus)
    }
}

/**
 * The ↑ ↓ pair that moves one row of a list a place at a time (Settings → Home: an addon among the addons, a
 * catalogue among its addon's). An arrow with nowhere to go is drawn faint and does nothing, rather than vanishing —
 * the rows then keep the same shape down the list.
 */
@Composable
private fun MoveArrows(canUp: Boolean, canDown: Boolean, onUp: () -> Unit, onDown: () -> Unit) {
    Tap({ if (canUp) onUp() }, shape = CircleShape) {
        Lc(L.drawable.lucide_ic_chevron_up, Modifier.padding(6.dp), tint = if (canUp) Ink.text else Ink.faint.copy(alpha = 0.35f), size = 22.dp)
    }
    Tap({ if (canDown) onDown() }, shape = CircleShape) {
        Lc(L.drawable.lucide_ic_chevron_down, Modifier.padding(6.dp), tint = if (canDown) Ink.text else Ink.faint.copy(alpha = 0.35f), size = 22.dp)
    }
}
