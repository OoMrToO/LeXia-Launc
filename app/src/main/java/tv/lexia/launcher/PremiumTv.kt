package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/**
 * Premium kanallar: only the pay channels (sport, film and series, documentary, children) of the
 * channel add-on's Turkey list. The free channels the TV's own tuner shows (TRT, ATV, Show…) and the
 * looping "film channels" are left out. The many copies of a channel in the list ("BEIN SPORTS 1",
 * "BEIN SPORTS 1 HD", "4K TR: …") are one channel here; its copies are its back-up ways, best first.
 *
 * The list is read on a worker thread and kept in a file for [FRESH_MS]; the home screen shows the
 * kept list at once ([cached]). Links are asked for only when a channel is opened ([streams]): the
 * add-on hands out links for the address that asks, so they must come from the TV itself.
 */
internal object PremiumTv {
    const val ADDON = "https://tvvoo.stremio-italia.eu"
    private const val CATALOG = "vavoo_tv_tr"
    private const val FRESH_MS = 12 * 60 * 60_000L
    private const val PAGE = 100

    enum class Kind(val label: String, val color: Int, val line: String) {
        SPOR("Spor", 0xFF2FBF68.toInt(), "Maçlar canlı, kesintisiz."),
        FILM("Film-Dizi", 0xFFE5484D.toInt(), "Filmler ve diziler, hep yayında."),
        BELGESEL("Belgesel", 0xFFF5B942.toInt(), "Dünyayı evinden keşfet."),
        COCUK("Çocuk", 0xFF4AA3FF.toInt(), "Çocuklar için güvenli eğlence.")
    }

    /**
     * One pay channel LeXia knows: [logo] is a picture in assets/premium (white, transparent), or
     * null when there is none, and the channel's name is drawn as [markTop] over [markBig] instead.
     */
    class Brand(
        val key: String, val name: String, val kind: Kind, val logo: String?,
        val markTop: String, val markBig: String, val aliases: List<String>
    )

    /** One copy of a channel in the add-on's list: [id] asks for its links. */
    class Variant(val id: String, val raw: String, val rank: Int)

    class Channel(val brand: Brand, val number: Int, val variants: List<Variant>) {
        val key get() = brand.key
        val name get() = brand.name
        val kind get() = brand.kind
    }

    private fun b(key: String, name: String, kind: Kind, logo: String?, top: String, big: String, vararg aliases: String) =
        Brand(key, name, kind, logo, top, big, aliases.toList().ifEmpty { listOf(norm(name)) })

