package tv.lexia.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Salon ışığı (Keşfet 21 Aralık, every page with rows 25 Aralık), as a hall's lights go down for the screen:
 *  - the row with the remote stays in the light, [list]'s others go a little dark with their titles ([dims]); all are
 *    lit while the remote is elsewhere on the page. What stands in the dark is only drawn fainter, on no layer of its
 *    own: lighter than the dark veil that was painted over every row.
 *  - behind the chosen card lies its own colour, on [page] under everything it holds: one soft light for the whole
 *    page, gliding from card to card with the remote and taking each one's colour on the way. Every poster of the home
 *    screen had a view and a picture of its own for it, and only roomy TVs showed it.
 * Nothing runs while nothing moves. Not in light mode.
 */
internal class Hall(private val page: ViewGroup, private val list: ViewGroup = page, private val dims: Boolean = true) {
    private val light = Light(page)
    /** The chosen card, and whether it has given its colour (its picture may still be on its way). */
    private var card: FrameLayout? = null
    private var coloured = false
    private var rows = 0

    /** Where the light stands on the page. */
    val where: PointF get() = PointF(light.x, light.y)

    init {
        if (page.background == null) page.background = light
        page.viewTreeObserver.run {
            addOnGlobalFocusChangeListener { _, now -> if (now != null) choose(now) }
            addOnPreDrawListener { look(); true }
        }
    }

    /** The remote stands on [focus] now. */
    private fun choose(focus: View) {
        val row = if (Fx.lite) null else rowOf(focus)
        if (dims) dim(list, row)
        rows = list.childCount
        card = (focus as? FrameLayout)?.takeIf { row != null && it.getTag(R.id.lexia_colour) != null }
        coloured = false
        if (card == null) return light.off()
        light.on()
        look()
    }

    /** Before each drawing: the light goes where its card goes, and takes its colour once that is there. */
    private fun look() {
        if (list.childCount != rows) {
            // A row that has come meanwhile takes its place in the dark.
            rows = list.childCount
            if (dims && !Fx.lite) list.findFocus()?.let { dim(list, rowOf(it)) }
        }
        val c = card ?: return
        if (!coloured) Fx.colourOf(c)?.let {
            coloured = true
            light.tint(it)
        }
        place(c)
    }

    /** Where [c] stands on the page once its row and the list have come to rest. */
    private fun place(c: View) {
        if (c.width == 0) return
        var x = c.width / 2f
        var y = c.height / 2f
        var v = c
        while (v !== page) {
            val p = v.parent as? View ?: return
            x += v.left - (if (p is GlideRow) p.goal else p.scrollX)
            y += v.top - (if (p is GlidePage) p.goal else p.scrollY)
            v = p
        }
        light.to(x, y, c.width.toFloat(), c.height.toFloat())
    }

    // ---------- The rows ----------

    /** The row of [list] that holds [focus]. */
    private fun rowOf(focus: View): View? {
        var found: View? = null
        var v: View? = focus
        while (v != null && v !== list) {
            if (row(v)) found = v
            v = v.parent as? View
        }
        return if (v == null) null else found
    }

    /** [box]'s rows, each with the words over it: only [chosen] in the light, or all when there is none. */
    private fun dim(box: ViewGroup, chosen: View?) {
        var of: View? = null
        for (i in box.childCount - 1 downTo 0) {
            val v = box.getChildAt(i)
            if (row(v)) of = v
            else if (v !is TextView) {
                of = null
                if (v is LinearLayout && v.orientation == LinearLayout.VERTICAL) dim(v, chosen)
            }
            if (of == null) continue
            // (A sliding row's own line: the row itself may still be flowing in, TabFlow.)
            val seen = (v as? HorizontalScrollView)?.getChildAt(0) ?: v
            val to = if (chosen == null || of === chosen) 1f else DARK
            if (to < 1f) seen.fadesBare()
            Motion.to(seen, Motion.SHOW, to, pull = Motion.DUSK)
        }
    }

    // ---------- The light ----------

    /** Its place, its size (the card's), how much of it is seen, and its colour: all on one spring. */
    private class Light(private val page: View) : Drawable() {
        private val now = FloatArray(PARTS)
        private val goal = FloatArray(PARTS)
        private val speed = FloatArray(PARTS)
        private val area = RectF()

        val x: Float get() = now[X]
        val y: Float get() = now[Y]
        private var tint = 1f

