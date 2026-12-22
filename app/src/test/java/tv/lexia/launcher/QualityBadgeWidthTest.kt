package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TV photo, 21 Aralık: "1080p" stood as "108" on the trailer page, "4K" cut too. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class QualityBadgeWidthTest {
    private fun words(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun fourKShowsWhole() = check("4K", "UHD")

    @Test
    fun theWholeWordShowsInARowOfFacts() = check("1080p", "FULL HD")

    /** TV photo, 22 Aralık: on the glass in a poster's corner both ends were cut. */
    @Test
    fun onGlassNothingIsCut() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        val b = QualityBadges(a, ui, listOf(QualityBadges.Badge(R.drawable.ic_q_dv, "DOLBY", "VISION", QualityBadges.Tint.SUN)), ui.uf(1), 17f)
        b.setPadding(8, 5, 8, 5)
        b.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.AT_MOST))
        b.layout(0, 0, b.measuredWidth, b.measuredHeight)
        val box = b.getChildAt(0)
        assertTrue("empty", box.width > 0)
        assertTrue("cut left or top", box.left >= 8 && box.top >= 5)
        assertTrue("cut right or bottom", box.right <= b.width - 8 && box.bottom <= b.height - 5)
    }

    private fun check(big: String, small: String) {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        val row = ui.hbox()
        row.addView(ui.text("2026   ·   Animasyon, Bilim-Kurgu", 21, C.TEXT2, 500))
        val b = QualityBadges(a, ui, listOf(QualityBadges.Badge(R.drawable.ic_q_screen, big, small, QualityBadges.Tint.VIOLET)), ui.uf(1), 22f, gap = 20f)
        row.addView(b, ui.ll(ui.wrap, ui.wrap, left = 22))
        val head = ui.vbox()
        head.addView(row, ui.ll(ui.wrap, ui.wrap))
        a.setContentView(head)
        head.measure(View.MeasureSpec.makeMeasureSpec(1700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST))
        head.layout(0, 0, 1700, head.measuredHeight)
        for (t in words(b)) {
            val need = t.paint.measureText(t.text.toString())
            assertTrue("'${t.text}' is ${t.width} wide, needs $need", t.width + 1 >= need)
            assertTrue("'${t.text}' broke into lines", (t.layout?.lineCount ?: 1) == 1)
        }
    }
}
