package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** The meta-cache sweep: abandoned files go by age, then the least-recently-used go until the rest fits the cap. */
class CacheEvictionsTest {
    private val now = 1_000_000_000_000L

    private fun entry(id: String, bytes: Long, ageMs: Long) = CacheEntry(id, bytes, now - ageMs)

    @Test fun dropsOnlyWhatIsTooOldWhenUnderCap() {
        val entries = listOf(
            entry("old", 10, ageMs = 5_000),
            entry("fresh", 10, ageMs = 100),
        )
        assertEquals(listOf("old"), cacheEvictions(entries, now, capBytes = 1_000, maxAgeMs = 1_000))
    }

    @Test fun keepsEverythingWhenFreshAndUnderCap() {
        val entries = listOf(entry("a", 10, 100), entry("b", 10, 200))
        assertEquals(emptyList<String>(), cacheEvictions(entries, now, capBytes = 1_000, maxAgeMs = 10_000))
    }

    @Test fun evictsLeastRecentlyUsedUntilUnderCap() {
        // All fresh; total 120 > cap 100. Oldest-touched first: "b" (oldest fresh) goes, then total 80 fits.
        val entries = listOf(
            entry("a", 40, 2_000),     // too old -> always evicted
            entry("b", 40, 500),       // oldest of the fresh
            entry("c", 40, 100),
            entry("d", 40, 50),
        )
        val drop = cacheEvictions(entries, now, capBytes = 100, maxAgeMs = 1_000).toSet()
        assertEquals(setOf("a", "b"), drop)
    }

    @Test fun capOfZeroMeansAgeOnly() {
        val entries = listOf(entry("a", 999, 2_000), entry("b", 999, 10))
        assertEquals(listOf("a"), cacheEvictions(entries, now, capBytes = 0, maxAgeMs = 1_000))
    }
}
