package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.HorizontalScrollView
import androidx.test.core.app.ApplicationProvider
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/**
 * kullanıcı, 26 Aralık: "Keşfette filmin üstüne gelince kartın genişleyip fragman orda oynamaya başlama … şuan olmuyor".
 * The whole way, by the remote alone: it rests on a poster, the scene is read, the card opens, its trailer is asked
 * for. A page only measured slow closed all of it for three days, and no setting said so.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OpenPosterRestTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private var before: File? = null
    private val fetch = StreailerTrailers.fetch
    private lateinit var page: ActivityController<ExploreActivity>

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        // Nothing is asked of the net: what comes back is kept for the whole run, and is another test's surprise.
        StreailerTrailers.fetch = { null }
        Net.together = Net.Together { addInterceptor { c ->
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(404).message("").body("".toResponseBody()).build()
        } }
        Prefs(app).heroTrailer = true
        before = Net.diskCache
        val dir = File(app.cacheDir, "img").apply { mkdirs() }
        Net.diskCache = dir
        val scene = ByteArrayOutputStream().also { o ->
            Bitmap.createBitmap(780, 439, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 140)) }.compress(Bitmap.CompressFormat.JPEG, 80, o)
        }.toByteArray()
        val file = Net::class.java.declaredMethods.first { it.name == "diskFile" }.apply { isAccessible = true }
        val films = List(12) { n ->
            Pick(title = "Film $n", meta = "", overview = "Konu", backdrop = "/acilan$n.jpg", reason = "", trailer = "OYNAR0000${10 + n}", logo = "",
                imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 100, poster = "/p$n.jpg", id = NOBODY + n, kind = "movie")
        }
        for (f in films) (file.invoke(Net, dir, "https://image.tmdb.org/t/p/w780${f.backdrop}") as File).writeBytes(scene)
        val list = JSONArray().apply { films.forEach { put(it.toJson()) } }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", list).put("top10", list).toString())
    }

    @After fun tearDown() {
        page.pause().stop().destroy()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Fx.lite = false; Fx.slowOnly = false
        Net.onlyHosts = null; Net.diskCache = before
        Net.together = Net.Together(); StreailerTrailers.fetch = fetch
        blocked.setLong(YouTubeStreams, 0L)
    }

    /** [ms] of the TV's clock, frame by frame; the background work gets its own time too. */
    private fun pass(ms: Long) = repeat((ms / 20).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(4) }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    /** Keşfet comes up, and the remote rests on a poster for [ms]. */
    private fun rest(ms: Long): Pair<OpenPoster, Pick> {
        page = Robolectric.buildActivity(ExploreActivity::class.java).create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        page.start().postCreate(null).resume().visible()
        pass(100)
        page.topActivityResumed(true).windowFocusChanged(true)
        // As App does for every page that comes up.
        Smooth.dress(app, "ExploreActivity")
        pass(2_500)
        val a = page.get()
        views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
        val poster = views(a.window.decorView).first { v ->
            v.getTag(R.id.lexia_pick) != null && v.height > v.width && generateSequence(v.parent) { it.parent }.any { it is HorizontalScrollView }
        }
        poster.requestFocus()
        pass(ms)
        return ExploreActivity::class.java.getDeclaredField("opener").apply { isAccessible = true }.get(a) as OpenPoster to poster.getTag(R.id.lexia_pick) as Pick
    }

    private fun asked(film: Pick) = views(page.get().window.decorView).filterIsInstance<WebView>()
        .any { shadowOf(it).lastEvaluatedJavascript?.contains("go('${film.trailer}'") == true }

    /** Until it is asked for: the search for it is a thread's work, late on a busy machine. */
    private fun comesFor(film: Pick): Boolean {
        repeat(200) { if (asked(film)) return true; pass(20); Thread.sleep(16) }
        return asked(film)
    }

    private fun slow(visits: Int) = app.getSharedPreferences("lexia_guard", 0).edit().putString("slowPages",
        JSONObject().put("ExploreActivity", JSONObject().put("n", visits).put("at", System.currentTimeMillis())).toString()).commit()

    @Test fun thePosterOpensAndItsTrailerIsAskedFor() {
        val (opener, film) = rest(900)
        assertNull("not at once: a poster passed by stays shut", opener.open)
        pass(1_100)
        assertNotNull("the poster did not open", opener.open)
        assertTrue("its trailer was not asked for", comesFor(film))
    }

    @Test fun aPageOnlyMeasuredSlowKeepsIt() {
        slow(2)
        val (opener, film) = rest(2_000)
        assertTrue("the page itself is light", Fx.lite)
        assertNotNull("the poster did not open", opener.open)
        assertTrue("its trailer was not asked for", comesFor(film))
    }

    /** kullanıcı, 26 Aralık: the cards' trailers and the home screen's are two settings. */
    @Test fun theHomeScreensTrailersOffLeaveTheCards() {
        Prefs(app).run { cardTrailer = true; heroTrailer = false }
        val (opener, film) = rest(2_000)
        assertNotNull("the poster did not open", opener.open)
        assertTrue("its trailer was not asked for", comesFor(film))
    }

    @Test fun theCardsTrailersOffLeaveThePicture() {
        Prefs(app).cardTrailer = false
        val (opener, film) = rest(2_000)
        assertNotNull("the poster did not open", opener.open)
        pass(3_000)
        assertFalse("a trailer all the same", asked(film))
    }

    @Test fun theOwnersLightModeClosesIt() {
        slow(2)
        Prefs(app).lite = true
        val (opener, film) = rest(2_000)
        assertFalse(Fx.slowOnly)
        assertNull(opener.open)
        assertFalse(asked(film))
    }

    @Test fun aPageThatClosedLeXiaTwiceStaysLight() {
        val now = System.currentTimeMillis()
        app.getSharedPreferences("lexia_guard", 0).edit().putString("pageCrashes",
            JSONObject().put("ExploreActivity", JSONArray(listOf(now - 2_000, now - 1_000))).put("MainActivity", JSONArray(listOf(now))).toString()).commit()
        assertEquals(listOf("ExploreActivity"), Smooth.lightPages(app))
        val (opener, _) = rest(2_000)
        assertTrue(Fx.lite)
        assertNull(opener.open)
    }

    companion object {
        /**
         * Numbers and pictures no other test's films have: a title is known by them, and what was read of one
         * ([Preload], [StreailerTrailers]) stays for the whole run (the checks of #330: 900 and 2_000_000_100 were taken).
         */
        private const val NOBODY = 1_900_000_000
    }
}
