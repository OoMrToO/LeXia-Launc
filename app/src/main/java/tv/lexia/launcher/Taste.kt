package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.tanh

/**
 * What LeXia has learned about the owner, kept on the TV (file "taste"); it leaves only inside
 * the owner's own locked backup, when that is on ([Backup]).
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
    private val EPISODE_MARK = Regex("S(\\d+) · B(\\d+)")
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
        playedOffer(ctx, p.key)
        ReasonCard.played(ctx, p.key)
        changed()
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
        // Read again only when the record changed ("Kaldığın yerden" asks at every return home).
        val raw = prefs(ctx).getString("tastePlays", "[]") ?: "[]"
        playsMemo?.let { (text, list) -> if (text === raw) return list }
        val a = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
        val list = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Play(o.optString("key"), o.optBoolean("series"), list(o.optJSONArray("g")), o.optInt("dow"), o.optInt("h"), o.optLong("at"))
        }
        playsMemo = raw to list
        return list
    }

    @Volatile private var playsMemo: Pair<String, List<Play>>? = null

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
        /** Genres of pages opened in the last hours. */
        val recentGenres: List<String>,
        /** When each of [finished] was finished (ms), same order; empty = all count fully. */
        val finishedAt: List<Long> = emptyList(),
        /** Genres of what was played in the last two weeks (one entry per play). */
        val recentPlays: List<String> = emptyList(),
        /** The owner's own corrections: genre to [FIX_LOVE], [FIX_NEUTRAL] or [FIX_HATE]. */
        val fixes: Map<String, Int> = emptyMap(),
        val now: Long = 0L,
        /** A title's mood and topic words ("m:gerilimli", "k:soygun"); empty when none is known. */
        val tagsOf: (Pick) -> List<String> = { emptyList() },
        /** How much each of [finished] says, by how it was watched ([HowWatched]), same order; empty = all count fully. */
        val strength: List<Double> = emptyList()
    ) {
        internal fun strengthOf(i: Int) = strength.getOrElse(i) { 1.0 }
    }

    /**
     * How sure LeXia is about a genre. A single film says little: [STRONG] needs three titles or a
     * correction, [WEAK] two (or one "Beğendim"); [TEMPORARY] is what the last days show without a
     * longer history; [DISLIKED] needs two titles turned down or left, or a correction.
     */
    enum class Level { STRONG, WEAK, TEMPORARY, DISLIKED, UNKNOWN }

    const val FIX_LOVE = 1
    const val FIX_NEUTRAL = 0
    const val FIX_HATE = -1

    class Profile(
        private val genreScore: Map<String, Double>,
        private val decades: Map<Int, Double>,
        private val runtime: Int,
        private val levels: Map<String, Level> = emptyMap(),
        /** Genres the owner corrected (they are not learned any more). */
        val fixed: Set<String> = emptySet(),
        /** Moods and topics learned from what was finished or left ("k:soygun" → -1..1). */
        private val tagScore: Map<String, Double> = emptyMap(),
        private val tagsOf: (Pick) -> List<String> = { emptyList() },
        /** Finished by the record, but not enjoyed by the way it was watched: an episode or two, or let go ([HowWatched]). */
        val faint: Set<String> = emptySet(),
        private val finishedOf: Map<String, List<String>> = emptyMap(),
        private val leftOf: Map<String, List<String>> = emptyMap()
    ) {
        /** The titles a genre or word was learned from (three at most): the finished ones, of a disliked one those left. */
        fun because(key: String): List<String> {
            val v = tagScore[key] ?: score(key)
            return (if (v < 0) leftOf[key] else if (v > 0) finishedOf[key] else null).orEmpty()
        }

        /** Genres from best liked to least, only those with any signal. */
        val genres: List<String> = genreScore.entries.sortedByDescending { it.value }.map { it.key }

        fun score(genre: String): Double = genreScore[genre] ?: 0.0

        fun level(genre: String): Level = levels[genre] ?: Level.UNKNOWN

        /** Genres the owner likes, for long or lately: best first. */
        val liked: List<String> get() = genres.filter { level(it) == Level.STRONG || level(it) == Level.WEAK || level(it) == Level.TEMPORARY }

        /** Genres known to be disliked (never just one film left early). */
        val disliked: Set<String> get() = levels.filterValues { it == Level.DISLIKED }.keys

        /** How well [p] fits, as a multiplier around 1 (about 0.6 to 1.8). */
        fun fit(p: Pick): Double {
            val g = p.genres.map { score(it) }
            // The mean and the best genre both count: a liked genre lifts a film even next to a plain one.
            var m = if (g.isEmpty()) 1.0 else exp(0.55 * (g.sum() / g.size + g.max()))
            val decade = p.year.take(4).toIntOrNull()?.let { it / 10 * 10 }
            if (decade != null) m *= 1.0 + 0.25 * (decades[decade] ?: 0.0)
            if (tooLong(p)) m *= 0.85
            // Mood and topic: finer than the genre ("soygun", "gerilimli"); a gentler lift than it.
            val t = if (tagScore.isEmpty()) emptyList() else tagsOf(p).map { tagScore[it] ?: 0.0 }
            if (t.any { it != 0.0 }) m *= exp(0.3 * (t.sum() / t.size + t.max()))
            return m.coerceIn(0.6, 1.8)
        }

        /** [p] is a film well longer than those the owner finishes. */
        fun tooLong(p: Pick): Boolean = !p.isSeries && runtime > 0 && p.runtime > runtime + 40

        /** Topics, moods and lands learned, the surest first: word to how much (-1..1). */
        val words: List<Pair<String, Double>> get() = tagScore.entries.sortedByDescending { Math.abs(it.value) }.map { it.key to it.value }

        /** The topic or mood of [p] the owner clearly likes most ("k:soygun", "m:gerilimli"); null if none. */
        fun likedTag(p: Pick): String? {
            if (tagScore.isEmpty()) return null
            return tagsOf(p).filter { (tagScore[it] ?: 0.0) >= 0.3 }.maxByOrNull { tagScore[it] ?: 0.0 }
        }

        val empty: Boolean get() = genreScore.isEmpty()
    }

    /** A finished title counts fully for three months, then less (half at about eight months, never under a third). */
    internal fun decay(at: Long, now: Long): Double {
        if (at <= 0L || now <= 0L) return 1.0
        val days = (now - at) / DAY.toDouble()
        if (days <= 90) return 1.0
        return Math.pow(0.5, (days - 90) / 150.0).coerceAtLeast(0.35)
    }

    internal fun profile(s: Signals): Profile {
        val w = HashMap<String, Double>()
        val pos = HashMap<String, Int>()
        val neg = HashMap<String, Int>()
        val likes = HashMap<String, Int>()
        fun add(gs: List<String>, v: Double, count: HashMap<String, Int>?) {
            for (g in gs.distinct()) {
                w[g] = (w[g] ?: 0.0) + v
                if (count != null) count[g] = (count[g] ?: 0) + 1
            }
        }
        s.liked.forEach { add(it, 2.0, pos); it.distinct().forEach { g -> likes[g] = (likes[g] ?: 0) + 1 } }
        s.disliked.forEach { add(it, -2.0, neg) }
        s.finished.forEachIndexed { i, p -> 
            val v = s.strengthOf(i)
            add(p.genres, v * decay(s.finishedAt.getOrElse(i) { 0L }, s.now), if (v >= HowWatched.ENOUGH) pos else null)
        }
        // Leaving one film early says little (it was late, the source was bad): a genre falls only
        // when it was left twice or more.
        val left = HashMap<String, Int>()
        s.abandoned.forEach { p -> p.genres.distinct().forEach { left[it] = (left[it] ?: 0) + 1 } }
        for ((g, n) in left) {
            w[g] = (w[g] ?: 0.0) + (if (n >= 2) -1.0 * n else -0.4)
            if (n >= 2) neg[g] = (neg[g] ?: 0) + n
        }
        val long = w.filterValues { it != 0.0 }.mapValues { tanh(it.value / 4.0) }
        // The last days: pages looked at and what was played; it lifts, but less than a long habit.
        val t = HashMap<String, Double>()
        s.recentGenres.distinct().forEach { t[it] = (t[it] ?: 0.0) + 1.0 }
        s.recentPlays.groupingBy { it }.eachCount().forEach { (g, n) -> t[g] = (t[g] ?: 0.0) + 0.5 * n.coerceAtMost(4) }
        val temp = t.mapValues { tanh(it.value / 3.0) * 0.6 }

        val score = HashMap<String, Double>()
        val levels = HashMap<String, Level>()
        for (g in (long.keys + temp.keys + s.fixes.keys.filterNot(::isWord))) {
            val l = long[g] ?: 0.0
            val tp = temp[g] ?: 0.0
            when (s.fixes[g]) {
                FIX_LOVE -> { score[g] = maxOf(l + tp, 0.8); levels[g] = Level.STRONG; continue }
                FIX_HATE -> { score[g] = -0.8; levels[g] = Level.DISLIKED; continue }
                FIX_NEUTRAL -> continue
            }
            val v = l + 0.5 * tp
            if (v != 0.0) score[g] = v
            val p = pos[g] ?: 0
            levels[g] = when {
                l <= -0.3 && (neg[g] ?: 0) >= 2 -> Level.DISLIKED
                l >= 0.45 && p >= 3 -> Level.STRONG
                l >= 0.12 && (p >= 2 || (likes[g] ?: 0) >= 1) -> Level.WEAK
                tp >= 0.2 && l > -0.3 -> Level.TEMPORARY
                else -> Level.UNKNOWN
            }
        }
        val whole = s.finished.filterIndexed { i, _ -> s.strengthOf(i) >= HowWatched.ENOUGH }
        val years = whole
            .mapNotNull { it.year.take(4).toIntOrNull()?.let { y -> y / 10 * 10 } }
        val decades = if (years.size < 5) emptyMap() else years.groupingBy { it }.eachCount()
            .mapValues { (it.value.toDouble() / years.size) * 2 - 0.2 }
        val runtimes = whole.filter { !it.isSeries && it.runtime > 0 }.map { it.runtime }.sorted()
        val runtime = if (runtimes.size < 5) 0 else runtimes[runtimes.size / 2]
        // What each was learned from, the surest first.
        fun titles(of: List<Pick>): Map<String, List<String>> {
            val m = HashMap<String, MutableList<String>>()
            for (p in of) for (k in (p.genres + s.tagsOf(p)).distinct()) m.getOrPut(k) { ArrayList() }.let { if (it.size < 3 && p.title !in it) it.add(p.title) }
            return m
        }
        val surest = s.finished.withIndex().filter { s.strengthOf(it.index) >= HowWatched.ENOUGH }.sortedByDescending { s.strengthOf(it.index) }.map { it.value }
        return Profile(score, decades, runtime, levels, s.fixes.keys, tags(s), s.tagsOf,
            s.finished.filterIndexed { i, _ -> s.strengthOf(i) < HowWatched.ENOUGH }.mapTo(HashSet()) { it.key } + s.abandoned.map { it.key },
            titles(surest), titles(s.abandoned))
    }

    /**
     * Moods and topics: a finished title adds to its words, a title left twice takes away. A word
     * counts only after two titles say the same, so one film does not make a taste.
     */
    internal fun tags(s: Signals): Map<String, Double> {
        val w = HashMap<String, Double>()
        val n = HashMap<String, Int>()
        s.finished.forEachIndexed { i, p ->
            if (s.strengthOf(i) < HowWatched.ENOUGH) return@forEachIndexed
            val v = s.strengthOf(i) * decay(s.finishedAt.getOrElse(i) { 0L }, s.now)
            for (t in s.tagsOf(p).distinct()) { w[t] = (w[t] ?: 0.0) + v; n[t] = (n[t] ?: 0) + 1 }
        }
        val left = HashMap<String, Int>()
        s.abandoned.forEach { p -> s.tagsOf(p).distinct().forEach { left[it] = (left[it] ?: 0) + 1 } }
        for ((t, k) in left) {
            w[t] = (w[t] ?: 0.0) - (if (k >= 2) 1.0 * k else 0.4)
            if (k >= 2) n[t] = (n[t] ?: 0) + k
        }
        val out = HashMap(w.filter { (t, v) -> v != 0.0 && (n[t] ?: 0) >= 2 }.mapValues { tanh(it.value / 4.0) })
        // The owner's own word on one of them.
        for ((t, v) in s.fixes) if (isWord(t)) when (v) {
            FIX_LOVE -> out[t] = maxOf(out[t] ?: 0.0, 0.8)
            FIX_HATE -> out[t] = -0.8
            else -> out.remove(t)
        }
        return out
    }

    /** A topic ("k:"), mood ("m:") or land ("u:"), not a genre. */
    fun isWord(key: String): Boolean = key.length > 2 && key[1] == ':'

    /**
     * Genres played clearly more in the last month than before (at least three plays lately, twice
     * their earlier share): "changing interests". Needs ten earlier plays to compare with.
     */
    internal fun rising(plays: List<Play>, now: Long): List<String> {
        val since = now - 30 * DAY
        val recent = plays.filter { it.at >= since }
        val before = plays.filter { it.at in 1 until since }
        if (recent.size < 3 || before.size < 10) return emptyList()
        val r = recent.flatMap { it.genres.distinct() }.groupingBy { it }.eachCount()
        val b = before.flatMap { it.genres.distinct() }.groupingBy { it }.eachCount()
        return r.filter { (g, n) -> n >= 3 && n.toDouble() / recent.size >= 2.0 * ((b[g] ?: 0).toDouble() / before.size) + 0.05 }
            .entries.sortedByDescending { it.value }.map { it.key }
    }

    fun rising(ctx: Context): List<String> = rising(plays(ctx), System.currentTimeMillis())

    /** Genres played in the last month for the first time (ten earlier plays at least to tell). */
    internal fun discovered(plays: List<Play>, now: Long): List<String> {
        val since = now - 30 * DAY
        val before = plays.filter { it.at in 1 until since }
        if (before.size < 10) return emptyList()
        val old = before.flatMap { it.genres }.toSet()
        return plays.filter { it.at >= since }.flatMap { it.genres }.distinct().filter { it !in old }
    }

    fun discovered(ctx: Context): List<String> = discovered(plays(ctx), System.currentTimeMillis())

    // ---------- Corrections ----------

    /** The owner's corrections per genre ([FIX_LOVE], [FIX_NEUTRAL], [FIX_HATE]). */
    fun fixes(ctx: Context): Map<String, Int> {
        val o = try { JSONObject(prefs(ctx).getString("tasteFix", "{}")) } catch (e: Exception) { JSONObject() }
        return o.keys().asSequence().associateWith { o.optInt(it) }
    }

    /** Sets (or with null, removes) the owner's word on [genre]; LeXia then stops guessing it. */
    fun fix(ctx: Context, genre: String, v: Int?) = synchronized(LOCK) {
        val o = try { JSONObject(prefs(ctx).getString("tasteFix", "{}")) } catch (e: Exception) { JSONObject() }
        if (v == null) o.remove(genre) else o.put(genre, v)
        prefs(ctx).edit().putString("tasteFix", o.toString()).apply()
        changed()
    }

    fun clearFixes(ctx: Context) {
        prefs(ctx).edit().remove("tasteFix").apply()
        changed()
    }

    /**
     * Ayarlar › Zevkimi sıfırla: what LeXia learned starts again. Plays, pages looked at, the
     * corrections and what was offered are forgotten; finished and left titles from before now
     * no longer count ([since]). What the owner said by hand (Beğendim, İlgimi çekmiyor), the
     * history and the places in films stay.
     */
    fun reset(ctx: Context) = synchronized(LOCK) {
        prefs(ctx).edit()
            .remove("tastePlays").remove("tasteOpens").remove("tasteFix").remove("tasteOffers").remove("tasteExplore").remove("tasteReasons")
            .putLong("tasteSince", System.currentTimeMillis())
            .commit()
        offersCache = null
        ReasonCard.forget()
        changed()
    }

    /** For the backup: what took long to learn. What is only about these days (pages opened, offers) stays out. */
    fun backup(ctx: Context): JSONObject {
        val o = JSONObject().put("tasteSince", since(ctx))
        for (k in LEARNED) prefs(ctx).getString(k, null)?.let { o.put(k, it) }
        return o
    }

    /**
     * From a backup, added to what this TV learned: plays of both, by time (none from before a reset
     * here); this TV's word on a genre stays; of the uncounted records the longer one.
     */
    fun restore(ctx: Context, o: JSONObject) = synchronized(LOCK) {
        val sp = prefs(ctx)
        val e = sp.edit()
        val since = maxOf(since(ctx), o.optLong("tasteSince"))
        fun rows(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        fun theirs(k: String) = try { JSONArray(o.optString(k, "[]")) } catch (x: Exception) { JSONArray() }
        val plays = (rows(read(ctx, "tastePlays")) + rows(theirs("tastePlays")))
            .filter { it.optLong("at") >= since }
            .distinctBy { it.optString("key") to it.optLong("at") }
            .sortedBy { it.optLong("at") }.takeLast(MAX_PLAYS)
        e.putString("tastePlays", JSONArray(plays).toString())
        val sound = theirs("tasteSound")
        if (sound.length() > read(ctx, "tasteSound").length()) e.putString("tasteSound", sound.toString())
        val fix = try { JSONObject(o.optString("tasteFix", "{}")) } catch (x: Exception) { JSONObject() }
        fixes(ctx).forEach { (g, v) -> fix.put(g, v) }
        if (fix.length() > 0) e.putString("tasteFix", fix.toString())
        if (!sp.contains("tasteExplore")) o.optString("tasteExplore").takeIf { it.isNotBlank() }?.let { e.putString("tasteExplore", it) }
        if (since > 0L) e.putLong("tasteSince", since)
        e.commit()
        changed()
    }

    private val LEARNED = listOf("tastePlays", "tasteSound", "tasteFix", "tasteExplore")

    /** When the taste was last reset (0: never); history from before it is not learned from. */
    fun since(ctx: Context): Long = prefs(ctx).getLong("tasteSince", 0L)

    // ---------- Not the same suggestion again and again ----------

    /** [key] was offered as a suggestion now (Sinema Gecesi, "Kararsız", hava filmi, "Başka öner"). */
    fun offered(ctx: Context, key: String) = synchronized(LOCK) {
        if (key.isBlank()) return
        val o = try { JSONObject(prefs(ctx).getString("tasteOffers", "{}")) } catch (e: Exception) { JSONObject() }
        val now = System.currentTimeMillis()
        val old = o.optJSONArray(key)
        val n = if (old != null && now - old.optLong(1) < OFFER_MS) old.optInt(0) + 1 else 1
        o.put(key, JSONArray().put(n).put(now))
        // Kept small: the 150 offered last.
        val keys = o.keys().asSequence().toList()
        if (keys.size > 150) keys.sortedBy { o.optJSONArray(it)?.optLong(1) ?: 0L }.take(keys.size - 150).forEach { o.remove(it) }
        prefs(ctx).edit().putString("tasteOffers", o.toString()).apply()
        offersCache = null
    }

    private const val OFFER_MS = 21 * DAY

    /** Offered [count] times, last at [last], not played: each time it weighs less (never under 0.35). */
    internal fun fatigue(count: Int, last: Long, now: Long): Double =
        if (count <= 0 || now - last >= OFFER_MS) 1.0 else Math.pow(0.8, count.toDouble()).coerceAtLeast(0.35)

    @Volatile private var offersCache: Map<String, Pair<Int, Long>>? = null

    /** How much less a title weighs for having been offered lately without being played (1 = not at all). */
    fun fatigue(ctx: Context): (String) -> Double {
        val m = offersCache ?: run {
            val o = try { JSONObject(prefs(ctx).getString("tasteOffers", "{}")) } catch (e: Exception) { JSONObject() }
            o.keys().asSequence().associateWith { k -> o.optJSONArray(k).let { (it?.optInt(0) ?: 0) to (it?.optLong(1) ?: 0L) } }
        }.also { offersCache = it }
        val now = System.currentTimeMillis()
        return { key -> m[key]?.let { fatigue(it.first, it.second, now) } ?: 1.0 }
    }

    private fun playedOffer(ctx: Context, key: String) = synchronized(LOCK) {
        val o = try { JSONObject(prefs(ctx).getString("tasteOffers", "{}")) } catch (e: Exception) { return }
        if (!o.has(key)) return
        o.remove(key)
        prefs(ctx).edit().putString("tasteOffers", o.toString()).apply()
        offersCache = null
    }

    // ---------- Home rows in use ----------

    /** A title was opened from home row [id] now. */
    fun rowUsed(ctx: Context, id: String) {
        if (id.isBlank()) return
        append(ctx, "tasteRows", JSONObject().put("id", id).put("at", System.currentTimeMillis()), 400)
    }

    /** How many titles were opened from each home row in the last [days] days; null below 20 opens in all (too little known). */
    fun rowUse(ctx: Context, days: Int = 30): Map<String, Int>? {
        val a = read(ctx, "tasteRows")
        val since = System.currentTimeMillis() - days * DAY
        val ids = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optLong("at") >= since }.map { it.optString("id") }
        return rowUse(ids)
    }

    internal fun rowUse(ids: List<String>): Map<String, Int>? = if (ids.size < 20) null else ids.groupingBy { it }.eachCount()

    /** [order] with the rows used most first; equal ones keep their place, [hidden] ones go last. */
    internal fun byUse(order: List<String>, use: Map<String, Int>, hidden: Set<String>): List<String> =
        order.withIndex().sortedWith(compareBy({ if (it.value in hidden) 1 else 0 }, { -(use[it.value] ?: 0) }, { it.index })).map { it.value }

    // ---------- When silence is better ----------

    /**
     * May LeXia speak up unasked ([kind], e.g. "undecided") now? At most once per [gapMs]; each time it
     * was left unanswered the wait doubles (up to a week), one answer brings it back.
     */
    fun mayNudge(ctx: Context, kind: String, gapMs: Long): Boolean {
        val o = nudges(ctx).optJSONObject(kind) ?: return true
        return System.currentTimeMillis() - o.optLong("at") >= nudgeGap(gapMs, o.optInt("unanswered"))
    }

    internal fun nudgeGap(gapMs: Long, unanswered: Int): Long =
        minOf(gapMs * (1L shl (unanswered - 1).coerceIn(0, 6)), 7 * DAY).coerceAtLeast(gapMs)

    /** LeXia spoke up now; it counts as unanswered until [nudgeUsed]. */
    fun nudged(ctx: Context, kind: String) = synchronized(LOCK) {
        val all = nudges(ctx)
        val o = all.optJSONObject(kind) ?: JSONObject()
        o.put("at", System.currentTimeMillis()).put("unanswered", o.optInt("unanswered") + 1)
        all.put(kind, o)
        prefs(ctx).edit().putString("tasteNudge", all.toString()).apply()
    }

    /** The owner took up what LeXia offered. */
    fun nudgeUsed(ctx: Context, kind: String) = synchronized(LOCK) {
        val all = nudges(ctx)
        val o = all.optJSONObject(kind) ?: return
        o.put("unanswered", 0)
        all.put(kind, o)
        prefs(ctx).edit().putString("tasteNudge", all.toString()).apply()
    }

    private fun nudges(ctx: Context) = try { JSONObject(prefs(ctx).getString("tasteNudge", "{}")) } catch (e: Exception) { JSONObject() }

    @Volatile private var cache: Pair<Long, Profile>? = null
    /** The last profile worked out, even once [cache] has run out of time. */
    @Volatile private var last: Profile? = null
    /** Counts [changed]: a profile worked out while the owner changed something is not kept as fresh. */
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var app: Context? = null
    private const val KEEP_MS = 10 * 60 * 1000L

    /**
     * [profile], kept ten minutes (the home screen asks for it at each refresh). It reads the whole
     * history, so on the main thread a profile only out of time is used as it is while a fresh one is
     * worked out on the quiet lane (the next refresh has it); after a like or a fix, the fresh one is
     * already being worked out ([changed]) and is waited for only if it is not ready yet.
     */
    /** The last profile made, as it is; null before the first one. Nothing is read or worked out. */
    fun known(): Profile? = last

    fun cached(ctx: Context): Profile {
        if (app == null) app = ctx.applicationContext
        val now = System.currentTimeMillis()
        cache?.let { if (now - it.first < KEEP_MS) return it.second }
        val old = last
        val onMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (onMain && old != null && !dirty) {
            refresh(ctx.applicationContext)
            return old
        }
        return compute(ctx)
    }

    /** What is known of the owner's evenings, as of the last profile; null before the first one. */
    @Volatile var evening: Tonight.Known? = null
        private set

    /** True from [changed] until a profile that knows of the change is kept. */
    @Volatile private var dirty = false

    private val keepLock = Any()

    private fun compute(ctx: Context): Profile {
        val gen = generation.get()
        val p = profile(ctx)
        // For the pages that order by the evening ([Tonight.suits]): read here, off the screen, not there.
        evening = Tonight.Known(plays(ctx), WatchHistory(ctx).entries().associate { it.pick.key to it.pick.runtime }, bedtime(ctx))
        synchronized(keepLock) {
            last = p
            if (generation.get() == gen) {
                cache = System.currentTimeMillis() to p
                dirty = false
            }
        }
        return p
    }

    /** Works the profile out again on the quiet lane, once at a time (again if changed meanwhile). */
    private fun refresh(ctx: Context) {
        Perf.later("taste") {
            var tries = 0
            do {
                val gen = generation.get()
                compute(ctx)
            } while (generation.get() != gen && ++tries < 3)
        }
    }

    /**
     * Forget [cached] (a like, a "Bana önerme", the owner's word on a genre): the next read learns
     * it, and it starts being worked out now, off the screen, so coming back home does not wait for it.
     */
    fun changed() {
        synchronized(keepLock) {
            generation.incrementAndGet()
            dirty = true
            cache = null
        }
        app?.let { refresh(it) }
    }

    /** The owner's profile now (reads history and marks; call off the main thread when it can wait). */
    fun profile(ctx: Context, prefs: Prefs = Prefs(ctx)): Profile {
        val store = MediaPlaybackStore(ctx)
        val from = since(ctx)
        val history = WatchHistory(ctx).entries().filter { it.playedAt >= from }
        val now = System.currentTimeMillis()
        // How each was watched: a series by its episodes, a film by its evenings ([HowWatched]).
        val ends = WatchHistory(ctx).finishes().filter { it.at >= from }.groupBy { it.key }
        val days = plays(ctx).groupBy({ it.key }, { it.at / DAY })
        val how = history.filter { it.finishedAt > 0 }.map { e ->
            val at = ends[e.pick.key].orEmpty()
            e to if (e.pick.isSeries) HowWatched.series(at.groupBy { it.mediaKey }.map { (_, l) -> l.maxOf { it.at } }, e.playedAt, store.isLeft(e.pick.key), now)
            else HowWatched.film(days[e.pick.key]?.distinct()?.size ?: 0, at.size)
        }
        val done = how.filter { it.second != null }.map { it.first }
        val dropped = how.filter { it.second == null }.map { it.first.pick }
        val abandoned = history.filter { e ->
            if (e.finishedAt > 0) return@filter false
            if (store.isLeft(e.pick.key)) return@filter true
            if (now - e.playedAt < 10 * DAY) return@filter false
            val mark = WatchMarks.of(store, e.pick) ?: return@filter false
            if (e.pick.isSeries) isEarlyStop(mark.episode) else (mark.fraction ?: 1f) < 0.3f
        }.map { it.pick } + dropped
        val recentPlays = plays(ctx).filter { now - it.at < 14 * DAY }.flatMap { it.genres.distinct() }
        return profile(Signals(
            prefs.liked.values.toList(), prefs.disliked.values.toList(), done.map { it.pick }, abandoned, recentOpens(ctx),
            finishedAt = done.map { it.finishedAt }, recentPlays = recentPlays, fixes = fixes(ctx), now = now,
            tagsOf = ::smartTags, strength = how.mapNotNull { it.second }
        ))
    }

    /** What the daily file (or the TV itself) learned of [p]: its moods and topics, and where it is from. */
    internal fun smartTags(p: Pick): List<String> {
        val land = listOfNotNull(Lands.tag(p))
        val i = try { Smart.get(p) } catch (_: Throwable) { null } ?: return land
        return land + i.moods.map { "m:$it" } + i.topics.map { "k:$it" }
    }

    /** A series stopped in its first season's first two episodes. */
    private fun isEarlyStop(episode: String?): Boolean {
        val m = EPISODE_MARK.find(episode ?: return false) ?: return false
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
