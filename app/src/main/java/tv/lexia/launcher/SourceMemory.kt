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

    fun played(site: String) = count(site, true)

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
    fun failed(site: String) = count(site, false)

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
    fun unreliable(site: String): Boolean {
        val row = stats().optJSONArray(site.trim().lowercase()) ?: return false
        return row.optInt(1) >= 3 && trust(site) <= 0.3
    }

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
        .put("fileName", s.fileName).put("sizeBytes", s.sizeBytes)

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
            fileName = s.optString("fileName"),
            sizeBytes = s.optLong("sizeBytes")
        )
    }

    fun keep(key: String, streams: List<MediaStream>) {
        if (key.isBlank() || streams.isEmpty()) return
        TrMarks.note(app, key, streams)
        val list = JSONArray()
        streams.take(MAX_KEPT).forEach { list.put(toJson(it)) }
        try {
            fileOf(key).writeText(JSONObject().put("at", System.currentTimeMillis()).put("streams", list).toString())
        } catch (_: Exception) {
        }
    }

    /** The sources kept for [key], if found less than [KEEP_MS] ago. */
    fun kept(key: String): List<MediaStream> {
        if (key.isBlank()) return emptyList()
        val o = try {
            JSONObject(fileOf(key).readText())
        } catch (e: Exception) {
            return emptyList()
        }
        if (System.currentTimeMillis() - o.optLong("at") > KEEP_MS) return emptyList()
        val list = o.optJSONArray("streams") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i -> list.optJSONObject(i)?.let { fromJson(it) } }
    }

    // ---------- The source a film or episode last played from ----------

    private val lastDir = File(app.filesDir, "last_source").apply { mkdirs() }

    private fun lastFile(key: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(lastDir, "$hash.json")
    }

    /** [stream] is what [key] (a film, or an episode "tt…:2:5") plays from now: "Devam et" starts it again. */
    fun playedFrom(key: String, stream: MediaStream) {
        if (key.isBlank()) return
        try {
            lastFile(key).writeText(JSONObject().put("at", System.currentTimeMillis()).put("stream", toJson(stream)).toString())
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

    /** The last source would not open again (its address expired): the next "Devam et" searches. */
    fun forgetPlayed(key: String) {
        try {
            lastFile(key).delete()
        } catch (_: Exception) {
        }
    }

    /** A kept source would not play: it is dropped, the rest stay. */
    fun drop(key: String, url: String) {
        val rest = kept(key).filter { it.url != url }
        if (rest.isEmpty()) fileOf(key).delete() else keep(key, rest)
    }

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
        private const val FILE = "source_memory"
        private const val KEY_STATS = "stats"
        private const val KEY_SPEED = "speed"
        private const val KEY_HONESTY = "honesty"
        private const val KEY_SUBDELAY = "subdelay"
        private const val KEY_ANSWERED = "answered"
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
