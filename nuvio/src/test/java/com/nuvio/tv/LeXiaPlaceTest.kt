package com.nuvio.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class LeXiaPlaceTest {
    private val place = LeXiaPlace()
    private var now = 0L
    private fun plays(from: Long, ms: Long) { for (t in 0..ms step 500) { place.played(from + t, now); now += 500 } }

    /** It kept the furthest place instead of the last: back to the 10th minute, another source, and the film leapt to the 60th. */
    @Test fun backInTheFilmIsTheLastPlace() {
        plays(3_600_000, 5_000)
        plays(600_000, 2_000)
        assertEquals(602_000L, place.at)
    }

    /** Another source stands at 0 for a moment before the player says it is another: the place is not lost. */
    @Test fun aNewSourcesFirstMomentIsNotAPlace() {
        plays(3_600_000, 5_000)
        plays(0, 2_000)
        assertEquals(3_605_000L, place.at)
    }

    /** Watched from the beginning again: that is where it is. */
    @Test fun theBeginningWatchedAgainIsAPlace() {
        plays(3_600_000, 5_000)
        plays(0, 8_000)
        assertEquals(8_000L, place.at)
    }

    @Test fun anotherEpisodeStartsAfresh() {
        plays(3_600_000, 5_000)
        place.forget()
        plays(0, 1_000)
        assertEquals(1_000L, place.at)
    }
}
