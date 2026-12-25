package tv.lexia.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import kotlin.math.sqrt

/**
 * The shades over a film's picture, melted into one (24 Aralık). Every page laid three to six of them over
 * each other (the screen's edge, the side where the words stand, the foot, the top, the film's colour), and
 * the TV painted each over the whole screen for every frame; one only half lit cost it a layer of its own
 * besides. Here they are worked out together into one small picture and drawn once: the same look for a
 * fraction of the work. Each part keeps its own strength, so a page still lifts and lowers them one by one.
 * Main thread only.
 */
internal class Shade(ctx: Context, private val parts: List<Part>) : View(ctx) {

    /** One shade: how much of the picture it covers at a place of the screen. [first]: its strength to begin with. */
    sealed class Part(val tone: Int, val first: Float) {
        /** Its cover (0..1) for each column, each row, or (both null) each place. */
        internal open val across: FloatArray? get() = null
        internal open val down: FloatArray? get() = null
        internal open val whole: FloatArray? get() = null
    }

    enum class From { LEFT, RIGHT, TOP, BOTTOM }

    /** From an edge inward over [reach] of the screen; [steps] (0..255) evenly spaced, as a gradient's colours. */
    class Side(from: From, reach: Float, vararg steps: Int, tone: Int = Color.BLACK, first: Float = 1f) : Part(tone, first) {
        private val along = from == From.LEFT || from == From.RIGHT
        private val line by lazy(LazyThreadSafetyMode.NONE) {
            val n = if (along) ACROSS else DOWN
            FloatArray(n) { i ->
                val p = (i + 0.5f) / n
                val inward = (if (from == From.LEFT || from == From.TOP) p else 1f - p) / reach
                // Past its reach there is nothing of it, whatever its last step.
                if (inward > 1f) 0f else ramp(steps, inward)
            }
        }
        override val across get() = if (along) line else null
        override val down get() = if (along) null else line
    }

    /** The cinema screen's edge: from [x], [y] (0..1) outward over [reach] screen widths, and on past it. */
    class Round(x: Float, y: Float, reach: Float, vararg steps: Int) : Part(Color.BLACK, 1f) {
        override val whole by lazy(LazyThreadSafetyMode.NONE) {
            table { px, py ->
                val dx = px - x
                val dy = (py - y) * DOWN / ACROSS
                ramp(steps, sqrt(dx * dx + dy * dy) / reach)
            }
        }
    }

    /** From a bottom corner to the one across from it. */
    class Slant(fromLeft: Boolean, vararg steps: Int, first: Float = 0f) : Part(Color.BLACK, first) {
        override val whole by lazy(LazyThreadSafetyMode.NONE) {
            val w = ACROSS.toFloat() * ACROSS
            val h = DOWN.toFloat() * DOWN
            table { px, py -> ramp(steps, ((if (fromLeft) px else 1f - px) * w + (1f - py) * h) / (w + h)) }
        }
    }

    val size get() = parts.size
    private val strength = FloatArray(parts.size) { parts[it].first }
    /** What is let through of each part while something else has the screen (the trailer on its stage). */
    private val held = FloatArray(parts.size) { 1f }
    private val tones = IntArray(parts.size) { parts[it].tone }
    private val moves = arrayOfNulls<ValueAnimator>(parts.size)
    private val holds = arrayOfNulls<ValueAnimator>(parts.size)

    // Two, in turn: while a part moves, the TV may still be reading the last one.
    private val pictures = arrayOfNulls<Bitmap>(2)
    private var shown = 0
    private var stale = true
    private var empty = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = Rect()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** One drawing: fading it needs no layer of its own. */
    override fun hasOverlappingRendering() = false

    operator fun get(i: Int): Float = strength[i]

    /** Part [i] at strength [s] (0 gone … 1 whole), at once. */
    fun set(i: Int, s: Float) = go(strength, moves, i, s, 0L)
    fun set(which: Iterable<Int>, s: Float) { for (i in which) set(i, s) }

    /** Part [i] softly to strength [s]. */
    fun to(i: Int, s: Float, ms: Long) = go(strength, moves, i, s, ms)
    fun to(which: Iterable<Int>, s: Float, ms: Long) { for (i in which) to(i, s, ms) }

    /** Only [share] of part [i] comes through from now on, whatever its strength becomes meanwhile (1: all of it again). */
    fun hold(i: Int, share: Float, ms: Long) = go(held, holds, i, share, ms)

