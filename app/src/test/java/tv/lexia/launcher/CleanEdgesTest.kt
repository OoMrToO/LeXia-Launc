package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Small faults seen on the drawn pages with real films (25 Aralık): lines inside the big "4" of the rows with ranks, the
 * chosen card's light cut as with a knife at the left, a line under Takvim's picture, a line down the picture where a
 * shade ended, one word alone in the last line, stories that broke off in the middle of a word.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CleanEdgesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = Net.diskCache

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Net.diskCache = File(app.cacheDir, "temiz").apply { mkdirs() }
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        Net.diskCache = disk
        Img.clear()
        File(app.cacheDir, "temiz").deleteRecursively()
        PickFile.file(app).delete()
        Prefs(app).watchlist = emptyList()
    }

    private fun day(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)
    private val long = "Oyunculuk sektöründe var olma mücadelesi veren ve fiziksel özellikleri nedeniyle başrol için uygun görülmeyen genç adam, kendi kariyerini şekillendirmek amacıyla kısa sürede bir senaryo yazar. " +
        "Yapımcılar senaryoyu beğenmesine rağmen başrolü ünlü birine vermek ister. O ise parasız kalma pahasına rolü kendisi oynamakta diretir ve her şeyini ortaya koyar."

    private fun films(story: String = long): List<Pick> {
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); setHasAlpha(false) }
        val list = (1..12).map { n ->
            val url = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/ak-$n.png"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Pick(title = "Film $n", meta = "", overview = story, backdrop = "/ak-$n.png", reason = "", trailer = "abcdefghijk", logo = "", imdb = 7.8, year = "2026",
                genres = listOf("Dram"), runtime = 120, poster = "/a$n.jpg", id = 960_000 + n, provider = listOf("Netflix", "Disney Plus")[n % 2], added = day(-2),
                release = day(n % 3), digital = day(n % 4), tagline = "Uzun zamandır beklenen geliyor.")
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
    private fun <T : Activity> page(cls: Class<T>, intent: Intent = Intent(app, cls)): T = Robolectric.buildActivity(cls, intent).setup().get().also { settle(1_600) }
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

    // ---------- The numbers ----------

    /** Dots of [t]'s outline that lie inside the number, away from its edge. */
    private fun inside(t: TextView): Int {
        val pad = 20
        val w = t.width + 2 * pad
        val h = t.height + 2 * pad
        fun drawn(draw: (Canvas) -> Unit): IntArray {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            draw(Canvas(b).apply { translate(pad.toFloat(), pad.toFloat()) })
            return IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        }
        val line = drawn { t.draw(it) }
        val full = drawn { it.drawText(t.text.toString(), t.totalPaddingLeft.toFloat(), t.baseline.toFloat(), Paint(t.paint).apply { style = Paint.Style.FILL; shader = null; color = Color.BLACK }) }
        assertTrue("${t.text}: nothing drawn", line.any { Color.alpha(it) > 100 })
        val r = ceil(t.paint.strokeWidth / 2).toInt() + 3
        var n = 0
        for (y in r until h - r) for (x in r until w - r) {
            if (Color.alpha(line[y * w + x]) < 60 || Color.alpha(full[y * w + x]) < 255) continue
            var deep = true
            var dy = -r
            while (deep && dy <= r) { for (dx in -r..r) if (Color.alpha(full[(y + dy) * w + x + dx]) < 255) { deep = false; break }; dy++ }
            if (deep) n++
        }
        return n
    }

    private fun numbers(a: Activity) {
        val all = views(a.window.decorView).filterIsInstance<TextView>().filter { it.paint.style == Paint.Style.STROKE && it.text.matches(Regex("\\d+")) && it.width > 0 }
        assertTrue("numbers: ${all.map { it.text }}", all.map { it.text.toString() }.containsAll(listOf("1", "2", "3", "4", "5")))
        val bad = all.associate { it.text.toString() to inside(it) }.filter { it.value > 0 }
        assertTrue("${a.javaClass.simpleName}: lines inside the numbers $bad", bad.isEmpty())
        a.finish()
    }
    @Test fun kesfetinSayilari() { films(); numbers(page(ExploreActivity::class.java)) }
    @Test fun anaEkraninSayilari() { films(); numbers(home()) }

    // ---------- The chosen card's light ----------

    /** How far the light round [v] goes to the left and to the right before something cuts it. */
    private fun room(v: View): Pair<Int, Int> {
        fun x(of: View) = IntArray(2).also(of::getLocationInWindow)[0]
        val at = x(v)
        var left = 0
        var right = 1920
        var box = v.parent as? ViewGroup
        while (box != null) {
            val over = box.parent as? ViewGroup
            if (over == null || over.clipChildren) { left = maxOf(left, x(box)); right = minOf(right, x(box) + box.width) }
            if (box.clipToPadding && box.paddingLeft + box.paddingRight > 0) { left = maxOf(left, x(box) + box.paddingLeft); right = minOf(right, x(box) + box.width - box.paddingRight) }
            box = over
        }
        return at - left to right - at - v.width
    }

    private fun light(a: Activity, find: () -> View?) {
        // (The list is read away from the main thread.)
        repeat(20) { if (find() == null) settle(160) }
        val card = find()
        assertTrue("${a.javaClass.simpleName}: no card", card != null && card.requestFocus())
        settle(700)
        val (left, right) = room(card!!)
        assertTrue("${a.javaClass.simpleName}: the light is cut after $left on the left, $right on the right", left >= 60 && right >= 60)
        a.finish()
    }
    private fun firstCard(a: Activity) = views(a.window.decorView).firstOrNull { it.isShown && it.isFocusable && it is FrameLayout && it.width in 100..700 && it.height > 160 }
    private fun film(a: Activity) = views(a.window.decorView).firstOrNull { it.isShown && it.getTag(R.id.lexia_pick) != null && it.isFocusable }
    @Test fun takviminIsigi() { films(); val a = page(CalendarActivity::class.java); light(a) { firstCard(a) } }
    @Test fun kutuphanemdeIsik() { films(); val a = page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")); light(a) { firstCard(a) } }
    @Test fun platformlardaIsik() { films(); val a = page(PlatformMonthActivity::class.java); light(a) { firstCard(a) } }
    @Test fun kesfetteIsik() { films(); val a = page(ExploreActivity::class.java); light(a) { film(a) } }
    @Test fun afisDuvarindaIsik() { films(); val a = page(PosterWallActivity::class.java); light(a) { film(a) } }
    @Test fun aramadaIsik() { SearchActivity.pool = films(); val a = page(SearchActivity::class.java); light(a) { firstCard(a) } }

    // ---------- Shades without a line ----------

    /** Takvim's picture ends above the page's foot: nothing of it is left there, not even of a white one. */
    @Test fun takviminResmiCizgisizBiter() {
        films()
        val a = page(CalendarActivity::class.java)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        a.window.decorView.draw(Canvas(b))
        val end = (1080 * 0.72f).toInt()
        fun row(y: Int) = (8..60).map { Color.green(b.getPixel(it, y)) }.average()
        assertTrue("above ${row(end - 3)}, below ${row(end + 3)}", abs(row(end - 3) - row(end + 3)) <= 3)
        a.finish()
    }

    /** A shade that ends at once instead of softly drew a line through a sky, where its slope changed. */
    @Test fun perdelerIzBirakmaz() {
        val all = mapOf("HOME" to Shades.HOME, "FILM" to Shades.FILM, "LIBRARY" to Shades.LIBRARY, "WEEKEND" to Shades.WEEKEND, "CALENDAR" to Shades.CALENDAR,
            "PLATFORMS" to Shades.PLATFORMS, "EXPLORE" to Shades.EXPLORE, "PERSON" to Shades.PERSON, "NIGHT" to Shades.NIGHT, "TRAILER" to Shades.TRAILER)
        val hard = ArrayList<String>()
        for ((page, parts) in all) parts.forEachIndexed { i, p ->
            fun look(line: FloatArray) {
                // How much of its steepest slope it turns from one dot to the next: all of it at once is a line.
                val steep = (1 until line.size).maxOf { abs(line[it] - line[it - 1]) }
                val turn = (1 until line.size - 1).maxOf { abs(line[it - 1] - 2 * line[it] + line[it + 1]) } / steep
                if (turn > 0.35f) hard.add("$page $i %.2f".format(turn))
            }
            p.across?.let(::look)
            p.down?.let(::look)
            p.whole?.let { w -> look(FloatArray(160) { w[40 * 160 + it] }) }
        }
        assertEquals(emptyList<String>(), hard)
    }

    // ---------- Words ----------

    /** Words in the middle of the screen stand in lines about as long as each other, not one alone under the rest. */
    @Test fun ortadakiSatirlarDengeli() {
        films()
        val a = page(WeekendActivity::class.java)
        val two = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown && it.lineCount > 1 && it.layout != null && it.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK == android.view.Gravity.CENTER_HORIZONTAL }
        assertTrue("no lines in the middle", two.isNotEmpty())
        for (t in two) {
            val wide = (0 until t.lineCount).map { t.layout.getLineWidth(it) }
            assertTrue("${t.text}: $wide", wide.min() > wide.max() * 0.55f)
        }
        a.finish()
    }

    /** One long sentence in a single line: it ends after a whole word. */
    @Test fun kelimeOrtasindanKesilmez() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val t = Ui(a).text("", 22, Color.WHITE)
        val words = long.split(' ')
        for (lines in 1..2) for (width in 300..1100 step 37) {
            t.maxLines = lines
            HomeLook.story(t, long, width)
            val said = t.text.toString()
            if (said.endsWith("…")) {
                val last = said.removeSuffix("…").split(' ')
                assertEquals("$lines × $width: $said", words.take(last.size).last().trimEnd(',', '.'), last.last())
            }
            val rows = android.text.StaticLayout.Builder.obtain(said, 0, said.length, t.paint, width).setIncludePad(false).build().lineCount
            assertTrue("$lines × $width: $rows rows", rows <= lines)
        }
        a.finish()
    }

    /** The film page's story: whole sentences and a word that says there is more; OK opens all of it and closes it again. */
    @Test fun filmSayfasininOykusu() {
        val f = films()[0]
        val a = page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", f.toJson().toString()).putExtra("full", true))
        val t = views(a.window.decorView).filterIsInstance<TextView>().first { it.contentDescription?.startsWith("Hikâye") == true }
        val closed = t.text.toString()
        assertTrue(closed, closed.endsWith("Devamı"))
        val said = closed.removeSuffix("Devamı").trimEnd()
        assertTrue(said, said.endsWith(".") && f.overview.startsWith(said))
        assertTrue("${t.lineCount} lines", t.lineCount <= 3 && t.layout.getEllipsisCount(t.lineCount - 1) == 0)
        t.performClick(); settle(300)
        assertEquals(f.overview, t.text.toString())
        t.performClick(); settle(300)
        assertEquals(closed, t.text.toString())
        a.finish()
    }

    /** One that fits is told whole, with nothing after it. */
    @Test fun kisaOykuOlduguGibi() {
        val f = films("Kısa bir öykü.")[0]
        val a = page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", f.toJson().toString()).putExtra("full", true))
        assertEquals("Kısa bir öykü.", views(a.window.decorView).filterIsInstance<TextView>().first { it.contentDescription?.startsWith("Hikâye") == true }.text.toString())
        a.finish()
    }
}
