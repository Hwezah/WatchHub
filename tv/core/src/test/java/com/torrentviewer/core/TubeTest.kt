package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Tube tab's pure parts: links, counts, the feed's order, and subscription imports. */
class TubeTest {
    private fun v(id: String, channel: String = "C", at: Long = 0) = TubeVideo(id, "T$id", channel, "https://www.youtube.com/channel/UC$channel", at = at)

    @Test fun videoIds() {
        assertEquals("dQw4w9WgXcQ", youtubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10"))
        assertEquals("dQw4w9WgXcQ", youtubeId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", youtubeId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(youtubeId("https://www.youtube.com/@BlueRockTV"))
    }

    @Test fun channelKeys() {
        assertEquals("UC1234567890123456789012", channelKey("https://www.youtube.com/channel/UC1234567890123456789012/"))
        assertEquals("https://www.youtube.com/@bluerock", channelKey("https://www.youtube.com/@BlueRock/?si=x"))
    }

    @Test fun counts() {
        assertEquals("999", compactCount(999))
        assertEquals("1.2k", compactCount(1_270))
        assertEquals("74k", compactCount(74_310))
        assertEquals("520k", compactCount(520_999))
        assertEquals("3M", compactCount(3_000_000))
        assertEquals("1.2B", compactCount(1_234_000_000))
        assertEquals("", compactCount(-1))
    }

    @Test fun clocks() {
        assertEquals("1:53:09", clockText(6789))
        assertEquals("4:05", clockText(245))
        assertEquals("0:42", clockText(42))
        assertEquals("", clockText(0))
    }

    @Test fun lines() {
        assertEquals("Blue Rock TV • 74k views • 13 days ago", tubeLine(TubeVideo("a", "t", "Blue Rock TV", views = 74_000, ago = "13 days ago")))
        assertEquals("News • Live", tubeLine(TubeVideo("a", "t", "News", live = true)))
        assertEquals("X", tubeLine(TubeVideo("a", "t", "X")))
    }

    @Test fun takeout() {
        val csv = "﻿Channel Id,Channel Url,Channel Title\n" +
            "UC1234567890123456789012,http://www.youtube.com/channel/UC1234567890123456789012,\"Blue Rock, TV\"\n" +
            "\n" +
            "UCabcdefghijklmnopqrstuv,http://www.youtube.com/channel/UCabcdefghijklmnopqrstuv,Travel Cipher\n" +
            "UC1234567890123456789012,http://www.youtube.com/channel/UC1234567890123456789012,Again\n"
        val subs = parseSubscriptions(csv)
        assertEquals(listOf("Blue Rock, TV", "Travel Cipher"), subs.map { it.name })
        assertEquals("https://www.youtube.com/channel/UC1234567890123456789012", subs[0].url)
    }

    @Test fun newPipe() {
        val json = """{"app_version":"0.27","subscriptions":[{"service_id":0,"url":"https://www.youtube.com/channel/UC1234567890123456789012","name":"A"},
            {"service_id":1,"url":"https://soundcloud.com/x","name":"S"}]}"""
        assertEquals(listOf("A"), parseSubscriptions(json).map { it.name })
        assertEquals(emptyList<TubeChannel>(), parseSubscriptions("{nope"))
    }

    @Test fun feed() {
        val subs = listOf(v("a", "X", 5), v("b", "X", 4), v("c", "X", 3), v("d", "X", 2), v("e", "Y", 1))
        val trending = listOf(v("t1", "Z"), v("a", "X"), v("t2", "Z"))
        assertEquals(listOf("a", "b", "c", "e", "t1", "t2"), homeFeed(subs, trending).map { it.id })
        assertEquals(listOf("t1", "a", "t2"), homeFeed(emptyList(), trending).map { it.id })
    }

    @Test fun weaving() {
        assertEquals(listOf("a", "x", "b", "c"), interleave(listOf(listOf(v("a"), v("b"), v("c")), listOf(v("x"), v("b")))).map { it.id })
    }

    @Test fun roundTrip() {
        val list = listOf(TubeVideo("abcdefghijk", "Title", "Ch", "https://www.youtube.com/@ch", null, "https://i.ytimg.com/x.jpg", 61, 10, "1 day ago", 5, false))
        assertEquals(list, tubeVideos(tubeVideosJson(list)))
        val ch = listOf(TubeChannel("https://www.youtube.com/@ch", "Ch"))
        assertEquals(ch, tubeChannels(tubeChannelsJson(ch)))
        assertEquals(emptyList<TubeVideo>(), tubeVideos("garbage"))
    }

    @Test fun ages() {
        val now = 1_800_000_000_000L
        assertEquals("5 hours ago", agoText(now - 5 * 3_600_000L, now))
        assertEquals("1 day ago", agoText(now - 86_400_000L, now))
        assertEquals("1 month ago", agoText(now - 31L * 86_400_000L, now))
        assertEquals("2 years ago", agoText(now - 800L * 86_400_000L, now))
        assertEquals("Just now", agoText(now, now))
    }

    @Test fun accountMenu() {
        val json = """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{
            "accountName":{"simpleText":"Hwe Zah"},"accountPhoto":{"thumbnails":[{"url":"//yt3.ggpht.com/a=s48","width":48},{"url":"//yt3.ggpht.com/a=s88","width":88}]},
            "channelHandle":{"runs":[{"text":"@hwezah"}]}}}}}}}]}"""
        assertEquals(TubeAccount("Hwe Zah", "@hwezah", "https://yt3.ggpht.com/a=s88"), parseAccountMenu(json))
        assertNull(parseAccountMenu("""{"actions":[]}"""))
    }

    @Test fun episodeParsing() {
        assertEquals(TubeEpisode("The Boys", "the boys", 0, 5), tubeEpisode("The Boys - Episode 5"))
        assertEquals(5, tubeEpisode("The Boys  Ep. 5: Finale")?.number)
        assertEquals("the boys", tubeEpisode("The Boys  Ep. 5: Finale")?.key)
        assertEquals(2 to 5, tubeEpisode("My Show S02E05 recap")?.let { it.season to it.number })
        assertEquals(3, tubeEpisode("Survival Series Part 3")?.number)
        assertEquals(7, tubeEpisode("Daily Vlog #7")?.number)
        assertEquals(12, tubeEpisode("Minecraft Hardcore — Chapter 12")?.number)
        // No marker, and a year is not an episode.
        assertNull(tubeEpisode("Top 10 Movies of 2024"))
        assertNull(tubeEpisode("How to cook perfect rice"))
        assertNull(tubeEpisode("recap of the season"))
    }

    @Test fun episodeWordSurvivesTheUploadersTypo() {
        // A channel can carry the same transposition through every upload; the series must still be read.
        assertEquals(TubeEpisode("Gwookya Biri", "gwookya biri", 0, 43), tubeEpisode("Gwookya Biri Epsiode 43"))
        assertEquals(7, tubeEpisode("Some Show Eposide 7")?.number)
        assertEquals(2, tubeEpisode("Some Show Episdoe 2")?.number)
        assertEquals(true, looksLikeEpisode("Epsiode"))
        assertEquals(true, looksLikeEpisode("episode"))
        // Words that merely start "ep" are not episodes, however they are followed by a number.
        assertEquals(false, looksLikeEpisode("epic"))
        assertEquals(false, looksLikeEpisode("epilogue"))
        assertEquals(false, looksLikeEpisode("episodes"))
        assertNull(tubeEpisode("Epic 5 minute workout"))
    }

    @Test fun followingEpisodesStayInNumberOrderDespiteTheTypo() {
        fun ep(id: String, title: String) = TubeVideo(id, title, "X", "https://www.youtube.com/channel/UCX")
        val current = ep("e43", "Gwookya Biri Epsiode 43")
        val pool = listOf(
            ep("e48", "Gwookya Biri Epsiode 48"),
            ep("e44", "Gwookya Biri Epsiode 44"),
            ep("e77", "Gwookya Biri Epsiode 77"),
            ep("e40", "Gwookya Biri Epsiode 40"), // before this one: left out
        )
        // 44 leads, not whatever YouTube happened to relate first.
        assertEquals(listOf("e44", "e48", "e77"), followingEpisodes(current, pool).map { it.id })
    }

    @Test fun followingSeriesEpisodes() {
        fun ep(id: String, title: String) = TubeVideo(id, title, "X", "https://www.youtube.com/channel/UCX")
        val current = ep("a", "The Boys - Episode 2")
        val pool = listOf(
            ep("b", "The Boys - Episode 1"),   // before: left out
            ep("c", "The Boys - Episode 3"),
            ep("d", "The Boys: Episode 4"),     // different punctuation, same series
            ep("e", "Other Show - Episode 5"),  // other series: left out
            ep("f", "The Boys - Episode 3"),    // a re-upload of 3: only one kept
            ep("a", "The Boys - Episode 2"),    // the current one: left out
        )
        assertEquals(listOf("c", "d"), followingEpisodes(current, pool).map { it.id })
        assertEquals(emptyList<TubeVideo>(), followingEpisodes(ep("z", "A one-off video"), pool))
    }

    @Test fun flatFeed() {
        val json = """{"entries":[
            {"id":"abcdefghijk","url":"https://www.youtube.com/watch?v=abcdefghijk","title":"A","channel":"Ch","channel_url":"https://www.youtube.com/channel/UC1234567890123456789012","duration":61.0,"view_count":10,"thumbnails":[{"url":"https://i.ytimg.com/s.jpg","height":90},{"url":"https://i.ytimg.com/b.jpg","height":360}]},
            {"id":"zzzzzzzzzzz","url":"https://www.youtube.com/shorts/zzzzzzzzzzz","title":"S"}]}"""
        val v = parseFlatVideos(json)
        assertEquals(listOf("abcdefghijk"), v.map { it.id })
        assertEquals("https://i.ytimg.com/b.jpg", v[0].thumb)
        assertEquals(61L, v[0].seconds)
        val ch = parseFlatChannels("""{"entries":[{"url":"https://www.youtube.com/channel/UC1234567890123456789012","title":"Ch"},{"id":"UC1234567890123456789012","title":"Dup"}]}""")
        assertEquals(listOf("Ch"), ch.map { it.name })
    }
}
