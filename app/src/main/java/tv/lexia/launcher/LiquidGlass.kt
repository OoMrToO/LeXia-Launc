package tv.lexia.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * LeXia's plate for buttons, panels and windows (31 Aralık): one flat dark colour ([fill]) with a thin, even line of
 * light round it. (Until then it was a glossy glass with a sheen and a light gliding along its rim.) [fill] 0 draws only
 * the line, to lay over a panel that has its own colour.
 *
 * [radii]: the eight corner radii in pixels (as GradientDrawable's), or null for [radius] all round.
 */
class LiquidGlass(
    private val fill: Int,
    private val radius: Float,
    private val rim: Float,
    private val radii: FloatArray? = null,
    /** How strong the line is (1 for panels and windows, less for small buttons). */
    private val strength: Float = 1f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rim
        color = Color.argb(line(), 255, 255, 255)
    }
    private val path = Path()
    private val box = RectF()
    private var alphaAll = 255

    private fun line() = (30 * strength).toInt().coerceIn(18, 40)

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        box.set(bounds)
        box.inset(rim / 2f, rim / 2f)
        path.reset()
        if (radii != null) path.addRoundRect(box, radii, Path.Direction.CW)
        else path.addRoundRect(box, radius, radius, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        if (box.isEmpty) return
        if (Color.alpha(fill) > 0) canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, rimPaint)
    }

    override fun getAlpha() = alphaAll

    override fun setAlpha(alpha: Int) {
        alphaAll = alpha
        fillPaint.alpha = Color.alpha(fill) * alpha / 255
        rimPaint.alpha = line() * alpha / 255
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
