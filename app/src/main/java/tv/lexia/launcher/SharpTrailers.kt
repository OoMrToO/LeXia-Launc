package tv.lexia.launcher

import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The trailers that are open 1080p files, in LeXia's own player (kullanıcı, 30 Aralık: "ana kaynak", "tamamı kendi
 * playerimizde oynasın"). The day's list has them ("net", scripts/sharp_trailers.py): each was opened there that same
 * day, and speaks Turkish or has its Turkish lines written there beforehand ([OwnWords]). Under a key of LeXia's own
 * shaped as YouTube's.
 *
 * Apple's and Dailymotion's were tried this way before (28-30 Aralık) and taken out: "yüklenip kalıyor", "bulunamadı". So one
 * that is to be read plays only when its lines are on this TV already, the film's YouTube trailer stands ready behind it,
 * and nothing of it is kept with a film: an address is good for the day's list alone.
 */
internal object SharpTrailers {
    private val KEY = Regex("^LXS\\d{8}$")
    /** scripts/sharp_trailers.py, SITES. */
    private val ADDRESS = Regex(
        "^https://(?:video\\.fandango\\.com/MPX/[\\w./%()'&,+-]+\\.mp4" +
            "|imdb-video\\.media-imdb\\.com/(?:mc/)?vi\\d{5,12}/[\\w.-]+\\.mp4\\?[\\w=&~.%-]+" +
            "|video\\.internetvideoarchive\\.net/video\\.mp4\\?[\\w=&.%-]+" +
            "|trailers\\.mubicdn\\.net/[\\w./-]+\\.mp4)$"
    )
    private val NAME = Regex("^[a-z0-9]{3,20}$")
    private val EXPIRES = Regex("[?&]Expires=(\\d{10})")
    private const val ASK = "https://trailerio.cc/meta/"
    private const val OFF_MS = 30 * 60_000L
    private const val SERIES = 90_000_000
    /** An address that ends sooner than this is asked for anew: the trailer is to be seen to its end. */
    private const val LEFT_MS = 15 * 60_000L

    /** [name]: the video's own; [spoken]: in Turkish; [words]: its Turkish lines are in the file ([OwnWords]); [ask]: where its new address is asked for. */
    internal class Told(val address: String, val name: String, val spoken: Boolean, val words: Boolean, val loud: Double, val label: String, val ask: String)

    private val known = ConcurrentHashMap<String, Told>()
    /** Addresses asked for anew since, by the video's name. */
    private val newer = ConcurrentHashMap<String, String>()
    /** Those that did not open, and until when they are passed over; "" is all of them. */
    private val off = ConcurrentHashMap<String, Long>()
    @Volatile private var lastFailed = ""

    /** What the add-on answers; another one in tests. */
    @Volatile internal var fetch: (String) -> String? = ::asked

    /** Goes up when a title got one more, or another ([Pick.trailers]). */
    @Volatile var version = 0
        private set

    fun mine(key: String): Boolean = key.startsWith("LXS") && KEY.matches(key)

    /** A film and a series may have the same number. */
    private fun key(kind: String, id: Int) = "LXS" + (if (kind == "tv") SERIES + id else id).toString().padStart(8, '0')

    /** What the day's list says of a title ("net"); null: nothing. */
    fun tell(kind: String, id: Int, o: JSONObject?, imdb: String) {
        if (o == null || id <= 0 || id >= SERIES) return
        val address = o.optString("u")
        val name = o.optString("k")
        val spoken = o.optInt("d") == 1
        val words = o.optString("l") == "tr"
        if (!ADDRESS.matches(address) || !NAME.matches(name) || (!spoken && !words)) return
        val ask = if (MediaAddonRepository.IMDB_ID.matches(imdb)) "$ASK${if (kind == "tv") "series" else "movie"}/$imdb.json" else ""
        val before = known.put(key(kind, id), Told(address, name, spoken, words, o.optDouble("lu", 0.0), if (spoken) "Fragman" else OwnTrailers.SUB, ask))
        if (before?.name != name || before.words != words) version++
    }

    fun of(kind: String, id: Int): List<Video> {
        if (id <= 0 || id >= SERIES || known.isEmpty()) return emptyList()
        val k = key(kind, id)
        return known[k]?.let { listOf(Video(k, it.label)) } ?: emptyList()
    }

    /** [key] may be played now (every other key: always): it did not just fail, and there is something to read when it is to be read. */
    fun open(key: String): Boolean {
        if (!mine(key)) return true
        val t = known[key] ?: return false
        val now = System.currentTimeMillis()
        return (off[key] ?: 0L) < now && (off[""] ?: 0L) < now && (t.spoken || OwnWords.has(t.name))
    }

    /** Its address, asked for anew when the one of the list is about to end (IMDb's: a day); null when there is none. Not on the main thread then. */
    fun source(key: String): TrailerSource? {
        if (!open(key)) return null
        val t = known[key] ?: return null
        val address = listOfNotNull(newer[t.name], t.address).firstOrNull(::lasts) ?: renewed(t)
        // Not to be asked for again at once: the film's YouTube trailer meanwhile.
        if (address == null) {
            off[key] = System.currentTimeMillis() + OFF_MS
            return null
        }
        return TrailerLoudness.told(
            TrailerSource(address, null, false, "LeXia", if (t.words) OwnWords.text(t.name) else emptyList(), 1080, turkishAudio = t.spoken), t.loud
        )
    }

    private fun lasts(address: String): Boolean =
        EXPIRES.find(address)?.let { it.groupValues[1].toLong() * 1000 > System.currentTimeMillis() + LEFT_MS } ?: true

    /** The very same video's address of now: its lines are written for that one alone. */
    private fun renewed(t: Told): String? {
        if (t.ask.isEmpty()) return null
        val links = try { JSONObject(fetch(t.ask) ?: return null).optJSONObject("meta")?.optJSONArray("links") } catch (_: Exception) { null } ?: return null
        val address = (0 until links.length()).mapNotNull { links.optJSONObject(it)?.optString("trailers") }
            .firstOrNull { "/${t.name}/" in it && ADDRESS.matches(it) && lasts(it) } ?: return null
        if (newer.size > 100) newer.clear()
        newer[t.name] = address
        return address
    }

    private fun asked(address: String): String? =
        quick.newCall(Request.Builder().url(address).header("User-Agent", "LeXia").build()).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.byteStream()?.let { Net.readCapped(it, 500_000).toString(Charsets.UTF_8) }
        }

    /** The film's YouTube trailer waits behind it: not asked for long. */
    private val quick by lazy { YouTubeStreams.http.newBuilder().callTimeout(2_500, java.util.concurrent.TimeUnit.MILLISECONDS).build() }

    /** It did not open: passed over for half an hour; after two different ones in a row, all of them (the line does not carry them now). */
    fun failed(key: String) {
        if (!mine(key)) return
        val until = System.currentTimeMillis() + OFF_MS
        off[key] = until
        known[key]?.let { newer.remove(it.name) }
        if (lastFailed.isNotEmpty() && lastFailed != key) off[""] = until
        lastFailed = key
    }

    /** It plays. */
    fun played(key: String) {
        if (mine(key)) lastFailed = ""
    }

    internal fun clearForTests() {
        known.clear(); newer.clear(); off.clear()
        lastFailed = ""
        fetch = ::asked
        version++
    }
}
