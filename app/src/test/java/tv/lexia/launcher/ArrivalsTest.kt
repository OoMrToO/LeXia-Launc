package tv.lexia.launcher

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What is new on a platform is new for who has that platform (kullanıcı, 26 Aralık: "bazı filmler yeni platforma girmiş gibi falan eksik yanlış bildirmeler var"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArrivalsTest {
    private fun date(inDays: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }
        .format(Date(System.currentTimeMillis() + inDays * 24 * 60 * 60_000L))

    /** As pick.json tells it: [on] is platform to day ("" there before), [first] the one it is listed under. */
    private fun title(first: String, vararg on: Pair<String, String>, season: Boolean = false, more: JSONObject.() -> Unit = {}) = Pick.from(JSONObject()
        .put("type", "tv").put("id", 7).put("title", "Yapım").put("poster", "/p.jpg").put("backdrop", "/b.jpg").put("release", "2024-01-01")
        .put("cast", JSONArray().put(JSONObject().put("name", "Oyuncu"))).put("seasons", 3).put("cert", "13+").put("canceled", true)
        .put("provider", first).put("added", on.first { it.first == first }.second).put("season_new", season)
        .put("on", JSONArray().apply { on.forEach { (p, d) -> put(JSONObject().put("p", p).put("d", d)) } }).apply(more))

    private fun told(p: Pick?) = p?.let { it.provider to it.added }

    @Test fun newToOnePlatformIsNotNewToWhoHadItOnAnother() {
        val p = title("TV+", "Prime Video" to "", "TV+" to date(-1))
        assertEquals("only TV+", "TV+" to date(-1), told(Arrivals.forOwner(p, setOf("TV+"))))
        assertNull("both: it was there", Arrivals.forOwner(p, setOf("TV+", "Prime Video")))
        assertNull("no TV+", Arrivals.forOwner(p, setOf("Prime Video")))
        assertNull("neither", Arrivals.forOwner(p, setOf("Netflix")))
        assertNull("none chosen: all of them", Arrivals.forOwner(p, emptySet()))
    }

    @Test fun itIsToldUnderTheOwnersPlatform() {
        // The Pitt stood under TV+ alone: who has only HBO Max heard nothing.
        val p = title("HBO Max", "HBO Max" to date(-4), "TV+" to date(-1))
        assertSame("as it is listed", p, Arrivals.forOwner(p, setOf("HBO Max", "TV+")))
        val mine = Arrivals.forOwner(p, setOf("TV+"))!!
        assertEquals("TV+" to date(-1), told(mine))
        // The same title in every other word.
        assertEquals(p.toJson().put("provider", "").put("added", "").toString(), mine.toJson().put("provider", "").put("added", "").toString())
        assertEquals(p.key, mine.key)
    }

    @Test fun longAgoOnAnotherOfHisIsNoNews() {
        assertNull(Arrivals.forOwner(title("TV+", "Netflix" to date(-60), "TV+" to date(-1)), setOf("Netflix", "TV+")))
        assertEquals("Netflix" to date(-12), told(Arrivals.forOwner(title("TV+", "Netflix" to date(-12), "TV+" to date(-1)), setOf("Netflix", "TV+"))))
    }

    @Test fun aNewSeasonIsNewWhereTheSeriesWasBefore() {
        val p = title("HBO Max", "HBO Max" to date(-1), "TV+" to "", season = true)
        assertEquals("HBO Max" to date(-1), told(Arrivals.forOwner(p, setOf("HBO Max", "TV+"))))
        // On TV+ since a day nobody knows: still told there, without a day.
        assertEquals("TV+" to "", told(Arrivals.forOwner(p, setOf("TV+"))))
    }

    @Test fun outLatelyAndThereFromTheStartHasNoDay() {
        val p = title("Netflix", "Netflix" to "", "TV+" to "")
        assertEquals("Netflix" to "", told(Arrivals.forOwner(p, setOf("Netflix"))))
        assertEquals("TV+" to "", told(Arrivals.forOwner(p, setOf("TV+"))))
    }

    @Test fun aListWithoutPlacesReadsAsBefore() {
        val p = Pick.from(JSONObject().put("type", "movie").put("id", 3).put("title", "Film").put("provider", "Netflix").put("added", date(-1)))
        assertSame(p, Arrivals.forOwner(p, setOf("Netflix")))
        assertNull(Arrivals.forOwner(p, setOf("TV+")))
        assertNull(Arrivals.forOwner(Pick.from(JSONObject().put("type", "movie").put("id", 3).put("title", "Film")), emptySet()))
    }

    @Test fun eachPlatformHasItsOwnNews() {
        val p = title("HBO Max", "HBO Max" to date(-4), "TV+" to date(-1), "Netflix" to "")
        assertEquals(listOf("HBO Max" to date(-4), "TV+" to date(-1)), Arrivals.each(p).map(::told))
        assertEquals(listOf("Netflix" to ""), Arrivals.each(title("Netflix", "Netflix" to "")).map(::told))
    }

    @Test fun theBellTellsForThreeDaysFromWhenItCouldBeKnown() {
        fun fresh(day: Int, listed: Int?) = Arrivals.fresh(title("Netflix", "Netflix" to date(day)) {
            listed?.let { put("on", JSONArray().put(JSONObject().put("p", "Netflix").put("d", date(day)).put("l", date(it)))) }
        })
        assertTrue(fresh(0, null))
        assertTrue("the TV was off for a day", fresh(-3, null))
        assertFalse(fresh(-4, null))
        assertTrue("listed late", fresh(-8, -1))
        assertFalse(fresh(-8, -5))
        assertFalse("to come", fresh(1, null))
        assertFalse("no day", Arrivals.fresh(title("Netflix", "Netflix" to "")))
        // Kept when the title is saved and read again.
        val saved = Pick.from(title("Netflix", "Netflix" to date(-8)) { put("on", JSONArray().put(JSONObject().put("p", "Netflix").put("d", date(-8)).put("l", date(-1)))) }.toJson())
        assertTrue(Arrivals.fresh(saved))
    }

    @Test fun whatIsNotAPlatformOrADayIsNotRead() {
        val p = title("Netflix", "Netflix" to date(-1)) {
            getJSONArray("on").put(JSONObject().put("p", "Kanal D").put("d", date(-1))).put(JSONObject().put("p", "BluTV").put("d", "dün")).put(JSONObject.NULL)
        }
        assertEquals(listOf("Netflix" to date(-1), "HBO Max" to ""), p.on.map { it.platform to it.day })
    }

    // ---------- What the TV asks TMDB by itself ----------

    private fun days(vararg rows: Triple<String, Int, String>) = JSONArray().apply {
        rows.groupBy { it.first }.forEach { (land, r) ->
            put(JSONObject().put("iso_3166_1", land).put("release_dates", JSONArray().apply { r.forEach { put(JSONObject().put("type", it.second).put("release_date", it.third + "T00:00:00.000Z")) } }))
        }
    }

    @Test fun anOldFilmsYearIsNotItsReturns() {
        // Top Gun, back in Turkish cinemas on 15 Mayıs 2026.
        val topGun = days(Triple("TR", 3, "2026-05-15"), Triple("US", 3, "1986-05-16"))
        assertEquals("1986", TmdbDiscover.firstYear("2026", topGun))
        assertEquals("1986", TmdbDiscover.firstYear("", topGun))
        assertEquals("2026", TmdbDiscover.firstYear("2026", days(Triple("TR", 3, "2027-01-08"), Triple("US", 3, "2026-12-18"))))
        // A festival evening the year before is not the release; nothing known changes nothing.
        assertEquals("2026", TmdbDiscover.firstYear("2026", days(Triple("IT", 1, "2025-09-01"), Triple("TR", 3, "2026-02-13"))))
        assertEquals("2026", TmdbDiscover.firstYear("2026", JSONArray()))
    }

    @Test fun anEpisodeOnAnotherChannelIsNotOnThePlatform() {
        fun series(channel: String, land: String = "US") = JSONObject().put("networks", JSONArray().put(JSONObject().put("name", channel).put("origin_country", land)))
            .put("last_episode_to_air", JSONObject().put("season_number", 9))
        val asked = ArrayList<Int>()
        fun on(d: JSONObject, vararg there: String) = TmdbDiscover.seasonOnPlatform(d) { n ->
            asked += n
            JSONObject().put("results", JSONObject().put("TR", JSONObject().put("flatrate", JSONArray().apply { there.forEach { put(JSONObject().put("provider_name", it)) } })))
        }
        assertTrue(on(series("Netflix")))
        assertTrue(on(series("HBO")))
        assertEquals("its own platform: nothing to ask", emptyList<Int>(), asked)
        assertFalse("The Rookie: ABC, Netflix has the old seasons", on(series("ABC")))
        assertEquals(listOf(9), asked)
        assertTrue(on(series("Hulu"), "Disney Plus"))
        assertFalse("a store", on(series("ABC"), "Apple TV Store"))
        assertFalse("Norway's Max", on(series("Max", "NO")))
        assertFalse(TmdbDiscover.seasonOnPlatform(series("ABC")) { null })
    }
}
