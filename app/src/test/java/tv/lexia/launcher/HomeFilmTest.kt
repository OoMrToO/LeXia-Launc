package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
import java.time.Duration

/** The film of the day while the home screen's lists come in, one after the other (25 Aralık: it came up, went dark, and came once more). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeFilmTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var home: MainActivity

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        // The trailer add-on knows real films by these numbers, and the screensaver goes on to one with a trailer: on the
        // build machine that was the film already on the screen (26 Aralık).
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        Fx.lite = false
        Prefs(app).run { setupDone = true; heroTrailer = false; weather = false }
        val films = JSONArray((1..6).map { film(it).toJson() })
        val o = JSONObject().put("date", "2026-12-25").put("picks", films)
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val ctl = Robolectric.buildActivity(MainActivity::class.java).create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ctl.start().postCreate(null).resume().visible()
        frames(4)
        ctl.topActivityResumed(true).windowFocusChanged(true)
        home = ctl.get()
        val end = System.currentTimeMillis() + 10_000
        while (title().isEmpty() && System.currentTimeMillis() < end) frames(5)
        frames(150)
        assertTrue(title(), title().startsWith("Film"))
    }

    @After fun tearDown() {
        home.finish()
        frames(5)
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
    }

    // Two hours: a shorter one is "BU AKŞAM İÇİN KISA" from 21:00 on, and the test went red only in the evening (28 Aralık).
    private fun film(n: Int, story: String = "Konu", genre: String = "Dram") = Pick(title = "Film $n", meta = "", overview = story, backdrop = "/s$n.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2026", genres = listOf(genre), runtime = 120, poster = "", id = 940_000 + n)

    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(3); each() }
    private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun title() = (field("titleView").get(home) as? TextView)?.text?.toString().orEmpty()
    private val words get() = field("heroText").get(home) as ViewGroup

    /** The lists are worked out again, with [films]. */
    private fun again(films: List<Pick>) {
        field("allPicks").set(home, films)
        field("genreSig").set(home, "-")
        MainActivity::class.java.getDeclaredMethod("applyGenres").apply { isAccessible = true }.invoke(home)
    }

    @Test fun theFilmOnTheScreenStaysWhenTheListsComeAgain() {
        val was = title()
        val token = field("imageToken").getInt(home)
        again((0..9).map { film(it, "Yeni konu") })
        var least = 1f
        frames(80) {
            assertEquals(was, title())
            assertEquals("the dark over it", 0f, (field("blackout").get(home) as View).alpha, 0f)
            for (i in 0 until words.childCount) words.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let { least = minOf(least, it.alpha * words.alpha) }
        }
        assertEquals("its words", 1f, least, 0f)
        assertEquals("its picture was asked for once more", token, field("imageToken").getInt(home))
        // What is said of it is the new list's.
        assertEquals("Yeni konu", (field("descView").get(home) as TextView).text.toString())
    }

    /** The day's new list comes a moment after yesterday's: the film just come up is not taken away, the new ones come after it. */
    @Test fun aNewDaysListDoesNotTakeAwayTheFilmItOpenedWith() {
        val was = title()
        val token = field("imageToken").getInt(home)
        val root = JSONObject().put("date", "2026-12-26").put("picks", JSONArray((11..16).map { film(it).toJson() }))
        val use = MainActivity::class.java.declaredMethods.single { it.name == "usePicks" }.apply { isAccessible = true }
        Thread { use.invoke(home, root, 780, true) }.start()
        frames(200) { assertEquals(was, title()) }
        // The half-minute's look (evening films, marks) does not take it away either.
        field("genreSig").set(home, "-")
        MainActivity::class.java.getDeclaredMethod("applyGenres").apply { isAccessible = true }.invoke(home)
        frames(20) { assertEquals(was, title()) }
        assertEquals("its picture was asked for once more", token, field("imageToken").getInt(home))
        assertNotEquals("GÜNÜN FİLMİ", (field("tagView").get(home) as TextView).text.toString())
        MainActivity::class.java.getDeclaredMethod("next").apply { isAccessible = true }.invoke(home)
        frames(80)
        assertEquals("GÜNÜN FİLMİ", (field("tagView").get(home) as TextView).text.toString())
        assertTrue(title(), title().removePrefix("Film ").toInt() in 11..16)
    }

    /** Watched, or against what the owner has chosen since: that one does not stay. */
    @Test fun aWatchedOneGoes() {
        val was = title()
        field("skipNow").set(home, setOf((field("picks").get(home) as List<*>).filterIsInstance<Pick>().first { it.title == was }.key))
        again((1..6).map { film(it) })
        frames(80)
        assertNotEquals(was, title())
        assertTrue(title(), title().startsWith("Film"))
    }

    // ---------- The screensaver, and back ----------

    private fun call(name: String, vararg args: Any) = MainActivity::class.java.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(home, *args)
    private val content get() = field("content").get(home) as View
    private val dark get() = (field("blackout").get(home) as View).alpha
    private fun picture() = (field("front").get(home) as? android.widget.ImageView)?.let(Img::bitmapOf)

    /** Every film's picture is at hand, the one on the screen its own. */
    private fun withPictures() {
        val cache = field("backdrops").get(home) as BitmapCache
        // The screensaver has films of its own after the one on the screen.
        field("cinema").set(home, (7..9).map { film(it) })
        val all = (1..9).map { n -> android.graphics.Bitmap.createBitmap(192, 108, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(25 * n, 60, 90)) }.also { cache["/s$n.jpg"] = it } }
        call("showPick")
        frames(130)
        assertTrue("its picture", picture() in all)
    }

    /** The home screen goes away as it is: its words are not taken down and written again on the way (25 Aralık). */
    @Test fun theHomeScreenFadesWholeIntoTheScreensaver() {
        withPictures()
        val was = title()
        val tag = (field("tagView").get(home) as TextView).text.toString()
        call("enterIdle", true)
        assertTrue("the screensaver has its own films", (field("picks").get(home) as List<*>).size > 1 && field("savedPicks").get(home) != null)
        var least = 1f
        frames(100) {
            if (content.alpha < 0.03f) return@frames
            assertEquals(was, title())
            assertEquals(tag, (field("tagView").get(home) as TextView).text.toString())
            for (i in 0 until words.childCount) words.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let { least = minOf(least, it.alpha * words.alpha) }
        }
        assertEquals("its words", 1f, least, 0f)
        assertEquals(0f, content.alpha, 0f)
        call("exitIdle")
        frames(120)
        assertEquals(was, title())
        assertEquals(1f, content.alpha, 0f)
        for (i in 0 until words.childCount) words.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let { assertEquals(1f, it.alpha * words.alpha, 0f) }
    }

    /** Woken with the same picture up: it stays, no dark comes over it. With another film's: the home screen's own comes over it, with no dark either. */
    @Test fun wakingDoesNotGoDark() {
        withPictures()
        val own = picture()
        call("enterIdle", true)
        frames(120)
        assertEquals("the screensaver begins with it", own, picture())
        call("exitIdle")
        frames(100) { assertEquals("dark", 0f, dark, 0f); assertEquals(own, picture()) }

        call("enterIdle", true)
        frames(120)
        call("next")
        frames(120)
        assertNotEquals("another film", own, picture())
        call("exitIdle")
        frames(100) { assertEquals("dark", 0f, dark, 0f) }
        assertEquals("the home screen's film", own, picture())
        // From film to film the cut through the dark is as it was.
        call("next")
        var most = 0f
        frames(60) { most = maxOf(most, dark) }
        assertTrue("$most", most > 0.8f)
    }

    /** 31 Aralık ("Çok kasıyor"): the page's black and its night blue were painted under every film, at every frame. */
    @Test fun whatStandsUnderTheFilmIsNotPainted() {
        withPictures()
        // As a film's picture comes from the internet: nothing shows through it.
        picture()!!.setHasAlpha(false)
        val frame = field("frame").get(home) as Layers
        val stage = field("stage").get(home) as Layers
        assertEquals("from the film's stage up", frame.indexOfChild(stage), frame.painted().first())
        assertEquals("the film alone", stage.indexOfChild(field("front").get(home) as View), stage.painted().first())
        // On its way out it lets the night blue through: that one is there again.
        (field("front").get(home) as View).alpha = 0.5f
        assertEquals("the night blue, and not the black under it", 0, frame.painted().first())
    }

    @Test fun oneOutsideTheNewChoiceGoes() {
        val was = title()
        Prefs(home).genres = setOf("Komedi")
        again((1..6).map { film(it) } + (21..24).map { film(it, genre = "Komedi") })
        frames(80)
        assertNotEquals(was, title())
        assertTrue(title(), title().startsWith("Film"))
    }
}
