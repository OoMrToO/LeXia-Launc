package tv.lexia.launcher

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * A real picture for an episode that TMDB and the add-ons have none for (27 Aralık): TVmaze's, free and without a
 * key. Asked only when a card would otherwise show the series' own picture, once for the whole series, and kept
 * while LeXia runs.
 */
internal object SpareStills {
    /** An episode's picture and the day it aired. */
    class Still(val picture: String, val day: String)
    private class Known(val stills: Map<String, Still>, val until: Long)

    private const val HOST = "https://api.tvmaze.com"
    /** No answer (or no such series) is asked again after this long. */
    private const val AGAIN_MS = 10 * 60_000L
    /** Two lists may tell a day apart for the same evening; further apart it is another episode under the same number. */
    private const val SAME_DAYS = 2L

    private val known = ConcurrentHashMap<String, Known>()
    private val waiting = HashMap<String, MutableList<() -> Unit>>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    /** What asks the internet; a test puts its own in. */
    @Volatile internal var get: (String) -> String? = { Net.get(it) }

    /**
     * [then] on the main thread with [e]'s picture, if there is one; it may be at once. Called on the main thread. Where
     * TVmaze has none, or the episode is still to come, one out of its own trailer ([film]: the series' TMDB id).
     */
    fun of(e: MediaEpisode, film: Int = 0, then: (String) -> Unit) {
        if (e.season < 0 || e.episode <= 0) return
        val series = e.id.substringBefore(':')
        val trailer = { EpisodeTrailers.still(film, e.season, e.episode).ifEmpty { null }?.let(then); Unit }
        if (!series.matches(IMDB) || e.released.length >= 10 && e.released.take(10) > SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())) return trailer()
        val answer = { pick(known[series]?.stills.orEmpty(), e)?.let(then) ?: trailer() }
        if ((known[series]?.until ?: 0L) > System.currentTimeMillis()) return answer()
        waiting[series]?.let { it.add(answer); return }
        waiting[series] = mutableListOf(answer)
        if (!Perf.fetch("stills:$series") {
                val found = try { read(series) } catch (_: Exception) { emptyMap() }
                known[series] = Known(found, if (found.isEmpty()) System.currentTimeMillis() + AGAIN_MS else Long.MAX_VALUE)
                main.post { waiting.remove(series)?.forEach { it() } }
            }) waiting.remove(series)
    }

    private fun read(series: String): Map<String, Still> {
        val id = JSONObject(get("$HOST/lookup/shows?imdb=$series") ?: return emptyMap()).optInt("id")
        if (id <= 0) return emptyMap()
        return stills(JSONArray(get("$HOST/shows/$id/episodes") ?: return emptyMap()))
    }

    internal fun stills(list: JSONArray): Map<String, Still> {
        val out = HashMap<String, Still>()
        for (i in 0 until list.length()) {
            val e = list.optJSONObject(i) ?: continue
            val picture = e.optJSONObject("image")?.let { it.optString("original").ifBlank { it.optString("medium") } }.orEmpty()
            if (!picture.startsWith("https://") || e.isNull("number")) continue
            out["${e.optInt("season", -1)}:${e.optInt("number")}"] = Still(picture, e.optString("airdate"))
        }
        return out
    }

    /** The picture of the same episode: the same number, and the same evening where both tell the day. */
    internal fun pick(stills: Map<String, Still>, e: MediaEpisode): String? {
        val s = stills["${e.season}:${e.episode}"] ?: return null
        val days = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val apart = try { (days.parse(s.day)!!.time - days.parse(e.released.take(10))!!.time) / 86_400_000L } catch (_: Exception) { 0L }
        return s.picture.takeIf { apart in -SAME_DAYS..SAME_DAYS }
    }

    internal fun forget() { known.clear(); waiting.clear() }

    private val IMDB = Regex("tt\\d{5,}")
}
