package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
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
    private const val PAST = 6
    @Volatile private var busy = false

    /**
     * For [SeriesMemory]: [past], what was the last episode out before each new one came ("a whole season at
     * once" is one step); [sizes], episodes in each season before the last; [since], the day the last season began.
     */
    class Facts(val past: List<Ep>, val sizes: Map<Int, Int>, val since: String)

    @Volatile private var known: Map<Int, Facts> = emptyMap()

    fun facts(id: Int): Facts? = known[id]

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
        remember(o)
    }

    /** The [Facts] in what is kept of each series ([ids], by TMDB id). */
    internal fun remember(ids: JSONObject) {
        val out = HashMap<Int, Facts>()
        for (k in ids.keys()) {
            val e = ids.optJSONObject(k) ?: continue
            val past = e.optJSONArray("past")
            val sizes = e.optJSONObject("sizes")
            out[k.toIntOrNull() ?: continue] = Facts(
                (0 until (past?.length() ?: 0)).mapNotNull { Ep.of(":" + past!!.optString(it)) },
                sizes?.keys()?.asSequence()?.mapNotNull { s -> s.toIntOrNull()?.let { it to sizes.optInt(s) } }?.filter { it.second > 0 }?.toMap().orEmpty(),
                e.optString("since"))
        }
        known = out
    }

    /**
     * What TMDB says of a series ([o]), as kept; [old] is what was kept before: when a newer episode is out,
     * the one that was the last goes to "past" (the latest [PAST] of them).
     */
    internal fun kept(o: JSONObject, old: JSONObject?): JSONObject {
        val e = JSONObject()
        val last = episode(o.optJSONObject("last_episode_to_air"))
        last?.let { e.put("last", it) }
        episode(o.optJSONObject("next_episode_to_air"))?.let { e.put("next", it) }
        val now = Ep.of(next(last))
        val was = Ep.of(next(old?.optJSONObject("last")))
        val past = old?.optJSONArray("past")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val all = if (was != null && now != null && now > was) past + "${was.season}:${was.number}" else past
        if (all.isNotEmpty()) e.put("past", JSONArray(all.distinct().takeLast(PAST)))
        val seasons = o.optJSONArray("seasons")
        val sizes = JSONObject()
        for (i in 0 until (seasons?.length() ?: 0)) {
            val s = seasons!!.optJSONObject(i) ?: continue
            val number = s.optInt("season_number")
            if (now == null || number <= 0) continue
            // The season on now also counts its episodes not out yet: only the ones before it are whole.
            if (number < now.season) sizes.put("$number", s.optInt("episode_count"))
            if (number == now.season) e.put("since", s.optString("air_date"))
        }
        if (sizes.length() > 0) e.put("sizes", sizes)
        return e
    }

    /** Asks TMDB again when the last answer is a day old; [done] runs after (on its thread). */
    fun refresh(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (busy || System.currentTimeMillis() - read(app).optLong("at") < DAY_MS) return
        busy = true
        Thread {
            Perf.belowScreen()
            try {
                val series = WatchHistory(app).entries().map { it.pick }.filter { it.isSeries && it.id > 0 }.distinctBy { it.id }.take(MAX)
                val before = read(app).optJSONObject("ids")
                val ids = JSONObject()
                var asked = 0
                for (p in series) {
                    val old = before?.optJSONObject(p.id.toString())
                    val o = TmdbDiscover.json("tv/${p.id}")
                    if (o != null) asked++
                    val e = if (o != null) kept(o, old) else old ?: continue
                    ids.put(p.id.toString(), e)
                    Episodes.own(p.id, next(e.optJSONObject("last")), next(e.optJSONObject("next")))
                }
                // Nothing came (no internet): asked again next time, not in a day.
                if (series.isNotEmpty() && asked == 0) return@Thread
                remember(ids)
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
