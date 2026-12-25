package tv.lexia.launcher

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the bell's three boxes show (Takvim, Hafta sonu, Platformlar); gathered away from the screen, kept until the next time. */
internal class BellBoxes(val week: List<Day>, val weekend: List<Pick>, val films: Int, val month: List<Pick>, val count: Int, private val today: String) {
    /** [kind]: "episode", "cinema", "digital"; [mine]: watched, in Listem or to be reminded of. */
    class Coming(val pick: Pick, val mine: Boolean, val kind: String)
    class Day(val date: String, val items: List<Coming>)

    /** Two of the same say the same. */
    val sign: String get() = today + week.flatMap { d -> d.items.map { d.date + it.pick.key } } + weekend.map { it.key } + month.map { it.key } + "$films $count"

    /** A picture for each box, not the same one twice. */
    val faces: List<Pick?> by lazy {
        val had = HashSet<String>()
        fun one(l: List<Pick>) = (l.firstOrNull { it.backdrop.isNotEmpty() && it.key !in had } ?: l.firstOrNull { it.backdrop.isNotEmpty() })?.also { had += it.key }
        val days = week.flatMap { it.items }.sortedBy { if (it.mine) 0 else 1 }.map { it.pick }
        listOf(one(days), one(weekend), one(month))
    }

    companion object {
        /** The last ones, if they are of today. */
        val now: BellBoxes? get() = last?.takeIf { it.today == day(0) }
        @Volatile internal var last: BellBoxes? = null

        private fun day(d: Int): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }
            .format(Date(System.currentTimeMillis() + d * 86400_000L))

        /** Reads the film list and the record: not on the main thread. */
        fun gather(ctx: Context): BellBoxes {
            val dates = (0..6).map(::day)
            val by = CalendarActivity.gather(ctx).filter { it.date in dates }.groupBy { it.date }
            val week = dates.map { d -> Day(d, by[d].orEmpty().map { Coming(it.pick, it.mine, it.kind) }.distinctBy { it.pick.key }) }
            val (cinema, streaming) = WeekendActivity.week(ctx)
            val month = PlatformMonthActivity.fresh(ctx)
            // The best known first: a poster says more than a name nobody has heard.
            val weekend = (cinema + streaming).distinctBy { it.key }
            return BellBoxes(week, weekend.filter { it.poster.isNotEmpty() }.sortedByDescending { it.imdb }.take(5),
                cinema.size,
                PlatformMonthActivity.newestFirst(month.flatMap { it.second }).distinctBy { it.key }.take(5), month.sumOf { it.second.size }, dates[0]).also { last = it }
        }
    }
}
