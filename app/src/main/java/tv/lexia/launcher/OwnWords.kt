package tv.lexia.launcher

import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The Turkish lines of the trailers LeXia's own player opens ([SharpTrailers]), written beforehand where the day's list is
 * made (trailer_words.json, scripts/sharp_trailers.py). They are on the TV before such a trailer is ever offered
 * ([SharpTrailers.open]), so none plays with nothing to read (kullanıcı, 30 Aralık).
 */
internal object OwnWords {
    private const val FILE = "/trailer_words.json"
    const val ADDRESS = "lexia-words:"
    /** A file this new is not asked about again. */
    private const val HOUR_MS = 60 * 60_000L
    /** Looked for again after this, when the last look brought nothing. */
    private const val AGAIN_MS = 10 * 60_000L

    /** The file from the network; another one in tests. */
    @Volatile internal var fetch: (File, Boolean) -> Net.Fresh? = { kept, whole -> Net.fresh(FILE, kept, whole) }

    /** The video's name -> its lines as they stand in the file: read out only when it plays. */
    private val texts = ConcurrentHashMap<String, String>()
    @Volatile private var read = false
    @Volatile private var askedAt = 0L

    /** The lines of the video [name] are here; when not, they are looked for in the background. */
    fun has(name: String): Boolean {
        if (texts.containsKey(name)) return true
        if (System.currentTimeMillis() - askedAt >= AGAIN_MS) {
            askedAt = System.currentTimeMillis()
            Perf.fetch("trailer-words") { load() }
        }
        return false
    }

    fun text(name: String): List<TrailerText> = if (texts.containsKey(name)) listOf(TrailerText("tr", false, ADDRESS + name)) else emptyList()

    /** What is said in the video at [address], sentence by sentence, and whether its picture has lines of its own at the foot; null: not here. */
    fun of(address: String): Pair<List<TrailerLine>, Boolean>? {
        val o = try { JSONObject(texts[address.removePrefix(ADDRESS)] ?: return null) } catch (_: Exception) { return null }
        val e = o.optJSONArray("e") ?: return null
        val lines = (0 until e.length()).mapNotNull { i ->
            val l = e.optJSONArray(i) ?: return@mapNotNull null
            TrailerLine(l.optLong(0), l.optLong(1), l.optString(2)).takeIf { it.to > it.from && it.text.isNotBlank() }
        }
        return lines to (o.optInt("h") == 1)
    }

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
        for (k in all.keys()) all.optJSONObject(k)?.takeIf { (it.optJSONArray("e")?.length() ?: 0) > 0 }?.let { now[k] = it.toString() }
        texts.putAll(now)
        texts.keys.retainAll(now.keys)
    }

    internal fun clearForTests() {
        texts.clear()
        read = false
        askedAt = 0L
    }
}
