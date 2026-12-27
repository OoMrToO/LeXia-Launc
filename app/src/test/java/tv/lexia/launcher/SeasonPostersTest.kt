package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Sezon afişleri (27 Aralık): each season of a series under its own poster ([SeasonPosters]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SeasonPostersTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val series = Pick(
        title = "Deneme Dizisi", meta = "", overview = "Bir dizi.", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2024", genres = listOf("Dram"), runtime = 45, kind = "tv", id = 4243, imdbId = "tt8"
    )
    private val episodes = (0..3).flatMap { s ->
        (1..3).map { e -> MediaEpisode("tt8:$s:$e", "Bölüm adı $s-$e", s, e, released = "2024-0${s + 1}-1$e", runtime = 45) }
    }

    @After fun network() {
        DetailActivity.episodeSource = null
        DetailActivity.factsSource = null
    }

    private fun page(posters: Map<Int, String>, check: (DetailActivity) -> Unit) {
        DetailActivity.episodeSource = { episodes }
        DetailActivity.factsSource = { SeriesRhythm.Facts(seasonPosters = posters) }
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", series.toJson().toString()).putExtra("full", true)
        ActivityScenario.launch<DetailActivity>(intent).use { scenario ->
            settle()
            scenario.onActivity { a ->
                fun walk(v: View) {
                    if (v.isFocusable) v.isFocusableInTouchMode = true
                    if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
                walk(a.window.decorView)
                check(a)
            }
        }
    }

    private fun settle(ms: Long = 1_500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(25)
        }
    }

    private fun season(a: DetailActivity, n: Int): View? = a.window.decorView.findViewWithTag("season:$n")
    private fun episode(a: DetailActivity, id: String): View? = a.window.decorView.findViewWithTag("episode:$id")

    @Test
    fun aSeasonIsChosenOnItsPoster() = page(mapOf(1 to "/a.jpg", 2 to "/b.jpg", 3 to "/c.jpg")) { a ->
        val second = season(a, 2)
        assertTrue("a poster, not a word", second is FrameLayout)
        assertNotNull(episode(a, "tt8:1:1"))
        second!!.requestFocus()
        second.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertNotNull(episode(a, "tt8:2:1"))
        assertNull(episode(a, "tt8:1:1"))
        // Not drawn anew: the same card, still under the remote.
        assertSame(second, season(a, 2))
        assertTrue(second.isFocused)
        assertEquals(1f, (second as FrameLayout).getChildAt(0).alpha, 0.01f)
        assertTrue((season(a, 1) as FrameLayout).getChildAt(0).alpha < 0.7f)
    }

    @Test
    fun withoutPostersTheNamesStay() = page(emptyMap()) { a ->
        val first = season(a, 1)
        assertTrue(first is TextView)
        assertEquals("1. Sezon", (first as TextView).text.toString())
        season(a, 3)!!.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertNotNull(episode(a, "tt8:3:1"))
    }

    @Test
    fun onePosterForAllIsNotWorthARow() {
        assertFalse(SeasonPosters.worth(listOf(1, 2), mapOf(1 to "/a.jpg")))
        assertFalse(SeasonPosters.worth(listOf(1, 2), mapOf(1 to "/a.jpg", 2 to "/a.jpg")))
        assertTrue(SeasonPosters.worth(listOf(1, 2, 3), mapOf(1 to "/a.jpg", 3 to "/b.jpg")))
    }
}
