package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The film's colour where it is used: read with its picture, and under the words of "İzle". */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class FilmColorUseTest {
    private val fetch = Img.fetch

    @After
    fun restore() {
        Img.fetch = fetch
        Img.start = null
        Img.clear()
    }

    private fun picture(c: Int, w: Int = 300, h: Int = 450) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    @Test
    fun aPicturesColourIsReadyBeforeItIsShown() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val blue = picture(Color.rgb(25, 60, 190))
        Img.start = { _, job -> job.run() }
        Img.fetch = { _, _, _, _ -> blue }
        assertFalse(Fx.accentKnown(blue))
        // Read (away from the screen); not shown yet, the main thread has not come to it.
        Img.load(a, "w342", "/p.jpg", 200, ImageView(a))
        assertTrue(Fx.accentKnown(blue))
        assertNotEquals(0, Fx.accent(blue))
    }

    @Test
    fun aLogoHasNoColourWorkedOut() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val logo = picture(Color.rgb(200, 30, 30), 500, 120)
        Img.start = { _, job -> job.run() }
        Img.fetch = { _, _, _, _ -> logo }
        Img.load(a, "w500", "/l.png", 300, ImageView(a), opaque = false)
        assertFalse(Fx.accentKnown(logo))
    }

    /** Its white words on a yellow film were hard to read: the button is as deep as they need, in the film's own hue. */
    @Test
    fun izleIsReadInEveryFilmsColour() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        for (film in listOf(Color.rgb(250, 225, 40), Color.rgb(25, 60, 190), Color.rgb(178, 16, 22), Color.rgb(60, 200, 120), 0)) {
            val c = if (film == 0) 0 else Fx.accent(picture(film))
            val b = HomeLook.play(ui, a, "İzle") { c }
            val colors = (b.background as GradientDrawable).colors!!
            assertEquals(2, colors.size)
            assertTrue("${Integer.toHexString(film)}: ${onWhite(colors[0])}", onWhite(colors[0]) >= 3.2)
            assertTrue("${Integer.toHexString(film)}: ${onWhite(colors[1])}", onWhite(colors[1]) >= 6.4)
        }
    }

    private fun onWhite(c: Int) = 1.05 / (Color.luminance(c) + 0.05)
}
