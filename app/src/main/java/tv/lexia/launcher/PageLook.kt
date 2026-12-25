package tv.lexia.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The home screen's language (HomeLook) for the pages that have no film of their own: Uygulamalar,
 * Eklentiler, the Home button guide and the first-run guide. Behind them the home screen's film,
 * melted; its colour fills the main button; the other choices are round glass, named below.
 */
internal object PageLook {

    /** The film colour of the picture behind the page; 0 when there is none (a calm slate then). */
    fun tint(): Int = Fx.backdrop?.let { Fx.accent(it) } ?: 0

    /** The melted home screen (or a dark gradient), dark at the top and the bottom as Kütüphanem. */
    fun back(ui: Ui, ctx: Context, frame: FrameLayout) {
        val blur = Fx.backdrop
        frame.background = if (blur != null) {
            LayerDrawable(arrayOf(BitmapDrawable(ctx.resources, blur), ColorDrawable(Color.argb(ui.dimAlpha() + 50, 0, 0, 0))))
        } else {
            ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK)
        }
        val top = View(ctx)
        top.background = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Color.argb(170, 0, 0, 0), Color.TRANSPARENT)
        frame.addView(top, ui.fl(ui.match, ui.u(300), Gravity.TOP))
        val low = View(ctx)
        low.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(200, 0, 0, 0), Color.TRANSPARENT)
        frame.addView(low, ui.fl(ui.match, ui.u(360), Gravity.BOTTOM))
    }

    /**
     * The page's name as Kütüphanem's: a small label in the film's light, the name large and
     * bold, a line under it. Returns the head and that line.
     */
    fun head(ui: Ui, label: String, title: String, line: String = ""): Pair<LinearLayout, TextView> {
        val head = ui.vbox()
        head.clipChildren = false
        head.clipToPadding = false
        val c = tint()
        val small = ui.label(label, if (c == 0) C.TEXT3 else Fx.blend(c, Color.WHITE, 0.45f))
        head.addView(small, ui.ll(ui.wrap, ui.wrap))
        val big = ui.text(title, 54, C.TEXT, 800)
        big.letterSpacing = -0.02f
        HomeLook.tintTitle(big, c)
        head.addView(big, ui.ll(ui.wrap, ui.wrap, top = 8))
        val sub = ui.text(line, 22, C.TEXT2, 500)
        sub.setLineSpacing(0f, 1.2f)
        sub.maxWidth = ui.u(1300)
        if (line.isEmpty()) sub.visibility = View.GONE
        head.addView(sub, ui.ll(ui.wrap, ui.wrap, top = 10))
        return head to sub
    }

    /** The main choice, filled with the film's colour as "İzle", with its own mark ([icon]; 0: none). */
    fun main(ui: Ui, ctx: Context, label: String, icon: Int): TextView {
        val b = HomeLook.play(ui, ctx, label) { tint() }
        if (icon == 0) {
            b.setCompoundDrawables(null, null, null, null)
            b.setPadding(ui.u(50), 0, ui.u(50), 0)
        } else {
            val d = ctx.getDrawable(icon)?.mutate()
            d?.setTint(Color.WHITE)
            d?.setBounds(0, 0, ui.u(28), ui.u(28))
            b.setCompoundDrawables(d, null, null, null)
        }
        // (With a mark no least width: the word would stand in the middle and leave its mark at the edge.)
        if (icon == 0) b.minWidth = ui.u(260)
        return b
    }

    /** One of the other choices: round glass with its name below, as Fragman and Detaylar. */
    fun round(ui: Ui, ctx: Context, label: String, icon: Int): LinearLayout =
        HomeLook.round(ui, ctx, label, icon) { tint() }

    /** A row for [main] and [round]s: the round ones a little apart, the main one at their height. */
    fun buttons(ui: Ui): LinearLayout {
        val row = ui.hbox()
        row.gravity = Gravity.TOP
        row.clipChildren = false
        row.clipToPadding = false
        return row
    }

    /** Adds [v] to a [buttons] row: the main button as tall as the circles, the others spaced. */
    fun add(ui: Ui, row: LinearLayout, v: View) {
        if (v is TextView) row.addView(v, ui.ll(ui.wrap, ui.u(76), right = 34))
        else row.addView(v, ui.ll(ui.wrap, ui.wrap, right = 30))
    }
}
