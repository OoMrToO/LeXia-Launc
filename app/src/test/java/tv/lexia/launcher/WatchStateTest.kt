package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One word for where the owner stands with a title ([WatchState]), from the records LeXia keeps. */
class WatchStateTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    private fun marks(fraction: Float?, episode: String?, finished: Boolean, at: Long) = WatchMarks.State(fraction, episode, finished, at)

    @Test
    fun notPlayedIsNotStarted() {
        assertEquals(WatchState.NOT_STARTED, WatchState.of(null, 0L, 0L, false, now))
        // Only a moment, lately: nothing kept, not started.
        assertEquals(WatchState.NOT_STARTED, WatchState.of(null, now - day, 0L, false, now))
    }

    @Test
    fun partWayIsResumableAndAFilmWatchedAgainIsRewatching() {
        assertEquals(WatchState.RESUMABLE, WatchState.of(marks(0.4f, null, false, now - day), now - day, 0L, false, now))
        assertEquals(WatchState.REWATCHING, WatchState.of(marks(0.2f, null, false, now - day), now - day, now - 90 * day, false, now))
        // A series part way into an episode goes on, whatever was finished before.
        assertEquals(WatchState.RESUMABLE, WatchState.of(marks(0.2f, "S2 · B3", false, now - day), now - day, now - 3 * day, true, now))
    }

    @Test
    fun aSeriesBetweenEpisodesIsWatchingAndAllDoneIsFinished() {
        assertEquals(WatchState.WATCHING, WatchState.of(marks(null, "S1 · B4", true, now - day), now - day, now - day, true, now))
        // Every episode out watched: no next one.
        assertEquals(WatchState.FINISHED, WatchState.of(marks(null, null, true, now - day), now - day, now - day, true, now))
        assertEquals(WatchState.FINISHED, WatchState.of(marks(null, null, true, now - day), now - day, now - day, false, now))
        // Finished, its record let go: still finished.
        assertEquals(WatchState.FINISHED, WatchState.of(null, now - 200 * day, now - 200 * day, false, now))
    }

    @Test
    fun leftForAMonthIsAbandonedButStaysInYarimKalanlar() {
        val s = WatchState.of(marks(null, "S1 · B4", true, now - 45 * day), now - 45 * day, now - 45 * day, true, now)
        assertEquals(WatchState.ABANDONED, s)
        assertTrue(s.continues)
        // Its place already let go: nothing to go on with, not in the list.
        assertEquals(WatchState.NOT_STARTED, WatchState.of(null, now - 45 * day, 0L, false, now))
    }

    @Test
    fun yarimKalanlarHoldsWhatItHeldBefore() {
        // Before: a place kept, or a next episode. Same now.
        assertTrue(WatchState.of(marks(0.5f, null, false, now), now, 0L, false, now).continues)
        assertTrue(WatchState.of(marks(null, "S1 · B2", true, now), now, now, true, now).continues)
        assertFalse(WatchState.FINISHED.continues)
        assertFalse(WatchState.NOT_STARTED.continues)
    }
}
