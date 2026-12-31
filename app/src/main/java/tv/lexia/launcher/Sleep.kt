package tv.lexia.launcher

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Sleep timer: when it ends, the TV goes to sleep; where it cannot be told to, the system
 * screensaver starts so that it can.
 * A minute before, a notice says so; any key on the remote then adds 30 minutes.
 */
object Sleep {
    private const val WARN_MS = 60_000L
    private const val EXTEND_MIN = 30
    /** Later than this by the wall clock, the TV slept meanwhile: the timer was for the evening before. */
    private const val LATE_MS = 90_000L
    /** The TV's screen is off within this long of being told to, or it does not listen. */
    private const val OFF_WAIT_MS = 5_000L

    private val handler = Handler(Looper.getMainLooper())
    private var endsAt = 0L
    private var task: Runnable? = null
    private var warnTask: Runnable? = null
    private var app: Context? = null

    /** True during the last minute, when a key press postpones the sleep. */
    @Volatile var warning = false
        private set

    val minutesLeft: Int
        get() = if (endsAt == 0L) 0 else ((endsAt - System.currentTimeMillis() + 59_999L) / 60000L).toInt().coerceAtLeast(0)

    /** "23:40" (or "11:40 ÖS"), when the timer runs out; empty when off. */
    fun endsText(clock24: Boolean): String {
        if (endsAt == 0L) return ""
        val f = if (clock24) "HH:mm" else "h:mm a"
        return SimpleDateFormat(f, Locale("tr", "TR")).format(Date(endsAt))
    }

    /** The side panel's row, OK by OK: Kapalı → 30 dk → 1 saat → film bitince → Kapalı. */
    fun next(ctx: Context) {
        val left = minutesLeft
        when {
            afterPlayback -> { afterPlayback = false; cancel() }
            left == 0 -> start(ctx, 30)
            left <= 30 -> start(ctx, 60)
            else -> { cancel(); afterPlayback = true }
        }
    }

    /** How it stands: "30 dk kaldı  ·  23:40". */
    fun text(clock24: Boolean): String = when {
        minutesLeft > 0 -> "$minutesLeft dk kaldı  ·  ${endsText(clock24)}"
        afterPlayback -> "Film ya da bölüm bitince"
        else -> "Kapalı"
    }

    /** "Bu film ya da bölüm bitince": the TV sleeps when what is playing ends (one-minute notice first). */
    @Volatile var afterPlayback = false

    /** A film or an episode was watched to the end; if asked, the sleep starts now. */
    fun playbackFinished(ctx: Context) {
        if (!afterPlayback) return
        afterPlayback = false
        handler.post { start(ctx, 1) }
    }

    fun start(ctx: Context, minutes: Int) {
        cancel()
        if (minutes <= 0) return
        val a = ctx.applicationContext
        app = a
        val ms = minutes * 60000L
        endsAt = System.currentTimeMillis() + ms
        val r = Runnable {
            if (stale()) return@Runnable cancel()
            endsAt = 0L
            task = null
            warning = false
            fire(a)
        }
        task = r
        handler.postDelayed(r, ms)
        val w = Runnable { warn(a) }
        warnTask = w
        handler.postDelayed(w, (ms - WARN_MS).coerceAtLeast(0L))
    }

    /**
     * The TV was switched off by hand before the timer ran out. The timer's clock stands still while the TV sleeps:
     * it went on from there the next day and put the TV to sleep in the middle of something (28 Aralık).
     */
    fun screenOff() = cancel()

    /** The time has come long ago by the wall clock (a TV that never said its screen went off). */
    private fun stale() = endsAt != 0L && System.currentTimeMillis() - endsAt > LATE_MS

    fun cancel() {
        task?.let { handler.removeCallbacks(it) }
        warnTask?.let { handler.removeCallbacks(it) }
        task = null
        warnTask = null
        endsAt = 0L
        warning = false
    }

    /** Called for every remote key; in the last minute it postpones the sleep. */
    fun onKey() {
        if (!warning) return
        val a = app ?: return
        handler.post {
            if (!warning) return@post
            start(a, EXTEND_MIN)
            toast(a, "Uyku $EXTEND_MIN dakika ertelendi")
        }
    }

