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
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.LeXiaLogo
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * 25 Aralık ("Logoları da görsellikten sayıyorsun değil mi", "Olmayan yerlere ekliyorsun"): wherever a film's name is
 * written large its own logo stands, sharp, about as strong to the eye as the next film's, and seen: a black one comes
 * out white, a dark red one brighter. Its name in letters when it has none.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class FilmLogosTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = Net.diskCache

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Net.diskCache = File(app.cacheDir, "logolar").apply { mkdirs() }
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        Net.diskCache = disk
        Img.clear()
        File(app.cacheDir, "logolar").deleteRecursively()
        PickFile.file(app).delete()
        Prefs(app).watchlist = emptyList()
        SearchActivity.pool = emptyList()
    }

    // ---------- Seen on the dark page ----------

    /** Letters as bars, clear between them. */
    private fun mark(w: Int, h: Int, colour: Int, clear: Boolean = true): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint().apply { color = colour }
        if (!clear) c.drawColor(colour)
        else for (i in 0 until 12) c.drawRect(w * i / 12f, 0f, w * (i + 0.6f) / 12f, h.toFloat(), p)
        return b
    }

    private fun ink(b: Bitmap): Int = b.getPixel(b.width / 40, b.height / 2)

    @Test fun aBlackLogoComesOutWhite() {
        for (grey in listOf(0, 20, 60)) {
            val seen = LeXiaLogo.lit(mark(780, 200, Color.rgb(grey, grey, grey)))
            assertTrue("$grey: ${Integer.toHexString(ink(seen))}", Color.red(ink(seen)) > 180 && Color.green(ink(seen)) > 180)
            assertEquals("clear between the letters", 0, Color.alpha(seen.getPixel(780 * 8 / 120, 100)))
        }
    }

    @Test fun aDarkRedOneIsBrighterAndStillRed() {
        for (dark in listOf(Color.rgb(140, 8, 16), Color.rgb(20, 70, 190), Color.rgb(20, 80, 70))) {
            val seen = ink(LeXiaLogo.lit(mark(780, 200, dark)))
            val was = FloatArray(3).also { Color.colorToHSV(dark, it) }
            val now = FloatArray(3).also { Color.colorToHSV(seen, it) }
            val turn = abs(was[0] - now[0]).let { minOf(it, 360 - it) }
            assertTrue("hue $turn", turn < 12f)
            assertTrue("$dark: still strong in colour, ${now[1]}", now[1] > was[1] - 0.25f)
            assertTrue("$dark: read on the page, ${Integer.toHexString(seen)}", contrast(seen) >= 3.2)
        }
    }

    private fun contrast(c: Int): Double {
        fun part(x: Int) = (x / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return (0.2126 * part(Color.red(c)) + 0.7152 * part(Color.green(c)) + 0.0722 * part(Color.blue(c)) + 0.05) / (part(22) + 0.05)
    }

    /** White, gold, and the pure red of a poster: read already, so not touched. */
    @Test fun oneThatIsSeenStaysAsItIs() {
        for (c in listOf(Color.WHITE, Color.rgb(212, 175, 55), Color.rgb(240, 0, 0), Color.rgb(235, 30, 36)))
            mark(780, 200, c).let { assertSame(Integer.toHexString(c), it, LeXiaLogo.lit(it)) }
    }

    // ---------- On every page ----------

    private fun day(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    private fun keep(size: String, path: String, b: Bitmap) {
        val url = "https://image.tmdb.org/t/p/$size$path"
        File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Films with logos, each [ratio] times as wide as high (none: 0), on disk at the widths TMDB gives. */
    private fun films(ratio: Float, colour: Int = Color.WHITE): List<Pick> {
        val back = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 50, 40)); setHasAlpha(false) }
        val name = "${(ratio * 10).toInt()}-${Integer.toHexString(colour)}"
        if (ratio > 0) for (w in listOf(300, 500, 780, 1280)) keep("w$w", "/lg$name.png", mark(w, Math.round(w / ratio), colour))
        val list = (1..12).map { n ->
            keep(Img.backdropSize(1920), "/arka$n.png", back)
            Pick(title = "Film Adı $n", meta = "", overview = "Uzak bir gezegende iki aile yıllar sonra yeniden karşı karşıya gelir. Kimse geri adım atmaz.", backdrop = "/arka$n.png",
                reason = "", trailer = "abcdefghijk", logo = if (ratio > 0) "/lg$name.png" else "", imdb = 7.8, year = "2026", genres = listOf("Dram"), runtime = 120,
                poster = "/a$n.jpg", id = 960_000 + n, provider = listOf("Netflix", "Disney Plus")[n % 2], added = day(-2), release = day(n % 3), digital = day(n % 4),
                tagline = "Uzun zamandır beklenen geliyor.")
        }
        val o = JSONObject().put("date", day(0))
        for (row in listOf("picks", "platforms", "top10", "cinema", "digital")) o.put(row, JSONArray(list.map { it.toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        Prefs(app).watchlist = list
        SearchActivity.pool = list
        return list
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun settle(ms: Long) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(3) }
    private fun lit(v: View): Float = generateSequence(v) { it.parent as? View }.fold(1f) { a, p -> a * p.alpha }

    private fun <T : Activity> page(cls: Class<T>, intent: Intent = Intent(app, cls)): T = Robolectric.buildActivity(cls, intent).setup().get().also { settle(1_600) }
    private fun card(a: Activity, ok: (View) -> Boolean = { it is FrameLayout && it.width in 100..700 && it.height > 160 }) {
        fun first() = views(a.window.decorView).firstOrNull { it.isShown && it.isFocusable && ok(it) }
        repeat(20) { if (first() == null) settle(160) }
        (first() ?: error("${a.javaClass.simpleName}: ${views(a.window.decorView).filter { it.isShown && it.isFocusable }.map { "${it.javaClass.simpleName} ${it.width}x${it.height}" }}")).requestFocus()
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

    /** The logos on the screen: pictures clear between their letters, [ratio] times as wide as high. */
    private fun logos(root: View, ratio: Float) = views(root).filterIsInstance<ImageView>().filter { v ->
        val b = Img.bitmapOf(v)
        v.isShown && lit(v) > 0.9f && b != null && b.width >= 300 && abs(b.width.toFloat() / b.height / ratio - 1) < 0.05f && Color.alpha(b.getPixel(b.width * 8 / 120, b.height / 2)) == 0
    }

    private fun letters(root: View) = views(root).filterIsInstance<TextView>().filter { it.isShown && lit(it) > 0.9f && it.text.startsWith("Film Adı") && it.textSize >= 34 }

    /** The logos are read off the main thread: a busy machine takes longer. */
    private fun come(root: View, ratio: Float, least: Int = 1) {
        val end = System.currentTimeMillis() + 10_000
        while (logos(root, ratio).size < least && System.currentTimeMillis() < end) settle(160)
    }

    /** The film's logo and not its name in letters; without a logo its name. */
    private fun both(least: Int = 1, open: (Pick) -> View) {
        val with = open(films(3.5f)[0])
        come(with, 3.5f, least)
        assertTrue("letters: ${letters(with).map { it.text }}", letters(with).isEmpty())
        assertTrue("${logos(with, 3.5f).size} logos", logos(with, 3.5f).size >= least)
        Img.clear()
        val without = open(films(0f)[0])
        assertTrue("no name", letters(without).size >= least)
        assertEquals(emptyList<ImageView>(), logos(without, 3.5f))
    }

    private fun dialog(): View { settle(2_400); return ShadowDialog.getLatestDialog().window!!.decorView }

    @Test fun kutuphanem() = both { page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")).also { a -> card(a) }.window.decorView }
    @Test fun platformlar() = both { page(PlatformMonthActivity::class.java).also { a -> card(a) }.window.decorView }
    @Test fun arama() = both { page(SearchActivity::class.java).also { a -> card(a) { it.getTag(R.id.lexia_pick) != null } }.window.decorView }
    @Test fun afisDuvari() = both { page(PosterWallActivity::class.java).also { a -> card(a) { it.getTag(R.id.lexia_pick) != null } }.window.decorView }
    /** The ticket on it has the name printed, logo or not: it is left out here. */
    @Test fun aksamPlani() = both { p ->
        val a = page(Activity::class.java)
        MovieNight.card(a, Ui(a), MovieNight.Plan(p, System.currentTimeMillis())) {}
        dialog().also { root -> views(root).filterIsInstance<TextView>().first { "BİLET" in it.text }.let { it.parent as View }.visibility = View.GONE }
    }
    @Test fun sezonTamam() = both { p -> val a = page(Activity::class.java); SeasonDone.show(a, p, 2, emptyList(), null) {}; dialog() }
    @Test fun resminiSec() = both { p -> val a = page(Activity::class.java); LookActivity.open(a, p); page(LookActivity::class.java, shadowOf(a).nextStartedActivity).window.decorView }
    @Test fun duello() = both(2) { p -> DuelActivity.pending = films(if (p.logo.isEmpty()) 0f else 3.5f).take(2); page(DuelActivity::class.java).window.decorView.also { r -> views(r).forEach { v -> v.animate().cancel(); if (v.alpha == 0.6f) v.alpha = 1f } } }
    @Test fun duellonunKazanani() = both { p ->
        DuelActivity.pending = films(if (p.logo.isEmpty()) 0f else 3.5f).take(2)
        val a = page(DuelActivity::class.java)
        views(a.window.decorView).first { it.isFocusable && it is FrameLayout }.performClick()
        settle(2_400)
        a.window.decorView
    }
    @Test fun nasildi() = both { p ->
        val a = page(MediaSourcePickerActivity::class.java, Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", p.toJson().toString()))
        MediaSourcePickerActivity::class.java.getDeclaredMethod("showLikedScreen", String::class.java).apply { isAccessible = true }.invoke(a, p.key)
        settle(2_400)
        a.window.decorView
    }

    // ---------- Around it ----------

    /** Under a logo a line of its own height stays clear: it stood on the facts, which letters never did. */
    @Test fun thereIsAirUnderIt() {
        for (open in listOf<(Pick) -> View>(
            { page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")).also { a -> card(a) }.window.decorView },
            { page(CalendarActivity::class.java).also { a -> card(a) }.window.decorView },
            { p -> page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)).also { settle(1_600) }.window.decorView },
            { page(ExploreActivity::class.java).also { settle(1_600) }.window.decorView }
        )) {
            Img.clear()
            val root = open(films(3.5f)[0])
            come(root, 3.5f)
            val logo = logos(root, 3.5f).maxByOrNull { it.width * it.height }!!
            val foot = place(logo).bottom
            val next = views(root).filter { v -> v.isShown && lit(v) > 0.5f && (v is TextView && v.text.isNotBlank()) && place(v).let { it.left < place(logo).right && it.right > place(logo).left && it.top >= foot - 4 } }.minByOrNull { place(it).top }!!
            assertTrue("${root.context.javaClass.simpleName}: ${place(next).top - foot} under it", place(next).top - foot >= 20)
        }
    }

    private fun place(v: View) = android.graphics.Rect().also { r -> IntArray(2).let { at -> v.getLocationInWindow(at); r.set(at[0], at[1], at[0] + v.width, at[1] + v.height) } }

    /** 25 Aralık: a flat logo after a square one, two lines after one, and İzle, the days and the cards themselves moved up. */
    @Test fun nothingMovesFromFilmToFilm() {
        val story = "Uzak bir gezegende iki aile yıllar sonra yeniden karşı karşıya gelir."
        val shapes = listOf(6f, 1.1f, 0f, 3f, 9f, 2f)
        for (r in shapes) films(r)
        val list = shapes.mapIndexed { i, r ->
            Pick(title = if (i == 2) "Yıldızların Altında Bir Yaz Gecesi" else "Film Adı $i", meta = "", overview = if (i % 2 == 0) story else "$story Kimse geri adım atmaz, ta ki kum fırtınası her şeyi değiştirene kadar bekler.",
                backdrop = "/arka${i + 1}.png", reason = "", trailer = "", logo = if (r > 0) "/lg${(r * 10).toInt()}-ffffffff.png" else "", imdb = 7.8, year = "2026",
                genres = listOf("Dram"), runtime = 120, poster = "/a$i.jpg", id = 970_000 + i, provider = "Netflix", added = day(-2), release = day(1), digital = day(1), tagline = "")
        }
        val o = JSONObject().put("date", day(0))
        for (row in listOf("picks", "platforms", "top10", "cinema", "digital")) o.put(row, JSONArray(list.map { it.toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        Prefs(app).watchlist = list
        val moved = ArrayList<String>()
        for ((name, open) in listOf<Pair<String, () -> Activity>>(
            "Kütüphanem" to { page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")) },
            "Takvim" to { page(CalendarActivity::class.java) },
            "Platformlar" to { page(PlatformMonthActivity::class.java) },
            "Hafta sonu" to { page(WeekendActivity::class.java).also { a -> views(a.window.decorView).first { it.contentDescription == "Başla" }.performClick(); settle(1_600) } }
        )) {
            val a = open()
            card(a)
            val root = a.window.decorView
            val rows = generateSequence(root.findFocus()) { it.parent as? View }.last { it is android.widget.ScrollView || it is android.widget.HorizontalScrollView }
            val still = views(root).filter { v -> v.isShown && v.isFocusable && generateSequence(v) { it.parent as? View }.none { it === rows } } + rows
            var was: List<Int>? = null
            val cards = views(rows).filter { it.isShown && it.isFocusable && it is FrameLayout && it.width in 100..700 && it.height > 160 }.take(shapes.size)
            assertTrue("$name: ${cards.size} kart", cards.size >= 4)
            for ((i, one) in cards.withIndex()) {
                one.requestFocus()
                settle(1_600)
                val now = still.map { place(it).top }
                was?.let { w -> now.indices.filter { now[it] != w[it] }.take(3).forEach { moved += "$name, film $i: ${(views(still[it]).filterIsInstance<TextView>().firstOrNull()?.text ?: "kartlar")} ${w[it]} -> ${now[it]}" } }
                was = now
            }
            a.finish()
        }
        assertEquals("", moved.joinToString("\n"))
    }

    /** What stands over the name, in the facts and under them says a thing once. */
    @Test fun nothingIsSaidTwice() {
        val list = films(3.5f)
        for ((name, root) in listOf(
            "Kütüphanem" to page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")).also { a -> card(a) },
            "platformlar" to page(PlatformMonthActivity::class.java).also { a -> card(a) },
            "Hafta sonu" to page(WeekendActivity::class.java).also { a -> views(a.window.decorView).first { it.contentDescription == "Başla" }.performClick(); settle(1_600) }
        )) {
            come(root.window.decorView, 3.5f)
            val logo = logos(root.window.decorView, 3.5f).first()
            val said = views(logo.parent as View).filterIsInstance<TextView>().filter { it.isShown && !it.isFocusable && (it.parent as View).let { p -> !p.isFocusable } }
                .flatMap { it.text.split("·", ",") }.map { it.trim().lowercase(Locale("tr", "TR")) }.filter { it.length > 2 }
            assertEquals("$name: $said", said.distinct(), said)
            val wrong = views(root.window.decorView).filterIsInstance<TextView>().filter { it.isShown && Regex("NETFLİX|DİSNEY") in it.text }
            assertTrue("$name: ${wrong.map { it.text }}", wrong.isEmpty())
        }
        assertTrue(list.isNotEmpty())
    }

    /** The evening's card had the score in its yellow box and once more at the end of the line (25 Aralık). */
    @Test fun theEveningsCardSaysTheScoreOnce() {
        val p = Pick.from(films(3.5f)[0].toJson().put("meta", "Film  ·  2026  ·  Dram  ·  IMDb 7,8"))!!
        val a = page(Activity::class.java)
        MovieNight.card(a, Ui(a), MovieNight.Plan(p, System.currentTimeMillis())) {}
        val words = views(dialog()).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
        assertEquals("$words", 1, words.count { "7,8" in it })
        assertTrue("$words", words.any { "2 sa " in it && "0 dk" !in it && "Dram" in it })
    }

    /** The film page's logo may be in the film's own language: its Turkish name is written under it. */
    @Test fun theTurkishNameIsReadToo() {
        fun open(p: Pick) = page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)).also { settle(1_600) }
        fun rocky(ratio: Float) = Pick.from(films(ratio)[0].toJson().put("original_title", "I Play Rocky"))!!
        fun line(a: Activity) = views(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.isShown && "Orijinal adı" in it.text }?.text?.toString().orEmpty()
        val with = open(rocky(3.5f))
        come(with.window.decorView, 3.5f)
        assertTrue(line(with), line(with).startsWith("Film Adı 1") && line(with).endsWith("I Play Rocky"))
        Img.clear()
        assertTrue(line(open(rocky(0f))).startsWith("Orijinal adı"))
    }

    // ---------- As strong as each other, and sharp ----------

    /** A square, a usual and a long one on the same page: none a thread beside the others, none drawn larger than its picture. */
    private fun even(open: (Pick) -> View) {
        val areas = listOf(1.5f, 3.5f, 9f).map { ratio ->
            Img.clear()
            val root = open(films(ratio)[0])
            come(root, ratio)
            val v = logos(root, ratio).maxByOrNull { it.width * it.height } ?: throw AssertionError("no logo, $ratio: " +
                views(root).filterIsInstance<ImageView>().filter { it.isShown }.map { i -> "${i.width}x${i.height} ${lit(i)} ${Img.bitmapOf(i)?.let { b -> "${b.width}x${b.height}" }}" })
            val b = Img.bitmapOf(v)!!
            val drawn = minOf(v.width - v.paddingLeft - v.paddingRight, Math.round((v.height - v.paddingTop - v.paddingBottom) * ratio))
            assertTrue("$ratio: drawn $drawn from ${b.width}", drawn <= b.width * 1.02f)
            drawn * (drawn / ratio)
        }
        assertTrue("areas ${areas.map { it.toInt() }}", areas.max() / areas.min() <= 2.05f)
    }

    @Test fun kutuphanemEsit() = even { page(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")).also { a -> card(a) }.window.decorView }
    @Test fun haftaSonuEsit() = even { val a = page(WeekendActivity::class.java); views(a.window.decorView).first { it.contentDescription == "Başla" }.performClick(); settle(1_600); a.window.decorView }
    @Test fun takvimEsit() = even { page(CalendarActivity::class.java).also { a -> card(a) }.window.decorView }
    @Test fun filmGirisiEsit() = even { p -> page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString())).window.decorView }
    @Test fun filmSayfasiEsit() = even { p -> page(DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)).also { settle(1_600) }.window.decorView }
    @Test fun kesfetEsit() = even { page(ExploreActivity::class.java).also { settle(1_600) }.window.decorView }
    @Test fun anaEkranEsit() = even { home().window.decorView }
    @Test fun anaEkranSatirlariEsit() = even { val a = home(); card(a) { it.getTag(R.id.lexia_pick) != null }; a.window.decorView }
}