    /** The pay channels, in the order they are numbered. */
    val BRANDS: List<Brand> by lazy {
        listOf(
            b("bein1", "beIN Sports 1", Kind.SPOR, "bein-sports-1", "beIN", "SPORTS 1", "BEIN SPORTS 1", "BEIN 1"),
            b("bein2", "beIN Sports 2", Kind.SPOR, "bein-sports-2", "beIN", "SPORTS 2", "BEIN SPORTS 2"),
            b("bein3", "beIN Sports 3", Kind.SPOR, "bein-sports-3", "beIN", "SPORTS 3", "BEIN SPORTS 3"),
            b("bein4", "beIN Sports 4", Kind.SPOR, "bein-sports-4", "beIN", "SPORTS 4", "BEIN SPORTS 4"),
            b("bein5", "beIN Sports 5", Kind.SPOR, null, "beIN", "SPORTS 5", "BEIN SPORTS 5"),
            b("beinmax1", "beIN Sports Max 1", Kind.SPOR, null, "beIN SPORTS", "MAX 1", "BEIN SPORTS MAX 1"),
            b("beinmax2", "beIN Sports Max 2", Kind.SPOR, null, "beIN SPORTS", "MAX 2", "BEIN SPORTS MAX 2"),
            b("beinhaber", "beIN Sports Haber", Kind.SPOR, "bein-sports-haber", "beIN SPORTS", "HABER", "BEIN SPORTS HABER"),
            b("ssport", "S Sport", Kind.SPOR, "s-sport", "", "S SPORT", "S SPORT"),
            b("ssport2", "S Sport 2", Kind.SPOR, "s-sport-2", "", "S SPORT 2", "S SPORT 2"),
            b("ssportplus", "S Sport Plus", Kind.SPOR, null, "S SPORT", "PLUS", "S SPORT PLUS"),
            b("ssportplus1", "S Sport Plus 1", Kind.SPOR, null, "S SPORT PLUS", "1", "S SPORT PLUS 1"),
            b("ssportplus2", "S Sport Plus 2", Kind.SPOR, null, "S SPORT PLUS", "2", "S SPORT PLUS 2"),
            b("ssportplus3", "S Sport Plus 3", Kind.SPOR, null, "S SPORT PLUS", "3", "S SPORT PLUS 3"),
            b("ssportplus4", "S Sport Plus 4", Kind.SPOR, null, "S SPORT PLUS", "4", "S SPORT PLUS 4"),
            b("tivibu", "Tivibu Spor", Kind.SPOR, "tivibu-spor", "TİVİBU", "SPOR", "TIVIBU SPOR"),
            b("tivibu1", "Tivibu Spor 1", Kind.SPOR, "tivibu-spor-1", "TİVİBU", "SPOR 1", "TIVIBU SPOR 1"),
            b("tivibu2", "Tivibu Spor 2", Kind.SPOR, "tivibu-spor-2", "TİVİBU", "SPOR 2", "TIVIBU SPOR 2"),
            b("tivibu3", "Tivibu Spor 3", Kind.SPOR, "tivibu-spor-3", "TİVİBU", "SPOR 3", "TIVIBU SPOR 3"),
            b("tivibu4", "Tivibu Spor 4", Kind.SPOR, "tivibu-spor-4", "TİVİBU", "SPOR 4", "TIVIBU SPOR 4"),
            b("tivibu5", "Tivibu Spor 5", Kind.SPOR, null, "TİVİBU", "SPOR 5", "TIVIBU SPOR 5"),
            b("exxen1", "Exxen Spor 1", Kind.SPOR, null, "EXXEN", "SPOR 1", "EXXEN SPOR 1"),
            b("exxen2", "Exxen Spor 2", Kind.SPOR, null, "EXXEN", "SPOR 2", "EXXEN SPOR 2"),
            b("exxen3", "Exxen Spor 3", Kind.SPOR, null, "EXXEN", "SPOR 3", "EXXEN SPOR 3"),
            b("tabii", "Tabii Spor", Kind.SPOR, null, "tabii", "SPOR", "TABII SPOR"),
            b("tabii1", "Tabii Spor 1", Kind.SPOR, null, "tabii", "SPOR 1", "TABII SPOR 1"),
            b("tabii2", "Tabii Spor 2", Kind.SPOR, null, "tabii", "SPOR 2", "TABII SPOR 2"),
            b("tabii3", "Tabii Spor 3", Kind.SPOR, null, "tabii", "SPOR 3", "TABII SPOR 3"),
            b("tabii4", "Tabii Spor 4", Kind.SPOR, null, "tabii", "SPOR 4", "TABII SPOR 4"),
            b("tabii5", "Tabii Spor 5", Kind.SPOR, null, "tabii", "SPOR 5", "TABII SPOR 5"),
            b("tabii6", "Tabii Spor 6", Kind.SPOR, null, "tabii", "SPOR 6", "TABII SPOR 6"),
            b("sporsmart", "Spor Smart", Kind.SPOR, "spor-smart", "", "SPOR SMART", "SPOR SMART"),
            b("sporsmart2", "Spor Smart 2", Kind.SPOR, "spor-smart-2", "", "SPOR SMART 2", "SPOR SMART 2"),
            b("eurosport1", "Eurosport 1", Kind.SPOR, "eurosport-1", "", "EUROSPORT 1", "EUROSPORT 1"),
            b("eurosport2", "Eurosport 2", Kind.SPOR, "eurosport-2", "", "EUROSPORT 2", "EUROSPORT 2"),
            b("nbatv", "NBA TV", Kind.SPOR, null, "", "NBA TV", "NBA TV"),
            b("fbtv", "FB TV", Kind.SPOR, "fb-tv", "", "FB TV", "FB TV"),

            b("beinpremiere", "beIN Movies Premiere", Kind.FILM, null, "beIN MOVIES", "PREMIERE", "BEIN MOVIES PREMIERE"),
            b("beinpremiere2", "beIN Movies Premiere 2", Kind.FILM, null, "beIN MOVIES", "PREMIERE 2", "BEIN MOVIES PREMIERE 2"),
            b("beinaction", "beIN Movies Action", Kind.FILM, null, "beIN MOVIES", "ACTION", "BEIN MOVIES ACTION"),
            b("beinaction2", "beIN Movies Action 2", Kind.FILM, null, "beIN MOVIES", "ACTION 2", "BEIN MOVIES ACTION 2"),
            b("beinstars", "beIN Movies Stars", Kind.FILM, null, "beIN MOVIES", "STARS", "BEIN MOVIES STARS"),
            b("beinturk", "beIN Movies Türk", Kind.FILM, null, "beIN MOVIES", "TÜRK", "BEIN MOVIES TURK"),
            b("beinbox1", "beIN Box Office 1", Kind.FILM, null, "beIN", "BOX OFFICE 1", "BEIN BOX OFFICE 1", "DREAM BEIN OFFICE 1"),
            b("beinbox2", "beIN Box Office 2", Kind.FILM, null, "beIN", "BOX OFFICE 2", "BEIN BOX OFFICE 2", "DREAM BEIN OFFICE 2"),
            b("beinseries1", "beIN Series 1", Kind.FILM, null, "beIN", "SERIES 1", "BEIN SERIES 1"),
            b("beinseries2", "beIN Series 2", Kind.FILM, null, "beIN", "SERIES 2", "BEIN SERIES 2"),
            b("beinseries3", "beIN Series 3", Kind.FILM, null, "beIN", "SERIES 3", "BEIN SERIES 3"),
            b("beinseries4", "beIN Series 4", Kind.FILM, null, "beIN", "SERIES 4", "BEIN SERIES 4"),
            b("beindrama", "beIN Series Drama", Kind.FILM, null, "beIN SERIES", "DRAMA", "BEIN SERIES DRAMA"),
            b("mstr", "MovieSmart Türk", Kind.FILM, "moviesmart-turk", "MOVIESMART", "TÜRK", "MOVIESMART TURK"),
            b("msclassic", "MovieSmart Classic", Kind.FILM, "moviesmart-classic", "MOVIESMART", "CLASSIC", "MOVIESMART CLASSIC"),
            b("dsmax", "DiziSmart Max", Kind.FILM, "dizismart-max", "DİZİSMART", "MAX", "DIZISMART MAX"),
            b("dspremium", "DiziSmart Premium", Kind.FILM, "dizismart-premium", "DİZİSMART", "PREMIUM", "DIZISMART PREMIUM"),
            b("showmax", "ShowMax", Kind.FILM, "showmax", "", "SHOWMAX", "SHOWMAX", "SHOW MAX"),
            b("exxentv", "Exxen TV", Kind.FILM, "exxen", "", "EXXEN", "EXXEN TV"),
            b("fx", "FX", Kind.FILM, "fx", "", "FX", "FX"),
            b("foxcrime", "Fox Crime", Kind.FILM, null, "FOX", "CRIME", "FOX CRIME"),
            b("epicdrama", "Epic Drama", Kind.FILM, "epic-drama", "EPIC", "DRAMA", "EPIC DRAMA"),

            b("discovery", "Discovery Channel", Kind.BELGESEL, "discovery", "", "DISCOVERY", "DISCOVERY CHANNEL"),
            b("dscience", "Discovery Science", Kind.BELGESEL, null, "DISCOVERY", "SCIENCE", "DISCOVERY SCIENCE"),
            b("dworld", "Discovery World", Kind.BELGESEL, null, "DISCOVERY", "WORLD", "DISCOVERY WORLD"),
            b("id", "Investigation Discovery", Kind.BELGESEL, "id", "", "ID", "INVESTIGATION DISCOVERY", "DISCOVERY ID"),
            b("natgeo", "National Geographic", Kind.BELGESEL, "natgeo", "NATIONAL", "GEOGRAPHIC", "NATIONAL GEOGRAPHIC", "NAT GEO"),
            b("natgeowild", "Nat Geo Wild", Kind.BELGESEL, "natgeo-wild", "NAT GEO", "WILD", "NAT GEO WILD", "NATIONAL GEOGRAPHIC WILD"),
            b("history", "History", Kind.BELGESEL, null, "", "HISTORY", "HISTORY"),
            b("viasathistory", "Viasat History", Kind.BELGESEL, "viasat-history", "VIASAT", "HISTORY", "VIASAT HISTORY"),
            b("bbcearth", "BBC Earth", Kind.BELGESEL, "bbc-earth", "BBC", "EARTH", "BBC EARTH"),
            b("animalplanet", "Animal Planet", Kind.BELGESEL, null, "ANIMAL", "PLANET", "ANIMAL PLANET"),
            b("lovenature", "Love Nature", Kind.BELGESEL, "love-nature", "LOVE", "NATURE", "LOVE NATURE"),
            b("davinci", "Da Vinci", Kind.BELGESEL, "da-vinci", "", "DA VINCI", "DA VINCI"),
            b("docubox", "Docubox", Kind.BELGESEL, null, "", "DOCUBOX", "DOCUBOX"),
            b("beingurme", "beIN Gurme", Kind.BELGESEL, null, "beIN", "GURME", "BEIN GURME"),
            b("beiniz", "beIN İZ", Kind.BELGESEL, null, "beIN", "İZ", "BEIN IZ"),
            b("yaban", "Yaban TV", Kind.BELGESEL, null, "", "YABAN TV", "YABAN TV", "YABAN"),
            b("avtv", "Av TV", Kind.BELGESEL, null, "", "AV TV", "AV TV"),

            b("cartoon", "Cartoon Network", Kind.COCUK, "cartoon-network", "CARTOON", "NETWORK", "CARTOON NETWORK"),
            b("boomerang", "Boomerang", Kind.COCUK, null, "", "BOOMERANG", "BOOMERANG"),
            b("cartoonito", "Cartoonito", Kind.COCUK, null, "", "CARTOONITO", "CARTOONITO"),
            b("disney", "Disney Channel", Kind.COCUK, null, "DISNEY", "CHANNEL", "DISNEY CHANNEL"),
            b("disneyjr", "Disney Junior", Kind.COCUK, "disney-jr", "DISNEY", "JUNIOR", "DISNEY JR", "DISNEY JUNIOR"),
            b("disneyxd", "Disney XD", Kind.COCUK, null, "DISNEY", "XD", "DISNEY XD"),
            b("nickelodeon", "Nickelodeon", Kind.COCUK, null, "", "NICKELODEON", "NICKELODEON"),
            b("nickjr", "Nick Jr", Kind.COCUK, "nick-jr", "NICK", "JR", "NICK JR", "NICK JUNIOR"),
            b("nicktoons", "Nicktoons", Kind.COCUK, "nicktoons", "", "NICKTOONS", "NICKTOONS"),
            b("babytv", "BabyTV", Kind.COCUK, "babytv", "", "BABY TV", "BABY TV", "BABYTV"),
            b("cocuksmart", "Çocuk Smart", Kind.COCUK, "cocuk-smart", "ÇOCUK", "SMART", "COCUK SMART", "SMART COCUK")
        )
    }

