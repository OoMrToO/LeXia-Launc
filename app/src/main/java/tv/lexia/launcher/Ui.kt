package tv.lexia.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Shared colors: warm black, white words, one bright lime (31 Aralık, "afterlight" look). */
object C {
    /** The ground every page stands on. */
    val BG = Color.parseColor("#0B0C0E")
    /** Panels and cards on it, and buttons on those. */
    val SURFACE = Color.parseColor("#16171A")
    val BUTTON = Color.parseColor("#191A1D")
    val LINE = Color.argb(20, 255, 255, 255)
    /** LeXia's own light: "İzle", the full stop after a heading, progress, the current tab's dot. */
    val LIME = Color.parseColor("#D2FC58")
    /** Words and marks on [LIME]. */
    val ON_LIME = Color.parseColor("#151A09")
    /** The star beside a score on a poster. */
    val STAR = Color.parseColor("#FFBF47")
    val INK = Color.parseColor("#0B0B0D")
    val TEXT = Color.parseColor("#F9F9F6")
    val TEXT2 = Color.parseColor("#B8FFFFFF")
    val TEXT3 = Color.parseColor("#78FFFFFF")
    // Dark glass reads on bright and dark pictures alike.
    val GLASS = Color.parseColor("#6B1C1C22")
    val STROKE = Color.parseColor("#33FFFFFF")
    val CARD = Color.parseColor("#191A1D")
    /** Small highlighted words: soft white, as on Apple TV (the film's own colour is Fx.accent). */
    val ACCENT = Color.parseColor("#E6FFFFFF")
    val INK2 = Color.parseColor("#99000000")
}

/**
 * One set of measures for every screen, so corners, timings and labels match everywhere.
 * Sizes are in design units (1920 px wide); times in milliseconds.
 */
object D {
    /** Small badges: IMDb, age rating, dates. */
    const val BADGE = 6
    /** Every picture card: app tiles, posters, film cards. */
    const val CARD = 20
    /** Focus plates on lists (settings rows). */
    const val PLATE = 18
    /** Glass panels and cards that float over the screen. */
    const val PANEL = 34

    /** Focus changes and small reactions. */
    const val FAST = 200L
    /** Rows and pages fading in or out. */
    const val MED = 300L
    /** Text and pictures settling after a change. */
    const val SLOW = 650L

    /**
     * Type scale (design units). Every text built with [Ui.text] snaps to the nearest step
     * (ties go up), so near-equal sizes (19, 20, 21…) do not sit side by side. Nothing is
     * smaller than the first step; very large display numbers (over 100) are left alone.
     */
    val TYPE = intArrayOf(16, 18, 20, 22, 24, 28, 32, 36, 44, 52, 60, 72, 84)

    fun type(size: Float): Float {
        if (size > 100f) return size
        if (size <= TYPE[0]) return TYPE[0].toFloat()
        var best = TYPE[0]
        for (step in TYPE) if (kotlin.math.abs(step - size) <= kotlin.math.abs(best - size)) best = step
        return best.toFloat()
    }

    /** Focus growth: wide rows and panels, posters and cards, small tiles and buttons. */
    const val GROW_ROW = 1.03f
    const val GROW_CARD = 1.08f
    const val GROW_SMALL = 1.1f

    fun grow(s: Float): Float = when {
        s <= 1f -> s
        s < 1.035f -> GROW_ROW
        s < 1.09f -> GROW_CARD
        else -> GROW_SMALL
    }
}

/** Builds views sized against a 1920px wide screen. */
class Ui(private val ctx: Context) {
    companion object {
        private val fonts = HashMap<String, Typeface>()
    }

    private val scale = ctx.resources.displayMetrics.widthPixels / 1920f
    private val prefs = Prefs(ctx)
    /** Ayarlar › Görünüm › Yazı boyutu: every text a little smaller or larger. */
    private val textScale get() = when (prefs.textSize) { 0 -> 0.92f; 2 -> 1.12f; 3 -> 1.25f; else -> 1f }
    /** Ayarlar › Görünüm › Cam: how much of the picture shows through panels and menus. */
    private val glass get() = prefs.glass

    /** Alpha of a glass panel (side panels, menus). */
    fun panelAlpha(): Int = when (glass) { 0 -> 240; 2 -> 165; else -> 219 }

