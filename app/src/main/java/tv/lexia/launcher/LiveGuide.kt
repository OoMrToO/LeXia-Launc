package tv.lexia.launcher

import android.content.Context
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * The TV guide for every channel, whatever it comes from: a public Turkish guide (XMLTV, updated
 * every day, a week ahead) read once every few hours, matched to the channels by name ("TR: TRT 1
 * HD" = "TRT 1"). The subscription's own guide stays first where it has one (LiveTv.fetchNow, programmes).
 */
object LiveGuide {

    /** A public guide for Turkish channels, made every day from several Turkish TV guides. */
    private const val SOURCE = "https://raw.githubusercontent.com/erol-demirer/turkiye-epg/main/public/epg.xml.gz"
    private const val KEEP_MS = 6 * 60 * 60_000L
    /** What is kept: from a few hours ago to a day and a half ahead. */
    private const val BEFORE_MS = 4 * 60 * 60_000L
    private const val AHEAD_MS = 36 * 60 * 60_000L

    class Prog(val title: String, val start: Long, val end: Long, val about: String, val kind: String = "") {
        val current: Boolean get() = System.currentTimeMillis().let { it in start until end }
    }

    /** Each kind's colour in the TV guide (a thin bar and a tint); 0 for the rest. */
    fun kindColor(kind: String): Int = when (kind) {
        "Film" -> 0xFFBF5AF2.toInt()
        "Dizi" -> 0xFF0A84FF.toInt()
        "Spor" -> 0xFF30D158.toInt()
        "Haber" -> 0xFFFFD60A.toInt()
        "Çocuk" -> 0xFFFF7AB8.toInt()
        "Belgesel" -> 0xFFAC8E68.toInt()
        else -> 0
    }

    /**
     * What a programme is, from the guide's category, as the "Şimdi" tabs name it: Film, Dizi,
     * Spor, Haber, Çocuk, Belgesel; empty for the rest.
     */
    fun kindOf(category: String): String {
        val c = category.trim().lowercase(Locale("tr", "TR"))
        return when {
            c.isEmpty() -> ""
            c == "film" || c.startsWith("sinema") -> "Film"
            c == "dizi" -> "Dizi"
            c.startsWith("spor") || c.startsWith("sport") -> "Spor"
            c == "haber" || c.startsWith("hava") || c == "finans" || c == "tartışma" || c == "politika" -> "Haber"
            c == "çocuk" || c.startsWith("animasyon") -> "Çocuk"
            c == "belgesel" || c.startsWith("gezi") || c.startsWith("kültür") -> "Belgesel"
            else -> ""
        }
    }

    /** Programmes by channel name (as [key] writes it), in time order. */
    @Volatile private var byKey: Map<String, List<Prog>> = emptyMap()
    @Volatile private var loadedAt = 0L
    @Volatile private var loading = false
    private val lock = Any()
    /** Downloads that failed one after another, and when the last one did: the next waits longer. */
    @Volatile private var failures = 0
    @Volatile private var failedAt = 0L
    /** Downloads tried (for tests). */
    @Volatile internal var downloads = 0
        private set
    @Volatile internal var sourceUrl = SOURCE

    /** How long after [n] failed downloads in a row the next is tried: 2, 4, 8… minutes, at most an hour. */
    internal fun waitAfter(n: Int): Long = if (n <= 0) 0L else minOf(60 * 60_000L, 2 * 60_000L shl minOf(n - 1, 10))

    private fun file(ctx: Context) = File(ctx.filesDir, "live_guide2.json")

    /**
     * One name for one channel, the guide's and the channel list's alike. Another country's channel
     * ("UK: TLC", "(DE) Kanal D") keeps its country, so the Turkish guide is not given to it.
     */
    fun key(name: String): String = keys.getOrPut(name) {
        val country = LiveTv.country(name)
        var s = name
        // Small capitals some lists use ("ʜᴅ", "sᴅ") and marks such as ⚽️.
        s = s.map { KEY_SMALL[it] ?: it }.joinToString("")
        s = s.replace(KEY_BRACKETS, " ").replace(KEY_FPS, " ").replace(KEY_PICTURE, " ").replace(KEY_DOMAIN, "")
        LiveTv.tagged(country, LiveTv.normBase(s))
    }

    // Asked for every channel each time a list is drawn: worked out once per name, the patterns made once.
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val KEY_SMALL = mapOf('ʜ' to 'h', 'ᴅ' to 'd', 'ғ' to 'f', 'ᴜ' to 'u', 'ᴋ' to 'k', 'ɴ' to 'n', 'ʀ' to 'r', 'ᴛ' to 't', 'ᴠ' to 'v', 'ɪ' to 'i', 'ᴇ' to 'e', 'ᴀ' to 'a', 'ʙ' to 'b', 'ᴍ' to 'm', 'ᴘ' to 'p', 'ᴏ' to 'o', 'ꜱ' to 's', 'ʟ' to 'l', 'ᴄ' to 'c', 'ɢ' to 'g')
    private val KEY_BRACKETS = Regex("\\([^)]*\\)")
    private val KEY_FPS = Regex("(?i)\\b\\d+\\s*fps\\b")
    private val KEY_PICTURE = Regex("(?i)\\b(2160|1080|720|576|480)p?\\b")
    private val KEY_DOMAIN = Regex("(?i)\\.(tr|com\\.tr)$")

    /** The programmes of the channel named [name] (empty when the guide does not know it). */
    fun of(name: String): List<Prog> = byKey[key(name)].orEmpty()

    fun ready(): Boolean = byKey.isNotEmpty()

    /**
     * Makes sure the guide is here: from the disk when it is fresh, else read again (off the main
     * thread). Returns at once while another call is reading it.
     */
    fun ensure(ctx: Context) {
        val t = System.currentTimeMillis()
        if (byKey.isNotEmpty() && t - loadedAt < KEEP_MS) return
        synchronized(lock) {
            if (loading) return
            loading = true
        }
        try {
            val app = ctx.applicationContext
            if (byKey.isEmpty()) readDisk(app)
            // After a failed download the next waits (it is not tried again for every channel).
            val resting = t - failedAt < waitAfter(failures)
            if ((byKey.isEmpty() || t - loadedAt >= KEEP_MS) && !resting) {
                downloads++
                if (download(app)) {
                    failures = 0
                } else {
                    failures++
                    failedAt = System.currentTimeMillis()
                }
            }
        } finally {
            loading = false
        }
    }

    private fun readDisk(ctx: Context) {
        try {
            val f = file(ctx)
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            val at = o.optLong("at")
            val ch = o.optJSONObject("c") ?: return
            val map = HashMap<String, List<Prog>>()
            val cut = System.currentTimeMillis() - BEFORE_MS
            ch.keys().forEach { k ->
                val arr = ch.optJSONArray(k) ?: return@forEach
                val list = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONArray(i)?.let { p -> Prog(p.optString(0), p.optLong(1), p.optLong(2), p.optString(3), p.optString(4)) }
                }.filter { it.end > cut }
                if (list.isNotEmpty()) map[k] = list
            }
            byKey = map
            loadedAt = at
        } catch (_: Throwable) {
        }
    }

    /** For tests: the guide and its failures forgotten. */
    internal fun forgetForTest() {
        byKey = emptyMap()
        loadedAt = 0L
        failures = 0
        failedAt = 0L
        downloads = 0
        sourceUrl = SOURCE
    }

    /** For tests: [map] as the guide. */
    internal fun useForTest(map: Map<String, List<Prog>>) {
        byKey = map
        loadedAt = System.currentTimeMillis()
    }

    /** True when a guide came. */
    private fun download(ctx: Context): Boolean {
        val parsed = try {
            val c = URL(sourceUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "LeXia")
            if (c.responseCode != HttpURLConnection.HTTP_OK) return false
            c.inputStream.use { raw -> GZIPInputStream(raw.buffered(64 * 1024)).use { parse(it) } }
        } catch (_: Throwable) {
            return false
        }
        if (parsed.isEmpty()) return false
        byKey = parsed
        loadedAt = System.currentTimeMillis()
        try {
            val ch = JSONObject()
            parsed.forEach { (k, list) ->
                ch.put(k, JSONArray().apply { list.forEach { p -> put(JSONArray().put(p.title).put(p.start).put(p.end).put(p.about).put(p.kind)) } })
            }
            file(ctx).writeText(JSONObject().put("at", loadedAt).put("c", ch).toString())
        } catch (_: Throwable) {
        }
        return true
    }

    /** XMLTV, read as it streams in: each channel's names, then its programmes in the window kept. */
    internal fun parse(input: java.io.InputStream): Map<String, List<Prog>> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, "UTF-8")
        val names = HashMap<String, MutableSet<String>>()
        val progs = HashMap<String, MutableList<Prog>>()
        val now = System.currentTimeMillis()
        val from = now - BEFORE_MS
        val to = now + AHEAD_MS
        val time = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        var channelId: String? = null
        var progChannel: String? = null
        var start = 0L
        var end = 0L
        var title = ""
        var about = ""
        var kind = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "channel" -> {
                        channelId = parser.getAttributeValue(null, "id")
                        channelId?.let { id -> names.getOrPut(id) { HashSet() }.add(key(id)) }
                    }
                    "display-name" -> channelId?.let { id ->
                        val n = parser.nextText().trim()
                        if (n.isNotEmpty()) names.getOrPut(id) { HashSet() }.add(key(n))
                    }
                    "programme" -> {
                        progChannel = parser.getAttributeValue(null, "channel")
                        start = stamp(time, parser.getAttributeValue(null, "start"))
                        end = stamp(time, parser.getAttributeValue(null, "stop"))
                        title = ""
                        about = ""
                        kind = ""
                    }
                    "title" -> if (progChannel != null && title.isEmpty()) title = parser.nextText().trim()
                    "desc" -> if (progChannel != null && about.isEmpty()) about = parser.nextText().trim()
                    "category" -> if (progChannel != null && kind.isEmpty()) kind = kindOf(parser.nextText())
                }
            } else if (event == XmlPullParser.END_TAG) {
                when (parser.name) {
                    "channel" -> channelId = null
                    "programme" -> {
                        val id = progChannel
                        if (id != null && title.isNotEmpty() && end > start && end > from && start < to) {
                            progs.getOrPut(id) { ArrayList() }.add(Prog(title, start, end, about.take(400), kind))
                        }
                        progChannel = null
                    }
                }
            }
            event = parser.next()
        }
        val out = HashMap<String, List<Prog>>()
        progs.forEach { (id, list) ->
            val sorted = list.sortedBy { it.start }.fold(ArrayList<Prog>()) { acc, p ->
                // Two sources can list the same hour: the first one stays.
                if (acc.isEmpty() || p.start >= acc.last().end - 60_000L) acc.add(p)
                acc
            }
            names[id].orEmpty().filter { it.isNotBlank() }.forEach { k ->
                // A name two channels share keeps the fuller guide.
                if ((out[k]?.size ?: 0) < sorted.size) out[k] = sorted
            }
        }
        return out
    }

    private fun stamp(f: SimpleDateFormat, v: String?): Long = try {
        if (v.isNullOrBlank()) 0L else f.parse(v.trim())?.time ?: 0L
    } catch (_: Throwable) {
        0L
    }
}
