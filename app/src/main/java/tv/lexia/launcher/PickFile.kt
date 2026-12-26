package tv.lexia.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File

/**
 * The day's film list (pick.json, near 3 MB) read once for all pages. The home screen, Keşfet's
 * read-ahead, the film page, the calendar… each read and took apart the whole file on its own: three
 * or four times in the first seconds after start, which a weak TV felt as stutter (and each read left
 * tens of MB behind for the garbage collector). Now it is read once per version of the file, kept a
 * minute after its last use, and given back at once when memory runs short. Read it off the main
 * thread; the result is shared, so callers only read from it.
 */
internal object PickFile {
    private const val KEEP_MS = 60_000L
    private val lock = Any()
    private var held: JSONObject? = null
    private var heldAt = 0L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val drop = Runnable { forget() }

    // Held here: Perf keeps its trimmables weakly.
    private val trimmer = Perf.Trimmable { if (it < 1f) forget() }.also { Perf.register(it) }

    fun file(ctx: Context) = File(ctx.filesDir, "pick.json")

    /** The parsed file, or null when there is none (or it is broken). */
    fun json(ctx: Context): JSONObject? {
        val f = file(ctx)
        val stamp = f.lastModified()
        if (stamp == 0L) return null
        // One reader at a time: a second page asking meanwhile waits for this read, not a read of its own.
        synchronized(lock) {
            held?.takeIf { heldAt == stamp }?.let { touch(); return it }
            val o = try { JSONObject(f.readText()) } catch (_: Throwable) { return null }
            held = o
            heldAt = stamp
            Cinemas.learn(o)
            touch()
            return o
        }
    }

    /** True when the file is already read and kept: [json] then answers at once, even on the main thread. */
    fun ready(ctx: Context): Boolean = synchronized(lock) { held != null && heldAt == file(ctx).lastModified() }

    /**
     * The page's data from pick.json: at once when the file is kept ([ready]), otherwise read on a
     * thread (near 3 MB: seconds on a weak TV, the page froze as it opened) and handed back on the
     * main thread while [a] is still open.
     */
    fun <T> load(a: android.app.Activity, read: () -> T, done: (T) -> Unit) {
        if (ready(a)) {
            done(read())
            return
        }
        loadAway(a, read, done)
    }

    /** [load] for a page whose data also asks the watch records: never on the main thread, kept or not. */
    fun <T> loadAway(a: android.app.Activity, read: () -> T, done: (T) -> Unit) {
        Thread({
            val got = read()
            a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) done(got) }
        }, "lexia-pageload").start()
    }

    /** A new file was just written from [o]: the pages share it without reading the file again. */
    fun wrote(ctx: Context, o: JSONObject) {
        synchronized(lock) {
            held = o
            heldAt = file(ctx).lastModified()
            Cinemas.learn(o)
            touch()
        }
    }

    /** Starts reading at app start, while the home screen is being built. */
    fun warm(ctx: Context) {
        val app = ctx.applicationContext
        Thread({ json(app) }, "lexia-pickfile").also { it.isDaemon = true }.start()
    }

    private fun forget() = synchronized(lock) {
        held = null
        heldAt = 0L
    }

    private fun touch() {
        main.removeCallbacks(drop)
        main.postDelayed(drop, KEEP_MS)
    }
}
