package tv.lexia.launcher

import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * A Turkish series' trailers from its own channel's page, in 1080p (kullanıcı, 29 Aralık: "yerli dizilerin
 * fragmanlarını da bizim oynatıcıda açtır"). The day's list has their addresses (pick.json "own",
 * scripts/channel_trailers.py); the TV asks nothing for them. Under a key of LeXia's own shaped as YouTube's.
 */
internal object ChannelTrailers {
    private val KEY = Regex("^LXC[0-9a-f]{8}$")
    /** scripts/channel_trailers.py, ADDRESS. */
    private val ADDRESS = Regex(
        "^https://(?:kanaldvod\\.duhnet\\.tv/hls/[\\w./=-]+/playlist\\.m3u8|vmcdn\\.ciner\\.com\\.tr/ht/[\\w/]+_1920x1080\\.mp4" +
            "|\\w+\\.erbvr\\.com/vms/[\\w/-]+_1080p_\\w+\\.mp4)$"
    )
    /** LeXia says who it is. */
    private const val NAME = "LeXia"
    private const val OFF_MS = 30 * 60_000L

    private val known = ConcurrentHashMap<String, String>()
    private val titles = ConcurrentHashMap<Int, List<Video>>()
    private val off = ConcurrentHashMap<String, Long>()

    /** Goes up when a series got another one ([Pick.trailers]). */
    @Volatile var version = 0
        private set

    fun mine(key: String): Boolean = key.startsWith("LXC") && KEY.matches(key)

    /** [key] may be played now (every other key: always). */
    fun open(key: String): Boolean = !mine(key) || known.containsKey(key) && (off[key] ?: 0L) < System.currentTimeMillis()

    /** The key of the trailer at [address]; "" when it is none of the channels' own. */
    fun key(address: String): String {
        if (!ADDRESS.matches(address)) return ""
        return ("LXC" + "%08x".format(java.util.Locale.ROOT, address.hashCode())).also { known[it] = address }
    }

    /** What the day's list says of the series [id] ("own"); null: nothing. */
    fun tell(kind: String, id: Int, own: JSONArray?) {
        if (kind != "tv" || id <= 0 || own == null) return
        val videos = (0 until own.length()).mapNotNull { i ->
            val o = own.optJSONObject(i) ?: return@mapNotNull null
            key(o.optString("u")).takeIf { it.isNotEmpty() }?.let { Video(it, o.optString("n").take(40).ifBlank { "Fragman" }) }
        }
        if (titles.put(id, videos).orEmpty().map { it.key } != videos.map { it.key }) version++
    }

    fun of(kind: String, id: Int): List<Video> = if (kind == "tv") titles[id].orEmpty() else emptyList()

    /** Nothing is asked of anyone for it. */
    fun source(key: String): TrailerSource? =
        if (!open(key)) null else known[key]?.let { TrailerSource(it, null, it.endsWith(".m3u8"), NAME, emptyList(), 0, turkishAudio = true) }

    fun failed(key: String) { if (mine(key)) off[key] = System.currentTimeMillis() + OFF_MS }

    internal fun clearForTests() {
        known.clear(); titles.clear(); off.clear()
        version++
    }
}
