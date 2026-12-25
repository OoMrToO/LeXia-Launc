package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/** The screensaver's words and logos (24 Aralık: "koruyucu ekran … daha iyi yapabilirsen okeyim"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SaverLooksTest {
    private val disk = Net.diskCache

    @Before fun ready() {
        Net.diskCache = File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "saver").apply { mkdirs() }
    }

    @After fun restore() {
        Img.clear()
        Net.diskCache = disk
    }

    /** A white logo [ratio] times as wide as it is high, on disk at every size TMDB has. */
    private fun logo(ratio: Float): String {
        val path = "/logo$ratio.png"
        for ((size, w) in listOf("w300" to 300, "w500" to 500, "w780" to 780, "w1280" to 1280)) {
            val png = ByteArrayOutputStream()
            Bitmap.createBitmap(w, (w / ratio).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, png)
            val url = "https://image.tmdb.org/t/p/$size$path"
            File(Net.diskCache, url.hashCode().toUInt().toString(16) + "_" + url.length).writeBytes(png.toByteArray())
        }
        return path
    }

    private fun film(logo: String) = Pick(
        title = "Kış Uykusu", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = logo,
        imdb = 8.0, year = "2014-06-13", genres = listOf("Dram"), runtime = 196, id = 265169
    )

    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (done()) return true
            Thread.sleep(5)
        }
        return false
    }

    /** [ratio]'s logo in [view], as it is drawn. */
    private fun drawn(view: FrameLayout, ratio: Float): RectF {
        val logo = view.javaClass.getDeclaredField("logo").apply { isAccessible = true }.get(view) as ImageView
        assertTrue("$ratio: its logo", until(8_000) { logo.visibility == View.VISIBLE && logo.drawable != null && logo.width > 1 })
        return RectF(logo.drawable.bounds).also { logo.imageMatrix.mapRect(it) }
    }

    /** On "Sıradaki" and over the trailer: a long thin logo is no thread beside a square one, and none is smaller than it was. */
    @Test fun everyLogoIsAsStrongAsTheNext() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        fun check(name: String, wide: Float, tall: Float, up: (Ui, Pick) -> FrameLayout) {
            val ui = Ui(a)
            val areas = listOf(1f, 2f, 3.7f, 6f, 9f).mapNotNull { ratio ->
                val d = drawn(up(ui, film(logo(ratio))).also { a.setContentView(it) }, ratio)
                val old = minOf(ui.uf(1) * wide, ui.uf(1) * tall * ratio)
                assertTrue("$name $ratio: ${d.width()}×${d.height()}, was $old wide", d.width() >= old - 2f)
                (d.width() * d.height()).takeIf { ratio in 2f..6f }
            }
            assertTrue("$name: $areas", areas.min() > areas.max() * 0.65f)
        }
        // (620 wide, of a file of 500.)
        check("Sıradaki", 500f, 170f) { ui, p -> SaverNextCard(a, ui).also { it.show(p, null, false) } }
        check("over the trailer", 230f, 46f) { ui, p -> SaverNowTag(a, ui).also { it.prepare(p); it.up(0) } }
    }
}
