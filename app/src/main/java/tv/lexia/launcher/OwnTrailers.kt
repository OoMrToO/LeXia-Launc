package tv.lexia.launcher

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * The trailers LeXia's own player opens by itself, sharp and light: Apple's ([AppleTrailers]), Dailymotion's
 * ([DailyTrailers]) and the Turkish channels' own ([ChannelTrailers]). YouTube's come last (kullanıcı, 29 Aralık). Nobody is told where one comes from: one
 * that does not open gives way to the next by itself.
 */
internal object OwnTrailers {
    /**
     * Films' and series' trailers come from YouTube only (kullanıcı, 30 Aralık: "sadece youtubedeyken herşey açıyodu"): what
     * is still written of Apple's and Dailymotion's is passed over, and nobody asks them. The channels' own stay.
     */
    @Volatile internal var youTubeOnly = true

    fun mine(key: String): Boolean = AppleTrailers.mine(key) || DailyTrailers.mine(key) || ChannelTrailers.mine(key)

    /** Goes up when a title got one more ([Pick.trailers]). */
    val version: Int get() = DailyTrailers.version + ChannelTrailers.version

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
    fun open(key: String): Boolean = (shut[key] ?: 0L) < System.currentTimeMillis() && AppleTrailers.open(key) && DailyTrailers.open(key) && ChannelTrailers.open(key)

    /** [p]'s own one, to be played before any other; null when it has none, or none that opens ([bad]: not wanted). */
    fun of(p: Pick, bad: Set<String> = emptySet()): String? = p.trailers.firstOrNull { mine(it.key) && it.key !in bad && open(it.key) }?.key

    /**
     * The title's [given] trailers with LeXia's own before YouTube's: spoken in Turkish first, then with somebody's
     * Turkish to read, then with LeXia's own. Those that would read the same are numbered.
     */
    fun order(kind: String, id: Int, given: List<Video>): List<Video> {
        val daily = DailyTrailers.of(kind, id) + ChannelTrailers.of(kind, id)
        // In their place already (a coming episode's own stands before them).
        if (daily.isNotEmpty() && daily.all { d -> given.any { it.key == d.key } }) return given
        if (daily.isEmpty() && given.none { AppleTrailers.mine(it.key) }) return given
        val (own, rest) = given.filterNot { v -> daily.any { it.key == v.key } }.partition { mine(it.key) }
        return numbered((own + daily).sortedBy { rank(it) } + rest)
    }

    /** A coming episode's own stands before everything. */
    private fun rank(v: Video): Int = when {
        AppleTrailers.mine(v.key) -> when (AppleTrailers.words(v.key)) { "" -> 1; "tr" -> 2; else -> 4 }
        !DailyTrailers.mine(v.key) -> if (v.label.startsWith("1. ")) 3 else 0
        else -> when (NUMBER.replace(v.label, "")) {
            DailyTrailers.DUB -> 1
            DailyTrailers.SUB, DailyTrailers.OWN -> 3
            else -> 0
        }
    }

    private val NUMBER = Regex(" \\(\\d+\\)$")

    internal fun numbered(all: List<Video>): List<Video> {
        val names = all.map { NUMBER.replace(it.label, "") }
        return all.mapIndexed { i, v ->
            val name = if (names.count { it == names[i] } > 1) "${names[i]} (${names.take(i + 1).count { it == names[i] }})" else names[i]
            if (name == v.label) v else Video(v.key, name)
        }
    }

    fun source(key: String): TrailerSource? = when {
        DailyTrailers.mine(key) -> DailyTrailers.source(key)
        ChannelTrailers.mine(key) -> ChannelTrailers.source(key)
        else -> AppleTrailers.source(key)
    }?.let { TrailerLoudness.told(key, it) }

    /** It did not open. */
    fun failed(key: String) {
        AppleTrailers.failed(key)
        DailyTrailers.failed(key)
        ChannelTrailers.failed(key)
    }

    /** It plays. */
    fun played(key: String) {
        AppleTrailers.played(key)
        DailyTrailers.played(key)
    }

    internal fun clearForTests() = shut.clear()

    /** What the player is given: the one size wanted out of a list of them ([AppleTrailers.trim]), or the one file there is. */
    @UnstableApi
    fun media(source: TrailerSource, height: Int, hdr: Boolean, quiet: Boolean): MediaSource =
        if (!source.hls) ProgressiveMediaSource.Factory(YouTubeChunkedDataSource.Factory(source.userAgent)).createMediaSource(MediaItem.fromUri(source.video))
        else AppleTrailers.media(source, height, hdr, quiet) { if (source.userAgent == DailyTrailers.NAME) DailyTrailers.look(it) }
}
