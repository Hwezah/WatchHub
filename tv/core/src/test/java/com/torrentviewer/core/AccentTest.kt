package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AccentTest {
    @Test fun knownShade() = assertEquals(0xFF00897B, accentShade("Teal"))

    @Test fun unknownIsRed() = assertEquals(0xFF781317, accentShade("Chartreuse"))

    @Test fun redComesFirst() = assertEquals("Red", ACCENT_SHADES.first().first)

    @Test fun lightShadesTakeDarkWords() {
        assertEquals(true, readsDark(accentShade("White")))
        assertEquals(true, readsDark(accentShade("Sand")))
        assertEquals(false, readsDark(accentShade("Red")))
        assertEquals(false, readsDark(accentShade("Grey")))
        assertEquals(false, readsDark(accentShade("Amber")))
    }

    /** Mono pills turn with the page: the light one on a dark page, the dark one on a light page. */
    @Test fun monoFollowsTheTheme() {
        assertEquals(0xFFECECEC, monoPick(dark = true))
        assertEquals(0xFF141414, monoPick(dark = false))
    }

    /** And whichever it is, the words on it are the other one, so a pill is never its own colour on itself. */
    @Test fun monoWordsAreTheOpposite() {
        assertEquals(true, readsDark(monoPick(dark = true)))
        assertEquals(false, readsDark(monoPick(dark = false)))
    }
}
