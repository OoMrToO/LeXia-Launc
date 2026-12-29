package tv.lexia.launcher

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * The trailers LeXia's own player opens by itself: the Turkish channels' own ([ChannelTrailers]), before YouTube's. Nobody is
 * told where one comes from: one that does not open gives way to the next by itself. (Apple's and Dailymotion's were here for
 * a day, 29 Aralık: some had nothing to put into Turkish, and the owner wanted YouTube's with LeXia's lines back.)
 */
internal object OwnTrailers {
    fun mine(key: String): Boolean = ChannelTrailers.mine(key)

    /** Goes up when a title got one more ([Pick.trailers]). */
    val version: Int get() = ChannelTrailers.version

    /** [key] may be played now: a YouTube video, or one of these that did not just fail. */
    fun open(key: String): Boolean = ChannelTrailers.open(key)

    /** [p]'s own one, to be played before any other; null when it has none, or none that opens ([bad]: not wanted). */
    fun of(p: Pick, bad: Set<String> = emptySet()): String? = p.trailers.firstOrNull { mine(it.key) && it.key !in bad && open(it.key) }?.key

    /** The title's [given] trailers with LeXia's own before YouTube's. Those that would read the same are numbered. */
    fun order(kind: String, id: Int, given: List<Video>): List<Video> {
        val own = ChannelTrailers.of(kind, id)
        // In their place already (a coming episode's own stands before them).
        if (own.all { d -> given.any { it.key == d.key } }) return given
        val (before, rest) = given.filterNot { v -> own.any { it.key == v.key } }.partition { mine(it.key) }
        return numbered(before + own + rest)
    }

    private val NUMBER = Regex(" \\(\\d+\\)$")

    internal fun numbered(all: List<Video>): List<Video> {
        val names = all.map { NUMBER.replace(it.label, "") }
        return all.mapIndexed { i, v ->
            val name = if (names.count { it == names[i] } > 1) "${names[i]} (${names.take(i + 1).count { it == names[i] }})" else names[i]
            if (name == v.label) v else Video(v.key, name)
        }
    }

    fun source(key: String): TrailerSource? = ChannelTrailers.source(key)?.let { TrailerLoudness.told(it) }

    /** It did not open. */
    fun failed(key: String) = ChannelTrailers.failed(key)

    /** What the player is given: the one size wanted out of a list of them ([TrailerPlaylist.trim]), or the one file there is. */
    @UnstableApi
    fun media(source: TrailerSource, height: Int, hdr: Boolean, quiet: Boolean): MediaSource =
        if (!source.hls) ProgressiveMediaSource.Factory(YouTubeChunkedDataSource.Factory(source.userAgent)).createMediaSource(MediaItem.fromUri(source.video))
        else TrailerPlaylist.media(source, height, hdr, quiet)
}
