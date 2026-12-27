package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import java.lang.ref.WeakReference

/**
 * Kararmadan geçiş (24 Aralık): a card's picture grows over the screen and turns into its film's scene on
 * the way, and the film's page opens on that very picture; its words and shades come in over it. Going back,
 * the page fades off the same picture, which goes into its card again. The screen is never dark in between
 * (before, it went black for a third of a second and the page came out of the black).
 */
internal object Passage {
    /** How close the scene stands, and how far aside ([Ui] units), as the film's page opens; from there it settles. */
    const val CLOSE = 1.06f
    const val ASIDE = 30

    /** The picture a film's page opens on: the film's scene ([sharp]), or a soft one until that is in. */
    class Carried(val film: String, val picture: Bitmap, val sharp: Boolean)

    private var carried: Carried? = null

    /** The film the open page has gone on to, along its row (◀ ▶ there). */
    private var movedTo: Pick? = null

    fun movedTo(p: Pick) { movedTo = p }

    /** What the page of [film] opens on, once. */
    fun take(film: String): Carried? = carried?.takeIf { it.film == film }.also { carried = null }

    /**
     * Opens [p]'s page. [from]: the card pressed, showing [picture]. Without one (a "Detaylar" button) the
     * film's scene comes over the page when it is in memory. Light mode, and a film with nothing to show yet:
     * the page at once.
     */
    fun open(a: Activity, p: Pick, from: View? = null, picture: Drawable? = null, row: List<Pick>? = null, full: Boolean = false) =
        grow(a, p, from, picture, { DetailActivity.open(a, p, row = row, full = full) }) { film, top, sharp ->
            carried = Carried(film.key, top, sharp)
            DetailActivity.open(a, p, row = row, full = full, over = true)
        }

    /**
     * OK held on [from], the card in which [p]'s trailer plays: it grows over the screen as for the film's page, and the
     * trailer goes on there with its sound, from [at] (its key and second). Back, the picture goes into the card again.
     */
    fun trailer(a: Activity, p: Pick, at: Pair<String, Int>, from: View) {
        // In the YouTube app instead: nothing of LeXia's to grow into.
        if (!Prefs(a).trailerInApp) return TrailerActivity.open(a, p, at)
        grow(a, p, from, DetailActivity.firstPicture(from), { TrailerActivity.open(a, Preload.better(p), at) }) { film, top, _ ->
            TrailerActivity.open(a, film, at, top)
        }
    }

    /** [from] grows over the screen, then [over] opens the page on the picture that fills it; [plain]: with nothing to grow. */
    private fun grow(a: Activity, p: Pick, from: View?, picture: Drawable?, plain: () -> Unit, over: (Pick, Bitmap, Boolean) -> Unit) {
        val root = a.findViewById<View>(android.R.id.content) as? FrameLayout
        val under = root?.let { of(it) }
        // Pressed again while it is on its way: one page.
        if (under != null && !under.back) return
        val film = Preload.better(p)
        val width = a.resources.displayMetrics.widthPixels
        val poster = if (from != null && from.width > 0) Img.bitmapOf(picture) else null
        val scene = if (film.backdrop.isEmpty()) null else Img.cached(Img.backdrop(film.backdrop, width), width)
        if (root == null || Fx.lite || (poster == null && scene == null)) {
            plain()
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            return
        }
        under?.let { root.removeView(it) }
        // A film opened from a film's page: that page's own place in its row is kept for the way back.
        val before = movedTo
        movedTo = null
        val way = Crossing(a, root, film, from.takeIf { poster != null }, poster)
        root.addView(way, FrameLayout.LayoutParams(-1, -1))
        way.go(scene, width) { top, sharp ->
            try {
                over(film, top, sharp)
                @Suppress("DEPRECATION") a.overridePendingTransition(0, 0)
                comeBack(a, root, way, before)
            } catch (e: Exception) {
                carried = null
                root.removeView(way)
            }
        }
    }

    private fun of(root: ViewGroup): Crossing? =
        (root.childCount - 1 downTo 0).firstNotNullOfOrNull { root.getChildAt(it) as? Crossing }

    /** The page is in front again: the picture goes into its card. While it is away, only its small pictures are kept. */
    private fun comeBack(a: Activity, root: FrameLayout, way: Crossing, before: Pick?) {
        a.application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity !== a) return
                carried = null
                a.application.unregisterActivityLifecycleCallbacks(this)
                val on = movedTo
                movedTo = before
                if (on != null && !way.isFor(on)) way.standOn(on)
                way.goBack { root.removeView(way) }
            }
            override fun onActivityStopped(activity: Activity) { if (activity === a) way.letGo() }
            override fun onActivityDestroyed(activity: Activity) {
                if (activity === a) a.application.unregisterActivityLifecycleCallbacks(this)
            }
            override fun onActivityCreated(activity: Activity, b: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, b: Bundle) {}
        })
    }
}