    private val byAlias: Map<String, Brand> by lazy {
        val m = HashMap<String, Brand>()
        for (b in BRANDS) for (a in b.aliases) m[a] = b
        m
    }

    private val TR = Locale("tr", "TR")
    private val PREFIX = Regex("^(?:4K |FHD |HD )?TR:\\s*")
    private val PARENS = Regex("\\([^)]*\\)")
    private val TAGS = Regex("\\b(?:UHD|FHD|HD|SD|4K|8K|HEVC|H265|RAW|50 FPS|720P|1080P|MAC SAATI|MACZAMANI)\\b")

    /**
     * The add-on's name of a copy as LeXia compares it: "4K TR: BEIN SPORTS 1 HD (1)" → "BEIN SPORTS 1",
     * "S-SPORT+2 MAC SAATI" → "S SPORT PLUS 2", "TIVIBUSPOR 3 FHD" → "TIVIBU SPOR 3".
     */
    fun norm(raw: String): String {
        var n = raw.uppercase(TR)
            .replace('İ', 'I').replace('Ç', 'C').replace('Ş', 'S').replace('Ğ', 'G').replace('Ü', 'U').replace('Ö', 'O')
            .trim()
        n = PREFIX.replace(n, "")
        n = PARENS.replace(n, " ")
        n = n.replace("S-SPORTS", "S SPORT").replace("S-SPORT", "S SPORT")
            .replace(Regex("S SPORT ?\\+ ?(\\d)"), "S SPORT PLUS $1")
            .replace("TIVIBUSPOR SPOR", "TIVIBU SPOR").replace("TIVIBUSPOR", "TIVIBU SPOR")
            .replace(Regex("EUROSPORT(\\d)"), "EUROSPORT $1")
            .replace("BEIN SPOTS", "BEIN SPORTS").replace(Regex("BEIN SPORTS(\\d)"), "BEIN SPORTS $1")
            .replace(Regex("EXXEN (?:TV )?SPOR(?:TS)? "), "EXXEN SPOR ")
        n = TAGS.replace(n, " ")
        n = n.replace("+", " ").replace(Regex("\\s+"), " ").trim()
        n = n.replace(Regex("^S SPORT 1$"), "S SPORT").replace(Regex("^TIVIBU SPOR SPOR$"), "TIVIBU SPOR")
        return n
    }

