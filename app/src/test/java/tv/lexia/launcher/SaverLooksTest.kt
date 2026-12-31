package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.pow

/** The screensaver's words and logos (24 Aralık: "koruyucu ekran … daha iyi yapabilirsen okeyim"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SaverLooksTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = Net.diskCache
    private val fetch = Img.fetch
    /** Every picture asked for, in order. */
    private val asked = Collections.synchronizedList(ArrayList<String>())

    @Before fun ready() {
        Net.diskCache = File(app.cacheDir, "saver").apply { mkdirs() }
        StreailerTrailers.fetch = { null }
        // A picture that is not on the disk does not come: TMDB has none of them.
        Net.together = Net.Together { addInterceptor { c ->
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(404).message("").body("".toResponseBody()).build()
        } }
        SaverScenes.forget()
        val p = Prefs(app)
        p.saverStyle = "stills"
        p.saverContent = "cinema"
        p.saverSec = SEC
        // A frame every 16 ms, as on a TV.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun restore() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Img.fetch = fetch
        Img.clear()
        PageSaver.films = emptyList()
        Net.onlyHosts = null
        Net.together = Net.Together()
        SaverScenes.forget()
        Net.diskCache = disk
        File(app.cacheDir, "saver").deleteRecursively()
    }

    /** A white logo [ratio] times as wide as it is high, on disk at every size TMDB has. */
    private fun logo(ratio: Float): String {
        val path = "/logo$ratio.png"
        for ((size, w) in listOf("w300" to 300, "w500" to 500, "w780" to 780, "w1280" to 1280)) {
            val png = ByteArrayOutputStream()
            Bitmap.createBitmap(w, (w / ratio).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, png)
            val url = "https://image.tmdb.org/t/p/$size$path"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).writeBytes(png.toByteArray())
        }
        return path
    }

    private fun film(logo: String, title: String = "Kış Uykusu", backdrop: String = "", id: Int = 2_000_000_100, trailer: String = "",
                     looks: List<Looks.Look> = emptyList()) = Pick(
        title = title, meta = "", overview = "", backdrop = backdrop, reason = "", trailer = trailer, logo = logo,
        imdb = 8.0, year = "2014-06-13", genres = listOf("Dram"), runtime = 196, id = id, tagline = "Kar yağar, herkes susar.", looks = looks
    )

    private val names = listOf("Birinci Film", "İkinci Film", "Üçüncü Film", "Dördüncü Film")
    private fun films(n: Int = 3, logo: String = "") = (0 until n).map { film(logo, names[it], "/sahne$it.jpg", 2_000_000_100 + it) }

    /** Its picture is one colour, so it is known on the screen: [grey] of 255. */
    private fun scene(grey: Int) = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(grey, grey, grey)) }

    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (done()) return true
            Thread.sleep(5)
        }
        return false
    }

    /** [ratio]'s logo in [view], as it is drawn. */
    private fun drawn(view: FrameLayout, ratio: Float): RectF {
        val logo = view.javaClass.getDeclaredField("logo").apply { isAccessible = true }.get(view) as ImageView
        assertTrue("$ratio: its logo", until(8_000) { logo.visibility == View.VISIBLE && logo.drawable != null && logo.width > 1 })
        return RectF(logo.drawable.bounds).also { logo.imageMatrix.mapRect(it) }
    }

    /** On "Sıradaki" and over the trailer: a long thin logo is no thread beside a square one, and none is smaller than it was. */
    @Test fun everyLogoIsAsStrongAsTheNext() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        fun check(name: String, wide: Float, tall: Float, up: (Ui, Pick) -> FrameLayout) {
            val ui = Ui(a)
            val areas = listOf(1f, 2f, 3.7f, 6f, 9f).mapNotNull { ratio ->
                val d = drawn(up(ui, film(logo(ratio))).also { a.setContentView(it) }, ratio)
                val old = minOf(ui.uf(1) * wide, ui.uf(1) * tall * ratio)
                assertTrue("$name $ratio: ${d.width()}×${d.height()}, was $old wide", d.width() >= old - 2f)
                (d.width() * d.height()).takeIf { ratio in 2f..6f }
            }
            assertTrue("$name: $areas", areas.min() > areas.max() * 0.65f)
        }
        // (620 wide, of a file of 500.)
        check("Sıradaki", 500f, 170f) { ui, p -> SaverNextCard(a, ui).also { it.show(p, false) } }
        check("over the trailer", 230f, 46f) { ui, p -> SaverNowTag(a, ui).also { it.prepare(p); it.up(0) } }
    }

    // ---------- The picture and its words (kullanıcı, 24 Aralık) ----------

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    /** How much of [v] is seen, through everything around it. */
    private fun seen(v: View): Float {
        var a = 1f
        var x: View? = v
        while (x != null) { if (x.visibility != View.VISIBLE) return 0f; a *= x.alpha; x = x.parent as? View }
        return a
    }

    private fun words(root: View) = views(root).filterIsInstance<TextView>().filter { it.text.isNotBlank() && seen(it) > 0.02f }
    private fun said(root: View) = words(root).map { it.text.toString() }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** The full-screen pictures on the screen, the one in front last: how much each is seen, and its grey. */
    private fun shown(root: View): List<Pair<Float, Int>> = views(root).filterIsInstance<ImageView>()
        .filter { it.width >= root.width && seen(it) > 0.02f }.mapNotNull { v -> Img.bitmapOf(v)?.let { seen(v) to Color.red(it.getPixel(960, 540)) } }

    /** The trailer asked for now. */
    private fun HeroTrailer.now() = HeroTrailer::class.java.getDeclaredField("current").apply { isAccessible = true }.get(this) as String

    /** The page the screensaver of [over] is. */
    private var page: Activity? = null

    /** The screensaver over a page, its pictures handed out by [give] (null: that one does not come). */
    private fun over(films: List<Pick>, give: (Int) -> Bitmap?, test: (View) -> Unit) {
        PageSaver.films = films
        Img.fetch = { url, _, _, _ ->
            asked += url
            Regex("/sahne(\\d+)\\.jpg").find(url)?.let { give(it.groupValues[1].toInt()) }
        }
        val c = Robolectric.buildActivity(SaverActivity::class.java).setup()
        page = c.get()
        try { test(c.get().window.decorView) } finally { c.get().finish(); c.pause().stop().destroy() }
    }

    @Test fun theWordsComeWithTheirPicture() {
        val late = CountDownLatch(1)
        over(films(), { i -> if (i == 1) late.await(20, TimeUnit.SECONDS); scene(40 + 40 * i) }) { root ->
            assertTrue("${said(root)}", until(4_000) { names[0] in said(root) && shown(root).any { it.second == 40 } })
            // The second film's turn, its picture still on the way: nothing of it is written over the first one's.
            pass(SEC * 1000L + 1_500)
            assertFalse("${said(root)} over ${shown(root)}", names[1] in said(root))
            late.countDown()
            assertTrue("${said(root)} over ${shown(root)}", until(6_000) { names[1] in said(root) })
            assertEquals(80, shown(root).last().second)
            assertFalse(names[0] in said(root))
        }
    }

    @Test fun theNextPictureIsReadBeforeItsTurn() = over(films(), { scene(40 + 40 * it) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        assertTrue("$asked", until(3_000) { asked.any { "sahne1" in it } })
        // Its turn: there at once.
        pass(SEC * 1000L)
        pass(700)
        assertTrue("${said(root)} over ${shown(root)}", names[1] in said(root) || shown(root).any { it.second == 80 })
    }

    @Test fun aPictureThatDoesNotComeIsPassedOver() = over(films(), { if (it == 1) null else scene(40 + 40 * it) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        val seen = HashSet<String>()
        val end = SEC * 1000L + 4_000
        var t = 0L
        while (t < end) { pass(100); Thread.sleep(4); t += 100; seen += said(root) }
        assertFalse("$seen", names[1] in seen)
        assertTrue("$seen", names[2] in seen)
    }

    @Test fun withNoneComingTheLastOneStaysWithItsWords() = over(films(4), { if (it == 0) scene(40) else null }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        var t = 0L
        var gone = 0L
        while (t < 60_000L) { pass(200); Thread.sleep(2); t += 200; if (names[0] !in said(root)) gone += 200 }
        assertEquals(40, shown(root).last().second)
        assertTrue("its words were away $gone ms", gone < 9_000)
        // The others are not asked for again and again.
        assertTrue("$asked", asked.count { "sahne2" in it } <= 4)
    }

    /** Only the pictures' own server may be down: the trailers play on all the same, as they did before. */
    @Test fun aTrailerPlaysThoughNoPictureComes() {
        Prefs(app).saverStyle = "trailers"
        val films = (0..3).map { film("", names[it], "/sahne$it.jpg", 2_000_000_100 + it, "AAAAAAAAAA$it") }
        over(films, { null }) { root ->
            val hero = SaverActivity::class.java.getDeclaredField("trailer").apply { isAccessible = true }.get(page) as HeroTrailer
            assertTrue("${said(root)}", until(8_000) { hero.now() in films.map { it.trailer } })
        }
    }

    /** Kullanıcı, 28 Aralık: "bir süre sonra sadece posterler dönmeye başlıyor" (after half an hour): they go on, at the chosen quality. */
    @Test fun trailersGoOnAsLongAsTheScreensaver() {
        Prefs(app).apply { saverStyle = "trailers"; trailerRes = 1440 }
        val films = (0..3).map { film("", names[it], "/sahne$it.jpg", 2_000_000_100 + it, "AAAAAAAAAA$it") }
        over(films, { scene(60) }) { root ->
            val hero = SaverActivity::class.java.getDeclaredField("trailer").apply { isAccessible = true }.get(page) as HeroTrailer
            assertTrue("${said(root)}", until(8_000) { hero.now() in films.map { it.trailer } })
            assertEquals(1440, hero.height)
            // Five hours on, whatever is playing goes and the next film's turn comes.
            org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofHours(5))
            val now = SaverActivity::class.java.getDeclaredMethod("trailersNow").apply { isAccessible = true }
            assertEquals(true, now.invoke(page))
        }
    }

    /** The cinema's colour is on a picture from its first moment: it jumped as the picture was handed from one layer to the next. */
    @Test fun aPictureKeepsItsColour() = over(films(), { scene(40 + 40 * it) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        var t = 0L
        while (t < SEC * 1000L + 3_000) {
            pass(50); Thread.sleep(2); t += 50
            for (v in views(root).filterIsInstance<ImageView>()) if (v.width >= root.width && seen(v) > 0.02f && Img.bitmapOf(v) != null)
                assertEquals("at $t ms", Fx.grading, v.colorFilter)
        }
    }

    // ---------- Its look ----------

    private fun light(c: Int): Double {
        fun part(v: Int): Double { val x = v / 255.0; return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(Color.red(c)) + 0.7152 * part(Color.green(c)) + 0.0722 * part(Color.blue(c))
    }

    /** The screen as it is, without the words themselves: what stands behind each of them, and how well they read over it. */
    private fun contrasts(root: View): Map<String, Double> {
        val texts = words(root).filter { seen(it) > 0.9f }
        val places = texts.map { t -> IntArray(2).also { t.getLocationInWindow(it) }.let { Rect(it[0], it[1], it[0] + t.width, it[1] + t.height) } }
        val old = texts.map { it.alpha }
        texts.forEach { it.alpha = 0f }
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        texts.forEachIndexed { i, t -> t.alpha = old[i] }
        return texts.indices.associate { i ->
            val r = places[i].apply { intersect(0, 0, b.width, b.height) }
            val behind = (r.left until r.right step 8).flatMap { x -> (r.top until r.bottom step 6).map { y -> light(b.getPixel(x, y)) } }.sorted()
            texts[i].text.toString() to (light(texts[i].currentTextColor) + 0.05) / (behind[behind.size * 9 / 10] + 0.05)
        }
    }

    private fun readsOverSnow(root: View) {
        val c = contrasts(root)
        assertTrue("$c", c.size >= 4)
        assertTrue("$c", c.values.min() >= 4.5)
    }

    @Test fun theWordsAreReadOverSnow() = over(films(1), { scene(250) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        pass(3_000)
        readsOverSnow(root)
    }

    /** Nothing is burnt into the screen in a long night: the words and the clock never stay at one place. */
    @Test fun theWordsAndTheClockMoveALittle() = over(films(4), { scene(40 + 40 * it) }) { root ->
        val clock = views(root).filterIsInstance<RollingClock>().first()
        fun at(v: View) = IntArray(2).also { v.getLocationInWindow(it) }.toList()
        val words = HashSet<List<Int>>()
        val clocks = HashSet<List<Int>>()
        for (i in 0 until 8) {
            assertTrue("$i ${said(root)}", until(6_000) { names[i % 4] in said(root) })
            pass(4_000)
            words += at(words(root).first { it.text == names[i % 4] })
            clocks += at(clock)
            pass(SEC * 1000L - 4_500)
        }
        for ((what, places) in listOf("words" to words, "clock" to clocks)) {
            assertTrue("$what: $places", places.size >= 6)
            // Too little to be noticed, enough to move off a letter's own line.
            for (k in 0..1) assertTrue("$what: $places", places.maxOf { it[k] } - places.minOf { it[k] } in 10..40)
        }
    }

    /** A long evening does not begin with the same films each time, and one that comes round again brings another of its scenes. */
    @Test fun aFilmThatComesRoundAgainBringsAnotherScene() {
        val looks = listOf("/sahne5.jpg", "/sahne6.jpg").map { Looks.Look(it, listOf("Dram")) }
        val films = listOf(film("", names[0], "/sahne0.jpg", 2_000_000_100, looks = looks), film("", names[1], "/sahne1.jpg", 2_000_000_101))
        over(films, { scene(20 + 30 * it) }) { root ->
            val seen = ArrayList<Int>()
            for (turn in 0 until 7) {
                assertTrue("$turn ${said(root)}", until(6_000) { names[turn % 2] in said(root) })
                pass(2_000)
                if (turn % 2 == 0) seen += shown(root).last().second
                pass(SEC * 1000L - 2_400)
            }
            assertEquals(listOf(20, 170, 200, 20), seen)
        }
        assertEquals(listOf("c", "a", "b"), listOf("a", "b", "c").map { n -> film("", n, id = 2_000_000_200 + n[0].code) }
            .also { l -> SaverScenes.seen(l[0]); SaverScenes.seen(l[1]) }.let { SaverScenes.order(it) }.map { it.title })
    }

    // ---------- ▶: past this film (kullanıcı, 26 Aralık: "beğenmedim, uyandırmadan atlayayım") ----------

    private fun press(code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { page!!.dispatchKeyEvent(KeyEvent(it, code)) }

    @Test fun theRightKeyGoesPastAFilmAndTheScreensaverStays() = over(films(3), { scene(40 + 40 * it) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("${said(root)}", until(3_000) { names[1] in said(root) })
        assertFalse("still on", page!!.isFinishing)
        // It does not come round again; the others do.
        val seen = HashSet<String>()
        var t = 0L
        while (t < SEC * 4_000L) { pass(200); Thread.sleep(2); t += 200; seen += said(root) }
        assertFalse("$seen", names[0] in seen)
        assertTrue("$seen", names[1] in seen && names[2] in seen)
        // It rests, as one cut short; the ones seen do not for this.
        assertEquals(listOf(names[1], names[2], names[0]), SaverMemory.order(Prefs(app), films(3)).map { it.title })
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("any other key wakes it", page!!.isFinishing)
        Prefs(app).saverSeen = ""
    }

    /** ⓘ over a trailer (kullanıcı, 31 Aralık: "o filmin üstünden inen panel … sadece o tuşa basınca"): the film's line
     *  comes again and goes again, and the trailer goes on; without a trailer it wakes as any key does. */
    @Test fun theInfoKeyBringsTheFilmsLineOverTheTrailer() = over(films(3), { scene(40 + 40 * it) }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        // Frame by frame: in one leap an animation does not get on here.
        fun step(ms: Long) { for (t in 0 until ms step 50) { pass(50); Thread.sleep(1) } }
        fun of(n: String) = SaverActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
        val line = of("nowTag").get(page) as SaverNowTag
        line.prepare(films(1)[0])
        of("trailerShowing").setBoolean(page, true)
        press(KeyEvent.KEYCODE_INFO); step(1_000)
        assertTrue("it stands: ${seen(line)} görünür=${line.visibility} alpha=${line.alpha} film=${said(root)} bitti=${page!!.isFinishing}", seen(line) > 0.95f)
        press(KeyEvent.KEYCODE_INFO); step(1_000)
        assertEquals("it went", 0f, seen(line))
        press(KeyEvent.KEYCODE_INFO); step(1_000)
        assertTrue("it stands again", seen(line) > 0.95f)
        step(SaverNowTag.STAY_MS + 1_500)
        assertEquals("it goes by itself", 0f, seen(line))
        assertFalse("the screensaver goes on", page!!.isFinishing)
        of("trailerShowing").setBoolean(page, false)
        press(KeyEvent.KEYCODE_INFO)
        assertTrue("no trailer: as any other key", page!!.isFinishing)
        Prefs(app).saverSeen = ""
    }

    @Test fun pressedAgainAndAgainNoFilmIsPassedUnseen() {
        val late = CountDownLatch(1)
        over(films(3), { i -> if (i == 1) late.await(20, TimeUnit.SECONDS); scene(40 + 40 * i) }) { root ->
            assertTrue(until(4_000) { names[0] in said(root) })
            // The next one's picture is still on its way.
            repeat(4) { press(KeyEvent.KEYCODE_DPAD_RIGHT); pass(50) }
            late.countDown()
            assertTrue("${said(root)}", until(6_000) { names[1] in said(root) })
            assertFalse(page!!.isFinishing)
        }
        Prefs(app).saverSeen = ""
    }

    @Test fun goneOnFromWithNoPictureComingNoOtherNameStandsOverIt() = over(films(4), { if (it == 0) scene(40) else null }) { root ->
        assertTrue(until(4_000) { names[0] in said(root) })
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        var t = 0L
        while (t < 12_000L) {
            pass(100); Thread.sleep(2); t += 100
            assertFalse("at $t ms ${said(root)} over ${shown(root)}", shown(root).any { it.first > 0.98f } && names.drop(1).any { it in said(root) })
        }
        assertTrue("another film's name over the dark: ${said(root)}", names.drop(1).any { it in said(root) } && shown(root).isEmpty())
        Prefs(app).saverSeen = ""
    }

    @Test fun theKeyIsWrittenWhereTheFilmIsNamed() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        for (v in listOf(SaverNextCard(a, ui), SaverNowTag(a, ui))) {
            a.setContentView(v)
            pass(100)
            if (v is SaverNextCard) v.show(film(""), false)
            else (v as SaverNowTag).apply { prepare(film(""), "PLATFORMA GELİYOR · 20 ARALIK"); up(0) }
            repeat(40) { pass(50) }
            val hint = words(v).firstOrNull { it.text.toString() == SaverMemory.SKIP_HINT } ?: throw AssertionError("${v.javaClass.simpleName}: ${said(v)}")
            val at = Rect().also { hint.getGlobalVisibleRect(it) }
            assertEquals("whole on the screen", hint.width to hint.height, at.width() to at.height())
            assertTrue("$at", at.right < v.width)
        }
    }

    /** While trailers play, a film whose trailer will not come is passed over (TV, 17 Aralık), on both screensavers. */
    @Test fun aFilmWithoutATrailerIsPassedOverWhileTrailersPlay() {
        val p = Prefs(app)
        fun films(with: (Int) -> Boolean) = (0..3).map { i -> film("", names[i], "/sahne$i.jpg", 2_000_000_100 + i, if (with(i)) "AAAAAAAAAA$i" else "") }
        val films = films { it != 1 }
        assertEquals(2, SaverMemory.coming(p, films, 1))
        SaverMemory.mark(p, films[2].key, cut = false)
        assertEquals("one seen lately waits", 3, SaverMemory.coming(p, films, 1))
        assertEquals(0, SaverMemory.coming(p, films, 4))
        // None left with one: they go on in their order.
        assertEquals(1, SaverMemory.coming(p, films { false }, 5))
        p.saverSeen = ""
    }

    /** Two lines of a story end with a sentence too, if only the first fits; a word or two alone would say nothing. */
    @Test fun aStoryEndsWithItsSentence() {
        val ui = Ui(app)
        val t = ui.text("", 22, C.TEXT2, 400).apply { maxLines = 2 }
        fun told(s: String): String { HomeLook.story(t, s, ui.u(900)); return t.text.toString() }
        val long = "Tom Baker ve sevgili eşi Kate ise bir düzine çocuk sahibi olarak hayatın belki daha ucuz değil ama kesinlikle daha " +
            "iyi olacağını düşünür ve büyük bir eve taşınmaya karar verirler."
        assertEquals("Modern Amerikan ailesi ortalama 1.87 çocuk sahibidir.", told("Modern Amerikan ailesi ortalama 1.87 çocuk sahibidir. $long"))
        // A first sentence of two words is not the whole story: it goes on, and ends after a whole word.
        val on = told("Yıl 1973. $long")
        assertTrue(on, on.endsWith("…") && "Yıl 1973. $long".startsWith(on.dropLast(1) + " "))
        assertTrue(on, on.length > "Yıl 1973. ".length + 100)
    }

    @Test fun itsLogoStandsForItsName() = over(films(2, logo(4f)), { scene(40) }) { root ->
        assertTrue("${said(root)}", until(8_000) { views(root).any { it is ImageView && it !is RollingClock && it.width in 300..700 && seen(it) > 0.9f && it.drawable != null } })
        assertFalse("${said(root)}", names[0] in said(root))
        assertTrue("${said(root)}", said(root).any { "IMDb 8,0" in it })
    }

    // ---------- The home screen's ----------

    private fun onDisk(path: String, picture: Bitmap) {
        val png = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        for (size in listOf("w300", "w1280", Img.backdropSize(1920))) {
            val url = "https://image.tmdb.org/t/p/$size$path"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).writeBytes(png)
        }
    }

    private fun MainActivity.put(name: String, v: Any?) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(this, v)
    private fun MainActivity.call(name: String, vararg args: Any?) = MainActivity::class.java.declaredMethods
        .first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(this, *args)

    /** The home screen left alone: its screensaver, with [films]. */
    private fun home(films: List<Pick>, test: (MainActivity, View) -> Unit) {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val home = Robolectric.buildActivity(MainActivity::class.java)
        try {
            home.create().start().postCreate(null).resume()
            val a = home.get()
            Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
            Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
            for (i in 1..30) { Thread.sleep(30); pass(50) }
            home.windowFocusChanged(true)
            a.put("picks", films.take(1))
            a.put("pickIndex", 0)
            a.put("cinema", films)
            a.put("soon", emptyList<Pick>())
            a.put("history", emptyList<Pick>())
            a.call("showPick")
            for (i in 1..20) { Thread.sleep(20); pass(100) }
            a.call("enterIdle", true)
            test(a, a.window.decorView)
        } finally {
            home.pause().stop().destroy()
        }
    }

    /** A menu left open on the home screen: LeXia's screensaver comes over it, the screen does not go to Google's (26 Aralık). */
    @Test fun aMenuLeftOpenGetsTheScreensaverToo() = home(films()) { a, _ ->
        a.call("exitIdle")
        a.put("menu", FrameLayout(a))
        PageSaver.films = emptyList()
        while (shadowOf(a).nextStartedActivity != null) Unit
        a.call("enterIdle", false)
        val release = MainActivity::class.java.getDeclaredField("holdRelease").apply { isAccessible = true }.get(a) as Runnable
        release.run()
        assertEquals(SaverActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
        assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
        a.put("menu", null)
    }

    private fun MainActivity.saver() = MainActivity::class.java.getDeclaredField("ambient").apply { isAccessible = true }.get(this) as View
    private fun MainActivity.picture(): Int = MainActivity::class.java.getDeclaredField("front").apply { isAccessible = true }.get(this)
        .let { Color.red(Img.bitmapOf(it as ImageView)!!.getPixel(100, 100)) }

    @Test fun onTheHomeScreenTheWordsComeWithTheirPictureToo() {
        val films = films()
        films.forEachIndexed { i, p -> if (i != 1) onDisk(p.backdrop, scene(40 + 40 * i)) }
        home(films) { a, _ ->
            assertTrue("${said(a.saver())}", until(5_000) { names[0] in said(a.saver()) && a.picture() in 38..42 })
            // The second one's picture does not come: its name is never written over the first one's.
            val seen = HashMap<String, Int>()
            var t = 0L
            while (t < 2 * SEC * 1000L) {
                pass(100); Thread.sleep(15); t += 100
                // The picture there as its name comes (a name goes while the next picture fades in).
                for (w in said(a.saver())) if (w in names) seen.putIfAbsent(w, a.picture())
            }
            assertFalse("$seen", names[1] in seen)
            assertTrue("$seen", (seen[names[2]] ?: 0) in 118..122)
        }
    }

    @Test fun onTheHomeScreenTheyAreReadOverSnowToo() {
        val films = films(2)
        films.forEach { onDisk(it.backdrop, scene(250)) }
        home(films) { a, root ->
            assertTrue(until(5_000) { names[0] in said(a.saver()) })
            pass(4_000)
            for (v in views(root)) if (v !== a.saver() && v is TextView && v.text.toString() !in said(a.saver())) v.visibility = View.INVISIBLE
            readsOverSnow(root)
        }
    }

    @Test fun onTheHomeScreenItsLogoStandsForItsNameToo() {
        val films = films(2, logo(4f))
        films.forEach { onDisk(it.backdrop, scene(40)) }
        home(films) { a, _ ->
            assertTrue("${said(a.saver())}", until(8_000) { views(a.saver()).any { it is ImageView && it.width in 300..700 && seen(it) > 0.9f && it.drawable != null } })
            assertFalse("${said(a.saver())}", names[0] in said(a.saver()))
        }
    }

    @Test fun onTheHomeScreenATrailerPlaysThoughNoPictureComesToo() {
        Prefs(app).saverStyle = "trailers"
        val films = (0..3).map { film("", names[it], "/sahne$it.jpg", 2_000_000_100 + it, "AAAAAAAAAA$it") }
        home(films) { a, _ ->
            val hero = MainActivity::class.java.getDeclaredField("heroTrailer").apply { isAccessible = true }.get(a) as HeroTrailer
            assertTrue("${said(a.saver())}", until(12_000) { hero.now() in films.map { it.trailer } && said(a.saver()).any { it in names } })
        }
    }

    private companion object { const val SEC = 12 }
}
