package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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

        /** The same at half the places each way, for a shade on the move ([melt]). */
        internal val acrossHalf by lazy(LazyThreadSafetyMode.NONE) { across?.let(::halved) }
        internal val downHalf by lazy(LazyThreadSafetyMode.NONE) { down?.let(::halved) }
        internal val wholeHalf by lazy(LazyThreadSafetyMode.NONE) {
            whole?.let { a ->
                FloatArray(a.size / 4) { k ->
                    val at = k / (ACROSS / 2) * 2 * ACROSS + k % (ACROSS / 2) * 2
                    (a[at] + a[at + 1] + a[at + ACROSS] + a[at + ACROSS + 1]) / 4
                }
            }
        }

        private fun halved(a: FloatArray) = FloatArray(a.size / 2) { (a[2 * it] + a[2 * it + 1]) / 2 }

        /** Where the words stand that this part is there for on a bright picture (parts of the screen); null: it is always there. */
        internal var place: RectF? = null
            private set

        /** Only over a picture that is bright from [l] to [r] across and [t] to [b] down, as deep as that one needs ([suit]). */
        fun over(l: Float, t: Float, r: Float, b: Float): Part = apply { place = RectF(l, t, r, b) }
    }

    enum class From { LEFT, RIGHT, TOP, BOTTOM }

    /** From an edge inward over [reach] of the screen; [steps] (0..255) evenly spaced, in one soft curve through them. */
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

    /** The cinema screen's edge: from [x], [y] (0..1) outward over [reach] screen widths, [tall] screen heights up and down, and on past it. */
    class Round(x: Float, y: Float, reach: Float, vararg steps: Int, tall: Float = reach * ACROSS / DOWN, first: Float = 1f) : Part(Color.BLACK, first) {
        override val whole by lazy(LazyThreadSafetyMode.NONE) {
            table { px, py ->
                val dx = (px - x) / reach
                val dy = (py - y) / tall
                ramp(steps, sqrt(dx * dx + dy * dy))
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
    private val strength = FloatArray(parts.size) { if (parts[it].place == null) parts[it].first else 0f }
    /** What is let through of each part while something else has the screen (the trailer on its stage). */
    private val held = FloatArray(parts.size) { 1f }
    private val tones = IntArray(parts.size) { parts[it].tone }
    private val moves = arrayOfNulls<ValueAnimator>(parts.size)
    private val holds = arrayOfNulls<ValueAnimator>(parts.size)

    // Two, in turn: while a part moves, the TV may still be reading the last one. The next two are the small ones ([rough]).
    private val pictures = arrayOfNulls<Bitmap>(4)
    private var shown = 0
    /** Drawn while a part moved: worked out at a quarter of the places, as nobody can tell on the way. */
    private var rough = false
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
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    // It stands now: worked out in full, in this same frame.
                    if (rough) again()
                }
            })
            start()
        }
    }

    /** Part [i] is there for a bright picture only. */
    fun forBright(i: Int) = parts[i].place != null

    /**
     * How deep each part for a bright picture has to be over [b] (snow, sky, a white room), from the lighter half of it
     * where the words stand. Any thread.
     */
    fun need(b: Bitmap): FloatArray = FloatArray(parts.size) { i ->
        val p = parts[i].place ?: return@FloatArray 0f
        ((Fx.brightness(b, p.left, p.top, p.right, p.bottom, 0.5f) - 0.3f) / 0.35f).coerceIn(0f, 1f)
    }

    /** The picture that is coming in needs this much of them ([need]); null: there is none, or a trailer plays over it. */
    fun suit(need: FloatArray?, ms: Long) { for (i in parts.indices) if (forBright(i)) to(i, need?.get(i) ?: 0f, ms) }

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
        // Nothing of it is seen either way: nothing to draw again.
        if ((if (of === strength) held else strength)[i] > 0f) again()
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

    /**
     * All parts, each over the ones before it, into one small picture. From one film to the next a bright one's part comes
     * and goes over many frames, and each was worked out anew on the main thread: then at a quarter of the places (31 Aralık).
     */
    private fun melt() {
        stale = false
        rough = moves.any { it?.isStarted == true } || holds.any { it?.isStarted == true }
        val wide = if (rough) ACROSS / 2 else ACROSS
        val high = if (rough) DOWN / 2 else DOWN
        val n = wide * high
        java.util.Arrays.fill(through, 0, n, 1f)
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
                java.util.Arrays.fill(red, 0, n, 0f)
                java.util.Arrays.fill(green, 0, n, 0f)
                java.util.Arrays.fill(blue, 0, n, 0f)
            }
            val across = if (rough) p.acrossHalf else p.across
            val down = if (rough) p.downHalf else p.down
            val whole = if (rough) p.wholeHalf else p.whole
            val r = Color.red(c).toFloat()
            val g = Color.green(c).toFloat()
            val b = Color.blue(c).toFloat()
            var k = 0
            for (y in 0 until high) {
                val row = if (down != null) down[y] * s else 0f
                if (down != null && row == 0f) { k += wide; continue }
                for (x in 0 until wide) {
                    val a = if (across != null) across[x] * s else if (whole != null) whole[k] * s else row
                    val keep = 1f - a
                    through[k] *= keep
                    if (coloured) {
                        red[k] = red[k] * keep + r * a
                        green[k] = green[k] * keep + g * a
                        blue[k] = blue[k] * keep + b * a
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
        shown = (if (rough) 2 else 0) + 1 - shown % 2
        val b = pictures[shown] ?: Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).also { pictures[shown] = it }
        b.setPixels(dots, 0, wide, 0, 0, wide, high)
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

        /**
         * [steps] (0..255) evenly spaced over 0..1; the last one goes on past the end. One soft curve through them: with
         * straight lines from step to step, a shade's end showed as a line down a bright sky (25 Aralık). The curve never
         * leaves the two steps it is between (Fritsch and Carlson's monotone cubic) and lands flat at the end.
         */
        private fun ramp(steps: IntArray, t: Float): Float {
            val at = t.coerceIn(0f, 1f) * (steps.size - 1)
            val i = at.toInt().coerceAtMost(steps.size - 2)
            fun rise(k: Int) = (steps[k + 1] - steps[k]).toFloat()
            fun slope(k: Int): Float = when {
                k == steps.size - 1 -> 0f
                k == 0 -> rise(0)
                rise(k - 1) * rise(k) <= 0f -> 0f
                else -> 2f * rise(k - 1) * rise(k) / (rise(k - 1) + rise(k))
            }
            val f = at - i
            val g = f * f * (3f - 2f * f)
            val bend = f * (1f - f) * ((1f - f) * slope(i) - f * slope(i + 1))
            return (steps[i] + rise(i) * g + bend) / 255f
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

    // Bright pictures (snow, sky, a white room) get a deeper shade behind the words, and only those (Shade.suit;
    // measured on 315 real ones, 25 Aralık): on the right, where a film's words stand, reaching a little further in…
    private fun wordsBright() = Shade.Side(Shade.From.RIGHT, 1f, 200, 180, 125, 25, 0).over(0.45f, 0.2f, 1f, 0.8f)
    /**
     * …and at the top left, where the page's name and its tabs are: wide and low, so that the picture under them keeps
     * its light (as deep down as across, it took half of it from every other film).
     */
    private fun nameBright() = Shade.Round(0.15f, 0f, 0.85f, 200, 170, 90, 0, tall = 0.42f).over(0f, 0f, 0.6f, 0.2f)

    const val EDGE = 0
    const val SIDE = 1
    const val FOOT = 2
    const val TOP = 3
    /** Only on a bright picture, behind the words. */
    const val BRIGHT = 4
    /** The focused app's or the film's own colour, a hint from the corner. */
    const val WASH = 5
    /** The page's own ground, which the picture melts into. */
    private val ground = Color.rgb(0x0B, 0x0C, 0x0E)
    val HOME: List<Shade.Part> = listOf(
        Shade.Round(0.66f, 0.3f, 0.8f, 0, 0, 90),
        // The picture begins at a fifth of the width and is whole past the middle…
        Shade.Side(Shade.From.LEFT, 0.62f, 255, 255, 250, 165, 55, 0, tone = ground),
        // …and ends at 844 of 1080: all ground under that.
        Shade.Side(Shade.From.BOTTOM, 0.62f, 255, 255, 252, 135, 30, 0, tone = ground),
        Shade.Side(Shade.From.TOP, 200 / HIGH, 165, 70, 0, tone = ground),
        // (The words stand over the picture's own left edge.)
        Shade.Side(Shade.From.LEFT, 0.62f, 0, 0, 120, 95, 25, 0, tone = ground).over(0f, 0.3f, 0.25f, 0.8f),
        Shade.Slant(true, 89, 26, 0),
        // (Behind the menu's words on a bright sky.)
        Shade.Side(Shade.From.TOP, 170 / HIGH, 175, 150, 70, 0, tone = ground).over(0.3f, 0f, 1f, 0.09f)
    )

    /** The screensaver over a page: the screen's edge and the foot its words stand on, as the home screen's. */
    const val SAVER_EDGE = 0
    const val SAVER_FOOT = 1
    val SAVER: List<Shade.Part> = listOf(HOME[EDGE], HOME[FOOT])

    /** The film page: its opening card is dark on the right, the page itself on the left. */
    val FILM_PAGE = 1..3
    val FILM_WASH = 4
    val FILM_CARD = 5..6
    const val FILM_BRIGHT = 7
    val FILM: List<Shade.Part> = listOf(
        edge, left, Shade.Side(Shade.From.TOP, 0.22f, 110, 0), fall,
        Shade.Slant(true, 95, 35, 0),
        words, Shade.Side(Shade.From.BOTTOM, 0.3f, 150, 0), wordsBright()
    )

    /**
     * Under the trailer page's controls, over the lower [TRAILER_HIGH] of the screen: a foot for the bar and
     * the times, and with the options up ([TRAILER_WORDS]) as far as their words reach, deepest on the left
     * where they stand. The name and the facts stood on the bare picture (24 Aralık). None of it is there yet
     * where it begins: two thirds dark at its corner, it drew a line across a white sky (30 Aralık).
     */
    const val TRAILER_HIGH = 900
    val TRAILER_WORDS = 1..2
    val TRAILER: List<Shade.Part> = listOf(
        Shade.Side(Shade.From.BOTTOM, 520f / TRAILER_HIGH, 232, 205, 140, 55, 0),
        Shade.Side(Shade.From.BOTTOM, 760f / TRAILER_HIGH, 150, 150, 135, 80, 0, first = 0f),
        Shade.Round(0f, 0.8f, 0.78f, 205, 200, 185, 130, 0, tall = 0.8f, first = 0f)
    )

    /** The screen's edge alone. */
    val PLAIN: List<Shade.Part> = listOf(edge)
    val PERSON: List<Shade.Part> = listOf(edge, left, fall)
    val NIGHT: List<Shade.Part> = listOf(edge, left, Shade.Side(Shade.From.BOTTOM, 560 / HIGH, 255, 200, 70, 0))
    val LIBRARY: List<Shade.Part> = listOf(
        edge, words, Shade.Side(Shade.From.BOTTOM, 640 / HIGH, 245, 170, 0), Shade.Side(Shade.From.TOP, 300 / HIGH, 190, 0),
        wordsBright(), nameBright()
    )
    val WEEKEND: List<Shade.Part> = listOf(edge, words, Shade.Side(Shade.From.BOTTOM, 560 / HIGH, 235, 0), wordsBright(), nameBright())
    /** Its picture ends at 72% of the height: all black there (a bright one left a line, 25 Aralık). */
    val CALENDAR: List<Shade.Part> = listOf(
        words, Shade.Side(Shade.From.BOTTOM, 0.72f, 255, 255, 255, 255, 222, 160, 95, 35, 0), wordsBright(), nameBright()
    )
    private val ink = Color.rgb(8, 9, 13)
    val PLATFORMS: List<Shade.Part> = listOf(
        words, Shade.Side(Shade.From.BOTTOM, 520 / HIGH, 240, 150, 0, tone = ink), Shade.Side(Shade.From.TOP, 260 / HIGH, 170, 0, tone = ink),
        wordsBright(), nameBright()
    )
    /** One film alone on the screen, its words centred on the right: a duel won, the evening's plan. */
    val ALONE: List<Shade.Part> = listOf(words, Shade.Side(Shade.From.BOTTOM, 420 / HIGH, 170, 0), wordsBright())
    val LOOK: List<Shade.Part> = listOf(edge, Shade.Side(Shade.From.BOTTOM, 0.55f, 235, 150, 0))
    /** A film or a season watched to its end: the words on the left, over its picture. */
    const val DONE_BRIGHT = 3
    val DONE: List<Shade.Part> = listOf(
        edge, Shade.Side(Shade.From.LEFT, 1f, 242, 210, 120, 25), Shade.Side(Shade.From.BOTTOM, 0.5f, 215, 0),
        // Around the words only: right across, it took the light from a face beside them.
        Shade.Round(0.22f, 0.5f, 0.42f, 170, 150, 110, 0, tall = 0.32f).over(0.05f, 0.25f, 0.48f, 0.75f)
    )
}
