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

    @After fun back() { Fx.lite = false }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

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
        fits("Güncelleme geldi\nSürüm 260")
        capsule.progress("Hazırlanıyor", 260)
        fits("Güncelleme hazırlanıyor…\nSürüm 260")
        capsule.progress("İndiriliyor %42", 260)
        fits("Güncelleme indiriliyor\nSürüm 260  ·  %42")
        capsule.progress(Updater.READY_TEXT, 260)
        fits("Güncelleme hazır\nBirazdan kurulacak")
        capsule.progress("Tekrar dene", 260)
        fits("Güncelleme\nTekrar dene")
    }

    @Test fun comesInOnceThenStandsStill() {
        capsule.waiting(260)
        assertTrue(view.alpha < 1f)
        pass(2_000)
        assertEquals(1f, view.alpha)
        assertEquals(0f, view.translationX)
        val still = picture()
        // Asked again on every return to the home screen: no second entrance, nothing moving.
        capsule.waiting(260)
        assertEquals(1f, view.alpha)
        pass(500)
        assertTrue(still.sameAs(picture()))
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
        assertEquals(1f, view.alpha)
        assertEquals(C.INK, view.currentTextColor)
        assertEquals(Color.WHITE, picture().getPixel(view.width / 2, view.height / 2))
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
        assertEquals("Kuruluyor…\nSürüm 260", view.text.toString())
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
        assertEquals("Güncelleme indiriliyor\nSürüm 260  ·  %42", view.text.toString())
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

    @Test fun theRingFillsWithTheDownload() {
        fun green(): Int {
            val mark = view.compoundDrawables[0]
            val b = Bitmap.createBitmap(mark.bounds.width(), mark.bounds.height(), Bitmap.Config.ARGB_8888)
            mark.draw(Canvas(b))
            return (0 until b.width).sumOf { x -> (0 until b.height).count { y -> b.getPixel(x, y) == Color.parseColor("#34C759") } }
        }
        val filled = listOf("Hazırlanıyor", "İndiriliyor %25", "İndiriliyor %75", "Kuruluyor…").map { capsule.progress(it, 260); green() }
        assertEquals(0, filled[0])
        assertEquals(filled.sorted(), filled)
        assertEquals(4, filled.toSet().size)
    }
}
