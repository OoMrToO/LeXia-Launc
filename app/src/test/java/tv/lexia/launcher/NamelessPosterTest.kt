package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.widget.ImageView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * 25 Aralık: a film TMDB has no poster of stood in its row as an empty grey card. It gets one made of its own scene with
 * its name on it, as a real one has; without a scene the name alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class NamelessPosterTest {
    private val realFetch = Img.fetch
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val blue = Bitmap.createBitmap(780, 439, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 110, 210)) }

    @Before fun setUp() { Net.onlyHosts = listOf("http://127.0.0.1:9"); Img.clear() }
    @After fun tearDown() { Img.fetch = realFetch; Img.clear(); Net.onlyHosts = null }

    private fun film(poster: String = "", backdrop: String = "/s1.jpg", title: String = "Uzun Yolun Sonundaki Ev") = Pick(
        title = title, meta = "", overview = "", backdrop = backdrop, reason = "", trailer = "", logo = "", imdb = 7.0, year = "2026",
        genres = listOf("Dram"), runtime = 100, poster = poster, id = 77
    )

    private fun shown(p: Pick, view: ImageView? = null): Pair<ImageView, Bitmap?> {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = view ?: ImageView(a)
        Img.poster(a, Ui(a), p, 240, v)
        repeat(100) { if (Img.bitmapOf(v) == null) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(10) } }
        return v to Img.bitmapOf(v)
    }

    /** How many pixels of [b] between two heights (parts of it) are nearly white: its letters. */
    private fun letters(b: Bitmap, from: Float, to: Float): Int {
        var n = 0
        for (y in (b.height * from).toInt() until (b.height * to).toInt()) for (x in 0 until b.width) b.getPixel(x, y).let { if (Color.red(it) > 225 && Color.green(it) > 225 && Color.blue(it) > 225) n++ }
        return n
    }

    @Test fun itsSceneWithItsName() {
        Img.fetch = { u, _, _, _ -> asked += u; if ("s1" in u) blue else null }
        val b = shown(film()).second
        assertNotNull("an empty card", b)
        assertEquals("a poster's shape", 1.5f, b!!.height / b.width.toFloat(), 0.02f)
        val top = b.getPixel(b.width / 2, b.height / 8)
        assertTrue("its scene: ${Integer.toHexString(top)}", Color.blue(top) > Color.red(top) + 60)
        assertTrue("its name: ${letters(b, 0.45f, 0.85f)}", letters(b, 0.45f, 0.85f) > 400)
        assertEquals("room under it for the marks", 0, letters(b, 0.86f, 1f))
        // The longest word stands whole, inside the edges.
        for (y in 0 until b.height) for (x in listOf(0, 3, b.width - 4, b.width - 1)) assertTrue(Color.red(b.getPixel(x, y)) < 225)
    }

    @Test fun withoutASceneItsNameAlone() {
        Img.fetch = { _, _, _, _ -> null }
        val b = shown(film(backdrop = "", title = "Muvaffakiyetsizleştiricileştiriveremeyebileceklerimizden")).second
        assertNotNull(b)
        assertTrue(letters(b!!, 0.3f, 0.85f) > 200)
    }

    @Test fun aRealPosterStays() {
        val real = Bitmap.createBitmap(342, 513, Bitmap.Config.ARGB_8888)
        Img.fetch = { u, _, _, _ -> asked += u; if ("p1" in u) real else blue }
        assertSame(real, shown(film(poster = "/p1.jpg")).second)
        assertTrue("nothing else is read: $asked", asked.none { "s1" in it })
    }

    /** The poster did not come (no connection): the name for now, and asked again the next time. */
    @Test fun oneThatDidNotComeIsAskedAgain() {
        Img.fetch = { u, _, _, _ -> asked += u; null }
        assertNotNull(shown(film(poster = "/p1.jpg")).second)
        val real = Bitmap.createBitmap(342, 513, Bitmap.Config.ARGB_8888)
        Img.fetch = { u, _, _, _ -> if ("p1" in u) real else null }
        assertSame(real, shown(film(poster = "/p1.jpg")).second)
    }
}
