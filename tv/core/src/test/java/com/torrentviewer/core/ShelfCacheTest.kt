package com.torrentviewer.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the browse cache is allowed to remember for its week. An addon that builds its lists when asked can answer with
 * nothing while it is still building, so an empty shelf must never be cached: one such answer used to leave a genre's
 * Shows grid empty for seven days, however well the addon was set up.
 */
class ShelfCacheTest {
    private fun title(id: String) = Title(imdb = id, kind = "tv", title = "Show $id")

    @Test fun anEmptyShelfIsNeverWorthCaching() {
        assertFalse(shelfWorthCaching(emptyList()))
    }

    @Test fun aShelfThatCameIsWorthCaching() {
        assertTrue(shelfWorthCaching(listOf(title("tt1"))))
        assertTrue(shelfWorthCaching(listOf(title("tt1"), title("tt2"))))
    }
}
