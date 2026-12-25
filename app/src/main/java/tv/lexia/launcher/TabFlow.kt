package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator

/**
 * Akan sekmeler (24 Aralık): on another tab (Filmler → Diziler) its cards flow in from the side the remote went
 * to, the upper rows a touch before the lower ones, while the last tab's go on out the other way. Whole rows are
 * moved, nothing is laid out or drawn again for it; the ones going out are off the list at once (the remote never
 * reaches them) and only drawn a moment longer. Not in light mode.
 */
internal object TabFlow {
    /**
     * Fills [holder] for another tab with [fill]. [way]: 1 when that tab is to the right of the last one, -1 to the
     * left. The first [keep] children (a bar of tabs) stay as they are.
     */
    fun turn(holder: ViewGroup, way: Int, keep: Int = 0, fill: () -> Unit) {
        val last = holder.getTag(R.id.lexia_flow) as? Flow
        last?.stop()
        if (Fx.lite || way == 0 || !holder.isShown || holder.width == 0) {
            last?.end()
            fill()
            return
        }
        val flow = Flow(holder, way, keep)
        holder.setTag(R.id.lexia_flow, flow)
        flow.takeOut(last)
        fill()
        flow.start()
    }

    private class Flow(val holder: ViewGroup, val way: Int, val keep: Int) {
        /** A row on its way out: from [x] and [a], where an earlier flow had brought it. */
        private class Out(val v: View, val x: Float, val a: Float)

        private val far = Ui(holder.context).uf(FAR)
        private val out = ArrayList<Out>()
        private val coming = ArrayList<View>()
        private val at = IntArray(2)
        private var top = 0
        private var left = 0
        private var clock: ValueAnimator? = null
        private var came = 0f

        /** What the screen shows leaves the list but is drawn on; what an earlier flow ([last]) took out goes on with it. */
        fun takeOut(last: Flow?) {
            top = place()
            left = at[0]
            last?.out?.forEach { out += Out(it.v, it.v.translationX, it.v.alpha) }
            val seen = Rect()
            for (i in holder.childCount - 1 downTo keep) {
                val v = holder.getChildAt(i)
                if (v.visibility != View.VISIBLE || !v.getGlobalVisibleRect(seen)) continue
                out += Out(v, v.translationX, v.alpha)
                v.forceHasOverlappingRendering(false)
                holder.startViewTransition(v)
                holder.removeViewInLayout(v)
            }
            holder.requestLayout()
            holder.invalidate()
        }

        private fun place(): Int { holder.getLocationInWindow(at); return at[1] }

        private val look = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                take()
                return true
            }
        }

        /** The tab's rows as they come (some are read in the background): out of sight until their turn. */
        private fun take() {
            if (coming.isNotEmpty()) return
            for (i in keep until holder.childCount) holder.getChildAt(i).let { if (it.visibility == View.VISIBLE && it.height > 0) coming += it }
            if (coming.isEmpty()) return
            came = now()
            for (v in coming) {
                v.forceHasOverlappingRendering(false)
                v.alpha = 0f
                v.translationX = way * far
            }
        }

        private fun now() = (clock?.animatedFraction ?: 0f) * LONGEST

        fun start() {
            holder.viewTreeObserver.addOnPreDrawListener(look)
            clock = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = LONGEST
                interpolator = LinearInterpolator()
                addUpdateListener { frame(now()) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { if (clock === animation) this@Flow.end() }
                })
                start()
            }
        }

        private fun frame(t: Float) {
            // The list (or a row of cards) may have been scrolled back or moved down meanwhile: they stay where they were.
            val down = (top - place()).toFloat()
            val aside = (left - at[0]).toFloat()
            val gone = (t / OUT).coerceAtMost(1f)
            for (o in out) {
                o.v.translationX = aside + o.x + (-way * far - o.x) * LEAVING.getInterpolation(gone)
                o.v.translationY = down
                o.v.alpha = o.a * (1f - gone)
            }
            if (gone >= 1f) drop()
            if (coming.isEmpty()) return
            var still = false
            for (v in coming) {
                val s = ((t - came - LAG - WAVE * (v.top - v.parentScroll()) / holder.rootView.height.coerceAtLeast(1)) / IN).coerceIn(0f, 1f)
                v.translationX = way * far * (1f - ARRIVING.getInterpolation(s))
                v.alpha = (s * 2f).coerceAtMost(1f)
                if (s < 1f) still = true
            }
            if (!still && out.isEmpty()) end()
        }

        private fun View.parentScroll() = (holder.parent as? View)?.scrollY ?: 0

        private fun drop() {
            for (o in out) holder.endViewTransition(o.v)
            out.clear()
        }

        /** Stands still where it is: another flow goes on from there. */
        fun stop() {
            val c = clock
            clock = null
            c?.cancel()
            if (holder.viewTreeObserver.isAlive) holder.viewTreeObserver.removeOnPreDrawListener(look)
        }

        /** Everything in its place. */
        fun end() {
            stop()
            drop()
            for (v in coming) {
                v.translationX = 0f
                v.alpha = 1f
            }
            coming.clear()
            if (holder.getTag(R.id.lexia_flow) === this) holder.setTag(R.id.lexia_flow, null)
        }
    }

    /** How far the rows come from, in [Ui] units. */
    private const val FAR = 110
    private const val OUT = 170f
    private const val IN = 280f
    /** The new ones wait this long for the old ones to give way, and the lowest row on the screen this much more. */
    private const val LAG = 40f
    private const val WAVE = 70f
    /** Rows that have not come by then come without it. */
    private const val LONGEST = 1_500L
    private val LEAVING = PathInterpolator(0.3f, 0f, 1f, 1f)
    private val ARRIVING = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
}
