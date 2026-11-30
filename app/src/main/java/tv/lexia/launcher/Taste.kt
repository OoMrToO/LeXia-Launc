package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.tanh

/**
 * What LeXia has learned about the owner, kept on the TV only (file "taste"), nothing sent anywhere.
 *
 * - Plays: each start of a film or episode, with its genres, the weekday and the hour.
 * - Opens: film pages looked at lately (from the search, the rows): "anında tepki", for six hours.
 * - Sound: dubbed or subtitled, per genre, from the sources the owner actually played.
 * - Active: the last moment the TV was used each evening, for the usual bedtime.
 *
 * [profile] folds these together with "Beğendim", "Bana önerme", finished and abandoned titles into
 * a [Profile] that scores how well a title fits ([Profile.fit]) and orders genres ([Profile.genres]).
 */
internal object Taste {
    private const val FILE = "taste"
    private const val MAX_PLAYS = 400
    private const val MAX_OPENS = 40
    private const val MAX_SOUND = 200
    private const val OPEN_MS = 6 * 60 * 60 * 1000L
    private const val DAY = 24 * 60 * 60 * 1000L
    private val LOCK = Any()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(ctx: Context, key: String): JSONArray = try {
        JSONArray(prefs(ctx).getString(key, "[]"))
    } catch (e: Exception) {
        JSONArray()
    }

    private fun append(ctx: Context, key: String, o: JSONObject, max: Int) = synchronized(LOCK) {
        val a = read(ctx, key)
        a.put(o)
        val out = JSONArray()
        for (i in maxOf(0, a.length() - max) until a.length()) out.put(a.get(i))
        prefs(ctx).edit().putString(key, out.toString()).apply()
    }

    private fun genres(list: List<String>) = JSONArray().also { a -> list.forEach { a.put(it) } }

    private fun list(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }

    // ---------- Recording ----------

    /** [p] (a film, or a series' episode) started playing now. */
    fun played(ctx: Context, p: Pick) {
        val c = Calendar.getInstance()
        append(ctx, "tastePlays", JSONObject()
            .put("key", p.key).put("series", p.isSeries).put("g", genres(p.genres))
            .put("dow", c.get(Calendar.DAY_OF_WEEK)).put("h", c.get(Calendar.HOUR_OF_DAY))
            .put("at", c.timeInMillis), MAX_PLAYS)
        active(ctx)
    }

    /** The page of [p] was opened now. */
    fun opened(ctx: Context, p: Pick) {
        if (p.genres.isEmpty()) return
        append(ctx, "tasteOpens", JSONObject().put("g", genres(p.genres)).put("at", System.currentTimeMillis()), MAX_OPENS)
        changed()
    }

    /** A source was played for [p]: [turkish] is the source's "Dublaj" / "Altyazılı" tag (or empty). */
    fun sound(ctx: Context, p: Pick, turkish: String) {
        val dub = when (turkish) { "Dublaj" -> true; "Altyazılı" -> false; else -> return }
        append(ctx, "tasteSound", JSONObject().put("g", genres(p.genres)).put("dub", dub), MAX_SOUND)
    }

    /** The TV is in use now: kept as the evening's latest moment (after 18:00, or before 05:00 = the night before). */
    fun active(ctx: Context) = synchronized(LOCK) {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        if (h in 5..17) return
        val minute = (if (h < 5) h + 24 else h) * 60 + c.get(Calendar.MINUTE)
        if (h < 5) c.add(Calendar.DAY_OF_YEAR, -1)
        val night = "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
        val o = try { JSONObject(prefs(ctx).getString("tasteActive", "{}")) } catch (e: Exception) { JSONObject() }
        if (o.optInt(night, 0) >= minute) return
        o.put(night, minute)
        // Keep the last three weeks of evenings.
        val keys = o.keys().asSequence().toList()
        if (keys.size > 21) keys.sortedBy { k -> k.split("-").let { it[0].toInt() * 400 + it[1].toInt() } }
            .take(keys.size - 21).forEach { o.remove(it) }
        prefs(ctx).edit().putString("tasteActive", o.toString()).apply()
    }

