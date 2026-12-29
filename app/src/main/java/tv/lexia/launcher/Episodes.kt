package tv.lexia.launcher

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Next-episode dates of series, from the "episodes" list in pick.json. */
object Episodes {
    /** [kind]: "finale" (last of the season), "premiere" (a new season starts) or "". */
    class Next(val date: String, val season: Int, val episode: Int, val kind: String = "")

    /** One series with its coming episode, for the calendar. */
    class Show(val id: Int, val title: String, val backdrop: String, val next: Next, val info: Pick? = null)

    /**
     * The full record of each series in today's list [o] (and in Listem), by id and by picture, so a
     * series known only from the episode calendar still opens a full page: its own "info" is the last resort.
     */
    fun finder(o: JSONObject, listed: List<Pick>): (Show) -> Pick {
        val byId = HashMap<Int, Pick>()
        val byBack = HashMap<String, Pick>()
        fun take(p: Pick) {
            if (!p.isSeries) return
            if (p.id > 0) byId.getOrPut(p.id) { p }
            if (p.identityBackdrop.isNotEmpty()) byBack.getOrPut(p.identityBackdrop) { p }
        }
        for (name in listOf("top10tv", "platforms", "local", "digital")) {
            val a = o.optJSONArray(name) ?: continue
            for (i in 0 until a.length()) try {
                take(Pick.from(a.getJSONObject(i)))
            } catch (e: Exception) {
            }
        }
        for (p in listed) take(p)
        return { s ->
            byId[s.id] ?: byBack[s.backdrop] ?: s.info ?: Pick.from(
                JSONObject().put("title", s.title).put("backdrop", s.backdrop).put("type", "tv").put("id", s.id)
            )
        }
    }

    private val shows = ArrayList<Show>()

    private val tr = Locale("tr", "TR")
    private val day = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val byId = HashMap<Int, Next>()
    private val byBackdrop = HashMap<String, Next>()

    /** Changes whenever new dates are loaded, so cards can redraw. */
    @Volatile var version = 0
        private set

