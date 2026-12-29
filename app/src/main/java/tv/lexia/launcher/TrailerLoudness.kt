package tv.lexia.launcher

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * How loud each of LeXia's own trailers is, measured beforehand (scripts/trailer_loudness.py; kullanıcı, 29 Aralık: Apple's
 * came half as loud as the others). YouTube tells it itself ([YouTubeStreams.level]). The day's list has them under "loud",
 * by the video: Dailymotion's id, Apple's number, a channel's address.
 */
internal object TrailerLoudness {
    /** As loud as this (LUFS): YouTube's own level is -14, most of what LeXia opens elsewhere is -14 to -19. */
    private const val WANTED = -16.0
    private const val MOST = 10
    private val NUMBER = Regex("[?&]a=(\\d+)")
    private val known = ConcurrentHashMap<String, Double>()

    fun load(list: JSONObject) {
        val o = list.optJSONObject("loud") ?: return
        val now = HashMap<String, Double>()
        for (k in o.keys()) o.optDouble(k).takeIf { it in -60.0..0.0 }?.let { now[k] = it }
        known.putAll(now)
        known.keys.retainAll(now.keys)
    }

    private fun of(key: String, source: TrailerSource): Double? = known[when {
        DailyTrailers.mine(key) -> key.removePrefix("LXD").trimStart('_')
        AppleTrailers.mine(key) -> NUMBER.find(source.video)?.groupValues?.get(1).orEmpty()
        else -> source.video
    }]

    /** [source] told how much to turn it down ([TrailerSource.level]) or to lift it ([TrailerSource.lift]). */
    fun told(key: String, source: TrailerSource): TrailerSource {
        val by = WANTED - (of(key, source) ?: return source)
        return if (by < 0) source.copy(level = Math.pow(10.0, by / 20).toFloat())
        else source.copy(lift = Math.round(by).toInt().coerceAtMost(MOST))
    }

    internal fun clearForTests() = known.clear()
}
