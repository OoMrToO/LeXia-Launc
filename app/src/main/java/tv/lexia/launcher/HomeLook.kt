package tv.lexia.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * The cinematic look the home screen's film, the film in the rows and the film page's opening share:
 * the words on the right, over a shade only there (the picture stays bright); the name in the film's
 * own light; "İzle" filled with the film's colour; Fragman and Detaylar as round glass, named below.
 */
internal object HomeLook {

    /** Dark from the right edge, where the words stand; nothing over the left of the picture. */
    fun rightShade(ui: Ui): GradientDrawable = ui.gradient(
        GradientDrawable.Orientation.RIGHT_LEFT,
        Color.argb(205, 0, 0, 0), Color.argb(150, 0, 0, 0), Color.argb(55, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0)
    )

    /** The film's name in its own light: white above, its colour below. [c] 0: plain white. */
    fun tintTitle(t: TextView, c: Int) {
        // A big name with no logo, as on a cinema poster (sinematik evren): a little air between the
        // letters and a soft halo of the film's own colour, darkened so the name still reads on a
        // bright picture. One still drawing: nothing moves, no work for the TV.
        val big = t.getTag(R.id.lexia_title_font) != null || t.textSize >= t.resources.displayMetrics.widthPixels / 1920f * 44f
        if (big) {
            // The cinema letter (Oswald), as on posters; a little larger, it is narrower than Inter.
            if (t.getTag(R.id.lexia_title_font) == null) {
                t.setTag(R.id.lexia_title_font, true)
                t.typeface = Ui(t.context).cinemaFont()
                t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, t.textSize * 1.12f)
                t.setLineSpacing(0f, 0.95f)
                // The tighter lines cut the last line's tails ("ç", "ş", "ğ", "g", "y"; TV, 17 Aralık):
                // that bit of room is given back under the name.
                t.setPadding(t.paddingLeft, t.paddingTop, t.paddingRight, t.paddingBottom + Math.round(t.textSize * 0.08f))
            }
            if (t.getTag(R.id.lexia_title_spacing) == null) t.setTag(R.id.lexia_title_spacing, t.letterSpacing)
            val base = t.getTag(R.id.lexia_title_spacing) as Float
            t.letterSpacing = if (c == 0) base else maxOf(base, 0.025f)
            if (c != 0) {
                val halo = Fx.blend(c, Color.BLACK, 0.55f)
                t.setShadowLayer(t.textSize * 0.14f, 0f, t.textSize * 0.04f, Color.argb(180, Color.red(halo), Color.green(halo), Color.blue(halo)))
            }
            else t.setShadowLayer(t.textSize * 0.22f, 0f, t.textSize * 0.04f, Color.argb(150, 0, 0, 0))
        }
        if (big) fitLines(t)
        shade(t, c)
        // Once laid out, the light spans the name's own height (one line or two).
        t.post { shade(t, c) }
    }

    private fun shade(t: TextView, c: Int) {
        if (c == 0) {
            t.paint.shader = null
        } else {
            val h = (if (t.height > 0) t.height - t.paddingBottom else t.lineHeight).toFloat()
            t.paint.shader = LinearGradient(
                0f, t.paddingTop.toFloat(), 0f, h,
                intArrayOf(Color.WHITE, Fx.blend(c, Color.WHITE, 0.6f), c), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        t.invalidate()
    }

    /**
     * The words over a page's buttons keep to [box]'s height: with a long name the names under the
     * round buttons were cut in half or gone (24 Aralık). The [title] (and [logo]) take less room
     * step by step until all of it fits, down to 60%; then [more], one after another. What fits
     * stays as large as it was. [first] comes before all of it: the lines a little closer, so that a square
     * logo is not made smaller for want of a few points (25 Aralık). A few measures, only when the words change.
     */
    fun fit(box: LinearLayout, title: TextView, c: Int, logo: ImageView? = null, more: List<() -> Unit> = emptyList(), first: List<() -> Unit> = emptyList()) {
        tintTitle(title, c)
        logo?.let { sized(it, 1f) }
        if (box.width <= 0 || box.height <= 0) return
        val full = title.textSize
        val wide = View.MeasureSpec.makeMeasureSpec(box.width, View.MeasureSpec.EXACTLY)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        fun fits(): Boolean {
            box.measure(wide, free)
            return box.measuredHeight <= box.height
        }
        val smaller = listOf(0.9f, 0.8f, 0.7f, 0.6f).map { k ->
            {
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, full * k)
                logo?.let { sized(it, k) }
            }
        }
        val steps = (first + smaller + more).iterator()
        while (!fits() && steps.hasNext()) steps.next()()
        box.requestLayout()
        // The name's light spans the size it has now.
        title.post { shade(title, c) }
    }

    /**
     * A long film name (uzun Türkçe adlar) gets a little smaller until it fits its lines whole,
     * down to 74% of its size, instead of ending in "…" after half its words. Measured on the
     * name's width (its max width, or its laid-out width); a name that fits keeps its full size.
     * A few text measures, no pictures: nothing for the TV to wait for.
     */
    fun fitLines(t: TextView) {
        val lines = t.maxLines
        if (lines < 1 || lines > 3) return
        val text = t.text?.toString().orEmpty()
        if (t.getTag(R.id.lexia_title_size) == null) t.setTag(R.id.lexia_title_size, t.textSize)
        val full = t.getTag(R.id.lexia_title_size) as Float
        val width = when {
            t.maxWidth in 1 until Int.MAX_VALUE -> t.maxWidth - t.totalPaddingLeft - t.totalPaddingRight
            t.width > 0 -> t.width - t.totalPaddingLeft - t.totalPaddingRight
            else -> 0
        }
        if (width <= 0 || text.isBlank()) {
            if (t.textSize != full) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, full)
            if (width <= 0 && text.isNotBlank()) t.post { if (t.width > 0) fitLines(t) }
            return
        }
        // Measured with the name's own line breaking, so "fits" here is what the screen shows.
        val size = fitSize(
            text, android.text.TextPaint(t.paint), width, lines, full, t.lineSpacingMultiplier, t.lineSpacingExtra,
            t.breakStrategy, t.hyphenationFrequency
        )
        if (kotlin.math.abs(size - t.textSize) > 0.5f) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
    }

    /**
     * The largest size from [full] down to 74% at which [text] fits [lines] lines of [width], no word
     * broken. Measured with the name's own line breaking ([strategy], [hyphens]); a name still too long
     * at 74% keeps 74% and ends in "…". Only a single word wider than the whole line goes on down to
     * 62% (cut in the middle of its letters otherwise); past that it is left as it is.
     */
    internal fun fitSize(
        text: String, paint: android.text.TextPaint, width: Int, lines: Int, full: Float,
        mult: Float = 1f, extra: Float = 0f,
        strategy: Int = android.text.Layout.BREAK_STRATEGY_SIMPLE,
        hyphens: Int = android.text.Layout.HYPHENATION_FREQUENCY_NONE
    ): Float {
        val words = text.split(' ', '\n').filter { it.isNotEmpty() }
        val least = full * LEAST
        val wordLeast = full * WORD_LEAST
        val sizes = ArrayList<Float>(14)
        var s = full
        while (s > least + 0.01f) { sizes.add(s); s -= full * 0.04f }
        sizes.add(least)
        s = least - full * 0.04f
        while (s > wordLeast + 0.01f) { sizes.add(s); s -= full * 0.04f }
        sizes.add(wordLeast)
        for (size in sizes) {
            paint.textSize = size
            if (!words.all { paint.measureText(it) <= width }) continue
            // Below 74% only for a long word: it now fits its line; the lines may end in "…".
            if (size < least) return size
            val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setLineSpacing(extra, mult)
                .setIncludePad(false)
                .setBreakStrategy(strategy)
                .setHyphenationFrequency(hyphens)
                .build()
            if (layout.lineCount <= lines || size <= least) return size
        }
        return wordLeast
    }

    private const val LEAST = 0.74f
    private const val WORD_LEAST = 0.62f

    /**
     * A film's logo as strong to the eye as the next one (24 Aralık). They come long and thin, square and
     * everything between; held to one box, a long one was a thread beside the others. Each gets about the
     * same [weight] (its area), within [wide] × [tall]; one drawn small is not blown up past half as much again.
     */
    fun logoSize(w: Int, h: Int, wide: Float, tall: Float, weight: Float): Pair<Int, Int> {
        val ratio = w.toFloat() / maxOf(1, h)
        val x = minOf(kotlin.math.sqrt(weight * ratio), wide, minOf(tall * ratio, w * com.nuvio.tv.LeXiaLogo.STRETCH))
        return maxOf(1, Math.round(x)) to maxOf(1, Math.round(x / ratio))
    }

    /** [b] into [v] by [logoSize]; its sizes in the design's own points. */
    fun logo(v: ImageView, b: android.graphics.Bitmap, ui: Ui, wide: Int, tall: Int, weight: Int) {
        v.setTag(R.id.lexia_logo_size, logoSize(b.width, b.height, ui.uf(wide), ui.uf(tall), ui.uf(weight) * ui.uf(1)))
        v.scaleType = ImageView.ScaleType.FIT_CENTER
        sized(v, 1f)
        v.setImageBitmap(b)
    }

    fun logo(v: ImageView, b: android.graphics.Bitmap, ui: Ui, place: LogoName.Place) {
        // (A name in letters has this air in its own line.)
        (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin = ui.u(place.air)
        logo(v, b, ui, place.wide, place.tall, place.weight)
    }

    /** The logo in [v], [k] of its own size here (it gives way to a page's words: [fit]). */
    private fun sized(v: ImageView, k: Float) {
        val (w, h) = v.getTag(R.id.lexia_logo_size) as? Pair<*, *> ?: return
        v.layoutParams = v.layoutParams.apply { width = Math.round((w as Int) * k); height = Math.round((h as Int) * k) }
    }

    // What ends a sentence: not the point of "Dr.", "J. K." or "1. Dünya Savaşı".
    private val SENTENCE_END = Regex("""(?<!\d|(?:^|[^\p{L}])\p{Lu}\p{L}{0,2}|Prof)[.!?…]+["”’)]*(?=\s+["“‘(]?[\p{Lu}\d])""")

    /**
     * [text] into [t], as far as its [lines] hold whole sentences over [width]: a story broken off in the
     * middle of one read as a fault (24 Aralık). One whose sentences are too long for that ends after a
     * whole word, in "…". [more] stands after what is not all of it. In the middle of the screen the lines
     * come out about as long as each other, not one word alone in the last. A few text measures, when the
     * words change only.
     */
    fun story(t: TextView, text: String, width: Int, lines: Int = t.maxLines, more: CharSequence = "") {
        val all = text.trim().replace(Regex("\\s+"), " ")
        if (t.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL) t.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        fun rows(part: CharSequence) = android.text.StaticLayout.Builder.obtain(part, 0, part.length, t.paint, width)
            .setLineSpacing(t.lineSpacingExtra, t.lineSpacingMultiplier).setIncludePad(false)
            .setBreakStrategy(t.breakStrategy).setHyphenationFrequency(t.hyphenationFrequency).build().lineCount
        if (all.isEmpty() || rows(all) <= lines) {
            t.text = all
            return
        }
        fun ended(part: String): CharSequence = if (more.isEmpty()) part else android.text.TextUtils.concat(part, "  ", more)
        t.text = SENTENCE_END.findAll(all).map { all.substring(0, it.range.last + 1) }.toList().asReversed()
            // Not when that is just a word or two of it.
            .firstOrNull { rows(ended(it)) <= lines && it.length > 35 && rows(it) * 2 >= lines }?.let(::ended)
            ?: run {
                val ends = Regex(" ").findAll(all).map { it.range.first }.toList()
                fun upTo(i: Int) = ended(all.substring(0, ends[i]).trimEnd(',', ';', ':', '.', '-', '–', ' ') + "…")
                // The most words that fit.
                var low = 0
                var high = ends.size - 1
                while (low < high) { val mid = (low + high + 1) / 2; if (rows(upTo(mid)) <= lines) low = mid else high = mid - 1 }
                if (ends.isEmpty()) all else upTo(low)
            }
    }

    /** The yellow IMDb box and the score beside it. */
    fun imdb(ui: Ui, score: Double): LinearLayout {
        val box = ui.hbox()
        box.gravity = Gravity.CENTER_VERTICAL
        val tag = ui.text("IMDb", 15, Color.BLACK, 800)
        tag.setPadding(ui.u(9), ui.u(3), ui.u(9), ui.u(3))
        tag.background = ui.round(Color.parseColor("#F5C518"), D.BADGE)
        box.addView(tag)
        box.addView(ui.text(String.format(Locale("tr", "TR"), "%.1f", score), 22, C.TEXT, 600), ui.ll(ui.wrap, ui.wrap, left = 12))
        return box
    }

    /** No colour in the picture: a calm slate, still clearly a button. */
    private const val SLATE = 0xFF6E7C96.toInt()
    /** The button of a film in cinemas (warm), and of one not out yet (blue): where their colours begin. */
    private const val IN_CINEMAS = 0xFFFF9A3C.toInt()
    private const val COMING = 0xFF8F7BFF.toInt()

    /**
     * "İzle": filled with the film's colour, white words. Chosen, it grows a little, a white rim
     * comes, it glows in the film's colour and a band of light passes over it once.
     */
    fun play(ui: Ui, ctx: Context, label: String, color: () -> Int): TextView {
        val b = ui.text(label, 26, Color.WHITE, 700)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(ui.u(44), 0, ui.u(50), 0)
        playMark(ui, b, true)
        b.compoundDrawablePadding = ui.u(14)
        b.setShadowLayer(ui.uf(6), 0f, ui.uf(1), Color.argb(90, 0, 0, 0))
        stylePlay(ui, b, color(), false)
        b.setOnFocusChangeListener { _, f ->
            stylePlay(ui, b, color(), f)
            ui.lift(b, f, D.GROW_CARD, 26)
            if (f && !Fx.held) b.post { Fx.shine(b, ui.uf(38)) }
        }
        return b
    }

    private fun playMark(ui: Ui, b: TextView, on: Boolean) {
        val icon = if (on) b.context.getDrawable(R.drawable.ic_play)?.mutate() else null
        icon?.setTint(Color.WHITE)
        icon?.setBounds(0, 0, ui.u(28), ui.u(28))
        b.setCompoundDrawables(icon, null, null, null)
    }

    /**
     * What [b] (made by [play]) says for [p]: [label], or for a film only in cinemas or not out yet its day
     * ([Cinemas]), without the play mark and in the cinemas' or the coming ones' own colours ([stylePlay]).
     */
    fun forFilm(ui: Ui, b: TextView, p: Pick, c: Int, label: String = "İzle") {
        val cinema = if (Cinemas.only(b.context, p)) Cinemas.state(p) else ""
        b.text = if (cinema.isEmpty()) label else Cinemas.words(p, cinema)
        cinema(ui, b, cinema)
        stylePlay(ui, b, c)
    }

    /** [b] stands for a film in cinemas ("now"), one not out yet ("soon"), or one to watch (""). */
    fun cinema(ui: Ui, b: TextView, state: String) {
        if (b.getTag(R.id.lexia_cinema) as? String ?: "" == state) return
        b.setTag(R.id.lexia_cinema, state)
        playMark(ui, b, state.isEmpty())
    }

    /**
     * Paints [b] (made by [play]) in [c]: again when the film's colour arrives or changes. The film's own
     * hue, as deep as white words need to be read on it (25 Aralık: on a yellow film they were lost).
     */
    fun stylePlay(ui: Ui, b: TextView, c: Int, focused: Boolean = b.isFocused) {
        val state = b.getTag(R.id.lexia_cinema) as? String ?: ""
        val base = if (state == "now") IN_CINEMAS else if (state == "soon") COMING else if (c == 0) SLATE else c
        val fill = when (state) {
            "now" -> ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT, IN_CINEMAS, 0xFFE8364F.toInt(), radius = 38)
            "soon" -> ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT, COMING, 0xFF3D8BFF.toInt(), radius = 38)
            else -> ui.gradient(
                GradientDrawable.Orientation.LEFT_RIGHT,
                FilmColor.underWhite(base, 3.3f), FilmColor.underWhite(base, 6.5f), radius = 38
            )
        }
        fill.setStroke(ui.u(if (focused) 3 else 2), if (focused) Color.argb(235, 255, 255, 255) else Color.argb(70, 255, 255, 255))
        b.background = fill
        glow(b, base)
    }

    /**
     * A round glass button with its name under it (Fragman, Detaylar). The whole cell takes the
     * remote; chosen, the circle turns white with a dark mark, grows and glows in the film's colour.
     */
    fun round(ui: Ui, ctx: Context, label: String, icon: Int, color: () -> Int): LinearLayout {
        val cell = ui.vbox()
        cell.gravity = Gravity.CENTER_HORIZONTAL
        cell.clipChildren = false
        cell.clipToPadding = false
        cell.isFocusable = true
        cell.isClickable = true
        cell.contentDescription = label
        val circle = FrameLayout(ctx)
        val img = ImageView(ctx)
        img.setImageResource(icon)
        circle.addView(img, ui.fl(ui.u(30), ui.u(30), Gravity.CENTER))
        cell.addView(circle, ui.ll(ui.u(76), ui.u(76)))
        val name = ui.text(label, 18, C.TEXT2, 600)
        name.gravity = Gravity.CENTER
        cell.addView(name, ui.ll(ui.wrap, ui.wrap, top = 10))
        val on = ui.round(Color.WHITE, 38)
        val off = ui.glass(Color.argb(70, 255, 255, 255), 38, 2, 1f)
        fun style(f: Boolean) {
            circle.background = if (f) on else off
            img.setColorFilter(if (f) C.INK else Color.WHITE)
            name.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) glow(circle, color().takeIf { it != 0 } ?: Color.WHITE)
        }
        style(false)
        cell.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(circle, f, D.GROW_SMALL, 20)
        }
        return cell
    }

    /** A [round] button's new name and mark ("Listeme ekle" → "Listemde"); the chosen colours stay. */
    fun relabel(cell: LinearLayout, label: String, icon: Int) {
        (cell.getChildAt(1) as? TextView)?.text = label
        ((cell.getChildAt(0) as? FrameLayout)?.getChildAt(0) as? ImageView)?.setImageResource(icon)
        cell.contentDescription = label
    }

    /** The shadow under a lifted view takes [c] (Android 9 and later). */
    fun glow(v: View, c: Int) {
        if (Fx.lite || android.os.Build.VERSION.SDK_INT < 28) return
        v.outlineSpotShadowColor = c
        v.outlineAmbientShadowColor = c
    }

    /** A thin ring in the film's colour, over a chosen round button of the top bar. */
    fun ring(ui: Ui, v: View, c: Int, on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 23) return
        if (!on || c == 0) {
            v.foreground = null
            return
        }
        val r = GradientDrawable()
        r.shape = GradientDrawable.OVAL
        r.setStroke(ui.u(3), Fx.blend(c, Color.WHITE, 0.15f))
        v.foreground = r
        glow(v, c)
    }

    /** The platform's logo on TMDB, and whether it keeps its own colours; null: its name is written. */
    fun platformLogo(name: String): Pair<String, Boolean>? {
        val n = name.lowercase(Locale.ROOT)
        return when {
            "netflix" in n -> "/wwemzKWzjKYJFfCeiB57q3r4Bcm.png" to true
            "disney" in n -> "/gJ8VX6JSu3ciXHuC2dDGAo2lvwM.png" to false
            "prime" in n || "amazon" in n -> "/ifhbNuuVnlwYy5oXA5VIb2YR8AZ.png" to false
            // Turkcell's TV+ is not Apple's: it showed Apple TV+'s logo (13 Aralık).
            "apple" in n -> "/4KAy34EHvRM25Ih8wb82AuGU7zJ.png" to false
            n == "max" || "hbo" in n -> "/nmU0UMDJB3dRRQSTUqawzF2Od1a.png" to false
            else -> moreLogos[name]?.let { it to false }
        }
    }

    /** The other platforms' logos (Exxen, TOD, Tabii, TV+…), from pick.json's "platform_logos". */
    @Volatile
    internal var moreLogos: Map<String, String> = emptyMap()

    /** The glass capsule a row of [segment]s sits in (Keşfet's top bar, the screens' tabs). */
    fun capsule(ui: Ui, row: LinearLayout) {
        row.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        row.background = ui.glass(Color.argb(30, 255, 255, 255), 32, 2, 0.9f)
    }

    /** One part of a [capsule]: the current one faintly lit, white with dark words while chosen. */
    fun segment(ui: Ui, label: String, current: Boolean, size: Int = 20): TextView {
        val b = ui.text(label, size, C.TEXT2, 600)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(ui.u(24), 0, ui.u(24), 0)
        fun style(f: Boolean) {
            b.background = when {
                f -> ui.round(Color.WHITE, 26)
                current -> ui.round(Color.argb(46, 255, 255, 255), 26)
                else -> null
            }
            b.setTextColor(if (f) C.INK else if (current) C.TEXT else C.TEXT2)
        }
        style(false)
        b.setOnFocusChangeListener { _, f -> style(f) }
        return b
    }
}
