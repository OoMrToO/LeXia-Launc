package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Bölüm fragmanları: the newest episode trailer of a series, from the day's list ("episode_trailers",
 * scripts/episode_trailers.py: official YouTube pages only). The TV asks nothing for it (TV, 22 Aralık:
 * "sürekli sorgulayacak, yoracak şekilde yapmamalı"). Told in the bell, and "Fragman" on the series' page opens it.
 */
internal object EpisodeTrailers {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    /** A weekly series' trailer is out for about a week; one from a list not renewed since is no news. */
    private const val FRESH_MS = 9 * DAY_MS
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /**
     * A trailer: its YouTube id, whose episode, which one of that episode's (1, 2…) and when it came out.
     * [season]: a foreign series' (Turkish ones count their episodes from the first season on), else 0.
     * [of]: the same episode as TMDB counts it, with its day when known.
     */
    class Found(val video: String, val episode: Int, val part: Int, val posted: Long, val season: Int = 0, val of: Episodes.Next? = null, val sharp: String = "", val channel: String = "") {
        /** What to play: the same trailer where it is sharp and light ([ChannelTrailers], [DailyTrailers]), else YouTube's. */
        val play: String get() = listOf(channel, sharp).firstOrNull { it.isNotEmpty() && OwnTrailers.open(it) } ?: video
        val episodeLabel: String get() = (if (season > 0) "$season. sezon " else "") + "$episode. bölüm"
        val label: String get() = "$episodeLabel " + (if (part > 1) "$part. " else "") + "fragmanı"
    }

    /** By the series' TMDB id. */
    @Volatile private var found: Map<Int, Found> = emptyMap()

    /** Reads the day's list (off the main thread). */
    fun load(o: JSONObject) {
        val a = o.optJSONArray("episode_trailers") ?: JSONArray()
        val out = HashMap<Int, Found>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val of = e.optJSONObject("of")?.let { Episodes.Next(it.optString("date"), it.optInt("season"), it.optInt("episode")) }
            val t = Found(e.optString("video"), e.optInt("episode"), e.optInt("part", 1), e.optLong("at"), e.optInt("season"), of,
                e.optString("dm").takeIf { it.isNotEmpty() && !OwnTrailers.youTubeOnly }?.let { DailyTrailers.key(it) }?.takeIf { DailyTrailers.mine(it) }.orEmpty(),
                ChannelTrailers.key(e.optString("own")))
            if (t.sharp.isNotEmpty()) DailyTrailers.over(t.sharp, e.optDouble("dm_end", 0.0))
            if (e.optInt("id") > 0 && t.episode > 0 && ID.matches(t.video)) out[e.optInt("id")] = t
        }
        found = out
    }

    /** The day's list has a trailer for [p]. */
    fun has(p: Pick): Boolean = p.id > 0 && p.id in found

    /**
     * The trailer of [p]'s coming episode, or null: none, too old, or its episode is out by now ([out], the last
     * one out). Whether the owner is to be shown it is [SeriesMemory]'s to say.
     */
    fun coming(p: Pick, out: Episodes.Next?): Found? {
        if (!p.isSeries || p.id <= 0) return null
        val t = found[p.id] ?: return null
        if (System.currentTimeMillis() - t.posted > FRESH_MS) return null
        // The episode it is for, as TMDB counts it (the channel's "79. bölüm" is "3. sezon 16. bölüm" there).
        val of = Ep.of(t.of) ?: Ep.of(Episodes.Next("", t.season, t.episode))
        if (of != null) {
            if (Ep.of(out)?.let { it >= of } == true) return null
            if (t.of != null && (Episodes.daysUntil(t.of.date) ?: 0) < 0) return null
            return t
        }
        return if (out != null && out.date > dayOf(t.posted)) null else t
    }

    /** The day in Türkiye, as TMDB writes an episode's. */
    private fun dayOf(at: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(at))

    /** [video] was watched: the bell has nothing more to say about it (as if read long ago). */
    fun watched(ctx: Context, video: String) {
        val prefs = Prefs(ctx)
        val o = try { JSONObject(prefs.noticeSeenAt.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
        prefs.noticeSeenAt = o.put("eptrailer:$video", System.currentTimeMillis() - 7 * DAY_MS).toString()
    }

    /** [p] with [t] first among its trailers, its own after it for the "Fragmanlar" menu (off the main thread: JSON). */
    fun film(p: Pick, t: Found): Pick {
        val all = ArrayList<Video>()
        if (t.play != t.video) all.add(Video(t.play, t.label))
        all.add(Video(t.video, t.label))
        all.addAll(p.trailers)
        if (p.trailer.isNotEmpty()) all.add(Video(p.trailer, "Fragman"))
        StreailerTrailers.cached(p)?.let { all.add(Video(it.key, it.label)) }
        return Pick.from(p.toJson().put("trailers", JSONArray(OwnTrailers.numbered(all.distinctBy { it.key }).map { JSONObject().put("k", it.key).put("n", it.label) })))
    }
}
