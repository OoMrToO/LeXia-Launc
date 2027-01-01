package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * What LeXia learns about sources. Each site's record (how often it played, how often it would
 * not open) puts reliable ones first when a source is picked by itself; and a title's sources are
 * kept for a few hours, so coming back to it starts at once while a fresh search runs behind.
 */
internal class SourceMemory(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val dir = File(app.cacheDir, "sources").apply { mkdirs() }

    // ---------- The backup ----------

    /** What was learned of the sites; time outs and the last hours' stops are only about now and stay out. */
    fun backup(): JSONObject {
        val o = JSONObject()
        for (k in LEARNED) preferences.getString(k, null)?.let { o.put(k, it) }
        return o
    }

    /** From a backup: sites this TV knows nothing of get their record; its own records stay. */
    fun restore(o: JSONObject) = synchronized(LOCK) {
        val e = preferences.edit()
        for (k in LEARNED) {
            val theirs = try { JSONObject(o.optString(k, "{}")) } catch (x: Exception) { continue }
            val all = fresh(k)
            for (site in theirs.keys()) if (!all.has(site)) all.put(site, theirs.get(site))
            if (all.length() > 0) e.putString(k, all.toString())
        }
        e.commit()
    }

    // ---------- Which sites play ----------

    private fun stats(): JSONObject = obj(KEY_STATS)

    private fun count(site: String, played: Boolean) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty()) return
        val all = fresh(KEY_STATS)
        // [played, failed, when it last played] (older records have only the first two).
        val row = all.optJSONArray(name) ?: JSONArray().put(0).put(0)
        val i = if (played) 0 else 1
        row.put(i, row.optInt(i) + 1)
        if (played) row.put(2, System.currentTimeMillis())
        // What a site did lately counts most: past [RECENT] tries the old record is halved, so a
        // site that was fixed comes back up and one that broke goes down within days.
        if (row.optInt(0) + row.optInt(1) > RECENT) {
            row.put(0, row.optInt(0) / 2)
            row.put(1, row.optInt(1) / 2)
        }
        all.put(name, row)
        preferences.edit().putString(KEY_STATS, all.toString()).apply()
    }

    /**
     * It played: its record goes up, and any time out it was given is over, unless [heal] is false
     * (it played but kept stopping: [playback] counted that against it).
     */
    fun played(site: String, heal: Boolean = true) {
        count(site, true)
        if (heal) healed(site)
    }

    /** When the site last played (0 = never, or before this was kept). */
    fun lastPlayedAt(site: String): Long = stats().optJSONArray(site.trim().lowercase())?.optLong(2, 0L) ?: 0L

    /** It played within the last [RECENT_OK_MS]: a small edge over sites equally trusted. */
    fun playedLately(site: String): Boolean =
        lastPlayedAt(site).let { it > 0 && System.currentTimeMillis() - it < RECENT_OK_MS }

    /**
     * "Daha önce sorunsuz çalıştı": it really played here a few times and hardly ever failed. Only
     * what was seen on this TV counts; a site never tried says nothing.
     */
    fun proven(site: String): Boolean {
        val row = stats().optJSONArray(site.trim().lowercase()) ?: return false
        return row.optInt(0) >= 2 && trust(site) >= 0.8
    }

    // ---------- Film or dizi: a site is not as good at both ----------

    /**
     * How a site did with one kind of title ([kind]: "film" or "dizi"): it played well ([ok]), or it
     * would not open, broke or had to be replaced while it played. Kept as [good, bad, when], with
     * what is older weighing less (halved every [KIND_HALF_LIFE_MS]) so an old record never decides
     * for ever; at most [KIND_KEEP] rows, the oldest go first.
     */
    fun kindPlayed(site: String, kind: String, ok: Boolean, now: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty() || kind.isBlank()) return
        val all = fresh(KEY_KIND)
        val k = "$name|$kind"
        val row = all.optJSONArray(k)
        val (good, bad) = decayed(row, now)
        all.put(k, JSONArray().put(good + if (ok) 1.0 else 0.0).put(bad + if (ok) 0.0 else 1.0).put(now))
        if (all.length() > KIND_KEEP) {
            val oldest = all.keys().asSequence().toList()
                .sortedBy { all.optJSONArray(it)?.optLong(2) ?: 0L }
                .take(all.length() - KIND_KEEP)
            oldest.forEach { all.remove(it) }
        }
        preferences.edit().putString(KEY_KIND, all.toString()).apply()
    }

    /**
     * 1: the site does well with this kind of title on this TV; -1: it does badly with it (while it
     * may do well with the other kind); 0: not enough is known. Plain thresholds, so the order of
     * the list stays the same for the same record.
     */
    fun kindFit(site: String, kind: String, now: Long = System.currentTimeMillis()): Int {
        val row = obj(KEY_KIND).optJSONArray("${site.trim().lowercase()}|$kind") ?: return 0
        return kindFit(decayed(row, now), KIND_MIN_WEIGHT)
    }

    // ---------- How fast a site starts ----------

    private fun speeds(): JSONObject = obj(KEY_SPEED)

    /**
     * How long the site took to show its picture this time. Kept as a running average that leans
     * on the latest tries (a site that got slower or faster shows it within a few films).
     */
    fun started(site: String, ms: Long) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty() || ms <= 0 || ms > 120_000) return
        val all = fresh(KEY_SPEED)
        val old = all.optLong(name, 0L)
        all.put(name, if (old <= 0) ms else (old * 2 + ms) / 3)
        preferences.edit().putString(KEY_SPEED, all.toString()).apply()
    }

    /** The site's usual start time in milliseconds; 0 when it has never been timed. */
    fun startMs(site: String): Long = speeds().optLong(site.trim().lowercase(), 0L)

    // ---------- Does the site tell the truth ----------

    /**
     * The record [key] for reading: parsed once while it stays the same (the source list sorts
     * dozens of sources, asking each site's record many times). Never changed in place.
     */
    private fun obj(key: String): JSONObject {
        val raw = preferences.getString(key, "{}") ?: "{}"
        parsed[key]?.let { (r, o) -> if (r == raw) return o }
        val o = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        parsed[key] = raw to o
        return o
    }

    /** The record [key] to change and write back: a copy of its own. */
    private fun fresh(key: String): JSONObject = try {
        JSONObject(preferences.getString(key, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /**
     * A source of [site] that said [claimed] lines (1080p and up) really played at [height]: under
     * 900 lines it overstated. Counted as [overstated, honest].
     */
    fun realHeight(site: String, claimed: Int, height: Int) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty() || claimed < 1000 || height <= 0) return
        val all = fresh(KEY_HONESTY)
        val row = all.optJSONArray(name) ?: org.json.JSONArray().put(0).put(0)
        val i = if (height < 900) 0 else 1
        row.put(i, row.optInt(i) + 1)
        all.put(name, row)
        preferences.edit().putString(KEY_HONESTY, all.toString()).apply()
    }

    /** The site labels lower pictures as Full HD more often than not (twice at least). */
    fun overstates(site: String): Boolean {
        val row = obj(KEY_HONESTY).optJSONArray(site.trim().lowercase()) ?: return false
        return row.optInt(0) >= 2 && row.optInt(0) > row.optInt(1)
    }

    // ---------- The site's usual subtitle timing ----------

    /** The subtitle timing the owner ended with on a source of [site] (0 = left as it came). */
    fun subtitleDelay(site: String, ms: Int) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty() || kotlin.math.abs(ms) > 20_000) return
        val all = fresh(KEY_SUBDELAY)
        val row = all.optJSONArray(name)
        val n = row?.optInt(1) ?: 0
        val avg = row?.optInt(0) ?: 0
        all.put(name, org.json.JSONArray().put(if (n == 0) ms else (avg * 2 + ms) / 3).put(n + 1))
        preferences.edit().putString(KEY_SUBDELAY, all.toString()).apply()
    }

    /** The site's subtitles usually need this shift (ms): known from two films at least, and over 0,15 s; else 0. */
    fun usualSubtitleDelay(site: String): Int {
        val row = obj(KEY_SUBDELAY).optJSONArray(site.trim().lowercase()) ?: return 0
        val avg = row.optInt(0)
        return if (row.optInt(1) >= 2 && kotlin.math.abs(avg) >= 150) avg / 50 * 50 else 0
    }

    /** Opens fast: its picture usually comes within [FAST_MS]. */
    fun fast(site: String): Boolean = startMs(site).let { it in 1..FAST_MS }
    /** It would not open, and the site is to blame (not the connection): its record goes down, and it may be given a time out. */
    fun failed(site: String, now: Long = System.currentTimeMillis()) {
        count(site, false)
        strike(site, now)
    }

    /**
     * How much a site can be trusted, 0..1: what share of its tries played, with one of each assumed
     * at the start (a new site is 0.5, neither good nor bad). Rounded to tenths, so small differences
     * leave the order to picture quality.
     */
    fun trust(site: String): Double {
        val row = stats().optJSONArray(site.trim().lowercase()) ?: return 0.5
        val ok = row.optInt(0)
        val bad = row.optInt(1)
        return Math.round((ok + 1.0) / (ok + bad + 2.0) * 10) / 10.0
    }

    /**
     * A site that keeps not opening: three failures or more, and most of its tries failed. Its
     * sources go to the end of the list, marked, so the ones that play are what the eye meets first.
     */
    fun unreliable(site: String, now: Long = System.currentTimeMillis()): Boolean {
        val row = stats().optJSONArray(site.trim().lowercase()) ?: return false
        if (row.optInt(1) < 3 || trust(site) > 0.3) return false
        // Not failed for [FORGIVE_MS]: it is tried again like any other (a site gets fixed). A
        // record from before failures were dated stays as it was until the next failure dates it.
        val lastFail = penaltyRow(site)?.optLong(3, 0L) ?: 0L
        return lastFail == 0L || now - lastFail < FORGIVE_MS
    }

    // ---------- Süreli ceza: a time out for a site that keeps failing ----------

    private fun penaltyRow(site: String): JSONArray? = obj(KEY_PENALTY).optJSONArray(site.trim().lowercase())

    /**
     * One more failure the site is to blame for ([failed], or a play that kept stopping while other
     * sites played well, [playback]). Two in a row: the site sits out [PENALTY_MS], and each time
     * again twice as long (up to [MAX_PENALTY_MS]); once that is over it is tried again. Kept as
     * [failures in a row, out until, how many time outs, last failure].
     */
    private fun strike(site: String, now: Long) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        if (name.isEmpty()) return
        val all = fresh(KEY_PENALTY)
        val row = all.optJSONArray(name) ?: JSONArray().put(0).put(0L).put(0).put(0L)
        val streak = row.optInt(0) + 1
        row.put(3, now)
        if (streak >= STRIKES) {
            val level = (row.optInt(2) + 1).coerceAtMost(MAX_LEVEL)
            row.put(2, level)
            row.put(1, now + penaltyFor(level))
            row.put(0, 0)
        } else row.put(0, streak)
        all.put(name, row)
        preferences.edit().putString(KEY_PENALTY, all.toString()).apply()
    }

    /** It played: the failures in a row and the time outs are forgiven (the last failure's date stays). */
    private fun healed(site: String) = synchronized(LOCK) {
        val name = site.trim().lowercase()
        val all = fresh(KEY_PENALTY)
        val row = all.optJSONArray(name) ?: return
        if (row.optInt(0) == 0 && row.optInt(2) == 0 && row.optLong(1) == 0L) return
        all.put(name, JSONArray().put(0).put(0L).put(0).put(row.optLong(3)))
        preferences.edit().putString(KEY_PENALTY, all.toString()).apply()
    }

    /** Sitting out a time out now: it goes behind every other source (still tried when nothing else is left). */
    fun penalized(site: String, now: Long = System.currentTimeMillis()): Boolean =
        (penaltyRow(site)?.optLong(1, 0L) ?: 0L) > now

    // ---------- Takılma hafızası: does it play without stopping ----------

    /**
     * The player closed after [playedMs] of the site's picture, which stopped to load [stalls] times
     * for [stallMs] in all ([com.nuvio.tv.LeXiaStalls]). Kept per site (older plays halved past
     * [STEADY_KEEP_MS] of play), and the last plays of all sites, to tell a bad site from a bad
     * evening: when other sites stopped as much around the same time, it was the connection.
     * A play that kept stopping while the others played well counts as a failure ([strike]);
     * answers true then.
     */
    fun playback(site: String, playedMs: Long, stalls: Int, stallMs: Long, now: Long = System.currentTimeMillis()): Boolean {
        val name = site.trim().lowercase()
        if (name.isEmpty() || playedMs < MIN_PLAY_MS) return false
        var strikeNow = false
        synchronized(LOCK) {
            val all = fresh(KEY_STEADY)
            val row = all.optJSONArray(name) ?: JSONArray().put(0L).put(0).put(0L).put(0L)
            var played = row.optLong(0) + playedMs
            var count = row.optInt(1) + stalls
            var waited = row.optLong(2) + stallMs
            if (played > STEADY_KEEP_MS) {
                played /= 2; count /= 2; waited /= 2
            }
            all.put(name, JSONArray().put(played).put(count).put(waited).put(now))
            strikeNow = stopping(site, playedMs, stalls, stallMs, now)
            val log = stallLog()
            val out = JSONArray()
            val keep = (0 until log.length()).mapNotNull { log.optJSONArray(it) }.takeLast(STALL_LOG - 1)
            keep.forEach { out.put(it) }
            out.put(JSONArray().put(name).put(playedMs).put(stalls).put(now))
            preferences.edit().putString(KEY_STEADY, all.toString()).putString(KEY_STALL_LOG, out.toString()).apply()
        }
        if (strikeNow) strike(site, now)
        return strikeNow
    }

    private fun stallLog(): JSONArray =
        try { JSONArray(preferences.getString(KEY_STALL_LOG, "[]") ?: "[]") } catch (e: Exception) { JSONArray() }

    /** This play of [site] kept stopping, while the other sites' plays around it did not: the source, not the connection. */
    fun stopping(site: String, playedMs: Long, stalls: Int, stallMs: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (!severe(playedMs, stalls, stallMs)) return false
        val name = site.trim().lowercase()
        val log = stallLog()
        return !connection((0 until log.length()).mapNotNull { log.optJSONArray(it) }
            .filter { it.optString(0) != name && now - it.optLong(3) in 0..NETWORK_WINDOW_MS }
            .map { Play(it.optLong(1), it.optInt(2)) })
    }

    private fun steadyRow(site: String): JSONArray? = obj(KEY_STEADY).optJSONArray(site.trim().lowercase())

    /** Stops per hour of play on this TV; null until [MIN_KNOWN_MS] of it was watched. */
    fun stallsPerHour(site: String): Double? {
        val row = steadyRow(site) ?: return null
        val played = row.optLong(0)
        return if (played < MIN_KNOWN_MS) null else rate(row.optInt(1), played)
    }

    /** "Takılmadan oynuyor": watched a good while here and hardly ever stopped. */
    fun steady(site: String): Boolean {
        val row = steadyRow(site) ?: return false
        return row.optLong(0) >= STEADY_PROOF_MS && rate(row.optInt(1), row.optLong(0)) <= STEADY_RATE
    }

    /**
     * "Sık takılıyor": it stops clearly more than the other sites do on this TV (so a slow
     * connection, which stops them all, does not make one site shaky), or very often when there is
     * nothing to compare with.
     */
    fun shaky(site: String): Boolean {
        val mine = stallsPerHour(site) ?: return false
        val name = site.trim().lowercase()
        val all = obj(KEY_STEADY)
        var played = 0L
        var count = 0
        for (k in all.keys()) {
            if (k == name) continue
            val r = all.optJSONArray(k) ?: continue
            played += r.optLong(0)
            count += r.optInt(1)
        }
        return shaky(mine, if (played >= MIN_KNOWN_MS) rate(count, played) else null)
    }

    /** Plain numbers of one play, for [connection]. */
    internal class Play(val playedMs: Long, val stalls: Int)


    // ---------- A title's sources, for a few hours ----------

    private fun fileOf(key: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }

    private fun toJson(s: MediaStream): JSONObject = JSONObject()
        .put("addon", s.addonName).put("name", s.name).put("description", s.description).put("url", s.url)
        .put("headers", JSONObject(s.headers))
        .put("subtitles", JSONArray().apply {
            s.subtitles.forEach { put(JSONObject().put("url", it.url).put("language", it.language).put("label", it.label)) }
        })
        .put("fileName", s.fileName).put("sizeBytes", s.sizeBytes).put("streamType", s.streamType)

    private fun fromJson(s: JSONObject): MediaStream? {
        val headers = s.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty()
        val subs = s.optJSONArray("subtitles")?.let { a ->
            (0 until a.length()).mapNotNull { j ->
                a.optJSONObject(j)?.let { MediaSubtitle(it.optString("url"), it.optString("language"), it.optString("label")) }
            }
        }.orEmpty()
        return MediaStream(
            addonName = s.optString("addon"),
            name = s.optString("name"),
            description = s.optString("description"),
            url = s.optString("url").takeIf { it.isNotBlank() } ?: return null,
            headers = headers,
            subtitles = subs,
            streamType = s.optString("streamType"),
            fileName = s.optString("fileName"),
            sizeBytes = s.optLong("sizeBytes")
        )
    }

    /**
     * [streams] are [key]'s sources now. The addresses in [old] were kept before and not found again: they stay as
     * old as they are (28 Aralık: every visit made them new again, and they were offered long after they had expired).
     */
    fun keep(key: String, streams: List<MediaStream>, old: Set<String> = emptySet()) {
        if (key.isBlank() || streams.isEmpty()) return
        TrMarks.note(app, key, streams)
        val now = System.currentTimeMillis()
        val before = if (old.isEmpty()) emptyMap() else keptWithAge(key).associate { (s, at) -> s.url to at }
        val list = JSONArray()
        streams.take(MAX_KEPT).forEach { list.put(toJson(it).put("at", if (it.url in old) before[it.url] ?: now else now)) }
        try {
            fileOf(key).writeText(JSONObject().put("at", System.currentTimeMillis()).put("streams", list).toString())
        } catch (_: Exception) {
        }
    }

    /** The sources kept for [key], if found less than [KEEP_MS] ago. */
    fun kept(key: String): List<MediaStream> = keptWithAge(key).map { it.first }

    /** [kept], each with when it was found. */
    private fun keptWithAge(key: String): List<Pair<MediaStream, Long>> {
        if (key.isBlank()) return emptyList()
        val o = try {
            JSONObject(fileOf(key).readText())
        } catch (e: Exception) {
            return emptyList()
        }
        val written = o.optLong("at")
        val now = System.currentTimeMillis()
        if (now - written > KEEP_MS) return emptyList()
        val list = o.optJSONArray("streams") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val s = list.optJSONObject(i) ?: return@mapNotNull null
            // (Kept by an older LeXia: all as old as the file.)
            val at = s.optLong("at", written)
            if (now - at > KEEP_MS) null else fromJson(s)?.let { it to at }
        }
    }

    // ---------- The source a film or episode last played from ----------

    private val lastDir = File(app.filesDir, "last_source").apply { mkdirs() }

    private fun lastFile(key: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(lastDir, "$hash.json")
    }

    /**
     * [stream] is what [key] (a film, or an episode "tt…:2:5") plays from now: "Devam et" starts it again,
     * unless it was [rough]: it kept stopping, and the most suitable source opens instead ([troubled]).
     */
    fun playedFrom(key: String, stream: MediaStream, rough: Boolean = false) {
        if (key.isBlank()) return
        playedChanges++
        try {
            lastFile(key).writeText(JSONObject().put("at", System.currentTimeMillis()).put("stream", toJson(stream)).put("rough", rough).toString())
            // Old ones go: a month is plenty to come back to something.
            val old = System.currentTimeMillis() - LAST_MS
            lastDir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    /**
     * The source [key] last played from, if within [within] (a month: what site it was; [FRESH_MS]:
     * its address still plays); null when none (or it stopped playing).
     */
    fun lastPlayed(key: String, within: Long = LAST_MS): MediaStream? {
        if (key.isBlank()) return null
        val o = try {
            JSONObject(lastFile(key).readText())
        } catch (e: Exception) {
            return null
        }
        if (System.currentTimeMillis() - o.optLong("at") > within) return null
        return o.optJSONObject("stream")?.let { fromJson(it) }
    }

    /**
     * "Devam et" does not go back to [site], which [key] last played from: it kept stopping that time, or
     * the site has been giving trouble lately (kullanıcı, 24 Aralık: "en uygun kaynaktan kaldığım yeri açsa").
     */
    fun troubled(key: String, site: String): Boolean {
        val rough = try { JSONObject(lastFile(key).readText()).optBoolean("rough") } catch (_: Exception) { false }
        return rough || penalized(site) || unreliable(site) || shaky(site)
    }

    /** The last source would not open again (its address expired): the next "Devam et" searches. */
    fun forgetPlayed(key: String) {
        playedChanges++
        try {
            lastFile(key).delete()
        } catch (_: Exception) {
        }
    }

    /** A kept source would not play: it is dropped, the rest stay. */
    fun drop(key: String, url: String) {
        val rest = kept(key).filter { it.url != url }
        if (rest.isEmpty()) fileOf(key).delete() else keep(key, rest, old = rest.mapTo(HashSet()) { it.url })
    }

    // ---------- Each add-on's record (karne, 10 Aralık) ----------

    /** One add-on's record: how many searches it answered, found something in, with Türkçe dublaj, and how fast. */
    class AddonRecord(val searches: Int, val found: Int, val dubbed: Int, val avgMs: Long) {
        /** It usually keeps the viewer waiting: not waited for once other sources are on the page. */
        val slow: Boolean get() = searches >= 3 && avgMs > SLOW_ADDON_MS

        /**
         * How long it is waited for before it is taken to have nothing (it does not say so itself): half as long
         * again as it usually takes; three times when what is there does not have the wanted sound ([patient]).
         */
        fun patienceMs(patient: Boolean): Long =
            if (patient) (avgMs * 3).coerceIn(5_000L, SLOW_ADDON_MS) else (avgMs * 3 / 2).coerceIn(1_500L, SLOW_ADDON_MS)
    }

    /**
     * A search is over for these add-ons: [answers] holds, per add-on, when it answered (ms from
     * the start), how many playable sources it gave and whether one was Türkçe dublaj. Never asked
     * add-ons are not counted. The answer time is a running average leaning to the latest.
     */
    fun addonsAnswered(answers: Map<String, Triple<Long, Int, Boolean>>) = synchronized(LOCK) {
        if (answers.isEmpty()) return
        val all = try { JSONObject(preferences.getString(KEY_ADDONS, "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        answers.forEach { (raw, a) ->
            val name = raw.trim().lowercase()
            if (name.isEmpty()) return@forEach
            val o = all.optJSONObject(name) ?: JSONObject()
            val n = o.optInt("n")
            val avg = o.optLong("ms")
            o.put("n", n + 1)
            o.put("found", o.optInt("found") + if (a.second > 0) 1 else 0)
            o.put("dub", o.optInt("dub") + if (a.third) 1 else 0)
            o.put("ms", if (n == 0) a.first else (avg * 2 + a.first) / 3)
            all.put(name, o)
        }
        preferences.edit().putString(KEY_ADDONS, all.toString()).apply()
    }

    /** Every add-on's record, by its name in lower case. */
    fun addonRecords(): Map<String, AddonRecord> {
        val all = obj(KEY_ADDONS)
        val out = HashMap<String, AddonRecord>()
        all.keys().forEach { k ->
            val o = all.optJSONObject(k) ?: return@forEach
            out[k] = AddonRecord(o.optInt("n"), o.optInt("found"), o.optInt("dub"), o.optLong("ms"))
        }
        return out
    }

    /** Add-ons that usually take long: not waited for once there is something to play. */
    fun slowAddons(): Set<String> = addonRecords().filterValues { it.slow }.keys

    /** Add-ons that have brought a Türkçe dublaj copy (and are not slow): worth waiting for a dubbed copy. */
    fun dubAddons(): Set<String> = addonRecords().filterValues { it.dubbed > 0 && !it.slow }.keys

    // ---------- Which providers answer at all ----------

    /**
     * One whole search is over: [gave] are the providers that found something playable for [key].
     * The last [ANSWER_SEARCHES] searches are kept (the same title twice within minutes counts once).
     */
    fun answered(key: String, gave: Set<String>) = synchronized(LOCK) {
        val list = try { JSONArray(preferences.getString(KEY_ANSWERED, "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (o.optString("key") == key && now - o.optLong("at") < SAME_SEARCH_MS) return
        }
        val row = JSONObject().put("key", key).put("at", now).put("gave", JSONArray(gave.map { it.trim().lowercase() }))
        val kept = JSONArray()
        val start = maxOf(0, list.length() - (ANSWER_SEARCHES - 1))
        for (i in start until list.length()) kept.put(list.opt(i))
        kept.put(row)
        preferences.edit().putString(KEY_ANSWERED, kept.toString()).apply()
    }

    /**
     * The providers worth waiting for: those that found something in any of the last
     * [ANSWER_SEARCHES] searches. Null until that many searches were seen (every provider is waited for).
     */
    fun worthWaiting(): Set<String>? {
        val list = try { JSONArray(preferences.getString(KEY_ANSWERED, "[]") ?: "[]") } catch (e: Exception) { return null }
        if (list.length() < ANSWER_SEARCHES) return null
        val names = HashSet<String>()
        for (i in 0 until list.length()) {
            val gave = list.optJSONObject(i)?.optJSONArray("gave") ?: continue
            for (j in 0 until gave.length()) names.add(gave.optString(j))
        }
        return names
    }

    companion object {
        /** Goes up whenever a "last played" source is written or forgotten: what was read of them is old then. */
        @Volatile
        var playedChanges = 0
            private set

        /** [good, bad] of a kind row, older weight halved every [KIND_HALF_LIFE_MS]. */
        internal fun decayed(row: JSONArray?, now: Long): Pair<Double, Double> {
            if (row == null) return 0.0 to 0.0
            val age = (now - row.optLong(2, now)).coerceAtLeast(0L)
            val f = Math.pow(0.5, age.toDouble() / KIND_HALF_LIFE_MS)
            return row.optDouble(0, 0.0) * f to row.optDouble(1, 0.0) * f
        }

        internal fun kindFit(record: Pair<Double, Double>, minWeight: Double): Int {
            val (good, bad) = record
            if (good + bad < minWeight) return 0
            val share = good / (good + bad)
            return when {
                share >= 0.75 -> 1
                share <= 0.4 -> -1
                else -> 0
            }
        }

        private const val KEY_KIND = "kindRecord"
        const val KIND_HALF_LIFE_MS = 30L * 24 * 60 * 60 * 1000
        const val KIND_KEEP = 160
        const val KIND_MIN_WEIGHT = 2.5
        /** Stops per hour of [playedMs] (at least a minute counted, so a short play is not extreme). */
        internal fun rate(stalls: Int, playedMs: Long): Double = stalls * 3_600_000.0 / playedMs.coerceAtLeast(60_000L)

        /** A play that kept stopping: often (for five minutes at least), or a long share of it spent waiting. */
        internal fun severe(playedMs: Long, stalls: Int, stallMs: Long): Boolean =
            (playedMs >= 5 * 60_000L && rate(stalls, playedMs) >= SEVERE_RATE) ||
                (stalls >= 2 && stallMs * 100 >= (playedMs + stallMs) * SEVERE_WAIT_PERCENT)

        /** Other sites' plays around the same time stopped about as much: the connection, not the site. */
        internal fun connection(others: List<Play>): Boolean {
            val played = others.sumOf { it.playedMs }
            if (played < 5 * 60_000L) return false
            return rate(others.sumOf { it.stalls }, played) >= SEVERE_RATE / 2
        }

        /** [mine] stops per hour against the others' ([others], null when too little is known of them). */
        internal fun shaky(mine: Double, others: Double?): Boolean =
            if (others == null) mine >= SEVERE_RATE else mine >= SHAKY_RATE && mine >= others * SHAKY_TIMES

        private const val FILE = "source_memory"
        private const val KEY_PENALTY = "penalty"
        private const val KEY_STEADY = "steady"
        private const val KEY_STALL_LOG = "stallLog"
        /** Failures in a row (the site to blame) before a time out. */
        const val STRIKES = 2
        /** The first time out; each one after it is twice as long. */
        const val PENALTY_MS = 30 * 60 * 1000L
        const val MAX_PENALTY_MS = 24 * 60 * 60 * 1000L
        private const val MAX_LEVEL = 8
        internal fun penaltyFor(level: Int): Long = (PENALTY_MS shl (level - 1).coerceIn(0, 10)).coerceAtMost(MAX_PENALTY_MS)
        /** A site that keeps failing is marked "Sık açılmıyor" until it has not failed for this long. */
        const val FORGIVE_MS = 7L * 24 * 60 * 60 * 1000
        /** Plays shorter than this say nothing about steadiness. */
        private const val MIN_PLAY_MS = 60_000L
        /** A site's steadiness is known after this much play. */
        private const val MIN_KNOWN_MS = 20 * 60_000L
        private const val STEADY_PROOF_MS = 30 * 60_000L
        private const val STEADY_RATE = 0.5
        private const val SHAKY_RATE = 4.0
        private const val SHAKY_TIMES = 2.5
        private const val SEVERE_RATE = 6.0
        private const val SEVERE_WAIT_PERCENT = 15
        private const val STEADY_KEEP_MS = 20L * 60 * 60 * 1000
        private const val NETWORK_WINDOW_MS = 2L * 60 * 60 * 1000
        private const val STALL_LOG = 30
        private const val KEY_STATS = "stats"
        private const val KEY_SPEED = "speed"
        private const val KEY_HONESTY = "honesty"
        private const val KEY_SUBDELAY = "subdelay"
        private const val KEY_ANSWERED = "answered"
        private const val KEY_ADDONS = "addons"
        private val LEARNED = listOf(KEY_STATS, KEY_KIND, KEY_SPEED, KEY_HONESTY, KEY_SUBDELAY, KEY_STEADY, KEY_ADDONS)
        /** An add-on that answers later than this on average keeps the viewer waiting. */
        const val SLOW_ADDON_MS = 15_000L
        /** "Son 10 aramada sonuç vermeyen sağlayıcı beklenmez." */
        const val ANSWER_SEARCHES = 10
        private const val SAME_SEARCH_MS = 15 * 60 * 1000L
        /** "Hızlı açılıyor": the picture usually comes within this. */
        const val FAST_MS = 5_000L
        /** Sources found less than three hours ago still play (their addresses carry tokens that expire). */
        private const val KEEP_MS = 3 * 60 * 60 * 1000L
        /** A source's address is good this long (the same as [KEEP_MS]). */
        const val FRESH_MS = KEEP_MS
        private const val MAX_KEPT = 80
        private const val RECENT = 30
        private const val LAST_MS = 30L * 24 * 60 * 60 * 1000
        private const val RECENT_OK_MS = 14L * 24 * 60 * 60 * 1000
        private val LOCK = Any()
        private val parsed = java.util.concurrent.ConcurrentHashMap<String, Pair<String, JSONObject>>()
    }
}
