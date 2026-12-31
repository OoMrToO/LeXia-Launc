package tv.lexia.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextSwitcher
import android.widget.TextView
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

/** Apple TV style touches shared by the screens. */
object Fx {
    /**
     * Cinema colour for a film picture: TMDB's stills often come flat and grey; deeper blacks, a
     * touch more contrast and richer colour, as on a cinema screen. A colour filter the graphics
     * chip applies while drawing: no new picture, no work on the main thread.
     */
    fun grade(v: android.widget.ImageView) { v.colorFilter = grading }

    /** The look [grade] gives a film's picture. */
    val grading: android.graphics.ColorFilter by lazy {
        val sat = android.graphics.ColorMatrix().apply { setSaturation(1.12f) }
        val c = 1.07f
        val shift = (1f - c) * 128f - 5f
        val contrast = android.graphics.ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, shift,
            0f, c, 0f, 0f, shift,
            0f, 0f, c, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        ))
        sat.postConcat(contrast)
        android.graphics.ColorMatrixColorFilter(sat)
    }

    private val grainTile by lazy {
        val r = java.util.Random(7)
        val px = IntArray(160 * 160) { (127.5 + r.nextGaussian() * 2.7).toInt().let { g -> Color.rgb(g, g, g) } }
        Bitmap.createBitmap(px, 160, 160, Bitmap.Config.ARGB_8888)
    }

    /**
     * Film dokusu: a film print's grain, barely there, put into a full-screen picture once as it is read, off the main
     * thread (Net.bitmap); most in the middle tones, black stays black. It lay over the whole screen as a layer of its
     * own before (until 25 Aralık), painted again on every frame, and so only on the roomiest TVs. None where the TV is
     * short of memory or in light mode.
     */
    fun grain(b: Bitmap) {
        if (lite || Perf.tight || !b.isMutable || b.width < 1000) return
        val p = android.graphics.Paint()
        p.shader = android.graphics.BitmapShader(grainTile, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.OVERLAY)
        android.graphics.Canvas(b).drawPaint(p)
    }

    /**
     * The cinema screen's edge: the picture darkens softly toward the corners, as on the home
     * screen's film (one still drawing, nothing moves: no work for the TV). Lay it over the page's
     * picture, under its words.
     */
    fun vignette(ctx: android.content.Context): View = Shade(ctx, Shades.PLAIN)

    /** Poster rows fade softly at their ends instead of cutting a poster in half (tvOS). */
    fun softEdges(row: GlideRow, ui: Ui) {
        if (!lite) row.soften(ui.u(120))
    }

    /**
     * At a row's last poster, right does nothing: the row stretches a little and springs back,
     * so the end is felt (tvOS). Call from dispatchKeyEvent; it never takes the key.
     */
    fun edgeNudge(a: android.app.Activity, e: android.view.KeyEvent, ui: Ui) {
        if (e.action != android.view.KeyEvent.ACTION_DOWN || e.keyCode != android.view.KeyEvent.KEYCODE_DPAD_RIGHT || lite) return
        val f = a.window.decorView.findFocus() ?: return
        if (f.focusSearch(View.FOCUS_RIGHT) != null && !Press.endsRow(f, View.FOCUS_RIGHT)) return
        var p = f.parent as? View
        while (p != null && p !is android.widget.HorizontalScrollView) p = p.parent as? View
        val row = (p as? android.widget.HorizontalScrollView)?.getChildAt(0) ?: return
        // (Pressed again on its way out: that far, no further.)
        if (row.translationX > -ui.uf(9)) Motion.to(row, Motion.AWAY_X, 0f, Motion.SWING.push(-ui.uf(26)))
    }

    /**
     * A name too long for its card: while the card has the remote it slides slowly to show the
     * rest, after a short wait, its ends fading (tvOS); otherwise it ends in "…". Call with the
     * card's focus; a name that fits never moves.
     */
    /**
     * A name under a poster that is too long for one line gets a little smaller until it fits (down
     * to [minScale] of its size), then ends in "…": no sliding text cut on both sides (TV, 16 Aralık).
     * [width] is the line's width in pixels.
     */
    fun fitName(t: TextView, width: Int, minScale: Float = 0.78f) {
        t.setSingleLine(true)
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        val full = t.textSize
        val text = t.text?.toString().orEmpty()
        if (width <= 0 || text.isEmpty()) return
        val paint = android.graphics.Paint(t.paint)
        var size = full
        while (size > full * minScale) {
            paint.textSize = size
            if (paint.measureText(text) <= width) break
            size -= full * 0.04f
        }
        if (size != full) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, maxOf(size, full * minScale))
    }

    fun marquee(t: TextView, on: Boolean) {
        if (on && !lite) {
            if (t.ellipsize == android.text.TextUtils.TruncateAt.MARQUEE && t.isSelected) return
            t.setSingleLine(true)
            t.setHorizontallyScrolling(true)
            t.marqueeRepeatLimit = -1
            t.isHorizontalFadingEdgeEnabled = true
            t.ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            t.isSelected = true
        } else {
            if (t.ellipsize == android.text.TextUtils.TruncateAt.END && !t.isSelected) return
            t.isSelected = false
            t.ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    /**
     * Vibrancy (tvOS): a quiet line of text over a picture takes a little of the picture's colour
     * instead of plain grey, keeping [base]'s see-through. [tone] 0 (no colour found) brings back
     * [base]. The change glides; nothing on weak TVs.
     */
    fun vibrant(t: TextView, base: Int, tone: Int) {
        val target = if (tone == 0 || lite) base
            else (base and 0xFF000000.toInt()) or (blend(Color.WHITE, tone, 0.32f) and 0x00FFFFFF)
        val from = t.currentTextColor
        if (from == target) return
        (t.getTag(R.id.lexia_tone) as? android.animation.ValueAnimator)?.cancel()
        if (lite || !t.isAttachedToWindow) {
            t.setTextColor(target)
            return
        }
        val a = android.animation.ValueAnimator.ofArgb(from, target)
        a.duration = 500
        a.addUpdateListener { t.setTextColor(it.animatedValue as Int) }
        t.setTag(R.id.lexia_tone, a)
        a.start()
    }

    /**
     * A thin, slanted light crosses a film's logo once, only over its letters (as on a poster
     * catching the light). Nothing on weak TVs.
     */
    fun shine(img: android.widget.ImageView) {
        if (lite || img.visibility != android.view.View.VISIBLE || !img.isAttachedToWindow) return
        val base = img.drawable ?: return
        if (base is Shine) return
        val glow = Shine(base)
        img.setImageDrawable(glow)
        android.animation.ValueAnimator.ofFloat(-0.35f, 1.35f).apply {
            duration = 1100
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener {
                glow.at = it.animatedValue as Float
                glow.invalidateSelf()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (img.drawable === glow) img.setImageDrawable(base)
                }
            })
            start()
        }
    }

    /** The logo, with a band of light drawn only where the logo is ([at]: 0..1 across it). */
    private class Shine(private val base: android.graphics.drawable.Drawable) : android.graphics.drawable.Drawable() {
        var at = -1f
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
        }

        // One band of light, moved along: not a new one for every frame.
        private val place = android.graphics.Matrix()
        private var made = android.graphics.Rect()

        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds
            val layer = canvas.saveLayer(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), null)
            base.bounds = b
            base.draw(canvas)
            if (at > -0.3f && at < 1.3f) {
                val w = b.width().toFloat()
                val x = b.left + w * at
                val band = w * 0.22f
                if (paint.shader == null || made != b) {
                    made = android.graphics.Rect(b)
                    paint.shader = android.graphics.LinearGradient(
                        -band, b.top.toFloat(), band * 0.4f, b.bottom.toFloat(),
                        intArrayOf(Color.TRANSPARENT, Color.argb(210, 255, 255, 255), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.5f, 1f), android.graphics.Shader.TileMode.CLAMP
                    )
                }
                place.setTranslate(x, 0f)
                paint.shader.setLocalMatrix(place)
                canvas.drawRect(b, paint)
            }
            canvas.restoreToCount(layer)
        }

        override fun getIntrinsicWidth() = base.intrinsicWidth
        override fun getIntrinsicHeight() = base.intrinsicHeight
        override fun setAlpha(alpha: Int) = base.setAlpha(alpha)
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = base.setColorFilter(colorFilter)
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** Read and written from the main thread and from picture threads at once: always under its lock. */
    private val accents = java.util.WeakHashMap<Bitmap, Int>()

    /** [a] moved toward [b] by [t] (0..1), channel by channel. */
    fun blend(a: Int, b: Int, t: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.argb(m(Color.alpha(a), Color.alpha(b)), m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }

    /**
     * The film's own light: the colour its picture is most coloured by, as bright to the eye in every
     * hue ([FilmColor]). 0 for pictures with no colour to speak of. A picture that [Img] loads has it
     * worked out as it is read, away from the screen; here it is only looked up.
     */
    fun accent(b: Bitmap): Int {
        synchronized(accents) { accents[b] }?.let { return it }
        val c = try {
            val s = Bitmap.createScaledBitmap(b, FilmColor.WIDE, FilmColor.TALL, false)
            val px = IntArray(FilmColor.WIDE * FilmColor.TALL)
            s.getPixels(px, 0, FilmColor.WIDE, 0, 0, FilmColor.WIDE, FilmColor.TALL)
            if (s !== b) s.recycle()
            FilmColor.of(px)
        } catch (e: Exception) {
            0
        }
        synchronized(accents) { accents[b] = c }
        return c
    }

    /** The colour of [b] is worked out already. */
    internal fun accentKnown(b: Bitmap): Boolean = synchronized(accents) { accents.containsKey(b) }

    /** Direction of the last D-pad move: -1 left, 1 right, -2 up, 2 down, 0 none. */
    @Volatile var lastDir = 0

    /**
     * Depth (Apple TV): the picture behind slides a little against the remote's move ([dir] as
     * [lastDir]), then settles back on its own. Each picture is drawn a touch larger, so no edge
     * shows. Its own animators: a cross-fade or slow zoom running on the picture is left alone.
     */
    fun drift(dir: Int, vararg backs: View) {
        if (lite || dir == 0) return
        for (b in backs) {
            val w = b.width.toFloat()
            if (w <= 0f) continue
            if (b.getTag(R.id.lexia_drift) == null) {
                // Room for the slide: 2 % larger, unless it is already (a slow zoom).
                if (b.scaleX < 1.02f) { b.scaleX = 1.02f; b.scaleY = 1.02f }
            }
            (b.getTag(R.id.lexia_drift) as? android.animation.Animator)?.cancel()
            val step = w * DRIFT_STEP
            val max = w * DRIFT_MAX
            val tx = (b.translationX + when (dir) { 1 -> -step; -1 -> step; else -> 0f }).coerceIn(-max, max)
            val ty = (b.translationY + when (dir) { 2 -> -step * 0.6f; -2 -> step * 0.6f; else -> 0f }).coerceIn(-max, max)
            val out = android.animation.ObjectAnimator.ofPropertyValuesHolder(
                b,
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, tx),
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, ty)
            ).setDuration(700)
            out.interpolator = DecelerateInterpolator(2f)
            val home = android.animation.ObjectAnimator.ofPropertyValuesHolder(
                b,
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, 0f),
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f)
            ).setDuration(2600)
            home.startDelay = 1800
            home.interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            val both = android.animation.AnimatorSet()
            both.playSequentially(out, home)
            b.setTag(R.id.lexia_drift, both)
            both.start()
        }
    }

    private const val DRIFT_STEP = 0.004f
    private const val DRIFT_MAX = 0.009f

    /** A direction key is being held: cards pass without growing, tilting or shining (Press.held). */
    @Volatile var held = false

    /** Blurred copy of the home screen, used behind panels and the settings screen. */
    @Volatile var backdrop: Bitmap? = null

    /** Light mode: skip the heavier touches (tilt, light sweep, blur) on slower TVs. */
    @Volatile var lite = false

    /**
     * [lite] only because the page on screen was measured slow ([Smooth]), not the owner's choice nor a page that
     * closed LeXia: what stops by itself when it runs badly ([OpenPoster]) stays on (26 Aralık).
     */
    @Volatile var slowOnly = false

    /** Last weather shown on the home screen, for previews elsewhere. */
    @Volatile var weatherTemp = ""
    @Volatile var weatherIcon = 0

    /**
     * Adds a light sweep and a thin bright edge to a card. Returns the focus handler to call
     * from the card's focus listener; it also tilts the card toward the move, then settles it.
     */
    fun decorate(ui: Ui, card: FrameLayout, radius: Int): (Boolean) -> Unit {
        val shine = View(card.context)
        shine.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255))
        )
        shine.alpha = 0f
        card.addView(shine, FrameLayout.LayoutParams(ui.u(120), FrameLayout.LayoutParams.MATCH_PARENT))
        val edge = View(card.context)
        // A white ring with a dark line inside it: the picture stands a little off the ring, inside the card's own edge
        // (the card is cut at its corners; a ring outside it would be too).
        val ring = GradientDrawable()
        ring.setColor(Color.TRANSPARENT)
        ring.cornerRadius = ui.uf(radius)
        ring.setStroke(maxOf(2, ui.u(4)), Color.WHITE)
        val gap = GradientDrawable()
        gap.setColor(Color.TRANSPARENT)
        gap.cornerRadius = ui.uf(maxOf(0, radius - 3))
        gap.setStroke(maxOf(1, ui.u(4)), C.BG)
        edge.background = android.graphics.drawable.LayerDrawable(arrayOf(gap, ring)).apply { ui.u(3).let { setLayerInset(0, it, it, it, it) } }
        edge.alpha = 0f
        card.addView(edge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        card.cameraDistance = 12000 * card.resources.displayMetrics.density
        // Android leaves its shadow out from under a view that lets nothing through, and misjudges where that is while the
        // view leans: a black wedge stood in the light under the card (25 Aralık). A hair less than opaque: it is drawn whole.
        val shape = card.outlineProvider
        card.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                shape.getOutline(view, outline)
                if (outline.alpha > 0.99f) outline.alpha = 0.99f
            }
        }
        // The card's own colour: its glow (its shadow) takes it while focused.
        val colour = {
            val c = poster(card) { Img.bitmapOf(it) }?.let { accent(it) } ?: 0
            if (c != 0 && !lite && android.os.Build.VERSION.SDK_INT >= 28) {
                card.outlineSpotShadowColor = c
                card.outlineAmbientShadowColor = c
            }
        }
        card.setTag(R.id.lexia_colour, colour)

        return fx@{ focused ->
            if (held) {
                // Passing by with the key held: only the white edge, at once.
                Motion.set(edge, Motion.SHOW, if (focused) 1f else 0f)
                shine.animate().cancel()
                Motion.set(shine, Motion.SHOW, 0f)
                level(card)
                return@fx
            }
            Motion.to(edge, Motion.SHOW, if (focused) 1f else 0f)
            if (focused) colour()
            shine.animate().cancel()
            if (focused && !lite) {
                // It leans in from the side we came from and swings back.
                val swing = Motion.SWING
                val lean = when (lastDir) { -1 -> 7f; 1 -> -7f; -2 -> -6f; 2 -> 6f; else -> 0f }
                val across = lastDir == 1 || lastDir == -1
                Motion.to(card, Motion.LEAN_Y, 0f, if (across) swing.push(lean) else 0f)
                Motion.to(card, Motion.LEAN_X, 0f, if (across) 0f else swing.push(lean))
                // Layers (tvOS parallax): the picture sits a little deeper than the card's frame and its badges, so
                // it lags behind them as the card leans, never so far that the card is bare at its edge.
                poster(card) { it }?.let { pic ->
                    Motion.to(pic, Motion.GROW, 1.045f, if (lastDir != 0) 0.9f else 0f)
                    val far = minOf(ui.uf(10), (if (across) card.width else card.height) * 0.015f) * if (lastDir > 0) -1f else 1f
                    if (lastDir != 0) Motion.to(pic, if (across) Motion.AWAY_X else Motion.AWAY_Y, 0f, swing.push(far))
                }
                val w = card.width.toFloat().coerceAtLeast(1f)
                shine.translationX = if (lastDir == -1) w else -ui.uf(120)
                Motion.set(shine, Motion.SHOW, 1f)
                shine.animate().translationX(if (lastDir == -1) -ui.uf(120) else w).setDuration(750)
                    .setInterpolator(DecelerateInterpolator(1.4f))
                    .withEndAction { Motion.set(shine, Motion.SHOW, 0f) }.start()
            } else {
                Motion.to(shine, Motion.SHOW, 0f)
                level(card)
            }
        }
    }

    /** [into] shows its picture now: the card it is on, chosen before it came, takes its colour. */
    fun came(into: View) {
        val card = into.parent as? View ?: return
        if (card.isFocused && !held) (card.getTag(R.id.lexia_colour) as? Function0<*>)?.invoke()
    }

    /** The colour of [card]: its own, or its picture's; 0 for a card without one; null while the picture is still on its way, or not known yet as the key is held. */
    fun colourOf(card: FrameLayout): Int? {
        (card.getTag(R.id.lexia_colour) as? Int)?.let { return it }
        val v = poster(card) { it } ?: return 0
        val b = Img.bitmapOf(v) ?: return if (v.drawable == null || v.drawable is Shimmer) null else 0
        return if (held && !accentKnown(b)) null else accent(b)
    }

    /** The card straight again, its picture as deep as its frame: on their springs, from wherever they are. */
    private fun level(card: FrameLayout) {
        Motion.to(card, Motion.LEAN_X, 0f)
        Motion.to(card, Motion.LEAN_Y, 0f)
        val pic = poster(card) { it } ?: return
        Motion.to(pic, Motion.GROW, 1f)
        Motion.to(pic, Motion.AWAY_X, 0f, pull = Motion.QUICK)
        Motion.to(pic, Motion.AWAY_Y, 0f, pull = Motion.QUICK)
    }

    /** What [get] has of a card's first picture that has it. */
    private inline fun <T : Any> poster(card: FrameLayout, get: (android.widget.ImageView) -> T?): T? {
        for (i in 0 until card.childCount) (card.getChildAt(i) as? android.widget.ImageView)?.let(get)?.let { return it }
        return null
    }

    /**
     * Average lightness (0..1) of the part of [b] between fractions [l]..[r] across and [t]..[btm] down;
     * [share]: of only so much of it, the lightest.
     */
    fun brightness(b: Bitmap, l: Float, t: Float, r: Float, btm: Float, share: Float = 1f): Float = try {
        val s = Bitmap.createScaledBitmap(b, 40, 24, true)
        val each = ArrayList<Double>()
        for (x in (l * 40).toInt() until (r * 40).toInt()) for (y in (t * 24).toInt() until (btm * 24).toInt()) {
            val p = s.getPixel(x, y)
            each.add((0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) / 255.0)
        }
        if (s !== b) s.recycle()
        val n = Math.round(each.size * share)
        if (n == 0) 0f else (if (n < each.size) each.apply { sortDescending() }.subList(0, n) else each).average().toFloat()
    } catch (e: Throwable) {
        0f
    }

    /**
     * A single thin band of light passes over [v] (a film's logo or title), only where it is drawn:
     * the band is painted on top with SRC_ATOP inside the view's own layer, so empty space stays empty.
     * A filled button gives its corner [radius] in pixels instead: the band keeps to that shape and needs
     * no layer (Ui.lift takes the layer away when the button has grown, and the light ran over its corners).
     * A name in letters is drawn over once more in the band's light, without its soft shadow: that was lit too, and cut
     * off straight at the name's edge (25 Aralık). No layer either.
     */
    fun shine(v: View, radius: Float = -1f) {
        if (lite || v.width == 0 || v.visibility != View.VISIBLE) return
        val w = v.width.toFloat()
        val name = (v as? android.widget.TextView)?.takeIf { radius < 0f && it.layout != null }
        val layer = radius < 0f && name == null
        val band = object : android.graphics.drawable.Drawable() {
            var x = -w
            private val shape = android.graphics.RectF(0f, 0f, w, v.height.toFloat())
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if (layer) xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
            }
            // One gradient, made once and moved (as Shimmer): not a new one on every frame.
            private val move = android.graphics.Matrix()
            override fun draw(canvas: Canvas) {
                val shader = paint.shader ?: android.graphics.LinearGradient(
                    0f, 0f, w * 0.22f, bounds.height().toFloat() * 0.35f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(200, 255, 248, 232), Color.TRANSPARENT), null,
                    android.graphics.Shader.TileMode.CLAMP
                ).also { paint.shader = it }
                move.setTranslate(x, 0f)
                shader.setLocalMatrix(move)
                if (name != null) letters(canvas, name, shader)
                else if (layer) canvas.drawRect(bounds, paint)
                else canvas.drawRoundRect(shape, radius, radius, paint)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        band.setBounds(0, 0, v.width, v.height)
        if (layer) v.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        v.overlay.add(band)
        val a = android.animation.ValueAnimator.ofFloat(-w * 0.3f, w * 1.1f)
        a.duration = 1100
        a.startDelay = 350
        a.interpolator = DecelerateInterpolator(1.2f)
        a.addUpdateListener {
            band.x = it.animatedValue as Float
            band.invalidateSelf()
            v.invalidate()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                v.overlay.remove(band)
                if (layer) v.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        })
        a.start()
    }

    /** [t]'s letters where they stand, in [light] alone. */
    private fun letters(canvas: Canvas, t: android.widget.TextView, light: android.graphics.Shader) {
        val words = t.layout ?: return
        val p = words.paint
        val own = p.shader
        val colour = p.color
        p.clearShadowLayer()
        p.shader = light
        p.color = Color.WHITE
        val at = canvas.save()
        canvas.translate(t.totalPaddingLeft.toFloat(), t.totalPaddingTop.toFloat())
        words.draw(canvas)
        canvas.restoreToCount(at)
        p.shader = own
        p.color = colour
        p.setShadowLayer(t.shadowRadius, t.shadowDx, t.shadowDy, t.shadowColor)
    }

    /** A small picture melted into soft colour, shown while the sharp one loads. */
    fun soften(b: Bitmap): Bitmap? = try {
        val w = (b.width / 4).coerceAtLeast(8)
        val h = (b.height / 4).coerceAtLeast(5)
        val s = Bitmap.createScaledBitmap(b, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        repeat(2) { boxBlur(s, 2) }
        s
    } catch (e: Throwable) {
        null
    }

    /**
     * Placeholder for a picture still on its way: the card's dark colour with a soft band of light
     * passing over it now and then, instead of an empty grey box. Still in light mode.
     */
    /**
     * A placeholder with a slow light passing over it while a picture loads. Kept light: one gradient
     * made once and moved, about 30 frames a second, and it settles after 6 s (a picture that never
     * comes must not keep the screen redrawing).
     */
    class Shimmer(private val base: Int, private val radius: Float, private val lasting: Boolean = false) : android.graphics.drawable.Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base }
        private val band = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = android.graphics.RectF()
        private val start = android.os.SystemClock.uptimeMillis()
        private val move = android.graphics.Matrix()
        private var madeFor = 0
        private val seen = android.graphics.Rect()
        /**
         * The light moves only on cards in sight: a card off screen (further along a row, or in a
         * row below) asked the whole screen to be drawn again 30 times a second for its first six
         * seconds, a hundred cards at once at start (kasma). Off screen it only looks again now and
         * then, and moves again as soon as it comes into sight.
         */
        private val tick: Runnable = Runnable { step() }

        private fun step() {
            if (onScreen()) invalidateSelf()
            else if (!lite && isVisible && (lasting || android.os.SystemClock.uptimeMillis() - start <= 6000L))
                scheduleSelf(tick, android.os.SystemClock.uptimeMillis() + 150)
        }

        private fun onScreen(): Boolean {
            val v = callback as? View ?: return true
            return v.isAttachedToWindow && v.isShown && v.getGlobalVisibleRect(seen)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            rect.set(b)
            canvas.drawRoundRect(rect, radius, radius, paint)
            val age = android.os.SystemClock.uptimeMillis() - start
            if (lite || age > 6000L && !lasting || !isVisible) return
            // [lasting]: the light goes on as long as the wait does, but rests between its passes.
            val rest = age % 3200L
            if (age > 6000L && rest >= 1600L) {
                scheduleSelf(tick, android.os.SystemClock.uptimeMillis() + 3200L - rest)
                return
            }
            val w = b.width().toFloat()
            if (madeFor != b.width() || band.shader == null) {
                madeFor = b.width()
                band.shader = android.graphics.LinearGradient(
                    0f, 0f, w * 0.8f, b.height().toFloat(),
                    intArrayOf(Color.TRANSPARENT, Color.argb(26, 255, 255, 255), Color.TRANSPARENT),
                    null, android.graphics.Shader.TileMode.CLAMP
                )
            }
            // One pass every 1.6 s, from left to right, slanted.
            val t = (age % 1600L) / 1600f
            move.setTranslate(b.left - w + t * w * 3f, b.top.toFloat())
            band.shader.setLocalMatrix(move)
            canvas.drawRoundRect(rect, radius, radius, band)
            scheduleSelf(tick, android.os.SystemClock.uptimeMillis() + 33)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** Puts [bmp] on [into] with a short cross-fade from what was there (a shimmer, a soft picture). */
    fun fadeIn(into: android.widget.ImageView, bmp: Bitmap, ms: Int = 320) {
        val old = into.drawable
        if (old == null || lite) {
            into.setImageBitmap(bmp)
            return
        }
        val td = android.graphics.drawable.TransitionDrawable(
            arrayOf(old, android.graphics.drawable.BitmapDrawable(into.resources, bmp))
        )
        // Over a whole picture the new one comes in while that one stays: both half see-through, the dark under
        // them showed (every poster went a quarter darker on its way in). A logo still gives way to the next one.
        td.isCrossFadeEnabled = bmp.hasAlpha() || !solid(old)
        into.setImageDrawable(td)
        td.startTransition(ms)
        // A plain picture afterwards, so whoever copies it ([Passage]) gets the picture.
        into.postDelayed({ if (into.drawable === td) into.setImageBitmap(bmp) }, ms + 40L)
    }

    /** Nothing shows through [d]: a placeholder, or a picture without see-through parts. */
    private fun solid(d: android.graphics.drawable.Drawable) = d is Shimmer || Img.bitmapOf(d)?.hasAlpha() == false

    /**
     * A soft, cheap blur of [v], good enough to sit behind dark glass. A larger [scale] and more
     * [passes] melt the picture into smooth colour with no shapes left, as on the settings screen.
     */
    fun snapshotBlur(v: View, scale: Int = 12, passes: Int = 2): Bitmap? {
        if (lite || v.width == 0 || v.height == 0) return null
        return try {
            val w = (v.width / scale).coerceAtLeast(1)
            val h = (v.height / scale).coerceAtLeast(1)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.scale(1f / scale, 1f / scale)
            v.draw(c)
            repeat(passes) { boxBlur(b, 3) }
            b
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * The window behind a menu or dialog, blurred, without drawing the page again by hand: the
     * screen's own picture is copied small by the graphics chip (Android 8+) and [done] gets it a
     * frame later. Drawing every view of the page into a bitmap at the moment a menu opened froze
     * the remote for a moment on the TV (29 Kasım). Older Android: the old way.
     */
    fun blurWindow(a: android.app.Activity, scale: Int, passes: Int, done: (Bitmap?) -> Unit) {
        if (lite) {
            done(null)
            return
        }
        val v = a.window.decorView
        if (android.os.Build.VERSION.SDK_INT >= 26 && v.width > 0 && v.height > 0) {
            try {
                val b = Bitmap.createBitmap((v.width / scale).coerceAtLeast(1), (v.height / scale).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                android.view.PixelCopy.request(a.window, b, { result ->
                    if (result == android.view.PixelCopy.SUCCESS) {
                        // The blur is worked out aside: the menu's own first frames are not held up.
                        Thread {
                            // Its colour too: the window's glass takes it, and only looks it up.
                            val blurred = try { repeat(passes) { boxBlur(b, 3) }; accent(b); b } catch (_: Throwable) { null }
                            v.post { done(blurred) }
                        }.start()
                    } else {
                        done(try { snapshotBlur(v, scale, passes) } catch (_: Throwable) { null })
                    }
                }, android.os.Handler(android.os.Looper.getMainLooper()))
                return
            } catch (_: Throwable) {
            }
        }
        done(try { snapshotBlur(v, scale, passes) } catch (_: Throwable) { null })
    }

    /** [src] as frosted glass: shrunk [scale] times and blurred [passes] times (cheap on any TV). */
    fun blurred(src: Bitmap, scale: Int = 16, passes: Int = 2): Bitmap? {
        if (lite) return null
        return try {
            val w = (src.width / scale).coerceAtLeast(1)
            val h = (src.height / scale).coerceAtLeast(1)
            val b = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
            repeat(passes) { boxBlur(b, 3) }
            b
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * Small picture [b] dimmed for words to stand on: [keep] of its light, and never more than about [most] (0..1) of
     * the whole however bright it is. Dark places stay as they are and every place keeps its colour.
     */
    fun dusk(b: Bitmap, keep: Float, most: Float) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in px.indices) {
            val c = px[i]
            val light = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f * keep
            val over = light / most
            val by = keep / Math.cbrt(1.0 + over * over * over).toFloat()
            px[i] = Color.rgb((Color.red(c) * by + 4).toInt().coerceAtMost(255), (Color.green(c) * by + 5).toInt().coerceAtMost(255), (Color.blue(c) * by + 7).toInt().coerceAtMost(255))
        }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
    }

    private fun boxBlur(b: Bitmap, r: Int) {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        fun pass(src: IntArray, dst: IntArray, horizontal: Boolean) {
            val lines = if (horizontal) h else w
            val len = if (horizontal) w else h
            for (l in 0 until lines) {
                for (i in 0 until len) {
                    var rr = 0
                    var gg = 0
                    var bb = 0
                    var n = 0
                    for (k in -r..r) {
                        val j = (i + k).coerceIn(0, len - 1)
                        val p = if (horizontal) src[l * w + j] else src[j * w + l]
                        rr += Color.red(p)
                        gg += Color.green(p)
                        bb += Color.blue(p)
                        n++
                    }
                    val idx = if (horizontal) l * w + i else i * w + l
                    dst[idx] = Color.rgb(rr / n, gg / n, bb / n)
                }
            }
        }
        pass(px, out, true)
        pass(out, px, false)
        b.setPixels(px, 0, w, 0, 0, w, h)
    }
}

/**
 * Clock whose digits slide up when they change, like on Apple TV.
 * Follows the 12/24 hour setting through [use24].
 */
class RollingClock(ctx: Context, private val ui: Ui, size: Int, weight: Int, private val color: Int, light: Boolean = false) : LinearLayout(ctx) {
    private val digits = ArrayList<TextSwitcher>()
    private val suffix: TextView
    private val handler = Handler(Looper.getMainLooper())
    var use24 = true
        set(v) {
            field = v
            update(false)
        }

    /** At night (22:00 to 06:00) the digits turn a warm white, kinder to the eyes in a dark room. */
    var warmAtNight = false
        set(v) {
            field = v
            tint()
        }
    private var tinted = 0

    private fun tint() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val c = if (warmAtNight && (h >= 22 || h < 6)) Color.parseColor("#FFE3BC") else color
        if (c == tinted) return
        tinted = c
        for (s in digits) for (i in 0 until s.childCount) (s.getChildAt(i) as? TextView)?.setTextColor(c)
        suffix.setTextColor(c)
    }
    private val tick = object : Runnable {
        override fun run() {
            update(true)
            val now = System.currentTimeMillis()
            handler.postDelayed(this, 60000L - now % 60000L + 50)
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for (i in 0 until 5) {
            val s = TextSwitcher(ctx)
            s.setFactory {
                val t = ui.text("", size, color, weight)
                // tvOS: thin, wide digits.
                if (light) {
                    t.typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                    t.letterSpacing = 0.02f
                }
                t.gravity = Gravity.CENTER
                // Equal-width digits so the time doesn't jiggle when it changes.
                t.fontFeatureSettings = "tnum"
                t
            }
            s.inAnimation = AnimationUtils.loadAnimation(ctx, android.R.anim.fade_in).also { it.duration = 420 }
            s.outAnimation = AnimationUtils.loadAnimation(ctx, android.R.anim.fade_out).also { it.duration = 300 }
            addView(s)
            digits.add(s)
        }
        suffix = ui.text("", (size * 0.5f).toInt(), color, weight)
        addView(suffix, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).also { it.leftMargin = ui.u(8) })
        update(false)
    }

    private fun text(): Pair<String, String> {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.MINUTE)
        return if (use24) {
            String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), m) to ""
        } else {
            val h = c.get(Calendar.HOUR).let { if (it == 0) 12 else it }
            String.format(Locale.US, "%2d:%02d", h, m) to (if (c.get(Calendar.AM_PM) == Calendar.AM) "ÖÖ" else "ÖS")
        }
    }

    private fun update(animate: Boolean) {
        val (t, s) = text()
        for (i in 0 until 5) {
            val ch = t.getOrNull(i)?.toString()?.trim() ?: ""
            val cur = (digits[i].currentView as? TextView)?.text?.toString() ?: ""
            if (ch == cur) continue
            if (animate) {
                // Slide the new digit up into place.
                val next = digits[i].nextView
                next.translationY = ui.uf(18)
                next.animate().translationY(0f).setDuration(420).setInterpolator(DecelerateInterpolator(2f)).start()
                digits[i].setText(ch)
            } else {
                digits[i].setCurrentText(ch)
            }
        }
        suffix.text = s
        suffix.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        tint()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        handler.removeCallbacks(tick)
        update(false)
        val now = System.currentTimeMillis()
        handler.postDelayed(tick, 60000L - now % 60000L + 50)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    fun setShadow(radius: Float, dy: Float, color: Int) {
        for (d in digits) for (i in 0 until d.childCount) (d.getChildAt(i) as? TextView)?.setShadowLayer(radius, 0f, dy, color)
        suffix.setShadowLayer(radius, 0f, dy, color)
    }
}

