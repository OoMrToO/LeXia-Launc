package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/** Up from Keşfet's first row, as with the remote (25 Aralık: the round button at the top took it, and the opened poster slid off its own). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ExploreUpTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var a: ExploreActivity
    private val root get() = a.window.decorView
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(3); each() }
    private fun held(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)

    @Before fun open() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
        val films = JSONArray().apply {
            for (n in 1..8) put(Pick(title = "Film $n", meta = "", overview = "Konu", backdrop = "/s$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.5, year = "2026",
                genres = listOf("Dram"), runtime = 100, poster = "/p$n.jpg", id = 960_000 + n, kind = "tv").toJson())
        }
        // More rows under it, posters and wide ones.
        val more = JSONArray().apply {
            for (n in 1..40) put(Pick(title = "Öteki $n", meta = "", overview = "Konu", backdrop = "/o$n.jpg", reason = "", trailer = "", logo = "", imdb = 8.4, year = "2019",
                genres = listOf(listOf("Dram", "Komedi", "Suç")[n % 3]), runtime = 100, poster = "/q$n.jpg", id = 961_000 + n, kind = "tv", seasons = 1, ended = true, based = listOf("true"), release = if (n % 4 == 0) "2099-05-05" else "2019-05-05").toJson())
        }
        val o = JSONObject().put("picks", more).put("top10tv", films)
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val c = Robolectric.buildActivity(ExploreActivity::class.java, android.content.Intent(app, ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, "tv"))
        c.create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        c.start().postCreate(null).resume().visible()
        frames(4)
        c.topActivityResumed(true).windowFocusChanged(true)
        a = c.get()
        frames(120)
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        Net.onlyHosts = null
    }

    private fun up() {
        if (!root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))) root.findFocus().focusSearch(View.FOCUS_UP)?.requestFocus(View.FOCUS_UP)
        root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
    }

    private fun posters() = views(root).filter { v ->
        v.isFocusable && v.getTag(R.id.lexia_pick) != null && v.isShown && generateSequence(v.parent) { it.parent }.any { it is HorizontalScrollView }
    }

    /** Whichever of the row's posters it stood on. */
    @Test fun upFromTheFirstRowIsTheFilmsButton() {
        val play = held(held(a, "stage")!!, "playBtn") as TextView
        for (n in 0..3) {
            posters()[n].requestFocus()
            frames(60)
            assertTrue("the showcase is small, its buttons away", !play.isShown)
            up()
            frames(2)
            assertEquals("from poster $n", play, root.findFocus())
            frames(60)
            assertTrue(play.isShown && play.isFocused)
            // Once more: the tabs above.
            up()
            frames(20)
            assertTrue("then the bar", root.findFocus() !== play && root.findFocus() !in posters())
        }
    }

    private fun down() {
        if (!root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))) root.findFocus().focusSearch(View.FOCUS_DOWN)?.requestFocus(View.FOCUS_DOWN)
        root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
    }

    /** The words over the row with the remote; empty when it is not in the rows. */
    private fun row(): String {
        val grid = held(a, "grid") as ViewGroup
        val v = generateSequence(root.findFocus()) { it.parent as? View }.firstOrNull { it.parent === grid } ?: return ""
        return (views(grid.getChildAt(grid.indexOfChild(v) - 1)).first { it is TextView } as TextView).text.toString()
    }

    /** kullanıcı, 27 Aralık: "Keşfette kumanda sürekli satırı atlıyor". A high row slid away above the page's showcase was taken for what stands over it. */
    @Test fun upGoesThroughTheSameRowsAsDown() {
        for (wait in listOf(2, 30)) {
            (held(held(a, "stage")!!, "playBtn") as View).requestFocus()
            frames(30)
            val way = ArrayList<String>()
            while (true) {
                down()
                frames(wait)
                if (row() == way.lastOrNull()) break
                way.add(row())
            }
            assertTrue("$way", way.size >= 5 && way.none { it.isEmpty() } && way.distinct() == way)
            for (r in way.dropLast(1).reversed()) {
                up()
                frames(wait)
                assertEquals(r, row())
            }
            up()
            frames(60)
            assertEquals(held(held(a, "stage")!!, "playBtn"), root.findFocus())
        }
    }

    /** The opened poster closes on its own while the page above grows: the two stay on one another. */
    @Test fun theOpenedPosterStaysOnItsOwn() {
        val opener = held(a, "opener") as OpenPoster
        val p = posters()[2]
        p.requestFocus()
        frames(60)
        val scene = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 70, 110)) }
        OpenPoster::class.java.declaredMethods.first { it.name == "openUp" }.apply { isAccessible = true }
            .invoke(opener, p.getTag(R.id.lexia_pick), scene, 0, held(opener, "asked"))
        frames(50)
        val card = opener.open
        assertNotNull(card)
        fun apart(): Int {
            val c = IntArray(2)
            val o = IntArray(2)
            card!!.getLocationInWindow(c)
            (p.parent as View).getLocationInWindow(o)
            return c[1] - o[1]
        }
        val was = apart()
        var most = 0
        up()
        frames(40) { if (card!!.isShown) most = maxOf(most, Math.abs(apart() - was)) }
        assertTrue("the card stood $most points off its poster", most <= 2)
    }
}
