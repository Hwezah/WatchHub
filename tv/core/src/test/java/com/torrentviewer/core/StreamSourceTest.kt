package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sources list's filter pill: which of the viewer's stream sources a search actually asks. */
class StreamSourceTest {
    private val have = listOf("Torrentio", "Comet", "StreamPlay", "ShowBox")

    @Test fun nothingPickedAsksEveryone() {
        assertNull(usedSource(have, ""))
        assertNull(usedSource(have, null))
        assertEquals(have, askedSources(have, ""))
    }

    @Test fun pickedSourceIsTheOnlyOneAsked() {
        assertEquals("StreamPlay", usedSource(have, "StreamPlay"))
        assertEquals(listOf("StreamPlay"), askedSources(have, "StreamPlay"))
    }

    /** An addon picked the same way as a plugin: the pill doesn't care which kind a name belongs to. */
    @Test fun anAddonPicksTheSameWay() = assertEquals(listOf("Torrentio"), askedSources(have, "Torrentio"))

    /**
     * The pick's plugin has been removed since, or its addon turned off. Falling back to every source keeps the list
     * working; honouring the stale name would filter everything away and leave it empty for good.
     */
    @Test fun aPickThatIsGoneAsksEveryoneAgain() {
        assertNull(usedSource(have, "Nothing Here"))
        assertEquals(have, askedSources(have, "Nothing Here"))
    }

    /** With no sources installed at all there is nothing to ask, picked or not. */
    @Test fun noSourcesAtAll() {
        assertNull(usedSource(emptyList(), "StreamPlay"))
        assertEquals(emptyList<String>(), askedSources(emptyList(), "StreamPlay"))
    }

    /** Names are matched exactly: a near miss is a stale pick, not a match. */
    @Test fun namesMatchExactly() = assertNull(usedSource(have, "streamplay"))
}