    // ---------- Reading ----------

    class Play(val key: String, val series: Boolean, val genres: List<String>, val dow: Int, val hour: Int, val at: Long)

    fun plays(ctx: Context): List<Play> {
        val a = read(ctx, "tastePlays")
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Play(o.optString("key"), o.optBoolean("series"), list(o.optJSONArray("g")), o.optInt("dow"), o.optInt("h"), o.optLong("at"))
        }
    }

    /** Usual bedtime in minutes after midnight of the evening (23:30 = 1410, 00:30 = 1470); null below five evenings. */
    fun bedtime(ctx: Context): Int? {
        val o = try { JSONObject(prefs(ctx).getString("tasteActive", "{}")) } catch (e: Exception) { return null }
        val v = o.keys().asSequence().map { o.optInt(it) }.filter { it > 0 }.sorted().toList()
        return bedtime(v)
    }

    internal fun bedtime(evenings: List<Int>): Int? {
        if (evenings.size < 5) return null
        val s = evenings.sorted()
        return s[s.size / 2]
    }

    /**
     * Dubbed (true) or subtitled (false) for a title in [genres], when the owner has chosen one way at
     * least three times out of four in those genres (four plays or more); null to keep the default.
     */
    fun wantsDub(ctx: Context, genres: List<String>): Boolean? {
        val a = read(ctx, "tasteSound")
        val picks = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            list(o.optJSONArray("g")) to o.optBoolean("dub")
        }
        return wantsDub(picks, genres)
    }

    internal fun wantsDub(picks: List<Pair<List<String>, Boolean>>, genres: List<String>): Boolean? {
        if (genres.isEmpty()) return null
        // The most telling genre first: animation and family films are where dubbing usually differs.
        val near = picks.filter { (g, _) -> g.any { it in genres } }
        if (near.size < 4) return null
        val dub = near.count { it.second }
        return when {
            dub * 4 >= near.size * 3 -> true
            (near.size - dub) * 4 >= near.size * 3 -> false
            else -> null
        }
    }

    /** Genres of pages opened in the last six hours. */
    private fun recentOpens(ctx: Context): List<String> {
        val a = read(ctx, "tasteOpens")
        val now = System.currentTimeMillis()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { now - it.optLong("at") < OPEN_MS }
            .flatMap { list(it.optJSONArray("g")) }
    }

    // ---------- Profile ----------

    /** Everything [profile] weighs, as plain data (so it can be tested without a TV). */
    class Signals(
        val liked: List<List<String>>,
        val disliked: List<List<String>>,
        /** Finished films and series: genres, year, runtime. */
        val finished: List<Pick>,
        /** Left early and not touched for a while. */
        val abandoned: List<Pick>,
        val recentGenres: List<String>
    )

    class Profile(private val genreScore: Map<String, Double>, private val decades: Map<Int, Double>, private val runtime: Int) {
        /** Genres from best liked to least, only those with any signal. */
        val genres: List<String> = genreScore.entries.sortedByDescending { it.value }.map { it.key }

        fun score(genre: String): Double = genreScore[genre] ?: 0.0

        /** How well [p] fits, as a multiplier around 1 (about 0.6 to 1.8). */
        fun fit(p: Pick): Double {
            val g = p.genres.map { score(it) }
            // The mean and the best genre both count: a liked genre lifts a film even next to a plain one.
            var m = if (g.isEmpty()) 1.0 else exp(0.55 * (g.sum() / g.size + g.max()))
            val decade = p.year.take(4).toIntOrNull()?.let { it / 10 * 10 }
            if (decade != null) m *= 1.0 + 0.25 * (decades[decade] ?: 0.0)
            if (!p.isSeries && runtime > 0 && p.runtime > runtime + 40) m *= 0.85
            return m.coerceIn(0.6, 1.8)
        }

        val empty: Boolean get() = genreScore.isEmpty()
    }

    internal fun profile(s: Signals): Profile {
        val w = HashMap<String, Double>()
        fun add(gs: List<String>, v: Double) { for (g in gs.distinct()) w[g] = (w[g] ?: 0.0) + v }
        s.liked.forEach { add(it, 2.0) }
        s.disliked.forEach { add(it, -2.0) }
        s.finished.forEach { add(it.genres, 1.0) }
        s.abandoned.forEach { add(it.genres, -1.0) }
        add(s.recentGenres.distinct(), 1.5)
        val genreScore = w.filterValues { it != 0.0 }.mapValues { tanh(it.value / 4.0) }
        val years = s.finished
            .mapNotNull { it.year.take(4).toIntOrNull()?.let { y -> y / 10 * 10 } }
        val decades = if (years.size < 5) emptyMap() else years.groupingBy { it }.eachCount()
            .mapValues { (it.value.toDouble() / years.size) * 2 - 0.2 }
        val runtimes = s.finished.filter { !it.isSeries && it.runtime > 0 }.map { it.runtime }.sorted()
        val runtime = if (runtimes.size < 5) 0 else runtimes[runtimes.size / 2]
        return Profile(genreScore, decades, runtime)
    }

    @Volatile private var cache: Pair<Long, Profile>? = null

    /** [profile], kept ten minutes (the home screen asks for it at each refresh). */
    fun cached(ctx: Context): Profile {
        val now = System.currentTimeMillis()
        cache?.let { if (now - it.first < 10 * 60 * 1000L) return it.second }
        return profile(ctx).also { cache = now to it }
    }

    /** Forget [cached] (a like, a "Bana önerme", a page looked at): the next read learns it. */
    fun changed() { cache = null }

    /** The owner's profile now (reads history and marks; call off the main thread when it can wait). */
    fun profile(ctx: Context, prefs: Prefs = Prefs(ctx)): Profile {
        val store = MediaPlaybackStore(ctx)
        val history = WatchHistory(ctx).entries()
        val now = System.currentTimeMillis()
        val finished = history.filter { it.finishedAt > 0 }.map { it.pick }
        val abandoned = history.filter { e ->
            if (e.finishedAt > 0 || now - e.playedAt < 10 * DAY) return@filter false
            val mark = WatchMarks.of(store, e.pick) ?: return@filter false
            if (e.pick.isSeries) isEarlyStop(mark.episode) else (mark.fraction ?: 1f) < 0.3f
        }.map { it.pick }
        return profile(Signals(prefs.liked.values.toList(), prefs.disliked.values.toList(), finished, abandoned, recentOpens(ctx)))
    }

    /** A series stopped in its first season's first two episodes. */
    private fun isEarlyStop(episode: String?): Boolean {
        val m = Regex("S(\\d+) · B(\\d+)").find(episode ?: return false) ?: return false
        return m.groupValues[1].toInt() == 1 && m.groupValues[2].toInt() <= 2
    }

    // ---------- Habits ----------

    /**
     * Orders [titles] by what the owner usually plays now: a title played at about this hour
     * (±2) on this kind of day (weekday / weekend) comes first, then the kind (film or series) mostly
     * played at this time; otherwise the given order stays.
     */
    internal fun byHabit(titles: List<Pick>, plays: List<Play>, dow: Int, hour: Int): List<Pick> {
        if (plays.size < 6) return titles
        fun weekend(d: Int) = d == Calendar.SATURDAY || d == Calendar.SUNDAY
        fun near(p: Play) = weekend(p.dow) == weekend(dow) &&
            ((p.hour - hour + 24) % 24).let { it <= 2 || it >= 22 }
        val now = plays.filter { near(it) }
        val seriesShare = if (now.size >= 4) now.count { it.series }.toDouble() / now.size else 0.5
        val hits = now.groupingBy { it.key }.eachCount()
        return titles.withIndex().sortedWith(compareBy<IndexedValue<Pick>>(
            { -(hits[it.value.key] ?: 0).coerceAtMost(3) },
            { if (it.value.isSeries) -(seriesShare - 0.5) else (seriesShare - 0.5) },
            { it.index }
        )).map { it.value }
    }

    fun byHabit(ctx: Context, titles: List<Pick>): List<Pick> {
        val c = Calendar.getInstance()
        return byHabit(titles, plays(ctx), c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY))
    }
}
