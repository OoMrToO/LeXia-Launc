package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView

/**
 * The new version's note in the home screen's top bar: dark glass without a rim (TV, 22 Aralık: the
 * line round it looked cheap), a green disc with a download arrow, two lines of words. It slides in
 * once with one light passing over it, then stands still: nothing redraws the home screen while an
 * update waits. While it downloads the disc becomes a ring that fills; chosen, it is white.
 */
class UpdateCapsule(private val ui: Ui) {
    private val mark = Mark()
    private val plate = Plate()
    private var coming: Animator? = null
    private var breath: Animator? = null

    /** Home was left while this installation breathed: it does not begin again when the same words come once more. */
    private var rested = false

    val view: TextView = ui.text("", 20, C.TEXT, 600).apply {
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        includeFontPadding = false
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxWidth = ui.u(560)
        visibility = View.GONE
        mark.setBounds(0, 0, ui.u(36), ui.u(36))
        setCompoundDrawables(mark, null, null, null)
        compoundDrawablePadding = ui.u(14)
        setPadding(ui.u(12), 0, ui.u(26), 0)
        background = plate
        layoutParams = ui.ll(ui.wrap, ui.u(60), right = 18)
        setOnFocusChangeListener { v, f ->
            // Never left half way in or half lit under the remote.
            coming?.end()
            plate.chosen = f
            v.invalidateOutline()
            setTextColor(if (f) C.INK else C.TEXT)
            ui.lift(v, f, 1.06f, 12)
        }
    }

    /** A new version waits to be started: a button. */
    fun waiting(version: Int) {
        still()
        rested = false
        view.isFocusable = true
        mark.ring = null
        words("Güncelleme geldi", numbered(version))
        if (view.visibility == View.VISIBLE) return
        view.visibility = View.VISIBLE
        if (!Fx.lite) comeIn()
    }

    /** What the running update says ([Updater.status]); a button only for "Tekrar dene". */
    fun progress(status: String, version: Int) {
        coming?.end()
        still()
        view.visibility = View.VISIBLE
        val installing = status.startsWith("Kuruluyor")
        if (!installing) rested = false
        val percent = Regex("%(\\d+)").find(status)?.groupValues?.get(1)?.toIntOrNull()
        if (status.startsWith("Tekrar")) {
            view.isFocusable = true
            mark.ring = null
            words("Güncelleme", "Tekrar dene")
            return
        }
        view.isFocusable = false
        when {
            // Downloaded, waiting for the home screen (it installs within seconds once home is in front).
            status == Updater.READY_TEXT -> {
                mark.ring = 1f
                words("Güncelleme hazır", "Birazdan kurulacak")
            }
            percent != null && percent < 100 -> {
                mark.ring = percent / 100f
                words("Güncelleme indiriliyor", listOf(numbered(version), "%$percent").filter { it.isNotEmpty() }.joinToString("  ·  "))
            }
            percent != null || installing -> {
                mark.ring = 1f
                words("Kuruluyor…", numbered(version))
                if (!Fx.lite && !rested) breath = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.65f).apply {
                    duration = 1100
                    repeatCount = ValueAnimator.INFINITE // loop-ok: only the seconds of installing
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            }
            else -> {
                mark.ring = 0f
                words("Güncelleme hazırlanıyor…", numbered(version))
            }
        }
    }

    fun hide() {
        coming?.end()
        still()
        rested = false
        view.visibility = View.GONE
    }

    /** The home screen is left: nothing moves behind another app. */
    fun rest() {
        coming?.end()
        if (breath != null) rested = true
        still()
    }

    private fun still() {
        breath?.cancel()
        breath = null
        if (coming?.isRunning != true) view.alpha = 1f
    }

    private fun numbered(version: Int) = if (version > 0) "Sürüm $version" else ""

