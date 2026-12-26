package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Yerli diziler: the series on Turkey's channels (atv, Kanal D, Show TV, Star TV, NOW, TV8, TRT 1...)
 * that air week by week. From TMDB: Turkish series with an episode in the last or next eight days,
 * then each one's channel, last and next episode. TMDB gives no hour, so only the day is told.
 * Kept on disk for six hours; the dates also go to [Episodes], so the bell and the badges know them.
 */
object YerliTv {
    class Show(val pick: Pick, val channel: String, val last: Episodes.Next?, val next: Episodes.Next?, val firstAir: String) {
        /** The weekday it airs on (Calendar.MONDAY...), from its next episode, else its last one. */
        val weekday: Int? get() = dayOf((next ?: last)?.date)
    }

    /** TMDB network names (lower case, no spaces) to the channel's own name. Platforms are left out. */
    private val CHANNELS = linkedMapOf(
        "atv" to "atv", "kanald" to "Kanal D", "showtv" to "Show TV", "startv" to "Star TV",
        "now" to "NOW", "nowtv" to "NOW", "fox" to "NOW", "foxtv" to "NOW", "tv8" to "TV8",
        "trt1" to "TRT 1", "kanal7" to "Kanal 7", "teve2" to "teve2", "beyaztv" to "Beyaz TV", "tv8.5" to "TV8.5"
    )

    /** Words that find a channel's app on the TV by its name. */
    private val APP_WORDS = mapOf(
        "atv" to listOf("atv"), "Kanal D" to listOf("kanal d"), "Show TV" to listOf("show tv", "showtv"),
        "Star TV" to listOf("star tv", "startv"), "NOW" to listOf("now tv", "nowtv"), "TV8" to listOf("tv8", "tv 8"),
        "TRT 1" to listOf("tabii", "trt"), "Kanal 7" to listOf("kanal 7", "kanal7"), "teve2" to listOf("teve2"), "Beyaz TV" to listOf("beyaz tv")
    )

    /** Each channel's colour, for its badge. */
    fun color(channel: String): Int = android.graphics.Color.parseColor(when (channel) {
        "atv" -> "#E30613"
        "Kanal D" -> "#1B4FB5"
        "Show TV" -> "#F39200"
        "Star TV" -> "#E4007C"
        "NOW" -> "#00A651"
        "TV8" -> "#6D2C91"
        "TRT 1" -> "#0072BC"
        else -> "#5A5F6B"
    })

    private const val FILE = "yerli_tv2.json"
    private const val FRESH_MS = 6 * 3600_000L

    @Volatile var shows: List<Show> = emptyList()
        private set
    @Volatile private var at = 0L

    private val day = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val tr = Locale("tr", "TR")

    fun fresh() = shows.isNotEmpty() && System.currentTimeMillis() - at < FRESH_MS

    /** What is kept on disk (any age), or nothing. */
    fun cached(ctx: Context): List<Show> {
        if (shows.isNotEmpty()) return shows
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return emptyList()
        try {
            val o = JSONObject(f.readText())
            set(parse(o.optJSONArray("shows")), o.optLong("at"))
        } catch (e: Exception) {
        }
        return shows
    }

    /**
     * The same list from today's daily file (`yerli_tv`, made each morning on GitHub with the same
     * questions to TMDB): the tab is never empty when the TV's own asking fails, and it shows at
     * once. Used when nothing of the TV's own is kept, or when the daily one is newer. Off the main thread.
     */
    fun daily(ctx: Context, o: JSONObject) {
        val d = o.optJSONObject("yerli_tv") ?: return
        val made = d.optLong("at")
        val list = parse(d.optJSONArray("shows"))
        if (list.isEmpty()) return
        val own = cached(ctx)
        if (own.isNotEmpty() && made <= at) return
        set(list, made)
    }

