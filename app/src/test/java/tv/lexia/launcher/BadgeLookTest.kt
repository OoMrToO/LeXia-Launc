package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.ui.screens.player.LogoFit
import com.nuvio.tv.ui.screens.player.lexiaFullScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** kullanıcı, 26 Aralık: "kalite … açılışla alakalı logoları cilalayacağız": read from the sofa, one family, nothing blown up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class BadgeLookTest {
    private val page = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val ui = Ui(page)

    private fun see(v: View, name: String): Bitmap {
        v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1920, 1080)
        return Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { b ->
            b.eraseColor(Color.rgb(24, 26, 32))
            v.draw(Canvas(b))
            System.getenv("LEXIA_SHOTS")?.let { d -> File(d, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    private fun words(v: View): List<TextView> =
        if (v is TextView) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { words(g.getChildAt(it)) } } ?: emptyList()

    private val all = listOf(
        QualityBadges.Badge(R.drawable.ic_q_screen, "4K", "UHD", QualityBadges.Tint.GOLD),
        QualityBadges.Badge(R.drawable.ic_q_screen, "1080p", "FULL HD", QualityBadges.Tint.VIOLET),
        QualityBadges.Badge(R.drawable.ic_q_dv, "DOLBY", "VISION", QualityBadges.Tint.SUN),
        QualityBadges.Badge(R.drawable.ic_q_sun, "HDR10+", "", QualityBadges.Tint.SUN),
        QualityBadges.Badge(R.drawable.ic_q_dv, "ATMOS", "7.1", QualityBadges.Tint.ORANGE),
        QualityBadges.Badge(R.drawable.ic_q_wave, "DTS-HD", "5.1", QualityBadges.Tint.ORANGE),
        QualityBadges.Badge(R.drawable.ic_q_disc, "BLU-RAY", "", QualityBadges.Tint.BLUE),
        QualityBadges.Badge(R.drawable.ic_q_remux, "REMUX", "", QualityBadges.Tint.BLUE),
        QualityBadges.Badge(R.drawable.ic_q_web, "WEB-DL", "", QualityBadges.Tint.BLUE),
        QualityBadges.Badge(R.drawable.ic_q_chip, "HEVC", "H.265", QualityBadges.Tint.GREEN),
        QualityBadges.Badge(R.drawable.ic_q_bit, "10-BIT", "", QualityBadges.Tint.PLAIN),
        QualityBadges.Badge(R.drawable.ic_q_talk, "TR", "ALTYAZI", QualityBadges.Tint.PLAIN)
    )

    /** Kullanıcı, 28 Aralık: "yanlış yazım istemiyorum, özellikle bu kalite logoları": 2K stood as "1440p FULL HD". */
    @Test fun eachPictureClassHasItsOwnWords() {
        val said = listOf("Film 2160p", "Film 1440p", "Film 1080p", "Film 720p", "Film 480p").map { StreamTags.of(it).let { t -> QualityBadges.picture(t)!!.let { b -> b.word to b.small } } }
        assertEquals(listOf("4K" to "UHD", "2K" to "QHD", "1080p" to "FULL HD", "720p" to "HD", "480p" to ""), said)
    }

    @Test fun theSmallWordIsReadFromTheSofa() {
        val box = LinearLayout(page).apply { orientation = LinearLayout.VERTICAL; setPadding(60, 60, 60, 60) }
        for (size in listOf(17f, 20f, 24f)) for (half in all.chunked(6))
            box.addView(QualityBadges(page, ui, half, ui.uf(1), size, gap = 20f), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = 40 })
        for (half in all.chunked(6)) box.addView(QualityBadges(page, ui, half, 2f, 9.5f, gap = 6f), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = 40 })
        see(box, "rozetler")
        for (row in (0 until box.childCount).map { box.getChildAt(it) as QualityBadges }) for (i in 0 until row.childCount) {
            val badge = row.getChildAt(i) as ViewGroup
            val w = words(badge)
            if (w.size < 2) continue
            assertTrue("${w[1].text}: ${w[1].textSize} under ${w[0].textSize}", w[1].textSize >= w[0].textSize * 0.55f)
            // "p" does not run into "FULL HD": what hangs under the first stands over the capitals of the second.
            val hang = w[0].top + w[0].baseline + w[0].textSize * 0.21f
            val caps = w[1].top + w[1].baseline - w[1].textSize * 0.73f
            assertTrue("${w[0].text}/${w[1].text}: $hang $caps", caps >= hang)
            val icon = badge.getChildAt(0) as ImageView
            assertTrue("the icon is no smaller than the word", icon.width >= w[0].textSize)
        }
    }

    /** The player's own opening: a small logo half as large again as its file, never more; the badges under it. */
    @Test fun theOpeningIsSharpAndItsBadgesAreRead() {
        val logo = File.createTempFile("logo", ".png").also { f ->
            val b = Bitmap.createBitmap(286, 87, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // A film whose first bytes never come: the opening stays.
        val film = File.createTempFile("film", ".mkv").apply { writeBytes(ByteArray(200_000)) }
        val line = PlayerStage.Line().apply { kept = 0..200_000 }
        val stage = PlayerStage(Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888), logo = "file://" + logo.path, film = film, line = line) {
            putExtra(LeXiaPlayerActivity.EXTRA_BADGES, "4K|Dolby Vision|HDR10+|Dolby Atmos 5.1|TR ALTYAZI")
        }
        try {
            stage.step(1500)
            val b = stage.shot()
            System.getenv("LEXIA_SHOTS")?.let { d -> File(d, "acilis.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            // The logo is dim until the film loads: its own box, against the black around it.
            val y = (300 until 700).first { Color.red(b.getPixel(960, it)) > 30 } + 60
            val seen = (0 until 1920).filter { Color.red(b.getPixel(it, y)) > 30 }
            assertEquals("half as large again as its 286", 429f, (seen.last() - seen.first() + 1).toFloat(), 3f)
            assertEquals("in the middle", 960f, (seen.last() + seen.first()) / 2f, 2f)
        } finally {
            stage.close()
        }
    }

    private fun settle(ms: Long) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(2) }
    private fun ask(name: String) = MediaSourcePickerActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }
    private fun field(name: String) = MediaSourcePickerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun sources(vararg names: String, logo: String = "", backdrop: String = "", test: (MediaSourcePickerActivity) -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val film = Pick(
            title = "Film", meta = "", overview = "", backdrop = backdrop, reason = "", trailer = "", logo = logo,
            imdb = 7.9, year = "2026", genres = listOf("Dram"), runtime = 100, id = 1, imdbId = "tt1"
        )
        val streams = names.mapIndexed { i, n -> MediaStream("Eklenti", "Site$i", n, "https://example.com/$i.mkv", emptyMap(), emptyList()) }
        ActivityScenario.launch<MediaSourcePickerActivity>(Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film.toJson().toString())).use { scenario ->
            settle(400)
            scenario.onActivity { a ->
                ask("cancelSearch").invoke(a)
                field("streams").set(a, streams)
                ask("renderStreams").invoke(a)
            }
            settle(600)
            scenario.onActivity(test)
        }
    }

    private fun shot(a: MediaSourcePickerActivity, name: String) {
        val dir = System.getenv("LEXIA_SHOTS") ?: return
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun rows(v: View): List<QualityBadges> =
        if (v is QualityBadges) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { rows(g.getChildAt(it)) } } ?: emptyList()

    /** On the source page the badges share a low tile with the site's name and what one hears: no word is cut. */
    @Test fun theBadgesFitTheirTiles() = sources(
        "Film 2026 2160p BluRay REMUX DV HDR10+ TrueHD Atmos 7.1 HEVC 10bit Türkçe Dublaj",
        "Film 2026 1080p BluRay x265 DTS-HD MA 5.1 10bit altyazılı",
        "Film 2026 2160p WEB-DL DV HDR DDP5.1 Atmos H.265 Türkçe altyazılı",
        "Film 2026 1080p WEB-DL DDP5.1 H.264 altyazılı",
        "Film 2026 720p WEBRip AAC2.0 x264"
    ) { a ->
        shot(a, "kaynaklar")
        val content = field("content").get(a) as ViewGroup
        val shown = rows(content)
        assertTrue("badges are there", shown.size >= 5)
        for (row in shown) for (i in 0 until row.childCount) if (row.getChildAt(i).width == 0) {
            // Left out for want of room: nothing of it is seen (they stood over one another in the corner).
            val alone = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
            val whole = (0 until row.childCount).filter { row.getChildAt(it).width > 0 }
            row.draw(Canvas(alone))
            whole.forEach { row.getChildAt(it).visibility = View.INVISIBLE }
            val rest = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
            row.draw(Canvas(rest))
            whole.forEach { row.getChildAt(it).visibility = View.VISIBLE }
            assertTrue("the ones that fit are drawn", (0 until row.width).any { x -> (0 until row.height).any { y -> alone.getPixel(x, y) != 0 } })
            assertTrue("a badge without room is drawn", (0 until row.width).all { x -> (0 until row.height).all { y -> rest.getPixel(x, y) == 0 } })
        }
        for (row in shown) for (w in words(row)) {
            if (generateSequence(w as View) { it.parent as? View }.takeWhile { it !== row }.last().width == 0) continue
            var v: View = w
            var top = w.top
            var up = w.parent as View
            while (up !== content) {
                val bottom = top + w.height
                assertTrue("${w.text} in ${up.javaClass.simpleName}: $top..$bottom of ${up.height}", top >= 0 && bottom <= up.height)
                v = up; top += v.top; up = v.parent as View
            }
        }
        // The words under them stay whole too.
        for (w in words(content)) if (w.isShown && w.text.isNotEmpty() && w.width > 0) {
            assertTrue("${w.text}: ${w.height}", w.layout == null || w.height >= w.layout.height)
            assertTrue("${w.text} is cut", w.layout == null || w.layout.getEllipsisCount(0) == 0)
        }
    }

    /** What a tile's last line may say is said whole in its 104 dp. */
    @Test fun theTilesWordsFit() {
        val pen = android.text.TextPaint().apply { textSize = 24f; typeface = ui.font(500) }
        val none = TvAbility.Ability(height = 1080, dolbyVision = false, hdr10 = false, hdr10Plus = false, hlg = false, av1 = false, hevc = false)
        val said = listOf("", "timeout", LeXiaPlayerActivity.REASON_TIMEOUT, LeXiaPlayerActivity.REASON_WRONG, "HTTP 403", "HTTP 404", "HTTP 429", "HTTP 503", "UnknownHost", "decoder", "malformed")
            .flatMap { listOf(PlayFailure.of(it, true).text, PlayFailure.of(it, false).text) } +
            listOf("Film 2160p DV", "Film AV1", "Film HEVC").map { StreamTags.of(it).troubleOn(none) } +
            listOf("Bu TV'de sesi çıkmayabilir", "Sık açılmıyor", "Bir süre denenmiyor", "Sık takılıyor", LineFit.HEAVY, "Oynatırken denendi, açılmadı", "Oynatılamadı")
        assertTrue(said.none { it.isEmpty() })
        val heard = listOf("Türkçe", "Dublaj", "Yabancı dublaj", "Altyazılı", "Orijinal").flatMap { s -> listOf(1, 3, 12).map { TileWords.heard(s, it) } }
        for (t in said.map { TileWords.warning(it) } + heard) assertTrue("$t: ${pen.measureText(t)}", pen.measureText(t) <= 208f)
        assertEquals("Altyazılı · 3 adet", TileWords.heard("Altyazılı", 3))
    }

    /** "Başka kaynak deneniyor": the player's opening stands on in the same place, not another page. */
    @Test fun theCurtainIsTheOpeningAgain() = sources("Film 2026 1080p", logo = "/logo.png", backdrop = "/arka.jpg") { a ->
        ask("showCurtain").invoke(a)
        settle(600)
        shot(a, "perde")
        val box = field("curtain").get(a) as ViewGroup
        val col = box.getChildAt(box.childCount - 1) as ViewGroup
        val place = col.getChildAt(0)
        assertEquals("the logo's room", 960 to 220, place.width to place.height)
        // As the opening: 110 for the logo, 26 between, 30 for the badges, all of it in the middle.
        assertEquals((1080 - 2 * (110 + 26 + 30)) / 2f, col.top.toFloat(), 2f)
        assertEquals(960f, col.left + col.width / 2f, 1f)
    }

    @Test fun aSmallLogoIsNotBlownUp() {
        fun k(w: Float, h: Float) = LogoFit.computeScaleFactor(androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.Size(960f, 220f)).scaleX
        assertEquals(1.5f, k(286f, 87f), 0.001f)
        assertEquals(0.75f, k(1280f, 200f), 0.001f)
        assertEquals(220f / 400f, k(780f, 400f), 0.001f)
        // The same on LeXia's own curtain and pages.
        assertEquals(429, HomeLook.logoSize(286, 87, 960f, 220f, Float.MAX_VALUE).first)
        assertEquals(960, HomeLook.logoSize(1280, 200, 960f, 220f, Float.MAX_VALUE).first)
    }

    @Test fun theLongPauseHasTheScreensOwnPicture() {
        val own = "https://image.tmdb.org/t/p/w1280/a.jpg"
        try {
            assertEquals("https://image.tmdb.org/t/p/${Img.SCREEN}/a.jpg", lexiaFullScreen(own, 1920))
            assertEquals(own, lexiaFullScreen(own, 1280))
            assertEquals("https://x.y/w1280/a.jpg", lexiaFullScreen("https://x.y/w1280/a.jpg", 1920))
            com.nuvio.tv.LeXiaCinema.light = true
            assertEquals(own, lexiaFullScreen(own, 1920))
        } finally {
            com.nuvio.tv.LeXiaCinema.light = false
        }
    }
}
