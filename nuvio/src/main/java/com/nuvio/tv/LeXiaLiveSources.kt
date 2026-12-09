// LeXia: live TV channels from the installed provider repositories. Not Nuvio code.
package com.nuvio.tv

import android.content.Context
import com.nuvio.tv.core.plugin.PluginRuntime
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Some providers in the repositories are live TV ("Canlı TV", "Canlı Spor"): besides streams they
 * give a channel list (getCatalog), which the player's own code never asks for. Here the list is
 * asked through the same plugin runtime, by a few lines added after the provider's code that make
 * a special id answer with the catalogue; a channel's streams are asked with its id, as a live
 * provider expects ("tv:trt1"). Called off the main thread.
 *
 * What the player keeps of a repository's manifest leaves out two things live providers use: the
 * provider's `pluginType` ("livetv") and its own catalogues (each with its id and type, often
 * "series" even for channels: TVMatik, 7 Aralık). LeXia reads them from the manifest itself.
 */
object LeXiaLiveSources {

    class Channel(val provider: String, val providerName: String, val id: String, val name: String, val logo: String, val group: String)
    class Way(val url: String, val headers: Map<String, String>, val label: String)

    /** A provider as its repository's manifest describes it: its kind, and its catalogues (id, type). */
    class Described(val pluginType: String, val catalogs: List<Pair<String, String>>)

    private const val CATALOG = "__lexia_catalog__"
    private val runtime by lazy { PluginRuntime() }

    private val LIVE_TYPES = setOf("channel", "channels", "live", "livetv", "live_tv", "iptv")
    /** The kinds a channels-only provider may say it gives (no films). */
    private val CHANNEL_LIKE = setOf("tv", "series", "channel", "channels", "live", "livetv", "iptv")
    private val LIVE_NAME = Regex("(?i)canl[ıi]\\s*(tv|spor|haber|yay[ıi]n|kanal)|\\blive\\s*tv\\b|\\biptv\\b")
    /** "Kool Türk kanalları.", "Canlı yayınlar", "Live TV channels". */
    private val LIVE_ABOUT = Regex("(?i)(^|[^\\p{L}])(kanal|canl[ıi]\\s*(tv|yay[ıi]n)|live\\s*(tv|channels?)|iptv)")

    /**
     * A provider for live channels: it says "channel"/"live" or `pluginType: livetv`, or its name
     * says Canlı TV; or it gives only "tv" (no films) and its description speaks of channels.
     */
    fun isLive(types: List<String>, name: String, description: String = "", pluginType: String = ""): Boolean {
        val kinds = types.map { it.lowercase() }
        if (kinds.any { it in LIVE_TYPES } || pluginType.lowercase() in LIVE_TYPES) return true
        if (LIVE_NAME.containsMatchIn(name)) return true
        return kinds.isNotEmpty() && kinds.all { it in CHANNEL_LIKE } && LIVE_ABOUT.containsMatchIn(description)
    }

    /** [isLive] for a provider the add-ons page lists (its manifest's kind when it was read). */
    fun isLiveScraper(id: String, types: List<String>, name: String, description: String): Boolean =
        isLive(types, name, description, described[id]?.pluginType.orEmpty())

    private fun isLive(s: ScraperInfo) = isLive(s.supportedTypes, s.name, s.description, described[s.id]?.pluginType.orEmpty())

    /**
     * A channels-only provider that says it gives "tv" (Kool, TvVoo) is run by the player for every
     * series search, for nothing. Such a provider is kept as "channel": still live TV here, never
     * asked for a series. Films-and-series providers are left alone. Null when nothing changes.
     */
    fun outOfSearch(list: List<ScraperInfo>): List<ScraperInfo>? {
        var changed = false
        val fixed = list.map { s ->
            val kinds = s.supportedTypes.map { it.lowercase() }
            if (s.type == RepositoryType.NUVIO_JS && kinds.isNotEmpty() && kinds.all { it in CHANNEL_LIKE } &&
                kinds.any { it !in LIVE_TYPES } && isLive(s)
            ) {
                changed = true
                s.copy(supportedTypes = listOf("channel"))
            } else s
        }
        return if (changed) fixed else null
    }

    @Volatile private var keptOutAt = 0L

    /**
     * [outOfSearch] on the installed providers (again after a repository update puts "tv" back).
     * At most every 30 s; called off the main thread, before a series search and with live TV.
     */
    fun keepOutOfSearch(context: Context) {
        val t = System.currentTimeMillis()
        if (t - keptOutAt < 30_000L) return
        keptOutAt = t
        try {
            runBlocking {
                val store = LeXiaNuvio.pluginDataStore(context)
                val all = store.scrapers.first()
                // The manifests' kinds (TvVoo's "livetv"): the copy on disk only, a search waits for no download.
                if (all.any { it.type == RepositoryType.NUVIO_JS }) store.repositories.first().filter { it.enabled }.forEach { readManifest(context, it, network = false) }
                outOfSearch(all)?.let { store.saveScrapers(it) }
            }
        } catch (_: Throwable) {
        }
    }

