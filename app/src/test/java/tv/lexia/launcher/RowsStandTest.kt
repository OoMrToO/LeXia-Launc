package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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

/**
 * Satırlar bütün durur (25 Aralık): going down a page the chosen row stands whole at the list's top, its title with it,
 * the last one too; no row is left cut in half right under the page's words, and at the end nothing glides on into the
 * empty dark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class RowsStandTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle(ms: Long) = repeat((ms / 16).toInt().coerceAtLeast(1)) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun film(n: Int, kind: String = "movie") = Pick(title = "Film $n", meta = "", overview = "Bir hikâye.", backdrop = "/arka$n.jpg", reason = "", trailer = "",
        logo = "", imdb = 7.0 + n % 20 / 10.0, year = "2024", genres = listOf(listOf("Dram", "Aksiyon", "Komedi", "Gerilim", "Macera")[n % 5], "Bilim-Kurgu"),
        runtime = 120, poster = "/afis$n.jpg", kind = kind, id = 900_000 + n)

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Fx.lite = false
        Fx.held = false
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        Prefs(app).watchlist = emptyList()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun wait(a: Activity, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!ok() && System.currentTimeMillis() < end) { idle(50); Thread.sleep(20) }
        assertTrue("the page did not come", ok())
        idle(600)
    }

    private fun key(a: Activity, code: Int, dir: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        if (!a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))) a.window.decorView.findFocus()?.focusSearch(dir)?.requestFocus(dir)
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        idle(1_500)
    }

    private fun top(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1]

    /** The rows of [page], each with where it begins (its title, if it has one) and ends on the screen. */
    private fun rows(page: GlidePage): List<Triple<View, Int, Int>> = views(page).filter { v ->
        v !== page && (v is HorizontalScrollView || v is PosterRow && v.parent !is HorizontalScrollView)
    }.map { r ->
        val box = r.parent as ViewGroup
        var i = box.indexOfChild(r)
        while (i > 0 && box.getChildAt(i - 1).let { (it is TextView || it is LinearLayout && it.orientation == LinearLayout.HORIZONTAL && !it.hasFocusable() && it.getChildAt(0) is TextView) && it.visibility == View.VISIBLE }) i--
        Triple(r, top(box.getChildAt(i)), top(r) + r.height)
    }

    /** ▼ to the last row: each chosen one stands at the same height, whole, and none is cut above it. */
    private fun walk(a: Activity, page: GlidePage) {
        fun chosen() = a.window.decorView.findFocus()?.let { f -> rows(page).firstOrNull { (r, _, _) -> f in views(r) } }
        var guard = 0
        while (chosen() == null && guard++ < 6) key(a, KeyEvent.KEYCODE_DPAD_DOWN, View.FOCUS_DOWN)
        val stood = ArrayList<Int>()
        for (n in 0 until 12) {
            val (row, from, to) = chosen() ?: throw AssertionError("the remote left the rows")
            val edge = top(page)
            assertTrue("row $n is whole: $from..$to in $edge..${edge + page.height}", from >= edge && minOf(to, edge + page.height) - from >= minOf(to - from, 200))
            for ((r, f, t) in rows(page)) if (r !== row)
                assertTrue("row $n chosen, another cut at the top: $f..$t under $edge; chosen $from..$to, page ${page.scrollY} of ${page.getChildAt(0).height} in ${page.height}, all ${rows(page).map { it.second to it.third }}", t <= edge + 2 || f >= edge)
            stood += from - edge
            val was = a.window.decorView.findFocus()
            key(a, KeyEvent.KEYCODE_DPAD_DOWN, View.FOCUS_DOWN)
            if (a.window.decorView.findFocus() === was) {
                // The end: nothing moves on.
                assertEquals(from, chosen()!!.second)
                assertTrue("$n rows", n >= 2)
                // The rows after the first all stood at one height (a low last one has the row above it whole over it).
                val same = stood.drop(1).let { if (it.size > 1) it.dropLast(1) else it }
                assertTrue("$stood", same.max() - same.min() <= 2)
                return
            }
        }
    }

    private fun list(films: List<Pick>) = File(app.filesDir, "pick.json").writeText(JSONObject()
        .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } })
        .put("top10", JSONArray().apply { films.take(8).forEach { put(it.toJson()) } })
        .put("cinema", JSONArray().apply { films.drop(8).take(8).forEach { put(it.toJson()) } }).toString())

    @Test fun kesfet() {
        list((1..40).map { film(it) })
        val c = Robolectric.buildActivity(ExploreActivity::class.java).setup()
        val a = c.get()
        val page = views(a.window.decorView).filterIsInstance<GlidePage>().first()
        wait(a) { rows(page).size >= 2 }
        walk(a, page)
        a.finish()
        c.pause().stop().destroy()
    }

    @Test fun kutuphanem() {
        Prefs(app).watchlist = (1..18).map { film(it) }
        val c = Robolectric.buildActivity(WatchHistoryActivity::class.java, Intent().putExtra("tab", "list")).setup()
        val a = c.get()
        val page = views(a.window.decorView).filterIsInstance<GlidePage>().first()
        wait(a) { rows(page).size >= 2 }
        walk(a, page)
        a.finish()
        c.pause().stop().destroy()
    }

    /** A tall head first, and a button under the last row: every one of them comes into sight whole. */
    @Test fun aHeadAboveAndAButtonBelow() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        fun button() = View(a).apply { isFocusable = true }
        val list = ui.vbox()
        val head = button()
        list.addView(android.widget.FrameLayout(a).apply { addView(head, android.widget.FrameLayout.LayoutParams(500, 90, android.view.Gravity.BOTTOM)) }, LinearLayout.LayoutParams(-1, 700))
        val cards = ArrayList<View>()
        repeat(3) { n ->
            // The second one in a box of its own, as pages make them.
            val box = if (n == 1) ui.vbox().also { list.addView(it, LinearLayout.LayoutParams(-1, -2)) } else list
            box.addView(TextView(a).apply { text = "SATIR $n" }, LinearLayout.LayoutParams(-2, 40))
            val line = ui.hbox()
            repeat(3) { line.addView(button().also { b -> if (it == 0) cards += b }, LinearLayout.LayoutParams(200, 400)) }
            box.addView(GlideRow(a).apply { addView(line) }, LinearLayout.LayoutParams(-1, -2))
        }
        val last = button()
        list.addView(last, LinearLayout.LayoutParams(300, 90).apply { topMargin = 700; bottomMargin = 40 })
        val page = RowPage(a, 50).apply { addView(list) }
        a.setContentView(page)
        idle(100)
        fun seen(v: View) = top(v) >= top(page) && top(v) + v.height <= top(page) + page.height
        head.requestFocus(); idle(600)
        assertEquals(0, page.scrollY)
        // As far as the first row is whole, no further: the head stays in sight.
        cards[0].requestFocus(); idle(600)
        assertEquals(700 + 440 - page.height, page.scrollY)
        cards[1].requestFocus(); idle(600)
        assertEquals(700 + 440 - 50, page.scrollY)
        cards[2].requestFocus(); idle(600)
        assertEquals(700 + 2 * 440 - 50, page.scrollY)
        last.requestFocus(); idle(600)
        assertTrue("the button under them", seen(last))
        cards[1].requestFocus(); idle(600)
        assertEquals(700 + 440 - 50, page.scrollY)
        // The row above it grows later (its titles came from the internet): it stays where it stood, none cut over it.
        (cards[0].parent as View).run { minimumHeight = 424; requestLayout() }; idle(600)
        assertEquals(700 + 464 - 50, page.scrollY)
    }
}
