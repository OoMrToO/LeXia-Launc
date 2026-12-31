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

    /** "İzle" is LeXia's lime over every film (31 Aralık): its words are dark and read on it, chosen or not. */
    @Test
    fun izleIsReadInItsOwnColour() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        for (film in listOf(Color.rgb(250, 225, 40), Color.rgb(25, 60, 190), 0)) {
            val b = HomeLook.play(ui, a, "İzle") { film }
            val words = Color.luminance(b.currentTextColor)
            val ground = Color.luminance((b.background as GradientDrawable).color?.defaultColor ?: C.LIME)
            assertTrue("$words on $ground", (ground + 0.05) / (words + 0.05) >= 7)
        }
    }
}
