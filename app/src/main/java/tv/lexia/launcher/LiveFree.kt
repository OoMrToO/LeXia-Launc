package tv.lexia.launcher

import android.content.Context
import java.io.File

/**
 * Canlı TV's quiet backup: Türkiye's free-to-air channels (TRT, ATV, Kanal D, Show, Star, NOW,
 * TV8, news…) from iptv-org's open list, which holds only streams the channels give out openly.
 * Never a card of its own: a channel the subscription or an add-on already has gets the free
 * stream as its last way, tried only when the others do not play. Paid channels are left out.
 * Kept on the device for a day; the kept list stands in when the list does not answer. Small
 * (a few hundred lines), read off the main thread.
 */
internal object LiveFree {

    class Stream(val name: String, val url: String)

    /** A free way's [LiveTv.Source.addonBase]; its ref is the stream itself. */
    const val BASE = "free:"
    const val LABEL = "Ücretsiz yayın"

    private const val LIST = "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/tr.m3u"
    private const val KEEP_MS = 24 * 60 * 60_000L

    /** Tests put their own streams here. */
    @Volatile internal var forTest: (() -> List<Stream>)? = null

    // Paid channels and foreign ones the list carries now and then: never taken.
    private val PAID = Regex(
        "(?i)\\b(bein|tivibu|s ?sport|exxen|tabii|fx|national geographic|nat ?geo|viasat|cartoon|disney|nickelodeon|" +
            "cine ?1|moviesmart|digiturk|d-?smart|ssport|discovery|history|eurosport|smart ?spor)\\b"
    )
    // "(1080p)", "[Not 24/7]", "[Geo-blocked]": not part of the name.
    private val MARKS = Regex("\\s*(\\[[^]]*]|\\(\\s*\\d{3,4}[pi]\\s*\\))")

    private fun file(ctx: Context) = File(ctx.filesDir, "live_free.m3u")

    /** The free streams, from the kept list when it is young enough. Never throws. */
    fun streams(ctx: Context): List<Stream> {
        forTest?.let { return try { it() } catch (_: Throwable) { emptyList() } }
        return try {
            val f = file(ctx)
            val kept = if (f.exists()) f.readText() else ""
            val text = if (kept.isNotEmpty() && System.currentTimeMillis() - f.lastModified() < KEEP_MS) kept
            else Net.get(LIST)?.takeIf { it.contains("#EXTINF") }?.also { fresh ->
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(fresh)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } ?: kept
            parse(text)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** The streams of an m3u list: name, then address; ones that need their own headers are left out. */
    internal fun parse(text: String): List<Stream> {
        val out = ArrayList<Stream>()
        var name: String? = null
        var needsHeaders = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF") -> { name = line.substringAfterLast(',', "").replace(MARKS, "").trim(); needsHeaders = false }
                line.startsWith("#EXTVLCOPT") || line.startsWith("#KODIPROP") -> needsHeaders = true
                line.startsWith("#") || line.isEmpty() -> Unit
                else -> {
                    val n = name
                    if (n != null && n.isNotEmpty() && !needsHeaders && line.startsWith("http") && !PAID.containsMatchIn(n)) out.add(Stream(n, line))
                    name = null
                }
            }
        }
        return out
    }
}
