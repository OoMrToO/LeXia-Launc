// LeXia: not Nuvio code. The black bars drawn into a film's own picture: found, and what the fits make of them.
package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.view.PixelCopy
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** How much of its frame the film itself takes, the black bars drawn into it left out: parts of the width and of the height. */
internal data class LeXiaInside(val wide: Float, val tall: Float) {
    val whole: Boolean get() = wide >= 1f && tall >= 1f

    /** Bars above and below and at the sides too. */
    val framed: Boolean get() = wide < 1f && tall < 1f

    fun near(o: LeXiaInside) = abs(wide - o.wide) <= NEAR && abs(tall - o.tall) <= NEAR
    fun with(o: LeXiaInside) = LeXiaInside(max(wide, o.wide), max(tall, o.tall))

    companion object {
        val WHOLE = LeXiaInside(1f, 1f)
        /** A line more or less in the small copy ([LeXiaEye]) is the same shape. */
        const val NEAR = 0.0085f
    }
}

/**
 * Most films come in a 16:9 file with their black bars drawn into the picture. The player only knows the file's
 * shape, so for it such a film fills the screen and "Kırp", "Genişlet" and "Yüksekliğe Sığdır" change nothing
 * (TV, 27 Aralık: "çoğunda çalışmıyor"). Here the bars are read from a small copy of the picture.
 */
internal object LeXiaBars {
    /** The film in the picture [px] ([w] by [h]); null when it is too dark to tell. */
    fun read(px: IntArray, w: Int, h: Int): LeXiaInside? {
        if (w < 8 || h < 8 || px.size < w * h) return null
        fun light(i: Int): Int { val p = px[i]; return max((p shr 16) and 255, max((p shr 8) and 255, p and 255)) }
        /** Black, on TVs that hand out video black as a dark grey too. */
        fun black(from: Int, step: Int, n: Int): Boolean {
            var sum = 0
            for (i in 0 until n) sum += light(from + i * step)
            val level = sum / n
            if (level > BLACK) return false
            var other = 0
            for (i in 0 until n) if (light(from + i * step) > level + NOISE && ++other > n / 100) return false
            return true
        }
        fun bar(n: Int, first: (Int) -> Boolean): Int { var i = 0; while (i < n / 2 && first(i)) i++; return i }
        // The same on both sides, as every film's are; a night sky over a street makes one side look larger.
        val high = min(bar(h) { black(it * w, 1, w) }, bar(h) { black((h - 1 - it) * w, 1, w) })
        if (high * 2 > h * MOST) return null
        val rows = h - 2 * high
        val side = min(bar(w) { black(high * w + it, w, rows) }, bar(w) { black(high * w + w - 1 - it, w, rows) })
        if (side * 2 > w * MOST) return null
        // What is between them has to be seen: in a dark scene the bars look larger than they are.
        var sum = 0L
        var n = 0
        var y = high
        while (y < h - high) { var x = side; while (x < w - side) { sum += light(y * w + x); n++; x += 5 }; y += 5 }
        if (n == 0 || sum / n < SEEN) return null
        // Half a line more: no thin black line may stay at the edge.
        fun part(bar: Int, of: Int) = if (bar < 2) 1f else 1f - (2 * bar + 1f) / of
        return LeXiaInside(part(side, w), part(high, h))
    }

    /** Nothing at all in it, not even a dark scene's noise: some TVs hand out such a picture in place of the film's. */
    fun nothing(px: IntArray): Boolean = px.all { (it and 0xFCFCFC) == 0 }

    /** A shape films are made in, for a film taking [inside] of a frame [frame] wide to its height. */
    fun known(inside: LeXiaInside, frame: Float): Boolean {
        val shape = frame * inside.wide / inside.tall
        return SHAPES.any { abs(shape / it - 1f) < 0.02f }
    }

    /** What the usual cinema film takes of a 16:9 frame: for TVs that do not let the picture be seen. */
    fun usual(frame: Float): LeXiaInside? = if (frame in 1.7f..1.82f) LeXiaInside(1f, frame / 2.39f) else null

    /**
     * How [mode] scales the picture, on a screen [vw] by [vh] in which the whole frame, bars and all, is [fw] by [fh].
     * With no bars it is what the player's own [resolveAspectScale] says.
     */
    fun fit(mode: AspectMode, vw: Float, vh: Float, fw: Float, fh: Float, inside: LeXiaInside): AspectScale {
        val across = max(1f, vw / (fw * inside.wide))
        val down = max(1f, vh / (fh * inside.tall))
        fun both(s: Float) = AspectScale(s, s)
        return when (mode) {
            AspectMode.ORIGINAL -> both(1f)
            AspectMode.FULL_SCREEN -> both(max(across, down))
            AspectMode.STRETCH -> AspectScale(across, down)
            AspectMode.SLIGHT_ZOOM -> both(1.15f)
            AspectMode.CINEMA_ZOOM -> both(1.33f)
            AspectMode.VERTICAL_STRETCH -> both(down)
            AspectMode.HORIZONTAL_STRETCH -> both(across)
        }
    }