        private val move = object : Motion.Moving() {
            override fun step(dt: Float): Boolean {
                val p = Motion.LIGHT
                p.at(dt)
                var there = true
                for (i in 0 until PARTS) {
                    val off = now[i] - goal[i]
                    val to = p.a * off + p.b * speed[i]
                    speed[i] = p.c * off + p.d * speed[i]
                    now[i] = goal[i] + to
                    if (abs(to) > STILL[i]) there = false
                }
                there = there || !page.isAttachedToWindow
                if (there) rest()
                invalidateSelf()
                return !there
            }
        }

        private fun go() {
            if (Motion.off) {
                rest()
                invalidateSelf()
            } else Motion.start(move)
        }

        private fun rest() {
            // Out: it has no place any more, and comes up where the next card stands.
            if (goal[SEEN] == 0f) goal[WIDE] = 0f
            goal.copyInto(now)
            speed.fill(0f)
        }

        fun on() {
            goal[SEEN] = tint
            go()
        }

        fun off() {
            if (goal[SEEN] == 0f) return
            goal[SEEN] = 0f
            go()
        }

        fun to(x: Float, y: Float, wide: Float, tall: Float) {
            if (goal[X] == x && goal[Y] == y && goal[WIDE] == wide && goal[TALL] == tall) return
            goal[X] = x
            goal[Y] = y
            goal[WIDE] = wide
            goal[TALL] = tall
            if (now[WIDE] == 0f) {
                for (i in X..TALL) { now[i] = goal[i]; speed[i] = 0f }
                for (i in RED..BLUE) { now[i] = goal[i]; speed[i] = 0f }
            }
            go()
        }

        /** The card's colour; 0: it has none (a black and white film), a hall's warm white, fainter. */
        fun tint(colour: Int) {
            val c = if (colour != 0) colour else PLAIN
            goal[RED] = Color.red(c).toFloat()
            goal[GREEN] = Color.green(c).toFloat()
            goal[BLUE] = Color.blue(c).toFloat()
            tint = if (colour != 0) 1f else FAINT
            if (goal[SEEN] > 0f) goal[SEEN] = tint
            go()
        }

        override fun draw(canvas: Canvas) {
            val a = (now[SEEN].coerceIn(0f, 1f) * BRIGHT).toInt()
            if (a <= 0 || now[WIDE] <= 0f) return
            paint.color = Color.argb(a, channel(RED), channel(GREEN), channel(BLUE))
            val far = minOf(now[WIDE], now[TALL]) * SPREAD
            val w = now[WIDE] / 2f + far
            val h = now[TALL] / 2f + far
            area.set(now[X] - w, now[Y] - h, now[X] + w, now[Y] + h)
            canvas.drawBitmap(glow, null, area, paint)
        }

        private fun channel(i: Int) = now[i].toInt().coerceIn(0, 255)

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** [v] is a row of cards on its page: a sliding one, or a line of posters. */
        fun row(v: View) = v is HorizontalScrollView || v is PosterRow

        /** How much of a row in the dark is seen (as Keşfet's veil had left it). */
        private const val DARK = 0.53f

        private const val X = 0
        private const val Y = 1
        private const val WIDE = 2
        private const val TALL = 3
        private const val RED = 4
        private const val GREEN = 5
        private const val BLUE = 6
        private const val SEEN = 7
        private const val PARTS = 8
        private val STILL = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 1f, 1f, 1f, 0.004f)
        private const val BRIGHT = 150
        /** How far it reaches past the card, in the card's shorter side. */
        private const val SPREAD = 0.62f
        private const val FAINT = 0.55f
        private val PLAIN = Color.rgb(232, 220, 200)

        // Drawn by the main thread alone.
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        /** Soft and round: whole in its middle, nothing at its edge. */
        private val glow: Bitmap by lazy(LazyThreadSafetyMode.NONE) {
            val n = 64
            Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8).apply {
                val dots = java.nio.ByteBuffer.allocate(rowBytes * n)
                for (y in 0 until n) for (x in 0 until n) {
                    val dx = (x + 0.5f) * 2f / n - 1f
                    val dy = (y + 0.5f) * 2f / n - 1f
                    val far = 1f - (dx * dx + dy * dy).coerceAtMost(1f)
                    dots.put(y * rowBytes + x, (far * far * 255f + 0.5f).toInt().toByte())
                }
                copyPixelsFromBuffer(dots)
            }
        }
    }
}

/**
 * Its fading needs no layer of its own, which cuts off all that stands out past its edges (a grown card, its glow). Android
 * takes this in only when the view is drawn anew: a row lit up again was cut until something in it changed.
 */
internal fun View.fadesBare() {
    if (!hasOverlappingRendering) return
    forceHasOverlappingRendering(false)
    invalidate()
}

/** A line of posters (Ui.posterRow): a row of its page. */
internal class PosterRow(ctx: android.content.Context) : LinearLayout(ctx)
