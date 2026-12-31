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
 * The look the film's words share on every page (31 Aralık): on the left, on the page's own ground; the logo (or the
 * name in white), a lime star with the score, "İzle" in lime and the other buttons as glass capsules beside it.
 */
internal object HomeLook {

    /** Dark from the right edge, where the words stand; nothing over the left of the picture. */
    fun rightShade(ui: Ui): GradientDrawable = ui.gradient(
        GradientDrawable.Orientation.RIGHT_LEFT,
        Color.argb(205, 0, 0, 0), Color.argb(150, 0, 0, 0), Color.argb(55, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0)
    )

    /** The film's name where it has no logo. ([c], the film's colour, no longer paints it.) */
    fun tintTitle(t: TextView, c: Int) {
        // A big name with no logo: white, close-set, with a soft edge for a bright picture (31 Aralık).
        val big = t.textSize >= t.resources.displayMetrics.widthPixels / 1920f * 44f
        if (big) {
            t.setShadowLayer(t.textSize * 0.2f, 0f, t.textSize * 0.03f, Color.argb(130, 0, 0, 0))
            fitLines(t)
        }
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

    /** A lime star and the IMDb score beside it, as on every poster. */
    fun imdb(ui: Ui, score: Double): LinearLayout {
        val box = ui.hbox()
        box.gravity = Gravity.CENTER_VERTICAL
        val star = ImageView(box.context)
        star.setImageResource(R.drawable.ic_star)
        star.setColorFilter(C.LIME)
        box.addView(star, ui.ll(ui.u(19), ui.u(19)))
        box.addView(ui.text(String.format(Locale("tr", "TR"), "%.1f", score), 21, C.LIME, 800), ui.ll(ui.wrap, ui.wrap, left = 7))
        return box
    }

    /** [v], as large as the screen, shows the film smaller, from the screen's top right corner (under [Shades.HOME]). */
    fun scene(v: View) {
        val size = v.resources.displayMetrics
        v.pivotX = size.widthPixels.toFloat()
        v.pivotY = 0f
        v.scaleX = SCENE
        v.scaleY = SCENE
    }
    const val SCENE = 844f / 1080f

    /** The small line over a film's name ("GÜNÜN FİLMİ", "DİZİ"), after the lime bars. */
    fun eyebrow(ui: Ui, words: String): TextView {
        val t = ui.text(words, 16, C.TEXT, 800)
        t.letterSpacing = 0.2f
        t.gravity = Gravity.CENTER_VERTICAL
        val bars = t.context.getDrawable(R.drawable.ic_bars)?.mutate()
        bars?.setBounds(0, 0, ui.u(27), ui.u(18))
        bars?.setTint(C.LIME)
        t.setCompoundDrawables(bars, null, null, null)
        t.compoundDrawablePadding = ui.u(14)
        t.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(170, 0, 0, 0))
        return t
    }

    /** The button of a film in cinemas (warm), and of one not out yet (blue): where their colours begin. */
    private const val IN_CINEMAS = 0xFFFF9A3C.toInt()
    private const val COMING = 0xFF8F7BFF.toInt()

    /**
     * "İzle": LeXia's lime, dark words (31 Aralık). Chosen, a white ring stands off it, it glows, grows a little
     * and a band of light passes over it once.
     */
    fun play(ui: Ui, ctx: Context, label: String, color: () -> Int): TextView {
        val b = ui.text(label, 22, C.ON_LIME, 800)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(ui.u(32), 0, ui.u(34), 0)
        playMark(ui, b, true)
        b.compoundDrawablePadding = ui.u(12)
        stylePlay(ui, b, color(), false)
        b.setOnFocusChangeListener { _, f ->
            stylePlay(ui, b, color(), f)
            ui.lift(b, f, D.GROW_ROW, 26)
            if (f && !Fx.held) b.post { Fx.shine(b, ui.uf(38)) }
        }
        return b
    }

