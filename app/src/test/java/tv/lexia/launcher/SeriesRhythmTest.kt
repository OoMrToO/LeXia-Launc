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
            SeriesRhythm.Facts(status = "Returning Series", network = "ATV", seasonSizes = mapOf(1 to 5)),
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
        assertEquals("Dizi 3 hafta ara verdi  ·  sonraki bölüm 5 Ocak  ·  bu sezon 3 bölüm  ·  final 5 Ocak", line)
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
