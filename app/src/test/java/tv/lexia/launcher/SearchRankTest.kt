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

    @Test fun tmdbGenreNamesBecomeLeXiaCategories() {
        assertEquals("Bilim-Kurgu", TmdbDiscover.canonicalGenreName("Bilim Kurgu"))
        assertEquals("Savaş", TmdbDiscover.canonicalGenreName("War"))
        assertEquals("Aksiyon", TmdbDiscover.canonicalGenreName("Action"))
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
