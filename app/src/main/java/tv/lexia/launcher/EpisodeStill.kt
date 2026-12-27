package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * The picture of an episode card (TV, 15 Aralık: a series out today, "bölümlerden resimler fena
 * olmazdı, böyle tuhaf kaçıyor"). TMDB gives an episode its picture hours or days after it airs;
 * until then: the series' wide picture, dimmed; and when it has none either, a title card: the
 * film's colour, its poster as a faint texture, the episode's number in the cinema type. Never an
 * empty box.
 */
internal object EpisodeStill {
    enum class Kind { STILL, BACKDROP, CARD }

    /** Enough for the widest card (the source page's, 512 px on a Full HD screen; w300 was stretched there). */
    private const val SIZE = "w780"

    /** Which picture an episode gets, from what is known. */
    fun kind(thumbnail: String, backdrop: String): Kind = when {
        thumbnail.isNotBlank() -> Kind.STILL
        backdrop.isNotBlank() -> Kind.BACKDROP
        else -> Kind.CARD
    }

    fun fill(
        a: Activity, ui: Ui, frame: FrameLayout, still: ImageView, width: Int,
        number: Int, thumbnail: String, backdrop: String, poster: String, accent: Int, radius: Float,
        /** Where else a picture of its own may be ([SpareStills]); asked only when there is none here. */
        spare: ((then: (String) -> Unit) -> Unit)? = null
    ) {
        val kind = kind(thumbnail, backdrop)
        when (kind) {
            // An add-on's picture address that leads nowhere (16 Aralık, TV: a new series' episodes
            // were empty boxes; the add-on gives an address before the picture exists): the
            // series' picture instead.
            Kind.STILL -> Img.load(a, SIZE, thumbnail, width, still) { ok ->
                if (!ok && !a.isFinishing && !a.isDestroyed) {
                    still.setImageDrawable(null)
                    fill(a, ui, frame, still, width, number, "", backdrop, poster, accent, radius, spare)
                }
            }
            Kind.BACKDROP -> {
                still.alpha = DIM
                Img.load(a, SIZE, backdrop, width, still) { ok ->
                    if (!ok && !a.isFinishing && !a.isDestroyed) {
                        still.setImageDrawable(null)
                        fill(a, ui, frame, still, width, number, "", "", poster, accent, radius)
                    }
                }
                // The same picture on every card: its number tells them apart.
                numberOn(a, ui, frame, number, accent)
            }
            Kind.CARD -> {
                val base = if (accent != 0) accent else Color.rgb(70, 80, 120)
                frame.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Fx.blend(base, Color.BLACK, 0.35f), Fx.blend(base, Color.BLACK, 0.82f))
                ).apply { cornerRadius = radius }
                if (poster.isNotBlank()) {
                    still.alpha = FAINT
                    Img.load(a, "w342", poster, width, still) { ok -> if (!ok) still.setImageDrawable(null) }
                }
                // The film's light from a corner, over the poster.
                frame.addView(android.view.View(a).apply {
                    tag = SHADE
                    background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(150, 0, 0, 0), Color.TRANSPARENT))
                }, FrameLayout.LayoutParams(-1, -1))
                numberOn(a, ui, frame, number, base)
            }
        }
        if (kind != Kind.STILL) spare?.invoke { picture ->
            // Over what stands there; the number and the shade go with the picture's coming.
            if (!a.isFinishing && !a.isDestroyed) Img.load(a, SIZE, picture, width, still, over = true) { ok ->
                if (a.isFinishing || a.isDestroyed) return@load
                if (ok) {
                    for (t in arrayOf(NUMBER, SHADE)) frame.findViewWithTag<android.view.View>(t)?.let { frame.removeView(it) }
                    // (An episode already watched is dimmed by its page: that stays.)
                    if (still.alpha == DIM || still.alpha == FAINT) still.alpha = 1f
                } else fill(a, ui, frame, still, width, number, "", backdrop, poster, accent, radius)
            }
        }
    }

    /** The episode's number, large, in the cinema type, at the card's lower left; once a card. */
    private fun numberOn(a: Activity, ui: Ui, frame: FrameLayout, number: Int, accent: Int) {
        if (number <= 0 || frame.findViewWithTag<android.view.View>(NUMBER) != null) return
        val base = if (accent != 0) accent else Color.rgb(70, 80, 120)
        frame.addView(TextView(a).apply {
            tag = NUMBER
            text = number.toString()
            textSize = 54f
            typeface = ui.cinemaFont()
            setTextColor(Color.WHITE)
            alpha = 0.92f
            setShadowLayer(18f, 0f, 2f, Fx.blend(base, Color.BLACK, 0.4f))
            setPadding(ui.u(20), 0, 0, ui.u(8))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
    }

    private const val NUMBER = "episode-number"
    private const val SHADE = "episode-shade"
    private const val DIM = 0.5f
    private const val FAINT = 0.28f
}
