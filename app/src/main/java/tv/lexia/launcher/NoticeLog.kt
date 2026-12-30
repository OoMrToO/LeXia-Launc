package tv.lexia.launcher

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * What the bell has already said (kullanıcı, 25 Aralık: "sürekli her gün aynı bildirimi atabiliyor"). It was
 * remembered by each notice's id, and an id changed with every day of a countdown ("3 gün sonra", "2 gün sonra")
 * and with every title a platform's list gained, so the same news came back as new each day. Here it is remembered
 * by what it is about.
 */
internal object NoticeLog {
    private const val DAY_MS = 24 * 60 * 60_000L
    private const val KEEP_MS = 30 * DAY_MS
    private const val MOST = 1_000

    /** The days before are one thing, the day itself another. */
    private val countdowns = setOf("ep", "rel", "platrem")

    /** What [id] is about; asked again for its own answer it says the same. */
    fun about(id: String): String {
        val parts = id.split(':')
        if (parts.size < 3) return id
        val last = parts.last()
        val before = parts[parts.size - 2]
        return when (parts[0]) {
            in countdowns -> if (last == "0" || !stage(last)) id else id.substringBeforeLast(':')
            // "season:<key>:<season>:<days>", and "season:<key>:<season>" once asked.
            "season" -> if (stage(last) && parts.size >= 4 && number(before) && !(parts.size == 4 && plain(parts[1]))) id.substringBeforeLast(':') else id
            "new", "ready" -> if (parts.size >= 4 && number(last) && number(before)) "out" + id.removePrefix(parts[0]) else id
            else -> id
        }
    }

    private fun stage(s: String) = s == "w" || s.length == 1 && s[0].isDigit()
    private fun number(s: String) = s.isNotEmpty() && s.all { it.isDigit() }
    /** A key of two parts begins with a word ("tv:88"). */
    private fun plain(s: String) = s == "tv" || s == "movie"

    /** {what: when} as kept in the settings; what is older than a month drops out. */
    fun read(json: String, now: Long = System.currentTimeMillis()): MutableMap<String, Long> {
        val out = HashMap<String, Long>()
        try {
            val o = JSONObject(json.ifBlank { "{}" })
            for (k in o.keys()) {
                val at = o.optLong(k)
                if (at <= now - KEEP_MS) continue
                val what = about(k)
                if (at > (out[what] ?: 0L)) out[what] = at
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun write(m: Map<String, Long>): String =
        JSONObject().apply { m.entries.sortedByDescending { it.value }.take(MOST).forEach { put(it.key, it.value) } }.toString()

    /**
     * Read, and no longer worth a place in the bell: from the next day (not just after midnight). Whatever it is
     * (kullanıcı, 30 Aralık: "okuduğum halde her gün aynı şekilde bildiri veriyor"): countdowns stood there until their day
     * and an episode to watch for three days; a countdown's day is told by itself ([about]).
     */
    fun over(about: List<String>, seen: Map<String, Long>, now: Long = System.currentTimeMillis()): Boolean {
        val last = about.maxOfOrNull { seen[it] ?: return false } ?: return false
        return now - last > 6 * 60 * 60_000L && last < midnight(now)
    }

    /**
     * What a title out of the day's lists is called here: by its number, not its picture ([Pick.key]). The catalogue shows
     * another picture on nine to twelve titles a day, and each was a new film to the bell. (What the owner keeps has a
     * lasting key of its own, [TitleIds].)
     */
    fun name(p: Pick): String = if (p.id > 0) "${p.kind}-${p.id}" else p.key

    /** The marks in [json] made under [picks]' pictures (before 342), under their names; null: there were none. */
    fun renamed(json: String, picks: List<Pick>): String? {
        if (json.isBlank()) return null
        val names = picks.filter { it.id > 0 }.associate { it.key to name(it) }
        var any = false
        val out = HashMap<String, Long>()
        for ((what, at) in read(json)) {
            val now = when (val kind = what.substringBefore(':')) {
                "plat" -> what.split(':', limit = 3).takeIf { it.size == 3 }?.let { (_, on, key) -> names[key]?.let { "$kind:$on:$it" } }
                "soon", "platsoon" -> names[what.substringAfter(':').substringBeforeLast(':')]?.let { "$kind:$it:${what.substringAfterLast(':')}" }
                else -> null
            }
            if (now != null) any = true
            val key = now ?: what
            if (at > (out[key] ?: 0L)) out[key] = at
        }
        return if (any) write(out) else null
    }

    private fun midnight(now: Long): Long = Calendar.getInstance(TimeZone.getTimeZone("Europe/Istanbul")).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
