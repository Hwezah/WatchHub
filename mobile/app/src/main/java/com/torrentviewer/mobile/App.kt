package com.torrentviewer.mobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.annotation.DrawableRes
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import com.torrentviewer.mobile.NavBar.measuredBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import com.torrentviewer.core.SettingsStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrentviewer.core.Artwork
import com.torrentviewer.core.Backup
import com.torrentviewer.core.Avatar
import com.torrentviewer.core.COLOURS
import com.torrentviewer.core.History
import com.torrentviewer.core.Ink
import com.torrentviewer.core.grain
import com.torrentviewer.core.posterGradient
import com.torrentviewer.core.Item
import com.torrentviewer.core.Kv
import com.torrentviewer.core.Lc
import com.torrentviewer.core.Phase
import com.torrentviewer.core.Profile
import com.torrentviewer.core.Profiles
import com.torrentviewer.core.Stremio
import com.torrentviewer.core.Kids
import com.torrentviewer.core.Addons
import com.torrentviewer.core.AppScope
import com.torrentviewer.core.Net
import com.torrentviewer.core.addonHost
import com.torrentviewer.core.tvDropUrl
import com.torrentviewer.core.SavedStore
import com.torrentviewer.core.Spinner
import com.torrentviewer.core.Title
import com.torrentviewer.core.TitleMark
import com.torrentviewer.core.Type
import com.torrentviewer.core.Watch
import com.torrentviewer.core.bytes
import com.torrentviewer.core.isTorrentSource
import com.torrentviewer.core.titleOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import com.composables.icons.lucide.R as L

/**
 * The tabs, in the order the nav lays them out: two rows of four. Browser, YouTube and Files are announced, not built
 * yet ([ComingSoon]); each gets its own plan with the owner before it does anything.
 */
enum class Tab(val label: String, @DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_home_tiktok),
    SEARCH("Search", L.drawable.lucide_ic_search),
    YOUTUBE("YouTube", L.drawable.lucide_ic_youtube),
    BROWSER("Browser", L.drawable.lucide_ic_globe),
    LIBRARY("Library", L.drawable.lucide_ic_library),
    FILES("Files", L.drawable.lucide_ic_folder),
    ADDONS("Addons", L.drawable.lucide_ic_puzzle),
    SETTINGS("Settings", L.drawable.lucide_ic_settings),
}

/** A kids profile has no say in where streams come from. */
private fun tabs() = Tab.entries.filter { it != Tab.ADDONS || !Kids.on }

/**
 * The tabs the bottom bar shows. Compact (the default): Files and Addons move out — Files into the Library heading,
 * Addons into Settings — leaving six in one row. [allTabs] (Settings → Appearance → Show every tab): all of them, in
 * two rows, as it was.
 */
private fun navTabs(allTabs: Boolean, combineWeb: Boolean = false) = tabs()
    .filter { allTabs || (it != Tab.FILES && it != Tab.ADDONS) }
    // Combined: the two web tabs share one slot, so drop whichever the slot isn't currently showing.
    .filter { !combineWeb || (it != Tab.YOUTUBE && it != Tab.BROWSER) || it == NavWebSlot.slot }
    // Place Search right before Settings (swapped) across every non-split nav layout; Split pill nav splits Search out separately.
    .let { list ->
        if (Tab.SEARCH in list && Tab.SETTINGS in list) {
            list.filter { it != Tab.SEARCH && it != Tab.SETTINGS } + Tab.SEARCH + Tab.SETTINGS
        } else list
    }

/** What is stacked over the tabs: a title, a whole shelf, or the downloads (reached from Library). */
sealed interface Page {
    data class Detail(val title: Title) : Page
    data class Catalog(val shelf: Shelf) : Page
    data object Downloads : Page
    // Files and Addons were their own tabs; now they open as pages, from the Library heading and from Settings.
    data object Files : Page
    data object Addons : Page
    data object WatchOrders : Page
    data class WatchOrder(val order: com.torrentviewer.core.WatchOrder) : Page
    data class Person(val id: Int, val name: String) : Page
    data class Top(val kind: String) : Page
}

private fun keyOf(index: Int, page: Page) = when (page) {
    is Page.Detail -> "detail:$index:${page.title.imdb}"
    is Page.Catalog -> "shelf:$index:${page.shelf.key}"
    Page.Downloads -> "downloads:$index"
    Page.Files -> "files:$index"
    Page.Addons -> "addons:$index"
    Page.WatchOrders -> "orders:$index"
    is Page.WatchOrder -> "order:$index:${page.order.id}"
    is Page.Person -> "person:$index:${page.id}"
    is Page.Top -> "top:$index"
}

/**
 * Where the viewer is — the tab, and each tab's open pages — kept outside the screen: by the process, so a new
 * activity (Android rebuilt it, the app was left with Back) opens on the same page; and on disk, so an app Android
 * closed in the background comes back there too. Home's rows and scroll, while the process lives.
 */
internal object Nav {
    var tab by mutableStateOf(Tab.HOME)
    val stacks = androidx.compose.runtime.mutableStateMapOf<Tab, androidx.compose.runtime.snapshots.SnapshotStateList<Page>>()
    val home = HomeState()
    /** The disk's copy has been read into [stacks] (once a process). */
    var restored = false
}

private const val NAV_KEY = "phone:nav"

/**
 * A page as a line on disk: what reopens it. A title by its id (its page loads the rest); a person, a chart. A shelf
 * or a watch order isn't kept: it would need its whole list, and the page under it is a fine place to land.
 */
private fun pageJson(page: Page): org.json.JSONObject? = when (page) {
    is Page.Detail -> org.json.JSONObject().put("t", "detail").put("imdb", page.title.imdb).put("kind", page.title.kind).put("type", page.title.type)
        .put("title", page.title.title).put("year", page.title.year).put("poster", page.title.poster).put("backdrop", page.title.backdrop)
    is Page.Person -> org.json.JSONObject().put("t", "person").put("id", page.id).put("name", page.name)
    is Page.Top -> org.json.JSONObject().put("t", "top").put("kind", page.kind)
    Page.Downloads -> org.json.JSONObject().put("t", "downloads")
    Page.WatchOrders -> org.json.JSONObject().put("t", "orders")
    // Reopen fresh from their heading; not worth keeping across a restart.
    is Page.Catalog, is Page.WatchOrder, Page.Files, Page.Addons -> null
}

private fun pageOf(o: org.json.JSONObject): Page? = runCatching {
    fun str(k: String) = o.optString(k).takeIf { it.isNotEmpty() && !o.isNull(k) }
    when (o.optString("t")) {
        "detail" -> Page.Detail(
            Title(
                o.getString("imdb"), o.getString("kind"), o.optString("title"), year = str("year"), poster = str("poster"), backdrop = str("backdrop"),
                type = str("type") ?: if (o.getString("kind") == "movie") "movie" else "series",
            ),
        )
        "person" -> Page.Person(o.getInt("id"), o.optString("name"))
        "top" -> Page.Top(o.getString("kind"))
        "downloads" -> Page.Downloads
        "orders" -> Page.WatchOrders
        else -> null
    }
}.getOrNull()

private fun saveNav() = runCatching {
    val tabs = org.json.JSONObject()
    Nav.stacks.forEach { (t, pages) -> tabs.put(t.name, org.json.JSONArray(pages.mapNotNull(::pageJson))) }
    Kv.setGlobal(NAV_KEY, org.json.JSONObject().put("tab", Nav.tab.name).put("pages", tabs).toString())
}

private fun loadNav() = runCatching {
    val o = org.json.JSONObject(Kv.global(NAV_KEY) ?: return@runCatching)
    Nav.tab = runCatching { Tab.valueOf(o.getString("tab")) }.getOrDefault(Tab.HOME)
    val tabs = o.optJSONObject("pages") ?: return@runCatching
    tabs.keys().forEach { name ->
        val t = runCatching { Tab.valueOf(name) }.getOrNull() ?: return@forEach
        val a = tabs.getJSONArray(name)
        Nav.stacks[t] = mutableStateListOf<Page>().apply { (0 until a.length()).mapNotNull { pageOf(a.getJSONObject(it)) }.forEach(::add) }
    }
}

/** The profile opened last on this phone, so a phone with one owner never asks. */
private const val LAST_PROFILE = "phone:lastProfile"

/** The first-launch tour has been seen (or skipped). */
private const val TOURED = "phone:toured"
/** The date of the legal text last accepted. */
private const val AGREED = "phone:agreed"

/** Before profiles there were the bare keys; with none made, the phone keeps using them. */
private val OWNER = Profile("", "Me", COLOURS[0])

