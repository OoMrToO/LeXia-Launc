package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Yeni fragman çıktı": films with a reminder, Listem's films not out yet and the series being watched, asked of
 * TMDB once a day for their trailers.
 * The first answer for a title is only remembered; a trailer that comes after it is told in the bell
 * for [SHOW_DAYS] days (Ayarlar › Bildirimler › "Yeni fragman çıktı"). At most [MAX] titles.
 */
internal object TrailerWatch {
    private const val FILE = "trailer_watch"
    private const val DAY_MS = 20 * 60 * 60 * 1000L
    private const val SHOW_DAYS = 7
    private const val MAX = 30
    @Volatile private var busy = false

    /** A new trailer: the title's key, its name, the YouTube id, what it is ("Fragman 2") and when it was found. */
    class Fresh(val key: String, val title: String, val video: String, val name: String, val at: Long)

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(ctx: Context): JSONObject = try {
        JSONObject(store(ctx).getString("seen", "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** The trailers found in the last [SHOW_DAYS] days, newest first. */
    fun fresh(ctx: Context, now: Long = System.currentTimeMillis()): List<Fresh> {
        val a = read(ctx).optJSONArray("fresh") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { Fresh(it.optString("key"), it.optString("title"), it.optString("video"), it.optString("name"), it.optLong("at")) }
            .filter { it.video.isNotEmpty() && now - it.at < SHOW_DAYS * 24 * 60 * 60 * 1000L }
            .sortedByDescending { it.at }
    }

    /**
     * [p] with the trailer told of ([video]) first among its own. The bell gave the trailer's page the video alone: YouTube
     * did not let it play outside its own app, the page knew no other trailer of the film, and the YouTube app came up over
     * LeXia though a Turkish one of the same film opens in LeXia's player (Arıcı 2; kullanıcı, 29 Aralık). Off the main
     * thread: JSON.
     */
    fun film(p: Pick, video: String, name: String): Pick {
        val low = name.lowercase(java.util.Locale("tr", "TR"))
        val label = p.trailers.firstOrNull { it.key == video }?.label ?: when {
            "altyaz" in low -> "Türkçe altyazılı fragman"
            "dublaj" in low -> "Türkçe dublaj fragman"
            else -> "Yeni fragman"
        }
        val all = ArrayList<Video>()
        all.add(Video(video, label))
        all.addAll(p.trailers)
        if (p.trailer.isNotEmpty()) all.add(Video(p.trailer, "Fragman"))
        return Pick.from(p.toJson().put("trailers", JSONArray(OwnTrailers.numbered(all.distinctBy { it.key }).map { JSONObject().put("k", it.key).put("n", it.label) })))
    }

    /** The YouTube trailers and teasers in a TMDB "videos" answer, by id with their names. */
    internal fun trailers(o: JSONObject?): Map<String, String> {
        val a = o?.optJSONArray("results") ?: return emptyMap()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { it.optString("site") == "YouTube" && it.optString("type") in setOf("Trailer", "Teaser") && it.optString("key").isNotBlank() }
            .associate { it.optString("key") to it.optString("name") }
    }

    /** Of [now], the trailers not in [known]; nothing the first time ([known] null: only remembered). */
    internal fun added(known: Set<String>?, now: Map<String, String>): Map<String, String> =
        if (known == null) emptyMap() else now.filterKeys { it !in known }

    /**
     * The titles watched for new trailers (kullanıcı, 23 Aralık: "hepsine değil"): films with a reminder, then of
     * Listem only the films not out yet and the series being watched ([SeriesMemory.wantsTrailers]).
     */
    internal fun watched(p: Prefs, memory: SeriesMemory): List<Pick> {
        val seen = p.watched
        return (p.reminders.filter { it.key !in seen } + p.watchlist.filter { wanted(it, seen, memory) }).filter { it.id > 0 }.distinctBy { it.key }.take(MAX)
    }

    /** A new trailer of [t], in Listem, is worth telling. */
    private fun wanted(t: Pick, seen: Set<String>, memory: SeriesMemory): Boolean =
        if (t.isSeries) memory.wantsTrailers(t, listed = true) else t.notOutYet() && t.key !in seen

    /** For the bell: each title's newest trailer found, by the title's key ([watched]'s titles only). */
    fun news(ctx: Context, p: Prefs, memory: SeriesMemory): Map<String, Pair<Pick, Fresh>> {
        val fresh = fresh(ctx)
        if (fresh.isEmpty()) return emptyMap()
        val titles = watched(p, memory).associateBy { it.key }
        return fresh.distinctBy { it.key }.mapNotNull { f -> titles[f.key]?.let { f.key to (it to f) } }.toMap()
    }

    /** Asks TMDB again when the last answer is a day old and the notice is on; [done] runs after (on its thread). */
    fun refresh(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (busy || "trailer" in Prefs(app).noticeOff) return
        val old = read(app)
        if (System.currentTimeMillis() - old.optLong("at") < DAY_MS) return
        busy = true
        Thread {
            Perf.belowScreen()
            try {
                val titles = watched(Prefs(app), SeriesMemory(MediaPlaybackStore(app)))
                val ids = old.optJSONObject("ids") ?: JSONObject()
                val fresh = old.optJSONArray("fresh") ?: JSONArray()
                val now = System.currentTimeMillis()
                var asked = 0
                for (p in titles) {
                    val kind = if (p.isSeries) "tv" else "movie"
                    val o = TmdbDiscover.json("$kind/${p.id}/videos", mapOf("include_video_language" to "tr,en,null")) ?: continue
                    asked++
                    val got = trailers(o)
                    val keep = ids.optJSONArray(p.key)
                    val known = keep?.let { k -> (0 until k.length()).map { k.optString(it) }.toSet() }
                    for ((video, name) in added(known, got)) {
                        fresh.put(JSONObject().put("key", p.key).put("title", p.title).put("video", video).put("name", name).put("at", now))
                    }
                    ids.put(p.key, JSONArray(((known ?: emptySet()) + got.keys).toList()))
                }
                // Nothing came (no internet): asked again next time, not in a day.
                if (titles.isNotEmpty() && asked == 0) return@Thread
                // Old notices go; the remembered trailers of titles no longer in Listem too.
                val live = (0 until fresh.length()).mapNotNull { fresh.optJSONObject(it) }.filter { now - it.optLong("at") < SHOW_DAYS * 24 * 60 * 60 * 1000L }
                val inList = titles.map { it.key }.toSet()
                val kept = JSONObject()
                for (k in ids.keys()) if (k in inList) kept.put(k, ids.get(k))
                store(app).edit().putString("seen", JSONObject().put("at", now).put("ids", kept).put("fresh", JSONArray(live)).toString()).apply()
                done()
            } catch (_: Exception) {
            } finally {
                busy = false
            }
        }.start()
    }
}
