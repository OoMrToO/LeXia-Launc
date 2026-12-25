package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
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
 * The new version's note in the home screen's top bar: Makinist ışığı ([UpdateLight]; kullanıcı, 25 Aralık,
 * from drawings: no arrow and no sign, "daha sinematik", "basit değil istediğim"). A projector's lens lights
 * up, its light opens the glass, the words come into focus in it and the great number turns from the version
 * here to the new one; then it stands still: nothing redraws the home screen while an update waits. Chosen,
 * it is the lit screen itself, and says what OK does. While it downloads the light goes along the glass.
 * No line round it (TV, 22 Aralık: it looked cheap).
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

    /** Its pictures are being drawn; it comes in when they are there. */
    private var drawing = false
    /** What the last one who asked for them wants done then. */
    private var whenLit: () -> Unit = {}

    val view: TextView = ui.text("", 22, C.TEXT, 700).apply {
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
        layoutParams = ui.ll(ui.wrap, ui.u(HIGH), right = 18)
        setOnFocusChangeListener { v, f ->
            // Never left half way in or half lit under the remote.
            coming?.end()
            plate.chosen = f
            v.invalidateOutline()
            setTextColor(if (f) C.INK else C.TEXT)
            ui.lift(v, f, 1.05f, 12)
            offered?.let { words(CAME, if (f) WHAT_OK_DOES else NEW) }
            flash?.cancel()
            if (f && !Fx.lite) flash = play(900) { x -> plate.flash = kotlin.math.sin(x * Math.PI).toFloat() }
        }
    }

    /** One unit of [UpdateLight]'s drawing, in pixels. */
    private val k get() = ui.uf(HIGH) / UpdateLight.TALL

    /** The room for the words and the number: the same in every state, so the bar does not move with them. */
    private fun room(version: Int) {
        plate.number(if (version > 0) version else 0)
        val quiet = TextPaint(view.paint).also { it.textSize *= Quiet.SMALL }
        val words = maxOf(listOf(CAME, COMING, FAILED).maxOf { view.paint.measureText(it) }, listOf(WHAT_OK_DOES, SOON, AGAIN).maxOf { quiet.measureText(it) })
        val after = if (plate.numberWide > 0f) plate.numberWide + (22 + 24) * k else 30 * k
        view.setPadding((UpdateLight.TEXT_AT * k).toInt(), 0, after.toInt(), 0)
        view.minWidth = view.paddingLeft + view.paddingRight + kotlin.math.ceil(words).toInt() + 1
    }

    /** The lens and its light, drawn once for this width; [then] at once when they are there already. */
    private fun lit(then: () -> Unit) {
        val wide = view.minWidth / k
        if (plate.art?.k == k && plate.artWide == wide) return then()
        whenLit = then
        if (drawing) return
        drawing = true
        val size = view.paint.textSize
        val bold = view.paint.typeface
        val h = UpdateLight.TALL
        val unit = k
        val words = listOf(Triple(CAME, size / unit, h * 0.46f), Triple(NEW, size * Quiet.SMALL / unit, h * 0.75f))
        fun came(art: UpdateLight?) {
            drawing = false
            plate.art = art
            plate.artWide = wide
            view.tag = LIT
            // The words may have grown while it was drawn: once more, for the width they have now.
            if (art != null && wide != view.minWidth / k) lit(whenLit) else whenLit()
        }
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val art = try { UpdateLight(unit, wide, words, bold, bold) } catch (_: Throwable) { null }
            view.post { came(art) }
        }.start()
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
        if (new && !Fx.lite) {
            view.alpha = 0f
            lit { if (offered != null && view.alpha == 0f) comeIn() }
        } else if (!new || Fx.lite) lit { }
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
        lit { }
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
        plate.art = null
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
        plate.focus = 0f
        view.setTextColor(C.TEXT and 0xFFFFFF)
        coming = AnimatorSet().apply {
            playTogether(
                part(260) { view.alpha = it },
                part(460, 0, OvershootInterpolator(1.8f)) { plate.size = 0.5f + 0.5f * it },
                // The lamp strikes: the streak shoots out and draws back to what it is at rest.
                part(1500, 120) { x -> plate.flash = if (x < 0.18f) x / 0.18f else (1f - (x - 0.18f) / 0.82f).let { it * it } },
                part(760, 380, DecelerateInterpolator(2.2f)) { plate.open = it },
                part(900, 820) { x ->
                    plate.focus = x
                    view.setTextColor((C.TEXT and 0xFFFFFF) or (((x - 0.45f) / 0.55f).coerceIn(0f, 1f).let { it * 255 }.toInt() shl 24))
                },
                part(760, 1180, DecelerateInterpolator(1.6f)) { plate.turned = it }
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    view.alpha = 1f
                    plate.size = 1f
                    plate.open = 1f
                    plate.flash = 0f
                    plate.focus = 1f
                    plate.turned = 1f
                    view.setTextColor(if (plate.chosen) C.INK else C.TEXT)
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

    /** The dark glass, the lens at its beginning, the light through it and the number at its end. */
    private inner class Plate : Drawable() {
        private inner class Kept(private var v: Float) {
            operator fun getValue(a: Any?, p: kotlin.reflect.KProperty<*>) = v
            operator fun setValue(a: Any?, p: kotlin.reflect.KProperty<*>, n: Float) {
                if (v == n) return
                v = n
                invalidateSelf()
            }
        }

        /** 0: only the lens; 1: the whole note. */
        var open by Kept(1f)
        /** The lens as it comes. */
        var size by Kept(1f)
        /** The streak and the lamp, over what they are at rest. */
        var flash by Kept(0f)
        /** How sharp the words are; the blurred ones are drawn here, the sharp ones are the view's own. */
        var focus by Kept(1f)
        /** 0: the version here; 1: the new one. */
        var turned by Kept(1f)
        /** How much has come: the light goes as far; -1: nothing is on its way. */
        private var part = -1f
        var filled: Float
            get() = part
            set(v) {
                if (part == v) return
                part = v
                fill()
                invalidateSelf()
            }

        var art: UpdateLight? = null
            set(v) {
                field = v
                light = v?.let { BitmapShader(it.beam, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                fill()
                invalidateSelf()
            }
        var artWide = 0f

        var chosen = false
            set(v) {
                field = v
                invalidateSelf()
            }

        private var light: Shader? = null
        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val screen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val box = RectF()
        private val now = RectF()

        // ---- the number
        private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.font(800); letterSpacing = -0.05f }
        private var new = ""
        private var old = ""
        var numberWide = 0f

        fun number(version: Int) {
            digits.textSize = 64 * k
            new = if (version > 0) version.toString() else ""
            old = Updater.current.takeIf { it in 1 until version }?.toString() ?: ""
            numberWide = digits.measureText(new)
            ink()
        }

        private fun ink() {
            val from = box.right - 24 * k - numberWide
            fun g(c: Int, a: Int, b: Int) = LinearGradient(from, box.top, box.right, box.bottom, (c and 0xFFFFFF) or (a shl 24), (c and 0xFFFFFF) or (b shl 24), Shader.TileMode.CLAMP)
            pale = g(UpdateLight.WARM, 88, 30)
            deep = g(Color.rgb(190, 130, 40), 72, 34)
        }
        private var pale: Shader? = null
        private var deep: Shader? = null

        override fun onBoundsChange(b: Rect) {
            box.set(b)
            glass.shader = LinearGradient(0f, box.top, 0f, box.bottom, Color.argb(236, 27, 25, 27), Color.argb(236, 8, 8, 10), Shader.TileMode.CLAMP)
            screen.shader = LinearGradient(box.left, 0f, box.right, 0f, intArrayOf(Color.rgb(255, 234, 196), Color.rgb(255, 250, 240), Color.WHITE), floatArrayOf(0f, 0.36f, 0.66f), Shader.TileMode.CLAMP)
            ink()
            fill()
        }

        /** The light with its soft front where the download stands. */
        private fun fill() {
            val l = light
            shine.shader = if (l == null || part < 0f || box.isEmpty) l else {
                val h = box.height()
                val end = box.left + h + (box.width() - h) * part
                ComposeShader(l, LinearGradient(end - h * 0.25f, 0f, end, 0f, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP), PorterDuff.Mode.DST_IN)
            }
        }

        override fun draw(c: Canvas) {
            val r = box.height() / 2f
            now.set(box)
            now.right = box.left + box.height() + (box.width() - box.height()) * open
            if (open > 0f) {
                c.drawRoundRect(now, r, r, if (chosen) screen else glass)
                if (!chosen && shine.shader != null) {
                    // At rest a quiet light; as it opens, and as far as the download has come, a strong one.
                    if (part >= 0f) {
                        shine.alpha = 255
                    } else shine.alpha = (205 + 50 * flash).toInt()
                    c.drawRoundRect(now, r, r, shine)
                }
                number(c)
                words(c)
            }
            val a = art ?: return
            val x = box.left + r
            val y = box.top + r
            fun place(b: android.graphics.Bitmap, left: Float, top: Float, alpha: Float) {
                picture.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                c.drawBitmap(b, left, top, picture)
            }
            c.save()
            c.scale(size, size, x, y)
            if (!chosen) place(a.bloom, x - a.bloom.width / 2f, y - a.bloom.height / 2f, 0.45f + 0.55f * flash)
            place(a.lens, x - a.lens.width / 2f, y - a.lens.height / 2f, 1f)
            c.restore()
            val streak = if (chosen) flash * 0.8f else 0.4f + 0.6f * flash
            if (streak > 0f) {
                // It draws in as it fades: shorter at rest.
                val s = 0.5f + 0.5f * flash
                c.save()
                c.scale(s, 1f, x, y)
                place(a.streak, x - a.streak.width * 0.25f, y - a.streak.height / 2f, streak)
                c.restore()
            }
        }

        private fun number(c: Canvas) {
            if (new.isEmpty()) return
            digits.shader = if (chosen) deep else pale
            val left = box.right - 24 * k - numberWide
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

        private fun words(c: Canvas) {
            val a = art ?: return
            if (focus <= 0f || focus >= 1f || chosen) return
            picture.alpha = (255 * if (focus < 0.4f) focus / 0.4f else 1f - (focus - 0.4f) / 0.6f).toInt()
            c.save()
            c.clipRect(now)
            c.drawBitmap(a.blurred, box.left, box.top, picture)
            c.restore()
        }

        /** A shadow only under the lit plate: through the glass it showed as a ring. */
        override fun getOutline(o: Outline) {
            if (chosen) o.setRoundRect(bounds, bounds.height() / 2f) else o.setEmpty()
        }

        override fun setAlpha(a: Int) = Unit
        override fun setColorFilter(f: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** The view's tag once its pictures are drawn. */
        const val LIT = "lit"
        /** As tall as this in the top bar. */
        private const val HIGH = 72
        private const val CAME = "Güncelleme geldi"
        private const val COMING = "Güncelleme iniyor"
        private const val FAILED = "Güncelleme durdu"
        private const val AGAIN = "OK'e bas, yeniden dene"
        private const val SOON = "LeXia yeniden açılacak"
        private const val WHAT_OK_DOES = "Kurmak için OK'e bas"
        private const val NEW = "Yeni sürüm hazır"
    }
}
