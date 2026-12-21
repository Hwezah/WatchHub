package com.torrentviewer.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as L
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.History
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Meta
import com.torrentviewer.core.ProgressLine
import com.torrentviewer.core.SavedStore
import com.torrentviewer.core.SettingsStore
import com.torrentviewer.core.Stremio
import com.torrentviewer.core.Title
import com.torrentviewer.core.TitleMark
import com.torrentviewer.core.Type
import com.torrentviewer.core.WatchOrder
import com.torrentviewer.core.WatchOrders
import com.torrentviewer.core.WatchedEverywhere
import com.torrentviewer.core.homeOrders
import com.torrentviewer.core.nextUp
import com.torrentviewer.core.orderLine
import com.torrentviewer.core.rankOrders
import com.torrentviewer.core.runtimeLabel
import com.torrentviewer.core.totalRuntime
import com.torrentviewer.core.watchedFilms
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val CARD_SHAPE = RoundedCornerShape(9.dp)
private val POSTER_SHAPE = RoundedCornerShape(4.dp)

/** Everything seen so far, here or on a connected account. */
@Composable
private fun seenFilms(): Set<String> {
    val history by History.items.collectAsState()
    val library by WatchedEverywhere.collectAsState(Stremio.library.value)
    return remember(history, library) { watchedFilms(history, library) }
}

/** The first posters, fanned like cards in a hand; the first film lies on top. */
@Composable
private fun FannedPosters(order: WatchOrder, modifier: Modifier = Modifier) {
    val posters = order.posters()
    val spread = listOf(0f, -10f, 10f)
    Box(modifier.size(width = 112.dp, height = 104.dp), contentAlignment = Alignment.Center) {
        posters.indices.reversed().forEach { i ->
            Artwork(
                posters[i], order.name,
                Modifier
                    .offset(x = (spread[i] * 2.6f).dp, y = if (i == 0) 0.dp else 5.dp)
                    .graphicsLayer { rotationZ = spread[i] }
                    .size(width = 60.dp, height = 90.dp)
                    .shadow(6.dp, POSTER_SHAPE)
                    .clip(POSTER_SHAPE),
            )
        }
    }
}

/** A banner: the franchise's art darkened to the left under its name, its posters on the right. */
@Composable
private fun OrderCard(order: WatchOrder, seen: Set<String>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val done = order.films.count { it in seen }
    Tap(onClick, modifier, CARD_SHAPE) {
        // White on the art, whatever the page's colour: the scrim under it is always dark.
        Box(Modifier.fillMaxWidth().height(128.dp).clip(CARD_SHAPE).background(Color.Black)) {
            Artwork(order.art, order.name, Modifier.fillMaxSize(), fill = false)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.94f), 0.55f to Color.Black.copy(alpha = 0.72f), 1f to Color.Black.copy(alpha = 0.25f))))
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.6f).padding(start = 16.dp)) {
                Text(order.name, style = Type.title.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(orderLine(order, seen), Modifier.padding(top = 4.dp), style = Type.meta.copy(color = Color.White.copy(alpha = 0.72f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FannedPosters(order, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp))
            if (done > 0) ProgressLine(done.toFloat() / order.films.size, Modifier.align(Alignment.BottomStart).fillMaxWidth())
        }
    }
}

/** The rail on Home: what fits this viewer's [genres] and what they began. */
@Composable
fun WatchOrderRow(genres: List<String>, onOpen: (WatchOrder) -> Unit) {
    val seen = seenFilms()
    val orders by WatchOrders.tagged.collectAsState()
    val history by History.items.collectAsState()
    val saved by SavedStore.items.collectAsState()
    val shown = remember(orders, genres, seen, history, saved) {
        homeOrders(orders, genres, seen, seen + history.mapNotNull { it.imdb } + saved.map { it.imdb })
    }
    LazyRow(contentPadding = PaddingValues(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(shown, key = { it.id }) { order ->
            OrderCard(order, seen, { onOpen(order) }, Modifier.width(310.dp))
        }
    }
}

/** A film's place in its order, as a poster: its number on it, a tick once seen, a ring on the one open now. */
@Composable
private fun OrderPoster(number: Int, imdb: String, here: Boolean, watched: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Tap(onClick, Modifier.width(100.dp), shape) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).background(Ink.surface)
                .then(if (here) Modifier.border(2.dp, Color.White, shape) else Modifier),
        ) {
            Artwork("https://images.metahub.space/poster/medium/$imdb/img", "Film $number", Modifier.fillMaxSize(), fill = false)
            Box(Modifier.matchParentSize().background(scrimDown(0.85f, from = 0.55f)))
            if (watched && !here) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.4f)))
            Text(
                "$number",
                Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 4.dp),
                style = Type.title.copy(color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp),
            )
            if (watched) Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape).background(Ink.good),
                contentAlignment = Alignment.Center,
            ) {
                Lc(L.drawable.lucide_ic_check, tint = Color.Black, size = 13.dp)
            }
        }
    }
}

