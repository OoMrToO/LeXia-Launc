package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** 21 Aralık: özel gün satırı, Filmin havası, Listem'de süzme, fragman akışı, "Dönüşümlü", açılan afiş. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SixFeaturesTest {
    private fun film(
        n: Int, kind: String = "movie", genres: List<String> = listOf("Dram"), runtime: Int = 100,
        imdb: Double = 7.0, trailer: String = "AAAAAAAAAA$n"
    ) = Pick(
        title = "Film $n", meta = "", overview = "", backdrop = "", reason = "", trailer = trailer, logo = "",
        imdb = imdb, year = "2020", genres = genres, runtime = runtime, id = 1000 + n, kind = kind, poster = "/p$n.jpg"
    )

    // ---------- Özel gün satırı ----------

    @Test fun yilbasiComesAndGoesByTheDate() {
        assertNull(SpecialDays.on(1130))
        assertEquals("newyear", SpecialDays.on(1201)?.id)
        assertEquals("newyear", SpecialDays.on(1231)?.id)
        assertEquals("newyear", SpecialDays.on(101)?.id)
        assertNull(SpecialDays.on(102))
        assertEquals("valentine", SpecialDays.on(214)?.id)
        assertNull(SpecialDays.on(215))
        assertEquals("halloween", SpecialDays.on(1031)?.id)
        assertNull(SpecialDays.on(1101))
    }

    @Test fun theDayIsTurkeys() {
        // 1 Ocak 21:30 UTC is already 2 Ocak in Turkey.
        val at = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(2027, 0, 1, 21, 30) }.timeInMillis
        assertNull(SpecialDays.now(at))
        assertEquals("newyear", SpecialDays.now(at - 60 * 60_000L)?.id)
    }

    @Test fun theRowLeavesOutWatchedAndLeansToTaste() {
        val films = (1..10).map { film(it, genres = listOf(if (it == 9) "Komedi" else "Dram")) }
        val row = SpecialDays.row(films, setOf(films[0].key)) { if ("Komedi" in it.genres) 1.8 else 0.8 }
        assertFalse(films[0] in row)
        assertEquals(9, row.size)
        assertTrue(row.indexOf(films[8]) < 8)
    }

    // ---------- Filmin havası ----------

    @Test fun theFirstGenreWithAnAirDecides() {
        assertEquals(FilmMood.Kind.FOG, FilmMood.of(listOf("Gerilim", "Korku", "Bilim-Kurgu")))
        assertEquals(FilmMood.Kind.STARS, FilmMood.of(listOf("Bilim-Kurgu")))
        assertEquals(FilmMood.Kind.EMBERS, FilmMood.of(listOf("Savaş")))
        assertEquals(FilmMood.Kind.LIGHTS, FilmMood.of(listOf("Komedi", "Romantik")))
        assertNull(FilmMood.of(listOf("Komedi", "Aile")))
    }

    @Test fun itFadesInAndOutAndEnds() {
        assertEquals(0f, FilmMood.strength(0, 0, FilmMood.FADE_MS), 0f)
        assertEquals(1f, FilmMood.strength(5_000, 0, FilmMood.FADE_MS), 0f)
        assertEquals(0f, FilmMood.strength(FilmMood.RUN_MS + FilmMood.FADE_MS, FilmMood.RUN_MS, FilmMood.FADE_MS), 0f)
        // Left while still coming up: from what it was, never brighter.
        assertTrue(FilmMood.strength(760, 750, 450) <= 0.5f)
    }

    @Test fun aHeavyTvIsToldFromASmoothOne() {
        assertFalse(FilmMood.heavy(39, 39))
        assertFalse(FilmMood.heavy(80, 10))
        assertTrue(FilmMood.heavy(80, 11))
    }

    @Test fun particlesStayNearThePicture() {
        for (v in listOf(-5000f, -1f, 0f, 900f, 99_999f)) assertTrue(FilmMood.wrap(v, 900f, 20f) in -20f..920f)
    }

    // ---------- Listem ----------

    private val list = listOf(
        film(1, runtime = 80, imdb = 6.0), film(2, kind = "tv", runtime = 45, imdb = 9.0),
        film(3, genres = listOf("Korku", "Dram"), runtime = 0, imdb = 8.0), film(4, genres = listOf("Korku"), runtime = 89, imdb = 7.5)
    )

    @Test fun listemIsUntouchedUntilAsked() {
        assertFalse(ListSift().any)
        assertEquals(list, ListSift().of(list, emptyMap()))
    }

    @Test fun listemSifts() {
        assertEquals(listOf(list[1]), ListSift(kind = "tv").of(list, emptyMap()))
        // An unknown length and a series' episode length are not "short films".
        assertEquals(listOf(list[0], list[3]), ListSift(short = true).of(list, emptyMap()))
        assertEquals(listOf(list[3]), ListSift(genre = "Korku", short = true).of(list, emptyMap()))
        assertEquals(listOf("Dram" to 2, "Korku" to 2), ListSift(kind = "movie").genres(list))
    }

    @Test fun listemOrders() {
        assertEquals(listOf(2, 3, 4, 1), ListSift(order = "score").of(list, emptyMap()).map { it.id - 1000 })
        val added = mapOf(list[0].key to 50L, list[1].key to 10L, list[2].key to 30L, list[3].key to 40L)
        assertEquals(listOf(2, 3, 4, 1), ListSift(order = "old").of(list, added).map { it.id - 1000 })
        // No dates kept: the list's own order, turned round.
        assertEquals(listOf(4, 3, 2, 1), ListSift(order = "old").of(list, emptyMap()).map { it.id - 1000 })
    }

    // ---------- Fragman akışı ----------

    @Test fun theFlowGoesOnFromTmdbWithoutRepeats() {
        val first = (1..3).map { film(it) }
        val flow = TrailerFlow(first, setOf(film(5).key), listOf("Dram"))
        var pages = 0
        flow.page = { kind, n, _ -> pages++; if (kind == "tv") emptyList() else (0 until 4).map { film(n * 4 - 2 + it, trailer = "") } }
        var asked = 0
        flow.complete = { p -> asked++; if (p.id == 1004) p else film(p.id - 1000, trailer = "BBBBBBBBBB1") }
        val got = ArrayList<Pick>()
        repeat(3) { got.addAll(flow.next(4)) }
        assertEquals(got.size, got.map { it.key }.toSet().size)
        assertEquals(first, got.take(3))
        assertFalse("watched stays out", got.any { it.id == 1005 })
        assertFalse("no trailer, not given", got.any { it.id == 1004 })
        assertTrue(got.size > 3)
        assertTrue("only what is needed is asked", pages <= 6 && asked <= 24)
    }

    @Test fun theFlowEndsWhenNothingAnswers() {
        val flow = TrailerFlow(emptyList(), emptySet(), emptyList())
        var pages = 0
        flow.page = { _, _, _ -> pages++; emptyList() }
        repeat(20) { assertTrue(flow.next(6).isEmpty()) }
        assertTrue(flow.dry)
        assertEquals(3, pages)
    }

    @Test fun theFlowLeansToTaste() {
        val films = listOf(film(1, imdb = 7.0), film(2, genres = listOf("Korku"), imdb = 7.0), film(3, trailer = ""))
        val out = TrailerFlow.order(films, { if ("Korku" in it.genres) 1.8 else 0.6 }, Random(1))
        assertEquals(listOf(1002, 1001), out.map { it.id })
    }

    // ---------- Dönüşümlü ----------

    @Test fun trailersAndPicturesTakeTurns() {
        val t = SaverTurn()
        val seen = StringBuilder()
        repeat(20) { if (t.trailers) { seen.append('F'); t.trailer() } else { seen.append('r'); t.picture() } }
        assertEquals("FFFrrrrrrFFFrrrrrrFF", seen.toString())
        // A film without a trailer in the trailers' turn takes no place.
        val u = SaverTurn()
        repeat(9) { u.picture() }
        assertTrue(u.trailers)
        assertEquals(0L, SaverTurn.lasts("stills", 5))
        assertEquals(5L, SaverTurn.lasts("trailers", 5))
        assertTrue(SaverTurn.lasts("mix", 5) > 5)
    }

    @Test fun theSettingKeepsItsOldDefault() {
        assertEquals("trailers", Prefs(ApplicationProvider.getApplicationContext()).saverStyle)
    }

    // ---------- Açılan afiş ----------

    @Test fun theCardStaysOnTheScreen() {
        // Room on the right: it opens to the right only.
        assertEquals(0f, OpenPoster.shiftLeft(200f, 576f, 1920f, 60f), 0f)
        // The last poster on the screen: as much to the left as is missing.
        assertEquals(1500f + 576f - 1860f, OpenPoster.shiftLeft(1500f, 576f, 1920f, 60f), 0.01f)
        // Never past the left edge.
        assertTrue(100f - OpenPoster.shiftLeft(100f, 1900f, 1920f, 60f) >= 60f)
    }
}
