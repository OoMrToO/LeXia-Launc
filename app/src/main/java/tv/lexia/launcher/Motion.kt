package tv.lexia.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Choreographer
import android.view.FocusFinder
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Yaylı kumanda (kullanıcı, 24 Aralık, 6. madde): what the remote moves hangs on springs. A press only changes
 * where a card or a row is heading; its speed stays, so quick presses run into one another without a stop or a
 * jump. One clock for all of it (a card had nine animators of its own at every press), each step worked out in
 * closed form, so a late frame still lands where it should. Nothing runs while nothing moves. Main thread only.
 */
internal object Motion {
    /** The card's size. */
    const val GROW = 0
    /** How far it stands off the page (its shadow). */
    const val RISE = 1
    /** How much of it is seen. */
    const val SHOW = 2
    const val LEAN_X = 3
    const val LEAN_Y = 4
    const val AWAY_X = 5
    const val AWAY_Y = 6
    private const val KINDS = 7

    /** A spring's hold: how hard it pulls and how much it swings (1: not at all), worked out once a frame for all. */
    internal class Pull(private val pull: Float, private val calm: Float) {
        private var dt = -1f
        /** The next place (off its goal) and speed, out of the last ones: place·[a] + speed·[b], place·[c] + speed·[d]. */
        var a = 1f; var b = 0f; var c = 0f; var d = 1f

        fun at(step: Float) {
            if (step == dt) return
            dt = step
            val e = exp(-calm * pull * step)
            if (calm >= 1f) {
                a = e * (1f + pull * step); b = e * step
                c = -e * pull * pull * step; d = e * (1f - pull * step)
            } else {
                val swing = pull * sqrt(1f - calm * calm)
                val cos = cos(swing * step)
                val sin = sin(swing * step)
                val drag = calm * pull / swing
                a = e * (cos + drag * sin); b = e * sin / swing
                c = -e * pull * pull / swing * sin; d = e * (cos - drag * sin)
            }
        }

        /** The speed that swings something at rest [far] away before it comes back. */
        fun push(far: Float): Float {
            if (calm >= 1f) return far * pull * Math.E.toFloat()
            val swing = sqrt(1f - calm * calm)
            return far * pull * exp(calm / swing * kotlin.math.atan(swing / calm))
        }
    }

    /** Growing and rising: as quick as before (nine tenths there in 0.1 s), no bounce to be seen. */
    internal val FIRM = Pull(31f, 0.86f)
    private val PLAIN = Pull(26f, 1f)
    /** The lean into a move: out and back with a small swing. */
    internal val SWING = Pull(14f, 0.6f)
    /** Back in its place at once, no swing. */
    internal val QUICK = Pull(38f, 1f)
    /** OK's push. */
    internal val PRESS = Pull(17f, 0.9f)
    /** Rows and pages. */
    internal val GLIDE = Pull(30f, 1f)
    /** The home screen from row to row: the whole page, a little calmer. */
    internal val PAGE = Pull(22f, 1f)
    /** The light behind the chosen card: just after the card, so it is seen to follow. */
    internal val LIGHT = Pull(18f, 1f)
    /** A hall's lights going down (Hall). */
    internal val DUSK = Pull(13f, 1f)

    private val PULLS = arrayOf(FIRM, FIRM, PLAIN, SWING, SWING, SWING, SWING)
    /** Nearer than this, a tenth of it a frame: it has arrived (a share of its size, pixels, light, degrees). */
    private val STILL = floatArrayOf(0.0004f, 0.3f, 0.004f, 0.03f, 0.03f, 0.2f, 0.2f)

    // ---------- The clock ----------

    /** Something on its way: [step] takes it on by [step]'s seconds, false once it has arrived. */
    internal abstract class Moving {
        var live = false
        abstract fun step(dt: Float): Boolean
    }

    private val moving = ArrayList<Moving>()
    private var ticking = false
    /** The last frame's time (nanoseconds); 0: none yet. */
    private var last = 0L
    /** When it was wound, or last beat (uptime). */
    private var beat = 0L
    private val tick = Choreographer.FrameCallback { frame(it) }

    /** Nothing moves: the clock stands. */
    val quiet: Boolean get() = !ticking

