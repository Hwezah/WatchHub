package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tidying a scene/release filename into a readable name, without reordering words or guessing a year. */
class CleanReleaseNameTest {
    @Test fun stripsResolutionSourceCodecAndGroup() {
        assertEquals("The Movie 2021", cleanReleaseName("The.Movie.2021.1080p.WEBRip.x264-GRP.mkv"))
        assertEquals("Interstellar 2014", cleanReleaseName("Interstellar.2014.BluRay.2160p.x265.HDR-ABC"))
    }

    @Test fun dropsExtensionAndUnderscoresAndBrackets() {
        assertEquals("Some Show S01E02", cleanReleaseName("Some_Show_S01E02_[720p]_HEVC.mkv"))
    }

    @Test fun keepsAnAlreadyCleanName() {
        assertEquals("My Home Video", cleanReleaseName("My Home Video"))
        assertEquals("Dune", cleanReleaseName("Dune.mp4"))
    }

    @Test fun neverReturnsBlank() {
        // Nothing but tags: fall back to the spaced input rather than an empty string.
        assertEquals("1080p", cleanReleaseName("1080p"))
        assertEquals("video", cleanReleaseName("video.mkv"))
    }

    @Test fun doesNotCutInsideAWord() {
        // "webm" as part of a word shouldn't trigger the "web" tag mid-title; a real tag needs a word edge.
        assertEquals("Camelot 2011", cleanReleaseName("Camelot.2011.HDTV.x264-FoV"))
    }
}
