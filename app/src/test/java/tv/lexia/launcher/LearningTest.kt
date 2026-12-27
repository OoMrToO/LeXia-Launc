package tv.lexia.launcher

import com.nuvio.tv.LeXiaAutoSkip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** What LeXia learns without asking (27 Aralık): how a title was watched, reasons, the evening, lands, the search. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LearningTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_000 * day

    private fun t(
        title: String, genres: List<String> = listOf("Dram"), kind: String = "movie", runtime: Int = 110, similar: List<Pick> = emptyList(),
        countries: List<String> = emptyList(), director: String = "", id: Int = 0, original: String = ""
    ) = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = genres, runtime = runtime, poster = "/$title-p.jpg", kind = kind,
        similar = similar, countries = countries, director = director, id = id, originalTitle = original
    )

    private fun taste(finished: List<Pick>, strength: List<Double> = emptyList(), abandoned: List<Pick> = emptyList(), fixes: Map<String, Int> = emptyMap()) =
        Taste.profile(Taste.Signals(emptyList(), emptyList(), finished, abandoned, emptyList(), fixes = fixes,
            tagsOf = { listOfNotNull(Lands.tag(it)) }, strength = strength))

    // ---------- How it was watched ----------

    @Test
    fun oneEpisodeIsNotALikedSeries() {
        assertTrue(HowWatched.series(listOf(now - day), now - day, false, now)!! < HowWatched.ENOUGH)
        // Nothing for a month after it: it was left.
        assertNull(HowWatched.series(listOf(now - 40 * day), now - 40 * day, false, now))
        assertNull(HowWatched.series(List(3) { now - it * day }, now, true, now))
        val binged = HowWatched.series(List(9) { now - it * day / 6 }, now, false, now)!!
        val slow = HowWatched.series(List(9) { now - it * 7 * day }, now, false, now)!!
        assertTrue(binged > slow && slow > HowWatched.ENOUGH)
        // A record from before episodes were kept counts as it did.
        assertEquals(1.0, HowWatched.series(emptyList(), now, false, now)!!, 0.0)
    }

    @Test
    fun aFilmInOneGoSaysMoreThanOneInAWeek() {
        assertTrue(HowWatched.film(1, 1) > HowWatched.film(2, 1))
        assertTrue(HowWatched.film(2, 1) > HowWatched.film(5, 1))
        assertTrue(HowWatched.film(1, 2) > HowWatched.film(1, 1))
        assertEquals(1.0, HowWatched.film(0, 0), 0.0)
    }

    @Test
    fun faintTitlesDoNotMakeATaste() {
        val three = listOf(t("A", listOf("Korku")), t("B", listOf("Korku")), t("C", listOf("Korku")))
        val faint = taste(three, List(3) { 0.3 })
        assertEquals(Taste.Level.UNKNOWN, faint.level("Korku"))
        assertEquals(three.map { it.key }.toSet(), faint.faint)
        assertEquals(Taste.Level.STRONG, taste(three).level("Korku"))
        assertTrue(taste(three).faint.isEmpty())
    }

    // ---------- Lands ----------

    @Test
    fun aLandIsLearnedAfterTwoAndCanBeCorrected() {
        val two = listOf(t("A", countries = listOf("KR")), t("B", countries = listOf("KR")))
        val korean = t("K", listOf("Western"), countries = listOf("KR"))
        val plain = t("P", listOf("Western"), countries = listOf("US"))
        val p = taste(two)
        assertEquals("u:KR", p.likedTag(korean))
        assertTrue(p.fit(korean) > p.fit(plain))
        assertNull(taste(two.take(1)).likedTag(korean))
        assertNull(taste(two, fixes = mapOf("u:KR" to Taste.FIX_NEUTRAL)).likedTag(korean))
        val hate = taste(two, fixes = mapOf("u:KR" to Taste.FIX_HATE))
        assertTrue(hate.fit(korean) < hate.fit(plain))
        // The correction of a word is not a genre.
        assertFalse("u:KR" in hate.genres)
        // Made together with others, or American: says nothing.
        assertNull(Lands.tag(t("X", countries = listOf("KR", "US"))))
        assertNull(Lands.tag(plain))
        assertEquals("Sevdiğin: Kore yapımı", ForYou.reason(korean, null, null, null, null, "u:KR")!!.first)
        assertTrue(Lands.codes.all { Lands.name("u:$it").isNotEmpty() })
    }

    // ---------- Reasons ----------

    @Test
    fun aReasonThatGetsPlayedStandsInFront() {
        var c = ReasonCard.Card(emptyMap(), emptyMap())
        c = c.shown((1..20).associate { "d$it" to "director" } + (1..20).associate { "g$it" to "genre" })
        assertEquals(1.0, c.weight("director"), 0.0)
        // Shown again: counted once.
        c = c.shown(mapOf("d1" to "director"))
        assertEquals(20 to 0, c.count["director"])
        for (i in 1..4) c = c.played("d$i")
        c = c.played("d1").played("başka")
        assertEquals(20 to 4, c.count["director"])
        assertTrue(c.weight("director") > 1.05)
        assertTrue(c.weight("genre") < 0.95 && c.weight("genre") >= 0.8)
        assertEquals(1.0, c.weight("k"), 0.0)
        val again = ReasonCard.read(ReasonCard.write(c))
        assertEquals(c.count, again.count)
        assertEquals(c.open, again.open)
        assertTrue(ReasonCard.read("bozuk").count.isEmpty())
    }

    // ---------- The evening ----------

    private fun play(key: String, series: Boolean, dow: Int, hour: Int) = Taste.Play(key, series, listOf("Dram"), dow, hour, 0L)

    @Test
    fun fridayNightIsTheWeekendAndSundayNightIsNot() {
        assertTrue(Tonight.slot(Calendar.FRIDAY, 21).weekend)
        assertFalse(Tonight.slot(Calendar.FRIDAY, 14).weekend)
        assertTrue(Tonight.slot(Calendar.SUNDAY, 14).weekend)
        assertFalse(Tonight.slot(Calendar.SUNDAY, 21).weekend)
        // After midnight is the evening before: Saturday 01:00 is Friday night.
        val s = Tonight.slot(Calendar.SATURDAY, 1)
        assertTrue(s.weekend && s.part == Tonight.Part.NIGHT)
        assertFalse(Tonight.slot(Calendar.MONDAY, 1).weekend)
    }

    @Test
    fun theEveningsHabitOrdersTheRow() {
        val film = t("F")
        val long = t("L", runtime = 180)
        val series = t("S", kind = "tv")
        val none = Tonight.lens(emptyList(), emptyMap(), null, Tonight.slot(Calendar.TUESDAY, 21))
        assertEquals(1.0, none(film), 0.0)
        assertEquals(1.0, none(long), 0.0)
        val plays = List(8) { play("s$it", true, Calendar.TUESDAY, 21) } + List(8) { play("f$it", false, Calendar.SATURDAY, 21) }
        val runtimes = (0..7).associate { "f$it" to 150 }
        val week = Tonight.lens(plays, runtimes, 22 * 60 + 30, Tonight.slot(Calendar.WEDNESDAY, 20))
        assertTrue(week(series) > week(film))
        assertTrue(week(film) > week(long))
        val weekend = Tonight.lens(plays, runtimes, 25 * 60, Tonight.slot(Calendar.FRIDAY, 20))
        assertTrue(weekend(film) > weekend(series))
        assertEquals(weekend(film), weekend(long), 0.0001)
    }

    // ---------- "Sana uyar mı?" ----------

    @Test
    fun theLineSaysOnlyWhatIsSure() {
        val crime = List(5) { t("Suç$it", listOf("Suç"), director = if (it < 2) "Usta Yönetmen" else "") }
        val p = taste(crime, abandoned = listOf(t("K1", listOf("Korku")), t("K2", listOf("Korku"))))
        assertNull(Suits.line(t("Boş", listOf("Western")), p, emptyList(), emptyList()))
        val fav = ForYou.favorites(crime, emptyList())
        val good = Suits.line(t("Yeni", listOf("Suç"), director = "Usta Yönetmen"), p, fav, emptyList())!!
        assertEquals("Sana uyar", good.head)
        assertEquals("Usta Yönetmen imzalı  ·  sevdiğin tür: suç", good.why)
        val long = Suits.line(t("Uzun", listOf("Suç"), runtime = 170), p, fav, emptyList())!!
        assertEquals("sevdiğin tür: suç  ·  ama 2 sa 50 dk, genelde izlediklerinden uzun", long.why)
        val bad = Suits.line(t("Korkunç", listOf("Korku")), p, fav, emptyList())!!
        assertEquals("Pek sana göre değil", bad.head)
        assertEquals("Sana uyabilir", Suits.line(t("Karışık", listOf("Suç", "Korku")), p, fav, emptyList())!!.head)
    }

    @Test
    fun similarOnesTheOwnerLikesComeFirstDislikedLast() {
        val p = taste(List(4) { t("S$it", listOf("Suç")) }, abandoned = listOf(t("K1", listOf("Korku")), t("K2", listOf("Korku"))))
        val list = listOf(t("korku", listOf("Korku")), t("western", listOf("Western")), t("suç", listOf("Suç")), t("müzik", listOf("Müzik")))
        assertEquals(listOf("suç", "western", "müzik", "korku"), Suits.order(list, p).map { it.title })
        assertEquals(list, Suits.order(list, null))
    }

    // ---------- Search ----------

    @Test
    fun theFirstLettersBringBackWhatWasOpened() {
        val rings = t("Yüzüklerin Efendisi", id = 120, original = "The Lord of the Rings")
        val kept = SearchMemory.add(SearchMemory.add("[]", "yüz", rings), "yüzük", rings)
        val opened = SearchMemory.read(kept)
        assertEquals(1, opened.size)
        assertEquals(listOf(120), SearchMemory.find(opened, "yü").map { it.id })
        assertEquals(listOf(120), SearchMemory.find(opened, "efe").map { it.id })
        assertEquals(listOf(120), SearchMemory.find(opened, "lord").map { it.id })
        assertTrue(SearchMemory.find(opened, "y").isEmpty())
        assertTrue(SearchMemory.find(opened, "zük").isEmpty())
        val other = t("Yüz Yüze", id = 7)
        val fresh = t("Yüzüklerin Efendisi", id = 120, original = "taze")
        assertEquals(listOf("taze", ""), SearchMemory.lead(opened.map { it.pick }, listOf(other, fresh)).map { it.originalTitle })
        assertTrue(SearchMemory.read("bozuk").isEmpty())
    }

    @Test
    fun peopleOpenedAreRememberedToo() {
        val f = TmdbDiscover.Found(null, "Cillian Murphy", photo = "/a.jpg")
        val opened = SearchMemory.readPeople(SearchMemory.addPerson(SearchMemory.addPerson("[]", "cil", f), "cill", f))
        assertEquals(1, opened.size)
        assertEquals(listOf("Cillian Murphy"), SearchMemory.findPeople(opened, "mu").map { it.person })
        assertTrue(SearchMemory.findPeople(opened, "xx").isEmpty())
        val other = TmdbDiscover.Found(null, "Cillian Başka")
        val fresh = TmdbDiscover.Found(null, "Cillian Murphy", known = "Oppenheimer")
        assertEquals(listOf("Oppenheimer", ""), SearchMemory.leadPeople(SearchMemory.findPeople(opened, "ci"), listOf(other, fresh)).map { it.known })
    }

    // ---------- Person's page, Keşfet, what it was learned from ----------

    @Test
    fun threeOfAPersonsWorksTheOwnerWouldLike() {
        val p = taste(List(4) { t("S$it", listOf("Suç")) }, abandoned = listOf(t("K1", listOf("Korku")), t("K2", listOf("Korku"))))
        val works = List(5) { t("suç$it", listOf("Suç")) } + List(4) { t("w$it", listOf("Western")) } + t("korku", listOf("Suç", "Korku"))
        val best = Suits.best(works, p, setOf(works[0].key)) { it.imdb }
        assertEquals(listOf("suç1", "suç2", "suç3"), best.map { it.title })
        assertTrue(Suits.best(works.take(5), p, emptySet()) { it.imdb }.isEmpty())
        assertTrue(Suits.best(works, p, emptySet()) { 5.0 }.isEmpty())
        assertTrue(Suits.best(works, taste(emptyList()), emptySet()) { it.imdb }.isEmpty())
    }

    @Test
    fun aRowMovesOnlyALittleForTheEvening() {
        val list = List(30) { t("$it") }
        val out = Tonight.order(list) { if (it.title == "3" || it.title == "29") 1.2 else 1.0 }.map { it.title }
        assertEquals("3", out[0])
        assertTrue(out.indexOf("29") > 15)
        assertEquals(list, Tonight.order(list) { 1.0 })
    }

    @Test
    fun whatItWasLearnedFromIsTold() {
        val p = taste(listOf(t("A", countries = listOf("KR")), t("B", countries = listOf("KR")), t("Tek")), listOf(1.0, 1.5, 0.3),
            abandoned = listOf(t("K1", listOf("Korku")), t("K2", listOf("Korku"))))
        assertEquals(listOf("B", "A"), p.because("u:KR"))
        assertEquals(listOf("K1", "K2"), p.because("Korku"))
        assertFalse("Tek" in p.because("Dram"))
        assertTrue(p.because("Western").isEmpty())
    }

    // ---------- Listem ----------

    @Test
    fun listemByTasteKeepsNextOnTop() {
        val list = listOf(t("a"), t("b"), t("c"))
        val fit: (Pick) -> Double = { mapOf("a" to 1.0, "b" to 1.4, "c" to 0.8)[it.title]!! }
        assertEquals(listOf("b", "a", "c"), ListSift(order = "taste").of(list, emptyMap(), "", fit).map { it.title })
        assertEquals(listOf("c", "b", "a"), ListSift(order = "taste").of(list, emptyMap(), list[2].key, fit).map { it.title })
    }

    // ---------- "Girişi kendisi atlasın" ----------

    @Test
    fun threeEpisodesTeachItAndGoingBackIsTold() {
        var e = emptyList<String>()
        for (x in listOf("1:1", "1:1", "1:2")) e = LeXiaAutoSkip.with(e, x)
        assertTrue(e.size < LeXiaAutoSkip.ENOUGH)
        assertEquals(LeXiaAutoSkip.ENOUGH, LeXiaAutoSkip.with(e, "1:3").size)
        assertTrue(LeXiaAutoSkip.isIntro("OP"))
        assertFalse(LeXiaAutoSkip.isIntro("recap"))

        val b = LeXiaAutoSkip.Back()
        // The place read before the jump is done: not a way back.
        assertFalse(b.feed(30_000, 30_000, 90_000))
        assertFalse(b.feed(31_000, 30_000, 90_000))
        assertFalse(b.feed(90_200, 30_000, 90_000))
        assertFalse(b.feed(95_000, 30_000, 90_000))
        // A small step back to hear the first words again.
        assertFalse(b.feed(87_000, 30_000, 90_000))
        assertFalse(b.feed(87_500, 30_000, 90_000))
        assertFalse(b.feed(40_000, 30_000, 90_000))
        assertTrue(b.feed(40_500, 30_000, 90_000))
    }
}