    /** Asks TMDB again; null when it could not be reached (what was there stays). */
    fun refresh(ctx: Context): List<Show>? {
        if (BuildConfig.TMDB_API_KEY.isBlank()) return null
        val from = date(-8)
        val to = date(8)
        val ids = LinkedHashMap<Int, Pick>()
        var reached = false
        for (page in 1..3) {
            val o = TmdbDiscover.json("discover/tv", mapOf(
                "with_origin_country" to "TR", "with_original_language" to "tr",
                "air_date.gte" to from, "air_date.lte" to to,
                "sort_by" to "popularity.desc", "page" to page.toString()
            )) ?: break
            reached = true
            val a = o.optJSONArray("results") ?: break
            for (i in 0 until a.length()) {
                val p = a.optJSONObject(i)?.let { TmdbDiscover.pickOf(it, "tv") } ?: continue
                ids.putIfAbsent(p.id, p)
            }
            if (page >= o.optInt("total_pages", 1)) break
        }
        if (!reached) return null
        val pool = Executors.newFixedThreadPool(6)
        val out = java.util.Collections.synchronizedList(ArrayList<Pair<Int, JSONObject>>())
        ids.keys.forEachIndexed { order, id ->
            pool.execute {
                // The series' logo comes with it (Turkish first, else English or without words).
                val d = try { TmdbDiscover.json("tv/$id", mapOf("append_to_response" to "images", "include_image_language" to "tr,en,null")) } catch (e: Exception) { null } ?: return@execute
                val season = (d.optJSONObject("last_episode_to_air") ?: d.optJSONObject("next_episode_to_air"))?.optInt("season_number") ?: 0
                val channel = channelOf(d.optJSONArray("networks")) {
                    if (season <= 0) null else try { TmdbDiscover.json("tv/$id/season/$season")?.optJSONArray("networks") } catch (e: Exception) { null }
                } ?: return@execute
                val pick = ids[id] ?: return@execute
                out.add(order to JSONObject()
                    .put("pick", pick.toJson().put("seasons", TmdbDiscover.seasonsOut(d, date(0))).put("ended", !d.optBoolean("in_production", true))
                        .put("canceled", d.optString("status") == "Canceled")
                        // The channel stands where a platform would: the page's badge and its "open the app" find it.
                        .put("provider", channel)
                        .put("logo", logoOf(d)))
                    .put("channel", channel)
                    .put("first", d.optString("first_air_date"))
                    .put("last", ep(d.optJSONObject("last_episode_to_air")))
                    .put("next", ep(d.optJSONObject("next_episode_to_air"))))
            }
        }
        pool.shutdown()
        pool.awaitTermination(40, TimeUnit.SECONDS)
        val arr = JSONArray()
        synchronized(out) { out.sortedBy { it.first }.forEach { arr.put(it.second) } }
        // The series could not be read this time (no connection, too many asks): the kept list stays.
        if (arr.length() == 0 || arr.length() < shows.size / 2) return null
        val now = System.currentTimeMillis()
        set(parse(arr), now)
        try {
            File(ctx.filesDir, FILE).writeText(JSONObject().put("at", now).put("shows", arr).toString())
        } catch (e: Exception) {
        }
        return shows
    }

    /**
     * From the home screen, a little after it opens: the kept dates go to [Episodes]; when they are
     * old and a followed (Listem) series is among them, TMDB is asked again in the background.
     */
    fun warm(ctx: Context) {
        val app = ctx.applicationContext
        Perf.fetch("yerli") {
            val kept = cached(app)
            if (fresh() || BuildConfig.TMDB_API_KEY.isBlank()) return@fetch
            val listed = Prefs(app).watchlist.filter { it.isSeries }.map { it.id }.toSet()
            if (kept.any { it.pick.id in listed }) refresh(app)
        }
    }

    /** The channel's app on this TV, if one is installed. */
    fun app(ctx: Context, channel: String): AppEntry? {
        val words = APP_WORDS[channel] ?: return null
        return Apps.all(ctx).filter { a -> val l = a.label.lowercase(tr); words.any { l == it || l.startsWith("$it ") || l.contains(it) && it.length > 3 } }
            .sortedWith(compareBy({ if (it.tv) 0 else 1 }, { it.label.length })).firstOrNull()
    }

    /** "Salı akşamı", "Bu akşam", "Yarın akşam". */
    fun dayText(date: String?): String {
        val d = date?.let { Episodes.daysUntil(it) } ?: return ""
        return when (d) {
            0 -> "Bu akşam"
            1 -> "Yarın akşam"
            -1 -> "Dün akşam"
            else -> try {
                val name = SimpleDateFormat("EEEE", tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!)
                "$name akşamı"
            } catch (e: Exception) { "" }
        }
    }

