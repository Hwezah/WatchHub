package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The byte-range HLS size read straight from the playlist, for the browser's "~size" on grabbed streams. */
class HlsSizeTest {
    @Test fun sumsSegmentByteRanges() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MAP:URI="init.mp4",BYTERANGE="800@0"
            #EXTINF:6.0,
            #EXT-X-BYTERANGE:1000@800
            main.mp4
            #EXTINF:6.0,
            #EXT-X-BYTERANGE:2000@1800
            main.mp4
        """.trimIndent()
        // 800 (init map) + 1000 + 2000 = 3800, exact, no network.
        assertEquals(3800L, hlsByteRangeTotal(playlist))
    }

    @Test fun ignoresOffsetAndIsCaseInsensitive() {
        assertEquals(1500L, hlsByteRangeTotal("#ext-x-byterange:1500\nseg.ts"))
    }

    @Test fun nullWhenNoByteRange() {
        // An ordinary playlist (whole-file segments) carries no byte-range tag: sized another way.
        assertNull(hlsByteRangeTotal("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n#EXTINF:6.0,\nseg1.ts"))
        assertNull(hlsByteRangeTotal(""))
    }
}