/** Very faint rain or snow over the picture, drawn with a few dozen particles. */
class WeatherLayer(ctx: Context) : View(ctx) {
    enum class Kind { NONE, RAIN, SNOW }

    private class P(var x: Float, var y: Float, var speed: Float, var size: Float, var drift: Float)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val parts = ArrayList<P>()
    private var running = false
    var kind = Kind.NONE
        set(v) {
            if (field == v) return
            field = v
            parts.clear()
            visibility = if (v == Kind.NONE) GONE else VISIBLE
            invalidate()
        }

    /** When the last frame was drawn: the drops fall by the clock, not by how many frames the TV manages. */
    private var lastAt = 0L

    fun start() {
        if (!running) lastAt = 0L
        running = true
        invalidate()
    }

    fun stop() {
        running = false
    }

    private fun seed(w: Int, h: Int) {
        val n = if (kind == Kind.RAIN) 70 else 55
        for (i in 0 until n) parts.add(newP(w, h, true))
    }

    private fun newP(w: Int, h: Int, anywhere: Boolean): P {
        val rain = kind == Kind.RAIN
        return P(
            Random.nextFloat() * w,
            if (anywhere) Random.nextFloat() * h else -20f,
            if (rain) h / 55f + Random.nextFloat() * h / 70f else h / 900f + Random.nextFloat() * h / 700f,
            if (rain) h / 60f + Random.nextFloat() * h / 50f else 2f + Random.nextFloat() * h / 300f,
            if (rain) h / 400f else (Random.nextFloat() - 0.5f) * h / 1200f
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (kind == Kind.NONE || width == 0) return
        if (parts.isEmpty()) seed(width, height)
        val now = android.os.SystemClock.uptimeMillis()
        // In frames of a sixtieth; a long pause does not make them jump.
        val step = if (lastAt == 0L) 1f else ((now - lastAt) / 16.67f).coerceIn(0f, 4f)
        lastAt = now
        val rain = kind == Kind.RAIN
        paint.color = Color.argb(if (rain) 55 else 120, 255, 255, 255)
        paint.strokeWidth = if (rain) height / 900f else 0f
        for (p in parts) {
            if (rain) canvas.drawLine(p.x, p.y, p.x - p.drift, p.y + p.size, paint)
            else canvas.drawCircle(p.x, p.y, p.size, paint)
            if (running) {
                p.y += p.speed * step
                p.x += (if (rain) -p.drift / 6f else p.drift) * step
                if (p.y > height + 20) {
                    val n = newP(width, height, false)
                    p.x = n.x; p.y = n.y; p.speed = n.speed; p.size = n.size; p.drift = n.drift
                }
            }
        }
        if (running) postInvalidateOnAnimation()
    }
}