    private const val BLACK = 28
    private const val NOISE = 12
    private const val SEEN = 22
    private const val MOST = 0.5f
    private val SHAPES = floatArrayOf(1.33f, 1.37f, 1.43f, 1.66f, 1.778f, 1.85f, 1.9f, 2f, 2.1f, 2.2f, 2.35f, 2.4f, 2.55f, 2.76f)
}

/**
 * The film's own shape out of many looks at it. One look may be wrong (a dark scene, a logo before the film), so it is
 * taken when four in a row agree. More picture than was thought is believed soon, less only after a good while; a film
 * that goes back and forth (some scenes in IMAX) keeps the larger, and the picture stands still.
 */
internal class LeXiaShape {
    var inside: LeXiaInside? = null
        private set
    private var last: LeXiaInside? = null
    private var times = 0
    private var since = 0L
    private var most: LeXiaInside? = null
    private var looks = 0
    private var shrunk = false
    private var steady = false

    /** The last look saw more of the film than was thought: worth another look at once. */
    val doubted: Boolean get() = inside?.let { h -> last?.let { !h.near(it) && it.wide >= h.wide - LeXiaInside.NEAR && it.tall >= h.tall - LeXiaInside.NEAR } } == true

    /** [seen] at [now], of a frame [frame] wide to its height; true when [inside] is another now. */
    fun saw(now: Long, seen: LeXiaInside, frame: Float): Boolean {
        if (last?.near(seen) == true) times++ else { last = seen; times = 1; since = now }
        val have = inside
        if (have == null) {
            looks++
            val all = (most?.with(seen) ?: seen).also { most = it }
            // Black on all four sides is mostly a studio's sign on an empty screen, hardly ever a film.
            inside = when {
                times >= AGREE && !seen.framed && LeXiaBars.known(seen, frame) -> seen
                looks >= (if (all.framed) LONG else ENOUGH) -> all
                else -> return false
            }
            return true
        }
        if (have.near(seen)) return false
        val more = seen.wide >= have.wide - LeXiaInside.NEAR && seen.tall >= have.tall - LeXiaInside.NEAR
        if (more) {
            if (times < 2) return false
            if (shrunk) steady = true
            inside = have.with(seen)
        } else {
            if (steady || times < 4 || now - since < LONG_MS || !LeXiaBars.known(seen, frame)) return false
            shrunk = true
            inside = seen
        }
        return true
    }

    private companion object {
        const val AGREE = 4
        const val ENOUGH = 8
        const val LONG = 40
        const val LONG_MS = 15_000L
    }
}

/** Small copies of what a picture shows, taken and read off the screen's thread; answered on it. */
internal class LeXiaEye {
    private var thread: HandlerThread? = null
    private val main = Handler(Looper.getMainLooper())
    private val small by lazy { Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888) }
    private val px by lazy { IntArray(W * H) }
    private var busy = false
    private var closed = false

    /** What one look saw. */
    class Seen(
        /** The TV gave the picture. */
        val given: Boolean,
        /** It gave one with nothing in it ([LeXiaBars.nothing]). */
        val empty: Boolean,
        /** The film in it; null: too dark to tell. */
        val inside: LeXiaInside?
    )

    private fun of(px: IntArray): Seen = LeXiaBars.read(px, W, H).let { Seen(true, it == null && LeXiaBars.nothing(px), it) }

    /** Not asked again before it answers [told]. */
    fun look(at: SurfaceView, told: (Seen) -> Unit) {
        if (busy || closed) return
        busy = true
        val none = Seen(given = false, empty = false, inside = null)
        fun say(seen: Seen) { main.post { busy = false; if (!closed) told(seen) } }
        LeXiaPictureFit.shows?.let { s -> say(s(at)?.let(::of) ?: none); return }
        val t = thread ?: HandlerThread("lexia-eye", Process.THREAD_PRIORITY_BACKGROUND).also { it.start(); thread = it }
        val there = Handler(t.looper)
        there.post {
            try {
                if (!at.holder.surface.isValid) { say(none); return@post }
                PixelCopy.request(at, small, { r ->
                    say(if (r != PixelCopy.SUCCESS) none else runCatching {
                        small.getPixels(px, 0, W, 0, 0, W, H)
                        of(px)
                    }.getOrDefault(none))
                }, there)
            } catch (_: Exception) {
                say(none)
            }
        }
    }

    fun close() {
        closed = true
        thread?.quitSafely()
        thread = null
    }

    companion object {
        const val W = 480
        const val H = 270
    }
}