private fun open(profile: Profile) {
    // Before anything is read: every store call below goes through this profile.
    Kv.useProfile(profile.id, profile.isGuest)
    com.torrentviewer.core.SettingsStore.load()
    History.load()
    // The Tube tab's subscriptions, history and Watch Later are this profile's own.
    Tube.load()
    // Older builds' downloads into the Grabber! folders, once — after History, so Continue Watching follows them.
    Downloads.moveOldDownloads()
    SavedStore.load()
    Stremio.load(profile.id, profile.isGuest)
    com.torrentviewer.core.WATCH_TRACKERS.forEach { it.load(profile.id, profile.isGuest) }
    Kids.use(profile)
    if (!profile.isGuest) Kv.setGlobal(LAST_PROFILE, profile.id)
}

/** Who opens without asking: the owner when there are no profiles, else the last one unless it is locked. */
private fun startProfile(list: List<Profile>): Profile? {
    if (list.isEmpty()) return OWNER
    val last = Kv.global(LAST_PROFILE)
    return (list.find { it.id == last } ?: list.singleOrNull())?.takeIf { it.pin == null }
}

fun darkFor(mode: String, systemDark: Boolean) = when (mode) {
    "light" -> false
    "dark", "amoled" -> true
    else -> systemDark
}

/** The page's palette, and status and navigation bar icons that read on it. */
fun ComponentActivity.applyTheme(dark: Boolean, amoled: Boolean = false) {
    Ink.use(dark, amoled)
    val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
    enableEdgeToEdge(bars, bars)
}

/** What the download notification opens. */
const val DOWNLOADS_LINK = "watchly://downloads"

@Composable
fun App(watch: Watch, incoming: MutableState<Uri?>) {
    // Tighter margins on an upright phone, followed as it turns.
    val tight = isPortraitPhone()
    androidx.compose.runtime.SideEffect { Room.tight = tight }
    val settings by SettingsStore.value.collectAsState()
    val dark = darkFor(settings.themeMode, isSystemInDarkTheme())
    val amoled = settings.themeMode == "amoled" 
    // The shade picked in Settings → Appearance, live: everything reading Ink.accent redraws with it.
    androidx.compose.runtime.SideEffect { Ink.accent = androidx.compose.ui.graphics.Color(com.torrentviewer.core.accentShade(settings.accent)) }
    // Settings → Appearance → Plain surfaces: the grain off everywhere, live.
    androidx.compose.runtime.SideEffect { Ink.plain = settings.plainSurfaces; pillButtons = settings.pillButtons }
    androidx.compose.runtime.SideEffect { Ink.bgGradient = settings.bgGradient }
    // Settings → Appearance → Black and white pills: the small choices drop the accent and turn with the theme, live.
    androidx.compose.runtime.SideEffect { Ink.mono = settings.monoPills }
    val activity = LocalActivity.current as? ComponentActivity
    // Live, for the setting and the system's own switch; the player keeps its dark while it is up.
    LaunchedEffect(dark, amoled, watch.phase) { if (watch.phase != Phase.PLAYING) activity?.applyTheme(dark, amoled) }
    val scheme = if (dark) darkColorScheme(primary = Ink.accent, background = Ink.bg, surface = Ink.surface) else lightColorScheme(primary = Ink.accent, background = Ink.bg, surface = Ink.surface)
    MaterialTheme(colorScheme = scheme) {
        Box(Modifier.fillMaxSize().background(Ink.bg).grain()) {
            Shell(watch, incoming)
            Toast(watch)
        }
    }
}