    private fun go(of: FloatArray, by: Array<ValueAnimator?>, i: Int, s: Float, ms: Long) {
        by[i]?.cancel()
        by[i] = null
        if (ms <= 0L) put(of, i, s)
        else if (of[i] != s) by[i] = ValueAnimator.ofFloat(of[i], s).apply {
            duration = ms
            addUpdateListener { put(of, i, it.animatedValue as Float) }
            start()
        }
    }

    /** The colour of part [i] (black unless said). */
    fun tone(i: Int, c: Int) {
        val solid = c or (0xFF shl 24)
        if (tones[i] == solid) return
        tones[i] = solid
        if (strength[i] > 0f) again()
    }

    private fun put(of: FloatArray, i: Int, s: Float) {
        if (of[i] == s) return
        of[i] = s
        again()
    }

    private fun again() {
        stale = true
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (stale) melt()
        if (empty) return
        val b = pictures[shown] ?: return
        place.set(0, 0, width, height)
        canvas.drawBitmap(b, null, place, paint)
    }

    /** All parts, each over the ones before it, into one small picture. */
    private fun melt() {
        stale = false
        val n = ACROSS * DOWN
        java.util.Arrays.fill(through, 1f)
        var coloured = false
        empty = true
        for ((i, p) in parts.withIndex()) {
            val s = strength[i] * held[i]
            if (s <= 0f) continue
            empty = false
            val c = tones[i]
            val own = c and 0xFFFFFF != 0
            if (own && !coloured) {
                coloured = true
                java.util.Arrays.fill(red, 0f)
                java.util.Arrays.fill(green, 0f)
                java.util.Arrays.fill(blue, 0f)
            }
            val across = p.across
            val down = p.down
            val whole = p.whole
            var k = 0
            for (y in 0 until DOWN) {
                val row = if (down != null) down[y] * s else 0f
                if (down != null && row == 0f) { k += ACROSS; continue }
                for (x in 0 until ACROSS) {
                    val a = if (across != null) across[x] * s else if (whole != null) whole[k] * s else row
                    val keep = 1f - a
                    through[k] *= keep
                    if (coloured) {
                        red[k] = red[k] * keep + Color.red(c) * a
                        green[k] = green[k] * keep + Color.green(c) * a
                        blue[k] = blue[k] * keep + Color.blue(c) * a
                    }
                    k++
                }
            }
        }
        if (empty) return
        for (k in 0 until n) {
            val a = ((1f - through[k]) * 255f + 0.5f).toInt()
            dots[k] = if (!coloured || a == 0) a shl 24 else {
                // The colour itself, without the cover that dimmed it.
                val up = 255f / a
                Color.argb(a, minOf(255, (red[k] * up + 0.5f).toInt()), minOf(255, (green[k] * up + 0.5f).toInt()), minOf(255, (blue[k] * up + 0.5f).toInt()))
            }
        }
        shown = 1 - shown
        val b = pictures[shown] ?: Bitmap.createBitmap(ACROSS, DOWN, Bitmap.Config.ARGB_8888).also { pictures[shown] = it }
        b.setPixels(dots, 0, ACROSS, 0, 0, ACROSS, DOWN)
    }

    companion object {
        /** The small picture's size: soft shades need no more, and the TV smooths it as it draws. */
        private const val ACROSS = 160
        private const val DOWN = 90

        // Worked on by the main thread alone, one shade at a time.
        private val through = FloatArray(ACROSS * DOWN)
        private val red = FloatArray(ACROSS * DOWN)
        private val green = FloatArray(ACROSS * DOWN)
        private val blue = FloatArray(ACROSS * DOWN)
        private val dots = IntArray(ACROSS * DOWN)

        /** [steps] (0..255) evenly spaced over 0..1; the last one goes on past the end. */
        private fun ramp(steps: IntArray, t: Float): Float {
            val at = t.coerceIn(0f, 1f) * (steps.size - 1)
            val i = at.toInt().coerceAtMost(steps.size - 2)
            return (steps[i] + (steps[i + 1] - steps[i]) * (at - i)) / 255f
        }

        private inline fun table(at: (Float, Float) -> Float) = FloatArray(ACROSS * DOWN) { k ->
            at((k % ACROSS + 0.5f) / ACROSS, (k / ACROSS + 0.5f) / DOWN)
        }
    }
}

