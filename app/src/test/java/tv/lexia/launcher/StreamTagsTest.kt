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

    /** 25 Aralık: a 720p source with "1080p" in its long description was shown as 1080p. */
    @Test
    fun theSurestTextNamesThePicture() {
        fun s(name: String, description: String = "", quality: String = "", file: String = "") =
            MediaStream("Eklenti", name, description, "https://example.com/a.mp4", emptyMap(), emptyList(), quality = quality, fileName = file).tags.resolution
        assertEquals(720, s("Site - 720p", "1080p Full HD film izle"))
        assertEquals(720, s("Site 1080p", quality = "720p"))
        assertEquals(720, s("Site 4K", file = "Film.2024.720p.WEB-DL.mkv"))
        assertEquals(1080, s("Site", "Türkçe dublaj 1080p"))
    }

    @Test
    fun onlyTurkishDubsAndSubtitlesAreTurkish() {
        fun t(vararg text: String) = StreamTags.of(*text).turkish
        assertEquals("Dublaj", t("Site - 1080p", "Türkçe Dublaj"))
        assertEquals("Dublaj", t("TR Dub"))
        assertEquals("Dublaj", t("Türkçe Dublaj & Altyazılı"))
        assertEquals("Altyazılı", t("Site Altyazılı", "Dublaj ve altyazı seçenekleri"))
        assertEquals("", t("Film Hindi Dubbed 1080p"))
        assertEquals("", t("Film 1080p Eng Sub"))
        assertEquals("Dublaj", t("English & Türkçe Dublaj"))
        assertEquals("Altyazılı", t("Eng audio TR sub"))
    }

    /** What this TV saw goes before what the site writes. */
    @Test
    fun theSeenPictureIsShown() {
        val s = MediaStream("Eklenti", "Site - 1080p", "Türkçe dublaj", "https://example.com/a.mp4", emptyMap(), emptyList())
        s.sawHeight(720)
        assertEquals(listOf("720p", "TR DUBLAJ"), s.tags.words())
        assertEquals(1080, s.claimed.resolution)
        s.sawHeight(0)
        assertEquals(listOf("TR DUBLAJ"), s.tags.words())
    }
}
