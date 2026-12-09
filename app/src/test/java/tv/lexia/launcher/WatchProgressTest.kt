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

    private fun day(offset: Int): String {
        val c = java.util.Calendar.getInstance()
        c.add(java.util.Calendar.DAY_OF_YEAR, offset)
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(c.time)
    }

    private fun season(n: Int, count: Int, released: String, title: (Int) -> String = { "Ad $it" }) =
        (1..count).map { MediaEpisode("tt7:$n:$it", title(it), n, it, released) }

    @Test
    fun aNewSeasonUpdatesTheRecordOnceItIsOut() {
        val store = MediaPlaybackStore(app)
        val series = pick("Yeni Sezonlu", kind = "tv")
        WatchMarks.keepSeasons(store, series.key, season(1, 10, day(-300)))
        assertNull(WatchMarks.next(store, series.key, "tt7:1:10"))
        // Season 2 comes out (first episode today): the record follows, the next is 2×1.
        WatchMarks.keepSeasons(store, series.key, season(1, 10, day(-300)) + season(2, 1, day(0)) + season(2, 8, day(7)).drop(1))
        assertEquals(mapOf(1 to 10, 2 to 1), store.seasons(series.key))
        assertEquals("tt7:2:1", WatchMarks.next(store, series.key, "tt7:1:10"))
        // Another episode of it comes out a week later.
        WatchMarks.keepSeasons(store, series.key, season(1, 10, day(-300)) + season(2, 2, day(-7)))
        assertEquals("tt7:2:2", WatchMarks.next(store, series.key, "tt7:2:1"))
    }

    @Test
    fun anAnnouncedSeasonIsNotOfferedBeforeItIsOut() {
        val store = MediaPlaybackStore(app)
        val series = pick("Duyurulan", kind = "tv")
        // Season 2 dated next month, and season 3 announced with no date and no names ("TBA", "Episode 1").
        WatchMarks.keepSeasons(store, series.key, season(1, 10, day(-30)) + season(2, 8, day(30)) +
            season(3, 6, "") { if (it == 1) "TBA" else "Episode $it" })
        assertEquals(mapOf(1 to 10), store.seasons(series.key))
        assertNull(WatchMarks.next(store, series.key, "tt7:1:10"))
        // An episode 11 announced in the same season does not count either.
        WatchMarks.keepSeasons(store, series.key, season(1, 10, day(-30)) + MediaEpisode("tt7:1:11", "Final", 1, 11, day(5)))
        assertNull(WatchMarks.next(store, series.key, "tt7:1:10"))
        // A dated name-less episode out already, and an undated one with a real name: out.
        assertTrue(WatchMarks.aired(MediaEpisode("x", "Episode 4", 1, 4, day(-1))))
        assertTrue(WatchMarks.aired(MediaEpisode("x", "Pilot", 1, 1, "")))
        assertFalse(WatchMarks.aired(MediaEpisode("x", "TBA", 1, 1, "")))
    }

    @Test
    fun oldRecordsStillWork() {
        val store = MediaPlaybackStore(app)
        val series = pick("Eski Kayıt", kind = "tv")
        // A TV updated from before: no season record, the next number (as before); the source page
        // then turns "1. Sezon 11. Bölüm" into the next season's first.
        store.markFinished("tt6:1:10")
        store.saveLast(series.key, "tt6:1:10")
        assertEquals("tt6:1:11", WatchMarks.next(store, series.key, "tt6:1:10"))
        assertEquals("S1 · B11", WatchMarks.of(store, series)!!.episode)
        // A record that does not know the season watched now (it came later): the next number.
        store.saveSeasons(series.key, mapOf(1 to 10))
        assertEquals("tt6:2:4", WatchMarks.next(store, series.key, "tt6:2:3"))
        // An episode list with nothing out (all announced) keeps the record it had.
        WatchMarks.keepSeasons(store, series.key, season(5, 3, day(40)))
        assertEquals(mapOf(1 to 10), store.seasons(series.key))
        // Films and a key with no season and episode: nothing.
        assertNull(WatchMarks.next(store, series.key, "tt6"))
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

    @Test
    fun aPlaceLeftLongAgoIsNeverLetGoByItself() {
        val store = MediaPlaybackStore(app)
        val hour = 60 * 60_000L
        store.save("tt9", hour, 2 * hour)
        // Ninety days ago.
        val prefs = app.getSharedPreferences(MediaPlaybackStore.FILE_NAME, android.content.Context.MODE_PRIVATE)
        val updated = prefs.all.keys.single { it.endsWith("_updated") }
        prefs.edit().putLong(updated, System.currentTimeMillis() - 90L * 24 * hour).commit()
        assertEquals(hour, store.resumePositionMs("tt9"))
        assertEquals(hour, store.resumePositionMs("tt9"))
        val p = pick("Eski", "movie")
        store.saveLast(p.key, "tt9")
        val history = WatchHistory(app)
        history.played(p)
        val state = WatchState.of(store, history.entries().single(), p, System.currentTimeMillis() + 100L * 24 * hour)
        assertEquals(WatchState.ABANDONED, state)
        assertTrue(state.continues)
        assertEquals(1, history.entries().size)
    }
}