/** Each page's shades, as they have looked since the page was made (their places in [Shade] by name). */
internal object Shades {
    private const val HIGH = 1080f
    private val edge = Shade.Round(0.5f, 0.42f, 0.8f, 0, 0, 120)
    /** Dark from the right, where the words stand (HomeLook); the picture whole on the left. */
    private val words = Shade.Side(Shade.From.RIGHT, 1f, 205, 150, 55, 0, 0)
    /** Dark from the left, where the film page's words stand, gone by two thirds of the width. */
    private val left = Shade.Side(Shade.From.LEFT, 1f, 242, 212, 150, 60, 0)
    /** A long, soft fall to black under the first screen, where the rows begin. */
    private val fall = Shade.Side(Shade.From.BOTTOM, 0.6f, 255, 235, 175, 70, 0)

    const val EDGE = 0
    const val SIDE = 1
    const val FOOT = 2
    const val TOP = 3
    /** Bright pictures (snow, sky, a white room) get a deeper shade behind the words. */
    const val BRIGHT = 4
    /** The focused app's or the film's own colour, a hint from the corner. */
    const val WASH = 5
    val HOME: List<Shade.Part> = listOf(
        Shade.Round(0.62f, 0.32f, 0.78f, 0, 0, 150),
        Shade.Side(Shade.From.RIGHT, 0.72f, 205, 150, 55, 0, 0),
        Shade.Side(Shade.From.BOTTOM, 0.6f, 245, 150, 0),
        Shade.Side(Shade.From.TOP, 240 / HIGH, 130, 0),
        Shade.Slant(false, 170, 90, 0),
        Shade.Slant(true, 89, 26, 0)
    )

    /** The screensaver over a page: the screen's edge and the foot its words stand on, as the home screen's. */
    const val SAVER_EDGE = 0
    const val SAVER_FOOT = 1
    val SAVER: List<Shade.Part> = listOf(HOME[EDGE], HOME[FOOT])

    /** The film page: its opening card is dark on the right, the page itself on the left. */
    val FILM_PAGE = 1..3
    val FILM_WASH = 4
    val FILM_CARD = 5..6
    val FILM: List<Shade.Part> = listOf(
        edge, left, Shade.Side(Shade.From.TOP, 0.22f, 110, 0), fall,
        Shade.Slant(true, 95, 35, 0),
        words, Shade.Side(Shade.From.BOTTOM, 0.3f, 150, 0)
    )

    /**
     * Under the trailer page's controls, over the lower [TRAILER_HIGH] of the screen: a foot for the bar and
     * the times, and with the options up ([TRAILER_WORDS]) as far as their words reach, deepest on the left
     * where they stand. The name and the facts stood on the bare picture (24 Aralık).
     */
    const val TRAILER_HIGH = 760
    val TRAILER_WORDS = 1..2
    val TRAILER: List<Shade.Part> = listOf(
        Shade.Side(Shade.From.BOTTOM, 520f / TRAILER_HIGH, 232, 205, 140, 55, 0),
        Shade.Side(Shade.From.BOTTOM, 1f, 150, 150, 135, 80, 0, first = 0f),
        Shade.Slant(true, 205, 150, 45, 0)
    )

    /** The screen's edge alone. */
    val PLAIN: List<Shade.Part> = listOf(edge)
    val PERSON: List<Shade.Part> = listOf(edge, left, fall)
    val NIGHT: List<Shade.Part> = listOf(edge, left, Shade.Side(Shade.From.BOTTOM, 560 / HIGH, 255, 200, 70, 0))
    val LIBRARY: List<Shade.Part> = listOf(
        edge, words, Shade.Side(Shade.From.BOTTOM, 640 / HIGH, 245, 170, 0), Shade.Side(Shade.From.TOP, 300 / HIGH, 190, 0)
    )
    val WEEKEND: List<Shade.Part> = listOf(edge, words, Shade.Side(Shade.From.BOTTOM, 560 / HIGH, 235, 0))
    val CALENDAR: List<Shade.Part> = listOf(words, Shade.Side(Shade.From.BOTTOM, 0.7f, 255, 215, 0))
    private val ink = Color.rgb(8, 9, 13)
    val PLATFORMS: List<Shade.Part> = listOf(
        words, Shade.Side(Shade.From.BOTTOM, 520 / HIGH, 240, 150, 0, tone = ink), Shade.Side(Shade.From.TOP, 260 / HIGH, 170, 0, tone = ink)
    )
    val LOOK: List<Shade.Part> = listOf(edge, Shade.Side(Shade.From.BOTTOM, 0.55f, 235, 150, 0))
    val EXPLORE: List<Shade.Part> = listOf(
        edge, Shade.Side(Shade.From.LEFT, 1f, 235, 150, 20),
        Shade.Side(Shade.From.BOTTOM, 760 / HIGH, 255, 235, 120, 0), Shade.Side(Shade.From.TOP, 220 / HIGH, 170, 0)
    )
}
