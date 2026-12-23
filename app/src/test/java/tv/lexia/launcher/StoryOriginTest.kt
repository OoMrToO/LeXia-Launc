package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale

/**
 * What to know before starting it (kullanıcı, 23 Aralık: "2 fikride yap"): a cancelled series says so and is not
 * among the finished ones; "Gerçek olaylardan" and "Kitaptan uyarlama" on the page, "Gerçek hikâyeler" in Keşfet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class StoryOriginTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle(times: Int = 20) { for (i in 1..times) { Thread.sleep(40); idle(40) } }
    private fun views(root: View): List<View> =
        listOf(root) + ((root as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun texts(root: View) = views(root).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }

    private fun title(n: Int, kind: String = "tv", canceled: Boolean = false, based: List<String>? = null) = Pick(
        title = "Yapım $n", meta = "", overview = "Uzun bir hikâye. ".repeat(20), backdrop = "/kaynak$n.jpg", reason = "", trailer = "aaaaaaaaaaa",
        logo = "", imdb = 7.0 + n / 100.0, year = "2025", genres = listOf("Dram"), runtime = 50, kind = kind, seasons = if (kind == "tv") 1 else 0,
        id = 780_000 + n, imdbId = "tt78000$n", poster = "/kaynakafis$n.jpg", originalTitle = "Original $n", tagline = "Kısa bir söz.",
        ended = kind == "tv", canceled = canceled, based = based
    )

    private fun <T : Activity> open(page: Class<T>, intent: Intent = Intent(app, page)): Pair<ActivityController<T>, T> {
        val c = Robolectric.buildActivity(page, intent)
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        settle()
        return c to a
    }

    private fun page(p: Pick, full: Boolean = true) = open(DetailActivity::class.java,
        Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", full))

    private fun close(c: ActivityController<*>) { c.get().finish(); c.pause().stop().destroy() }

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() { Net.onlyHosts = null }

    @Test fun aTitleKeepsWhatIsKnownAndDoesNotInventTheRest() {
        val p = Pick.from(title(1, canceled = true, based = listOf("true", "book")).toJson())
        assertTrue(p.canceled && p.ended && !p.whole)
        assertEquals("Gerçek olaylardan   ·   Kitaptan uyarlama", p.origin)
        assertEquals("not known is not the same as neither", null, Pick.from(title(2).toJson()).based)
        assertEquals(emptyList<String>(), Pick.from(title(3, based = emptyList()).toJson()).based)
        assertEquals("", Pick.from(title(3, based = emptyList()).toJson()).origin)
        // An older record, written before this.
        val old = Pick.from(title(4).toJson().apply { remove("canceled"); remove("based") })
        assertTrue(old.whole)
        assertNull(old.based)
        assertEquals(listOf("true"), Pick.from(title(5).toJson().put("based", JSONArray(listOf("true", "çizgi roman", "true")))).based)
    }

    @Test fun tmdbsWordsAreRead() {
        val put = TmdbDiscover::class.java.getDeclaredMethod("putOrigins", Pick::class.java, JSONObject::class.java, JSONObject::class.java).apply { isAccessible = true }
        fun read(p: Pick, answer: JSONObject): Pick = Pick.from(p.toJson().also { put.invoke(TmdbDiscover, p, answer, it) })
        fun words(under: String, vararg names: String) =
            JSONObject().put("keywords", JSONObject().put(under, JSONArray(names.map { JSONObject().put("name", it) })))
        val film = title(6, "movie")
        assertEquals(listOf("true", "book"), read(film, words("keywords", "Based on True Story", "based on novel or book", "war")).based)
        assertEquals(emptyList<String>(), read(film, words("keywords", "based on comic")).based)
        assertNull("no answer about it", read(film, JSONObject()).based)
        val series = Pick.from(title(7).toJson().put("ended", false))
        val stopped = read(series, words("results", "based on true events").put("status", "Canceled"))
        assertEquals(listOf("true"), stopped.based)
        assertTrue(stopped.canceled && stopped.ended && !stopped.whole)
        assertFalse(read(series, words("results").put("status", "Ended")).canceled)
        assertEquals("what the day's list said stands", listOf("book"), read(title(8, "movie", based = listOf("book")), words("keywords", "based on true story")).based)
    }

    @Test fun thePageSaysItBeforeIzleIsPressed() {
        val p = title(9, canceled = true, based = listOf("true", "book"))
        for (full in listOf(true, false)) {
            val (c, a) = page(p, full)
            val words = texts(a.window.decorView)
            val height = a.resources.displayMetrics.heightPixels
            for (said in listOf("İptal edildi", "Gerçek olaylardan   ·   Kitaptan uyarlama")) {
                val t = words.firstOrNull { it.text.toString() == said }
                assertTrue("$said, full=$full: ${words.map { it.text }}", t != null)
                assertEquals("cut: $said", 0, t!!.layout?.let { l -> (0 until l.lineCount).sumOf { l.getEllipsisCount(it) } } ?: 0)
            }
            // The buttons stay on the first screen under everything there is to say.
            val play = DetailActivity::class.java.getDeclaredField("playBtn").apply { isAccessible = true }.get(a) as View
            val at = IntArray(2).also { play.getLocationInWindow(it) }
            if (full) assertTrue("${at[1]} + ${play.height} / $height", at[1] + play.height < height)
            close(c)
        }
    }

    @Test fun nothingIsSaidWhenNothingIsKnown() {
        val (c, a) = page(title(10))
        fun said() = texts(a.window.decorView).map { it.text.toString() }
        assertTrue("${said()}", said().none { it == "İptal edildi" || "olaylardan" in it || "uyarlama" in it })
        // The series' own facts come a little later, with its episodes (none here: that answer is waited for).
        for (i in 1..100) if (said().none { it.startsWith("Bölüm listesi bulunamadı") }) settle(2)
        assertTrue(said().any { it.startsWith("Bölüm listesi bulunamadı") })
        DetailActivity::class.java.getDeclaredField("seriesFacts").apply { isAccessible = true }.set(a, SeriesRhythm.Facts(status = "Canceled"))
        DetailActivity::class.java.getDeclaredMethod("showStoryNotes").apply { isAccessible = true }.invoke(a)
        settle(10)
        assertTrue("${said()}", "İptal edildi" in said())
        close(c)
        val (c2, b) = page(title(11, "movie", canceled = true))
        assertTrue("a film is not cancelled", texts(b.window.decorView).none { it.text.toString() == "İptal edildi" })
        close(c2)
    }

    @Test fun exploreKeepsTheCancelledOutAndHasARowOfTrueStories() {
        fun rows(kind: String, titles: List<Pick>): Map<String, List<String>> {
            val o = JSONObject().put("date", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
            for (name in listOf("picks", "platforms")) o.put(name, JSONArray(titles.map { it.toJson() }))
            o.put("episodes", JSONArray())
            PickFile.file(app).writeText(o.toString())
            PickFile.wrote(app, o)
            val (c, a) = open(ExploreActivity::class.java, Intent(app, ExploreActivity::class.java))
            if (kind == "tv") {
                val tab = views(a.window.decorView).first { v -> v.isClickable && texts(v).any { it.text.toString() == "Diziler" } }
                tab.performClick()
            }
            settle(30)
            // The rows below are built as the remote comes near: all of them now.
            fun field(name: String) = ExploreActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") val later = field("laterRows").get(a) as ArrayDeque<() -> Unit>
            field("building").set(a, true)
            while (later.isNotEmpty()) later.removeFirst()()
            field("building").set(a, false)
            settle(5)
            val grid = ExploreActivity::class.java.getDeclaredField("grid").apply { isAccessible = true }.get(a) as ViewGroup
            val out = LinkedHashMap<String, List<String>>()
            for (i in 0 until grid.childCount - 1) {
                val t = grid.getChildAt(i) as? TextView ?: continue
                out[t.text.toString()] = views(grid.getChildAt(i + 1)).mapNotNull { it.contentDescription?.toString() } +
                    views(grid.getChildAt(i + 1)).filterIsInstance<TextView>().map { it.text.toString() }
            }
            close(c)
            return out
        }
        // Enough of them: a title shows once on the page, in the highest row that has it.
        val series = (20..50).map { title(it, canceled = it % 5 == 0, based = if (it % 2 == 0) listOf("true") else emptyList()) }
        val tv = rows("tv", series)
        val whole = tv.entries.first { "BAŞTAN SONA" in it.key }.value
        fun numbers(words: List<String>) = words.mapNotNull { Regex("Yapım (\\d+)").find(it)?.groupValues?.get(1)?.toInt() }.distinct()
        assertTrue("$whole", numbers(whole).size >= 5 && numbers(whole).none { it % 5 == 0 })
        val truth = tv.entries.first { "GERÇEK HİKÂYELER" in it.key }.value
        assertTrue("$truth", numbers(truth).isNotEmpty() && numbers(truth).all { it % 2 == 0 })
        val films = (60..99).map { title(it, "movie", based = if (it % 2 == 0) listOf("true") else emptyList()) }
        val movie = rows("movie", films)
        val told = movie.entries.first { "GERÇEK HİKÂYELER" in it.key }.value
        assertTrue("$told", numbers(told).isNotEmpty() && numbers(told).all { it % 2 == 0 })
    }
}
