package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Grabber! layout and the Files tab's move, copy and naming helpers. */
class FoldersTest {
    @Test
    fun browserDownloadsSortIntoBrowser() {
        assertEquals("Browser/Video", webFolder("clip.MP4"))
        assertEquals("Browser/Audio", webFolder("song.mp3"))
        assertEquals("Browser/Documents", webFolder("book.epub"))
        assertEquals("Browser/Images", webFolder("cat.webp"))
        assertEquals("Browser/Other", webFolder("vpn.conf"))
        assertEquals("Browser/Other", webFolder("noextension"))
    }

    @Test
    fun fixedFoldersAreTheLayoutsOwn() {
        assertTrue(isFixedFolder(listOf("Video")))
        assertTrue(isFixedFolder(listOf("Video", "Shows")))
        assertTrue(isFixedFolder(listOf("Browser", "Documents")))
        assertFalse(isFixedFolder(listOf("Video", "Shows", "1923")))
        // Grabber's own Documents at the root isn't ours to keep.
        assertFalse(isFixedFolder(listOf("Documents")))
    }

    @Test
    fun oldLayoutMovesIntoVideoAndBrowser() {
        assertEquals(listOf("Video", "Movies"), relaid(listOf("Movies"), false))
        assertEquals(listOf("Video", "YouTube"), relaid(listOf("YouTube"), false))
        assertEquals(listOf("Video", "Shows", "1923", "Season 1"), relaid(listOf("Shows", "1923", "Season 01"), false))
        assertEquals(listOf("Video", "Shows", "1923", "Season 12"), relaid(listOf("Video", "Shows", "1923", "Season 12").drop(1), false))
        // The Browser's files leave the shared folders; other apps' stay put.
        assertEquals(listOf("Browser", "Video"), relaid(listOf("Video"), true))
        assertEquals(listOf("Browser", "Documents"), relaid(listOf("Documents"), true))
        assertNull(relaid(listOf("Video"), false))
        assertNull(relaid(listOf("Archives"), true))
        // Already in place.
        assertNull(relaid(listOf("Video", "Shows", "1923", "Season 1"), false))
        assertEquals(listOf("Video", "Shows", "1923", "Season 3"), relaid(listOf("Video", "Shows", "1923", "Season 03"), false))
        assertEquals("Season 1", renumbered("Season 01"))
        assertNull(renumbered("Season 1"))
        assertNull(renumbered("Specials"))
    }

    @Test
    fun freeNamesNumberAClash() {
        assertEquals("Film.mkv", freeName("Film.mkv", listOf("Other.mkv"), false))
        assertEquals("Film (2).mkv", freeName("Film.mkv", listOf("film.MKV"), false))
        assertEquals("Film (3).mkv", freeName("Film.mkv", listOf("Film.mkv", "Film (2).mkv"), false))
        assertEquals("Film (3).mkv", freeName("Film (2).mkv", listOf("Film (2).mkv"), false))
        assertEquals("Mr. Robot (2)", freeName("Mr. Robot", listOf("Mr. Robot"), true))
        assertEquals(".hidden (2)", freeName(".hidden", listOf(".hidden"), false))
    }

    @Test
    fun pathsInsideAFolder() {
        assertTrue(isWithin("/g/Video/Shows/1923", "/g/Video/Shows"))
        assertTrue(isWithin("/g/Video", "/g/Video"))
        assertFalse(isWithin("/g/Videos", "/g/Video"))
        assertEquals("/g/Video/Movies/a.mkv", rebased("/g/Movies/a.mkv", "/g/Movies", "/g/Video/Movies"))
        assertEquals("/g/b.mkv", rebased("/g/a.mkv", "/g/a.mkv", "/g/b.mkv"))
        assertNull(rebased("/g/Moviesx/a.mkv", "/g/Movies", "/g/Video/Movies"))
    }

    @Test
    fun typedNamesKeepTheExtension() {
        assertEquals("Season 1", entryName("  Season 1 ", null))
        assertEquals("Pilot.mkv", entryName("Pilot", "mkv"))
        assertEquals("Pilot.mkv", entryName("Pilot.MKV", "mkv"))
        assertEquals("Pilot.mp4.mkv", entryName("Pilot.mp4", "mkv"))
        assertEquals("a_b", entryName("a/b", null))
        assertEquals("hidden", entryName(".hidden", null))
        assertEquals("Download", entryName("...", null))
    }

    @Test
    fun naturalOrderComparesNumbers() {
        val seasons = listOf("Season 10", "season 2", "Season 1", "Specials", "Season 02b")
        assertEquals(listOf("Season 1", "season 2", "Season 02b", "Season 10", "Specials"), seasons.sortedWith(NaturalOrder))
    }

