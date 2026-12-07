// LeXia: live TV's switch to another source of the same channel when the one playing stalls. Not Nuvio code.
package com.nuvio.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException

/**
 * When to leave a stalling source for another way to the same channel, and where to go.
 *
 * One player only (no second player decoding a standby in the background: the TV has one
 * capable video decoder and little memory). The other way is found and checked before it is
 * needed (its address, its playlist, a small piece of it), and the switch is made in the same
 * player; the last picture stays on screen meanwhile (a copy of it), the sound eases out and in.
 * It cannot be seamless: two sources of a channel are a few seconds apart and the player needs its
 * playlist, a first piece and a fresh decoder, about one to two seconds.
 */
object LeXiaFailover {

    enum class Signal { FINE, WATCH, SWITCH }

    /** A stall this long while the source had been fine: the other way is made ready. */
    const val WATCH_STALL_MS = 1_500L
    /** A stall this long: switched (when the other way is ready). */
    const val SWITCH_STALL_MS = 4_000L
    /** A third stall within this window is switched at [WATCH_STALL_MS]. */
    const val TREND_MS = 60_000L
    const val ERRORS_MS = 20_000L

    /**
     * What the stall in progress ([stallMs], 0 when playing) and the recent history say. A short
     * dip is nothing; a long stall, or stalls that keep coming, is a fault of the source. With no
     * network every source would fail alike: nothing is switched then.
     */
    fun signal(now: Long, stallMs: Long, rebuffers: List<Long>, loadErrors: List<Long>, netUp: Boolean): Signal {
        if (!netUp) return Signal.FINE
        val inMinute = rebuffers.count { now - it <= TREND_MS }
        val inHalf = rebuffers.count { now - it <= TREND_MS / 2 }
        val errors = loadErrors.count { now - it <= ERRORS_MS }
        return when {
            stallMs >= SWITCH_STALL_MS -> Signal.SWITCH
            stallMs >= WATCH_STALL_MS && inMinute >= 2 -> Signal.SWITCH
            stallMs >= WATCH_STALL_MS || inHalf >= 2 || errors >= 3 -> Signal.WATCH
            else -> Signal.FINE
        }
    }

    /**
     * Keeps automatic switches few: none within [COOL_MS] of the last, at most [MAX_SWITCHES] in
     * [WINDOW_MS]; a source left is not gone back to for [AVOID_MS] (no back and forth). Reset when
     * the channel changes.
     */
    class Guard {
        private val times = ArrayDeque<Long>()
        private val left = HashMap<String, Long>()

        fun allow(now: Long): Boolean {
            while (times.isNotEmpty() && now - times.first() > WINDOW_MS) times.removeFirst()
            if (times.size >= MAX_SWITCHES) return false
            val last = times.lastOrNull() ?: return true
            return now - last >= COOL_MS
        }

        /** After a switched-to way failed: the next may follow at once, within the window's limit. */
        fun allowChain(now: Long): Boolean {
            while (times.isNotEmpty() && now - times.first() > WINDOW_MS) times.removeFirst()
            return times.size < MAX_SWITCHES
        }

        /** A switch away from [fromOrigin] (or a way that failed there). */
        fun switched(now: Long, fromOrigin: String) {
            times.addLast(now)
            leave(now, fromOrigin)
        }

        /** [origin] is not to be switched to for a while (it failed, or was just left). */
        fun leave(now: Long, origin: String) {
            if (origin.isNotBlank()) left[origin] = now
        }

        fun avoided(now: Long): Set<String> = left.filterValues { now - it < AVOID_MS }.keys

        fun reset() {
            times.clear()
            left.clear()
        }

        companion object {
            const val COOL_MS = 120_000L
            const val WINDOW_MS = 10 * 60_000L
            const val MAX_SWITCHES = 3
            const val AVOID_MS = 5 * 60_000L
        }
    }

    // ── Which ways are really one ───────────────────────────────────────────────

    /** Hosts of one streaming network (Vavoo, also sold as Kool, Huhu, Oha): one source, whatever the provider. */
    private val NETWORKS = listOf(
        "vavoo" to Regex("(?i)(^|\\.)(vavoo|kool|huhu|oha)\\.(to|tv)$"),
    )
    /** Paths that mark a network's servers whatever their address ("/sunshine/…" on Vavoo's). */
    private val NETWORK_PATHS = listOf(
        "vavoo" to Regex("(?i)^/(sunshine|vavoo-iptv|live2/play\\d*)/")
    )
    private val TWO_PART_ENDINGS = setOf("com.tr", "net.tr", "org.tr", "gov.tr", "co.uk", "org.uk", "com.br", "com.au", "co.jp")

    /**
     * The streaming network behind [url]: two addresses with the same origin fail together, so for
     * switching they are one source. A proxy's address ("…/manifest.m3u8?url=https://vavoo.to/…")
     * is its target's; a known network's servers are one; otherwise the site (its last two names,
     * "cdn1.example.com" → "example.com") or the IP address.
     */
    fun origin(url: String): String {
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return url.trim().lowercase()
        val host = uri.host?.lowercase().orEmpty()
        // A proxy: the stream it fetches.
        val inner = uri.rawQuery?.split('&')?.firstNotNullOfOrNull { p ->
            val (k, v) = p.split('=', limit = 2).let { it[0].lowercase() to it.getOrElse(1) { "" } }
            if (k in setOf("url", "u", "src", "link", "stream")) runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrNull()?.takeIf { it.startsWith("http") } else null
        }
        if (inner != null && inner != url) return origin(inner)
        NETWORKS.firstOrNull { it.second.containsMatchIn(host) }?.let { return it.first }
        val path = uri.rawPath.orEmpty()
        NETWORK_PATHS.firstOrNull { it.second.containsMatchIn(path) }?.let { return it.first }
        if (host.isEmpty()) return url.trim().lowercase()
        if (host.all { it.isDigit() || it == '.' } || host.contains(':')) return host
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return host
        val lastTwo = parts.takeLast(2).joinToString(".")
        return if (lastTwo in TWO_PART_ENDINGS) parts.takeLast(3).joinToString(".") else lastTwo
    }

