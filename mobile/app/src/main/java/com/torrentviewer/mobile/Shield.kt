package com.torrentviewer.mobile

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.torrentviewer.core.AppScope
import com.torrentviewer.core.Kv
import com.torrentviewer.core.Secrets
import com.torrentviewer.core.hostBlocked
import com.torrentviewer.core.parseHostsList
import com.torrentviewer.core.wireguardForApp
import com.torrentviewer.core.wireguardServer
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The Browser's big blocklist: StevenBlack's unified hosts list (about 100,000 ad, tracker and malware domains), the
 * one most ad blockers start from, fetched once a week and kept on the phone. Read once at launch into memory; a
 * request is checked against it (and its parent domains) before it leaves.
 */
object AdBlock {
    /**
     * The lists, together about 300,000 sites: StevenBlack's unified hosts (ads, trackers, malware) and AdGuard's DNS
     * filter (ad networks, video-ad servers, pop-under and tracking hosts the hosts list lacks).
     */
    private val LISTS = listOf(
        "blocklist.txt" to "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "blocklist-adguard.txt" to "https://raw.githubusercontent.com/AdguardTeam/AdGuardSDNSFilter/gh-pages/Filters/filter.txt",
    )
    private const val WEEK = 7L * 24 * 3600 * 1000
    private lateinit var dir: File

    @Volatile private var hosts: Set<String> = emptySet()

    private val _count = MutableStateFlow(0)
    /** How many sites the lists hold: Settings → Browser says it. */
    val count: StateFlow<Int> = _count

    fun init(context: Context) {
        if (::dir.isInitialized) return
        dir = context.applicationContext.filesDir
        AppScope.launch(Dispatchers.IO) {
            runCatching { load() }
            val stale = LISTS.any { (name, _) -> File(dir, name).let { !it.exists() || System.currentTimeMillis() - it.lastModified() > WEEK } }
            if (stale) runCatching { update() }
        }
    }

    /** Every list kept on the phone, read into one set. */
    private fun load() {
        val all = HashSet<String>(320_000)
        LISTS.forEach { (name, _) -> File(dir, name).takeIf { it.exists() }?.let { all += parseHostsList(it.readText()) } }
        hosts = all
        _count.value = all.size
    }

