package tv.lexia.launcher

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search answers: the best-matching, most-watched title first (TV photo, 25 Kasım: "batm"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchRankTest {
    private fun o(name: String, votes: Int, pop: Double) =
        JSONObject().put("title", name).put("vote_count", votes).put("popularity", pop)

    @Test fun wellKnownFilmBeatsOldCartoonForHalfWord() {
        val begins = o("Batman Başlıyor", 21000, 40.0)
        val cartoon = o("Batman: Animasyon Serisi", 3000, 30.0)
        assertTrue(TmdbDiscover.searchRank("batm", begins) > TmdbDiscover.searchRank("batm", cartoon))
    }

    @Test fun exactTitleComesFirst() {
        val exact = o("Dune", 500, 5.0)
        val popular = o("Dune: Çöl Gezegeni Bölüm İki", 9000, 90.0)
        assertTrue(TmdbDiscover.searchRank("dune", exact) > TmdbDiscover.searchRank("dune", popular))
    }

    @Test fun matchingTitleBeatsUnrelatedPopularOne() {
        assertTrue(TmdbDiscover.searchRank("batm", o("Batman", 10, 1.0)) > TmdbDiscover.searchRank("batm", o("Joker", 25000, 100.0)))
    }

    @Test fun lettersMarksAndDashesDoNotHideTheTitle() {
        val lotr = o("Yüzüklerin Efendisi: Yüzük Kardeşliği", 20000, 60.0)
        val other = o("Yüzük", 20000, 60.0)
        assertTrue(TmdbDiscover.searchRank("yuzuklerin efendisi", lotr) > TmdbDiscover.searchRank("yuzuklerin efendisi", other))
        val spider = o("Spider-Man", 15000, 50.0)
        assertEquals(TmdbDiscover.searchRank("Spider-Man", spider), TmdbDiscover.searchRank("spiderman", spider), 0.001)
        assertEquals(TmdbDiscover.searchRank("Spider-Man", spider), TmdbDiscover.searchRank("spider man", spider), 0.001)
    }

    @Test fun aTypoStillBeatsAnUnrelatedTitle() {
        assertTrue(TmdbDiscover.searchRank("intersteller", o("Interstellar", 30000, 80.0)) >
            TmdbDiscover.searchRank("intersteller", o("Inception", 30000, 80.0)))
    }

    @Test fun anotherAlphabetStillMatches() {
        assertTrue(TmdbDiscover.searchRank("шерлок", o("Шерлок", 10, 1.0)) > TmdbDiscover.searchRank("шерлок", o("Joker", 10, 1.0)))
    }

    @Test fun tmdbGenreNamesBecomeLeXiaCategories() {
        assertEquals("Bilim-Kurgu", TmdbDiscover.canonicalGenreName("Bilim Kurgu"))
        assertEquals("Savaş", TmdbDiscover.canonicalGenreName("War"))
        assertEquals("Aksiyon", TmdbDiscover.canonicalGenreName("Action"))
        assertEquals(listOf("Aksiyon", "Macera"), TmdbDiscover.canonicalGenreNames("tv", "Action & Adventure"))
        assertEquals(listOf("Bilim-Kurgu", "Fantastik"), TmdbDiscover.canonicalGenreNames("tv", "Sci-Fi & Fantasy"))
        // Series "Kids" is Çocuk, not Aile; Turkish letters still match.
        assertEquals(listOf("Çocuk"), TmdbDiscover.canonicalGenreNames("tv", "Kids"))
        assertEquals(listOf("Aile"), TmdbDiscover.canonicalGenreNames("tv", "Aile"))
        assertEquals(listOf("Savaş"), TmdbDiscover.canonicalGenreNames("tv", "Savaş & Politika"))
        // TMDB's Turkish names as they are since December 2026: Mehmed and Lioness were not under "Savaş".
        assertEquals(listOf("Savaş"), TmdbDiscover.canonicalGenreNames("tv", "Savaş & Politik"))
        assertEquals(listOf("Çocuk"), TmdbDiscover.canonicalGenreNames("tv", "Çocuklar"))
        assertEquals(listOf("Reality"), TmdbDiscover.canonicalGenreNames("tv", "Gerçeklik"))
        assertEquals(listOf("TV Filmi"), TmdbDiscover.canonicalGenreNames("movie", "TV film"))
        assertEquals(listOf("Vahşi Batı"), TmdbDiscover.canonicalGenreNames("tv", "VAHŞİ BATI"))
    }

    @Test fun savedPlatformMetadataUsesTurkeyNamesAndExcludesStorefronts() {
        val pick = Pick.from(JSONObject()
            .put("type", "movie")
            .put("provider", "Disney Plus")
            .put("where", org.json.JSONArray(listOf("HBO Max", "Apple TV")))
            .put("genres", org.json.JSONArray(listOf("Action & Adventure"))))

        assertEquals("Disney+", pick.provider)
        assertEquals(listOf("HBO Max"), pick.where)
        assertEquals(listOf("Aksiyon", "Macera"), pick.genres)
        assertEquals(null, PlatformCatalog.canonical("Apple TV"))
        assertEquals(null, PlatformCatalog.canonical("Apple TV Store"))
        assertEquals(12, PlatformCatalog.turkeyList.size)
    }

    @Test fun tmdbPickKeepsValidDateAndDetailGenres() {
        val json = JSONObject()
            .put("title", "Deneme")
            .put("poster_path", "/poster.jpg")
            .put("backdrop_path", "/backdrop.jpg")
            .put("release_date", "2026-12-12")
            .put("id", 42)
            .put("genres", org.json.JSONArray().apply {
                put(JSONObject().put("name", "Bilim Kurgu"))
                put(JSONObject().put("name", "Dram"))
            })
        val pick = TmdbDiscover.pickOf(json, "movie")
        assertTrue(pick != null)
        assertEquals("2026", pick?.year)
        assertEquals("2026-12-12", pick?.release)
        assertEquals(listOf("Bilim-Kurgu", "Dram"), pick?.genres)
    }
}