@Composable
private fun Shell(watch: Watch, incoming: MutableState<Uri?>) {
    val profiles by Profiles.list.collectAsState()
    var who by remember { mutableStateOf(startProfile(Profiles.list.value)?.also(::open)) }
    // An edit to the profile in use — its name, face or colour — shows at once.
    LaunchedEffect(profiles) {
        who = who?.let { w -> profiles.find { it.id == w.id } ?: w }
        // Kids switched on or off for the profile in use: at once, not at the next switch.
        who?.let(Kids::use)
    }
    var switching by remember { mutableStateOf(false) }
    // One read of the settings, so the nav style and its tab/label choices all come from the same snapshot below.
    val settings by SettingsStore.value.collectAsState()
    // Each tab its own stack of pages: going to another tab and back finds the title you had open still there; leaving
    // the app and coming back does too ([Nav]).
    if (!Nav.restored) {
        Nav.restored = true
        if (Nav.stacks.isEmpty()) loadNav()
    }
    var tab by Nav::tab
    val stacks = Nav.stacks
    val pages = stacks.getOrPut(tab) { mutableStateListOf() }
    val holder = rememberSaveableStateHolder()
    val home = Nav.home
    // Written down whenever the tab or a page changes.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { Nav.tab to Nav.stacks.mapValues { it.value.toList() } }.collect { saveNav() }
    }

    fun pop() {
        val i = pages.lastIndex
        if (i < 0) return
        holder.removeState(tab.name + "/" + keyOf(i, pages[i]))
        pages.removeAt(i)
    }

    fun clearPages() {
        while (pages.isNotEmpty()) pop()
    }

    fun enter(profile: Profile) {
        // Rows loaded for the last profile: a kids profile must not inherit a grown-up's, nor the reverse.
        if (who?.kids != profile.kids) home.loaded.clear()
        open(profile)
        who = profile
        switching = false
        clearPages()
        tab = Tab.HOME
    }

    // A download's progress lives in a notification; Android 13+ asks before showing one.
    val context = LocalContext.current
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val downloading by Downloads.live.collectAsState()
    LaunchedEffect(downloading.isNotEmpty()) {
        if (downloading.isNotEmpty() && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Engine failures would otherwise be invisible: the player just goes away.
    LaunchedEffect(Unit) { com.torrentviewer.core.WatchSync.pullOnLaunch() }
    LaunchedEffect(Unit) { watch.engine.errors.collect { watch.fail(it) } }
    // An addon's YouTube or outside link: whichever app takes it.
    LaunchedEffect(Unit) {
        watch.opens.collect { link ->
            // A web page (a source that insists on one): the app's own Browser, in a tab of its own (the owner's choice) —
            // YouTube and other apps' links still go to their apps.
            val web = link.startsWith("http", true) && !Regex("(?i)(youtube\\.com|youtu\\.be)/").containsMatchIn(link)
            if (web) {
                Browser.newTab()
                Browser.go(link)
                tab = Tab.BROWSER
            } else runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(link))) }
                .onFailure { watch.notes.tryEmit("No app here can open that link") }
        }
    }

    /** The TV page asking for this phone's addons, from its QR, until the viewer says yes or no. */
    var sendTo by remember { mutableStateOf<String?>(null) }
    /** The TV asked for the whole library and settings, not just the addons. */
    var sendAll by remember { mutableStateOf(false) }
    /** A stremio:// link that wants to add an addon, until the viewer says yes or no. */
    var pendingAddon by remember { mutableStateOf<String?>(null) }
    /** A magnet or .torrent another app handed over: streamed or downloaded, as the viewer picks. */
    var captured by remember { mutableStateOf<String?>(null) }

    // Another app handed us a torrent, or an addon page's Install button a stremio:// link,
    // or the TV's QR page its watchly:// link asking for the addons.
    LaunchedEffect(incoming.value, who) {
        val uri = incoming.value ?: return@LaunchedEffect
        if (who == null) return@LaunchedEffect
        incoming.value = null
        if (uri.toString() == DOWNLOADS_LINK) {
            clearPages()
            tab = Tab.LIBRARY
            pages.add(Page.Downloads)
            return@LaunchedEffect
        }
        // A magnet is anything at all: a kids profile plays only what it can browse to.
        if (Kids.on) return@LaunchedEffect watch.fail("A kids profile can't open torrents or addons from other apps.")
        val raw = uri.toString()
        if (raw.startsWith("stremio://", ignoreCase = true)) {
            // Asked first, below: any web page can send one of these links.
            pendingAddon = raw
            return@LaunchedEffect
        }
        if (raw.startsWith("watchly://tv-addons", ignoreCase = true)) {
            sendTo = tvDropUrl(raw) ?: return@LaunchedEffect watch.fail("That isn't a Watchly TV on your home network.")
            sendAll = uri.getQueryParameter("all") == "1"
            return@LaunchedEffect
        }
        if (LocalWatchTracker.isVideoUri(context, uri)) {
            LocalWatchTracker.openExternalVideo(context, watch, uri)
            return@LaunchedEffect
        }
        if (!isTorrentSource(raw)) {
            // A web page shared to WatchHub (Instagram, TikTok, a browser): a site yt-dlp knows gets its grab sheet
            // straight away; any other page opens in the Browser, where its video is grabbed and a login can be made.
            if (raw.startsWith("http", ignoreCase = true)) {
                if (Media.looksLikeSite(raw)) PageGrab.grab(raw)
                else {
                    // Shared in to download: the page opens even behind the lock, so grabbing is never blocked (the owner's ask).
                    FilesLock.allowShareOnce()
                    Browser.newTab()
                    Browser.go(raw)
                    clearPages()
                    tab = Tab.BROWSER
                }
            }
            return@LaunchedEffect
        }
        // Asked first: stream it now, or keep it with the app's own torrent downloader.
        captured = raw
    }

    // Before anything else, for everyone, whatever they already have here, and again whenever the
    // words change: what was accepted is kept by its date, so a new date in Legal asks again.
    var accepted by remember { mutableStateOf(Kv.global(AGREED)) }
    if (accepted != com.torrentviewer.core.Legal.UPDATED) {
        Agreement(changed = accepted != null) {
            Kv.setGlobal(AGREED, com.torrentviewer.core.Legal.UPDATED)
            accepted = com.torrentviewer.core.Legal.UPDATED
        }
        return
    }

    // After the terms: nothing is asked of GitHub until they are accepted.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // Every push builds a new phone APK: offered here as soon as it's out (see Updates.checkPhoneBuild).
    LaunchedEffect(Unit) { com.torrentviewer.core.Updates.checkPhoneBuild(BuildConfig.VERSION_CODE, "WatchHub-phone-") }
    // And every 5 minutes while the app is in front (the owner's choice, as the Folio app does), so a build that finishes
    // while it's open is fetched and offered without leaving it.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        while (true) {
            kotlinx.coroutines.delay(5 * 60_000L)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                com.torrentviewer.core.Updates.checkPhoneBuild(BuildConfig.VERSION_CODE, "WatchHub-phone-")
            }
        }
    }

    // The tour, once, on a fresh install: anyone with a library or a profile already knows the app.
    var toured by remember { mutableStateOf(Kv.global(TOURED) != null || Profiles.list.value.isNotEmpty() || History.items.value.isNotEmpty()) }
    if (!toured || tourAgain) {
        Onboarding {
            Kv.setGlobal(TOURED, "1")
            toured = true
            tourAgain = false
        }
        return
    }

    val me = who
    if (me == null || switching) {
        ProfilesScreen(
            profiles = profiles,
            onPick = ::enter,
            onCancel = if (me != null) ({ switching = false }) else null,
            onRemoved = { gone ->
                if (who?.id == gone.id) who = startProfile(Profiles.list.value)?.also(::open)
            },
        )
        return
    }

    if (watch.phase == Phase.PLAYING) {
        PlayerScreen(watch)
        return
    }

    BackHandler(pages.isNotEmpty()) { pop() }
    BackHandler(pages.isEmpty() && tab != Tab.HOME) { tab = Tab.HOME }

    val openTitle: (Title) -> Unit = { pages.add(Page.Detail(it)) }
    val openOrder: (com.torrentviewer.core.WatchOrder) -> Unit = { pages.add(Page.WatchOrder(it)) }
    // Every tab visited stays composed underneath — hidden, not thrown away — and pages open over them, so going
    // back (or to another tab and back) finds it as it was left: its rows loaded, its scroll, what was typed.
    val visited = remember { mutableStateListOf(tab) }
    if (tab !in visited) visited.add(tab)
    val body: @Composable () -> Unit = {
        // Every tab visited, and every page opened on it, stays composed — hidden, not thrown away — so going back
        // (a page, or a tab) finds things as they were left: rows loaded, scroll, season chosen, what was typed.
        Box(Modifier.fillMaxSize()) {
            visited.forEach { t ->
                key(t) {
                    val stack = stacks.getOrPut(t) { mutableStateListOf() }
                    val active = t == tab
                    // The Browser's tab without the fade: a web page drawn half-faded (in a layer of its own) flickers.
                    Layer(shown = active && stack.isEmpty(), z = if (active) 1f else 0f, fade = t != Tab.BROWSER, gradient = t != Tab.SETTINGS && t != Tab.BROWSER) {
                        CompositionLocalProvider(LocalShown provides (active && stack.isEmpty())) {
                            holder.SaveableStateProvider(t.name) {
                                when (t) {
                                    Tab.HOME -> HomeScreen(home, watch, me, onOpen = openTitle, onShelf = { pages.add(Page.Catalog(it)) }, onTop = { pages.add(Page.Top(it)) }, onOrders = { pages.add(Page.WatchOrders) }, onOrder = openOrder, onProfile = { switching = true })
                                    Tab.SEARCH -> SearchScreen(watch, onOpen = openTitle)
                                    Tab.ADDONS -> AddonsScreen(watch)
                                    Tab.LIBRARY -> LibraryScreen(watch, me, onOpen = openTitle, onDownloads = { pages.add(Page.Downloads) }, onFiles = { pages.add(Page.Files) })
                                    Tab.SETTINGS -> SettingsScreen(watch, me, onSwitchProfile = { switching = true }, onAddons = { pages.add(Page.Addons) })
                                    Tab.FILES -> FilesScreen(watch)
                                    Tab.YOUTUBE -> TubeScreen(watch)
                                    // Behind the code too (the owner's choice): however the tab is reached, a link sent to it included.
                                    Tab.BROWSER -> androidx.compose.runtime.CompositionLocalProvider(LocalSheetGradient provides false) { Box(Modifier.fillMaxSize()) {
                                        // The page stays where it is under the lock, only covered: taken off the screen and
                                        // put back on unlock, a WebView came back blank (the owner caught it).
                                        BrowserScreen(watch)
                                        // A link Shared in to grab shows through the lock ([FilesLock.shareBypass]); anything else waits for the code.
                                        if (FilesLock.needed() && !FilesLock.shareBypass) LockedPage(Tab.BROWSER, "The Browser")
                                    } }
                                }
                            }
                        }
                    }
                    stack.forEachIndexed { i, page ->
                        val k = t.name + "/" + keyOf(i, page)
                        key(k) {
                            val top = active && i == stack.lastIndex
                            Layer(shown = top, z = if (active) 2f + i else 0f, opaque = true, gradient = page is Page.Detail || page is Page.Person || page is Page.Catalog || page is Page.Top || page is Page.WatchOrders || page is Page.WatchOrder) {
                                CompositionLocalProvider(LocalShown provides top) {
                                    holder.SaveableStateProvider(k) {
                                        when (page) {
                                            is Page.Detail -> DetailScreen(page.title, watch, onOrder = openOrder, onOpen = openTitle, onPerson = { pages.add(Page.Person(it.id, it.name)) }, onBack = ::pop)
                                            is Page.Person -> PersonScreen(page.id, page.name, onOpen = openTitle, onBack = ::pop)
                                            is Page.Top -> TopScreen(page.kind, onOpen = openTitle, onBack = ::pop)
                                            is Page.Catalog -> CatalogScreen(page.shelf, onOpen = openTitle, onBack = ::pop)
                                            Page.Downloads -> DownloadsScreen(watch, onBack = ::pop)
                                            Page.Files -> FilesScreen(watch, onBack = ::pop)
                                            Page.Addons -> AddonsScreen(watch, onBack = ::pop)
                                            Page.WatchOrders -> WatchOrdersScreen(onOpen = openOrder, onBack = ::pop)
                                            is Page.WatchOrder -> WatchOrderScreen(page.order, watch, onOpen = openTitle, onBack = ::pop)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // The tabs' content moved, not rebuilt, when the phone turns (upright: under the floating bar; sideways: beside the
    // rail): a video playing in Tube, a page's scroll and everything typed carry over instead of starting again.
    val host = remember { androidx.compose.runtime.movableContentOf { content: @Composable () -> Unit -> content() } }

    // Another tab: its own stack, as it was left. The tab you're on, tapped again: back to its start.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val choose: (Tab) -> Unit = { t ->
        // Whatever was being typed in (Search, the Browser's address) lets go of the keyboard and its cursor: left
        // focused in a hidden tab, its cursor and "Select all" showed up over Home's picture (the owner caught it).
        focus.clearFocus(force = true)
        keyboard?.hide()
        // Library and Files behind the code (Settings → Lock): its row opens on top of the tab bar first.
        if (FilesLock.locks(t)) FilesLock.ask(t)
        else {
            // A pin pad left open for Files goes with the move elsewhere: it isn't carried onto the next tab.
            FilesLock.dismiss()
            if (t == tab) clearPages() else tab = t
        }
    }
    /** The tab bar's ＋: a link copied elsewhere, to download. */
    // Locked again whenever the app goes to the background.
    val shellLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(shellLifecycle) {
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) FilesLock.backgrounded() }
        shellLifecycle.addObserver(watcher)
        onDispose { shellLifecycle.removeObserver(watcher) }
    }
    // Any other way the tab changes (a link, a notification): the same.
    LaunchedEffect(tab) { focus.clearFocus(force = true) }
    // Combining the two web tabs is there to free a slot, and "Show every tab" has slots to spare — two rows of four for
    // seven tabs left an empty square beside the gear (the owner caught it). So all-tabs wins and the Browser takes that
    // square back. The setting itself is untouched, and comes back the moment the bar drops to its one row of six.
    val combineWeb = settings.navCombineWeb && !settings.navAllTabs
    val combineSourcesSettings = settings.navCombineSourcesSettings && settings.navStyle == "split_sources" && !settings.navAllTabs
    val effectiveSplitSources = settings.navStyle == "split_sources" && combineSourcesSettings
    // When the YouTube/Browser slot is combined, keep it pointed at whichever web tab you're on, by whatever route you
    // reached it (a tap, a deep link, the mini-player) — so the one slot's icon always matches where you are.
    LaunchedEffect(tab) { if (combineWeb) NavWebSlot.show(tab) }
    // Settings → Lock → Immediately: going to another tab or page locks it again (the owner's choice).
    LaunchedEffect(tab, pages.size) {
        // A code asked for a tab we've since moved away from (by a route other than the tab bar — a deep link, Back, the
        // mini-player) is stale: put the pad away so it doesn't linger in the nav over Home (the owner caught it).
        if (FilesLock.asking != null && FilesLock.asking != tab) FilesLock.dismiss()
        FilesLock.left(tab)
    }
    // Incognito stays unseen outside the app too (the owner's choice): while an incognito tab is on screen, the window
    // is marked secure — no screenshots, and the recents preview shows blank. Cleared the moment you leave it.
    val secret = tab == Tab.BROWSER && pages.isEmpty() && Browser.tab.incognito
    val secureCtx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(secret) {
        var c: Context? = secureCtx
        while (c != null && c !is android.app.Activity) c = (c as? android.content.ContextWrapper)?.baseContext
        val window = (c as? android.app.Activity)?.window ?: return@LaunchedEffect
        if (secret) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    // The fixed "bar" nav styles (gradient and plain) make the Browser's bottom nav ride the page's scroll the way the
    // floating pill already does (the owner's ask): it's up while a page is blank or still painting, so there's always a
    // way off the tab, then slides away as the page is read down and comes back on the way up. Kept above the nav-style
    // branches so both bar looks share it; the pill style has its own pillShown and leaves this untouched.
    var browserNavShown by remember { mutableStateOf(true) }
    LaunchedEffect(tab, Browser.url, Browser.painted, Browser.loading) {
        if (tab == Tab.BROWSER) browserNavShown = Browser.url.isBlank() || Browser.loading || !Browser.painted
    }
    val browserTabNow by androidx.compose.runtime.rememberUpdatedState(tab)
    LaunchedEffect(Unit) {
        launch { androidx.compose.runtime.snapshotFlow { Browser.goingUp }.drop(1).collect { if (browserTabNow == Tab.BROWSER) browserNavShown = true } }
        androidx.compose.runtime.snapshotFlow { Browser.goingDown }.drop(1).collect { if (browserTabNow == Tab.BROWSER && Browser.url.isNotBlank() && Browser.painted) browserNavShown = false }
    }

    /** The nav's filter pill sheet: which source the app's stream searches ask. */
    var sourceFilter by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        if (isWide()) {
            // A side rail, nothing along the foot: anything resting on a bottom bar has none to clear here.
            androidx.compose.runtime.SideEffect { NavBar.noBottomBar() }
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))) {
                NavRail(tab, me, choose, onProfile = { switching = true }, combineWeb = settings.navCombineWeb)
                Box(Modifier.weight(1f).fillMaxHeight()) { host(body) }
            }
        } else if (settings.navStyle == "pill" || settings.navStyle == "capsule" || settings.navStyle == "split" || settings.navStyle == "split_sources") {
            // The pages run to the bottom edge; the pill floats over them. It slides away while the page is scrolled
            // down — so the last items are never under it — and back the moment it's scrolled up (or a tab changes).
            var pillShown by remember { mutableStateOf(true) }
            // Web pages and YouTube (the owner's choice): the bar stays away — at rest too — and comes only while the
            // page is moved back up, so it never covers what's being read on the way down. A blank Browser tab has
            // nothing to cover: there it shows. Everywhere else, as before: away while moving, back once at rest.
            val reveal = tab == Tab.BROWSER || tab == Tab.YOUTUBE
            val revealNow by androidx.compose.runtime.rememberUpdatedState(reveal)
            // Both reveal tabs enter with the nav showing, so there's always a way off them — the owner caught a black or
            // not-yet-painted Browser page, and YouTube with or without content, stranding them with no bar and nothing to
            // scroll to bring it back. The nav then hides as they read down into content and comes back on the way up.
            val browserLocked = FilesLock.needed() && !FilesLock.shareBypass
            LaunchedEffect(tab, browserLocked) {
                pillShown = when (tab) {
                    Tab.BROWSER -> browserLocked || Browser.url.isBlank() || !Browser.painted
                    Tab.YOUTUBE -> true
                    else -> true
                }
            }
            // While a Browser page is locked, blank, still loading, or a dead black page that never painted, keep the nav up;
            // once it paints and is unlocked, let it slide away so the page is read full-height.
            LaunchedEffect(Browser.url, Browser.painted, Browser.loading, browserLocked) {
                if (tab == Tab.BROWSER) pillShown = browserLocked || Browser.url.isBlank() || Browser.loading || !Browser.painted
            }
            // The page's way, read outside composition: read here, each step of a page's scroll recomposed the whole shell.
            val tabNow by androidx.compose.runtime.rememberUpdatedState(tab)
            LaunchedEffect(Unit) {
                launch { androidx.compose.runtime.snapshotFlow { Browser.goingUp }.drop(1).collect { if (tabNow == Tab.BROWSER) pillShown = true } }
                // YouTube follows its feed the same way the Browser follows its page (its nested scroll didn't drive the bar).
                launch { androidx.compose.runtime.snapshotFlow { FeedScroll.up }.drop(1).collect { if (tabNow == Tab.YOUTUBE) pillShown = true } }
                launch { androidx.compose.runtime.snapshotFlow { FeedScroll.down }.drop(1).collect { if (tabNow == Tab.YOUTUBE) pillShown = false } }
                androidx.compose.runtime.snapshotFlow { Browser.goingDown }.drop(1).collect { if (tabNow == Tab.BROWSER && !(FilesLock.needed() && !FilesLock.shareBypass) && Browser.url.isNotBlank() && Browser.painted) pillShown = false }
            }
            // Hidden only while a page is actually moving (either way, a fling included); back as soon as it rests.
            // A page with nothing to scroll never moves, so the bar never leaves.
            var moved by remember { mutableIntStateOf(0) }
            LaunchedEffect(moved) {
                if (moved == 0 || reveal) return@LaunchedEffect
                kotlinx.coroutines.delay(350)
                pillShown = true
            }
            val watchScroll = remember {
                object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                    override fun onPostScroll(
                        consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
                    ): androidx.compose.ui.geometry.Offset {
                        if (revealNow) {
                            // Down the page (the finger going up, reading on): the bar slides away, over nothing. A swipe
                            // down the screen (the page scrolled back up), or a pull-down at the top: it comes back. The
                            // same for the Browser and YouTube now (the owner's ask: show on a swipe down, hide on a swipe up).
                            if (consumed.y < -2f) pillShown = false
                            else if (consumed.y > 2f || available.y > 8f) pillShown = true
                        } else if (kotlin.math.abs(consumed.y) > 2f) {
                            pillShown = false
                            moved++
                        }
                        return androidx.compose.ui.geometry.Offset.Zero
                    }
                }
            }
            // What the bar's "Glass" look blurs: everything drawn under it — except on the Browser's tab. The blur draws the
            // screen a second time, off-screen, every frame, and a web page drawn that way comes out as blank frames on many
            // phones: the Browser's flicker. There the bar is its solid frosted self.
            val haze = dev.chrisbanes.haze.rememberHazeState()
            val glass = NavGlass.glass && tab != Tab.BROWSER
            Box(Modifier.fillMaxSize().nestedScroll(watchScroll)) {
                Box(Modifier.fillMaxSize().then(if (glass) Modifier.hazeSource(haze) else Modifier)) {
                    // The page is a haze source while glass is on, so an overlay over it (the trailer mini player) can blur it too.
                    androidx.compose.runtime.CompositionLocalProvider(LocalNavHaze provides haze.takeIf { glass }) { host(body) }
                }
                // The pin row has no X (the owner's choice): a tap outside the bar puts it away — but only when the code
                // isn't actually required (the saved-list peek); a real lock stays until the code is right, so a tap can't
                // dismiss the pad and strand the locked page (the owner caught the Browser's pad not coming back).
                if (FilesLock.asking != null && !FilesLock.needed()) Box(
                    Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                        FilesLock.dismiss()
                        keyboard?.hide()
                    },
                )
                // The nav rides the scroll in the Browser too (the owner's ask: it shows on a swipe down and hides on the
                // way down the page), the same as YouTube — pillShown already follows the Browser's scroll. The code pad is
                // its own sheet now (not a row in this bar), so the nav just steps aside for it like any other sheet.
                // The filter pill rests on this bar, so it comes and goes with it.
                androidx.compose.runtime.SideEffect { NavBar.shown = pillShown; NavBar.docked = false }
                AnimatedVisibility(
                    pillShown && OpenSheets.count == 0,
                    Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
                ) {
                // Gradient: no bar of its own — the page runs under plain icons, and a black scrim rising from the bottom
                // of the content makes them pop (the owner's choice). The other looks are the framed floating pill.
                if (NavGlass.gradient) GradientBar(tab, choose, allTabs = settings.navAllTabs, combineWeb = combineWeb)
                else PillBar(tab, choose, haze = haze.takeIf { glass }, allTabs = settings.navAllTabs, combineWeb = combineWeb, capsule = settings.navStyle == "capsule" || settings.navStyle == "split" || settings.navStyle == "split_sources", split = settings.navStyle == "split" || settings.navStyle == "split_sources", splitSources = effectiveSplitSources, combineSourcesSettings = combineSourcesSettings, monoPipes = settings.monoPipes, onOpenSources = { sourceFilter = true })
            }
                // A Tube video dropped down keeps playing here, above the bar; a tap opens it again in Tube.
                if (TubeSession.playing.isEmpty()) TubeMiniPlayer(onOpen = { tab = Tab.YOUTUBE; TubeSession.expand() })
            }
        } else if (NavGlass.gradient) {
            // Gradient with the fixed bar: the page runs to the bottom edge and the plain icons sit over it on a black
            // scrim, same as the floating look (the owner's choice: no bar background anywhere in Gradient).
            Box(Modifier.fillMaxSize()) {
                androidx.compose.runtime.SideEffect { NavBar.shown = true; NavBar.docked = false }
                host(body)
                // The Browser's nav floats over the page and rides its scroll (the owner's ask), like the floating pill;
                // every other tab keeps the fixed bar.
                if (tab == Tab.BROWSER) AnimatedVisibility(
                    browserNavShown && OpenSheets.count == 0,
                    Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
                ) { GradientBar(tab, choose, allTabs = settings.navAllTabs, combineWeb = combineWeb) }
                // Gradient's bar has no surface, so the page runs under it — which meant it also sat on top of an open
                // sheet and swallowed the buttons along its foot (the owner caught this on "Download season"). It steps
                // aside for a sheet now, the same as the floating pill does.
                else AnimatedVisibility(
                    OpenSheets.count == 0,
                    Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
                ) { GradientBar(tab, choose, allTabs = settings.navAllTabs, combineWeb = combineWeb) }
            }
        } else if (tab == Tab.BROWSER) {
            // The Browser browses full-screen with its nav floating over the page and riding its scroll (the owner's ask),
            // rather than the fixed bar standing down and leaving no way off the tab.
            Box(Modifier.fillMaxSize()) {
                androidx.compose.runtime.SideEffect { NavBar.docked = false }
                host(body)
                AnimatedVisibility(
                    browserNavShown && OpenSheets.count == 0,
                    Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
                ) { TabBar(tab, choose, allTabs = settings.navAllTabs, labels = settings.navLabels, combineWeb = combineWeb) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                androidx.compose.runtime.SideEffect { NavBar.shown = true; NavBar.docked = true }
                Box(Modifier.weight(1f).fillMaxWidth()) { host(body) }
                TabBar(tab, choose, allTabs = settings.navAllTabs, labels = settings.navLabels, combineWeb = combineWeb)
            }
        }

        // The Undo strip for a held delete, over everything, just above the nav (the owner's ask, as Grabber's).
        UndoStrip(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (tab == Tab.BROWSER) 16.dp else 92.dp))

        // Which addon or plugin the app's stream searches ask, as CloudStream's home has it. It lives out here with
        // the nav rather than on one page, so it follows the bar across every tab — but not YouTube or the Browser
        // (the owner's ask: neither reads the app's sources), and not over a sheet, which the bar steps aside for.
        FloatingSourceFilter(!effectiveSplitSources && tab != Tab.YOUTUBE && tab != Tab.BROWSER && OpenSheets.count == 0) { sourceFilter = true }
        if (sourceFilter) StreamSourceSheet({ sourceFilter = false }) {}

        if (AddLink.open) AddLinkSheet { AddLink.open = false }
        // A link Shared to WatchHub, or copied and opened here: its grab sheet, over everything, straight to the formats.
        PageGrab.page?.let { url -> if (!Kids.on) SaveSheet(url, PageGrab.name.take(70), null, onDone = { PageGrab.clear() }) else PageGrab.clear() }
        // The code pad is always its own sheet now (the owner's choice: no pin row in the bottom nav). The locked page's
        // green "Tap to unlock" brings it up; dismissing it just returns to that page, so a real lock is never stranded.
        if (FilesLock.asking != null || FilesLock.askingAction) {
            BottomSheet("Code", onDismiss = { FilesLock.dismiss() }) { CodeRow(onOpen = choose) }
        }

        // A slim strip along the very top, its face reaching up behind the status bar (it pads itself below it).
        UpdateCard(watch, Modifier.align(Alignment.TopCenter))

        if (watch.phase == Phase.INSPECTING) Opening(watch)

        watch.choose?.let { (item, meta) ->
            Sheet(
                title = "Which file?",
                options = meta.files.filter { it.isVideo }.map { Option(it.index, it.name, bytes(it.size)) },
                selected = null,
                empty = "This torrent holds no video.",
                onPick = { watch.pick(item, meta, it) },
                onDismiss = { watch.choose = null },
            )
        }

        // An addon decides what the app is offered to play, so one from a link is added only on a yes.
        captured?.let { raw ->
            Sheet(
                title = titleOf(raw).ifBlank { "This torrent" },
                options = listOf(
                    Option("stream", "Stream now", "Starts playing while it downloads", icon = L.drawable.lucide_ic_play),
                    Option("download", "Download", "Kept on this phone — see the Downloads tab", icon = R.drawable.ic_download, iconTint = Ink.download),
                    Option("", "Cancel", icon = L.drawable.lucide_ic_x),
                ),
                selected = null,
                onPick = { pick ->
                    captured = null
                    AppScope.launch {
                        val path = runCatching { withContext(Dispatchers.IO) { watch.engine.importSource(raw) } }
                            .getOrElse { return@launch watch.fail(it.message ?: "Couldn't read that torrent.") }
                        when (pick) {
                            "stream" -> watch.resume(History.put(Item(path, titleOf(raw), System.currentTimeMillis())))
                            "download" -> {
                                Downloads.add(DownloadJob(uri = path, title = titleOf(raw), titleName = null, poster = null, imdb = null, kind = null, tags = emptyList()))
                                watch.notes.tryEmit("Downloading ${titleOf(raw)} — see Downloads")
                            }
                        }
                    }
                },
                onDismiss = { captured = null },
            )
        }

        pendingAddon?.let { link ->
            Sheet(
                title = "Add this addon?",
                options = listOf(
                    Option(true, "Add ${addonHost(link) ?: "this addon"}", "Only add addons you trust: it chooses what you are offered to play.", icon = L.drawable.lucide_ic_plus),
                    Option(false, "Cancel", icon = L.drawable.lucide_ic_x),
                ),
                selected = null,
                onPick = { yes ->
                    pendingAddon = null
                    if (yes) AppScope.launch {
                        watch.notes.tryEmit(runCatching { Addons.add(link) }.fold({ "Added ${it.name} — see the Addons tab" }, { it.message ?: "Couldn't add that addon" }))
                    }
                },
                onDismiss = { pendingAddon = null },
            )
        }

        // The TV asked for the addons: asked first, since their links can carry the viewer's keys.
        sendTo?.let { to ->
            val all = sendAll
            val n = Addons.list.value.size
            val tv = to.substringAfter("//").substringBefore(':')
            // "" cancels, "*" is everything, "addons" the addon list alone; the rest are Backup.GROUPS' labels.
            Sheet(
                title = if (all) "What should the TV copy?" else "Copy your addons to the TV?",
                options = if (all) {
                    Backup.GROUPS.keys.map { Option(it, it, "Replaces the TV's, for this profile", icon = L.drawable.lucide_ic_upload) } +
                        Option("*", "Everything", "All of the above", icon = L.drawable.lucide_ic_layers) + Option("", "Cancel", icon = L.drawable.lucide_ic_x)
                } else {
                    listOf(
                        Option("addons", if (n == 0) "No addons on this phone yet" else "Send $n addon${if (n == 1) "" else "s"}", tv, icon = L.drawable.lucide_ic_upload),
                        Option("", "Cancel", icon = L.drawable.lucide_ic_x),
                    )
                },
                selected = null,
                onPick = { pick ->
                    sendTo = null
                    sendAll = false
                    val body = when {
                        pick.isEmpty() || pick == "addons" && n == 0 -> null
                        pick == "addons" -> Addons.linksJson()
                        pick == "*" -> Backup.export()
                        else -> Backup.export(only = Backup.GROUPS[pick])
                    }
                    if (body != null) AppScope.launch {
                        watch.notes.tryEmit("Sending to the TV…")
                        // The TV fetches each addon before it answers: give it time.
                        runCatching { Net.postForm(to, mapOf("key" to body), 120_000) }
                            .onSuccess { page ->
                                val said = Regex("<p class=note>(.*?)</p>").find(page)?.groupValues?.get(1)?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&amp;", "&")
                                watch.notes.tryEmit(said ?: "Sent to the TV")
                            }
                            .onFailure { watch.notes.tryEmit("Couldn't reach the TV — is the phone on the same Wi-Fi?") }
                    }
                },
                onDismiss = { sendTo = null; sendAll = false },
            )
        }
    }
}

/** Portrait: the tabs along the bottom, the one you are on white with the TV rail's red tick. */
@Composable
private fun TabBar(tab: Tab, onTab: (Tab) -> Unit, allTabs: Boolean, labels: Boolean, combineWeb: Boolean) {
    // All tabs: two rows of four, with their labels (eight don't fit one row on a phone). The compact default: one row of
    // six, labels on or off (Settings → Appearance → Tab labels).
    val rows = if (allTabs) navTabs(true, combineWeb).chunked(4) else listOf(navTabs(false, combineWeb))
    // Two-row mode keeps cells a quarter wide (a kids profile's short row then pads with spacers); the one-row compact
    // bar spreads however many tabs it has across the full width, so a combined web slot leaves no trailing gap.
    val perRow = if (allTabs) 4 else (rows.firstOrNull()?.size ?: 6)
    val withLabels = allTabs || labels
    Column(
        // A little room above and below the icons so the flat bar isn't cramped against its edges (the owner's ask).
        Modifier.measuredBy().fillMaxWidth().background(Ink.bg)
            .grain().padding(top = 10.dp, bottom = 6.dp).navigationBarsPadding(),
    ) {
    rows.forEach { row ->
    Row(Modifier.fillMaxWidth().height(if (withLabels) 54.dp else 48.dp)) {
        row.forEach { t ->
            val on = t == tab
            val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
            Tap(
                { onTab(t) }, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp),
                onLongClick = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null,
                longClickLabel = if (shared) "Switch to ${NavWebSlot.other.label}" else null,
            ) {
                Box {
                    if (on) Box(Modifier.align(Alignment.TopCenter).width(22.dp).height(3.dp).clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)).background(Ink.accent))
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Lc(t.icon, tint = if (on) Ink.text else Ink.faint, size = if (t == Tab.YOUTUBE) 25.dp else 22.dp)
                        if (withLabels) Text(t.label, Modifier.padding(top = 3.dp), style = Type.meta.copy(fontSize = 11.sp, color = if (on) Ink.text else Ink.faint, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium))
                    }
                }
            }
        }
        // A short row (a kids profile has no Addons) keeps its cells the width of a full row's.
        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
    }
    }
    }
}

