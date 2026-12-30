package tv.lexia.launcher

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Trailers in Turkish from Apple TV, in 1080p or 4K, in LeXia's own player (kullanıcı, 30 Aralık: "videoyu gömebileceğimiz
 * seçenekler"). The day's list has them ("atv", scripts/apple_trailers.py): each was opened there that same day, and
 * speaks Turkish or has Apple's own Turkish subtitles. Under a key of LeXia's own shaped as YouTube's.
 *
 * Tried before (28-30 Aralık) and taken out: "yüklenip kalıyor", "bulunamadı". So now one that is to be read plays only
 * when its words are on this TV already ([OwnWords]), the film's YouTube trailer stands ready behind it, and nothing of
 * it is kept with a film: an address is good for the day's list alone.
 */
internal object AppleTrailers {
    private val KEY = Regex("^LXA\\d{8}$")
    private val ADDRESS =
        Regex("^https://play-edge\\.itunes\\.apple\\.com/WebObjects/MZPlayLocal\\.woa/hls/(?:subscription/)?playlist\\.m3u8\\?[A-Za-z0-9=&.%_-]+$")
    private const val BROWSER = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    private const val OFF_MS = 30 * 60_000L
    private const val SERIES = 90_000_000
    private const val WIDE = 1800

    /** [spoken]: in Turkish; [words]: Apple's Turkish subtitles of it are in the file ([OwnWords]). */
    internal class Told(val address: String, val spoken: Boolean, val words: Boolean, val label: String)

    private val known = ConcurrentHashMap<String, Told>()
    /** Those that did not open, and until when they are passed over; "" is all of them. */
    private val off = ConcurrentHashMap<String, Long>()
    @Volatile private var lastFailed = ""

    /** Goes up when a title got one more, or another ([Pick.trailers]). */
    @Volatile var version = 0
        private set

    fun mine(key: String): Boolean = key.startsWith("LXA") && KEY.matches(key)

    /** A film and a series may have the same number. */
    private fun key(kind: String, id: Int) = "LXA" + (if (kind == "tv") SERIES + id else id).toString().padStart(8, '0')

    /** What the day's list says of a title ("atv"); null: nothing. */
    fun tell(kind: String, id: Int, o: JSONObject?, turkishMade: Boolean) {
        if (o == null || id <= 0 || id >= SERIES) return
        val address = o.optString("u")
        val spoken = o.optInt("d") == 1
        val words = o.optString("l") == "tr"
        if (!ADDRESS.matches(address) || o.optInt("w") < WIDE || (!spoken && !words)) return
        val before = known.put(key(kind, id), Told(address, spoken, words, if (!spoken) OwnTrailers.SUB else if (turkishMade) "Fragman" else OwnTrailers.DUB))
        if (before?.address != address) version++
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
        return (off[key] ?: 0L) < now && (off[""] ?: 0L) < now && (t.spoken || OwnWords.has(t.address))
    }

    /** Nothing is asked of anyone for it. */
    fun source(key: String): TrailerSource? =
        if (!open(key)) null else known[key]?.let { t ->
            TrailerSource(t.address, null, true, BROWSER, if (t.words) OwnWords.text(t.address) else emptyList(), 0, turkishAudio = t.spoken)
        }

    /** It did not open: passed over for half an hour; after two different ones in a row, all of them (Apple does not answer here). */
    fun failed(key: String) {
        if (!mine(key)) return
        val until = System.currentTimeMillis() + OFF_MS
        off[key] = until
        if (lastFailed.isNotEmpty() && lastFailed != key) off[""] = until
        lastFailed = key
    }

    /** It plays. */
    fun played(key: String) {
        if (mine(key)) lastFailed = ""
    }

    internal fun clearForTests() {
        known.clear()
        off.clear()
        lastFailed = ""
        version++
    }
}
