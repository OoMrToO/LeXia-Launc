package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Canlı TV › Radyo: Türkiye's radio stations, from radio-browser.info (a free, open list run by
 * volunteers; every station there is a public stream). The most-liked first, broken ones left out.
 * Kept on the device for three days, and the kept list stands in when the list does not answer.
 */
internal object LiveRadio {

    class Station(val id: String, val name: String, val url: String, val logo: String)

    const val GROUP = "Radyo"
    /** A radio channel's key starts with this; its one source is the stream itself. */
    const val KEY = "r:"
    const val BASE = "radio:"

    /** Tests put their own stations here. */
    @Volatile internal var forTest: (() -> List<Station>)? = null

    private val HOSTS = listOf("de1.api.radio-browser.info", "de2.api.radio-browser.info", "fi1.api.radio-browser.info")
    private const val KEEP_MS = 3 * 24 * 60 * 60_000L
    private const val MAX = 80

    private fun file(ctx: Context) = File(ctx.filesDir, "live_radio.json")

    fun stations(ctx: Context): List<Station> {
        forTest?.let { return it() }
        if (!Prefs(ctx).liveRadio) return emptyList()
        val f = file(ctx)
        val kept = read(f)
        if (kept.isNotEmpty() && System.currentTimeMillis() - f.lastModified() < KEEP_MS) return kept
        val fresh = fetch()
        if (fresh.isNotEmpty()) {
            try {
                f.writeText(JSONArray().apply {
                    fresh.forEach { put(JSONObject().put("i", it.id).put("n", it.name).put("u", it.url).put("o", it.logo)) }
                }.toString())
            } catch (_: Exception) {
            }
            return fresh
        }
        return kept
    }

    private fun read(f: File): List<Station> = try {
        val a = JSONArray(f.readText())
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Station(it.optString("i"), it.optString("n"), it.optString("u"), it.optString("o")) }
            .filter { it.url.startsWith("http") }
    } catch (e: Exception) {
        emptyList()
    }

    private fun fetch(): List<Station> {
        for (host in HOSTS) {
            val list = try {
                parse(get("https://$host/json/stations/search?countrycode=TR&order=votes&reverse=true&hidebroken=true&limit=200"))
            } catch (e: Exception) {
                null
            }
            if (!list.isNullOrEmpty()) return list
        }
        return emptyList()
    }

    private fun get(address: String): String {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 12_000
        c.setRequestProperty("User-Agent", "LeXia/1.0")
        return try {
            if (c.responseCode != HttpURLConnection.HTTP_OK) "" else c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** The stations worth showing: a stream the player can open, one card per name. */
    internal fun parse(text: String): List<Station> {
        val a = JSONArray(text)
        val seen = HashSet<String>()
        val out = ArrayList<Station>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
            if (!url.startsWith("http")) continue
            if (o.has("lastcheckok") && o.optInt("lastcheckok", 1) == 0) continue
            val codec = o.optString("codec").uppercase()
            if (codec.isNotBlank() && codec != "UNKNOWN" && listOf("MP3", "AAC", "AAC+", "OGG", "OPUS", "FLAC").none { codec.startsWith(it) }) continue
            val name = clean(o.optString("name"))
            if (name.isBlank() || !seen.add(name.lowercase(java.util.Locale("tr", "TR")))) continue
            val id = o.optString("stationuuid").ifBlank { name.lowercase().replace(Regex("[^a-z0-9]+"), "-") }
            out.add(Station(id, name, url, o.optString("favicon").takeIf { it.startsWith("http") }.orEmpty()))
            if (out.size >= MAX) break
        }
        return out
    }

    /** "  Power FM  - Türkiye's No.1 " → "Power FM": what follows a dash or a bar is a slogan. */
    internal fun clean(raw: String): String =
        raw.replace(Regex("\\s+[-|–—]\\s+.*$"), "").replace(Regex("\\s+"), " ").trim().take(40)
}
