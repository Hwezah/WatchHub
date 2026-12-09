package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** The feature tags [streamTags] reads from a release name: Dolby Vision, HDR(10+) and HEVC, in display order. */
class StreamTagsTest {
    @Test fun noneWhenPlain() {
        assertEquals(emptyList<String>(), streamTags("Some.Movie.2021.1080p.WEB-DL.x264-GRP"))
    }

    @Test fun dolbyVisionManyForms() {
        assertEquals(listOf("DV"), streamTags("Movie.2160p.Dolby.Vision.WEB-DL"))
        assertEquals(listOf("DV"), streamTags("Movie.2160p.DoVi.WEB-DL"))
        assertEquals(listOf("DV"), streamTags("Movie 2160p DV WEB-DL"))
    }

    @Test fun dvInsideAWordIsNotATag() {
        // "DVDRip" is a source, not Dolby Vision.
        assertEquals(emptyList<String>(), streamTags("Old.Movie.1999.DVDRip.XviD"))
    }

    @Test fun hdrPlainAndTenPlus() {
        assertEquals(listOf("HDR"), streamTags("Movie.2160p.HDR.WEB-DL"))
        assertEquals(listOf("HDR"), streamTags("Movie.2160p.HDR10.WEB-DL"))
        assertEquals(listOf("HDR10+"), streamTags("Movie.2160p.HDR10+.WEB-DL"))
        assertEquals(listOf("HDR10+"), streamTags("Movie.2160p.HDR10Plus.WEB-DL"))
    }

    @Test fun hevcForms() {
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.x265-GRP"))
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.HEVC"))
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.H.265"))
    }

    @Test fun combinedInDisplayOrder() {
        // Whatever order the name lists them, the tags come out DV, then HDR(10+), then HEVC.
        assertEquals(listOf("DV", "HDR10+", "HEVC"), streamTags("Movie.2160p.x265.HDR10+.Dolby.Vision.WEB-DL"))
    }
}