    fun start(m: Moving) {
        if (!m.live) {
            m.live = true
            if (m !in moving) moving.add(m)
        }
        // (A clock that has not beaten for a second was lost with its screen: it is wound again.)
        val t = SystemClock.uptimeMillis()
        if (ticking && t - beat in 0..1_000) return
        beat = t
        ticking = true
        last = 0L
        Choreographer.getInstance().run { removeFrameCallback(tick); postFrameCallback(tick) }
    }

    private fun frame(now: Long) {
        // The first frame moves already; a page that stood still for a while goes on from where it was.
        val dt = if (last == 0L) FRAME else ((now - last) / 1e9f).coerceIn(0f, LONGEST)
        last = now
        var i = 0
        while (i < moving.size) {
            val m = moving[i++]
            if (m.live && !m.step(dt)) m.live = false
        }
        for (k in moving.indices.reversed()) if (!moving[k].live) moving.removeAt(k)
        ticking = moving.isNotEmpty()
        beat = SystemClock.uptimeMillis()
        if (ticking) Choreographer.getInstance().postFrameCallback(tick)
    }

    /** Animations are off on this TV (its developer settings): everything stands at once. */
    val off: Boolean get() = Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()

    // ---------- The remote ----------

    private var keyAt = -1L

    /** A direction key goes out to the page now: what it chooses is glided to. */
    fun key() { keyAt = SystemClock.uptimeMillis() }

    /** [v]'s place on the screen (x, y in [at]) once the rows and pages it stands in have come to rest. */
    fun coming(v: View, at: IntArray) {
        v.getLocationOnScreen(at)
        var p = v.parent
        while (p is View) {
            if (p is GlideRow) at[0] -= p.goal - p.scrollX
            if (p is GlidePage) at[1] -= p.goal - p.scrollY
            p = p.parent
        }
    }

    /** This very moment belongs to a direction key. */
    val byKey: Boolean get() = keyAt >= 0 && SystemClock.uptimeMillis() - keyAt in 0..KEY_MS

    // ---------- Cards ----------

    private class Card(val v: View) : Moving() {
        val goal = FloatArray(KINDS)
        val speed = FloatArray(KINDS)
        /** What it was given last: anything else there now is another move's. */
        val given = FloatArray(KINDS)
        val pull = arrayOfNulls<Pull>(KINDS)
        var on = 0
        /** Drawn as one picture while it grows, as Android's own withLayer does. */
        var layer = false

        fun has(k: Int) = on and (1 shl k) != 0

        override fun step(dt: Float): Boolean {
            val gone = !v.isAttachedToWindow
            for (k in 0 until KINDS) {
                if (!has(k)) continue
                val at = read(v, k)
                if (at != given[k]) { rest(k); continue }
                val p = pull[k]!!
                p.at(dt)
                val off = at - goal[k]
                val to = p.a * off + p.b * speed[k]
                speed[k] = p.c * off + p.d * speed[k]
                if (gone || abs(to) < STILL[k] && abs(speed[k]) * FRAME < STILL[k]) {
                    write(v, k, goal[k])
                    rest(k)
                } else {
                    write(v, k, goal[k] + to)
                    given[k] = read(v, k)
                }
            }
            if (on == 0) flat()
            return on != 0
        }

        fun rest(k: Int) {
            on = on and (1 shl k).inv()
            speed[k] = 0f
        }

