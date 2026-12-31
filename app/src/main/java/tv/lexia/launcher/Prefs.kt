package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Launcher settings, stored on the device. */
class Prefs(ctx: Context) {
    companion object {
        private val OWN_LOOK = Regex("^/[A-Za-z0-9_-]+\\.(jpg|jpeg|png)$")

        /** The old "recent" films setting was looked for in this run (see [recent]). */
        @Volatile private var recentMoved = false

        val HERO_KINDS = listOf("picks", "cinema", "platform")
        /** 0 morning (5–12), 1 afternoon (12–17), 2 evening (17–22), 3 night. */
        fun daySlot(hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)): Int = when (hour) {
            in 5..11 -> 0
            in 12..16 -> 1
            in 17..21 -> 2
            else -> 3
        }

        /** Every genre the film list knows, in Turkish (the names TMDB gives). */
        val GENRES = listOf(
            "Aksiyon", "Macera", "Animasyon", "Komedi", "Suç", "Belgesel", "Dram", "Aile",
            "Fantastik", "Tarih", "Korku", "Müzik", "Gizem", "Romantik", "Bilim-Kurgu", "Gerilim", "Savaş", "Vahşi Batı"
        )

        /** Rows below the apps: id to name, in their default order. */
        val ROWS = linkedMapOf(
            "special" to "Özel gün filmleri",
            "foryou" to "Senin için",
            "own1" to "Kendi satırın 1",
            "own2" to "Kendi satırın 2",
            "own3" to "Kendi satırın 3",
            "follow" to "Takip ettiklerin",
            "platnew" to "Platformlara yeni gelenler",
            "top" to "Top 10 film",
            "tv" to "Top 10 dizi",
            "netflix" to "Netflix Türkiye'de en çok izlenenler",
            "cinema" to "Şu an sinemalarda",
            "soon" to "Yakında vizyonda",
            "bday" to "Bugün yaş günü",
            "g1" to "Sana göre 1. tür",
            "g2" to "Sana göre 2. tür",
            "g3" to "Sana göre 3. tür",
            "local" to "Yerli yapımlar",
            "like" to "Beğendiklerine benzer",
            "cont" to "Devam et",
            "season" to "Yeni sezonlar",
            "plat" to "Platformlar",
            "recent" to "Son baktıkların",
            "mylists" to "Kendi listelerin",
            "list" to "Listem"
        )
    }

    private val p = ctx.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /**
     * Lists kept as JSON text (Listem, reminders, likes…) are read in many places, some once per
     * card: the text is parsed once and kept while it stays the very same text (SharedPreferences
     * hands back the same String until the setting is written), so nothing can go stale.
     */
    private object Parsed {
        private val memo = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Any>>()

        @Suppress("UNCHECKED_CAST")
        fun <T : Any> of(key: String, raw: String, parse: (String) -> T): T {
            memo[key]?.let { (text, value) -> if (text === raw) return value as T }
            return parse(raw).also { memo[key] = raw to it }
        }
    }

    private fun picks(key: String, raw: String?): List<Pick> = Parsed.of(key, raw ?: "[]") { text ->
        try {
            Pick.all(JSONArray(text))
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun genreMap(key: String): Map<String, List<String>> = Parsed.of(key, p.getString(key, "{}") ?: "{}") { text ->
        try {
            val o = JSONObject(text)
            o.keys().asSequence().associateWith { k ->
                val a = o.getJSONArray(k)
                (0 until a.length()).map { a.getString(it) }
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** A key-to-time record ("contOff", "listAdded", "used"). */
    private fun times(key: String): Map<String, Long> = Parsed.of(key, p.getString(key, "{}") ?: "{}") { text ->
        try {
            val o = JSONObject(text)
            o.keys().asSequence().associateWith { o.getLong(it) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun bool(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun putBool(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()
    private fun int(k: String, d: Int) = p.getInt(k, d)
    private fun putInt(k: String, v: Int) = p.edit().putInt(k, v).apply()
    private fun str(k: String) = p.getString(k, "") ?: ""
    private fun putStr(k: String, v: String) = p.edit().putString(k, v).apply()

    // Films
    var showPicks: Boolean get() = bool("picks", true); set(v) = putBool("picks", v)
    var autoRotate: Boolean get() = bool("rotate", true); set(v) = putBool("rotate", v)
    /** Seconds between films. */
    var rotateSec: Int get() = int("rotateSec", 15); set(v) = putInt("rotateSec", v)
    /** Preferred genres; empty means all. */
    var genres: Set<String>
        get() = HashSet(p.getStringSet("genres", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("genres", HashSet(v)).apply()

    // Look
    /** "film" shows film pictures, "plain" a calm gradient. */
    var background: String get() = p.getString("bg", "film") ?: "film"; set(v) = putStr("bg", v)
    /** 0 small, 1 medium, 2 large. */
    var cardSize: Int get() = int("card", 1); set(v) = putInt("card", v)
    var greet: Boolean get() = bool("greet", true); set(v) = putBool("greet", v)
    var name: String get() = str("name"); set(v) = putStr("name", v)

    /** Where addresses are looked up: 0 the TV's own DNS, 1 Cloudflare, 2 Google (over HTTPS). */
    var dnsMode: Int get() = int("dnsMode", 0); set(v) = putInt("dnsMode", v)
    var clock24: Boolean get() = bool("clock24", true); set(v) = putBool("clock24", v)
    var weather: Boolean get() = bool("weather", true); set(v) = putBool("weather", v)
    /** Faint rain or snow over the picture when it rains or snows outside. */
    /** The home screen's film turns into its trailer, without sound, after a few seconds. */
    var heroTrailer: Boolean get() = bool("heroTrailer", true); set(v) = putBool("heroTrailer", v)
    /** Keşfet's poster that opens sideways plays its trailer inside; as [heroTrailer] until one of the two is chosen. */
    var cardTrailer: Boolean get() = bool("cardTrailer", heroTrailer); set(v) = putBool("cardTrailer", v)
    /** The home screen's trailer: its sound comes up softly once the film has stayed a few seconds. */
    var heroTrailerSound: Boolean get() = bool("heroTrailerSound", true); set(v) = putBool("heroTrailerSound", v)
    var ambience: Boolean get() = bool("ambience", true); set(v) = putBool("ambience", v)
    /** "Şu an sinemalarda" and "Yakında vizyonda" rows. */
    /** Chosen city; empty means detect from the connection. */
    var city: String get() = str("city"); set(v) = putStr("city", v)
    var cityLat: Float get() = p.getFloat("lat", 0f); set(v) = p.edit().putFloat("lat", v).apply()
    var cityLon: Float get() = p.getFloat("lon", 0f); set(v) = p.edit().putFloat("lon", v).apply()

    // Screensaver: minutes, 0 = off
    var saverMin: Int get() = int("saverMin", 5); set(v) = putInt("saverMin", v)
    /** What the screensaver shows: "cinema" (in cinemas + coming soon) or "picks" (today's films). */
    var saverContent: String get() = p.getString("saverContent", "mix") ?: "mix"; set(v) = putStr("saverContent", v)
    /**
     * Minutes the film screensaver keeps the screen on before the TV's own saver and sleep take over;
     * 0 = leave it to the TV, -1 = until a remote key is pressed (kullanıcı, 26 Aralık: Google's came after an hour).
     */
    var saverHoldMin: Int get() = int("saverHold", -1); set(v) = putInt("saverHold", v)
    /** Screensaver clock: 0 hidden, 1 normal, 2 large. */
    var saverClock: Int get() = int("saverClock", 1); set(v) = putInt("saverClock", v)
    /** Weather next to the screensaver clock. */
    var saverWeather: Boolean get() = bool("saverWeather", true); set(v) = putBool("saverWeather", v)
    /** Seconds between films in the screensaver. */
    var saverSec: Int get() = int("saverSec", 20); set(v) = putInt("saverSec", v)
    /** The screensaver's trailers: 0 silent, 1 the volume key brings the sound in, 2 with sound. */
    var saverSound: Int get() = int("saverSound", 1); set(v) = putInt("saverSound", v)

    /**
     * The remote's coloured keys on the home screen: "night" (Sinema Gecesi), "bell", "history",
     * "explore", "search", "apps", "calendar" or "none".
     */
    fun colorKey(color: String): String = when (color) {
        "red" -> str("keyRed").ifEmpty { "night" }
        "green" -> str("keyGreen").ifEmpty { "resume" }
        "yellow" -> str("keyYellow").ifEmpty { "history" }
        else -> str("keyBlue").ifEmpty { "explore" }
    }

    fun setColorKey(color: String, action: String) = when (color) {
        "red" -> putStr("keyRed", action)
        "green" -> putStr("keyGreen", action)
        "yellow" -> putStr("keyYellow", action)
        else -> putStr("keyBlue", action)
    }

    /** Screensaver look: "trailers" (silent trailer marathon, half an hour, then pictures) or "stills" (pictures). */
    var saverStyle: String get() = str("saverStyle").ifEmpty { "trailers" }; set(v) = putStr("saverStyle", v)
    /** Screensaver trailers shown lately: film key → when it may come again (SaverMemory). */
    var saverSeen: String get() = str("saverSeen"); set(v) = putStr("saverSeen", v)
    /** Nightly sleep time as minutes after midnight; -1 = off. */
    var nightSleep: Int get() = int("nightSleep", -1); set(v) = putInt("nightSleep", v)

    // Feel
    /** Soft tick when moving with the remote. */
    var navSound: Boolean get() = bool("navSound", true); set(v) = putBool("navSound", v)
    /**
     * Sounds: "cinema" (31 Aralık, the owner's choice: deep, in a hall, with open, back and add sounds of its own), "soft"
     * and "classic" (the older ticks). Off is [navSound] false. A key of its own, so the new one is on for whoever had the older.
     */
    var soundTone: String get() = p.getString("soundTone", "cinema") ?: "cinema"; set(v) = putStr("soundTone", v)
    /** Light mode: no blur, tilt, light sweep, Ken Burns or rain/snow, for slower TVs. */
    var lite: Boolean get() = bool("lite", false); set(v) = putBool("lite", v)
    /** The light-mode suggestion for TVs with little memory was shown (once). */
    var liteAsked: Boolean get() = bool("liteAsked", false); set(v) = putBool("liteAsked", v)

    /** Sites the owner asked not to be offered on the source page (their names as it shows them; compared without case). */
    var sitesOff: Set<String>
        get() = HashSet(p.getStringSet("sitesOff", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("sitesOff", HashSet(v)).apply()

    // Apps
    var hidden: Set<String>
        get() = HashSet(p.getStringSet("hidden", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("hidden", HashSet(v)).apply()
    // "recent" was this switch long before the "Son baktıkların" row; test builds 188–196 wrote the
    // film list under the same name, which made this read crash. Read it only if it is still a switch.
    var recentFirst: Boolean get() = try { p.getBoolean("recent", false) } catch (_: ClassCastException) { false }; set(v) = putBool("recent", v)
    /** App shelf order: "manual" (yours), "recent" (last opened first), "time" (what you open at this hour). */
    var appSort: String
        get() = p.getString("appSort", null) ?: if (recentFirst) "recent" else "manual"
        set(v) = putStr("appSort", v)

    /** Opens per app in each part of the day: key to counts for morning, afternoon, evening, night. */
    fun usage(): Map<String, IntArray> = try {
        val o = JSONObject(p.getString("usage", "{}") ?: "{}")
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k)
            IntArray(4) { a.optInt(it) }
        }
    } catch (e: Exception) {
        emptyMap()
    }
    /** App key opened when the TV starts; empty = none. */
    var startApp: String get() = str("startApp"); set(v) = putStr("startApp", v)
    var lastBoot: Long get() = p.getLong("lastBoot", 0); set(v) = p.edit().putLong("lastBoot", v).apply()
    var order: List<String>
        get() = str("order").split("\n").filter { it.isNotEmpty() }
        set(v) = putStr("order", v.joinToString("\n"))

    /** Order of the rows below the apps; unknown ids dropped, new ones added at the end. */
    var rowOrder: List<String>
        get() {
            // Asked many times for each row the remote passes: worked out once per change of what it is made of.
            val raw = str("rowOrder")
            val own = ownRows
            val series = !bool("rowsByHand", false) && bool("seriesHabit", false)
            rowsKept?.takeIf { it.raw == raw && it.own === own && it.series == series }?.let { return it.order }
            return rowsInOrder(raw, own.keys, series).also { rowsKept = RowsKept(raw, own, series, it) }
        }
        set(v) {
            putStr("rowOrder", v.joinToString(","))
            putBool("rowsByHand", true)
        }

    private class RowsKept(val raw: String, val own: Any, val series: Boolean, val order: List<String>)
    @Volatile private var rowsKept: RowsKept? = null

    private fun rowsInOrder(raw: String, own: Set<String>, series: Boolean): List<String> {
        val list = raw.split(",").filter { it in ROWS }.distinct().toMutableList()
        // Rows added in a later version go where they sit by default (before Listem), not last.
        val all = ROWS.keys.toList()
        for ((i, id) in all.withIndex()) {
            if (id in list) continue
            val after = all.drop(i + 1).firstOrNull { it in list }
            if (after == null) list.add(id) else list.add(list.indexOf(after), id)
        }
        // "Kendi satırın" places with nothing in them are no rows.
        list.removeAll { it in OwnRows.SLOTS && it !in own }
        // Mostly series lately (seriesHabit): "Top 10 dizi" goes above "Top 10 film", until rows are set by hand.
        val top = list.indexOf("top")
        val tv = list.indexOf("tv")
        if (series && top in 0 until tv) {
            list[top] = "tv"
            list[tv] = "top"
        }
        return list
    }

    /** Of the last titles played, most were series: the home leads with series (see [rowOrder]). */
    var seriesHabit: Boolean get() = bool("seriesHabit", false); set(v) = putBool("seriesHabit", v)

    var hiddenRows: Set<String>
        get() {
            val set = HashSet(p.getStringSet("hiddenRows", emptySet()) ?: emptySet())
            // "Yarım kalanlar" came later and starts hidden (Ayarlar › Satırlar turns it on), once.
            if (!bool("contRowAdded", false)) {
                set.add("cont")
                p.edit().putStringSet("hiddenRows", HashSet(set)).putBoolean("contRowAdded", true).apply()
            }
            // "Sinema köşesi" was kept apart from the rows it hides: it is the same two rows now, once.
            if (!bool("cinema", true)) {
                set += listOf("cinema", "soon")
                p.edit().putStringSet("hiddenRows", HashSet(set)).remove("cinema").apply()
            }
            return set
        }
        set(v) = p.edit().putStringSet("hiddenRows", HashSet(v)).apply()

    /**
     * The Apple TV home (once): "Yarım kalanlar" on and first; "Platformlar" (new) goes right
     * after it. Later changes in Ayarlar › Satırlar stay as the owner sets them.
     */
    fun homeV2() {
        if (bool("homeV2", false)) return
        val hidden = hiddenRows.toMutableSet()
        hidden.remove("cont")
        hiddenRows = hidden
        val order = rowOrder.filter { it != "cont" && it != "plat" }
        // Not by hand: the home's own first order.
        putStr("rowOrder", (listOf("cont", "plat") + order).joinToString(","))
        putBool("homeV2", true)
    }

    /** The new home (once, 31 Aralık): the apps go to the drawer on the left, their standard place from now on. */
    fun homeV3() {
        if (bool("homeV3", false)) return
        appsSide = true
        putBool("homeV3", true)
    }

    fun toggleRow(id: String) {
        val h = hiddenRows.toMutableSet()
        if (!h.remove(id)) h.add(id)
        hiddenRows = h
    }

    /** Moves row [id] by [d] places (negative = up). */
    fun moveRow(id: String, d: Int) {
        val o = rowOrder.toMutableList()
        val i = o.indexOf(id)
        val n = i + d
        if (i < 0 || n < 0 || n >= o.size) return
        o.removeAt(i)
        o.add(n, id)
        rowOrder = o
    }

    /** Apps on the home screen; null until [Apps.favorites] sets them up from the TV apps. */
    var favorites: Set<String>?
        get() = if (p.contains("fav")) HashSet(p.getStringSet("fav", emptySet()) ?: emptySet()) else null
        set(v) = if (v == null) p.edit().remove("fav").apply() else p.edit().putStringSet("fav", HashSet(v)).apply()
    /** TV apps already seen, so a newly installed one is added to the favourites once. */
    var knownTv: Set<String>
        get() = HashSet(p.getStringSet("knownTv", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("knownTv", HashSet(v)).apply()

    fun toggleFavorite(key: String) {
        val f = (favorites ?: emptySet()).toMutableSet()
        if (!f.remove(key)) f.add(key)
        favorites = f
    }

    /** Apps in a panel at the left edge instead of a row under the film. */
    var appsSide: Boolean get() = bool("appsSide", true); set(v) = putBool("appsSide", v)
    /** Open LeXia when the TV starts, for boxes that start their own home screen. */
    var bootOpen: Boolean get() = bool("bootOpen", true); set(v) = putBool("bootOpen", v)
    /**
     * Test TV: gets every new build at once, before the owner releases it to everyone (admin page ›
     * Yayın). Switched on by pressing OK seven times on Ayarlar › Hakkında › Yüklü sürüm.
     */
    var tester: Boolean get() = bool("tester", false); set(v) = putBool("tester", v)
    /** Trailers play inside LeXia (YouTube's embedded player) instead of the YouTube app. */
    var trailerInApp: Boolean get() = bool("trailerInApp", true); set(v) = putBool("trailerInApp", v)
    /** Trailers play in LeXia's own player, without YouTube's page; the embedded player is the fallback. */
    var trailerNative: Boolean get() = bool("trailerNative", true); set(v) = putBool("trailerNative", v)
    /** Ayarlar › Fragman kalitesi: the tallest trailer picture, 720, 1080 (default) or 2160 (4K, with HDR on an HDR screen). */
    /** "Fragman kalitesi" for every trailer: 720, 1080, 1440 (2K, the default) or 2160 (4K, the trailer page only). */
    var trailerRes: Int get() = int("trailerRes", 1440); set(v) = putInt("trailerRes", v)
    /** Sound to start a film with: "" the TV's language, "orig" whatever the file puts first, or a language code. */
    var playAudioLang: String get() = str("playAudioLang"); set(v) = putStr("playAudioLang", v)
    /** Subtitles to start a film with: "" the TV's language, "off" none, or a language code. */
    var playSubLang: String get() = str("playSubLang"); set(v) = putStr("playSubLang", v)
    /** No subtitles when the sound is already in the subtitle language. */
    var playSubSmart: Boolean get() = bool("playSubSmart", true); set(v) = putBool("playSubSmart", v)
    /** "Filme göre ses" (21 Aralık): the film's own character in the sound (wide, dialogue); off by default. */
    var playSoundCharacter: Boolean get() = bool("playSoundCharacter", false); set(v) = putBool("playSoundCharacter", v)
    /** "TV hoparlörü modu" (22 Aralık): the film's sound fitted to the TV's own small speakers; off by default. */
    var playSpeakerMode: Boolean get() = bool("playSpeakerMode", false); set(v) = putBool("playSpeakerMode", v)
    /** "Salon hissi" (26 Aralık): a hall of the film's kind around its music and effects; never chosen, as "Sinema" has it. */
    var playHall: Boolean get() = bool("playHall", playSpeakerMode && playSoundCharacter); set(v) = putBool("playHall", v)
    /** "Ses çıkışı" (26 Aralık): "" as the TV tells, "speaker" the TV's own speakers whatever it tells (read by `LeXiaSoundPath`). */
    var playSoundOut: String get() = str("playSoundOut"); set(v) = putStr("playSoundOut", v)
    /** "Oynat" starts the most fitting source by itself; the source list is one Back away. */
    /** Ayarlar › Oynatma: the Nuvio provider asked first, and played without a list ("" = none). */
    var favSource: String get() = str("favSource"); set(v) = putStr("favSource", v)
    var favSourceName: String get() = str("favSourceName"); set(v) = putStr("favSourceName", v)
    /** Videos open through NuvioTV's own player code (media source, FFmpeg sound); off = LeXia's earlier way. */
    /** Sinema modu: a curtain opens on each film, LeXia stays quiet while it plays. */
    var cinemaMode: Boolean get() = bool("cinemaMode", true); set(v) = putBool("cinemaMode", v)
    /** Films play in NuvioTV's own player screen; off = LeXia's earlier player. */
    var nuvioPlayer: Boolean get() = bool("nuvioPlayer", true); set(v) = putBool("nuvioPlayer", v)
    var nuvioEngine: Boolean get() = bool("nuvioEngine", true); set(v) = putBool("nuvioEngine", v)
    var playAutoSource: Boolean get() = bool("playAutoSource", true); set(v) = putBool("playAutoSource", v)
    /** The lowest picture shown in the source list (1080, 720, or 0 for every one); not told stays. */
    var playMinRes: Int get() = int("playMinRes", 1080); set(v) = putInt("playMinRes", v)
    /** Subtitle size in the player: 0 small, 1 normal, 2 large, 3 very large. */
    var playSubSize: Int get() = int("playSubSize", 1); set(v) = putInt("playSubSize", v)
    /** Counts starts, so each start shows a different film first. */
    var heroTurn: Int get() = int("heroTurn", 0); set(v) = putInt("heroTurn", v)
    /** App cards: "card" rounded banner, "sharp" square-cornered banner, "circle" / "square" the app's icon. */
    var appShape: String get() = p.getString("appShape", "card") ?: "card"; set(v) = putStr("appShape", v)
    /** Films behind the home screen: "picks" today's films, "cinema" in cinemas now, "platform" new on streaming, "mix". */
    /** Default "mix": today's films, cinemas and new on streaming in turn, so everyone sees what LeXia has. */
    /** Sinema Gecesi: films shown or passed over lately, and until when they stay away (JSON key → time). */
    var cinemaSeen: String get() = p.getString("cinemaSeen", "") ?: ""; set(v) = putStr("cinemaSeen", v)
    /** Keşfet › Rastgele (series): what it offered lately, and until when that stays away (JSON key → time). */
    var diceSeen: String get() = str("diceSeen"); set(v) = putStr("diceSeen", v)
    /** Kütüphanem › Listem: the sift and order it was left with ([ListSift]). */
    var listSift: String get() = str("listSift"); set(v) = putStr("listSift", v)
    var heroSource: String get() = p.getString("heroSource", "mix") ?: "mix"; set(v) = putStr("heroSource", v)
    /**
     * What the home screen's big area shows, any of "picks", "cinema", "platform" (kept in
     * heroSource: "mix" = all three, else the chosen ones with commas).
     */
    var heroKinds: Set<String>
        get() {
            val all = HERO_KINDS.toSet()
            return heroSource.split(',').flatMap { if (it == "mix") HERO_KINDS else listOf(it) }
                .filter { it in all }.toSet().ifEmpty { all }
        }
        set(v) {
            val kept = HERO_KINDS.filter { it in v }
            heroSource = if (kept.isEmpty() || kept.size == HERO_KINDS.size) "mix" else kept.joinToString(",")
        }
    /** Platforms to show in the recently observed catalog row; empty = all (installed apps first). */
    var platforms: Set<String>
        // Old choices ("Max", "BluTV") read as today's name ("HBO Max").
        get() = HashSet((p.getStringSet("platforms", emptySet()) ?: emptySet()).map { PlatformCatalog.canonical(it) ?: it })
        set(v) = p.edit().putStringSet("platforms", HashSet(v)).apply()
    /** Larger text everywhere, for reading from across the room. */
    var bigText: Boolean get() = bool("bigText", false); set(v) = putBool("bigText", v)
    /** Ayarlar › Görünüm › Yazı boyutu: 0 Küçük, 1 Normal, 2 Büyük, 3 Çok büyük (the old "Büyük yazı" is 2). */
    /** Gece önceden hazırlık: the day's posters go to disk while the TV is idle. */
    var warmPictures: Boolean get() = bool("warmPictures", true); set(v) = putBool("warmPictures", v)
    /** The day ("yyyy-MM-dd") whose posters were readied. */
    var picturesWarmed: String get() = str("picturesWarmed"); set(v) = putStr("picturesWarmed", v)
    var textSize: Int get() = int("textSize", if (bigText) 2 else 1); set(v) = putInt("textSize", v)
    /** Glass behind panels and menus: 0 dark, 1 medium, 2 see-through. */
    var glass: Int get() = int("glass", 1); set(v) = putInt("glass", v)
    /** The genre step of the first-run guide was shown. */
    var tasteAsked: Boolean get() = bool("tasteAsked", false); set(v) = putBool("tasteAsked", v)
    /** Days ("yyyy-MM-dd", comma separated) the "Ana Sayfa tuşunu ayarla" button was shown; it stops after five. */
    var homeNudgeDays: String get() = str("homeNudgeDays"); set(v) = putStr("homeNudgeDays", v)
    /** The owner turned that reminder off. */
    /** Film gecesi: {"at": time, "film": Pick JSON}, or "" when none is planned. */
    var movieNight: String get() = str("movieNight"); set(v) = putStr("movieNight", v)
    /** The planned time whose card was already shown. */
    /** The build whose update the TV would not take with its speed list ([SpeedHints]). */
    var hintsRefused: String get() = str("hintsRefused"); set(v) = putStr("hintsRefused", v)
    var crashShown: Long get() = p.getLong("crashShown", 0L); set(v) = p.edit().putLong("crashShown", v).apply()
    var exitSeen: Long get() = p.getLong("exitSeen", 0L); set(v) = p.edit().putLong("exitSeen", v).apply()
    var movieNightShown: Long get() = p.getLong("movieNightShown", 0L); set(v) = p.edit().putLong("movieNightShown", v).apply()
    /** The week ("yyyy-ww") whose weekend guide opened by itself. */
    var weekendSeen: String get() = str("weekendSeen"); set(v) = putStr("weekendSeen", v)
    /** Hafta sonu programı: this week's films for Friday evening, Saturday and Sunday (JSON). */
    var weekendPlan: String get() = str("weekendPlan"); set(v) = putStr("weekendPlan", v)
    /** What the weekend guide has shown, and on how many days ([WeekendTurn]). */
    var weekendShown: String get() = str("weekendShown"); set(v) = putStr("weekendShown", v)
    /** Arama: the last searches whose results were opened, newest first, one per line (at most 8). */
    var searches: String get() = str("searches"); set(v) = putStr("searches", v)

    /** Arama: the titles opened from it, with what was typed ([SearchMemory]). */
    var searchOpens: String get() = str("searchOpens"); set(v) = putStr("searchOpens", v)
    var searchPeople: String get() = str("searchPeople"); set(v) = putStr("searchPeople", v)
    /** The morning card ("Günaydın") after the first start of the day. */
    var morningCard: Boolean get() = bool("morningCard", true); set(v) = putBool("morningCard", v)
    /** Day ("yyyy-MM-dd") the morning card was shown. */
    var morningSeen: String get() = str("morningSeen"); set(v) = putStr("morningSeen", v)
    /** Week ("yyyy-ww") the Listem reminder was given. */
    var listNudgeWeek: String get() = str("listNudgeWeek"); set(v) = putStr("listNudgeWeek", v)
    /** Listem titles announced as newly available on a platform, as "key|platform|date". */
    var nowStreaming: Set<String>
        get() = HashSet(p.getStringSet("nowStreaming", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("nowStreaming", HashSet(v)).apply()
    /** Platform badges on app cards already opened today, as "yyyy-MM-dd|platform". */
    var platformSeen: Set<String>
        get() = HashSet(p.getStringSet("platformSeen", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("platformSeen", HashSet(v)).apply()
    /**
     * Titles taken out of "Yarım kalanlar" by hand (key to when): the history and the place in the
     * film stay; played again after that, the title comes back.
     */
    var contOff: Map<String, Long>
        get() = times("contOff")
        set(v) {
            val o = JSONObject()
            for ((k, t) in v) o.put(k, t)
            putStr("contOff", o.toString())
        }

    /** When each Listem film was added (key to time); films added by older versions have none. */
    var listAdded: Map<String, Long>
        get() = times("listAdded")
        set(v) {
            val o = JSONObject()
            for ((k, t) in v) o.put(k, t)
            putStr("listAdded", o.toString())
        }
    /** Seconds where each trailer was left (YouTube key to seconds), to carry on from there. */
    var trailerAt: Map<String, Int>
        get() = try {
            val o = JSONObject(p.getString("trailerAt", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getInt(it) }
        } catch (e: Exception) {
            emptyMap()
        }
        set(v) {
            val o = JSONObject()
            // Only the last 30 trailers are remembered.
            for ((k, t) in v.entries.toList().takeLast(30)) o.put(k, t)
            putStr("trailerAt", o.toString())
        }
    /** The backup was brought back on a fresh install, or there was none; until then nothing is sent over it (see [Backup.bringBack]). */
    var backupChecked: Boolean get() = bool("backupChecked", false); set(v) = putBool("backupChecked", v)
    /** When the Nuvio repositories were last refreshed by themselves (Housekeeping). */
    var reposRefreshedAt: Long get() = p.getLong("reposAt", 0L); set(v) = p.edit().putLong("reposAt", v).apply()
    var homeNudgeOff: Boolean get() = bool("homeNudgeOff", false); set(v) = putBool("homeNudgeOff", v)

    /** Last time each app was opened. */
    fun usedAt(): Map<String, Long> = times("used")

    fun markUsed(key: String) {
        val o = try { JSONObject(p.getString("used", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(key, System.currentTimeMillis())
        putStr("used", o.toString())
        // Count this open in the current part of the day, for the time-based order.
        val u = try { JSONObject(p.getString("usage", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        val a = u.optJSONArray(key) ?: JSONArray(listOf(0, 0, 0, 0))
        val slot = daySlot()
        a.put(slot, a.optInt(slot) + 1)
        u.put(key, a)
        putStr("usage", u.toString())
    }

    // Safety and updates
    var pin: String get() = str("pin"); set(v) = putStr("pin", v)
    var autoUpdate: Boolean get() = bool("autoUpdate", false); set(v) = putBool("autoUpdate", v)

    // Info
    var pickDate: String get() = str("pickDate"); set(v) = putStr("pickDate", v)

    /** Listem's "Sıradaki": the key put first by hand, kept first; empty when none. */
    var listNext: String get() = str("listNext"); set(v) = putStr("listNext", v)

    var watchlist: List<Pick>
        get() = picks("watch", p.getString("watch", "[]"))
        set(list) {
            // "Sıradaki" (chosen by hand) stays first whatever is added after it.
            val next = listNext
            val v = list.firstOrNull { it.key == next }?.let { n -> listOf(n) + list.filter { it.key != next } } ?: list
            if (next.isNotEmpty() && v.none { it.key == next }) listNext = ""
            TitleIds.remember(v)
            putStr("watch", JSONArray(v.map { it.toJson() }).toString())
            // Remember when each film came in, for "Listende 3 haftadır bekliyor".
            val old = listAdded
            val now = System.currentTimeMillis()
            listAdded = v.associate { it.key to (old[it.key] ?: now) }
        }

    /** "Kendi satırın": the home rows made from Keşfet › Süz, by place ([OwnRows.SLOTS]). */
    internal var ownRows: Map<String, OwnRows.Row>
        get() = Parsed.of("ownRows", p.getString("ownRows", "{}") ?: "{}") { text ->
            try {
                val o = JSONObject(text)
                OwnRows.SLOTS.mapNotNull { s -> OwnRows.read(o.optJSONObject(s))?.let { s to it } }.toMap()
            } catch (e: Exception) {
                emptyMap()
            }
        }
        set(v) {
            val o = JSONObject()
            for ((s, r) in v) o.put(s, r.toJson())
            putStr("ownRows", o.toString())
        }

    /** Pictures chosen by hand on film pages ([Looks]): "movie:438631" to the picture's path. */
    var ownLooks: Map<String, String>
        get() = Parsed.of("ownLooks", p.getString("ownLooks", "{}") ?: "{}") { text ->
            try {
                val o = JSONObject(text)
                o.keys().asSequence().associateWith { o.optString(it) }.filterValues { OWN_LOOK.matches(it) }
            } catch (e: Exception) {
                emptyMap()
            }
        }
        set(v) = putStr("ownLooks", JSONObject(v).toString())

    /** Marks put right for titles kept from before ([Logos]): "movie:438631" to the mark, or to nothing. */
    var ownLogos: Map<String, String>
        get() = Parsed.of("ownLogos", p.getString("ownLogos", "{}") ?: "{}") { text ->
            try {
                val o = JSONObject(text)
                o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isEmpty() || OWN_LOOK.matches(it) }
            } catch (e: Exception) {
                emptyMap()
            }
        }
        set(v) = putStr("ownLogos", JSONObject(v).toString())

    /** The titles whose marks were looked over already. */
    var logosSeen: Set<String>
        get() = str("logosSeen").split(',').filter { it.isNotEmpty() }.toSet()
        set(v) = putStr("logosSeen", v.joinToString(","))

    /** Listem as it is now, with when each came in and the one put first; the answer puts it back ("Geri al"). */
    fun keepList(): () -> Unit {
        val list = watchlist
        val added = listAdded
        val next = listNext
        return {
            listNext = next
            listAdded = added
            watchlist = list
        }
    }

    /** Kendi listeler ("Cuma geceleri", "Annemle"): each a name and its titles, in the order made. */
    var myLists: List<Pair<String, List<Pick>>>
        get() = Parsed.of("myLists", p.getString("myLists", "[]") ?: "[]") { text ->
            try {
                val a = JSONArray(text)
                (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    o.optString("name") to Pick.all(o.optJSONArray("items"))
                }.filter { it.first.isNotBlank() }
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(v) {
            TitleIds.remember(v.flatMap { it.second })
            putStr("myLists", JSONArray(v.map { (name, items) ->
                JSONObject().put("name", name).put("items", JSONArray(items.map { it.toJson() }))
            }).toString())
        }

    /** Film pages opened lately, newest first (at most 12), for "Son baktıkların". */
    var recent: List<Pick>
        get() = try {
            // Moved from "recent" (see recentFirst) on first read; looked for once per run (p.all
            // copies every setting).
            if (!recentMoved) {
                (p.all["recent"] as? String)?.let { p.edit().putString("recentFilms", it).remove("recent").apply() }
                recentMoved = true
            }
            picks("recentFilms", p.getString("recentFilms", "[]"))
        } catch (e: Exception) {
            emptyList()
        }
        set(v) {
            TitleIds.remember(v.take(12))
            putStr("recentFilms", JSONArray(v.take(12).map { it.toJson() }).toString())
        }

    fun addRecent(film: Pick) {
        recent = listOf(film) + recent.filter { it.key != film.key }
    }

    /** Films to remind about on their Turkish release day. */
    var reminders: List<Pick>
        get() = picks("remind", p.getString("remind", "[]"))
        set(v) {
            TitleIds.remember(v)
            putStr("remind", JSONArray(v.map { it.toJson() }).toString())
        }

    /** Titles announced on a platform ("Yakında") to remind about on the day they come. */
    var platReminders: List<Pick>
        get() = picks("platRemind", p.getString("platRemind", "[]"))
        set(v) {
            TitleIds.remember(v)
            putStr("platRemind", JSONArray(v.map { it.toJson() }).toString())
        }

    /**
     * Every reminder, wherever it was asked: a film's release ([reminders]) and a platform's
     * "Yakında" ([platReminders]). Every page asks here, so a title reminded on one page shows as
     * reminded on all of them (TV, 14 Aralık: "bir ekranda basınca diğerlerinde hatırlamıyor").
     */
    val allReminders: List<Pick> get() = (reminders + platReminders).distinctBy { it.key }

    fun isReminded(p: Pick): Boolean = reminders.any { it.key == p.key } || platReminders.any { it.key == p.key }

    /** Turns a title's reminder off on every page: taken out of both lists. */
    fun dropReminder(p: Pick) {
        if (reminders.any { it.key == p.key }) reminders = reminders.filter { it.key != p.key }
        if (platReminders.any { it.key == p.key }) platReminders = platReminders.filter { it.key != p.key }
    }

    /** First-run guide: started once (skips the welcome), done when finished. */
    var setupStarted: Boolean get() = bool("setupStarted", false); set(v) = putBool("setupStarted", v)
    var setupDone: Boolean get() = bool("setupDone", false); set(v) = putBool("setupDone", v)

    /** Day this TV last said "I'm on" to the site (yyyy-MM-dd), so it counts once a day. */
    var pingDay: String get() = str("pingDay"); set(v) = putStr("pingDay", v)
    /** Week ("2026-W46") and month ("2026-11") this TV was last counted in. */
    var pingWeek: String get() = str("pingWeek"); set(v) = putStr("pingWeek", v)
    var pingMonth: String get() = str("pingMonth"); set(v) = putStr("pingMonth", v)
    /** The setup build already said it was opened. */
    var pingSetup: Boolean get() = bool("pingSetup", false); set(v) = putBool("pingSetup", v)
    /** The owner's starting settings were looked at once (applied only on a fresh install). */
    var defaultsDone: Boolean get() = bool("defaultsDone", false); set(v) = putBool("defaultsDone", v)
    /** First line of the last crash already sent to the site, so each crash is sent once. */
    var crashSent: String get() = str("crashSent"); set(v) = putStr("crashSent", v)
    /** New-episode notices already opened, as "id:date". */
    var episodesSeen: Set<String>
        get() = HashSet(p.getStringSet("epSeen", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("epSeen", HashSet(v)).apply()

    /** Films marked "İzledim" (by [Pick.key]); kept out of suggestions. */
    var watched: Set<String>
        get() = HashSet(p.getStringSet("watched", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("watched", HashSet(v)).apply()

    /** Films marked "Beğendim": key to genres, so similar films can come first. */
    var liked: Map<String, List<String>>
        get() = genreMap("liked")
        set(v) {
            val o = JSONObject()
            for ((k, g) in v) o.put(k, JSONArray(g))
            putStr("liked", o.toString())
            Taste.changed()
        }

    /** Films marked "İlgimi çekmiyor": key to genres; never suggested again, their genres move back. */
    var disliked: Map<String, List<String>>
        get() = genreMap("disliked")
        set(v) {
            val o = JSONObject()
            for ((k, g) in v) o.put(k, JSONArray(g))
            putStr("disliked", o.toString())
            Taste.changed()
        }

    /** The names of [disliked]'s titles, for the list in Ayarlar (key to name). */
    var dislikedNames: Map<String, String>
        get() = try {
            val o = JSONObject(p.getString("dislikedNames", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) {
            emptyMap()
        }
        set(v) = putStr("dislikedNames", JSONObject(v).toString())

    /** Genres turned down more often than liked; they come last in suggestions. */
    fun dislikedGenres(): Set<String> {
        val down = disliked.values.flatten().groupingBy { it }.eachCount()
        val up = liked.values.flatten().groupingBy { it }.eachCount()
        return down.filter { (g, n) -> n > (up[g] ?: 0) }.keys
    }

    /** How often each genre appears among liked films, most liked first. */
    fun likedGenres(): List<String> =
        liked.values.flatten().groupingBy { it }.eachCount().entries
            .sortedWith(compareBy({ -it.value }, { it.key })).map { it.key }

    /** The owner's message already shown as a card (its id). */
    var remoteSeen: String get() = str("remoteSeen"); set(v) = putStr("remoteSeen", v)

    /** Notice kinds turned off in Ayarlar › Bildirimler ("ep", "new", "rel", "soon", "plat", "now", "night", "listold"). */
    var noticeOff: Set<String>
        get() = HashSet(p.getStringSet("noticeOff", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("noticeOff", HashSet(v)).apply()

    /** Bell notices already announced in the top capsule (each is said once). */
    var noticesTold: Set<String>
        get() = HashSet(p.getStringSet("noticesTold", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("noticesTold", HashSet(v)).apply()
    /** The same since #294, as JSON {what it is about: when} ([NoticeLog]); kept a month. */
    var noticeToldAt: String get() = str("noticeToldAt"); set(v) = putStr("noticeToldAt", v)

    /** Notices put away in the bell ("Bunu gizle", "Temizle"), as JSON {what it is about: when}; kept a month. */
    var noticeHidden: String get() = str("noticeHidden"); set(v) = putStr("noticeHidden", v)

    /** When each thing was first seen in the bell, as JSON {what it is about: when} ([NoticeLog]). */
    var noticeSeenAt: String get() = str("noticeSeenAt"); set(v) = putStr("noticeSeenAt", v)

    /** Platforms whose "yeni yapım" notices are turned off from the bell (e.g. "MUBI"). */
    /** The day ("2026-11-30") the film left half way last opened the home screen; after that, not first again that day. */
    var resumeFirstDay: String get() = str("resumeFirstDay"); set(v) = putStr("resumeFirstDay", v)

    /** Platform films the bell has already met, by platform: {"Netflix": {"<key>": "2026-11-30"}}. */
    var noticePlatSeen: String get() = str("noticePlatSeen"); set(v) = putStr("noticePlatSeen", v)

    var noticePlatOff: Set<String>
        get() = HashSet(p.getStringSet("noticePlatOff", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("noticePlatOff", HashSet(v)).apply()

    /** The bell's top shortcuts put away ("calendar", "weekend", "tracker", "month"). */
    var noticeShortcutsOff: Set<String>
        get() = HashSet(p.getStringSet("noticeShortcutsOff", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("noticeShortcutsOff", HashSet(v)).apply()

    /**
     * Series (their keys) whose new episodes are told only once three have piled up ("Biriktir",
     * from the "Yetiştin" button), not one by one.
     */
    var batchSeries: Set<String>
        get() = HashSet(p.getStringSet("batchSeries", emptySet()) ?: emptySet())
        set(v) = p.edit().putStringSet("batchSeries", HashSet(v)).apply()

    /** Only what you follow: films coming to cinemas that you did not ask about stay out of the bell. */
    var noticeOnlyMine: Boolean get() = bool("noticeOnlyMine", true); set(v) = putBool("noticeOnlyMine", v)

    /** Puts the given settings back to their defaults. */
    fun resetKeys(keys: List<String>) {
        val e = p.edit()
        for (k in keys) e.remove(k)
        e.apply()
    }

    fun reset() = p.edit().clear().apply()
}
