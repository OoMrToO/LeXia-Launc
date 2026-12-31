package tv.lexia.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView

/**
 * LeXia opens (31 Aralık): its mark lights up in the middle of the dark, the name comes out beside it, and the two go to
 * their place in the menu while the home screen comes up around them. About two seconds, without a sound.
 *
 * Only when LeXia itself starts, not at a way back home ([due]). The home screen is built and filled behind it: it
 * waits for nothing, and nothing waits for it, but for the film's picture, which the mark stands still for a moment
 * longer when it is late ([ready]). Any key ends it. A frame that takes long on a slow TV stretches it, nothing is skipped.
 */
internal class Opening(
    ctx: Context, private val ui: Ui,
    /** The mark in the menu, where this one lands. */
    private val brand: ViewGroup,
    /** The film's picture is there. */
    private val ready: () -> Boolean,
    /** The home screen's parts, each with its beat (seconds) and how far it comes up; asked at every frame, rows come late. */
    private val parts: () -> List<Part>,
    private val picture: View,
    private val done: () -> Unit
) : View(ctx) {
    class Part(val view: View, val at: Float, val rise: Float)

    private val mark: Bitmap? = (brand.getChildAt(0) as? ImageView)?.let(Img::bitmapOf)?.also { it.setHasMipMap(true) }
    private val word = Paint((brand.getChildAt(1) as TextView).paint).apply { color = C.TEXT }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val light = Paint()
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val round = Path()
    private val box = RectF()

    /** Where it is, in seconds of its own. */
    var at = 0f
        private set
    private var last = 0L
    private var began = 0L
    private var held = 0L
    private var over = false
    private val touched = HashSet<View>()
    private val restScale = picture.scaleX

    init {
        // It stands over the home screen until that comes up; the remote never lands on it.
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        shine.shader = LinearGradient(0f, 0f, 14f, 0f, intArrayOf(0, Color.argb(220, 255, 255, 255), 0), null, Shader.TileMode.CLAMP)
        light.shader = RadialGradient(0f, 0f, 1000f, intArrayOf(Color.argb(56, 210, 252, 88), Color.argb(20, 210, 252, 88), 0), floatArrayOf(0f, 0.28f, 0.62f), Shader.TileMode.CLAMP)
    }

    fun start() {
        brand.alpha = 0f
        set()
        postOnAnimation(step)
    }

    private val step = object : Runnable {
        override fun run() {
            if (over) return
            val now = SystemClock.uptimeMillis()
            if (last == 0L) began = now
            val passed = if (last == 0L) 0L else now - last
            last = now
            val then = at + minOf(passed, 34L) / 1000f
            // The mark stands in the middle until the film is there, but never for long.
            at = if (then > LEAVE && at <= LEAVE && !ready() && held < WAIT_MS) { held += passed; LEAVE } else then
            if (at >= END || now - began > MOST_MS) return finish()
            set()
            postOnAnimation(this)
        }
    }

    /** Whether the home screen can be used already: until then a key only ends the opening. */
    val covering: Boolean get() = !over && at < 1.2f

    /** Everything in its place now. */
    fun finish() {
        if (over) return
        over = true
        removeCallbacks(step)
        for (v in touched) { v.alpha = 1f; v.translationY = 0f }
        picture.alpha = 1f
        picture.scaleX = restScale
        picture.scaleY = restScale
        brand.alpha = 1f
        (parent as? ViewGroup)?.removeView(this)
        done()
    }

    private fun set() {
        val seen = out((at - 0.88f) / 0.8f)
        picture.alpha = seen
        picture.scaleX = restScale * (1.05f - 0.05f * seen)
        picture.scaleY = picture.scaleX
        for (p in parts()) {
            val k = out((at - p.at) / 0.5f)
            touched.add(p.view)
            p.view.alpha = k
            p.view.translationY = p.rise * (1 - k)
        }
        if (at >= LANDED && brand.alpha == 0f) brand.alpha = 1f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // The dark gives way as the picture comes.
        val dark = 1f - out((at - 0.88f) / 0.5f)
        if (dark > 0f) canvas.drawColor(C.BG and 0xFFFFFF or ((dark * 255).toInt() shl 24))
        val come = out((at - 0.04f) / 0.42f)
        val said = out((at - 0.26f) / 0.42f)
        val go = both((at - LEAVE) / 0.62f)

        val glow = come * (1 - both((at - 0.9f) / 0.6f))
        if (glow > 0f) {
            val s = ui.uf(1) * (0.35f + 0.35f * come + 0.5f * both((at - LEAVE) / 0.7f))
            canvas.save()
            canvas.translate(width / 2f, height * 0.4815f)
            canvas.scale(s, s)
            light.alpha = (glow * 255).toInt()
            canvas.drawCircle(0f, 0f, 1000f, light)
            canvas.restore()
        }
        if (at >= LANDED || brand.width == 0) return

        // The menu's own mark and name at its own sizes, then moved and grown as one.
        val place = Rect().also { r -> brand.getGlobalVisibleRect(r) }
        val offset = Rect().also { r -> getGlobalVisibleRect(r) }
        val tile = ui.uf(48)
        val w = brand.width.toFloat()
        val h = brand.height.toFloat()
        val left = place.left - offset.left.toFloat()
        val top = place.top - offset.top.toFloat()
        val scale = BIG * (0.72f + 0.28f * come) * (1 - go) + go
        val x = (width / 2f - (left + w / 2) + (w - tile) / 2 * BIG * (1 - said)) * (1 - go)
        val y = (height * 0.4815f - (top + h / 2)) * (1 - go)
        canvas.save()
        canvas.translate(left + w / 2 + x, top + h / 2 + y)
        canvas.scale(scale, scale)
        canvas.translate(-w / 2, -h / 2)
        box.set(0f, (h - tile) / 2, tile, (h + tile) / 2)
        image.alpha = (come * 255).toInt()
        mark?.let { canvas.drawBitmap(it, null, box, image) }
        val across = (at - 0.46f) / 0.34f
        if (across > 0f && across < 1f) {
            canvas.save()
            round.reset()
            round.addRoundRect(box, tile * 0.27f, tile * 0.27f, Path.Direction.CW)
            canvas.clipPath(round)
            canvas.translate(box.left + ui.uf(-24 + across * 92), box.top)
            canvas.scale(ui.uf(1), ui.uf(1))
            canvas.rotate(18f, 7f, 24f)
            canvas.drawRect(0f, -12f, 14f, 60f, shine)
            canvas.restore()
        }
        if (said > 0f) {
            word.alpha = (said * 255).toInt()
            val from = brand.getChildAt(1).left.toFloat()
            val long = word.measureText(NAME)
            canvas.save()
            canvas.translate(from - ui.uf(26) * (1 - said), 0f)
            canvas.clipRect(0f, -h, (long + ui.uf(6)) * said, h * 2)
            canvas.drawText(NAME, 0f, h / 2 - (word.ascent() + word.descent()) / 2, word)
            canvas.restore()
        }
        canvas.restore()
    }

    companion object {
        private const val NAME = "LeXia"
        private const val BIG = 2.7f
        /** The mark leaves the middle, is in the menu, all is still. */
        const val LEAVE = 0.82f
        const val LANDED = 1.44f
        const val END = 1.95f
        private const val WAIT_MS = 1_200L
        private const val MOST_MS = 5_000L

        /** LeXia has just started and not opened yet ([App]). */
        @Volatile var due = false

        private fun out(x: Float): Float { val r = 1 - x.coerceIn(0f, 1f); return 1 - r * r * r * r }
        private fun both(v: Float): Float {
            val x = v.coerceIn(0f, 1f)
            if (x < 0.5f) return 8 * x * x * x * x
            val r = 2 - 2 * x
            return 1 - r * r * r * r / 2
        }
    }
}
