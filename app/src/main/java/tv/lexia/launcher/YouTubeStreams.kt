package tv.lexia.launcher

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Where a trailer's picture and sound can be fetched directly, so it plays in LeXia's own player
 * with nothing of YouTube's page around it.
 *
 * [audio] is null when [video] already carries the sound (an HLS list or a single file).
 * [userAgent] is the one the addresses were given to; YouTube refuses them to another.
 */
internal data class TrailerSource(
    val video: String,
    val audio: String?,
    val hls: Boolean,
    val userAgent: String,
    /** The texts it carries, for its Turkish lines ([TrailerWords]). */
    val texts: List<TrailerText>,
    val height: Int,
    /** The video's own title on YouTube ("… Türkçe Altyazılı Fragman"): tells what it really is. */
    val title: String = "",
    /** A Turkish sound track was found among the video's dubs and is the one chosen. */
    val turkishAudio: Boolean = false,
    /** The YouTube channel it is on ("UIP Türkiye"): tells an official trailer from anyone's upload. */
    val channel: String = "",
    /**
     * Where YouTube's end screen starts (ms; 0 unknown): the studio's "abone ol" / "SUBSCRIBE" card
     * is drawn into the last seconds, so the trailer ends there (TV photo, 20 Aralık: Netflix card).
     */
    val endAt: Long = 0L,
    /** How loud to play it, so every trailer is as loud as the next ([YouTubeStreams.level]). */
    val level: Float = 1f,
    /** It came quieter than the others: so many dB up ([TrailerLoudness]). */
    val lift: Int = 0
) {
    /** Where it ends when it is [length] long, without the card its page put after it; 0: with the video. */
    fun end(length: Long): Long = TrailerTrim.end(channel, title, length, endAt)
}

/**
 * Asks YouTube's player service for a video's streams, the way YouTube's own apps do.
 *
 * This is not an official interface: YouTube changes it without notice and it then stops working
 * until LeXia is updated. Every failure here answers null, and the caller falls back to YouTube's
 * embedded player, so a trailer never depends on this alone.
 */
internal object YouTubeStreams {

    private class Client(val name: String, val number: String, val version: String, val userAgent: String, val context: JSONObject)

    private fun context(vararg pairs: Pair<String, Any>) = JSONObject().apply {
        pairs.forEach { (k, v) -> put(k, v) }
        put("hl", "tr")
        put("gl", "TR")
    }

    // The apps asked, in order; the first that hands out usable streams wins.
    private val clients = listOf(
        Client(
            "VISIONOS", "101", "1.02",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            context(
                "clientName" to "VISIONOS", "clientVersion" to "1.02", "deviceMake" to "Apple",
                "deviceModel" to "RealityDevice17,1", "osName" to "visionOS", "osVersion" to "26.5.23O471"
            )
        ),
        // The Quest's YouTube app (yt-dlp, 20 Aralık 2026): another app YouTube still answers without a sign-in.
        Client(
            "ANDROID_VR", "28", "1.65.10",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            context(
                "clientName" to "ANDROID_VR", "clientVersion" to "1.65.10", "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3", "androidSdkVersion" to 32, "osName" to "Android", "osVersion" to "12L"
            )
        ),
        Client(
            "ANDROID", "3", "20.10.35",
            "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
            context(
                "clientName" to "ANDROID", "clientVersion" to "20.10.35", "osName" to "Android",
                "osVersion" to "14", "platform" to "MOBILE", "androidSdkVersion" to 34
            )
        ),
        Client(
            "IOS", "5", "20.10.1",
            "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
            context(
                "clientName" to "IOS", "clientVersion" to "20.10.1", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "17.4.0.21E219", "platform" to "MOBILE"
            )
        )
    )

    private const val BROWSER = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    private const val PUBLIC_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val VISITOR_LIFE_MS = 6 * 60 * 60 * 1000L
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val KEY = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
    private val VISITOR = Regex("\"VISITOR_DATA\":\"([^\"]+)\"")