    fun load(o: JSONObject) {
        val a = o.optJSONArray("episodes") ?: return
        val ids = HashMap<Int, Next>()
        val backs = HashMap<String, Next>()
        val list = ArrayList<Show>()
        val image = Regex("^/[A-Za-z0-9_-]+\\.(jpg|jpeg|png)$")
        val lastIds = HashMap<Int, Next>()
        val lastBacks = HashMap<String, Next>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            // Its trailers in LeXia's own player, for a series the list has no page of.
            DailyTrailers.tell("tv", e.optInt("id"), e.optJSONArray("dm"))
            // The latest episode that has aired, for "Yeni bölüm çıktı".
            e.optJSONObject("last")?.let { l ->
                val date = l.optString("date")
                if (day.matches(date)) {
                    val last = Next(date, l.optInt("season"), l.optInt("episode"))
                    e.optInt("id").takeIf { it > 0 }?.let { lastIds[it] = last }
                    e.optString("backdrop").takeIf { it.isNotEmpty() }?.let { lastBacks[it] = last }
                }
            }
            val n = e.optJSONObject("next") ?: continue
            val date = n.optString("date")
            if (!day.matches(date)) continue
            val next = Next(date, n.optInt("season"), n.optInt("episode"), n.optString("kind").takeIf { it == "finale" || it == "premiere" } ?: "")
            val id = e.optInt("id")
            if (id > 0) ids[id] = next
            val back = e.optString("backdrop").takeIf { image.matches(it) } ?: ""
            if (back.isNotEmpty()) backs[back] = next
            val title = e.optString("title")
            val info = try {
                e.optJSONObject("info")?.let { Pick.from(it) }?.takeIf { it.isSeries && it.title.isNotEmpty() }
            } catch (x: Exception) {
                null
            }
            if (title.isNotEmpty()) list.add(Show(id, title, back, next, info))
        }
        synchronized(this) {
            lastById.clear(); lastById.putAll(lastIds)
            lastByBackdrop.clear(); lastByBackdrop.putAll(lastBacks)
            byId.clear(); byId.putAll(ids)
            byBackdrop.clear(); byBackdrop.putAll(backs)
            shows.clear(); shows.addAll(list)
            version++
        }
    }

    private val lastById = HashMap<Int, Next>()
    private val lastByBackdrop = HashMap<String, Next>()
    /** Yerli diziler (YerliTv): dates of Turkish channel series that the daily list may not carry; kept through [load]. */
    private val extraLast = HashMap<Int, Next>()
    private val extraNext = HashMap<Int, Next>()

    fun extra(id: Int, last: Next?, next: Next?) = synchronized(this) {
        if (id <= 0) return@synchronized
        if (last != null) extraLast[id] = last else extraLast.remove(id)
        if (next != null) extraNext[id] = next else extraNext.remove(id)
        version++
    }

    /** Series the owner watched, asked of TMDB by [SeasonWatch]: their last and next episode; kept through [load]. */
    private val ownLast = HashMap<Int, Next>()
    private val ownNext = HashMap<Int, Next>()

    fun own(id: Int, last: Next?, next: Next?) = synchronized(this) {
        if (id <= 0) return@synchronized
        if (last != null) ownLast[id] = last else ownLast.remove(id)
        if (next != null) ownNext[id] = next else ownNext.remove(id)
        version++
    }

    /** The episode of [p] that came out in the last [days] days, or null. */
    fun recent(p: Pick, days: Int = 7): Next? {
        if (!p.isSeries) return null
        val n = synchronized(this) {
            val last = (if (p.id > 0) lastById[p.id] ?: extraLast[p.id] ?: ownLast[p.id] else null) ?: lastByBackdrop[p.identityBackdrop]
            // The list is made in the night and still calls last evening's episode "coming" (TV, 23 Aralık: its
            // trailer was told after it was watched): once its day has passed, it is the last one out.
            val coming = nexts(p)
            val passed = coming.filter { n -> (daysUntil(n.date) ?: 0) < 0 &&
                // Put off since, as another list knows.
                coming.none { it.season == n.season && it.episode == n.episode && (daysUntil(it.date) ?: -1) >= 0 } }.maxByOrNull { it.date }
            if (passed != null && (last == null || passed.date > last.date)) passed else last
        } ?: return null
        val d = daysUntil(n.date) ?: return null
        return if (d in -days..0) n else null
    }

    /** The coming episode of [p], or null if none is announced or it is already out. */
    fun of(p: Pick): Next? {
        if (!p.isSeries) return null
        return synchronized(this) { nexts(p) }.firstOrNull { (daysUntil(it.date) ?: -1) >= 0 }
    }

    /** [p]'s next episode as each list has it, the day's list first. */
    private fun nexts(p: Pick): List<Next> =
        listOfNotNull(if (p.id > 0) byId[p.id] else null, if (p.id > 0) extraNext[p.id] else null, if (p.id > 0) ownNext[p.id] else null)
            .ifEmpty { listOfNotNull(byBackdrop[p.identityBackdrop]) }

    /** Series whose next episode comes within [days] days, soonest first. */
    fun upcoming(days: Int): List<Show> = synchronized(this) {
        shows.filter { s -> daysUntil(s.next.date)?.let { it in 0..days } == true }.sortedBy { it.next.date }
    }

    fun daysUntil(date: String): Int? = try {
        val c = Calendar.getInstance()
        c.time = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!
        val today = Calendar.getInstance()
        for (x in listOf(c, today)) {
            x.set(Calendar.HOUR_OF_DAY, 12); x.set(Calendar.MINUTE, 0); x.set(Calendar.SECOND, 0); x.set(Calendar.MILLISECOND, 0)
        }
        ((c.timeInMillis - today.timeInMillis) / 86400000L).toInt()
    } catch (e: Exception) {
        null
    }

    /** "Yeni bölüm", "Sezon finali" or "Yeni sezon". */
    fun what(n: Next): String = when (n.kind) {
        "finale" -> "Sezon finali"
        "premiere" -> "Yeni sezon"
        else -> "Yeni bölüm"
    }

    /** Short badge for a poster: "Bugün sezon finali", "Yeni bölüm · Cuma", "Yeni sezon · 14 Kas". */
    fun badge(n: Next): String {
        val d = daysUntil(n.date) ?: return ""
        val w = what(n)
        return when {
            d == 0 -> "Bugün " + w.lowercase(tr)
            d == 1 -> "Yarın " + w.lowercase(tr)
            d < 7 -> "$w · " + dayName(n.date, "EEEE")
            else -> "$w · " + dayName(n.date, "d MMM")
        }
    }

    /** Full line for the detail page: "Yeni bölüm: Cuma, 14 Kasım  ·  2. sezon 5. bölüm". */
    fun line(n: Next): String {
        val d = daysUntil(n.date) ?: return ""
        val whenText = when (d) {
            0 -> "bugün"
            1 -> "yarın, " + dayName(n.date, "d MMMM")
            else -> dayName(n.date, "EEEE, d MMMM")
        }
        val which = when {
            n.kind == "premiere" && n.season > 0 -> "  ·  ${n.season}. sezon başlıyor"
            n.season > 0 && n.episode > 0 -> "  ·  ${n.season}. sezon ${n.episode}. bölüm"
            else -> ""
        }
        return "${what(n)}: $whenText$which"
    }

    /** Its day after a name: "bugün", "yarın", "Cuma", "4 Oca"; empty when not known. */
    fun day(n: Next): String {
        val d = daysUntil(n.date) ?: return ""
        return when {
            d < 0 -> ""
            d == 0 -> "bugün"
            d == 1 -> "yarın"
            else -> dayName(n.date, if (d < 7) "EEEE" else "d MMM")
        }
    }

    private fun dayName(date: String, pattern: String): String = try {
        SimpleDateFormat(pattern, tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!)
    } catch (e: Exception) {
        ""
    }
}
