package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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
import kotlin.math.pow

/**
 * Snow, sky, a white room (25 Aralık): the words over a film's picture are read on the brightest one there is, on every
 * page. Of 315 real pictures 120 left the line over the opening card's name hard to read, 192 the name of Hafta sonu.
 * A dark picture stays as light as it was: only a bright one has the deeper shade behind its words.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class BrightPictureTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = Net.diskCache

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Net.diskCache = File(app.cacheDir, "parlak").apply { mkdirs() }
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        Net.diskCache = disk
        Img.clear()
        File(app.cacheDir, "parlak").deleteRecursively()
        PickFile.file(app).delete()
        Prefs(app).watchlist = emptyList()
    }

    private fun day(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    /** Twelve films, their pictures all one [grey] and on disk. */
    private fun films(grey: Int): List<Pick> {
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(grey, grey, grey)); setHasAlpha(false) }
        val list = (1..12).map { n ->
            val url = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/tek$grey-$n.png"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Pick(title = "Film $n", meta = "", overview = "Uzak bir gezegende iki aile yıllar sonra yeniden karşı karşıya gelir. Kimse geri adım atmaz.", backdrop = "/tek$grey-$n.png",
                reason = "", trailer = "abcdefghijk", logo = "", imdb = 7.8, year = "2026", genres = listOf("Dram"), runtime = 120, poster = "/a$n.jpg", id = 950_000 + n,
                provider = listOf("Netflix", "Disney Plus")[n % 2], added = day(-2), release = day(n % 3), digital = day(n % 4), tagline = "Uzun zamandır beklenen geliyor.")
        }
        val o = JSONObject().put("date", day(0))
        for (row in listOf("picks", "platforms", "top10", "cinema", "digital")) o.put(row, JSONArray(list.map { it.toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        Prefs(app).watchlist = list
        return list
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun settle(ms: Long) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(3) }
    private fun lit(v: View): Float = generateSequence(v) { it.parent as? View }.fold(1f) { a, p -> a * p.alpha }
    private fun light(c: Int): Double {
        fun part(x: Int) = (x / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(Color.red(c)) + 0.7152 * part(Color.green(c)) + 0.0722 * part(Color.blue(c))
    }

    private class Line(val text: String, val x: Int, val y: Int, val big: Boolean, val contrast: Double)

    /** Every line of the page's own words over the picture (none on a card or a button), and how it stands out from what is behind it. */
    private fun lines(root: View, chips: Boolean = false): List<Line> {
        val all = views(root)
        class Place(val t: TextView, val x: Int, val y: Int, val w: Int, val h: Int, val c: Int, val a: Float, val text: String)
        val places = all.filterIsInstance<TextView>().mapNotNull { t ->
            val l = t.layout
            if (!t.isShown || t.text.isNullOrBlank() || l == null || lit(t) < 0.9f || t.background != null || (t.parent as View).isFocusable != chips) return@mapNotNull null
            val at = IntArray(2).also { t.getLocationInWindow(it) }
            val left = (0 until l.lineCount).minOf(l::getLineLeft)
            val right = (0 until l.lineCount).maxOf(l::getLineRight)
            if (at[1] < 0 || at[1] + t.height > 760 || at[0] + left < 0 || at[0] + right > 1920) null
            else Place(t, (at[0] + t.totalPaddingLeft + left).toInt(), at[1] + t.totalPaddingTop, (right - left).toInt(), l.height, t.currentTextColor, lit(t), t.text.toString())
        }
        // The page without its words and logos: what is behind them.
        for (v in all) if (v is TextView) { v.paint.shader = null; v.setShadowLayer(0f, 0f, 0f, 0); v.setTextColor(0) }
        val ground = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        Canvas(ground).apply { scale(0.25f, 0.25f) }.let { root.draw(it) }
        return places.filter { it.w > 0 }.map { p ->
            val alpha = Color.alpha(p.c) / 255f * p.a
            val each = ArrayList<Double>()
            for (y in p.y / 4..minOf(269, (p.y + p.h) / 4)) for (x in p.x / 4..minOf(479, (p.x + p.w) / 4)) {
                val under = ground.getPixel(x, y)
                val over = Fx.blend(under, p.c or (0xFF shl 24), alpha)
                val (hi, lo) = listOf(light(under), light(over)).sortedDescending()
                each.add((hi + 0.05) / (lo + 0.05))
            }
            Line(p.text, p.x, p.y, p.t.textSize >= 36, each.sorted()[each.size / 10])
        }
    }

    /** All of [a]'s words are read; [least]: how many lines there have to be. */
    private fun read(a: Activity, least: Int = 4, root: View = a.window.decorView) {
        val all = lines(root)
        assertTrue("${a.javaClass.simpleName}: only ${all.map { it.text }}", all.size >= least)
        val hard = all.filter { it.contrast < if (it.big) 3.0 else 4.5 }
        assertTrue("${a.javaClass.simpleName}: hard to read: ${hard.map { "${it.text.take(20)} %.1f (${it.x}, ${it.y})".format(it.contrast) }}", hard.isEmpty())
        a.finish()
    }

    private fun <T : Activity> page(cls: Class<T>, intent: Intent = Intent(app, cls)): T = Robolectric.buildActivity(cls, intent).setup().get().also { settle(1_600) }
    private fun card(a: Activity) {
        fun first() = views(a.window.decorView).firstOrNull { it.isShown && it.isFocusable && it is FrameLayout && it.width in 100..700 && it.height > 160 }
        // (The list is read away from the main thread.)
        repeat(20) { if (first() == null) settle(160) }
        first()!!.requestFocus()
        settle(1_600)
    }

    private fun home(): MainActivity {
        val c = Robolectric.buildActivity(MainActivity::class.java)
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        settle(1_200)
        c.windowFocusChanged(true)
        settle(2_400)
        return a
    }

    @Test fun filmGirisi() { val f = films(255)[0]; read(page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", f.toJson().toString()))) }
    @Test fun haftaSonu() { films(255); val a = page(WeekendActivity::class.java); views(a.window.decorView).first { it.contentDescription == "Başla" }.performClick(); settle(1_600); read(a) }
    @Test fun takvim() { films(255); read(page(CalendarActivity::class.java), least = 3) }
    @Test fun platformlar() { films(255); read(page(PlatformMonthActivity::class.java).also(::card)) }
    /** The platforms' own chips: their names and how many films each has. */
    @Test fun platformDugmeleri() {
        films(255)
        val a = page(PlatformMonthActivity::class.java).also(::card)
        val all = lines(a.window.decorView, chips = true).filter { it.y < 200 }
        assertTrue("chips: ${all.map { it.text }}", all.size >= 4)
        assertTrue("hard to read: ${all.filter { it.contrast < 4.5 }.map { "${it.text} %.1f".format(it.contrast) }}", all.all { it.contrast >= 4.5 })
        a.finish()
    }
    @Test fun kutuphanem() { films(255); read(page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")).also(::card)) }
    @Test fun duellonunKazanani() {
        DuelActivity.pending = films(255).take(2)
        val a = page(DuelActivity::class.java)
        views(a.window.decorView).first { it.isFocusable && it is FrameLayout }.performClick()
        settle(2_400)
        read(a)
    }
    @Test fun aksamPlani() {
        val p = films(255)[0]
        val a = page(Activity::class.java)
        MovieNight.card(a, Ui(a), MovieNight.Plan(p, System.currentTimeMillis())) {}
        settle(2_400)
        read(a, root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView)
    }
    @Test fun anaEkran() { films(255); read(home()) }
    @Test fun anaEkranSatirlari() { films(255); val a = home(); views(a.window.decorView).first { it.isFocusable && it.getTag(R.id.lexia_pick) != null }.requestFocus(); settle(2_400); read(a) }

    /** Dark behind the words only: the left of a bright picture, under the page's name, keeps its light. */
    @Test fun aBrightPictureKeepsItsLightOnTheLeft() {
        val white = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        for ((name, parts) in listOf("ana ekran" to Shades.HOME, "Kütüphanem" to Shades.LIBRARY, "Hafta sonu" to Shades.WEEKEND, "platformlar" to Shades.PLATFORMS)) {
            val shade = Shade(app, parts).apply { layout(0, 0, 1920, 1080) }
            // (The home screen at rest: its rows have their own.)
            if (parts === Shades.HOME) shade.hold(Shades.ROW, 0f, 0)
            fun light(need: FloatArray?): Double {
                shade.suit(need, 0)
                val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                Canvas(b).apply { scale(0.25f, 0.25f) }.let { shade.draw(it) }
                return (24..168 step 4).flatMap { x -> (113..167 step 4).map { y -> Color.red(b.getPixel(x, y)) } }.average()
            }
            val share = light(shade.need(white)) / light(null)
            assertTrue("$name: only $share of its light", share > 0.85)
        }
    }

    /** The greeting is gone after a moment, and what was behind it with it: the film of the day has its whole left. */
    @Test fun theGreetingTakesItsShadeWithIt() {
        films(255)
        val a = home()
        val shade = views(a.window.decorView).filterIsInstance<Shade>().single { it.size == Shades.HOME.size }
        fun corner(): Int { val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }; Canvas(b).apply { scale(0.25f, 0.25f) }.let { shade.draw(it) }; return Color.red(b.getPixel(60, 60)) }
        val during = corner()
        settle(12_000)
        assertTrue("$during, then ${corner()}", corner() > during + 40)
        a.finish()
    }

    /** Left and middle of a dark film's picture: as light as before this shade came. */
    @Test fun aDarkPictureStaysAsItWas() {
        for ((cls, was) in listOf(WeekendActivity::class.java to 0, WatchHistoryActivity::class.java to 0)) {
            films(40)
            val a = page(cls)
            card(a)
            val shades = views(a.window.decorView).filterIsInstance<Shade>().single()
            val deep = (0 until shades.size).filter { shades.forBright(it) }
            assertTrue("${cls.simpleName}: no shade for a bright picture", deep.isNotEmpty())
            assertTrue("${cls.simpleName}: over a dark one", deep.all { shades[it] == was.toFloat() })
            a.finish()
        }
    }
}
