package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Uygulama geçişi, as on Apple TV: the Home key twice brings up a glass strip with the six apps
 * last opened from LeXia, the latest first. OK opens one (it grows out of its tile), Back or the
 * Home key again closes the strip.
 */
object AppSwitcher {
    /** Held weakly: a strip left open on a page that closed must not keep that page in memory. */
    private var shown: java.lang.ref.WeakReference<View>? = null

    val isOpen get() = shown?.get()?.isAttachedToWindow == true

    fun close() {
        val v = shown?.get()
        shown = null
        if (v == null) return
        v.animate().alpha(0f).setDuration(D.FAST).withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
    }

    /** Shows the strip over [a]; [open] starts an app (from its tile). False when nothing was opened yet. */
    fun show(a: Activity, open: (AppEntry, View) -> Unit): Boolean {
        if (isOpen) { close(); return true }
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return false
        val prefs = Prefs(a)
        val used = prefs.usedAt()
        val apps = Apps.all(a).filter { (used[it.key] ?: 0L) > 0L && it.pkg != a.packageName }
            .sortedByDescending { used[it.key] ?: 0L }.take(6)
        if (apps.isEmpty()) return false
        val ui = Ui(a)
        val pm = a.packageManager

        val layer = FrameLayout(a)
        layer.setBackgroundColor(Color.argb(ui.dimAlpha(), 0, 0, 0))
        layer.isClickable = true

        val panel = ui.vbox()
        panel.clipChildren = false
        panel.clipToPadding = false
        panel.setPadding(ui.u(48), ui.u(30), ui.u(48), ui.u(40))
        panel.background = ui.glass(Color.argb(ui.panelAlpha(), 24, 24, 30), D.PANEL)
        panel.addView(ui.label("SON KULLANDIKLARIN"), ui.ll(ui.wrap, ui.wrap, left = 6, bottom = 22))

        val row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        val tw = 260
        val th = tw * 9 / 16
        var first: View? = null
        apps.forEachIndexed { i, app ->
            val col = ui.vbox()
            col.clipChildren = false
            col.gravity = Gravity.CENTER_HORIZONTAL
            val card = FrameLayout(a)
            card.isFocusable = true
            card.isClickable = true
            val banner = try { app.info.loadBanner(pm) } catch (e: Exception) { null }
            if (banner != null) {
                card.background = ui.round(Color.BLACK, D.CARD)
                val img = ImageView(a)
                img.setImageDrawable(banner)
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                card.addView(img, ui.fl(ui.match, ui.match))
            } else {
                Apps.iconCard(ui, card, app.key, try { app.info.loadIcon(pm) } catch (e: Exception) { null }, app.label, D.CARD, th)
            }
            card.clipToOutline = true
            val fx = Fx.decorate(ui, card, D.CARD)
            val name = ui.text(app.label, 19, C.TEXT2, 500)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            name.gravity = Gravity.CENTER
            card.setOnFocusChangeListener { _, f ->
                ui.lift(card, f, 1.1f, 30)
                fx(f)
                name.setTextColor(if (f) C.TEXT else C.TEXT2)
            }
            card.setOnClickListener {
                close()
                open(app, card)
            }
            card.setOnKeyListener { _, code, e ->
                when (code) {
                    KeyEvent.KEYCODE_BACK -> { if (e.action == KeyEvent.ACTION_UP) close(); true }
                    // The remote stays on the strip.
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> true
                    KeyEvent.KEYCODE_DPAD_LEFT -> i == 0
                    KeyEvent.KEYCODE_DPAD_RIGHT -> i == apps.size - 1
                    else -> false
                }
            }
            col.addView(card, ui.ll(ui.u(tw), ui.u(th)))
            col.addView(name, ui.ll(ui.u(tw), ui.wrap, top = 14))
            row.addView(col, ui.ll(ui.wrap, ui.wrap, right = if (i < apps.size - 1) 30 else 0))
            if (i == 0) first = card
        }
        panel.addView(row)
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = ui.u(70)
        layer.addView(panel, lp)
        layer.setOnClickListener { close() }
        root.addView(layer, ui.fl(ui.match, ui.match))
        shown = java.lang.ref.WeakReference(layer)

        layer.alpha = 0f
        panel.translationY = ui.uf(60)
        layer.animate().alpha(1f).setDuration(D.FAST).start()
        panel.animate().translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
        first?.post { first?.requestFocus() }
        return true
    }
}
