package tv.lexia.launcher

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * A film's Turkish trailer from the Streailer trailer add-on (Stremio stream add-on, set to tr-TR,
 * "internal" player): asked first, before the trailers of LeXia's own film list.
 *
 * What it really answers (checked 25 Kasım 2026, v1.5.0): one stream at most, `{"ytId": "…"}`, a
 * YouTube key, never a video file or subtitles. Where the key came from shows in the stream's name:
 * "🎬 Trailer" TMDB's Turkish-language videos, "🎬▶ Trailer" a YouTube search for
 * "<film> fragman türkçe" (its title is then the video's own), "🎬🇬🇧 Trailer" TMDB's English ones.
 * The key plays in LeXia's own trailer player through [YouTubeStreams], like every trailer.
 *
 * Everything here is quick or nothing: a few seconds at most, and any failure answers null so the
 * film's own trailers play. The add-on's answer is not trusted: only a well-formed YouTube key is kept.
 */
internal object StreailerTrailers {

    /** The add-on with LeXia's settings: Turkish, LeXia's own player, no YouTube link, no recaps. */
    private const val BASE = "https://streailer.elfhosted.com/" +
        "%7B%22language%22%3A%22tr-TR%22%2C%22playerTarget%22%3A%22internal%22%2C%22externalLink%22%3Afalse" +
        "%2C%22showRecap%22%3Afalse%2C%22onlyRecaps%22%3Afalse%7D"
    const val LANGUAGE = "tr-TR"

    /** Longest a trailer waits for the add-on before the film's own trailer plays. */
    const val WAIT_MS = 2_500L
    private const val FOUND_LIFE_MS = 7 * 24 * 60 * 60 * 1000L
    /** The add-on had no trailer: asked again after this (in memory only). */
    private const val EMPTY_LIFE_MS = 6 * 60 * 60 * 1000L
    /** The add-on did not answer (offline, slow, broken): left alone for a while. */
    private const val FAILED_LIFE_MS = 10 * 60 * 1000L
    private const val MAX_BYTES = 64 * 1024

    private val YT = Regex("^[A-Za-z0-9_-]{11}$")
    private val IMDB = Regex("^tt[0-9]{5,10}$")

    enum class Origin { TMDB_TURKISH, YOUTUBE_SEARCH, TMDB_ENGLISH }

    /**
     * The add-on's trailer for one film. [language] as TrailerActivity reads it: "dub", "sub", "tr", "orig", "".
     * [english]: the film's name in English, when only by that one it was known ([names]).
     */
    class Found(val key: String, val origin: Origin, val title: String, val at: Long, val english: String = "") {
        val language: String get() {
            val t = title.lowercase(TR)
            return when {
                origin == Origin.TMDB_ENGLISH -> "orig"
                TrailerFacts.subtitled(title) -> "sub"
                "dubla" in t -> "dub"
                origin == Origin.TMDB_TURKISH -> "tr"
                "türkçe" in t || "turkish" in t -> "tr"
                else -> ""
            }
        }

        /** Turkish in some way (dubbed, Turkish subtitles, or listed by TMDB as Turkish). */
        val turkish: Boolean get() = language == "dub" || language == "sub" || language == "tr"

        /** What the trailer menu and badge call it. */
        val label: String get() = when (language) {
            "dub" -> "Türkçe dublaj fragman"
            "sub" -> "Türkçe altyazılı fragman"
            "tr" -> "Türkçe fragman"
            "orig" -> "Orijinal fragman"
            else -> "Fragman"
        }
    }

    private val TR = java.util.Locale("tr", "TR")

    /** Memory: film slot → answer (null = nothing) and until when it holds. */
    private val memory = HashMap<String, Pair<Long, Found?>>()
    private val asking = HashSet<String>()
    @Volatile private var disk: android.content.SharedPreferences? = null

    /** Replaced in tests; answers the add-on's text or null (no answer, error, too slow). */
    @Volatile internal var fetch: (String) -> String? = ::download
    @Volatile internal var now: () -> Long = System::currentTimeMillis
    /** A film with TMDB's own trailers (network); replaced in tests. */
    @Volatile internal var complete: (Pick) -> Pick? = { TmdbDiscover.complete(it) }
    /** What a title is called in English (network), null when nobody answers; replaced in tests. */
    @Volatile internal var english: (Pick) -> String? = { TmdbDiscover.englishName(it) }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(WAIT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(WAIT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(WAIT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .build()
    }

    /** The add-on's address for [p], or null when the film has no id it knows. */
    internal fun address(p: Pick): String? {
        val type = if (p.isSeries) "series" else "movie"
        val id = when {
            IMDB.matches(p.imdbId) -> p.imdbId
            p.id > 0 -> "tmdb:${p.id}"
            else -> return null
        }
        return "$BASE/stream/$type/$id.json"
    }

    private fun slot(p: Pick): String? {
        val kind = if (p.isSeries) "tv" else "movie"
        return when {
            IMDB.matches(p.imdbId) -> "$kind|${p.imdbId}|$LANGUAGE"
            p.id > 0 -> "$kind|tmdb:${p.id}|$LANGUAGE"
            else -> null
        }
    }

    fun init(ctx: Context) {
        if (disk == null) disk = ctx.applicationContext.getSharedPreferences("streailer", Context.MODE_PRIVATE)
    }

    /** What is already known for [p], without asking anything: instant, safe on the main thread. */
    fun cached(p: Pick): Found? {
        val s = slot(p) ?: return null
        synchronized(memory) {
            memory[s]?.let { (until, found) -> if (now() < until) return found }
        }
        val saved = try { disk?.getString(s, null) } catch (_: Exception) { null } ?: return null
        val found = fromSaved(saved)
        // Kept from before 30 Aralık, another film's may be among them ([names]).
        if (found == null || now() - found.at >= FOUND_LIFE_MS || found.origin == Origin.YOUTUBE_SEARCH && !names(p, found.title, found.english)) {
            try { disk?.edit()?.remove(s)?.apply() } catch (_: Exception) {}
            return null
        }
        synchronized(memory) { memory[s] = (found.at + FOUND_LIFE_MS) to found }
        return found
    }

    /** True when [p] has been asked (whatever the answer) and the answer still holds. */
    fun known(p: Pick): Boolean {
        val s = slot(p) ?: return true
        cached(p)
        return synchronized(memory) { memory[s]?.let { now() < it.first } == true }
    }

    /**
     * Asks the add-on for [p]'s trailer: at most [WAIT_MS], never on the main thread. A film
     * already asked answers from memory; the same film is never asked twice at once.
     */
    fun lookup(p: Pick): Found? {
        if (known(p)) return cached(p)
        val s = slot(p) ?: return null
        val address = address(p) ?: return null
        synchronized(asking) { if (!asking.add(s)) return cached(p) }
        try {
            val text = try { fetch(address) } catch (_: Exception) { null }
            if (text == null) {
                remember(s, null, FAILED_LIFE_MS)
                return null
            }
            var unanswered = false
            val found = parse(text, now(), p) { englishName(p).also { if (it == null) unanswered = true }.orEmpty() }
            if (found == null) {
                remember(s, null, if (unanswered) FAILED_LIFE_MS else EMPTY_LIFE_MS)
            } else {
                remember(s, found, FOUND_LIFE_MS)
                if (found.origin == Origin.YOUTUBE_SEARCH) noteSearch(found.key, p)
                try { disk?.edit()?.putString(s, toSaved(found))?.apply() } catch (_: Exception) {}
            }
            return found
        } finally {
            synchronized(asking) { asking.remove(s) }
        }
    }

    /** [english], waited for no longer than the add-on is: "Fragman" may be waiting for it. */
    private fun englishName(p: Pick): String? {
        val asked = java.util.concurrent.FutureTask { english(p) }
        if (!Perf.fetch("english-${p.key}") { asked.run() }) return null
        return try { asked.get(WAIT_MS, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
    }

    /** Asks for [p] in the background (a film page or the home screen's film), so a trailer opens at once. */
    fun prefetch(p: Pick) {
        if (known(p)) return
        val s = slot(p) ?: return
        // A film already waiting or being asked is not queued again: the screensaver reads every
        // film's trailer at each picture, and each read started a thread of its own before.
        synchronized(queued) { if (!queued.add(s)) return }
        try {
            prefetcher.execute {
                try { lookup(p) } catch (_: Throwable) {} finally { synchronized(queued) { queued.remove(s) } }
            }
        } catch (_: Throwable) {
            // Queue full: asked another time (the film's own trailer plays meanwhile).
            synchronized(queued) { queued.remove(s) }
        }
    }

    /** Films waiting for, or in, a background [prefetch]. */
    private val queued = HashSet<String>()

    /**
     * Background asks, two at a time, [PREFETCH_QUEUE] waiting at most; the threads go when idle.
     * A whole film list asked at once (the screensaver, 20 Aralık denetimi) no longer opens a
     * thread and a connection per film.
     */
    private val prefetcher = java.util.concurrent.ThreadPoolExecutor(
        2, 2, 30L, TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(PREFETCH_QUEUE),
        { r -> Thread(r, "lexia-streailer").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    ).apply { allowCoreThreadTimeOut(true) }
    internal const val PREFETCH_QUEUE = 32

    /** Background asks waiting or running now (tests). */
    internal fun prefetchesForTests(): Int = synchronized(queued) { queued.size }

    /** The add-on's keys handed out by [choose], with their film and the film's own trailer to fall back to. */
    private val handedOut = HashMap<String, Pick>()

    /**
     * [key] would not play (any screen: home, page, marathon): when it was the add-on's, it is
     * forgotten and the film's own trailer is answered, to try instead; otherwise null.
     */
    fun failed(key: String): String? {
        val p = synchronized(handedOut) { handedOut.remove(key) } ?: return null
        markBad(p, key)
        return choose(p, null, setOf(key)).takeIf { it != key && it.isNotBlank() }
    }

    /**
     * YouTube will not play [tried] (closed to other pages, or deleted; 15 of the day's 258 titles on
     * 24 Aralık): [p]'s next own trailer, else null. Only from the film's own list, never a search;
     * and no more than [TRIES] in a row, so the TV is not kept busy with a film whose trailers are all closed.
     */
    fun spare(p: Pick?, tried: Set<String>): String? =
        if (p == null || tried.size >= TRIES) null else choose(p, null, tried).takeIf { it.isNotBlank() && it !in tried }

    private const val TRIES = 3

    /** Films whose trailer was an upload found by the add-on's YouTube search, by that key. */
    private val searchFilm = HashMap<String, Pick>()

    private fun noteSearch(key: String, p: Pick) = synchronized(searchFilm) {
        searchFilm[key] = p
        while (searchFilm.size > 200) searchFilm.remove(searchFilm.keys.first())
    }

    /**
     * [key], a search upload, is not on an official channel: the film's own trailer instead, else
     * its official one asked of TMDB (network: not on the main thread); null when there is none.
     * Before (17 Aralık) the screensaver then showed only posters.
     */
    fun officialInstead(key: String): String? {
        failed(key)?.let { return it }
        val p = synchronized(searchFilm) { searchFilm.remove(key) } ?: return null
        markBad(p, key)
        choose(p, null, setOf(key)).takeIf { it != key && it.isNotBlank() }?.let { return it }
        val full = official(p) ?: return null
        // TMDB lists the very same video: it was the film's own after all, and plays.
        if (listed(full, key)) noteSearch(key, full)
        return choose(full, null).takeIf { it.isNotBlank() }
    }

    /**
     * [p] with its official trailers, asked of TMDB; null when there are none or TMDB cannot be
     * reached. Network: not on the main thread.
     */
    fun official(p: Pick): Pick? =
        try { complete(p) } catch (_: Exception) { null }?.takeIf { it.trailer.isNotBlank() }

    /** [key] is in [p]'s own list (TMDB's trailers, or the day's list made from them). */
    private fun listed(p: Pick, key: String) = p.trailer == key || p.trailers.any { it.key == key }

    /**
     * [key], playing on [channel], is just anyone's upload: the add-on's YouTube search found it,
     * the channel is no studio's, and the film's own list ([film], else the one it was found for)
     * does not have it. Never played (17 Aralık: "hayran videosu istemiyorum").
     * Before (22 Aralık, "Ray Gunn") the film's own trailer was turned down too when the search
     * found the same video.
     */
    fun unofficial(key: String, channel: String, film: Pick? = null): Boolean {
        if (!fromSearch(key) || officialChannel(channel)) return false
        val found = synchronized(searchFilm) { searchFilm[key] }
        return listOfNotNull(film, found).none { listed(it, key) || ownPage(it, channel) }
    }

    /**
     * [channel] is a Turkish title's own page, bearing just its name ("Uzak Şehir", "Teşkilat"): that is
     * where its trailers come out (checked 22 Aralık 2026). Not for foreign titles, where it was a fan's.
     */
    private fun ownPage(p: Pick, channel: String): Boolean =
        "TR" in p.countries && plain(channel).let { it.isNotEmpty() && it == plain(p.title) }

    /** [key] came from the add-on's YouTube search (anyone's upload, until its channel is seen). */
    fun fromSearch(key: String): Boolean = synchronized(memory) {
        memory.values.any { (_, f) -> f != null && f.key == key && f.origin == Origin.YOUTUBE_SEARCH }
    }

    /**
     * Official trailers only (TV, 17 Aralık): a YouTube channel of a Turkish distributor or of a
     * studio's or platform's Turkish arm ("UIP Türkiye", "Warner Bros. Türkiye", "Netflix Türkiye"),
     * or a studio's main channel by its whole name ("Netflix", 22 Aralık: "Ray Gunn" was turned down).
     */
    fun officialChannel(name: String): Boolean {
        val n = plain(name)
        if (n.isEmpty()) return false
        if (n in CHANNELS || DISTRIBUTORS.any { it in n }) return true
        return "turkiye" in n && BRANDS.any { it in n }
    }

    /** A name as it is compared: small letters and digits only, each without its mark ("Günahkârlar", "Culpa mía"). */
    private fun plain(name: String): String = buildString {
        for (c in name.lowercase(TR)) if (c.isLetterOrDigit()) append(if (c == 'ı') 'i' else if (c.code < 128) c else bare(c))
    }

    /** [c] without the marks on it; a letter made of others (Korean) stays as it is. */
    private fun bare(c: Char): Char {
        val parts = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
        return if (parts.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) parts[0] else c
    }

    private val DISTRIBUTORS = listOf(
        "uipturkiye", "tmefilms", "cgvmars", "marsdagitim", "paribucineverse", "birfilm", "chantierfilms",
        "m3film", "baskasinema", "tiglon", "pinema", "bkmfilm", "unitedinternationalpictures", "filmarti", "kurmacafilm"
    )
    private val BRANDS = listOf(
        "warner", "sony", "disney", "marvel", "pixar", "universal", "paramount", "netflix", "primevideo",
        "amazon", "hbo", "max", "apple", "lionsgate", "focus", "a24", "dreamworks", "illumination", "20thcentury", "searchlight",
        "mubi"
    )
    /**
     * Studios', platforms' and television channels' own pages as YouTube names them (checked 22 Aralık 2026), written
     * as [officialChannel] compares them. Matched whole: "Netflix Fan" is not Netflix.
     */
    private val CHANNELS = setOf(
        "netflix", "netflixkcontent", "netflixanime", "netflixjr", "appletv", "primevideo", "amazonmgmstudios",
        "disney", "disneyplus", "waltdisneyanimationstudios", "pixar", "marvelentertainment", "starwars",
        "20thcenturystudios", "searchlightpictures", "warnerbros", "warnerbrosentertainment", "dc",
        "universalpictures", "focusfeatures", "illumination", "paramountpictures", "paramountplus",
        "sonypicturesentertainment", "sonypicturesclassics", "sonypicturesanimation", "lionsgatemovies", "a24", "lucasfilm", "legendary",
        "hbo", "hbomax", "hulu", "fxnetworks", "starz", "showtime", "shudder", "bbc", "bbctrailers",
        "mubi", "crunchyroll", "studiocanaluk", "studiocanalfrance", "vertigoreleasing", "peacock",
        "lionsgatetv", "gkidsfilms", "samuelgoldwynfilms", "paramountmovies", "cbs", "abc", "britbox",
        // Turkish distributors, platforms and television channels (the user's "fragman veren sayfalar").
        "warnerbrosturkey", "ozenfilm", "besiktaskulturmerkezibkm", "tabiiresmi", "tabiiwatch", "exxen", "gain", "todtr",
        "trt1", "atv", "kanald", "showtv", "startv", "now", "tv8", "kanal7", "trt2", "trtsinema", "trtbelgesel", "trtcocuk",
        "fxturkiye", "sinematv", "puhutv", "digiturk", "tivibu", "cjenmturkiye", "fabulafilms", "calinosfilms",
        "kanaldarsiv", "trtnostalji", "kanal7dizileri", "cartoonnetworkturkiye", "tlcturkiye", "minika", "dsmart",
        // The makers of Turkish films and series, on their own pages.
        "taffpictures", "avsarfilm", "pollproduction", "nulookproduction", "sugarworkz", "bocekfilms", "ayyapim", "medyapim",
        "ogmpictures", "mfyapim", "surecfilm", "timsbiproductions", "tmcfilm", "bozdagfilm",
        // No studios, but they carry the distributors' own trailers: the user asked for them (22 Aralık).
        "boxofficeturkiye", "biletinialfragman", "biletinial", "avsarsinemalari", "beyazperde"
    )

    /** [key] would not play: it is forgotten for [p] and not offered again for a while. */
    fun markBad(p: Pick, key: String) {
        val s = slot(p) ?: return
        val current = cached(p) ?: return
        if (current.key != key) return
        remember(s, null, EMPTY_LIFE_MS)
        try { disk?.edit()?.remove(s)?.apply() } catch (_: Exception) {}
    }

    private fun remember(slot: String, found: Found?, life: Long) {
        synchronized(memory) {
            memory[slot] = (now() + life) to found
            while (memory.size > 300) memory.remove(memory.keys.first())
        }
    }

    /** The add-on's answer read defensively: the first stream with a well-formed YouTube key; one the search found only when it is [film]'s. [english]: its name in English, asked only when it is needed. */
    internal fun parse(text: String, at: Long, film: Pick? = null, english: () -> String = { "" }): Found? = try {
        val streams = JSONObject(text).optJSONArray("streams")
        val inEnglish by lazy(LazyThreadSafetyMode.NONE, english)
        var result: Found? = null
        if (streams != null) for (i in 0 until minOf(streams.length(), 10)) {
            val s = streams.optJSONObject(i) ?: continue
            val key = s.optString("ytId").trim()
            if (!YT.matches(key)) continue
            val name = s.optString("name")
            // A season recap is not a trailer (recaps are switched off, but the add-on might change).
            if ("recap" in name.lowercase(TR)) continue
            val origin = when {
                "🇬🇧" in name -> Origin.TMDB_ENGLISH
                "▶" in name -> Origin.YOUTUBE_SEARCH
                else -> Origin.TMDB_TURKISH
            }
            val title = s.optString("title").take(200)
            var by = ""
            // A YouTube search answer whose title does not say it is a trailer may be anything
            // (a review, a scene): not used. One that does is played only from an official channel
            // ([officialChannel], checked when it opens).
            if (origin == Origin.YOUTUBE_SEARCH) {
                val t = title.lowercase(TR)
                if (listOf("fragman", "trailer", "teaser").none { it in t }) continue
                if (film != null && !names(film, title)) {
                    if (!englishCounts(film, title) || !names(film, title, inEnglish)) continue
                    by = inEnglish
                }
            }
            result = Found(key, origin, title, at, by)
            break
        }
        result
    } catch (_: Exception) {
        null
    }

    /** Where a video's name goes on to something else: a bar (a capital I at times), a slash, a bracket, a dash of its own. */
    private val BAR = Regex("[|/()\\[\\]•]|\\s(?:[-–—]|i)\\s|[-–—]\\s")
    /** All that may stand right beside the film's name in its trailer's. */
    private val KIND = Regex(
        "(?<![\\p{L}\\d])(?:t[üu]rk[çc]e|dublaj(?:li)?|alt\\s?yazi(?:li)?|resm[iî]|offici?al|english|international|yeni|new|ilk|ana|main|final|son|kisa|hd|4k|imax" +
            "|film(?:i(?:nin)?)?|\\d{1,3}\\s*\\.(?:\\s*(?:bölüm|sezon))?|season\\s*\\d+|sezonu?(?:\\s*\\d+)?|bölüm|(?:fragmani?|trailer|teaser)(?:\\s*\\d{1,2})?|#\\d{1,2}|tanitimi?|yayinda|yakinda" +
            "|(?:19|20)\\d\\d|(?:disney|pixar|marvel|netflix)(?:['’]\\p{L}+)?|ve)(?:(?<=[.])|(?![\\p{L}\\d]))"
    )
    private val YEAR = Regex("\\(((?:19|20)\\d\\d)\\)")
    /** A film made again is not looked for among this many years ([englishCounts]). */
    private const val NEW_YEARS = 5

    /**
     * [name], a video the search found, is [p]'s own trailer: the film's whole name stands in it, and right beside it only
     * what trailers are called. Official pages have other films' too, and the next one of the same name ("Arıcı 2", "Dune:
     * Bölüm İki"): another film's trailer opened (30 Aralık). The list's side has the same rule (film_trailers.py `says`).
     * [english]: what the film is called there, when that counts ([englishCounts]).
     */
    internal fun names(p: Pick, name: String, english: String = ""): Boolean {
        // Without the Turkish ı: "OFFICIAL TRAILER" in capitals reads "offıcıal traıler".
        val n = name.lowercase(TR).replace('ı', 'i')
        val year = p.year.toIntOrNull()
        if (!p.isSeries && year != null && YEAR.findAll(n).any { it.groupValues[1].toInt() !in year - 1..year + 2 }) return false
        val letters = n.indices.filter { n[it].isLetterOrDigit() }
        val said = plain(n)
        if (said.length != letters.size) return false
        fun nothingElse(beside: String) = plain(KIND.replace(beside, " ")).isEmpty()
        for (title in listOf(p.title, p.originalTitle, english).map { plain(it) }.filter { it.isNotEmpty() }.distinct()) {
            var at = said.indexOf(title)
            while (at >= 0) {
                val from = letters[at]
                val to = letters[at + title.length - 1] + 1
                val whole = (from == 0 || !n[from - 1].isLetterOrDigit()) && (to == n.length || !n[to].isLetterOrDigit())
                if (whole && nothingElse(n.substring(0, from).split(BAR).last()) && nothingElse(n.substring(to).split(BAR).first())) return true
                at = said.indexOf(title, at + 1)
            }
        }
        return false
    }

    /**
     * [p]'s name in English may tell that [name] is its trailer ("Ashes": "Kül"): a new title's, or one whose own year
     * stands there. An old one's is often its remake's too ("Resident Evil": "Ölümcül Deney" of 2002).
     */
    private fun englishCounts(p: Pick, name: String): Boolean {
        val year = p.year.toIntOrNull() ?: return false
        val today = java.util.Calendar.getInstance().apply { timeInMillis = now() }.get(java.util.Calendar.YEAR)
        return p.id > 0 && (year >= today - NEW_YEARS || YEAR.findAll(name).any { it.groupValues[1].toInt() == year })
    }

    private fun toSaved(f: Found): String = JSONObject()
        .put("k", f.key).put("o", f.origin.name).put("t", f.title).put("at", f.at)
        .apply { if (f.english.isNotEmpty()) put("e", f.english) }.toString()

    private fun fromSaved(text: String): Found? = try {
        val o = JSONObject(text)
        val key = o.optString("k")
        val origin = Origin.entries.firstOrNull { it.name == o.optString("o") }
        if (!YT.matches(key) || origin == null) null else Found(key, origin, o.optString("t"), o.optLong("at"), o.optString("e"))
    } catch (_: Exception) {
        null
    }

    private fun download(address: String): String? = try {
        http.newCall(Request.Builder().url(address).header("User-Agent", "LeXia").build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) null
            else {
                val bytes = body.byteStream().use { it.readNBytesCompat(MAX_BYTES + 1) }
                if (bytes.size > MAX_BYTES) null else String(bytes, Charsets.UTF_8)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun clearForTests() {
        synchronized(memory) { memory.clear() }
        synchronized(handedOut) { handedOut.clear() }
        synchronized(searchFilm) { searchFilm.clear() }
        try { disk?.edit()?.clear()?.commit() } catch (_: Exception) {}
    }

    /**
     * The trailer a film opens with, in this order: the add-on's Turkish-dubbed one, the film
     * list's dubbed one, the add-on's other Turkish one, the film list's Turkish-subtitled one, the
     * film's main trailer, and only when the film has none, the add-on's English one. [found] is
     * the add-on's answer (null when none yet), [bad] keys that would not play here.
     */
    fun choose(p: Pick, found: Found?, bad: Set<String> = emptySet()): String {
        OwnTrailers.of(p, bad)?.let { return it }
        fun ok(k: String?) = k != null && k.isNotBlank() && k !in bad && OwnTrailers.open(k)
        val label = { v: Video -> v.label.lowercase(TR) }
        val listDub = p.trailers.firstOrNull { v -> "dubla" in label(v) && "altyaz" !in label(v) && ok(v.key) }?.key
        val listSub = p.trailers.firstOrNull { v -> "altyaz" in label(v) && ok(v.key) }?.key
        val f = found?.takeIf { ok(it.key) }
        // What the film list itself says of the add-on's key, when it has it too.
        val listed = f?.let { x -> p.trailers.firstOrNull { it.key == x.key } }?.let { label(it) }
        val fDub = f != null && (f.language == "dub" || (listed != null && "dubla" in listed && "altyaz" !in listed))
        val key = when {
            fDub -> f!!.key
            ok(listDub) -> listDub!!
            f != null && f.turkish -> f.key
            ok(listSub) -> listSub!!
            ok(p.trailer) -> p.trailer
            else -> p.trailers.firstOrNull { ok(it.key) }?.key ?: f?.key
                // All that is left was refused the last time ([OwnTrailers.refused]): asked again, a refusal can pass.
                ?: (listOf(p.trailer) + p.trailers.map { it.key }).firstOrNull { it.isNotBlank() && it !in bad && !OwnTrailers.mine(it) }
                ?: p.trailer
        }
        if (f != null && key == f.key && listed == null && key != p.trailer) synchronized(handedOut) {
            handedOut[key] = p
            while (handedOut.size > 200) handedOut.remove(handedOut.keys.first())
        }
        if (f != null && key == f.key && f.origin == Origin.YOUTUBE_SEARCH) noteSearch(key, p)
        return OwnTrailers.best(key, bad)
    }
}
