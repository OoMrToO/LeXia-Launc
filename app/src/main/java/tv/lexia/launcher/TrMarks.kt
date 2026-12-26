package tv.lexia.launcher

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * "TR Dublaj" / "TR Altyazı" on posters: what this TV has seen among a title's sources whenever
 * they were found (the source page, the film page's early search, Listem's look-ups while the TV
 * rests). Kept by title (an episode marks its series); a dub is never taken back to a subtitle.
 */
internal object TrMarks {
    const val DUB = "d"
    const val SUB = "s"
    private const val FILE = "lexia_tr"
    /** The best picture its sources offer: "dv" (4K Dolby Vision this TV shows), "4k", "fhd" (1080p), "hd" (720p). */
    private const val QUALITY_FILE = "lexia_q"
    private val known = ConcurrentHashMap<String, String>()
    private val quality = ConcurrentHashMap<String, String>()
    @Volatile private var read = false

    /** The title's id from a source key: "tt123", "tmdb:5", or an episode "tt123:2:5" → "tt123". */
    fun titleOf(key: String): String = key.replace(Regex(":\\d+:\\d+$"), "")

    fun idOf(p: Pick): String = p.imdbId.ifBlank { if (p.id > 0) "tmdb:${p.id}" else "" }

    fun note(context: Context, key: String, streams: List<MediaStream>) {
        val id = titleOf(key)
        if (id.isBlank() || streams.isEmpty()) return
        noteQuality(context, id, streams)
        val mark = when {
            streams.any { it.tags.turkish == "Dublaj" } -> DUB
            streams.any { it.tags.turkish == "Altyazılı" || it.subtitles.any { s -> Lang.code(s.language) == "tr" } } -> SUB
            else -> return
        }
        load(context)
        val was = known[id]
        if (was == mark || was == DUB) return
        known[id] = mark
        try {
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(id, mark).apply()
        } catch (_: Throwable) {
        }
    }

    private val RANK = mapOf("hd" to 1, "fhd" to 2, "4k" to 3, "dv" to 4)

    /**
     * The best picture the sources offer (17 Aralık: a small badge on the poster's top right). It only
     * goes up: a search where some add-ons did not answer does not take it down.
     */
    private fun noteQuality(context: Context, id: String, streams: List<MediaStream>) {
        val real = streams.filter { !it.tags.cinemaCopy }
        val best = real.maxOfOrNull { it.tags.resolution } ?: return
        val tv = TvAbility.known()
        val mark = when {
            best >= 2160 -> if (real.any { it.tags.resolution >= 2160 && it.tags.hdr == "Dolby Vision" && (tv?.dolbyVision == true || it.tags.hdrFallback) }) "dv" else "4k"
            best >= 1080 -> "fhd"
            best >= 720 -> "hd"
            else -> return
        }
        load(context)
        val was = quality[id]
        if ((RANK[was] ?: 0) >= (RANK[mark] ?: 0)) return
        quality[id] = mark
        try {
            context.applicationContext.getSharedPreferences(QUALITY_FILE, Context.MODE_PRIVATE).edit().putString(id, mark).apply()
        } catch (_: Throwable) {
        }
    }

    /** "TR Dublaj", "TR Altyazı" or "" for a poster. */
    fun label(context: Context, p: Pick): String {
        val id = idOf(p)
        if (id.isEmpty()) return ""
        load(context)
        return when (known[id]) {
            DUB -> if (p.turkishMade) "" else "TR Dublaj"
            SUB -> "TR Altyazı"
            else -> ""
        }
    }

    /**
     * The small glass label in a poster's bottom-right corner ("TR Dublaj"), above the episode
     * strip and the progress line when the poster has them.
     */
    fun addBadge(ui: Ui, card: android.widget.FrameLayout, p: Pick, aboveStrip: Boolean = false, aboveLine: Boolean = false, topFree: Boolean = true) {
        if (topFree) addQuality(ui, card, p)
        val text = label(card.context, p)
        if (text.isEmpty()) return
        val b = ui.text(text, 13, C.TEXT, 700)
        b.maxLines = 1
        b.ellipsize = android.text.TextUtils.TruncateAt.END
        b.background = ui.round(android.graphics.Color.argb(205, 10, 12, 18), D.BADGE)
        b.setPadding(ui.u(8), ui.u(3), ui.u(8), ui.u(3))
        val lp = ui.fl(ui.wrap, ui.wrap, android.view.Gravity.BOTTOM or android.view.Gravity.END)
        lp.setMargins(ui.u(10), 0, ui.u(10), (if (aboveStrip) ui.u(30) else 0) + ui.u(if (aboveLine) 18 else 10))
        card.addView(b, lp)
    }

    /** Whether this TV has found [p] in 4K (Keşfet's "Yalnızca 4K"). */
    fun has4k(context: Context, p: Pick): Boolean {
        val id = idOf(p)
        if (id.isEmpty()) return false
        load(context)
        return (RANK[quality[id]] ?: 0) >= 3
    }

    /** "DOLBY VISION", "4K UHD", "1080p FULL HD" or "720p HD" as a badge ([size] on the 1920 grid), when this TV has seen it; null otherwise. */
    fun qualityBadges(ui: Ui, context: Context, p: Pick, size: Float): QualityBadges? {
        val id = idOf(p)
        if (id.isEmpty()) return null
        load(context)
        val badge = when (quality[id]) {
            "dv" -> QualityBadges.Badge(R.drawable.ic_q_dv, "DOLBY", "VISION", QualityBadges.Tint.SUN)
            "4k" -> QualityBadges.Badge(R.drawable.ic_q_screen, "4K", "UHD", QualityBadges.Tint.GOLD)
            "fhd" -> QualityBadges.Badge(R.drawable.ic_q_screen, "1080p", "FULL HD", QualityBadges.Tint.VIOLET)
            "hd" -> QualityBadges.Badge(R.drawable.ic_q_screen, "720p", "HD", QualityBadges.Tint.PLAIN)
            else -> return null
        }
        return QualityBadges(context, ui, listOf(badge), ui.uf(1), size)
    }

    /** The quality badge on glass in the poster's top-right corner, when the sources were seen. */
    private fun addQuality(ui: Ui, card: android.widget.FrameLayout, p: Pick) {
        val b = qualityBadges(ui, card.context, p, 17f) ?: return
        b.background = ui.round(android.graphics.Color.argb(205, 10, 12, 18), D.BADGE)
        b.setPadding(ui.u(8), ui.u(5), ui.u(8), ui.u(5))
        val lp = ui.fl(ui.wrap, ui.wrap, android.view.Gravity.TOP or android.view.Gravity.END)
        lp.setMargins(0, ui.u(10), ui.u(10), 0)
        card.addView(b, lp)
    }

    /** Read the two small files now, off the main thread, so the first posters do not wait for them. */
    fun warm(context: Context) = load(context)

    private fun load(context: Context) {
        if (read) return
        synchronized(this) {
            if (read) return
            try {
                context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                    if (v is String) known[k] = v
                }
                context.applicationContext.getSharedPreferences(QUALITY_FILE, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                    if (v is String) quality[k] = v
                }
            } catch (_: Throwable) {
            }
            read = true
        }
    }
}
