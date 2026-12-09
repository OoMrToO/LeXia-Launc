// LeXia: keeps live-TV providers out of film and series searches. Not Nuvio code.
package com.nuvio.tv

import android.content.Context
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Some providers in the repositories are live TV ("Canlı TV", "Canlı Spor"). LeXia has no live TV
 * (removed, 9 Aralık): such a provider is recognised (its manifest's `pluginType` too, which the
 * player's copy leaves out) and kept out of series searches, where it would only cost time.
 */
object LeXiaLiveSources {


    /** A provider as its repository's manifest describes it: its kind, and its catalogues (id, type). */
    class Described(val pluginType: String, val catalogs: List<Pair<String, String>>)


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

}
