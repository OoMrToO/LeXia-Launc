package tv.lexia.launcher

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Haftalık diziler (16 Aralık, kullanıcı "hepsini yap"): the line under a series' episodes that
 * says how it comes out: its channel, its day ("Her Salı yayında"), how long the season is and when
 * its final is; a break ("2 hafta ara verdi · sonraki bölüm 5 Ocak"); and, between seasons, what is
 * next ("Dizi final yaptı", "Dizi iptal edildi", "3. sezon başlıyor: 12 Mart", "Yeni sezon
 * bekleniyor"). Also the countdown on an episode not out yet. Dates are "yyyy-MM-dd"; no clock is
 * read here ([today] is given), so it is tested as it is.
 */
internal object SeriesRhythm {

    /** What TMDB says of the series as a whole ([MediaAddonRepository.tmdbShowFacts]). */
    class Facts(
        val status: String = "",
        val network: String = "",
        val seasonSizes: Map<Int, Int> = emptyMap(),
        val nextDate: String = "",
        val nextSeason: Int = 0,
        /** Season to the number of its last episode, where TMDB marks one as its final. */
        val finales: Map<Int, Int> = emptyMap(),
        /** How long an episode is; 0 unknown. */
        val episodeMinutes: Int = 0,
        /** Season to its own poster ([SeasonPosters]). */
        val seasonPosters: Map<Int, String> = emptyMap()
    )

    private val tr = Locale.forLanguageTag("tr-TR")

    private fun parse(day: String): Long? {
        if (day.length < 10) return null
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return try { f.parse(day.take(10))?.time } catch (_: Exception) { null }
    }

    /** Whole days from [from] to [to]; null when either is not a date. */
    fun days(from: String, to: String): Int? {
        val a = parse(from) ?: return null
        val b = parse(to) ?: return null
        return Math.round((b - a) / 86_400_000.0).toInt()
    }

    private fun format(day: String, pattern: String): String {
        val at = parse(day) ?: return day
        return SimpleDateFormat(pattern, tr).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(at))
    }

    /** "Salı" for "2026-12-22". */
    fun weekday(day: String): String = format(day, "EEEE")

    /** "22 Aralık". */
    fun date(day: String): String = format(day, "d MMMM")

    /**
     * The day a weekly series comes out, from its last episodes' dates (two to four of them, each a
     * week after the one before, all on one weekday); null otherwise.
     */
    fun weeklyDay(aired: List<String>): String? {
        val last = aired.filter { parse(it) != null }.map { it.take(10) }.distinct().sorted().takeLast(4)
        if (last.size < 2) return null
        val gaps = last.zipWithNext { a, b -> days(a, b) ?: return null }
        if (gaps.any { it != 7 }) return null
        return weekday(last.last())
    }

    /** On a card not out yet: "Bugün yayında", "Yarın", "Salı · 6 gün kaldı", "5 Ocak · 20 gün kaldı". */
    fun countdown(today: String, day: String): String {
        val d = days(today, day) ?: return "Henüz yayınlanmadı"
        return when {
            d <= 0 -> "Bugün yayında"
            d == 1 -> "Yarın yayında"
            d < 7 -> "${weekday(day)}  ·  $d gün kaldı"
            else -> "${date(day)}  ·  $d gün kaldı"
        }
    }

    /**
     * The line itself. [aired] and [coming]: the newest season's episodes out and not out yet
     * (number to date, the date may be blank); [platform]: the series is on a streaming platform
     * (its logo is on the page already, so no channel is named).
     */
    fun line(
        today: String,
        season: Int,
        aired: Map<Int, String>,
        coming: Map<Int, String>,
        facts: Facts?,
        platform: Boolean
    ): String {
        val parts = ArrayList<String>()
        facts?.network?.takeIf { it.isNotBlank() && !platform && PlatformCatalog.canonical(it) == null }?.let { parts.add(it) }
        val next = coming.values.filter { parse(it) != null && (days(today, it) ?: -1) >= 0 }.minOrNull()
        if (next != null || coming.isNotEmpty()) {
            val lastOut = aired.values.filter { parse(it) != null }.maxOrNull()
            val gap = if (next != null && lastOut != null) days(lastOut, next) else null
            val weekly = weeklyDay(aired.values.toList())
            when {
                // None of it is out yet: when it begins.
                next != null && aired.isEmpty() -> parts.add((if (season > 1) "$season. sezon" else "Dizi") + " başlıyor: ${date(next)}")
                // A week more than the usual one between two episodes: a break.
                next != null && gap != null && gap >= 13 -> {
                    val weeks = ((gap - 7) + 3) / 7
                    parts.add("Dizi $weeks hafta ara verdi  ·  sonraki bölüm ${date(next)}")
                }
                weekly != null -> parts.add("Her $weekly yayında")
            }
            // Only a final TMDB marks: a weekly series' episodes come to it one or two ahead, and the last one it
            // knew was called the final (26 Aralık, Uzak Şehir: "bu sezon 16 bölüm · final 28 Aralık").
            facts?.finales?.get(season)?.takeIf { it > (aired.keys.maxOrNull() ?: 0) }?.let { last ->
                parts.add("bu sezon $last bölüm")
                (coming[last] ?: "").takeIf { parse(it) != null }?.let { parts.add("final ${date(it)}") }
            }
        } else if (facts != null) {
            val nextSeason = facts.nextSeason.takeIf { it > season && parse(facts.nextDate) != null && (days(today, facts.nextDate) ?: -1) >= 0 }
            when {
                nextSeason != null -> parts.add("$nextSeason. sezon başlıyor: ${date(facts.nextDate)}")
                facts.status == "Ended" -> parts.add("Dizi final yaptı")
                facts.status == "Canceled" -> parts.add("Dizi iptal edildi")
                facts.status == "Returning Series" || facts.status == "In Production" -> parts.add("Yeni sezon bekleniyor")
            }
        }
        return parts.joinToString("  ·  ")
    }
}
