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
        assertEquals("1h:56", episodeTimeLabel("116 min"))
        assertEquals("1h 56m", episodeTimeLabel("116 min", wide = true))
        assertEquals("56m", episodeTimeLabel("56 min"))
        assertEquals("1h", episodeTimeLabel("60 min"))
        assertEquals("2h", episodeTimeLabel("120 min", wide = true))
    }

    @Test fun timeLabelShowsOnlyTheEpisodesOwnRuntime() {
        // No series fallback: an episode without its own runtime shows nothing, rather than
        // stamping the one series figure on every row and making them all look identical.
        assertNull(episodeTimeLabel(null))
        assertEquals("58m", episodeTimeLabel("58 min"))
    }

    @Test fun scoreLabelIsCompact() {
        assertEquals("R:8.4", episodeScoreLabel("8.4"))
        assertEquals("R:7.0", episodeScoreLabel("7"))
        assertNull(episodeScoreLabel(null))
        assertNull(episodeScoreLabel(""))
    }

    @Test fun fillsMissingRuntimeAndRatingFromExtra() {
        val base = listOf(Episode("tt1:1:1", 1, 1, "Pilot", null, null, "2020-01-01"))
        val extra = listOf(Episode("x", 1, 1, "Pilot (TMDB)", "Synopsis", "thumb.jpg", "2020-01-02", rating = "8.1", runtime = "42 min"))
        val out = withEpisodeMeta(base, extra).first()
        // Gaps filled from TMDB…
        assertEquals("8.1", out.rating)
        assertEquals("42 min", out.runtime)
        assertEquals("Synopsis", out.overview)
        assertEquals("thumb.jpg", out.thumbnail)
        // …but the base keeps its own id, name and air date (never overwritten by TMDB's).
        assertEquals("tt1:1:1", out.id)
        assertEquals("Pilot", out.name)
        assertEquals("2020-01-01", out.released)
    }

    @Test fun keepsBaseValuesWhenItAlreadyHasThem() {
        val base = listOf(Episode("tt1:1:1", 1, 1, "Pilot", "Mine", "mine.jpg", "2020-01-01", rating = "9.0", runtime = "60 min"))
        val extra = listOf(Episode("x", 1, 1, "Other", "Theirs", "theirs.jpg", "2019-01-01", rating = "1.0", runtime = "1 min"))
        val out = withEpisodeMeta(base, extra).first()
        assertEquals("9.0", out.rating)
        assertEquals("60 min", out.runtime)
        assertEquals("Mine", out.overview)
    }

    @Test fun leavesUnmatchedAndEmptyAlone() {
        val base = listOf(Episode("tt1:2:5", 2, 5, "Later", null, null, null))
        // No episode for season 2 episode 5 in the extra, and an empty extra: both return the base untouched.
        assertEquals(base, withEpisodeMeta(base, listOf(Episode("x", 1, 1, "A", null, null, null, "7.0", "20 min"))))
        assertEquals(base, withEpisodeMeta(base, emptyList()))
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
