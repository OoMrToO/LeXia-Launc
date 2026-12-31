package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import android.view.KeyEvent
import android.view.SurfaceView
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Görüntü": what is chosen is what the film's own picture covers on the screen, by the player's own way and at
 * once. LeXia's own ways of doing it (the picture moved to another surface in the middle of the film) turned the
 * owner's TV black; the original app's fits work there (26 Aralık). The film is 1920×800, the screen 1920×1080.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class PictureFitTest {
    private lateinit var st: PlayerStage

    @Before fun open() {
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()))
        assertTrue("the film never played", st.plays())
        assertTrue(st.until(20_000) { st.now.isPlaying && !st.now.isBuffering && !st.now.showControls })
    }

    @After fun close() { LeXiaPictureFit.shows = null; st.close() }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun all() = views(st.page.window.decorView)
    private fun frame() = all().first { it is AspectRatioFrameLayout }

    /** A frame as the TV draws one: a test's window never does by itself. */
    private fun draw() { st.page.window.decorView.viewTreeObserver.dispatchOnPreDraw(); st.frame(); Thread.sleep(3) }
    private fun draw(ms: Long) { var t = 0L; while (t < ms) { draw(); t += 16 } }
    /** Frames until [done]; the page's own waits run on the real clock, the TV's on the test's. */
    private fun drawUntil(done: () -> Boolean): Boolean { val end = System.currentTimeMillis() + 60_000; while (!done()) { if (System.currentTimeMillis() > end) return false; draw() }; return true }

    /** Where the picture lies on the screen, the frame's own scale counted. */
    private fun picture(): Pair<Int, Int> {
        val f = frame()
        val r = RectF(0f, 0f, f.width.toFloat(), f.height.toFloat()).also { f.matrix.mapRect(it); it.offset(f.left.toFloat(), f.top.toFloat()) }
        assertEquals("not in the middle: $r", 960f, r.centerX(), 1f)
        assertEquals("not in the middle: $r", 540f, r.centerY(), 1f)
        return Math.round(r.width()) to Math.round(r.height())
    }

    /** The lines of the list as it opened. */
    private var shown = emptyList<AspectMode>()

    /** The controls, "Görüntü" under the bar: on the fit chosen now. */
    private fun list() {
        assertTrue("the controls stayed", drawUntil { st.now.isPlaying && !st.now.showControls })
        for (key in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)) { st.key(key); st.step(400) }
        for (i in 0 until 6) { if (st.chosen().startsWith("Görüntü")) break; st.key(KeyEvent.KEYCODE_DPAD_RIGHT); st.step(200) }
        assertTrue(st.chosen(), st.chosen().startsWith("Görüntü"))
        draw(2_500)
        shown = LeXiaPictureFit.fits(st.now.aspectMode)
        st.key(KeyEvent.KEYCODE_DPAD_CENTER); st.step(500)
        assertTrue(st.chosen(), st.chosen().contains("Seçili"))
    }

    /** ▼ ▲ to a fit's line, OK; every fit the player goes through until the picture has settled. */
    private fun choose(mode: AspectMode): Set<AspectMode> {
        val lines = shown
        val steps = lines.indexOf(mode) - lines.indexOf(st.now.aspectMode)
        assertTrue("$mode is not in the list: $lines", mode in lines)
        repeat(Math.abs(steps)) { st.key(if (steps > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP); st.step(100) }
        st.key(KeyEvent.KEYCODE_DPAD_CENTER)
        val through = LinkedHashSet<AspectMode>()
        repeat(60) { through += st.now.aspectMode; draw(); through += st.now.aspectMode }
        return through
    }

    @Test fun everyFitIsThePicturesOwnAtOnce() {
        list()
        val should = linkedMapOf(
            AspectMode.CINEMA_ZOOM to (2554 to 1064), AspectMode.FULL_SCREEN to (2592 to 1080), AspectMode.STRETCH to (1920 to 1080),
            AspectMode.SLIGHT_ZOOM to (2208 to 920), AspectMode.ORIGINAL to (1920 to 800)
        )
        // "Yüksekliğe Sığdır" would be "Kırp" again, "Genişliğe Sığdır" the film as it is: no lines of their own.
        assertEquals(listOf(AspectMode.ORIGINAL, AspectMode.FULL_SCREEN, AspectMode.STRETCH, AspectMode.SLIGHT_ZOOM, AspectMode.CINEMA_ZOOM), shown)
        val surface = all().first { it is SurfaceView }
        for ((mode, size) in should) {
            assertEquals("the picture went through others", setOf(mode), choose(mode))
            // The frame's own height is a whole number of dots, so a dot or two either way.
            val now = picture()
            assertTrue("$mode: $now, not $size", Math.abs(now.first - size.first) <= 2 && Math.abs(now.second - size.second) <= 2)
            // The film stays on the picture it plays on: nothing of it is moved, hidden or put over it.
            assertTrue("$mode: the film's picture is another", all().first { it is SurfaceView } === surface && surface.visibility == View.VISIBLE)
            assertTrue("$mode: a picture of our own", all().none { it is TextureView })
            assertEquals("$mode", 1f, surface.scaleX, 0f)
            assertTrue(LeXiaPictureFit.status, LeXiaPictureFit.status.contains("${now.first}×${now.second} / ekran 1920×1080"))
            assertFalse("$mode: the note", LeXiaPictureFit.sameAsBefore.value || LeXiaPictureFit.measuring.value)
            assertTrue(st.now.isPlaying)
        }
    }

    /** "Sinema akıcılığı" turned the screen to the film's rate: a zoomed film is shown at the TV's usual one, Sığdır brings the film's back. */
    @Test fun aZoomedFilmIsShownAtTheUsualRate() {
        fun asked() = st.page.window.attributes.preferredDisplayModeId
        @Suppress("DEPRECATION") val film = st.page.windowManager.defaultDisplay.mode.modeId + 7
        st.page.window.attributes = st.page.window.attributes.apply { preferredDisplayModeId = film }
        draw(8_000)
        assertEquals("Sığdır keeps the film's own rate", film, asked())
        list(); choose(AspectMode.CINEMA_ZOOM)
        assertTrue("never the usual rate", drawUntil { asked() == 0 })
        assertTrue("the film waits for ever", st.until(5_000) { st.now.isPlaying })
        // The next episode asks for its own again.
        st.page.window.attributes = st.page.window.attributes.apply { preferredDisplayModeId = film + 1 }
        assertTrue("the next film stayed at its own", drawUntil { asked() == 0 })
        assertTrue("the film waits for ever", st.until(5_000) { st.now.isPlaying })
        list(); assertEquals(setOf(AspectMode.ORIGINAL), choose(AspectMode.ORIGINAL))
        assertEquals("at once: the list went dark at every step", 0, asked())
        assertTrue("the film's rate never came back", drawUntil { asked() == film + 1 })
        assertTrue("the film waits for ever", st.until(5_000) { st.now.isPlaying })
        // Paused by hand it stays so.
        st.event(com.nuvio.tv.ui.screens.player.PlayerEvent.OnPlayPause); draw(500)
        assertFalse(st.now.isPlaying)
    }
}
