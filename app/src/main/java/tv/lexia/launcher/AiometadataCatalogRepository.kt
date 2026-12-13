package tv.lexia.launcher

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Reads the configured AIOMetadata Stremio catalogs already installed in LeXia.
 *
 * AIOMetadata is a catalog/metadata source, not a stream resolver. AIOStreams remains in the
 * normal Stremio stream-addon chain. Requests are bounded and cached so a slow catalog cannot
 * hold up the TV's main thread or repeatedly hit a public instance.
 */
internal class AiometadataCatalogRepository(context: Context) {
    private val app = context.applicationContext
    private val addons = MediaAddonRepository(app)

    data class CatalogRow(val title: String, val items: List<Pick>)

    private data class Descriptor(val baseUrl: String, val type: String, val id: String, val name: String)

    fun rows(kind: String): List<CatalogRow> {
        if (kind != "movie" && kind != "tv") return emptyList()
        val now = System.currentTimeMillis()
        val active = addons.installedAddons().filter { it.enabled }
        val cacheKey = kind + "|" + active.joinToString("|") { it.baseUrl }
        synchronized(cache) {
            cache[cacheKey]?.takeIf { now - it.first < CACHE_MS }?.let { return it.second }
        }
        val result = ArrayList<CatalogRow>()
        val descriptors = installedCatalogs(kind, active)
        for (catalog in descriptors.take(MAX_CATALOGS)) {
            try {
                val items = fetch(catalog, 0)
                if (items.isNotEmpty()) {
                    result.add(CatalogRow(catalog.name.take(80), items))
                }
            } catch (_: Exception) {
                // A catalog that is offline or malformed must not hide other catalogs or TMDB rows.
            }
        }
        synchronized(cache) {
            if (result.isNotEmpty()) cache[cacheKey] = now to result else cache.remove(cacheKey)
        }
        return result
    }

    private fun installedCatalogs(kind: String, activeAddons: List<InstalledMediaAddon>): List<Descriptor> {
        val stremioType = if (kind == "tv") "series" else "movie"
        val result = ArrayList<Descriptor>()
        for (addon in activeAddons) {
            // Do not treat every installed catalog addon as AIOMetadata; other add-ons keep their
            // existing behavior and remain available to their own screens.
            if (!addon.name.contains("AIO", true) && !addon.id.contains("aio.metadata", true) &&
                !addon.name.contains("metadata", true)) continue
            val manifestUrl = manifestUrl(addon.baseUrl) ?: continue
            val manifest = getJson(manifestUrl) ?: continue
            val catalogs = manifest.optJSONArray("catalogs") ?: continue
            for (i in 0 until catalogs.length()) {
                val item = catalogs.optJSONObject(i) ?: continue
                val type = item.optString("type").lowercase()
                val id = item.optString("id").trim()
                if (type != stremioType || id.isBlank() || id.length > 200) continue
                val name = item.optString("name").ifBlank { id }
                if (!seasonIsVisible(name)) continue
                result.add(Descriptor(addon.baseUrl, type, id, name))
            }
        }
        return result.distinctBy { "${it.baseUrl}|${it.type}|${it.id}" }
    }

    /**
     * Seasonal collections are intentionally absent outside their window. The dates use
     * Europe/Istanbul so a TV's UTC setting cannot make a category appear a day early or late.
     */
    private fun seasonIsVisible(name: String): Boolean {
        val key = name.lowercase(java.util.Locale("tr", "TR"))
        val calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"))
        val month = calendar.get(java.util.Calendar.MONTH) + 1
        val day = calendar.get(java.util.Calendar.DAY_OF_MONTH)
        fun between(startMonth: Int, startDay: Int, endMonth: Int, endDay: Int): Boolean {
            val current = month * 100 + day
            val start = startMonth * 100 + startDay
            val end = endMonth * 100 + endDay
            return if (start <= end) current in start..end else current >= start || current <= end
        }
        return when {
            listOf("yılbaşı", "yilbasi", "yeni yıl", "new year", "newyear", "noel", "christmas", "holiday season", "year-end").any { it in key } ->
                between(11, 15, 1, 7)
            listOf("halloween", "cadılar bayramı", "cadilar bayrami").any { it in key } ->
                between(10, 1, 11, 2)
            listOf("valentine", "sevgililer günü", "sevgililer gunu").any { it in key } ->
                between(2, 1, 2, 15)
            listOf("summer", "yaz koleksiyonu", "yaz filmleri").any { it in key } ->
                between(6, 1, 8, 31)
            listOf("winter", "kış koleksiyonu", "kis koleksiyonu", "kış filmleri", "kis filmleri").any { it in key } ->
                between(12, 1, 2, 28)
            listOf("spring", "bahar koleksiyonu", "bahar filmleri").any { it in key } ->
                between(3, 1, 5, 31)
            listOf("autumn", "fall", "sonbahar koleksiyonu", "sonbahar filmleri").any { it in key } ->
                between(9, 1, 11, 30)
            else -> true
        }
    }

