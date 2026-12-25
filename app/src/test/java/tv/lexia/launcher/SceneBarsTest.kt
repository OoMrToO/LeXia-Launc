package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Kareler: the picture moves slowly closer between a film's black bars. It grew over them (the bars seemed to
 * move with it), and from the second scene on it lay over its own dark edges too (25 Aralık).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SceneBarsTest {
    @Before fun away() { Net.onlyHosts = listOf("http://127.0.0.1:9") }
    @After fun back() { Net.onlyHosts = null }

    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    @Test fun theBarsStandStillAndTheEdgesStayDark() {
        val film = Pick(
            title = "A", meta = "", overview = "", backdrop = "/a.jpg", reason = "", trailer = "", logo = "",
            imdb = 7.0, year = "2026", genres = listOf("Dram"), runtime = 100, poster = "", kind = "movie"
        )
        val host = Robolectric.buildActivity(Activity::class.java).setup().get()
        SceneActivity.open(host, listOf(film), 0)
        val page = Robolectric.buildActivity(SceneActivity::class.java, shadowOf(host).nextStartedActivity).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        val root = page.findViewById<ViewGroup>(android.R.id.content)
        val high = Math.round(1920 / 2.39f)
        val pics = views(root).filter { it is ImageView && it.width == 1920 && it.height == high }
        assertEquals(2, pics.size)
        // The second scene, at the end of its move.
        val pic = pics[0] as ImageView
        pic.setImageDrawable(ColorDrawable(Color.WHITE))
        pic.bringToFront()
        pic.alpha = 1f
        pic.scaleX = 1.08f
        pic.scaleY = 1.08f
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val shot = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(shot))
        val bar = (1080 - high) / 2
        assertEquals("the bar over it", 0, Color.red(shot.getPixel(960, bar - 12)))
        assertEquals("the bar under it", 0, Color.red(shot.getPixel(960, 1080 - bar + 12)))
        val middle = Color.red(shot.getPixel(960, 540))
        val corner = Color.red(shot.getPixel(20, 1080 - bar - 20))
        assertTrue("$corner in the corner, $middle in the middle", middle > 200 && corner < middle - 10)
    }
}
