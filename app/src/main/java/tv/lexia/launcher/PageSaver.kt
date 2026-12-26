package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import com.nuvio.tv.LeXiaPlayerActivity

/**
 * LeXia's own screensaver on every page, not only the home screen. A page left alone (the add-ons
 * page while it tries providers, Ayarlar, Canlı TV…) used to get the TV's own screensaver, as only
 * the home screen kept it away. Now a page keeps the screen on as the home screen does, and once
 * no key has come for the screensaver's time LeXia's screensaver opens over it ([SaverActivity]);
 * a key closes it and the page is there as it was. A film or a trailer is left alone while it moves; paused
 * or over, LeXia's screensaver comes there too, not Google's (kullanıcı, 26 Aralık).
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
    private val letSleep = Runnable { letting = false; page?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    /** [letSleep] is on its way: once per quiet spell. */
    private var letting = false
    /** Since when nobody pressed a key and nothing moved on the page (uptime). */
    private var quietSince = 0L

    /** How often a film or a trailer that moves is looked at again. */
    private const val LOOK_MS = 60_000L
    /** A window or a menu left open over a page: LeXia's screensaver comes over it after this long. */
    const val LEFT_OPEN_MS = 30 * 60_000L

    /**
     * Minutes the screen is held on when there is no screensaver to show (no films): "until a remote key is
     * pressed" is the moving screensaver's, one still page is not held on for ever.
     */
    fun emptyHoldMin(prefs: Prefs): Int = prefs.saverHoldMin.let { if (it < 0) 60 else it }

    /** Pages with their own picture, or that are the home screen itself. */
    private fun skipped(a: Activity): Boolean =
        a is MainActivity || a is SaverActivity || a is PlayerActivity || a is SetupActivity ||
            (a !is LeXiaPlayerActivity && !a.javaClass.name.startsWith("tv.lexia.launcher"))

    /** A film or a trailer on [a] that moves (or is on its way): no screensaver. */
    private fun moves(a: Activity): Boolean = when (a) {
        is TrailerActivity -> a.moves
        is LeXiaPlayerActivity -> a.pictureMoves
        else -> false
    }

    fun resumed(a: Activity) {
        if (skipped(a)) return
        page = a
        watchKeys(a)
        again()
    }

    fun paused(a: Activity) {
        if (page !== a) return
        main.removeCallbacks(fire)
        main.removeCallbacks(letSleep)
        letting = false
        page = null
    }

    /** [a]'s trailer began, paused or ended: the time starts again. */
    fun changed(a: Activity) {
        if (page === a) again()
    }

    /** The page came, or a key on it: the time starts again, and the page holds the screen on (it may have let go meanwhile). */
    private fun again() {
        main.removeCallbacks(fire)
        main.removeCallbacks(letSleep)
        letting = false
        quietSince = SystemClock.uptimeMillis()
        val a = page ?: return
        val prefs = Prefs(a)
        val min = prefs.saverMin
        if (min <= 0) return
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (prefs.saverHoldMin != 0 && a.window.attributes.flags and flag == 0) a.window.addFlags(flag)
        main.postDelayed(fire, min * 60_000L)
    }

    private fun start() {
        val a = page ?: return
        if (a.isFinishing) return
        val prefs = Prefs(a)
        if (prefs.saverMin <= 0) return
        val now = SystemClock.uptimeMillis()
        if (moves(a)) {
            quietSince = now
            main.postDelayed(fire, LOOK_MS)
            return
        }
        val quiet = now - quietSince
        // The film stopped by itself a moment ago, or its own pause screen is up: that one has its time first.
        val own = (a as? LeXiaPlayerActivity)?.pauseScreenMs ?: 0L
        val left = maxOf(prefs.saverMin * 60_000L, own) - quiet
        if (left > 0) {
            main.postDelayed(fire, left)
            return
        }
        if (showable().isEmpty()) {
            // No screensaver to show: the page does not hold the screen on for ever; after a while the TV's
            // sleep setting has its say again.
            val min = emptyHoldMin(prefs)
            if (min > 0 && !letting) {
                letting = true
                main.postDelayed(letSleep, min * 60_000L)
            }
            return
        }
        // A window open over the page may still be in use, its keys are not heard here; it may close by itself too.
        if (!a.hasWindowFocus() && quiet < LEFT_OPEN_MS) {
            main.postDelayed(fire, minOf(prefs.saverMin * 60_000L, LEFT_OPEN_MS - quiet))
            return
        }
        // Over a film or a trailer only pictures: the one underneath still has the TV's video decoder.
        open(a, still = a is LeXiaPlayerActivity || a is TrailerActivity)
    }

    /** LeXia's screensaver over [a]; [still]: pictures only, no trailers. */
    fun open(a: Activity, still: Boolean = false) {
        a.startActivity(Intent(a, SaverActivity::class.java).putExtra(SaverActivity.STILL, still))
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
