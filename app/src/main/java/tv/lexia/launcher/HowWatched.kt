package tv.lexia.launcher

/**
 * How much a watched title says about the owner's taste, told by how it was watched and never asked
 * (27 Aralık, kullanıcı "tüm öneriler"): a film finished in one go, or a series watched evening after
 * evening, says more than one that took a week. One episode of a series does not make it a liked one
 * (it counted as much as a whole series), and "Diziyi bıraktım" is heard.
 */
internal object HowWatched {
    /** Said nothing yet, or little: not learned from as liked, not offered as "gibi". */
    const val ENOUGH = 0.5
    private const val DAY = 24 * 60 * 60 * 1000L
    /** Two episodes at most and nothing for this long: it was left. */
    private const val LEFT_MS = 30 * DAY

    /**
     * A film that was finished: [days] different days it was played on, [finishes] times it was
     * finished (days apart). A day not known (0) says nothing.
     */
    fun film(days: Int, finishes: Int): Double = when {
        finishes >= 2 -> 1.5
        days == 1 -> 1.25
        days == 2 -> 1.0
        days >= 3 -> 0.7
        else -> 1.0
    }

    /**
     * A series with episodes finished at [at] (one time for each episode); [last]: when it was last
     * played. Null when it was left: by hand ([letGo]) in its beginning, or after an episode or two
     * long ago. With no episode kept (a record from before they were) it counts as it always did.
     */
    fun series(at: List<Long>, last: Long, letGo: Boolean, now: Long): Double? {
        val n = at.size
        if (letGo) return if (n <= 5) null else 0.3
        if (n == 0) return 1.0
        if (n <= 2) return if (now - last > LEFT_MS) null else 0.3
        val base = when { n <= 4 -> 0.7; n <= 7 -> 1.0; else -> 1.25 }
        // Three episodes within a day: it could not be put down.
        val sorted = at.sorted()
        val binge = (0..sorted.size - 3).any { sorted[it + 2] - sorted[it] <= DAY }
        return if (binge) base * 1.2 else base
    }
}
