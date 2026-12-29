package tv.lexia.launcher

import android.app.Activity
import android.app.Application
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
 * The film's picture behind Keşfet, Kütüphanem, Takvim and Hafta sonu (cila, 25 Aralık): from one film to the next the
 * screen goes dark at no moment, and a new film's name never stands over the last film's picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class BehindTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun film(n: Int, backdrop: String = "/fon$n.png", release: String = "", poster: String = "", provider: String = "") = Pick(title = "Film $n", meta = "", overview = "Bir hikâye.", backdrop = backdrop, reason = "",
        trailer = "", logo = "", imdb = 7.5, year = "2024", genres = listOf("Dram"), runtime = 120, poster = poster, id = 910_000 + n, release = release, provider = provider, added = if (provider.isEmpty()) "" else release)

    /** A white picture on the TV's disk, as if it had been downloaded. */
    private fun onDisk(path: String, size: String = Img.backdropSize(1920)) {
        val url = "https://image.tmdb.org/t/p/$size$path"
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); setHasAlpha(false) }
        val dir = Net.diskCache!!.also { it.mkdirs() }
        // Written whole, then named, as [Net] does: the page may be reading that very picture (29 Aralık: "it did not come").
        val f = File(dir, url.hashCode().toUInt().toString(16) + "_" + url.length)
        val part = File(dir, f.name + ".part")
        part.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(part.renameTo(f))
    }

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Net.diskCache = File(app.cacheDir, "resimler")
        Img.clear()
        Fx.lite = false
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        Net.diskCache?.deleteRecursively()
        Net.diskCache = null
        Img.clear()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    /** How light the middle of the page's [pictures] is on the screen, one drawn over the other (0…255). */
    private fun light(pictures: List<ImageView>): Int {
        val b = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        for (v in pictures) if (v.visibility == View.VISIBLE && v.alpha > 0f && v.drawable != null && v.width > 0) {
            c.saveLayerAlpha(0f, 0f, 32f, 18f, Math.round(v.alpha * 255))
            c.scale(32f / v.width, 18f / v.height)
            v.draw(c)
            c.restore()
        }
        return Color.green(b.getPixel(16, 9))
    }

    /** Frame after frame until [ok] (or ten seconds are over), then a little longer; the darkest one on the way. */
    private fun darkest(pictures: List<ImageView>, more: Long = 1_200, ok: () -> Boolean): Int {
        val end = System.currentTimeMillis() + 10_000
        var least = 255
        fun frame() {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            least = minOf(least, light(pictures))
        }
        while (!ok() && System.currentTimeMillis() < end) { frame(); Thread.sleep(3) }
        assertTrue("it did not come", ok())
        repeat((more / 16).toInt()) { frame() }
        return least
    }

    /**
     * The page goes on to the film called [new], frame by frame in real time, until its name and its picture stand there
     * (or [WAITS] is over): how many frames that name stood over the picture of the last film, [last]: while [pictures]
     * held only that one, or clearly while it still was the one that was seen ([come]: how far the new one is in).
     */
    private fun early(pictures: List<ImageView>, new: String, last: Bitmap?, come: () -> Float, title: () -> View): Int {
        // (Going, with no other yet: gone enough once the name could be read over it.)
        fun there() = pictures.none { it.alpha > 0.65f && Img.bitmapOf(it) === last } || pictures.any { v -> v.alpha > 0f && Img.bitmapOf(v).let { it != null && it !== last } }
        val end = System.currentTimeMillis() + WAITS
        var n = 0
        do {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            // (Asked every frame: some of them count from when they first see the new picture.)
            val share = come()
            if (said(title()) == new && (!there() || lit(title()) > 0.35f && share < 0.35f)) n++
            Thread.sleep(12)
        } while ((said(title()) != new || lit(title()) < 1f || !there()) && System.currentTimeMillis() < end)
        assertEquals("its name", new, said(title()))
        assertTrue("its picture", there())
        return n
    }

    /** How much of [v] is seen, with all that holds it. */
    private fun lit(v: View) = generateSequence(v) { it.parent as? View }.fold(1f) { a, p -> a * p.alpha }

    /** What [v] says on the screen: nothing while it is not seen. */
    private fun said(v: Any?) = (v as TextView).let { if (lit(it) > 0f) it.text.toString() else "" }

    /** How far the picture of [page]'s film is in. */
    private fun come(page: Any) = page.get("behind")!!.get("turn")!!.get("come") as Float

    /** The same for a picture that changes within one view, over [ms]. */
    private fun come(v: ImageView, ms: Long): Float {
        val d = v.drawable
        if (d !is android.graphics.drawable.TransitionDrawable) return 1f
        if (turning !== d) began = System.currentTimeMillis()
        turning = d
        return ((System.currentTimeMillis() - began) / ms.toFloat()).coerceAtMost(1f)
    }
    private var turning: Any? = null
    private var began = 0L

    private fun Any.get(name: String): Any? {
        var c: Class<*>? = javaClass
        while (c != null) {
            c.declaredFields.firstOrNull { it.name == name }?.let { return it.apply { isAccessible = true }.get(this) }
            c = c.superclass
        }
        throw NoSuchFieldException(name)
    }

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    // ---------- Keşfet ----------

    private lateinit var stage: ExploreStage
    @Suppress("UNCHECKED_CAST") private val pictures get() = (stage.get("pictures") as Array<ImageView>).toList()
    private fun name() = (stage.get("title") as TextView).let { if (it.visibility == View.VISIBLE) it.text.toString() else "" }

    /** Keşfet's showcase with film 1 in the rows chosen, its picture on the page. */
    private fun kesfet() {
        onDisk("/fon1.png")
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val frame = FrameLayout(a)
        stage = ExploreStage(a, Ui(a), frame)
        frame.addView(stage.panel, FrameLayout.LayoutParams(-1, 560))
        a.setContentView(frame)
        stage.focusOn(film(1))
        darkest(pictures) { light(pictures) > 250 }
        assertEquals("Film 1", name())
    }

    @Test fun kesfetFromOneFilmToTheNext() {
        kesfet()
        onDisk("/fon2.png")
        val first = pictures.maxBy { it.alpha }.let(Img::bitmapOf)
        stage.focusOn(film(2))
        val least = darkest(pictures) { pictures.any { it.alpha > 0f && Img.bitmapOf(it) !== first } }
        assertTrue("half way as light as before: $least of 255", least >= 250)
        darkest(pictures) { name() == "Film 2" }
        assertEquals("Film 2", name())
        val second = pictures.maxBy { it.alpha }.let(Img::bitmapOf)
        Img.clear()
        stage.focusOn(film(1))
        assertEquals("the last film's picture under the new name, frames", 0, early(pictures, "Film 1", second, { come(stage) }) { stage.get("title") as View })
    }

    @Test fun kesfetAFilmWithoutAPictureDoesNotKeepTheLastOnes() {
        kesfet()
        stage.focusOn(film(3, backdrop = ""))
        darkest(pictures) { name() == "Film 3" }
        assertEquals("the last film's picture under the new name", 0, light(pictures))
    }

    @Test fun kesfetAPictureThatDoesNotComeNeither() {
        kesfet()
        stage.focusOn(film(4))
        darkest(pictures) { name() == "Film 4" }
        assertEquals("the last film's picture under the new name", 0, light(pictures))
    }

    /** The big picture is several megabytes: its small copy stands in, softly, until it is there (as on the home screen). */
    @Test fun kesfetTheSmallPictureFirst() {
        kesfet()
        val first = pictures.maxBy { it.alpha }.let(Img::bitmapOf)
        onDisk("/fon5.png", "w300")
        stage.focusOn(film(5))
        val least = darkest(pictures) { pictures.any { it.alpha > 0f && Img.bitmapOf(it) !== first } }
        assertTrue("$least of 255", least >= 250)
        assertEquals("Film 5", name())
        assertTrue(light(pictures) > 250)
    }

    // ---------- The other pages ----------

    private val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    @Test fun kutuphanem() {
        val a = Robolectric.buildActivity(WatchHistoryActivity::class.java).setup().get()
        val back = listOf(a.get("back") as ImageView)
        val load = WatchHistoryActivity::class.java.getDeclaredMethod("loadBack", Pick::class.java).apply { isAccessible = true }
        onDisk("/fon1.png")
        onDisk("/fon2.png")
        load.invoke(a, film(1))
        darkest(back) { light(back) > 250 }
        val first = Img.bitmapOf(back[0])
        load.invoke(a, film(2))
        val least = darkest(back) { Img.bitmapOf(back[0]) !== first }
        assertTrue("half way as light as before: $least of 255", least >= 250)
        // One without a picture: the last film's goes.
        load.invoke(a, film(3, backdrop = ""))
        darkest(back) { light(back) == 0 }
        // Along the list: the name comes with its picture, and is not kept away by one that does not come.
        val show = WatchHistoryActivity::class.java.getDeclaredMethod("showHero", WatchHistory.Entry::class.java, View::class.java).apply { isAccessible = true }
        fun go(n: Int) = show.invoke(a, WatchHistory.Entry(film(n), 0L, 0L), null)
        fun name() = said(a.get("heroTitle"))
        go(1)
        darkest(back) { light(back) > 250 }
        assertEquals("Film 1", name())
        val last = Img.bitmapOf(back[0])
        Img.clear()
        go(2)
        assertEquals("the last film's picture under the new name, frames", 0, early(back, "Film 2", last, { come(back[0], 500) }) { a.get("heroTitle") as View })
        // One that takes long: the last film's picture goes, the name comes, then the picture.
        val second = Img.bitmapOf(back[0])
        Img.clear()
        (a.get("pictures") as java.util.concurrent.ExecutorService).execute { Thread.sleep(1_500) }
        go(1)
        assertEquals("the last film's picture under the new name, frames", 0, early(back, "Film 1", second, { 1f }) { a.get("heroTitle") as View })
        assertEquals("the last film's picture under the new name", 0, light(back))
        darkest(back) { light(back) > 250 }
        assertTrue(light(back) > 250)
        go(4)
        darkest(back) { light(back) == 0 }
        assertEquals("Film 4", name())
        a.finish()
    }

    @Test fun platformlar() {
        val films = listOf(1, 2, 4).map { film(it, release = today, provider = "Netflix", poster = "/afis.png") }
        onDisk("/fon1.png")
        onDisk("/fon2.png")
        val o = JSONObject().put("date", today)
        for (row in listOf("picks", "platforms", "top10", "cinema", "digital")) o.put(row, JSONArray(films.map { it.toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val a = Robolectric.buildActivity(PlatformMonthActivity::class.java).setup().get()
        val back = listOf(a.backdrop)
        fun name() = said(a.get("heroTitle"))
        darkest(back) { light(back) > 250 && name().startsWith("Film") }
        val cards = views(a.window.decorView).filter { it.isFocusable && it is FrameLayout && it.width == 150 }
        fun go(n: Int) = cards[films.indexOfFirst { it.title == "Film $n" }].requestFocus()
        go(1)
        darkest(back) { light(back) > 250 && name() == "Film 1" }
        val last = Img.bitmapOf(back[0])
        Img.clear()
        go(2)
        assertEquals("the last film's picture under the new name, frames", 0, early(back, "Film 2", last, { come(back[0], 320) }) { a.get("heroTitle") as View })
        // One that takes long: the last film's picture goes, the name comes, then the picture.
        val second = Img.bitmapOf(back[0])
        Img.clear()
        Img.start = { _, job -> Thread { Thread.sleep(3_000); job.run() }.start() }
        go(1)
        assertEquals("the last film's picture under the new name, frames", 0, early(back, "Film 1", second, { 1f }) { a.get("heroTitle") as View })
        Img.start = null
        assertEquals("the last film's picture under the new name", 0, light(back))
        darkest(back) { light(back) > 250 }
        assertTrue(light(back) > 250)
        go(4)
        darkest(back) { light(back) == 0 }
        assertEquals("Film 4", name())
        PickFile.file(app).delete()
        a.finish()
    }

    private fun make(page: Class<*>, name: String, vararg with: Any) = page.declaredClasses.first { it.simpleName == name }
        .declaredConstructors.first { it.parameterCount == with.size }.apply { isAccessible = true }.newInstance(*with)

    private fun show(a: Activity, method: String, item: Any, vararg more: Any) =
        a.javaClass.declaredMethods.first { it.name == method && it.parameterCount == 1 + more.size }.apply { isAccessible = true }.invoke(a, item, *more)

    /** [show] film 1, then film 2, then one whose picture does not come. */
    private fun change(a: Activity, item: (Pick) -> Any, show: (Any) -> Unit, whole: Int) {
        fun title() = (a.get(if (a is CalendarActivity) "headTitle" else "title")) as View
        fun name() = said(title())
        val both = listOf(a.get("backA") as ImageView, a.get("backB") as ImageView)
        onDisk("/fon1.png")
        onDisk("/fon2.png")
        show(item(film(1)))
        darkest(both) { light(both) >= whole - 3 }
        val was = light(both)
        val first = both.maxBy { it.alpha }.let(Img::bitmapOf)
        show(item(film(2)))
        val least = darkest(both) { both.any { it.alpha > 0f && Img.bitmapOf(it) !== first } }
        assertTrue("half way as light as before: $least of $was", least >= was - 5)
        assertTrue("and no lighter after", kotlin.math.abs(light(both) - was) <= 3)
        val second = both.maxBy { it.alpha }.let(Img::bitmapOf)
        show(item(film(4)))
        darkest(both) { light(both) == 0 }
        assertEquals("a picture that does not come does not keep its name away", "Film 4", name())
        // Back to the first one, and on to the second: the name comes with its picture.
        show(item(film(1)))
        darkest(both) { light(both) >= whole - 3 }
        assertEquals("Film 1", name())
        val before = both.maxBy { it.alpha }.let(Img::bitmapOf)
        assertTrue(before !== second)
        Img.clear()
        show(item(film(2)))
        assertEquals("the last film's picture under the new name, frames", 0, early(both, "Film 2", before, { come(a) }, ::title))
    }

    @Test fun takvim() {
        val a = Robolectric.buildActivity(CalendarActivity::class.java).setup().get()
        val c = CalendarActivity::class.java
        change(a, { make(c, "Item", it, "2026-12-26", "Vizyonda", false, "cinema", emptyList<String>()) }, { show(a, "showHead", it) }, 140)
        a.finish()
    }

    /** "Başka film": the next film's picture over the last one's. */
    @Test fun sinemaGecesi() {
        onDisk("/fon1.png")
        onDisk("/fon2.png")
        onDisk("/fon3.png")
        val c = CinemaNightActivity::class.java
        c.declaredFields.first { it.name == "pending" }.apply { isAccessible = true }.set(null, (1..3).map { film(it, poster = "/afis.png") })
        val a = Robolectric.buildActivity(c).setup().get()
        val stage = a.get("stage") as ViewGroup
        val pictures = views(stage).filterIsInstance<ImageView>()
        darkest(pictures) { light(pictures) > 250 }
        val first = pictures.maxBy { it.alpha }.let(Img::bitmapOf)
        val was = (a.get("film") as Pick).title
        c.getDeclaredMethod("showNext", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, false)
        val least = darkest(pictures) { pictures.any { it.alpha > 0f && Img.bitmapOf(it).let { b -> b != null && b !== first } } }
        assertTrue("half way as light as before: $least of 255", least >= 250)
        assertTrue((a.get("film") as Pick).title != was)
        // "Başka film" again: the words come up with the picture.
        val last = pictures.maxBy { it.alpha }.let(Img::bitmapOf)
        Img.clear()
        c.getDeclaredMethod("showNext", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, false)
        assertEquals("the last film's picture under the new name, frames", 0,
            early(listOf(a.get("behind")!!.get("turn")!!).flatMap { t -> listOf(t.get("one"), t.get("two")) }.map { it as ImageView }, (a.get("film") as Pick).title, last, { come(a) }) { a.get("title") as View })
        a.finish()
    }

    /** The home screen, going along a row. */
    @Test fun anaEkranSatirlari() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val frame = FrameLayout(a)
        val stage = FrameLayout(a).also { frame.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        val glow = FrameLayout(a).also { frame.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        val peek = HomePeek(a, Ui(a), stage, glow, frame)
        a.setContentView(frame)
        @Suppress("UNCHECKED_CAST") val backs = (peek.get("backs") as Array<ImageView>).toList()
        fun name() = if ((peek.get("panel") as View).alpha > 0f) said(peek.get("title")) else ""
        onDisk("/fon1.png")
        onDisk("/fon2.png")
        peek.film(film(1), "Sana özel")
        darkest(backs) { light(backs) > 250 }
        val first = backs.maxBy { it.alpha }.let(Img::bitmapOf)
        peek.film(film(2), "Sana özel")
        val least = darkest(backs) { backs.any { it.alpha > 0f && Img.bitmapOf(it) !== first } }
        assertTrue("half way as light as before: $least of 255", least >= 250)
        assertEquals("Film 2", name())
        Img.clear()
        val second = backs.maxBy { it.alpha }.let(Img::bitmapOf)
        peek.film(film(1), "Sana özel")
        assertEquals("the last film's picture under the new name, frames", 0, early(backs, "Film 1", second, { come(peek) }) { peek.get("title") as View })
        // Late, or not coming at all: LeXia's own dark ground, not the last film.
        peek.film(film(4), "Sana özel")
        darkest(backs, more = 1_600) { name() == "Film 4" }
        assertTrue("the last film's picture under the new name", light(backs) < 60)
        // Back at the top: the film of the day shows again.
        peek.hide()
        darkest(backs) { true }
        assertEquals(0, light(backs))
        peek.film(film(1), "Sana özel")
        darkest(backs) { light(backs) > 250 }
    }

    @Test fun arama() {
        val a = Robolectric.buildActivity(SearchActivity::class.java).setup().get()
        val backs = a.backs.map { it!! }
        SearchActivity.backPicture = { u, _, _ -> Bitmap.createBitmap(780, 439, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); setHasAlpha(false) }.takeIf { "/yok" !in u } }
        a.backdrop(film(1))
        darkest(backs) { light(backs) > 185 }
        val was = light(backs)
        val first = backs.maxBy { it.alpha }.let(Img::bitmapOf)
        a.backdrop(film(2))
        val least = darkest(backs) { backs.any { it.alpha > 0f && Img.bitmapOf(it) !== first } }
        assertTrue("half way as light as before: $least of $was", least >= was - 5)
        a.backdrop(film(3, backdrop = "/yok.jpg"))
        darkest(backs) { light(backs) == 0 }
        a.finish()
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun haftaSonu() {
        // The page opens on its first film.
        onDisk("/fon1.png")
        File(app.filesDir, "pick.json").writeText(JSONObject().put("cinema", JSONArray().apply { for (n in listOf(1, 2, 4)) put(film(n, release = today).toJson()) }).toString())
        val a = Robolectric.buildActivity(WeekendActivity::class.java).setup().get()
        val end = System.currentTimeMillis() + 10_000
        while ((a.get("sections") as List<*>).isEmpty() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(5) }
        val section = (a.get("sections") as List<Any>).first { s -> !(s.get("cover") as Boolean) }
        val of = (section.get("items") as List<Any>).associateBy { (it.get("film") as Pick).title }
        change(a, { of.getValue(it.title) }, { show(a, "show", it, false) }, 255)
        // The page turned, and the remote on before its picture was in: the words are seen again.
        Img.clear()
        val text = a.get("text") as View
        show(a, "show", of.getValue("Film 1"), true)
        show(a, "show", of.getValue("Film 2"), false)
        darkest(listOf(a.get("backA") as ImageView, a.get("backB") as ImageView)) { said(a.get("title")) == "Film 2" }
        assertEquals(1f, text.alpha, 0f)
        a.finish()
    }

    private companion object {
        /** No page takes longer to go on to a film whose picture is on the TV. */
        const val WAITS = 5_000L
    }
}
