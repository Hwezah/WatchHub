package com.torrentviewer.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as L
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.CastMember
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Title
import com.torrentviewer.core.Tmdb
import com.torrentviewer.core.TmdbCard
import com.torrentviewer.core.TmdbPerson
import com.torrentviewer.core.Type
import kotlinx.coroutines.launch

/** Instead of a title's page, on a kids profile, for what is rated above it. */
@Composable
fun TooOldForKids(title: Title, certificate: String, onBack: () -> Unit) {
    BackHandler(LocalShown.current, onBack)
    Box(Modifier.fillMaxSize()) {
        RoundIcon(L.drawable.lucide_ic_chevron_left, onBack, Modifier.statusBarsPadding().padding(start = 14.dp, top = 16.dp))
        Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Lc(L.drawable.lucide_ic_lock, tint = Ink.muted, size = 34.dp)
            Text("Not for this profile", Modifier.padding(top = 14.dp), style = Type.title.copy(fontWeight = FontWeight.Bold))
            Text(
                "${title.title.ifEmpty { "This title" }} is rated $certificate. Switch to a grown-up's profile to watch it.",
                Modifier.padding(top = 6.dp),
                style = Type.meta.copy(color = Ink.muted, textAlign = TextAlign.Center),
            )
        }
    }
}

/** Opening a card asks TMDB for its IMDb id first, the one thing the rest of the app goes by. */
@Composable
private fun rememberCardOpener(onOpen: (Title) -> Unit): (TmdbCard) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(onOpen) {
        { card -> scope.launch { Tmdb.imdbOf(card)?.let { onOpen(Title(it, card.kind, card.title, year = card.year, poster = card.poster)) } } }
    }
}

/** The cast from TMDB: real photos, who each one plays, and a tap through to what else they're in. */
@Composable
fun PeopleRow(people: List<CastMember>, onPerson: ((CastMember) -> Unit)?) {
    Column(Modifier.padding(top = 18.dp)) {
        Text("Cast", Modifier.padding(bottom = 10.dp), style = Type.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
        // Spread across the row when few; 12 dp apart and scrolling when many.
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = spreadArrangement(12.dp)) {
            items(people, key = { it.id }) { person ->
                Tap({ onPerson?.invoke(person) }, Modifier.width(84.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(72.dp).clip(CircleShape).background(Ink.surface2), contentAlignment = Alignment.Center) {
                            Text(person.name.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = Type.label.copy(fontWeight = FontWeight.Bold, color = Ink.muted))
                            person.photo?.let { Artwork(it, person.name, Modifier.fillMaxSize(), fill = false) }
                        }
                        Text(person.name, Modifier.padding(top = 6.dp), style = Type.meta.copy(fontSize = 12.sp, color = Ink.text, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        person.role?.let { Text(it, style = Type.meta.copy(fontSize = 11.sp, color = Ink.faint, textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

/** "More like this", from TMDB's recommendations. */
@Composable
fun SimilarRail(cards: List<TmdbCard>, onOpen: (Title) -> Unit, modifier: Modifier = Modifier) {
    val open = rememberCardOpener(onOpen)
    Column(modifier.fillMaxWidth()) {
        Text("More like this", Modifier.padding(bottom = 10.dp), style = Type.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
            items(cards, key = { "${it.kind}:${it.id}" }) { card ->
                TitleCard(card.poster, card.title, { open(card) }, Modifier.width(112.dp), info = card.year, rating = card.rating)
            }
        }
    }
}

/** One person: their photo, a little about them, and what they're in, best known first. */
@Composable
fun PersonScreen(id: Int, name: String, onOpen: (Title) -> Unit, onBack: () -> Unit) {
    BackHandler(LocalShown.current, onBack)
    val person by produceState<TmdbPerson?>(null, id) { value = Tmdb.person(id) }
    val open = rememberCardOpener(onOpen)
    var more by rememberSaveable(id) { mutableStateOf(false) }
    val p = person
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            PosterGrid,
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = NAV_CLEARANCE),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "head") {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 48.dp)) {
                    // Photo, name and the facts, centred.
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(156.dp).clip(CircleShape).background(Ink.surface2)) {
                            p?.photo?.let { Artwork(it, name, Modifier.fillMaxSize()) }
                        }
                        Text(name, Modifier.padding(top = 16.dp), style = Type.display.copy(textAlign = TextAlign.Center), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
                        val facts = listOfNotNull(
                            p?.let { com.torrentviewer.core.lifeLine(it.birthday, it.deathday, today) },
                            p?.birthplace,
                            p?.knownFor?.let { "Known for: $it" },
                        )
                        facts.forEachIndexed { i, line ->
                            Text(line, Modifier.padding(top = if (i == 0) 10.dp else 2.dp), style = Type.meta.copy(color = Ink.muted, fontSize = 14.sp, textAlign = TextAlign.Center))
                        }
                    }
                    // The biography, four lines until Show More.
                    p?.about?.takeIf { it.isNotBlank() }?.let { about ->
                        Tap({ more = !more }, Modifier.fillMaxWidth().padding(top = 18.dp)) {
                            // On an upright phone centred, like the name and facts above it; elsewhere from the start.
                            val centred = isPortraitPhone()
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
                                Text(about, style = Type.body.copy(color = Ink.muted, fontSize = 14.sp, textAlign = if (centred) TextAlign.Center else TextAlign.Start), maxLines = if (more) Int.MAX_VALUE else 7, overflow = TextOverflow.Ellipsis)
                                Text(if (more) "Show Less ▴" else "Show More ▾", Modifier.padding(top = 6.dp), style = Type.meta.copy(color = Ink.muted, fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                    // Their best-known, in a row; then everything, newest first, in the grid below.
                    val popular = p?.credits.orEmpty().take(12)
                    if (popular.isNotEmpty()) {
                        Text("Popular", Modifier.padding(top = 22.dp, bottom = 10.dp), style = Type.title.copy(fontWeight = FontWeight.Bold))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                            items(popular, key = { "pop:${it.kind}:${it.id}" }) { card ->
                                TitleCard(card.poster, card.title, { open(card) }, Modifier.width(120.dp), info = card.year, rating = card.rating)
                            }
                        }
                    }
                    if ((p?.credits?.size ?: 0) > 0) Text(
                        "All titles  ·  ${p?.credits?.size}", Modifier.padding(top = 22.dp, bottom = 2.dp),
                        style = Type.title.copy(fontWeight = FontWeight.Bold),
                    )
                    if (p == null) Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                        Text(if (Tmdb.key.isEmpty()) "Add a TMDB key to see who people are and what they're in." else "Loading…", style = Type.meta.copy(color = Ink.faint))
                    }
                }
            }
            items(p?.byYear.orEmpty(), key = { "${it.kind}:${it.id}" }) { card ->
                TitleCard(card.poster, card.title, { open(card) }, Modifier.fillMaxWidth(), info = card.year, rating = card.rating)
            }
        }
        RoundIcon(L.drawable.lucide_ic_chevron_left, onBack, Modifier.statusBarsPadding().padding(start = 14.dp, top = 16.dp))
    }
}
