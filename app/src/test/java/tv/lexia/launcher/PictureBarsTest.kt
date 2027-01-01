package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.media3.ui.AspectRatioFrameLayout
import com.nuvio.tv.ui.screens.player.AspectMode
import com.nuvio.tv.ui.screens.player.LeXiaPictureFit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Görüntü" on a film whose black bars are drawn into its 16:9 picture, as most are: "Kırp" and "Genişlet" did
 * nothing there (the owner, 27 Aralık: "çoğunda çalışmıyor"). The film is 1920×1080 with 138 lines of black above
 * and below; what it shows is told by the test, a picture is not decoded here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class PictureBarsTest {
    private var st: PlayerStage? = null
    private val stage get() = st!!

    private fun open(tall: Float?) {
        LeXiaPictureFit.shows = { if (tall == null) null else picture(tall) }
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/bantli.mkv")!!.toURI()))
        assertTrue("the film never played", stage.plays())
        assertTrue(stage.until(20_000) { stage.now.isPlaying && !stage.now.isBuffering && !stage.now.showControls })
    }

    @After fun close() { LeXiaPictureFit.shows = null; st?.close() }

    /** What the TV gives of the film: grain, and [tall] of its height between black lines. */
    private fun picture(tall: Float): IntArray {
        val bar = Math.round(270 * (1 - tall) / 2)
        return IntArray(480 * 270) { i -> val v = if (i / 480 in bar until 270 - bar) 60 + (i * 31) % 90 else 0; (255 shl 24) or (v shl 16) or (v shl 8) or v }
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun draw() { stage.page.window.decorView.viewTreeObserver.dispatchOnPreDraw(); stage.frame(); Thread.sleep(3) }
    private fun draw(ms: Long) { var t = 0L; while (t < ms) { draw(); t += 16 } }
    private fun drawUntil(done: () -> Boolean): Boolean { val end = System.currentTimeMillis() + 30_000; while (!done()) { if (System.currentTimeMillis() > end) return false; draw() }; return true }

    /** How large the whole frame, its bars too, is on the 1920×1080 screen. */
    private fun size(): Pair<Int, Int> = views(stage.page.window.decorView).first { it is AspectRatioFrameLayout }.let {
        Math.round(it.width * it.scaleX) to Math.round(it.height * it.scaleY)
    }

    private fun near(a: Pair<Int, Int>, b: Pair<Int, Int>) = Math.abs(a.first - b.first) <= 24 && Math.abs(a.second - b.second) <= 14

    /** "Görüntü" under the bar; what the list has. */
    private fun list(): List<AspectMode> {
        assertTrue("the controls stayed", drawUntil { stage.now.isPlaying && !stage.now.showControls })
        for (key in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)) { stage.key(key); stage.step(400) }
        for (i in 0 until 6) { if (stage.chosen().startsWith("Görüntü")) break; stage.key(KeyEvent.KEYCODE_DPAD_RIGHT); stage.step(200) }
        assertTrue(stage.chosen(), stage.chosen().startsWith("Görüntü"))
        draw(2_500)
        val lines = LeXiaPictureFit.fits(stage.now.aspectMode)
        stage.key(KeyEvent.KEYCODE_DPAD_CENTER); stage.step(500)
        assertTrue(stage.chosen(), stage.chosen().contains("Seçili"))
        return lines
    }

    private fun choose(lines: List<AspectMode>, mode: AspectMode) {
        val steps = lines.indexOf(mode) - lines.indexOf(stage.now.aspectMode)
        repeat(Math.abs(steps)) { stage.key(if (steps > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP); stage.step(100) }
        stage.key(KeyEvent.KEYCODE_DPAD_CENTER)
        draw(800)
        assertEquals(mode, stage.now.aspectMode)
    }

    @Test fun barsInThePictureAreFilled() {
        open(0.744f)
        val lines = list()
        assertEquals(listOf(AspectMode.ORIGINAL, AspectMode.FULL_SCREEN, AspectMode.STRETCH, AspectMode.SLIGHT_ZOOM, AspectMode.CINEMA_ZOOM), lines)
        for ((mode, should) in listOf(AspectMode.FULL_SCREEN to (2581 to 1452), AspectMode.STRETCH to (1920 to 1452), AspectMode.CINEMA_ZOOM to (2554 to 1436), AspectMode.ORIGINAL to (1920 to 1080))) {
            choose(lines, mode)
            assertTrue("$mode: ${size()}, not $should", near(size(), should))
            assertFalse("$mode", LeXiaPictureFit.sameAsBefore.value || LeXiaPictureFit.measuring.value)
            assertEquals("$mode", mode != AspectMode.ORIGINAL, LeXiaPictureFit.zoomed.value)
            assertTrue("a picture of our own", views(stage.page.window.decorView).none { it is TextureView })
        }
        assertFalse(LeXiaPictureFit.full.value)
        assertTrue(stage.now.isPlaying)
    }

    @Test fun aFilmWithoutBarsSaysSo() {
        open(1f)
        val lines = list()
        assertEquals(listOf(AspectMode.ORIGINAL, AspectMode.SLIGHT_ZOOM, AspectMode.CINEMA_ZOOM), lines)
        assertTrue(LeXiaPictureFit.full.value)
        choose(lines, AspectMode.CINEMA_ZOOM)
        assertTrue("${size()}", near(size(), 2554 to 1436))
    }

    /** "Kırp" kept for this film: while it loads there is nothing to see yet, which is not a TV hiding it. */
    @Test fun aKeptFitDoesNotJump() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        com.nuvio.tv.LeXiaNuvio.setAspectMode(app, AspectMode.FULL_SCREEN.name)
        LeXiaPictureFit.shows = { if (st?.now?.isPlaying == true) picture(1f) else null }
        val s = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/bantli.mkv")!!.toURI())).also { st = it }
        assertTrue("the film never played", s.plays())
        assertEquals(AspectMode.FULL_SCREEN, s.now.aspectMode)
        s.event(com.nuvio.tv.ui.screens.player.PlayerEvent.OnPlayPause); draw(5_000)
        assertFalse(s.now.isPlaying)
        assertTrue("jumped: ${size()}", near(size(), 1920 to 1080))
        s.event(com.nuvio.tv.ui.screens.player.PlayerEvent.OnPlayPause)
        assertTrue(drawUntil { s.now.isPlaying && LeXiaPictureFit.sameAsBefore.value })
        assertTrue("${size()}", near(size(), 1920 to 1080))
        // It has no bars: known the next time it opens.
        assertTrue(s.until(5_000) { !com.nuvio.tv.LeXiaFitRate.zooms(app, "tt0000001", AspectMode.FULL_SCREEN) })
    }

    /**
     * The screen went dark twice as a film with a fit of its own began: to the film's rate, and back for the fit. One
     * that opens zoomed leaves the screen alone; the setting in Ayarlar stays as it is.
     */
    private fun rate(kept: AspectMode, full: Boolean): String {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        com.nuvio.tv.LeXiaNuvio.setAspectMode(app, kept.name)
        if (full) com.nuvio.tv.LeXiaFitRate.learn(app, "tt0000001", true)
        open(if (full) 1f else 0.744f)
        assertEquals(kept, stage.now.aspectMode)
        // Not asked from here: the player writes its settings on this very thread.
        val asked = java.util.concurrent.CompletableFuture.supplyAsync { com.nuvio.tv.LeXiaNuvio.frameRateMatching(app) }
        assertTrue("the settings never answered", stage.until(10_000) { asked.isDone })
        assertTrue("the setting itself changed", asked.get())
        return stage.now.frameRateMatchingMode.name
    }

    @Test fun aPlainFilmHasItsRate() = assertEquals("START_STOP", rate(AspectMode.ORIGINAL, full = false))
    @Test fun aZoomLeavesTheScreen() = assertEquals("OFF", rate(AspectMode.CINEMA_ZOOM, full = true))
    @Test fun aFillLeavesTheScreen() {
        assertEquals("OFF", rate(AspectMode.FULL_SCREEN, full = false))
        assertTrue("never filled: ${size()}", drawUntil { near(size(), 2581 to 1452) })
    }

    /** Nothing to fill in this one: "Kırp" changes nothing, "Sinema akıcılığı" stays. */
    @Test fun aFullFilmKeepsItsRate() = assertEquals("START_STOP", rate(AspectMode.FULL_SCREEN, full = true))

    /** A TV that does not let the film be seen: the usual cinema film is taken, "Kırp" still does something. */
    @Test fun aTvThatShowsNothing() {
        open(null)
        val lines = list()
        assertTrue("$lines", AspectMode.FULL_SCREEN in lines)
        choose(lines, AspectMode.FULL_SCREEN)
        assertTrue("never filled: ${size()}", drawUntil { near(size(), 2581 to 1452) })
        assertTrue(LeXiaPictureFit.status, LeXiaPictureFit.status.contains("bant ölçülemedi"))
        assertTrue(stage.now.isPlaying)
    }

    /** What the TV hands out is too dark to read from beginning to end: "Kırp" does not measure for ever. */
    @Test fun aPictureTooDarkToRead() {
        open(0.744f)
        LeXiaPictureFit.shows = { IntArray(480 * 270) { i -> val v = 4 + (i * 31) % 14; (255 shl 24) or (v shl 16) or (v shl 8) or v } }
        val lines = list()
        choose(lines, AspectMode.FULL_SCREEN)
        assertTrue("never filled: ${size()}", drawUntil { near(size(), 2581 to 1452) })
        assertTrue(stage.now.isPlaying)
    }
}
