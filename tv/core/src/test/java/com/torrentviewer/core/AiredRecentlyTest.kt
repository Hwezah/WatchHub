package com.torrentviewer.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "NEW" badge logic: an episode is new when its aired date is within the window and not in the future. */
class AiredRecentlyTest {
    private fun utc(day: String) = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(day)!!.time

    private val now = utc("2024-02-15") + 12L * 60 * 60 * 1000 // midday on the 15th

    @Test fun recentIsNew() {
        assertTrue("five days ago", airedRecently("2024-02-10", now))
        assertTrue("aired today", airedRecently("2024-02-15", now))
    }

    @Test fun oldIsNotNew() {
        assertFalse("45 days ago", airedRecently("2024-01-01", now))
    }

    @Test fun futureIsNotNew() {
        assertFalse("airs in two weeks", airedRecently("2024-03-01", now))
    }

    @Test fun isoTimestampIsParsed() {
        assertTrue(airedRecently("2024-02-12T00:00:00.000Z", now))
    }

    @Test fun missingOrGarbageDate() {
        assertFalse(airedRecently(null, now))
        assertFalse(airedRecently("", now))
        assertFalse(airedRecently("n/a", now))
        assertFalse(airedRecently("2024", now))
    }

    @Test fun windowIsInclusiveOfItsDays() {
        // 14-day default window plus the aired day itself: 14 days before midday still counts.
        assertTrue(airedRecently("2024-02-01", now))
        assertFalse(airedRecently("2024-01-20", now))
    }
}
