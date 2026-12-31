package com.torrentviewer.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.torrentviewer.core.Kv
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Something playable or downloadable a page loaded: a video file, a stream, audio, a document. */
data class Sniffed(
    val url: String, val kind: String, val page: String, val title: String,
    /** The headers the page itself sent for it (Referer, Origin): a player in an embed checks its own. */
    val headers: Map<String, String> = emptyMap(),
    /** Second line, as 1DM shows it: resolution, length, size; or what it is ("Preview clip"). */
    val detail: String = "",
)

/**
 * One browser tab: its own page, history and finds. [incognito]: its pages aren't kept in history, and its cookies,
 * sign-ins, site storage and cache live apart from the other tabs' and are forgotten when the last such tab closes.
 */
class BTab(val id: Long, val incognito: Boolean = false) {
    @SuppressLint("StaticFieldLeak")
    var web: WebView? = null
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var loading by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    /** Whether the page has actually painted something (onPageCommitVisible): false while it's blank, loading or a dead
     *  black page, so the shell can bring its nav back rather than strand the viewer with nothing on screen and no bar. */
    var painted by mutableStateOf(false)
    var blocked by mutableIntStateOf(0)
    val found = mutableStateListOf<Sniffed>()
    /** A stream's quality playlists already listed under it as "1080p", so they aren't listed again bare. */
    val children: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    @Volatile var ua: String = ""
    /** A jump to another site that was stopped, offered with "Open anyway". */
    var stopped by mutableStateOf<String?>(null)
    /** The main page's load failed (no DNS, connection reset, a timeout, an HTTP or TLS error): the reason to show over
     *  the blank, with Retry — WebView otherwise leaves a silent white page with the address still in the bar. Cleared
     *  when a new load starts or a page paints. */
    var failed by mutableStateOf<String?>(null)
    /** One address let through after "Open anyway". */
    var pass: String? = null
    /**
     * When an address was last opened by the viewer (typed and Go, a bookmark, history): what the page does on its
     * way in for a few seconds after (its redirects, to www. or a regional address) isn't a jump to stop.
     */
    @Volatile var openedAt = 0L
    /** When the viewer last tapped a link on the page: the site's own redirects after it (an "/out?l=" hop) go through. */
    @Volatile var tappedAt = 0L
    /**
     * The tab whose link opened this one ([catchPopup]): Back on this tab's first page closes it and shows that tab again,
     * as a phone's browser does.
     */
    var opener: BTab? = null

    /** When this tab's page last started loading: a Go or Reload that starts nothing finds its page dead ([revive]). */
    @Volatile var startedAt = 0L
    /** When this tab was last shown: the least recently used give their pages back first ([MAX_LIVE]). */
    var usedAt = System.currentTimeMillis()

    /** The window a page opened for this tab ([catchPopup]), already loading: taken as the tab's own page, not reloaded. */
    @SuppressLint("StaticFieldLeak")
    var adopt: WebView? = null

    /**
     * The page's saved back/forward history ([WebView.saveState]), kept when its WebView is given back to free memory
     * or when its renderer crashes. On rebuild the new page restores it, so the whole history survives and Back still
     * walks it — without this a restored tab had an empty history and Back did nothing (or closed the tab). Consumed
     * (restored, then cleared) when the page is remade; cleared when the viewer types a fresh address, so a stale
     * history is never restored over what they just asked for.
     */
    @Volatile var state: android.os.Bundle? = null
}

/** A page bookmarked or visited. */
data class Place(val url: String, val title: String, val time: Long)

/** Something to download that the page offered or a link pointed at: the Browser's sheet asks how. */
data class Offer(val url: String, val title: String, val headers: Map<String, String>, val direct: Boolean, val kind: String, val page: String = "")

/**
 * The Browser tab — the Grabber app's browser (same owner), ported: tabs, each a WebView kept for the app's life (a
 * tab switch doesn't reload); every request a page makes is watched for videos, streams, audio and files, and
 * requests to ad and tracker networks get an empty answer. Pop-ups and jumps to betting and ad sites are stopped.
 * Bookmarks and history are kept app-wide in [Kv].
 */
object Browser {
    private val main = Handler(Looper.getMainLooper())

    val tabs = mutableStateListOf(BTab(1))
    var current by mutableIntStateOf(0)
    val tab: BTab get() = tabs[current.coerceIn(0, tabs.lastIndex)]

    val url: String get() = tab.url
    val title: String get() = tab.title
    val loading: Boolean get() = tab.loading
    val progress: Int get() = tab.progress
    val canBack: Boolean get() = tab.canBack
    /** Whether the current tab has a page visibly painted: false means blank, loading or a dead black page. */
    val painted: Boolean get() = tab.painted
    /** Why the current tab's main page failed to load, to show over the blank with Retry; null when it loaded. */
    val failed: String? get() = tab.failed
    val found get() = tab.found

    /** Count up as a page scrolls down or up: the app's floating tab bar hides and comes back with them. */
    var scrolledDown by mutableIntStateOf(0)
    var scrolledUp by mutableIntStateOf(0)

    /** A page's video is full screen; [exitFull] leaves it (Back does). */
    var fullScreen by mutableStateOf(false)
    var exitFull: (() -> Unit)? = null

    /** Goes up when a tab's page had to be rebuilt (its renderer crashed): the screen puts the new one in. */
    var rebuilt by mutableIntStateOf(0)

    /* ------------------------------------------------------------ settings (Settings → Browser, as Grabber's) */

    /** Search engines: name to the address words are added to. */
    val ENGINES = listOf(
        "Google" to "https://www.google.com/search?q=",
        "DuckDuckGo" to "https://duckduckgo.com/?q=",
        "Bing" to "https://www.bing.com/search?q=",
        "Brave" to "https://search.brave.com/search?q=",
        "Startpage" to "https://www.startpage.com/do/search?q=",
    )

    private fun flag(key: String, default: Boolean) = Kv.global(key)?.let { it == "1" } ?: default
    private fun setFlag(key: String, on: Boolean) { Kv.setGlobal(key, if (on) "1" else "0"); applySettings() }

    /** Where typed words are searched: Google unless changed in Settings. */
    var engine: String
        get() = Kv.global("browserEngine")?.takeIf { e -> ENGINES.any { it.first == e } } ?: "Google"
        set(v) = Kv.setGlobal("browserEngine", v)
    var blockAds: Boolean get() = flag("browserBlockAds", true); set(v) = setFlag("browserBlockAds", v)
    var darkPages: Boolean get() = flag("browserDarkPages", true); set(v) = setFlag("browserDarkPages", v)
    var blockPopups: Boolean get() = flag("browserBlockPopups", true); set(v) = setFlag("browserBlockPopups", v)
    var blockRedirects: Boolean get() = flag("browserBlockRedirects", true); set(v) = setFlag("browserBlockRedirects", v)
    var sniffMedia: Boolean get() = flag("browserSniff", true); set(v) = setFlag("browserSniff", v)

    /** Settings changed: every open tab takes them at once. */
    private fun applySettings() = tabs.forEach { t ->
        t.web?.settings?.let { s ->
            s.javaScriptCanOpenWindowsAutomatically = true // windows are caught and judged ([catchPopup]), not refused
            darken(s)
        }
    }

    /* ------------------------------------------------------------ incognito */

    /** The WebView profile incognito tabs share: its own cookies, storage and cache, deleted with the last such tab. */
    private const val PRIVATE = "watchhub-incognito"

