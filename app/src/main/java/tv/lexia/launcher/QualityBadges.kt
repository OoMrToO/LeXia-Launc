package tv.lexia.launcher

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A source's quality as small icon badges ("4K UHD", "BLU-RAY", "HDR", "DTS-HD 5.1", "HEVC H.265"),
 * each in its own colour (user's choice, 17 Aralık). Laid out in one line; a badge that does not fit
 * whole is left out, never cut. On a chosen (white) card the colours turn dark ([chosen]).
 */
internal class QualityBadges(
    context: Context,
    private val ui: Ui,
    badges: List<Badge>,
    /** Pixels of one unit (dp on the source page, the 1920 grid on the film page). */
    private val unit: Float,
    /** Size of the main word, in units; the icon and the small word follow it. */
    textSize: Float,
    private val gap: Float = 7f
) : ViewGroup(context) {

    enum class Tint(val idle: Int, val chosen: Int) {
        GOLD(0xFFF5CF5A.toInt(), 0xFF9A6A00.toInt()),
        VIOLET(0xFFC9A8FF.toInt(), 0xFF6A3FC0.toInt()),
        BLUE(0xFF7FB2FF.toInt(), 0xFF1F5FC9.toInt()),
        SUN(0xFFFFE27A.toInt(), 0xFFA27100.toInt()),
        ORANGE(0xFFFFA25C.toInt(), 0xFFB2500C.toInt()),
        GREEN(0xFF7EE0A1.toInt(), 0xFF13804A.toInt()),
        PLAIN(0xFFE9ECF2.toInt(), 0xFF2A2E38.toInt())
    }

    /** [dim]: what this TV cannot show or play well; soft, with a small orange "!" beside it. */
    class Badge(val icon: Int, val word: String, val small: String, val tint: Tint, val dim: Boolean = false) {
        fun dimmed(on: Boolean) = if (on == dim) this else Badge(icon, word, small, tint, on)
    }

    private val parts = ArrayList<Triple<ImageView, List<TextView>, Tint>>()

    init {
        clipChildren = false
        for (b in badges) {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val icon = ImageView(context).apply {
                setImageResource(b.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val iconSize = px(textSize * 1.2f)
            box.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize).apply { rightMargin = px(textSize * 0.26f) })
            val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val texts = ArrayList<TextView>()
            // Its own width, not the column's (TV photo, 21 Aralık: "1080p" stood as "108" and "4K" as
            // "4": a vertical column's default makes a child as wide as the column, here "FULL HD"'s).
            words.addView(word(b.word, textSize, 800, 0.01f).also { texts.add(it) }, LinearLayout.LayoutParams(-2, -2))
            if (b.small.isNotEmpty()) words.addView(
                // Read from the sofa (26 Aralık; it was less than half the word). The room between the two is in the letters' own.
                word(b.small, (textSize * 0.58f).coerceAtLeast(6.5f), 800, 0.08f).also { texts.add(it) },
                LinearLayout.LayoutParams(-2, -2)
            )
            box.addView(words)
            if (b.dim) {
                words.alpha = 0.4f
                icon.alpha = 0.4f
                val mark = px(textSize * 0.95f)
                box.addView(TextView(context).apply {
                    text = "!"
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * 0.65f * unit)
                    typeface = ui.font(800)
                    setTextColor(0xFF111111.toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(0xFFFF8A70.toInt())
                    }
                }, LinearLayout.LayoutParams(mark, mark).apply { leftMargin = px(textSize * 0.25f) })
            }
            addView(box)
            parts.add(Triple(icon, texts, b.tint))
        }
        chosen(false)
    }

    private fun px(units: Float) = Math.round(units * unit)

    private fun word(s: String, size: Float, weight: Int, spacing: Float) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * unit)
        typeface = ui.font(weight)
        letterSpacing = spacing
        // The dot of "İ" ("ORİJİNAL") stands above the letters: keep the room for it, else none.
        includeFontPadding = s.any { it in "İÖÜĞÂ" }
        maxLines = 1
    }

    /** White card: dark colours; dark glass: bright ones. */
    fun chosen(on: Boolean) {
        for ((icon, texts, tint) in parts) {
            val c = if (on) tint.chosen else tint.idle
            icon.setColorFilter(c)
            texts.forEach { it.setTextColor(c) }
            // What this TV cannot do stays soft, but on white it was too faint to read (31 Aralık).
            if (icon.alpha < 1f) {
                icon.alpha = if (on) 0.7f else 0.4f
                (texts.firstOrNull()?.parent as? View)?.alpha = icon.alpha
            }
        }
    }

    val isEmpty: Boolean get() = parts.isEmpty()

    /** How many badges fit whole on the last measure. */
    private var fits = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        // On glass (a poster's corner) it has a padding: left out of the count, it cut both ends (TV photo, 22 Aralık: "DOLB").
        val padX = paddingLeft + paddingRight
        val room = if (mode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(widthMeasureSpec) - padX
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var x = 0
        var tall = 0
        val before = fits
        fits = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(free, free)
            val start = if (fits == 0) 0 else x + px(gap)
            if (fits == i && start + c.measuredWidth <= room) {
                x = start + c.measuredWidth
                tall = maxOf(tall, c.measuredHeight)
                fits++
            }
        }
        if (fits != before) invalidate()
        val w = if (mode == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else x + padX
        setMeasuredDimension(w, resolveSize(tall + paddingTop + paddingBottom, heightMeasureSpec))
    }

    /**
     * Those left out are not drawn either: empty as they are laid out, nothing cuts them off here ([clipChildren]) and
     * they all stood in the corner, over one another and the first badge (26 Aralık, the source page's tiles).
     */
    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long): Boolean =
        indexOfChild(child) < fits && super.drawChild(canvas, child, drawingTime)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = paddingLeft
        val h = b - t - paddingTop - paddingBottom
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            // Left out: laid out empty (no visibility change, which would ask for another layout).
            if (i >= fits) { c.layout(0, 0, 0, 0); continue }
            val y = paddingTop + (h - c.measuredHeight) / 2
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + px(gap)
        }
    }

    companion object {
        /** "4K UHD", "1080p FULL HD", "720p HD": the picture class; null when the source does not say. */
        fun picture(t: StreamTags): Badge? = when {
            t.resolution > 0 -> screen(t.resolutionName)
            else -> null
        }

        /**
         * A picture class by its name, with the small word that belongs to it and no other (kullanıcı, 28 Aralık:
         * "yanlış yazım istemiyorum, özellikle bu kalite logoları"): 2K stood as "1440p FULL HD".
         */
        fun screen(name: String): Badge? = when (name) {
            "" -> null
            "8K", "4K" -> Badge(R.drawable.ic_q_screen, name, "UHD", Tint.GOLD)
            "2K" -> Badge(R.drawable.ic_q_screen, name, "QHD", Tint.VIOLET)
            "1080p" -> Badge(R.drawable.ic_q_screen, name, "FULL HD", Tint.VIOLET)
            "720p" -> Badge(R.drawable.ic_q_screen, name, "HD", Tint.PLAIN)
            else -> Badge(R.drawable.ic_q_screen, name, "", Tint.PLAIN)
        }

        fun hdr(t: StreamTags): Badge? = when (t.hdr) {
            "Dolby Vision" -> Badge(R.drawable.ic_q_dv, "DOLBY", "VISION", Tint.SUN)
            "HDR10+" -> Badge(R.drawable.ic_q_sun, "HDR10+", "", Tint.SUN)
            "HDR" -> Badge(R.drawable.ic_q_sun, "HDR", "", Tint.SUN)
            "HLG" -> Badge(R.drawable.ic_q_sun, "HLG", "", Tint.SUN)
            else -> null
        }

        fun disc(t: StreamTags): Badge? = when (t.source) {
            "REMUX" -> Badge(R.drawable.ic_q_remux, "REMUX", "", Tint.BLUE)
            "BluRay" -> Badge(R.drawable.ic_q_disc, "BLU-RAY", "", Tint.BLUE)
            "WEB-DL" -> Badge(R.drawable.ic_q_web, "WEB-DL", "", Tint.BLUE)
            "WEBRip" -> Badge(R.drawable.ic_q_web, "WEBRIP", "", Tint.BLUE)
            "HDTV" -> Badge(R.drawable.ic_q_screen, "HDTV", "", Tint.BLUE)
            "DVD" -> Badge(R.drawable.ic_q_disc, "DVD", "", Tint.BLUE)
            else -> null
        }

        fun sound(t: StreamTags): Badge? {
            val word = when (t.audio) {
                "Atmos" -> "ATMOS"
                "TrueHD" -> "TRUEHD"
                "DTS-HD" -> "DTS-HD"
                "DTS" -> "DTS"
                "Dolby Digital+" -> "DD+"
                "Dolby Digital" -> "DD"
                "AAC" -> "AAC"
                else -> return null
            }
            val small = when {
                t.channels.isNotEmpty() -> t.channels
                t.audio == "Atmos" || t.audio == "TrueHD" -> "DOLBY"
                else -> ""
            }
            return Badge(if (word == "ATMOS" || word == "TRUEHD") R.drawable.ic_q_dv else R.drawable.ic_q_wave, word, small, Tint.ORANGE)
        }

        fun codec(t: StreamTags): Badge? = when (t.codec) {
            "HEVC" -> Badge(R.drawable.ic_q_chip, "HEVC", "H.265", Tint.GREEN)
            "AV1" -> Badge(R.drawable.ic_q_chip, "AV1", "", Tint.GREEN)
            "H.264" -> Badge(R.drawable.ic_q_chip, "AVC", "H.264", Tint.GREEN)
            else -> null
        }

        fun bits(t: StreamTags): Badge? = if (t.tenBit) Badge(R.drawable.ic_q_bit, "10-BIT", "", Tint.PLAIN) else null

        /** "TR DUBLAJ" / "TR ALTYAZI". */
        fun turkish(dubbed: Boolean, subtitled: Boolean): Badge? = when {
            dubbed -> Badge(R.drawable.ic_q_talk, "TR", "DUBLAJ", Tint.PLAIN)
            subtitled -> Badge(R.drawable.ic_q_talk, "TR", "ALTYAZI", Tint.PLAIN)
            else -> null
        }

        /** Everything but the picture class, most telling first (the small line of a source tile). */
        fun rest(t: StreamTags, tv: TvAbility.Ability? = null): List<Badge> =
            listOfNotNull(hdr(t, tv), disc(t), sound(t, tv), codec(t, tv), bits(t))

        /** What this TV cannot show (Dolby Vision without HDR10 under it): dim. As [StreamTags.troubleOn]. */
        fun hdr(t: StreamTags, tv: TvAbility.Ability?): Badge? =
            hdr(t)?.dimmed(tv != null && t.hdr == "Dolby Vision" && !t.hdrFallback && !tv.dolbyVision)

        /** Sound this TV may not play (DTS, TrueHD...): dim. */
        fun sound(t: StreamTags, tv: TvAbility.Ability?): Badge? =
            sound(t)?.dimmed(tv != null && t.soundKind.isNotEmpty() && !tv.sound.plays(t.soundKind))

        /** A picture this TV may stutter on (HEVC/AV1 without the chip for it): dim. */
        fun codec(t: StreamTags, tv: TvAbility.Ability?): Badge? =
            codec(t)?.dimmed(tv != null && ((t.codec == "AV1" && !tv.av1) || (t.codec == "HEVC" && !tv.hevc)))
    }
}