    /** Alpha of the dimming layer behind a panel. */
    fun dimAlpha(): Int = when (glass) { 0 -> 150; 2 -> 60; else -> 110 }

    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    fun u(n: Number): Int = (n.toFloat() * scale).roundToInt()
    fun uf(n: Number): Float = n.toFloat() * scale

    /** Manrope (SIL Open Font License, assets/fonts/Manrope_OFL.txt), bundled in assets; falls back to the system font. */
    /**
     * The cinema letter for big names (film names, page names, the screensaver): Oswald, tall and
     * narrow as on posters (SIL Open Font License, assets/fonts/Oswald_OFL.txt). Medium weight where
     * Android can choose it (8+); the regular one before.
     */
    fun cinemaFont(): Typeface = fonts.getOrPut("Oswald") {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26)
                Typeface.Builder(ctx.assets, "fonts/Oswald.ttf").setFontVariationSettings("'wght' 560").build() ?: Typeface.DEFAULT_BOLD
            else Typeface.createFromAsset(ctx.assets, "fonts/Oswald.ttf")
        } catch (_: Exception) {
            Typeface.DEFAULT_BOLD
        }
    }

    fun font(weight: Int): Typeface {
        val file = when {
            weight >= 800 -> "Manrope_800ExtraBold"
            weight >= 700 -> "Manrope_700Bold"
            weight >= 600 -> "Manrope_600SemiBold"
            weight >= 500 -> "Manrope_500Medium"
            else -> "Manrope_400Regular"
        }
        return fonts.getOrPut(file) {
            try {
                Typeface.createFromAsset(ctx.assets, "fonts/$file.ttf")
            } catch (e: Exception) {
                Typeface.DEFAULT
            }
        }
    }

    fun text(s: CharSequence, size: Number, color: Int = C.TEXT, weight: Int = 400): TextView =
        build(s, D.type(size.toFloat()), color, weight)

    /** Text for scaled-down miniatures (settings previews): exact size, off the type scale. */
    fun miniText(s: CharSequence, size: Number, color: Int = C.TEXT, weight: Int = 400): TextView =
        build(s, size.toFloat(), color, weight)

    /** A big number (or letters) as a thin line, [stroke] wide, with nothing inside: the places in the rows with ranks. */
    fun outline(s: CharSequence, size: Number, color: Int, stroke: Number): TextView =
        build(s, D.type(size.toFloat()), color, 800, Outline(ctx, uf(stroke)))

    /**
     * The font builds some letters from strokes that lie over each other (the "4"), and as a line their hidden edges ran
     * through it: here each is one shape (25 Aralık).
     */
    private class Outline(ctx: Context, stroke: Float) : TextView(ctx) {
        private val shape = android.graphics.Path()
        private var drawn = ""

        init {
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = stroke
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val now = text.toString()
            if (drawn != now) {
                paint.getTextPath(now, 0, now.length, 0f, 0f, shape)
                shape.op(shape, android.graphics.Path.Op.UNION)
                drawn = now
            }
            paint.color = currentTextColor
            canvas.save()
            canvas.translate(totalPaddingLeft.toFloat(), baseline.toFloat())
            canvas.drawPath(shape, paint)
            canvas.restore()
        }
    }

    private fun build(s: CharSequence, size: Float, color: Int, weight: Int, t: TextView = TextView(ctx)): TextView {
        t.text = s
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, uf(size) * textScale)
        t.setTextColor(color)
        t.typeface = font(weight)
        // Manrope sits close: words a little, big headings much (31 Aralık, the approved drawings).
        t.letterSpacing = if (size >= 36f) -0.04f else if (size >= 28f) -0.025f else if (size >= 22f) -0.01f else 0f
        return t
    }

    fun round(color: Int, radius: Number, stroke: Number = 0, strokeColor: Int = C.STROKE): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = uf(radius)
        if (stroke.toFloat() > 0) d.setStroke(maxOf(1, u(stroke)), strokeColor)
        return d
    }

    fun gradient(o: GradientDrawable.Orientation, vararg colors: Int, radius: Number = 0): GradientDrawable {
        val d = GradientDrawable(o, colors)
        d.cornerRadius = uf(radius)
        return d
    }

    fun vbox(): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    fun hbox(): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    /**
     * A row of posters with their names under them: all start at the same height. Centred, a poster
     * whose name takes two lines stood higher than its neighbours (TV photo, 22 Aralık).
     */
    fun posterRow(): LinearLayout = PosterRow(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        isBaselineAligned = false
    }

    /** Linear layout params. Width/height are pixels (or match/wrap); margins are design units. */
    fun ll(w: Int, h: Int, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h, weight)
        p.setMargins(u(left), u(top), u(right), u(bottom))
        return p
    }

    /**
     * A box that cuts a scrolling list at its own edges. A ScrollView's visible part is cut by the
     * view holding it; where that one lets its children draw outside (for lifted cards), rows that
     * scroll up would draw over the page's top. Put this where the ScrollView would go.
     */
    fun clipBox(scroll: android.view.View): android.widget.FrameLayout {
        val box = android.widget.FrameLayout(scroll.context)
        box.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        return box
    }

    fun fl(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(w, h, gravity)

    /**
     * The chosen card comes toward the viewer and goes back when it is left, on its spring ([Motion]): a quick
     * press turns it round without a stop. A direction key held: no growing while the cards fly past (it comes on
     * letting go). [rest]: its size while it is not chosen.
     */
    fun lift(v: View, on: Boolean, scale: Float = 1.1f, z: Number = 30, rest: Float = 1f) {
        val up = on && !Fx.held
        val s = if (up) D.grow(scale) else rest
        // The size it is heading to: OK's press (Press.push) comes back to it, not to a size mid-growth.
        v.setTag(R.id.lexia_lift_scale, s)
        // Grown as one picture by the graphics chip while it moves, not drawn again piece by
        // piece every frame (picture, frame, light, name): smoother on a weak TV.
        Motion.to(v, Motion.GROW, s, whole = true)
        Motion.to(v, Motion.RISE, if (up) uf(z) else 0f)
        underneath(v, v.height * (s - rest) / 2f)
    }

    /**
     * The words under a card that grows give way to it by as much ([by]), on the same spring: it came to touch its own
     * name (25 Aralık; as Wholphin's SlidingCardText). Only words, only right under a card: a list's rows and buttons stay.
     */
    private fun underneath(v: View, by: Float) {
        val col = v.parent as? LinearLayout ?: return
        if (col.orientation != LinearLayout.VERTICAL || v.height < u(110)) return
        for (i in col.indexOfChild(v) + 1 until col.childCount) {
            // (A line of them too: the time left with its badges, a place with the name beside it.)
            val words = col.getChildAt(i).takeIf { (it is TextView || it is LinearLayout && it.orientation == LinearLayout.HORIZONTAL) && !it.hasFocusable() } ?: return
            Motion.to(words, Motion.AWAY_Y, by, pull = Motion.FIRM)
        }
    }

    /** Rounded text button. Primary is a light plate, the rest glass; focus turns both white. */
    fun pill(label: String, height: Int = 72, size: Int = 26, primary: Boolean = false, onPicture: Boolean = false): TextView {
        val t = text(label, size, C.TEXT, 800)
        t.gravity = Gravity.CENTER
        t.setPadding(u(height * 0.6f), 0, u(height * 0.6f), 0)
        t.isFocusable = true
        t.isClickable = true
        // Made once per button and swapped on focus (not built anew at every move of the remote).
        val on = round(Color.WHITE, height / 2)
        // The main one is LeXia's lime at all times and wears the white ring under the remote, as "İzle" does.
        val clear = if (primary) round(C.LIME, height / 2) else round(Color.argb(23, 255, 255, 255), height / 2, 1, Color.argb(36, 255, 255, 255))
        // Right on a bright picture the words need a darker ground under the glass.
        val off = if (onPicture && !primary) android.graphics.drawable.LayerDrawable(arrayOf(round(Color.argb(120, 0, 0, 0), height / 2), clear)) else clear
        fun style(f: Boolean) {
            if (primary) {
                t.background = off
                t.foreground = if (f) HomeLook.Ring(this, height / 2) else null
                t.setTextColor(C.ON_LIME)
                return
            }
            t.background = if (f) on else off
            t.setTextColor(if (f) C.INK else C.TEXT)
        }
        style(false)
        t.setOnFocusChangeListener { _, f ->
            style(f)
            lift(t, f, 1.08f, 18)
        }
        t.layoutParams = ll(wrap, u(height), right = 18)
        return t
    }

    /** A glass pill with an icon before the label; the icon turns dark with the plate on focus. */
    fun iconPill(label: String, icon: Int, height: Int = 64, size: Int = 23): TextView {
        val t = pill(label, height, size)
        setPillIcon(t, icon)
        val style = t.onFocusChangeListener
        t.setOnFocusChangeListener { v, f ->
            style?.onFocusChange(v, f)
            t.compoundDrawables[0]?.setTint(if (f) C.INK else C.TEXT)
        }
        return t
    }

    fun setPillIcon(t: TextView, icon: Int) {
        val d = ctx.getDrawable(icon)?.mutate() ?: return
        d.setBounds(0, 0, u(26), u(26))
        d.setTint(if (t.isFocused) C.INK else C.TEXT)
        t.setCompoundDrawables(d, null, null, null)
        t.compoundDrawablePadding = u(12)
    }

    /**
     * A section's heading: large, close-set, with LeXia's lime full stop. The stop is drawn, not written, so the
     * heading's text stays what it says ([Heading]).
     */
    fun heading(s: String, size: Number = 50): TextView = build(s, size.toFloat(), C.TEXT, 800, Heading(ctx)).also {
        it.letterSpacing = -0.055f
        it.includeFontPadding = false
        it.maxLines = 1
        it.ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** A [heading] with a quiet word beside it, on the same line: "Oyuncular. Yönetmen: Greta Gerwig". */
    fun headed(s: String, beside: String, size: Number = 44): LinearLayout {
        val row = hbox()
        row.addView(heading(s, size))
        val t = text(beside, size.toFloat() * 0.46f, C.TEXT2, 600)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.maxWidth = u(900)
        if (beside.isNotEmpty()) row.addView(t, ll(wrap, wrap, left = 18))
        return row
    }

    /** A mark on a plate of its own colour, [size] wide (Ayarlar's cards, the side panel). On LeXia's lime the mark is dark. */
    fun sign(icon: Int, tone: Int, size: Int): android.widget.ImageView = android.widget.ImageView(ctx).also {
        it.setImageResource(icon)
        it.setColorFilter(if (tone == C.LIME) C.ON_LIME else Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
        u(size * 0.24f).let { p -> it.setPadding(p, p, p, p) }
        it.background = gradient(
            GradientDrawable.Orientation.TL_BR, Fx.blend(tone, Color.WHITE, 0.08f), Fx.blend(tone, Color.BLACK, if (tone == C.LIME) 0.2f else 0.52f), radius = size * 0.3f
        ).apply { setStroke(maxOf(1, u(1.5f)), Color.argb(54, 255, 255, 255)) }
    }

    /** The ground of a page without a film behind it: the warm black with a little cold light from above, as the home screen's rows stand on. */
    fun ground(): GradientDrawable = gradient(GradientDrawable.Orientation.TOP_BOTTOM, C.BG, C.BG).apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = intArrayOf(Color.parseColor("#1D2029"), Color.parseColor("#12141A"), C.BG)
        setGradientCenter(0.6f, 0f)
        gradientRadius = uf(1150)
    }

    /** Small spaced capitals over a row or section: "BU HAFTANIN TOP 10 FİLMİ". */
    fun label(s: String, color: Int = C.TEXT2): TextView {
        val t = text(s, 17, color, 600)
        t.letterSpacing = 0.24f
        return t
    }

    /**
     * Where a film can be watched, as a coloured badge: the platform's own colour ("NETFLIX" on
     * red), or "SİNEMADA" for films in cinemas. Hidden when nothing is known.
     */
    fun whereBadge(): TextView {
        val t = text("", 16, Color.WHITE, 800)
        t.letterSpacing = 0.08f
        t.setPadding(u(14), u(5), u(14), u(5))
        t.includeFontPadding = false
        t.gravity = Gravity.CENTER
        t.minHeight = u(30)
        t.elevation = uf(4)
        return t
    }

    /** Shows [name] (a platform, or "" for cinemas) on the badge in its colour; [name] null hides it. */
    fun setWhere(t: TextView, name: String?) {
        if (name == null) {
            t.visibility = View.GONE
            return
        }
        t.visibility = View.VISIBLE
        val n = name.lowercase()
        // Each platform's own colour; text dark on light colours.
        val (bg, ink) = when {
            name.isEmpty() -> Color.parseColor("#FF4D8D") to Color.WHITE
            "netflix" in n -> Color.parseColor("#E50914") to Color.WHITE
            "disney" in n -> Color.parseColor("#113CCF") to Color.WHITE
            "prime" in n || "amazon" in n -> Color.parseColor("#00A8E1") to Color.WHITE
            "apple" in n || n == "tv+" -> Color.WHITE to Color.parseColor("#0B0B0D")
            "max" == n || "hbo" in n -> Color.parseColor("#002BE7") to Color.WHITE
            "mubi" in n -> Color.parseColor("#1C1C1C") to Color.WHITE
            "crunchyroll" in n -> Color.parseColor("#F47521") to Color.WHITE
            "exxen" in n -> Color.parseColor("#FFCC00") to Color.parseColor("#0B0B0D")
            "tod" == n -> Color.parseColor("#6C2BD9") to Color.WHITE
            "blutv" in n -> Color.parseColor("#0091FF") to Color.WHITE
            else -> Color.parseColor("#8A6CFF") to Color.WHITE
        }
        t.text = if (name.isEmpty()) "SİNEMADA" else "▶  " + capitals(name)
        t.setTextColor(ink)
        t.background = round(bg, D.BADGE)
    }

    /** "↑ Yükselişte" on a card whose title is climbing fast ([TmdbDiscover.rising]); nothing otherwise. */
    fun risingBadge(card: FrameLayout, p: Pick, gravity: Int = Gravity.TOP or Gravity.START) {
        if (p.id <= 0 || "${p.kind}:${p.id}" !in TmdbDiscover.rising) return
        val t = text("↑ Yükselişte", 15, C.ON_LIME, 800)
        t.includeFontPadding = false
        t.setPadding(u(10), u(5), u(10), u(5))
        t.background = round(C.LIME, 10)
        t.setTag(R.id.lexia_mark, WatchMarks.RISING)
        val lp = fl(wrap, wrap, gravity)
        lp.setMargins(u(10), u(10), u(10), 0)
        card.addView(t, lp)
    }

    /** Age rating as a small outlined box ("13+"), next to the IMDb badge. */
    fun certBadge(text: String = ""): TextView {
        val t = text(text, 16, C.TEXT, 700)
        t.setPadding(u(9), u(2), u(9), u(2))
        t.background = round(Color.TRANSPARENT, D.BADGE, 2, Color.argb(200, 255, 255, 255))
        t.includeFontPadding = false
        t.gravity = Gravity.CENTER
        t.minHeight = u(28)
        return t
    }

    /**
     * What an empty list shows instead of a bare line: a soft glowing icon, a short title and one
     * sentence. Used by Listem, the bell and the calendar. With [action] a button follows (as
     * "Tekrar dene" after a failed load), so the remote always has somewhere to go; it is the
     * box's tag, for callers that want to put the remote on it.
     */
    fun emptyState(icon: Int, title: String, sub: String, size: Int = 1, action: String? = null, onAction: (() -> Unit)? = null): LinearLayout {
        val box = vbox()
        box.gravity = Gravity.CENTER_HORIZONTAL
        val d = if (size == 0) 76 else 104
        val halo = FrameLayout(ctx)
        // Sinematik evren: the glow is the colour of the film behind the page (the one just left on
        // the home screen), so even an empty moment belongs to it; a soft violet when there is none.
        val tint = PageLook.tint()
        val glow = if (tint != 0) tint else Color.rgb(160, 140, 255)
        val g = GradientDrawable()
        g.gradientType = GradientDrawable.RADIAL_GRADIENT
        g.colors = intArrayOf(Color.argb(90, Color.red(glow), Color.green(glow), Color.blue(glow)), Color.argb(0, Color.red(glow), Color.green(glow), Color.blue(glow)))
        // Gone before its box ends: wider, it was cut off square.
        g.gradientRadius = uf(d * 0.8f)
        halo.background = g
        val disc = FrameLayout(ctx)
        val ring = GradientDrawable()
        ring.shape = GradientDrawable.OVAL
        ring.setColor(Color.argb(40, 255, 255, 255))
        ring.setStroke(maxOf(1, u(2)), Color.argb(70, 255, 255, 255))
        disc.background = ring
        val img = ImageView(ctx)
        img.setImageResource(icon)
        img.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        disc.addView(img, fl(u(d * 0.42f), u(d * 0.42f), Gravity.CENTER))
        halo.addView(disc, fl(u(d), u(d), Gravity.CENTER))
        box.addView(halo, ll(u(d * 2), u(d * 1.6f)))
        val t = text(title, if (size == 0) 24 else 30, C.TEXT, 700)
        t.gravity = Gravity.CENTER
        HomeLook.tintTitle(t, tint)
        box.addView(t, ll(wrap, wrap, top = 0))
        val s = text(sub, if (size == 0) 18 else 21, C.TEXT3, 400)
        s.gravity = Gravity.CENTER
        s.setLineSpacing(0f, 1.25f)
        s.maxWidth = u(if (size == 0) 480 else 760)
        box.addView(s, ll(wrap, wrap, top = 10))
        if (action != null && onAction != null) {
            val b = pill(action, 64, 23, primary = true)
            b.setOnClickListener { onAction() }
            b.layoutParams = ll(wrap, u(64), top = 30)
            box.addView(b)
            box.tag = b
        }
        // It rises softly into place, as a title card, instead of just being there.
        if (!Fx.lite) {
            box.alpha = 0f
            box.translationY = uf(24)
            box.animate().alpha(1f).translationY(0f).setStartDelay(80).setDuration(D.SLOW)
                .setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
        return box
    }

    /** A page that could not load: what happened and "Tekrar dene". */
    fun offlineState(onRetry: () -> Unit, sub: String = "İnternet bağlantısını kontrol edip yeniden dene.", size: Int = 1): LinearLayout =
        emptyState(R.drawable.ic_wifi, "Şu an ulaşılamadı", sub, size, "Tekrar dene", onRetry)

    /** Round glass button with a vector icon. */
    /** LeXia's Liquid Glass plate: translucent, a sheen at the top, a rim of light (see [LiquidGlass]). */
    fun glass(fill: Int, radius: Number, rim: Number = 2, strength: Float = 1f): LiquidGlass =
        LiquidGlass(fill, uf(radius), maxOf(1f, uf(rim)), strength = strength)

    fun iconButton(res: Int, size: Int = 64): FrameLayout {
        val box = FrameLayout(ctx)
        box.isFocusable = true
        box.isClickable = true
        val img = ImageView(ctx)
        img.setImageResource(res)
        val pad = u(size * 0.24f)
        img.setPadding(pad, pad, pad, pad)
        box.addView(img, fl(match, match))
        val on = round(Color.WHITE, size / 2)
        val off = round(Color.argb(23, 255, 255, 255), size / 2, 1, Color.argb(36, 255, 255, 255))
        fun style(f: Boolean) {
            box.background = if (f) on else off
            img.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
        }
        style(false)
        box.setOnFocusChangeListener { _, f ->
            style(f)
            lift(box, f, 1.12f, 16)
        }
        box.layoutParams = ll(u(size), u(size), left = 18)
        return box
    }
}

/** [s] in Turkish capitals, a platform's name as it writes itself: "NETFLIX · DÜN GELDİ" (tabii is Turkish: "TABİİ"). */
internal fun capitals(s: String): String = FOREIGN.fold(s.uppercase(java.util.Locale("tr", "TR"))) { t, name -> t.replace(name.replace('I', 'İ'), name) }

private val FOREIGN = listOf("NETFLIX", "DISNEY", "PRIME VIDEO", "MUBI", "DISCOVERY", "BEIN", "FILMBOX")

/** A heading that ends in a lime full stop ([Ui.heading]); none while it says nothing. */
internal class Heading(ctx: Context) : TextView(ctx) {
    private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = C.LIME }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = Math.round(textSize * 0.24f)
        if (paddingRight != room) setPadding(paddingLeft, paddingTop, room, paddingBottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val lines = layout ?: return
        if (text.isNullOrEmpty()) return
        val last = lines.lineCount - 1
        val r = textSize * 0.082f
        canvas.drawCircle(totalPaddingLeft + lines.getLineRight(last) + r * 1.35f, totalPaddingTop + lines.getLineBaseline(last) - r, r, dot)
    }
}
