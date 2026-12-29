package com.torrentviewer.mobile.nuvio

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.torrentviewer.core.Episode
import com.torrentviewer.core.Hit
import com.torrentviewer.core.Scope
import com.torrentviewer.core.StreamOnly
import com.torrentviewer.core.Title
import com.torrentviewer.core.Tmdb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class NuvioScraper(
    val id: String,
    val name: String,
    val filename: String,
    val supportedTypes: List<String>,
    val enabled: Boolean,
    val repoUrl: String,
)

data class NuvioRepo(
    val url: String,
    val name: String,
    val version: String,
    val scrapers: List<NuvioScraper>,
) {
    val on: Boolean get() = scrapers.any { it.enabled }
}

/**
 * Lightweight runtime for Nuvio local plugin repositories (manifest.json + JS provider modules).
 *
 * Uses a single lazily-created, off-screen Android WebView (Chromium V8) with `window.fetch` bridged
 * through OkHttp on Dispatchers.IO:
 * - Zero extra Gradle/native dependencies.
 * - Full ES6+, Promises, async/await, URL, atob/btoa support.
 * - Non-blocking background network requests with CORS bypassed.
 */
object NuvioPlugins {
    private const val STORE_FILE = "nuvio_plugins.json"
    private const val JS_DIR = "nuvio_js"
    private const val SCRAPER_TIMEOUT_MS = 20_000L

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private var appContext: Context? = null
    private var webView: WebView? = null
    private var engineReady = false
    private val nextCallId = AtomicInteger(1)
    private val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val scraperSlots = Semaphore(4)

