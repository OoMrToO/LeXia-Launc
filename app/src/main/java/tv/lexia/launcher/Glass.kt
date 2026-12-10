package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * LeXia's small messages ("Listeme eklendi", "Yedeklendi"): a frosted glass strip that rises at the
 * bottom of the screen and fades, instead of Android's grey box. Without a screen of ours to show
 * it on (a service, a closing screen), Android's own message is used.
 */
object Glass {
    private var shown: WeakReference<View>? = null

    fun toast(ctx: Context, text: CharSequence, long: Boolean = false, force: Boolean = false) {
        // Sinema modu: while a film plays, LeXia says nothing from behind it (only what the player
        // screen itself asks for, and the sleep warning, get through).
        if (!force && com.nuvio.tv.LeXiaCinema.quiet && ctx !is PlayerActivity) return
        val a = ctx as? Activity
        val root = a?.takeIf { !it.isFinishing && !it.isDestroyed }?.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout
        if (a == null || root == null || !a.hasWindowFocus() && !root.isAttachedToWindow) {
            Toast.makeText(ctx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            return
        }
        shown?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val ui = Ui(a)
        val strip = ui.hbox()
        strip.setPadding(ui.u(20), ui.u(14), ui.u(30), ui.u(14))
        strip.background = ui.round(Color.argb(222, 30, 30, 38), 40, 1, Color.argb(46, 255, 255, 255))
        strip.elevation = ui.uf(30)
        val dot = View(a)
        dot.background = ui.gradient(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#FFB36B"), Color.parseColor("#FF4D8D"), Color.parseColor("#8A6CFF"), radius = 9
        )
        strip.addView(dot, ui.ll(ui.u(18), ui.u(18), right = 16))
        val t = ui.text(text, 23, C.TEXT, 600)
        t.maxWidth = ui.u(1300)
        t.maxLines = 2
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        strip.addView(t)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = ui.u(60)
        root.addView(strip, lp)
        shown = WeakReference(strip)
        strip.alpha = 0f
        strip.translationY = ui.uf(40)
        strip.animate().alpha(1f).translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
        strip.postDelayed({
            strip.animate().alpha(0f).translationY(ui.uf(20)).setDuration(D.MED)
                .withEndAction { (strip.parent as? ViewGroup)?.removeView(strip) }.start()
        }, if (long) 3600L else 2200L)
    }

    /**
     * A new bell notice, said once: a small glass capsule slides down at the top of the screen
     * (as iPhone's island), stays three and a half seconds and goes back up. Not while a film plays.
     */
    fun capsule(a: Activity, icon: Int, title: String) {
        if (com.nuvio.tv.LeXiaCinema.quiet || a.isFinishing || a.isDestroyed) return
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        val ui = Ui(a)
        val pill = ui.hbox()
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.setPadding(ui.u(18), ui.u(12), ui.u(28), ui.u(12))
        pill.background = ui.round(Color.argb(232, 22, 22, 28), 40, 1, Color.argb(56, 255, 255, 255))
        pill.elevation = ui.uf(30)
        val img = android.widget.ImageView(a)
        img.setImageResource(icon)
        img.setColorFilter(C.TEXT, android.graphics.PorterDuff.Mode.SRC_IN)
        pill.addView(img, ui.ll(ui.u(28), ui.u(28), right = 14))
        val t = ui.text(title, 21, C.TEXT, 600)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.maxWidth = ui.u(1100)
        pill.addView(t)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        lp.topMargin = ui.u(28)
        root.addView(pill, lp)
        pill.alpha = 0f
        pill.translationY = -ui.uf(90)
        pill.scaleX = 0.92f
        pill.animate().alpha(1f).translationY(0f).scaleX(1f).setDuration(D.SLOW)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
        pill.postDelayed({
            pill.animate().alpha(0f).translationY(-ui.uf(90)).setDuration(D.MED)
                .withEndAction { (pill.parent as? ViewGroup)?.removeView(pill) }.start()
        }, 3_500L)
    }
}
