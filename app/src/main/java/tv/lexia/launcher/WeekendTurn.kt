package tv.lexia.launcher

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * Hafta sonu: what stands first on its pages from day to day. They were in the order of their score, so the same few
 * films stood there every day (the owner, 31 Aralık: "her gün aynı şeyleri görüyorum"). Now what has just come goes
 * first, then what the page has not shown yet; what it showed on several days steps back, and those alike change places
 * every day. Within a day nothing moves.
 */
internal object WeekendTurn {
    /** On how many days a film was shown and on which one last (days since 1970, in Türkiye). */
    class Shown(val days: Int, val last: Int)

    /** Shown this often it is as far back as it goes. */
    private const val MOST = 3
    /** Not shown for this long, it is new again. */
    private const val FORGET = 21
    /** How much of a day's luck there is beside the score. */
    private const val LUCK = 2.5

    fun today(at: Long = System.currentTimeMillis()): Int =
        Math.floorDiv(at + TimeZone.getTimeZone("Europe/Istanbul").getOffset(at), 86_400_000L).toInt()

    fun read(kept: String): Map<String, Shown> {
        val o = try { JSONObject(kept.ifBlank { "{}" }) } catch (_: Exception) { return emptyMap() }
        return o.keys().asSequence().mapNotNull { k -> o.optJSONArray(k)?.let { k to Shown(it.optInt(0), it.optInt(1)) } }.toMap()
    }

    /** [kept] with [keys] shown on [day] in it: a day counts once, however often the page is opened. */
    fun add(kept: String, keys: Collection<String>, day: Int = today()): String {
        val all = read(kept).filterValues { day - it.last < FORGET }.toMutableMap()
        for (k in keys) {
            val was = all[k]
            if (was?.last != day) all[k] = Shown((was?.days ?: 0) + 1, day)
        }
        return JSONObject().also { o -> for ((k, s) in all) o.put(k, org.json.JSONArray().put(s.days).put(s.last)) }.toString()
    }

    /** [films] in [day]'s order; [fresh]: it has only just come. */
    fun order(films: List<Pick>, shown: Map<String, Shown>, day: Int = today(), fresh: (Pick) -> Boolean = { false }): List<Pick> {
        // The days before this one: opened again today, the page stands as it was.
        fun before(p: Pick) = shown[p.key]?.let { if (day - it.last >= FORGET) 0 else if (it.last == day) it.days - 1 else it.days } ?: 0
        fun luck(p: Pick) = java.util.Random(p.key.hashCode() * 31L + day * 7919L).nextDouble() * LUCK
        return films.map { p -> Triple(p, if (fresh(p) && before(p) < 2) -1 else before(p).coerceAtMost(MOST), p.imdb + luck(p)) }
            .sortedWith(compareBy<Triple<Pick, Int, Double>> { it.second }.thenByDescending { it.third }).map { it.first }
    }
}
