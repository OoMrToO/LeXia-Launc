package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
import java.time.LocalDate

/** Sinema Gecesi's moment, "Bu akşam bitir" in Kütüphanem and the names over "Yeni" (31 Aralık). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class NightAndLibraryTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun film(i: Int, day: String = "2026-01-10") = Pick(title = "Film $i", meta = "", overview = "Bir hikâye.", backdrop = "/b$i.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.8, year = "2026", genres = listOf("Dram"), runtime = 120, poster = "/p$i.jpg", kind = "movie", id = i, release = day)

    @Before fun ready() { Net.onlyHosts = listOf("http://127.0.0.1:9") }
    @After fun back() { Net.onlyHosts = null }

    private fun idle(ms: Long) = repeat((ms / 50).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(4) }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun words(v: View) = views(v).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString().trimEnd('.') }

    @Test fun theChosenOneStandsInTheLine() {
        val pool = (1..20).map { film(it) }
        repeat(60) {
            val line = CinemaPick.line(pool, pool[4], kotlin.random.Random(it))
            assertEquals(CinemaPick.MOST, line.distinctBy { p -> p.key }.size)
            assertTrue(line.indexOf(pool[4]) in 1 until line.lastIndex)
        }
        assertEquals(listOf(pool[0]), CinemaPick.line(listOf(pool[0]), pool[0]))
    }

    @Test fun theLightGoesByItselfAndAKeySkipsIt() {
        for (press in listOf(false, true)) {
            PickFile.file(app).writeText("{}"); CinemaNightActivity.open(Robolectric.buildActivity(android.app.Activity::class.java).get(), (1..20).map { film(it) }); shadowOf(app).clearNextStartedActivities()
            val c = Robolectric.buildActivity(CinemaNightActivity::class.java).setup()
            val root = c.get().window.decorView
            idle(100)
            assertTrue("Bu akşamın filmi" in words(root))
            if (press) {
                c.get().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
                c.get().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
                // Only on to the film: nothing was pressed under it.
                assertEquals(null, shadowOf(app).nextStartedActivity)
                idle(500)
            } else idle(4000)
            assertTrue("gone", "Bu akşamın filmi" !in words(root))
            assertTrue(words(root).any { it == "Bu filmi izle" })
            c.pause().stop().destroy()
        }
    }

    @Test fun nearlyOverFirst() {
        val min = 60_000L
        val store = MediaPlaybackStore(app)
        for ((i, at) in listOf(20L, 95L, 60L).withIndex()) {
            val f = film(i + 1)
            store.save(f.key, at * min, 125 * min); store.saveLast(f.key, f.key)
            WatchHistory(app).played(f)
        }
        val a = Robolectric.buildActivity(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "left")).setup().get()
        idle(3000)
        val said = words(a.window.decorView)
        val order = said.filter { it in setOf("Bu akşam bitir", "Yarım kalanlar", "Film 1", "Film 2", "Film 3", "Bitmesine 30 dk") }
        assertEquals(listOf("Bu akşam bitir", "Film 2", "Bitmesine 30 dk", "Film 3", "Yarım kalanlar", "Film 1"), order.dropWhile { it != "Bu akşam bitir" })
    }

    @Test fun newHasThreeParts() {
        fun of(days: Long) = newBand(film(1, LocalDate.now(java.time.ZoneId.of("Europe/Istanbul")).minusDays(days).toString()))
        assertEquals(listOf("Bu hafta", "Bu hafta", "Bu ay", "Bu ay", "Daha önce"), listOf(0L, 6L, 7L, 30L, 31L).map(::of))
    }

    /** Each part begins a row of its own, and no film is lost between them. */
    @Test fun theNamesStandOverTheirRows() {
        val today = LocalDate.now(java.time.ZoneId.of("Europe/Istanbul"))
        val films = (1..40).map { film(it, today.minusDays(if (it <= 8) 2 else if (it <= 17) 15 else 45).toString()) }
        PickFile.file(app).writeText(org.json.JSONObject().put("picks", org.json.JSONArray(films.map { it.toJson() })).toString())
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val a = Robolectric.buildActivity(ExploreActivity::class.java).setup().windowFocusChanged(true).get()
        idle(2500)
        a.window.decorView.findViewWithTag<View>("quick:new")!!.performClick()
        idle(6000)
        fun shown() = words(a.window.decorView).filter { it.startsWith("Film ") || it in setOf("Bu hafta", "Bu ay", "Daha önce") }
        val first = shown()
        assertEquals("Bu hafta", first[0])
        assertEquals(9, first.indexOf("Bu ay"))
        assertEquals(19, first.indexOf("Daha önce"))
        views(a.window.decorView).first { it is TextView && it.text.toString().endsWith("daha göster") }.let { t -> generateSequence(t) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick() }
        idle(6000)
        assertEquals(films.map { it.title }.toSet(), shown().filter { it.startsWith("Film ") }.toSet())
        assertEquals(3 + 40, shown().size)
    }
}
