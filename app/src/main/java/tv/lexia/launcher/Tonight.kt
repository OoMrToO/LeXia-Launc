package tv.lexia.launcher

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * "Senin için" suits the evening (27 Aralık, kullanıcı "tüm öneriler"): what the owner plays at this
 * time of such a day, a film or an episode, and how long a film they have time for. It changes a few
 * times a day only ([slot]), so the row does not move under the remote.
 */
internal object Tonight {
    /** The day in four parts; after midnight is still the evening before. */
    enum class Part(val from: Int) { NIGHT(23), EVENING(18), DAY(12), MORNING(5) }

    class Slot(val weekend: Boolean, val part: Part)

    fun slot(dow: Int, hour: Int): Slot {
        val h = if (hour < 5) hour + 24 else hour
        val day = if (hour < 5) (dow + 5) % 7 + 1 else dow
        // Friday evening is the weekend's; Sunday evening has work after it.
        val late = h >= 18
        val weekend = when (day) {
            Calendar.FRIDAY -> late
            Calendar.SATURDAY -> true
            Calendar.SUNDAY -> !late
            else -> false
        }
        return Slot(weekend, Part.entries.first { h >= it.from })
    }

    /**
     * How much more (or less) each title suits [now] than another. [runtimes]: how long the films the
     * owner knows are, by key; [bedtime] as [Taste.bedtime] gives it. Too little known: every title 1.
     */
    fun lens(plays: List<Taste.Play>, runtimes: Map<String, Int>, bedtime: Int?, now: Slot): (Pick) -> Double {
        val near = plays.filter { p -> slot(p.dow, p.hour).let { it.weekend == now.weekend && it.part == now.part } }
        val series = if (near.size < 6) 0.5 else near.count { it.series }.toDouble() / near.size
        val lengths = near.filter { !it.series }.distinctBy { it.key }.mapNotNull { runtimes[it.key] }.filter { it > 0 }.sorted()
        val usual = if (lengths.size < 4) 0 else lengths[lengths.size / 2]
        // Room until bed, from the middle of this part of the evening.
        val start = when (now.part) { Part.NIGHT -> 23 * 60 + 30; Part.EVENING -> 20 * 60 + 30; else -> 0 }
        val room = if (bedtime == null || start == 0) 0 else (bedtime - start).coerceAtLeast(60) + 30
        return { p ->
            var w = Math.exp(0.6 * (series - 0.5) * if (p.isSeries) 1 else -1)
            if (!p.isSeries && p.runtime > 0) {
                if (room > 0 && p.runtime > room) w *= 0.75
                if (usual > 0 && p.runtime > usual + 30) w *= 0.88
            }
            w
        }
    }

    class Known(val plays: List<Taste.Play>, val runtimes: Map<String, Int>, val bedtime: Int?)

    /**
     * Keşfet's rows with no order of their own (not the Top 10, nor what is new or coming): what suits the
     * owner and this time of day a little further in front; each title still keeps near its place.
     */
    fun order(list: List<Pick>, weigh: (Pick) -> Double): List<Pick> =
        list.withIndex().sortedByDescending { (i, p) -> weigh(p) - 0.03 * i }.map { it.value }

    /** How well a title suits the owner now, from what is already worked out; null when nothing is yet. */
    fun suits(): ((Pick) -> Double)? {
        val taste = Taste.known()?.takeIf { !it.empty } ?: return null
        val k = Taste.evening ?: return null
        val lens = lens(k.plays, k.runtimes, k.bedtime, now())
        return { p -> taste.fit(p) * lens(p) }
    }

    fun now(): Slot = Calendar.getInstance(TimeZone.getDefault(), Locale.ROOT).let { slot(it.get(Calendar.DAY_OF_WEEK), it.get(Calendar.HOUR_OF_DAY)) }
}
