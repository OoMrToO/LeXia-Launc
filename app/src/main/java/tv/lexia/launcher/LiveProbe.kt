package tv.lexia.launcher

import java.net.URI

/**
 * Checks another way to a channel before the player is switched to it, without playing it: its
 * playlist (live, not ended, with pieces), the kinds of picture and sound it says it carries
 * (whether this TV can decode them), and the start of its newest piece (a real MPEG-TS, fMP4 or
 * AAC stream, and in a TS the kinds of picture and sound it really holds). About 100–300 KB.
 *
 * Passing is no promise that it plays: the piece may be the last good one, the decoder may still
 * refuse it, the server may stop the next minute. The player therefore watches a switched-to way
 * for its first picture and gives up on it in a few seconds (`LeXiaLiveController`).
 */
internal object LiveProbe {

    class Verdict(val ok: Boolean, val reason: String, val video: String = "", val audio: String = "")

    /** What a fetch gave: the HTTP code, the first bytes, the address it ended at (redirects). */
    class Got(val code: Int, val bytes: ByteArray, val url: String)

    /** One variant of a master playlist. */
    class Variant(val url: String, val bandwidth: Long, val height: Int, val codecs: List<String>)

    class Media(val segments: List<String>, val ended: Boolean, val encrypted: Boolean)

    // ── The playlists ──────────────────────────────────────────────────────────

    fun isPlaylist(text: String): Boolean = text.trimStart('﻿', ' ', '\n', '\r', '\t').startsWith("#EXTM3U")

    private fun resolve(base: String, ref: String): String = try { URI(base).resolve(ref.trim()).toString() } catch (e: Exception) { ref.trim() }

    private val ATTR = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")

    private fun attrs(line: String): Map<String, String> =
        ATTR.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    fun variants(text: String, base: String): List<Variant> {
        val out = ArrayList<Variant>()
        val lines = text.lines().map { it.trim() }
        for ((i, l) in lines.withIndex()) {
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            val a = attrs(l)
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val height = a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0
            out.add(Variant(resolve(base, uri), a["BANDWIDTH"]?.toLongOrNull() ?: 0L, height, a["CODECS"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }))
        }
        return out
    }

    fun media(text: String, base: String): Media {
        val lines = text.lines().map { it.trim() }
        val segments = lines.filter { it.isNotEmpty() && !it.startsWith("#") }.map { resolve(base, it) }
        val encrypted = lines.any { it.startsWith("#EXT-X-KEY") && !it.contains("METHOD=NONE") }
        return Media(segments, lines.any { it.startsWith("#EXT-X-ENDLIST") }, encrypted)
    }

    /** The variant the player would most likely start with: the best up to 1080 lines, else the smallest. */
    fun choose(vs: List<Variant>): Variant? =
        vs.filter { it.height in 1..1080 }.maxByOrNull { it.bandwidth } ?: vs.minByOrNull { it.bandwidth }

    // ── What the stream carries ─────────────────────────────────────────────────

    /** The kind of each codec an HLS playlist names ("avc1.64001f" → video/avc). */
    fun mimeOfCodec(codec: String): String {
        val c = codec.lowercase()
        return when {
            c.startsWith("avc1") || c.startsWith("avc3") -> "video/avc"
            c.startsWith("hvc1") || c.startsWith("hev1") -> "video/hevc"
            c.startsWith("dvh1") || c.startsWith("dvhe") -> "video/dolby-vision"
            c.startsWith("av01") -> "video/av01"
            c.startsWith("vp09") -> "video/x-vnd.on2.vp9"
            c.startsWith("mp4a.40.34") || c == "mp4a.6b" -> "audio/mpeg"
            c.startsWith("mp4a") -> "audio/mp4a-latm"
            c == "ac-3" -> "audio/ac3"
            c == "ec-3" -> "audio/eac3"
            c == "opus" -> "audio/opus"
            else -> ""
        }
    }

    /** The kind of a TS stream type (from the programme map). */
    fun mimeOfStreamType(type: Int): String = when (type) {
        0x1B -> "video/avc"
        0x24 -> "video/hevc"
        0x01, 0x02 -> "video/mpeg2"
        0x0F, 0x11 -> "audio/mp4a-latm"
        0x03, 0x04 -> "audio/mpeg"
        0x81 -> "audio/ac3"
        0x87 -> "audio/eac3"
        else -> ""
    }

    enum class Container { TS, FMP4, ADTS, UNKNOWN }

