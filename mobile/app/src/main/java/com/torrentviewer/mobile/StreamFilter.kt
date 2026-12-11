package com.torrentviewer.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as L
import com.torrentviewer.core.Addons
import com.torrentviewer.core.Ink
import com.torrentviewer.core.Lc
import com.torrentviewer.core.SettingsStore
import com.torrentviewer.core.StreamOnly
import com.torrentviewer.core.Type
import com.torrentviewer.core.grain
import com.torrentviewer.core.usedSource

/** The squircle the filter pill and its chosen rows wear: softer than a full round, the radius the app's cards use. */
private val SQUIRCLE = RoundedCornerShape(14.dp)

/** What the pill says when no one source is picked: every addon and plugin is asked, as it always was. */
const val ALL_SOURCES = "All sources"

/**
 * Every source that could be asked for streams, in the order the sheet lists them: the viewer's Stremio addons that
 * offer streams first, then the CloudStream providers their plugins bring. By name — never a URL, which for an addon
 * can carry a debrid key.
 */
fun streamSourceNames(): List<String> =
    Addons.list.value.filter { a -> a.on && a.resources.any { it.name == "stream" } }.map { it.name } +
        com.torrentviewer.mobile.cs.CsPlugins.providers().map { it.name }

/**
 * Put the viewer's pick where a search will see it ([StreamOnly]), after checking it against the sources installed
 * right now. Called before each search as well as from the sheet, because the plugins finish loading after the app's
 * first frame: a pick checked too early would look gone and be dropped.
 */
fun applyStreamSource() {
    StreamOnly.name = usedSource(streamSourceNames(), SettingsStore.value.value.streamSource)
}

/**
 * The filter pill, bottom right of a sources list, as CloudStream has it: the sliders icon and the source being
 * asked. Small — the height of a season pill — and a squircle rather than a round stadium (the owner's choice).
 * It says the one source picked, or "All sources" when every one is asked.
 */
@Composable
fun SourceFilterPill(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val settings by SettingsStore.value.collectAsState()
    // The pick only counts while the source it names is still installed, so the pill never claims a source that is gone.
    val picked = usedSource(streamSourceNames(), settings.streamSource)
    val on = picked != null
    Tap(onClick, modifier, SQUIRCLE) { pressed ->
        Row(
            // Opaque, not the quiet translucent pill fill: it floats over the releases, and rows showing through it
            // would make it unreadable. A shade apart from the sheet's own face, so it reads as sitting on top.
            Modifier.background(if (on) Ink.pick else if (pressed) Ink.stroke else Ink.surface2).grain()
                // A notch taller than a season pill (the owner's ask): 36 dp, so the words have air above and below.
                .height(36.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (on) Ink.onPick else Ink.muted
            Lc(L.drawable.lucide_ic_sliders_horizontal, tint = fg, size = 15.dp)
            Text(
                picked ?: ALL_SOURCES,
                Modifier.padding(start = 7.dp).widthIn(max = 130.dp),
                style = Type.meta.copy(color = fg, fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Which source to fetch streams from: All, then every addon and provider, one at a time as CloudStream does it.
 * Picking one narrows the list *and* the search — the others aren't asked at all, so the wait is shorter too.
 *
 * Streams only. Home's rows, the catalogues and search keep every addon whatever is picked here (the owner's rule);
 * to take an addon out of those, turn it off in the Addons tab.
 */
@Composable
fun StreamSourceSheet(onDismiss: () -> Unit, onPicked: () -> Unit) {
    val settings by SettingsStore.value.collectAsState()
    val names = streamSourceNames()
    val picked = usedSource(names, settings.streamSource)
    fun pick(name: String) {
        SettingsStore.save(settings.copy(streamSource = name))
        applyStreamSource()
        onDismiss()
        onPicked()
    }
    // The light/dark flip rides here now, at the far right of the heading: it used to be a dot on the tab bar, and
    // this sheet is within reach of nearly every page (the owner's ask).
    BottomSheet("Stream sources", onDismiss, trailing = { ThemeSwitch() }, rail = Ink.accent) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 10.dp)) {
            Text(
                "Where this list's sources come from. Your catalogues, Home and search are not affected.",
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
            )
            SourceLine(ALL_SOURCES, picked == null, "Every addon and plugin, asked together") { pick("") }
            names.forEach { name -> SourceLine(name, name == picked) { pick(name) } }
            // Nothing to choose between: say why rather than show one lonely row above an empty space.
            if (names.isEmpty()) EmptyNote(Addons.NONE_YET, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

/**
 * The app's light/dark flip, as a round frosted button: the sun on a dark page (what a tap would give you), the
 * moon on a light one. It replaces the accent dot that sat on the tab bar — this sheet is a tap away from nearly
 * every page, so the flip travels with it.
 *
 * It pins the theme: "Follow the phone's theme" in Settings → Appearance goes off the moment you use this, since
 * otherwise the phone would put its own choice straight back.
 */
@Composable
fun ThemeSwitch() {
    Tap(
        {
            val s = SettingsStore.value.value
            SettingsStore.save(s.copy(themeMode = if (Ink.isDark) "light" else "dark"))
        },
        shape = CircleShape,
    ) { pressed ->
        Box(
            Modifier.background(if (pressed) Ink.stroke else Ink.surface2).grain().size(34.dp),
            contentAlignment = Alignment.Center,
        ) {
            Lc(if (Ink.isDark) L.drawable.lucide_ic_sun else L.drawable.lucide_ic_moon, tint = Ink.text, size = 18.dp)
        }
    }
}

/** One source in the sheet: its name, a tick when it is the one being asked. */
@Composable
private fun SourceLine(name: String, on: Boolean, hint: String? = null, onClick: () -> Unit) {
    Tap(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(5.dp)) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            // The tick's room is held whether or not it shows, so the names line up down the sheet.
            Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
                if (on) Lc(L.drawable.lucide_ic_check, tint = Ink.pick, size = 18.dp)
            }
            Column(Modifier.fillMaxWidth()) {
                Text(
                    name,
                    style = Type.body.copy(color = if (on) Ink.text else Ink.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                hint?.let { Text(it, style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp)) }
            }
        }
    }
}

/**
 * The pill at the bottom right of the shell, over whatever page is open. It rests 10 dp over the tab bar — slightly
 * above it, the owner's ask — in every nav mode: the flat bar, the flat bar with word labels, the two-row panel,
 * the floating pill and Gradient. [NavBar] reports that bar's measured height, so there is no number here to guess
 * wrong, and no system-bar inset either, since the measured height already carries the bar's own.
 *
 * It travels with the bar rather than merely sitting near it ([NavBar.shown]): where the bar slides away down a
 * page it goes too, and comes back with it, so the foot of the screen stays one thing.
 *
 * [here] is false on the pages that leave it out (YouTube and the Browser, the owner's ask) and while a sheet is up,
 * which the bar itself steps aside for.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.FloatingSourceFilter(here: Boolean, onClick: () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(
        here && NavBar.shown,
        Modifier.align(Alignment.BottomEnd),
        enter = androidx.compose.animation.slideInVertically { it * 2 } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it * 2 } + androidx.compose.animation.fadeOut(),
    ) {
        SourceFilterPill(Modifier.padding(end = EDGE + 6.dp, bottom = NavBar.height + 10.dp), onClick)
    }
}