/**
 * The "Gradient" look: the nav has no surface of its own. The page runs full height behind it; plain icons sit at the
 * bottom over a black scrim that rises out of the page's foot, so they read over whatever is scrolling past (the owner's
 * choice — no capsule, no panel, no accent wash; white for the tab you're on, dimmed white for the rest). Honours "Show
 * every tab" (two rows of four) and the combined web slot (long-press swaps YouTube ⇄ Browser), same as the other looks.
 * The chosen tab carries the same accent tick above it as the flat bar does; the light/dark dot isn't here, since with no
 * bar around it the dot had nothing to sit in (the owner's ask).
 */
@Composable
private fun GradientBar(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier, allTabs: Boolean, combineWeb: Boolean) {
    val rows = if (allTabs) navTabs(true, combineWeb).chunked(4) else listOf(navTabs(false, combineWeb))
    val perRow = if (allTabs) 4 else (rows.firstOrNull()?.size ?: 6)
    Column(
        // The scrim fills the whole node — behind the system nav bar too (background before the inset) — fading from clear
        // at the top to near-black at the foot; the icons then get the nav-bar inset so they sit clear of it.
        // Less the 72dp of fade below: that run-up is transparent, so what a floating pill must clear is only the
        // icons and the inset under them, not the whole node.
        modifier.measuredBy(less = 72.dp).fillMaxWidth()
            // Eased, not a straight ramp: a plain two-stop fade climbs fast enough at the top that its onset reads as a
            // line across the page — invisible on a near-black page, plain on warm paper (the owner caught it there). It
            // stays near-clear through the first third and does its darkening low down, so there's no edge to see.
            .background(scrimDown(0.92f))
            .navigationBarsPadding()
            // This look has no bar under the icons, so they'd otherwise sit right on the screen's foot: 10dp lifts them
            // a notch clear of it (the owner's ask).
            // 72dp of run-up rather than 44: the longer the fade, the gentler its climb and the less there is to notice.
            .padding(top = 72.dp, bottom = 10.dp),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().height(if (allTabs) 50.dp else 56.dp)) {
                row.forEach { t ->
                    val on = t == tab
                    val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
                    Tap(
                        { onTab(t) }, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp),
                        onLongClick = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null,
                        longClickLabel = if (shared) "Switch to ${NavWebSlot.other.label}" else null,
                    ) {
                        Box {
                            // The accent tick over the tab you're on, the same mark the flat bar carries (the owner's ask:
                            // Gradient was the one dock without it).
                            if (on) Box(Modifier.align(Alignment.TopCenter).width(22.dp).height(3.dp).clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp)).background(Ink.accent))
                            val size = if (t == Tab.YOUTUBE) 27.dp else 24.dp
                            // A shadow under each glyph, so white icons still read over a pale frame of whatever is playing
                            // behind them (the owner's ask: this look has no bar to sit them on). The same icon drawn in
                            // black first, a hair down and to the right — Compose's own shadow follows a shape, not a
                            // glyph's outline, so it would do nothing for a line icon.
                            Lc(t.icon, Modifier.align(Alignment.Center).offset(x = 1.dp, y = 1.5.dp), tint = Color.Black.copy(alpha = 0.6f), size = size)
                            Lc(
                                t.icon, Modifier.align(Alignment.Center),
                                tint = if (on) Color.White else Color.White.copy(alpha = 0.55f), size = size,
                            )
                        }
                    }
                }
                // A short row (a kids profile has no Addons) keeps its cells a quarter wide.
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * The tabs floating over the page, as a music app's nav: a wide rounded panel, two rows of four icons, the chosen one
 * on a capsule of the accent. One flat colour a little lighter than the page's cards, with the grain over it, no rim.
 */