    private val _repos = MutableStateFlow<List<NuvioRepo>>(emptyList())
    val repos: StateFlow<List<NuvioRepo>> = _repos

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        ioScope.launch { loadSaved() }
    }

    fun scrapers(): List<NuvioScraper> =
        _repos.value.flatMap { it.scrapers }.filter { it.enabled }

    fun scraperNames(): List<String> = scrapers().map { it.name }.distinct()

    /** True when [text] parses as a Nuvio plugin manifest (has a `scrapers` array). */
    fun isManifestJson(text: String): Boolean = runCatching {
        val obj = JSONObject(text.trim())
        val arr = obj.optJSONArray("scrapers")
        arr != null && arr.length() > 0
    }.getOrDefault(false)

    private fun jsDir(): File {
        val ctx = checkNotNull(appContext) { "NuvioPlugins not initialized" }
        return File(ctx.filesDir, JS_DIR).apply { mkdirs() }
    }

    private fun storeFile(): File {
        val ctx = checkNotNull(appContext) { "NuvioPlugins not initialized" }
        return File(ctx.filesDir, STORE_FILE)
    }

    private fun fileKey(repoUrl: String, filename: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$repoUrl|$filename".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }.take(24) + ".js"
    }

    private fun resolveRelative(manifestUrl: String, filename: String): String {
        if (filename.startsWith("http://", true) || filename.startsWith("https://", true)) return filename
        val base = manifestUrl.substringBefore('?').substringBeforeLast('/') + "/"
        return runCatching { URI(base).resolve(filename.trimStart('/')).toString() }.getOrElse { base + filename.trimStart('/') }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) WatchHub/1.0")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} from $url")
            return resp.body?.string().orEmpty()
        }
    }

    suspend fun addRepo(manifestUrl: String): NuvioRepo = withContext(Dispatchers.IO) {
        val cleanUrl = manifestUrl.trim()
        val body = fetchText(cleanUrl)
        if (!isManifestJson(body)) {
            throw IllegalArgumentException("Not a Nuvio plugin manifest")
        }
        val json = JSONObject(body)
        val repoName = json.optString("name").ifBlank {
            runCatching { URI(cleanUrl).host.orEmpty() }.getOrDefault("Nuvio Repo")
        }
        val version = json.optString("version").ifBlank { "1.0" }
        val arr = json.getJSONArray("scrapers")
        val list = mutableListOf<NuvioScraper>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val id = s.optString("id").ifBlank { continue }
            val name = s.optString("name").ifBlank { id }
            val filename = s.optString("filename").ifBlank { continue }
            val enabled = s.optBoolean("enabled", true)
            val typesArr = s.optJSONArray("supportedTypes")
            val types = buildList {
                if (typesArr != null) {
                    for (t in 0 until typesArr.length()) {
                        typesArr.optString(t).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                if (isEmpty()) {
                    add("movie")
                    add("tv")
                }
            }
            list += NuvioScraper(id, name, filename, types, enabled, cleanUrl)
        }
        // Cache each enabled provider JS file in parallel.
        coroutineScope {
            list.filter { it.enabled }.map { sc ->
                async {
                    val jsUrl = resolveRelative(cleanUrl, sc.filename)
                    val code = runCatching { fetchText(jsUrl) }.getOrNull()
                    if (!code.isNullOrBlank()) {
                        File(jsDir(), fileKey(cleanUrl, sc.filename)).writeText(code)
                    }
                }
            }.forEach { it.await() }
        }
        val repo = NuvioRepo(cleanUrl, repoName, version, list)
        val updated = _repos.value.filterNot { it.url == cleanUrl } + repo
        _repos.value = updated
        save()
        repo
    }

    fun toggleRepo(url: String, enabled: Boolean) {
        _repos.value = _repos.value.map { repo ->
            if (repo.url == url) repo.copy(scrapers = repo.scrapers.map { it.copy(enabled = enabled) })
            else repo
        }
        ioScope.launch { save() }
    }

    fun removeRepo(url: String) {
        val removed = _repos.value.firstOrNull { it.url == url }
        _repos.value = _repos.value.filterNot { it.url == url }
        removed?.scrapers?.forEach { sc ->
            runCatching { File(jsDir(), fileKey(url, sc.filename)).delete() }
        }
        ioScope.launch { save() }
    }

    private fun loadSaved() {
        val file = storeFile()
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            val out = mutableListOf<NuvioRepo>()
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val url = r.optString("url").ifBlank { continue }
                val name = r.optString("name").ifBlank { url }
                val version = r.optString("version").ifBlank { "1.0" }
                val sArr = r.optJSONArray("scrapers") ?: JSONArray()
                val scrapers = mutableListOf<NuvioScraper>()
                for (j in 0 until sArr.length()) {
                    val s = sArr.optJSONObject(j) ?: continue
                    val id = s.optString("id").ifBlank { continue }
                    val sName = s.optString("name").ifBlank { id }
                    val filename = s.optString("filename").ifBlank { continue }
                    val enabled = s.optBoolean("enabled", true)
                    val tArr = s.optJSONArray("supportedTypes") ?: JSONArray()
                    val types = (0 until tArr.length()).mapNotNull { tArr.optString(it).takeIf(String::isNotBlank) }
                        .ifEmpty { listOf("movie", "tv") }
                    scrapers += NuvioScraper(id, sName, filename, types, enabled, url)
                }
                out += NuvioRepo(url, name, version, scrapers)
            }
            _repos.value = out
        }
    }

    private fun save() {
        runCatching {
            val arr = JSONArray()
            _repos.value.forEach { repo ->
                val sArr = JSONArray()
                repo.scrapers.forEach { sc ->
                    sArr.put(
                        JSONObject()
                            .put("id", sc.id)
                            .put("name", sc.name)
                            .put("filename", sc.filename)
                            .put("enabled", sc.enabled)
                            .put("supportedTypes", JSONArray(sc.supportedTypes)),
                    )
                }
                arr.put(
                    JSONObject()
                        .put("url", repo.url)
                        .put("name", repo.name)
                        .put("version", repo.version)
                        .put("scrapers", sArr),
                )
            }
            storeFile().writeText(arr.toString())
        }
    }

    /** Queries all enabled Nuvio scrapers matching [title] and [StreamOnly] in parallel. */
    suspend fun find(title: Title, ep: Episode?, onHits: (List<Hit>) -> Unit): List<Hit> {
        val active = scrapers().filter { sc ->
            val wantType = if (title.isSeries) "tv" else "movie"
            val supports = sc.supportedTypes.any { it.equals(wantType, true) || (wantType == "tv" && it.equals("series", true)) }
            supports && StreamOnly.allows(sc.name)
        }
        if (active.isEmpty()) return emptyList()

        val tmdbId = withContext(Dispatchers.IO) {
            Tmdb.idOf(title.imdb, title.isSeries)?.toString()
        } ?: title.imdb.removePrefix("tmdb:").takeIf { it.all(Char::isDigit) }
            ?: return emptyList()

        val mediaType = if (title.isSeries) "tv" else "movie"
        val season = if (title.isSeries) (ep?.season ?: 1) else null
        val episode = if (title.isSeries) (ep?.episode ?: 1) else null

        val lock = Any()
        val collected = mutableListOf<Hit>()
        coroutineScope {
            active.map { sc ->
                async(Dispatchers.IO) {
                    scraperSlots.withPermit {
                        val got = runCatching {
                            runScraper(sc, tmdbId, mediaType, season, episode, title.imdb)
                        }.getOrDefault(emptyList())
                        if (got.isNotEmpty()) {
                            val snap = synchronized(lock) {
                                collected += got
                                collected.distinctBy { it.id }
                            }
                            onHits(snap)
                        }
                    }
                }
            }.forEach { it.await() }
        }
        return synchronized(lock) { collected.distinctBy { it.id } }
    }

    private suspend fun runScraper(
        sc: NuvioScraper,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
        imdb: String,
    ): List<Hit> {
        val file = File(jsDir(), fileKey(sc.repoUrl, sc.filename))
        val code = if (file.exists()) file.readText() else {
            val fetched = fetchText(resolveRelative(sc.repoUrl, sc.filename))
            if (fetched.isNotBlank()) file.writeText(fetched)
            fetched
        }
        if (code.isBlank()) return emptyList()

        ensureEngine()
        val callId = "c${nextCallId.getAndIncrement()}"
        val deferred = CompletableDeferred<String>()
        pendingCalls[callId] = deferred

        val codeB64 = Base64.encodeToString(code.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val seasonArg = season?.toString() ?: "null"
        val epArg = episode?.toString() ?: "null"
        val js = """
            (function() {
              const __cid = "$callId";
              try {
                const __bin = atob("$codeB64");
                const __bytes = new Uint8Array(__bin.length);
                for (let i = 0; i < __bin.length; i++) __bytes[i] = __bin.charCodeAt(i);
                const __src = new TextDecoder("utf-8").decode(__bytes);
                const module = { exports: {} };
                const exports = module.exports;
                const require = function() { return {}; };
                const __fn = new Function("module", "exports", "require", "fetch", "console", __src + "\n;return (typeof module.exports === 'object' && typeof module.exports.getStreams === 'function') ? module.exports.getStreams : (typeof getStreams === 'function' ? getStreams : null);");
                const __get = __fn(module, exports, require, window.__nuvioFetch, window.__nuvioConsole);
                if (!__get) {
                  window.__NuvioBridge.onResult(__cid, "[]");
                  return;
                }
                Promise.resolve(__get("$tmdbId", "$mediaType", $seasonArg, $epArg))
                  .then(function(res) {
                    window.__NuvioBridge.onResult(__cid, JSON.stringify(Array.isArray(res) ? res : []));
                  })
                  .catch(function() {
                    window.__NuvioBridge.onResult(__cid, "[]");
                  });
              } catch (e) {
                window.__NuvioBridge.onResult(__cid, "[]");
              }
            })();
        """.trimIndent()

        withContext(Dispatchers.Main) {
            webView?.evaluateJavascript(js, null)
        }

        val raw = withTimeoutOrNull(SCRAPER_TIMEOUT_MS) { deferred.await() }
        pendingCalls.remove(callId)
        if (raw.isNullOrBlank()) return emptyList()
        return parseStreams(raw, sc, imdb, mediaType == "tv")
    }

    private fun parseStreams(rawJson: String, sc: NuvioScraper, imdb: String, isSeries: Boolean): List<Hit> {
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Hit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").ifBlank { o.optString("uri") }.ifBlank { continue }
            if (!url.startsWith("http", ignoreCase = true)) continue
            val name = o.optString("title").ifBlank { o.optString("name") }.ifBlank { sc.name }
            val quality = o.optString("quality").takeIf { it.isNotBlank() }
                ?: Regex("""(?i)(2160|1440|1080|720|480|360|240)p|4k""").find(name)?.value
            val headers = mutableMapOf<String, String>()
            o.optJSONObject("headers")?.let { h ->
                h.keys().forEach { k ->
                    h.optString(k).takeIf { it.isNotBlank() }?.let { headers[k] = it }
                }
            }
            val size = o.optLong("size", 0L).coerceAtLeast(0L)
            val mime = o.optString("mime").takeIf { it.isNotBlank() }
                ?: if (Regex("""(?i)\.m3u8($|\?)""").containsMatchIn(url)) "application/x-mpegURL" else null
            out += Hit(
                id = url,
                name = name,
                uri = url,
                seeders = 0,
                leechers = 0,
                size = size,
                quality = quality,
                kind = "link",
                scope = Scope.EPISODE,
                imdb = imdb,
                addon = sc.name,
                headers = headers,
                addonUrl = sc.repoUrl,
                mime = mime,
            )
        }
        return out
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureEngine() {
        if (engineReady && webView != null) return
        val ctx = appContext ?: return
        withContext(Dispatchers.Main) {
            if (engineReady && webView != null) return@withContext
            val wv = WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.blockNetworkImage = true
                addJavascriptInterface(Bridge(), "__NuvioBridge")
            }
            val html = """
                <!doctype html><html><head><meta charset="utf-8"><script>
                window.__nuvioPending = {};
                window.__nuvioFid = 0;
                window.__nuvioConsole = { log: function(){}, warn: function(){}, error: function(){} };
                window.__nuvioFetch = function(url, init) {
                  return new Promise(function(resolve, reject) {
                    const id = String(++window.__nuvioFid);
                    window.__nuvioPending[id] = { resolve, reject };
                    const opts = init || {};
                    const method = (opts.method || "GET").toUpperCase();
                    const headers = opts.headers ? JSON.stringify(opts.headers) : "{}";
                    const body = opts.body != null ? String(opts.body) : "";
                    window.__NuvioBridge.nativeFetch(id, String(url), method, headers, body);
                  });
                };
                window.__nuvioResolveFetch = function(id, status, ok, headersJson, bodyText) {
                  const p = window.__nuvioPending[id];
                  if (!p) return;
                  delete window.__nuvioPending[id];
                  const hdrs = JSON.parse(headersJson || "{}");
                  const lower = {};
                  Object.keys(hdrs).forEach(k => lower[k.toLowerCase()] = hdrs[k]);
                  p.resolve({
                    ok: ok,
                    status: status,
                    headers: { get: function(k) { return lower[String(k).toLowerCase()] || null; } },
                    text: function() { return Promise.resolve(bodyText); },
                    json: function() { try { return Promise.resolve(JSON.parse(bodyText)); } catch (e) { return Promise.reject(e); } }
                  });
                };
                window.__nuvioRejectFetch = function(id, msg) {
                  const p = window.__nuvioPending[id];
                  if (!p) return;
                  delete window.__nuvioPending[id];
                  p.reject(new Error(msg || "fetch failed"));
                };
                </script></head><body></body></html>
            """.trimIndent()
            wv.loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
            webView = wv
            engineReady = true
        }
    }

    private class Bridge {
        @JavascriptInterface
        fun onResult(callId: String, json: String) {
            pendingCalls.remove(callId)?.complete(json)
        }

        @JavascriptInterface
        fun nativeFetch(id: String, url: String, method: String, headersJson: String, body: String) {
            ioScope.launch {
                try {
                    val rb = Request.Builder().url(url)
                    val hdrs = runCatching { JSONObject(headersJson) }.getOrNull()
                    if (hdrs != null) {
                        hdrs.keys().forEach { k ->
                            hdrs.optString(k).takeIf { it.isNotBlank() }?.let { rb.header(k, it) }
                        }
                    }
                    if (method != "GET" && method != "HEAD") {
                        val ct = hdrs?.optString("Content-Type")?.takeIf { it.isNotBlank() }
                            ?: "application/json"
                        rb.method(method, body.toRequestBody(ct.toMediaTypeOrNull()))
                    } else {
                        rb.method(method, null)
                    }
                    http.newCall(rb.build()).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        val outHdrs = JSONObject()
                        resp.headers.names().forEach { n -> outHdrs.put(n, resp.header(n).orEmpty()) }
                        val safeBody = JSONObject.quote(text)
                        val safeHdrs = JSONObject.quote(outHdrs.toString())
                        val js = "window.__nuvioResolveFetch(${JSONObject.quote(id)}, ${resp.code}, ${resp.isSuccessful}, $safeHdrs, $safeBody);"
                        withContext(Dispatchers.Main) { webView?.evaluateJavascript(js, null) }
                    }
                } catch (e: Throwable) {
                    val safeMsg = JSONObject.quote(e.message ?: "fetch failed")
                    val js = "window.__nuvioRejectFetch(${JSONObject.quote(id)}, $safeMsg);"
                    withContext(Dispatchers.Main) { webView?.evaluateJavascript(js, null) }
                }
            }
        }
    }
}
