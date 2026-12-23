package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * The home row of a special day: "YILBAŞI FİLMLERİ" (1 Aralık – 1 Ocak), Sevgililer Günü, Cadılar
 * Bayramı. It comes and goes by the date alone. Its films come from TMDB in the background, are kept
 * in a small file and asked for again every three days; the home screen only reads that file, off
 * the main thread.
 */
internal object SpecialDays {
    /** [from]..[to]: month * 100 + day, both included; [from] > [to] goes over New Year. */
    class Day(val id: String, val title: String, val from: Int, val to: Int, val words: List<String>, val genre: String = "", val minScore: Double = 0.0)

    val ALL = listOf(
        Day("newyear", "YILBAŞI FİLMLERİ", 1201, 101, listOf("christmas", "new year's eve")),
        Day("valentine", "SEVGİLİLER GÜNÜ FİLMLERİ", 207, 214, emptyList(), "Romantik", 6.8),
        Day("halloween", "CADILAR BAYRAMI FİLMLERİ", 1024, 1031, listOf("halloween"))
    )

    private const val KEEP_MS = 3L * 24 * 60 * 60 * 1000
    /** TMDB did not answer: asked again after this long, not at every return home. */
    private const val RETRY_MS = 30L * 60 * 1000
    private const val MAX = 24
    /** Fewer films than this make no row. */
    const val MIN = 6

    @Volatile private var triedAt = 0L

    /** The special day of today in Turkey, or null. */
    fun now(at: Long = System.currentTimeMillis()): Day? {
        val c = Calendar.getInstance(TimeZone.getTimeZone("Europe/Istanbul"))
        c.timeInMillis = at
        return on((c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH))
    }

    fun on(monthDay: Int): Day? = ALL.firstOrNull {
        if (it.from <= it.to) monthDay in it.from..it.to else monthDay >= it.from || monthDay <= it.to
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "special.json")

    /** What was kept for [day] (empty: nothing yet). Reads a file: off the main thread. */
    fun kept(ctx: Context, day: Day): List<Pick> = try {
        val o = JSONObject(file(ctx).readText())
        if (o.optString("day") != day.id) emptyList() else Pick.all(o.optJSONArray("films"))
    } catch (_: Exception) {
        emptyList()
    }

    /** Asks TMDB when what is kept is missing or old; the new list, or null when nothing changed. Off the main thread. */
    fun refresh(ctx: Context, day: Day, now: Long = System.currentTimeMillis()): List<Pick>? {
        val f = file(ctx)
        val old = try { JSONObject(f.readText()) } catch (_: Exception) { null }
        if (old?.optString("day") == day.id && now - old.optLong("at") in 0 until KEEP_MS) return null
        if (now - triedAt in 0 until RETRY_MS) return null
        triedAt = now
        val films = fetch(day).take(40)
        if (films.size < MIN) return null
        val text = JSONObject().put("day", day.id).put("at", now)
            .put("films", JSONArray(films.map { it.toJson() })).toString()
        // Written aside first: a TV switched off in the middle leaves the old list whole.
        val tmp = File(ctx.filesDir, "special.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) f.writeText(text)
        return films
    }

    private fun fetch(day: Day): List<Pick> {
        val params = HashMap<String, String>()
        params["sort_by"] = "popularity.desc"
        params["vote_count.gte"] = "400"
        params["primary_release_date.lte"] = TmdbDiscover.today()
        if (day.minScore > 0) params["vote_average.gte"] = day.minScore.toString()
        if (day.words.isNotEmpty()) {
            val ids = day.words.mapNotNull { keyword(it) }
            if (ids.isEmpty()) return emptyList()
            params["with_keywords"] = ids.joinToString("|")
        }
        return (1..3).flatMap { TmdbDiscover.discover("movie", it, params, day.genre) }
            .filter { it.poster.isNotEmpty() }.distinctBy { it.key }
    }

    /** TMDB's own number for a topic, by its exact name. */
    internal fun keyword(name: String): Int? {
        val a = TmdbDiscover.json("search/keyword", mapOf("query" to name))?.optJSONArray("results") ?: return null
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .firstOrNull { it.optString("name").equals(name, ignoreCase = true) }?.optInt("id")?.takeIf { it > 0 }
    }

    /**
     * The row: [films] in the order TMDB calls popular, those that suit the owner ([fit], about 1)
     * a little earlier; without the ones in [skip].
     */
    fun row(films: List<Pick>, skip: Set<String>, fit: (Pick) -> Double): List<Pick> =
        films.filter { it.key !in skip && !Remote.isHidden(it) }.distinctBy { it.key }
            .mapIndexed { i, p -> p to (i + 5) / fit(p).coerceAtLeast(0.1) }
            .sortedBy { it.second }.map { it.first }.take(MAX)
}
