package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * kullanıcı, 25 Aralık: "Keşfet'te filmin üstüne gelince kutusu yana genişleyip fragman oynuyordu, çalıştığını
 * göremedim; TV'yi ağırlaştırır bu dimi". The box made a web player of its own, whose YouTube page
 * loaded from nothing each time: the trailer came long after the remote had gone on. The page has one
 * player now, which goes from the showcase into the box with its page loaded.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OpenPosterTrailerTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    @Before fun embedded() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        Prefs(app).heroTrailer = true
    }

    @After fun tearDown() {
        blocked.setLong(YouTubeStreams, 0L)
        Net.onlyHosts = null
    }

    /** [ms] of the screen's clock; the background work gets its own time too. */
    private fun pass(ms: Long) = repeat((ms / 20).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(4) }

    private fun film(n: Int) = Pick(
        title = "Film $n", meta = "", overview = "Konu", backdrop = "/s$n.jpg", reason = "", trailer = "OYNAR00000$n", logo = "",
        imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 100, poster = "/p$n.jpg", id = 900 + n, kind = "tv"
    )

    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    private fun scene(): Bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(Color.rgb(40, 70, 110)) }

    private inline fun <reified R> Any.held(name: String): R =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as R

    private fun Any.call(name: String, vararg of: Any?): Any? =
        javaClass.declaredMethods.first { it.name == name && it.parameterCount == of.size }.apply { isAccessible = true }.invoke(this, *of)

    @Test fun oneWebPlayerGoesFromTheShowcaseIntoTheBox() {
        val films = List(8) { film(it) }
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } })
            .put("top10tv", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString())
        ActivityScenario.launch<ExploreActivity>(android.content.Intent(app, ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, "tv")).use { scenario ->
            pass(3_000)
            lateinit var stage: ExploreStage
            lateinit var opener: OpenPoster
            lateinit var poster: View
            lateinit var first: WebView
            scenario.onActivity { a ->
                a.onWindowFocusChanged(true)
                stage = a.held("stage")
                opener = a.held("opener")
                stage.call("startTrailer")
            }
            pass(600)
            scenario.onActivity { a ->
                val there = views(a.window.decorView).filterIsInstance<WebView>()
                assertEquals("the showcase plays its film's trailer: big ${stage.big}, ${stage.current?.title}, window ${a.hasWindowFocus()}, on ${a.currentFocus}, ${stage.panel.isShown}", 1, there.size)
                first = there.single()
                views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                poster = views(a.window.decorView).first { v ->
                    v.getTag(R.id.lexia_pick) != null && v.height > v.width && generateSequence(v.parent) { it.parent }.any { it is HorizontalScrollView }
                }
                views(poster).filterIsInstance<ImageView>().first().setImageBitmap(scene())
                poster.requestFocus()
            }
            // Its trailer is looked up while it rests; the scene is not to be had here, so it is opened by hand.
            pass(800)
            scenario.onActivity { opener.call("openUp", poster.getTag(R.id.lexia_pick), scene(), 0, opener.held<Int>("asked")) }
            pass(700)
            scenario.onActivity { a ->
                assertNotNull("the poster is open", opener.open)
                val trailer = opener.held<HeroTrailer?>("trailer")
                assertTrue("asked for as soon as the box stands open, not a second later", trailer?.active == true)
                val there = views(a.window.decorView).filterIsInstance<WebView>()
                assertEquals("one web player on the page", 1, there.size)
                assertSame("the one with YouTube's page loaded", first, there.single())
                assertTrue("in the box", generateSequence(first.parent) { it.parent }.any { it === opener.open })
                assertEquals("its own trailer", (poster.getTag(R.id.lexia_pick) as Pick).trailer, trailer!!.held<String>("current"))
                assertFalse(stage.held<HeroTrailer>("trailer").active)
                // Up again: the showcase takes it back.
                opener.drop()
                stage.enterShowcase()
            }
            pass(700)
            scenario.onActivity { stage.call("startTrailer") }
            pass(600)
            scenario.onActivity { a ->
                val there = views(a.window.decorView).filterIsInstance<WebView>()
                assertSame(first, there.single())
                assertFalse("back behind the page", generateSequence(first.parent) { it.parent }.any { it === opener.held<View?>("card") })
            }
        }
    }

    /** One trailer that ran badly is put away; only two in a row say that the TV cannot. */
    @Test fun oneBadTrailerDoesNotEndThemAll() {
        val w = OpenPoster.Weight()
        assertTrue(w.may(1_000))
        w.told(heavy = true, now = 1_000)
        assertTrue("one bad one", w.may(2_000))
        w.told(heavy = false, now = 3_000)
        w.told(heavy = true, now = 4_000)
        assertTrue("a good one between them", w.may(5_000))
        w.told(heavy = true, now = 6_000)
        assertFalse("two in a row", w.may(7_000))
        assertTrue("tried again another day", w.may(6_000 + 25L * 60 * 60 * 1000))
    }
}
