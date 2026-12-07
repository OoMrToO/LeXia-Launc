package tv.lexia.launcher

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canlı TV reminders, chosen in the TV guide: a minute before the programme starts LeXia says so,
 * wherever the TV is: over live TV a card in the player (OK switches), elsewhere a small glass card
 * with "İzle". Kept on the device; a programme already over is forgotten.
 */
object LiveReminders {

    class Reminder(val key: String, val channel: String, val title: String, val start: Long) {
        fun json(): JSONObject = JSONObject().put("k", key).put("c", channel).put("t", title).put("s", start)
    }

    /** Said this long before the start. */
    private const val EARLY_MS = 60_000L
    /** A reminder missed (the TV was off) is still said this long after the start. */
    private const val LATE_MS = 10 * 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private var timer: Runnable? = null

    fun all(ctx: Context): List<Reminder> = try {
        val arr = JSONArray(Prefs(ctx).liveReminders.ifBlank { "[]" })
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            Reminder(it.optString("k"), it.optString("c"), it.optString("t"), it.optLong("s"))
        }.filter { it.start + LATE_MS > System.currentTimeMillis() }
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(ctx: Context, list: List<Reminder>) {
        Prefs(ctx).liveReminders = JSONArray().apply { list.sortedBy { it.start }.forEach { put(it.json()) } }.toString()
        schedule(ctx)
    }

    fun isSet(ctx: Context, key: String, start: Long): Boolean = all(ctx).any { it.key == key && it.start == start }

    /** Sets or clears the reminder of a programme; true when it is now set. */
    fun toggle(ctx: Context, key: String, channel: String, title: String, start: Long): Boolean {
        val list = all(ctx)
        val had = list.any { it.key == key && it.start == start }
        save(ctx, if (had) list.filterNot { it.key == key && it.start == start } else list + Reminder(key, channel, title, start))
        return !had
    }

    // ── Every episode of a series ──────────────────────────────────────────────

    /** A series followed on a channel: each new airing in the guide gets its reminder. */
    class Series(val key: String, val channel: String, val title: String)

    @Volatile private var seriesAt = 0L

    /** The name a series keeps from episode to episode ("Kızılcık Şerbeti 85. Bölüm" → "kızılcık şerbeti"). */
    fun seriesName(title: String): String = LiveTv.cleanTitle(title).lowercase(java.util.Locale("tr", "TR")).trim()

    fun series(ctx: Context): List<Series> = try {
        val arr = JSONArray(Prefs(ctx).liveSeriesReminders.ifBlank { "[]" })
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { Series(it.optString("k"), it.optString("c"), it.optString("t")) }
    } catch (e: Exception) {
        emptyList()
    }

    fun isSeries(ctx: Context, key: String, title: String): Boolean {
        val n = seriesName(title)
        return series(ctx).any { it.key == key && it.title == n }
    }

    /** Follows or stops following a series on a channel; true when it is now followed. */
    fun toggleSeries(ctx: Context, key: String, channel: String, title: String): Boolean {
        val n = seriesName(title)
        val list = series(ctx)
        val had = list.any { it.key == key && it.title == n }
        val now = if (had) list.filterNot { it.key == key && it.title == n } else list + Series(key, channel, n)
        Prefs(ctx).liveSeriesReminders = JSONArray().apply {
            now.forEach { put(JSONObject().put("k", it.key).put("c", it.channel).put("t", it.title)) }
        }.toString()
        if (had) {
            // Its coming episodes are forgotten too.
            save(ctx, all(ctx).filterNot { it.key == key && seriesName(it.title) == n })
        } else {
            seriesAt = 0L
            fillSeries(ctx)
        }
        return !had
    }

    /**
     * Each followed series' coming airings in the guide (the next day and a half) get a reminder.
     * Off the main thread; at most every two hours unless a series was just followed.
     */
    fun fillSeries(ctx: Context) {
        val app = ctx.applicationContext
        if (series(app).isEmpty()) return
        val t = System.currentTimeMillis()
        if (t - seriesAt < 2 * 3_600_000L) return
        seriesAt = t
        Thread {
            try {
                runCatching { LiveGuide.ensure(app) }
                val follow = series(app)
                val channels = LiveTv.cached(app)
                val now = System.currentTimeMillis()
                val have = all(app)
                val add = ArrayList<Reminder>()
                for (s in follow) {
                    val ch = channels.firstOrNull { it.key == s.key } ?: continue
                    val progs = try { LiveTv.programmes(app, ch, now, now + 36 * 3_600_000L) } catch (e: Exception) { emptyList() }
                    progs.filter { it.start > now && seriesName(it.title) == s.title }
                        .filter { p -> have.none { it.key == s.key && it.start == p.start } && add.none { it.key == s.key && it.start == p.start } }
                        .forEach { add.add(Reminder(s.key, s.channel, it.title, it.start)) }
                }
                if (add.isNotEmpty()) handler.post {
                    val cur = all(app)
                    save(app, cur + add.filter { a -> cur.none { it.key == a.key && it.start == a.start } })
                }
            } catch (e: Exception) {
            }
        }.start()
    }

