package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Haftalık diziler: the line under the episodes and the countdown on a card ([SeriesRhythm]). */
class SeriesRhythmTest {
    private val today = "2026-12-16"

    @Test fun weeklyDayNeedsAWeekBetweenEpisodes() {
        assertEquals("Salı", SeriesRhythm.weeklyDay(listOf("2026-12-01", "2026-12-08", "2026-12-15")))
        assertNull(SeriesRhythm.weeklyDay(listOf("2026-12-15")))
        assertNull(SeriesRhythm.weeklyDay(listOf("2026-12-01", "2026-12-03")))
    }

    @Test fun countdown() {
        assertEquals("Bugün yayında", SeriesRhythm.countdown(today, "2026-12-16"))
        assertEquals("Yarın yayında", SeriesRhythm.countdown(today, "2026-12-17"))
        assertEquals("Salı  ·  6 gün kaldı", SeriesRhythm.countdown(today, "2026-12-22"))
        assertEquals("5 Ocak  ·  20 gün kaldı", SeriesRhythm.countdown(today, "2027-01-05"))
        assertEquals("Henüz yayınlanmadı", SeriesRhythm.countdown(today, ""))
    }

    @Test fun weeklySeasonWithChannelAndFinal() {
        val line = SeriesRhythm.line(
            today, 1,
            mapOf(1 to "2026-12-01", 2 to "2026-12-08", 3 to "2026-12-15"),
            mapOf(4 to "2026-12-22", 5 to "2026-12-29"),
            SeriesRhythm.Facts(status = "Returning Series", network = "ATV", seasonSizes = mapOf(1 to 5), finales = mapOf(1 to 5)),
            platform = false
        )
        assertEquals("ATV  ·  Her Salı yayında  ·  bu sezon 5 bölüm  ·  final 29 Aralık", line)
    }

    @Test fun aBreak() {
        val line = SeriesRhythm.line(
            today, 1,
            mapOf(1 to "2026-12-01", 2 to "2026-12-08"),
            mapOf(3 to "2027-01-05"),
            null, platform = true
        )
        assertEquals("Dizi 3 hafta ara verdi  ·  sonraki bölüm 5 Ocak", line)
    }

    /**
     * 26 Aralık: a Turkish series' episodes come to TMDB one week ahead, so the next one was the last it knew and the
     * page called it the final ("bu sezon 16 bölüm · final 28 Aralık" on Uzak Şehir). Only TMDB's word makes a final.
     */
    @Test fun theLastEpisodeKnownIsNotTheFinal() {
        val aired = mapOf(14 to "2026-12-07", 15 to "2026-12-14")
        fun line(vararg finales: Pair<Int, Int>) = SeriesRhythm.line(today, 3, aired, mapOf(16 to "2026-12-21"),
            SeriesRhythm.Facts(status = "Returning Series", seasonSizes = mapOf(3 to 16), finales = mapOf(*finales)), true)
        assertEquals("Her Pazartesi yayında", line())
        assertEquals("Her Pazartesi yayında", line(2 to 16))
        assertEquals("Her Pazartesi yayında  ·  bu sezon 16 bölüm  ·  final 21 Aralık", line(3 to 16))
        // Its final is known by number, not by day yet.
        assertEquals("Her Pazartesi yayında  ·  bu sezon 20 bölüm", line(3 to 20))
    }

    /** A season none of which is out: when it begins, not "bu sezon 15 bölüm" alone (The Pitt, 26 Aralık). */
    @Test fun aSeasonStillToBegin() {
        val coming = mapOf(1 to "2027-01-07", 2 to "2027-01-14")
        fun line(season: Int) = SeriesRhythm.line(today, season, emptyMap(), coming, SeriesRhythm.Facts(finales = mapOf(season to 2)), true)
        assertEquals("3. sezon başlıyor: 7 Ocak  ·  bu sezon 2 bölüm  ·  final 14 Ocak", line(3))
        assertEquals("Dizi başlıyor: 7 Ocak  ·  bu sezon 2 bölüm  ·  final 14 Ocak", line(1))
    }

    @Test fun betweenSeasons() {
        val aired = mapOf(1 to "2026-10-01", 2 to "2026-10-08")
        assertEquals("Dizi final yaptı", SeriesRhythm.line(today, 2, aired, emptyMap(), SeriesRhythm.Facts(status = "Ended"), true))
        assertEquals("Dizi iptal edildi", SeriesRhythm.line(today, 2, aired, emptyMap(), SeriesRhythm.Facts(status = "Canceled"), true))
        assertEquals("Yeni sezon bekleniyor", SeriesRhythm.line(today, 2, aired, emptyMap(), SeriesRhythm.Facts(status = "Returning Series"), true))
        assertEquals("3. sezon başlıyor: 12 Mart",
            SeriesRhythm.line(today, 2, aired, emptyMap(), SeriesRhythm.Facts(status = "Returning Series", nextDate = "2027-03-12", nextSeason = 3), true))
    }
}
