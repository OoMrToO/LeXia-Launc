package tv.lexia.launcher

import android.graphics.Color
import android.graphics.PorterDuff
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** What stands on a poster on every page (31 Aralık): the score at its top left, a mark at its top right, a lime word at its foot. */
internal object Badges {
    /** What the round mark carries, to be found and taken off again. */
    const val CORNER = "corner"
    private val tr = Locale("tr", "TR")

    /** "★ 7,3"; nothing for a film without a score. */
    fun score(ui: Ui, card: FrameLayout, p: Pick) {
        if (p.imdb <= 0) return
        val t = ui.text(String.format(tr, "%.1f", p.imdb), 17, C.TEXT, 800)
        t.includeFontPadding = false
        t.gravity = Gravity.CENTER_VERTICAL
        val star = card.context.getDrawable(R.drawable.ic_star)?.mutate()
        star?.setTint(C.STAR)
        star?.setBounds(0, 0, ui.u(15), ui.u(15))
        t.setCompoundDrawables(star, null, null, null)
        t.compoundDrawablePadding = ui.u(7)
        t.setPadding(ui.u(12), 0, ui.u(11), 0)
        t.background = ui.round(Color.argb(190, 19, 21, 25), 10)
        card.addView(t, ui.fl(ui.wrap, ui.u(34), Gravity.TOP or Gravity.START).apply { setMargins(ui.u(12), ui.u(12), 0, 0) })
    }

    /** A lime word at the card's foot ("2 Ocak", "Sende var"), or at its top right ([top]). */
    fun tag(ui: Ui, card: FrameLayout, text: String, top: Boolean = false) {
        val t = ui.text(text, 16, C.ON_LIME, 800)
        t.includeFontPadding = false
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.setPadding(ui.u(12), 0, ui.u(12), 0)
        t.background = ui.round(C.LIME, 10)
        card.addView(t, ui.fl(ui.wrap, ui.u(32), if (top) Gravity.TOP or Gravity.END else Gravity.BOTTOM or Gravity.START).apply {
            setMargins(ui.u(12), ui.u(12), ui.u(12), ui.u(12))
        })
    }

    /**
     * The words under a poster [wide] wide: its name and a line. In a "çok izlenen" row its place stands before them,
     * up over the poster's corner ([RankMark]).
     */
    fun caption(ui: Ui, col: LinearLayout, wide: Int, title: TextView, sub: TextView, rank: Int = 0) {
        if (rank <= 0) {
            col.addView(title, ui.ll(ui.u(wide), ui.wrap, top = 15))
            col.addView(sub, ui.ll(ui.u(wide), ui.wrap, top = 3))
            return
        }
        val line = ui.hbox()
        line.clipChildren = false
        line.clipToPadding = false
        line.addView(RankMark(col.context, ui, rank), ui.ll(ui.wrap, ui.wrap, right = 14, left = 2))
        // Less room beside the figure, and the row says already whether they are films or series.
        sub.text = sub.text.toString().let { t -> if (t.startsWith("Sinemada")) "Sinemada" else t.replace(Regex("  ·  (Film|Dizi)(?=  ·  |$)"), "") }
        val words = ui.vbox()
        words.addView(title, ui.ll(ui.match, ui.wrap, top = 15))
        words.addView(sub, ui.ll(ui.match, ui.wrap, top = 3))
        line.addView(words, ui.ll(0, ui.wrap, weight = 1f))
        col.addView(line, ui.ll(ui.u(wide), ui.wrap))
    }

    /** A small round mark at the card's top right. */
    fun corner(ui: Ui, card: FrameLayout, icon: Int, tone: Int) {
        val i = ImageView(card.context)
        i.setImageResource(icon)
        i.setColorFilter(tone, PorterDuff.Mode.SRC_IN)
        ui.u(9).let { i.setPadding(it, it, it, it) }
        i.background = ui.round(Color.argb(190, 19, 21, 25), 19)
        i.setTag(R.id.lexia_mark, CORNER)
        card.addView(i, ui.fl(ui.u(38), ui.u(38), Gravity.TOP or Gravity.END).apply { setMargins(0, ui.u(11), ui.u(11), 0) })
    }

    /** "2026  ·  Film  ·  2 sa 53 dk", "2024  ·  Dizi  ·  3 sezon". */
    fun facts(p: Pick): String = listOf(
        p.year, if (p.isSeries) "Dizi" else "Film",
        if (p.isSeries) (if (p.seasons > 0) "${p.seasons} sezon" else "") else if (p.runtime > 0) lengthText(p.runtime) else ""
    ).filter { it.isNotEmpty() }.joinToString("  ·  ")

    /** A platform's colours for its tile: deep, then lighter (as its badge, Ui.setWhere). */
    fun platform(name: String): Pair<Int, Int> {
        val n = name.lowercase(Locale.ROOT)
        fun c(a: String, b: String) = Color.parseColor(a) to Color.parseColor(b)
        return when {
            "netflix" in n -> c("#3D0306", "#E50914")
            "disney" in n -> c("#06123F", "#113CCF")
            "prime" in n || "amazon" in n -> c("#00283A", "#00A8E1")
            "apple" in n || n == "tv+" -> c("#1A1A1C", "#5E5E66")
            "max" == n || "hbo" in n -> c("#020B3D", "#002BE7")
            "mubi" in n -> c("#0E0E0E", "#3A3A3A")
            "crunchyroll" in n -> c("#4A1D06", "#F47521")
            "exxen" in n -> c("#3D3000", "#E0B400")
            "tod" == n -> c("#1E0B40", "#6C2BD9")
            "blutv" in n -> c("#002A4A", "#0091FF")
            "gain" in n -> c("#2B0A26", "#C2187A")
            "tabii" in n -> c("#06302A", "#14A38B")
            else -> c("#1F1A40", "#8A6CFF")
        }
    }
}
