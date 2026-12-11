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

    @Test fun badgeStyleDefaultsAndReads() {
        assertFalse("quality chips default off", SettingsStore.fromJson(JSONObject()).qualityChips)
        assertFalse("plain badges default off", SettingsStore.fromJson(JSONObject()).badgesPlain)
        val s = SettingsStore.fromJson(JSONObject().put("qualityChips", true).put("badgesPlain", true))
        assertTrue(s.qualityChips)
        assertTrue(s.badgesPlain)
    }

    @Test fun hideResumeDefaultsOffAndReadsBack() {
        assertFalse("Continue Watching shows by default", SettingsStore.fromJson(JSONObject()).hideResume)
        assertTrue("stored hide is read back", SettingsStore.fromJson(JSONObject().put("hideResume", true)).hideResume)
    }

    /** Black and white pills: off until it is turned on, and a stored choice survives a restart (and a restore). */
    @Test fun monoPillsDefaultOffAndReadBack() {
        assertFalse("pills keep the button colour by default", SettingsStore.fromJson(JSONObject()).monoPills)
        assertTrue(SettingsStore.fromJson(JSONObject().put("monoPills", true)).monoPills)
    }

    /** The sources list's filter pill: every source until one is picked, and the pick comes back as it was stored. */
    @Test fun streamSourceDefaultsToAllAndReadsBack() {
        assertEquals("", SettingsStore.fromJson(JSONObject()).streamSource)
        assertEquals("StreamPlay", SettingsStore.fromJson(JSONObject().put("streamSource", "StreamPlay")).streamSource)
    }

    @Test fun heroStyleDefaultsToSlideAndMapsLegacyEmpty() {
        assertEquals("default is slide now", "slide", SettingsStore.fromJson(JSONObject()).heroStyle)
        assertEquals("legacy empty reads as slide", "slide", SettingsStore.fromJson(JSONObject().put("heroStyle", "")).heroStyle)
        assertEquals("cover is kept", "cover", SettingsStore.fromJson(JSONObject().put("heroStyle", "cover")).heroStyle)
    }
}
