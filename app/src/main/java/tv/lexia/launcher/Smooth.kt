package tv.lexia.launcher

import android.content.Context
import android.os.SystemClock
import android.view.Choreographer
import org.json.JSONObject

/**
 * Kendini ayarlayan hız: while a page is on screen (after its first second and a half, which is
 * its own drawing), the gaps between frames are measured for twenty seconds. A page where more
 * than one frame in twelve comes late (over 50 ms) on two visits is heavy on this TV: from then
 * on it opens in light mode (no tilt, light sweep, blur, soft edges), the others keep their looks.
 * Light mode is not for good: three days after the last heavy visit the page opens with its looks
 * once more and is measured again. Heavy again: three more days light. Smooth: one step back, and
 * after enough smooth visits the page keeps its looks. So the switch goes both ways, slowly, and
 * a single bad evening (a download in the background) never decides it. Kept in the crash
 * shield's file. Players are not measured (video has its own pace).
 */
internal object Smooth {
    private const val FILE = "lexia_guard"
    private const val KEY = "slowPages"
    private const val WARMUP_MS = 1_500L
    private const val MEASURE_MS = 20_000L
    private const val LATE_NS = 50_000_000L
    private const val TRIAL_MS = 3L * 24 * 60 * 60 * 1000

    @Volatile private var page = ""
    private var startedAt = 0L
    private var lastNs = 0L
    private var frames = 0
    private var late = 0

    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val name = page
            if (name.isEmpty()) return
            val t = SystemClock.elapsedRealtime() - startedAt
            if (t >= WARMUP_MS) {
                if (lastNs > 0) {
                    frames++
                    if (now - lastNs > LATE_NS) late++
                }
                lastNs = now
            }
            if (t < WARMUP_MS + MEASURE_MS) Choreographer.getInstance().postFrameCallback(this) else done(name)
        }
    }

    private var app: Context? = null

    /** A page came up (main thread). */
    fun watch(ctx: Context, name: String) {
        stop()
        if ("Player" in name || "Trailer" in name || Fx.lite) return
        app = ctx.applicationContext
        page = name
        startedAt = SystemClock.elapsedRealtime()
        lastNs = 0L
        frames = 0
        late = 0
        Choreographer.getInstance().postFrameCallback(tick)
    }

    /** The page went away before the measure ended: nothing is noted. */
    fun stop() {
        page = ""
        Choreographer.getInstance().removeFrameCallback(tick)
    }

    private fun done(name: String) {
        page = ""
        val ctx = app ?: return
        if (frames < 300) return
        heavy(ctx, name, late * 12 > frames)
    }

    private fun read(ctx: Context): JSONObject = try {
        JSONObject(ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** One visit's verdict: heavy visits are counted; a smooth one takes one back. */
    private fun heavy(ctx: Context, name: String, slow: Boolean) {
        val o = read(ctx)
        val row = o.optJSONObject(name) ?: JSONObject()
        val n = (row.optInt("n") + if (slow) 1 else -1).coerceIn(0, 4)
        if (n == 0) o.remove(name) else o.put(name, row.put("n", n).put("at", System.currentTimeMillis()))
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, o.toString()).apply()
    }

    /** Every page's record goes: each is measured again (Ayarlar › Hız ve bakım). */
    fun forget(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    /** The looks of the page coming up: light by the owner's choice, by its crashes, or where this TV draws it slowly. */
    fun dress(ctx: Context, name: String) {
        val told = Prefs(ctx).lite || Guard.fragile(ctx, name)
        Fx.slowOnly = !told && slow(ctx, name)
        Fx.lite = told || Fx.slowOnly
    }

    /** The pages that open light by themselves now, measured slow or closed twice (Ayarlar › Sorun giderme says which). */
    fun lightPages(ctx: Context): List<String> =
        (read(ctx).keys().asSequence().filter { slow(ctx, it) } + Guard.fragilePages(ctx)).distinct().toList()

    /** [name] was heavy on two visits, the last of them within three days (after that it is tried again). */
    fun slow(ctx: Context, name: String): Boolean {
        val row = read(ctx).optJSONObject(name) ?: return false
        return slow(row.optInt("n"), row.optLong("at"), System.currentTimeMillis())
    }

    internal fun slow(heavyVisits: Int, lastAt: Long, now: Long): Boolean = heavyVisits >= 2 && now - lastAt < TRIAL_MS
}