/** On a film's page: the franchise it belongs to, every film of it in order, opened at this one. */
@Composable
fun FranchiseRail(order: WatchOrder, imdb: String, onAll: () -> Unit, onOpen: (Title) -> Unit, modifier: Modifier = Modifier) {
    val seen = seenFilms()
    val at = order.films.indexOf(imdb)
    val done = order.films.count { it in seen }
    Column(modifier.fillMaxWidth()) {
        Tap(onAll, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(order.name, style = Type.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull("Film ${at + 1} of ${order.films.size}", "$done watched".takeIf { done > 0 }).joinToString("  ·  "),
                        style = Type.meta.copy(color = Ink.faint),
                    )
                }
                Text("Watch order", style = Type.meta)
                Lc(L.drawable.lucide_ic_chevron_right, tint = Ink.muted, size = 18.dp)
            }
        }
        LazyRow(Modifier.padding(top = 8.dp), state = rememberLazyListState((at - 1).coerceAtLeast(0)), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
            itemsIndexed(order.films, key = { _, id -> id }) { i, id ->
                OrderPoster(i + 1, id, id == imdb, id in seen) { if (id != imdb) onOpen(Title(id, "movie", "")) }
            }
        }
    }
}

/** Every franchise, with a box to find one. */
@Composable
fun WatchOrdersScreen(onOpen: (WatchOrder) -> Unit, onBack: () -> Unit) {
    BackHandler(LocalShown.current, onBack)
    val seen = seenFilms()
    var query by rememberSaveable { mutableStateOf("") }
    val orders by WatchOrders.tagged.collectAsState()
    val settings by SettingsStore.value.collectAsState()
    val ranked = remember(orders, settings.genres) { rankOrders(orders, settings.genres) }
    val shown = ranked.filter { it.matches(query) }
    Column(Modifier.fillMaxSize()) {
        BackTitle("Watch Orders", onBack, Modifier.statusBarsPadding().padding(horizontal = EDGE + 6.dp).padding(top = 18.dp, bottom = 12.dp), subtitle = "${WatchOrders.all.size} franchises, in the right order")
        Field(query, { query = it }, "Find a watch order", Modifier.fillMaxWidth().padding(horizontal = EDGE).padding(bottom = 12.dp), leading = L.drawable.lucide_ic_search)
        LazyVerticalGrid(
            GridCells.Adaptive(320.dp),
            contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = NAV_CLEARANCE),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyNote("No watch order by that name")
            }
            items(shown, key = { it.id }) { order -> OrderCard(order, seen, { onOpen(order) }) }
        }
    }
}

