package tv.lexia.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Full-screen pictures over each other, of which only what can be seen is painted (31 Aralık, "Çok kasıyor").
 *
 * Android paints every layer of a page on every frame, from the bottom up, whether another one stands whole in front of
 * it or not. Down in the home screen's rows that was the page's black, its night blue and the film of the day, all under
 * the poster's own picture: half of what the TV painted at every step of the remote was what nobody could see.
 *
 * Only a picture that is all there (not fading, not see-through, over the whole of this one) hides what is under it; it
 * is looked at anew before each frame, and the views themselves are left as they are. [ground]: painted under everything
 * while nothing covers it (null: nothing is).
 */
internal class Layers(ctx: Context) : FrameLayout(ctx) {
    constructor(ctx: Context, ground: Int) : this(ctx) { this.ground = ColorDrawable(ground) }

    var ground: Drawable? = null
        set(d) {
            field = d
            invalidate()
        }

    /** The topmost child that covers all of this, as it was last painted; -1: none. */
    private var cover = -1
    private val area = RectF()
    private val before = ViewTreeObserver.OnPreDrawListener {
        // Something came to stand in front, or stepped back: this is painted anew, in this very frame.
        if (covering() != cover) invalidate()
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(before)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(before)
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        cover = covering()
        if (cover < 0) ground?.run {
            setBounds(0, 0, width, height)
            draw(canvas)
        }
        super.dispatchDraw(canvas)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
        if (cover > 0 && indexOfChild(child) < cover) false else super.drawChild(canvas, child, drawingTime)

    private fun covering(): Int {
        for (i in childCount - 1 downTo 0) if (covers(getChildAt(i))) return i
        return -1
    }

    /** [v] stands in front of everything under it: nothing of that can be seen. Asked before every frame: the cheap questions first. */
    private fun covers(v: View): Boolean {
        if (v.visibility != View.VISIBLE || v.alpha < 1f || v.width == 0 || width == 0 || height == 0) return false
        val ground = v.background
        val whole = if (ground != null && ground.opacity == PixelFormat.OPAQUE && ground.alpha == 255) true
        else if (v is Layers) v.ground?.opacity == PixelFormat.OPAQUE || v.covering() >= 0
        else v is ImageView && whole(v)
        return whole && v.animation == null && v.clipBounds == null && fills(v)
    }

    /** Its picture has no see-through place, and reaches all its edges. */
    private fun whole(v: ImageView): Boolean {
        val d = v.drawable ?: return false
        if (v.scaleType != ImageView.ScaleType.CENTER_CROP || v.imageAlpha != 255) return false
        // Two pictures giving way to each other, both see-through meanwhile ([Fx.fadeIn]).
        if ((d as? TransitionDrawable)?.isCrossFadeEnabled == true) return false
        if (v.paddingLeft != 0 || v.paddingTop != 0 || v.paddingRight != 0 || v.paddingBottom != 0) return false
        return d.opacity == PixelFormat.OPAQUE && d.alpha == 255 && d.intrinsicWidth != 0 && d.intrinsicHeight != 0
    }

    /** Where it is drawn (it may be moved, or a little larger than life) is over all of this. */
    private fun fills(v: View): Boolean {
        if (v.rotation != 0f || v.rotationX != 0f || v.rotationY != 0f) return false
        val m = v.matrix
        if (m.isIdentity) return v.left <= 0 && v.top <= 0 && v.right >= width && v.bottom >= height
        area.set(0f, 0f, v.width.toFloat(), v.height.toFloat())
        m.mapRect(area)
        area.offset(v.left.toFloat(), v.top.toFloat())
        return area.left <= 0f && area.top <= 0f && area.right >= width && area.bottom >= height
    }

    /** What is painted, bottom first: the children's places, -1 for the ground (tests). */
    internal fun painted(): List<Int> = covering().let { c -> (if (c < 0 && ground != null) listOf(-1) else emptyList()) + (maxOf(c, 0) until childCount) }
}
