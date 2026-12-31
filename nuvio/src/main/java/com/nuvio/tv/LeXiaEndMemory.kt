// LeXia's own (not Nuvio code): "Öğrenen jenerik".
package com.nuvio.tv

import android.content.Context
import org.json.JSONArray
import kotlin.math.abs

/**
 * A series nobody has marked the credits of: how long before an episode's end the viewer went on to the next one by
 * hand is kept for the season. Once two episodes agree, "Sonraki bölüm" comes there. The card going on by itself
 * must never cut a scene: of the two the later place is taken, and one closed there makes LeXia forget the season.
 */
object LeXiaEndMemory {
    const val PROVIDER = "learned"
    internal const val FILE = "learned_end"
    private const val KEEP = 4
    private const val NEAR_MS = 15_000L
    private const val SHORTEST_MS = 20_000L
    private const val LONGEST_MS = 4 * 60_000L
    private const val SHORTEST_EPISODE_MS = 10 * 60_000L

    class Sample(val episode: Int, val left: Long)

    /** How long before the end the next episode was asked for, when that can be the credits; null otherwise. */
    fun credits(positionMs: Long, durationMs: Long): Long? =
        (durationMs - positionMs).takeIf { positionMs > 0 && durationMs >= SHORTEST_EPISODE_MS && it in SHORTEST_MS..LONGEST_MS }

    /** How long before the end the credits are thought to begin (ms); null when not sure. */
    fun guess(samples: List<Sample>): Long? {
        val (a, b) = samples.takeLast(2).takeIf { it.size == 2 } ?: return null
        return if (abs(a.left - b.left) <= NEAR_MS) minOf(a.left, b.left) else null
    }

    fun samples(context: Context, season: String): List<Sample> = try {
        val a = JSONArray(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(season, "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { Sample(it.optInt(0), it.optLong(1)) } }
    } catch (_: Exception) {
        emptyList()
    }

    fun learn(context: Context, season: String, sample: Sample) {
        val list = (samples(context, season).filter { it.episode != sample.episode } + sample).takeLast(KEEP)
        val a = JSONArray(list.map { JSONArray(listOf(it.episode, it.left)) })
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(season, a.toString()).apply()
    }

    fun forget(context: Context, season: String) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(season).apply()
}
