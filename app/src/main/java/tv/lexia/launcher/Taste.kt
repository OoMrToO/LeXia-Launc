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
        decided()
        explorePlayed(ctx, p.key)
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

    // ---------- Out of the bubble ----------

    /**
     * How often a suggestion is "not your genre, but you may like it": one in five at first, then
     * more (up to one in three) when those get played and less (down to one in ten) when they do not.
     */
    fun exploreShare(ctx: Context): Double {
        val o = try { JSONObject(prefs(ctx).getString("tasteExplore", "{}")) } catch (e: Exception) { JSONObject() }
        return exploreShare(o.optInt("shown"), o.optInt("played"))
    }

    internal fun exploreShare(shown: Int, played: Int): Double {
        if (shown < 5) return 0.2
        val rate = played.toDouble() / shown
        return (0.1 + rate * 0.8).coerceIn(0.1, 0.34)
    }

    /** An out-of-the-bubble film [key] was offered now. */
    fun exploreShown(ctx: Context, key: String) = synchronized(LOCK) {
        val o = try { JSONObject(prefs(ctx).getString("tasteExplore", "{}")) } catch (e: Exception) { JSONObject() }
        o.put("shown", o.optInt("shown") + 1)
        val keys = o.optJSONArray("keys") ?: JSONArray()
        keys.put(key)
        val kept = JSONArray()
        for (i in maxOf(0, keys.length() - 30) until keys.length()) kept.put(keys.get(i))
        o.put("keys", kept)
        prefs(ctx).edit().putString("tasteExplore", o.toString()).apply()
    }

    /** [key] was played: if it was offered out of the bubble, that counts for [exploreShare]. */
    private fun explorePlayed(ctx: Context, key: String) = synchronized(LOCK) {
        val o = try { JSONObject(prefs(ctx).getString("tasteExplore", "{}")) } catch (e: Exception) { return }
        val keys = o.optJSONArray("keys") ?: return
        val left = JSONArray()
        var hit = false
        for (i in 0 until keys.length()) if (!hit && keys.optString(i) == key) hit = true else left.put(keys.get(i))
        if (!hit) return
        o.put("keys", left).put("played", o.optInt("played") + 1)
        prefs(ctx).edit().putString("tasteExplore", o.toString()).apply()
    }

    /**
     * Out of the bubble: a well-liked film (IMDb 7,5+) whose genres the owner has no taste signal for
     * yet, or only a mild one; never a genre turned down. Best rated first.
     */
    internal fun outside(pool: List<Pick>, profile: Profile): List<Pick> = pool
        .filter { p -> p.imdb >= 7.5 && p.genres.isNotEmpty() && p.genres.none { profile.score(it) < -0.2 } && p.genres.all { profile.score(it) < 0.3 } }
        .sortedByDescending { it.imdb }

    // ---------- Pace ----------

    /**
     * How the owner watches a series: episodes finished per evening (the middle value) and evenings a
     * week, from the last six weeks; null below three evenings. [finishes] are finish times (ms).
     */
    internal fun pace(finishes: List<Long>, now: Long): Pair<Int, Double>? {
        val since = now - 42 * DAY
        val recent = finishes.filter { it in since..now }
        if (recent.isEmpty()) return null
        val c = Calendar.getInstance()
        val byEvening = recent.groupBy { at ->
            c.timeInMillis = at - 5 * 60 * 60 * 1000L
            c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)
        }
        if (byEvening.size < 3) return null
        val perEvening = byEvening.values.map { it.size }.sorted()
        val episodes = perEvening[perEvening.size / 2]
        val weeks = ((now - recent.min()) / (7.0 * DAY)).coerceAtLeast(1.0)
        val evenings = (byEvening.size / weeks).coerceIn(1.0, 7.0)
        return episodes to evenings
    }

    /**
     * When [left] episodes are done at this pace: the day, as "Cuma" within a week or "12 Aralık"
     * after; with the episodes per evening. Null when the pace is not known.
     */
    fun finishLine(ctx: Context, seriesKey: String, left: Int): String? {
        if (left <= 0) return null
        val finishes = WatchHistory(ctx).finishes().filter { it.key == seriesKey }.map { it.at }
        val now = System.currentTimeMillis()
        val (episodes, evenings) = pace(finishes, now) ?: return null
        return finishLine(left, episodes, evenings, now)
    }

    internal fun finishLine(left: Int, episodes: Int, evenings: Double, now: Long): String {
        val tr = java.util.Locale("tr", "TR")
        val nights = (left + episodes - 1) / episodes
        val days = kotlin.math.ceil(nights * 7.0 / evenings).toInt().coerceAtLeast(nights)
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c.add(Calendar.DAY_OF_YEAR, days - 1)
        val day = when {
            days <= 1 -> "bu akşam"
            days == 2 -> "yarın"
            days <= 7 -> java.text.SimpleDateFormat("EEEE", tr).format(c.time)
            else -> java.text.SimpleDateFormat("d MMMM", tr).format(c.time)
        }
        return "Bu tempoyla $day biter (akşamda $episodes bölüm)"
    }

    // ---------- Indecision ----------

    @Volatile private var browsingSince = 0L
    @Volatile private var looks = 0

    /** A page or a trailer was looked at without playing: counts toward "kararsız". */
    fun looked() {
        val now = System.currentTimeMillis()
        if (browsingSince == 0L || now - browsingSince > 40 * 60 * 1000L) { browsingSince = now; looks = 0 }
        looks++
    }

    /** Five minutes of looking (three pages or trailers at least) and nothing played. */
    fun undecided(): Boolean {
        val since = browsingSince
        return since > 0 && looks >= 3 && System.currentTimeMillis() - since >= 5 * 60 * 1000L
    }

    private fun decided() { browsingSince = 0L; looks = 0 }

    fun byHabit(ctx: Context, titles: List<Pick>): List<Pick> {
        val c = Calendar.getInstance()
        return byHabit(titles, plays(ctx), c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY))
    }
}
