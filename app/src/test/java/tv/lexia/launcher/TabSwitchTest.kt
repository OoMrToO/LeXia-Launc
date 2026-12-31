package tv.lexia.launcher

import android.app.Activity
import android.app.Application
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * 24 Aralık (kullanıcı: "sekmelerde takılma yok değil mi"): OK on a tab built every card of the page
 * at once (100 posters in Keşfet, the whole library in Kütüphanem) and the TV stood still. Now what
 * the screen shows is built at once and the rest as the remote comes near; nothing is lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TabSwitchTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun tearDown() { Net.onlyHosts = null; Prefs(app).watchlist = emptyList() }

    private fun settle(n: Int = 40) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun date(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    private fun film(name: String, id: Int, kind: String = "movie", imdb: Double = 7.0, provider: String = "", release: String = date(-400), seasons: Int = 0) = Pick(
        title = "$name $id", meta = "", overview = "Bir hikâye.", backdrop = "/b$id.jpg", reason = "", trailer = "", logo = "", imdb = imdb, year = release.take(4),
        genres = listOf("Dram"), runtime = 120, poster = "/p$id.jpg", kind = kind, id = id, provider = provider,
        added = if (provider.isEmpty()) "" else date(-3), release = release, where = listOfNotNull(provider.ifEmpty { null }), seasons = seasons, ended = seasons > 0
    )
    private fun arr(l: List<Pick>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
    private fun list(o: JSONObject) = File(app.filesDir, "pick.json").writeText(o.toString())

    private fun <T : Activity> open(cls: Class<T>): Pair<ActivityController<T>, T> {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val c = Robolectric.buildActivity(cls)
        c.setup()
        // On the TV a page in front has its window's focus; the cards still to come wait for it (LaterCards).
        c.windowFocusChanged(true)
        settle(60)
        return c to c.get()
    }

    private fun press(a: Activity, key: Int) {
        val used = a.window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        a.window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        val d = when (key) { KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT; KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; else -> View.FOCUS_DOWN }
        if (!used) a.window.decorView.findFocus()?.focusSearch(d)?.requestFocus(d)
    }

    /** Another page over this one and back. (Robolectric does not know by itself where the remote is.) */
    private fun <T : Activity> awayAndBack(c: ActivityController<T>, meanwhile: () -> Unit = {}) {
        shadowOf(c.get()).setCurrentFocus(c.get().window.decorView.findFocus())
        c.pause()
        settle(5)
        meanwhile()
        c.resume()
        settle(10)
    }

    private fun titles(root: View) = views(root).mapNotNull { (it.getTag(R.id.lexia_pick) as? Pick)?.title }
    private fun chosen(a: Activity): String? {
        var v: View? = a.window.decorView.findFocus()
        while (v != null) { (v.getTag(R.id.lexia_pick) as? Pick)?.let { return it.title }; v = v.parent as? View }
        return null
    }
    private fun field(a: Any, name: String): Any? = a.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(a)
    private fun tab(a: Activity, tag: String) = views(a.window.decorView).first { it.tag == tag }

    // ---------- Kütüphanem ----------

    private fun library(n: Int): List<Pick> {
        val store = MediaPlaybackStore(app)
        val films = (1..n).map { film("Yarım", 100 + it) }
        for (p in films.reversed()) { store.save("tt${p.id}", 40 * 60_000L, 120 * 60_000L); store.saveLast(p.key, "tt${p.id}"); WatchHistory(app).played(p); Thread.sleep(2) }
        Prefs(app).watchlist = (1..n).map { film("Liste", 500 + it) }
        list(JSONObject())
        return films
    }

    @Test fun kutuphanemsTabShowsTheFirstRowsAtOnceAndTheRestOnTheWayDown() {
        library(43)
        val (c, a) = open(WatchHistoryActivity::class.java)
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:list").apply { requestFocus() }.performClick()
        val atOnce = titles(grid).size
        assertTrue("built at the press: $atOnce", atOnce in 8..12)
        settle(2)
        // Quick presses down, one right after the other: never stuck at the end of what is built.
        val first = views(grid).first { it.getTag(R.id.lexia_pick) != null }
        first.requestFocus()
        for (row in 1..7) {
            press(a, KeyEvent.KEYCODE_DPAD_DOWN)
            settle(1)
            assertEquals("row $row", "Liste ${501 + row * 6}", chosen(a))
        }
        settle(60)
        assertEquals((1..43).map { "Liste ${500 + it}" }, titles(grid))
        c.pause().stop().destroy()
    }

    @Test fun backFromAFilmPageTheRemoteIsOnTheSameFilmFarDown() {
        library(43)
        val (c, a) = open(WatchHistoryActivity::class.java)
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:list").apply { requestFocus() }.performClick()
        settle(2)
        views(grid).first { it.getTag(R.id.lexia_pick) != null }.requestFocus()
        repeat(5) { press(a, KeyEvent.KEYCODE_DPAD_DOWN); settle(3) }
        assertEquals("Liste 531", chosen(a))
        awayAndBack(c)
        assertEquals("Liste 531", chosen(a))
        c.pause().stop().destroy()
    }

    // ---------- Platformlarda yeni ----------

    @Test fun aPlatformsTabKeepsTheTabsAndBuildsTheFirstPosters() {
        val shows = (1..30).map { film("Netflix", 1000 + it, provider = "Netflix") } + (1..30).map { film("Disney", 2000 + it, provider = "Disney Plus") }
        list(JSONObject().put("platforms", arr(shows)))
        val (c, a) = open(PlatformMonthActivity::class.java)
        val body = field(a, "body") as ViewGroup
        fun chips() = ((body.getChildAt(1) as HorizontalScrollView).getChildAt(0) as ViewGroup).let { g -> (0 until g.childCount).map { g.getChildAt(it) } }
        val before = chips()
        assertTrue("Tümü and two platforms: ${before.size}", before.size == 3)
        fun posters() = (body.getChildAt(body.childCount - 1) as HorizontalScrollView).getChildAt(0) as ViewGroup
        before[2].requestFocus()
        before[2].performClick()
        assertTrue("built at the press: ${posters().childCount}", posters().childCount in 10..14)
        // The tabs are the same ones (their logos do not blink) and the remote stays on the one pressed.
        assertEquals(before.size, chips().size)
        for (i in before.indices) assertSame(before[i], chips()[i])
        assertSame(before[2], a.window.decorView.findFocus())
        // ▼ goes to the new film's buttons, not to ones taken away.
        settle(6)
        press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("İzle", (a.window.decorView.findFocus() as TextView).text.toString())
        press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        val heroTitle = field(a, "heroTitle") as TextView
        val seen = ArrayList<String>()
        for (i in 0 until 30) {
            assertSame("poster $i", posters().getChildAt(i), a.window.decorView.findFocus())
            seen.add(heroTitle.text.toString())
            press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
            settle(1)
        }
        assertEquals(30, seen.toSet().size)
        assertEquals(30, posters().childCount)
        // ▲ from the last poster goes to the film's buttons too.
        press(a, KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("İzle", (a.window.decorView.findFocus() as TextView).text.toString())
        c.pause().stop().destroy()
    }

    // ---------- Keşfet ----------

    private fun explore(): Pair<ActivityController<ExploreActivity>, ExploreActivity> {
        val movies = (1..40).map { film("Film", 3000 + it, imdb = 8.5 - it * 0.02, release = date(-it)) }
        val series = (1..40).map { film("Dizi", 4000 + it, kind = "tv", imdb = 8.5 - it * 0.02, release = date(-400 - it), seasons = 1 + it % 2) } +
            (1..30).map { film("Yeni", 5000 + it, kind = "tv", imdb = 7.0, release = date(-it)) }
        list(JSONObject().put("picks", arr(movies + series)).put("top10", arr(movies.take(10))).put("top10tv", arr(series.take(10))))
        return open(ExploreActivity::class.java)
    }

    /** Each row of the page: its title and its films, in order. */
    private fun rows(grid: ViewGroup): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        for (i in 1 until grid.childCount) {
            val name = (grid.getChildAt(i - 1) as? TextView)?.text?.toString()?.trimEnd('.') ?: continue
            out[name] = titles(grid.getChildAt(i))
        }
        return out
    }

    @Test fun kesfetsTabBuildsWhatShowsAndTheRestAsTheRemoteComesNear() {
        val (c, a) = explore()
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:tv").apply { requestFocus() }.performClick()
        val atOnce = titles(grid).size
        assertTrue("built at the press: $atOnce", atOnce in 12..24)
        val name = "Yeni başlayan diziler"
        fun row() = grid.getChildAt((0 until grid.childCount).first { (grid.getChildAt(it) as? TextView)?.text?.toString()?.trimEnd('.') == name } + 1)
        assertTrue("what the width shows: ${titles(row()).size}", titles(row()).size in 8..14)
        // Right along a row of 20, one quick press after another: every film in its place, none skipped.
        settle(1)
        views(row()).first { it.isFocusable && it.getTag(R.id.lexia_pick) != null }.requestFocus()
        val along = ArrayList<String>()
        for (i in 0 until 20) { along.add(chosen(a)!!); press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals((1..20).map { "Yeni ${5000 + it}" }, along)
        assertEquals((1..20).map { "Yeni ${5000 + it}" }, titles(row()))
        // Down through every row: they are all there.
        for (i in 1..8) { press(a, KeyEvent.KEYCODE_DPAD_DOWN); settle(1) }
        val all = rows(grid)
        assertTrue("$all", all.keys.containsAll(listOf("Bu haftanın en çok izlenenleri", name, "Sahnelerden seç", "Baştan sona izle: biten diziler")))
        c.pause().stop().destroy()
    }

    /** Nobody touches the remote: what was left out comes by itself, right after. */
    @Test fun kesfetsRestComesByItself() {
        val (c, a) = explore()
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:tv").apply { requestFocus() }.performClick()
        settle(120)
        val all = rows(grid)
        assertEquals("$all", 10, all["Bu haftanın en çok izlenenleri"]?.size)
        assertEquals("$all", 20, all["Yeni başlayan diziler"]?.size)
        assertEquals("$all", 18, all["Baştan sona izle: biten diziler"]?.size)
        // Chosen, the section takes the remote (31 Aralık), and it stays there while the rest comes.
        val has = a.window.decorView.findFocus()
        assertTrue("the remote is in the page: $has", has != null && !(field(a, "topMenu") as TopMenu).holds(has))
        c.pause().stop().destroy()
    }

    @Test fun theTabLeftAtOnceLeavesNothingOnTheNextOne() {
        val (c, a) = explore()
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:tv").apply { requestFocus() }.performClick()
        settle(8)
        tab(a, "tab:movie").apply { requestFocus() }.performClick()
        settle(120)
        val all = titles(grid)
        assertTrue("$all", all.isNotEmpty() && all.none { it.startsWith("Dizi") || it.startsWith("Yeni") })
        c.pause().stop().destroy()
    }

    @Test fun backInKesfetTheRemoteIsOnTheSameFilmFarAlongARow() {
        val (c, a) = explore()
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:tv").apply { requestFocus() }.performClick()
        settle(10)
        fun row() = grid.getChildAt((0 until grid.childCount).first { (grid.getChildAt(it) as? TextView)?.text?.toString()?.trimEnd('.') == "Yeni başlayan diziler" } + 1)
        views(row()).first { it.isFocusable && it.getTag(R.id.lexia_pick) != null }.requestFocus()
        repeat(17) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT); settle(1) }
        assertEquals("Yeni 5018", chosen(a))
        // Something was watched meanwhile: the page draws itself again.
        awayAndBack(c) { MediaPlaybackStore(app).save("tt77", 40 * 60_000L, 120 * 60_000L) }
        assertEquals("Yeni 5018", chosen(a))
        c.pause().stop().destroy()
    }

    @Test fun platformlarTabToo() {
        val names = listOf("Netflix", "Disney Plus", "Amazon Prime Video", "HBO Max", "MUBI")
        val all = names.flatMapIndexed { k, n -> (1..24).map { film(n.take(4), 6000 + k * 100 + it, provider = n, kind = if (it % 2 == 0) "tv" else "movie") } }
        list(JSONObject().put("picks", arr((1..10).map { film("Film", 3000 + it) })).put("platforms", arr(all)))
        val (c, a) = open(ExploreActivity::class.java)
        val grid = field(a, "grid") as ViewGroup
        tab(a, "tab:plat").apply { requestFocus() }.performClick()
        for (i in 1..100) { if (titles(grid).isNotEmpty()) break; Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        val atOnce = titles(grid).size
        assertTrue("built when the list came: $atOnce", atOnce in 10..40)
        views(grid).first { it.isFocusable && it.getTag(R.id.lexia_pick) != null }.requestFocus()
        for (i in 1..12) { press(a, KeyEvent.KEYCODE_DPAD_DOWN); settle(2) }
        assertTrue("${rows(grid).keys}", rows(grid).keys.count { it.endsWith(" yeni") } >= names.size)
        c.pause().stop().destroy()
    }
}
