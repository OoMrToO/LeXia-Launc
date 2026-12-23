package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import java.lang.ref.WeakReference

/**
 * LeXia's small messages ("Listeme eklendi", "Yedeklendi"): a frosted glass strip that rises at the
 * bottom of the screen and fades, instead of Android's grey box. Without a screen of ours to show
 * it on (an update, an app installed while LeXia is away), it waits for LeXia's next page.
 */
object Glass {
    private var shown: WeakReference<View>? = null
    @Volatile private var onScreen: WeakReference<Activity>? = null
    private var waiting: Triple<CharSequence, Boolean, Long>? = null

    /** A LeXia page came to the front: a message that came while LeXia was away shows now (10 min at most). */
    fun front(a: Activity) {
        onScreen = WeakReference(a)
        val w = waiting ?: return
        waiting = null
        if (android.os.SystemClock.elapsedRealtime() - w.third > 10 * 60_000L) return
        // After the page has drawn, so it rises over the page and not over a blank window.
        a.window?.decorView?.postDelayed({ if (!a.isFinishing) toast(a, w.first, w.second) }, 700)
    }

    /** The home screen is the LeXia page in front (read from any thread). */
    val onHome: Boolean get() = onScreen?.get() is MainActivity

    fun away(a: Activity) {
        if (onScreen?.get() === a) onScreen = null
    }

    fun toast(ctx: Context, text: CharSequence, long: Boolean = false, force: Boolean = false) {
        // Sinema modu: while a film plays, LeXia says nothing from behind it (only what the player
        // screen itself asks for, and the sleep warning, get through).
        if (!force && com.nuvio.tv.LeXiaCinema.quiet && ctx !is PlayerActivity) return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { toast(ctx, text, long, force) }
            return
        }
        val a = (ctx as? Activity)?.takeIf { !it.isFinishing && !it.isDestroyed } ?: onScreen?.get()
        if (a == null) {
            // From the background (an update, an app installed): kept for LeXia's next page, in glass.
            waiting = Triple(text, long, android.os.SystemClock.elapsedRealtime())
            return
        }
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout
        if (root == null || !a.hasWindowFocus() && !root.isAttachedToWindow) {
            waiting = Triple(text, long, android.os.SystemClock.elapsedRealtime())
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

    /** The strip with "Geri al" on screen, its button, and where the remote was before it. */
    private class Undo(val strip: View, val button: View, val from: View?)
    private var undo: Undo? = null

    /**
     * What was just done, with "Geri al" under the remote for a few seconds: OK takes it back ([back]);
     * any other key puts the remote back where it was and does what it always does, no press is lost.
     */
    fun undo(a: Activity, text: CharSequence, back: () -> Unit) {
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        if (a.isFinishing || a.isDestroyed) return
        closeUndo(true)
        shown?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val ui = Ui(a)
        val strip = ui.hbox()
        strip.gravity = Gravity.CENTER_VERTICAL
        strip.clipChildren = false
        strip.setPadding(ui.u(32), ui.u(12), ui.u(14), ui.u(12))
        strip.background = ui.round(Color.argb(232, 24, 24, 31), 46, 1, Color.argb(56, 255, 255, 255))
        strip.elevation = ui.uf(30)
        val t = ui.text(text, 23, C.TEXT, 600)
        t.maxWidth = ui.u(1050)
        t.maxLines = 2
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        strip.addView(t, ui.ll(ui.wrap, ui.wrap, right = 28))
        val button = ui.text("Geri al", 23, C.TEXT, 700)
        button.gravity = Gravity.CENTER
        button.setPadding(ui.u(32), 0, ui.u(32), 0)
        button.isFocusable = true
        button.isClickable = true
        button.background = ui.round(Color.argb(40, 255, 255, 255), 32)
        strip.addView(button, ui.ll(ui.wrap, ui.u(60)))
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = ui.u(60)
        root.addView(strip, lp)
        shown = WeakReference(strip)
        val u = Undo(strip, button, a.currentFocus)
        undo = u
        button.setOnFocusChangeListener { _, f ->
            button.background = ui.round(if (f) Color.WHITE else Color.argb(40, 255, 255, 255), 32)
            button.setTextColor(if (f) C.INK else C.TEXT)
            // The page put the remote somewhere else itself.
            if (!f && undo === u) closeUndo(false)
        }
        button.setOnClickListener {
            if (undo !== u) return@setOnClickListener
            closeUndo(true)
            back()
        }
        strip.alpha = 0f
        strip.translationY = ui.uf(40)
        strip.animate().alpha(1f).translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
        button.requestFocus()
        strip.postDelayed({ if (undo === u) closeUndo(true) }, 5_000L)
    }

    private fun closeUndo(giveBack: Boolean) {
        val u = undo ?: return
        undo = null
        if (giveBack && u.button.isFocused) u.from?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
        // Never left holding the remote as it fades.
        if (!u.button.isFocused) u.button.isFocusable = false
        u.strip.animate().alpha(0f).setDuration(D.MED)
            .withEndAction { (u.strip.parent as? ViewGroup)?.removeView(u.strip) }.start()
    }

    /** Before any key reaches a page: one that is not OK ends "Geri al" first. */
    internal fun key(a: Activity, e: android.view.KeyEvent) {
        val u = undo ?: return
        if (e.action != android.view.KeyEvent.ACTION_DOWN || u.strip.context !== a) return
        when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
            android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
            android.view.KeyEvent.KEYCODE_VOLUME_MUTE -> {}
            else -> closeUndo(true)
        }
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
