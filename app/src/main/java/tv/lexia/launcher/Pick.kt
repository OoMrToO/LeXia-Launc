package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject

/** "2 sa 25 dk", "2 sa", "40 dk": a length everywhere the same (cards said "2 sa 0 dk", the player "2 sa"). */
internal fun lengthText(minutes: Int): String = when {
    minutes < 60 -> "$minutes dk"
    minutes % 60 == 0 -> "${minutes / 60} sa"
    else -> "${minutes / 60} sa ${minutes % 60} dk"
}

class CastMember(val name: String, val role: String, val photo: String)

/** A genre as it is written: "Bilim Kurgu" (its key, in lists and records, has always been "Bilim-Kurgu"). */
internal fun genreWord(genre: String): String = if (genre == "Bilim-Kurgu") "Bilim Kurgu" else genre

private val UNCREDITED = Regex("\\s*\\((?:uncredited|credit only)\\)", RegexOption.IGNORE_CASE)
private val VOICE = Regex("\\(voice[^)]*\\)", RegexOption.IGNORE_CASE)
private val ARCHIVE = Regex("\\(archive[^)]*\\)", RegexOption.IGNORE_CASE)
/** One of them stands in every part [roleWords] says otherwise. */
private val PLAIN_WORDS = arrayOf("self", "themselves", "host", "presenter", "narrator")
private val ASIDE = Regex("^(.*?)(\\s*\\([^)]*\\))?$")

/**
 * Whom an actor plays, TMDB's English words for it in Turkish: "Rocky (voice)" is "Rocky (seslendirme)", "Self" "Kendisi".
 * Nearly every part is a plain name and stands as it is: the day's list has near four thousand of them, and five searches
 * in each were a good part of its reading (29 Aralık).
 */
internal fun roleWords(role: String): String {
    if ('(' !in role && '/' !in role && PLAIN_WORDS.none { role.contains(it, ignoreCase = true) }) return role.trim()
    val said = role.replace(UNCREDITED, "").replace(VOICE, "(seslendirme)").replace(ARCHIVE, "(arşiv görüntüsü)").trim()
    if (said == "(seslendirme)") return "Seslendirme"
    return said.split(" / ").joinToString(" / ") { part ->
        val (who, aside) = ASIDE.find(part)!!.destructured
        val word = when (val w = who.trim().lowercase(java.util.Locale.ROOT)) {
            "self", "himself", "herself", "themself" -> "Kendisi"
            "themselves" -> "Kendileri"
            "host", "presenter", "self - host", "self - presenter" -> "Sunucu"
            "self - judge" -> "Jüri"
            "narrator", "self - narrator" -> "Anlatıcı"
            else -> if (w.startsWith("self - ")) "Kendisi" else who
        }
        word + aside
    }
}

/** One of a film's trailers: the YouTube key and what it is ("Türkçe dublaj fragman", "Orijinal fragman"). */
class Video(val key: String, val label: String)

