package tv.lexia.launcher

import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Apple's own Turkish subtitles of the trailers that speak another language (trailer_words.json, scripts/apple_trailers.py),
 * in the shape of YouTube's texts. They are on the TV before such a trailer is ever offered ([AppleTrailers.open]), so none
 * plays with nothing to read (kullanıcı, 30 Aralık).
 */
internal object OwnWords {
    private const val FILE = "/trailer_words.json"
    const val ADDRESS = "lexia-words:"
    /** A file this new is not asked about again. */
    private const val HOUR_MS = 60 * 60_000L
    /** Looked for again after this, when the last look brought nothing. */
    private const val AGAIN_MS = 10 * 60_000L
    private val NUMBER = Regex("[?&]a=(\\d+)")

    /** The file from the network; another one in tests. */
    @Volatile internal var fetch: (File, Boolean) -> Net.Fresh? = { kept, whole -> Net.fresh(FILE, kept, whole) }

    private val texts = ConcurrentHashMap<String, String>()
    @Volatile private var read = false
    @Volatile private var askedAt = 0L

    private fun number(video: String) = NUMBER.find(video)?.groupValues?.get(1).orEmpty()

    /** The words of the video Apple has at [video] are here; when not, they are looked for in the background. */
    fun has(video: String): Boolean {
        if (texts.containsKey(number(video))) return true
        if (System.currentTimeMillis() - askedAt >= AGAIN_MS) {
            askedAt = System.currentTimeMillis()
            Perf.fetch("trailer-words") { load() }
        }
        return false
    }

    fun text(video: String): List<TrailerText> = number(video).takeIf { texts.containsKey(it) }?.let { listOf(TrailerText("tr", false, ADDRESS + it)) } ?: emptyList()

    fun of(address: String): String? = texts[address.removePrefix(ADDRESS)]

    /** The kept file, then a newer one; not on the main thread. */
    @Synchronized internal fun load() {
        val kept = Net.diskCache?.resolveSibling("trailer_words.json") ?: return
        if (!read) {
            read = true
            try { take(JSONObject(kept.readText())) } catch (_: Exception) { kept.delete() }
            if (texts.isNotEmpty() && System.currentTimeMillis() - kept.lastModified() < HOUR_MS) return
        }
        val answer = try { fetch(kept, texts.isNotEmpty()) } catch (_: Exception) { null } ?: return
        val body = answer.body ?: return
        try {
            take(JSONObject(body))
            val tmp = File(kept.path + ".tmp")
            tmp.writeText(body)
            if (tmp.renameTo(kept)) Net.keepTag(kept, answer)
        } catch (_: Exception) {
        }
    }

    private fun take(all: JSONObject) {
        val now = HashMap<String, String>()
        for (k in all.keys()) all.optJSONObject(k)?.takeIf { (it.optJSONArray("events")?.length() ?: 0) > 0 }?.let { now[k] = it.toString() }
        texts.putAll(now)
        texts.keys.retainAll(now.keys)
    }

    internal fun clearForTests() {
        texts.clear()
        read = false
        askedAt = 0L
    }
}