    /** Fetched afresh (Settings' "Update Now", and weekly by itself). A list that fails keeps its last good copy. */
    suspend fun update() = withContext(Dispatchers.IO) {
        val client = okhttp3.OkHttpClient()
        var got = 0
        LISTS.forEach { (name, url) ->
            runCatching {
                val text = client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) error("${r.code}")
                    r.body?.string().orEmpty()
                }
                if (parseHostsList(text).size < 1000) error("empty")
                File(dir, name).writeText(text)
                got++
            }
        }
        load()
        if (got == 0) error("The blocklists didn't download; the copies already here are still used")
    }

    fun updatedAt(): Long = if (::dir.isInitialized) LISTS.maxOf { (name, _) -> File(dir, name).lastModified() } else 0

    fun blocks(host: String): Boolean = hosts.isNotEmpty() && hostBlocked(host, hosts)

    /**
     * Ad boxes a page still lays out once their contents are blocked, hidden by style: Google's slots, common ad
     * containers, sticky ad bars. Specific names only, so a site's own "ad"-something classes don't vanish.
     */
    const val HIDE_SCRIPT = """
(function(){
if(!document.getElementById('wh-adhide')){
var s=document.createElement('style');s.id='wh-adhide';
s.textContent='ins.adsbygoogle,[id^="google_ads"],[id^="div-gpt-ad"],[data-ad-slot],[data-ad-client],[data-ad-unit],'+
'iframe[src*="doubleclick"],iframe[src*="googlesyndication"],iframe[id^="google_ads_iframe"],'+
'.adsbox,.ad-container,.ad-wrapper,.ad-banner,.ad-slot,.ad-unit,.advertisement,.advert,.sponsored-ad,.ad-box,.ad_box,.ad-holder,.ad-space,.ad-placeholder,.ad-label,.ad-content,.ad-block,'+
'[class*="AdSlot"],[class*="ad-box"],[class*="ad_box"],[class*="ad-holder"],[class*="ad-space"],[class*="ad-placeholder"],[class*="sticky-ad"],[class*="adsense"],'+
'[id*="ad-banner"],[id*="adbanner"],[id*="ad-box"],[id*="ad_box"],[aria-label="Advertisement"],'+
'div[id^="taboola"],div[class*="taboola"],div[id^="outbrain"],div[class*="OUTBRAIN"],.mgbox,[id^="mgid"],.popunder,.ad-overlay'+
'{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;margin:0!important;padding:0!important;}';
(document.head||document.documentElement).appendChild(s);
}
if(window.__whAdShells)return;window.__whAdShells=1;
var LABEL=/^(advertisement|sponsored|ads?|publicidad|anzeige)$/i;
function hideEl(el){if(!el||el.nodeType!==1||el.__whHid)return;el.__whHid=1;el.style.setProperty('display','none','important');el.style.setProperty('min-height','0','important');el.style.setProperty('height','0','important');el.style.setProperty('margin','0','important');el.style.setProperty('padding','0','important');}
function cleanShells(){
try{
var nodes=document.querySelectorAll('div,span,p,section,aside,small');
for(var i=0;i<nodes.length;i++){
var el=nodes[i];
if(el.__whHid||el.children.length>0)continue;
var t=(el.textContent||'').trim();
if(!t||t.length>18||!LABEL.test(t))continue;
var box=el.parentElement;
if(box&&box!==document.body&&box!==document.documentElement){
var bt=(box.textContent||'').replace(LABEL,'').trim();
if(bt.length<=2&&!box.querySelector('article,main,h1,h2,p a[href]:not([href*="doubleclick"])')){
hideEl(box);continue;
}
}
hideEl(el);
}
document.querySelectorAll('ins.adsbygoogle,[id^="div-gpt-ad"],[data-ad-slot]').forEach(function(ad){
var p=ad.parentElement;
if(p&&p!==document.body&&p!==document.documentElement){
var pt=(p.textContent||'').replace(LABEL,'').trim();
if(pt.length<=2&&!p.querySelector('article,main,h1,h2,p'))hideEl(p);
}
});
}catch(e){}
}
cleanShells();
setTimeout(cleanShells,600);
setTimeout(cleanShells,1800);
setTimeout(cleanShells,3500);
})();
"""
}

/**
 * Run in every page before its own scripts (where the phone's WebView allows it, else as early as it can):
 *
 * - YouTube: the ad slots taken out of the player's data before the player reads it (as uBlock's "json-prune"),
 *   so no ad is ever scheduled.
 * - Any player: a Skip button pressed the moment it appears; an ad video (Google IMA, Video.js and JW Player ad
 *   states, YouTube's ad-showing) muted and sent to its end in a split second.
 */
const val SHIELD_SCRIPT = """
(function(){if(window.__whShield)return;window.__whShield=1;
var AD=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams','adBreakParams'];
function strip(o){try{if(o&&typeof o==='object'){AD.forEach(function(k){if(k in o)delete o[k]});if(o.playerResponse)strip(o.playerResponse);}}catch(e){}return o;}
var jp=JSON.parse;JSON.parse=function(){return strip(jp.apply(this,arguments));};
try{var keep;Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return keep},set:function(v){keep=strip(v)}});}catch(e){}
if(window.Response&&Response.prototype.json){var rj=Response.prototype.json;Response.prototype.json=function(){return rj.apply(this,arguments).then(strip);};}
var SKIP='.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.videoAdUiSkipButton,.jw-skip,.jw-skiptext,.vjs-ad-skip,'+
'[class*="skip-ad"],[class*="skipAd"],[class*="ad-skip"],[id*="skip-ad"],[id*="skipAd"],button[aria-label^="Skip"]';
var ADVID='.ad-showing video,.ad-interrupting video,.vjs-ad-playing video,.jw-flag-ads video,.ima-ad-container video,'+
'[class*="preroll"] video,[id*="preroll"] video,[class*="ad-player"] video';
setInterval(function(){try{
document.querySelectorAll(SKIP).forEach(function(b){try{b.click()}catch(e){}});
document.querySelectorAll(ADVID).forEach(function(v){v.muted=true;if(isFinite(v.duration)&&v.duration>0&&v.currentTime<v.duration-0.2)v.currentTime=v.duration-0.1;v.playbackRate=16;});
}catch(e){}},300);
})();
"""

