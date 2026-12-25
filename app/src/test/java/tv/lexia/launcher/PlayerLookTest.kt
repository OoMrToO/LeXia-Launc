package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.view.KeyEvent
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.geometry.Rect
import com.nuvio.tv.data.repository.SkipInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * What the player's own screens look like (Playeri de gözden geçir, 25 Aralık), over a plain grey
 * film so every layer can be measured. The page is opened once; each test reads what it saw.
 */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PlayerLookTest {
    private class Seen {
        /** Brightness (0–255) down the middle of a resting round button, from its top edge. */
        var glass = listOf<Int>()
        /** The lower half of the button, less the film beside it: home's plate stands there too. */
        var glassFoot = listOf<Int>()
        /** How wide a button's name stands, and how wide home's own letters make it. */
        var nameWide = 0f; var nameAsHome = 0f
        /** The same of "Girişi atla", and where its button begins; where the film's name and the bar begin. */
        var skipWide = 0f; var skipAsHome = 0f; var skipLeft = 0f
        /** How much warmer the sound list is at its upper left than at its foot (the film's colour is a warm one). */
        var warmth = 0
        /** The film's colour at the foot: the largest step between two neighbouring lines over the bar. */
        var glowStep = 0
        /** The brightest difference between the clock's corner and the same line far from it, as the film starts. */
        var underClock = 0
        /** Bright points where the round buttons' names stand: with only the buttons up, and with the list open. */
        var namesLit = 0; var namesUnderList = 0; var list: Rect? = null
        var channels: Rect? = null; var tick: Rect? = null
        var panel: Rect? = null; var lastSubtitle: Rect? = null
        var timesUp = listOf<Rect>(); var timesSeek = listOf<Rect>()
        var barUp: Rect? = null; var barSeek: Rect? = null
        var logoCentres = listOf<Float>(); var skip = listOf<String>()
        /** How often each of LeXia's own parts was put together again while the film ran ten seconds with the controls up. */
        var again = mapOf<String, Int>()
        /** What the player itself changed meanwhile (nothing: the film only ran). */
        var changed = listOf<String>()
    }

    private fun lum(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)).toInt()

    /** White points in the strip of the buttons' names (the list's plate begins right under it). */
    private fun lit(b: Bitmap): Int { var n = 0; for (y in 150 until 170) for (x in 1184 until 1824) if (lum(b.getPixel(x, y)) > 190) n++; return n }

    /** The bar: the pixels of the film's own colour in the lower part of the screen. */
    private fun bar(b: Bitmap): Rect? {
        var l = 9999; var t = 9999; var r = -1; var d = -1
        for (y in 760 until 1080) for (x in 0 until 400) {
            val c = b.getPixel(x, y)
            if (abs(Color.red(c) - 205) < 22 && abs(Color.green(c) - 152) < 22 && abs(Color.blue(c) - 86) < 26) { l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); d = maxOf(d, y) }
        }
        return if (r < 0) null else Rect(l.toFloat(), t.toFloat(), r + 1f, d + 1f)
    }

    /** LEXIA_SHOTS=<folder>: the pages are also written there, to be looked at. */
    private fun PlayerStage.see(name: String): Bitmap = shot().also { b ->
        System.getenv("LEXIA_SHOTS")?.let { d -> File(d).mkdirs(); File(d, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun walk(): Seen {
        val s = Seen()
        val min = 60_000L
        val logo = File.createTempFile("logo", ".png").also { f ->
            val b = Bitmap.createBitmap(600, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val stage = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128, 128, 128)) }, logo = "file://" + logo.path)
        try {
            // The first seconds: the age card is on its way when ◀ or ▲ brings the controls up.
            val controls = { stage.playing { it.copy(showControls = true) }; stage.time(48 * min, 124 * min) }
            stage.step(3000, controls)
            stage.see("1-kumanda").let { b ->
                for (y in 58..70 step 2) for (x in 1700..1810 step 6) s.underClock = maxOf(s.underClock, abs(lum(b.getPixel(x, y)) - lum(b.getPixel(900, y))))
                for (y in 470..720) s.glowStep = maxOf(s.glowStep, abs(Color.red(b.getPixel(860, y)) - Color.red(b.getPixel(860, y - 1))))
                s.barUp = bar(b)
            }
            s.timesUp = listOfNotNull(stage.text("48:00"), stage.texts().firstOrNull { "kaldı" in it.first }?.second)

            // Ten seconds of film with the controls up.
            stage.step(4000, controls)
            val count = HashMap<String, Int>()
            Composer.setTracer(object : CompositionTracer {
                override fun isTraceInProgress() = true
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { if ("LeXia" in info) count.merge(info.substringBefore(" ("), 1, Int::plus) }
                override fun traceEventEnd() {}
            })
            stage.stay()
            val before = stage.now
            for (i in 1..20) { stage.time(48 * min + i * 500L, 124 * min); stage.step(500) }
            s.changed = (before.toString().split(", ") zip stage.now.toString().split(", ")).filter { it.first != it.second }.map { "${it.first} -> ${it.second}" }
            Composer.setTracer(object : CompositionTracer {
                override fun isTraceInProgress() = false
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {}
                override fun traceEventEnd() {}
            })
            s.again = count.toSortedMap()

            // ▲: the options, then "Diğer" and its list.
            stage.key(KeyEvent.KEYCODE_DPAD_UP); stage.until(3000, controls) { stage.chosen().isNotEmpty() }; stage.step(900, controls)
            val shown = stage.see("2-secenek")
            stage.text("Diğer")?.let { r -> s.glass = (3..40).map { lum(shown.getPixel(r.center.x.toInt() - 26, 54 + it)) }
                s.glassFoot = (46..72).map { lum(shown.getPixel(r.center.x.toInt() - 26, 54 + it)) - lum(shown.getPixel(r.center.x.toInt() - 70, 54 + it)) } }
            stage.text("Ses ve Altyazı")?.let { r ->
                s.nameWide = r.width
                s.nameAsHome = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui(stage.page).font(600); textSize = 26f }.measureText("Ses ve Altyazı")
            }
            s.namesLit = lit(shown)
            // (The list by its own steps, not by the clock: on a busy machine the remote stood elsewhere when OK came.)
            stage.key(KeyEvent.KEYCODE_DPAD_RIGHT); stage.until(3000, controls) { stage.chosen() == "Diğer" }
            stage.key(KeyEvent.KEYCODE_DPAD_CENTER); stage.until(3000, controls) { stage.text("Hız") != null }; stage.step(900, controls)
            s.list = stage.text("Hız"); s.namesUnderList = lit(stage.see("3-diger"))
            stage.key(KeyEvent.KEYCODE_BACK); stage.step(400)

            // Skipping with the controls away.
            val seek = { stage.playing { it.copy(showSeekOverlay = true) }; stage.time(48 * min, 124 * min) }
            stage.step(900, seek)
            s.barSeek = bar(stage.see("4-sarma"))
            s.timesSeek = listOfNotNull(stage.texts().filter { it.first == "48:00" }.maxByOrNull { it.second.top }?.second, stage.texts().firstOrNull { "kaldı" in it.first }?.second)

            // Sound and subtitles.
            stage.step(900) { stage.playing { it.copy(showAudioOverlay = true) } }
            s.channels = stage.texts().filter { it.first == "5.1" }.minByOrNull { it.second.top }?.second
            s.tick = stage.pictures().filter { it.first == "Seçili" }.minByOrNull { it.second.left }?.second
            s.panel = stage.text("Ses ayarları"); s.lastSubtitle = stage.texts().filter { it.first == "İngilizce" }.maxByOrNull { it.second.left }?.second
            stage.see("5-ses").let { b ->
                val l = stage.texts().minByOrNull { it.second.left }!!.second.left.toInt()
                fun warm(y: Int): Int { val c = b.getPixel(l, y); return Color.red(c) - Color.blue(c) }
                val top = stage.texts().minOf { it.second.top }.toInt()
                s.warmth = warm(top - 14) - warm(s.panel!!.bottom.toInt() + 30)
            }
            stage.step(400) { stage.playing() }

            // The opening is over, the film's giriş comes.
            stage.step(900) { stage.playing { it.copy(activeSkipInterval = SkipInterval(60.0, 140.0, "intro", "introdb")) } }
            s.skip = stage.texts().map { it.first }.filter { "tla" in it }
            stage.text("Girişi atla")?.let { r ->
                s.skipWide = r.width
                s.skipAsHome = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui(stage.page).font(600); textSize = 32f }.measureText("Girişi atla")
                s.skipLeft = r.left - 100
            }
            stage.see("6-atla")
            stage.step(500) { stage.playing() }

            // Paused: the logo in the middle from its first frame on.
            val pause = { stage.playing { it.copy(isPlaying = false, showPauseOverlay = true) } }
            val seen = ArrayList<Float>()
            val logos = { stage.pictures().filter { it.first == "Deneme Filmi" && it.second.width > 0 && it.second.height > 200 }.map { it.second.center.x } }
            stage.until(8_000, pause) { logos().isNotEmpty() }
            for (i in 0 until 40) { seen += logos(); pause(); stage.frame() }
            s.logoCentres = seen; stage.see("7-duraklat")
        } finally { stage.close(); logo.delete() }
        return s
    }

    companion object { private var seen: Seen? = null }
    private fun look(): Seen = seen ?: walk().also { seen = it }

    @Test fun aRestingButtonIsGlassNotWhite() = look().glass.let { g ->
        assertTrue("the button was found", g.isNotEmpty())
        assertTrue("glass lets the film through: $g", g.max() < 165)
        assertTrue("and still stands out from it: $g", g.max() > 60)
    }
    /** Home's glass (25 Aralık, "görünümleri eşlemediğimiz yer kalmamalı"): a sheen above, an even plate below. */
    @Test fun theGlassIsHomes() = look().run {
        assertTrue("its foot is lost in the film: $glassFoot", glassFoot.min() >= 10)
        assertTrue("no sheen: $glass", glass[8] > glass.last() + 4)
    }
    @Test fun theNamesAreInHomesLetters() = look().run { assertTrue("found", nameWide > 0); assertEquals(nameAsHome, nameWide, 2f) }
    @Test fun theListsCarryTheFilmsLight() = look().run { assertTrue("$warmth", warmth in 8..60) }
    @Test fun theColourAtTheFootHasNoEdge() = look().run { assertTrue("a step of $glowStep", glowStep <= 3) }
    @Test fun theAgeCardMakesRoomForTheClock() = look().run { assertTrue("the card stands under the clock ($underClock)", underClock <= 3) }
    @Test fun theListHangsUnderTheNames() = look().run {
        assertNotNull(list)
        assertTrue("the names stand elsewhere ($namesLit)", namesLit > 60)
        assertEquals("the names shine through over the list", 0, namesUnderList)
    }
    @Test fun theTickKeepsItsDistance() = look().run {
        assertNotNull("5.1", channels); assertNotNull("tick", tick)
        assertTrue("${tick!!.left - channels!!.right} px apart", tick!!.left - channels!!.right >= 16)
    }
    @Test fun theSoundPanelIsAsTallAsItsLists() = look().run {
        assertNotNull(panel); assertNotNull(lastSubtitle)
        assertTrue("${panel!!.top - lastSubtitle!!.bottom} px of nothing", panel!!.top - lastSubtitle!!.bottom < 200)
    }
    @Test fun skippingShowsTheSameBar() = look().run {
        assertNotNull(barUp); assertNotNull(barSeek)
        assertEquals("left end", barUp!!.left, barSeek!!.left, 1f)
        assertEquals("top", barUp!!.top, barSeek!!.top, 1f); assertEquals("foot", barUp!!.bottom, barSeek!!.bottom, 1f)
        assertEquals(2, timesUp.size); assertEquals(2, timesSeek.size)
        for (i in 0..1) { assertEquals("time $i, height", timesUp[i].top, timesSeek[i].top, 1f); assertEquals("time $i, end", timesUp[i].right, timesSeek[i].right, 1f) }
    }
    @Test fun thePausedLogoNeverJumps() = look().run {
        assertTrue("the logo came", logoCentres.size > 5)
        assertTrue("centres $logoCentres", logoCentres.all { abs(it - 960f) <= 2f })
    }
    @Test fun theSkipButtonSpeaksLeXia() = assertEquals(listOf("Girişi atla"), look().skip)
    @Test fun theSkipButtonStandsInLine() = look().run {
        assertEquals("home's letters", skipAsHome, skipWide, 3f)
        assertEquals("under the film's name and the bar", barUp!!.left, skipLeft, 12f)
    }

    @Test fun aRunningFilmDoesNotRebuildItsControls() = look().run {
        // Twenty ticks of the clock. (Once or twice is something the player heard from the net in that time; each part looks then.)
        assertTrue("$again, changed: $changed", again.all { (part, times) -> times <= if (part.endsWith("BarTimes")) 13 else 3 })
        assertTrue("the whole page of controls", again.filterKeys { it.endsWith("LeXiaPlayerControls") }.values.sum() <= 2)
    }
}
