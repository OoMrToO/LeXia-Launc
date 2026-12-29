package tv.lexia.launcher

import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import org.json.JSONObject

/**
 * Trailers that speak Turkish on Apple TV, in 1080p or 4K and often with 5.1 sound (kullanıcı, 28 Aralık: "Türkçeyi
 * Apple TV'den al, yabancıları YouTube'dan"). The day's list has them beside the film's YouTube trailers (pick.json
 * "apple", scripts/apple_trailers.py). Since 29 Aralık those in their own language too
 * ("apple_sub", series as well), when there is a text of it, with LeXia's own Turkish lines ([OwnWords]); without one the
 * film's YouTube trailer plays. Here such a one is the title's first trailer, under a key of LeXia's own shaped as
 * YouTube's, so every page plays it as any other; one that does not open gives way to the film's YouTube trailers.
 */
internal object AppleTrailers {
    private val KEY = Regex("^LXA\\d{8}$")
    private val ADDRESS =
        Regex("^https://play-edge\\.itunes\\.apple\\.com/WebObjects/MZPlayLocal\\.woa/hls/(?:subscription/)?playlist\\.m3u8\\?[A-Za-z0-9=&.%_-]+$")
    private const val BROWSER = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    private const val OFF_MS = 30 * 60_000L
    private const val SERIES = 90_000_000

    /** [foreign]: not in Turkish; [words]: the language it was written down in ("tr": Apple's own Turkish), "" when it is in Turkish. */
    internal class Told(val address: String, val width: Int, val foreign: Boolean = false, val words: String = "")

    /** Key -> what the day's list told of it. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Told>()
    /** Those that did not open, and until when they are passed over; "" is all of them. */
    private val off = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var lastFailed = ""

    /** [key] is one of these, not a YouTube video. */
    fun mine(key: String): Boolean = KEY.matches(key)

    /** [key] may be played now: a YouTube video, or one of these whose address is known and that did not just fail. */
    fun open(key: String): Boolean {
        if (!mine(key)) return true
        val now = System.currentTimeMillis()
        return known.containsKey(key) && (off[key] ?: 0L) < now && (off[""] ?: 0L) < now
    }

    /** [p]'s own one, to be played before any other; null when it has none, or none that opens ([bad]: not wanted). */
    fun of(p: Pick, bad: Set<String> = emptySet()): String? = p.trailers.firstOrNull { mine(it.key) && it.key !in bad && open(it.key) }?.key

    /** What it was written down in; "" for one that speaks Turkish. */
    fun words(key: String): String = known[key]?.words.orEmpty()

    /** The title's [trailers] with the one [o] (pick.json "apple", "apple_sub") tells of before them. */
    fun with(kind: String, id: Int, o: JSONObject?, trailers: List<Video>, turkishMade: Boolean): List<Video> {
        val rest = trailers.filterNot { mine(it.key) }
        if (id <= 0 || id >= SERIES) return rest
        // A film and a series may have the same number.
        val key = "LXA" + (if (kind == "tv") SERIES + id else id).toString().padStart(8, '0')
        val address = o?.optString("u").orEmpty()
        val words = o?.optString("l")?.takeIf { it.length in 2..5 }.orEmpty()
        // In its own language with nothing to read: YouTube's, whose words LeXia puts into Turkish, plays instead.
        if (address.isNotEmpty() && ADDRESS.matches(address) && (!o!!.has("s") || words.isNotEmpty())) known[key] =
            Told(address, o.optInt("w"), o.has("s"), words)
        if (!known.containsKey(key)) return rest
        val name = when {
            words(key).isNotEmpty() -> DailyTrailers.SUB
            turkishMade -> DailyTrailers.OWN
            else -> DailyTrailers.DUB
        }
        return listOf(Video(key, name)) + rest
    }

    /** [p]'s, as it stands in the list, to be kept with the film; null without one. */
    fun told(p: Pick): JSONObject? = p.trailers.firstOrNull { mine(it.key) }?.let { known[it.key] }
        ?.let { t -> JSONObject().put("u", t.address).put("w", t.width).also { if (t.foreign) it.put("s", 1).put("l", t.words) } }

    /** The source for LeXia's own player; nothing is asked of anyone for it. */
    fun source(key: String): TrailerSource? =
        if (!open(key)) null else known[key]?.let { t ->
            TrailerSource(t.address, null, true, BROWSER, OwnWords.text(t.address, t.words), 0, turkishAudio = !t.foreign)
        }

    /** It did not open: passed over for half an hour; after two different ones in a row, all of them (Apple does not answer here). */
    fun failed(key: String) {
        if (!mine(key)) return
        val until = System.currentTimeMillis() + OFF_MS
        off[key] = until
        if (lastFailed.isNotEmpty() && lastFailed != key) off[""] = until
        lastFailed = key
    }

