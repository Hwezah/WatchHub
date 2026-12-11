package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The download sheet's fall-through order: copies before other files, the base resolution before any higher one. */
class DownloadOrderTest {
    private val MB = 1024L * 1024

    private fun link(id: String, quality: String?, mb: Long, uri: String = "http://host/$id.mkv") =
        Hit(id, id, uri, 0, 0, mb * MB, quality, "movie", Scope.EPISODE, null)

    @Test fun copiesFirstThenSameResThenUpTheChain() {
        val picked = link("p", "720p", 300)
        val copy = link("c", "720p", 301)            // same file, other mirror (within 0.6%)
        val other720 = link("o", "720p", 500)        // same resolution, heavier
        val p1080 = link("hi", "1080p", 2000)        // up the chain
        val p480 = link("lo", "480p", 200)           // lower, only last
        val torrent = Hit("t", "t", "magnet:?xt=urn:btih:aaaa", 50, 0, 300 * MB, "720p", "movie", Scope.EPISODE, null)

        val order = downloadFallbackOrder(picked, listOf(p1080, other720, torrent, copy, p480))
        assertEquals(listOf("p", "c", "o", "hi", "lo"), order.map { it.id })
        assertFalse("torrents are left out of the download sheet", order.any { it.id == "t" })
    }

    @Test fun pickedAlwaysLeadsEvenIfNotInOthers() {
        val picked = link("p", "720p", 300)
        val order = downloadFallbackOrder(picked, listOf(link("a", "1080p", 1500)))
        assertEquals("p", order.first().id)
        assertTrue(order.map { it.id }.contains("a"))
    }

    @Test fun lighterSameResBeatsHeavier() {
        val picked = link("p", "1080p", 4000)
        val lite = link("l", "1080p", 1500)
        val order = downloadFallbackOrder(picked, listOf(lite))
        // Both are 1080p and not copies of the heavy pick, so the lighter one comes right after it.
        assertEquals(listOf("p", "l"), order.map { it.id })
    }
}
