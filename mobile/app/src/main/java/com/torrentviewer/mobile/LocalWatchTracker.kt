package com.torrentviewer.mobile

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.torrentviewer.core.AppScope
import com.torrentviewer.core.Kv
import com.torrentviewer.core.Meta
import com.torrentviewer.core.Title
import com.torrentviewer.core.Watch
import com.torrentviewer.core.WatchCoverage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Handles video files opened from outside WatchHub ("Open with WatchHub" / Android default player):
 * reads the real filename, matches it against public metadata (cached in [Kv]), records the episode
 * as locally available / last-downloaded, and hands the URI straight to [Watch.playExternalUri]
 * so the 75% anti-skip watch tracker marks it Watched automatically.
 */
object LocalWatchTracker {
    fun isVideoUri(context: Context, uri: Uri, mimeHint: String? = null): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "content" && scheme != "file") return false
        val mime = (mimeHint ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()).orEmpty().lowercase()
        if (mime.startsWith("video/")) return true
        val name = displayNameOf(context, uri).lowercase()
        return name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi") ||
            name.endsWith(".mov") || name.endsWith(".webm") || name.endsWith(".m4v") || name.endsWith(".ts")
    }

    fun openExternalVideo(context: Context, watch: Watch, uri: Uri) {
        val appCtx = context.applicationContext
        AppScope.launch {
            val (name, size) = withContext(Dispatchers.IO) {
                displayNameOf(appCtx, uri) to sizeOf(appCtx, uri)
            }
            val parsed = WatchCoverage.parseVideoName(name)
            val matched = withContext(Dispatchers.IO) {
                matchTitle(parsed.query, parsed.year, parsed.ep != null)
            }
            val ep = parsed.ep
            if (matched != null && ep != null) {
                WatchCoverage.recordExternalEpisode(matched.imdb, ep)
            }
            watch.playExternalUri(uri.toString(), name, matched, size)
        }
    }

    private fun displayNameOf(context: Context, uri: Uri): String {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            return File(uri.path.orEmpty()).name.ifBlank { "Video" }
        }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Video"
    }

    private fun sizeOf(context: Context, uri: Uri): Long {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            return runCatching { File(uri.path.orEmpty()).length() }.getOrDefault(0L)
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0) c.getLong(idx) else 0L
                } else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    private suspend fun matchTitle(query: String, year: String?, isSeries: Boolean): Title? {
        val norm = query.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()
        if (norm.length < 2) return null
        val kind = if (isSeries) "tv" else "movie"
        val cacheKey = "extmatch:$kind:$norm:${year.orEmpty()}"
        Kv.get(cacheKey)?.let { raw ->
            runCatching {
                val o = JSONObject(raw)
                val imdb = o.optString("imdb")
                if (imdb.isNotBlank()) return Title(
                    imdb = imdb,
                    kind = o.optString("kind", kind),
                    title = o.optString("title", query),
                    year = o.optString("year").ifBlank { null },
                    poster = o.optString("poster").ifBlank { null },
                )
            }
        }
        val hits = runCatching { Meta.search(query, kind) }.getOrDefault(emptyList())
        val fallback = if (hits.isEmpty()) runCatching { Meta.search(query, if (isSeries) "movie" else "tv") }.getOrDefault(emptyList()) else emptyList()
        val pool = if (hits.isNotEmpty()) hits else fallback
        val best = pool.firstOrNull { t ->
            year != null && t.year?.startsWith(year) == true && t.title.lowercase().contains(norm.split(' ').first())
        } ?: pool.firstOrNull { t ->
            t.title.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim() == norm
        } ?: pool.firstOrNull() ?: return null

        val json = JSONObject().apply {
            put("imdb", best.imdb)
            put("kind", best.kind)
            put("title", best.title)
            best.year?.let { put("year", it) }
            best.poster?.let { put("poster", it) }
        }
        Kv.cache(cacheKey, json.toString())
        return best
    }
}
