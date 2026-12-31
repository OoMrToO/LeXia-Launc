// LeXia's own (not Nuvio code): "Öğrenen Girişi atla".
package com.nuvio.tv

import android.content.Context
import org.json.JSONArray
import kotlin.math.abs

/**
 * A series nobody has marked (IntroDB, AniSkip, the file's chapters): the place skipped by hand near
 * the start of an episode is kept for its season, and the next episodes show "Girişi atla" there. Two
 * episodes that do not agree: it is not known, nothing is shown until two do.
 */
object LeXiaIntroMemory {
    const val PROVIDER = "learned"
    internal const val FILE = "learned_intro"
    private const val KEEP = 4
    /** Two episodes' intros agree when they start this near each other (ms). */
    private const val NEAR_MS = 15_000L

    class Sample(val episode: Int, val start: Long, val end: Long)

    /** Where [episode]'s intro is thought to be (ms), from what was skipped in the season; null when not sure. */
    fun guess(samples: List<Sample>, episode: Int): Pair<Long, Long>? {
        samples.lastOrNull { it.episode == episode }?.let { return it.start to it.end }
        val last = samples.lastOrNull() ?: return null
        val before = samples.dropLast(1).lastOrNull() ?: return last.start to last.end
        if (abs(last.start - before.start) > NEAR_MS || abs(last.end - before.end) > NEAR_MS) return null
        // From the earlier start, and never past the earlier end: no scene is jumped over.
        return minOf(last.start, before.start) to minOf(last.end, before.end)
    }

    fun samples(context: Context, season: String): List<Sample> = try {
        val a = JSONArray(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(season, "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { Sample(it.optInt(0), it.optLong(1), it.optLong(2)) } }
    } catch (_: Exception) {
        emptyList()
    }

    fun learn(context: Context, season: String, sample: Sample) {
        val list = (samples(context, season).filter { it.episode != sample.episode } + sample).takeLast(KEEP)
        val a = JSONArray(list.map { JSONArray(listOf(it.episode, it.start, it.end)) })
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(season, a.toString()).apply()
    }

    /**
     * Tells a skip over the intro from the place read twice a second: jumps forward (and small ones back)
     * close together, begun in the first minutes, then the film left to play. Its length says whether it
     * was an intro.
     */
    class Learner {
        private var pos = -1L
        private var at = 0L
        private var start = -1L
        private var end = 0L
        private var jumpedAt = 0L

        fun feed(position: Long, now: Long): Pair<Long, Long>? {
            val was = pos
            val passed = now - at
            pos = position
            at = now
            if (was < 0) return null
            val moved = position - was
            // Playing (up to double speed) or standing still is no jump.
            val jump = moved > passed * 2 + JUMP_MS || moved < -JUMP_MS
            if (jump) {
                if (start < 0) {
                    if (moved < 0 || was !in EARLIEST_START_MS..LATEST_START_MS) return null
                    start = was
                }
                end = position
                jumpedAt = now
                return null
            }
            if (start < 0 || now - jumpedAt < SETTLED_MS || position <= end) return null
            val found = start to end
            start = -1L
            return found.takeIf { it.second - it.first in SHORTEST_MS..LONGEST_MS }
        }

        private companion object {
            const val JUMP_MS = 3_000L
            /** Before this it is the player going to the place left last time. */
            const val EARLIEST_START_MS = 3_000L
            const val LATEST_START_MS = 12 * 60_000L
            const val SETTLED_MS = 8_000L
            const val SHORTEST_MS = 20_000L
            const val LONGEST_MS = 150_000L
        }
    }
}
