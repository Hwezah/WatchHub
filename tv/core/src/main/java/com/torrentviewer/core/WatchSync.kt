package com.torrentviewer.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Optional, user-hosted cloud sync for watch history (manual watched marks, playback coverage, and resume points).
 * Zero server URL, database ID, or sync code is hardcoded — when either setting is blank, no network call is ever made.
 */
object WatchSync {
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val MAX_PAYLOAD_CHARS = 950_000
    private val random = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var pushJob: Job? = null
    private var launchedPull = false

    sealed class Result {
        data class Ok(val message: String, val updatedAt: Long) : Result()
        data object Disabled : Result()
        data class Error(val message: String) : Result()
    }

    /** Generates a random 12-character code such as `WH-7K4M-9P2R`. */
    fun generateCode(): String {
        fun chunk(): String = buildString(4) {
            repeat(4) { append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)]) }
        }
        return "WH-${chunk()}-${chunk()}"
    }

    fun normalizeUrl(raw: String): String {
        val s = raw.trim().trimEnd('/')
        return if (s.endsWith("/sync", ignoreCase = true)) s.dropLast(5).trimEnd('/') else s
    }

    fun normalizeCode(raw: String): String = raw.trim().uppercase()

    fun isConfigured(s: Settings = SettingsStore.value.value): Boolean {
        val url = normalizeUrl(s.syncServerUrl)
        val code = normalizeCode(s.syncCode)
        return (url.startsWith("https://") || url.startsWith("http://")) && code.length in 6..32
    }

    /** Called once when the app opens to pull newer progress silently. */
    fun pullOnLaunch() {
        if (launchedPull) return
        if (!isConfigured()) return
        launchedPull = true
        scope.launch { runCatching { syncNow() } }
    }

    /** Debounced background push triggered after watched marks or playback progress change. */
    fun schedulePush(debounceMs: Long = 2_500L) {
        if (!isConfigured()) return
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(debounceMs)
            runCatching { pushOnly() }
        }
    }

    suspend fun syncNow(): Result = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = SettingsStore.value.value
            val base = normalizeUrl(settings.syncServerUrl)
            val code = normalizeCode(settings.syncCode)
            if (!(base.startsWith("https://") || base.startsWith("http://"))) {
                return@withLock Result.Disabled
            }
            if (code.length !in 6..32) {
                return@withLock Result.Error("Sync code must be 6–32 characters")
            }

            val remote = try {
                getRemote(base, code)
            } catch (e: Exception) {
                return@withLock Result.Error("Couldn't reach sync server: ${e.message ?: "network error"}")
            }

            val localPayload = buildPayload()
            var changed = 0
            if (remote.found && remote.payload != null) {
                changed = mergeRemoteIntoLocal(remote.payload, remote.updatedAt, settings.syncLastAt)
            }

            val mergedPayload = buildPayload()
            val shouldPush = !remote.found ||
                remote.payload == null ||
                mergedPayload.toString() != remote.payload.toString()

            val finalUpdatedAt = if (shouldPush) {
                try {
                    putRemote(base, code, mergedPayload)
                } catch (e: Exception) {
                    return@withLock Result.Error("Couldn't save to sync server: ${e.message ?: "network error"}")
                }
            } else {
                remote.updatedAt
            }

            saveLastAt(finalUpdatedAt)
            val msg = when {
                !remote.found -> "Synced — created backup for $code"
                changed > 0 && shouldPush -> "Synced ($changed updated)"
                changed > 0 -> "Pulled $changed update${if (changed == 1) "" else "s"}"
                shouldPush -> "Pushed local progress"
                else -> "Already up to date"
            }
            Result.Ok(msg, finalUpdatedAt)
        }
    }

    private suspend fun pushOnly() {
        mutex.withLock {
            val settings = SettingsStore.value.value
            if (!isConfigured(settings)) return@withLock
            val base = normalizeUrl(settings.syncServerUrl)
            val code = normalizeCode(settings.syncCode)
            val payload = buildPayload()
            val updatedAt = runCatching { putRemote(base, code, payload) }.getOrNull() ?: return@withLock
            saveLastAt(updatedAt)
        }
    }

    private fun saveLastAt(ts: Long) {
        if (ts <= 0L) return
        val cur = SettingsStore.value.value
        if (cur.syncLastAt != ts) {
            SettingsStore.save(cur.copy(syncLastAt = ts))
        }
    }

    private data class RemoteState(val found: Boolean, val payload: JSONObject?, val updatedAt: Long)

    private fun getRemote(base: String, code: String): RemoteState {
        val enc = URLEncoder.encode(code, "UTF-8")
        val conn = (URL("$base/sync?code=$enc").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException("HTTP $status")
            }
            val o = JSONObject(text)
            return RemoteState(
                found = o.optBoolean("found", false),
                payload = if (o.isNull("payload")) null else o.optJSONObject("payload"),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun putRemote(base: String, code: String, payload: JSONObject): Long {
        val body = JSONObject().put("code", code).put("payload", payload).toString()
        val bytes = body.toByteArray(Charsets.UTF_8)
        val conn = (URL("$base/sync").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException("HTTP $status")
            }
            val o = runCatching { JSONObject(text) }.getOrNull()
            return o?.optLong("updatedAt", System.currentTimeMillis()) ?: System.currentTimeMillis()
        } finally {
            conn.disconnect()
        }
    }

    private fun buildPayload(): JSONObject {
        val manual = JSONObject()
        val cov = JSONObject()
        val entries = Kv.allEntries()
        for ((k, v) in entries) {
            if ('@' in k) continue
            when {
                k.startsWith("manual_watched:") && v.isNotBlank() -> manual.put(k, v)
                k.startsWith("watchcov:") && v.isNotBlank() -> cov.put(k, v)
            }
        }
        val historyArr = JSONArray()
        for (item in History.items.value.take(50)) {
            val j = item.toJson()
            // Drop bulky torrent file listings to stay comfortably below the 1 MB Worker cap.
            j.remove("files")
            j.remove("subtitles")
            j.remove("headers")
            historyArr.put(j)
        }
        val root = JSONObject()
            .put("manual_watched", manual)
            .put("watchcov", cov)
            .put("history", historyArr)

        // If somehow huge, keep trimming oldest history entries until under the cap.
        while (root.toString().length > MAX_PAYLOAD_CHARS && historyArr.length() > 0) {
            historyArr.remove(historyArr.length() - 1)
            root.put("history", historyArr)
        }
        return root
    }

    private fun mergeRemoteIntoLocal(remote: JSONObject, remoteUpdatedAt: Long, localLastAt: Long): Int {
        var changed = 0
        val preferRemoteManual = remoteUpdatedAt > localLastAt

        // 1. Playback coverage bitmasks: OR-merge so real watch progress only ever grows.
        remote.optJSONObject("watchcov")?.let { rCov ->
            val keys = rCov.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("watchcov:")) continue
                val rv = rCov.optString(k)
                if (rv.isBlank()) continue
                val lv = Kv.get(k).orEmpty()
                val merged = mergeBitmask(lv, rv)
                if (merged != lv) {
                    Kv.set(k, merged)
                    changed++
                }
            }
        }

        // 2. Manual watched marks: if remote is newer (or local is empty), adopt remote so unmarks sync too.
        remote.optJSONObject("manual_watched")?.let { rMan ->
            val keys = rMan.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.startsWith("manual_watched:")) continue
                val rSet = rMan.optString(k).split(',').filter { it.isNotBlank() }.toSortedSet()
                val lRaw = Kv.get(k).orEmpty()
                val lSet = lRaw.split(',').filter { it.isNotBlank() }.toSortedSet()
                val nextSet = if (lSet.isEmpty() || preferRemoteManual) rSet else (lSet + rSet).toSortedSet()
                val nextRaw = nextSet.joinToString(",")
                if (nextRaw != lRaw) {
                    Kv.set(k, nextRaw)
                    changed++
                }
            }
        }

        // 3. Resume points / history: merge by uri, keeping whichever copy has the newer timestamp.
        remote.optJSONArray("history")?.let { rHist ->
            val byUri = LinkedHashMap<String, JSONObject>()
            for (item in History.items.value) {
                byUri[item.uri] = item.toJson()
            }
            var histChanged = false
            for (i in 0 until rHist.length()) {
                val rObj = rHist.optJSONObject(i) ?: continue
                val uri = rObj.optString("uri").takeIf { it.isNotBlank() } ?: continue
                val lObj = byUri[uri]
                if (lObj == null) {
                    byUri[uri] = rObj
                    histChanged = true
                    changed++
                } else {
                    val rAt = rObj.optLong("at", 0L)
                    val lAt = lObj.optLong("at", 0L)
                    if (rAt > lAt) {
                        // Preserve any richer local torrent file metadata when taking newer remote position.
                        val merged = JSONObject(lObj.toString())
                        merged.put("at", rAt)
                        if (rObj.has("lastFileIndex")) merged.put("lastFileIndex", rObj.optInt("lastFileIndex"))
                        if (rObj.has("positions")) merged.put("positions", rObj.optJSONObject("positions"))
                        if (rObj.has("durations")) merged.put("durations", rObj.optJSONObject("durations"))
                        if (rObj.has("byteAts")) merged.put("byteAts", rObj.optJSONObject("byteAts"))
                        byUri[uri] = merged
                        histChanged = true
                        changed++
                    }
                }
            }
            if (histChanged) {
                val sorted = byUri.values.sortedByDescending { it.optLong("at", 0L) }.take(50)
                val out = JSONArray()
                sorted.forEach { out.put(it) }
                Kv.set("torrent-history", out.toString())
                History.load()
            }
        }

        return changed
    }

    private fun mergeBitmask(a: String, b: String): String {
        val len = maxOf(a.length, b.length)
        if (len == 0) return ""
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            val ca = if (i < a.length) a[i] else '0'
            val cb = if (i < b.length) b[i] else '0'
            sb.append(if (ca == '1' || cb == '1') '1' else '0')
        }
        return sb.toString()
    }
}
