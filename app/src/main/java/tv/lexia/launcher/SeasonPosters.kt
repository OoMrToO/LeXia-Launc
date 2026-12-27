package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Sezon afişleri (27 Aralık, NuvioTV 0a35557e'nin LeXia karşılığı): on a series page each season stands under
 * its own poster, the one whose episodes are shown bright with a line in the film's colour, the others quieter.
 * The posters come with the series' record the page asks for anyway ([MediaAddonRepository.tmdbShowFacts]):
 * nothing more is fetched before the row is drawn. Without them the page keeps its names in a capsule.
 */
internal class SeasonPosters(
    private val a: Activity,
    private val ui: Ui,
    private val row: LinearLayout,
    private val colour: () -> Int
) {
    private class Card(val box: FrameLayout, val name: TextView, val line: View)

    private val cards = LinkedHashMap<Int, Card>()

    /** Draws the row: [posters] by season, [poster] (the series' own) where a season has none. */
    fun fill(seasons: List<Int>, posters: Map<Int, String>, poster: String, chosen: Int, focused: (View) -> Unit, choose: (Int) -> Unit) {
        row.removeAllViews()
        cards.clear()
        row.gravity = android.view.Gravity.TOP
        for (number in seasons) {
            val box = FrameLayout(a)
            box.isFocusable = true
            box.isClickable = true
            box.tag = "season:$number"
            box.contentDescription = name(number)
            box.background = ui.round(C.CARD, D.CARD)
            box.clipToOutline = true
            val img = ImageView(a)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            box.addView(img, ui.fl(ui.match, ui.match))
            picture(img, posters[number].orEmpty(), poster)
            val fx = Fx.decorate(ui, box, D.CARD)
            val name = ui.text(name(number), 18, C.TEXT, 600)
            name.gravity = android.view.Gravity.CENTER
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            val line = View(a)
            val card = Card(box, name, line)
            cards[number] = card
            box.setOnFocusChangeListener { v, f ->
                ui.lift(v, f, 1.08f, 30)
                fx(f)
                quiet(card, number == shown, f, true)
                if (f) focused(v)
            }
            box.setOnClickListener { choose(number) }
            val col = ui.vbox()
            col.clipChildren = false
            col.gravity = android.view.Gravity.CENTER_HORIZONTAL
            col.addView(box, ui.ll(ui.u(WIDTH), ui.u(HEIGHT)))
            col.addView(name, ui.ll(ui.u(WIDTH), ui.wrap, top = 12))
            col.addView(line, ui.ll(ui.u(44), ui.u(4), top = 8))
            col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 24)
            row.addView(col)
        }
        show(chosen, false)
    }

    private var shown = -1

    /** [number]'s episodes are the ones on the page now: nothing is drawn anew, the remote stays where it is. */
    fun show(number: Int, moving: Boolean = true) {
        shown = number
        for ((n, card) in cards) {
            card.line.background = GradientDrawable().apply { cornerRadius = ui.uf(2); setColor(colour()) }
            quiet(card, n == number, card.box.isFocused, moving)
        }
    }

    private fun quiet(card: Card, current: Boolean, focused: Boolean, moving: Boolean) {
        val picture = if (current || focused) 1f else 0.5f
        val words = if (current || focused) 1f else 0.65f
        val line = if (current) 1f else 0f
        val img = card.box.getChildAt(0)
        if (moving && !Fx.lite) {
            img.animate().alpha(picture).setDuration(D.FAST).start()
            card.name.animate().alpha(words).setDuration(D.FAST).start()
            card.line.animate().alpha(line).setDuration(D.FAST).start()
        } else {
            for ((v, to) in listOf(img to picture, card.name to words, card.line to line)) {
                v.animate().cancel()
                v.alpha = to
            }
        }
    }

    /** The season's poster; one that does not come (or there is none): the series' own. */
    private fun picture(img: ImageView, own: String, series: String) {
        val first = own.ifBlank { series }
        Img.load(a, "w342", first, ui.u(WIDTH), img) { ok ->
            if (ok || a.isFinishing || a.isDestroyed) return@load
            img.setImageDrawable(null)
            if (series.isNotBlank() && first != series) picture(img, "", series)
        }
    }

    companion object {
        private const val WIDTH = 140
        private const val HEIGHT = 210

        fun name(number: Int) = if (number > 0) "$number. Sezon" else "Özel bölümler"

        /** Whether the row is worth posters: at least two of the [seasons] have one of their own. */
        fun worth(seasons: List<Int>, posters: Map<Int, String>) =
            seasons.mapNotNull { posters[it]?.takeIf(String::isNotBlank) }.distinct().size >= 2
    }
}
