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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/** Kullanıcı, 26 Aralık: "şu an sinemada diye yazan filmlerde izle butonu görünüyor". What is only in cinemas has no "İzle", on any page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CinemasTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private fun day(offset: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }
    private fun film(id: Int, more: JSONObject.() -> Unit = {}): Pick = Pick.from(JSONObject().put("type", "movie").put("id", id).put("title", "Film $id")
        .put("backdrop", "/s$id.jpg").put("poster", "/p$id.jpg").put("overview", "Konu").put("imdb", 7.5).put("release", day(-8)).put("genres", JSONArray(listOf("Dram"))).apply(more))!!

    private fun list(cinema: List<Pick>, picks: List<Pick> = cinema) {
        val o = JSONObject().put("date", day(0)).put("cinema", JSONArray(cinema.map { it.toJson() })).put("picks", JSONArray(picks.map { it.toJson() }))
            .put("top10", JSONArray(picks.map { it.toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
    }

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).run { setupDone = true; heroTrailer = false; weather = false }
    }

    @After fun tearDown() {
        list(emptyList())
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
    }

    private fun frames(n: Int) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(3) }
    private fun held(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)

    @Test fun whatIsOnlyInCinemas() {
        val inCinema = film(1)
        val alsoAtHome = film(2) { put("where", JSONArray(listOf("MUBI"))) }
        val digital = film(3) { put("digital", day(-1)) }
        val soonDigital = film(4) { put("digital", day(9)) }
        list(listOf(inCinema, alsoAtHome, digital, soonDigital))
        assertEquals(listOf("now", "", "", "now"), listOf(inCinema, alsoAtHome, digital, soonDigital).map { Cinemas.state(it) })
        // Not on the list: nothing says it is in cinemas.
        assertEquals("", Cinemas.state(film(5)))
        // Not out at all yet: a film, a series; a series' new season has its earlier ones.
        assertEquals("soon", Cinemas.state(film(6) { put("release", day(20)) }))
        assertEquals("soon", Cinemas.state(film(7) { put("type", "tv").put("release", day(20)).put("provider", "Apple TV+").put("added", day(20)) }))
        assertEquals("", Cinemas.state(film(8) { put("type", "tv").put("release", "2021-01-01").put("season_new", true).put("provider", "Apple TV+").put("added", day(20)) }))
        // The new day's list has it no more.
        list(emptyList())
        assertEquals("", Cinemas.state(inCinema))
    }

    @Test fun aSourceFoundOrWatchedMakesItWatchable() {
        val p = film(11)
        list(listOf(p))
        assertTrue(Cinemas.only(app, p))
        MediaPlaybackStore(app).markAvailable(p.key)
        assertFalse(Cinemas.only(app, p))
    }

    @Test fun theButtonsWords() {
        fun said(more: JSONObject.() -> Unit): String { val p = film(21, more); list(listOf(p)); return Cinemas.words(p) }
        val c = Calendar.getInstance().get(Calendar.YEAR)
        // The last 8 January there was: in the year's first week this year's is still to come (1 Ocak).
        val january = if (Calendar.getInstance().get(Calendar.DAY_OF_YEAR) < 8) c - 1 else c
        assertEquals("Vizyonda  ·  8 Ocak'tan beri", said { put("release", "$january-01-08") })
        assertEquals("Vizyonda  ·  13 Kasım'dan beri", said { put("release", "${c - 1}-11-13") })
        assertEquals("Şu an sinemalarda", said { put("release", "") })
        assertEquals("Yakında vizyonda  ·  5 Şubat", said { put("release", "${c + 1}-02-05") })
        // Coming to a platform, or a series: no cinema is told of.
        assertEquals("Yakında  ·  5 Şubat", said { put("release", "${c + 1}-02-05").put("provider", "Netflix").put("added", "${c + 1}-02-05") })
        assertEquals("Yakında  ·  5 Şubat", said { put("release", "${c + 1}-02-05").put("digital", "${c + 1}-02-05") })
        assertEquals("Yakında  ·  5 Şubat", said { put("release", "${c + 1}-02-05").put("type", "tv") })
    }

    @Test fun theHomeScreensFilm() {
        val p = film(31)
        list(listOf(p), (31..36).map { film(it) })
        val ctl = Robolectric.buildActivity(MainActivity::class.java).create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ctl.start().postCreate(null).resume().visible()
        frames(4)
        val home = ctl.get()
        fun play() = held(home, "heroPlay") as TextView
        fun show(q: Pick) {
            home.javaClass.getDeclaredField("picks").apply { isAccessible = true }.set(home, listOf(q, film(40)))
            home.javaClass.getDeclaredField("pickIndex").apply { isAccessible = true }.setInt(home, 0)
            home.javaClass.getDeclaredMethod("showPick").apply { isAccessible = true }.invoke(home)
            frames(130)
        }
        frames(200)
        show(p)
        assertTrue(play().text.toString(), play().text.startsWith("Vizyonda"))
        assertEquals("ŞU AN SİNEMADA", (held(home, "tagView") as TextView).text.toString())
        assertEquals("no play mark on it", null, play().compoundDrawables[0])
        play().performClick()
        assertEquals("DetailActivity", shadowOf(home).nextStartedActivity.component!!.className.substringAfterLast('.'))
        // A film to watch, and the same one once a source was found for it.
        show(film(33))
        assertEquals("İzle", play().text.toString())
        assertTrue(play().compoundDrawables[0] != null)
        MediaPlaybackStore(app).markAvailable(p.key)
        show(p)
        assertEquals("İzle", play().text.toString())
        play().performClick()
        assertEquals("MediaSourcePickerActivity", shadowOf(home).nextStartedActivity.component!!.className.substringAfterLast('.'))
        // The line under the greeting: in capitals, but a film's name in its own letters ("INVINCIBLE" was "İNVİNCİBLE").
        Prefs(app).movieNight = JSONObject().put("at", System.currentTimeMillis() + 3_600_000L).put("film", film(39) { put("title", "Invincible") }.toJson()).toString()
        val line = home.javaClass.getDeclaredMethod("smartLine", Calendar::class.java).apply { isAccessible = true }.invoke(home, Calendar.getInstance()) as String
        assertTrue(line, line.endsWith("  ·  Invincible"))
        assertEquals(line.substringBefore("  ·  ").uppercase(Locale("tr", "TR")), line.substringBefore("  ·  "))
        home.finish()
        frames(5)
    }

    @Test fun kesfetsShowcase() {
        val p = film(51)
        list(listOf(p), (51..56).map { film(it) })
        val ctl = Robolectric.buildActivity(ExploreActivity::class.java).create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ctl.start().postCreate(null).resume().visible()
        frames(120)
        val a = ctl.get()
        val stage = held(a, "stage") as ExploreStage
        val play = held(stage, "playBtn") as TextView
        stage.feature(listOf(p), "ÖNE ÇIKANLAR")
        frames(60)
        assertTrue(play.text.toString(), play.text.startsWith("Vizyonda"))
        play.performClick()
        assertEquals("DetailActivity", shadowOf(a).nextStartedActivity.component!!.className.substringAfterLast('.'))
        stage.feature(listOf(film(53)), "ÖNE ÇIKANLAR")
        frames(60)
        assertEquals("İzle", play.text.toString())
        a.finish()
        frames(5)
    }

    /** The film page's opening said "▶ Vizyonda" in the film's colour, and "İzle" on a series that has not begun. */
    @Test fun theFilmPagesOpening() {
        fun opening(p: Pick, then: (DetailActivity, TextView) -> Unit) {
            val i = android.content.Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString())
            val ctl = Robolectric.buildActivity(DetailActivity::class.java, i).create().start().postCreate(null).resume().visible()
            repeat(40) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
            then(ctl.get(), held(ctl.get(), "playBtn") as TextView)
            ctl.get().finish()
        }
        val p = film(61)
        list(listOf(p))
        opening(p) { _, b ->
            assertTrue(b.text.toString(), b.text.toString().startsWith("Vizyonda  ·  ") && b.text.toString().endsWith(" beri"))
            assertEquals(null, b.compoundDrawables[0])
        }
        opening(film(62) { put("type", "tv").put("release", day(20)).put("provider", "Apple TV+").put("added", day(20)) }) { _, b -> assertTrue(b.text.toString(), b.text.toString().startsWith("Yakında")) }
    }
}