        fun flat() {
            if (!layer) return
            layer = false
            v.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    /**
     * [v]'s [what] goes to [x], with the speed it has just now; [push]: and this much more (a second). [whole]: it is
     * drawn as one picture meanwhile (words that grow: not laid out again at every size).
     */
    fun to(v: View, what: Int, x: Float, push: Float = 0f, pull: Pull = PULLS[what], whole: Boolean = false) {
        val had = v.getTag(R.id.lexia_motion) as? Card
        val at = read(v, what)
        if (had == null || !had.has(what) || had.given[what] != at) {
            if (at == x && push == 0f) { had?.rest(what); return }
            if (off) return write(v, what, x)
        }
        val card = had ?: Card(v).also { v.setTag(R.id.lexia_motion, it) }
        if (!card.has(what) || card.given[what] != at) card.speed[what] = 0f
        card.on = card.on or (1 shl what)
        card.goal[what] = x
        card.speed[what] += push
        card.given[what] = at
        card.pull[what] = pull
        if (whole && !card.layer && v.layerType == View.LAYER_TYPE_NONE) {
            card.layer = true
            v.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        start(card)
    }

    /** [v]'s [what] is [x] now, whatever it was doing. */
    fun set(v: View, what: Int, x: Float) {
        (v.getTag(R.id.lexia_motion) as? Card)?.rest(what)
        if (read(v, what) != x) write(v, what, x)
    }

    private fun read(v: View, k: Int): Float = when (k) {
        GROW -> v.scaleX
        RISE -> v.translationZ
        SHOW -> v.alpha
        LEAN_X -> v.rotationX
        LEAN_Y -> v.rotationY
        AWAY_X -> v.translationX
        else -> v.translationY
    }

    private fun write(v: View, k: Int, x: Float) {
        when (k) {
            GROW -> { v.scaleX = x; v.scaleY = x }
            RISE -> v.translationZ = x
            SHOW -> v.alpha = x.coerceIn(0f, 1f)
            LEAN_X -> v.rotationX = x
            LEAN_Y -> v.rotationY = x
            AWAY_X -> v.translationX = x
            else -> v.translationY = x
        }
    }

    private const val FRAME = 1f / 60f
    /** The longest step: after a page's stall what was moving is still seen to arrive. */
    private const val LONGEST = 0.05f
    private const val KEY_MS = 50L
}

/**
 * What a row or a page glides on. Where it should stand is Android's own rule (as little as it takes for the chosen
 * card to be seen whole), worked out from where it is heading, so it ends where it always did.
 */
internal class Glide(private val view: FrameLayout, private val down: Boolean) : Motion.Moving() {
    private var at = 0f
    private var speed = 0f
    private var end = 0
    private var mine = false
    private val box = Rect()

    private val now: Int get() = if (down) view.scrollY else view.scrollX
    private val size: Int get() = if (down) view.height else view.width
    /** Where it stands, or is heading. */
    val goal: Int get() = if (live) end else now
    private val room: Int get() = if (down) view.height - view.paddingTop - view.paddingBottom else view.width - view.paddingLeft - view.paddingRight
    private val most: Int get() = view.getChildAt(0)?.let { maxOf(0, (if (down) it.height else it.width) - room) } ?: 0
    private val seen: Boolean get() = view.isAttachedToWindow && view.isLaidOut && view.isShown

    fun to(x: Int) {
        val t = x.coerceIn(0, most)
        // Light mode with the key held: a step a press, as before (every frame costs that TV too much).
        if (!seen || Fx.lite && Fx.held) { live = false; return put(t) }
        if (!live) {
            if (t == now) return
            at = now.toFloat()
            speed = 0f
        }
        end = t
        Motion.start(this)
    }

    override fun step(dt: Float): Boolean {
        val g = end.coerceAtMost(most)
        val p = Motion.GLIDE
        p.at(dt)
        val off = at - g
        val next = p.a * off + p.b * speed
        speed = p.c * off + p.d * speed
        val there = !view.isAttachedToWindow || abs(next) < 0.5f && abs(speed) < 30f
        at = g + next
        put(if (there) g else at.roundToInt())
        return !there
    }

    private fun put(x: Int) {
        mine = true
        try { if (down) view.scrollTo(view.scrollX, x) else view.scrollTo(x, view.scrollY) } finally { mine = false }
    }

    /** Someone else puts the view at [x]: there it stays. */
    fun placed(x: Int) { if (!mine && x != now) live = false }

    /** For the platform to go on by: how far to jump so that the view stands at [place]. 0: it stands there, or glides. */
    fun show(place: Int): Int {
        val t = place.coerceIn(0, most)
        if (t == goal) return 0
        if (!live && (!Motion.byKey || !seen || view.isInLayout)) return t - now
        to(t)
        return 0
    }

    /** Android's rule: where it has to stand for [r] to be seen. */
    fun reveal(r: Rect): Int {
        val child = view.getChildAt(0) ?: return goal
        val from = goal
        val fade = if (down) view.verticalFadingEdgeLength else view.horizontalFadingEdgeLength
        var a = if (down) r.top else r.left
        var b = if (down) r.bottom else r.right
        val whole = if (down) child.height else child.width
        // The key held: a card ahead of the run, so the chosen one stays in sight while the row comes after it.
        if (Fx.held && 2 * (b - a) < size) when (Fx.lastDir) {
            if (down) 2 else 1 -> b = minOf(whole, 2 * b - a)
            if (down) -2 else -1 -> a = maxOf(0, 2 * a - b)
        }
        val first = from + if (a > 0) fade else 0
        val last = from + size - if (b < whole) fade else 0
        return from + when {
            b > last && a > first -> minOf(if (b - a > size) a - first else b - last, (if (down) child.bottom else child.right) - last)
            a < first && b < last -> maxOf(if (b - a > size) b - last else a - first, -from)
            else -> 0
        }
    }

    /**
     * An arrow key on the view, [way]: the next one is chosen, or with none near it goes on by half its size.
     * Android's rule too, reckoned from where it is heading: at a row's start the key goes on to the page though the
     * row still glides, and the chosen card is never given up for being out of sight on the way. [on]: with none near it
     * may go on by itself; [reveal]: as the platform asks the view.
     */
    fun arrow(way: Int, on: Boolean = true, reveal: (Rect) -> Int): Boolean {
        Motion.key()
        val had = view.findFocus()?.takeIf { it !== view }
        val next = FocusFinder.getInstance().findNextFocus(view, had, way)
        val step = size / 2
        if (next != null && near(next, step)) {
            val jump = reveal(box)
            if (jump != 0) put(now + jump)
            next.requestFocus(way)
        } else {
            val ahead = way == View.FOCUS_DOWN || way == View.FOCUS_RIGHT
            val more = minOf(step, if (ahead) most - goal else goal)
            if (more <= 0 || !on) return false
            to(if (ahead) goal + more else goal - more)
        }
        // Read on past it: the page itself has the focus, not a button nobody sees.
        if (had != null && had.isFocused && !near(had, 0)) {
            val was = view.descendantFocusability
            view.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            view.requestFocus()
            view.descendantFocusability = was
        }
        return true
    }

    /** [v] is in sight, or no further off than [by], where the view is heading ([box]: where [v] is). */
    private fun near(v: View, by: Int): Boolean {
        v.getDrawingRect(box)
        view.offsetDescendantRectToMyCoords(v, box)
        val g = goal
        return (if (down) box.bottom else box.right) + by >= g && (if (down) box.top else box.left) - by <= g + size
    }
}

/** A row that glides to the chosen card ([Motion]). */
open class GlideRow(ctx: Context) : HorizontalScrollView(ctx) {
    private val glide = Glide(this, false)
    /** Where it stands, or is heading. */
    val goal: Int get() = glide.goal

    init {
        isSmoothScrollingEnabled = false
        // Its cards take the remote, never the row itself: one still empty was a place where nothing was seen chosen.
        isFocusable = false
    }

    fun glideTo(x: Int) = glide.to(x)
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = glide.show(glide.reveal(rect))
    override fun arrowScroll(direction: Int): Boolean = glide.arrow(direction, reveal = ::computeScrollDeltaToGetChildRectOnScreen)
    override fun scrollTo(x: Int, y: Int) { glide.placed(x); super.scrollTo(x, y) }

    // ---------- Its ends ----------

    private var soft = false
    private val cut = Rect()

    /**
     * What goes past an end fades out over the row's last [length] and is gone. A row draws outside itself (a card's glow,
     * its lift), so a poster that had faded out showed again beyond the end as a bright strip (TV photo, 22 Aralık; 25
     * Aralık: on the left too, as far as the screen's edge). With nothing further on a side nothing is taken away there.
     */
    fun soften(length: Int) {
        soft = true
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(length)
    }

    // The fade lies at the row's own edges, over the room it keeps at its ends.
    override fun isPaddingOffsetRequired() = soft
    override fun getLeftPaddingOffset() = -paddingLeft
    override fun getRightPaddingOffset() = paddingRight
    override fun getTopPaddingOffset() = -paddingTop
    override fun getBottomPaddingOffset() = paddingBottom

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        trim()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        trim()
        // On this frame: left to itself, a view that is scrolled while a frame is made is drawn so only on the next one.
        invalidate()
    }

    /** Cut where it fades, and only there. */
    private fun trim() {
        if (!soft) return
        val left = if (scrollX > 0) 0 else -OUTSIDE
        val more = (getChildAt(0)?.right ?: 0) - scrollX > width - paddingRight
        val right = if (more) width else width + OUTSIDE
        if (cut.left == left && cut.right == right && cut.bottom == height + OUTSIDE) return
        cut.set(left, -OUTSIDE, right, height + OUTSIDE)
        clipBounds = cut
    }

    private companion object {
        /** Room for what it draws beyond its sides, in pixels. */
        const val OUTSIDE = 4_000
    }
}

/** A page that glides to the chosen row ([Motion]). */
open class GlidePage(ctx: Context) : ScrollView(ctx) {
    private val glide = Glide(this, true)
    /** Where it stands, or is heading. */
    val goal: Int get() = glide.goal

