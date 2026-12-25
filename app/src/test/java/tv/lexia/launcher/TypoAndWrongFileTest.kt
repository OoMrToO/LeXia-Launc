package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aramada yazım hatası affı ve yanlış dosya kalkanı. */
class TypoAndWrongFileTest {

    @Test
    fun typosAreForgiven() {
        assertNotNull(Typo.distance("Intersteller", "Interstellar"))
        assertNotNull(Typo.distance("brakin bad", "Breaking Bad"))
        assertNotNull(Typo.distance("yüzüklerin efendsi", "Yüzüklerin Efendisi: Yüzük Kardeşliği"))
        assertEquals(0, Typo.distance("yuzukler", "Yüzüklerin Efendisi"))
        assertNull(Typo.distance("matrix", "Titanic"))
        assertNull(Typo.distance("ab", "Abc"))
    }

    @Test
    fun closestComesFirst() {
        val names = listOf("Titanic", "Interstellar", "Inception")
        assertEquals("Interstellar", Typo.closest("intersteler", names) { listOf(it) }.first())
    }

    @Test
    fun anotherEpisodeIsWrong() {
        val key = "tt0903747:2:5"
        assertTrue(WrongFile.isWrong("Breaking.Bad.S02E06.1080p.mkv", key, "Breaking Bad", "2008"))
        assertTrue(WrongFile.isWrong("Breaking.Bad.S03E05.mkv", key, "Breaking Bad", "2008"))
        assertFalse(WrongFile.isWrong("Breaking.Bad.S02E05.1080p.mkv", key, "Breaking Bad", "2008"))
        assertFalse(WrongFile.isWrong("Breaking.Bad.S02E04E05.mkv", key, "Breaking Bad", "2008"))
        assertFalse(WrongFile.isWrong("Breaking Bad 1080p WEB", key, "Breaking Bad", "2008"))
    }

    @Test
    fun episodeCoordinatesWorkEvenWhenProviderIdIsOpaque() {
        assertTrue(WrongFile.isWrong("Show.2x06.1080p.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertFalse(WrongFile.isWrong("Show.2x05.1080p.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertTrue(WrongFile.isWrong("Show.Season.2.Episode.06.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertFalse(WrongFile.isWrong("Show.Season.2.Episode.05.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertTrue(WrongFile.isWrong("Show.2.Sezon.6.Bölüm.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertFalse(WrongFile.isWrong("Show.S02E04E05.1080p.mkv", "provider-video-123", "Show", "2020", 2, 5))
        assertFalse(WrongFile.isWrong("Show.1080p.WEB.mkv", "provider-video-123", "Show", "2020", 2, 5))
    }

    /** What only looks like an episode: the film's coding, its sound, its size, or several episodes in one file. */
    @Test
    fun whatIsNotAnEpisodeSaysNothing() {
        fun wrong(name: String) = WrongFile.isWrong(name, "tt1:2:5", "Show", "2020", 2, 5, true)
        for (name in listOf("Show 1080p AAC 5.1 x264", "Show DDP5.1x265", "Show 2 x264", "Show 1920x1080", "Show 2x04-06 1080p", "Show Sezon 2", "Show 5. Bölüm", "Show Season 2 Episodes 1-10"))
            assertFalse(name, wrong(name))
        for (name in listOf("Show 2. SEZON 6. BÖLÜM", "Show Sezon 2 Bölüm 6", "Show 1. sezon 5. bölüm", "Show 2x06 x264")) assertTrue(name, wrong(name))
        for (name in listOf("Show 2. SEZON 5. BÖLÜM", "Show Sezon 2 Bölüm 5", "Show 2x05 x264", "Show Season 02 Episode 05 5.1 x264")) assertFalse(name, wrong(name))
    }

    @Test
    fun specialEpisodesUseSeasonZeroAndOpaqueIdsSafely() {
        assertFalse(WrongFile.isWrong("Show.S00E01.mkv", "opaque-id", "Show", "2020", 0, 1, true))
        assertTrue(WrongFile.isWrong("Show.S01E01.mkv", "opaque-id", "Show", "2020", 0, 1, true))
        assertFalse(WrongFile.isWrong("Show.S01E01.mkv", "opaque-id", "Show", "2020", null, null, true))
    }

    @Test
    fun anotherFilmIsWrong() {
        assertTrue(WrongFile.isWrong("Dune.1984.1080p.BluRay.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune.2021.2160p.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune.2022.WEB.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Blade.Runner.2049.2017.mkv", "tt1856101", "Blade Runner 2049", "2017"))
        assertTrue(WrongFile.isWrong("Dune.Prophecy.S01E01.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune 4K HDR", "tt1160419", "Dune", "2021"))
    }
}
