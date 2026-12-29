package tv.lexia.launcher

import android.app.Application
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 26 Aralık, the look over every fact LeXia writes ("bir genel cila turu"): each was wrong or half English on the TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FactWordsTest {
    private fun day(offset: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun show(more: JSONObject.() -> Unit = {}): Pick = Pick.from(
        JSONObject().put("type", "tv").put("id", 7).put("title", "Dizi").put("backdrop", "/a.jpg").put("release", "2024-01-01").apply(more)
    )!!

    @Test fun aPartIsSaidInTurkish() {
        for ((raw, said) in listOf(
            "Rocky (voice)" to "Rocky (seslendirme)", "(voice)" to "Seslendirme", "Self" to "Kendisi", "Himself / Host" to "Kendisi / Sunucu",
            "Self - Host" to "Sunucu", "Self - Judge" to "Jüri", "Self - Warm-Up Host" to "Kendisi", "Narrator (voice)" to "Anlatıcı (seslendirme)",
            "Man in Bar (uncredited)" to "Man in Bar", "Self (archive footage)" to "Kendisi (arşiv görüntüsü)",
            "Self / Elizabeth Holmes" to "Kendisi / Elizabeth Holmes", "Paul Atreides" to "Paul Atreides", "Yönetmen" to "Yönetmen",
            "Kendisi (arşiv görüntüsü)" to "Kendisi (arşiv görüntüsü)", "" to "",
            " Presenter " to "Sunucu", "Themselves" to "Kendileri", "Himself" to "Kendisi", "The Narrator" to "The Narrator", "Selfless Man" to "Selfless Man"
        )) assertEquals(said, roleWords(raw))
        val p = show { put("cast", JSONArray().put(JSONObject().put("name", "James Ortiz").put("role", "Rocky (voice)"))) }
        assertEquals("Rocky (seslendirme)", p.cast.single().role)
    }

    /** Asked letter by letter for speed (29 Aralık): the same paths as before, nothing else into an address. */
    @Test fun onlyAPicturesPathIsAPicture() {
        val before = Regex("^/[A-Za-z0-9_-]+\\.(jpg|jpeg|png)$")
        for (v in listOf("/a.jpg", "/aB_9-x.jpeg", "/x.png", "", "/", "/.jpg", "a.jpg", "/a.svg", "/a.JPG", "/a/b.jpg", "/a b.png", "/ş.jpg", "/a.b.jpg", ".jpg", "/a.jpg?x=1", "/..jpg", "//a.jpg", ".jpeg"))
            assertEquals(v, before.matches(v), Pick.isImagePath(v))
    }

    @Test fun anotherCountrysAgeIsTheNearestOfTurkeys() {
        assertEquals(listOf("Genel", "6+", "7+", "10+", "13+", "13+", "16+", "18+", ""),
            listOf("Genel İzleyici", "6A", "7+", "10A", "12", "14+", "15", "18", "NR").map { TmdbDiscover.ageBand(it) })
    }

    @Test fun theSeasonsThereAreToWatch() {
        fun out(json: String) = TmdbDiscover.seasonsOut(JSONObject(json), "2026-12-26")
        assertEquals(4, out("""{"number_of_seasons":5,"last_episode_to_air":{"season_number":4}}"""))
        assertEquals(3, out("""{"number_of_seasons":3,"last_episode_to_air":{"season_number":2026}}"""))
        assertEquals(2, out("""{"number_of_seasons":2,"first_air_date":"2020-01-01","last_episode_to_air":null}"""))
        assertEquals(0, out("""{"number_of_seasons":1,"first_air_date":"2027-01-21"}"""))
    }

    /** "Platformda var: APPLE TV+" stood on series that had not begun. */
    @Test fun aPlatformIsNamedOnceItHasTheTitle() {
        fun said(p: Pick) = Arrivals.where(p).let { it.now to it.coming }
        assertEquals(listOf("Netflix", "TV+") to "", said(show { put("provider", "Netflix").put("added", day(-3)).put("where", JSONArray(listOf("Netflix", "TV+"))) }))
        // Not begun: only what it is coming to, even when the platform's page is up.
        assertEquals(emptyList<String>() to "Apple TV+", said(show { put("provider", "Apple TV+").put("added", day(20)).put("release", day(20)) }))
        assertEquals(emptyList<String>() to "Prime Video",
            said(show { put("provider", "Prime Video").put("added", day(9)).put("release", day(9)).put("where", JSONArray(listOf("Prime Video"))) }))
        // A new season: the earlier ones are there, or nothing says they are.
        assertEquals(listOf("HBO Max", "TV+") to "", said(show { put("provider", "HBO Max").put("added", day(12)).put("season_new", true).put("where", JSONArray(listOf("HBO Max", "TV+"))) }))
        assertEquals(emptyList<String>() to "Netflix", said(show { put("provider", "Netflix").put("added", day(12)).put("season_new", true) }))
        // A film for the cinemas with a platform's day.
        assertEquals(emptyList<String>() to "Netflix",
            said(show { put("type", "movie").put("release", day(5)).put("digital", day(5)).put("where", JSONArray(listOf("Netflix"))) }))
        // Out, with nothing known of its day.
        assertEquals(listOf("Netflix") to "", said(show { put("where", JSONArray(listOf("Netflix"))) }))
    }

    @Test fun theComingPlatformHasItsDay() {
        assertEquals("15 Ocak'ta geliyor", Arrivals.comingWords("2027-01-15", newSeason = false))
        assertEquals("Yeni sezon 21 Ekim'de", Arrivals.comingWords("2026-10-21", newSeason = true))
        assertEquals("Yakında geliyor", Arrivals.comingWords("", newSeason = false))
    }

    @Test fun aGenreIsWrittenWithoutTheHyphen() {
        val p = show { put("genres", JSONArray(listOf("Bilim Kurgu & Fantazi", "Dram"))).put("year", "2024") }
        assertEquals(listOf("Bilim-Kurgu", "Fantastik", "Dram"), p.genres)
        assertEquals("2024   ·   Bilim Kurgu, Fantastik, Dram", p.details())
        assertEquals("Bilim Kurgu, Fantastik", p.genreWords(2))
    }

    @Test fun aSeriesThatChangedChannelsIsOnTheOneItIsOnNow() {
        fun nets(vararg n: String) = JSONArray(n.map { JSONObject().put("name", it).put("origin_country", "TR") })
        assertEquals("Show TV", YerliTv.channelOf(nets("FOX", "Show TV")) { nets("Show TV") })
        assertEquals("NOW", YerliTv.channelOf(nets("FOX", "Show TV")) { nets("FOX") })
        assertEquals("Show TV", YerliTv.channelOf(nets("FOX", "Show TV")) { null })
        assertEquals("Kanal D", YerliTv.channelOf(nets("Kanal D")) { throw AssertionError("sordu") })
        assertEquals(null, YerliTv.channelOf(nets("Netflix")) { null })
    }
}