    fun container(b: ByteArray): Container {
        if (b.size >= 376 && b[0] == 0x47.toByte() && b[188] == 0x47.toByte()) return Container.TS
        // A TS that does not start on a packet: the first sync byte with two more after it.
        for (i in 0 until minOf(188, b.size - 376)) if (b[i] == 0x47.toByte() && b[i + 188] == 0x47.toByte() && b[i + 376] == 0x47.toByte()) return Container.TS
        if (b.size >= 8) {
            val box = String(b, 4, 4, Charsets.ISO_8859_1)
            if (box in setOf("ftyp", "styp", "moof", "sidx", "moov", "emsg")) return Container.FMP4
        }
        if (b.size >= 2 && b[0] == 0xFF.toByte() && (b[1].toInt() and 0xF6) == 0xF0) return Container.ADTS
        // ID3 before AAC (radio-like HLS audio).
        if (b.size >= 3 && String(b, 0, 3, Charsets.ISO_8859_1) == "ID3") return Container.ADTS
        return Container.UNKNOWN
    }

    /** The stream types a TS's programme map lists (the PAT gives the PMT's PID). */
    fun tsStreams(b: ByteArray): List<Int> {
        var start = -1
        for (i in 0 until minOf(188, b.size)) if (b[i] == 0x47.toByte() && (i + 188 >= b.size || b[i + 188] == 0x47.toByte())) { start = i; break }
        if (start < 0) return emptyList()
        var pmtPid = -1
        var p = start
        while (p + 188 <= b.size) {
            val pid = ((b[p + 1].toInt() and 0x1F) shl 8) or (b[p + 2].toInt() and 0xFF)
            val unitStart = b[p + 1].toInt() and 0x40 != 0
            val afc = (b[p + 3].toInt() shr 4) and 0x3
            var q = p + 4
            if (afc == 2 || afc == 3) q += 1 + (b[q].toInt() and 0xFF)
            if (afc != 2 && unitStart && q < p + 188) {
                q += 1 + (b[q].toInt() and 0xFF) // pointer field
                if (pid == 0 && q + 12 <= p + 188 && b[q].toInt() == 0x00) {
                    val len = ((b[q + 1].toInt() and 0x0F) shl 8) or (b[q + 2].toInt() and 0xFF)
                    var e = q + 8
                    val end = minOf(q + 3 + len - 4, p + 188)
                    while (e + 4 <= end) {
                        val prog = ((b[e].toInt() and 0xFF) shl 8) or (b[e + 1].toInt() and 0xFF)
                        val ppid = ((b[e + 2].toInt() and 0x1F) shl 8) or (b[e + 3].toInt() and 0xFF)
                        if (prog != 0) { pmtPid = ppid; break }
                        e += 4
                    }
                } else if (pid == pmtPid && q + 12 <= p + 188 && b[q].toInt() == 0x02) {
                    val len = ((b[q + 1].toInt() and 0x0F) shl 8) or (b[q + 2].toInt() and 0xFF)
                    val infoLen = ((b[q + 10].toInt() and 0x0F) shl 8) or (b[q + 11].toInt() and 0xFF)
                    var e = q + 12 + infoLen
                    val end = minOf(q + 3 + len - 4, p + 188)
                    val out = ArrayList<Int>()
                    while (e + 5 <= end) {
                        out.add(b[e].toInt() and 0xFF)
                        val esLen = ((b[e + 3].toInt() and 0x0F) shl 8) or (b[e + 4].toInt() and 0xFF)
                        e += 5 + esLen
                    }
                    return out
                }
            }
            p += 188
        }
        return emptyList()
    }

    // ── The check ───────────────────────────────────────────────────────────────

    const val PIECE_BYTES = 96 * 1024
    private const val PLAYLIST_BYTES = 256 * 1024

