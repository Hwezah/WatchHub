package com.torrentviewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** The feature tags [streamTags] reads from a release name: Dolby Vision, HDR(10+) and HEVC, in display order. */
class StreamTagsTest {
    @Test fun noneWhenPlain() {
        assertEquals(emptyList<String>(), streamTags("Some.Movie.2021.1080p.WEB-DL.x264-GRP"))
    }

    @Test fun dolbyVisionManyForms() {
        assertEquals(listOf("DV"), streamTags("Movie.2160p.Dolby.Vision.WEB-DL"))
        assertEquals(listOf("DV"), streamTags("Movie.2160p.DoVi.WEB-DL"))
        assertEquals(listOf("DV"), streamTags("Movie 2160p DV WEB-DL"))
    }

    @Test fun dvInsideAWordIsNotATag() {
        // "DVDRip" is a source, not Dolby Vision.
        assertEquals(emptyList<String>(), streamTags("Old.Movie.1999.DVDRip.XviD"))
    }

    @Test fun hdrPlainAndTenPlus() {
        assertEquals(listOf("HDR"), streamTags("Movie.2160p.HDR.WEB-DL"))
        assertEquals(listOf("HDR"), streamTags("Movie.2160p.HDR10.WEB-DL"))
        assertEquals(listOf("HDR10+"), streamTags("Movie.2160p.HDR10+.WEB-DL"))
        assertEquals(listOf("HDR10+"), streamTags("Movie.2160p.HDR10Plus.WEB-DL"))
    }

    @Test fun hevcForms() {
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.x265-GRP"))
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.HEVC"))
        assertEquals(listOf("HEVC"), streamTags("Movie.2160p.H.265"))
    }

    @Test fun combinedInDisplayOrder() {
        // Whatever order the name lists them, the tags come out DV, then HDR(10+), then HEVC.
        assertEquals(listOf("DV", "HDR10+", "HEVC"), streamTags("Movie.2160p.x265.HDR10+.Dolby.Vision.WEB-DL"))
    }

    // --- the fuller community chip set ---

    private fun chips(name: String) = streamChips(name).map { it.label }

    @Test fun chipsCoverEveryCategoryInOrder() {
        // Resolution, dynamic range, codec, audio, source — one per category, in that order.
        assertEquals(
            listOf("4K", "DV", "HEVC", "Atmos", "REMUX"),
            chips("Movie.2160p.BluRay.REMUX.HEVC.DV.Atmos.TrueHD-GRP"),
        )
    }

    @Test fun chipsPickOnePerCategory() {
        // x264 + WEB-DL + DDP, no resolution/HDR stated.
        assertEquals(listOf("x264", "DDP", "WEB"), chips("Show.S01E01.WEB-DL.DDP5.1.x264-GRP"))
    }

    @Test fun chipsKindsAreTagged() {
        val c = streamChips("Movie.1080p.x265.DTS.BluRay")
        assertEquals(ChipKind.RES, c[0].kind)
        assertEquals(ChipKind.CODEC, c[1].kind)
        assertEquals(ChipKind.AUDIO, c[2].kind)
        assertEquals(ChipKind.SOURCE, c[3].kind)
    }

    @Test fun chipsEmptyWhenNothingStated() {
        assertEquals(emptyList<String>(), chips("Just A Title"))
    }

    // --- languages, subtitles and the cut ---

    @Test fun esubIsRead() {
        // The shape the owner asked for, straight off a MoviesDrive row.
        assertEquals(listOf("BluRay", "ESub"), chips("Carrie Driveseed[CF] [BluRay ESub English]"))
        assertEquals(listOf("ESub"), chips("Movie.E-Sub"))
        assertEquals(listOf("ESub"), chips("Movie.English.Subs"))
        assertEquals(listOf("ESub"), chips("Movie English Subtitles"))
    }

    @Test fun msubAndPlainSub() {
        assertEquals(listOf("MSub"), chips("Movie.MSub"))
        assertEquals(listOf("MSub"), chips("Movie.Multi.Subs"))
        assertEquals(listOf("Sub"), chips("Movie.Subbed"))
    }

    @Test fun subInsideAWordIsNotATag() {
        assertEquals(emptyList<String>(), chips("SubsPlease Show 01"))
    }

    @Test fun audioLanguages() {
        assertEquals(listOf("Dual", "ESub"), chips("Movie.Dual.Audio.ESub"))
        assertEquals(listOf("MULTi"), chips("Movie.MULTi.2021"))
        assertEquals(listOf("Dub"), chips("Movie.Dubbed"))
    }

    @Test fun multiSubDoesNotAlsoSayMulti() {
        // "Multi.Sub" is a subtitle claim; MULTi beside MSub would say the same thing twice.
        assertEquals(listOf("MSub"), chips("Movie.Multi.Sub"))
    }

    @Test fun extrasAfterEverythingElse() {
        assertEquals(
            listOf("1080p", "HEVC", "BluRay", "ESub", "10bit", "IMAX"),
            chips("Movie.2021.1080p.BluRay.10bit.HEVC.IMAX.ESub"),
        )
    }

    @Test fun extrasCapAtTwo() {
        // 10bit, IMAX, Extended and PROPER all stated: only the first two show, so one wordy name can't fill the row.
        assertEquals(listOf("10bit", "IMAX"), chips("Movie.10bit.IMAX.Extended.PROPER"))
    }

    @Test fun newChipKindsAreTagged() {
        val c = streamChips("Movie.Dual.Audio.ESub.10bit")
        assertEquals(ChipKind.LANG, c[0].kind)
        assertEquals(ChipKind.SUBS, c[1].kind)
        assertEquals(ChipKind.EXTRA, c[2].kind)
    }
}