/** The picture on its way: one drawing over the page, nothing laid out again on any frame. */
internal class Crossing(
    private val a: Activity, private val root: View, private var film: Pick, private var card: View?, poster: Bitmap?
) : View(a) {
    /** One picture over the last one, coming in from [since] (ms on this view's own clock). */
    private class Layer(val picture: Bitmap, val scene: Boolean, val sharp: Boolean, val since: Long) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            // As the film page and the home screen show it.
            if (scene) colorFilter = Fx.grading
        }
    }

    private val ui = Ui(a)
    private val layers = ArrayList<Layer>(4)
    private val place = RectF()
    private val box = RectF()
    private val turn = Matrix()
    private var now = 0L
    /** 0 in its card … 1 over the whole screen. */
    private var grown = if (card == null) 1f else 0f
    private var clock: ValueAnimator? = null
    /** On the way back into the card (another press may open again). */
    var back = false
        private set
    /** Between the page and the card it came from: how much of the picture is still there. */
    private var left = 1f
    /** The scene, once the page holds it: only looked at again on the way back. */
    private var held: WeakReference<Bitmap>? = null
    private var width0 = 0

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        poster?.let { layers += Layer(it, scene = false, sharp = false, since = -FADE) }
        card?.let { at(it, it.scaleX) }
    }

    fun isFor(p: Pick) = film.key == p.key

    /** The page went on to [p] in the same row: the remote stands on its card, and the picture goes into that one. */
    fun standOn(p: Pick) {
        val next = DetailActivity.cardsAround(card).firstOrNull { it.first.key == p.key }?.second?.takeIf { it.isShown }
        film = p
        card = next
        held = null
        layers.clear()
        next?.let { v ->
            Img.bitmapOf(DetailActivity.firstPicture(v))?.let { layers += Layer(it, scene = false, sharp = false, since = -FADE) }
            v.requestFocus()
        }
    }

    /** One drawing: fading it needs no layer of its own. */
    override fun hasOverlappingRendering() = false

    /** [v]'s place on the screen, drawn [scale] of its size; false when it is not there to be seen. */
    private fun at(v: View, scale: Float): Boolean {
        val p = IntArray(2)
        val o = IntArray(2)
        v.getLocationInWindow(p)
        root.getLocationInWindow(o)
        val x = p[0] - o[0] + v.width * v.scaleX / 2f
        val y = p[1] - o[1] + v.height * v.scaleY / 2f
        val w = v.width * scale / 2f
        val h = v.height * scale / 2f
        place.set(x - w, y - h, x + w, y + h)
        return w > 0 && place.intersects(0f, 0f, root.width.toFloat(), root.height.toFloat())
    }

    /** Grows, and hands over ([arrived]) the picture that fills the screen at the end. */
    fun go(scene: Bitmap?, width: Int, arrived: (Bitmap, Boolean) -> Unit) {
        width0 = width
        if (scene != null) show(scene, sharp = true, at = if (card == null) 0L else SCENE_AT)
        else if (film.backdrop.isNotEmpty()) Img.ahead(a, film.backdrop, width, soft = { show(it, sharp = false) }, done = { show(it, sharp = true) })
        val melted = layers.firstOrNull()?.takeIf { !it.scene }?.let { melt(it.picture) }
        run(if (card == null) FADE else GROW) { t, over ->
            if (card != null) grown = GROWING.getInterpolation((t / GROW.toFloat()).coerceAtMost(1f))
            // No scene yet: the poster melts into its own colours meanwhile.
            if (t >= MELT_AT && melted != null && layers.none { it.scene }) show(melted, sharp = false)
            if (!over) return@run false
            // The last one in is whole before the page takes over.
            val top = layers.last()
            if (now - top.since < FADE) return@run false
            arrived(top.picture, top.sharp)
            true
        }
    }

    private fun show(b: Bitmap, sharp: Boolean, at: Long = now) {
        if (clock == null && now > 0L || back) return
        layers += Layer(b, scene = true, sharp = sharp, since = maxOf(at, now))
    }

    /** The poster's own part of the full screen, blurred until only its colours are left, and a little darker for the words. */
    private fun melt(poster: Bitmap): Bitmap? = try {
        val h = minOf(poster.height, poster.width * 9 / 16)
        val part = Bitmap.createBitmap(poster, 0, (poster.height - h) / 2, poster.width, h)
        Fx.blurred(part, scale = maxOf(1, part.width / 57), passes = 2)?.also { Canvas(it).drawColor(Color.argb(90, 0, 0, 0)) }
    } catch (e: Throwable) {
        null
    }

    /** Its page is off the screen: the big picture belongs to the film's page alone. */
    fun letGo() {
        layers.lastOrNull { it.sharp }?.let { held = WeakReference(it.picture) }
        layers.removeAll { it.sharp }
    }

    /** The way back, the page under it in front again. */
    fun goBack(done: () -> Unit) {
        val scene = held?.get() ?: Img.cached(Img.backdrop(film.backdrop, width0), width0)
        if (scene != null) {
            layers.removeAll { it.scene }
            layers += Layer(scene, scene = true, sharp = true, since = -FADE)
        }
        back = true
        val to = card
        fun place() = to != null && at(to, (to.getTag(R.id.lexia_lift_scale) as? Float) ?: to.scaleX)
        // Its row may still be on its way under the remote: it is followed there.
        val there = to != null && to.isAttachedToWindow && to.isShown && layers.isNotEmpty() && (place() || to.isFocused)
        now = 0L
        run(if (there) RETURN else FADE) { t, over ->
            val s = (t / (if (there) RETURN else FADE).toFloat()).coerceAtMost(1f)
            if (there) { place(); grown = 1f - GROWING.getInterpolation(s) }
            // The scene turns into the poster again; at the very end the card itself takes over.
            left = if (there) ((1f - s) / 0.2f).coerceAtMost(1f) else 1f - s
            if (over) done()
            over
        }
        invalidate()
    }

    /** Calls [frame] with the time gone and whether [ms] are over, until it says it is done. */
    private fun run(ms: Long, frame: (Long, Boolean) -> Boolean) {
        val c = ValueAnimator.ofFloat(0f, 1f)
        c.duration = LONGEST
        c.interpolator = LinearInterpolator()
        c.addUpdateListener {
            if (clock !== c) return@addUpdateListener
            now = (c.animatedFraction * LONGEST).toLong()
            invalidate()
            if (frame(now, now >= ms)) stop()
        }
        c.addListener(object : AnimatorListenerAdapter() {
            // A TV with its animations switched off comes here at once: straight to the end.
            override fun onAnimationEnd(animation: Animator) {
                if (clock !== c) return
                clock = null
                now = LONGEST + FADE
                frame(now, true)
            }
        })
        stop()
        clock = c
        c.start()
    }

    private fun stop() = clock.also { clock = null }?.cancel()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
    }

    /** How much of layer [i] is in. */
    private fun shown(i: Int): Float {
        val l = layers[i]
        // Back into the card: the scenes over the poster go one with the other, before the card is reached.
        if (back) return if (l.scene && layers[0].scene.not() && card != null) ((grown - 0.15f) / 0.5f).coerceIn(0f, 1f) else 1f
        return ((now - l.since) / FADE.toFloat()).coerceIn(0f, 1f)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val g = grown
        box.set(place.left * (1 - g), place.top * (1 - g), place.right + (w - place.right) * g, place.bottom + (h - place.bottom) * g)
        // The page under it steps back.
        if (g < 1f) c.drawColor(Color.argb((DIM * g * left).toInt(), 0, 0, 0))
        val r = ui.uf(D.CARD) * (1 - g)
        var first = layers.size - 1
        while (first > 0 && shown(first) < 1f) first--
        for (i in maxOf(first, 0) until layers.size) {
            val l = layers[i]
            val much = shown(i) * left
            if (much <= 0f) continue
            l.paint.alpha = (255 * much).toInt()
            l.paint.shader.setLocalMatrix(fill(l, g))
            if (r > 0.5f) c.drawRoundRect(box, r, r, l.paint) else c.drawRect(box, l.paint)
        }
    }

    /** [l]'s picture filling [box] as a centre crop; a scene comes a touch closer as it grows, where the film's page begins. */
    private fun fill(l: Layer, g: Float): Matrix {
        val bw = l.picture.width.toFloat()
        val bh = l.picture.height.toFloat()
        val near = if (l.scene && !back) 1f + (Passage.CLOSE - 1f) * g else 1f
        val s = maxOf(box.width() / bw, box.height() / bh) * near
        turn.setScale(s, s)
        turn.postTranslate(box.centerX() - bw * s / 2 + if (l.scene && !back) ui.uf(Passage.ASIDE) * g else 0f, box.centerY() - bh * s / 2)
        return turn
    }

    companion object {
        private const val GROW = 400L
        private const val RETURN = 440L
        private const val FADE = 220L
        /** The poster is still itself for a moment before the scene comes into it. */
        private const val SCENE_AT = 70L
        /** No scene by then: the poster melts. */
        private const val MELT_AT = 150L
        private const val LONGEST = 2_000L
        private const val DIM = 200f
        /** Off gently, then quick, then settling. */
        private val GROWING = PathInterpolator(0.3f, 0f, 0.1f, 1f)
    }
}