/** One film from pick.json, also stored in the watchlist. */
class Pick(
    val title: String,
    val meta: String,
    val overview: String,
    backdrop: String,
    val reason: String,
    val trailer: String,
    logo: String,
    val imdb: Double,
    val year: String,
    val genres: List<String>,
    val runtime: Int,
    val poster: String = "",
    val tagline: String = "",
    val director: String = "",
    val cast: List<CastMember> = emptyList(),
    val similar: List<Pick> = emptyList(),
    /** "movie" or "tv". */
    val kind: String = "movie",
    val seasons: Int = 0,
    /** Turkish release or first-air date, yyyy-MM-dd, if known. */
    val release: String = "",
    /** TMDB id, 0 for entries saved by older versions. */
    val id: Int = 0,
    /** Age band: "7+", "13+", "18+", "Genel" or empty. */
    val cert: String = "",
    /** For "Sinema tarihinde bugün": how many years ago it came out today; 0 otherwise. */
    val years: Int = 0,
    /** On Netflix Turkey's own weekly list: its place among films (or series), and how many weeks it has been there. */
    val place: Int = 0,
    val placeWeeks: Int = 0,
    /** Platform name from the current TMDB provider snapshot; empty otherwise. */
    val provider: String = "",
    /** Where it streams in Turkey with a subscription ("Netflix", "Prime Video"); empty if unknown. */
    val where: List<String> = emptyList(),
    /** Turkish digital release date (yyyy-MM-dd) for "Dijitalde" in the calendar; empty otherwise. */
    val digital: String = "",
    /** Every trailer the film has (dubbed, subtitled, original, teaser), the main one first; may be empty. */
    trailers: List<Video> = emptyList(),
    /** Where it is free to watch in Turkey (free or with ads: tabii, puhutv...); empty if nowhere known. */
    val free: List<String> = emptyList(),
    /** IMDb identifier for Stremio-compatible media add-ons; absent on older feed records. */
    val imdbId: String = "",
    /** Original-language title, when the feed contains it. */
    val originalTitle: String = "",
    /** ISO-3166 production/origin country codes, if available. */
    val countries: List<String> = emptyList(),
    /** A series that has finished (ended or cancelled on TMDB): it can be watched to the end. */
    val ended: Boolean = false,
    /** First day this title appeared in the provider snapshot (not a confirmed platform-add date). */
    val added: String = "",
    /** For "Platformlarda yeni": a series that is there for its new season. */
    val newSeason: Boolean = false,
    /** TMDB's own score, kept alongside IMDb so titles without an IMDb rating are still scored correctly. */
    val tmdb: Double = 0.0,
    /**
     * The title's own picture when [backdrop] is the one chosen for the owner ([Looks]); empty when
     * they are the same. Keys and records go by this one ([identityBackdrop]), never by the chosen one.
     */
    val ownBackdrop: String = "",
    /** The title's pictures and the genre each shows (pick.json "looks"); empty for most titles. */
    val looks: List<Looks.Look> = emptyList(),
    /** A series that was stopped, not finished (cancelled on TMDB); [ended] is set as well. */
    val canceled: Boolean = false,
    /** Where the story comes from: "true" (real events), "book"; empty when neither, null when not known yet. */
    val based: List<String>? = null,
    /** Every platform that has it and since when (pick.json "on"), [provider] and [added] among them; empty outside "Platformlarda yeni". */
    val on: List<Arrivals.Place> = emptyList()
) {
    val isSeries: Boolean get() = kind == "tv"

    /**
     * Made in Turkey alone: it speaks Turkish by itself, so nothing about it is "dublaj". With other
     * countries beside it the sound may be another language's; unknown countries are not guessed.
     */
    val turkishMade: Boolean get() = countries.isNotEmpty() && countries.all { it == "TR" }

    private val givenBackdrop = backdrop
    private val givenLogo = logo
    private val givenTrailers = trailers

    /** The title's mark: the one it came with, or the right one when that was not its own here ([Logos]). */
    val logo: String get() = Logos.of(kind, id) ?: givenLogo

    /** Every trailer the title has, those LeXia's own player opens by itself first ([OwnTrailers.order]). */
    val trailers: List<Video> get() {
        val v = OwnTrailers.version
        if (trailersVersion != v) {
            trailersKept = OwnTrailers.order(kind, id, givenTrailers)
            trailersVersion = v
        }
        return trailersKept
    }
    @Volatile private var trailersKept: List<Video> = emptyList()
    @Volatile private var trailersVersion = -1

    /** It has a trailer to play, YouTube's or one of LeXia's own (known by now). */
    val hasTrailer: Boolean get() = trailer.isNotEmpty() || trailers.isNotEmpty()

    /** The title's big picture: the one the owner chose by hand ([Looks.pick]), or the one it came with. */
    val backdrop: String get() = Looks.picked(kind, id) ?: givenBackdrop

    /** The same title as it stands on [platform] since [day] ([Arrivals]). */
    fun under(platform: String, day: String) = Pick(
        title, meta, overview, givenBackdrop, reason, trailer, givenLogo, imdb, year, genres, runtime, poster, tagline, director,
        cast, similar, kind, seasons, release, id, cert, years, place, placeWeeks, platform, where, digital, trailers, free, imdbId,
        originalTitle, countries, ended, day, newSeason, tmdb, ownBackdrop, looks, canceled, based, on
    )

    /** A series told to its end: finished and not cancelled. */
    val whole: Boolean get() = ended && !canceled

    /** "Gerçek olaylardan", "Kitaptan uyarlama" or both; empty when neither or not known. */
    val origin: String get() = listOfNotNull(
        "Gerçek olaylardan".takeIf { based?.contains("true") == true },
        "Kitaptan uyarlama".takeIf { based?.contains("book") == true }
    ).joinToString("   ·   ")

    /** The picture this title is known by (keys, records, matching): its own, whatever is shown. */
    val identityBackdrop: String get() = ownBackdrop.ifEmpty { givenBackdrop }

    /**
     * The trailer the home screen plays by itself: the Turkish dubbed one when the film has it
     * (not a subtitled one that only says "Türkçe"), otherwise the main trailer.
     */
    val homeTrailer: String get() {
        OwnTrailers.of(this)?.let { return it }
        // Asked about in the background when the day's list does not say: there next time.
        DailyTrailers.prefetch(this)
        // The trailer add-on (Streailer) first, as on the trailer page: what it already found is used,
        // and a film it was not asked about yet is asked in the background for next time.
        StreailerTrailers.cached(this)?.let { return StreailerTrailers.choose(this, it) }
        StreailerTrailers.prefetch(this)
        val tr = java.util.Locale("tr", "TR")
        return trailers.firstOrNull { v ->
            val l = v.label.lowercase(tr)
            "dubla" in l && "altyaz" !in l && v.key.isNotBlank() && OwnTrailers.open(v.key)
        }?.key ?: trailer.takeIf { OwnTrailers.open(it) } ?: trailers.firstOrNull { OwnTrailers.open(it.key) }?.key ?: trailer
    }

    /** The key everything about this title is kept under: its picture's, or the one it was first kept under ([TitleIds]). */
    val key: String get() {
        val v = TitleIds.version
        if (keyVersion != v || keyKept == null) {
            keyKept = TitleIds.key(this)
            keyVersion = v
        }
        return keyKept!!
    }
    // Worked out once per change of TitleIds (a title kept somewhere for the first time): the key is
    // read many times per poster, in sorts and filters.
    @Volatile private var keyKept: String? = null
    @Volatile private var keyVersion = -1

    /** "2026 · 2 sa 25 dk · Dram, Aksiyon", or the stored line for older data. */
    fun details(maxGenres: Int = 3): String {
        val parts = ArrayList<String>()
        if (year.isNotEmpty()) parts.add(year)
        if (runtime > 0) parts.add(lengthText(runtime))
        if (seasons > 0) parts.add("$seasons sezon")
        if (genres.isNotEmpty()) parts.add(genreWords(maxGenres))
        return if (parts.isNotEmpty()) parts.joinToString("   ·   ") else meta.replace("  ·  ", "   ·   ")
    }

    /** Its first [max] genres as they are written: "Bilim Kurgu, Macera". */
    fun genreWords(max: Int = Int.MAX_VALUE): String = genres.take(max).joinToString(", ") { genreWord(it) }

    fun toJson(): JSONObject = JSONObject()
        .put("title", title).put("meta", meta).put("overview", overview)
        .put("backdrop", identityBackdrop).put("reason", reason).put("trailer", trailer)
        .put("logo", logo).also { o -> Logos.ownWidth(logo).let { if (it > 0) o.put("lw", it) } }.put("imdb", imdb).put("year", year)
        .put("genres", JSONArray(genres)).put("runtime", runtime)
        .put("poster", poster).put("tagline", tagline).put("director", director)
        .put("cast", JSONArray(cast.map { JSONObject().put("name", it.name).put("role", it.role).put("photo", it.photo) }))
        .put("similar", JSONArray(similar.map { it.toJson() }))
        .put("type", kind).put("seasons", seasons).put("release", release)
        .put("id", id).put("cert", cert).put("years", years).put("place", place).put("weeks", placeWeeks).put("provider", provider)
        .put("where", JSONArray(where)).put("digital", digital)
        .put("trailers", JSONArray(trailers.filterNot { OwnTrailers.mine(it.key) }.map { JSONObject().put("k", it.key).put("n", it.label) }))
        .put("free", JSONArray(free)).put("imdb_id", imdbId)
        .put("original_title", originalTitle).put("countries", JSONArray(countries))
        .put("ended", ended).put("added", added).put("season_new", newSeason)
        .put("tmdb", tmdb)
        .also { o -> AppleTrailers.told(this)?.let { o.put(if (it.has("s")) "apple_sub" else "apple", it) } }
        .also { o -> if (canceled) o.put("canceled", true) }
        .also { o -> based?.let { o.put("based", JSONArray(it)) } }
        .also { o ->
            if (on.isNotEmpty()) o.put("on", JSONArray(on.map { a ->
                JSONObject().put("p", a.platform).put("d", a.day).also { if (a.listed.isNotEmpty()) it.put("l", a.listed) }
            }))
        }
        .also { o -> if (looks.isNotEmpty()) o.put("looks", JSONArray(looks.map { JSONObject().put("b", it.path).put("g", it.raw) })) }

    /**
     * Not out in Turkey yet: neither in cinemas nor on a platform. Such a film is only talked
     * about, so it never stands in "most watched" (15 Aralık: Top 10 showed films coming in January).
     */
    fun notOutYet(): Boolean {
        val r = Episodes.daysUntil(release) ?: return false
        val d = Episodes.daysUntil(digital)
        return r > 0 && (d == null || d > 0)
    }

    companion object {
        private val dayPattern = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val countryPattern = Regex("^[A-Z]{2}$")
        private val trailerKey = Regex("^[A-Za-z0-9_-]{6,20}$")
        private val certText = Regex("^(Genel|\\d{1,2}\\+)$")
        private val providerName = Regex("^[\\p{L}0-9 +.&'-]{2,40}$")
        private val videoLabel = Regex("^[\\p{L}0-9 ·()+.,'-]{2,40}$")
        private val imdbIdPattern = Regex("^tt[0-9]{7,10}$")
        /**
         * A picture's place at TMDB ("/ab-12_C.jpg"), nothing else. Letter by letter: asked some ten thousand times as
         * the day's list is read, where a regular expression is slow on the TV (29 Aralık).
         */
        internal fun isImagePath(v: String): Boolean {
            val dot = v.length - (if (v.endsWith(".jpeg")) 5 else if (v.endsWith(".jpg") || v.endsWith(".png")) 4 else return false)
            if (dot < 2 || v[0] != '/') return false
            for (i in 1 until dot) {
                val c = v[i]
                if (c !in 'a'..'z' && c !in 'A'..'Z' && c !in '0'..'9' && c != '_' && c != '-') return false
            }
            return true
        }

        private fun picture(v: String) = if (isImagePath(v)) v else ""

        /** Only accept values that fit the YouTube and TMDB URLs they are pasted into. */
        private fun safe(v: String, re: Regex) = if (v.isNotEmpty() && re.matches(v)) v else ""

        private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }

        /**
         * Every title in [a] that reads. An entry that is not a title (null, a number, a broken one) is
         * skipped on its own: before, one bad entry emptied the whole list (a home row, Listem; and an
         * emptied Listem was then written back without the rest).
         */
        fun all(a: JSONArray?): List<Pick> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
            a!!.optJSONObject(i)?.let { o -> try { from(o) } catch (e: Exception) { null } }
        }

        fun from(x: JSONObject, depth: Int = 0): Pick {
            val c = x.optJSONArray("cast")
            val s = x.optJSONArray("similar")
            val kind = if (x.optString("type") == "tv") "tv" else "movie"
            // Where TMDB has no Turkish summary, slogan or name, Gemini's (Smart), if it was asked.
            val ai = Smart.get(kind, x.optInt("id", 0))
            val title = x.optString("title").let { t ->
                if (ai != null && ai.title.isNotBlank() && t.isNotBlank() && t == x.optString("original_title")) ai.title else t
            }
            val own = picture(x.optString("backdrop"))
            val looks = Looks.read(x.optJSONArray("looks"), kind)
            val shown = Looks.choose(own, looks, Taste.known())
            Logos.tell(picture(x.optString("logo")), x.optInt("lw"))
            DailyTrailers.tell(kind, x.optInt("id", 0), x.optJSONArray("dm"))
            ChannelTrailers.tell(kind, x.optInt("id", 0), x.optJSONArray("own"))
            return Pick(
                title, x.optString("meta"), x.optString("overview").ifBlank { ai?.overview.orEmpty() },
                shown, x.optString("reason"),
                safe(x.optString("trailer"), trailerKey),
                picture(x.optString("logo")), x.optDouble("imdb", 0.0), x.optString("year"),
                strings(x.optJSONArray("genres")).flatMap { TmdbDiscover.canonicalGenreNames(kind, it) }.distinct(), x.optInt("runtime", 0),
                picture(x.optString("poster")), x.optString("tagline").ifBlank { ai?.tagline.orEmpty() }, x.optString("director"),
                (0 until (c?.length() ?: 0)).mapNotNull {
                    val o = c!!.optJSONObject(it) ?: return@mapNotNull null
                    CastMember(o.optString("name"), roleWords(o.optString("role")), picture(o.optString("photo")))
                }.filter { it.name.isNotEmpty() },
                // Similar films go one level deep only.
                if (depth > 0) emptyList() else (0 until (s?.length() ?: 0)).mapNotNull { s!!.optJSONObject(it)?.let { o -> from(o, depth + 1) } },
                kind,
                x.optInt("seasons", 0),
                safe(x.optString("release"), dayPattern),
                x.optInt("id", 0),
                safe(x.optString("cert"), certText),
                x.optInt("years", 0).coerceIn(0, 150),
                x.optInt("place", 0).coerceIn(0, 10),
                x.optInt("weeks", 0).coerceIn(0, 999),
                PlatformCatalog.canonical(x.optString("provider").take(40)).orEmpty(),
                PlatformCatalog.validNames(strings(x.optJSONArray("where"))).take(4),
                safe(x.optString("digital"), dayPattern),
                x.optJSONArray("trailers").let { v ->
                    (0 until (v?.length() ?: 0)).mapNotNull {
                        val o = v!!.optJSONObject(it) ?: return@mapNotNull null
                        val k = safe(o.optString("k"), trailerKey)
                        val n = o.optString("n").take(40)
                        if (k.isEmpty() || !videoLabel.matches(n)) null else Video(k, n)
                    }.distinctBy { it.key }.take(5)
                }.let { v ->
                    AppleTrailers.with(kind, x.optInt("id", 0), (x.optJSONObject("apple") ?: x.optJSONObject("apple_sub")).takeUnless { OwnTrailers.youTubeOnly }, v, strings(x.optJSONArray("countries")).let { c -> c.isNotEmpty() && c.all { it.equals("TR", true) } })
                },
                strings(x.optJSONArray("free")).map { it.take(40) }.filter { providerName.matches(it) }.take(3),
                safe(x.optString("imdb_id"), imdbIdPattern),
                x.optString("original_title"),
                strings(x.optJSONArray("countries")).map { it.uppercase() }.filter { countryPattern.matches(it) }.distinct(),
                x.optBoolean("ended", false),
                safe(x.optString("added"), dayPattern),
                x.optBoolean("season_new", false),
                x.optDouble("tmdb", 0.0),
                if (shown != own) own else "",
                looks,
                x.optBoolean("canceled", false),
                x.optJSONArray("based")?.let { a -> strings(a).filter { it == "true" || it == "book" }.distinct() },
                x.optJSONArray("on").let { a ->
                    (0 until (a?.length() ?: 0)).mapNotNull { i ->
                        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
                        Arrivals.Place(PlatformCatalog.canonical(o.optString("p").take(40)) ?: return@mapNotNull null,
                            safe(o.optString("d"), dayPattern), safe(o.optString("l"), dayPattern))
                    }.distinctBy { it.platform }
                }
            )
        }
    }
}
