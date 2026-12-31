package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections

/**
 * Pictures shown right: a small copy never stands in for a big one, the picture behind a page goes
 * with the title it belongs to (Arama, Platformlarda yeni), titles passed by download nothing, and a
 * picture still fading in gives its colour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PictureFixesTest {
    private fun solid(w: Int, h: Int, c: Int = Color.rgb(230, 120, 20)): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    private fun film(title: String, back: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = back, reason = "", trailer = "", logo = "",
        imdb = 7.5, year = "2024", genres = listOf("Dram"), runtime = 120, poster = "/poster$id.jpg", id = id, provider = "Netflix"
    )

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    @Before
    fun fresh() {
        Img.clear()
    }

    // ---------- Img's memory cache ----------

    @Test
    fun aSmallCopyNeverReplacesTheBigOne() {
        val url = "https://image.tmdb.org/t/p/w1280/same.jpg"
        val big = solid(1280, 720)
        val small = solid(202, 114)
        Img.keep(url, big, 1920)
        // The source page's small card decodes the same address afterwards.
        Img.keep(url, small, 176)
        assertSame(big, Img.cached(url, 1920))
        // The card is served the big one (shared, nothing decoded again).
        assertSame(big, Img.cached(url, 176))
    }

    @Test
    fun aSmallCopyDoesNotAnswerForABigOne() {
        val url = "https://image.tmdb.org/t/p/w1280/small-first.jpg"
        val small = solid(202, 114)
        Img.keep(url, small, 176)
        assertSame(small, Img.cached(url, 176))
        // The full-screen picture asked next is decoded properly, not the card's copy stretched.
        assertNull(Img.cached(url, 1920))
        val big = solid(1280, 720)
        Img.keep(url, big, 1920)
        assertSame(big, Img.cached(url, 1920))
        assertSame(big, Img.anyCached(url))
    }

    @Test
    fun aPictureSmallerThanAskedStillCounts() {
        // A w780 picture asked 960 wide stays 780 (it is not made bigger): asked again, it is a hit.
        val url = "https://image.tmdb.org/t/p/w780/upscaled.jpg"
        val b = solid(780, 439)
        Img.keep(url, b, 960)
        assertSame(b, Img.cached(url, 960))
        assertNull(Img.cached(url, 1920))
    }

    // ---------- Colour of a picture still fading in ----------

    @Test
    fun colourIsReadFromAPictureStillFadingIn() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val v = ImageView(app)
        v.setImageDrawable(ColorDrawable(Color.BLACK))
        val b = solid(320, 180)
        Fx.fadeIn(v, b)
        assertTrue(v.drawable is TransitionDrawable)
        // What the liked screen read before: nothing while the picture fades in.
        assertNull((v.drawable as? BitmapDrawable)?.bitmap)
        assertSame(b, Img.bitmapOf(v))
        assertNotEquals(0, Fx.accent(Img.bitmapOf(v)!!))
    }

    @Test
    fun colourIsTheSameFromManyThreadsAtOnce() {
        val pics = List(40) { solid(64, 36, Color.HSVToColor(floatArrayOf(it * 9f, 0.9f, 0.9f))) }
        val want = pics.map { Fx.accent(it) }
        val errors = Collections.synchronizedList(ArrayList<Throwable>())
        val threads = List(8) {
            Thread {
                try {
                    repeat(20) { pics.forEachIndexed { i, p -> assertEquals(want[i], Fx.accent(p)) } }
                } catch (e: Throwable) {
                    errors.add(e)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(20_000) }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    // ---------- Arama: the picture behind the page ----------

    @Test
    fun searchDownloadsOnlyTheTitleTheRemoteStaysOn() {
        val a = film("Birinci", "/a.jpg", 101)
        val b = film("İkinci", "/b.jpg", 102)
        val c = film("Üçüncü", "/c.jpg", 103)
        val d = film("Dördüncü", "/d.jpg", 105)
        val none = film("Resimsiz", "", 104)
        SearchActivity.pool = listOf(a, b, c, d, none)
        val asked = Collections.synchronizedList(ArrayList<String>())
        val slow = java.util.concurrent.CountDownLatch(1)
        val before = SearchActivity.backPicture
        SearchActivity.backPicture = { url, _, wanted ->
            asked.add(url.substringAfterLast('/'))
            // The first title's picture comes slowly (a weak connection).
            if (url.endsWith("/c.jpg")) slow.await(10, java.util.concurrent.TimeUnit.SECONDS)
            if (wanted()) solid(160, 90) else null
        }
        try {
            ActivityScenario.launch(SearchActivity::class.java).use { scenario ->
                settle(1500)
                asked.clear()
                // The remote passes titles one after another, 100 ms each: nothing is downloaded.
                for (p in listOf(b, d, b, d)) {
                    scenario.onActivity { s -> s.backdrop(p) }
                    settle(100)
                }
                scenario.onActivity { s -> s.backdrop(c) }
                settle(500)
                assertEquals(listOf("c.jpg"), asked.toList())
                // While c's picture is still coming the remote stays on b, then on a: b's job waits in
                // the queue, and the remote has left b when its turn comes, so b is never downloaded.
                scenario.onActivity { s -> s.backdrop(b) }
                settle(500)
                scenario.onActivity { s -> s.backdrop(a) }
                settle(500)
                slow.countDown()
                settle(1500)
                assertEquals(listOf("c.jpg", "a.jpg"), asked.toList())
                scenario.onActivity { s -> assertTrue(s.backs.any { it != null && it.alpha > 0.15f }) }

                // A title with no picture: the last one's goes, nothing is downloaded.
                scenario.onActivity { s -> s.backdrop(none) }
                settle(1200)
                scenario.onActivity { s -> s.backs.forEach { assertEquals(0f, it!!.alpha, 0.01f) } }
                assertEquals(2, asked.size)

                // A picture again, then no result at all: cleared too.
                scenario.onActivity { s -> s.backdrop(d) }
                settle(1500)
                scenario.onActivity { s -> assertTrue(s.backs.any { it != null && it.alpha > 0.15f }) }
                scenario.onActivity { s -> s.backdrop(null) }
                settle(1200)
                scenario.onActivity { s -> s.backs.forEach { assertEquals(0f, it!!.alpha, 0.01f) } }
                assertEquals(3, asked.size)
            }
        } finally {
            slow.countDown()
            SearchActivity.backPicture = before
            SearchActivity.pool = emptyList()
        }
    }

    // ---------- Platformlarda yeni ----------

    @Test
    fun platformsNeverKeepTheLastFilmsPictureOrColour() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val a = film("Renkli", "/pa.jpg", 201)
        val none = film("Resimsiz", "", 202)
        val c = film("Yolda", "/pc.jpg", 203)
        File(app.filesDir, "pick.json").writeText(
            JSONObject().put("platforms", JSONArray().apply { listOf(a, none, c).forEach { put(it.toJson()) } }).toString()
        )
        // The first film's picture is already in memory: it shows at once, in its colour.
        Img.keep("https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/pa.jpg", solid(1280, 720), 0)
        ActivityScenario.launch(PlatformMonthActivity::class.java).use { scenario ->
            settle(1500)
            lateinit var posters: List<View>
            scenario.onActivity { s ->
                val all = views(s.window.decorView)
                all.filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                posters = all.filter { it.isFocusable && it is FrameLayout && it.width in 1 until it.height }
                assertEquals(3, posters.size)
                assertNotEquals(0, s.tone)
                assertNotNull(s.backdrop.drawable)
                assertEquals(1f, s.backdrop.alpha, 0.01f)
            }
            // A film with no picture: neutral at once, the last picture goes.
            scenario.onActivity { s ->
                posters[1].requestFocus()
                assertEquals(0, s.tone)
            }
            settle(800)
            scenario.onActivity { s -> assertEquals(0f, s.backdrop.alpha, 0.01f) }
            // Back to the coloured one: its picture and colour return.
            scenario.onActivity { posters[0].requestFocus() }
            settle(1000)
            scenario.onActivity { s ->
                assertNotEquals(0, s.tone)
                assertEquals(1f, s.backdrop.alpha, 0.01f)
            }
            // A film whose picture is still on its way: the last film leaves whole (its name, picture and colour), and
            // from the first moment the new name stands there it is in neither that colour nor on that picture.
            var last = 0
            scenario.onActivity { s -> last = s.tone; posters[2].requestFocus() }
            var written = 0
            repeat(150) {
                settle(20)
                scenario.onActivity { s ->
                    if (views(s.window.decorView).none { it is TextView && it.isShown && it.text.toString() == "Yolda" && it.alpha > 0.05f }) return@onActivity
                    written++
                    assertNotEquals("its name in the last film's colour", last, s.tone)
                    assertTrue("its name on the last film's picture (${s.backdrop.alpha})", s.backdrop.drawable == null || s.backdrop.alpha < 0.5f)
                }
            }
            assertTrue("the new film's name came", written > 0)
            scenario.onActivity { s -> assertEquals(0, s.tone); assertEquals(0f, s.backdrop.alpha, 0.01f) }
        }
    }
}
