package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager

/**
 * LeXia's own screensaver on every page, not only the home screen. A page left alone (the add-ons
 * page while it tries providers, Ayarlar, Canlı TV…) used to get the TV's own screensaver, as only
 * the home screen kept it away. Now a page keeps the screen on as the home screen does, and once
 * no key has come for the screensaver's time it hands over to the home screen's screensaver
 * ([MainActivity.EXTRA_SAVER]). Pages that play a picture of their own are left alone.
 */
internal object PageSaver {

    private val main = Handler(Looper.getMainLooper())
    private var page: Activity? = null
    private val fire = Runnable { start() }

    /** Pages with their own picture, or that are the home screen itself. */
    private fun skipped(a: Activity): Boolean =
        a is MainActivity || a is PlayerActivity || a is TrailerActivity || a is SetupActivity ||
            a.javaClass.name.startsWith("tv.lexia.launcher").not()

    fun resumed(a: Activity) {
        if (skipped(a)) return
        page = a
        watchKeys(a)
        val prefs = Prefs(a)
        if (prefs.saverMin > 0 && prefs.saverHoldMin != 0) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        again()
    }

    fun paused(a: Activity) {
        if (page !== a) return
        main.removeCallbacks(fire)
        page = null
    }

    /** A key on the page: the time starts again. */
    private fun again() {
        main.removeCallbacks(fire)
        val a = page ?: return
        val min = Prefs(a).saverMin
        if (min > 0) main.postDelayed(fire, min * 60_000L)
    }

    private fun start() {
        val a = page ?: return
        if (a.isFinishing || !a.hasWindowFocus()) return again()
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        a.startActivity(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_SAVER, true))
        a.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    /** Hears the page's keys without changing them. */
    private fun watchKeys(a: Activity) {
        val w = a.window
        val inner = w.callback
        if (inner is Heard) return
        w.callback = Heard(inner)
    }

    private class Heard(private val inner: Window.Callback) : Window.Callback by inner {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            again()
            return inner.dispatchKeyEvent(event)
        }

        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
            again()
            return inner.dispatchGenericMotionEvent(event)
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            again()
            return inner.dispatchTouchEvent(event)
        }
    }
}