    private fun warn(a: Context) {
        warnTask = null
        if (endsAt == 0L) return
        if (stale()) return cancel()
        warning = true
        toast(a, "TV 1 dakika içinde uykuya geçecek. Ertelemek için kumandada bir tuşa bas.")
    }

    private fun toast(a: Context, s: String) {
        try {
            Glass.toast(a, s, long = true, force = true)
        } catch (e: Exception) {
        }
    }

    /**
     * The screen goes off straight away through the Home button service (Android 9+): Google's screensaver
     * was opened for it before (kullanıcı, 26 Aralık). A TV that says yes and stays on gets that one still.
     */
    private fun fire(app: Context) {
        val service = HomeButtonService.instance
        val off = service != null && Build.VERSION.SDK_INT >= 28 && try {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        } catch (e: Exception) {
            false
        }
        if (!off) return dream(app)
        val power = app.getSystemService(PowerManager::class.java)
        // By the clock that runs on while the TV sleeps: a look held back by the sleep must not come as the
        // TV is switched on again, and put it to sleep.
        val asked = SystemClock.elapsedRealtime()
        lateinit var look: Runnable
        look = Runnable {
            val since = SystemClock.elapsedRealtime() - asked
            when {
                power?.isInteractive != true || since > 2 * OFF_WAIT_MS -> Unit
                since >= OFF_WAIT_MS -> dream(app)
                else -> handler.postDelayed(look, 500)
            }
        }
        handler.postDelayed(look, 500)
    }

    /** The TV's own screensaver, from which it goes to sleep by its own setting. */
    private fun dream(app: Context) {
        // The Home button service may start activities from the background; fall back to the app.
        val ctx: Context = HomeButtonService.instance ?: app
        val dream = Intent(Intent.ACTION_MAIN)
            .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(dream)
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
            }
        }
    }
}

/** Nightly sleep: at the chosen time the TV gets a one-minute notice, then goes to sleep. */
class NightSleep : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        trigger(ctx.applicationContext, intent.getLongExtra(DUE, 0L))
        schedule(ctx)
    }

    companion object {
        private const val DUE = "due"
        private val handler = Handler(Looper.getMainLooper())
        private var timer: Runnable? = null
        /** The nightly time already handled, so the alarm and the timer don't both start it. */
        @Volatile private var handled = 0L

        /**
         * Starts the one-minute countdown, but only when the TV is on and it's on time: an alarm
         * held back while the TV slept must not put it to sleep right after it is switched on.
         */
        private fun trigger(app: Context, due: Long) {
            if (due == 0L || due == handled) return
            val power = app.getSystemService(PowerManager::class.java)
            val late = System.currentTimeMillis() - due > 15 * 60_000L
            if (power?.isInteractive != true || late || Prefs(app).nightSleep < 0) return
            handled = due
            Sleep.start(app, 1)
        }

        /**
         * Sets (or clears) the next nightly sleep. A timer in the app hits the minute exactly;
         * the system alarm (which Android may delay by a few minutes) covers the app being closed.
         */
        fun schedule(ctx: Context) {
            val app = ctx.applicationContext
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val min = Prefs(ctx).nightSleep
            val next = Calendar.getInstance()
            if (min >= 0) {
                next.set(Calendar.HOUR_OF_DAY, min / 60)
                next.set(Calendar.MINUTE, min % 60)
                next.set(Calendar.SECOND, 0)
                next.set(Calendar.MILLISECOND, 0)
                if (next.timeInMillis <= System.currentTimeMillis() + 5_000L) next.add(Calendar.DAY_OF_YEAR, 1)
            }
            val due = next.timeInMillis
            val i = Intent(ctx, NightSleep::class.java).putExtra(DUE, due)
            val pi = PendingIntent.getBroadcast(ctx, 41, i, flags)
            timer?.let { handler.removeCallbacks(it) }
            timer = null
            try {
                am.cancel(pi)
                if (min >= 0) am.setWindow(AlarmManager.RTC, due, 60_000L, pi)
            } catch (e: Exception) {
            }
            if (min >= 0) {
                val r = Runnable {
                    timer = null
                    trigger(app, due)
                    schedule(app)
                }
                timer = r
                handler.postDelayed(r, due - System.currentTimeMillis())
            }
        }

        /** "23:30" for the settings list. */
        fun label(min: Int): String = if (min < 0) "Kapalı" else String.format(Locale.US, "%02d:%02d", min / 60, min % 60)
    }
}
