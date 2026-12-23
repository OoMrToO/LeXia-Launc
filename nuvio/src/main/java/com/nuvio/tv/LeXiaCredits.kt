package com.nuvio.tv

import com.nuvio.tv.data.repository.SkipInterval

/**
 * Where the closing credits of what is playing start, as the player knows it (the same records "Jeneriği atla" goes
 * by): leaving there is having watched it, leaving before is not, however long the credits are (kullanıcı, 23 Aralık).
 */
object LeXiaCredits {
    private val TYPES = setOf("movie-credits", "outro", "ed", "mixed-ed")
    /** Earlier than this share of the film they are of another cut, or of something else. */
    private const val EARLIEST_PERCENT = 75L
    /** More than this after them: the episode goes on, they are not its end. */
    private const val STORY_AFTER_MS = 4 * 60_000L

    /** From which millisecond on; 0 when it is not known, or cannot be so for a video of [durationMs]. */
    fun startMs(skips: List<SkipInterval>, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        val credits = skips
            .filter { it.type in TYPES && it.startTime.isFinite() && it.endTime.isFinite() && it.startTime * 1000 < durationMs }
            .maxByOrNull { it.startTime } ?: return 0L
        val start = (credits.startTime * 1000).toLong()
        val after = durationMs - (credits.endTime * 1000).toLong()
        return if (start * 100 >= durationMs * EARLIEST_PERCENT && after <= STORY_AFTER_MS) start else 0L
    }
}