    fun providers(context: Context): List<ScraperInfo> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val repos = store.repositories.first().filter { it.enabled }
        repos.forEach { readManifest(context, it) }
        val ids = repos.map { it.id }.toSet()
        val crashed = crashedIds(context)
        store.scrapers.first().filter { it.enabled && it.type == RepositoryType.NUVIO_JS && it.repositoryId in ids && isLive(it) && it.id !in crashed }
    }

    // ── A provider whose code brought LeXia down is left out for a day ────────

    private const val RUN_MARK = "lexia_live_run_"
    private const val CRASHED_FILE = "lexia_live_crashed.txt"
    private const val CRASH_REST_MS = 24 * 60 * 60_000L
    @Volatile private var crashedRead: Set<String>? = null

    /** How LeXia ended last time, as Android saw it (its time, and whether it was a crash); null when Android cannot say. Set by LeXia at start. */
    @Volatile var lastExit: Pair<Long, Boolean>? = null

    /**
     * Providers that were running when LeXia last ended without warning (their code made it
     * crash, out of LeXia's hands): left out for a day, so Canlı TV opens again.
     */
    fun crashedIds(context: Context): Set<String> {
        crashedRead?.let { return it }
        synchronized(this) {
            crashedRead?.let { return it }
            val now = System.currentTimeMillis()
            val list = File(context.filesDir, CRASHED_FILE)
            val known = runCatching { list.takeIf { it.exists() }?.readLines() }.getOrNull().orEmpty()
                .mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }
                .toMap(LinkedHashMap())
            // A mark left behind: that provider was running when the process ended.
            // A mark left behind: the provider was running when LeXia ended. Only a crash counts (Android
            // also ends a LeXia left in the background, mid-load); where Android cannot say, it counts.
            val exit = lastExit
            context.filesDir.listFiles { f -> f.name.startsWith(RUN_MARK) }?.forEach { f ->
                val crashed = exit == null || (exit.second && exit.first >= f.lastModified() - 1_000L)
                if (crashed) runCatching { f.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { known[it] = now }
                f.delete()
            }
            val kept = known.filterValues { now - it < CRASH_REST_MS }
            runCatching { list.writeText(kept.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
            return kept.keys.also { crashedRead = it }
        }
    }

    /** The providers left out now ([crashedIds]), with their names, for Ayarlar. */
    fun crashedNamed(context: Context): List<Pair<String, String>> {
        val ids = crashedIds(context)
        if (ids.isEmpty()) return emptyList()
        val names = runCatching { runBlocking { LeXiaNuvio.pluginDataStore(context).scrapers.first().associate { it.id to it.name } } }.getOrNull().orEmpty()
        return ids.map { it to (names[it] ?: it) }
    }

    /** The owner takes [id] back ("Tekrar aç"): it is no longer left out. */
    fun forgive(context: Context, id: String) {
        synchronized(this) {
            val list = File(context.filesDir, CRASHED_FILE)
            runCatching {
                val kept = list.takeIf { it.exists() }?.readLines().orEmpty().filter { it.substringBefore('\t') != id }
                list.writeText(kept.joinToString("\n"))
            }
            // Not read again from the marks: a provider running now has one, and is no crash.
            crashedRead = (crashedRead ?: crashedIds(context)) - id
        }
    }

    /** [block] with a mark on disk naming [id] while it runs (see [crashedIds]). */
    private inline fun <T> marked(context: Context, id: String, block: () -> T): T {
        // The marks of the last run are read before this run leaves any.
        crashedIds(context)
        val mark = File(context.filesDir, RUN_MARK + id.hashCode().toUInt() + "_" + Thread.currentThread().id)
        runCatching { mark.writeText(id) }
        try {
            return block()
        } finally {
            mark.delete()
        }
    }

    /** [id] when it is a live provider, switched on or not ("Dene" on the add-ons page). */
    fun liveProvider(context: Context, id: String): ScraperInfo? = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val s = store.scrapers.first().firstOrNull { it.id == id && it.type == RepositoryType.NUVIO_JS } ?: return@runBlocking null
        store.repositories.first().firstOrNull { it.id == s.repositoryId }?.let { readManifest(context, it) }
        s.takeIf { isLive(it) }
    }

    /** Every channel of [scraper]'s catalogue. */
    fun channels(context: Context, scraper: ScraperInfo): List<Channel> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val code = store.getScraperCode(scraper.id)?.takeIf { it.isNotBlank() } ?: return@runBlocking emptyList()
        val settings = store.getScraperSettings(scraper.id)
        val ask = catalogCall(described[scraper.id]?.catalogs.orEmpty())
        val found = marked(context, scraper.id) {
            withTimeoutOrNull(70_000L) {
                runCatching { runtime.executePlugin(code + CATALOG_SHIM, ask, "tv", null, null, scraper.id, settings) }.getOrNull()
            }.orEmpty()
        }
        found.mapNotNull { r -> fromRow(scraper.id, scraper.name, r.url, r.title, r.name.orEmpty(), r.provider.orEmpty()) }.distinctBy { it.id }
    }

    /**
     * One line of the catalogue shim's answer as a channel: its name as the provider writes it, a
     * real logo only (none for a picture of its name), its category in Turkish. Null for no id or name.
     */
    fun fromRow(provider: String, providerName: String, url: String, title: String, logo: String, group: String): Channel? {
        val id = url.removePrefix("lexia:").trim()
        val name = title.trim()
        if (id.isEmpty() || name.isEmpty() || name == "Unknown") return null
        return Channel(provider, providerName, id, name, realLogo(logo), turkishCategory(group))
    }

    /** The ways [providerId] gives to open channel [id], best first. */
    fun streams(context: Context, providerId: String, id: String): List<Way> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        if (providerId in crashedIds(context)) return@runBlocking emptyList()
        val scraper = store.scrapers.first().firstOrNull { it.id == providerId } ?: return@runBlocking emptyList()
        val code = store.getScraperCode(providerId)?.takeIf { it.isNotBlank() } ?: return@runBlocking emptyList()
        val settings = store.getScraperSettings(providerId)
        val found = marked(context, providerId) {
            withTimeoutOrNull(45_000L) {
                runCatching { runtime.executePlugin(code, id, "tv", null, null, providerId, settings) }.getOrNull()
            }.orEmpty()
        }
        found.filter { it.url.startsWith("http") }.map { Way(it.url, it.headers.orEmpty(), scraper.name) }
    }

    // ── The manifest's own words ────────────────────────────────────────────────

    /** Scraper id ("repo:plugin.kool") → what its manifest says. */
    private val described = ConcurrentHashMap<String, Described>()
    private val readAt = ConcurrentHashMap<String, Long>()
    private const val MANIFEST_AGE_MS = 6 * 60 * 60_000L

    /** Each provider of a repository's manifest, by its own id ("plugin.kool"). */
    fun parseManifest(json: String): Map<String, Described> = try {
        val list = JSONObject(json).optJSONArray("scrapers") ?: JSONArray()
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }.associate { s ->
            val cats = s.optJSONArray("catalogs") ?: JSONArray()
            s.optString("id") to Described(
                s.optString("pluginType"),
                (0 until cats.length()).mapNotNull { cats.optJSONObject(it) }
                    .map { it.optString("id") to it.optString("type").ifBlank { "tv" } }
                    .filter { it.first.isNotBlank() }
            )
        }.filterKeys { it.isNotBlank() }
    } catch (e: Exception) {
        emptyMap()
    }

    /** Tests give a repository's manifest here instead of the network. */
    @Volatile var manifestForTest: ((String) -> String?)? = null

    /** The manifest of [repo], at most every few hours; the last copy kept on disk stands in when it cannot be read. */
    private fun readManifest(context: Context, repo: PluginRepository, network: Boolean = true) {
        val file = File(context.cacheDir, "lexia_live_manifest_${repo.id.hashCode().toUInt()}.json")
        if (!network) {
            // Only what is known already: the disk copy when this run has not read it.
            if (readAt.containsKey(repo.id) || manifestForTest != null) return
            val text = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return
            parseManifest(text).forEach { (own, d) -> described.putIfAbsent("${repo.id}:$own", d) }
            return
        }
        val at = readAt[repo.id] ?: 0L
        if (System.currentTimeMillis() - at < MANIFEST_AGE_MS && manifestForTest == null) return
        readAt[repo.id] = System.currentTimeMillis()
        val fresh = manifestForTest?.invoke(repo.url) ?: runCatching { download(repo.url) }.getOrNull()
        if (fresh != null && manifestForTest == null) runCatching { file.writeText(fresh) }
        val text = fresh ?: runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return
        parseManifest(text).forEach { (own, d) -> described["${repo.id}:$own"] = d }
    }

    private fun download(url: String): String? {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        return try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    }

    // ── What the catalogue gives, made LeXia's ──────────────────────────────────

    /** The special id asking for the catalogue: with the manifest's catalogues (id, type) when it lists them. */
    fun catalogCall(catalogs: List<Pair<String, String>>): String =
        if (catalogs.isEmpty()) CATALOG
        else CATALOG + JSONArray().apply { catalogs.forEach { (id, type) -> put(JSONObject().put("id", id).put("type", type)) } }

    /** Pictures that are only the channel's name written on a plain ground: no logo at all. */
    private val FAKE_LOGO = Regex("(?i)placehold\\.co|placeholder\\.com|dummyimage\\.com|fakeimg\\.pl|generated-covers")

    fun isFakeLogo(url: String): Boolean = FAKE_LOGO.containsMatchIn(url)

    /** [url] when it is a real logo; empty otherwise (LeXia's own Turkish logo archive is used then). */
    fun realLogo(url: String): String = url.trim().takeIf { it.startsWith("http") && !isFakeLogo(it) }.orEmpty()

    private val CATEGORY_TR = mapOf(
        "sport" to "Spor", "sports" to "Spor", "news" to "Haber", "movies" to "Film", "movie" to "Film", "film" to "Film",
        "kids" to "Çocuk", "children" to "Çocuk", "documentary" to "Belgesel", "documentaries" to "Belgesel",
        "music" to "Müzik", "entertainment" to "Eğlence", "general" to "Genel", "series" to "Dizi", "religious" to "Dini",
        "religion" to "Dini", "lifestyle" to "Yaşam", "cooking" to "Yemek", "radio" to "Radyo", "local" to "Yerel",
        "regional" to "Yerel", "business" to "Ekonomi", "shop" to "Alışveriş", "shopping" to "Alışveriş"
    )
    /** A country is not a category ("Turkey" on every Kool channel). */
    private val COUNTRY_ONLY = setOf("turkey", "türkiye", "turkiye", "tr", "turkish", "türk")

    /** English category names in Turkish ("Sport" → "Spor"); a mere country becomes none. Others stay as written. */
    fun turkishCategory(raw: String): String {
        val t = raw.trim()
        val k = t.lowercase(java.util.Locale.ROOT)
        if (k in COUNTRY_ONLY) return ""
        return CATEGORY_TR[k] ?: t
    }

    /**
     * Added after the provider's code: getStreams("__lexia_catalog__…") answers with the catalogue,
     * each channel as one line (url = "lexia:" + its id, title its name, name its logo, provider its
     * category). The manifest's catalogues, when given after the special id, are each asked with
     * their own id and type (catalogId/id, type, pageToken ""); otherwise the one old call. Both
     * answers are read: { items: […] } and { metas: […] }. Any other call goes to the provider as before.
     */
    private val CATALOG_SHIM = """

        ;(function() {
            var m = (typeof module !== "undefined" && module.exports) ? module.exports : {};
            var cat = m.getCatalog || globalThis.getCatalog;
            var streams = m.getStreams || globalThis.getStreams;
            var out = {};
            for (var k in m) out[k] = m[k];
            var fake = /placehold\.co|placeholder\.com|dummyimage\.com|fakeimg\.pl|generated-covers/i;
            function picture(x) {
                var c = [x.logo, x.poster, x.thumbnail];
                for (var i = 0; i < c.length; i++) {
                    var u = c[i];
                    if (typeof u === "string" && /^https?:/i.test(u) && !fake.test(u)) return u;
                }
                return "";
            }
            function rows(r) {
                if (r && Array.isArray(r.items)) return r.items;
                if (r && Array.isArray(r.metas)) return r.metas;
                return Array.isArray(r) ? r : [];
            }
            function ask(q) {
                return Promise.resolve().then(function() { return cat.call(m, q); }).catch(function() { return null; });
            }
            out.getStreams = function(id) {
                if (typeof id !== "string" || id.indexOf("$CATALOG") !== 0) return streams ? streams.apply(this, arguments) : Promise.resolve([]);
                if (!cat) return Promise.resolve([]);
                var wanted = [];
                try { wanted = JSON.parse(id.substring(${CATALOG.length}) || "[]"); } catch (e) { wanted = []; }
                var calls = wanted.length
                    ? wanted.map(function(c) { return ask({ catalogId: c.id, id: c.id, type: c.type, extra: {}, pageToken: "" }); })
                    : [ask({ type: "tv", id: "", extra: {} })];
                return Promise.all(calls).then(function(answers) {
                    var seen = {};
                    var lines = [];
                    answers.forEach(function(r) {
                        rows(r).forEach(function(x) {
                            var xid = String((x && x.id) || "");
                            if (!xid || seen[xid]) return;
                            seen[xid] = true;
                            lines.push({
                                url: "lexia:" + xid,
                                title: String(x.name || ""),
                                name: picture(x),
                                provider: String((x.genres && x.genres[0]) || x.genre || "")
                            });
                        });
                    });
                    return lines;
                });
            };
            if (typeof module !== "undefined") module.exports = out;
        })();
    """.trimIndent()

}
