package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Takip: a followed person's new work by date ([Follow.fresh]); a new trailer only after the first look ([TrailerWatch]). */
class FollowAndTrailerTest {
    private fun t(
        title: String,
        id: Int,
        kind: String = "movie",
        provider: String = "",
        added: String = "",
        year: String = "",
        digital: String = ""
    ) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 0.0, year = year, genres = emptyList(), runtime = 0, id = id,
        kind = kind, provider = provider, added = added, digital = digital
    )

    @Test
    fun platformArrivalsIncludeUnratedOldSeriesAndFilmsWithinInclusiveWeekOnly() {
        val picks = listOf(
            t("Simpsonlar", 1, "tv", "Disney+", "2026-08-01", "1989"),
            t("Yeni dizi", 2, "tv", "Netflix", "2026-08-07"),
            t("Yeni film", 7, provider = "Prime Video", added = "2026-08-05"),
            t("Geçen hafta", 3, "tv", "Netflix", "2026-07-31"),
            t("Platform yok", 5, "tv", added = "2026-08-04"),
            t("Tarihsiz", 6, "tv", "Netflix", "not-a-date")
        )

        assertEquals(
            listOf("Yeni dizi", "Yeni film", "Simpsonlar"),
            platformArrivals(picks, "2026-08-01", "2026-08-07").map { it.title }
        )
    }

    @Test
    fun digitalReleasesAreLimitedToThisMonthsUpcomingFilms() {
        val picks = listOf(
            t("Ayın son günü", 1, digital = "2026-08-31"),
            t("Ayın başı", 2, digital = "2026-08-01"),
            t("Gelecek ay", 3, digital = "2026-09-01"),
            t("Dizi", 4, kind = "tv", digital = "2026-08-12"),
            t("Tarihsiz", 5, digital = "")
        )

        assertEquals(
            listOf("Ayın başı", "Ayın son günü"),
            digitalReleasesThisMonth(picks, "2026-08-01", "2026-08-31").map { it.title }
        )
    }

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
        val got = mapOf("abc123def" to "Fragman")
        assertTrue(TrailerWatch.added(null, got).isEmpty())
        assertTrue(TrailerWatch.added(setOf("abc123def"), got).isEmpty())
        assertEquals(setOf("abc123def"), TrailerWatch.added(setOf("old"), got).keys)
    }
}
