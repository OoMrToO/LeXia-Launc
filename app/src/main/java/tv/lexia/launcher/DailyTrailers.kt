package tv.lexia.launcher

import android.content.Context
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Trailers on Dailymotion, on the verified page of a Turkish film magazine, in 1080p or more (kullanıcı, 29 Aralık:
 * "kasmayacağı kaliteli bişeyler", "YouTube'u en sona atacağız"): dubbed, with the Turkish words in the picture, or Turkey's
 * own. The others play on YouTube: what a machine wrote of them here was broken. They play in LeXia's own player. The day's
 * list has them (pick.json "dm", scripts/dailymotion_trailers.py); a title that is not in it is asked about here, once, in
 * the background, by the same rules: nobody waits for the answer. Under a key of LeXia's own shaped as YouTube's.
 */
internal object DailyTrailers {
    private const val API = "https://api.dailymotion.com/videos?limit=40" +
        "&fields=id,title,width,height,duration,created_time,available_formats&owners=beyazperde&search="
    private const val VIDEO = "https://www.dailymotion.com/player/metadata/video/"
    /** LeXia says who it is: to an app that calls itself a browser Dailymotion gives 288p only (29 Aralık). */
    internal const val NAME = "LeXia"
    private val KEY = Regex("^LXD(?=.{8}$)_*x[a-z0-9]{4,7}$")
    private val ID = Regex("^x[a-z0-9]{4,7}$")
    private val ADDRESS = Regex("^https://[a-z0-9.-]+\\.dailymotion\\.com/\\S+$")

    private const val HOUR = 60 * 60_000L
    private const val LIST_MS = 36 * HOUR
    private const val FOUND_MS = 72 * HOUR
    private const val NONE_MS = 24 * HOUR
    private const val FAILED_MS = 10 * 60_000L
    private const val OFF_MS = 30 * 60_000L
    /** All of them, after two different ones in a row: the line was down more often than Dailymotion. */
    private const val ALL_OFF_MS = 5 * 60_000L
    private const val ADDRESS_MS = 15 * 60_000L
    private const val KEEP = 2_000

    const val DUB = "Türkçe dublaj fragman"
    const val SUB = "Türkçe altyazılı fragman"
    const val OWN = "Fragman"
    private val RANK = listOf(DUB, SUB, OWN)

    private class Answer(val videos: List<Video>, val until: Long, val listed: Boolean)

