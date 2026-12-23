package tv.lexia.launcher

/**
 * Where the owner stands with a film or series, in one word, for every page to agree on: the
 * poster's bar, "Yarım kalanlar", the film page, suggestions. Worked out from the two records
 * LeXia already keeps — where it was left ([MediaPlaybackStore], through [WatchMarks]) and when it
 * was played and finished ([WatchHistory]) — never kept on its own, so it cannot go out of step.
 */
internal enum class WatchState {
    /** Never played in LeXia (or only for a moment). */
    NOT_STARTED,
    /** A series between episodes: the last one was finished and the next one is out. */
    WATCHING,
    /** Stopped part way into the film or episode: it goes on from there. */
    RESUMABLE,
    /** Watched to the end (a series: every episode out). */
    FINISHED,
    /** Finished before, and started again. */
    REWATCHING,
    /** Left part way and not touched for [STALE_MS]: for "Eskiler" (never removed by itself). */
    ABANDONED;

    /** Belongs in "Yarım kalanlar" (an abandoned one still does: only the owner moves it). */
    val continues: Boolean get() = this == WATCHING || this == RESUMABLE || this == REWATCHING || this == ABANDONED

    companion object {
        /** A month without touching it: the same age at which the player lets go of a place. */
        const val STALE_MS = 30L * 24 * 60 * 60 * 1000

        fun of(store: MediaPlaybackStore, history: WatchHistory.Entry?, p: Pick, now: Long = System.currentTimeMillis()): WatchState =
            of(WatchMarks.of(store, p), history?.playedAt ?: 0L, history?.finishedAt ?: 0L, p.isSeries, now)
                .let { if ((it == WATCHING || it == RESUMABLE) && SeriesMemory(store).again(p)) REWATCHING else it }

        /** [of] from plain data (tested without a TV). */
        internal fun of(marks: WatchMarks.State?, playedAt: Long, finishedAt: Long, series: Boolean, now: Long): WatchState {
            val last = maxOf(marks?.at ?: 0L, playedAt)
            val stale = last > 0L && now - last > STALE_MS
            // Played, but no place kept: finished, or only a moment (or its place was let go).
            if (marks == null) return if (finishedAt > 0L) FINISHED else NOT_STARTED
            if (marks.fraction != null) {
                // A film finished once and now part way again: watched again. (An episode part way is
                // the series going on, whatever was finished before.)
                if (!series && finishedAt > 0L && finishedAt < marks.at) return if (stale) ABANDONED else REWATCHING
                return if (stale) ABANDONED else RESUMABLE
            }
            // Finished the last thing played: a series with the next episode out goes on.
            if (series && marks.episode != null) return if (stale) ABANDONED else WATCHING
            return FINISHED
        }
    }
}
