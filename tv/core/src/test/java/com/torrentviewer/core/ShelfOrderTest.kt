package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The order Home's addon rows are in: what the viewer arranged in Settings wins over the order an addon lists its own
 * catalogues in, and a catalogue the addon adds later lands at the end rather than disturbing what is set.
 */
class ShelfOrderTest {
    private val all = listOf("a", "b", "c")

    @Test fun `nothing saved leaves the addon's own order`() {
        assertEquals(all, orderedKeys(all, emptyList()))
    }

    @Test fun `a saved order wins over the addon's`() {
        assertEquals(listOf("c", "a", "b"), orderedKeys(all, listOf("c", "a", "b")))
    }

    @Test fun `a catalogue the addon has just added follows what is arranged`() {
        assertEquals(listOf("c", "a", "b"), orderedKeys(listOf("a", "b", "c"), listOf("c", "a")))
    }

    @Test fun `other addons' keys in the saved list are ignored here`() {
        assertEquals(listOf("b", "a", "c"), orderedKeys(all, listOf("x", "b", "y", "a", "z")))
    }

    @Test fun `up moves a row one place`() {
        assertEquals(listOf("a", "c", "b"), movedKey(all, all, "c", up = true))
    }

    @Test fun `down moves a row one place`() {
        assertEquals(listOf("b", "a", "c"), movedKey(all, all, "a", up = false))
    }

    @Test fun `at the top up does nothing`() {
        assertEquals(all, movedKey(all, all, "a", up = true))
    }

    @Test fun `at the foot down does nothing`() {
        assertEquals(all, movedKey(all, all, "c", up = false))
    }

    @Test fun `moving with nothing saved yet starts from the addon's own order`() {
        assertEquals(listOf("b", "a", "c"), movedKey(all, emptyList(), "b", up = true))
    }

    @Test fun `another addon's keys come through a move untouched`() {
        val saved = listOf("x", "a", "b", "y")
        assertEquals(listOf("x", "y", "b", "a", "c"), movedKey(all, saved, "b", up = true))
    }

    @Test fun `a key that isn't this addon's leaves the order alone`() {
        assertEquals(all, movedKey(all, all, "zz", up = true))
    }
}
