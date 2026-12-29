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
import androidx.compose.ui.draw.clip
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
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.StreamOnly
import com.torrentviewer.core.Type
import com.torrentviewer.core.grain
import com.torrentviewer.core.usedSource
import com.torrentviewer.core.usedSources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.launch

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
        com.torrentviewer.mobile.cs.CsPlugins.providers().map { it.name } +
        com.torrentviewer.mobile.nuvio.NuvioPlugins.scraperNames()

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
    // The pick only counts while the sources it names are still installed.
    val picked = usedSources(streamSourceNames(), settings.streamSource)
    val barColors = listOf(
        androidx.compose.ui.graphics.Color(0xFFFF4D6D),
        androidx.compose.ui.graphics.Color(0xFFFFB703),
        androidx.compose.ui.graphics.Color(0xFF00D4AA),
    )
    val barCount = when {
        picked.isEmpty() -> 3
        picked.size == 1 -> 1
        picked.size == 2 -> 2
        else -> 3
    }
    Tap(onClick, modifier, SQUIRCLE) { pressed ->
        val fg = Ink.muted
        Row(
            Modifier.width(IntrinsicSize.Max)
                .background(if (pressed) Ink.stroke else Ink.surface2).grain()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(barCount) { i ->
                    Box(Modifier.width(1.8.dp).height(15.dp).background(barColors[i]))
                }
            }
            val label = when {
                picked.isEmpty() -> ALL_SOURCES
                picked.size == 1 -> picked.first()
                else -> "${picked.size} Sources"
            }
            Text(
                label,
                Modifier.padding(start = 8.dp).widthIn(max = 130.dp),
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
    val addons by Addons.list.collectAsState()
    val nuvioRepos by com.torrentviewer.mobile.nuvio.NuvioPlugins.repos.collectAsState()
    val names = remember(addons, com.torrentviewer.mobile.cs.CsPlugins.providers().size, nuvioRepos) { streamSourceNames() }
    val picked = usedSources(names, settings.streamSource)
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addNote by remember { mutableStateOf<String?>(null) }
    var addOk by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(showAdd) { if (showAdd) runCatching { focus.requestFocus() } }
    fun setPicked(next: List<String>) {
        SettingsStore.save(settings.copy(streamSource = next.joinToString("|")))
        applyStreamSource()
        onPicked()
    }
    fun toggle(name: String) {
        val next = if (name in picked) picked - name else picked + name
        setPicked(next)
    }
    fun submitAdd() {
        val raw = link.trim()
        if (adding || raw.isEmpty()) {
            addNote = "Paste a Stremio or CloudStream manifest link first"
            addOk = false
            return
        }
        adding = true
        addNote = null
        scope.launch {
            val isStremio = raw.startsWith("stremio://", ignoreCase = true) || raw.contains("manifest.json", ignoreCase = true)
            val result = if (isStremio) {
                runCatching { "Added ${Addons.add(raw).name}" }
                    .recoverCatching {
                        val repo = com.torrentviewer.mobile.nuvio.NuvioPlugins.addRepo(raw)
                        "Added ${repo.name} (${repo.scrapers.size} Nuvio plugins)"
                    }
            } else {
                runCatching { "Added ${com.torrentviewer.mobile.cs.CsPlugins.addRepo(raw).name} (CloudStream repo)" }
                    .recoverCatching {
                        val repo = com.torrentviewer.mobile.nuvio.NuvioPlugins.addRepo(raw)
                        "Added ${repo.name} (${repo.scrapers.size} Nuvio plugins)"
                    }
                    .recoverCatching { "Added ${Addons.add(raw).name}" }
            }
            result.onSuccess {
                link = ""
                addOk = true
                addNote = it
            }.onFailure {
                addOk = false
                addNote = it.message ?: "Couldn't add that manifest"
            }
            adding = false
        }
    }
    // The light/dark flip rides here now, at the far right of the heading: it used to be a dot on the tab bar, and
    // this sheet is within reach of nearly every page (the owner's ask).
    var vpnNote by remember { mutableStateOf<String?>(null) }
    BottomSheet("Stream sources", onDismiss, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuickVpnSwitch(onNote = { vpnNote = it })
            ThemeSwitch()
        }
    }, rail = Ink.accent) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 10.dp)) {
            vpnNote?.let { note ->
                Text(
                    note,
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = Type.meta.copy(color = Ink.download, fontSize = 12.sp),
                )
            }
            Text(
                "Pick any number of sources for this list. Your catalogues, Home and search are not affected.",
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp),
            )
            SourceLine(ALL_SOURCES, picked.isEmpty(), "Every addon and plugin, asked together") {
                setPicked(emptyList())
                onDismiss()
            }
            names.forEach { name ->
                val plugin = remember(name) { com.torrentviewer.mobile.cs.CsPlugins.pluginForProvider(name) }
                val hasSetup = plugin != null && com.torrentviewer.mobile.cs.CsPlugins.settingsOf(plugin) != null
                SourceLine(
                    name,
                    name in picked,
                    trailing = {
                        if (hasSetup && plugin != null) {
                            Tap(
                                {
                                    com.torrentviewer.mobile.cs.CsPlugins.openSettings(plugin)?.let { err ->
                                        addOk = false
                                        addNote = err
                                    }
                                },
                                shape = CircleShape,
                            ) {
                                Lc(L.drawable.lucide_ic_sliders_horizontal, Modifier.padding(4.dp), tint = Ink.muted, size = 22.dp)
                            }
                        }
                    },
                ) { toggle(name) }
            }
            // Nothing to choose between: say why rather than show one lonely row above an empty space.
            if (names.isEmpty()) EmptyNote(Addons.NONE_YET, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            Tap({ showAdd = !showAdd }, Modifier.fillMaxWidth(), RoundedCornerShape(5.dp)) {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
                        Lc(L.drawable.lucide_ic_plus, tint = Ink.muted, size = 18.dp)
                    }
                    Text(
                        "Add addon manifest / repo",
                        style = Type.body.copy(color = Ink.muted, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showAdd) {
                Field(
                    link,
                    { link = it.trim() },
                    "https://…/manifest.json or repo .json",
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
                    leading = L.drawable.lucide_ic_link,
                    onSubmit = ::submitAdd,
                    focus = focus,
                    height = 48.dp,
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (link.isNotEmpty() && !adding) {
                                Tap({ link = "" }, shape = CircleShape) {
                                    Lc(L.drawable.lucide_ic_x, Modifier.padding(4.dp), tint = Ink.muted, size = 18.dp)
                                }
                            }
                            Tap(
                                { if (!adding) submitAdd() },
                                Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Ink.accent),
                                RoundedCornerShape(8.dp),
                            ) {
                                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                    if (adding) Spinner(size = 18.dp)
                                    else Lc(
                                        L.drawable.lucide_ic_plus,
                                        tint = Ink.text,
                                        size = 18.dp,
                                    )
                                }
                            }
                        }
                    },
                )
            }
            addNote?.let { msg ->
                Text(
                    msg,
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    style = Type.meta.copy(color = if (addOk) Ink.download else Ink.muted, fontSize = 12.sp),
                )
            }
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
            SettingsStore.save(s.copy(themeMode = if (Ink.isDark) "light" else SettingsStore.darkMode()))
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
private fun SourceLine(name: String, on: Boolean, hint: String? = null, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Tap(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(5.dp)) {
        Row(Modifier.padding(start = 20.dp, end = 14.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            // The tick's room is held whether or not it shows, so the names line up down the sheet.
            Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
                if (on) Lc(L.drawable.lucide_ic_check, tint = Ink.pick, size = 18.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = Type.body.copy(color = if (on) Ink.text else Ink.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                hint?.let { Text(it, style = Type.meta.copy(color = Ink.faint, fontSize = 12.sp)) }
            }
            trailing()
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
