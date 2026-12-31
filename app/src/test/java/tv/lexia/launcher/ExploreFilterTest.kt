package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.time.Duration

/**
 * 31 Aralık ("Çok kasıyor"): Keşfet narrowed to a platform or by "Süz" built its thirty cards before the first of them
 * showed, and built them again when TMDB's came. Now as on every other page: what shows at once, the rest a little later.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ExploreFilterTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** TMDB has nothing: on GitHub, where there is a key, it answered, and its real films came after the test's own. */
    @Before fun alone() {
        Net.together = Net.Together { addInterceptor { c ->
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(404).message("").body("".toResponseBody()).build()
        } }
    }
    @After fun restore() { Net.together = Net.Together() }

    private fun film(n: Int) = Pick(title = "Film $n", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 9.0 - n * 0.05, year = "2020", genres = listOf("Dram"), runtime = 100, poster = "/p$n.jpg", kind = "movie", id = 5000 + n, where = listOf("Netflix"))

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun field(a: ExploreActivity, n: String) = ExploreActivity::class.java.getDeclaredField(n).apply { isAccessible = true }

    private fun page(films: Int): ExploreActivity {
        Prefs(app).heroTrailer = false
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", JSONArray().apply { (0 until films).forEach { put(film(it).toJson()) } }).toString())
        val c = Robolectric.buildActivity(ExploreActivity::class.java, Intent(app, ExploreActivity::class.java).putExtra("where", "Netflix")).setup()
        c.windowFocusChanged(true)
        val a = c.get()
        val until = System.currentTimeMillis() + 20_000
        while (lines(a).isEmpty() && System.currentTimeMillis() < until) { Thread.sleep(5); idle(1) }
        // TMDB is asked where there is a key: its answer (nothing, [alone]) is waited for, so each look below is at a page that stands.
        while (field(a, "tmdbBusy").get(a) == true && System.currentTimeMillis() < until) { Thread.sleep(5); idle(1) }
        return a
    }

    private fun lines(a: ExploreActivity): List<LinearLayout> {
        val grid = field(a, "grid").get(a) as ViewGroup
        return (field(a, "cardsFrom").get(a) as Int until grid.childCount).mapNotNull { grid.getChildAt(it) as? LinearLayout }
    }

    private fun names(a: ExploreActivity) = lines(a).flatMap { l -> (0 until l.childCount).map { ((l.getChildAt(it).tag as? View)?.getTag(R.id.lexia_pick) as? Pick)?.title ?: "daha" } }

    @Test fun whatShowsComesAtOnceTheRestALittleLater() {
        val a = page(40)
        val now = names(a)
        assertTrue("hemen: ${now.size}", now.size in 7..14)
        idle(4_000)
        assertEquals((0 until 35).map { "Film $it" } + "daha", names(a))
        assertEquals(listOf(6, 6, 6, 6, 6, 6), lines(a).map { it.childCount })
    }

    @Test fun nothingIsMissingWhereTheRemoteGoes() {
        val a = page(40)
        for (r in 0 until 5) {
            val line = lines(a)[r]
            if (r < 4) assertEquals("satır $r", 6, line.childCount)
            assertTrue((line.getChildAt(0).tag as View).requestFocus())
            assertTrue("satır $r altında", r == 4 || lines(a)[r + 1].childCount > 0)
        }
        idle(4_000)
        assertEquals((0 until 35).map { "Film $it" } + "daha", names(a))
        // "daha göster": the five left go on in the same row, and the remote stands on the first of them.
        val more = lines(a).last().let { it.getChildAt(it.childCount - 1).tag as View }
        more.requestFocus()
        val went = ArrayList<String?>()
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> went.add((now?.getTag(R.id.lexia_pick) as? Pick)?.title) }
        more.performClick()
        // Straight there: it fell to the page's top on the way, and the page jumped.
        assertEquals(listOf("Film 35"), went.toList())
        idle(4_000)
        assertEquals((0 until 40).map { "Film $it" }, names(a))
    }

    /** TMDB's titles come while the last rows still wait: after the others, and one "daha" card at the end. */
    @Test fun whatTmdbBringsMeanwhileGoesAfterThem() {
        val a = page(25)
        (lines(a)[0].getChildAt(2).tag as View).requestFocus()
        val waiting = names(a).size
        assertTrue("$waiting", waiting < 25)
        ExploreActivity::class.java.getDeclaredMethod("addTmdb", List::class.java, Boolean::class.java).apply { isAccessible = true }
            .invoke(a, (100 until 110).map { film(it) }, false)
        idle(4_000)
        assertEquals((0 until 25).map { "Film $it" } + "daha", names(a))
        lines(a).last().let { it.getChildAt(it.childCount - 1).tag as View }.performClick()
        idle(4_000)
        assertEquals((0 until 25).map { "Film $it" } + (100 until 110).map { "Film $it" }, names(a))
    }

    /** "Daha fazla" brought nothing: it goes with the row it had to itself, and the remote stands on the last film. */
    @Test fun nothingMoreLeavesTheRemoteOnTheLastFilm() {
        val a = page(12)
        fun more() = ExploreActivity::class.java.getDeclaredMethod("addMoreCard").apply { isAccessible = true }.invoke(a)
        field(a, "tmdbDone").set(a, false)
        more()
        assertEquals(listOf(6, 6, 1), lines(a).map { it.childCount })
        (lines(a).last().getChildAt(0).tag as View).requestFocus()
        val went = ArrayList<String?>()
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> went.add((now?.getTag(R.id.lexia_pick) as? Pick)?.title) }
        field(a, "tmdbDone").set(a, true)
        ExploreActivity::class.java.getDeclaredMethod("addTmdb", List::class.java, Boolean::class.java).apply { isAccessible = true }.invoke(a, emptyList<Pick>(), true)
        assertEquals(listOf("Film 11"), went.toList())
        assertEquals(listOf(6, 6), lines(a).map { it.childCount })
    }
}
