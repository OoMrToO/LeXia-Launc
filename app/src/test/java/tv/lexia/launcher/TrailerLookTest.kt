package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import kotlin.math.pow

/**
 * The trailer page's own words, logo and buttons (kullanıcı, 24 Aralık: "fragman ekranları da kusursuz
 * görsellikte olmalı, logosundan tanıtımına bilgisine"): readable over the brightest scene, whole, and
 * nothing over anything else, with a wide logo, a square one, a long name and none of the facts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerLookTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = Net.diskCache
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        Net.diskCache = File(app.cacheDir, "looks").apply { mkdirs() }
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        Img.clear()
        Net.diskCache = disk
    }

    /** A white logo [ratio] times as wide as it is high, already on disk at every size TMDB has. */
    private fun logo(ratio: Float): String {
        val path = "/logo$ratio.png"
        for ((size, w) in listOf("w500" to 500, "w780" to 780, "w1280" to 1280)) {
            val png = ByteArrayOutputStream()
            Bitmap.createBitmap(w, (w / ratio).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, png)
            val url = "https://image.tmdb.org/t/p/$size$path"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).writeBytes(png.toByteArray())
        }
        return path
    }

    private val story = "Uzak bir gelecekte, çöllerle kaplı bir gezegende genç bir adam ailesinin kaderini omuzlar. " +
        "Düşmanları onu ararken çölün halkı arasında yaşamayı, savaşmayı ve inanmayı öğrenir. " +
        "Sonunda sevdiği kadınla bildiği evrenin geleceği arasında bir seçim yapmak zorunda kalacaktır."

    private fun film(
        title: String = "Dune: Çöl Gezegeni Bölüm İki", logo: String = "", overview: String = story, imdb: Double = 8.5, year: String = "2024",
        genres: List<String> = listOf("Bilim Kurgu", "Macera"), provider: String = "Prime Video", release: String = "2024-03-01", tagline: String = "Kaderini kendin yaz.",
        trailers: List<Video> = listOf(Video("AAAAAAAAAL1", "Türkçe altyazılı resmi fragman"), Video("AAAAAAAAAL2", "Orijinal fragman"))
    ) = Pick(
        title = title, meta = "", overview = overview, backdrop = "", reason = "", trailer = trailers.first().key, logo = logo, imdb = imdb, year = year,
        genres = genres, runtime = 166, id = 693134, tagline = tagline, release = release, provider = provider,
        cast = listOf(CastMember("Timothée Chalamet", "Paul Atreides", "")), trailers = trailers
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    private fun Any.call(name: String, vararg args: Any?): Any? =
        javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(this, *args)

    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (done()) return true
            Thread.sleep(5)
        }
        return false
    }

    private fun page(film: Pick, others: List<Pick> = emptyList(), test: (TrailerActivity) -> Unit) {
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(film) + others)
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", film.trailer).putExtra("title", film.title)
        if (others.isNotEmpty()) intent.putStringArrayListExtra("list", ArrayList((listOf(film) + others).map { it.trailer }))
            .putStringArrayListExtra("titles", ArrayList((listOf(film) + others).map { it.title }))
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        val page = screen.get()
        if (film.logo.isNotEmpty()) assertTrue("its logo", until(8_000) { page.field<ImageView>("infoLogo").let { it.visibility == View.VISIBLE && it.drawable != null } })
        test(page)
        page.finish()
        screen.pause().stop().destroy()
    }

    /** The options are up (▲), everything in its place. */
    private fun TrailerActivity.options() {
        call("enterButtons")
        until(700) { false }
    }

    private val TrailerActivity.frame: FrameLayout get() = field("frame")
    /** Where it is seen on the page, moved by its animations too. */
    private fun View.place(root: ViewGroup): Rect {
        var x = 0f
        var y = 0f
        var v: View = this
        while (v !== root) {
            x += v.left + v.translationX
            y += v.top + v.translationY
            v = v.parent as View
        }
        return Rect(x.toInt(), y.toInt(), x.toInt() + width, y.toInt() + height)
    }
    private fun View.on(): Boolean = visibility == View.VISIBLE && alpha > 0f && (parent as? View)?.on() ?: true
    private fun words(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v).filter { it.on() && it.text.isNotBlank() }
        is ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun light(c: Int): Double {
        fun part(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(Color.red(c)) + 0.7152 * part(Color.green(c)) + 0.0722 * part(Color.blue(c))
    }

    /** [c] over [under]. */
    private fun over(c: Int, under: Int): Int {
        val a = Color.alpha(c) / 255f
        fun mix(x: Int, y: Int) = (x * a + y * (1 - a)).toInt()
        return Color.rgb(mix(Color.red(c), Color.red(under)), mix(Color.green(c), Color.green(under)), mix(Color.blue(c), Color.blue(under)))
    }

    /** How the words of [box] stand out over an all white scene: the least of each one's contrast (a badge carries its own ground). */
    private fun contrast(page: TrailerActivity, box: View): List<Pair<String, Double>> {
        val texts = words(box).filter { it.background == null }
        val info = page.field<FrameLayout>("info")
        // Where its letters are, not all of its view.
        val seen = texts.map { t ->
            val at = t.place(page.frame)
            val from = at.left + t.totalPaddingLeft + (0 until t.layout.lineCount).minOf { t.layout.getLineLeft(it) }.toInt()
            t.text.toString() to Rect(from, at.top, from + (0 until t.layout.lineCount).maxOf { t.layout.getLineWidth(it) }.toInt(), at.bottom)
        }
        for (t in texts) t.visibility = View.INVISIBLE
        val behind = Bitmap.createBitmap(page.frame.width, page.frame.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        info.draw(Canvas(behind))
        for (t in texts) t.visibility = View.VISIBLE
        return texts.zip(seen).map { (t, at) ->
            val (name, r) = at
            var least = 99.0
            for (x in r.left..r.right step maxOf(1, r.width() / 6)) for (y in r.top..r.bottom step maxOf(1, r.height() / 4)) {
                val under = behind.getPixel(x.coerceIn(0, behind.width - 1), y.coerceIn(0, behind.height - 1))
                val c = over(t.currentTextColor, under)
                least = minOf(least, (maxOf(light(c), light(under)) + 0.05) / (minOf(light(c), light(under)) + 0.05))
            }
            name to least
        }
    }

    @Test fun theWordsAreReadOverAWhiteScene() = page(film()) { page ->
        page.call("showInfo")
        until(400) { false }
        val shut = contrast(page, page.field("info"))
        page.options()
        val open = contrast(page, page.field("tray"))
        val weak = (shut + open).filter { it.second < 3.0 }
        assertTrue("barely read: " + weak.joinToString { "${it.first.take(24)} %.1f".format(it.second) }, weak.isEmpty())
    }

    /** The shade under the words comes softly: it began two thirds dark at once, a line across a white sky (TV, 30 Aralık: "The Dark Knight Rises"). */
    @Test fun noLineAcrossAWhiteSky() = page(film(logo = logo(1.6f))) { page ->
        page.call("showInfo")
        page.options()
        val info = page.field<FrameLayout>("info")
        val seen = Bitmap.createBitmap(page.frame.width, page.frame.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        info.draw(Canvas(seen))
        val top = page.field<View>("tray").place(page.frame).top
        // Beside the words all the way down, and right across above them.
        val hard = (listOf(8, 40, 72).map { it to seen.height } + (120 until seen.width step 150).map { it to top }).mapNotNull { (x, end) ->
            (1 until end).map { y -> y to kotlin.math.abs(Color.green(seen.getPixel(x, y)) - Color.green(seen.getPixel(x, y - 1))) }
                .maxByOrNull { it.second }?.takeIf { it.second > 3 }?.let { "x $x, y ${it.first}: ${it.second}" }
        }
        assertEquals("the words begin at $top", emptyList<String>(), hard)
    }

    private val shapes = listOf(1f, 2f, 3.7f, 6f, 9f)
    /** The logo's picture itself, wherever its view has room to spare. */
    private fun ImageView.drawn(): RectF = RectF(drawable.bounds).also { imageMatrix.mapRect(it) }

    @Test fun aWideLogoLeavesNoHoleUnderIt() {
        for (ratio in shapes) page(film(logo = logo(ratio))) { page ->
            page.options()
            val logo = page.field<ImageView>("infoLogo")
            val at = logo.place(page.frame)
            assertEquals("the picture fills its place ($ratio)", at.height().toFloat(), logo.drawn().height(), 2f)
            assertEquals("the facts come right under it ($ratio)", 16, page.field<LinearLayout>("infoMeta").place(page.frame).top - at.bottom)
        }
    }

    /** Long and thin, square or in between: one is not a thread beside another; and none smaller than it was (kullanıcı: "logo küçültme" yok). */
    @Test fun everyLogoIsAsStrongAsTheNext() {
        // Each place's logo: the box it was held to before.
        val before = mapOf("miniLogo" to (300f to 60f), "infoLogo" to (560f to 150f), "pauseLogo" to (500f to 330f))
        val seen = before.keys.associateWith { ArrayList<Float>() }
        for (ratio in shapes) page(film(logo = logo(ratio))) { page ->
            fun look(name: String) {
                val (wide, tall) = before.getValue(name)
                val d = page.field<ImageView>(name).drawn()
                val old = minOf(wide, tall * ratio)
                assertTrue("$name $ratio: ${d.width()}×${d.height()}, was $old wide", d.width() >= old - 1f)
                if (ratio in 2f..6f) seen.getValue(name) += d.width() * d.height()
            }
            page.call("showInfo")
            until(400) { false }
            look("miniLogo")
            page.options()
            look("infoLogo")
            page.call("leaveButtons")
            page.call("onPaused")
            until(700) { false }
            look("pauseLogo")
        }
        for ((name, areas) in seen) assertTrue("$name: $areas", areas.min() > areas.max() * 0.65f)
    }

    private fun TextView.whole(): Boolean = layout.let { l -> (0 until l.lineCount).all { l.getEllipsisCount(it) == 0 } && l.getLineEnd(l.lineCount - 1) == text.length }

    @Test fun aLongNameIsWhole() = page(film(title = "Harry Potter ve Ölüm Yadigârları: Bölüm 2 – Uzatılmış Özel Gösterim")) { page ->
        page.call("showInfo")
        until(400) { false }
        assertTrue("small, over the bar", page.field<TextView>("miniTitle").whole())
        page.options()
        assertTrue("over its facts", page.field<TextView>("infoTitle").whole())
        page.call("leaveButtons")
        page.call("onPaused")
        until(700) { false }
        assertTrue("at a pause", page.field<TextView>("pauseTitle").whole())
    }

    @Test fun theStoryEndsWithASentence() {
        page(film()) { page ->
            page.options()
            val t = page.field<TextView>("infoStory")
            assertTrue(t.text.toString(), t.text.endsWith(".") && story.startsWith(t.text) && t.text.length > 90)
            assertTrue(t.whole())
        }
        // One endless sentence cannot: it ends after a whole word, in "…" (25 Aralık: in the middle of one before).
        val endless = "Uzak bir gelecekte, " + "çöllerle kaplı bir gezegende, ".repeat(16) + "bir adam."
        page(film(overview = endless)) { page ->
            page.options()
            val t = page.field<TextView>("infoStory")
            val said = t.text.toString().removeSuffix("…")
            assertTrue(t.text.toString(), t.text.endsWith("…") && said.length > 90 && endless.startsWith(said) && endless[said.length] in " ,")
            assertTrue(t.whole())
        }
    }

    @Test fun theOptionsStandOverTheBarWithNoHole() = page(film()) { page ->
        page.options()
        val buttons = page.field<LinearLayout>("buttons")
        val low = (0 until buttons.childCount).maxOf { buttons.getChildAt(it).place(page.frame).bottom }
        val gap = page.field<View>("track").place(page.frame).top - low
        assertTrue("$gap", gap in 20..75)
    }

    /** What kind of trailer and in which language, once: over the film's name, not among the film's own facts. */
    @Test fun itsLabelSaysWhichTrailer() {
        page(film()) { page ->
            assertEquals("RESMÎ FRAGMAN  ·  TÜRKÇE ALTYAZILI", page.field<TextView>("infoLabel").text.toString())
            page.options()
            assertFalse(words(page.field("infoMeta")).any { "FRAGMAN" in it.text })
        }
        val next = film(title = "Sıradaki", trailers = listOf(Video("AAAAAAAAAM1", "Türkçe fragman")))
        page(film(), others = listOf(next)) { page ->
            assertEquals("FRAGMAN MARATONU  ·  1 / 2  ·  TÜRKÇE ALTYAZILI", page.field<TextView>("infoLabel").text.toString())
        }
    }

    @Test fun theButtonsAndTheNextTrailersCardDoNotMeet() {
        val next = film(title = "Yüzüklerin Efendisi: Yüzük Kardeşliği", trailers = listOf(Video("AAAAAAAAAM1", "Türkçe fragman")))
        page(film(), others = listOf(next)) { page ->
            page.options()
            val buttons = page.field<LinearLayout>("buttons")
            val right = (0 until buttons.childCount).maxOf { buttons.getChildAt(it).place(page.frame).right }
            val card = page.field<View>("nextCard").place(page.frame)
            assertTrue("$right, ${card.left}", right + 20 <= card.left)
            assertTrue("inside the screen", card.right <= page.frame.width - 84)
        }
    }

    /** The badge says what plays now, no more (TV photo, 28 Aralık: "720p" was YouTube's own choice). */
    @Test fun theBadgeSaysWhatPlays() = page(film()) { page ->
        page.call("showInfo")
        until(400) { false }
        for ((told, shown) in listOf("hd720" to listOf("720p", "HD"), "hd1440" to listOf("2K", "QHD"), "hd1080" to listOf("1080p", "FULL HD"), "large" to listOf("480p"))) {
            page.call("showWebQuality", told)
            val said = words(page.field("qualityBox")).map { it.text.toString() }
            assertEquals(told, shown, said.filter { it in setOf("4K", "UHD", "2K", "QHD", "1080p", "FULL HD", "720p", "HD", "480p") })
        }
    }

    /** The end card: the film's logo as on the home screen, and its facts whole within the card. */
    @Test fun theEndCardHoldsItsWords() {
        val busy = film(logo = logo(3.7f), genres = listOf("Bilim-Kurgu & Fantazi", "Aksiyon & Macera"), provider = "Amazon Prime Video", release = "2020-03-01")
        page(busy) { page ->
            page.call("showWebQuality", "hd2160")
            page.call("showEnd")
            until(900) { false }
            val card = page.field<FrameLayout>("endCard")
            val logo = page.field<ImageView>("endLogo")
            assertTrue("its logo", logo.on() && logo.drawable != null)
            assertTrue("about as large as the home screen's", logo.drawn().width() in 600f..701f)
            for (t in words(card)) {
                assertTrue("cut: ${t.text}", t.whole())
                val at = t.place(page.frame)
                assertTrue("${t.text}: $at", at.left >= 84 && at.right <= page.frame.width - 423 - 84)
            }
            assertTrue("its score", words(card).any { it.text.toString() == "8,5" })
            assertFalse("the trailer's own picture size is over with it", words(card).any { "UHD" in it.text })
            page.call("replay")
            page.options()
            assertTrue("the facts are over the buttons again", words(page.field("infoMeta")).any { it.text.toString() == "8,5" })
        }
        page(film(title = "Harry Potter ve Ölüm Yadigârları: Bölüm 2")) { page ->
            page.call("showEnd")
            until(900) { false }
            assertTrue("no logo: its name, whole", page.field<TextView>("endTitle").let { it.on() && it.whole() })
        }
    }

    /** While it loads: the film's logo in the middle and a quiet line under it, over its picture; gone as it plays. */
    @Test fun whileItLoadsTheFilmsLogoStandsThere() {
        fun look(film: Pick, name: String) = page(film) { page ->
            until(900) { false }
            val v = page.field<View>(name)
            val line = page.field<TextView>("status")
            assertEquals("Fragman yükleniyor…", line.text.toString())
            assertTrue("$name and the line", v.on() && line.on())
            val at = v.place(page.frame)
            val under = line.place(page.frame)
            assertTrue("one over the other: $at, $under", under.top >= at.bottom)
            for (r in listOf(at, under)) assertEquals("in the middle: $r", page.frame.width / 2f, r.exactCenterX(), 2f)
            assertEquals("the two together: $at, $under", page.frame.height / 2f, (at.top + under.bottom) / 2f, 12f)
            page.call("onPlaying")
            until(1_500) { false }
            assertFalse(v.on() || line.on())
        }
        look(film(logo = logo(3.7f)), "waitLogo")
        look(film(), "waitTitle")
    }

    /** Skipping, options down: the time over the bar does not stand on the film's small name (or logo), which comes back after it. */
    @Test fun theTimeOverTheBarAndTheFilmsNameDoNotMeet() {
        fun look(film: Pick) = page(film) { page ->
            page.call("showInfo")
            until(600) { false }
            val mini = page.field<View>("miniRow")
            val tip = page.field<TextView>("tip")
            assertTrue("its name stands over the bar", mini.on() && mini.alpha == 1f)
            // (The embedded player answers where it went; here nobody does, so its answer is said for it.)
            page.call("skipped", 10, 42.0)
            until(260) { false }
            assertTrue("where it goes", tip.on())
            assertTrue("${tip.text} on the film's name (${mini.alpha})", mini.alpha < 0.05f || !Rect.intersects(tip.place(page.frame), mini.place(page.frame)))
            assertTrue("the name comes back", until(3_000) { mini.alpha == 1f && tip.alpha == 0f })
            // Skipping, then the options: the name does not come back over them.
            page.call("skipped", 10, 52.0)
            page.options()
            until(2_500) { false }
            assertEquals("over the open options", 0f, mini.alpha, 0.01f)
        }
        look(film())
        look(film(logo = logo(3f)))
    }

    @Test fun aPersonWithNoPhotoHasInitials() = page(film()) { page ->
        page.call("toggleCast", page.call("film"))
        until(500) { false }
        assertTrue(words(page.field("castPanel")).any { it.text.toString() == "TC" })
    }

    /** Lighter than before for the TV: less of the screen painted, and nothing drawn aside first to fade it. */
    @Test fun itIsLightToDraw() = page(film()) { page ->
        val info = page.field<FrameLayout>("info")
        assertFalse("a fade needs a layer of its own", info.hasOverlappingRendering || page.field<View>("tray").hasOverlappingRendering)
        val shades = (0 until info.childCount).map { info.getChildAt(it) }.filter { it !is ViewGroup }
        val painted = shades.sumOf { it.width.toLong() * it.height } / (page.frame.width.toFloat() * page.frame.height)
        // 0.71 until 30 Aralık: it needs the room above the words to come in softly.
        assertTrue("$painted of the screen; it was 0.84", painted <= 0.84f && shades.size == 1)
    }

    /** The page as it stands over a film, drawn for the eye (only where the drawings are asked for). */
    @Test fun drawings() {
        val list = System.getenv("LEXIA_LIST")?.let { File(it) }?.takeIf { it.exists() } ?: return
        val picks = org.json.JSONObject(list.readText()).getJSONArray("picks").let { a -> (0 until a.length()).map { Pick.from(a.getJSONObject(it)) } }
        val seen = picks.filter { it.logo.isNotEmpty() && it.backdrop.isNotEmpty() && it.trailer.isNotEmpty() && it.cast.isNotEmpty() && !it.isSeries }
        fun save(page: TrailerActivity, name: String) {
            val back = Net.bitmap("https://image.tmdb.org/t/p/w1280" + seen[0].backdrop, 1920, true)
            val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            if (back != null) c.drawBitmap(back, null, Rect(0, 0, 1920, 1080), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            (if (name.endsWith("bitti")) page.field<View>("endCard") else page.field<View>("info")).draw(c)
            File("build/shots").mkdirs()
            File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        SourceMemory(app)
        page(seen[0], seen.subList(1, 2)) { page ->
            page.call("showWebQuality", "hd1080")
            page.call("showInfo")
            page.call("showTime", 48.0, 146.0)
            until(900) { false }
            save(page, "fragman-oynarken")
            page.options()
            until(2_500) { false }
            save(page, "fragman-secenekler")
            page.call("leaveButtons")
            page.call("showEnd")
            until(1_800) { false }
            save(page, "fragman-bitti")
        }
    }
}
