package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Takip: a followed person's new work by date ([Follow.fresh]); a new trailer only after the first look ([TrailerWatch]). */
class FollowAndTrailerTest {
    private fun t(title: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 0.0, year = "", genres = emptyList(), runtime = 0, id = id
    )

    @Test
    fun onlyRecentAndComingWorkNewestFirst() {
        val out = Follow.fresh(
            listOf(t("Eski", 1) to "2019-05-01", t("Yeni", 2) to "2026-11-20", t("Yakında", 3) to "2027-03-01", t("Tarihsiz", 4) to ""),
            back = "2026-06-01", ahead = "2027-12-01"
        )
        assertEquals(listOf("Yakında", "Yeni"), out.map { it.first.title })
    }

    @Test
    fun theFirstLookOnlyRemembers() {
        val o = JSONObject().put("results", JSONArray()
            .put(JSONObject().put("site", "YouTube").put("type", "Trailer").put("key", "abc123def").put("name", "Fragman"))
            .put(JSONObject().put("site", "YouTube").put("type", "Featurette").put("key", "zzz999yyy").put("name", "Kamera arkası"))
            .put(JSONObject().put("site", "Vimeo").put("type", "Trailer").put("key", "v1").put("name", "x")))
        val got = TrailerWatch.trailers(o)
        assertEquals(setOf("abc123def"), got.keys)
        assertTrue(TrailerWatch.added(null, got).isEmpty())
        assertTrue(TrailerWatch.added(setOf("abc123def"), got).isEmpty())
        assertEquals(setOf("abc123def"), TrailerWatch.added(setOf("old"), got).keys)
    }
}