    /** Also for a trailer's texts ([TrailerWords]): the line to YouTube is open already. */
    internal val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    /** The player service's answer; another one in tests. */
    @Volatile internal var send: (Request) -> okhttp3.Response = { http.newCall(it).execute() }

    @Volatile private var apiKey = PUBLIC_KEY
    @Volatile private var visitor = ""
    @Volatile private var visitorAt = 0L

    /**
     * YouTube asked every app to "sign in to confirm you're not a bot" (since 19 Aralık 2026 it does
     * so widely; yt-dlp has no way round it either). Until then nobody here asks again: callers go
     * straight to YouTube's embedded player, which a browser still gets, instead of waiting seconds
     * for each trailer. 0: YouTube gives its streams. Once its time is over it is not forgotten: [look] asks in the
     * background, and no trailer waits for the answer.
     */
    @Volatile private var blockedUntil = 0L
    private const val BLOCKED_MS = 20 * 60 * 1000L
    /** Asked too often (429), and it does not say for how long to stay away. */
    private const val BUSY_MS = 5 * 60 * 1000L

    /** YouTube was asked too often (429): nobody here asks again for [forMs], as with the bot check ([blocked]). */
    private class TooOften(val forMs: Long) : java.io.IOException("asked too often")

    /**
     * YouTube is refusing direct streams: use its embedded player. So it stays until YouTube was seen to give them again
     * (30 Aralık: every twenty minutes one trailer waited up to eight seconds to be refused anew).
     */
    fun blocked(): Boolean {
        val until = blockedUntil
        if (until == 0L) return false
        if (System.currentTimeMillis() >= until) Perf.fetch("youtube-look") { look() }
        return true
    }

    /** A video that is always there, only to see whether YouTube answers LeXia. */
    private const val ANY = "dQw4w9WgXcQ"
    /** No answer either way (no internet): looked at again after this. */
    private const val LOOK_AGAIN_MS = 2 * 60 * 1000L

    /** Whether YouTube gives its streams again; not on the main thread, and nobody waits for it. */
    internal fun look() {
        val was = blockedUntil
        if (was == 0L || System.currentTimeMillis() < was) return
        var refused = false
        val source = try {
            refreshVisitor(force = false)
            askTwice(
                ask = { count -> askClients(ANY, 1080, { true }, false, { _, _, _ -> true }, count) },
                refresh = { refreshVisitor(force = true) },
                haveVisitor = { visitor.isNotEmpty() },
                block = { refused = true; markBlocked() }
            )
        } catch (e: TooOften) {
            refused = true
            markBlocked(e.forMs)
            null
        } catch (_: Exception) {
            null
        }
        // Told "too many" meanwhile, for the texts alone.
        if (refused || blockedUntil != was) return
        if (source == null) {
            blockedUntil = System.currentTimeMillis() + LOOK_AGAIN_MS
            return
        }
        blockedUntil = 0L
        try { disk?.edit()?.putLong("blocked_until", 0L)?.apply() } catch (_: Exception) {}
    }

    @Volatile private var disk: android.content.SharedPreferences? = null

    /**
     * At start, off the main thread: the last bot check is remembered across launches, so the first
     * trailer after opening LeXia does not wait for it again, and the embedded player is readied
     * ([HeroWeb.warm]) while nothing else happens.
     */
    fun init(ctx: android.content.Context) {
        val app = ctx.applicationContext
        Perf.later("youtube-blocked") {
            val d = app.getSharedPreferences("youtube", android.content.Context.MODE_PRIVATE)
            disk = d
            val until = d.getLong("blocked_until", 0L)
            if (until > blockedUntil) blockedUntil = until
            // Only when trailers play by themselves here (behind the pages, or in the screensaver).
            val prefs = Prefs(app)
            if (blocked() && !Fx.lite && (prefs.heroTrailer || prefs.cardTrailer || prefs.saverStyle != "stills")) HeroWeb.warm(app)
        }
    }

