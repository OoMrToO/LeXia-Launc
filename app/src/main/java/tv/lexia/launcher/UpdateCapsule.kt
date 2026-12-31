package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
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
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView

/**
 * The new version's note under the menu (31 Aralık, kullanıcı: "Güncelleme geldi görünümü de değişmeli"): dark glass with
 * LeXia's own mark on a lime disc at its beginning, the words, and the new version's number at its end. The disc pops
 * up, the glass opens out of it in its lime light, the words come and the number turns from the version here to the new
 * one; then it stands still: nothing redraws the home screen while an update waits. Chosen, it is lime itself and says
 * what OK does. While it downloads a ring goes round the disc. No line round it (TV, 22 Aralık: it looked cheap).
 */
class UpdateCapsule(private val ui: Ui) {
    private val plate = Plate()
    private var coming: Animator? = null
    private var breath: Animator? = null
    private var flash: Animator? = null

    /** Home was left while this installation breathed: it does not begin again when the same words come once more. */
    private var rested = false

    /** The version that waits for OK; null: it is on its way, or failed. */
    private var offered: Int? = null

    val view: TextView = ui.text("", 21, C.TEXT, 800).apply {
        letterSpacing = -0.02f
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        includeFontPadding = false
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxWidth = ui.u(760)
        visibility = View.GONE
        background = plate
        // Half seen (as it comes, and while it breathes) its light still goes past its edge, not cut to a square.
        if (android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(false)
        layoutParams = ui.ll(ui.wrap, ui.u(HIGH), right = 14)
        setOnFocusChangeListener { v, f ->
            // Never left half way in or half lit under the remote.
            coming?.end()
            plate.chosen = f
            v.invalidateOutline()
            setTextColor(if (f) C.ON_LIME else C.TEXT)
            ui.lift(v, f, 1.05f, 0)
            offered?.let { words(CAME, if (f) WHAT_OK_DOES else NEW) }
            flash?.cancel()
            if (f && !Fx.lite) flash = play(900) { x -> plate.flash = kotlin.math.sin(x * Math.PI).toFloat() }
        }
    }

    /** The room for the words and the number: the same in every state, so the bar does not move with them. */
    private fun room(version: Int) {
        plate.number(if (version > 0) version else 0)
        val quiet = TextPaint(view.paint).also { it.textSize *= Quiet.SMALL }
        val words = maxOf(listOf(CAME, COMING, FAILED).maxOf { view.paint.measureText(it) }, listOf(WHAT_OK_DOES, SOON, AGAIN).maxOf { quiet.measureText(it) })
        val after = if (plate.numberWide > 0f) plate.numberWide + ui.uf(26 + END) else ui.uf(END + 4)
        view.setPadding(ui.u(HIGH + 6), 0, after.toInt(), 0)
        view.minWidth = view.paddingLeft + view.paddingRight + kotlin.math.ceil(words).toInt() + 1
    }

    /** A new version waits to be started: a button. */
    fun waiting(version: Int) {
        still()
        rested = false
        view.isFocusable = true
        plate.filled = -1f
        offered = version
        room(version)
        words(CAME, if (view.isFocused) WHAT_OK_DOES else NEW)
        val new = view.visibility != View.VISIBLE
        view.visibility = View.VISIBLE
        if (new && !Fx.lite) comeIn()
    }

    /** What the running update says ([Updater.status]); a button only for "Tekrar dene". */
    fun progress(status: String, version: Int) {
        coming?.end()
        flash?.cancel()
        offered = null
        still()
        plate.filled = -1f
        room(version)
        view.visibility = View.VISIBLE
        val installing = status.startsWith("Kuruluyor")
        if (!installing) rested = false
        val percent = Regex("%(\\d+)").find(status)?.groupValues?.get(1)?.toIntOrNull()
        if (status.startsWith("Tekrar")) {
            view.isFocusable = true
            words(FAILED, AGAIN)
            return
        }
        view.isFocusable = false
        when {
            // Downloaded, waiting for the home screen (it installs within seconds once home is in front).
            status == Updater.READY_TEXT -> words("Güncelleme indi", "Birazdan kurulacak")
            percent != null && percent < 100 -> {
                plate.filled = percent / 100f
                words(COMING, "%$percent")
            }
            percent != null || installing -> {
                words("Kuruluyor", SOON)
                if (!Fx.lite && !rested) breath = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.65f).apply {
                    duration = 1100
                    repeatCount = ValueAnimator.INFINITE // loop-ok: only the seconds of installing
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            }
            else -> {
                plate.filled = 0f
                words(COMING, "Hazırlanıyor…")
            }
        }
    }

    fun hide() {
        coming?.end()
        flash?.cancel()
        offered = null
        still()
        rested = false
        view.visibility = View.GONE
    }

    /** The home screen is left: nothing moves behind another app. */
    fun rest() {
        coming?.end()
        flash?.cancel()
        if (breath != null) rested = true
        still()
    }

    private fun still() {
        breath?.cancel()
        breath = null
        if (coming?.isRunning != true) view.alpha = 1f
    }

    private fun words(title: String, under: String) {
        val s = SpannableStringBuilder(title)
        s.append('\n').append(under)
        s.setSpan(Quiet, title.length + 1, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (s.toString() != view.text.toString()) view.text = s
    }

    private fun part(ms: Long, wait: Long = 0L, way: TimeInterpolator = LinearInterpolator(), to: (Float) -> Unit) = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = ms
        startDelay = wait
        interpolator = way
        addUpdateListener { to(it.animatedValue as Float) }
    }

    /** [to] runs from 0 to 1, and is at rest (0) however it ends. */
    private fun play(ms: Long, to: (Float) -> Unit): Animator = part(ms) { to(it) }.apply {
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) = to(0f)
        })
        start()
    }

    private fun comeIn() {
        plate.open = 0f
        plate.turned = 0f
        view.alpha = 0f
        view.setTextColor(C.TEXT and 0xFFFFFF)
        coming = AnimatorSet().apply {
            playTogether(
                part(220) { view.alpha = it },
                part(520, 0, OvershootInterpolator(2f)) { plate.size = 0.4f + 0.6f * it },
                // Its light fills the glass as it opens, and draws back to what it is at rest.
                part(1500, 200) { x -> plate.flash = if (x < 0.25f) x / 0.25f else (1f - (x - 0.25f) / 0.75f).let { it * it } },
                part(720, 360, DecelerateInterpolator(2.2f)) { plate.open = it },
                part(420, 720) { x -> view.setTextColor((C.TEXT and 0xFFFFFF) or ((x * 255).toInt() shl 24)) },
                part(760, 980, DecelerateInterpolator(1.6f)) { plate.turned = it }
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    view.alpha = 1f
                    plate.size = 1f
                    plate.open = 1f
                    plate.flash = 0f
                    plate.turned = 1f
                    view.setTextColor(if (plate.chosen) C.ON_LIME else C.TEXT)
                }
            })
            start()
        }
    }

    /** The second line: smaller and paler, in whatever colour the words have (white or dark). */
    private object Quiet : MetricAffectingSpan() {
        override fun updateMeasureState(p: TextPaint) {
            p.textSize *= SMALL
        }

        override fun updateDrawState(p: TextPaint) {
            updateMeasureState(p)
            p.color = (p.color and 0xFFFFFF) or ((p.color ushr 24) * 178 / 255 shl 24)
        }

        const val SMALL = 0.76f
    }

    /** The dark glass, LeXia's mark at its beginning and the number at its end. */
    private inner class Plate : Drawable() {
        private inner class Kept(private var v: Float) {
            operator fun getValue(a: Any?, p: kotlin.reflect.KProperty<*>) = v
            operator fun setValue(a: Any?, p: kotlin.reflect.KProperty<*>, n: Float) {
                if (v == n) return
                v = n
                invalidateSelf()
            }
        }

        /** 0: only the disc; 1: the whole note. */
        var open by Kept(1f)
        /** The disc as it comes. */
        var size by Kept(1f)
        /** The lime light in the glass, over what it is at rest. */
        var flash by Kept(0f)
        /** 0: the version here; 1: the new one. */
        var turned by Kept(1f)
        /** How much has come: the ring goes as far; -1: nothing is on its way. */
        var filled by Kept(-1f)

        var chosen = false
            set(v) {
                field = v
                invalidateSelf()
            }

        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val light = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lime = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.LIME }
        private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ON_LIME; strokeJoin = Paint.Join.ROUND; style = Paint.Style.FILL_AND_STROKE }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val play = android.graphics.Path()
        private val box = RectF()
        private val now = RectF()
        private val round = RectF()

        // ---- the number
        private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.font(800); letterSpacing = -0.045f; color = C.LIME }
        private var new = ""
        private var old = ""
        var numberWide = 0f

        fun number(version: Int) {
            digits.textSize = ui.uf(30)
            new = if (version > 0) version.toString() else ""
            old = Updater.current.takeIf { it in 1 until version }?.toString() ?: ""
            numberWide = digits.measureText(new)
        }

        override fun onBoundsChange(b: Rect) {
            box.set(b)
            glass.shader = LinearGradient(0f, box.top, 0f, box.bottom, Color.argb(240, 30, 32, 29), Color.argb(240, 15, 16, 15), Shader.TileMode.CLAMP)
            fun g(a: Int) = (C.LIME and 0xFFFFFF) or (a shl 24)
            light.shader = LinearGradient(box.left, 0f, box.right, 0f, intArrayOf(g(110), g(34), g(0)), floatArrayOf(0f, 0.45f, 0.9f), Shader.TileMode.CLAMP)
        }

        override fun draw(c: Canvas) {
            val h = box.height()
            val r = h / 2f
            now.set(box)
            now.right = box.left + h + (box.width() - h) * open
            if (open > 0f) {
                c.drawRoundRect(now, r, r, if (chosen) lime else glass)
                if (!chosen) {
                    light.alpha = (120 + 135 * flash).toInt().coerceIn(0, 255)
                    c.drawRoundRect(now, r, r, light)
                }
                number(c)
            }
            val x = box.left + r
            val y = box.top + r
            c.save()
            c.scale(size, size, x, y)
            // While it downloads the disc is smaller, with the ring round it.
            val going = filled >= 0f
            val disc = r - ui.uf(if (going) 15 else 9)
            c.drawCircle(x, y, disc, if (chosen) dark else lime)
            // LeXia's play mark, a little right of the middle, where the eye sees its middle.
            val m = disc * 0.36f
            play.rewind()
            play.moveTo(x - m * 0.62f, y - m)
            play.lineTo(x + m * 1.08f, y)
            play.lineTo(x - m * 0.62f, y + m)
            play.close()
            val ink = if (chosen) lime else dark
            ink.strokeWidth = disc * 0.16f
            ink.strokeJoin = Paint.Join.ROUND
            ink.style = Paint.Style.FILL_AND_STROKE
            c.drawPath(play, ink)
            ink.style = Paint.Style.FILL
            if (going) {
                ring.strokeWidth = ui.uf(4)
                round.set(x, y, x, y)
                round.inset(-(r - ui.uf(8)), -(r - ui.uf(8)))
                ring.color = Color.argb(46, 255, 255, 255)
                c.drawOval(round, ring)
                ring.color = C.LIME
                if (filled > 0f) c.drawArc(round, -90f, 360f * filled, false, ring)
            }
            c.restore()
        }

        private fun number(c: Canvas) {
            if (new.isEmpty()) return
            digits.color = if (chosen) C.ON_LIME else C.LIME
            val left = box.right - ui.uf(END) - numberWide
            val base = box.centerY() + digits.textSize * 0.36f
            c.save()
            c.clipRect(now.left, now.top, now.right, now.bottom)
            if (old.isEmpty() || turned >= 1f) c.drawText(new, left, base, digits)
            else {
                // Only the figures that change turn, as on a counter.
                var x = left
                for ((i, n) in new.withIndex()) {
                    val o = old.getOrNull(i - (new.length - old.length))
                    val s = n.toString()
                    if (o == n) c.drawText(s, x, base, digits)
                    else {
                        val h = box.height()
                        c.drawText(s, x, base + h * (1f - turned), digits)
                        if (o != null) c.drawText(o.toString(), x, base - h * turned, digits)
                    }
                    x += digits.measureText(s)
                }
            }
            c.restore()
        }

        /** No shadow: through the glass it showed as a ring. */
        override fun getOutline(o: Outline) = o.setEmpty()

        override fun setAlpha(a: Int) = Unit
        override fun setColorFilter(f: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** As tall as this; so far from its end the number stands. */
        private const val HIGH = 66
        private const val END = 26
        private const val CAME = "Güncelleme geldi"
        private const val COMING = "Güncelleme iniyor"
        private const val FAILED = "Güncelleme durdu"
        private const val AGAIN = "OK'e bas, yeniden dene"
        private const val SOON = "LeXia yeniden açılacak"
        private const val WHAT_OK_DOES = "Kurmak için OK'e bas"
        private const val NEW = "Yeni sürüm hazır"
    }
}