    /**
     * Sets the next reminder: a timer in the app hits the minute; the system alarm (which Android
     * may delay by a minute or two) covers the app having been closed.
     */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val next = all(app).minByOrNull { it.start }
        val am = app.getSystemService(AlarmManager::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val pi = PendingIntent.getBroadcast(app, 43, Intent(app, LiveReminderAlarm::class.java), flags)
        timer?.let { handler.removeCallbacks(it) }
        timer = null
        try {
            am?.cancel(pi)
            if (next != null) am?.setWindow(AlarmManager.RTC_WAKEUP, (next.start - EARLY_MS).coerceAtLeast(System.currentTimeMillis() + 1_000L), 60_000L, pi)
        } catch (e: Exception) {
        }
        if (next != null) {
            val r = Runnable {
                timer = null
                fire(app)
            }
            timer = r
            handler.postDelayed(r, (next.start - EARLY_MS - System.currentTimeMillis()).coerceAtLeast(500L))
        }
    }

    /** Says every reminder that is due, then sets the next one. */
    fun fire(ctx: Context) {
        val app = ctx.applicationContext
        val t = System.currentTimeMillis()
        val list = all(app)
        val due = list.filter { it.start - EARLY_MS - 5_000L <= t }
        if (due.isEmpty()) return schedule(app)
        save(app, list - due.toSet())
        due.forEach { r -> handler.post { say(app, r) } }
        fillSeries(app)
    }

    private fun say(app: Context, r: Reminder) {
        // Over live TV: a card in the player, OK switches to the channel.
        if (com.nuvio.tv.LeXiaLive.on && com.nuvio.tv.LeXiaLive.remind?.invoke(r.key, r.title, r.channel) == true) return
        val ctx: Context = HomeButtonService.instance ?: app
        try {
            ctx.startActivity(
                Intent(ctx, LiveReminderActivity::class.java)
                    .putExtra("k", r.key).putExtra("c", r.channel).putExtra("t", r.title).putExtra("s", r.start)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            runCatching { android.widget.Toast.makeText(app, "${r.title} başlıyor · ${r.channel}", android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    /** "21:30", "Yarın 14:00", "Pzt 20:00". */
    fun whenText(start: Long): String {
        val c = java.util.Calendar.getInstance()
        val today = c.get(java.util.Calendar.DAY_OF_YEAR)
        c.timeInMillis = start
        val day = c.get(java.util.Calendar.DAY_OF_YEAR)
        val clock = LiveTv.clock(start)
        return when (day - today) {
            0 -> clock
            1, -364, -365 -> "Yarın $clock"
            else -> java.text.SimpleDateFormat("EEE", java.util.Locale("tr", "TR")).format(java.util.Date(start)) + " " + clock
        }
    }
}

/** The system alarm of a reminder (the app's own timer may have been closed with it). */
class LiveReminderAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        LiveReminders.fire(ctx)
    }
}

/**
 * A reminder over whatever is on screen: a small glass card at the bottom right, the programme,
 * its channel and "İzle" (chosen) / "Kapat". Closes itself after half a minute.
 */
class LiveReminderActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui(this)
        val w = ui.wrap
        val key = intent.getStringExtra("k").orEmpty()
        val channel = intent.getStringExtra("c").orEmpty()
        val title = intent.getStringExtra("t").orEmpty()
        val start = intent.getLongExtra("s", 0L)
        val frame = FrameLayout(this)
        val card = ui.vbox()
        card.setPadding(ui.u(36), ui.u(30), ui.u(36), ui.u(32))
        card.background = ui.round(Color.argb(236, 22, 23, 28), 34, 1, Color.argb(40, 255, 255, 255))
        card.elevation = ui.uf(40)
        val label = ui.text("HATIRLATICI", 16, Color.parseColor("#FF9F0A"), 800)
        label.letterSpacing = 0.1f
        card.addView(label)
        val name = ui.text(title, 36, C.TEXT, 700)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        card.addView(name, ui.ll(ui.u(620), w, top = 10))
        val left = (start - System.currentTimeMillis()) / 60_000L
        val sub = ui.text(
            "$channel  ·  " + when {
                left >= 1 -> "$left dk sonra başlıyor"
                left > -1 -> "şimdi başlıyor"
                else -> "${-left} dk önce başladı"
            },
            22, C.TEXT2, 500
        )
        card.addView(sub, ui.ll(w, w, top = 8))
        val row = ui.hbox()
        val watch = ui.pill("İzle", 66, 24, primary = true)
        val close = ui.pill("Kapat", 66, 24)
        watch.setOnClickListener {
            startActivity(Intent(this, LiveTvActivity::class.java).putExtra(LiveTvActivity.EXTRA_PLAY, key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        close.setOnClickListener { finish() }
        row.addView(watch, ui.ll(w, w))
        row.addView(close, ui.ll(w, w, left = 18))
        card.addView(row, ui.ll(w, w, top = 24))
        val lp = ui.fl(w, w, Gravity.BOTTOM or Gravity.END)
        lp.setMargins(0, 0, ui.u(72), ui.u(72))
        frame.addView(card, lp)
        setContentView(frame)
        card.alpha = 0f
        card.translationY = ui.uf(40)
        card.animate().alpha(1f).translationY(0f).setDuration(260).start()
        watch.requestFocus()
        main.postDelayed({ if (!isFinishing) finish() }, 30_000L)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