private fun Modifier.evenShadow(cornerDp: Float?, dark: Boolean): Modifier =
    this.drawBehind {
        val baseRadius = if (cornerDp == null) size.height / 2f else cornerDp.dp.toPx()
        val layers = if (dark) {
            listOf(10f to 0.05f, 7f to 0.06f, 4f to 0.08f, 2f to 0.10f)
        } else {
            // 12 finely stepped layers spread across 22dp (~0.048 peak alpha) so there's no harsh crease in light mode.
            (12 downTo 1).map { i ->
                val spread = 22f * (i / 12f)
                val t = 1f - (i - 1) / 12f
                spread to (0.002f + 0.0055f * t * t)
            }
        }
        for ((spreadDp, alpha) in layers) {
            val sp = spreadDp.dp.toPx()
            drawRoundRect(
                color = Color.Black.copy(alpha = alpha),
                topLeft = androidx.compose.ui.geometry.Offset(-sp, -sp),
                size = androidx.compose.ui.geometry.Size(size.width + sp * 2f, size.height + sp * 2f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(baseRadius + sp, baseRadius + sp),
            )
        }
    }

@Composable
private fun PillBar(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier, haze: dev.chrisbanes.haze.HazeState? = null, allTabs: Boolean, combineWeb: Boolean, capsule: Boolean = false, split: Boolean = false, splitSources: Boolean = false, combineSourcesSettings: Boolean = true, monoPipes: Boolean = false, onOpenSources: () -> Unit = {}) {
    // Dark: near pitch black, a breath above the page's own black, its parts toned down to match (the owner's choice:
    // dark, muted, nothing that clashes with the pages behind). Light: as it was.
    val isFrostedGrey = NavActive.style == "Frosted Grey"
    val isSubtle = NavActive.style == "Subtle"
    val face = when {
        isFrostedGrey && Ink.isAmoled -> Color(0xFF0F0F0F)
        isFrostedGrey && Ink.isDark -> Color(0xFF171717)
        isFrostedGrey && !Ink.isDark -> NavActive.fill.compositeOver(Ink.surface2)
        Ink.isAmoled -> Color(0xFF0A0A0A)
        Ink.isDark -> NAV_DARK
        else -> Ink.surface2
    }
    val activeFill = when {
        isSubtle -> if (Ink.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.045f)
        isFrostedGrey && Ink.isAmoled -> Color(0xFF242424)
        isFrostedGrey && Ink.isDark -> Color(0xFF2C2C2C)
        isFrostedGrey && !Ink.isDark -> Ink.surface2
        else -> NavActive.fill
    }
    // A very faint edge in the colour of the line between its rows (the owner's choice).
    val edge = Ink.text.copy(alpha = if (Ink.isDark) 0.05f else 0.08f)
    // The compact six in one squircle row is the default; "Show every tab" brings back the two-row panel below.
    if (!allTabs) return PillBarCompact(tab, onTab, modifier, haze, face, activeFill, edge, combineWeb, capsule, split, splitSources, combineSourcesSettings, monoPipes, onOpenSources)
    Column(
        // Just wider than the pages' content (16 dp in), clear of the screen's edges (the owner's choice).
        modifier.measuredBy().navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            // Dark: a shade lighter than the page. Light: a tint — near-white on the paper page, edged faintly —
            // so the bar stands apart in both (the owner's choice: light plays with tints as dark with shades).
            // Flat, no edge (the owner's choice). Light theme: a deeper paper than the page, so it reads apart from it.
            // Glass: what scrolls behind blurred and tinted with the bar's colour, part see-through (Settings → Appearance).
            .then(
                when {
                    NavGlass.glass && haze != null -> Modifier.hazeEffect(
                        haze,
                        dev.chrisbanes.haze.HazeStyle(
                            backgroundColor = Ink.bg, tint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.46f else 0.38f)),
                            blurRadius = 26.dp, noiseFactor = 0.06f, fallbackTint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.97f else 0.92f)),
                        ),
                    )
                    else -> Modifier.background(face).grain()
                },
            )
            .border(1.dp, edge, RoundedCornerShape(20.dp))
            // A little more room above, below and between the rows (the owner's choice).
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // No code row in the nav any more (the owner's choice): the pad is its own sheet, opened from the locked page's
        // green "Tap to unlock".
        navTabs(true, combineWeb).chunked(4).forEachIndexed { i, row ->
            // Between the two rows: a thin, quiet line, short of the panel's edges (the owner's choice: 90% wide). The ＋ for
            // a copied link moved to the Library's heading (the owner's choice), and the theme dot that used to sit at its
            // centre is now the sun/moon in the Stream sources sheet, which is reachable from nearly every page.
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth(0.9f).fillMaxHeight().background(edge))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                row.forEach { t ->
                    val on = t == tab
                    val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Tap(
                            { onTab(t) }, shape = RoundedCornerShape(14.dp),
                            onLongClick = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null,
                            longClickLabel = if (shared) "Switch to ${NavWebSlot.other.label}" else null,
                        ) {
                            Box(
                                // The chosen tab's capsule in the accent the viewer picked.
                                // Slim enough to stay clear of the line between the rows and the panel's top and bottom.
                                // Its colour as chosen in Settings → Appearance (frosted grey by default), with the app's grain.
                                Modifier.clip(RoundedCornerShape(11.dp)).background(if (on) activeFill else Color.Transparent)
                                    .then(if (on && NavActive.style == "Frosted Grey") Modifier.grain() else Modifier)
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) { Lc(t.icon, tint = if (on) NavActive.tint else Ink.muted, size = if (t == Tab.YOUTUBE) 27.dp else 24.dp) }
                        }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * The compact floating bar: the six tabs in one row on a squircle panel (rounded, but short of a full pill — the owner's
 * shape), with roomier padding. The light/dark dot rides the top-right corner of the Settings (gear) tab, like a badge.
 */
@Composable
private fun PillBarCompact(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier, haze: dev.chrisbanes.haze.HazeState?, face: Color, activeFill: Color, edge: Color, combineWeb: Boolean, capsule: Boolean = false, split: Boolean = false, splitSources: Boolean = false, combineSourcesSettings: Boolean = true, monoPipes: Boolean = false, onOpenSources: () -> Unit = {}) {
    val glassOn = NavGlass.glass && haze != null
    val pillActiveFill = when {
        NavActive.style == "Mono" -> if (Ink.isDark) Color.White else Color.Black
        glassOn && NavActive.style == "Subtle" -> if (Ink.isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.035f)
        glassOn && NavActive.style == "Frosted Grey" -> if (Ink.isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.10f)
        glassOn -> activeFill.copy(alpha = 0.78f)
        else -> activeFill
    }
    if (split) {
        val barHeight = 66.dp
        val bgMod: Modifier = when {
            NavGlass.glass && haze != null -> Modifier.hazeEffect(
                haze,
                dev.chrisbanes.haze.HazeStyle(
                    backgroundColor = Ink.bg, tint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.46f else 0.38f)),
                    blurRadius = 26.dp, noiseFactor = 0.06f, fallbackTint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.97f else 0.92f)),
                ),
            )
            NavGlass.glass -> Modifier.background(face.copy(alpha = if (Ink.isDark) 0.62f else 0.52f))
            else -> Modifier.background(face).grain()
        }
        val mainTabs = if (splitSources) {
            if (combineSourcesSettings) navTabs(false, combineWeb).filter { it != Tab.SETTINGS } else navTabs(false, combineWeb)
        } else {
            navTabs(false, combineWeb).filter { it != Tab.SEARCH }
        }
        val searchOn = tab == Tab.SEARCH
        var pipePulse by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        Row(
            modifier.measuredBy().navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 12.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).height(barHeight).clip(RoundedCornerShape(50)).then(bgMod).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                mainTabs.forEach { t ->
                    val on = t == tab
                    val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
                    val longAction: (() -> Unit)? = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null
                    val longLabel: String? = if (shared) "Switch to ${NavWebSlot.other.label}" else null
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Tap(
                            { onTab(t) }, shape = RoundedCornerShape(50),
                            onLongClick = longAction,
                            longClickLabel = longLabel,
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(if (on) pillActiveFill else Color.Transparent)
                                    .then(if (on && NavActive.style == "Frosted Grey" && !glassOn) Modifier.grain() else Modifier)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) { Lc(t.icon, tint = if (on) NavActive.tint else Ink.muted, size = when (t) { Tab.YOUTUBE -> 31.dp; Tab.HOME -> 30.dp; else -> 28.dp }) }
                        }
                    }
                }
            }
            Box(Modifier.size(barHeight)) {
                if (splitSources) {
                    val spread = remember(pipePulse) { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(pipePulse) {
                        spread.snapTo(0f)
                        kotlinx.coroutines.delay(60)
                        spread.animateTo(
                            targetValue = 1f,
                            animationSpec = androidx.compose.animation.core.spring(
                                dampingRatio = 0.58f,
                                stiffness = 220f,
                            ),
                        )
                    }
                    val step = 10.dp * spread.value
                    val settingsOn = combineSourcesSettings && tab == Tab.SETTINGS
                    Tap(
                        { pipePulse++; onOpenSources() },
                        Modifier.fillMaxSize(),
                        shape = CircleShape,
                        onLongClick = if (combineSourcesSettings) ({ onTab(Tab.SETTINGS) }) else null,
                        longClickLabel = if (combineSourcesSettings) "Open Settings" else null,
                    ) {
                        Box(
                            Modifier.fillMaxSize().then(bgMod),
                            contentAlignment = Alignment.Center,
                        ) {
                            val monoTint = if (settingsOn) NavActive.tint else Ink.muted
                            Box(Modifier.width(34.dp).height(30.dp), contentAlignment = Alignment.Center) {
                                Box(Modifier.offset(x = -step).width(3.5.dp).height(26.dp).background(if (monoPipes) monoTint else Color(0xFFFF4D6D), RoundedCornerShape(1.dp)))
                                Box(Modifier.width(3.5.dp).height(26.dp).background(if (monoPipes) monoTint else Color(0xFFFFB703), RoundedCornerShape(1.dp)))
                                Box(Modifier.offset(x = step).width(3.5.dp).height(26.dp).background(if (monoPipes) monoTint else Color(0xFF00D4AA), RoundedCornerShape(1.dp)))
                            }
                        }
                    }
                } else {
                    Tap(
                        { onTab(Tab.SEARCH) },
                        Modifier.fillMaxSize(),
                        shape = CircleShape,
                    ) {
                        val searchMonoOn = searchOn && NavActive.style == "Mono"
                        Box(
                            Modifier.fillMaxSize().then(if (searchMonoOn) Modifier.background(pillActiveFill) else bgMod),
                            contentAlignment = Alignment.Center,
                        ) {
                            Lc(Tab.SEARCH.icon, tint = if (searchOn) NavActive.tint else Ink.muted, size = 26.dp)
                        }
                    }
                }
            }
        }
        return
    }
    // Soft squircle by default, or a full stretched capsule when chosen in Settings → Appearance.
    val shape = if (capsule) RoundedCornerShape(50) else RoundedCornerShape(26.dp)
    val sidePad = if (capsule) 10.dp else 12.dp
    Box(
        // Clear of the screen's edges, stretched slightly wider in capsule mode to match the other nav variants.
        modifier.measuredBy().navigationBarsPadding().padding(start = sidePad, end = sidePad, bottom = 12.dp).fillMaxWidth()
            .clip(shape)
            .then(
                when {
                    NavGlass.glass && haze != null -> Modifier.hazeEffect(
                        haze,
                        dev.chrisbanes.haze.HazeStyle(
                            backgroundColor = Ink.bg, tint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.46f else 0.38f)),
                            blurRadius = 26.dp, noiseFactor = 0.06f, fallbackTint = dev.chrisbanes.haze.HazeTint(face.copy(alpha = if (Ink.isDark) 0.97f else 0.92f)),
                        ),
                    )
                    else -> Modifier.background(face).grain()
                },
            )
            // Same generous height; slightly wider horizontal padding in capsule mode.
            .padding(horizontal = if (capsule) 16.dp else 12.dp, vertical = if (capsule) 14.dp else 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            navTabs(false, combineWeb).forEach { t ->
                val on = t == tab
                val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // A wrapper sized to the icon's squircle rather than the full-width tab slot, so a badge on a tab
                    // hangs off that icon's own corner instead of floating out by the bar's edge (the owner's ask).
                    Box(contentAlignment = Alignment.Center) {
                        val activeShape = if (capsule) RoundedCornerShape(50) else RoundedCornerShape(13.dp)
                        val tapShape = if (capsule) RoundedCornerShape(50) else RoundedCornerShape(15.dp)
                        Tap(
                            { onTab(t) }, shape = tapShape,
                            onLongClick = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null,
                            longClickLabel = if (shared) "Switch to ${NavWebSlot.other.label}" else null,
                        ) {
                            Box(
                                // The chosen tab's filled indicator, rounded to match the bar shape.
                                Modifier.clip(activeShape).background(if (on) pillActiveFill else Color.Transparent)
                                    .then(if (on && NavActive.style == "Frosted Grey" && !glassOn) Modifier.grain() else Modifier)
                                    .padding(horizontal = if (capsule) 14.dp else 12.dp, vertical = if (capsule) 8.dp else 9.dp),
                                contentAlignment = Alignment.Center,
                            ) { Lc(t.icon, tint = if (on) NavActive.tint else Ink.muted, size = when (t) { Tab.YOUTUBE -> 28.dp; Tab.HOME -> 27.dp; else -> 25.dp }) }
                        }
                    }
                }
            }
        }
    }
}