    fun weekdayName(day: Int): String = when (day) {
        Calendar.MONDAY -> "Pazartesi"
        Calendar.TUESDAY -> "Salı"
        Calendar.WEDNESDAY -> "Çarşamba"
        Calendar.THURSDAY -> "Perşembe"
        Calendar.FRIDAY -> "Cuma"
        Calendar.SATURDAY -> "Cumartesi"
        else -> "Pazar"
    }

    // ---------- Inside ----------

    private fun set(list: List<Show>, time: Long) {
        shows = list
        at = time
        for (s in list) Episodes.extra(s.pick.id, s.last, s.next)
    }

    private fun parse(a: JSONArray?): List<Show> {
        val out = ArrayList<Show>()
        for (i in 0 until (a?.length() ?: 0)) {
            val o = a!!.optJSONObject(i) ?: continue
            val pick = try { Pick.from(o.getJSONObject("pick")) } catch (e: Exception) { continue }
            if (!pick.isSeries || pick.id <= 0) continue
            out.add(Show(pick, o.optString("channel"), next(o.optJSONObject("last")), next(o.optJSONObject("next")), o.optString("first")))
        }
        return out
    }

    private fun next(o: JSONObject?): Episodes.Next? {
        val date = o?.optString("date").orEmpty()
        if (!day.matches(date)) return null
        return Episodes.Next(date, o!!.optInt("season"), o.optInt("episode"), o.optString("kind"))
    }

    private fun ep(o: JSONObject?): Any {
        if (o == null) return JSONObject.NULL
        val kind = when {
            o.optString("episode_type") == "finale" -> "finale"
            o.optInt("episode_number") == 1 -> "premiere"
            else -> ""
        }
        return JSONObject().put("date", o.optString("air_date")).put("season", o.optInt("season_number"))
            .put("episode", o.optInt("episode_number")).put("kind", kind)
    }

    /** The best logo of a series: Turkish, then English, then one without words; "" when none. */
    private fun logoOf(d: JSONObject): String {
        val a = d.optJSONObject("images")?.optJSONArray("logos") ?: return ""
        val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("file_path").let { f -> f.startsWith("/") && (f.endsWith(".png") || f.endsWith(".jpg") || f.endsWith(".svg")) } }
        val pick = all.firstOrNull { it.optString("iso_639_1") == "tr" }
            // A Turkish series never gets its English title artwork.
            ?: all.firstOrNull { it.optString("iso_639_1") == "en" && d.optString("original_language") != "tr" }
            ?: all.firstOrNull { it.isNull("iso_639_1") || it.optString("iso_639_1").isEmpty() }
        return pick?.optString("file_path").orEmpty().let { Net.raster(it) }
    }

    /** The Turkish channels among [networks], each once. */
    private fun channelsIn(networks: JSONArray?): List<String> = (0 until (networks?.length() ?: 0)).mapNotNull { networks!!.optJSONObject(it) }
        .filter { n -> n.optString("origin_country").let { it.isEmpty() || it == "TR" } }
        .mapNotNull { CHANNELS[it.optString("name").lowercase(Locale.ROOT).replace(" ", "")] }.distinct()

    /**
     * The channel a series is on. TMDB keeps every one it has been on: the season it is in now ([season], asked only
     * then) says which, else the last one added (26 Aralık: Güldür Güldür Show began on FOX and is on Show TV; LeXia
     * wrote NOW). scripts/pick.py's channel_of.
     */
    internal fun channelOf(networks: JSONArray?, season: () -> JSONArray?): String? {
        val all = channelsIn(networks)
        if (all.size < 2) return all.firstOrNull()
        return channelsIn(season()).filter { it in all }.singleOrNull() ?: all.last()
    }

    private fun date(offset: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun dayOf(date: String?): Int? = try {
        val c = Calendar.getInstance()
        c.time = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date!!)!!
        c.get(Calendar.DAY_OF_WEEK)
    } catch (e: Exception) { null }
}
