package tv.lexia.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.util.Locale

/**
 * A score as a thin ring that fills to it (7.8 of 10 → most of the way round), the number in the
 * middle and "IMDb" under it; the ring fills once when it appears (at once in light mode).
 */
class ScoreRing(ctx: Context, private val ui: Ui, private val score: Double, private val color: Int = Color.parseColor("#F5C518")) : View(ctx) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ui.uf(5)
        color = Color.argb(60, 255, 255, 255)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ui.uf(5)
        strokeCap = Paint.Cap.ROUND
        color = this@ScoreRing.color
    }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = ui.font(700)
        textSize = ui.uf(24)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@ScoreRing.color
        textAlign = Paint.Align.CENTER
        typeface = ui.font(700)
        textSize = ui.uf(11)
        letterSpacing = 0.1f
    }
    private val box = RectF()
    private var shown = if (Fx.lite) 1f else 0f
    private val text = String.format(Locale("tr", "TR"), "%.1f", score)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shown >= 1f) return
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            startDelay = 250
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
        }.start()
    }

    override fun onDraw(c: Canvas) {
        val pad = arc.strokeWidth
        box.set(pad, pad, width - pad, height - pad)
        c.drawArc(box, 0f, 360f, false, track)
        c.drawArc(box, -90f, (score / 10.0).coerceIn(0.0, 1.0).toFloat() * 360f * shown, false, arc)
        val cx = width / 2f
        c.drawText(text, cx, height / 2f + number.textSize * 0.2f, number)
        c.drawText("IMDb", cx, height / 2f + number.textSize * 0.2f + label.textSize * 1.5f, label)
    }
}