    /**
     * Checks [url] with [fetch] (address, headers, at most so many bytes → what came, or null), the
     * picture kinds this TV decodes told by [decodes] ("video/hevc" → true/false; sound is always
     * decoded: the player has its own sound decoder).
     */
    fun check(
        url: String, headers: Map<String, String>,
        fetch: (String, Map<String, String>, Int) -> Got?,
        decodes: (String) -> Boolean
    ): Verdict {
        val first = fetch(url, headers, PLAYLIST_BYTES) ?: return Verdict(false, "cevap yok")
        if (first.code !in 200..299) return Verdict(false, "HTTP ${first.code}")
        val text = String(first.bytes, Charsets.UTF_8)
        if (!isPlaylist(text)) return piece(first.bytes, null, decodes)
        var playlist = text
        var base = first.url
        var named: List<String> = emptyList()
        val vs = variants(text, base)
        if (vs.isNotEmpty()) {
            val v = choose(vs) ?: return Verdict(false, "boş liste")
            named = v.codecs
            val video = v.codecs.map(::mimeOfCodec).firstOrNull { it.startsWith("video/") }.orEmpty()
            if (video.isNotEmpty() && !decodes(video)) return Verdict(false, "çözülemeyen görüntü $video", video)
            val inner = fetch(v.url, headers, PLAYLIST_BYTES) ?: return Verdict(false, "alt liste yok")
            if (inner.code !in 200..299) return Verdict(false, "alt liste HTTP ${inner.code}")
            playlist = String(inner.bytes, Charsets.UTF_8)
            base = inner.url
            if (!isPlaylist(playlist)) return Verdict(false, "alt liste bozuk")
        }
        val m = media(playlist, base)
        if (m.segments.isEmpty()) return Verdict(false, "parça yok")
        if (m.ended) return Verdict(false, "yayın bitmiş")
        // An encrypted piece cannot be looked into: the playlist is all there is to check.
        if (m.encrypted) return Verdict(true, "şifreli", named.map(::mimeOfCodec).firstOrNull { it.startsWith("video/") }.orEmpty())
        val last = fetch(m.segments.last(), headers, PIECE_BYTES) ?: return Verdict(false, "parça gelmedi")
        if (last.code !in 200..299) return Verdict(false, "parça HTTP ${last.code}")
        return piece(last.bytes, named, decodes)
    }

    private fun piece(b: ByteArray, named: List<String>?, decodes: (String) -> Boolean): Verdict {
        if (b.size < 188) return Verdict(false, "parça çok kısa")
        return when (container(b)) {
            Container.TS -> {
                val kinds = tsStreams(b).map(::mimeOfStreamType).filter { it.isNotEmpty() }
                val video = kinds.firstOrNull { it.startsWith("video/") }.orEmpty()
                val audio = kinds.firstOrNull { it.startsWith("audio/") }.orEmpty()
                when {
                    video.isNotEmpty() && !decodes(video) -> Verdict(false, "çözülemeyen görüntü $video", video, audio)
                    else -> Verdict(true, "TS", video, audio)
                }
            }
            Container.FMP4 -> {
                val video = named.orEmpty().map(::mimeOfCodec).firstOrNull { it.startsWith("video/") }.orEmpty()
                if (video.isNotEmpty() && !decodes(video)) Verdict(false, "çözülemeyen görüntü $video", video) else Verdict(true, "fMP4", video)
            }
            Container.ADTS -> Verdict(true, "ses", "", "audio/mp4a-latm")
            Container.UNKNOWN -> Verdict(false, "tanınmayan parça")
        }
    }

    /** The picture kinds this TV has a decoder for, read once. */
    private val decoders: Set<String> by lazy {
        try {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }.flatMap { it.supportedTypes.map { t -> t.lowercase() } }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** This TV decodes [mime] (an unknown answer is taken as yes: the player will tell). */
    fun tvDecodes(mime: String): Boolean {
        if (mime.isEmpty() || decoders.isEmpty()) return true
        if (mime == "video/mpeg2") return "video/mpeg2" in decoders || "video/mpeg2-video" in decoders
        return mime.lowercase() in decoders
    }

    /** The first [max] bytes of [url], as the player would ask for them (its client, headers, DNS). */
    fun httpFetch(url: String, headers: Map<String, String>, max: Int): Got? = try {
        val req = okhttp3.Request.Builder().url(url).apply {
            header("User-Agent", headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: PlaybackHttp.USER_AGENT)
            PlaybackHttp.sanitize(headers).forEach { (k, v) -> if (!k.equals("User-Agent", true)) header(k, v) }
        }.build()
        probeClient.newCall(req).execute().use { r ->
            val body = r.body
            val out = java.io.ByteArrayOutputStream()
            body?.byteStream()?.use { s ->
                val buf = ByteArray(16 * 1024)
                while (out.size() < max) {
                    val n = s.read(buf, 0, minOf(buf.size, max - out.size()))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            Got(r.code, out.toByteArray(), r.request.url.toString())
        }
    } catch (e: Exception) {
        null
    }

    private val probeClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .dns(com.nuvio.tv.LeXiaDns)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
