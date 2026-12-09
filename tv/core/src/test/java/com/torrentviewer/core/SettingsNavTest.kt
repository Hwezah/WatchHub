package com.torrentviewer.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The new nav settings parse with safe defaults and read back what was stored. */
class SettingsNavTest {
    @Test fun defaultsWhenAbsent() {
        val s = SettingsStore.fromJson(JSONObject())
        assertTrue("labels default on", s.navLabels)
        assertFalse("all-tabs default off (the compact six)", s.navAllTabs)
        assertFalse("combine web default off", s.navCombineWeb)
        assertEquals("bar", s.navStyle)
    }

    @Test fun readsStoredValues() {
        val s = SettingsStore.fromJson(JSONObject().put("navLabels", false).put("navAllTabs", true).put("navCombineWeb", true))
        assertFalse(s.navLabels)
        assertTrue(s.navAllTabs)
        assertTrue(s.navCombineWeb)
    }
}
