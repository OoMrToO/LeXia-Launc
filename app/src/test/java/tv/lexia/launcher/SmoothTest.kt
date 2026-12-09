package tv.lexia.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Light mode from measured drawing ([Smooth]): on after two heavy visits, tried again after three days. */
class SmoothTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    @Test
    fun oneHeavyVisitIsNotEnough() {
        assertFalse(Smooth.slow(1, now - day, now))
    }

    @Test
    fun twoHeavyVisitsTurnLightOn() {
        assertTrue(Smooth.slow(2, now - day, now))
        assertTrue(Smooth.slow(4, now - 2 * day, now))
    }

    @Test
    fun afterThreeDaysThePageIsTriedAgain() {
        assertFalse(Smooth.slow(4, now - 3 * day - 1, now))
    }
}
