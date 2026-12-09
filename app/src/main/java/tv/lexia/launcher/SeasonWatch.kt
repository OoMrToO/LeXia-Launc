package tv.lexia.launcher

import android.content.Context
import org.json.JSONObject

/**
 * The series the owner watched, asked of TMDB once a day: their last and next episode. The day's
 * list only knows the series it carries; with this, a new season of a series watched months ago
 * is told too ("Yeni sezon geliyor", "Yeni sezon çıktı"). At most [MAX] series, the last played first.
 */
internal object SeasonWatch {
    private const val FILE = "season_watch"
    private const val DAY_MS = 20 * 60 * 60 * 1000L
    private const val MAX = 25
    @Volatile private var busy = false

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(ctx: Context): JSONObject = try {
        JSONObject(store(ctx).getString("shows", "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** What was asked last time, to [Episodes] (off the main thread). */
    fun load(ctx: Context) {
        val o = read(ctx).optJSONObject("ids") ?: return
        for (k in o.keys()) {
            val id = k.toIntOrNull() ?: continue
            val e = o.optJSONObject(k) ?: continue
            Episodes.own(id, next(e.optJSONObject("last")), next(e.optJSONObject("next")))
        }
    }

    /** Asks TMDB again when the last answer is a day old; [done] runs after (on its thread). */
    fun refresh(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (busy || System.currentTimeMillis() - read(app).optLong("at") < DAY_MS) return
        busy = true
        Thread {
            try {
                val series = WatchHistory(app).entries().map { it.pick }.filter { it.isSeries && it.id > 0 }.distinctBy { it.id }.take(MAX)
                val ids = JSONObject()
                for (p in series) {
                    val o = TmdbDiscover.json("tv/${p.id}") ?: continue
                    val e = JSONObject()
                    episode(o.optJSONObject("last_episode_to_air"))?.let { e.put("last", it) }
                    episode(o.optJSONObject("next_episode_to_air"))?.let { e.put("next", it) }
                    ids.put(p.id.toString(), e)
                    Episodes.own(p.id, next(e.optJSONObject("last")), next(e.optJSONObject("next")))
                }
                // Nothing came (no internet): asked again next time, not in a day.
                if (series.isNotEmpty() && ids.length() == 0) return@Thread
                store(app).edit().putString("shows", JSONObject().put("at", System.currentTimeMillis()).put("ids", ids).toString()).apply()
                done()
            } catch (_: Exception) {
            } finally {
                busy = false
            }
        }.start()
    }

    /** TMDB's episode as kept: its day, season, number and kind (a season's first is a premiere). */
    internal fun episode(o: JSONObject?): JSONObject? {
        val date = o?.optString("air_date").orEmpty()
        if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) return null
        val season = o!!.optInt("season_number")
        val number = o.optInt("episode_number")
        val kind = when {
            number == 1 && season > 1 -> "premiere"
            o.optString("episode_type") == "finale" -> "finale"
            else -> ""
        }
        return JSONObject().put("date", date).put("season", season).put("episode", number).put("kind", kind)
    }

    private fun next(o: JSONObject?): Episodes.Next? {
        val date = o?.optString("date").orEmpty()
        if (date.isEmpty()) return null
        return Episodes.Next(date, o!!.optInt("season"), o.optInt("episode"), o.optString("kind"))
    }
}
