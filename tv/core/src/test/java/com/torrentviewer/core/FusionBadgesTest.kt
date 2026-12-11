package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing a Nuvio-style Fusion badge pack and matching a release name to one picture badge per group. */
class FusionBadgesTest {
    // A small pack in the real format: "groups" in display order, "filters" as the badges. The source badge is
    // listed before the resolution badges on purpose, to prove the row still reads resolution-first (by group order).
    private val packJson = """
        {
          "name": "Obsidian",
          "groups": [
            {"id": "resolution", "name": "Resolution", "color": "#00000000"},
            {"id": "source", "name": "Source"},
            {"id": "audio", "name": "Audio"}
          ],
          "filters": [
            {"id": "remux", "groupId": "source", "name": "REMUX", "pattern": "(?i)\\bremux\\b", "imageURL": "https://x/remux.webp", "isEnabled": true, "type": "filter"},
            {"id": "4k", "groupId": "resolution", "name": "4K", "pattern": "(?i)^(?=.*\\b(?:2160[pi]?|4k|uhd)\\b)(?!.*\\b(?:1080|720|480)[pi]\\b)", "imageURL": "https://x/4k.webp", "isEnabled": true},
            {"id": "1080p", "groupId": "resolution", "name": "1080p", "pattern": "(?i)\\b1080[pi]\\b", "imageURL": "https://x/1080p.webp", "isEnabled": true},
            {"id": "atmos", "groupId": "audio", "name": "Atmos", "pattern": "(?i)\\batmos\\b", "imageURL": "https://x/atmos.webp", "isEnabled": false},
            {"id": "broken", "groupId": "source", "name": "No picture", "pattern": "(?i)\\bweb\\b"}
          ]
        }
    """.trimIndent()

    private fun pack(enabled: Boolean = true) = parseFusionPack("https://x/obsidian.json", packJson, enabled)

    @Test fun readsGroupsAndBadges() {
        val p = pack()
        assertEquals("Obsidian", p.name)
        assertEquals(3, p.groupCount)
        // The "broken" filter has no imageURL, so it's dropped; four badges remain.
        assertEquals(4, p.badges.size)
        // activeBadges counts the ones the pack ships enabled (atmos is off): 3.
        assertEquals(3, p.activeBadges)
        // Group order is the array order.
        assertEquals(listOf("resolution", "source", "audio"), p.groups.map { it.id })
    }

    @Test fun picksOneBadgePerGroupInGroupOrder() {
        // A 4K remux with Atmos: resolution=4K, source=REMUX; audio is excluded because the pack disabled Atmos.
        // Output must be resolution-first even though the source badge is listed first in the file.
        val badges = fusionBadgesFor("Dune.Part.Two.2160p.UHD.BluRay.REMUX.Atmos", listOf(pack()))
        assertEquals(listOf("4K", "REMUX"), badges.map { it.name })
        assertTrue(badges.first().imageUrl.endsWith("4k.webp"))
    }

    @Test fun negativeLookaheadKeepsResolutionsExclusive() {
        // 1080p must not also match 4K (its pattern forbids 1080/720/480).
        val badges = fusionBadgesFor("The.Batman.1080p.WEB-DL", listOf(pack()))
        assertEquals(listOf("1080p"), badges.map { it.name })
    }

    @Test fun emptyWhenDisabledOrBlankOrNoMatch() {
        assertTrue(fusionBadgesFor("Dune.2160p.REMUX", listOf(pack(enabled = false))).isEmpty())
        assertTrue(fusionBadgesFor("", listOf(pack())).isEmpty())
        assertTrue(fusionBadgesFor("Some.Plain.Release.Name", emptyList()).isEmpty())
        // A name that states nothing the pack knows earns no badges.
        assertTrue(fusionBadgesFor("Home.Movie.From.Phone", listOf(pack())).isEmpty())
    }

    @Test fun disabledBadgeNeverShows() {
        // Atmos is disabled in the pack, so even an Atmos release gets no audio badge.
        val badges = fusionBadgesFor("Show.1080p.DDP.Atmos", listOf(pack()))
        assertFalse(badges.any { it.groupId == "audio" })
    }
}
