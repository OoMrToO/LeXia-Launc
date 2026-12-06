// LeXia: live TV channels from the installed provider repositories. Not Nuvio code.
package com.nuvio.tv

import android.content.Context
import com.nuvio.tv.core.plugin.PluginRuntime
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Some providers in the repositories are live TV ("Canlı TV", "Canlı Spor"): besides streams they
 * give a channel list (getCatalog), which the player's own code never asks for. Here the list is
 * asked through the same plugin runtime, by a few lines added after the provider's code that make
 * a special id answer with the catalogue; a channel's streams are asked with its id, as a live
 * provider expects ("tv:trt1"). Called off the main thread.
 */
object LeXiaLiveSources {

    class Channel(val provider: String, val providerName: String, val id: String, val name: String, val logo: String, val group: String)
    class Way(val url: String, val headers: Map<String, String>, val label: String)

    private const val CATALOG = "__lexia_catalog__"
    private val runtime by lazy { PluginRuntime() }

    /** A provider for live channels: it says "channel"/"live", or its name says Canlı TV. */
    fun isLive(types: List<String>, name: String): Boolean =
        types.any { it.lowercase() in setOf("channel", "channels", "live", "livetv", "iptv") } ||
            Regex("(?i)canl[ıi]\\s*(tv|spor|haber|yay[ıi]n|kanal)|\\blive\\s*tv\\b|\\biptv\\b").containsMatchIn(name)

    private fun isLive(s: ScraperInfo) = isLive(s.supportedTypes, s.name)

    fun providers(context: Context): List<ScraperInfo> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val repos = store.repositories.first().filter { it.enabled }.map { it.id }.toSet()
        store.scrapers.first().filter { it.enabled && it.type == RepositoryType.NUVIO_JS && it.repositoryId in repos && isLive(it) }
    }

    /** [id] when it is a live provider, switched on or not ("Dene" on the add-ons page). */
    fun liveProvider(context: Context, id: String): ScraperInfo? = runBlocking {
        LeXiaNuvio.pluginDataStore(context).scrapers.first().firstOrNull { it.id == id && it.type == RepositoryType.NUVIO_JS && isLive(it) }
    }

    /** Every channel of [scraper]'s catalogue. */
    fun channels(context: Context, scraper: ScraperInfo): List<Channel> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val code = store.getScraperCode(scraper.id)?.takeIf { it.isNotBlank() } ?: return@runBlocking emptyList()
        val settings = store.getScraperSettings(scraper.id)
        val found = withTimeoutOrNull(70_000L) {
            runCatching { runtime.executePlugin(code + CATALOG_SHIM, CATALOG, "tv", null, null, scraper.id, settings) }.getOrNull()
        }.orEmpty()
        found.mapNotNull { r ->
            val id = r.url.removePrefix("lexia:").trim()
            val name = r.title.trim()
            if (id.isEmpty() || name.isEmpty() || name == "Unknown") null
            else Channel(scraper.id, scraper.name, id, name, r.name.orEmpty().takeIf { it.startsWith("http") }.orEmpty(), r.provider.orEmpty())
        }.distinctBy { it.id }
    }

    /** The ways [providerId] gives to open channel [id], best first. */
    fun streams(context: Context, providerId: String, id: String): List<Way> = runBlocking {
        val store = LeXiaNuvio.pluginDataStore(context)
        val scraper = store.scrapers.first().firstOrNull { it.id == providerId } ?: return@runBlocking emptyList()
        val code = store.getScraperCode(providerId)?.takeIf { it.isNotBlank() } ?: return@runBlocking emptyList()
        val settings = store.getScraperSettings(providerId)
        val found = withTimeoutOrNull(45_000L) {
            runCatching { runtime.executePlugin(code, id, "tv", null, null, providerId, settings) }.getOrNull()
        }.orEmpty()
        found.filter { it.url.startsWith("http") }.map { Way(it.url, it.headers.orEmpty(), scraper.name) }
    }

    /**
     * Added after the provider's code: getStreams("__lexia_catalog__") answers with the catalogue,
     * each channel as one line (url = "lexia:" + its id, title its name, name its logo,
     * provider its category). Any other call goes to the provider as before.
     */
    private val CATALOG_SHIM = """

        ;(function() {
            var m = (typeof module !== "undefined" && module.exports) ? module.exports : {};
            var cat = m.getCatalog || globalThis.getCatalog;
            var streams = m.getStreams || globalThis.getStreams;
            var out = {};
            for (var k in m) out[k] = m[k];
            out.getStreams = function(id) {
                if (id !== "$CATALOG") return streams ? streams.apply(this, arguments) : Promise.resolve([]);
                if (!cat) return Promise.resolve([]);
                return Promise.resolve(cat({ type: "tv", id: "", extra: {} })).then(function(r) {
                    var metas = (r && r.metas) ? r.metas : (Array.isArray(r) ? r : []);
                    return metas.map(function(x) {
                        return {
                            url: "lexia:" + (x.id || ""),
                            title: String(x.name || ""),
                            name: String(x.logo || x.poster || ""),
                            provider: String((x.genres && x.genres[0]) || x.genre || "")
                        };
                    });
                });
            };
            if (typeof module !== "undefined") module.exports = out;
        })();
    """.trimIndent()
}
