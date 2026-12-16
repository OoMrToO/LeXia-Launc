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
        val word = "Süperkalifrajilistikekspiyalidosyus"
        val size = HomeLook.fitSize(word, paint(), 400, 2, 80f)
        val p = paint().apply { textSize = size }
        assertTrue("not below 62%: $size", size >= 80f * 0.62f - 0.01f)
        assertTrue(size <= 80f * 0.62f + 0.01f || p.measureText(word) <= 400f)
    }

    @Test
    fun aWordTooWideAt74GoesSmallerUntilItFits() {
        val word = "Kırkikindiler"
        val p = paint().apply { textSize = 80f }
        // A width the word fits at 66% of its size but not at 74%.
        val width = (p.measureText(word) * 0.67f).toInt()
        val size = HomeLook.fitSize(word, paint(), width, 2, 80f)
        assertTrue("below 74%: $size", size < 80f * 0.74f)
        assertTrue("at least 62%: $size", size >= 80f * 0.62f - 0.01f)
        assertTrue("fits: $size", paint().apply { textSize = size }.measureText(word) <= width)
    }

    @Test
    fun manyWordsNeverGoBelow74() {
        val name = "Bir Zamanlar Anadolu'da Çok Uzun Bir Türkçe Film Adı 2: Dönüş ve Ötesi ve Daha Fazlası"
        val size = HomeLook.fitSize(name, paint(), 500, 2, 80f)
        assertEquals(80f * 0.74f, size, 0.01f)
    }

    @Test
    fun sameBreakingAsTheTitle() {
        val name = "Yüzüklerin Efendisi: Kralın Dönüşü"
        val size = HomeLook.fitSize(
            name, paint(), 900, 2, 80f, strategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY,
            hyphens = android.text.Layout.HYPHENATION_FREQUENCY_NORMAL
        )
        assertTrue(size <= 80f && size >= 80f * 0.74f - 0.01f)
    }
}