/** The floating tab bar in the dark theme: near pitch black, just above the page's #0A0A0A so it still reads apart. */
internal val NAV_DARK = Color(0xFF0E0E0E)

/** A tab announced but not built yet: its icon, its name, and a line saying it's coming. */
@Composable
private fun ComingSoon(t: Tab) {
    Box(Modifier.fillMaxSize().background(Ink.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(Ink.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Lc(t.icon, tint = Ink.accent, size = 32.dp)
            }
            Text(t.label, Modifier.padding(top = 18.dp), style = Type.display)
            Text("Coming soon.", Modifier.padding(top = 6.dp), style = Type.body.copy(color = Ink.muted), textAlign = TextAlign.Center)
        }
    }
}

/** Landscape: the TV's collapsed rail down the left — avatar on top, the tabs in the middle. */
@Composable
private fun NavRail(tab: Tab, who: Profile, onTab: (Tab) -> Unit, onProfile: () -> Unit, combineWeb: Boolean) {
    Column(
        // Eight tabs are taller than a phone held sideways: the rail scrolls, centred when they fit.
        Modifier.width(76.dp).fillMaxHeight().background(Ink.bg).grain().statusBarsPadding()
            .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // No avatar here either (the owner's choice): profiles are switched from Settings.
        navTabs(true, combineWeb).forEach { t ->
            val on = t == tab
            val shared = combineWeb && (t == Tab.YOUTUBE || t == Tab.BROWSER)
            Tap(
                { onTab(t) }, Modifier.fillMaxWidth().height(54.dp), RoundedCornerShape(0.dp),
                onLongClick = if (shared) ({ val next = NavWebSlot.other; NavWebSlot.swap(); onTab(next) }) else null,
                longClickLabel = if (shared) "Switch to ${NavWebSlot.other.label}" else null,
            ) {
                Box {
                    if (on) Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(Ink.accent))
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Lc(t.icon, tint = if (on) Ink.text else Ink.faint, size = if (t == Tab.YOUTUBE) 25.dp else 22.dp)
                        Text(t.label, Modifier.padding(top = 3.dp), style = Type.meta.copy(fontSize = 11.sp, color = if (on) Ink.text else Ink.faint, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium))
                    }
                }
            }
        }
    }
}

