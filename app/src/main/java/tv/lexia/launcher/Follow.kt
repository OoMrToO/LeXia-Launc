package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Oyuncu ve yönetmen takibi: people followed from their page ("Takip et"), kept by their TMDB id
 * (a name alone can be two people). Once a day their new and coming work is asked of TMDB; the home
 * screen's "Takip ettiklerin" row shows it, each with whose it is.
 */
internal object Follow {
    private const val FILE = "follow"
    private const val DAY_MS = 20 * 60 * 60 * 1000L
    /** New: out in the last [BACK_DAYS] days, or coming in the next [AHEAD_DAYS]. */
    private const val BACK_DAYS = 120
    private const val AHEAD_DAYS = 120
    @Volatile private var busy = false

    class Person(val id: Int, val name: String, val directing: Boolean)

    /** A new title and whose it is ("Christopher Nolan"). */
    class Work(val pick: Pick, val by: String, val date: String)

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun people(ctx: Context): List<Person> = try {
        fromJson(JSONArray(store(ctx).getString("people", "[]") ?: "[]"))
    } catch (e: Exception) {
        emptyList()
    }

    fun toJson(list: List<Person>) =
        JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).put("directing", it.directing) })

    fun fromJson(a: JSONArray?): List<Person> = if (a == null) emptyList() else
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { Person(it.optInt("id"), it.optString("name"), it.optBoolean("directing")) }
            .filter { it.id > 0 && it.name.isNotBlank() }

    fun follows(ctx: Context, id: Int) = people(ctx).any { it.id == id }

    /** Follows or stops following; true when now followed. Their works are asked again next time. */
    fun toggle(ctx: Context, person: Person): Boolean {
        val now = people(ctx)
        val on = now.none { it.id == person.id }
        val next = if (on) now + person else now.filter { it.id != person.id }
        save(ctx, next)
        return on
    }

    /** From a backup: the people not followed here yet are followed too. */
    fun add(ctx: Context, more: List<Person>) {
        val now = people(ctx)
        val next = (now + more).distinctBy { it.id }
        if (next.size > now.size) save(ctx, next)
    }

    private fun save(ctx: Context, list: List<Person>) =
        store(ctx).edit().putString("people", toJson(list).toString()).putLong("at", 0L).apply()

    /** The new works kept from the last answer, newest first; only of people still followed. */
    fun works(ctx: Context): List<Work> = try {
        val names = people(ctx).map { it.name }.toSet()
        val a = JSONArray(store(ctx).getString("works", "[]") ?: "[]")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { it.optString("by") in names }
            .mapNotNull { o -> o.optJSONObject("pick")?.let { Work(Pick.from(it), o.optString("by"), o.optString("date")) } }
    } catch (e: Exception) {
        emptyList()
    }

    /** Of a person's credits (with their yyyy-MM-dd dates), the ones between [back] and [ahead]; newest first. */
    internal fun fresh(credits: List<Pair<Pick, String>>, back: String, ahead: String): List<Pair<Pick, String>> =
        credits.filter { (_, d) -> Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d) && d >= back && d <= ahead }
            .sortedByDescending { it.second }

    private fun day(offsetDays: Int): String {
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), java.util.Locale("tr", "TR"))
        c.add(java.util.Calendar.DAY_OF_YEAR, offsetDays)
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }.format(c.time)
    }

    /** Asks TMDB again when the last answer is a day old; [done] runs after (on its thread). */
    fun refresh(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        val list = people(app)
        if (busy || list.isEmpty() || System.currentTimeMillis() - store(app).getLong("at", 0L) < DAY_MS) return
        busy = true
        Thread {
            Perf.belowScreen()
            try {
                val out = JSONArray()
                var asked = 0
                for (p in list) {
                    val o = TmdbDiscover.json("person/${p.id}", mapOf("append_to_response" to "combined_credits")) ?: continue
                    asked++
                    val credits = o.optJSONObject("combined_credits") ?: continue
                    val found = ArrayList<Pair<Pick, String>>()
                    fun take(part: String, keep: (JSONObject) -> Boolean) {
                        val a = credits.optJSONArray(part) ?: return
                        for (i in 0 until a.length()) {
                            val c = a.optJSONObject(i) ?: continue
                            if (!keep(c)) continue
                            val ids = c.optJSONArray("genre_ids")
                            // Talk shows and award nights are not their work.
                            if (ids != null && (0 until ids.length()).any { ids.optInt(it) in setOf(10763, 10767) }) continue
                            val kind = c.optString("media_type")
                            val pick = TmdbDiscover.pickOf(c, kind) ?: continue
                            found.add(pick to c.optString(if (kind == "tv") "first_air_date" else "release_date"))
                        }
                    }
                    if (p.directing) take("crew") { it.optString("job") == "Director" || it.optString("job") == "Creator" }
                    else take("cast") { it.optInt("order", 99) < 8 }
                    for ((pick, d) in fresh(found.distinctBy { it.first.key }, day(-BACK_DAYS), day(AHEAD_DAYS)).take(6)) {
                        out.put(JSONObject().put("pick", pick.toJson()).put("by", p.name).put("date", d))
                    }
                }
                if (asked == 0) return@Thread
                store(app).edit().putString("works", out.toString()).putLong("at", System.currentTimeMillis()).apply()
                done()
            } catch (_: Exception) {
            } finally {
                busy = false
            }
        }.start()
    }
}