    private fun markBlocked(forMs: Long = BLOCKED_MS) {
        blockedUntil = System.currentTimeMillis() + forMs
        try { disk?.edit()?.putLong("blocked_until", blockedUntil)?.apply() } catch (_: Exception) {}
    }

    /** Found sources, kept a while: a trailer watched again (or readied ahead in a marathon) starts at once. */
    private val cache = LinkedHashMap<String, Pair<Long, TrailerSource>>()
    private const val SOURCE_LIFE_MS = 30 * 60 * 1000L

    /** Videos every app said are not there, and until when they are not asked about again (nine questions each time before). */
    private val gone = LinkedHashMap<String, Long>()

    /**
     * The best source for this video on this TV, or null. Blocks; call it off the main thread.
     * [maxHeight] is the tallest picture worth fetching; [canDecode] says whether the TV plays a
     * codec ("avc1", "vp9", "av01").
     */
    fun find(
        id: String,
        maxHeight: Int,
        canDecode: (String) -> Boolean,
        hdr: Boolean = false,
        /** The TV's chip plays this codec at this width and height ([TrailerDecoders.fits]). */
        fits: (String, Int, Int) -> Boolean = TrailerDecoders::fits
    ): TrailerSource? {
        if (!ID.matches(id)) return null
        if (OwnTrailers.mine(id)) return OwnTrailers.source(id)
        // The same trailer can be wanted at another size (home screen, trailer page) or in HDR.
        val slot = "$id|$maxHeight|$hdr"
        synchronized(cache) {
            cache[slot]?.let { (at, source) -> if (System.currentTimeMillis() - at < SOURCE_LIFE_MS) return source }
            if ((gone[id] ?: 0L) > System.currentTimeMillis()) return null
        }
        if (blocked()) return null
        return try {
            refreshVisitor(force = false)
            val source = askTwice(
                ask = { count -> askClients(id, maxHeight, canDecode, hdr, fits, count) },
                refresh = { refreshVisitor(force = true) },
                haveVisitor = { visitor.isNotEmpty() },
                block = { markBlocked() },
                gone = {
                    synchronized(cache) {
                        gone[id] = System.currentTimeMillis() + SOURCE_LIFE_MS
                        while (gone.size > 100) gone.remove(gone.keys.first())
                    }
                }
            )
            if (source != null) synchronized(cache) {
                cache[slot] = System.currentTimeMillis() to source
                while (cache.size > 12) cache.remove(cache.keys.first())
            }
            source
        } catch (e: TooOften) {
            markBlocked(e.forMs)
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * "Sign in" because YouTube took the TV for a bot. The same answer comes for an age-restricted or
     * private video, which is that video's own; it is not a block of every trailer (20 Aralık denetimi).
     */
    internal fun botCheck(status: JSONObject?): Boolean {
        if (status == null || text(status, "status") != "LOGIN_REQUIRED") return false
        val why = buildString {
            append(text(status, "reason"))
            status.optJSONArray("messages")?.let { a -> (0 until a.length()).forEach { append(' ').append(a.optString(it)) } }
        }.lowercase()
        return NOT_A_BLOCK.none { it in why }
    }

    /** Words of the "sign in" answers that are about the video itself (age, private), as YouTube writes them. */
    private val NOT_A_BLOCK = listOf("yaşınızı", "yaş sınır", "your age", "age-restricted", "age restricted", "gizli video", "video gizli", "private video", "video is private")

    /** Every app that answered asked to sign in (the bot check); [count]: [0] answered, [1] of them refused. */
    internal fun allRefused(count: IntArray) = count[0] > 0 && count[1] == count[0]

    /**
     * Asks the apps; with no source, asks once more with a fresh visitor id. "Sign in" from every app
     * often only means the visitor id went stale, so the bot check is believed (and remembered for
     * [BLOCKED_MS], [block]) only when the second round, after the refresh, refuses too
     * (20 Aralık: the first refusal was taken as a block and the refresh never ran).
     * A video every one of them says is not there ([2] of the count) stays so with a new id too: [gone], and not asked again.
     */
    internal fun askTwice(
        ask: (IntArray) -> TrailerSource?,
        refresh: () -> Unit,
        haveVisitor: () -> Boolean,
        block: () -> Unit,
        gone: () -> Unit = {}
    ): TrailerSource? {
        val first = IntArray(3)
        ask(first)?.let { return it }
        if (first[2] == clients.size) {
            gone()
            return null
        }
        val refused = allRefused(first)
        if (!refused && !haveVisitor()) return null
        refresh()
        val second = IntArray(3)
        ask(second)?.let { return it }
        if (refused && allRefused(second)) block()
        return null
    }

    /** A source that would not play is not offered again. */
    fun forget(id: String) {
        synchronized(cache) { cache.keys.filter { it.startsWith("$id|") }.forEach { cache.remove(it) } }
    }

    internal fun clearForTests() = synchronized(cache) {
        cache.clear()
        gone.clear()
    }

    private fun askClients(id: String, maxHeight: Int, canDecode: (String) -> Boolean, hdr: Boolean, fits: (String, Int, Int) -> Boolean, count: IntArray): TrailerSource? {
        for (client in clients) {
            if (Thread.currentThread().isInterrupted) return null
            val answer = try {
                player(id, client)
            } catch (e: TooOften) {
                throw e
            } catch (_: Exception) {
                continue
            }
            count[0]++
            val status = answer.optJSONObject("playabilityStatus")
            if (botCheck(status)) count[1]++
            if (status != null && text(status, "status") == "ERROR") count[2]++
            val found = pick(answer, client.userAgent, maxHeight, canDecode, hdr, fits) ?: continue
            if (found.texts.isNotEmpty()) return found
            // This app of YouTube's lists no texts: the next ones are asked for them only.
            for (other in clients) {
                if (other === client || Thread.currentThread().isInterrupted) continue
                val texts = try {
                    texts(player(id, other))
                } catch (e: TooOften) {
                    // This one is here and plays; the next ones wait.
                    markBlocked(e.forMs)
                    return found
                } catch (_: Exception) {
                    continue
                }
                if (texts.isNotEmpty()) return found.copy(texts = texts)
            }
            return found
        }
        return null
    }

    /** The visitor id YouTube gives every new browser; the player service wants one. */
    private fun refreshVisitor(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && visitor.isNotEmpty() && now - visitorAt < VISITOR_LIFE_MS) return
        try {
            val request = Request.Builder()
                .url("https://www.youtube.com/watch?v=dQw4w9WgXcQ&hl=en")
                .header("User-Agent", BROWSER)
                .header("Accept-Language", "en-US,en;q=0.9")
                // Skips the cookie question some countries get instead of the page.
                .header("Cookie", "SOCS=CAI")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return
                val html = response.body?.source()?.let { source ->
                    source.request(1_500_000)
                    source.buffer.clone().readUtf8(minOf(source.buffer.size, 1_500_000))
                }.orEmpty()
                KEY.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { apiKey = it }
                VISITOR.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let {
                    visitor = it
                    visitorAt = now
                }
            }
        } catch (_: Exception) {
            // Without a visitor id some apps still answer; the caller simply tries.
        }
    }

