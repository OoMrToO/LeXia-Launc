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
    private val known = ConcurrentHashMap<String, String>()
    @Volatile private var read = false

    /** The title's id from a source key: "tt123", "tmdb:5", or an episode "tt123:2:5" → "tt123". */
    fun titleOf(key: String): String = key.replace(Regex(":\\d+:\\d+$"), "")

    fun idOf(p: Pick): String = p.imdbId.ifBlank { if (p.id > 0) "tmdb:${p.id}" else "" }

    fun note(context: Context, key: String, streams: List<MediaStream>) {
        val id = titleOf(key)
        if (id.isBlank() || streams.isEmpty()) return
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

    /** "TR Dublaj", "TR Altyazı" or "" for a poster. */
    fun label(context: Context, p: Pick): String {
        val id = idOf(p)
        if (id.isEmpty()) return ""
        load(context)
        return when (known[id]) {
            DUB -> "TR Dublaj"
            SUB -> "TR Altyazı"
            else -> ""
        }
    }

    /**
     * The small glass label in a poster's bottom-right corner ("TR Dublaj"), above the episode
     * strip and the progress line when the poster has them.
     */
    fun addBadge(ui: Ui, card: android.widget.FrameLayout, p: Pick, aboveStrip: Boolean = false, aboveLine: Boolean = false) {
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

    private fun load(context: Context) {
        if (read) return
        synchronized(this) {
            if (read) return
            try {
                context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                    if (v is String) known[k] = v
                }
            } catch (_: Throwable) {
            }
            read = true
        }
    }
}