    /**
     * Whether this phone's WebView keeps incognito tabs' cookies and storage apart (its "profiles", recent WebViews).
     * Without it an incognito tab still keeps no history or cache, but shares sign-ins with the other tabs.
     */
    val trulyPrivate: Boolean by lazy { runCatching { androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE) }.getOrDefault(false) }

    /** The cookies [t] sees: the incognito profile's for an incognito tab (where kept apart), else everyone's. */
    private fun cookiesOf(t: BTab): CookieManager =
        if (t.incognito && trulyPrivate) runCatching { androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(PRIVATE).cookieManager }.getOrNull() ?: CookieManager.getInstance()
        else CookieManager.getInstance()

    /** The last incognito tab closed: everything it kept goes ([PRIVATE] deleted once its pages are gone). */
    private fun forgetIncognito() {
        if (!trulyPrivate) return
        main.postDelayed({ runCatching { if (tabs.none { it.incognito }) androidx.webkit.ProfileStore.getInstance().deleteProfile(PRIVATE) } }, 1500)
    }

    /** Settings: forget cookies, history and the cache, and go back to a blank start. */
    fun clearData() {
        CookieManager.getInstance().removeAllCookies(null)
        android.webkit.WebStorage.getInstance().deleteAllData()
        tabs.forEach { t ->
            t.web?.apply {
                clearHistory()
                clearCache(true)
                loadUrl("about:blank")
            }
            t.url = ""
            t.title = ""
            t.found.clear()
            t.canBack = false
            t.canForward = false
        }
        clearHistory()
    }

    /** Counts up each time the page is touched: the tab bar goes away. */
    var touched by mutableIntStateOf(0)

    /**
     * Count up as the page is moved back toward its top (a finger drawn down, or the page scrolling up) and on down it:
     * on the Browser the tab bar shows only on the way up, so it never covers what's being read on the way down
     * (the owner's choice).
     */
    var goingUp by mutableIntStateOf(0)
    var goingDown by mutableIntStateOf(0)

    /** Where the finger was when the page last said which way it's going. */
    private var dragFrom = 0f

    /**
     * Pull-to-refresh, back by the owner's ask: how far (0..1+) the page has been dragged down from its very top, so the
     * UI can show a pulling spinner; at 1 on release the page reloads. Only from the top and only while the page itself
     * can't scroll up, so it never fights a page's own scrolling — a long, deliberate pull, not a flick.
     */
    var pullProgress by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** Where a top-of-page pull began (screen y), or -1 when there's no pull in progress. */
    private var pullFrom = -1f

    /** The one file the page was just asked for, so [BlobSaver] takes nothing a page sends it unasked. */
    @Volatile private var pending: String? = null

    /** A blob: or data: link's file, read inside the page (only it can) and handed to [BlobSaver]. */
    private fun saveMade(w: WebView, url: String, name: String, mime: String?) {
        val token = java.util.UUID.randomUUID().toString()
        pending = token
        val q = org.json.JSONObject.quote(url)
        val n = org.json.JSONObject.quote(name)
        val m = org.json.JSONObject.quote(mime ?: "")
        w.evaluateJavascript(
            "(function(){fetch($q).then(function(r){return r.blob()}).then(function(b){var f=new FileReader();" +
                "f.onloadend=function(){WatchHubBlob.save('$token',$n,$m,f.result)};f.readAsDataURL(b)})" +
                ".catch(function(e){WatchHubBlob.save('$token',$n,$m,'')})})();",
            null,
        )
    }

    /**
     * What a page made itself, back from [saveMade]: a WireGuard config goes straight into the VPN (Settings → VPN);
     * anything else is saved to Grabber! by its kind.
     */
    private class BlobSaver {
        @android.webkit.JavascriptInterface
        fun save(token: String, name: String, mime: String, dataUrl: String) {
            if (token != pending) return
            pending = null
            val bytes = runCatching { android.util.Base64.decode(dataUrl.substringAfter("base64,", ""), android.util.Base64.DEFAULT) }.getOrNull()
            main.post {
                if (bytes == null || bytes.isEmpty()) { note = "Couldn't save $name"; return@post }
                val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault("")
                if (name.endsWith(".conf", true) && "[Interface]" in text && "PrivateKey" in text) {
                    val problem = Vpn.import(text)
                    offer = null
                    note = problem ?: "VPN config added. Turn the VPN on with the switch here or in Settings → VPN."
                    vpnAdded++
                } else {
                    runCatching { Downloads.saveFile(name, bytes) }
                        .onSuccess { note = "Saved $name to Grabber!/$it" }.onFailure { note = "Couldn't save $name" }
                }
            }
        }
    }

    /** Counts up when a page's VPN config was taken in: the Browser opens its sheet to show the switch. */
    var vpnAdded by mutableIntStateOf(0)

    /** A line the Browser's sheet shows once (no VPN config yet…). */
    var note by mutableStateOf<String?>(null)

    /** What the sheet should offer to download now (a tapped file link, a site's download, a find). */
    var offer by mutableStateOf<Offer?>(null)

    /** Ad and tracker networks: a request to any of these hosts (or their subdomains) gets an empty answer. */
    private val AD_HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "googletagmanager.com",
        "googletagservices.com", "adservice.google.com", "pagead2.googlesyndication.com", "amazon-adsystem.com", "adnxs.com",
        "criteo.com", "criteo.net", "rubiconproject.com", "pubmatic.com", "openx.net", "taboola.com", "outbrain.com",
        "scorecardresearch.com", "quantserve.com", "hotjar.com", "moatads.com", "adsrvr.org", "bidswitch.net", "casalemedia.com",
        "smartadserver.com", "yieldmo.com", "media.net", "zedo.com", "popads.net", "popcash.net", "propellerads.com",
        "propellerclick.com", "exoclick.com", "exosrv.com", "adsterra.com", "adsterratech.com", "hilltopads.net", "juicyads.com",
        "trafficjunky.net", "trafficstars.com", "clickadu.com", "adcash.com", "admaven.com", "ad-maven.com", "a-ads.com",
        "onclickads.net", "onclkds.com", "mgid.com", "revcontent.com", "adskeeper.com", "yandexadexchange.net", "adform.net",
        "teads.tv", "spotxchange.com", "springserve.com", "lijit.com", "sharethrough.com", "33across.com", "indexww.com",
        "3lift.com", "contextweb.com", "advertising.com", "adtech.de", "serving-sys.com", "flashtalking.com", "zemanta.com",
        "facebook.net", "connect.facebook.net", "analytics.tiktok.com", "ads.tiktok.com", "ads-twitter.com", "static.ads-twitter.com",
        "adtrafficquality.google", "fundingchoicesmessages.google.com", "imasdk.googleapis.com", "ads.yahoo.com",
        "bat.bing.com", "clarity.ms", "mc.yandex.ru", "an.yandex.ru", "realsrv.com", "tsyndicate.com", "dtscout.com",
        "acint.net", "bebi.com", "pemsrv.com", "a.realsrv.com", "syndication.realsrv.com", "displayvertising.com",
        "highperformanceformat.com", "profitablegatecpm.com", "effectivegatecpm.com", "whos.amung.us", "histats.com",
    )

    private val MEDIA = Regex("""\.(m3u8|mpd|mp4|m4v|webm|mkv|mov|avi|flv|mp3|m4a|aac|ogg|opus|flac|wav|zip|rar|7z|apk|pdf|torrent)(\?|#|$)""", RegexOption.IGNORE_CASE)

    /** Sites whose redirects are allowed (from the menu), for this run of the app. */
    val allowJumps = mutableStateListOf<String>()

    /** Where pop-under and betting jumps go: stopped even after a tap, since a tap on a player is often hijacked. */
    private val BAD_JUMP = Regex(
        """(^|[.-])(1x[a-z0-9-]*|bet(way|win|365|ika|pawa|winner|king)|sportybet|melbet|mostbet|22bet|linebet|parimatch|pin-?up|[a-z]*casino[a-z]*|""" +
            """adsterra|popads|propeller[a-z]*|clickadu|hilltopads|exoclick|trafficjunky|juicyads|popcash|galaksion|monetag|onclick[a-z]*|""" +
            """[a-z]*push[a-z]*notif[a-z]*)([.-]|$)""",
    )

    /** The site part of a host: "www.movies2watch.tv" → "movies2watch.tv". */
    fun siteOf(host: String?): String {
        val parts = host.orEmpty().lowercase().split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return parts.joinToString(".")
        val two = parts.takeLast(2)
        // co.uk, com.ng and the like keep one more part.
        return if (two[0].length <= 3 && two[1].length == 2) parts.takeLast(3).joinToString(".") else two.joinToString(".")
    }

    /** Whether this page jump should be stopped: to another site, and either untapped or to an ad or betting site. */
    private fun stopJump(t: BTab, request: WebResourceRequest): Boolean {
        if (!blockRedirects || !request.isForMainFrame) return false
        if (openedByViewer(t)) return false
        val now = System.currentTimeMillis()
        val to = request.url.toString()
        if (t.pass == to) { t.pass = null; return false }
        val from = siteOf(android.net.Uri.parse(t.url).host)
        val dest = siteOf(request.url.host)
        if (from.isEmpty() || from == dest || from in allowJumps) return false
        val bad = BAD_JUMP.containsMatchIn(request.url.host.orEmpty().lowercase())
        if (bad) return true
        // A server's own redirect (sign-ins, short links), a real tap, and whatever the site does for a few seconds after
        // a tap (a link through its "/out?l=" page, a script's hop) go through; a jump nobody asked for doesn't.
        return !request.hasGesture() && !request.isRedirect && now - t.tappedAt > 10_000
    }

    /* ------------------------------------------------------------ pages that died */

    /** Pages destroyed or found dead: never handed back to a tab, which then gets a new one. */
    private val dead: MutableSet<WebView> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    /** Pause all WebView media and WebView timers when the app leaves the screen. */
    fun pauseAllMedia() {
        for (t in tabs) {
            val w = t.web?.takeIf { it !in dead } ?: continue
            runCatching {
                w.evaluateJavascript(
                    "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();}catch(e){}});",
                    null,
                )
            }
            runCatching { w.onPause() }
        }
    }

    /** Resume WebView rendering when the app returns (media stays paused until the user presses play). */
    fun resumeAllMedia() {
        for (t in tabs) {
            val w = t.web?.takeIf { it !in dead } ?: continue
            runCatching { w.onResume() }
        }
    }

    /** Takes [t]'s page down for good (off the screen, destroyed); the tab keeps its address for a new one. */
    private fun kill(t: BTab) {
        val w = t.web ?: return
        t.web = null
        dead += w
        runCatching { (w.parent as? ViewGroup)?.removeView(w) }
        runCatching { w.destroy() }
        t.loading = false
    }

    /**
     * [t]'s page took a Go or Reload and started nothing: a dead page (its engine killed for memory or hung), as the
     * owner found — black, no loading line, until the app was swiped away. A new page for the tab, loading [url].
     */
    private fun revive(t: BTab, url: String) {
        if (t !in tabs) return
        kill(t)
        // A fresh load of [url], not the old history restored over it: the page that wouldn't start is the one to drop.
        t.state = null
        t.url = url
        t.openedAt = System.currentTimeMillis()
        rebuilt++
    }

    /** Checks, a few seconds after asking [t]'s page to load, that it started; else [revive]s it. */
    private fun watchStart(t: BTab, url: String) {
        val before = t.startedAt
        main.postDelayed({ if (t.startedAt == before && url.isNotBlank() && t in tabs) revive(t, url) }, 5_000)
    }

    /** If a page never reports a visible frame (black/blank WebView), force a repaint or surface Try Again. */
    private fun watchPaint(t: BTab, url: String, delayMs: Long = 8_000) {
        val opened = t.openedAt
        main.postDelayed({
            if (t.openedAt != opened || t !in tabs || t.url.isBlank() || t.painted || t.failed != null) return@postDelayed
            t.web?.let { w ->
                runCatching { w.onResume(); w.invalidate() }
            }
            main.postDelayed({
                if (t.openedAt != opened || t !in tabs || t.url.isBlank() || t.painted || t.failed != null) return@postDelayed
                t.loading = false
                t.failed = "This page didn't return anything to display."
            }, 2_500)
        }, delayMs)
    }

    private var lastSyncedDark: Boolean? = null

    /**
     * Pages kept alive at once (each holds a page's memory, and one engine draws them all): beyond it, the tabs used
     * least recently give theirs back and load again when shown, as a phone's browser does — so the engine isn't
     * killed for memory, which left every tab black.
     */
    private const val MAX_LIVE = 4

    private fun trimPages(keep: BTab) {
        val live = tabs.filter { it.web != null && it !== keep }.sortedByDescending { it.usedAt }
        live.drop(MAX_LIVE - 1).forEach { saveState(it); kill(it) }
    }

    /** Keep [t]'s back/forward history before its page is given back or destroyed, so a rebuild restores it ([view]). */
    private fun saveState(t: BTab) {
        val w = t.web ?: return
        runCatching { android.os.Bundle().let { if (w.saveState(it) != null) t.state = it } }
    }

    /**
     * A page engine that stopped answering (hung): ended, so its pages are rebuilt ([onRenderProcessGone]) rather than
     * left black. Only one that stays hung through three reports in a row (well over ten seconds): a heavy page busy
     * for a moment was ended at the first, reloaded, busy again — over and over.
     */
    private fun watchEngine(w: WebView) {
        val f = androidx.webkit.WebViewFeature::isFeatureSupported
        if (!f(androidx.webkit.WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) return
        runCatching {
            androidx.webkit.WebViewCompat.setWebViewRenderProcessClient(w, object : androidx.webkit.WebViewRenderProcessClient() {
                private var strikes = 0

                override fun onRenderProcessUnresponsive(view: WebView, renderer: androidx.webkit.WebViewRenderProcess?) {
                    // Never while a video is full screen: decoding keeps the engine busy, and ending it left the video's
                    // last picture standing over the app.
                    if (fullScreen) return
                    if (++strikes < 3) return
                    strikes = 0
                    if (f(androidx.webkit.WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)) runCatching { renderer?.terminate() }
                }

                override fun onRenderProcessResponsive(view: WebView, renderer: androidx.webkit.WebViewRenderProcess?) {
                    strikes = 0
                }
            })
        }
    }

    /** The activity under [context], through whatever wraps it (a theme, Compose's own): null when there's none. */
    private fun activityOf(context: Context): android.app.Activity? {
        var c: Context? = context
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) return c
            c = c.baseContext
        }
        return null
    }

    /** Whether [t]'s page was opened by the viewer in the last few seconds: its own redirects then go through. */
    private fun openedByViewer(t: BTab) = System.currentTimeMillis() - t.openedAt < 10_000

    /** Opens a jump that was stopped. */
    fun openStopped() {
        val t = tab
        val u = t.stopped ?: return
        t.stopped = null
        t.pass = u
        // As if typed: through the block list too.
        t.openedAt = System.currentTimeMillis()
        t.web?.loadUrl(u)
    }

    /** Try the failed page again: clear the note and reload the tab's address (a dead page is remade, [reload]). */
    fun retry() {
        tab.failed = null
        reload()
    }

    /**
     * A WebView load error as a plain sentence for the blank-page note. [code] is a WebViewClient.ERROR_* value;
     * [desc] is WebView's own description, kept as a fallback for the ones we don't name.
     */
    private fun errorText(code: Int, desc: String): String = when (code) {
        WebViewClient.ERROR_HOST_LOOKUP -> "Couldn't find that site — check the address, or your connection."
        WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO -> "Couldn't reach the site. It may be down, or your connection dropped."
        WebViewClient.ERROR_TIMEOUT -> "The site took too long to respond."
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "Couldn't set up a secure connection to the site."
        WebViewClient.ERROR_UNSUPPORTED_SCHEME -> "This link isn't a web page the browser can open."
        WebViewClient.ERROR_TOO_MANY_REQUESTS -> "The site is getting too many requests — try again in a moment."
        else -> desc.takeIf { it.isNotBlank() }?.let { "The page couldn't be loaded ($it)." } ?: "The page couldn't be loaded."
    }

    private fun blockedHost(host: String): Boolean {
        // The big weekly list first (about 100,000 sites), then the built-in short list.
        if (AdBlock.blocks(host)) return true
        var h = host.lowercase()
        while (true) {
            if (h in AD_HOSTS) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** "Video", "Stream (HLS)", "Audio"… for a link that is one; null for a page or a picture. */
    fun kindOf(url: String): String? {
        val u = url.lowercase()
        // YouTube's pieces: "Grab this page" does YouTube.
        if ("googlevideo.com/videoplayback" in u) return null
        val ext = MEDIA.find(u)?.groupValues?.get(1) ?: return null
        return when (ext) {
            "m3u8" -> "Stream (HLS)"
            "mpd" -> "Stream (DASH)"
            "mp4", "m4v", "webm", "mkv", "mov", "avi", "flv" -> "Video"
            "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav" -> "Audio"
            "torrent" -> "Torrent"
            else -> "File"
        }
    }

    private val GENERIC_FILE = Regex("""(?i)^(\d{3,4}p?|video|movie|stream|media|index|master|playlist|download|file|watch|play|source|clip|part\d*|seg\d*)(\.[a-z0-9]{2,5})?$""")
    private val RAW_ID_FILE = Regex("""(?i)^[0-9a-f_-]{6,}(\.[a-z0-9]{2,5})?$""")
    private fun isBadTitle(s: String): Boolean =
        s.isBlank() ||
            s.startsWith("http", ignoreCase = true) ||
            s.contains("://") ||
            s.contains("%3a%2f%2f", ignoreCase = true) ||
            s.contains('?') ||
            s.contains('=') ||
            GENERIC_FILE.matches(s) ||
            RAW_ID_FILE.matches(s)

    fun niceTitle(rawName: String?, pageTitle: String, fallbackUrl: String): String {
        val cleanName = rawName?.trim().orEmpty()
        val cleanPage = pageTitle.trim()
        return when {
            !isBadTitle(cleanName) -> cleanName
            !isBadTitle(cleanPage) -> cleanPage
            cleanPage.isNotBlank() -> cleanPage
            cleanName.isNotBlank() && !cleanName.contains('?') && !cleanName.contains('=') -> cleanName
            else -> fallbackUrl.substringBefore('?').substringAfterLast('/').takeIf { !isBadTitle(it) }
                ?: cleanName.substringBefore('?').ifBlank { fallbackUrl.substringBefore('?') }
        }
    }

    private fun sniff(t0: BTab, url: String, sent: Map<String, String> = emptyMap(), known: String? = null) {
        if (!sniffMedia) return
        if (!url.startsWith("http", true)) return
        val kind = known ?: kindOf(url) ?: return
        // Pieces of a stream aren't worth listing; the stream itself is. "init-…mp4" is a stream's header (a few KB),
        // not a video: as 1DM, it's left out.
        val file = url.substringBefore('?').substringAfterLast('/').lowercase()
        if (kind != "Stream (HLS)" && (Regex("""(seg|chunk|frag|part)[-_]?\d+""").containsMatchIn(file) || Regex("""^init[-_.]|[-_.]init[-_.]""").containsMatchIn(file) || file.endsWith(".m4s"))) return
        if (url in t0.children) return
        val s = Sniffed(url, kind, t0.url, t0.title, sent)
        main.post { if (t0.found.none { it.url == url } && url !in t0.children) t0.found.add(0, s) }
        when {
            kind == "Stream (HLS)" && expanded.add(url) -> describeStream(t0, s)
            kind == "Video" && expanded.add(url) -> describeFile(t0, s)
        }
    }

    private val expanded = java.util.Collections.synchronizedSet(HashSet<String>())

    /* ------------------------------------------------------------ finds without a telling address */

    /** Addresses already asked what they are ([probe]), so a player's repeated range requests are asked once. */
    private val probed = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Pictures, fonts, scripts and styles: never media, whatever headers they come with. */
    private val NOT_MEDIA = Regex("""\.(jpe?g|png|gif|webp|avif|svg|ico|woff2?|ttf|otf|css|js|json|html?)(\?|#|$)""", RegexOption.IGNORE_CASE)

    /** A Content-Type as one of the Browser's kinds; null when it isn't a video, audio or a stream's playlist. */
    private fun kindOfType(type: String?): String? {
        val t = type.orEmpty().lowercase()
        return when {
            "mpegurl" in t -> "Stream (HLS)"
            "dash+xml" in t -> "Stream (DASH)"
            // A stream's pieces (MPEG-TS, fMP4 segments) aren't worth listing; the stream is.
            "mp2t" in t || "iso.segment" in t -> null
            t.startsWith("video/") -> "Video"
            t.startsWith("audio/") -> "Audio"
            else -> null
        }
    }

    /**
     * A request a player made for a range of an address that doesn't say what it is ("/get_file/…?token", "/hls/x/master"):
     * one byte of it asked for, with the page's headers, and its Content-Type says whether it's a video, a sound or a
     * stream. Off the request's thread, once per address.
     */
    private fun probe(t0: BTab, url: String, sent: Map<String, String>) = kotlin.concurrent.thread(name = "browser-probe") {
        runCatching {
            val headers = headersFor(Sniffed(url, "", t0.url, t0.title, sent), t0)
            val b = okhttp3.Request.Builder().url(url).header("Range", "bytes=0-0")
            headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
            http.newCall(b.build()).execute().use { r -> kindOfType(r.header("Content-Type"))?.let { sniff(t0, url, sent, it) } }
        }
    }

    /**
     * Told by the page itself ([MEDIA_SPY]): what its video or audio element plays, and the playlists its player
     * fetched (by their Content-Type). Any page can call it; all it can do is add a row to this tab's finds.
     */
    private class MediaSpy(val t0: BTab) {
        @android.webkit.JavascriptInterface
        fun found(url: String, type: String) {
            if (url.length > 4000) return
            val kind = kindOfType(type) ?: kindOf(url) ?: return
            sniff(t0, url, known = kind)
        }
    }

    /**
     * Run in every page and frame from its start: reports a video or audio element's real address when it starts
     * (unless it's the page's own blob:, which a player builds from pieces), and every request whose answer is a
     * stream's playlist (HLS or DASH) — what a player such as hls.js fetches before making that blob.
     */
    private const val MEDIA_SPY = """(function(){
  if (window.__whMedia || !window.WatchHubMedia) return; window.__whMedia = 1;
  var B = window.WatchHubMedia;
  function rep(u, t) { try { if (!u) return; u = String(u); if (u.indexOf('blob:') == 0 || u.indexOf('data:') == 0) return; B.found(new URL(u, location.href).href, String(t || '')); } catch (e) {} }
  function playlist(ct) { ct = String(ct || '').toLowerCase(); return ct.indexOf('mpegurl') >= 0 || ct.indexOf('dash+xml') >= 0; }
  function el(e) { var v = e.target; if (v && (v.tagName == 'VIDEO' || v.tagName == 'AUDIO')) rep(v.currentSrc || v.src, v.tagName == 'VIDEO' ? 'video/' : 'audio/'); }
  document.addEventListener('loadedmetadata', el, true);
  document.addEventListener('play', el, true);
  try {
    var o = XMLHttpRequest.prototype.open, s = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function(m, u) { this.__whu = u; return o.apply(this, arguments); };
    XMLHttpRequest.prototype.send = function() { var x = this; x.addEventListener('load', function() { try { var ct = x.getResponseHeader('content-type'); if (playlist(ct)) rep(x.responseURL || x.__whu, ct); } catch (e) {} }); return s.apply(this, arguments); };
  } catch (e) {}
  try {
    if (window.fetch) { var f = window.fetch; window.fetch = function() { return f.apply(this, arguments).then(function(r) { try { var ct = r.headers.get('content-type'); if (playlist(ct)) rep(r.url, ct); } catch (e) {} return r; }); }; }
  } catch (e) {}
})();"""

    /** Requests a site's service worker makes never reach a tab's client: watched here, for the tab in front. Once. */
    private var workersWatched = false

    private fun watchWorkers() {
        if (workersWatched) return
        workersWatched = true
        runCatching {
            val f = androidx.webkit.WebViewFeature::isFeatureSupported
            if (!f(androidx.webkit.WebViewFeature.SERVICE_WORKER_BASIC_USAGE) || !f(androidx.webkit.WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) return
            androidx.webkit.ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(object : androidx.webkit.ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    runCatching { sniff(tab, request.url.toString(), request.requestHeaders.orEmpty()) }
                    return null
                }
            })
        }
    }

    /** One HTTP client for the Browser's look-ups, short timeouts: a slow site never holds a thread for long. */
    private val http by lazy {
        okhttp3.OkHttpClient.Builder().connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    /** [url]'s text with the page's headers; null when it won't come. */
    private fun fetchText(url: String, headers: Map<String, String>): String? = runCatching {
        val b = okhttp3.Request.Builder().url(url)
        headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
        http.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    }.getOrNull()

    /** [url]'s size: a HEAD first, then a one-byte ranged GET when that gives none; -1 unknown. */
    private fun sizeOf(url: String, headers: Map<String, String>): Long = runCatching {
        val b = okhttp3.Request.Builder().url(url).head()
        headers.forEach { (k, v) -> runCatching { b.header(k, v) } }
        val head = http.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull() ?: -1 else -1 }
        if (head > 0) return@runCatching head
        // Many CDNs don't answer HEAD, or send no length on it. A one-byte ranged GET comes back "206 Content-Range:
        // bytes 0-0/<total>", so the size is read from the header without pulling the body.
        val g = okhttp3.Request.Builder().url(url).header("Range", "bytes=0-0")
        headers.forEach { (k, v) -> runCatching { g.header(k, v) } }
        http.newCall(g.build()).execute().use { r ->
            if (!r.isSuccessful) -1L
            else r.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                ?: r.header("Content-Length")?.toLongOrNull()?.takeIf { r.code != 206 }
                ?: -1L
        }
    }.getOrDefault(-1)

    private fun lengthOf(sec: Double): String {
        val m = (sec / 60).toInt()
        return if (m >= 60) "${m / 60} h ${m % 60} min" else if (m > 0) "$m min" else "${sec.toInt()} s"
    }

    private fun replace(t0: BTab, url: String, rows: List<Sniffed>, replaced: Set<String> = emptySet()) = main.post {
        // Gone meanwhile (another page opened, the list cleared): nothing is put back.
        val at = t0.found.indexOfFirst { it.url == url }
        if (at < 0) return@post
        // Only this stream's own row and the variants it's replacing ([replaced]) come out — never every child in the
        // tab, which wiped an earlier master's quality rows when a page carried a second HLS stream (the owner caught
        // bare "Best Quality" rows with no 1080p/720p under them).
        t0.found.removeAll { it.url == url || it.url in replaced }
        t0.found.addAll(at.coerceAtMost(t0.found.size), rows)
    }

    /**
     * A stream read as 1DM reads it: a master playlist becomes one row per quality ("1080p · HLS", its size from
     * bitrate × length) and the quality playlists it names aren't listed again; a single quality gets its length.
     */
    private fun describeStream(t0: BTab, s: Sniffed) = kotlin.concurrent.thread(name = "browser-hls") {
        // Whatever a site answers, a look-up never takes the app down: it just leaves the row as it was.
        runCatching { describeStreamNow(t0, s) }
    }

    private fun describeStreamNow(t0: BTab, s: Sniffed) {
        val headers = headersFor(s, t0)
        val text = fetchText(s.url, headers) ?: return
        val durationOf = { body: String -> Regex("""#EXTINF:\s*([\d.]+)""").findAll(body).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 } }
        if (!isMasterPlaylist(text)) {
            // A single media playlist states neither a resolution nor a size, so show the length and a rough size from a
            // segment (the owner's ask: HLS rows felt bare with no size beside the plain videos').
            val sec = durationOf(text)
            val size = estimateHlsSize(text, s.url, headers)
            val detail = listOfNotNull(
                if (sec > 0) "One quality · " + lengthOf(sec) else "One quality",
                size?.let { "~" + com.torrentviewer.core.bytes(it) },
            ).joinToString(" · ")
            replace(t0, s.url, listOf(s.copy(detail = detail)))
            return
        }
        val master = parseMaster(text, s.url)
        val variants = master.variants.sortedByDescending { it.height ?: (it.bandwidth / 1000).toInt() }
        // Sound in a track of its own: a quality's playlist alone is picture only. Said on its row; "Grab This
        // Page's Video" (yt-dlp) joins the two.
        val pictureOnly = master.separateAudio.isNotEmpty()
        if (variants.isEmpty()) return
        t0.children.addAll(variants.map { it.uri })
        // Every quality runs as long: one measured, each sized by its bitrate.
        val sec = fetchText(variants.last().uri, headers)?.let(durationOf) ?: 0.0
        val rows = listOf(s.copy(kind = "Best Quality · HLS", detail = "Picks the best when it downloads" + if (sec > 0) " · " + lengthOf(sec) else "")) +
            variants.map { v ->
                val label = v.height?.let { "${it}p" } ?: "${v.bandwidth / 1000} kbps"
                val size = if (sec > 0 && v.bandwidth > 0) "~" + com.torrentviewer.core.bytes((v.bandwidth * sec / 8).toLong()) else null
                Sniffed(v.uri, "$label · HLS", s.page, s.title, s.headers, listOfNotNull(if (sec > 0) lengthOf(sec) else null, size, if (pictureOnly) "picture only — use Grab for sound" else null).joinToString(" · "))
            }
        // Replace this master and the bare rows for its own variants only, so another HLS stream's rows stay put.
        replace(t0, s.url, rows, variants.mapTo(HashSet()) { it.uri })
    }

    /**
     * A single-quality HLS playlist's rough total size: the first segment's size (a HEAD) times how many segments it
     * lists — enough to show "~900 MB" beside the length. Null when it can't be told: byte-range segments (sub-ranges of
     * one file, not whole segments), or a HEAD that gives no length.
     */
    private fun estimateHlsSize(playlist: String, playlistUrl: String, headers: Map<String, String>): Long? {
        // Byte-range segments write their own lengths in the playlist: sum them for an exact size, no HEAD needed.
        com.torrentviewer.core.hlsByteRangeTotal(playlist)?.let { return it }
        val segments = playlist.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        val first = segments.firstOrNull() ?: return null
        val count = Regex("""#EXTINF""").findAll(playlist).count().coerceAtLeast(segments.size)
        val abs = runCatching { java.net.URI(playlistUrl).resolve(first).toString() }.getOrDefault(first)
        val one = sizeOf(abs, headers)
        return if (one > 0 && count > 0) one * count else null
    }

    /** A video file's size; a small one is said to be a preview clip (a thumbnail's hover video), not the film. */
    private fun describeFile(t0: BTab, s: Sniffed) = kotlin.concurrent.thread(name = "browser-size") {
        runCatching {
            val size = sizeOf(s.url, headersFor(s, t0))
            if (size > 0) {
                val detail = if (size < MIN_VIDEO_BYTES) "Preview clip · " + com.torrentviewer.core.bytes(size) else com.torrentviewer.core.bytes(size)
                replace(t0, s.url, listOf(s.copy(detail = detail)))
            }
        }
    }

    /** The headers a download from this page needs: where it came from, the browser's identity, its cookies. */
    fun headersFor(s: Sniffed, t0: BTab = tab): Map<String, String> {
        val h = linkedMapOf<String, String>()
        if (s.page.isNotBlank()) h["Referer"] = s.page
        t0.ua.takeIf { it.isNotBlank() }?.let { h["User-Agent"] = it }
        // What the page itself sent wins: an embedded player checks its own Referer and Origin.
        s.headers.forEach { (k, v) -> if (k.lowercase() !in setOf("range", "accept-encoding", "host")) h[k] = v }
        cookiesOf(t0).getCookie(s.url)?.takeIf { it.isNotBlank() }?.let { h["Cookie"] = it }
        return h
    }

    /** A find, or a link to a file, offered for download. */
    fun offer(s: Sniffed, t0: BTab = tab) {
        offer = Offer(s.url, niceTitle(s.title, t0.title, s.url), headersFor(s, t0), direct = true, kind = s.kind, page = s.page.ifBlank { t0.url })
    }

    /** The page itself offered to yt-dlp ("Grab this page's video"). */
    fun offerPage() {
        val t = tab
        if (t.url.isBlank()) return
        offer = Offer(t.url, t.title.ifBlank { t.url }, headersFor(Sniffed(t.url, "Page", t.url, t.title), t).filterKeys { it != "Referer" }, direct = false, kind = "Page", page = t.url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun view(context: Context, t: BTab = tab): WebView {
        t.usedAt = System.currentTimeMillis()
        t.web?.takeIf { it !in dead }?.let { return it }
        t.web = null
        trimPages(keep = t)
        // A window the page opened, already on its way: kept as it is (its opener, referrer and what it was sent), not
        // loaded again from scratch, which sites' click-through pages ("/out?l=") answer with nothing.
        val adopted = t.adopt
        t.adopt = null
        val w = adopted ?: WebView(context).also { prepare(it, t.incognito) }
        finishView(w, t)
        if (adopted == null) {
            // A page given back for memory (or a crashed one) is rebuilt with its whole history, so Back still walks it;
            // restoreState reloads the current page itself. Only a fresh load (no saved history) falls back to the URL.
            val saved = t.state
            t.state = null
            if (saved == null || w.restoreState(saved) == null) {
                if (t.url.isNotEmpty()) w.loadUrl(t.url)
            }
        }
        // What the adopted window got to before it was watched: its address, title and progress.
        if (adopted != null) {
            adopted.url?.takeIf { it.isNotBlank() && it != "about:blank" }?.let { t.url = it }
            t.title = adopted.title.orEmpty()
            t.progress = adopted.progress
            t.loading = adopted.progress < 100
            nav(t, adopted)
        }
        return w
    }

    /**
     * A new page's WebView made ready before it loads anything: the tab's profile (incognito's private one), what it may
     * run, and the shield and media watch at the start of every page. A window a page opens gets the same ([catchPopup]),
     * so it can become a tab as it is.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun prepare(w: WebView, incognito: Boolean) {
        CookieManager.getInstance().setAcceptCookie(true)
        // Incognito: the private profile, set before anything loads; nothing cached to disk.
        if (incognito) {
            if (trulyPrivate) runCatching {
                androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(PRIVATE)
                androidx.webkit.WebViewCompat.setProfile(w, PRIVATE)
            }
            w.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            // Pop-ups are caught in a window of their own ([catchPopup]) rather than taking over this tab: with
            // windows off, Android loads a pop-up ad *in place of the page*, which is what blacked sites out.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        // White while a page is blank or still painting, not the app's black behind it — so a slow or empty page reads as
        // "loading", not a broken black screen (the owner's ask). The page's own background paints over it once it's in.
        w.setBackgroundColor(android.graphics.Color.WHITE)
        darken(w.settings)
        // The shield (ad slots stripped, ads skipped) before any of the page's own scripts, where the WebView allows.
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, SHIELD_SCRIPT, setOf("*")) }
            runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, MEDIA_SPY, setOf("*")) }
        }
    }

    /** The tab's own watchers on its WebView: requests, pages, windows, downloads, scrolling. */
    @SuppressLint("ClickableViewAccessibility")
    private fun finishView(w: WebView, t: BTab) {
        watchEngine(w)
        t.ua = w.settings.userAgentString.orEmpty()
        cookiesOf(t).setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            // Runs on a background thread for every request: it must never throw.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = try {
                val u = request.url
                if (blockAds && !request.isForMainFrame && blockedHost(u.host.orEmpty())) {
                    main.post { t.blocked++ }
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else {
                    val url = u.toString()
                    val sent = request.requestHeaders.orEmpty()
                    sniff(t, url, sent)
                    // A player asking for a range of an address that doesn't say what it is: asked what it is.
                    if (sniffMedia && !request.isForMainFrame && kindOf(url) == null && url.startsWith("http", true) && !NOT_MEDIA.containsMatchIn(url) &&
                        sent.keys.any { it.equals("Range", true) } && probed.add(url)
                    ) probe(t, url, sent)
                    null
                }
            } catch (e: Throwable) {
                null
            }

            // The page's renderer crashed or was killed for memory: rebuild this tab instead of closing the app.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // A video full screen goes with its page: not left frozen over the app.
                if (fullScreen) runCatching { exitFull?.invoke() }
                // Keep the back/forward history across the crash, so the rebuilt page can restore it and Back still works.
                runCatching { android.os.Bundle().let { if (view.saveState(it) != null) t.state = it } }
                dead += view
                runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                runCatching { view.destroy() }
                if (t.web === view) t.web = null
                t.loading = false
                main.post { rebuilt++ }
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // A tap on a link: what the site does on the way (its redirects) follows for a few seconds.
                if (request.isForMainFrame && request.hasGesture()) t.tappedAt = System.currentTimeMillis()
                val u = request.url
                // A link straight to a file (video, audio, archive, document): offered for download.
                val k = kindOf(u.toString())
                if (k != null && !k.startsWith("Stream")) {
                    val name = u.lastPathSegment?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                    offer(Sniffed(u.toString(), k, t.url, niceTitle(name, t.title, u.toString())), t)
                    return true
                }
                if (u.scheme != "http" && u.scheme != "https") return true
                // The block list stops a page too, but says so ("Open anyway"), and never what the viewer just opened.
                if (blockAds && !openedByViewer(t) && blockedHost(u.host.orEmpty())) {
                    t.blocked++
                    if (request.isForMainFrame) t.stopped = u.toString()
                    return true
                }
                if (stopJump(t, request)) { t.stopped = u.toString(); return true }
                return false
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                t.startedAt = System.currentTimeMillis()
                // Older WebViews without start-of-page scripts: the shield as early as they let it in.
                if (blockAds && !androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    runCatching { view.evaluateJavascript(SHIELD_SCRIPT, null) }
                }
                // The media watch too, whatever the ad setting.
                if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) runCatching { view.evaluateJavascript(MEDIA_SPY, null) }
                scrolledUp++
                val u = if (url == "about:blank") "" else url
                if (u != t.url) { t.found.clear(); t.children.clear() }
                t.url = u
                t.loading = true
                t.painted = false
                t.blocked = 0
                t.stopped = null
                t.failed = null
                nav(t, view)
            }

            // Leftover ad boxes hidden as soon as the page shows, and again when it's done.
            override fun onPageCommitVisible(view: WebView, url: String) {
                // The page has actually put pixels on screen now: the shell may let its nav slide away as it's read.
                t.painted = true
                // Something did paint, so there's no blank to explain — drop any earlier load-error note (a failed
                // sub-resource can report through here while the page itself rendered).
                t.failed = null
                if (blockAds) runCatching { view.evaluateJavascript(AdBlock.HIDE_SCRIPT, null) }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (blockAds) runCatching { view.evaluateJavascript(AdBlock.HIDE_SCRIPT, null) }
                t.url = if (url == "about:blank") "" else url
                t.loading = false
                t.title = view.title.orEmpty()
                runCatching { view.invalidate() }
                if (t.url.isNotBlank() && !t.painted && t.failed == null) watchPaint(t, t.url, delayMs = 2_000)
                nav(t, view)
                // Incognito keeps no history.
                if (!t.incognito) visited(t.url, t.title)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                t.url = if (url == "about:blank") "" else url
                nav(t, view)
            }

            // The main page failed to load (no DNS, refused, a timeout, a TLS handshake): WebView otherwise leaves a
            // silent white page with the address still in the bar. Say why, with Retry. Resource and sub-frame errors
            // (an ad script, a broken image) don't blank the page, so they're ignored.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (!request.isForMainFrame) return
                val desc = runCatching { error.description?.toString() }.getOrNull().orEmpty()
                // A load we stopped ourselves (a blocked jump, a link taken as a download) aborts — not a failure to report.
                if ("ERR_ABORTED" in desc || request.url.toString() == t.stopped) return
                t.loading = false
                t.failed = errorText(runCatching { error.errorCode }.getOrDefault(0), desc)
            }

            // A bad or untrusted certificate. The safe default is to never proceed, so the page stays blank — say so
            // instead of leaving it silently white.
            override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                t.loading = false
                t.failed = "This site's security certificate couldn't be trusted, so the page wasn't opened."
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { t.progress = newProgress }

            // A page opening a window: caught here, never loaded over this page.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean =
                catchPopup(view, t, isUserGesture, resultMsg)
            override fun onReceivedTitle(view: WebView, title: String?) { t.title = title.orEmpty() }

            // Full screen for a page's video player (an iframe's too): its view on a black backdrop over the whole window,
            // the phone's bars hidden and the screen kept on; back out with Back.
            private var full: android.view.View? = null
            private var fullDone: CustomViewCallback? = null

            override fun onShowCustomView(view: android.view.View, callback: CustomViewCallback) {
                // The activity behind whatever wraps it: a page made with a wrapped context was refused full screen
                // outright, and its player was left waiting — the freeze the owner saw.
                val activity = activityOf(w.context) ?: return callback.onCustomViewHidden()
                // A second request (the page asking again, or one left over) takes the first's place, never refused.
                if (full != null) onHideCustomView()
                val box = android.widget.FrameLayout(activity).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    addView(view, android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
                }
                full = box
                fullDone = callback
                runCatching {
                    (activity.window.decorView as ViewGroup).addView(box, ViewGroup.LayoutParams(-1, -1))
                    androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                        hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                        systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                    activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
                }
                fullScreen = true
                exitFull = { onHideCustomView() }
            }

            override fun onHideCustomView() {
                val activity = activityOf(w.context)
                full?.let { v ->
                    runCatching { (v.parent as? ViewGroup)?.removeView(v) }
                    runCatching { (v as? ViewGroup)?.removeAllViews() }
                }
                full = null
                runCatching { fullDone?.onCustomViewHidden() }
                fullDone = null
                activity?.let { a ->
                    runCatching {
                        androidx.core.view.WindowCompat.getInsetsController(a.window, a.window.decorView).show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                        a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    a.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                fullScreen = false
                exitFull = null
            }
        }
        // Which way the page is going, from steady movement only (24 dp one way): a few pixels back and forth — a header
        // shrinking as it scrolls, an ad settling in — said nothing, and flicked the tab bar in and out.
        var travel = 0
        w.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (y != oldY) touched++
            val d = y - oldY
            travel = if (travel != 0 && (d > 0) != (travel > 0)) d else travel + d
            val step = (24 * w.resources.displayMetrics.density).toInt()
            if (travel <= -step) { goingUp++; travel = 0 } else if (travel >= step) { goingDown++; travel = 0 }
        }
        // Any touch on the page sends the tab bar away (the owner's choice): a pop-up's buttons at the foot of the
        // screen (a site's own dialog, which scrolls inside itself) are never under it. It stays away until the page
        // is scrolled back up or another page opens.
        w.setOnTouchListener { _, e ->
            // Down, each move and the lift: the bar's rest timer starts over from the last of them.
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> touched++
            }
            // Which way the finger goes, for a page that can't scroll any further (at its top, or too short): drawn
            // down far enough is "going up"; up, "going down".
            val density = w.resources.displayMetrics.density
            // Pull-to-refresh only when the page is pinned at its top (so it never steals a page's own scroll): the pull
            // starts only if the WebView can't scroll up, and ends the moment it can (an inner area took over).
            val pullSpan = 150 * density
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dragFrom = e.y
                    pullFrom = if (w.scrollY == 0 && !w.canScrollVertically(-1)) e.y else -1f
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - dragFrom
                    val step = 24 * density
                    if (dy > step) { goingUp++; dragFrom = e.y } else if (dy < -step) { goingDown++; dragFrom = e.y }
                    if (pullFrom >= 0 && w.scrollY == 0 && !w.canScrollVertically(-1)) {
                        pullProgress = ((e.y - pullFrom) / pullSpan).coerceIn(0f, 1.4f)
                    } else if (pullFrom >= 0) { pullFrom = -1f; pullProgress = 0f }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (pullFrom >= 0 && pullProgress >= 1f) reload()
                    pullFrom = -1f
                    pullProgress = 0f
                }
            }
            false
        }
        w.addJavascriptInterface(BlobSaver(), "WatchHubBlob")
        w.addJavascriptInterface(MediaSpy(t), "WatchHubMedia")
        watchWorkers()
        // A file the site hands over: straight to the download sheet, with this page's headers.
        w.setDownloadListener { url, ua, disposition, mime, _ ->
            val name = URLUtil.guessFileName(url, disposition, mime)
            // A file the page made itself (Proton's VPN config, a site's "export"): read in the page and saved here.
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                saveMade(w, url, name, mime)
                return@setDownloadListener
            }
            val title = niceTitle(name, t.title, url)
            val s = Sniffed(url, kindOf(name) ?: "File", t.url, title)
            offer = Offer(url, title, headersFor(s, t) + ("User-Agent" to ua), direct = true, kind = s.kind, page = t.url)
        }
        t.web = w
    }

    /**
     * A window a page opens, read in an unseen WebView until its address is known, then: an ad or tracker host, a
     * betting or pop-under site, or any window opened without a tap (with pop-up blocking on) — dropped, the page
     * left as it was; a tapped link to a real page — opened in a new tab, as a desktop browser does.
     */
    private fun catchPopup(opener: WebView, t: BTab, tapped: Boolean, msg: android.os.Message): Boolean {
        if (blockPopups && !tapped) { t.blocked++; return false }
        // Made as a tab's page is (its profile, scripts, settings): a real page then simply becomes the new tab.
        val probe = WebView(opener.context)
        prepare(probe, t.incognito)
        var kept = false
        // The page engine lost while it waits: let go, as a dropped window is, rather than closing the app.
        probe.webViewClient = object : SurvivingClient({ dead += it }) {
            private var done: Boolean? = null

            /** Whether to stop this window: judged once, on the first address it goes to. */
            private fun decide(url: String): Boolean {
                done?.let { return it }
                val host = android.net.Uri.parse(url).host.orEmpty().lowercase()
                val ad = url.startsWith("about:") || host.isEmpty() || (blockAds && blockedHost(host)) || BAD_JUMP.containsMatchIn(host)
                // A tapped link to the same site's own click-through page ("/out/?l=…" on a thumbnail): followed right here,
                // in this tab, with this page as its Referer — opened as new windows they piled up in Tabs as dead pages and
                // the viewer never got to the video (the owner caught it).
                val sameSite = !ad && siteOf(host) == siteOf(android.net.Uri.parse(t.url).host) && siteOf(host).isNotEmpty()
                done = ad || sameSite
                main.post {
                    if (ad || sameSite) {
                        dead += probe
                        runCatching { probe.stopLoading(); probe.destroy() }
                        if (ad) t.blocked++
                        else {
                            t.tappedAt = System.currentTimeMillis()
                            t.openedAt = System.currentTimeMillis()
                            t.pass = url
                            val from = t.url
                            t.web?.loadUrl(url, mapOf("Referer" to from))
                        }
                    } else {
                        // Reuse an existing tab with the exact same URL instead of piling up duplicates in Tabs.
                        val existing = tabs.firstOrNull { it.incognito == t.incognito && it.url == url }
                        if (existing != null) {
                            dead += probe
                            runCatching { probe.stopLoading(); probe.destroy() }
                            val idx = tabs.indexOf(existing); if (idx >= 0) select(idx)
                        } else {
                            // A tapped link to a real page: this very window as a new tab of the same kind (incognito stays
                            // incognito), still loading, its redirects let through.
                            kept = true
                            newTab(incognito = t.incognito)
                            tab.opener = t
                            tab.tappedAt = System.currentTimeMillis()
                            tab.url = url
                            // Too late (let go meanwhile): the tab loads the address in a page of its own instead.
                            if (probe !in dead) tab.adopt = probe
                        }
                    }
                }
                return ad || sameSite
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = decide(request.url.toString())
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { if (url != "about:blank" && decide(url)) view.stopLoading() }
        }
        (msg.obj as? WebView.WebViewTransport)?.webView = probe
        msg.sendToTarget()
        // Nothing came (a window that stays blank): let go after a moment — unless it became a tab.
        main.postDelayed({ if (!kept) { dead += probe; runCatching { probe.destroy() } } }, 8_000)
        return true
    }

    fun newTab(incognito: Boolean = false) {
        tabs.add(BTab((tabs.maxOfOrNull { it.id } ?: 0) + 1, incognito))
        current = tabs.lastIndex
    }

    fun select(i: Int) {
        current = i.coerceIn(0, tabs.lastIndex)
        tab.usedAt = System.currentTimeMillis()
    }

    fun close(i: Int) {
        val t = tabs.getOrNull(i) ?: return
        t.web?.apply {
            if (t.incognito) { clearHistory(); clearCache(true) }
            dead += this
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        tabs.removeAt(i)
        if (t.incognito && tabs.none { it.incognito }) forgetIncognito()
        if (tabs.isEmpty()) tabs.add(BTab(1))
        current = when {
            i < current -> current - 1
            current > tabs.lastIndex -> tabs.lastIndex
            else -> current
        }
    }

    private fun nav(t: BTab, v: WebView) {
        t.canBack = v.canGoBack()
        t.canForward = v.canGoForward()
    }

    /** An address, or words to search for with the chosen [engine]. */
    fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val target = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> (ENGINES.firstOrNull { it.first == engine } ?: ENGINES.first()).second + java.net.URLEncoder.encode(t, "UTF-8")
        }
        val w = tab.web
        val switchingSite = tab.url.isNotBlank() && tab.url != target
        tab.openedAt = System.currentTimeMillis()
        tab.stopped = null
        tab.failed = null
        tab.painted = false
        tab.loading = true
        tab.progress = 0
        if (switchingSite) {
            tab.title = ""
            tab.found.clear()
            tab.children.clear()
        }
        tab.url = target
        // A typed address loads fresh, so a rebuilt page starts on it, not on an old restored history.
        if (w != null && w !in dead) {
            runCatching { w.stopLoading(); w.onResume(); w.resumeTimers() }
            w.loadUrl(target)
            watchStart(tab, target)
            watchPaint(tab, target)
        } else {
            tab.web = null; tab.state = null; tab.url = target; rebuilt++
            watchPaint(tab, target)
        }
    }

    /** Dark pages: always follows the app's dark theme for every site and inner page. */
    @Suppress("DEPRECATION")
    private fun darken(s: android.webkit.WebSettings) {
        runCatching {
            val dark = com.torrentviewer.core.Ink.isDark
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
                androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, dark)
            } else if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.FORCE_DARK)) {
                androidx.webkit.WebSettingsCompat.setForceDark(s, if (dark) androidx.webkit.WebSettingsCompat.FORCE_DARK_ON else androidx.webkit.WebSettingsCompat.FORCE_DARK_OFF)
            }
        }
    }

    /** Re-apply the app's current light/dark mode to all open browser tabs. */
    fun syncTheme() {
        val dark = com.torrentviewer.core.Ink.isDark
        if (lastSyncedDark == dark) return
        lastSyncedDark = dark
        tabs.forEach { t -> t.web?.let { w -> darken(w.settings) } }
    }

    /**
     * The page before; on the first page of a tab another tab's link opened, that tab closes and its opener is shown
     * again (the owner's choice: backing out of a link's tab ends it).
     */
    fun back() {
        val t = tab
        val w = t.web
        if (w != null && w.canGoBack()) { w.goBack(); return }
        val from = t.opener?.takeIf { it in tabs } ?: return
        close(tabs.indexOf(t))
        select(tabs.indexOf(from))
    }
    fun forward() = tab.web?.takeIf { it.canGoForward() }?.goForward()
    /** Reload; a page that's dead (or gone) is made anew on the tab's address ([revive]). */
    fun reload() {
        val t = tab
        val w = t.web
        if (w == null || w in dead) { if (t.url.isNotBlank()) revive(t, t.url); return }
        w.reload()
        watchStart(t, t.url)
    }

    /* ------------------------------------------------------------ bookmarks and history */

    private const val BOOKMARKS = "browserBookmarks"
    private const val HISTORY = "browserHistory"

    val bookmarks = mutableStateListOf<Place>()
    val history = mutableStateListOf<Place>()
    private var loaded = false

    /** Read once, the first time the Browser is shown. */
    fun load() {
        if (loaded) return
        loaded = true
        bookmarks.addAll(read(BOOKMARKS))
        history.addAll(read(HISTORY))
    }

    private fun read(key: String): List<Place> = runCatching {
        val a = JSONArray(Kv.global(key) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Place(it.getString("url"), it.optString("title"), it.optLong("time")) }
    }.getOrDefault(emptyList())

    private fun save(key: String, list: List<Place>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("url", it.url).put("title", it.title).put("time", it.time)) }
        Kv.setGlobal(key, a.toString())
    }

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    fun toggleBookmark(url: String, title: String) {
        if (url.isBlank()) return
        if (!bookmarks.removeAll { it.url == url }) bookmarks.add(0, Place(url, title.ifBlank { url }, System.currentTimeMillis()))
        save(BOOKMARKS, bookmarks.toList())
    }

    fun removeBookmark(p: Place) {
        bookmarks.remove(p)
        save(BOOKMARKS, bookmarks.toList())
    }

    /** A page finished loading: to the top of history (the last 500 kept). */
    private fun visited(url: String, title: String) {
        if (url.isBlank()) return
        history.removeAll { it.url == url }
        history.add(0, Place(url, title.ifBlank { url }, System.currentTimeMillis()))
        while (history.size > 500) history.removeAt(history.lastIndex)
        save(HISTORY, history.toList())
    }

    fun removeVisit(p: Place) {
        history.remove(p)
        save(HISTORY, history.toList())
    }

    fun clearHistory() {
        history.clear()
        save(HISTORY, emptyList())
    }
}

/**
 * A WebView's client that outlives the page engine. Every WebView in the app shares one engine process; when it goes
 * (crashed, ended by Android for memory, or ended by the Browser for hanging), Android closes the whole app unless every
 * WebView still around says it dealt with it. This one does: its view is destroyed (a destroyed view draws nothing and
 * holds nothing), then [onGone] runs for the screen to let it go.
 */
open class SurvivingClient(private val onGone: ((WebView) -> Unit)? = null) : WebViewClient() {
    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        runCatching { view.destroy() }
        runCatching { onGone?.invoke(view) }
        return true
    }
}