/** Resolving a torrent is a DHT round trip — seconds. Say so, over the title's own art. */
@Composable
private fun Opening(watch: Watch) {
    BackHandler { watch.cancel() }
    val title = watch.title
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        title?.art?.let {
            Artwork(it, title.title, Modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(18.dp) else Modifier))
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)))
        Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (title != null) TitleMark(title, Modifier.widthIn(max = 320.dp).padding(bottom = 28.dp), maxHeight = 80.dp)
            Spinner()
            // White on the blacked-out art, whatever the page's palette.
            Text("Opening…", Modifier.padding(top = 18.dp), style = Type.title.copy(color = Color.White))
            Text("Finding peers and reading the file list", Modifier.padding(top = 4.dp), style = Type.meta.copy(color = Color.White.copy(alpha = 0.7f)), textAlign = TextAlign.Center)
        }
        BackButton { watch.cancel() }
    }
}

@Composable
private fun Toast(watch: Watch) {
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        watch.notes.collect {
            note = it
            launch {
                delay(6000)
                if (note == it) note = null
            }
        }
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 100.dp, start = EDGE, end = EDGE), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(note != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
            PathText(
                note.orEmpty(),
                Modifier.widthIn(max = 520.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                style = Type.label.copy(
                    fontWeight = FontWeight.SemiBold,
                    shadow = androidx.compose.ui.graphics.Shadow(
                        color = if (Ink.isDark) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.85f),
                        offset = androidx.compose.ui.geometry.Offset(0f, 1.5f),
                        blurRadius = 6f,
                    ),
                ),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Whether the screen reading it is the one in view: a hidden tab's Back handling stays out of the way. */
val LocalShown = androidx.compose.runtime.compositionLocalOf { true }

/**
 * The nav bar's frosted-glass backdrop (Settings → Appearance → Glass), when it is on, so an overlay over the page —
 * the trailer mini player — can blur the same way; null when glass is off or the page isn't a haze source.
 */
val LocalNavHaze = androidx.compose.runtime.compositionLocalOf<dev.chrisbanes.haze.HazeState?> { null }

/**
 * The YouTube feed's scroll, bumped each way as it moves, so the floating nav follows it exactly as the Browser's own
 * [Browser.goingUp]/[Browser.goingDown] signal does — the shell collects these to show the bar on a swipe down the
 * screen and hide it on the way down the page (the owner's ask: YouTube must behave like the Browser).
 */
object FeedScroll {
    var up by androidx.compose.runtime.mutableIntStateOf(0)
    var down by androidx.compose.runtime.mutableIntStateOf(0)
}

/** A hidden tab under the one in view: no tap or swipe reaches it. */
private fun Modifier.blockTouches() = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/** One screen in the stack: drawn and touchable only when [shown], kept composed (and its state with it) when not. */
@Composable
private fun Layer(shown: Boolean, z: Float, opaque: Boolean = false, fade: Boolean = true, gradient: Boolean = false, content: @Composable () -> Unit) {
    val faded by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 220 else 120), label = "layer")
    // [fade] off: shown or not at once. A WebView inside a layer being faded is drawn off-screen first, and on many
    // phones that comes out as blank frames — the flicker the owner saw opening the Browser on a page.
    val alpha = if (fade) faded else if (shown) 1f else 0f
    // The graphicsLayer is applied ONLY while this layer is partly transparent (fading, or hidden at 0). A WebView
    // inside a Compose graphicsLayer renders as a blank white page on many phones even at full opacity, because the
    // layer's RenderNode doesn't composite the WebView's own hardware draw — this was the Browser's every-site blank
    // page (the URL loaded, nothing painted). At full opacity we drop the layer entirely so the WebView draws straight
    // to the window; zIndex keeps the stacking order on its own, without needing a layer.
    Box(
        Modifier.fillMaxSize().zIndex(z)
            .then(if (alpha >= 0.999f) Modifier else Modifier.graphicsLayer { this.alpha = alpha })
            .then(if (opaque) Modifier.background(Ink.bg).then(if (gradient) Modifier.posterGradient() else Modifier).grain() else if (gradient) Modifier.posterGradient() else Modifier)
            .then(if (shown) Modifier else Modifier.blockTouches()),
    ) { content() }
}