/** One franchise: art for the film up next, how far along, and the films down a timeline. */
@Composable
fun WatchOrderScreen(order: WatchOrder, watch: com.torrentviewer.core.Watch, onOpen: (Title) -> Unit, onBack: () -> Unit) {
    BackHandler(LocalShown.current, onBack)
    val seen = seenFilms()
    var byStory by rememberSaveable { mutableStateOf(false) }
    val ids = if (byStory && order.story.isNotEmpty()) order.story else order.films
    // By id, so changing the order needs no second load. A film Cinemeta won't answer for is a bare row.
    // Each film put in as it answers, not all of them at the end: awaiting the lot meant one slow lookup held up the
    // whole header — the page sat there with no Next up and no Get Batch! long enough to look broken (the owner's
    // note). Now the buttons arrive with the first film that lands.
    val loaded by produceState(emptyMap<String, Title>(), order.id) {
        value = emptyMap()
        coroutineScope {
            order.films.forEach { id -> launch { Meta.title(id, "movie")?.let { t -> value = value + (id to t) } } }
        }
    }
    val titles = ids.map { loaded[it] ?: Title(it, "movie", "") }
    val next = nextUp(ids, seen)
    val done = ids.count { it in seen }
    /** Get Batch! tapped: which downloader, before the batch sheet opens. */
    var asking by remember { mutableStateOf(false) }
    /** The batch sheet open, and whether its links go to another app rather than the Downloads tab. */
    var batching by remember { mutableStateOf(false) }
    var batchExternal by remember { mutableStateOf(false) }
    var batchTo by remember { mutableStateOf<Downloader>(Downloader.Default) }

    StatusIconsOverArt(true)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = NAV_CLEARANCE)) {
            item(key = "head") {
                Column {
                    Artwork(
                        (loaded[next ?: ids.first()])?.wide ?: order.art, order.name,
                        // Square, as a film's page has it; held sideways that would fill the screen.
                        Modifier.fillMaxWidth().aspectRatio(if (isWide()) 2.2f else 1f).bottomScrim(0.6f), fill = false,
                    )
                    // Upright phone: the name and its count in the middle (the owner's choice).
                    val centred = isPortraitPhone()
                    val align = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start
                    Column(Modifier.fillMaxWidth().padding(horizontal = EDGE).offset(y = (-26).dp), horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
                        Text(order.name, style = Type.display, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align)
                        Text(
                            listOfNotNull("${ids.size} films", totalRuntime(loaded.values.toList()), "more coming".takeIf { order.more }).joinToString("  ·  "),
                            Modifier.padding(top = 4.dp),
                            style = Type.meta.copy(color = Ink.muted), textAlign = align,
                        )
                        if (done > 0) {
                            ProgressLine(done.toFloat() / ids.size, Modifier.padding(top = 12.dp).fillMaxWidth())
                            Text(
                                if (next == null) "All watched" else "$done of ${ids.size} watched",
                                Modifier.padding(top = 6.dp),
                                style = Type.meta.copy(color = if (next == null) Ink.good else Ink.faint),
                            )
                        }
                        if (order.story.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OrderTab("Release order", !byStory, onClick = { byStory = false }, modifier = Modifier.weight(1f))
                            OrderTab("Story order", byStory, onClick = { byStory = true }, modifier = Modifier.weight(1f))
                        }
                        // The whole collection in one go: the same words and stacked-layers mark a
                        // series page uses for a season, so a batch is one idea wherever it is. There from the
                        // moment the page opens, rather than appearing once the lookups are in — a page whose
                        // buttons turn up late reads as a page that doesn't work. Tapped before every film has a
                        // name to search by, it says so instead of quietly batching the handful that have one.
                        Button(
                            "Get Batch!",
                            { if (loaded.size >= order.films.size) asking = true else watch.notes.tryEmit("Still loading the films — one moment") },
                            Modifier.fillMaxWidth().padding(top = 14.dp), icon = L.drawable.lucide_ic_layers, fill = Ink.download,
                        )
                    }
                }
            }
            itemsIndexed(titles, key = { _, t -> t.imdb }) { index, t ->
                FilmCard(index + 1, t, t.imdb in seen, t.imdb == next) { if (t.title.isNotEmpty()) onOpen(t) }
            }
            // TMDB's terms ask for these words wherever its data shows.
            if (order.fromTmdb) item(key = "credit") {
                Text(
                    "Collection data from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    Modifier.padding(horizontal = EDGE).padding(top = 4.dp),
                    style = Type.meta.copy(color = Ink.faint, fontSize = 11.sp),
                )
            }
        }
        RoundIcon(L.drawable.lucide_ic_arrow_left, onBack, Modifier.statusBarsPadding().padding(start = 12.dp, top = 8.dp))
    }
    // The films in the order shown, so "Story order" takes the films in story order too; only the ones Cinemeta
    // answered for, since a bare row has no name to search by.
    val batchFilms = remember(titles) { titles.filter { it.title.isNotEmpty() } }
    if (asking) DownloadChoice(
        "${order.name} · ${batchFilms.size} films, each your preferred resolution or the nearest found",
        onInternal = { batchExternal = false; batching = true },
        onExternal = { to -> asking = false; batchExternal = true; batchTo = to; batching = true },
        onDismiss = { asking = false },
        internalNote = "Pick the filters, see each film's file",
        externalNote = "Every film's link at once",
        probe = ExternalDownloaders.sendProbe(),
        disclaimer = "A collection is a long scan and a lot of files. Resolutions come from Settings → Preferred download.",
    )
    if (batching) ItemBatchSheet(
        order.name, order.id, batchFilms.map { BatchItem(it) },
        say = { watch.notes.tryEmit(it) }, onDismiss = { batching = false }, external = batchExternal, sendTo = batchTo,
        unit = "film",
    )
}


