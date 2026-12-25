package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Film dokusu (25 Aralık): the film print's grain is in the big pictures themselves, put in once as they are read. It
 * was a layer of its own over the whole screen, painted again on every frame, and so only for the roomiest TVs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class FilmGrainTest {
    private val dir by lazy { File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "doku") }

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Net.diskCache = dir
        Fx.lite = false
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        Net.diskCache = null
        dir.deleteRecursively()
        Fx.lite = false
    }

    /** A picture of one [colour] all over, as if downloaded, read for a view [asked] wide. */
    private fun read(colour: Int, w: Int = 1920, h: Int = 1080, asked: Int = 1920, opaque: Boolean = true): Bitmap {
        val url = "https://image.tmdb.org/t/p/original/doku$colour-$w.png"
        dir.mkdirs()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour); setHasAlpha(!opaque) }
        File(dir, url.hashCode().toUInt().toString(16) + "_" + url.length).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Net.bitmap(url, asked, opaque)!!
    }

    /** How far the picture's green lies from [was] on average, and how much it varies from place to place. */
    private fun texture(b: Bitmap, was: Int): Pair<Double, Double> {
        val px = IntArray(160 * 160).also { b.getPixels(it, 0, 160, 20, 20, 160, 160) }.map { Color.green(it) - was }
        val mean = px.average()
        return mean to sqrt(px.sumOf { (it - mean) * (it - mean) } / px.size)
    }

    @Test fun aBigPictureHasItAndIsNoLighterOrDarker() {
        // Most in the middle tones, as on a print.
        for ((grey, much) in mapOf(0 to 0.0..0.0, 24 to 0.2..1.2, 110 to 1.5..3.5, 220 to 0.3..1.8, 255 to 0.0..0.0)) {
            val (off, varies) = texture(read(Color.rgb(grey, grey, grey)), grey)
            assertTrue("$grey: barely there: $varies", varies in much)
            assertTrue("$grey: off by $off", abs(off) < 0.7)
        }
    }

    @Test fun aPosterHasNone() = assertEquals(0.0, texture(read(Color.GRAY, 500, 750, 180), Color.green(Color.GRAY)).second, 0.0)

    /** A logo is not a photograph. */
    @Test fun norAnythingSeeThrough() = assertEquals(0.0, texture(read(Color.GRAY, opaque = false), Color.green(Color.GRAY)).second, 0.0)

    @Test fun norInLightMode() {
        Fx.lite = true
        assertTrue(texture(read(Color.GRAY), Color.green(Color.GRAY)).second < 0.3)
    }
}
