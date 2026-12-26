package tv.lexia.launcher

/**
 * What is new on a platform, and for whom (kullanıcı, 26 Aralık: "bazı filmler yeni platforma girmiş gibi falan
 * eksik yanlış bildirmeler var"). pick.json says of each title every platform that has it and since when
 * ([Pick.on]); a film that came to TV+ yesterday is not new to who has had it on Prime Video for years.
 */
object Arrivals {
    /** On [platform] since [day] ("": there before LeXia looked); [listed]: the day it came onto the list, when that was later. */
    class Place(val platform: String, val day: String, val listed: String = "")

    private const val NEW_DAYS = 30
    /** How long the bell tells it: with the TV off on the day, it was never told (90 of 123 in December). */
    private const val TOLD_DAYS = 3

    /**
     * [p] as it is new to an owner of the platforms [mine] (none chosen: all of them): under the one of his it came
     * to first, with that day. Null when none of his has it, or one of them had it before.
     */
    fun forOwner(p: Pick, mine: Set<String>): Pick? {
        if (p.on.isEmpty()) return p.takeIf { p.provider.isNotEmpty() && (mine.isEmpty() || p.provider in mine) }
        val his = if (mine.isEmpty()) p.on else p.on.filter { it.platform in mine }
        val dated = his.filter { it.day.isNotEmpty() }
        // A season has only the platforms that have it; a title no platform has a day for came out lately, on all of them.
        if (dated.size < his.size && !p.newSeason && p.on.any { it.day.isNotEmpty() }) return null
        val first = dated.minWithOrNull(compareBy({ it.day }, { it.platform != p.provider }))
            ?: his.firstOrNull { it.platform == p.provider } ?: his.firstOrNull() ?: return null
        if (first.day.isNotEmpty() && (Episodes.daysUntil(first.day) ?: 0) < -NEW_DAYS) return null
        return at(p, first)
    }

    /** [p] once for each platform it is new on, for the platforms' own lists. */
    fun each(p: Pick): List<Pick> {
        if (p.on.isEmpty()) return listOf(p)
        val dated = p.on.filter { it.day.isNotEmpty() }
        return (if (dated.isEmpty() || p.newSeason) p.on else dated).map { at(p, it) }
    }

    /** Came to its platform in the last days, or was listed late in them: the bell and the app's badge tell it. */
    fun fresh(p: Pick): Boolean {
        if ((Episodes.daysUntil(p.added) ?: 1) > 0) return false
        return Episodes.daysUntil(listed(p))?.let { it in -TOLD_DAYS..0 } == true
    }

    /** The day [p] could first be told of on its platform. */
    fun listed(p: Pick): String = p.on.firstOrNull { it.platform == p.provider && it.day == p.added }?.listed.orEmpty().ifEmpty { p.added }

    /** The platforms that have a title [now], and the one it is still to come to ([coming], on [day]). */
    class Where(val now: List<String>, val coming: String, val day: String)

    /** Where [p] can be watched (26 Aralık: "Platformda var: APPLE TV+" stood on series that had not begun). */
    fun where(p: Pick): Where {
        val ahead = p.provider.isNotEmpty() && (Episodes.daysUntil(p.added) ?: 0) > 0
        val out = !p.notOutYet()
        val now = if (!out) emptyList() else (listOfNotNull(p.provider.takeIf { it.isNotEmpty() && !ahead }) + p.where).distinct()
        val coming = (if (ahead || !out) p.provider.ifEmpty { p.where.firstOrNull().orEmpty() } else "").takeIf { it !in now }.orEmpty()
        return Where(now, coming, if (ahead) p.added else p.release)
    }

    /** "15 Ocak'ta geliyor", "Yeni sezon 21 Ekim'de": beside the platform it is coming to. */
    fun comingWords(day: String, newSeason: Boolean): String {
        val on = if (Episodes.daysUntil(day) == null) "" else TrailerActivity.locative(SeriesRhythm.date(day))
        return if (newSeason) "Yeni sezon " + on.ifEmpty { "yakında" } else on.ifEmpty { "Yakında" } + " geliyor"
    }

    private fun at(p: Pick, place: Place) = if (place.platform == p.provider && place.day == p.added) p else p.under(place.platform, place.day)
}
