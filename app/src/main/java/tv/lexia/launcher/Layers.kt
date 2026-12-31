package tv.lexia.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Full-screen pictures over each other, of which only what can be seen is painted (31 Aralık, "Çok kasıyor").
 *
 * Android paints every layer of a page on every frame, from the bottom up, whether another one stands whole in front of
 * it or not. Down in the home screen's rows that was the page's black, its night blue and the film of the day, all under
 * the poster's own picture: more than half of the TV's drawing went into what nobody could see, at every step of the remote.
 *
 * What stands in front is looked at before each frame: only a picture that is all there (not fading, not see-through,
 * over the whole of this one) hides what is under it. The views themselves are left as they are. [ground]: painted under
 * everything while nothing covers it (0: nothing is).
 */
internal class Layers(ctx: Context, private val ground: Int = 0) : FrameLayout(ctx) {
    /** The lowest child that is painted, and whether it covers all of this. */
    private var from = 0
    private var whole = false
    private val area = RectF()
    private val look = ViewTreeObserver.OnPreDrawListener { look(); true }

    init { setWillNotDraw(true) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(look)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(look)
        super.onDetachedFromWindow()
    }

    private fun look() {
        val top = (childCount - 1 downTo 0).firstOrNull { covers(getChildAt(it)) }
        if ((top ?: 0) == from && (top != null) == whole) return
        from = top ?: 0
        whole = top != null
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!whole && ground != 0) canvas.drawColor(ground)
        super.dispatchDraw(canvas)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
        if (from > 0 && indexOfChild(child) < from) false else super.drawChild(canvas, child, drawingTime)

    /** [v] stands in front of everything here: nothing of what is under it can be seen. */
    private fun covers(v: View): Boolean {
        if (v.visibility != View.VISIBLE || v.alpha < 1f || v.animation != null || v.clipBounds != null || width == 0) return false
        area.set(0f, 0f, v.width.toFloat(), v.height.toFloat())
        v.matrix.mapRect(area)
        area.offset(v.left.toFloat() - scrollX, v.top.toFloat() - scrollY)
        if (area.left > 0.5f || area.top > 0.5f || area.right < width - 0.5f || area.bottom < height - 0.5f) return false
        if (v.rotation != 0f || v.rotationX != 0f || v.rotationY != 0f) return false
        if (v.background?.let { it.opacity == PixelFormat.OPAQUE && it.alpha == 255 } == true) return true
        if (v is Layers) return v.solid()
        val d = (v as? ImageView)?.takeIf { it.scaleType == ImageView.ScaleType.CENTER_CROP && it.imageAlpha == 255 }?.drawable ?: return false
        return d.opacity == PixelFormat.OPAQUE && d.alpha == 255 && (d.intrinsicWidth != 0 && d.intrinsicHeight != 0)
    }

    /** Nothing under this one can be seen through it. */
    private fun solid(): Boolean = Color.alpha(ground) == 255 || (0 until childCount).any { covers(getChildAt(it)) }

    /** What is painted now, for the tests: the children's places, and the ground as -1. */
    internal fun painted(): List<Int> = (if (!whole && ground != 0) listOf(-1) else emptyList()) + (from until childCount)
}