/** Where the VPN stands, for the switch and Settings. */
enum class VpnState { OFF, CONNECTING, ON, FAILED }

/**
 * A WireGuard VPN inside the app (the owner's choice): a config file from Mullvad, Proton VPN or any WireGuard
 * provider, imported once and kept encrypted in [Secrets]. By default only this app's traffic — streams, downloads,
 * the Browser — goes through it, the rest of the phone untouched; "Whole phone" sends everything. The official
 * WireGuard library (GoBackend) runs the tunnel; Android asks once for leave to set up a VPN.
 */
object Vpn {
    private const val CONFIG = "wireguardConfig"
    private const val ON = "vpnOn"
    private const val ONLY_APP = "vpnOnlyApp"
    private const val BLOCK_ADS = "vpnBlockAds"
    // Set once the whole-phone VPN has been forced off for installs that carried it on from before (see init).
    private const val RESET_ONCE = "vpnResetOnce"
    private lateinit var app: Context
    private var backend: GoBackend? = null

    private val _state = MutableStateFlow(VpnState.OFF)
    val state: StateFlow<VpnState> = _state
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _blockAds = MutableStateFlow(false)
    val blockAdsFlow: StateFlow<Boolean> = _blockAds
    private val _onlyApp = MutableStateFlow(true)
    val onlyAppFlow: StateFlow<Boolean> = _onlyApp

    private val tunnel = object : Tunnel {
        override fun getName() = "watchhub"
        override fun onStateChange(newState: Tunnel.State) {
            _state.value = if (newState == Tunnel.State.UP) VpnState.ON else VpnState.OFF
        }
    }

