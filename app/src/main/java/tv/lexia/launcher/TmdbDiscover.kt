package tv.lexia.launcher

import org.json.JSONObject
import java.net.URLEncoder

/**
 * More films and series than today's list holds: TMDB's discover lists (free, the key the build
 * already has), in Turkish, for Keşfet's rows once their own titles run out. Called off the main thread.
 */
internal object TmdbDiscover {
    private const val API = "https://api.themoviedb.org/3"

    /** TMDB's score of the titles found here, by "movie:123" / "tv:123". */
    val score = java.util.concurrent.ConcurrentHashMap<String, Double>()

    /** TMDB's genre ids by their Turkish names (the names pick.json uses), per "movie" / "tv". */
    private val genres = HashMap<String, Map<String, Int>>()

    private val movieGenreIds = mapOf(
        "Aksiyon" to 28, "Macera" to 12, "Animasyon" to 16, "Komedi" to 35,
        "Suç" to 80, "Belgesel" to 99, "Dram" to 18, "Aile" to 10751,
        "Fantastik" to 14, "Tarih" to 36, "Korku" to 27, "Müzik" to 10402,
        "Gizem" to 9648, "Romantik" to 10749, "Bilim-Kurgu" to 878,
        "Gerilim" to 53, "Savaş" to 10752, "Vahşi Batı" to 37, "TV Filmi" to 10770
    )
    private val tvGenreIds = mapOf(
        "Aksiyon" to 10759, "Macera" to 10759, "Animasyon" to 16, "Komedi" to 35, "Suç" to 80,
        "Belgesel" to 99, "Dram" to 18, "Aile" to 10751, "Çocuk" to 10762,
        "Gizem" to 9648, "Haber" to 10763, "Reality" to 10764, "Bilim-Kurgu" to 10765,
        "Fantastik" to 10765,
        "Pembe Dizi" to 10766, "Talk Şovu" to 10767, "Savaş" to 10768, "Vahşi Batı" to 37
    )

    /**
     * "Yükselişte": titles climbing fast, as "movie:123" / "tv:123": in today's top 15 of TMDB's
     * trending list while far lower (or absent) in this week's. Asked at most every six hours.
     */
    @Volatile var rising: Set<String> = emptySet()
        private set
    @Volatile private var risingAt = 0L
    /** When TMDB last could not be reached for it: not asked again for a quarter hour (offline, six
     *  requests each waiting for their timeout at every return to the home screen). */
    @Volatile private var risingFailedAt = 0L
    private val risingBusy = java.util.concurrent.atomic.AtomicBoolean()

    fun loadRising() {
        val now = System.currentTimeMillis()
        if (BuildConfig.TMDB_API_KEY.isBlank() || now - risingAt < 6 * 3600_000L) return
        if (now - risingFailedAt in 0 until 15 * 60_000L) return
        // The home screen and Keşfet both ask for it: one asks, the other does not ask again meanwhile.
        if (!risingBusy.compareAndSet(false, true)) return
        try { readRising() } finally { risingBusy.set(false) }
    }

