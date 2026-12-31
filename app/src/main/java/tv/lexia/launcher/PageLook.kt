package tv.lexia.launcher

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The home screen's language (HomeLook) for the pages that have no film of their own: Uygulamalar,
 * Eklentiler, the Home button guide and the first-run guide. The dark ground, a lime-stopped name
 * on the left, the main choice in lime, the others glass.
 */
internal object PageLook {

    /** The light of these pages: LeXia's lime (31 Aralık; the colour of the film left behind until then). */
    fun tint(): Int = C.LIME

    /** The pages' shared dark ground ([Ui.ground]). */
    fun back(ui: Ui, frame: FrameLayout) { frame.background = ui.ground() }

    /** The page's name with its lime stop, a small label over it and a line under it. Returns the head and that line. */
    fun head(ui: Ui, label: String, title: String, line: String = ""): Pair<LinearLayout, TextView> {
        val head = ui.vbox()
        head.clipChildren = false
        head.clipToPadding = false
        head.addView(HomeLook.eyebrow(ui, label), ui.ll(ui.wrap, ui.wrap))
        head.addView(ui.heading(title, 54), ui.ll(ui.wrap, ui.wrap, top = 10))
        val sub = ui.text(line, 22, C.TEXT2, 500)
        sub.setLineSpacing(0f, 1.2f)
        sub.maxWidth = ui.u(1300)
        if (line.isEmpty()) sub.visibility = View.GONE
        head.addView(sub, ui.ll(ui.wrap, ui.wrap, top = 12))
        return head to sub
    }

    /** The main choice, in lime as "İzle", with its own mark ([icon]; 0: none). */
    fun main(ui: Ui, ctx: Context, label: String, icon: Int): TextView {
        val b = HomeLook.play(ui, ctx, label) { tint() }
        if (icon == 0) {
            b.setCompoundDrawables(null, null, null, null)
            b.setPadding(ui.u(50), 0, ui.u(50), 0)
        } else {
            val d = ctx.getDrawable(icon)?.mutate()
            d?.setTint(C.ON_LIME)
            d?.setBounds(0, 0, ui.u(28), ui.u(28))
            b.setCompoundDrawables(d, null, null, null)
        }
        // (With a mark no least width: the word would stand in the middle and leave its mark at the edge.)
        if (icon == 0) b.minWidth = ui.u(260)
        return b
    }

    /** One of the other choices: a glass capsule with its mark and name, as Fragman and Detaylar. */
    fun round(ui: Ui, ctx: Context, label: String, icon: Int): LinearLayout =
        HomeLook.round(ui, ctx, label, icon) { tint() }

    /** A row for [main] and [round]s. */
    fun buttons(ui: Ui): LinearLayout {
        val row = ui.hbox()
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        return row
    }

    /** Adds [v] to a [buttons] row, all of one height. */
    fun add(ui: Ui, row: LinearLayout, v: View) {
        if (v is TextView) row.addView(v, ui.ll(ui.wrap, ui.u(HomeLook.CAPSULE), right = 14))
        else row.addView(v, ui.ll(ui.wrap, ui.wrap, right = 14))
    }
}