    private fun fetch(catalog: Descriptor, skip: Int): List<Pick> {
        val base = catalog.baseUrl.toHttpUrlOrNull() ?: return emptyList()
        val builder = base.newBuilder()
            .addPathSegment("catalog")
            .addPathSegment(catalog.type)
            .addPathSegment(catalog.id)
        if (skip > 0) builder.addPathSegment("skip=$skip.json")
        val root = getJson(builder.build().toString()) ?: return emptyList()
        val metas = root.optJSONArray("metas") ?: return emptyList()
        return (0 until minOf(metas.length(), MAX_ITEMS)).mapNotNull { index ->
            val item = metas.optJSONObject(index) ?: return@mapNotNull null
            toPick(item, catalog.type)
        }.distinctBy { if (it.id > 0) "${it.kind}:${it.id}" else it.imdbId.ifBlank { it.title.lowercase() } }
    }

    private fun toPick(item: JSONObject, type: String): Pick? {
        val title = item.optString("name").ifBlank { item.optString("title") }.trim()
        if (title.isBlank()) return null
        val rawId = item.optString("id").trim()
        val imdb = item.optString("imdb_id").ifBlank { rawId.takeIf { it.matches(Regex("^tt[0-9]{7,10}$")) }.orEmpty() }
        val tmdbId = when {
            rawId.matches(Regex("^\\d{1,10}$")) -> rawId.toIntOrNull() ?: 0
            rawId.startsWith("tmdb:", true) -> rawId.substringAfter("tmdb:").substringAfterLast(':').toIntOrNull() ?: 0
            else -> 0
        }
        val kind = if (type == "series") "tv" else "movie"
        val releaseInfo = item.optString("releaseInfo").ifBlank { item.optString("year") }
        val year = Regex("\\b(19|20|21)\\d{2}\\b").find(releaseInfo)?.value.orEmpty()
        val release = releaseInfo.takeIf { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) }.orEmpty()
        val genres = strings(item.optJSONArray("genres"))
            .flatMap { TmdbDiscover.canonicalGenreNames(kind, it) }.distinct().take(12)
        val rating = item.optDouble("imdbRating", item.optDouble("imdb_rating", item.optDouble("rating", 0.0)))
        val runtime = item.optInt("runtime", 0).takeIf { it > 0 }
            ?: item.optString("runtime").filter { it.isDigit() }.toIntOrNull()?.coerceAtMost(1000) ?: 0
        val poster = safeImage(item.optString("poster"))
        val backdrop = safeImage(item.optString("background").ifBlank { item.optString("backdrop") })
        val logo = safeImage(item.optString("logo"))
        val overview = item.optString("description").ifBlank { item.optString("overview") }.take(4000)
        val meta = listOfNotNull(year.takeIf { it.isNotBlank() }, genres.take(3).takeIf { it.isNotEmpty() }?.joinToString(", "))
            .joinToString("   ·   ")
        return Pick(
            title = title.take(200),
            meta = meta,
            overview = overview,
            backdrop = backdrop,
            reason = "AIOMetadata",
            trailer = "",
            logo = logo,
            imdb = rating.coerceIn(0.0, 10.0),
            year = year,
            genres = genres,
            runtime = runtime,
            poster = poster,
            kind = kind,
            release = release,
            id = tmdbId,
            imdbId = imdb.takeIf { it.matches(Regex("^tt[0-9]{7,10}$")) }.orEmpty(),
            originalTitle = item.optString("originalTitle").take(200),
            tmdb = item.optDouble("tmdbRating", 0.0).coerceIn(0.0, 10.0)
        ).takeIf { it.poster.isNotBlank() || it.backdrop.isNotBlank() }
    }

    private fun safeImage(raw: String): String {
        val value = raw.trim()
        if (value.startsWith("https://", true) && value.length <= 2048 &&
            !value.any { it.isWhitespace() } && value.none { it == '\r' || it == '\n' }) return value
        if (value.matches(Regex("^/[A-Za-z0-9_-]+\\.(jpg|jpeg|png|webp)$"))) return value
        return ""
    }

    private fun manifestUrl(base: String): String? {
        val url = base.toHttpUrlOrNull() ?: return null
        val builder = url.newBuilder()
        if (url.encodedPath.endsWith("/manifest.json")) return url.toString()
        return builder.addPathSegment("manifest.json").build().toString()
    }

    private fun getJson(url: String): JSONObject? {
        val request = Request.Builder().url(url)
            .header("User-Agent", "LeXia/MediaCenter")
            .header("Accept", "application/json")
            .get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > MAX_BYTES) return null
            val text = body.string()
            if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
            return runCatching { JSONObject(text) }.getOrNull()
        }
    }

    private fun strings(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }

    companion object {
        private const val MAX_CATALOGS = 8
        private const val MAX_ITEMS = 30
        private const val MAX_BYTES = 2 * 1024 * 1024
        private const val CACHE_MS = 20 * 60 * 1000L
        private val cache = HashMap<String, Pair<Long, List<CatalogRow>>>()
        private val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
