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

/**
 * A trailer that comes as a list of sizes (some channels'): only what is wanted of it goes to the player
 * ([trim]).
 */
internal object TrailerPlaylist {
    /**
     * [quiet]: the trailers behind the pages, whose sound LeXia raises and lowers; 5.1 may go to the TV or an amplifier
     * as it is, where the player's volume does not reach it.
     */
    @UnstableApi
    fun media(source: TrailerSource, height: Int, hdr: Boolean, quiet: Boolean): MediaSource =
        HlsMediaSource.Factory(YouTubeChunkedDataSource.Factory(source.userAgent))
            .setPlaylistParserFactory(Short { trim(it, height, hdr, quiet) })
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
     * A long list may have every size several times over (one for each carrier) and every language.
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
}
