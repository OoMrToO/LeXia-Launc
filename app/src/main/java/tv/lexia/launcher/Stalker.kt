package tv.lexia.launcher

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The owner's IPTV subscription: a Stalker (MAG) portal, signed in with the box's MAC address as a
 * MAG box does (handshake, profile, then channels, links and the programme guide). Every answer
 * comes as {"js": …}. Links are made fresh at each opening (they expire); the session is kept
 * alive while watching (the portal's watchdog), or the portal cuts the stream after a while.
 * Called off the main thread.
 */
internal class Stalker(portal: String, mac: String) {

    class Genre(val id: String, val title: String)
    class Channel(val id: String, val name: String, val number: Int, val cmd: String, val logo: String, val genre: String)
    class Programme(val title: String, val start: Long, val end: Long, val about: String)

    private val mac = mac.trim().uppercase()
    private val base: String = canonical(portal)
    /** Where the portal answers: the address given, else the usual places. */
    private val apis: List<String> = apiCandidates(base)
    @Volatile private var api: String = ""
    @Volatile private var token: String = ""
    @Volatile private var tokenAt = 0L

    private val http = OkHttpClient.Builder()
        .dns(com.nuvio.tv.LeXiaDns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** What a MAG box sends; a few portals turn anything else away. */
    val playHeaders: Map<String, String> get() = mapOf("User-Agent" to UA)

    /** Signs in (once per half hour, or again when the portal forgot us). */
    @Synchronized
    fun signIn(force: Boolean = false) {
        if (!force && token.isNotEmpty() && System.currentTimeMillis() - tokenAt < 30 * 60_000L) return
        var last: Exception? = null
        for (candidate in if (api.isNotEmpty()) listOf(api) + apis.filter { it != api } else apis) {
            try {
                val hs = call(candidate, mapOf("type" to "stb", "action" to "handshake", "token" to ""), auth = false)
                val t = (hs.opt("js") as? JSONObject)?.optString("token").orEmpty()
                if (t.isEmpty()) throw IOException("Portal oturum açmadı")
                api = candidate
                token = t
                tokenAt = System.currentTimeMillis()
                // The profile call is what tells the portal which box this is; some answer nothing useful.
                runCatching {
                    call(api, mapOf(
                        "type" to "stb", "action" to "get_profile", "hd" to "1", "ver" to VER,
                        "num_banks" to "2", "stb_type" to "MAG250", "image_version" to "218",
                        "video_out" to "hdmi", "auth_second_step" to "1", "hw_version" to "1.7-BD-00",
                        "not_valid_token" to "0", "api_signature" to "262", "prehash" to ""
                    ))
                }
                return
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("Portala ulaşılamadı")
    }

    fun genres(): List<Genre> {
        val js = ask(mapOf("type" to "itv", "action" to "get_genres")).opt("js") as? JSONArray ?: return emptyList()
        return (0 until js.length()).mapNotNull { js.optJSONObject(it) }.mapNotNull { g ->
            val id = g.optString("id")
            val title = g.optString("title").trim()
            if (id.isEmpty() || id == "*" || title.isEmpty()) null else Genre(id, title)
        }
    }

    fun channels(): List<Channel> {
        val js = ask(mapOf("type" to "itv", "action" to "get_all_channels")).opt("js")
        val data = when (js) {
            is JSONObject -> js.optJSONArray("data")
            is JSONArray -> js
            else -> null
        } ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }.mapNotNull { c ->
            val id = c.optString("id")
            val name = c.optString("name").trim()
            val cmd = c.optString("cmd")
            if (id.isEmpty() || name.isEmpty() || cmd.isEmpty()) return@mapNotNull null
            // Channels the portal marks for adults ask a MAG box for a PIN; here they are left out.
            if (c.optString("censored") == "1") return@mapNotNull null
            Channel(id, name, c.optString("number").toIntOrNull() ?: 0, cmd, logo(c.optString("logo")), c.optString("tv_genre_id"))
        }
    }

    /** A fresh address for [cmd] (the portal's links carry a short-lived key). */
    fun link(cmd: String): String {
        val js = ask(mapOf(
            "type" to "itv", "action" to "create_link", "cmd" to cmd, "series" to "",
            "forced_storage" to "undefined", "disable_ad" to "0", "download" to "0"
        )).opt("js")
        val raw = (js as? JSONObject)?.optString("cmd").orEmpty().ifEmpty { cmd }
        return clean(raw)
    }

    /** What is on [channelId] now and next. */
    fun guide(channelId: String): List<Programme> {
        val js = ask(mapOf("type" to "itv", "action" to "get_short_epg", "ch_id" to channelId, "size" to "4")).opt("js")
        val list = when (js) {
            is JSONArray -> js
            is JSONObject -> js.optJSONArray("data")
            else -> null
        } ?: return emptyList()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { p ->
            val start = p.optLong("start_timestamp") * 1000L
            val end = p.optLong("stop_timestamp") * 1000L
            val title = p.optString("name").trim()
            if (title.isEmpty() || start <= 0L || end <= start) null else Programme(title, start, end, p.optString("descr").trim())
        }
    }

    /** The portal's watchdog: a box that stops calling it is taken for switched off. */
    fun keepAlive() {
        runCatching { ask(mapOf("type" to "watchdog", "action" to "get_events", "event_active_id" to "0", "init" to "0", "cur_play_type" to "1")) }
    }

    /** One question; signed in first, and once more if the portal no longer knows the session. */
    private fun ask(params: Map<String, String>): JSONObject {
        signIn()
        return try {
            call(api, params).also { if (it.optString("js") == "Authorization failed.") throw IOException("auth") }
        } catch (e: Exception) {
            signIn(force = true)
            call(api, params)
        }
    }

    private fun call(endpoint: String, params: Map<String, String>, auth: Boolean = true): JSONObject {
        val url = endpoint.toHttpUrlOrNull()?.newBuilder() ?: throw IOException("Portal adresi geçersiz")
        params.forEach { (k, v) -> url.addQueryParameter(k, v) }
        url.addQueryParameter("JsHttpRequest", "1-xml")
        val req = Request.Builder().url(url.build())
            .header("User-Agent", UA)
            .header("X-User-Agent", "Model: MAG250; Link: WiFi")
            .header("Referer", base)
            .header("Accept", "*/*")
            .header("Cookie", "mac=${java.net.URLEncoder.encode(mac, "UTF-8")}; stb_lang=en; timezone=Europe%2FIstanbul")
            .apply { if (auth && token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .get().build()
        http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IOException("Portal izin vermedi (${r.code})")
            if (!r.isSuccessful) throw IOException("Portal ${r.code} döndürdü")
            val text = r.body?.string().orEmpty().trim()
            if (!text.startsWith("{")) throw IOException("Portal anlaşılmayan bir cevap verdi")
            return JSONObject(text)
        }
    }

    /** A logo path made into a full address on the portal. */
    private fun logo(raw: String): String {
        val v = raw.trim()
        if (v.isEmpty()) return ""
        if (v.startsWith("http")) return v
        val root = base.toHttpUrlOrNull() ?: return ""
        return if (v.startsWith("/")) "${root.scheme}://${root.host}:${root.port}$v"
        else "${root.scheme}://${root.host}:${root.port}/stalker_portal/misc/logos/320/$v"
    }

    companion object {
        private const val UA = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        private const val VER = "ImageDescription: 0.2.18-r23-250; ImageDate: Thu Sep 13 11:31:16 EEST 2018; PORTAL version: 5.6.2; API Version: JS API version: 343; STB API version: 146; Player Engine version: 0x58c"
        private val MAC = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

        fun validMac(mac: String) = MAC.matches(mac.trim().uppercase())

        /** "00:1a:79:…" in any form ("001A79…", dashes) as the portal wants it. */
        fun normalMac(raw: String): String {
            val hex = raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
            return if (hex.length == 12) hex.chunked(2).joinToString(":") else raw.trim().uppercase()
        }

        /** "host:port/c" → "http://host:port/c/". */
        fun canonical(raw: String): String {
            var v = raw.trim()
            if (!v.contains("://")) v = "http://$v"
            return if (v.endsWith("/")) v else "$v/"
        }

        private fun apiCandidates(base: String): List<String> {
            val u: HttpUrl = base.toHttpUrlOrNull() ?: return emptyList()
            val root = "${u.scheme}://${u.host}:${u.port}"
            val path = u.encodedPath
            val list = ArrayList<String>()
            if (path.endsWith(".php")) list.add(base.trimEnd('/'))
            if (path.contains("stalker_portal")) list.add("$root/stalker_portal/server/load.php")
            list.add("$root/portal.php")
            list.add("$root/stalker_portal/server/load.php")
            // "http://host/c/" boxes: the portal sits one level up from "/c/".
            val parent = path.trimEnd('/').substringBeforeLast('/', "")
            if (parent.isNotEmpty()) list.add("$root$parent/portal.php")
            return list.distinct()
        }

        /** "ffmpeg http://…" → "http://…". */
        private fun clean(cmd: String): String {
            val v = cmd.trim()
            val at = v.indexOf("http")
            return if (at > 0) v.substring(at).trim() else v
        }
    }
}
