package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** The words for a planned film's time ([MovieNight.day], [MovieNight.time]). */
class MovieNightWordsTest {
    private fun at(day: Int, h: Int, m: Int) = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, day); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun eachDayHasItsWord() {
        assertEquals("Bu akşam 21:00", MovieNight.day(at(0, 21, 0)))
        assertEquals("Yarın 21:00", MovieNight.day(at(1, 21, 0)))
    }

    /** 29 Aralık: the plan stays three hours; after midnight its film's page said "Yarın 23:00" of the night before. */
    @Test fun lastNightIsNotTomorrow() = assertEquals("Dün 23:00", MovieNight.day(at(-1, 23, 0)))

    /** The bell's list is made in the background while the home screen writes the time too. */
    @Test fun theTimeIsRightFromTwoPlacesAtOnce() {
        val lanes = Executors.newFixedThreadPool(8)
        try {
            val asked = (0 until 40_000).map { i -> val h = i % 24; val m = i % 60; "%02d:%02d".format(h, m) to at(0, h, m) }
            val said = asked.chunked(5_000).map { part -> lanes.submit(Callable { part.map { (_, t) -> MovieNight.time(t) } }) }.flatMap { it.get() }
            assertEquals(asked.map { it.first }, said)
        } finally {
            lanes.shutdownNow()
        }
    }
}
