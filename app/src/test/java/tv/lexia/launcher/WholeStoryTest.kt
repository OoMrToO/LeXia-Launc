package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * A film's story that does not fit its lines ends with a whole sentence, never in the middle of one ("… yıllar
 * sonra yeniden kar…"): on every page that writes it, as on the trailer page and the screensaver (24 Aralık).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class WholeStoryTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val first = "Uzak bir gezegende iki aile yıllar sonra yeniden karşı karşıya gelir."
    private val tale = "$first Eve dönen genç adam, babasının sakladığı mektupları bulur ve bütün şehrin sustuğu o gecenin gerçeğini " +
        "aramaya başlar, ama her kapının ardında başka bir yalan vardır. Zaman daralırken kimse kimseye güvenmez."

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
        val o = JSONObject().put("date", day())
        for (row in listOf("picks", "platforms", "top10", "cinema", "digital")) o.put(row, JSONArray((1..6).map { film(it).toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        PickFile.file(app).delete()
    }

    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    private fun film(n: Int) = Pick(
        title = "Film $n", meta = "", overview = tale, backdrop = "/f$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.0, year = "2026",
        genres = listOf("Dram"), runtime = 100, poster = "/p$n.jpg", id = 940_000 + n, release = day(), digital = day()
    )

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun settle(ms: Long = 700) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(2) }

    /** The story on the page, as it is read. */
    private fun told(a: Activity): String {
        val t = views(a.window.decorView).filterIsInstance<TextView>().first { it.isShown && it.text.startsWith("Uzak bir gezegende") }
        val l = t.layout
        assertEquals("cut off: ${t.text}", 0, (0 until l.lineCount).sumOf(l::getEllipsisCount))
        return t.text.toString()
    }

    private fun <T : Activity> open(page: Class<T>) = Robolectric.buildActivity(page).setup().get().also { settle() }
    private fun card(a: Activity) = views(a.window.decorView).first { it.isShown && it.isFocusable && it.getTag(R.id.lexia_pick) != null }.requestFocus()

    @Test fun kesfet() {
        // Its showcase is on "Diziler".
        val o = JSONObject().put("date", day())
        for (row in listOf("picks", "platforms", "top10")) o.put(row, JSONArray((1..6).map { film(it).toJson().put("type", "tv") }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val a = Robolectric.buildActivity(ExploreActivity::class.java, android.content.Intent(app, ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, "tv")).setup().get().also { settle() }
        // The words wait for the picture.
        settle(1_000)
        assertEquals("in the showcase", first, told(a))
        a.finish()
    }

    @Test fun haftaSonu() = open(WeekendActivity::class.java).let { a ->
        views(a.window.decorView).first { it.contentDescription == "Başla" }.performClick()
        settle(1_200)
        assertEquals(first, told(a))
        a.finish()
    }

    @Test fun afisDuvari() = open(PosterWallActivity::class.java).let { a -> card(a); settle(); assertEquals(first, told(a)); a.finish() }
}