/** Borderless watch-order toggle: asterisk mark closely paired with text, white when active and muted grey otherwise. */
@Composable
private fun OrderTab(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val fg = if (on) {
        if (Ink.isDark) Color.White else Ink.text
    } else {
        Ink.muted
    }
    val star = if (on) Ink.accent else Ink.faint
    Tap(onClick, modifier, RoundedCornerShape(10.dp)) {
        Row(
            Modifier.fillMaxWidth().height(38.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Lc(L.drawable.lucide_ic_asterisk, Modifier.padding(end = 3.dp), tint = star, size = 16.dp)
            Text(
                label,
                style = Type.label.copy(
                    fontSize = 14.sp,
                    color = fg,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                ),
                maxLines = 1,
            )
        }
    }
}

/** A small label over a film's art. */
@Composable
fun ArtTag(text: String, colour: Color, modifier: Modifier = Modifier, words: Color = Color.White) {
    Text(
        text,
        modifier.background(colour, RoundedCornerShape(4.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
        style = Type.overline.copy(color = words, letterSpacing = 0.6.sp),
    )
}

/**
 * One film, as a film: its backdrop edge to edge, its own title logo, and the number in the order
 * large and outlined, as Netflix's Top 10 sets its ranks. All on art, so white in either theme.
 */
@Composable
private fun FilmCard(number: Int, title: Title, watched: Boolean, next: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Tap(onClick, Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE, bottom = 14.dp), shape) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Color.Black)
                .then(if (next) Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), shape) else Modifier),
        ) {
            Artwork(title.wide, title.title, Modifier.fillMaxSize(), fill = false)
            Box(Modifier.matchParentSize().background(scrimDown(0.92f, from = 0.3f)))
            if (watched) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
            Text(
                "$number",
                Modifier.align(Alignment.TopEnd).padding(end = 14.dp),
                style = Type.display.copy(color = Color.White.copy(alpha = 0.75f), fontSize = 72.sp, lineHeight = 80.sp, fontWeight = FontWeight.Black, drawStyle = Stroke(width = 4f)),
            )
            // No red: the art carries the colour, and the page's one red is the Next up button.
            if (next) ArtTag("UP NEXT", Color.Black.copy(alpha = 0.55f), Modifier.align(Alignment.TopStart).padding(12.dp))
            else if (watched) ArtTag("WATCHED", Ink.good, Modifier.align(Alignment.TopStart).padding(12.dp), Color.Black)
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(if (next) 0.76f else 1f).padding(14.dp)) {
                if (title.title.isNotEmpty()) TitleMark(
                    title, Modifier.padding(bottom = 6.dp), maxHeight = 46.dp,
                    style = Type.title.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(title.year?.take(4), title.runtime?.let(::runtimeLabel)).joinToString("  ·  "),
                        style = Type.meta.copy(color = Color.White.copy(alpha = 0.8f)),
                    )
                    title.rating?.let {
                        ArtTag("IMDb", Ink.imdb, Modifier.padding(start = 10.dp), Color.Black)
                        Text(it, Modifier.padding(start = 5.dp), style = Type.meta.copy(color = Color.White, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
            if (next) Box(
                Modifier.align(Alignment.BottomEnd).padding(14.dp).size(44.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Lc(L.drawable.lucide_ic_play, tint = Color.Black, size = 20.dp)
            }
        }
    }
}