    /** How good a copy looks by its name: sharper first, a raw or HEVC copy (heavy for the TV) last. */
    fun rank(raw: String): Int {
        val u = raw.uppercase(TR)
        var r = 0
        if (Regex("\\b(?:UHD|4K|FHD)\\b").containsMatchIn(u.replace(PREFIX, ""))) r += 2
        if (Regex("\\bHD\\b").containsMatchIn(u)) r += 1
        if (Regex("\\bSD\\b|360P|480P").containsMatchIn(u)) r -= 2
        if (Regex("HEVC|H265|\\bRAW\\b").containsMatchIn(u)) r -= 1
        return r
    }

    /** A copy that is a raw match feed, not the channel: left out. */
    private fun isFeed(raw: String) = raw.uppercase(TR).contains("FEED")

    /** The brand a copy belongs to, or null (a free channel, a looping film channel…). */
    fun brandOf(raw: String): Brand? = if (isFeed(raw)) null else byAlias[norm(raw)]

    /** The pay channels found in [rows] (add-on id to name), numbered in [BRANDS]' order. */
    fun build(rows: List<Pair<String, String>>): List<Channel> {
        val found = LinkedHashMap<String, MutableList<Variant>>()
        for ((id, raw) in rows) {
            val b = brandOf(raw) ?: continue
            found.getOrPut(b.key) { ArrayList() }.add(Variant(id, raw, rank(raw)))
        }
        var number = 0
        return BRANDS.mapNotNull { b ->
            val v = found[b.key] ?: return@mapNotNull null
            number++
            Channel(b, number, v.distinctBy { it.id }.sortedByDescending { it.rank })
        }
    }

