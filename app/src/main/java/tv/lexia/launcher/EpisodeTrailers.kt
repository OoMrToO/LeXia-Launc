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
    private val EPISODE_KEY = Regex("^(.+):\\d+:\\d+$")

    /**
     * A trailer: its YouTube id, whose episode, which one of that episode's (1, 2…) and when it came out.
     * [season]: a foreign series' (Turkish ones count their episodes from the first season on), else 0.
     */
    class Found(val video: String, val episode: Int, val part: Int, val posted: Long, val season: Int = 0) {
        val label: String get() = (if (season > 0) "$season. sezon " else "") + "$episode. bölüm " + (if (part > 1) "$part. " else "") + "fragmanı"
    }

    /** By the series' TMDB id. */
    @Volatile private var found: Map<Int, Found> = emptyMap()

    /** Reads the day's list (off the main thread). */
    fun load(o: JSONObject) {
        val a = o.optJSONArray("episode_trailers") ?: JSONArray()
        val out = HashMap<Int, Found>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val t = Found(e.optString("video"), e.optInt("episode"), e.optInt("part", 1), e.optLong("at"), e.optInt("season"))
            if (e.optInt("id") > 0 && t.episode > 0 && ID.matches(t.video)) out[e.optInt("id")] = t
        }
        found = out
    }

    /**
     * The trailer of [p]'s coming episode, or null: none, too old, its episode is out by now, or [p] is not one
     * the owner follows ("takip etmediğim dizinin niye fragmanını göreyim"). Followed: watched in LeXia up to its
     * last episode; and a Turkish one in Listem ([listed]), unless it is being watched from behind (it may be
     * followed on television). A foreign one in Listem may be there to be started one day: it would give it away.
     */
    fun shown(p: Pick, store: MediaPlaybackStore, listed: Boolean): Found? {
        if (!p.isSeries || p.id <= 0) return null
        val t = found[p.id] ?: return null
        if (System.currentTimeMillis() - t.posted > FRESH_MS) return null
        if (Episodes.recent(p, 60)?.let { it.date > dayOf(t.posted) } == true) return null
        val seen = seenLast(p, store)
        return t.takeIf { if (listed && t.season == 0) seen != false else seen == true }
    }

    /** Whether [p]'s last episode out was watched in LeXia; null when it was never played here or that is not known. */
    private fun seenLast(p: Pick, store: MediaPlaybackStore): Boolean? {
        val last = Episodes.recent(p, 60)?.takeIf { it.season > 0 && it.episode > 0 } ?: return null
        val id = EPISODE_KEY.find(store.last(p.key))?.groupValues?.get(1) ?: return null
        val episode = "$id:${last.season}:${last.episode}"
        return store.isFinished(episode) || (store.progress(episode) ?: 0f) >= WatchMarks.NEARLY_DONE
    }

    /** The day in Türkiye, as TMDB writes an episode's. */
    private fun dayOf(at: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(at))

    /** For the bell: the series followed that have a new trailer ([shown]); off the main thread. */
    fun news(ctx: Context): List<Pair<Pick, Found>> {
        if (found.isEmpty()) return emptyList()
        val store = MediaPlaybackStore(ctx)
        val listem = Prefs(ctx).watchlist
        val listed = listem.map { it.key }.toSet()
        return (listem + WatchHistory(ctx).entries().map { it.pick })
            .filter { it.isSeries && it.id > 0 }.distinctBy { it.id }
            .mapNotNull { p -> shown(p, store, p.key in listed)?.let { p to it } }
    }

    /** [p] with [t] first among its trailers, its own after it for the "Fragmanlar" menu (off the main thread: JSON). */
    fun film(p: Pick, t: Found): Pick {
        val all = ArrayList<Video>()
        all.add(Video(t.video, t.label))
        all.addAll(p.trailers)
        if (p.trailer.isNotEmpty()) all.add(Video(p.trailer, "Fragman"))
        StreailerTrailers.cached(p)?.let { all.add(Video(it.key, it.label)) }
        return Pick.from(p.toJson().put("trailers", JSONArray(all.distinctBy { it.key }.map { JSONObject().put("k", it.key).put("n", it.label) })))
    }
}
