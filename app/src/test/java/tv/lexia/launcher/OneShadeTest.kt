package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * 24 Aralık: every page with a film's picture behind it laid three to six shades over that picture, each
 * painted over the whole screen on every frame. Now one [Shade] a page, and no other still layer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OneShadeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun tearDown() { Net.onlyHosts = null; Prefs(app).watchlist = emptyList() }

    private fun settle(n: Int = 30) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun date(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    private fun film(id: Int, release: Int = -200) = Pick(
        title = "Film $id", meta = "", overview = "Bir hikâye.", backdrop = "/b$id.jpg", reason = "", trailer = "abcdefghij$id", logo = "", imdb = 7.8, year = "2026",
        genres = listOf("Dram"), runtime = 120, poster = "/p$id.jpg", id = id, provider = "Netflix", added = date(-2), release = date(release), where = listOf("Netflix")
    )

    private fun <T : Activity> page(cls: Class<T>, intent: Intent = Intent(app, cls)): T {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val films = JSONArray().apply { for (i in 1..12) put(film(i).toJson()) }
        val soon = JSONArray().apply { for (i in 21..26) put(film(i, release = 5 + i).toJson()) }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", films).put("platforms", films).put("cinema", films).put("soon", soon).toString())
        Prefs(app).watchlist = (1..5).map { film(it) }
        val c = Robolectric.buildActivity(cls, intent)
        c.setup()
        settle()
        return c.get()
    }

    /** Still layers a fifth of the screen or bigger that hold nothing: shades, tints, veils. */
    private fun still(a: Activity): List<View> {
        val screen = a.window.decorView.let { it.width.toLong() * it.height }
        return views(a.window.decorView).filter { v ->
            v.isShown && v.alpha > 0f && v !is ViewGroup && v !is ImageView && v !is TextView &&
                v.width.toLong() * v.height > screen / 5 && (v is Shade || v.background != null)
        }
    }

    private fun one(a: Activity, base: Int = 0) {
        val all = still(a)
        assertEquals("${a.javaClass.simpleName}: ${all.map { "${it.javaClass.simpleName} ${it.width}x${it.height}" }}", 1 + base, all.size)
        assertEquals(1, all.count { it is Shade })
        // The page paints its own ground: the window's black under it is not painted as well.
        assertEquals("${a.javaClass.simpleName}'s window", null, a.window.decorView.background)
        a.finish()
    }

    // The home screen paints its dark ground first (seen until the first picture is in).
    @Test fun home() = one(page(MainActivity::class.java), base = 1)
    @Test fun film() = one(page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", film(3).toJson().toString())))
    @Test fun filmPage() = one(page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", film(3).toJson().toString()).putExtra("full", true)))
    @Test fun explore() = one(page(ExploreActivity::class.java))
    @Test fun library() = one(page(WatchHistoryActivity::class.java))
    @Test fun weekend() = one(page(WeekendActivity::class.java))
    @Test fun calendar() = one(page(CalendarActivity::class.java))
    @Test fun platforms() = one(page(PlatformMonthActivity::class.java))
    @Test fun person() = one(page(PersonActivity::class.java, Intent(app, PersonActivity::class.java).putExtra("name", "Tim Robbins")))
    @Test fun chooseItsPicture() = one(page(LookActivity::class.java, Intent(app, LookActivity::class.java).putExtra("pick", film(3).toJson().toString())))
    @Test fun cinemaNight() {
        val host = Robolectric.buildActivity(Activity::class.java).create().get()
        CinemaNightActivity.open(host, (1..12).map { film(it) })
        one(page(CinemaNightActivity::class.java))
    }

    /** "2. SEZON TAMAM": two shades until 25 Aralık, and none of them knew a bright picture. */
    @Test fun seasonDone() {
        val host = page(Activity::class.java)
        val was = Img.fetch
        Img.fetch = { _, _, _, _ -> android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) } }
        try {
            SeasonDone.show(host, film(3), 2, emptyList(), null) {}
            val root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
            fun layers() = views(root).filter { v -> v !is ViewGroup && v !is ImageView && v !is TextView && v.width.toLong() * v.height > root.width.toLong() * root.height / 5 }
            settle(80)
            assertEquals(layers().map { "${it.javaClass.simpleName} ${it.width}x${it.height}" }.toString(), 1, layers().size)
            val shade = layers().single() as Shade
            assertEquals("behind its words, on a white picture", 1f, shade[Shades.DONE_BRIGHT], 0.01f)
        } finally { Img.fetch = was; Img.clear(); host.finish() }
    }

    /** The time watched read "6" of "6 sa 56 dk", and the chosen button's round end was cut off at the left (25 Aralık). */
    @Test fun seasonDoneIsWhole() {
        val host = page(Activity::class.java)
        SeasonDone.show(host, film(3), 2, (1..8).map { MediaEpisode("e$it", "Bölüm $it", 2, it, runtime = 52) }, {}) {}
        settle(40)
        val root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        val time = views(root).filterIsInstance<TextView>().first { it.text.startsWith("6") }
        assertEquals("6 sa 56 dk", time.text.toString().replace('\u00a0', ' '))
        assertEquals("lines", 1, time.lineCount)
        assertTrue("${time.width} for ${time.layout.getLineWidth(0)}", time.width >= time.layout.getLineWidth(0))
        val go = views(root).first { it.isFocused }
        assertTrue("it grows: ${go.scaleX}", go.scaleX > 1.02f)
        // It grows over its box's edges: no box around it cuts what goes past them.
        val cut = generateSequence(go.parent as? ViewGroup) { it.parent as? ViewGroup }.takeWhile { it.width < root.width }.filter { it.clipChildren || it.clipToPadding && it.paddingLeft > 0 }
        assertEquals(emptyList<String>(), cut.map { it.javaClass.simpleName }.toList())
        val holder = generateSequence(go.parent as? ViewGroup) { it.parent as? ViewGroup }.first { it.width >= root.width }
        assertTrue("the page cuts it", !holder.clipChildren)
        host.finish()
    }

    /** "Nasıldı?" after a film: the same page, the same shade. */
    @Test fun howWasIt() {
        val was = Img.fetch
        Img.fetch = { _, _, _, _ -> android.graphics.Bitmap.createBitmap(64, 36, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) } }
        val a = page(MediaSourcePickerActivity::class.java, Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film(3).toJson().toString()))
        try {
            MediaSourcePickerActivity::class.java.getDeclaredMethod("showLikedScreen", String::class.java).apply { isAccessible = true }.invoke(a, film(3).key)
            settle(80)
            val box = MediaSourcePickerActivity::class.java.getDeclaredField("likedScreen").apply { isAccessible = true }.get(a) as ViewGroup
            val layers = views(box).filter { v -> v !is ViewGroup && v !is ImageView && v !is TextView && v.width.toLong() * v.height > box.width.toLong() * box.height / 5 }
            assertEquals(layers.map { "${it.javaClass.simpleName} ${it.width}x${it.height}" }.toString(), 1, layers.size)
            assertEquals("behind its words, on a white picture", 1f, (layers.single() as Shade)[Shades.DONE_BRIGHT], 0.01f)
        } finally { Img.fetch = was; Img.clear(); a.finish() }
    }

    /** The film page lights the side its words stand on: the opening card's on the right, the page's on the left. */
    @Test fun theFilmPagesShadeFollowsItsWords() {
        val a = page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", film(3).toJson().toString()))
        fun shade() = still(a).first { it is Shade } as Shade
        fun lit(which: Iterable<Int>) = which.map { shade()[it] }.toSet()
        assertEquals(setOf(1f), lit(Shades.FILM_CARD))
        assertEquals(setOf(0f), lit(Shades.FILM_PAGE))
        DetailActivity::class.java.getDeclaredMethod("showDetails").apply { isAccessible = true }.invoke(a)
        settle()
        assertEquals(setOf(0f), lit(Shades.FILM_CARD))
        assertEquals(setOf(1f), lit(Shades.FILM_PAGE))
        DetailActivity::class.java.getDeclaredMethod("backToIntro").apply { isAccessible = true }.invoke(a)
        settle()
        assertEquals(setOf(1f), lit(Shades.FILM_CARD))
        assertEquals(setOf(0f), lit(Shades.FILM_PAGE))
        assertTrue(shade()[Shades.EDGE] == 1f)
        a.finish()
    }
}

