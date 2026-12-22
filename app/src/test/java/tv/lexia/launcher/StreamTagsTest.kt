package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The picture class that orders the source started without asking, before any site record. */
class StreamTagsTest {
    private val plainTv = TvAbility.Ability(height = 2160, hdr10 = true, hdr10Plus = false, hlg = false,
        dolbyVision = false, hevc = true, av1 = false)

    @Test
    fun pictureClassComesBeforeTheSiteRecord() {
        assertEquals(3, StreamTags.of("Film 2160p WEB-DL HEVC").tier(plainTv))
        assertEquals(3, StreamTags.of("Film 1080p").tier(plainTv))
        assertEquals(2, StreamTags.of("Film 720p").tier(plainTv))
        assertEquals(2, StreamTags.of("Film").tier(plainTv))
        assertEquals(1, StreamTags.of("Film 480p").tier(plainTv))
        // What this TV cannot show well, and cinema copies, are the lowest whatever their size.
        assertEquals(0, StreamTags.of("Film 2160p DV HEVC").tier(plainTv))
        assertEquals(0, StreamTags.of("Film 1080p AV1").tier(plainTv))
        assertEquals(0, StreamTags.of("Film HDCAM").tier(plainTv))
        // Dolby Vision with HDR10 under it plays as HDR10 here.
        assertEquals(3, StreamTags.of("Film 2160p DV HDR10 HEVC").tier(plainTv))
    }

    @Test
    fun theTvItCannotShowIsFlagged() {
        assertTrue(StreamTags.of("Film 2160p DV HEVC").troubleOn(plainTv).isNotEmpty())
        assertEquals("", StreamTags.of("Film 2160p HDR10 HEVC").troubleOn(plainTv))
        val dvTv = TvAbility.Ability(2160, true, false, false, true, true, true)
        assertEquals("", StreamTags.of("Film 2160p DV HEVC").troubleOn(dvTv))
        assertEquals("", StreamTags.of("Film 1080p AV1").troubleOn(dvTv))
    }

    /** "En düşük kalite": 1080p by default; a source that does not tell its resolution stays. */
    @Test
    fun lowPicturesAreLeftOut() {
        assertTrue(StreamTags.of("Film 720p").belowMin(1080))
        assertTrue(StreamTags.of("Film 480p").belowMin(1080))
        assertTrue(StreamTags.of("Film 1080p HDCAM").belowMin(1080))
        assertEquals(false, StreamTags.of("Film 1080p WEB-DL").belowMin(1080))
        assertEquals(false, StreamTags.of("Film 2160p").belowMin(1080))
        assertEquals(false, StreamTags.of("Film").belowMin(1080))
        assertEquals(false, StreamTags.of("Film 720p").belowMin(720))
        assertEquals(false, StreamTags.of("Film 480p").belowMin(0))
    }

    @Test
    fun tenBitIsRead() {
        assertTrue(StreamTags.of("The.Odyssey.2026.2160p.10bit.HDR.BluRay.DTS-HD.MA.x265").tenBit)
        assertTrue(StreamTags.of("Film 1080p Hi10P").tenBit)
        assertEquals(false, StreamTags.of("Film 1080p HDR10 x265").tenBit)
    }

    /** The sound only decides between copies whose dub and picture are the same. */
    @Test
    fun soundBreaksTiesOnTheTvSpeakers() {
        fun score(name: String, tv: TvAbility.Ability = plainTv) = StreamTags.of(name).score(tv, true)
        assertTrue(score("Film 1080p WEB-DL DDP5.1") > score("Film 1080p WEB-DL DTS"))
        assertTrue(score("Film 1080p BluRay AAC") > score("Film 1080p BluRay TrueHD"))
        assertTrue(score("Film 1080p REMUX TrueHD") > score("Film 1080p WEB-DL DDP5.1"))
        assertTrue(score("Film 2160p TrueHD") > score("Film 1080p WEB-DL DDP5.1"))
        assertTrue(score("Film 1080p Dublaj DTS") > score("Film 1080p WEB-DL DDP5.1"))
        val arc = TvAbility.Ability(2160, true, false, false, false, true, false,
            TvAbility.Sound(setOf("ac3", "eac3", "dts", "truehd"), setOf("eac3"), "HDMI ARC"))
        assertEquals(score("Film 1080p WEB-DL DTS", arc), score("Film 1080p WEB-DL DDP5.1", arc))
    }
}