    private fun readRising() {
        val out = HashSet<String>()
        var reached = false
        for (kind in listOf("movie", "tv")) {
            fun ids(window: String, pages: Int): List<Int> = (1..pages).flatMap { pg ->
                val a = get("trending/$kind/$window", mapOf("page" to pg.toString()))?.optJSONArray("results") ?: return@flatMap emptyList<Int>()
                reached = true
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optInt("id")?.takeIf { id -> id > 0 } }
            }
            val day = ids("day", 1).take(15)
            val week = ids("week", 2)
            day.forEachIndexed { rank, id ->
                val before = week.indexOf(id)
                if (before < 0 || before - rank >= 8) out.add("$kind:$id")
            }
        }
        if (!reached) {
            risingFailedAt = System.currentTimeMillis()
            return
        }
        rising = out
        risingAt = System.currentTimeMillis()
    }

    /** Any TMDB page in Turkish (null without a key or on failure), for the few callers outside this file. */
    fun json(path: String, params: Map<String, String> = emptyMap()): JSONObject? = get(path, params)

    private fun get(path: String, params: Map<String, String>, lang: String = "tr-TR"): JSONObject? {
        val key = BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return null
        val query = (params + mapOf("api_key" to key, "language" to lang))
            .entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val body = Net.get("$API/$path?$query") ?: return null
        return try { JSONObject(body) } catch (e: Exception) { null }
    }

    private val certs = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val US_AGE = mapOf(
        "G" to "Genel", "PG" to "7+", "PG-13" to "13+", "R" to "18+", "NC-17" to "18+",
        "TV-Y" to "Genel", "TV-G" to "Genel", "TV-Y7" to "7+", "TV-PG" to "7+", "TV-14" to "13+", "TV-MA" to "18+"
    )

    /** Turkish rating text as a short badge ("7+", "13+", "18+", "Genel"); scripts/pick.py's age_band. */
    internal fun ageBand(v: String?): String {
        val t = v.orEmpty().trim().uppercase(java.util.Locale.ROOT)
        if (t.isEmpty()) return ""
        if (t.startsWith("GENEL") || t == "G" || t == "GA") return "Genel"
        val digits = t.filter { it.isDigit() }.toIntOrNull() ?: return ""
        // Turkey's own bands: there is no 12+, 14+ or 15+ here (26 Aralık), another country's is the nearest one.
        return when (digits) {
            in 1..6 -> "6+"
            7 -> "7+"
            in 8..10 -> "10+"
            in 11..14 -> "13+"
            in 15..16 -> "16+"
            in 17..21 -> "18+"
            else -> ""
        }
    }

    /**
     * How many seasons of [o] (a series' TMDB record) there are to watch: TMDB counts an announced one too (26 Aralık:
     * "5 sezon" under FROM with the fifth not begun). scripts/pick.py's seasons_out.
     */
    internal fun seasonsOut(o: JSONObject, today: String): Int {
        val n = o.optInt("number_of_seasons")
        val last = o.optJSONObject("last_episode_to_air")?.optInt("season_number") ?: 0
        if (last > 0) return minOf(n, last).takeIf { it > 0 } ?: n
        return if (o.optString("first_air_date").let { it.length == 10 && it <= today }) n else 0
    }

    /**
     * The age rating of a title, as pick.json has it: Turkey's if TMDB knows it, else the US one
     * mapped to a Turkish band; "" when none. Blocks (asks TMDB once per title).
     */
    /** [cert] if it was already asked for this run; null otherwise. Does not block. */
    fun knownCert(kind: String, id: Int): String? = certs["$kind:$id"]

    fun cert(kind: String, id: Int): String {
        if (id <= 0) return ""
        val k = "$kind:$id"
        certs[k]?.let { return it }
        val a = get(if (kind == "tv") "tv/$id/content_ratings" else "movie/$id/release_dates", emptyMap())?.optJSONArray("results") ?: return ""
        return certOf(kind, a).also { certs[k] = it }
    }

    /** The band in [a]: TMDB's ratings of a series or a film, country by country. */
    private fun certOf(kind: String, a: org.json.JSONArray): String {
        val found = HashMap<String, String>()
        if (kind == "tv") {
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i) ?: continue
                r.optString("rating").takeIf { it.isNotBlank() }?.let { found.putIfAbsent(r.optString("iso_3166_1"), it) }
            }
        } else {
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i) ?: continue
                val dates = r.optJSONArray("release_dates") ?: continue
                for (j in 0 until dates.length()) {
                    dates.optJSONObject(j)?.optString("certification")?.takeIf { it.isNotBlank() }
                        ?.let { found.putIfAbsent(r.optString("iso_3166_1"), it) }
                }
            }
        }
        return ageBand(found["TR"]).ifEmpty { US_AGE[found["US"].orEmpty().uppercase(java.util.Locale.ROOT)].orEmpty() }
    }

    private fun genreIds(kind: String): Map<String, Int> {
        synchronized(genres) { genres[kind]?.let { return it } }
        // Asked outside the lock, and not again for 5 minutes after a failure: every list waited on
        // a failing genre request, one result after another.
        val failedAt = genresFailed[kind] ?: 0L
        if (System.currentTimeMillis() - failedAt < 5 * 60_000L) return emptyMap()
        val list = get("genre/$kind/list", emptyMap())?.optJSONArray("genres")
        val map = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            list!!.optJSONObject(i)?.let { it.optString("name") to it.optInt("id") }
        }.fold(LinkedHashMap<String, Int>()) { acc, (name, id) ->
            // Each of TMDB's names under the LeXia name(s) it stands for, for this kind: the series
            // "Kids" is "Çocuk", never "Aile" (it used to overwrite Aile, so Aile listed children's shows).
            canonicalGenreNames(kind, name).filter { it.isNotEmpty() }.forEach { acc.putIfAbsent(it, id) }
            acc
        }
        val fallback = if (kind == "tv") tvGenreIds else movieGenreIds
        fallback.forEach { (name, id) -> map.putIfAbsent(name, id) }
        if (map.isNotEmpty()) synchronized(genres) { genres[kind] = map } else genresFailed[kind] = System.currentTimeMillis()
        return map
    }

    /** A few dozen genre names in all: each worked out once. */
    private val canonical = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    internal fun canonicalGenreNames(kind: String, name: String): List<String> =
        canonical.getOrPut("$kind|$name") { canonicalGenreNamesNow(kind, name) }

    private fun canonicalGenreNamesNow(kind: String, name: String): List<String> {
        val key = genreKey(name)
        return when (key) {
            "aksiyonmacera", "aksiyonvemacera", "actionadventure" -> listOf("Aksiyon", "Macera")
            "bilimkurgufantazi", "bilimkurguvefantazi", "bilimkurgufantastik",
            "bilimkurguvefantastik", "scififantasy", "sciencefictionfantasy" ->
                listOf("Bilim-Kurgu", "Fantastik")
            "aksiyon", "action" -> listOf("Aksiyon")
            "macera", "adventure" -> listOf("Macera")
            "animasyon", "animation" -> listOf("Animasyon")
            "komedi", "comedy" -> listOf("Komedi")
            "suc", "crime" -> listOf("Suç")
            "belgesel", "documentary" -> listOf("Belgesel")
            "dram", "drama" -> listOf("Dram")
            "aile", "family" -> listOf("Aile")
            "cocuk", "cocuklar", "kids" -> listOf(if (kind == "tv") "Çocuk" else "Aile")
            "fantastik", "fantasy" -> listOf("Fantastik")
            "tarih", "history" -> listOf("Tarih")
            "korku", "horror" -> listOf("Korku")
            "muzik", "music" -> listOf("Müzik")
            "gizem", "mystery" -> listOf("Gizem")
            "romantik", "romance" -> listOf("Romantik")
            "bilimkurgu", "sciencefiction" -> listOf("Bilim-Kurgu")
            "gerilim", "thriller" -> listOf("Gerilim")
            "savas", "war", "savasvepolitika", "savaspolitika", "savaspolitik", "warandpolitics", "warpolitics" -> listOf("Savaş")
            "vahsibati", "western" -> listOf("Vahşi Batı")
            "tvfilmi", "tvfilm", "tvmovie" -> listOf("TV Filmi")
            "reality", "gerceklik" -> listOf("Reality")
            "pembedizi", "soap" -> listOf("Pembe Dizi")
            "talksovu", "talk" -> listOf("Talk Şovu")
            "haber", "news" -> listOf("Haber")
            else -> listOf(name.trim())
        }
    }
    internal fun canonicalGenreName(name: String): String = canonicalGenreNames("", name).first()
    /** "Suç" → "suc", "Savaş & Politika" → "savaspolitika": Turkish letters folded so TMDB's Turkish names match. */
    // Compiled once: it was compiled again for every genre of every film read (TV, 15 Aralık: the film
    // list read at start froze LeXia for seconds, "Sayfa yanıt vermedi").
    private val notLetter = Regex("[^\\p{L}\\p{N}]+")
    private val trLocale = java.util.Locale("tr", "TR")

    private fun genreKey(name: String): String = name.lowercase(trLocale)
        .replace('ç', 'c').replace('ş', 's').replace('ğ', 'g').replace('ı', 'i').replace('ö', 'o').replace('ü', 'u')
        .replace(notLetter, "")

    private fun genreIdsFor(kind: String, names: String): List<Int> {
        val map = genreIds(kind)
        val wanted = names.split(',').flatMap { canonicalGenreNames(kind, it.trim()) }
            .map(::genreKey).filter { it.isNotEmpty() }
        return wanted.mapNotNull { wantedKey ->
            map.entries.firstOrNull { (name, _) -> genreKey(name) == wantedKey }?.value
        }.distinct()
    }
    private val genresFailed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Page [page] of what came out on streaming in Turkey in the last week: films released
     * digitally (release type 4) there, series that aired an episode on a subscription platform
     * there. Most watched first; empty when TMDB cannot be reached.
     */
    fun digitalWeek(kind: String, page: Int): List<Pick> {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        day.timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        val now = java.util.Date()
        val weekAgo = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul")).apply {
            time = now
            add(java.util.Calendar.DAY_OF_YEAR, -6)
        }.time
        val params = hashMapOf(
            "page" to page.toString(), "sort_by" to "popularity.desc", "include_adult" to "false",
        )
        if (kind == "tv") {
            params["watch_region"] = "TR"
            params["air_date.gte"] = day.format(weekAgo)
            params["air_date.lte"] = day.format(now)
            params["with_watch_monetization_types"] = "flatrate"
        } else {
            params["region"] = "TR"
            params["with_release_type"] = "4"
            params["release_date.gte"] = day.format(weekAgo)
            params["release_date.lte"] = day.format(now)
        }
        val results = get("discover/$kind", params)?.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val p = results.optJSONObject(i)?.takeIf { looksReal(it) }?.let { pickOf(it, kind) } ?: return@mapNotNull null
            if (kind == "tv") {
                val exact = platformEpisodeDate(p.id, day.format(weekAgo), day.format(now))
                // Beside the day the series began, never in its place.
                if (exact.isEmpty()) null else Pick.from(p.toJson().put("digital", exact))
            } else {
                // Real films only: TMDB also lists home-made shorts with no votes (TV, 16 Aralık:
                // "Yol", "Soğuk Cüzdan" in "Dijitalde yeni ve yakında"), as pick.py's real_film.
                val o = results.optJSONObject(i)
                if ((o?.optInt("vote_count") ?: 0) < 5) return@mapNotNull null
                val dates = releaseDates(p.id)
                val exact = turkeyDay(dates, 4..4)
                if (exact !in day.format(weekAgo)..day.format(now)) null else try {
                    Pick.from(p.toJson().put("digital", exact).put("year", firstYear(p.year, dates)))
                } catch (_: Exception) { p }
            }
        }.sortedByDescending { it.digital }
    }

    /**
     * Page [page] (1-based) of well-liked [kind] ("movie" or "tv") titles; in [genre] (its Turkish
     * name) when given, from [minScore] up, newest first when [newest]. Titles without a poster
     * are left out. Empty when TMDB cannot be reached.
     */
    fun page(kind: String, page: Int, genre: String = "", minScore: Double = 0.0, newest: Boolean = false, country: String = ""): List<Pick> {
        val params = HashMap<String, String>()
        params["page"] = page.toString()
        params["sort_by"] = if (newest) (if (kind == "tv") "first_air_date.desc" else "primary_release_date.desc") else "popularity.desc"
        // Turkey's day for what is new; an old film's would be the day it came back (Top Gun, "2026").
        if (kind == "movie" && newest) params["region"] = "TR"
        // Films of one country (Turkey's own) have fewer votes on TMDB: a lower bar keeps the new ones.
        params["vote_count.gte"] = when {
            country.isNotEmpty() -> if (newest) "5" else "30"
            newest -> "40"
            else -> "300"
        }
        if (country.isNotEmpty()) params["with_origin_country"] = country
        params["include_adult"] = "false"
        if (minScore > 0) params["vote_average.gte"] = minScore.toString()
        if (newest) {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            day.timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
            params[if (kind == "tv") "first_air_date.lte" else "primary_release_date.lte"] = day.format(java.util.Date())
        }
        val names = genreIds(kind)
        if (genre.isNotEmpty()) {
            val ids = genreIdsFor(kind, genre)
            if (ids.isEmpty()) return emptyList()
            params["with_genres"] = ids.joinToString(",")
        }
        val results = get("discover/$kind", params)?.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i -> results.optJSONObject(i)?.takeIf { looksReal(it) }?.let { pickOf(it, kind) } }
    }

    /** Cached country metadata from TMDB detail endpoints. */
    private val countryCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    fun countries(kind: String, id: Int): List<String> {
        if (id <= 0) return emptyList()
        val key = (if (kind == "tv") "tv" else "movie") + ":" + id
        countryCache[key]?.let { return it }
        val endpoint = (if (kind == "tv") "tv" else "movie") + "/" + id
        val detail = get(endpoint, emptyMap()) ?: return emptyList()
        val arr = detail.optJSONArray("production_countries")
        val production = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it)?.optString("iso_3166_1")?.takeIf { it.isNotBlank() } }
        val origin = detail.optJSONArray("origin_country")
        val values = (production + (0 until (origin?.length() ?: 0)).mapNotNull { origin?.optString(it)?.takeIf { it.isNotBlank() } }).map { it.uppercase(java.util.Locale.US) }.distinct()
        detail.optString("original_language").takeIf { it.isNotBlank() }?.let { langCache[key] = it }
        countryCache[key] = values
        return values
    }

    /** Original language codes ("ko", "tr") filled with [countries]; per title. */
    private val langCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The title's original language, once [countries] has read its page; null before. */
    fun language(kind: String, id: Int): String? = langCache[(if (kind == "tv") "tv" else "movie") + ":" + id]

    /** Whether [countries] has read the title's page. */
    fun knowsCountries(kind: String, id: Int) = countryCache.containsKey((if (kind == "tv") "tv" else "movie") + ":" + id)

    fun hasCountry(kind: String, id: Int, code: String): Boolean {
        val key = (if (kind == "tv") "tv" else "movie") + ":" + id
        return code in (countryCache[key] ?: emptyList())
    }

    /** A title's crew by job in Turkish ("Senaryo" to names) and, for a film, its series ("Yüzüklerin Efendisi") with every film in it. */
    class Extras(val crew: List<Pair<String, String>>, val collection: String, val parts: List<Pick>)

    /** Who wrote, shot, scored and produced it; and the film series it belongs to, in order. Null without an answer. */
    fun extras(kind: String, id: Int): Extras? {
        if (id <= 0) return null
        val k = if (kind == "tv") "tv" else "movie"
        val o = get("$k/$id", mapOf("append_to_response" to "credits")) ?: return null
        val crew = o.optJSONObject("credits")?.optJSONArray("crew")
        val out = crewOf((0 until (crew?.length() ?: 0)).mapNotNull { crew!!.optJSONObject(it) })
        val set = o.optJSONObject("belongs_to_collection")
        var name = ""
        var parts = emptyList<Pick>()
        if (k == "movie" && set != null && set.optInt("id") > 0) {
            val c = get("collection/${set.optInt("id")}", emptyMap())
            val a = c?.optJSONArray("parts")
            parts = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
                .sortedBy { it.optString("release_date").ifBlank { "9999" } }
                .mapNotNull { pickOf(it, "movie") }
            name = c?.optString("name").orEmpty().ifBlank { set.optString("name") }
        }
        return Extras(out, name, if (parts.size >= 2) parts else emptyList())
    }

    /** Who did what among [people], TMDB's crew of a film: "Senaryo" and the names. */
    internal fun crewOf(people: List<JSONObject>): List<Pair<String, String>> {
        fun names(vararg jobs: String) = people.filter { it.optString("job") in jobs }.map { it.optString("name") }
            .filter { it.isNotBlank() }.distinct().take(3).joinToString(", ")
        return listOf(
            "Senaryo" to names("Screenplay", "Writer", "Story", "Teleplay"),
            // Whose book it is, not the book (26 Aralık: "Uyarlandığı eser: Frank Herbert").
            "Eserin yazarı" to names("Novel", "Author", "Characters", "Comic Book"),
            "Görüntü yönetmeni" to names("Director of Photography"),
            "Müzik" to names("Original Music Composer", "Music"),
            "Kurgu" to names("Editor"),
            "Yapımcı" to names("Producer")
        ).filter { it.second.isNotEmpty() }
    }

    /** A TMDB result (discover, a person's credits) as a page LeXia can open; null without a poster. */
    fun pickOf(o: org.json.JSONObject, kindOf: String): Pick? {
        val kind = if (kindOf == "tv") "tv" else "movie"
        val poster = o.optString("poster_path").takeIf { it.startsWith("/") } ?: return null
        val title = o.optString(if (kind == "tv") "name" else "title").ifBlank { return null }
        val date = o.optString(if (kind == "tv") "first_air_date" else "release_date")
            .takeIf { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) }.orEmpty()
        val ids = o.optJSONArray("genre_ids")
        val byId = genreIds(kind).entries.groupBy({ it.value }, { it.key })
        val detailGenres = o.optJSONArray("genres")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.optString("name").orEmpty()
                    .takeIf { it.isNotBlank() }
            }
        }?.flatMap { canonicalGenreNames(kind, it) }.orEmpty()
        val genres = detailGenres.ifEmpty {
            (0 until (ids?.length() ?: 0)).flatMap { byId[ids!!.optInt(it)].orEmpty() }
        }.distinct()
        val tmdbId = o.optInt("id")
        val tmdbScore = Math.round(o.optDouble("vote_average", 0.0) * 10) / 10.0
        score["$kind:$tmdbId"] = tmdbScore
        val ai = Smart.get(kind, tmdbId)
        val original = o.optString(if (kind == "tv") "original_name" else "original_title")
        return Pick(
            title = if (ai != null && ai.title.isNotBlank() && title == original) ai.title else title,
            meta = "",
            overview = StoryWords.clean(o.optString("overview")).ifBlank { ai?.overview.orEmpty() },
            backdrop = o.optString("backdrop_path").takeIf { it.startsWith("/") } ?: poster,
            reason = "",
            trailer = "",
            logo = "",
            // TMDB's own score, not IMDb's: kept apart ([score]) so no page calls it IMDb.
            imdb = 0.0,
            year = date.take(4),
            genres = genres,
            runtime = 0,
            poster = poster,
            kind = kind,
            release = date,
            id = tmdbId,
            tmdb = tmdbScore,
            countries = (0 until (o.optJSONArray("production_countries")?.length() ?: 0)).mapNotNull { o.optJSONArray("production_countries")?.optJSONObject(it)?.optString("iso_3166_1")?.takeIf { it.isNotBlank() } } +
                (0 until (o.optJSONArray("origin_country")?.length() ?: 0)).mapNotNull { o.optJSONArray("origin_country")?.optString(it)?.takeIf { it.isNotBlank() } }
        )
    }

    /** Any discover list: [params] are TMDB's own (with_genres by Turkish name via [genre]). */
    /**
     * A real release rather than a home upload: it has its own wide picture and a summary (TV,
     * 16 Aralık: amateur shorts in Keşfet's rows, cut from a phone video, no summary).
     */
    internal fun looksReal(o: org.json.JSONObject): Boolean =
        o.optString("backdrop_path").startsWith("/") && o.optString("overview").isNotBlank()

    fun discover(kind: String, page: Int, params: Map<String, String>, genre: String = "", real: Boolean = true): List<Pick> {
        val all = HashMap(params)
        all["page"] = page.toString()
        all["include_adult"] = "false"
        if (genre.isNotEmpty()) {
            val ids = genreIdsFor(kind, genre)
            if (ids.isEmpty()) return emptyList()
            all["with_genres"] = ids.joinToString(",")
        }
        val results = get("discover/$kind", all)?.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            results.optJSONObject(i)?.takeIf { !real || looksReal(it) }?.let { pickOf(it, kind) }
        }
    }

    internal fun today() =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }.format(java.util.Date())

    /** Every country's release days of a film ("release_dates"); empty when TMDB does not answer. */
    private fun releaseDates(id: Int): org.json.JSONArray =
        (if (id <= 0) null else get("movie/$id/release_dates", emptyMap())?.optJSONArray("results")) ?: org.json.JSONArray()

    /** (country, TMDB's type, day) of each release in [rows]. */
    private fun releases(rows: org.json.JSONArray): List<Triple<String, Int, String>> = (0 until rows.length()).flatMap { i ->
        val row = rows.optJSONObject(i) ?: return@flatMap emptyList()
        val days = row.optJSONArray("release_dates") ?: return@flatMap emptyList()
        (0 until days.length()).mapNotNull { j -> days.optJSONObject(j)?.let { Triple(row.optString("iso_3166_1"), it.optInt("type"), it.optString("release_date").take(10)) } }
    }.filter { it.third.matches(dayText) }

    private val dayText = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /** Turkey's first release of these [types] in [rows], from [notBefore] on; empty when there is none. */
    private fun turkeyDay(rows: org.json.JSONArray, types: IntRange, notBefore: String = ""): String =
        releases(rows).filter { (land, type, day) -> land == "TR" && type in types && day >= notBefore }.minOfOrNull { it.third }.orEmpty()

    /** The year a film first came out anywhere (a premiere evening, type 1, is not that): [year] may be the one it came to Turkey again. */
    internal fun firstYear(year: String, rows: org.json.JSONArray): String =
        (releases(rows).filter { it.second != 1 }.map { it.third.take(4) } + year).filter { it.isNotEmpty() }.minOrNull().orEmpty()

    /** The day of the series' latest episode when it is in [from]..[through] and on a platform in Turkey; else empty. */
    private fun platformEpisodeDate(id: Int, from: String, through: String): String {
        if (id <= 0) return ""
        val detail = get("tv/$id", emptyMap()) ?: return ""
        val day = detail.optJSONObject("last_episode_to_air")?.optString("air_date").orEmpty()
        if (!day.matches(dayText) || day !in from..through) return ""
        return if (seasonOnPlatform(detail) { n -> get("tv/$id/season/$n/watch/providers", emptyMap()) }) day else ""
    }

    /**
     * Whether the season now airing is on a platform in Turkey: the series is a platform's own, or TMDB says so of
     * the very season ([ask]). Having the old ones is not that (The Rookie: ABC's, Netflix has the early seasons).
     */
    internal fun seasonOnPlatform(detail: JSONObject, ask: (Int) -> JSONObject?): Boolean {
        if (PlatformCatalog.home(detail.optJSONArray("networks")).isNotEmpty()) return true
        val season = detail.optJSONObject("last_episode_to_air")?.optInt("season_number") ?: 0
        if (season <= 0) return false
        val there = ask(season)?.optJSONObject("results")?.optJSONObject("TR")?.optJSONArray("flatrate") ?: return false
        return (0 until there.length()).any { PlatformCatalog.valid(there.optJSONObject(it)?.optString("provider_name").orEmpty()) }
    }

    private val platformIds = java.util.concurrent.ConcurrentHashMap<String, Map<String, List<Int>>>()

    /** Platform name (as LeXia shows it) to TMDB's ids for it in Turkey; empty when TMDB cannot be reached. */
    fun platformIds(kind: String): Map<String, List<Int>> {
        platformIds[kind]?.let { return it }
        val a = get("watch/providers/$kind", mapOf("watch_region" to "TR"))?.optJSONArray("results") ?: return emptyMap()
        val out = HashMap<String, MutableList<Int>>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val raw = o.optString("provider_name").trim()
            val id = o.optInt("provider_id")
            val name = PlatformCatalog.canonical(raw) ?: continue
            if (id <= 0) continue
            out.getOrPut(name.lowercase(java.util.Locale.ROOT)) { ArrayList() }.add(id)
        }
        return out.also { platformIds[kind] = it }
    }

    /**
     * Keşfet's filters asked of TMDB too (not only its own list): page [page] of [kind] from year
     * [from] to [to] (0: any), in all of [genre] (Turkish names, "a,b"), on [platform] in Turkey,
     * TMDB score [minScore] up, [minMinutes]..[maxMinutes] long (0: any), newest first when [newest].
     * Empty when a genre or platform is not known to TMDB, or TMDB cannot be reached.
     */
    fun filtered(
        kind: String, page: Int, from: Int, to: Int, genre: String = "", platform: String = "",
        minScore: Double = 0.0, minMinutes: Int = 0, maxMinutes: Int = 0, newest: Boolean = true,
        country: String = "", language: String = ""
    ): List<Pick> {
        val date = if (kind == "tv") "first_air_date" else "primary_release_date"
        val params = HashMap<String, String>()
        params["sort_by"] = if (newest) "$date.desc" else "popularity.desc"
        // Not out yet ones stay out; a few votes keep the unknown ones out.
        params["$date.lte"] = today()
        // A platform's own catalogue needs no vote bar: a new film there (a Turkish one, few votes yet) is shown.
        params["vote_count.gte"] = if (minScore > 0) "50" else if (platform.isNotEmpty()) "0" else "10"
        if (from > 0) params["$date.gte"] = "$from-01-01"
        if (to > 0) params["$date.lte"] = minOf(today(), "$to-12-31")
        if (minScore > 0) params["vote_average.gte"] = minScore.toString()
        if (minMinutes > 0) params["with_runtime.gte"] = minMinutes.toString()
        if (maxMinutes > 0) params["with_runtime.lte"] = maxMinutes.toString()
        if (country.isNotEmpty()) params["with_origin_country"] = country
        if (language.isNotEmpty()) params["with_original_language"] = language
        if (platform.isNotEmpty()) {
            val ids = platformIds(kind)[platform.lowercase(java.util.Locale.ROOT)] ?: return emptyList()
            params["watch_region"] = "TR"
            params["with_watch_providers"] = ids.joinToString("|")
        }
        return discover(kind, page, params, genre)
    }

    /** Upcoming Turkish cinema releases (films) or series premieres, nearest date first. */
    fun upcoming(kind: String, page: Int): List<Pick> {
        val today = today()
        val end = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }.format(java.util.Date(System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000))
        val date = if (kind == "tv") "first_air_date" else "release_date"
        val params = hashMapOf(
            "$date.gte" to today,
            "$date.lte" to end,
            // The most awaited first (then put in date order below): by date, the first pages were
            // tiny films nobody waits for.
            "sort_by" to "popularity.desc"
        )
        if (kind == "movie") {
            params["region"] = "TR"
            params["with_release_type"] = "2|3"
        }
        val candidates = discover(kind, page, params)
        if (kind == "tv") return candidates.sortedBy { it.release }
        return candidates.mapNotNull { p ->
            val dates = releaseDates(p.id)
            turkeyDay(dates, 2..3, today).takeIf { it.isNotEmpty() }?.let { date ->
                Pick.from(p.toJson().put("release", date).put("year", firstYear(p.year, dates)))
            }
        }.sortedBy { it.release }
    }

    /** Series premiering this month on subscription platforms available in Turkey. */
    fun platformWindow(kind: String, page: Int, from: String, through: String): List<Pick> {
        val providers = platformIds(kind).values.flatten().distinct()
        if (providers.isEmpty()) return emptyList()
        val date = if (kind == "tv") "first_air_date" else "primary_release_date"
        return discover(kind, page, mapOf(
            "$date.gte" to from,
            "$date.lte" to through,
            "sort_by" to "popularity.desc",
            "watch_region" to "TR",
            "with_watch_providers" to providers.joinToString("|"),
            "with_watch_monetization_types" to "flatrate",
            "vote_count.gte" to "0"
        )).sortedBy { it.release }
    }

    /** TMDB's "if you liked this" for a title. */
    fun similar(p: Pick, page: Int = 1): List<Pick> {
        if (p.id <= 0) return emptyList()
        val kind = if (p.isSeries) "tv" else "movie"
        return similarOf(get("$kind/${p.id}/recommendations", mapOf("page" to page.toString())), kind)
    }

    private fun similarOf(o: JSONObject?, kind: String): List<Pick> {
        val results = o?.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i -> results.optJSONObject(i)?.takeIf { looksReal(it) }?.let { pickOf(it, kind) } }
    }

    /** What TMDB calls a story from real events, or from a book; pick.py's BASED has the same words. */
    private val TRUE_STORY = setOf("based on true story", "based on true events", "based on memoir or autobiography")
    private val FROM_BOOK = setOf("based on novel or book", "based on young adult novel", "based on children's book")

    /** Into [out]: where the story of [o] (a TMDB record with its keywords) comes from, and whether it was cancelled. */
    private fun putOrigins(p: Pick, o: JSONObject, out: JSONObject) {
        if (p.isSeries && o.optString("status") == "Canceled") out.put("ended", true).put("canceled", true)
        if (p.based != null) return
        // Films keep them under "keywords", series under "results". No list at all: not known.
        val list = o.optJSONObject("keywords")?.let { it.optJSONArray("keywords") ?: it.optJSONArray("results") } ?: return
        val names = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("name")?.trim()?.lowercase(java.util.Locale.ROOT) }
        out.put("based", org.json.JSONArray(listOfNotNull(
            "true".takeIf { names.any { it in TRUE_STORY } },
            "book".takeIf { names.any { it in FROM_BOOK } }
        )))
    }

    /** [p] with only that ([putOrigins]): one small answer, for a title that has everything else. */
    fun origins(p: Pick): Pick? {
        if (p.id <= 0) return null
        val o = get("${if (p.isSeries) "tv" else "movie"}/${p.id}", mapOf("append_to_response" to "keywords")) ?: return null
        val out = p.toJson()
        putOrigins(p, o, out)
        return try { Pick.from(out) } catch (e: Exception) { null }
    }

    @Volatile private var trueStoryId = 0

    /** Which Turkish series [yerli] gives: on the platforms, the best liked, the finished ones, the old ones everybody knows. */
    enum class Yerli { PLATFORM, LOVED, ENDED, CLASSIC }

    /** Turkish series that need not be on a channel this week (31 Aralık: "Yerli Diziler" had only those). */
    fun yerli(what: Yerli, page: Int): List<Pick> {
        val params = yerliParams(what)
        if (what == Yerli.PLATFORM) {
            val ids = platformIds("tv").values.flatten().distinct()
            if (ids.isEmpty()) return emptyList()
            params["watch_region"] = "TR"
            params["with_watch_providers"] = ids.joinToString("|")
        }
        return discover("tv", page, params)
    }

    internal fun yerliParams(what: Yerli): HashMap<String, String> = hashMapOf(
        "with_origin_country" to "TR",
        "with_original_language" to "tr",
        "first_air_date.lte" to today(),
        "sort_by" to "popularity.desc",
        // News, reality and talk shows are no series.
        "without_genres" to "10763,10764,10767"
    ).also { p ->
        when (what) {
            // The newest first; a new one has few votes yet.
            Yerli.PLATFORM -> { p["sort_by"] = "first_air_date.desc"; p["vote_count.gte"] = "3" }
            Yerli.LOVED -> { p["vote_average.gte"] = "7.5"; p["vote_count.gte"] = "30" }
            // (3: TMDB's "Ended"; a cancelled one is not among them.)
            Yerli.ENDED -> { p["with_status"] = "3"; p["vote_count.gte"] = "15" }
            Yerli.CLASSIC -> { p["first_air_date.lte"] = "2012-12-31"; p["vote_count.gte"] = "10" }
        }
    }

    /** Films or series told from real events, the popular ones first (Keşfet's "Gerçek hikâyeler"). */
    fun trueStories(kind: String, page: Int): List<Pick> {
        if (trueStoryId <= 0) trueStoryId = SpecialDays.keyword("based on true story") ?: return emptyList()
        return discover(kind, page, mapOf(
            "sort_by" to "popularity.desc",
            "vote_count.gte" to if (kind == "tv") "80" else "400",
            "with_keywords" to "$trueStoryId",
            (if (kind == "tv") "first_air_date.lte" else "primary_release_date.lte") to today()
        ))
    }

    /** A scene in the film's credits, from TMDB's keywords: 1 = during them, 2 = after them, 3 = both. */
    fun creditsScene(p: Pick): Int {
        if (p.id <= 0 || p.isSeries) return 0
        val list = get("movie/${p.id}/keywords", emptyMap())?.optJSONArray("keywords") ?: return 0
        var scene = 0
        for (i in 0 until list.length()) {
            when (list.optJSONObject(i)?.optString("name")) {
                "duringcreditsstinger" -> scene = scene or 1
                "aftercreditsstinger" -> scene = scene or 2
            }
        }
        return scene
    }

    /** A search over every film, series and person TMDB knows; persons come as names. */
    class Found(val pick: Pick?, val person: String = "", val directing: Boolean = false, val known: String = "", val photo: String = "")

    /** Throws when TMDB could not be reached, so "no results" and "no connection" read differently. */
    fun search(query: String, fit: ((Pick) -> Double)? = null): List<Found> {
        val answer = searchAnswer(query) ?: throw java.io.IOException("TMDB cevap vermedi")
        val results = answer.optJSONArray("results") ?: return emptyList()
        // TMDB's own order puts odd titles first for a half-typed word (TV photo, 25 Kasım: a 1992
        // cartoon before the Batman films): the title that matches best and is most watched comes first.
        val order = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .sortedByDescending { searchRank(query, it) }
        val found = order.map { o -> o to found(o) }
        if (fit == null) return found.mapNotNull { it.second }
        // The owner's taste moves titles only within the same kind of match (a whole title stays
        // above a half word): about one point either way next to ten for each match step.
        return found.filter { it.second != null }
            .sortedByDescending { (o, f) -> searchRank(query, o) + (f!!.pick?.let { kotlin.math.ln(fit(it)) * 2.0 } ?: 0.0) }
            .map { it.second!! }
    }

    private fun found(o: JSONObject): Found? = run {
            when (o.optString("media_type")) {
                "movie" -> pickOf(o, "movie")?.let { Found(it) }
                "tv" -> pickOf(o, "tv")?.let { Found(it) }
                "person" -> o.optString("name").takeIf { it.isNotBlank() }?.let {
                    val known = o.optJSONArray("known_for")
                    val titles = (0 until minOf(2, known?.length() ?: 0)).mapNotNull { j ->
                        known!!.optJSONObject(j)?.let { k -> k.optString("title").ifBlank { k.optString("name") } }
                    }
                    Found(
                        null, it, o.optString("known_for_department") == "Directing", titles.joinToString(", "),
                        o.optString("profile_path").takeIf { p -> p.startsWith("/") }.orEmpty()
                    )
                }
                else -> null
            }
        }

    /**
     * TMDB's answers to the last searches, for ten minutes: typing on, then deleting back to a word
     * already asked ("inter" → "interst" → "inter"), or "Tekrar dene", answers at once, offline too.
     */
    private val searches = object : LinkedHashMap<String, Pair<Long, JSONObject>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, JSONObject>>?) = size > 24
    }
    private const val SEARCH_KEEP_MS = 10 * 60 * 1000L

    private fun searchAnswer(query: String): JSONObject? {
        val key = query.trim().lowercase(java.util.Locale("tr", "TR"))
        val now = System.currentTimeMillis()
        synchronized(searches) { searches[key] }?.let { (at, o) -> if (now - at < SEARCH_KEEP_MS) return o }
        val o = get("search/multi", mapOf("query" to query, "include_adult" to "false")) ?: return null
        synchronized(searches) { searches[key] = now to o }
        return o
    }

    /**
     * How well a search answer fits [query]: matching title first, then how much it is watched.
     * Names are compared without letter marks, case or punctuation ("yuzuklerin" is "Yüzüklerin",
     * "spiderman" and "spider man" are "Spider-Man"); a name off by a typo still counts a little.
     */
    internal fun searchRank(query: String, o: JSONObject): Double {
        val tr = java.util.Locale("tr", "TR")
        // A name in another alphabet ("Шерлок") has no Latin letters left: compared as written.
        fun plain(s: String) = Typo.norm(s).ifEmpty { s.trim().lowercase(tr) }
        val q = plain(query)
        val qc = q.replace(" ", "")
        val names = listOf("title", "name", "original_title", "original_name").map { plain(o.optString(it)) }.filter { it.isNotBlank() }
        val match = when {
            q.isEmpty() -> 0.0
            names.any { it == q || it.replace(" ", "") == qc } -> 3.0
            names.any { it.startsWith(q) || it.replace(" ", "").startsWith(qc) } -> 2.0
            names.any { n -> n.split(' ').any { w -> w.startsWith(q) } } -> 1.0
            names.any { Typo.distance(q, it) != null } -> 0.5
            else -> 0.0
        }
        val votes = o.optInt("vote_count").coerceAtLeast(0)
        val popularity = o.optDouble("popularity", 0.0).takeUnless { it.isNaN() } ?: 0.0
        // Films and series: watched-ness from votes and popularity; persons by popularity alone.
        val weight = kotlin.math.ln(1.0 + votes) + kotlin.math.ln(1.0 + popularity)
        return match * 10.0 + weight
    }

    /**
     * What a title found on TMDB (Keşfet's "Daha fazla", a person's films) lacks next to today's
     * list: its trailers, title logo, length, cast, director and IMDb id, from its full TMDB page.
     * Null when TMDB cannot be reached or the title has no id.
     */
    /**
     * A title the owner opened that Gemini was not asked about (Smart): asked once, with TMDB's
     * English summary and slogan where the Turkish ones are missing. Blocking; the page's own call only.
     */
    fun learn(p: Pick): Pick {
        if (!Smart.enabled || p.id <= 0 || Smart.get(p) != null) return p
        val kind = if (p.isSeries) "tv" else "movie"
        val en = if (p.overview.isBlank() || p.tagline.isBlank()) get("$kind/${p.id}", emptyMap(), "en-US") else null
        Smart.learn(p, en?.optString("overview").orEmpty(), en?.optString("tagline").orEmpty()) ?: return p
        return try { Pick.from(p.toJson()) } catch (e: Exception) { p }
    }

    /** What [p] is called in English; null when nobody answers. Slow. */
    fun englishName(p: Pick): String? =
        if (p.id <= 0) null else get("${if (p.isSeries) "tv" else "movie"}/${p.id}", emptyMap(), "en-US")?.optString(if (p.isSeries) "name" else "title")

    /** The marks of titles kept from before, looked over once ([Logos.putRight]). Slow. */
    internal fun putLogosRight(prefs: Prefs, titles: List<Pick>, going: () -> Boolean) = Logos.putRight(prefs, titles, going = going, ask = ::get)

    /** Only the Turkish name of a title. Slow. */
    fun name(kind: String, id: Int): String? =
        get("$kind/$id", emptyMap())?.let { o -> o.optString(if (kind == "tv") "name" else "title").takeIf { it.isNotBlank() } }

    fun complete(p: Pick): Pick? {
        if (p.id <= 0) return null
        val kind = if (p.isSeries) "tv" else "movie"
        val o = get("$kind/${p.id}", mapOf(
            "append_to_response" to "videos,images,external_ids,credits,keywords,recommendations," + if (kind == "tv") "content_ratings" else "release_dates",
            // Not only Turkish and English: a new Korean or Spanish film often has only its own (17 Aralık).
            "include_video_language" to "tr,en,null,ko,es,ja,fr,de,it,hi,pt,zh,da,sv,no,pl",
            "include_image_language" to "tr,en,null"
        )) ?: return null
        return filled(p, o)
    }

    /** [p] with what it lacks taken from [o], its TMDB record with everything [complete] asks for. */
    internal fun filled(p: Pick, o: JSONObject): Pick? {
        val kind = if (p.isSeries) "tv" else "movie"
        val out = p.toJson()
        // Trailers on YouTube: Turkish first, then the original; trailers before teasers.
        if (p.trailer.isEmpty()) {
            val list = TmdbTrailers.of(
                o.optJSONObject("videos")?.optJSONArray("results"), o.optString("original_language"),
                listOf(p.title, p.originalTitle, o.optString("title"), o.optString("name"), o.optString("original_title"), o.optString("original_name"))
            )
            if (list.isNotEmpty()) {
                out.put("trailer", list[0].key)
                out.put("trailers", org.json.JSONArray(list.map { org.json.JSONObject().put("k", it.key).put("n", it.label) }))
            }
        }
        if (p.logo.isEmpty()) {
            // Turkish first, never a name the viewer does not see on the card: the daily list's own rule.
            Logos.find(kind, p.id, p.title, o, ::get).takeIf { it.isNotEmpty() }?.let { out.put("logo", Net.raster(it)) }
        }
        if (p.runtime <= 0) {
            val minutes = if (kind == "tv") episodeMinutes(o) else o.optInt("runtime")
            if (minutes > 0) out.put("runtime", minutes)
        }
        if (p.originalTitle.isBlank()) {
            o.optString(if (kind == "tv") "original_name" else "original_title").takeIf { it.isNotBlank() }?.let { out.put("original_title", it) }
        }
        // Turkish only (13 Aralık, user: no English summaries); what is missing Gemini may add (Smart).
        if (p.overview.isBlank()) out.put("overview", StoryWords.clean(o.optString("overview")))
        if (p.tagline.isBlank()) out.put("tagline", StoryWords.clean(o.optString("tagline")))
        val date = o.optString(if (kind == "tv") "first_air_date" else "release_date")
            .takeIf { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) }.orEmpty()
        if (date.isNotEmpty()) {
            // A list asked for Turkey's days may have called a film by the year it came back here (Top Gun, 2026).
            if (p.year.isBlank() || date.take(4) < p.year) out.put("year", date.take(4))
            if (p.release.isBlank()) out.put("release", date)
        }
        if (p.genres.isEmpty()) {
            val genres = o.optJSONArray("genres")?.let { a ->
                (0 until a.length()).flatMap { i ->
                    canonicalGenreNames(kind, a.optJSONObject(i)?.optString("name").orEmpty())
                        .filter { it.isNotBlank() }
                }
            }.orEmpty().distinct()
            if (genres.isNotEmpty()) out.put("genres", org.json.JSONArray(genres))
        }
        if (p.countries.isEmpty()) {
            val countries = (0 until (o.optJSONArray("production_countries")?.length() ?: 0)).mapNotNull { i ->
                o.optJSONArray("production_countries")!!.optJSONObject(i)?.optString("iso_3166_1")
                    ?.takeIf { it.isNotBlank() }
            }.distinct()
            if (countries.isNotEmpty()) out.put("countries", org.json.JSONArray(countries))
        }
        if (p.where.isEmpty()) {
            val providers = get("$kind/${p.id}/watch/providers", emptyMap())
                ?.optJSONObject("results")?.optJSONObject("TR")?.optJSONArray("flatrate")
            val where = (0 until (providers?.length() ?: 0)).mapNotNull { i ->
                val raw = providers!!.optJSONObject(i)?.optString("provider_name").orEmpty().trim()
                PlatformCatalog.canonical(raw)
            }.distinct()
            if (where.isNotEmpty()) out.put("where", org.json.JSONArray(where))
        }
        if (kind == "tv" && !p.ended) {
            if (o.optString("status") in setOf("Ended", "Canceled")) out.put("ended", true)
        }
        putOrigins(p, o, out)
        if (kind == "tv" && p.seasons <= 0) out.put("seasons", seasonsOut(o, today()))
        if (p.cert.isBlank()) {
            val band = certs["$kind:${p.id}"] ?: o.optJSONObject(if (kind == "tv") "content_ratings" else "release_dates")
                ?.optJSONArray("results")?.let { certOf(kind, it) }.orEmpty()
            if (band.isNotEmpty()) out.put("cert", band)
        }
        if (p.similar.isEmpty()) {
            val similar = similarOf(o.optJSONObject("recommendations"), kind).take(8)
            if (similar.isNotEmpty()) out.put("similar", org.json.JSONArray(similar.map { it.toJson() }))
        }
        if (p.imdbId.isBlank()) {
            o.optJSONObject("external_ids")?.optString("imdb_id")?.takeIf { it.startsWith("tt") }?.let { out.put("imdb_id", it) }
        }
        val credits = o.optJSONObject("credits")
        if (p.cast.isEmpty()) {
            val cast = credits?.optJSONArray("cast")
            out.put("cast", org.json.JSONArray((0 until minOf(10, cast?.length() ?: 0)).mapNotNull { i ->
                cast!!.optJSONObject(i)?.let {
                    org.json.JSONObject().put("name", it.optString("name")).put("role", it.optString("character"))
                        .put("photo", it.optString("profile_path"))
                }
            }))
        }
        if (p.director.isBlank()) {
            // Two of them at most, as pick.py: many films have two (Anthony and Joe Russo).
            val people = if (kind == "tv") o.optJSONArray("created_by") else credits?.optJSONArray("crew")
            val names = (0 until (people?.length() ?: 0)).mapNotNull { people!!.optJSONObject(it) }
                .filter { kind == "tv" || it.optString("job") == "Director" }.map { it.optString("name") }.filter { it.isNotBlank() }.distinct().take(2)
            if (names.isNotEmpty()) out.put("director", names.joinToString(", "))
        }
        return try { Pick.from(out) } catch (e: Exception) { null }
    }

    /** An episode's usual length in [o], a series' TMDB record: said of few series any more, so its last episode's. */
    internal fun episodeMinutes(o: JSONObject): Int = o.optJSONArray("episode_run_time")?.optInt(0)?.takeIf { it > 0 }
        ?: o.optJSONObject("last_episode_to_air")?.optInt("runtime") ?: 0

    /**
     * The film's scene pictures (TMDB backdrops without words), the best liked first, at most [max];
     * the film's own picture ([Pick.backdrop]) left out. Empty when TMDB cannot be reached.
     */
    fun scenes(p: Pick, max: Int = 8): List<String> {
        if (p.id <= 0) return emptyList()
        val kind = if (p.isSeries) "tv" else "movie"
        val o = get("$kind/${p.id}/images", mapOf("include_image_language" to "null")) ?: return emptyList()
        val list = o.optJSONArray("backdrops") ?: return emptyList()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .filter { it.optInt("width") >= 1280 }
            .sortedByDescending { it.optDouble("vote_average") * 10 + it.optInt("vote_count") }
            .mapNotNull { it.optString("file_path").takeIf { f -> f.startsWith("/") && f != p.backdrop } }
            .distinct()
            .take(max)
    }

    /** What they made (as an actor, or as a director), each title once, best known first, 42 at most. */
    fun works(o: org.json.JSONObject, directing: Boolean, max: Int = 42): List<Pick> {
        val credits = o.optJSONObject("combined_credits") ?: return emptyList()
        val list = ArrayList<Pair<Pick, Double>>()
        fun take(name: String, keep: (org.json.JSONObject) -> Boolean) {
            val a = credits.optJSONArray(name) ?: return
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                if (!keep(c)) continue
                // Talk shows and award nights are not what anyone means by their work.
                val ids = c.optJSONArray("genre_ids")
                if (ids != null && (0 until ids.length()).any { ids.optInt(it) in setOf(10763, 10767) }) continue
                val p = pickOf(c, c.optString("media_type")) ?: continue
                list.add(p to c.optDouble("popularity", 0.0) * (1 + c.optInt("vote_count") / 1000.0))
            }
        }
        if (directing) take("crew") { it.optString("job") == "Director" || it.optString("job") == "Creator" }
        take("cast") { true }
        return list.sortedByDescending { it.second }.map { it.first }.distinctBy { "${it.kind}:${it.id}" }.take(max)
    }

    /** Someone who worked on a film beside the person whose page is open, and everything they made. */
    class Partner(val name: String, val directing: Boolean, val credits: org.json.JSONObject)

    /**
     * Who to look for common work with, for [name] reached from the film [kind]:[id]: its director for an
     * actor, and its leads; two at most. By TMDB's own numbers, so no namesake comes in.
     */
    fun partners(kind: String, id: Int, name: String): List<Partner> {
        if (id <= 0) return emptyList()
        val o = get(if (kind == "tv") "tv/$id" else "movie/$id", mapOf("append_to_response" to "credits")) ?: return emptyList()
        return partnersOf(o, name).mapNotNull { (pid, who, directing) ->
            get("person/$pid", mapOf("append_to_response" to "combined_credits"))?.let { Partner(who, directing, it) }
        }
    }

    /** (TMDB number, name, director or not) of the two to ask about in a film's own record. */
    internal fun partnersOf(o: org.json.JSONObject, name: String): List<Triple<Int, String, Boolean>> {
        fun all(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
        val credits = o.optJSONObject("credits")
        val makers = all(o.optJSONArray("created_by")) + all(credits?.optJSONArray("crew")).filter { it.optString("job") == "Director" }
        val leads = all(credits?.optJSONArray("cast")).sortedBy { it.optInt("order", 99) }.take(4)
        return (makers.take(1).map { it to true } + leads.map { it to false })
            .map { (p, d) -> Triple(p.optInt("id"), p.optString("name"), d) }
            .filter { it.first > 0 && it.second.isNotBlank() && !it.second.equals(name, true) }
            .distinctBy { it.first }.take(2)
    }

    /** What the person of [own] made with [other], best known first; [except] (the film come from) and documentaries left out. */
    fun together(own: org.json.JSONObject, directing: Boolean, other: Partner, except: String): List<Pick> {
        val theirs = works(other.credits, other.directing, Int.MAX_VALUE).mapTo(HashSet()) { "${it.kind}:${it.id}" }
        return works(own, directing, Int.MAX_VALUE)
            .filter { "${it.kind}:${it.id}" in theirs && "${it.kind}:${it.id}" != except && "Belgesel" !in it.genres }
    }

    /** A person (actor, director) by name: TMDB's page, with every film and series they made. */
    fun person(name: String, directing: Boolean): org.json.JSONObject? {
        val found = get("search/person", mapOf("query" to name))?.optJSONArray("results") ?: return null
        val all = (0 until found.length()).mapNotNull { found.optJSONObject(it) }
        val best = all.firstOrNull { it.optString("name").equals(name, true) && (it.optString("known_for_department") == "Directing") == directing }
            ?: all.firstOrNull { it.optString("name").equals(name, true) }
            ?: all.firstOrNull()
            ?: return null
        val id = best.optInt("id")
        val page = get("person/$id", mapOf("append_to_response" to "combined_credits")) ?: return null
        // No Turkish biography: the English one.
        if (page.optString("biography").isBlank()) {
            val key = BuildConfig.TMDB_API_KEY
            Net.get("$API/person/$id?api_key=$key&language=en-US")?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.optString("biography")?.takeIf { it.isNotBlank() }?.let { page.put("biography", it) }
        }
        return page
    }
}
