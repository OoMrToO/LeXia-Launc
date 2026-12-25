package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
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
import java.time.Duration

/** The update's note in the top bar (TV, 22 Aralık: "saçma bir çizgi çiziyor etrafında ve bu basit kalıyor"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-xhdpi", application = android.app.Application::class)
class UpdateCapsuleTest {
    private lateinit var capsule: UpdateCapsule
    private val view get() = capsule.view

    @Before fun open() {
        Fx.lite = false
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        capsule = UpdateCapsule(Ui(a))
        val row = LinearLayout(a)
        // Something else for the remote to be on.
        row.addView(View(a).apply { isFocusable = true; isFocusableInTouchMode = true }, LinearLayout.LayoutParams(50, 50))
        row.addView(view)
        a.setContentView(row, ViewGroup.LayoutParams(-1, -1))
        row.getChildAt(0).requestFocus()
    }

    @After fun back() {
        Fx.lite = false
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Its pictures are drawn on another thread; without them it does not come in. */
    private fun lit() {
        val end = System.nanoTime() + 20_000_000_000L
        while (view.tag != UpdateCapsule.LIT && System.nanoTime() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals("no light", UpdateCapsule.LIT, view.tag)
    }

    /** Frames come every 16 ms of the clock [pass] moves; by default each frame moves it itself and an animation is over at once. */
    private fun realFrames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    /** How visible the note is over the next moments. */
    private fun seen() = (1..12).map { pass(100); view.alpha }

    private fun picture(): Bitmap {
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.background.setBounds(0, 0, view.width, view.height)
        view.background.draw(Canvas(b))
        return b
    }

    private fun light(c: Int) = Color.red(c) + Color.green(c) + Color.blue(c)

    @Test fun noLineRoundTheGlass() {
        Fx.lite = true
        capsule.waiting(260)
        pass(2_000)
        val b = picture()
        val x = b.width / 2
        val inside = light(b.getPixel(x, 8))
        for (y in 1..7) assertTrue("row $y", light(b.getPixel(x, y)) <= inside + 12)
        val low = light(b.getPixel(x, b.height - 9))
        for (y in b.height - 8..b.height - 2) assertTrue("row $y", light(b.getPixel(x, y)) <= low + 12)
        // Nor a shadow seen through the glass as a ring.
        assertTrue(Outline().also { view.background.getOutline(it) }.isEmpty)
    }

    @Test fun twoLinesFitInEveryState() {
        fun fits(text: String) {
            pass(2_000)
            assertEquals(text, view.text.toString())
            assertEquals(text, 2, view.lineCount)
            assertTrue(text, view.layout.height <= view.height)
            for (i in 0..1) assertEquals(text, 0, view.layout.getEllipsisCount(i))
        }
        capsule.waiting(260)
        fits("Güncelleme geldi\nYeni sürüm hazır")
        capsule.progress("Hazırlanıyor", 260)
        fits("Güncelleme iniyor\nHazırlanıyor…")
        capsule.progress("İndiriliyor %42", 260)
        fits("Güncelleme iniyor\n%42")
        capsule.progress(Updater.READY_TEXT, 260)
        fits("Güncelleme indi\nBirazdan kurulacak")
        capsule.progress("Tekrar dene", 260)
        fits("Güncelleme durdu\nOK'e bas, yeniden dene")
        capsule.progress("Kuruluyor…", 260)
        fits("Kuruluyor\nLeXia yeniden açılacak")
    }

    @Test fun comesInOnceThenStandsStill() {
        capsule.waiting(260)
        assertTrue(view.alpha < 1f)
        lit()
        pass(4_000)
        assertEquals(1f, view.alpha)
        assertEquals(0f, view.translationX)
        val still = picture()
        // Asked again on every return to the home screen: no second entrance, nothing moving.
        capsule.waiting(260)
        assertEquals(1f, view.alpha)
        pass(500)
        assertTrue(still.sameAs(picture()))
    }

    /** How far the glass reaches in the middle row. */
    private fun reach(b: Bitmap) = (b.width - 1 downTo 0).first { Color.alpha(b.getPixel(it, b.height / 2)) > 60 }

    /** The lens lights up alone and its light opens the note (kullanıcı, 25 Aralık: Makinist ışığı). */
    @Test fun itOpensOutOfItsLens() {
        realFrames()
        capsule.waiting(260)
        lit()
        pass(200)
        assertTrue("${reach(picture())}", reach(picture()) < view.width * 0.6f)
        assertEquals(0, Color.alpha(view.currentTextColor))
        pass(4_000)
        assertTrue("${reach(picture())} ${view.width}", reach(picture()) > view.width - 10)
        assertEquals(C.TEXT, view.currentTextColor)
    }

    /** Gone and back while its light is still being drawn: it comes in all the same. */
    @Test fun itComesWhenItsLightIsReadyLater() {
        capsule.waiting(260)
        capsule.hide()
        capsule.waiting(260)
        lit()
        pass(4_000)
        assertEquals(1f, view.alpha)
        assertEquals(View.VISIBLE, view.visibility)
    }

    /** Under the remote it says what OK does, and the bar does not move for it. */
    @Test fun chosenItSaysWhatOkDoes() {
        capsule.waiting(260)
        pass(2_000)
        val wide = view.width
        view.isFocusableInTouchMode = true
        view.requestFocus()
        pass(2_000)
        assertEquals("Güncelleme geldi\nKurmak için OK'e bas", view.text.toString())
        assertEquals(wide, view.width)
        for (i in 0..1) assertEquals(0, view.layout.getEllipsisCount(i))
        (view.parent as ViewGroup).getChildAt(0).requestFocus()
        pass(500)
        assertEquals("Güncelleme geldi\nYeni sürüm hazır", view.text.toString())
        assertEquals(wide, view.width)
        // As wide in every state: the bar beside it stands still.
        for (say in listOf("Hazırlanıyor", "İndiriliyor %42", Updater.READY_TEXT, "Kuruluyor…", "Tekrar dene")) {
            capsule.progress(say, 260)
            pass(100)
            assertEquals(say, wide, view.width)
        }
    }

    /** The light runs along the glass with the download. */
    @Test fun theLightGoesAsFarAsTheDownload() {
        capsule.progress("İndiriliyor %20", 260)
        lit()
        pass(100)
        fun warm(x: Float) = picture().let { b -> (b.height / 4 until b.height * 3 / 4).sumOf { y -> light(b.getPixel((b.width * x).toInt(), y)) } / (b.height / 2) }
        val dark = warm(0.6f)
        capsule.progress("İndiriliyor %90", 260)
        assertTrue("$dark ${warm(0.6f)}", warm(0.6f) > dark + 25)
        capsule.progress("İndiriliyor %20", 260)
        assertEquals(dark, warm(0.6f))
    }

    /** The great number at its end turns from the version here to the new one. */
    @Test fun theNewVersionStandsAtItsEnd() {
        Fx.lite = true
        capsule.waiting(260)
        lit()
        pass(100)
        val first = picture()
        capsule.waiting(261)
        pass(100)
        assertFalse(first.sameAs(picture()))
        // Unknown yet: no number, and no room kept for one.
        val wide = view.minWidth
        capsule.progress("Hazırlanıyor", 0)
        assertTrue(view.minWidth < wide)
    }

    @Test fun leavingOrChoosingMidwayLeavesItWhole() {
        capsule.waiting(260)
        pass(100)
        capsule.rest()
        assertEquals(1f, view.alpha)
        assertEquals(0f, view.translationX)
        capsule.hide()
        capsule.waiting(260)
        pass(100)
        view.isFocusableInTouchMode = true
        assertTrue(view.requestFocus())
        assertEquals(C.INK, view.currentTextColor)
        lit()
        pass(4_000)
        assertEquals(1f, view.alpha)
        assertEquals(C.INK, view.currentTextColor)
        assertTrue(light(picture().getPixel(view.width * 6 / 10, 6)) > 740)
    }

    @Test fun leavingWhileInstallingStopsTheBreath() {
        realFrames()
        capsule.progress("Kuruluyor…", 260)
        pass(600)
        assertTrue("does not breathe", view.alpha < 1f)
        capsule.rest()
        assertEquals(1f, view.alpha)
        // Stopped, not only set back: nothing moves later either, the note still says the same.
        assertEquals(setOf(1f), seen().toSet())
        assertEquals("Kuruluyor\nLeXia yeniden açılacak", view.text.toString())
        assertEquals(View.VISIBLE, view.visibility)
        assertFalse(view.isFocusable)
    }

    /** Updater says "Kuruluyor…" once more when the file is handed over, maybe with another app in front by then. */
    @Test fun theSameWordsAgainDoNotStartItBehindAnotherApp() {
        realFrames()
        capsule.progress("Kuruluyor…", 260)
        pass(300)
        capsule.rest()
        capsule.progress("Kuruluyor…", 260)
        assertEquals(setOf(1f), seen().toSet())
        // A new try is a new installation: it breathes again.
        capsule.progress("Tekrar dene", 260)
        capsule.progress("Kuruluyor…", 260)
        assertTrue("does not breathe", seen().any { it < 1f })
        capsule.hide()
        assertEquals(1f, view.alpha)
    }

    @Test fun everyStateStillWorksAfterResting() {
        realFrames()
        capsule.progress("Kuruluyor…", 260)
        pass(600)
        capsule.rest()
        capsule.progress("İndiriliyor %42", 260)
        assertEquals("Güncelleme iniyor\n%42", view.text.toString())
        capsule.waiting(260)
        assertTrue(view.isFocusable)
        view.isFocusableInTouchMode = true
        assertTrue(view.requestFocus())
        assertEquals(C.INK, view.currentTextColor)
        view.clearFocus()
        assertEquals(C.TEXT, view.currentTextColor)
        pass(600)
        assertEquals(1f, view.alpha)
        capsule.hide()
        assertEquals(View.GONE, view.visibility)
        capsule.rest()
        assertEquals(View.GONE, view.visibility)
        assertEquals(1f, view.alpha)
    }

    @Test fun lightModeDoesNotBreathe() {
        realFrames()
        Fx.lite = true
        capsule.progress("Kuruluyor…", 260)
        assertEquals(setOf(1f), seen().toSet())
        capsule.rest()
        assertEquals(1f, view.alpha)
    }

    @Test fun lightModeDoesNotMove() {
        Fx.lite = true
        capsule.waiting(260)
        assertEquals(1f, view.alpha)
        assertEquals(0f, view.translationX)
    }

    @Test fun aButtonOnlyWhenThereIsSomethingToPress() {
        capsule.waiting(260)
        assertTrue(view.isFocusable)
        for (s in listOf("Hazırlanıyor", "İndiriliyor %42", Updater.READY_TEXT, "Kuruluyor…")) {
            capsule.progress(s, 260)
            assertFalse(s, view.isFocusable)
        }
        capsule.progress("Tekrar dene", 260)
        assertTrue(view.isFocusable)
        assertEquals(1f, view.alpha)
        capsule.hide()
        assertEquals(View.GONE, view.visibility)
    }
}