/** The film page scrolled down to its rows: the film's picture, blurred and dim, behind them. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class FrostTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun tearDown() { Net.onlyHosts = null; Img.clear() }

    private fun settle(n: Int = 30) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }

    private fun film(id: Int, cast: List<CastMember> = emptyList(), like: List<Pick> = emptyList()) = Pick(
        title = "Film $id", meta = "", overview = "Bir hikâye. ".repeat(20), backdrop = "/b$id.jpg", reason = "", trailer = "", logo = "", imdb = 7.8, year = "2026",
        genres = listOf("Dram"), runtime = 120, poster = "/p$id.jpg", id = id, release = "2026-01-01", cast = cast, similar = like
    )

    private fun page(light: Int = android.graphics.Color.rgb(180, 170, 160)): DetailActivity {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        // A bright scene: where the frost ended, the black under it showed as a line across the screen.
        val scene = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
        scene.eraseColor(light)
        Img.keep("https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/b3.jpg", scene, 1920)
        val p = film(3, (1..12).map { CastMember("Oyuncu $it", "Rol", "") }, (4..14).map { film(it) })
        val c = Robolectric.buildActivity(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true))
        c.setup()
        settle(60)
        return c.get()
    }

    private fun field(a: Any, name: String): Any? = a.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(a)

    /** How light the page is down its right edge (nothing stands there), every 20 pixels. */
    private fun edge(a: Activity): List<Int> {
        val b = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
        a.window.decorView.draw(android.graphics.Canvas(b))
        return (200 until 1080 step 20).map { android.graphics.Color.red(b.getPixel(1910, it)) }
    }

    @Test fun theFrostGoesDownToTheScreensFootWithoutALine() {
        val a = page()
        val scroll = field(a, "scroll") as android.widget.ScrollView
        for (y in intArrayOf(500, 900, 5000)) {
            scroll.scrollTo(0, y)
            settle(4)
            val down = edge(a)
            val jump = down.zipWithNext { p, q -> kotlin.math.abs(p - q) }.max()
            assertTrue("y=${scroll.scrollY}: $down", jump <= 8)
            assertTrue("the film's light is behind the rows: $down", down.first() in 60..130)
        }
        a.finish()
    }

    /** Under the full frost nothing can be seen: the TV does not paint the picture and its shades there either. */
    @Test fun underTheFrostNothingIsPainted() {
        val a = page()
        val scroll = field(a, "scroll") as android.widget.ScrollView
        val back = field(a, "back") as View
        val shade = field(a, "shade") as View
        assertTrue(back.isShown && shade.isShown)
        scroll.scrollTo(0, 900)
        settle(4)
        assertEquals("picture, shade" to false, "picture, shade" to (back.isShown || shade.isShown))
        scroll.scrollTo(0, 200)
        settle(4)
        assertTrue("on the way up they are back", back.isShown && shade.isShown)
        a.finish()
    }

    /** Snow, sky, a white room: the frost stayed so light that the rows' small grey words were hard to read on it. */
    @Test fun theRowsReadOnABrightFilm() {
        val a = page(android.graphics.Color.rgb(248, 248, 248))
        (field(a, "scroll") as android.widget.ScrollView).scrollTo(0, 700)
        settle(4)
        fun light(v: Float) = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        val under = edge(a).max() / 255f
        val words = under + (1 - under) * android.graphics.Color.alpha(C.TEXT3) / 255f
        val contrast = (light(words) + 0.05) / (light(under) + 0.05)
        assertTrue("$contrast over ${under * 255}", contrast >= 3.3)
        assertTrue("the film's light is gone", under * 255 >= 50)
        a.finish()
    }

    /** The strip with the film's name at the top: what goes by under it showed through its words. */
    @Test fun nothingShowsThroughTheStrip() {
        val a = page()
        val scroll = field(a, "scroll") as android.widget.ScrollView
        val strip = field(a, "stuck") as View
        scroll.scrollTo(0, 640)
        settle(4)
        fun drawn() = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888).also { a.window.decorView.draw(android.graphics.Canvas(it)) }
        val with = drawn()
        scroll.visibility = View.INVISIBLE
        val without = drawn()
        assertTrue("${strip.height}", strip.height in 80..140)
        val most = (0 until strip.height - 2 step 2).maxOf { y -> (0 until 1920 step 2).maxOf { x -> kotlin.math.abs(android.graphics.Color.green(with.getPixel(x, y)) - android.graphics.Color.green(without.getPixel(x, y))) } }
        assertTrue("seen through it: $most of 255", most <= 3)
        a.finish()
    }

    /** "Hakkında": the story began far below its heading, half way down the taller list of facts beside it. */
    @Test fun theStoryBeginsUnderItsHeading() {
        val a = page()
        val story = field(a, "aboutStory") as View
        val facts = field(a, "aboutFacts") as View
        assertTrue("${story.height} beside ${facts.height}", facts.height > story.height)
        assertTrue("${story.top} and ${facts.top}", story.top - facts.top in 0..12)
        a.finish()
    }

    /** "Şu an ulaşılamadı", an empty list: the light behind the round sign was cut off square. */
    @Test fun theLightBehindAnEmptyPagesSignFadesOut() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val halo = Ui(a).emptyState(R.drawable.ic_heart, "Boş", "Henüz bir şey yok.").getChildAt(0)
        val g = halo.background
        val w = halo.layoutParams.width
        val h = halo.layoutParams.height
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        g.setBounds(0, 0, w, h)
        g.draw(android.graphics.Canvas(b))
        val rim = (0 until w).maxOf { maxOf(android.graphics.Color.alpha(b.getPixel(it, 0)), android.graphics.Color.alpha(b.getPixel(it, h - 1))) }
        assertTrue("$rim of 255 where it ends", rim <= 3)
        assertTrue(android.graphics.Color.alpha(b.getPixel(w / 2, h / 2)) > 70)
        a.finish()
    }
}
