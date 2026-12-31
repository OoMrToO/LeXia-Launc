package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * Akan sekmeler: another tab's cards flow in from the side the remote went to while the last tab's go on out
 * the other way; at rest everything is exactly where it belongs, and nothing of the last tab is left behind.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TabFlowTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Fx.lite = false
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        Fx.lite = false
        Prefs(app).watchlist = emptyList()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun step(frames: Int = 1) = repeat(frames) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    // ---------- The flow itself ----------

    private lateinit var a: Activity
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView

    /** Two rows of [colour], [tall] high, in a list that can be scrolled. */
    private fun rows(colour: Int, n: Int = 2, tall: Int = 300) = repeat(n) {
        list.addView(View(a).apply { setBackgroundColor(colour); isFocusable = true }, LinearLayout.LayoutParams(1600, tall).apply { bottomMargin = 40 })
    }

    private fun page() {
        a = Robolectric.buildActivity(Activity::class.java).setup().get()
        list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(100, 0, 100, 0); clipChildren = false; clipToPadding = false }
        scroll = ScrollView(a).apply { addView(list, FrameLayout.LayoutParams(-1, -2)) }
        val root = FrameLayout(a)
        root.setBackgroundColor(Color.BLACK)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply { topMargin = 100 })
        a.setContentView(root)
        rows(Color.RED)
        step(2)
    }

    private fun look(): Bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { a.window.decorView.draw(Canvas(it)) }

    /** From where to where [red] (or blue) shows on the line [y], and how strong it is at its strongest. */
    private fun shown(b: Bitmap, red: Boolean, y: Int = 250): Triple<Int, Int, Int> {
        var from = -1
        var to = -1
        var much = 0
        for (x in 0 until 1920 step 4) {
            val c = b.getPixel(x, y)
            val v = if (red) Color.red(c) else Color.blue(c)
            if (v > 12) { if (from < 0) from = x; to = x }
            much = maxOf(much, v)
        }
        return Triple(from, to, much)
    }

    private fun change(way: Int, fill: () -> Unit = { rows(Color.BLUE) }) = TabFlow.turn(list, way) { list.removeAllViews(); fill() }

    @Test fun toTheRightTheCardsComeFromTheRight() {
        page()
        change(1)
        val old = ArrayList<Triple<Int, Int, Int>>()
        val new = ArrayList<Triple<Int, Int, Int>>()
        repeat(40) { step(); look().let { old += shown(it, true); new += shown(it, false) } }
        // The new ones: from the right, only ever nearer, stronger and stronger, then exactly in place.
        val seen = new.filter { it.third > 12 }
        assertTrue("$seen", seen.first().first > 100 + 40)
        for ((p, n) in seen.zipWithNext()) assertTrue("$p -> $n", n.first <= p.first && n.third >= p.third)
        assertEquals(100, new.last().first)
        assertEquals(255, new.last().third)
        // The old ones: on to the left, fainter and fainter, and gone long before the new ones rest.
        val gone = old.indexOfFirst { it.third <= 12 }
        assertTrue("$old", gone in 4..14)
        for ((p, n) in old.take(gone).zipWithNext()) assertTrue("$p -> $n", n.first <= p.first && n.third <= p.third)
        assertTrue("${old[gone - 1]}", old[gone - 1].first < 100 - 20)
        // The screen is never empty between the two.
        assertTrue("$old $new", old.zip(new).all { (o, n) -> maxOf(o.third, n.third) > 90 })
        // In a third of a second it is where it belongs.
        val there = new.indexOfFirst { it.first <= 101 && it.third == 255 }
        assertTrue("$there", there in 14..26)
    }

    @Test fun toTheLeftTheyComeFromTheLeft() {
        page()
        change(-1)
        val new = ArrayList<Triple<Int, Int, Int>>()
        val old = ArrayList<Triple<Int, Int, Int>>()
        repeat(40) { step(); look().let { old += shown(it, true); new += shown(it, false) } }
        val seen = new.filter { it.third > 12 }
        assertTrue("$seen", seen.first().second < 1700 - 40)
        assertEquals(100, new.last().first)
        assertTrue("$old", old.last { it.third > 12 }.first > 100 + 20)
    }

    /** At rest no view is moved, see-through or left behind, and what is taken out has left the window. */
    @Test fun nothingIsLeftBehind() {
        page()
        val old = (0 until list.childCount).map { list.getChildAt(it) }
        change(1)
        // Out of the list at once: the remote cannot go to them, and nothing counts them.
        assertEquals(2, list.childCount)
        for (v in old) { assertTrue(v.isAttachedToWindow); assertEquals(-1, list.indexOfChild(v)) }
        assertFalse(old.any { it in a.window.decorView.getFocusables(View.FOCUS_DOWN) })
        step(40)
        for (v in old) assertFalse(v.isAttachedToWindow)
        for (i in 0 until list.childCount) list.getChildAt(i).let { assertEquals(0f, it.translationX, 0f); assertEquals(1f, it.alpha, 0f) }
        assertEquals(1f, list.alpha, 0f)
    }

    /** One tab after another, quickly: only the last one's cards, at rest. */
    @Test fun quickPresses() {
        page()
        change(1)
        step(6)
        change(1) { rows(Color.GREEN) }
        step(3)
        val passed = (0 until list.childCount).map { list.getChildAt(it) }
        change(-1)
        // What was on its way goes on from where it is: no jump.
        val at = passed[0].translationX
        step()
        assertTrue("$at -> ${passed[0].translationX}", kotlin.math.abs(passed[0].translationX - at) < 60)
        step(50)
        assertEquals(2, list.childCount)
        val b = look()
        assertEquals(Color.BLUE, b.getPixel(900, 250))
        assertEquals(Triple(100, 1696, 255), shown(b, false))
        assertEquals(0, shown(b, true).third)
        for (i in 0 until list.childCount) assertEquals(0f, list.getChildAt(i).translationX, 0f)
        for (v in passed) assertFalse(v.isAttachedToWindow)
    }

    /** A list read in the background comes a moment later: it flows in too, the old one does not wait for it. */
    @Test fun cardsThatComeLater() {
        page()
        change(1) { }
        step(14)
        assertEquals(0, shown(look(), true).third)
        rows(Color.BLUE)
        step(2)
        val seen = ArrayList<Int>()
        repeat(30) { step(); shown(look(), false).let { if (it.third > 12) seen += it.first } }
        assertTrue("$seen", seen.first() > 140)
        assertEquals(100, seen.last())
    }

    /** The list scrolled down, the next tab's short: the old cards leave from where they were seen. */
    @Test fun theOldOnesStayAtTheirHeight() {
        page()
        rows(Color.RED, n = 6)
        step(2)
        scroll.scrollTo(0, 200)
        step(2)
        fun top(b: Bitmap) = (100 until 1080).first { Color.red(b.getPixel(900, it)) > 12 && Color.red(b.getPixel(900, maxOf(it - 20, 100))) <= 12 || it == 1079 }
        val before = top(look())
        change(1) { rows(Color.BLUE, n = 1) }
        step(3)
        assertEquals(0, scroll.scrollY)
        assertTrue("$before -> ${top(look())}", kotlin.math.abs(top(look()) - before) <= 2)
        step(40)
    }

    @Test fun lightModeChangesAtOnce() {
        Fx.lite = true
        page()
        val old = list.getChildAt(0)
        change(1)
        assertFalse(old.isAttachedToWindow)
        step(2)
        assertEquals(Triple(100, 1696, 255), shown(look(), false))
    }

    /** A tab with nothing in it (or whose cards never come): the last one's go, and the next tab flows in as ever. */
    @Test fun aTabWithNothingInIt() {
        page()
        val old = list.getChildAt(0)
        change(1) { }
        step(120)
        assertFalse(old.isAttachedToWindow)
        assertEquals(Triple(-1, -1, 0), shown(look(), true))
        change(-1)
        step(40)
        assertEquals(Triple(100, 1696, 255), shown(look(), false))
    }

    /** What stays on the page (the platforms' own bar) does not move. */
    @Test fun whatStaysDoesNotMove() {
        page()
        val bar = View(a).apply { setBackgroundColor(Color.GREEN) }
        list.addView(bar, 0, LinearLayout.LayoutParams(1600, 60))
        step(2)
        TabFlow.turn(list, 1, keep = 1) { while (list.childCount > 1) list.removeViewAt(1); rows(Color.BLUE) }
        repeat(30) { step(); assertSame(bar, list.getChildAt(0)); assertEquals(0f, bar.translationX, 0f); assertEquals(1f, bar.alpha, 0f) }
        assertEquals(3, list.childCount)
    }

    // ---------- Every page with tabs ----------

    private fun date(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)
    private fun film(name: String, id: Int, kind: String = "movie", provider: String = "") = Pick(
        title = "$name $id", meta = "", overview = "Bir hikâye.", backdrop = "/b$id.jpg", reason = "", trailer = "", logo = "", imdb = 7.5, year = "2025",
        genres = listOf("Dram"), runtime = 120, poster = "/p$id.jpg", kind = kind, id = id, provider = provider,
        added = if (provider.isEmpty()) "" else date(-3), release = date(-30), where = listOfNotNull(provider.ifEmpty { null }), seasons = if (kind == "tv") 2 else 0
    )
    private fun json(l: List<Pick>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun field(o: Any, name: String): Any? = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)

    /**
     * Opens [page], presses the tabs [there] and back [again] in turn: the cards in [holder] (after its first [keep]) come
     * from the right, then from the left, and rest.
     */
    private fun <T : Activity> flows(page: Class<T>, holder: String, keep: Int = 0, there: (T) -> View, again: (T) -> View) {
        val c = Robolectric.buildActivity(page).setup()
        val p = c.get()
        val list = field(p, holder) as ViewGroup
        fun cards() = (keep until list.childCount).map { list.getChildAt(it) }.filter { it.visibility == View.VISIBLE && it.width > 0 }
        fun wait(done: () -> Boolean): Boolean { repeat(300) { step(); if (done()) return true; Thread.sleep(5) }; return false }
        assertTrue("${page.simpleName} opens", wait { cards().isNotEmpty() })
        step(60)
        for ((tab, side) in listOf(there to 1, again to -1)) {
            val old = cards().first()
            val pictures = cards().flatMap { views(it) }.filterIsInstance<ImageView>().onEach { it.setImageDrawable(ColorDrawable(Color.RED)) }
            tab(p).apply { requestFocus() }.performClick()
            assertTrue("${page.simpleName}: the old ones are still seen", old.isAttachedToWindow && list.indexOfChild(old) < 0)
            assertTrue("${page.simpleName}: with their pictures", pictures.isNotEmpty() && pictures.all { it.drawable != null || !it.isAttachedToWindow })
            var far = 0f
            wait { cards().firstOrNull()?.translationX?.also { if (it * side > far * side) far = it } != null && far != 0f }
            assertTrue("${page.simpleName}: from the side $side, not $far", far * side > 20)
            step(60)
            for (v in cards()) { assertEquals("${page.simpleName}: at rest", 0f, v.translationX, 0f); assertEquals(1f, v.alpha, 0f) }
            assertFalse("${page.simpleName}: gone", old.isAttachedToWindow)
        }
        c.pause().stop().destroy()
    }

    private fun tab(a: Activity, tag: String) = views(a.window.decorView).first { it.tag == tag }

    @Test fun kesfet() {
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", json((1..20).map { film("Film", 3000 + it) } + (1..20).map { film("Dizi", 4000 + it, "tv") }))
            .put("top10", json((1..10).map { film("Film", 3000 + it) })).put("top10tv", json((1..10).map { film("Dizi", 4000 + it, "tv") })).toString())
        flows(ExploreActivity::class.java, "grid", there = { tab(it, "tab:tv") }, again = { tab(it, "tab:movie") })
    }

    @Test fun kutuphanem() {
        File(app.filesDir, "pick.json").writeText("{}")
        val store = MediaPlaybackStore(app)
        for (p in (1..6).map { film("Yarım", 100 + it) }) { store.save("tt${p.id}", 40 * 60_000L, 120 * 60_000L); store.saveLast(p.key, "tt${p.id}"); WatchHistory(app).played(p) }
        Prefs(app).watchlist = (1..8).map { film("Liste", 500 + it) }
        flows(WatchHistoryActivity::class.java, "grid", keep = 1,
            there = { tab(it, "tab:left").let { b -> if (field(it, "tab") == "left") tab(it, "tab:recent") else b } },
            again = { tab(it, "tab:list") })
    }

    @Test fun afisDuvari() {
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", json((1..30).map { film("Film", 3000 + it) } + (1..30).map { film("Dizi", 4000 + it, "tv") })).toString())
        flows(PosterWallActivity::class.java, "wall", there = { tab(it, "tab:tv") }, again = { tab(it, "tab:movie") })
    }

    @Test fun platformlar() {
        File(app.filesDir, "pick.json").writeText(JSONObject().put("platforms", json((1..15).map { film("Netflix", 1000 + it, provider = "Netflix") } +
            (1..15).map { film("Disney", 2000 + it, provider = "Disney Plus") })).toString())
        fun chip(p: PlatformMonthActivity, i: Int) = (((field(p, "body") as ViewGroup).getChildAt(1) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(i)
        flows(PlatformMonthActivity::class.java, "body", keep = 2, there = { chip(it, 2) }, again = { chip(it, 1) })
    }
}
