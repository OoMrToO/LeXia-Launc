package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * "Yerli TV": the same series stands in several rows with another line in each ("yarın  ·  5. bölüm"
 * to come, "dün  ·  4. bölüm" aired). A card made later than its row (24 Aralık) would wear the last row's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class YerliCardLinesTest {
    private val kept = YerliTv.shows
    private val shows = YerliTv::class.java.getDeclaredField("shows").apply { isAccessible = true }

    @After fun tearDown() { Net.onlyHosts = null; shows.set(YerliTv, kept) }

    private fun settle(n: Int = 40) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun date(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    @Test fun eachRowKeepsItsOwnLine() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val list = (1..12).map { i ->
            val p = Pick(title = "Dizi $i", meta = "", overview = "", backdrop = "/b$i.jpg", reason = "", trailer = "", logo = "", imdb = 7.0, year = "2026",
                genres = listOf("Dram"), runtime = 0, poster = "/p$i.jpg", kind = "tv", id = 7_000 + i)
            YerliTv.Show(p, "atv", Episodes.Next(date(-2), 1, 4), Episodes.Next(date(5), 1, 5), date(-30))
        }
        shows.set(YerliTv, list)
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", JSONArray().apply { list.forEach { put(it.pick.toJson()) } }).toString())
        val c = Robolectric.buildActivity(ExploreActivity::class.java).setup()
        settle(60)
        views(c.get().window.decorView).first { it.tag == "tab:yerli" }.apply { requestFocus() }.performClick()
        settle(80)
        val grid = ExploreActivity::class.java.getDeclaredField("grid").apply { isAccessible = true }.get(c.get()) as ViewGroup
        fun texts(title: String): List<String> {
            val at = (0 until grid.childCount).first { (views(grid.getChildAt(it)).firstOrNull { v -> v is TextView } as? TextView)?.text?.toString() == title }
            return views(grid.getChildAt(at + 1)).filterIsInstance<TextView>().map { it.text.toString() }.filter { "bölüm" in it }
        }
        val aired = texts("Bu hafta kanallarda yayınlananlar")
        assertEquals("$aired", 12, aired.size)
        assertTrue("$aired", aired.all { "4. bölüm" in it })
        val starting = texts("Yeni başlayanlar")
        assertTrue("$starting", starting.size == 12 && starting.all { "5. bölüm" in it })
        c.pause().stop().destroy()
    }
}