    init { isSmoothScrollingEnabled = false }

    fun glideTo(y: Int) = glide.to(y)
    /** Where the page is to stand for [rect] to be seen. */
    protected open fun place(rect: Rect): Int = glide.reveal(rect)
    /** Past the last card there is more to read: the arrow goes on down the page. */
    protected open val reads: Boolean get() = true

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        // On this frame (GlideRow).
        invalidate()
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = glide.show(place(rect))
    override fun arrowScroll(direction: Int): Boolean = glide.arrow(direction, reads, ::computeScrollDeltaToGetChildRectOnScreen)
    override fun scrollTo(x: Int, y: Int) { glide.placed(y); super.scrollTo(x, y) }
}

/**
 * A page of cards one under the other, some of them high (the source page). While it holds [rows], its upper edge goes
 * through none of them: the page stands at the beginning of one, the nearest from where the chosen one is seen whole,
 * [gap] around it and the words over it with it. The list leaves room under its last row for that.
 */
internal class WholePage(ctx: Context, private val gap: Int) : GlidePage(ctx) {
    var rows = false
    override val reads get() = !rows

    override fun place(rect: Rect): Int {
        val list = getChildAt(0) as? ViewGroup
        if (!rows || list == null) return super.place(rect)
        val y = rect.centerY() - list.top
        val at = (0 until list.childCount).firstOrNull { i -> list.getChildAt(i).let { it.visibility != View.GONE && y in it.top..it.bottom } }
            ?: return super.place(rect)
        val from = maxOf(0, start(list, at) - gap)
        val to = list.getChildAt(at).bottom + gap
        val size = height - paddingTop - paddingBottom
        var best = -1
        for (i in 0..at) {
            if (list.getChildAt(i).visibility == View.GONE) continue
            val top = if (i == 0) 0 else maxOf(0, start(list, i) - gap)
            if (top <= from && to <= top + size && (best < 0 || Math.abs(top - goal) < Math.abs(best - goal))) best = top
        }
        return if (best < 0) super.place(rect) else best
    }

