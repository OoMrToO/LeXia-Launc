package tv.lexia.launcher

import com.nuvio.tv.LeXiaFilmMemory
import com.nuvio.tv.LeXiaFourK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 28 Aralık (TV photo, "Bellek yetmedi, 378 MB"): a film held about 200 MB on any TV. */
class FilmMemoryTest {
    // As the player counts them: the connections and two spare.
    private val usual = (LeXiaFourK.USUAL_LINES + 2) * LeXiaFourK.USUAL_PIECE_KB / 1024
    private val fourK = (LeXiaFourK.LINES + 2) * LeXiaFourK.PIECE_KB / 1024

    private fun all(tvMb: Long, pieces: Int) = LeXiaFilmMemory.filmMb(tvMb, pieces) + pieces

    @Test fun theFilmAndItsPiecesFitTheTv() {
        for (pieces in listOf(usual, fourK)) {
            assertEquals("2 GB", 110, all(1_950, pieces))
            assertEquals("not known", 110, all(0, pieces))
            assertTrue("1 GB", all(980, pieces) <= 100)
            assertEquals("3 GB", 150, all(2_850, pieces))
        }
        // Without pieces (HLS) all of it is the film's.
        assertEquals(110, all(1_950, 0))
    }

    @Test fun aRoomyTvKeepsWhatItHad() = assertEquals(137, LeXiaFilmMemory.filmMb(3_800, usual))

    @Test fun thereIsAlwaysEnoughAhead() {
        for (tv in listOf(0L, 700L, 1_950L, 2_850L, 3_800L)) for (pieces in listOf(0, usual, fourK, 200)) assertTrue(LeXiaFilmMemory.filmMb(tv, pieces) >= 36)
    }
}