    private fun player(id: String, client: Client): JSONObject {
        val body = JSONObject()
            .put("videoId", id)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("context", JSONObject().put("client", client.context))
            .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("html5Preference", "HTML5_PREF_WANTS")))
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?key=$apiKey&prettyPrint=false")
            .header("User-Agent", client.userAgent)
            .header("Accept-Language", "tr-TR,tr;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .header("X-YouTube-Client-Name", client.number)
            .header("X-YouTube-Client-Version", client.version)
            .apply { if (visitor.isNotEmpty()) header("X-Goog-Visitor-Id", visitor) }
            .post(body.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()))
            .build()
        send(request).use { response ->
            if (response.code == 429) throw TooOften(
                response.header("Retry-After")?.trim()?.toLongOrNull()?.let { (it.coerceIn(0L, 86_400L) * 1000).coerceIn(60_000L, BLOCKED_MS) } ?: BUSY_MS
            )
            check(response.isSuccessful) { "player service answered ${response.code}" }
            // Capped while reading, not after: a runaway answer cannot fill a weak TV's memory.
            val text = response.body?.byteStream()?.let { Net.readCapped(it, 3_000_000).toString(Charsets.UTF_8) }.orEmpty()
            return JSONObject(text)
        }
    }

    // ---------- Choosing among what the service lists ----------

    private fun items(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    private fun text(o: JSONObject, name: String): String =
        if (o.isNull(name)) "" else o.optString(name)

    private fun codecOf(mime: String): String {
        val codecs = mime.substringAfter("codecs=\"", "").substringBefore('"').lowercase()
        return when {
            codecs.startsWith("avc1") -> "avc1"
            codecs.startsWith("vp9") || codecs.startsWith("vp09") -> "vp9"
            codecs.startsWith("av01") -> "av01"
            else -> codecs.substringBefore('.')
        }
    }

    private fun isHdr(format: JSONObject): Boolean {
        val transfer = format.optJSONObject("colorInfo")?.let { text(it, "transferCharacteristics") }.orEmpty()
        return "SMPTEST2084" in transfer || "ARIB_STD_B67" in transfer || text(format, "qualityLabel").contains("HDR", true)
    }

    /**
     * Reads one answer of the player service. Preference: separate picture and sound (the sharpest
     * the TV can decode, not taller than [maxHeight]), then an HLS list, then a single small file.
     */
    internal fun pick(
        answer: JSONObject,
        userAgent: String,
        maxHeight: Int,
        canDecode: (String) -> Boolean,
        /** The screen shows HDR (and the picture goes to a surface that can): HDR pictures first. */
        hdr: Boolean = false,
        /** The TV's chip plays this codec at this size: a bigger picture it cannot decode is passed over. */
        fits: (String, Int, Int) -> Boolean = { _, _, _ -> true }
    ): TrailerSource? {
        val status = answer.optJSONObject("playabilityStatus")?.let { text(it, "status") }.orEmpty()
        if (status.isNotEmpty() && status != "OK") return null
        val data = answer.optJSONObject("streamingData") ?: return null
        val texts = texts(answer)
        val adaptive = items(data.optJSONArray("adaptiveFormats")).filter { text(it, "url").startsWith("https://") }

        val pictures = adaptive
            .filter { text(it, "mimeType").startsWith("video/") && (hdr || !isHdr(it)) && it.optInt("height") > 0 }
            .filter { canDecode(codecOf(text(it, "mimeType"))) }
        val title = answer.optJSONObject("videoDetails")?.let { text(it, "title") }.orEmpty()
        val channel = answer.optJSONObject("videoDetails")?.let { text(it, "author") }.orEmpty()
        val endAt = endScreenAt(answer)
        val allSounds = adaptive.filter { text(it, "mimeType").startsWith("audio/") }.filter { !it.optBoolean("isDrc", false) }
        // A trailer with several dubs lists each: the Turkish one when there is one, else the video's own.
        val turkish = allSounds.filter { a ->
            val t = a.optJSONObject("audioTrack") ?: return@filter false
            text(t, "id").startsWith("tr") || text(t, "displayName").lowercase().let { "türk" in it || "turk" in it }
        }
        val sounds = turkish.ifEmpty {
            allSounds.filter { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) ?: true }
        }
        if (pictures.isNotEmpty() && sounds.isNotEmpty()) {
            val fitting = pictures.filter {
                it.optInt("height") <= maxHeight && it.optInt("width") <= maxHeight * 16 / 9 &&
                    fits(codecOf(text(it, "mimeType")), it.optInt("width"), it.optInt("height"))
            }
            val picture = (fitting.ifEmpty { pictures.filter { it.optInt("height") == pictures.minOf { p -> p.optInt("height") } } })
                .sortedWith(
                    compareByDescending<JSONObject> { if (hdr && isHdr(it)) 1 else 0 }
                        .thenByDescending { it.optInt("height") }
                        // 60 frames a second doubles the work for no gain in a trailer.
                        .thenBy { if (it.optInt("fps", 30) > 30) 1 else 0 }
                        .thenBy { when (codecOf(text(it, "mimeType"))) { "avc1" -> 0; "vp9" -> 1; else -> 2 } }
                        .thenByDescending { it.optLong("bitrate") }
                ).first()
            val sound = sounds.sortedWith(
                compareBy<JSONObject> { if (text(it, "mimeType").startsWith("audio/mp4")) 0 else 1 }
                    .thenByDescending { it.optLong("bitrate") }
            ).first()
            return TrailerSource(text(picture, "url"), text(sound, "url"), false, userAgent, texts, picture.optInt("height"), title, turkish.isNotEmpty(), channel, endAt, level(answer, sound))
        }

        val list = text(data, "hlsManifestUrl")
        if (list.startsWith("https://")) return TrailerSource(list, null, true, userAgent, texts, 0, title, channel = channel, endAt = endAt, level = level(answer, null))

        val single = items(data.optJSONArray("formats"))
            .filter { text(it, "url").startsWith("https://") && text(it, "mimeType").startsWith("video/mp4") }
            .maxByOrNull { it.optInt("height") }
            ?: return null
        return TrailerSource(text(single, "url"), null, false, userAgent, texts, single.optInt("height"), title, channel = channel, endAt = endAt, level = level(answer, single))
    }

    /**
     * Fragman sesi (24 Aralık): how loud to play it, so every trailer is as loud as the next. YouTube
     * measures each video and its own player turns the loud ones down to one level; played directly
     * they came as they were uploaded, some twice as loud as others. The [sound]'s own measure first,
     * then the video's. Quiet ones stay as they are, as on YouTube.
     */
    internal fun level(answer: JSONObject, sound: JSONObject?): Float {
        val video = answer.optJSONObject("playerConfig")?.optJSONObject("audioConfig")
        val over = sequenceOf(
            sound?.optDouble("loudnessDb"),
            video?.optDouble("loudnessDb"),
            video?.let { it.optDouble("trackAbsoluteLoudnessLkfs") - it.optDouble("loudnessTargetLkfs", -14.0) }
        ).firstOrNull { it != null && it.isFinite() } ?: return 1f
        return Math.pow(10.0, -over.coerceIn(0.0, 20.0) / 20).toFloat()
    }

    /** Where YouTube's end screen begins, in ms; 0 when the video has none. */
    internal fun endScreenAt(answer: JSONObject): Long {
        val start = answer.optJSONObject("endscreen")?.optJSONObject("endscreenRenderer")?.let { text(it, "startMs") }
            ?.toLongOrNull() ?: return 0L
        val length = answer.optJSONObject("videoDetails")?.let { text(it, "lengthSeconds") }?.toLongOrNull()?.times(1000) ?: 0L
        // Only a real tail: at least 20 seconds in, and no more than 30 seconds of it.
        return if (start >= 20_000 && (length == 0L || length - start in 1..30_000)) start else 0L
    }

    /** Every text YouTube lists for the video; [TrailerWords] chooses. */
    internal fun texts(answer: JSONObject): List<TrailerText> =
        items(answer.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")?.optJSONArray("captionTracks"))
            .map { TrailerText(text(it, "languageCode"), text(it, "kind") == "asr", text(it, "baseUrl")) }
            .filter { it.address.startsWith("https://") }
}