    /**
     * The ways to switch to, best first: those of another origin than [playingOrigin] (and not
     * [avoided]) before any that shares it; [ways] in the order they would be tried anyway.
     */
    fun <T> standbyOrder(ways: List<T>, originOf: (T) -> String, playingOrigin: String, avoided: Set<String>): List<T> {
        fun rank(w: T): Int {
            val o = originOf(w)
            return when {
                o != playingOrigin && o !in avoided -> 0
                o != playingOrigin -> 1
                else -> 2
            }
        }
        return ways.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
    }

    // ── The copy of the last picture ────────────────────────────────────────────

    /** The last picture, where it was on screen (window pixels). */
    class Frame(val bitmap: Bitmap, val left: Int, val top: Int, val width: Int, val height: Int)

    /**
     * A copy of what the player shows now, at half size, given to [done] on the main thread (null
     * when it cannot be had: a tunnelled or protected picture, no player view). The player clears
     * its picture when it changes source (its shutter closes): this copy stands in until the new
     * source's first frame.
     */
    fun grab(root: View?, done: (Frame?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val video = root?.let { findVideo(it) }
        if (video == null || video.width <= 0 || video.height <= 0) {
            main.post { done(null) }
            return
        }
        val at = IntArray(2)
        video.getLocationInWindow(at)
        val w = (video.width / 2).coerceAtLeast(1)
        val h = (video.height / 2).coerceAtLeast(1)
        try {
            when (video) {
                is TextureView -> {
                    val b = video.getBitmap(w, h)
                    main.post { done(b?.let { Frame(it, at[0], at[1], video.width, video.height) }) }
                }
                is SurfaceView -> {
                    val surface = video.holder?.surface
                    if (surface == null || !surface.isValid) {
                        main.post { done(null) }
                        return
                    }
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(video, b, { result ->
                        done(if (result == PixelCopy.SUCCESS && !blank(b)) Frame(b, at[0], at[1], video.width, video.height) else null)
                    }, main)
                }
                else -> main.post { done(null) }
            }
        } catch (e: Throwable) {
            main.post { done(null) }
        }
    }

    /** A black copy (nothing was there to copy) is no copy. */
    private fun blank(b: Bitmap): Boolean {
        val step = (b.width / 8).coerceAtLeast(1)
        for (y in listOf(b.height / 3, b.height / 2, b.height * 2 / 3)) {
            var x = step / 2
            while (x < b.width) {
                val p = b.getPixel(x, y)
                if ((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF) > 24) return false
                x += step
            }
        }
        return true
    }

    /** The player's video view, inside its PlayerView. */
    private fun findVideo(v: View): View? {
        if (v is androidx.media3.ui.PlayerView) return v.videoSurfaceView
        if (v is ViewGroup) for (i in 0 until v.childCount) findVideo(v.getChildAt(i))?.let { return it }
        return null
    }
}

/**
 * What the player says about the stream playing: stalls after it had played (with their length),
 * load errors, dropped frames, the network speed it measures and the video it decodes. Read four
 * times a second by the live controller; the player calls it on its own thread (the main one).
 */
@androidx.media3.common.util.UnstableApi
internal class LiveStreamWatch : AnalyticsListener {
    @Volatile private var ready = false
    @Volatile var stallSince = 0L
        private set
    private val rebuffers = ArrayDeque<Long>()
    private val errors = ArrayDeque<Long>()
    private val ended = ArrayList<Long>()
    @Volatile var dropped = 0
        private set
    @Volatile var bitrate = 0L
        private set
    @Volatile var videoMime = ""
        private set

    private fun now() = SystemClock.elapsedRealtime()

    fun reset() {
        ready = false
        stallSince = 0L
        dropped = 0
        synchronized(this) { rebuffers.clear(); errors.clear(); ended.clear() }
    }

    @Synchronized fun rebufferTimes(): List<Long> = rebuffers.toList()
    @Synchronized fun errorTimes(): List<Long> = errors.toList()

    /** The stalls that ended since the last call, their lengths (ms). */
    @Synchronized fun takeEnded(): List<Long> = ended.toList().also { ended.clear() }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val t = now()
        when (state) {
            Player.STATE_BUFFERING -> if (ready && stallSince == 0L) {
                stallSince = t
                synchronized(this) {
                    rebuffers.addLast(t)
                    while (rebuffers.isNotEmpty() && t - rebuffers.first() > LeXiaFailover.TREND_MS) rebuffers.removeFirst()
                }
            }
            Player.STATE_READY -> {
                if (stallSince > 0L) synchronized(this) { ended.add(t - stallSince) }
                stallSince = 0L
                ready = true
            }
            Player.STATE_IDLE, Player.STATE_ENDED -> stallSince = 0L
        }
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData,
        error: IOException, wasCanceled: Boolean
    ) {
        if (wasCanceled) return
        val t = now()
        synchronized(this) {
            errors.addLast(t)
            while (errors.isNotEmpty() && t - errors.first() > LeXiaFailover.ERRORS_MS) errors.removeFirst()
        }
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        dropped += droppedFrames
    }

    override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
        bitrate = bitrateEstimate
    }

    override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        videoMime = format.sampleMimeType.orEmpty()
    }
}
