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
    fun anotherFilmIsWrong() {
        assertTrue(WrongFile.isWrong("Dune.1984.1080p.BluRay.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune.2021.2160p.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune.2022.WEB.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Blade.Runner.2049.2017.mkv", "tt1856101", "Blade Runner 2049", "2017"))
        assertTrue(WrongFile.isWrong("Dune.Prophecy.S01E01.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune 4K HDR", "tt1160419", "Dune", "2021"))
    }

    /** "1920x1080" is a picture size, not a film of 1920: the right film was left out (26 Aralık). */
    @Test
    fun aPictureSizeIsNotAYear() {
        assertFalse(WrongFile.isWrong("Dune 1920x1080 WEB-DL.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune 1920 x 800.mkv", "tt1160419", "Dune", "2021"))
        assertFalse(WrongFile.isWrong("Dune 1080x1920.mkv", "tt1160419", "Dune", "2021"))
        assertTrue(WrongFile.isWrong("Dune 1984 1920x1080.mkv", "tt1160419", "Dune", "2021"))
    }

    /** One file with several episodes ("S02E04-06") holds each of them. */
    @Test
    fun aFileOfSeveralEpisodesHoldsEach() {
        val key = "tt0903747:2:5"
        assertFalse(WrongFile.isWrong("Breaking.Bad.S02E04-05.1080p.mkv", key, "Breaking Bad", "2008"))
        assertFalse(WrongFile.isWrong("Breaking.Bad.S02E04-E06.1080p.mkv", key, "Breaking Bad", "2008"))
        assertTrue(WrongFile.isWrong("Breaking.Bad.S02E06-07.mkv", key, "Breaking Bad", "2008"))
        assertTrue(WrongFile.isWrong("Breaking.Bad.S02E04-720p.mkv", key, "Breaking Bad", "2008"))
        assertTrue(WrongFile.isWrong("Breaking.Bad.S02E04-1080p.mkv", key, "Breaking Bad", "2008"))
    }
}
