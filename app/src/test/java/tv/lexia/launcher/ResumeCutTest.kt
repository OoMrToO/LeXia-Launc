package tv.lexia.launcher

import com.nuvio.tv.LeXiaResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A place kept from another cut of the film moves by share ([LeXiaResume.moved]). */
class ResumeCutTest {
    private val min = 60_000L

    @Test
    fun sameLengthStays() {
        assertNull(LeXiaResume.moved(60 * min, 120 * min, 121 * min, 60 * min))
    }

    @Test
    fun longerCutMovesByShare() {
        // Left half way through a 2-hour copy; the new one is 2 h 30.
        assertEquals(75 * min, LeXiaResume.moved(60 * min, 120 * min, 150 * min, 60 * min))
    }

    @Test
    fun theFirstMinuteAndAPlaceTheyLeftAreNotMoved() {
        assertNull(LeXiaResume.moved(30_000L, 120 * min, 150 * min, 30_000L))
        // The player did not go to the kept place (started over): nothing moves.
        assertNull(LeXiaResume.moved(60 * min, 120 * min, 150 * min, 0L))
    }
}
