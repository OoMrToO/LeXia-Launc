package tv.lexia.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One lasting key per title ([TitleIds]): a new backdrop does not make a new title, only certain
 * matches join, and what was kept before (Listem, where it was left, marks) is found again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TitleIdsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun pick(title: String, backdrop: String, id: Int = 0, kind: String = "movie", imdbId: String = "") = Pick(
        title = title, meta = "", overview = "", backdrop = backdrop, reason = "", trailer = "", logo = "",
        imdb = 7.5, year = "2020", genres = listOf("Dram"), runtime = 110, poster = "/p.jpg", kind = kind,
        id = id, imdbId = imdbId
    )

    @After
    fun reset() = TitleIds.forget()

    @Test
    fun withoutTheFileTheKeyIsThePicturesAsBefore() {
        assertEquals("/a.jpg", pick("Film", "/a.jpg", id = 5).key)
        assertEquals("Film", pick("Film", "", id = 5).key)
    }

    @Test
    fun aNewBackdropKeepsTheKeyTheTitleWasKeptUnder() {
        TitleIds.init(app)
        val prefs = Prefs(app)
        prefs.watchlist = listOf(pick("Dune", "/old.jpg", id = 438631, imdbId = "tt1160419"))
        // TMDB shows another picture today: still the same film, still in Listem.
        val today = pick("Dune", "/new.jpg", id = 438631, imdbId = "tt1160419")
        assertEquals("/old.jpg", today.key)
        assertTrue(prefs.watchlist.any { it.key == today.key })
        // Known by its IMDb number alone (no TMDB number): the same.
        assertEquals("/old.jpg", pick("Dune", "/x.jpg", imdbId = "tt1160419").key)
        // Survives a restart.
        TitleIds.forget()
        TitleIds.init(app)
        assertEquals("/old.jpg", today.key)
    }

    @Test
    fun onlyCertainMatchesJoin() {
        TitleIds.init(app)
        Prefs(app).watchlist = listOf(
            pick("Ev", "/film.jpg", id = 100, kind = "movie"),
            pick("Anon", "/noid.jpg")
        )
        // Same TMDB number but a series: another title.
        assertEquals("/series.jpg", pick("Ev", "/series.jpg", id = 100, kind = "tv").key)
        // Same name and year, no number: never joined.
        assertEquals("/other.jpg", pick("Anon", "/other.jpg").key)
        // Another film with the same name: its own key.
        assertEquals("/b.jpg", pick("Ev", "/b.jpg", id = 101).key)
    }

    @Test
    fun anImdbNumberAlreadyGivenToAnotherTitleIsNotTakenOver() {
        TitleIds.init(app)
        val prefs = Prefs(app)
        prefs.watchlist = listOf(pick("A", "/a.jpg", id = 1, imdbId = "tt0000001"))
        // A wrong page says film 2 is tt0000001: film 2 keeps its own key, film 1 keeps its number.
        prefs.recent = listOf(pick("B", "/b.jpg", id = 2, imdbId = "tt0000001"))
        assertEquals("/b.jpg", pick("B", "/b2.jpg", id = 2, imdbId = "tt0000001").key)
        assertEquals("/a.jpg", pick("A", "/a2.jpg", imdbId = "tt0000001").key)
    }

    @Test
    fun theFirstStartBringsATitleKeptTwiceTogetherAndDeletesNothing() {
        // An older LeXia: the film in history under its old picture, in Listem under its new one.
        val prefs = Prefs(app)
        val old = pick("Dune", "/old.jpg", id = 438631)
        val new = pick("Dune", "/new.jpg", id = 438631)
        val history = WatchHistory(app)
        history.played(old)
        val store = MediaPlaybackStore(app)
        store.save("tt1160419", 60 * 60_000L, 150 * 60_000L)
        store.saveLast("/old.jpg", "tt1160419")
        prefs.watchlist = listOf(new, pick("Başka", "/x.jpg", id = 9))
        prefs.listAdded = mapOf("/new.jpg" to 1000L, "/x.jpg" to 2000L)
        prefs.liked = mapOf("/old.jpg" to listOf("Bilim-Kurgu"))
        prefs.watched = setOf("/new.jpg")
        app.getSharedPreferences("title_ids", Context.MODE_PRIVATE).edit().clear().commit()

        TitleIds.init(app)

        // One key: the one with the record of where it was left.
        assertEquals("/old.jpg", new.key)
        assertEquals("tt1160419", store.last(new.key))
        assertTrue(WatchMarks.of(store, new)?.fraction != null)
        // Marks under either key now count for the title.
        assertTrue(new.key in prefs.watched)
        assertTrue(new.key in prefs.liked)
        assertEquals(1000L, prefs.listAdded[new.key])
        // Nothing deleted: the old records are still there.
        assertTrue("/new.jpg" in prefs.watched)
        assertEquals(2, prefs.watchlist.size)
        assertEquals(1, history.entries().size)
    }

    @Test
    fun theHistoryShowsATitleKeptTwiceOnce() {
        TitleIds.init(app)
        val history = WatchHistory(app)
        history.played(pick("Dark", "/d1.jpg", id = 70523, kind = "tv"))
        Thread.sleep(2)
        history.played(pick("Dark", "/d2.jpg", id = 70523, kind = "tv"))
        val all = history.entries()
        assertEquals(1, all.size)
        assertEquals("/d1.jpg", all[0].pick.key)
        assertNotEquals(0L, all[0].playedAt)
    }
}