    /** What is known of each title ("movie|744"); an empty answer: asked, none there. */
    private val known = object : LinkedHashMap<String, Answer>() {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Answer>) = size > KEEP
    }
    /** What each key is called: whether Turkish is spoken in it. */
    private val names = ConcurrentHashMap<String, String>()
    /** Where each is over (ms), before the card its studio put after it ("SUBSCRIBE"); measured for the day's list (trailer_ends.py). */
    private val ends = ConcurrentHashMap<String, Long>()
    private val off = ConcurrentHashMap<String, Long>()
    @Volatile private var lastFailed = ""
    private val sources = ConcurrentHashMap<String, Pair<Long, TrailerSource>>()

    /** Goes up with every answer: a title reads its trailers again ([Pick.trailers]). */
    @Volatile var version = 0
        private set

    private var disk: android.content.SharedPreferences? = null

    /** Titles outside the day's list are asked about only once LeXia itself runs. */
    @Volatile private var asks = false

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
    }

    /** The page at an address, or null; another one in tests. */
    @Volatile internal var fetch: (String) -> String? = ::download

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        asks = true
        Perf.later("daily-trailers") { disk = app.getSharedPreferences("dailytrailers", Context.MODE_PRIVATE) }
    }

    fun key(id: String): String = "LXD" + id.padStart(8, '_')

    /** [key] is one of these, not a YouTube video. */
    fun mine(key: String): Boolean = key.startsWith("LXD") && KEY.matches(key)

    /** [key] did not just fail (every other key: always). */
    fun open(key: String): Boolean {
        if (!mine(key)) return true
        val now = System.currentTimeMillis()
        return (off[key] ?: 0L) < now && (off[""] ?: 0L) < now
    }

    private fun slot(p: Pick) = "${p.kind}|${p.id}"

    /** The trailers known of a title, the best first; instant. */
    fun of(kind: String, id: Int): List<Video> =
        if (id <= 0) emptyList() else synchronized(known) { known["$kind|$id"] }?.videos ?: emptyList()

    /** What the day's list says of a title ("dm"); null: it does not say. */
    fun tell(kind: String, id: Int, dm: JSONArray?) {
        if (dm == null || id <= 0 || OwnTrailers.youTubeOnly) return
        val videos = (0 until dm.length()).mapNotNull { i ->
            val o = dm.optJSONObject(i) ?: return@mapNotNull null
            val n = o.optString("n")
            if (ID.matches(o.optString("k")) && n in RANK) Video(key(o.optString("k")), n).also { over(it.key, o.optDouble("e", 0.0)) } else null
        }
        keep("$kind|$id", Answer(videos, System.currentTimeMillis() + LIST_MS, true))
    }

    /** [key] is over at this [second] (0: plays whole). */
    fun over(key: String, second: Double) {
        if (second > 0) ends[key] = (second * 1000).toLong() else ends.remove(key)
    }

    private fun keep(slot: String, answer: Answer) {
        for (v in answer.videos) names[v.key] = v.label
        synchronized(known) {
            val before = known.put(slot, answer)
            if (before == null && answer.videos.isEmpty()) return
            if (before != null && before.videos.map { it.key } == answer.videos.map { it.key }) return
        }
        version++
    }

    /** Nothing more is to be asked about [p] now. */
    fun known(p: Pick): Boolean = !asks || OwnTrailers.youTubeOnly || p.id <= 0 || p.year.toIntOrNull() == null ||
        synchronized(known) { known[slot(p)] }?.let { System.currentTimeMillis() < it.until } == true

    /** Asks about [p], unless it is known already; never on the main thread. */
    fun lookup(p: Pick) {
        if (known(p)) return
        val slot = slot(p)
        synchronized(asking) { if (!asking.add(slot)) return }
        try {
            fromDisk(slot)?.let { keep(slot, it); return }
            val videos = try { find(p) } catch (_: Exception) { null }
            if (videos == null) {
                keep(slot, Answer(of(p.kind, p.id), System.currentTimeMillis() + FAILED_MS, false))
                return
            }
            keep(slot, Answer(videos, System.currentTimeMillis() + if (videos.isEmpty()) NONE_MS else FOUND_MS, false))
            toDisk(slot, videos)
        } finally {
            synchronized(asking) { asking.remove(slot) }
        }
    }

    /** [p]'s trailers, by both its names; null (or a broken line): not answered. */
    private fun find(p: Pick): List<Video>? {
        val all = LinkedHashMap<String, JSONObject>()
        for (name in listOf(p.title, p.originalTitle).filter { it.isNotBlank() }.distinct()) {
            val list = fetch(API + URLEncoder.encode("$name fragman", "UTF-8"))?.let { JSONObject(it).optJSONArray("list") } ?: return null
            for (i in 0 until list.length()) list.optJSONObject(i)?.let { all[it.optString("id")] = it }
        }
        return choose(p, all.values)
    }

    private val asking = HashSet<String>()

    /** [lookup] in the background (a page that shows [p]): one at a time, the newest few waiting. */
    fun prefetch(p: Pick) {
        if (known(p)) return
        try {
            worker.execute { try { lookup(p) } catch (_: Throwable) {} }
        } catch (_: Throwable) {
        }
    }

    private val worker = ThreadPoolExecutor(
        1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(12),
        { r -> Thread(r, "lexia-daily").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    ).apply { allowCoreThreadTimeOut(true) }

    private fun toDisk(slot: String, videos: List<Video>) {
        val d = disk ?: return
        val a = JSONArray(videos.map { JSONObject().put("k", it.key.substring(3).trimStart('_')).put("n", it.label) })
        val edit = d.edit()
        if (d.all.size > 600) edit.clear()
        edit.putString(slot, JSONObject().put("at", System.currentTimeMillis()).put("v", a).toString()).apply()
    }

    private fun fromDisk(slot: String): Answer? = try {
        disk?.getString(slot, null)?.let { JSONObject(it) }?.let { o ->
            val a = o.getJSONArray("v")
            val videos = (0 until a.length()).map { a.getJSONObject(it) }.filter { ID.matches(it.optString("k")) && it.optString("n") in RANK }
                .map { Video(key(it.optString("k")), it.optString("n")) }
            val until = o.getLong("at") + if (videos.isEmpty()) NONE_MS else FOUND_MS
            if (System.currentTimeMillis() < until) Answer(videos, until, false) else null
        }
    } catch (_: Exception) {
        null
    }

    // ---------- Which video is whose (scripts/dailymotion_trailers.py, rule for rule) ----------

    private val TR = Locale("tr", "TR")
    private val SEASON = Regex("(?<![\\p{L}\\d])(?:sezon\\s*(\\d{1,2})|(\\d{1,2})\\s*\\.\\s*sezon)(?![\\p{L}\\d])")
    private val REST = Regex(
        "(?<![\\p{L}\\d])(?:t[üu]rk[çc]e|dublaj(?:l[ıi])?|alt\\s?yaz[ıi](?:l[ıi])?|orijinal|resm[iî]|yeni|ilk|ana|final|son|[1-9]\\s*\\." +
            "|fragman[ıi]?|teaser|vcrh|stcrh)(?![\\p{L}\\d])|\\(\\s*\\d\\s*\\)|[\\s–—-]"
    )
    private val SUBTITLED = Regex("alt\\s?yaz")

    private fun plain(t: String): String = t.lowercase(TR).replace('ü', 'u').replace('ö', 'o').replace('ş', 's').replace('ı', 'i')
        .replace('ç', 'c').replace('ğ', 'g').filter { it.isLetterOrDigit() }

    /** What [name] says after [title] (small letters); null when it does not begin with it. */
    internal fun after(name: String, title: String): String? {
        val wanted = plain(title)
        if (wanted.isEmpty()) return null
        val n = name.lowercase(TR)
        val have = StringBuilder()
        for (i in n.indices) {
            have.append(plain(n[i].toString()))
            if (have.length == wanted.length && have.contentEquals(wanted)) return if (i + 1 == n.length || !n[i + 1].isLetterOrDigit()) n.substring(i + 1) else null
            if (!wanted.startsWith(have)) return null
        }
        return null
    }

    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    /** What trailer of [p] the video [v] is, and of which season (0: not said); null when it is none of its own. */
    private fun kind(p: Pick, v: JSONObject): Pair<String, Int>? {
        for (title in listOf(p.title, p.originalTitle).distinct()) {
            val rest = after(v.optString("title"), title) ?: continue
            if ("fragman" !in rest && "teaser" !in rest) continue
            val season = SEASON.find(rest)
            if (REST.replace(SEASON.replace(rest, ""), "").any { it !in "!.:, " }) continue
            val dub = "dubla" in rest
            val sub = SUBTITLED.containsMatchIn(rest)
            val label = when {
                // Another film of the same name, a foreign one, has Turkish words or voices put on it.
                p.countries.any { it.equals("TR", true) } -> if (dub || sub) null else OWN
                dub -> DUB
                sub -> SUB
                // Neither is said of it: in its own language, with nothing to read.
                else -> null
            } ?: return null
            return label to (season?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.toInt() } ?: 0)
        }
        return null
    }

    /** [p]'s trailers among the page's [videos], the best first: its own, of its own time, in 1080p or more. */
    internal fun choose(p: Pick, videos: Collection<JSONObject>): List<Video> {
        val year = p.year.toIntOrNull() ?: return emptyList()
        // A film that was put off for years had its first ones long before; not said of a short name, an older film's too.
        val early = if (plain(p.originalTitle.ifBlank { p.title }).length >= 12) 3 else 1
        class Fit(val id: String, val label: String, val season: Int, val teaser: Boolean, val at: Long)
        return videos.mapNotNull { v ->
            if (!ID.matches(v.optString("id")) || strings(v.optJSONArray("available_formats")).none { it == "hd1080" || it == "uhd1440" || it == "uhd2160" } ||
                v.optInt("width") <= v.optInt("height") || v.optInt("duration") !in 40..300) return@mapNotNull null
            val (label, season) = kind(p, v) ?: return@mapNotNull null
            val at = v.optLong("created_time")
            val came = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = at * 1000 }.get(Calendar.YEAR)
            val its = if (p.isSeries) {
                if (season > 0) season in maxOf(p.seasons, 1)..maxOf(p.seasons, 1) + 1 else p.seasons <= 1 && came in year - 1..year
            } else season == 0 && came in year - early..year + 1
            if (its) Fit(v.optString("id"), label, maxOf(season, 1), "teaser" in v.optString("title").lowercase(TR), at) else null
        }.sortedWith(compareByDescending<Fit> { it.season }.thenBy { RANK.indexOf(it.label) }.thenBy { it.teaser }.thenByDescending { it.at })
            .take(2).map { Video(key(it.id), it.label) }
    }

    // ---------- Playing one ----------

    /** Where [key]'s picture is, asked just before it plays (the address is good for a while only); not on the main thread. */
    fun source(key: String): TrailerSource? {
        if (!open(key)) return null
        sources[key]?.let { (at, s) -> if (System.currentTimeMillis() - at < ADDRESS_MS) return s }
        val found = try { fetch(VIDEO + key.substring(3).trimStart('_'))?.let { read(key, it) } } catch (_: Exception) { null }
        if (found == null) failed(key) else {
            if (sources.size > 30) sources.clear()
            sources[key] = System.currentTimeMillis() to found
        }
        return found
    }

    private fun address(o: JSONObject): String? =
        o.optJSONObject("qualities")?.optJSONArray("auto")?.optJSONObject(0)?.optString("url")?.takeIf { ADDRESS.matches(it) }

    internal fun read(key: String, text: String): TrailerSource? {
        val o = JSONObject(text)
        val address = address(o) ?: return null
        // Never under 1080p (kullanıcı, 29 Aralık: "720p yi istemiyorum").
        val tallest = o.optJSONObject("stream_formats")?.keys()?.asSequence()?.mapNotNull { it.toIntOrNull() }?.maxOrNull()
        if (tallest != null && tallest < 1080) return null
        val label = names[key]
        return TrailerSource(address, null, true, NAME, emptyList(), 0, turkishAudio = label != SUB, over = ends[key] ?: 0L)
    }

    private val SIZE = Regex("RESOLUTION=(\\d+)x(\\d+)")

    /** The [list] of sizes it was given has none of 1080p or more: it is not played, the title's next trailer is. */
    @UnstableApi
    internal fun look(list: String) {
        val sizes = SIZE.findAll(list).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        if (sizes.isNotEmpty() && sizes.none { (w, h) -> w >= 1900 || h >= 1080 }) throw ParserException.createForMalformedManifest("under 1080p", null)
    }

    /** Its address is asked for again. */
    fun forget(key: String) { sources.remove(key) }

    fun failed(key: String) {
        if (!mine(key)) return
        forget(key)
        val now = System.currentTimeMillis()
        off[key] = now + OFF_MS
        if (lastFailed.isNotEmpty() && lastFailed != key) off[""] = now + ALL_OFF_MS
        lastFailed = key
    }

    fun played(key: String) {
        if (mine(key)) lastFailed = ""
    }

    private fun download(address: String): String? =
        http.newCall(Request.Builder().url(address).header("User-Agent", NAME).build()).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.byteStream()?.let { Net.readCapped(it, 1_000_000).toString(Charsets.UTF_8) }
        }

    internal fun clearForTests(asking: Boolean = false) {
        OwnTrailers.youTubeOnly = false
        asks = asking
        fetch = { null }
        synchronized(known) { known.clear() }
        names.clear(); ends.clear(); off.clear(); sources.clear()
        lastFailed = ""
        version++
    }
}