    /** Where the [i]th begins: with the words over it. */
    private fun start(list: ViewGroup, i: Int): Int {
        val over = if (i > 0) list.getChildAt(i - 1) else null
        return if (over is android.widget.TextView && !over.isFocusable && over.visibility != View.GONE) over.top else list.getChildAt(i).top
    }
}

/**
 * A page of parts of any height, each with its words over it (the film's page). It stands where the chosen one is seen,
 * and the words over the next part are not cut by the screen's foot: they are just under it, or whole, [gap] over it.
 */
internal class SectionPage(ctx: Context, private val gap: Int) : GlidePage(ctx) {
    override fun place(rect: Rect): Int = stand(rect, super.place(rect))

    /** Where it stands for [rect] when it was to stand at [y]. */
    fun stand(rect: Rect, y: Int): Int {
        val list = getChildAt(0) as? ViewGroup ?: return y
        // The page's beginning is laid out for itself.
        if (y <= 0) return y
        val foot = y + height
        val words = over(list, list.top, foot) ?: return y
        val whole = words.bottom + gap - height
        return when {
            rect.bottom <= words.top -> maxOf(0, words.top - height)
            whole <= rect.top -> minOf(whole, maxOf(0, list.bottom - height))
            else -> y
        }
    }

    private val words = Rect()

