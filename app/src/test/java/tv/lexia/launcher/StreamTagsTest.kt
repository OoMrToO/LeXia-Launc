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

    private fun voice(expected: String, vararg names: String) {
        val wrong = names.filter { StreamTags.of(it).turkish != expected }
            .map { "$it -> \"${StreamTags.of(it).turkish}\"" }
        assertEquals("expected \"$expected\"", emptyList<String>(), wrong)
    }

    /** Turkish sound however the source writes it (26 Aralık: only the word "dublaj" counted). */
    @Test
    fun turkishSoundIsHeard() = voice("Dublaj",
        "Site 1080p Türkçe Dublaj", "TÜRKÇE DUBLAJ 1080p", "Site 1080p | Dublaj", "Film 1080p Dublajlı", "Film Dubbed 1080p",
        "Site 1080p | Türkçe", "Film Türkçe Ses 1080p", "Film Türkçe Seslendirme", "TR Dub 1080p", "Film.2024.1080p.WEB-DL.TRDub.mkv",
        "Film.2024.TR-EN.Dual.1080p.WEB-DL.mkv", "Film.2024.DUAL.TR.ENG.1080p.mkv", "Film 1080p Dual TUR-ENG", "Dual Audio (TR/EN) 1080p",
        "Film.2024.1080p.WEB-DL.TR.mkv", "Film 1080p [TR]", "Film 1080p Turkish", "Film Turkish Audio 1080p", "Site\n🇹🇷 / 🇬🇧", "Site\nTR 1080p",
        "Ses: Türkçe, İngilizce", "Ses: Türkçe Altyazı: İngilizce", "English Sub, Turkish Audio", "Türkçe Dublaj | English Sub",
        "Dublaj İngilizce Altyazı", "Türkçe Dublaj & Altyazılı", "TR-EN Dublaj", "Hindi Dubbed + Türkçe Dublaj",
        "Dil: Türkçe\nAltyazı: Yok", "The Italian Job Dublaj", "The French Dispatch 1080p Dubbed", "TR Dublaj 1080p Altyazılı")

    @Test
    fun turkishSubtitlesAreNotSound() = voice("Altyazılı",
        "Site 1080p Altyazılı", "Türkçe Altyazılı 1080p", "TÜRKÇE ALTYAZILI", "TR Altyazı", "Altyazı: İngilizce, Türkçe", "Subs: TR, EN",
        "Film Turkish Subtitles", "TR Sub 1080p", "Film.2024.1080p.WEB-DL.TRSub.mkv", "TR/EN Subs", "Türkçe Hardsub",
        "Türkçe Gömülü Altyazı", "🇹🇷 Site - Altyazılı", "Türkçe | Altyazılı", "İngilizce - Altyazılı", "Film 1080p Subbed",
        "Hindi Dubbed TR Altyazı", "EN Dub, TR Sub", "Dublaj Yok, Altyazılı", "Dil: İngilizce\nAltyazı: Türkçe")

    /** Another language's dub or subtitles are not Turkish, and what does not tell is not guessed. */
    @Test
    fun otherLanguagesAreNotTurkish() = voice("",
        "Film Hindi Dubbed 1080p", "Film.2024.Hindi.1080p.Dubbed.mkv", "Film English Dub", "Film [Hindi (ORG) Dubbed]", "Film Dubbed in Hindi",
        "Film Almanca Dublaj", "Film 1080p English Subs", "Film 1080p ESub", "Film 1080p Multi Sub", "Film İngilizce Altyazı",
        "Film.2024.1080p.Dual.Audio.mkv", "Film Dual Audio Hindi-English", "🇹🇷 Site 1080p", "Film 1080p Dublajsız", "Film Dublaj Yok", "Film Azerbaycanca Dublaj", "FilmModu TR 1080p", "site.com.tr 1080p",
        "Turkish Delight 1973 1080p", "Büyük Tur 2024 1080p", "Dubai 1080p", "Film 1080p TrueHD", "Film 1080p")

    private fun height(expected: Int, vararg names: String) =
        assertEquals("$expected", emptyList<String>(), names.filter { StreamTags.of(it).resolution != expected }.map { "$it -> ${StreamTags.of(it).resolution}" })

    /** "UHD" and "4K" may name the disc the copy was made from; "HD" may belong to the sound. */
    @Test
    fun theCopysOwnPictureIsRead() {
        height(1080, "Film.2024.1080p.UHD.BluRay.x265", "Film.1999.4K.Remastered.1080p.BluRay", "Film Full.HD", "Film Full-HD", "Film 1920x1080",
            "Film 1920x800 x264", "Film 1080p60", "Film FHD", "Film 1080p DTS-HD")
        height(2160, "Film.2160p.UHD.BluRay", "Film UHD BluRay", "Film 4K", "Film Ultra HD", "Film 3840x1600", "Film 2160p60", "Film 4K/1080p/720p")
        height(720, "Film HD", "Film 720p50", "Film 1280x720")
        height(0, "Film.DTS.HD.MA.5.1", "Film DTS HD", "Film True HD Atmos", "Film")
    }

    @Test
    fun soundIsReadHoweverItIsWritten() {
        fun sound(name: String) = StreamTags.of(name).let { "${it.audio} ${it.channels}".trim() }
        assertEquals("AAC 2.0", sound("Film.2024.1080p.WEB-DL.AAC2.0.H.264"))
        assertEquals("AAC 5.1", sound("Film 1080p AAC5.1"))
        assertEquals("TrueHD 7.1", sound("Film.2160p.BluRay.TrueHD7.1"))
        assertEquals("TrueHD 7.1", sound("Film.2160p.BluRay.True-HD.7.1"))
        assertEquals("DTS-HD 5.1", sound("Film.1080p.BluRay.DTS.HD.MA.5.1"))
        assertEquals("DTS-HD 7.1", sound("Film.2160p.BluRay.DTS:X.7.1"))
        assertEquals("DTS-HD 5.1", sound("Film.1080p.BluRay.DTS-HD.MA5.1"))
        assertEquals("DTS 5.1", sound("Film.1080p.BluRay.DTS5.1.x264"))
        assertEquals("Dolby Digital 5.1", sound("Film.1080p.WEB-DL.AC3.5.1"))
        assertEquals("Dolby Digital+ 5.1", sound("Film.1080p.WEB-DL.EAC3.5.1"))
        assertEquals("Dolby Digital+ 5.1", sound("Film.1080p.WEB-DL.DDP5.1"))
        assertEquals("Atmos 5.1", sound("Film.2160p.WEB-DL.DDPA5.1"))
        // A film's rating and a line speed are not loudspeakers.
        assertEquals("", sound("Film 1080p IMDb 7.1"))
        assertEquals("", sound("Film 1080p 7.1/10"))
        assertEquals("", sound("Film 1080p 5.1 Mbps"))
        assertEquals("", sound("Film 1080p 5.1 GB"))
    }

    @Test
    fun hdrIsReadHoweverItIsWritten() {
        fun hdr(name: String) = StreamTags.of(name).hdr
        assertEquals("Dolby Vision", hdr("Film.2160p.Dolby.Vision.HEVC"))
        assertEquals("Dolby Vision", hdr("Film 2160p Dolby-Vision"))
        assertEquals("HDR10+", hdr("Film.2160p.HDR10P.HEVC"))
        assertEquals("HDR10+", hdr("Film.2160p.HDR10+.HEVC"))
        assertEquals("HDR", hdr("Film.2160p.HDR10.HEVC"))
        assertEquals("", hdr("Film.2160p.SDR.HEVC"))
        assertEquals("", hdr("Film 1080p HDRip"))
    }

    private fun kind(expected: String, vararg names: String) =
        assertEquals(expected, emptyList<String>(), names.filter { StreamTags.of(it).source != expected }.map { "$it -> ${StreamTags.of(it).source}" })

    /** A cinema copy never passes for a good one, and "cam" (glass) in a film's name is no cinema copy. */
    @Test
    fun whereTheCopyComesFrom() {
        kind("CAM", "Film HDCAM", "Film 2026 CAM 1080p", "Film 2026 1080p CAM", "CAM", "Film HDCAMRip", "Film HDTSRip", "Film 2026 HQCAM", "Film DVDScr",
            "Film.2026.1080p.TS.x264", "Film TELESYNC", "Film 1080p CAM Türkçe Dublaj")
        kind("", "Cam Perde 1. Bölüm 1080p", "Cam.Perde.S01E01.1080p.mkv", "Cam 2018 1080p", "Kırık Cam Hikayesi", "Film 1080p MPEG-TS 1080p", "video.ts")
        kind("REMUX", "Film 2160p BDRemux", "Film.2160p.REMUX")
        kind("BluRay", "Film Blu Ray 1080p", "Film.Blu.Ray.1080p", "Film BluRayRip", "Film BDRip")
        kind("WEBRip", "Film.1080p.WEB.Rip", "Film WEBRip")
        kind("WEB-DL", "Film.1080p.WEB.x264", "Film WEB-DL", "Film WEBDL")
        kind("HDTV", "Film HDTVRip")
    }

    /** "3D" in a film's own name ("Saw 3D 2010") is not a 3D copy, which would go to the end. */
    @Test
    fun threeDInTheNameIsNotThreeDCopy() {
        assertEquals(false, StreamTags.of("Saw.3D.2010.1080p.BluRay").threeD)
        assertEquals(false, StreamTags.of("Piranha 3D (2010) 1080p").threeD)
        assertTrue(StreamTags.of("Avatar.2009.3D.1080p.HSBS").threeD)
        assertTrue(StreamTags.of("Avatar 1080p 3D").threeD)
    }

    @Test
    fun speedIsNotSize() {
        assertEquals(0L, StreamTags.of("Film 1080p 25 MB/s").sizeBytes)
        assertEquals(0L, StreamTags.of("Film 1080p 12 MB/sn").sizeBytes)
        assertEquals(700L * 1024 * 1024, StreamTags.of("Film 25 MB/s 700 MB").sizeBytes)
        assertEquals(2L * 1024 * 1024 * 1024, StreamTags.of("Film 1080p 2 GB").sizeBytes)
    }

    /** "Hindi Dubbed" is not the original sound either: it is said so, and comes after the original. */
    @Test
    fun anotherLanguagesDubIsNotTheOriginal() {
        val hindi = StreamTags.of("Film 1080p Hindi Dubbed")
        val original = StreamTags.of("Film 1080p")
        assertEquals("Yabancı dublaj", hindi.heard(subtitled = true))
        assertEquals("Orijinal", original.heard(subtitled = false))
        assertEquals("Altyazılı", original.heard(subtitled = true))
        assertEquals("Altyazılı", StreamTags.of("Film Altyazılı").heard(subtitled = false))
        assertEquals("Dublaj", StreamTags.of("Film Türkçe Dublaj").heard(subtitled = true))
        assertTrue(hindi.score(plainTv, true) < original.score(plainTv, true))
        assertTrue(hindi.score(plainTv, false) < original.score(plainTv, false))
        assertEquals("Dublaj", StreamTags.of("Film Hindi Dubbed + Türkçe Dublaj").heard(subtitled = false))
        assertEquals(false, StreamTags.of("Film Hindi Dubbed + Türkçe Dublaj").otherDub)
    }

    /** A film made in Turkey speaks Turkish by itself: nothing is dubbed. */
    @Test
    fun aTurkishFilmIsNotDubbed() {
        val s = StreamTags.of("Film 1080p Türkçe")
        assertEquals("Türkçe", s.heard(subtitled = false, turkishMade = true))
        assertEquals(listOf("1080p"), s.words(turkishMade = true))
        assertEquals(listOf("1080p", "TR DUBLAJ"), s.words())
    }
}
