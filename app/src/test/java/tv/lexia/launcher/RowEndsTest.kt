package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A row's ends (25 Aralık): what goes past them fades out softly and is gone. It used to fade at the row's padding and
 * then show again as a bright strip: on the right (TV photo, 22 Aralık) and, wider, on the left as far as the screen's edge.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class RowEndsTest {
    private lateinit var a: Activity
    private lateinit var row: GlideRow
    private lateinit var line: LinearLayout

    @Before fun setUp() { Fx.lite = false }
    @After fun tearDown() { Fx.lite = false }

    /** Twelve white cards side by side on black, the row a little in from the screen's sides and with room at its ends, as pages have it. */
    private fun page() {
        a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        line = ui.hbox().apply { clipChildren = false; clipToPadding = false }
        repeat(12) { line.addView(View(a).apply { background = ColorDrawable(Color.WHITE) }, LinearLayout.LayoutParams(300, 200)) }
        row = GlideRow(a).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; setPadding(30, 44, 30, 10); Fx.softEdges(this, ui); addView(line) }
        val page = FrameLayout(a).apply { clipChildren = false; clipToPadding = false }
        page.addView(row, FrameLayout.LayoutParams(1920 - 160, -2).apply { leftMargin = 80; topMargin = 300 })
        a.setContentView(page)
        a.window.decorView.setBackgroundColor(Color.BLACK)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** How bright the screen is across the row, at [y] down it. */
    private fun across(y: Int = 144): List<Int> = picture().let { b -> (0 until 1920).map { Color.red(b.getPixel(it, 300 + y)) } }

    /** The screen as the TV draws it (on a plain canvas a row's fading ends come out black). */
    private fun picture(idle: Boolean = true): Bitmap {
        val main = android.os.Looper.getMainLooper()
        if (idle) org.robolectric.Shadows.shadowOf(main).idle()
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(a.window, b, { assertEquals(android.view.PixelCopy.SUCCESS, it) }, android.os.Handler(main))
        org.robolectric.Shadows.shadowOf(main).idle()
        return b
    }

    @Test fun halfwayBothEndsFadeOutAndStayOut() {
        page()
        row.scrollTo(900, 0)
        for (y in listOf(144, 50, 240)) {
            val seen = across(y)
            assertEquals(255, seen[960])
            assertTrue("dark outside the row: ${seen.take(80).max()} ${seen.takeLast(80).max()}", seen.take(80).max() == 0 && seen.takeLast(80).max() == 0)
            val left = seen.subList(80, 260)
            val right = seen.subList(1660, 1840).reversed()
            for (end in listOf(left, right)) {
                assertTrue("it comes up from nothing: ${end.first()}", end.first() < 20)
                assertTrue("only ever brighter going in: $end", end.zipWithNext { p, q -> q - p }.min() >= -2)
                assertTrue("softly: $end", end.zipWithNext { p, q -> q - p }.max() < 12)
                assertEquals(255, end.last())
            }
        }
    }

    /** At its beginning and at its end there is nothing further: the card there stands whole, and its glow is not cut. */
    @Test fun atTheEndsNothingIsTakenAway() {
        page()
        val first = line.getChildAt(0)
        first.translationX = -60f
        across().let { assertTrue("${it.subList(50, 200)}", it.subList(50, 200).min() == 255) }
        assertTrue("the other end fades", across()[1838] < 20)
        first.translationX = 0f
        row.scrollTo(100_000, 0)
        val last = line.getChildAt(11)
        last.translationX = 60f
        across().let { assertTrue("${it.subList(1700, 1869)}", it.subList(1700, 1869).min() == 255) }
        assertTrue("the other end fades", across()[82] < 20)
    }

    /** Coming to the end the fade goes, little by little. */
    @Test fun nearTheEndTheFadeGoes() {
        page()
        val whole = line.width + 60 - row.width
        val dark = (0..120 step 10).map { row.scrollTo(whole - it, 0); across().subList(1640, 1840).count { v -> v < 128 } }
        // (30: the room it keeps there.) Never faster than the row itself.
        assertTrue("$dark", dark.first() == 30 && dark.last() in 55..65 && dark.zipWithNext { p, q -> kotlin.math.abs(q - p) }.max() <= 10)
    }

    /** What it glides by is on the screen in the same frame, not one later. */
    @Test fun noFrameLate() {
        page()
        across()
        line.getChildAt(4).background = ColorDrawable(Color.RED)
        across()
        row.scrollTo(1000, 0)
        // The fifth card: 110 + 1200 - 1000.
        val b = picture(idle = false)
        assertEquals(Color.RED, b.getPixel(460, 444))
        assertEquals(Color.WHITE, b.getPixel(660, 444))
    }

    @Test fun lightModeHasPlainEnds() {
        Fx.lite = true
        page()
        row.scrollTo(900, 0)
        assertEquals(255, across()[120])
    }
}