    /** Where the words over a part stand that [foot] goes through; [at]: where [box] begins. */
    private fun over(box: ViewGroup, at: Int, foot: Int): Rect? {
        for (i in 0 until box.childCount) {
            val v = box.getChildAt(i)
            if (v.visibility == View.GONE) continue
            val top = at + v.top
            val bottom = at + v.bottom
            if (top >= foot) return null
            if (v is android.widget.TextView && !v.isFocusable) {
                if (bottom + gap > foot) return words.apply { set(v.left, top, v.right, bottom) }
            } else if (bottom + gap > foot && v is android.widget.LinearLayout && v.orientation == android.widget.LinearLayout.VERTICAL) over(v, top, foot)?.let { return it }
        }
        return null
    }
}

/**
 * Satırlar bütün durur (25 Aralık): a page of rows. The chosen one stands whole at its top, [gap] under the edge and the
 * words over it with it, wherever in the row the remote is; none is left cut in half above it. The first row keeps the
 * page at its beginning. The list leaves room under its last row, so that it too comes up there; on a high page
 * ([pair]) it has the row above it whole over it instead, where both fit: a few cards alone left the screen empty.
 */
internal class RowPage(ctx: Context, private val gap: Int, private val pair: Boolean = false) : GlidePage(ctx) {
    override val reads get() = false

    init { isFocusable = false }

    override fun place(rect: Rect): Int = stand(rect).also { wanted = it }

    /** Where the chosen row was to stand; the page may still have been too short for it. */
    private var wanted = 0
    private var tall = 0

    /** Rows that come later make the page long enough, or one above grows: the chosen one goes back to its place. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val now = getChildAt(0)?.height ?: 0
        val other = now != tall && tall > 0
        tall = now
        if (other && (goal > 0 || wanted > goal)) post { if (isAttachedToWindow) settle() }
    }

    private fun stand(rect: Rect): Int {
        val list = getChildAt(0) as? ViewGroup ?: return super.place(rect)
        tops.clear()
        ends.clear()
        words = -1
        gather(list, 0)
        val y = rect.centerY() - list.top
        // In a row; what stands over the first or under the last one is only brought into sight.
        val i = tops.indices.firstOrNull { y in tops[it]..ends[it] } ?: return super.place(rect)
        val view = height - paddingTop - paddingBottom
        return when {
            // On a high page the row's words end at the screen's edge: room for the growing poster to move them down.
            i == 0 -> (ends[0] + (if (pair) gap / 2 else 0) - view).coerceIn(0, maxOf(0, tops[0] - gap))
            // (So does a low last row, a line of buttons, on every page.)
            i == tops.lastIndex && (pair || (ends[i] - tops[i]) * 4 < view) && ends[i] - (tops[i - 1] - gap) <= view -> tops[i - 1] - gap
            else -> tops[i] - gap
        }
    }

    /** The chosen row back in its place, after the rows above it have changed. */
    fun settle() {
        val v = findFocus()?.takeIf { it !== this } ?: return
        val r = Rect()
        v.getDrawingRect(r)
        offsetDescendantRectToMyCoords(v, r)
        glideTo(place(r))
    }

    // Where each row begins (the words over it) and ends in the list; [words]: where the ones over the next row begin.
    private val tops = ArrayList<Int>()
    private val ends = ArrayList<Int>()
    private var words = -1

    private fun gather(box: ViewGroup, at: Int) {
        for (i in 0 until box.childCount) {
            val v = box.getChildAt(i)
            if (v.visibility == View.GONE) continue
            val top = at + v.top
            when {
                Hall.row(v) -> {
                    tops += if (words >= 0) words else top
                    ends += at + v.bottom
                    words = -1
                }
                // Its name alone, or with a few words beside it (Ui.headed).
                v is android.widget.TextView || v is android.widget.LinearLayout && v.orientation == android.widget.LinearLayout.HORIZONTAL && !v.hasFocusable() && v.getChildAt(0) is android.widget.TextView ->
                    if (words < 0) words = top
                v is android.widget.LinearLayout && v.orientation == android.widget.LinearLayout.VERTICAL -> gather(v, top)
                else -> words = -1
            }
        }
    }
}
