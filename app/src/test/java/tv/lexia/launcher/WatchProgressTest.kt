package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where a film or episode was left, when it counts as finished, and which episode comes next. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WatchProgressTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun pick(title: String, kind: String = "movie") = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2023", genres = listOf("Dram"), runtime = 120, poster = "", kind = kind
    )

    @Test
    fun theCreditsCountAsTheEndAndAMomentIsNotAPlace() {
        val store = MediaPlaybackStore(app)
        val hour = 60 * 60_000L
        // A few seconds in: nothing kept.
        assertFalse(store.save("tt1", 3_000L, 2 * hour))
        assertEquals(0L, store.resumePositionMs("tt1"))
        // Half way: kept.
        assertFalse(store.save("tt1", hour, 2 * hour))
        assertEquals(hour, store.resumePositionMs("tt1"))
        assertEquals(0.5f, store.progress("tt1")!!, 0.01f)
        // In the credits (the last 8 %): finished, the place is let go.
        assertTrue(store.save("tt1", (2 * hour * 0.93).toLong(), 2 * hour))
        assertEquals(0L, store.resumePositionMs("tt1"))
    }

    @Test
    fun theEpisodeAfterASeasonsLastIsTheNextSeasonsFirst() {
        val store = MediaPlaybackStore(app)
        val series = pick("Dizi", kind = "tv")
        // The episode list was never seen: the next number, as before.
        assertEquals("tt9:1:5", WatchMarks.next(store, series.key, "tt9:1:4"))
        store.saveSeasons(series.key, mapOf(1 to 10, 2 to 8))
        assertEquals("tt9:1:5", WatchMarks.next(store, series.key, "tt9:1:4"))
        assertEquals("tt9:2:1", WatchMarks.next(store, series.key, "tt9:1:10"))
        // Every episode out is watched: nothing to go on with (not "2. Sezon 9. Bölüm").
        assertNull(WatchMarks.next(store, series.key, "tt9:2:8"))
    }

    @Test
    fun theMarkShowsTheRightNextEpisode() {
        val store = MediaPlaybackStore(app)
        val series = pick("Başka Dizi", kind = "tv")
        store.saveSeasons(series.key, mapOf(1 to 10, 2 to 8))
        store.markFinished("tt8:1:10")
        store.saveLast(series.key, "tt8:1:10")
        assertEquals("S2 · B1", WatchMarks.of(store, series)!!.episode)
        store.markFinished("tt8:2:8")
        store.saveLast(series.key, "tt8:2:8")
        assertNull(WatchMarks.of(store, series)!!.episode)
    }

    @Test
    fun aFinishIsCountedOncePerDay() {
        val history = WatchHistory(app)
        val film = pick("Film")
        history.finished(film, "tt2")
        history.finished(film, "tt2")
        assertEquals(1, history.finishes().count { it.mediaKey == "tt2" })
        assertTrue(history.entries().single { it.pick.key == film.key }.finishedAt > 0)
    }
}
