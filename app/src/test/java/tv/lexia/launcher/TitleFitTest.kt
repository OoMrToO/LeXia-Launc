package tv.lexia.launcher

import android.app.Application
import android.text.TextPaint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Long film names get a little smaller to fit their lines whole, never below 74%. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitleFitTest {
    private fun paint() = TextPaint(TextPaint.ANTI_ALIAS_FLAG)

    @Test
    fun shortNameKeepsItsSize() {
        assertEquals(80f, HomeLook.fitSize("Dune", paint(), 900, 2, 80f), 0.01f)
    }

    @Test
    fun longTurkishNameShrinksButNotTooFar() {
        val name = "Yüzüklerin Efendisi: Kralın Dönüşü ve Çok Uzun Bir Türkçe Başlık Denemesi"
        val size = HomeLook.fitSize(name, paint(), 900, 2, 80f)
        assertTrue("smaller than full: $size", size < 80f)
        assertTrue("at least 74%: $size", size >= 80f * 0.74f - 0.01f)
    }

    @Test
    fun oneLongWordIsNotBroken() {
        val size = HomeLook.fitSize("Süperkalifrajilistikekspiyalidosyus", paint(), 400, 2, 80f)
        val p = paint().apply { textSize = size }
        assertTrue(size == 80f * 0.74f || p.measureText("Süperkalifrajilistikekspiyalidosyus") <= 400f)
    }
}