    // ---- The list, kept on disk ----

    @Volatile private var channels: List<Channel>? = null
    @Volatile private var loadedAt = 0L
    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, "premium_tv.json")

    /** The kept list without the internet (empty before the first load). Reads a file: not on the main thread. */
    fun cached(ctx: Context): List<Channel> {
        channels?.let { return it }
        synchronized(lock) {
            channels?.let { return it }
            val list = try {
                val o = JSONObject(file(ctx).readText())
                loadedAt = o.optLong("at")
                build(rowsOf(o.optJSONArray("rows")))
            } catch (e: Exception) {
                emptyList()
            }
            channels = list
            return list
        }
    }

    fun fresh(): Boolean = loadedAt > 0 && System.currentTimeMillis() - loadedAt in 0 until FRESH_MS

    private fun rowsOf(a: JSONArray?): List<Pair<String, String>> {
        if (a == null) return emptyList()
        val out = ArrayList<Pair<String, String>>(a.length())
        for (i in 0 until a.length()) {
            val r = a.optJSONArray(i) ?: continue
            out.add(r.optString(0) to r.optString(1))
        }
        return out
    }

    /**
     * Reads the add-on's whole Turkey list (a page at a time) and keeps its pay channels. On a failed
     * read the kept list stays. Network: never on the main thread.
     */
    fun load(ctx: Context): List<Channel> {
        val kept = cached(ctx)
        if (fresh() && kept.isNotEmpty()) return kept
        val rows = ArrayList<Pair<String, String>>()
        var skip = 0
        while (skip < 3000) {
            val body = Net.get("$ADDON/catalog/tv/$CATALOG" + (if (skip > 0) "/skip=$skip" else "") + ".json") ?: break
            val metas = try { JSONObject(body).optJSONArray("metas") } catch (e: Exception) { null } ?: break
            for (i in 0 until metas.length()) {
                val m = metas.optJSONObject(i) ?: continue
                val id = m.optString("id"); val name = m.optString("name")
                // Only the pay channels' copies are kept on disk.
                if (id.isNotBlank() && brandOf(name) != null) rows.add(id to name)
            }
            if (metas.length() < PAGE) break
            skip += metas.length()
        }
        val list = build(rows)
        if (list.isEmpty()) return kept
        synchronized(lock) {
            try {
                val a = JSONArray()
                rows.forEach { (id, n) -> a.put(JSONArray().put(id).put(n)) }
                val tmp = File(ctx.filesDir, "premium_tv.json.tmp")
                tmp.writeText(JSONObject().put("at", System.currentTimeMillis()).put("rows", a).toString())
                tmp.renameTo(file(ctx))
            } catch (e: Exception) {
            }
            loadedAt = System.currentTimeMillis()
            channels = list
        }
        return list
    }

    fun byKey(key: String): Channel? = channels?.firstOrNull { it.key == key }

    // ---- Opening a channel ----

    /** One link to try: [url] with the [headers] the add-on asks for. */
    class Way(val url: String, val headers: Map<String, String>, val label: String)

    /** The links of one copy, in the add-on's order. Network: not on the main thread. */
    fun streams(v: Variant): List<Way> {
        val id = URLEncoder.encode(v.id, "UTF-8").replace("+", "%20")
        val body = Net.get("$ADDON/stream/tv/$id.json") ?: return emptyList()
        return try {
            val a = JSONObject(body).optJSONArray("streams") ?: return emptyList()
            (0 until a.length()).mapNotNull { i ->
                val s = a.optJSONObject(i) ?: return@mapNotNull null
                val url = s.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val h = HashMap<String, String>()
                s.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { r ->
                    r.keys().forEach { k -> h[k] = r.optString(k) }
                }
                Way(url, h, s.optString("title").ifBlank { s.optString("name") })
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Every way of [ch], copy by copy, best copy first; [skip] ways already tried are left out. */
    fun ways(ch: Channel, skip: Set<String> = emptySet()): Sequence<Way> = sequence {
        for (v in ch.variants) for (w in streams(v)) if (w.url !in skip) yield(w)
    }

    // ---- Kept between visits ----

    private const val PREFS = "lexia_premium"

    /** The channel played last, so the row starts there. */
    fun lastKey(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("premiumLast", "").orEmpty()

    fun setLast(ctx: Context, key: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("premiumLast", key).apply()
    }
}