    @Test
    fun filmAndEpisodeFilesAreToldApart() {
        assertTrue(inLibrary(listOf("Video", "Movies")))
        assertTrue(inLibrary(listOf("Video", "Shows", "1923", "Season 1")))
        assertFalse(inLibrary(listOf("Video", "YouTube")))
        assertFalse(inLibrary(listOf("Browser", "Video")))
        assertFalse(inLibrary(listOf("Video")))
        assertEquals(Ep(1, 4), episodeOfFile("1923.S01E04.720p.mkv", null))
        assertEquals(Ep(2, 3), episodeOfFile("Episode 3.mkv", "1923 · S02E03"))
        assertNull(episodeOfFile("Interstellar.2014.720p.mkv", "Interstellar"))
        // Looked up by the show's folder inside Shows, else by the file's own name.
        assertEquals("1923 S01E04", lookupName("x.S01E04.mkv", listOf("Video", "Shows", "1923", "Season 1")))
        assertEquals("1923", lookupName("Pilot.mkv", listOf("Video", "Shows", "1923")))
        assertEquals("Interstellar.2014.720p.mkv", lookupName("Interstellar.2014.720p.mkv", listOf("Video", "Movies")))
    }

    @Test
    fun downloadRootSwitchesOnHiding() {
        assertEquals(GRABBER_ROOT, downloadRoot(false))
        assertEquals(HIDDEN_ROOT, downloadRoot(true))
        // The hidden name is dot-prefixed (media scanner skips it, file managers hide it) and is its own name, not the shared one.
        assertTrue(HIDDEN_ROOT.startsWith("."))
        assertFalse(GRABBER_ROOT.startsWith("."))
        assertTrue(HIDDEN_ROOT != GRABBER_ROOT)
    }

    @Test
    fun aSavedCopyIsItsFilmOrEpisode() {
        assertTrue(isCopyOf("tt1", "movie", "Interstellar", "Interstellar.2014.720p.mkv", "tt1", null))
        assertFalse(isCopyOf("tt2", "movie", "Interstellar", "Interstellar.2014.720p.mkv", "tt1", null))
        assertFalse(isCopyOf(null, "movie", "Interstellar", "Interstellar.2014.720p.mkv", "tt1", null))
        assertTrue(isCopyOf("tt9", "tv", "1923 · S01E04", "1923.S01E04.720p.mkv", "tt9", Ep(1, 4)))
        // A link's file named only "1080p": the episode its download was for.
        assertTrue(isCopyOf("tt9", "tv", "1923 · S01E04", "1080p.mkv", "tt9", Ep(1, 4)))
        assertFalse(isCopyOf("tt9", "tv", "1923 · S01E04", "1923.S01E04.720p.mkv", "tt9", Ep(1, 5)))
        // An episode is never the film.
        assertFalse(isCopyOf("tt9", "tv", "1923 · S01E04", "1923.S01E04.720p.mkv", "tt9", null))
    }

    @Test
    fun aSingleGrabWontDuplicateACopyWeHold() {
        val saved = listOf(
            SavedId("tt1", "movie", "Interstellar", "Interstellar.2014.720p.mkv"),
            SavedId("tt9", "tv", "1923 · S01E04", "1923.S01E04.720p.mkv"),
        )
        // The film we hold, and its exact episode, are duplicates; a different film or episode isn't.
        assertNotNull(duplicateSaved(saved, "tt1", null, null, 0))
        assertNull(duplicateSaved(saved, "tt2", null, null, 0))
        assertNotNull(duplicateSaved(saved, "tt9", Ep(1, 4), null, 1))
        assertNull(duplicateSaved(saved, "tt9", Ep(1, 5), null, 1))
        // A pack (a whole season, or more than one episode at once) and a grab with no imdb are never guarded here.
        assertNull(duplicateSaved(saved, "tt1", null, 1, 0))
        assertNull(duplicateSaved(saved, "tt9", Ep(1, 4), null, 2))
        assertNull(duplicateSaved(saved, null, null, null, 0))
    }

    @Test
    fun aCleanDownloadNameKeepsItsEpisode() {
        assertEquals("Interstellar (2014) [1080p].mkv", downloadFileName("Interstellar", null, "Interstellar.2014.1080p.BluRay.x264-GRP.mkv", "mkv"))
        assertEquals("1923 S01E04 [720p].mkv", downloadFileName("1923", Ep(1, 4), "1923.S01E04.720p.WEB.mkv", "mkv"))
        // No year stated and no resolution: just the clean title; a CAM isn't worth naming.
        assertEquals("The Film.mp4", downloadFileName("The Film", null, "the film", "mp4"))
        assertEquals("Some Movie (2023).mkv", downloadFileName("Some Movie", null, "Some.Movie.2023.HDCAM.mkv", "mkv"))
        // Nothing better to offer than the release name: null, so the caller keeps it.
        assertNull(downloadFileName("", null, "whatever.mkv", "mkv"))
        assertNull(downloadFileName("Title", null, "x", ""))
        // The clean name still reads back as the same episode (film), so a title page keeps recognising the file.
        assertEquals(Ep(1, 4), episodeOfFile("1923 S01E04 [720p].mkv", "1923"))
        assertNull(episodeOfFile("Interstellar (2014) [1080p].mkv", "Interstellar"))
    }
}
