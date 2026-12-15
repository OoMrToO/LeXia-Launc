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
 * no key has come for the screensaver's time LeXia's screensaver opens over it ([SaverActivity]);
 * a key closes it and the page is there as it was. Pages that play a picture of their own are left alone.
 */
internal object PageSaver {

    /** What the screensaver shows: the home screen's screensaver films, and its weather, kept as it leaves. */
    @Volatile var films: List<Pick> = emptyList()
    /** The screensaver's heading for films taken from Senin için, Top 10, Listem… (film key to words). */
    @Volatile var tags: Map<String, String> = emptyMap()
    @Volatile var temp: String = ""
    @Volatile var weatherIcon: Int = 0

    /** The films the screensaver can show (a picture, and only platforms LeXia knows). */
    fun showable(): List<Pick> = films.filter { p ->
        p.backdrop.isNotEmpty() &&
            (p.provider.isBlank() || PlatformCatalog.valid(p.provider)) &&
            p.where.all { name -> PlatformCatalog.valid(name) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var page: Activity? = null
    private val fire = Runnable { start() }
    private val letSleep = Runnable { page?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    /** Pages with their own picture, or that are the home screen itself. */
    private fun skipped(a: Activity): Boolean =
        a is MainActivity || a is SaverActivity || a is PlayerActivity || a is TrailerActivity || a is SetupActivity ||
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
        main.removeCallbacks(letSleep)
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
        if (showable().isEmpty()) {
            // No screensaver to show: the page does not hold the screen on for ever; after the
            // screensaver's own while the TV's sleep setting has its say again.
            val hold = Prefs(a).saverHoldMin
            if (hold > 0) main.postDelayed(letSleep, hold * 60_000L)
            return
        }
        a.startActivity(Intent(a, SaverActivity::class.java))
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