    /** It plays. */
    fun played(key: String) {
        if (mine(key)) lastFailed = ""
    }

    /**
     * What the player is given: only the sizes and the sound wanted out of Apple's long list ([trim]).
     * [quiet]: the trailers behind the pages, whose sound LeXia raises and lowers; 5.1 may go to the TV or an amplifier
     * as it is, where the player's volume does not reach it.
     */
    @UnstableApi
    fun media(source: TrailerSource, height: Int, hdr: Boolean, quiet: Boolean, look: (String) -> Unit = {}): MediaSource =
        HlsMediaSource.Factory(YouTubeChunkedDataSource.Factory(source.userAgent))
            .setPlaylistParserFactory(Short { look(it); trim(it, height, hdr, quiet) })
            .createMediaSource(MediaItem.Builder().setUri(source.video).setMimeType(MimeTypes.APPLICATION_M3U8).build())

    @UnstableApi
    private class Short(private val shorter: (String) -> String) : HlsPlaylistParserFactory {
        private val usual = DefaultHlsPlaylistParserFactory()
        override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
            val parser = usual.createPlaylistParser()
            return ParsingLoadable.Parser { uri, stream -> parser.parse(uri, shorter(stream.reader().readText()).byteInputStream()) }
        }
        override fun createPlaylistParser(all: HlsMultivariantPlaylist, before: HlsMediaPlaylist?): ParsingLoadable.Parser<HlsPlaylist> =
            usual.createPlaylistParser(all, before)
    }

    private fun told(line: String, name: String): String =
        Regex("[:,]$name=(?:\"([^\"]*)\"|([^,]*))").find(line)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.orEmpty()

    /**
     * Apple's list has every size three times over (its three carriers) and every language, up to half a megabyte of it.
     * Left in: the sharpest picture not taller than [height] that this TV plays, in all its weights (the line decides
     * among those: sharp from its first moment), from one carrier, and the Turkish sound, else the one it was made in; never the one that tells the
     * picture to the blind. HDR only where it is wanted.
     */
    internal fun trim(
        list: String, height: Int, hdr: Boolean, quiet: Boolean, fits: (String, Int, Int) -> Boolean = TrailerDecoders::fits
    ): String {
        class Size(val line: String, val address: String) {
            val w = told(line, "RESOLUTION").substringBefore('x').toIntOrNull() ?: 0
            val h = told(line, "RESOLUTION").substringAfter('x').toIntOrNull() ?: 0
            val codecs = told(line, "CODECS")
            val bright = told(line, "VIDEO-RANGE").let { it.isNotEmpty() && it != "SDR" }
            val sound = told(line, "AUDIO")
            val carrier = address.substringAfter("://").substringBefore('/')
        }
        val lines = list.lines()
        if (lines.none { it.startsWith("#EXT-X-STREAM-INF") }) return list
        val all = lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") && it + 1 < lines.size }.map { Size(lines[it], lines[it + 1].trim()) }
        val plays = all.filter { s ->
            // Dolby Vision's own kind is left; the same picture is there in HDR10.
            s.w > 0 && "dvh1" !in s.codecs && "dvhe" !in s.codecs && (hdr || !s.bright) &&
                (!quiet || ("ac-3" !in s.codecs && "ec-3" !in s.codecs)) &&
                fits(if ("hvc1" in s.codecs || "hev1" in s.codecs) "hvc1" else "avc1", s.w, s.h)
        }
        if (plays.isEmpty()) return list
        val may = plays.filter { it.w <= height * 16 / 9 && it.h <= height }.ifEmpty { plays.filter { s -> s.w == plays.minOf { it.w } } }
        val sharp = may.maxOf { it.w }
        val same = may.filter { it.w * 20 >= sharp * 19 }.let { s -> if (s.any { it.bright }) s.filter { it.bright } else s }
        val left = same.filter { it.carrier == same[0].carrier }.distinctBy { it.line }
        val groups = left.map { it.sound }.toSet()
        val sounds = lines.filter { it.startsWith("#EXT-X-MEDIA:") && told(it, "TYPE") == "AUDIO" && told(it, "GROUP-ID") in groups && "describes-video" !in it }
        val turkish = sounds.filter { told(it, "LANGUAGE").startsWith("tr") }
        return (listOf("#EXTM3U") + lines.filter { it.startsWith("#EXT-X-VERSION") || it.startsWith("#EXT-X-INDEPENDENT-SEGMENTS") } +
            turkish.ifEmpty { sounds.filter { told(it, "DEFAULT") == "YES" } }.ifEmpty { sounds } + left.flatMap { listOf(it.line, it.address) }).joinToString("\n", postfix = "\n")
    }

    internal fun clearForTests() {
        known.clear()
        off.clear()
        lastFailed = ""
    }
}
