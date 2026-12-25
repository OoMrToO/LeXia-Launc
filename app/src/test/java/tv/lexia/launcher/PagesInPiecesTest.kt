package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/** Sayfalar parça parça kurulur (24 Aralık): what shows comes first, and nothing is missing where the remote goes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PagesInPiecesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle(ms: Long) = repeat((ms / 16).toInt().coerceAtLeast(1)) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun film(n: Int, release: String = "", cast: List<CastMember> = emptyList(), similar: List<Pick> = emptyList()) = Pick(title = "Film $n", meta = "", overview = "Bir hikâye.", backdrop = "/arka$n.jpg", reason = "", trailer = "",
        logo = "", imdb = 7.0 + n % 20 / 10.0, year = "2024", genres = listOf(listOf("Dram", "Aksiyon", "Komedi", "Gerilim", "Macera")[n % 5], "Bilim-Kurgu"),
        runtime = 120, poster = "/afis$n.jpg", release = release, cast = cast, similar = similar, id = 900_000 + n)

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Fx.lite = false
        Fx.held = false
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        Prefs(app).watchlist = emptyList()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun wait(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok() && System.currentTimeMillis() < end) { idle(50); Thread.sleep(5) }
        assertTrue(what, ok())
    }

    private fun words(a: Activity) = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
    private fun field(a: Activity, name: String): Any? = a.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(a)

    private fun press(a: Activity, code: Int, dir: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        if (!a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))) a.window.decorView.findFocus()?.focusSearch(dir)?.requestFocus(dir)
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private val whole = film(1, cast = (1..14).map { CastMember("Oyuncu $it", "Rol $it", "") }, similar = (101..112).map { film(it) })
    private fun open() = Robolectric.buildActivity(DetailActivity::class.java,
        Intent(app, DetailActivity::class.java).putExtra("film", whole.toJson().toString())).setup()

    @Test fun aFilmsCastAndSimilarOnesAllCome() {
        val c = open()
        val a = c.get()
        assertEquals("not before the opening card", 0, words(a).count { it.matches(Regex("Oyuncu \\d+")) })
        wait("all came") { (1..14).all { "Oyuncu $it" in words(a) } && (101..112).all { "Film $it" in words(a) } }
        assertEquals(12, (field(a, "similarCards") as List<*>).size)
        a.finish(); c.pause().stop().destroy()
    }

    @Test fun detailsAtOnceShowsWhatTheScreenHolds() {
        val c = open()
        val a = c.get()
        press(a, KeyEvent.KEYCODE_DPAD_DOWN, View.FOCUS_DOWN)
        assertEquals(10, words(a).count { it.matches(Regex("Oyuncu \\d+")) })
        assertEquals(10, (field(a, "similarCards") as List<*>).size)
        a.finish(); c.pause().stop().destroy()
    }

    @Test fun theCalendarsLastDayIsThereWhenAskedFor() {
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val day = { n: Int -> iso.format(java.util.Date(System.currentTimeMillis() + n * 86_400_000L)) }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("soon", JSONArray().apply {
            (1..12).forEach { put(film(it, release = day(it)).toJson()) } }).toString())
        val c = Robolectric.buildActivity(CalendarActivity::class.java).setup()
        val a = c.get()
        val days = field(a, "dayRows") as Map<*, *>
        wait("the first days") { days.isNotEmpty() }
        assertTrue("${days.size} days at first", days.size < 12)
        a.javaClass.getDeclaredMethod("jumpTo", String::class.java).apply { isAccessible = true }.invoke(a, day(12))
        assertEquals(12, days.size)
        idle(500)
        assertEquals("Film 12", (field(a, "current") as CalendarActivity.Item).pick.title)
        a.finish(); c.pause().stop().destroy()
    }

    @Test fun homesRowsFillUpAndTheOneUnderTheRemoteFirst() {
        Prefs(app).setupDone = true
        Prefs(app).heroTrailer = false
        fun list(from: Int) = JSONArray().apply { (from until from + 20).forEach { put(film(it).toJson()) } }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("date", "2026-12-25").put("picks", list(1)).put("top10", list(21)).put("cinema", list(41)).toString())
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        fun row(name: String) = field(a, name) as ViewGroup
        wait("the first cards") { row("topRow").childCount > 0 }
        wait("all of them") { row("topRow").childCount == 20 && row("cinemaRow").childCount == 20 }
        assertEquals((41..60).map { "Film $it" }, (0 until 20).map { i -> views(row("cinemaRow").getChildAt(i)).filterIsInstance<TextView>().first { it.text.startsWith("Film ") }.text.toString() })
        a.finish(); c.pause().stop().destroy()
    }
}
