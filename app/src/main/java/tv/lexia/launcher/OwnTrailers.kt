package tv.lexia.launcher

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * The trailers LeXia's own player opens by itself: the Turkish channels' own ([ChannelTrailers]). All others come from
 * YouTube (kullanıcı, 30 Aralık: "sadece youtubedeyken herşey açıyodu"; Apple's and Dailymotion's were taken out). Nobody is
 * told where one comes from: one that does not open gives way to the next by itself.
 */
internal object OwnTrailers {
    const val DUB = "Türkçe dublaj fragman"
    const val SUB = "Türkçe altyazılı fragman"

    fun mine(key: String): Boolean = ChannelTrailers.mine(key)

    /** Goes up when a title got one more ([Pick.trailers]). */
    val version: Int get() = ChannelTrailers.version

    /**
     * YouTube's videos that are gone, or closed to Türkiye or to every app (29 Aralık: "FROM", "Lioness"), and until when
     * they go behind the film's others: found out where one was tried first, a preview most of the time, so "Fragman" does not wait for it.
     */
    private val shut = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val SHUT_MS = 24 * 60 * 60_000L

    /** YouTube's player gave [error] for [key]. Only what does not pass by itself is kept (100: gone; 101, 150: closed). */
    fun refused(key: String, error: String) {
        if (error !in setOf("100", "101", "150") || mine(key)) return
        if (shut.size > 300) shut.clear()
        shut[key] = System.currentTimeMillis() + SHUT_MS
    }

    /** [key] may be played now: a YouTube video that opens here, or one of these that did not just fail. */
    fun open(key: String): Boolean = (shut[key] ?: 0L) < System.currentTimeMillis() && ChannelTrailers.open(key)

    /** The day's list's "better" (film_trailers.py): a trailer small on YouTube or with nothing to read, and the same film's in 1080p with words. */
    private val better = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun load(list: org.json.JSONObject) {
        val o = list.optJSONObject("better") ?: return
        val now = o.keys().asSequence().associateWith { o.optString(it) }.filterValues { ID.matches(it) }
        better.putAll(now)
        better.keys.retainAll(now.keys)
    }
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** What plays where [key] would: [key] itself, unless the list knows a better one that opens here ([bad]: not wanted). */
    fun best(key: String, bad: Set<String> = emptySet()): String = better[key]?.takeIf { it !in bad && open(it) } ?: key

    /** [p]'s own one, to be played before any other; null when it has none, or none that opens ([bad]: not wanted). */
    fun of(p: Pick, bad: Set<String> = emptySet()): String? = p.trailers.firstOrNull { mine(it.key) && it.key !in bad && open(it.key) }?.key

    /** The title's [given] trailers with its channel's own before YouTube's. Those that would read the same are numbered. */
    fun order(kind: String, id: Int, given: List<Video>): List<Video> {
        val channel = ChannelTrailers.of(kind, id)
        // None, or in their place already (a coming episode's own stands before them).
        if (channel.all { c -> given.any { it.key == c.key } }) return given
        val (own, rest) = given.filterNot { v -> channel.any { it.key == v.key } }.partition { mine(it.key) }
        // A coming episode's own stands before everything.
        return numbered((own + channel).sortedBy { if (it.label.startsWith("1. ")) 1 else 0 } + rest)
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

    internal fun clearForTests() {
        shut.clear()
        better.clear()
    }

    /** What the player is given: the one size wanted out of a list of them ([TrailerSizes.trim]), or the one file there is. */
    @UnstableApi
    fun media(source: TrailerSource, height: Int, hdr: Boolean, quiet: Boolean): MediaSource =
        if (!source.hls) ProgressiveMediaSource.Factory(YouTubeChunkedDataSource.Factory(source.userAgent)).createMediaSource(MediaItem.fromUri(source.video))
        else TrailerSizes.media(source, height, hdr, quiet)
}