    /** Called at launch: a VPN left on comes back on, if Android still allows it (no prompt needed). */
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        // One-time: the whole-phone VPN is off by default, so an install that had it on from a previous build is turned
        // off once here (the owner's ask). Reversible — the VPN page turns either back on. Runs before the restart below,
        // so nothing comes back up.
        // Always start OFF on app boot so the VPN/ad-shield never turns itself on unexpectedly.
        Kv.setGlobal(RESET_ONCE, "1")
        Kv.setGlobal(ON, "0")
        Kv.setGlobal(BLOCK_ADS, "0")
        _blockAds.value = false
        _onlyApp.value = onlyApp
        _state.value = VpnState.OFF
        runCatching { AdShield.stop(app) }
    }

    fun hasConfig() = !Secrets.get(CONFIG).isNullOrBlank()

    /** The config as it was imported, for the viewer to copy out (VPN page → Copy Config): it holds their private key. */
    fun configText(): String? = Secrets.get(CONFIG)?.takeIf { it.isNotBlank() }

    /** The server the config connects to, to show. */
    fun server(): String? = Secrets.get(CONFIG)?.let(::wireguardServer)

    var onlyApp: Boolean
        get() = Kv.global(ONLY_APP) != "0"
        set(v) {
            Kv.setGlobal(ONLY_APP, if (v) "1" else "0")
            _onlyApp.value = v
            if (_state.value == VpnState.ON) connect()
        }

    /**
     * Block ads and trackers across the phone (off by default). Android allows one VPN at a time, so this shares the
     * slot with WireGuard: while the VPN is on it rides the tunnel's DNS (the config's DNS is swapped for an ad-blocking
     * resolver — whole phone with [onlyApp] off, WatchHub only with it on); while the VPN is off the DNS-only [AdShield]
     * runs on its own. Flipping this reconnects the tunnel or starts/stops the shield as needed.
     */
    var blockAds: Boolean
        get() = Kv.global(BLOCK_ADS) == "1"
        set(v) {
            Kv.setGlobal(BLOCK_ADS, if (v) "1" else "0")
            _blockAds.value = v
            // VPN on: reconnect so the tunnel's DNS changes. VPN off: start or stop the DNS-only shield.
            if (_state.value == VpnState.ON) connect() else syncAdShield()
        }

    /**
     * Keep the one VPN slot used by whichever is wanted: WireGuard owns it when up (ad blocking then rides its DNS),
     * otherwise the DNS-only [AdShield] runs when ad blocking is on. Called whenever either toggle changes.
     */
    private fun syncAdShield() {
        if (!::app.isInitialized) return
        if (_state.value == VpnState.ON || _state.value == VpnState.CONNECTING) { AdShield.stop(app); return }
        if (blockAds && AdShield.ready(app)) AdShield.start(app) else AdShield.stop(app)
    }

    /** A config file's text, checked before it's kept. Null when it's fine, else why not. */
    fun import(raw: String): String? {
        // As files come: a byte-order mark first, Windows line ends, spaces around lines.
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').lines().joinToString("\n") { it.trim() }.trim()
        if (text.isEmpty()) return "That file was empty or couldn't be opened. Pick the .conf again, or paste the config."
        if (!text.contains("[Interface]", true) || !text.contains("PrivateKey", true)) return "That isn't a WireGuard config: it has no [Interface] with a PrivateKey."
        val err = runCatching { Config.parse(text.byteInputStream()) }.exceptionOrNull()
        if (err != null) {
            val why = (err as? com.wireguard.config.BadConfigException)?.let { e -> "${e.reason.name.lowercase().replace('_', ' ')} in ${e.section.name.lowercase()} ${e.location.name.lowercase().replace('_', ' ')}" + (e.text?.let { t -> " (\"$t\")" } ?: "") }
            return "That config couldn't be read: ${why ?: err.message ?: err.javaClass.simpleName}"
        }
        Secrets.put(CONFIG, text)
        if (_state.value == VpnState.ON) connect()
        return null
    }

    fun forget() {
        disconnect()
        Secrets.put(CONFIG, null)
    }

    /** Android's "allow this VPN" screen, when it hasn't been allowed yet; null when it has. */
    fun permission(): Intent? = VpnService.prepare(app)

    /** Up, with the kept config (rewritten for "only this app"). Allowed by Android already ([permission] null). */
    fun connect() {
        val text = Secrets.get(CONFIG) ?: return
        _state.value = VpnState.CONNECTING
        _error.value = null
        Kv.setGlobal(ON, "1")
        // The WireGuard tunnel is about to take the one VPN slot, so the DNS-only shield steps aside.
        AdShield.stop(app)
        AppScope.launch(Dispatchers.IO) {
            runCatching {
                val b = backend ?: GoBackend(app).also { backend = it }
                val config = Config.parse(wireguardForApp(text, app.packageName, onlyApp, blockAds).byteInputStream())
                // From the top: a change of mode or config takes effect.
                runCatching { b.setState(tunnel, Tunnel.State.DOWN, null) }
                b.setState(tunnel, Tunnel.State.UP, config)
            }.onSuccess { _state.value = VpnState.ON }.onFailure {
                _state.value = VpnState.FAILED
                _error.value = "Couldn't connect: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    fun disconnect() {
        Kv.setGlobal(ON, "0")
        _state.value = VpnState.OFF
        if (!blockAds && ::app.isInitialized) {
            AdShield.stop(app)
        }
        AppScope.launch(Dispatchers.IO) {
            runCatching { backend?.setState(tunnel, Tunnel.State.DOWN, null) }
            _state.value = VpnState.OFF
            syncAdShield()
        }
    }
}
