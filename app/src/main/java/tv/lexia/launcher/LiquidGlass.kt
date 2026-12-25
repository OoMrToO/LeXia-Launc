package tv.lexia.launcher

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.animation.DecelerateInterpolator

/**
 * LeXia's glass, after Apple TV's Liquid Glass: a translucent plate with a soft sheen at its top
 * and a thin rim of light that is bright on one side and fades round the edge. When the remote
 * moves, the light glides a little along the rim ([sweep]). [fill] 0 draws only the sheen and the
 * rim, to lay over a panel that has its own colour. Still on weak TVs (Fx.lite).
 *
 * [radii]: the eight corner radii in pixels (as GradientDrawable's), or null for [radius] all round.
 */
class LiquidGlass(
    private val fill: Int,
    private val radius: Float,
    private val rim: Float,
    private val radii: FloatArray? = null,
    /** How strong the light is (1 for panels and windows, less for small buttons). */
    private val strength: Float = 1f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rim
    }
    private val path = Path()
    private val box = RectF()
    private var alphaAll = 255

    /** Where the light is round the rim: 0..1 is a whole turn (it starts at the top left). */
    var light = 0.62f
        set(v) {
            field = v
            shade()
            invalidateSelf()
        }

    /**
     * The film's own light on the plate, falling in from its upper left as in the player's lists and the bell's
     * panel; 0: none. It is in the plate's paint, so it costs no more to draw.
     */
    var film = 0
        set(v) {
            if (field == v) return
            field = v
            plate()
            invalidateSelf()
        }

    private fun plate() {
        fillPaint.shader = if (film == 0 || Color.alpha(fill) == 0 || box.isEmpty) null else {
            val bright = (0.2126 * Color.red(film) + 0.7152 * Color.green(film) + 0.0722 * Color.blue(film)).toFloat() / 255f
            // A yellow film's light is far brighter than a blue one's: each as much as the eye takes the same.
            val much = (0.30f - 0.16f * bright).coerceIn(0.14f, 0.30f)
            fun lit(part: Float) = Fx.blend(fill, Color.argb(Color.alpha(fill), Color.red(film), Color.green(film), Color.blue(film)), much * part)
            RadialGradient(
                box.left + box.width() * 0.12f, box.top, maxOf(box.width(), box.height()) * 0.95f,
                intArrayOf(lit(1f), lit(0.42f), fill), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        fillPaint.alpha = if (fillPaint.shader == null) Color.alpha(fill) * alphaAll / 255 else alphaAll
    }

    private var glide: ValueAnimator? = null

    /** The light glides along the rim: forward ([dir] > 0) or back. */
    fun sweep(dir: Int = 1) {
        if (Fx.lite) return
        glide?.cancel()
        val from = light
        glide = ValueAnimator.ofFloat(from, from + 0.08f * (if (dir < 0) -1 else 1)).apply {
            duration = 700
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { light = it.animatedValue as Float }
            start()
        }
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        box.set(bounds)
        box.inset(rim / 2f, rim / 2f)
        path.reset()
        if (radii != null) path.addRoundRect(box, radii, Path.Direction.CW)
        else path.addRoundRect(box, radius, radius, Path.Direction.CW)
        rimShader = null
        plate()
        sheenPaint.shader = LinearGradient(
            0f, box.top, 0f, box.top + box.height() * 0.45f,
            Color.argb((34 * strength).toInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        shade()
    }

    /** The rim's gradient, made once per size; the light moves by turning it ([shade]), nothing new per frame. */
    private var rimShader: LinearGradient? = null
    private val turn = android.graphics.Matrix()

    /** The rim's light: bright where [light] points, dim on the far side, a faint second glint opposite. */
    private fun shade() {
        if (box.isEmpty) return
        val cx = box.centerX()
        val cy = box.centerY()
        val shader = rimShader ?: run {
            val r = Math.hypot(box.width().toDouble(), box.height().toDouble()).toFloat() / 2f
            fun white(alpha: Float) = Color.argb((alpha * strength).toInt().coerceIn(0, 255), 255, 255, 255)
            LinearGradient(
                cx - r, cy, cx + r, cy,
                intArrayOf(white(170f), white(40f), white(12f), white(70f)),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            ).also { rimShader = it; rimPaint.shader = it }
        }
        turn.setRotate(light * 360f, cx, cy)
        shader.setLocalMatrix(turn)
    }

    override fun draw(canvas: Canvas) {
        if (box.isEmpty) return
        if (Color.alpha(fill) > 0) canvas.drawPath(path, fillPaint)
        // The sheen fades out within the plate's top half, so it is drawn as the plate itself (no clip:
        // clipping to a rounded shape is slow on TV graphics).
        canvas.drawPath(path, sheenPaint)
        canvas.drawPath(path, rimPaint)
    }

    override fun getAlpha() = alphaAll

    override fun setAlpha(alpha: Int) {
        alphaAll = alpha
        fillPaint.alpha = if (fillPaint.shader == null) Color.alpha(fill) * alpha / 255 else alpha
        sheenPaint.alpha = alpha
        rimPaint.alpha = alpha
        shade()
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
