package com.torrentviewer.core

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Lightweight HLS (.m3u8) ad-segment filter.
 *
 * Identifies the primary content host (the host carrying the longest total segment duration)
 * and strips short `#EXT-X-DISCONTINUITY` blocks served from mismatched/ad hosts while
 * leaving master playlists and clean single-host streams untouched.
 */
object HlsAdFilter {
    private const val MAX_AD_BLOCK_SECONDS = 90.0

    private val AD_PATTERNS = listOf(
        "doubleclick", "googlesyndication", "adserver", "imasdk",
        "/ads/", "/ad/", "/preroll", "/midroll", "adbreak",
        "popads", "exoclick", "juicyads", "propellerads",
    )

    private val EXTINF_DURATION = Regex("""#EXTINF:([0-9.]+)""")

    private data class Segment(
        val extinf: String,
        val extraTags: List<String>,
        val uriLine: String,
        val resolvedUri: String,
        val host: String,
        val duration: Double,
    )

    private data class Block(
        val hadDiscontinuity: Boolean,
        val segments: MutableList<Segment> = mutableListOf(),
    ) {
        val totalDuration: Double get() = segments.sumOf { it.duration }
    }

    /** True if [playlist] looks like an HLS media playlist with removable discontinuity blocks. */
    fun hasDiscontinuity(playlist: String): Boolean =
        !playlist.contains("#EXT-X-STREAM-INF") && playlist.contains("#EXT-X-DISCONTINUITY")

    /** Strips ad discontinuity blocks from [playlist], resolving relative URIs against [baseUrl]. */
    fun stripAds(playlist: String, baseUrl: String): String {
        if (!hasDiscontinuity(playlist)) return playlist

        val base = runCatching { URI(baseUrl) }.getOrNull()
        val lines = playlist.lines()
        val header = mutableListOf<String>()
        val footer = mutableListOf<String>()
        val blocks = mutableListOf<Block>()
        var currentBlock = Block(hadDiscontinuity = false)
        var pendingExtinf: String? = null
        val pendingTags = mutableListOf<String>()
        var seenSegment = false

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line == "#EXT-X-ENDLIST" -> {
                    footer.add(raw)
                }
                line == "#EXT-X-DISCONTINUITY" -> {
                    if (currentBlock.segments.isNotEmpty()) blocks.add(currentBlock)
                    currentBlock = Block(hadDiscontinuity = true)
                    pendingExtinf = null
                    pendingTags.clear()
                    seenSegment = true
                }
                line.startsWith("#EXTINF:") -> {
                    pendingExtinf = raw
                    seenSegment = true
                }
                line.startsWith("#") -> {
                    if (!seenSegment) header.add(raw) else pendingTags.add(raw)
                }
                pendingExtinf != null -> {
                    val resolved = runCatching { base?.resolve(line)?.toString() ?: line }.getOrDefault(line)
                    val host = runCatching { URI(resolved).host?.lowercase().orEmpty() }.getOrDefault("")
                    val dur = EXTINF_DURATION.find(pendingExtinf)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                    currentBlock.segments.add(
                        Segment(
                            extinf = pendingExtinf,
                            extraTags = pendingTags.toList(),
                            uriLine = raw,
                            resolvedUri = resolved,
                            host = host,
                            duration = dur,
                        ),
                    )
                    pendingExtinf = null
                    pendingTags.clear()
                }
                else -> {
                    if (!seenSegment) header.add(raw) else pendingTags.add(raw)
                }
            }
        }
        if (currentBlock.segments.isNotEmpty()) blocks.add(currentBlock)
        if (blocks.size <= 1) return playlist

        val durationByHost = mutableMapOf<String, Double>()
        for (b in blocks) {
            for (s in b.segments) {
                if (s.host.isNotEmpty()) {
                    durationByHost[s.host] = (durationByHost[s.host] ?: 0.0) + s.duration
                }
            }
        }
        val mainHost = durationByHost.maxByOrNull { it.value }?.key.orEmpty()

        val kept = blocks.filterNot { b -> isAdBlock(b, mainHost) }
        if (kept.size == blocks.size || kept.isEmpty()) return playlist

        val out = StringBuilder()
        for (h in header) out.appendLine(h)
        kept.forEachIndexed { idx, b ->
            if (idx > 0 && b.hadDiscontinuity) out.appendLine("#EXT-X-DISCONTINUITY")
            for (s in b.segments) {
                for (t in s.extraTags) out.appendLine(t)
                out.appendLine(s.extinf)
                out.appendLine(s.uriLine)
            }
        }
        for (f in footer) out.appendLine(f)
        return out.toString()
    }

    private fun isAdBlock(block: Block, mainHost: String): Boolean {
        if (block.segments.isEmpty()) return false
        val anyAdPattern = block.segments.any { seg ->
            val lower = seg.resolvedUri.lowercase()
            AD_PATTERNS.any { lower.contains(it) }
        }
        if (anyAdPattern) return true
        if (mainHost.isEmpty()) return false
        val mismatchedHost = block.segments.all { it.host.isNotEmpty() && it.host != mainHost }
        return mismatchedHost && block.totalDuration <= MAX_AD_BLOCK_SECONDS
    }

    /**
     * Fetches an `.m3u8` URL and returns the cleaned playlist text only if ad segments
     * were removed; returns `null` if unchanged, not HLS, or if fetching fails.
     */
    fun fetchFiltered(url: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        if (!url.lowercase().contains(".m3u8")) return null
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 4000
            readTimeout = 5000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            if (!hasDiscontinuity(raw)) return null
            val cleaned = stripAds(raw, conn.url.toString())
            if (cleaned == raw) null else cleaned
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
