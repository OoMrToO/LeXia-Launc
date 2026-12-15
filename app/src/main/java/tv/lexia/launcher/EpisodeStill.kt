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

    /** Which picture an episode gets, from what is known. */
    fun kind(thumbnail: String, backdrop: String): Kind = when {
        thumbnail.isNotBlank() -> Kind.STILL
        backdrop.isNotBlank() -> Kind.BACKDROP
        else -> Kind.CARD
    }

    fun fill(
        a: Activity, ui: Ui, frame: FrameLayout, still: ImageView, width: Int,
        number: Int, thumbnail: String, backdrop: String, poster: String, accent: Int, radius: Float
    ) {
        when (kind(thumbnail, backdrop)) {
            Kind.STILL -> Img.load(a, "w300", thumbnail, width, still)
            Kind.BACKDROP -> {
                still.alpha = 0.5f
                Img.load(a, "w300", backdrop, width, still)
            }
            Kind.CARD -> {
                val base = if (accent != 0) accent else Color.rgb(70, 80, 120)
                frame.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Fx.blend(base, Color.BLACK, 0.35f), Fx.blend(base, Color.BLACK, 0.82f))
                ).apply { cornerRadius = radius }
                if (poster.isNotBlank()) {
                    still.alpha = 0.28f
                    Img.load(a, "w185", poster, width / 2, still)
                }
                // The film's light from a corner, over the poster.
                frame.addView(android.view.View(a).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(150, 0, 0, 0), Color.TRANSPARENT))
                }, FrameLayout.LayoutParams(-1, -1))
                if (number > 0) frame.addView(TextView(a).apply {
                    text = number.toString()
                    textSize = 54f
                    typeface = ui.cinemaFont()
                    setTextColor(Color.WHITE)
                    alpha = 0.92f
                    setShadowLayer(18f, 0f, 2f, Fx.blend(base, Color.BLACK, 0.4f))
                    setPadding(ui.u(20), 0, 0, ui.u(8))
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
            }
        }
    }
}
