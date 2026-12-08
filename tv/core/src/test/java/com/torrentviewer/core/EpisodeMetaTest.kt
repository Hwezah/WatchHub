package com.torrentviewer.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The per-episode rating/runtime parse and their compact row labels. */
class EpisodeMetaTest {
    @Test fun readsRatingUnderEitherKey() {
        assertEquals("8.4", episodeRatingOf(JSONObject().put("rating", "8.4")))
        assertEquals("7.9", episodeRatingOf(JSONObject().put("imdbRating", "7.9")))
        // A numeric JSON value still comes back as its string form.
        assertEquals("8.6", episodeRatingOf(JSONObject().put("rating", 8.6)))
        assertNull(episodeRatingOf(JSONObject()))
    }

    @Test fun readsRuntimeUnderEitherKey() {
        assertEquals("58 min", episodeRuntimeOf(JSONObject().put("runtime", "58 min")))
        assertEquals("42 min", episodeRuntimeOf(JSONObject().put("duration", "42 min")))
        assertNull(episodeRuntimeOf(JSONObject()))
    }

    @Test fun timeLabelTightensWithSpace() {
        assertEquals("1h:56", episodeTimeLabel("116 min", null))
        assertEquals("1h 56m", episodeTimeLabel("116 min", null, wide = true))
        assertEquals("56m", episodeTimeLabel("56 min", null))
        assertEquals("1h", episodeTimeLabel("60 min", null))
        assertEquals("2h", episodeTimeLabel("120 min", null, wide = true))
    }

    @Test fun timeLabelFallsBackToSeries() {
        assertEquals("58m", episodeTimeLabel(null, "58 min"))
        assertNull(episodeTimeLabel(null, null))
    }

    @Test fun scoreLabelIsCompact() {
        assertEquals("R:8.4", episodeScoreLabel("8.4"))
        assertEquals("R:7.0", episodeScoreLabel("7"))
        assertNull(episodeScoreLabel(null))
        assertNull(episodeScoreLabel(""))
    }

    @Test fun episodesRoundTripRatingAndRuntime() {
        val t = Title(
            imdb = "tt1", kind = "tv", title = "Show",
            episodes = listOf(Episode("tt1:1:1", 1, 1, "Pilot", null, null, "2020-01-01", rating = "8.4", runtime = "58 min")),
        )
        val back = titlesFrom(titlesJson(listOf(t))).first().episodes.first()
        assertEquals("8.4", back.rating)
        assertEquals("58 min", back.runtime)
    }
}
