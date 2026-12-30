package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * TV, 22 Aralık ("Ray Gunn fragmanını bulamadı diye açmıyor"): the trailer page closed on a studio's
 * own trailer, and gave up without asking TMDB for the official one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OfficialTrailerTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    @Volatile private var completed = 0

    /** A film of its own for each test: one found once is remembered for the run ([Preload]). */
    private val number = ++films

    private fun film(vararg trailers: Video) = Pick(
        title = "Ray Gunn $number", meta = "", overview = "", backdrop = "/gunn$number.jpg", reason = "", trailer = trailers.firstOrNull()?.key ?: "",
        logo = "", imdb = 7.5, year = "2026", genres = emptyList(), runtime = 119, id = 940009 + number,
        trailers = trailers.toList(), imdbId = "tt1827054$number"
    )

    private companion object { var films = 0 }

    @Before fun setUp() {
        Prefs(app).trailerNative = false
        StreailerTrailers.init(app)
        StreailerTrailers.clearForTests()
        // The add-on's answer for this film: a YouTube search result.
        StreailerTrailers.fetch = {
            """{"streams":[{"name":"🎬▶️ Trailer","title":"Ray Gunn $number | Official Trailer","ytId":"AAAAAAAAAA1"}]}"""
        }
        StreailerTrailers.complete = { completed++; null }
    }

    @After fun tearDown() {
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        StreailerTrailers.complete = { TmdbDiscover.complete(it) }
    }

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun idle(ms: Long = 50) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
            idle()
        }
    }

    /** The page the trailer is asked from; [front]: still on screen (Android tells a page so by its window's focus). */
    private fun host(front: Boolean = true): Activity =
        Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(front).get().also {
            assertEquals(front, it.hasWindowFocus())
        }

    /** The trailer page of [p], its embedded player saying it plays a video of [channel]. */
    private fun playing(p: Pick, channel: String, check: (TrailerActivity, WebView) -> Unit) {
        StreailerTrailers.lookup(p)
        val from = host()
        TrailerActivity.open(from, p)
        val intent: Intent = shadowOf(from).nextStartedActivity
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            idle(1_000)
            var page: TrailerActivity? = null
            scenario.onActivity { page = it }
            val web = views(page!!.window.decorView).filterIsInstance<WebView>().single()
            shadowOf(web).webChromeClient.onReceivedTitle(web, "p|$channel|Ray Gunn | Official Trailer")
            idle()
            check(page!!, web)
        }
    }

    @Test fun aStudiosOwnChannelPlays() = playing(film(), "Netflix") { a, _ ->
        assertFalse(a.isFinishing)
        assertEquals(0, completed)
    }

    @Test fun aTrailerOfTheFilmsOwnListPlaysFromAnyChannel() =
        playing(film(Video("AAAAAAAAAA1", "Orijinal fragman")), "Bilinmeyen Kanal") { a, _ ->
            assertFalse(a.isFinishing)
            assertEquals(0, completed)
        }

    @Test fun aFansUploadGivesWayToTheOfficialOneOfTmdb() {
        StreailerTrailers.complete = { completed++; film(Video("CCCCCCCCCC3", "Orijinal fragman")) }
        playing(film(), "Dizi Treni") { a, web ->
            until("the official trailer plays") { "CCCCCCCCCC3" in shadowOf(web).lastEvaluatedJavascript.orEmpty() }
            assertFalse(a.isFinishing)
            assertEquals(1, completed)
        }
    }

    @Test fun withNothingOfficialThePageClosesAndNeverPlaysTheFans() = playing(film(), "Dizi Treni") { a, _ ->
        until("the page closes") { a.isFinishing }
        assertEquals(1, completed)
    }

    // Keşfet's showcase and Listem: a title without its trailer is looked up, not turned away.
    @Test fun aFilmWithoutItsTrailerIsLookedUpThenOpens() {
        StreailerTrailers.fetch = { """{"streams":[]}""" }
        var onMain = true
        StreailerTrailers.complete = {
            completed++
            onMain = Looper.myLooper() == Looper.getMainLooper()
            film(Video("CCCCCCCCCC3", "Orijinal fragman"))
        }
        val from = host()
        TrailerActivity.find(from, film())
        until("the trailer page opens") { shadowOf(from).peekNextStartedActivity() != null }
        assertFalse("not on the main thread", onMain)
        assertEquals("CCCCCCCCCC3", shadowOf(from).nextStartedActivity.getStringExtra("id"))
        // Asked for again: known by now, it opens at once.
        TrailerActivity.find(from, film())
        assertNotNull(shadowOf(from).peekNextStartedActivity())
        assertEquals(1, completed)
    }

    // Asked for, then another page was opened: the answer does not open over it.
    @Test fun aTrailerFoundAfterThePageWasLeftDoesNotOpen() {
        var answered = false
        StreailerTrailers.complete = { answered = true; film(Video("CCCCCCCCCC3", "Orijinal fragman")) }
        val from = host(front = false)
        TrailerActivity.find(from, film())
        until("TMDB answered") { answered }
        Thread.sleep(200)
        idle(500)
        assertNull(shadowOf(from).peekNextStartedActivity())
    }

    @Test fun aFilmWithItsTrailerOpensAtOnce() {
        val from = host()
        TrailerActivity.find(from, film(Video("CCCCCCCCCC3", "Orijinal fragman")))
        assertNotNull(shadowOf(from).peekNextStartedActivity())
    }
}