    private fun playMark(ui: Ui, b: TextView, on: Boolean) {
        val icon = if (on) b.context.getDrawable(R.drawable.ic_play)?.mutate() else null
        icon?.setTint(C.ON_LIME)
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
     * Paints [b] (made by [play]): lime for something to watch, the cinemas' and the coming ones' own colours
     * for a film that cannot be watched yet. ([c], the film's colour, is no longer the button's.)
     */
    fun stylePlay(ui: Ui, b: TextView, c: Int, focused: Boolean = b.isFocused) {
        val state = b.getTag(R.id.lexia_cinema) as? String ?: ""
        b.background = when (state) {
            "now" -> ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT, IN_CINEMAS, 0xFFE8364F.toInt(), radius = 60)
            "soon" -> ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT, COMING, 0xFF3D8BFF.toInt(), radius = 60)
            else -> ui.round(C.LIME, 60)
        }
        b.setTextColor(if (state.isEmpty()) C.ON_LIME else Color.WHITE)
        b.foreground = if (focused) Ring(ui, 60) else null
        glow(b, when (state) { "now" -> IN_CINEMAS; "soon" -> COMING; else -> C.LIME })
    }

    /**
     * The remote's place: a white ring standing a little off what it is round. It draws past the view's own edge,
     * so the view's parents must let it (clipChildren off), as they do for a card that grows.
     */
    class Ring(ui: Ui, radius: Number) : android.graphics.drawable.Drawable() {
        private val off = ui.uf(7)
        private val round = ui.uf(radius)
        private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = ui.uf(4)
            color = Color.WHITE
        }
        private val at = android.graphics.RectF()

        override fun draw(canvas: android.graphics.Canvas) {
            at.set(bounds)
            at.inset(-off, -off)
            val r = minOf(round + off, at.height() / 2f)
            canvas.drawRoundRect(at, r, r, line)
        }

        override fun setAlpha(alpha: Int) { line.alpha = alpha }
        override fun setColorFilter(filter: android.graphics.ColorFilter?) { line.colorFilter = filter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * A glass capsule with a mark and its name (Fragman, Detaylar), beside "İzle". Chosen, it turns white with
     * dark words: two dark capsules with only a thin line between them hid where the remote was.
     */
    fun round(ui: Ui, ctx: Context, label: String, icon: Int, color: () -> Int): LinearLayout {
        val cell = ui.hbox()
        cell.gravity = Gravity.CENTER
        cell.isFocusable = true
        cell.isClickable = true
        cell.contentDescription = label
        cell.minimumHeight = ui.u(CAPSULE)
        cell.setPadding(ui.u(28), 0, ui.u(30), 0)
        val mark = FrameLayout(ctx)
        val img = ImageView(ctx)
        img.setImageResource(icon)
        mark.addView(img, ui.fl(ui.match, ui.match))
        cell.addView(mark, ui.ll(ui.u(25), ui.u(25)))
        val name = ui.text(label, 20, C.TEXT, 800)
        name.maxLines = 1
        cell.addView(name, ui.ll(ui.wrap, ui.wrap, left = 12))
        val on = ui.round(Color.WHITE, CAPSULE / 2)
        val off = ui.round(Color.argb(23, 255, 255, 255), CAPSULE / 2, 1, Color.argb(36, 255, 255, 255))
        fun style(f: Boolean) {
            cell.background = if (f) on else off
            // What is on (in the list, liked) keeps its mark in lime.
            img.setColorFilter(if (f) C.INK else if (cell.isSelected) C.LIME else C.TEXT)
            name.setTextColor(if (f) C.INK else C.TEXT)
        }
        style(false)
        cell.setTag(R.id.lexia_style, { style(cell.isFocused) })
        cell.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(cell, f, D.GROW_ROW, 20)
        }
        return cell
    }

    /** Only the mark of a [round] capsule, as a circle (its name is still said aloud). */
    fun markOnly(ui: Ui, cell: LinearLayout) {
        cell.getChildAt(1).visibility = View.GONE
        cell.setPadding(0, 0, 0, 0)
        cell.minimumWidth = ui.u(CAPSULE)
    }

    /**
     * The smaller row under a film's main buttons: what else can be done with it, each with its name (31 Aralık,
     * kullanıcı: marks alone did not say what they were). One dark strip holds them, so they read on any picture.
     */
    fun strip(ui: Ui): LinearLayout {
        val row = ui.hbox()
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        row.setPadding(ui.u(5), 0, ui.u(5), 0)
        row.background = ui.round(Color.argb(148, 11, 12, 14), SMALL / 2 + 5, 1, Color.argb(26, 255, 255, 255))
        return row
    }

    /** [round] as a part of the [strip]: smaller, with no glass of its own. */
    fun small(ui: Ui, cell: LinearLayout) {
        val name = cell.getChildAt(1) as TextView
        name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(18))
        name.typeface = ui.font(700)
        (name.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.u(9)
        cell.getChildAt(0).layoutParams.apply { width = ui.u(21); height = ui.u(21) }
        cell.minimumHeight = ui.u(SMALL)
        cell.setPadding(ui.u(17), 0, ui.u(19), 0)
        val own = cell.onFocusChangeListener
        val again = cell.getTag(R.id.lexia_style)
        val on = ui.round(Color.WHITE, SMALL / 2)
        fun ground() { cell.background = if (cell.isFocused) on else null }
        cell.setTag(R.id.lexia_style, {
            @Suppress("UNCHECKED_CAST") (again as? () -> Unit)?.invoke()
            ground()
        })
        cell.setOnFocusChangeListener { v, f -> own?.onFocusChange(v, f); ground() }
        ground()
    }
    private const val SMALL = 46

    /** The height of "İzle" and the capsules beside it. */
    const val CAPSULE = 66

    /** A [round] button's new name and mark ("Listeme ekle" → "Listemde"); the chosen colours stay. */
    fun relabel(cell: LinearLayout, label: String, icon: Int, on: Boolean = false) {
        cell.isSelected = on
        (cell.getChildAt(1) as? TextView)?.text = label
        ((cell.getChildAt(0) as? FrameLayout)?.getChildAt(0) as? ImageView)?.setImageResource(icon)
        cell.contentDescription = label
        @Suppress("UNCHECKED_CAST")
        (cell.getTag(R.id.lexia_style) as? () -> Unit)?.invoke()
    }

    /** The shadow under a lifted view takes [c] (Android 9 and later). */
    fun glow(v: View, c: Int) {
        if (Fx.lite || android.os.Build.VERSION.SDK_INT < 28) return
        v.outlineSpotShadowColor = c
        v.outlineAmbientShadowColor = c
    }

    /** A white ring off a chosen round button. */
    fun ring(ui: Ui, v: View, c: Int, on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 23) return
        if (!on || c == 0) {
            v.foreground = null
            return
        }
        v.foreground = Ring(ui, 60)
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

    /**
     * A choice over a list (31 Aralık): dark at rest, lime while it is [on], white with dark words under the remote.
     * [opens]: a list of choices comes, a small arrow after its words.
     */
    fun chip(ui: Ui, label: String, on: Boolean, opens: Boolean = false): TextView {
        val t = ui.text(label, 19, C.TEXT, 700)
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.isFocusable = true
        t.isClickable = true
        t.setPadding(ui.u(23), 0, ui.u(if (opens) 19 else 23), 0)
        val arrow = if (opens) t.context.getDrawable(R.drawable.ic_chevron_down)?.mutate()?.apply { setBounds(0, 0, ui.u(17), ui.u(17)) } else null
        t.compoundDrawablePadding = ui.u(9)
        t.setCompoundDrawables(null, null, arrow, null)
        val white = ui.round(Color.WHITE, CHIP / 2)
        val rest = if (on) ui.round(C.LIME, CHIP / 2) else ui.round(C.BUTTON, CHIP / 2, 1, C.LINE)
        fun style(f: Boolean) {
            t.background = if (f) white else rest
            val ink = if (f) C.INK else if (on) C.ON_LIME else C.TEXT
            t.setTextColor(ink)
            arrow?.setTint(ink)
        }
        style(false)
        t.setOnFocusChangeListener { v, f ->
            style(f)
            ui.lift(v, f, D.GROW_ROW, 12)
        }
        return t
    }

    const val CHIP = 52

    /**
     * A platform's [chip]: its logo in its own colours, dark on lime while chosen or on white under the remote, with
     * how many titles it has ([count]); and what lights it or puts it out.
     */
    fun platformChip(ui: Ui, a: android.app.Activity, name: String, on: Boolean, count: Int = 0): Pair<View, (Boolean) -> Unit> {
        val b = ui.hbox()
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.contentDescription = name
        val word = ui.text(name, 19, C.TEXT, 700)
        word.maxLines = 1
        b.addView(word, ui.ll(ui.wrap, ui.wrap))
        val logo = ImageView(a)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.adjustViewBounds = true
        logo.maxHeight = ui.u(24)
        logo.maxWidth = ui.u(104)
        logo.visibility = View.GONE
        b.addView(logo, ui.ll(ui.wrap, ui.wrap))
        val n = if (count > 0) ui.text("$count", 17, C.TEXT2, 700).also { b.addView(it, ui.ll(ui.wrap, ui.wrap, left = 11)) } else null
        b.minimumHeight = ui.u(CHIP)
        b.setPadding(ui.u(21), 0, ui.u(21), 0)
        val white = ui.round(Color.WHITE, CHIP / 2)
        val chosen = ui.round(C.LIME, CHIP / 2)
        val rest = ui.round(C.BUTTON, CHIP / 2, 1, C.LINE)
        var lit = on
        fun style(f: Boolean) {
            b.background = if (f) white else if (lit) chosen else rest
            val ink = if (f) C.INK else C.ON_LIME
            word.setTextColor(if (f || lit) ink else C.TEXT)
            n?.setTextColor(if (f || lit) ink else C.TEXT2)
            if (f || lit) logo.setColorFilter(ink, android.graphics.PorterDuff.Mode.SRC_IN) else logo.clearColorFilter()
        }
        style(false)
        PlatformMark.into(a, name, logo) { word.visibility = View.GONE }
        b.setOnFocusChangeListener { v, f ->
            style(f)
            ui.lift(v, f, D.GROW_ROW, 12)
        }
        return b to { now -> lit = now; style(b.isFocused) }
    }

    /** The glass capsule a row of [segment]s sits in (Keşfet's top bar, the screens' tabs). */
    fun capsule(ui: Ui, row: LinearLayout) {
        row.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        row.background = ui.round(C.BUTTON, 32, 1, C.LINE)
    }

    /** One part of a [capsule]: the current one lime, white with dark words while chosen. */
    fun segment(ui: Ui, label: String, current: Boolean, size: Int = 20): TextView {
        val b = ui.text(label, size, C.TEXT, 700)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(ui.u(24), 0, ui.u(24), 0)
        fun style(f: Boolean) {
            b.background = when {
                f -> ui.round(Color.WHITE, 26)
                current -> ui.round(C.LIME, 26)
                else -> null
            }
            b.setTextColor(if (f) C.INK else if (current) C.ON_LIME else C.TEXT)
        }
        style(false)
        b.setOnFocusChangeListener { _, f -> style(f) }
        return b
    }
}
