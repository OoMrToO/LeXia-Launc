package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * A picture that comes late never lands over a newer one: not over one shown from memory, not after
 * the view was given no picture, not the same picture asked smaller; nor does its answer colour the
 * film chosen since (Platformlarda yeni). Downloads are held by the test and let go in the order it
 * picks: no network, no waiting on the clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PictureRaceTest {
    /** Jobs held back, by address, in the order asked. */
    private val held = mutableListOf<Pair<String, Runnable>>()

    /** What each address "downloads" to (by its width: the same address asked small or big). */
    private val pictures = mutableMapOf<String, (Int) -> Bitmap>()

    private fun solid(w: Int, h: Int, c: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    private fun job(url: String): Runnable = held.last { it.first == url }.second

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    @Before
    fun hold() {
        Img.clear()
        Img.start = { url, job -> held += url to job }
        Img.fetch = { url, width, _, wanted -> if (wanted()) pictures[url]?.invoke(width) else null }
    }

    @After
    fun letGo() {
        Img.start = null
        Img.fetch = { u, w, o, wanted -> Net.bitmap(u, w, o, wanted = wanted) }
        Img.clear()
    }

    @Test
    fun aLatePictureNeverCoversOneShownFromMemory() {
        val a = activity()
        val view = ImageView(a)
        val urlA = "https://image.tmdb.org/t/p/w342/a.jpg"
        val urlB = "https://image.tmdb.org/t/p/w342/b.jpg"
        val picB = solid(300, 450, Color.BLUE)
        pictures[urlA] = { solid(300, 450, Color.RED) }
        val answers = mutableListOf<String>()
        Img.load(a, "w342", "/a.jpg", 300, view, opaque = false) { answers += "A:$it" }
        // B is already in memory: shown at once.
        Img.keep(urlB, picB, 300)
        Img.load(a, "w342", "/b.jpg", 300, view, opaque = false) { answers += "B:$it" }
        assertSame(picB, Img.bitmapOf(view))
        // A comes in late: B stays, and A says nothing.
        job(urlA).run()
        idle(500)
        assertSame(picB, Img.bitmapOf(view))
        assertEquals(listOf("B:true"), answers)
        // Nor is A decoded once unwanted (its download stays on disk in Net).
        assertNull(Img.cached(urlA, 300))
    }

    @Test
    fun aLatePictureNeverComesBackOnceTheViewHasNone() {
        val a = activity()
        val view = ImageView(a)
        val urlA = "https://image.tmdb.org/t/p/w342/a.jpg"
        pictures[urlA] = { solid(300, 450, Color.RED) }
        val answers = mutableListOf<String>()
        Img.load(a, "w342", "/a.jpg", 300, view, opaque = false) { answers += "A:$it" }
        Img.load(a, "w342", "", 300, view, opaque = false) { answers += "none:$it" }
        job(urlA).run()
        idle(500)
        assertNull(view.drawable)
        assertEquals(listOf("none:false"), answers)
    }

    @Test
    fun theSamePictureAskedSmallFirstNeverCoversTheBigOne() {
        val a = activity()
        val view = ImageView(a)
        val url = "https://image.tmdb.org/t/p/w1280/same.jpg"
        val small = solid(176, 99, Color.RED)
        val big = solid(1920, 1080, Color.RED)
        pictures[url] = { w -> if (w >= 1920) big else small }
        val answers = mutableListOf<String>()
        Img.load(a, "w1280", "/same.jpg", 176, view, opaque = false) { answers += "small:$it" }
        val first = held.size
        Img.load(a, "w1280", "/same.jpg", 1920, view, opaque = false) { answers += "big:$it" }
        val smallJob = held[first - 1].second
        val bigJob = held[first].second
        // The newer, big one comes first; the old small one after it.
        bigJob.run()
        smallJob.run()
        idle(500)
        assertSame(big, Img.bitmapOf(view))
        assertSame(big, Img.cached(url, 1920))
        assertEquals(listOf("big:true"), answers)
    }

    @Test
    fun anOldAnswerNeverSpoilsTheNewOne() {
        val a = activity()
        val view = ImageView(a)
        val urlA = "https://image.tmdb.org/t/p/w342/a.jpg"
        val urlB = "https://image.tmdb.org/t/p/w342/b.jpg"
        val picB = solid(300, 450, Color.BLUE)
        pictures[urlA] = { solid(300, 450, Color.RED) }
        pictures[urlB] = { picB }
        var state = "-"
        Img.load(a, "w342", "/a.jpg", 300, view, opaque = false) { ok -> state = if (ok) "A shown" else "A missing" }
        Img.load(a, "w342", "/b.jpg", 300, view, opaque = false) { ok -> state = if (ok) "B shown" else "B missing" }
        // A's turn comes before B's (it no longer runs) and after it (it no longer answers).
        job(urlA).run()
        assertEquals("-", state)
        job(urlB).run()
        job(urlA).run()
        idle(500)
        assertEquals("B shown", state)
        assertSame(picB, Img.bitmapOf(view))
    }

    // ---------- Platformlarda yeni ----------

    private fun film(title: String, back: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = back, reason = "", trailer = "", logo = "",
        imdb = 7.5, year = "2024", genres = listOf("Dram"), runtime = 120, poster = "/poster$id.jpg", id = id, provider = "Netflix"
    )

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun platforms(vararg films: Pick) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "pick.json").writeText(
            JSONObject().put("platforms", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString()
        )
    }

    private fun posters(s: PlatformMonthActivity): List<View> {
        val all = views(s.window.decorView)
        all.filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
        return all.filter { it.isFocusable && it is FrameLayout && it.width in 1 until it.height }
    }

    /**
     * The page is up and asks for its first film's picture [url]. Its list is read on a thread of its own, in real time:
     * on GitHub's busy machine it had not come by the time the test's clock had gone on (30 Aralık).
     */
    private fun opened(url: String) {
        val end = System.currentTimeMillis() + 20_000
        while (held.none { it.first == url } && System.currentTimeMillis() < end) { Thread.sleep(10); idle(20) }
        assertNotNull("the page's list and its first picture", held.lastOrNull { it.first == url })
        idle(140)
    }

    @Test
    fun aLatePictureNeverColoursTheFilmChosenSince() {
        val urlA = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/pa.jpg"
        val urlB = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/pb.jpg"
        val picB = solid(1280, 720, Color.rgb(40, 120, 230))
        pictures[urlA] = { solid(1280, 720, Color.rgb(230, 120, 20)) }
        pictures[urlB] = { picB }
        platforms(film("Geç gelen", "/pa.jpg", 301), film("Seçilen", "/pb.jpg", 302))
        ActivityScenario.launch(PlatformMonthActivity::class.java).use { scenario ->
            scenario.onActivity { s ->
                opened(urlA)
                // A's picture is held; the remote moves on to B, whose picture comes.
                posters(s)[1].requestFocus()
                assertEquals(0, s.tone)
                idle(400)
                job(urlB).run()
                idle(1000)
                val toneB = s.tone
                assertNotEquals(0, toneB)
                assertEquals(Fx.accent(picB), toneB)
                // Then A's comes in late: B keeps its picture and its colour.
                job(urlA).run()
                idle(1000)
                assertEquals(toneB, s.tone)
                assertSame(picB, Img.bitmapOf(s.backdrop))
            }
        }
    }

    @Test
    fun aLatePictureNeverColoursAFilmWithoutOne() {
        val urlA = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/pa.jpg"
        pictures[urlA] = { solid(1280, 720, Color.rgb(230, 120, 20)) }
        platforms(film("Geç gelen", "/pa.jpg", 311), film("Resimsiz", "", 312))
        ActivityScenario.launch(PlatformMonthActivity::class.java).use { scenario ->
            scenario.onActivity { s ->
                opened(urlA)
                posters(s)[1].requestFocus()
                idle(400)
                job(urlA).run()
                idle(1000)
                assertEquals(0, s.tone)
                assertEquals(0f, s.backdrop.alpha, 0.01f)
            }
        }
    }

    @Test
    fun aPictureFromDiskInABlinkShowsWithoutAFadeOneThatKeptTheCardWaitingFades() {
        val a = activity()
        val quick = ImageView(a)
        val slow = ImageView(a)
        quick.setImageDrawable(android.graphics.drawable.ColorDrawable(Color.DKGRAY))
        slow.setImageDrawable(android.graphics.drawable.ColorDrawable(Color.DKGRAY))
        val urlQ = "https://image.tmdb.org/t/p/w342/q.jpg"
        val urlS = "https://image.tmdb.org/t/p/w342/s.jpg"
        pictures[urlQ] = { solid(300, 450, Color.RED) }
        pictures[urlS] = { solid(300, 450, Color.BLUE) }
        Img.load(a, "w342", "/q.jpg", 300, quick, opaque = false)
        Img.load(a, "w342", "/s.jpg", 300, slow, opaque = false)
        job(urlQ).run()
        idle(0)
        assertEquals(android.graphics.drawable.BitmapDrawable::class.java, quick.drawable.javaClass)
        idle(600)
        job(urlS).run()
        idle(0)
        assertEquals(android.graphics.drawable.TransitionDrawable::class.java, slow.drawable.javaClass)
    }
}
