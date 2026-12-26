package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "İzlediklerin" loses nothing (26 Aralık: the 301st title pushed the oldest out), and stays small enough to keep. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeptWatchedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val history get() = WatchHistory(app)

    @Before @After fun wipe() { app.getSharedPreferences(WatchHistory.FILE, 0).edit().clear().commit() }

    private fun title(n: Int, similar: List<Pick> = emptyList()) = Pick(
        title = "Film $n", meta = "", overview = "Özet $n.", backdrop = "/f$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.0,
        year = "2024", genres = listOf("Dram"), runtime = 100, id = 610_000 + n, similar = similar
    )

    /** [n] titles, the first played longest ago, each with two similar ones. */
    private fun titles(n: Int) = JSONArray((1..n).map {
        JSONObject().put("pick", title(it, listOf(title(100_000 + it), title(200_000 + it))).toJson()).put("played", it * 1000L).put("finished", 0L)
    }).toString()

    @Test fun theOldestTitleIsNotPushedOut() {
        history.merge(titles(320), null)
        history.played(title(1000))
        val kept = history.entries()
        assertEquals(321, kept.size)
        assertEquals("Film 1000", kept.first().pick.title)
        assertEquals("Film 1", kept.last().pick.title)
        assertEquals("Özet 1.", kept.last().pick.overview)
    }

    @Test fun everyFinishIsCounted() {
        history.merge(null, JSONArray((1..2100).map {
            JSONObject().put("key", "dizi").put("media", "tt1:1:$it").put("at", it * 1000L)
        }).toString())
        history.finished(title(1), "tt2")
        assertEquals(2101, history.finishes().size)
        assertEquals("tt1:1:1", history.finishes().first().mediaKey)
    }

    @Test fun theRecordStaysSmall() {
        history.merge(titles(320), null)
        val kept = history.entries()
        // What the suggestions are made from: which titles are like it, for the ones watched lately.
        assertEquals(listOf("Film 100320", "Film 200320"), kept.first().pick.similar.map { it.title })
        assertEquals(2, kept[299].pick.similar.size)
        assertTrue("their stories are not needed", kept.all { e -> e.pick.similar.all { it.overview.isEmpty() } })
        assertTrue("the older ones go without", kept.drop(300).all { it.pick.similar.isEmpty() })
    }
}