    private fun words(title: String, under: String) {
        val s = SpannableStringBuilder(title)
        if (under.isNotEmpty()) {
            s.append('\n').append(under)
            s.setSpan(Quiet, title.length + 1, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (s.toString() != view.text.toString()) view.text = s
    }

    private fun comeIn() {
        val slide = ObjectAnimator.ofFloat(view, View.TRANSLATION_X, ui.uf(36), 0f)
        val show = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f)
        for (a in listOf(slide, show)) {
            a.duration = 460
            a.interpolator = DecelerateInterpolator(1.8f)
        }
        val light = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            startDelay = 380
            addUpdateListener { plate.light = it.animatedValue as Float }
        }
        coming = AnimatorSet().apply {
            playTogether(slide, show, light)
            start()
        }
    }

    /** The second line: smaller and paler, in whatever colour the words have (white or dark). */
    private object Quiet : MetricAffectingSpan() {
        override fun updateMeasureState(p: TextPaint) {
            p.textSize *= 0.78f
        }

        override fun updateDrawState(p: TextPaint) {
            updateMeasureState(p)
            p.color = (p.color and 0xFFFFFF) or (165 shl 24)
        }
    }

    /** The glass, lit a little from above, without a rim; white when chosen. */
    private class Plate : Drawable() {
        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()
        private val move = Matrix()

        var chosen = false
            set(v) {
                field = v
                invalidateSelf()
            }

        /** Where the passing light is: 0 before the left edge, 1 past the right one (not seen at either). */
        var light = 1f
            set(v) {
                field = v
                invalidateSelf()
            }

        override fun onBoundsChange(b: Rect) {
            box.set(b)
            glass.shader = LinearGradient(0f, box.top, 0f, box.bottom, Color.argb(196, 44, 48, 58), Color.argb(184, 16, 18, 24), Shader.TileMode.CLAMP)
            val h = box.height()
            shine.shader = LinearGradient(0f, 0f, h * 1.4f, h * 0.5f, intArrayOf(0x00FFFFFF, 0x4DFFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        }

        override fun draw(c: Canvas) {
            val r = box.height() / 2f
            c.drawRoundRect(box, r, r, if (chosen) white else glass)
            if (chosen || light <= 0f || light >= 1f) return
            val wide = box.height() * 2f
            move.setTranslate(box.left - wide + (box.width() + wide) * light, box.top)
            shine.shader?.setLocalMatrix(move)
            c.drawRoundRect(box, r, r, shine)
        }

        /** A shadow only under the solid white plate: through the glass it showed as a ring. */
        override fun getOutline(o: Outline) {
            if (chosen) o.setRoundRect(bounds, bounds.height() / 2f) else o.setEmpty()
        }

        override fun setAlpha(a: Int) = Unit
        override fun setColorFilter(f: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** The green disc with a download arrow, or ([ring] 0..1) the ring that fills. */
    private class Mark : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GREEN }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val round = RectF()

        var ring: Float? = null
            set(v) {
                if (field == v) return
                field = v
                invalidateSelf()
            }

        override fun draw(c: Canvas) {
            val s = bounds.width().toFloat()
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val part = ring
            if (part != null) {
                line.strokeWidth = s * 0.12f
                round.set(x - s * 0.4f, y - s * 0.4f, x + s * 0.4f, y + s * 0.4f)
                line.color = Color.argb(56, 255, 255, 255)
                c.drawOval(round, line)
                line.color = GREEN
                if (part > 0f) c.drawArc(round, -90f, 360f * part.coerceAtMost(1f), false, line)
                return
            }
            c.drawCircle(x, y, s / 2f, fill)
            line.color = Color.WHITE
            line.strokeWidth = s * 0.085f
            c.drawLine(x, y - s * 0.23f, x, y + s * 0.09f, line)
            c.drawLine(x - s * 0.14f, y - s * 0.04f, x, y + s * 0.1f, line)
            c.drawLine(x + s * 0.14f, y - s * 0.04f, x, y + s * 0.1f, line)
            c.drawLine(x - s * 0.17f, y + s * 0.24f, x + s * 0.17f, y + s * 0.24f, line)
        }

        override fun setAlpha(a: Int) = Unit
        override fun setColorFilter(f: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        val GREEN = Color.parseColor("#34C759")
    }
}
