package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.widget.ImageView

/**
 * Bitmap cache with a size limit in megabytes, used like a map. Smaller on a tight TV, and given
 * back in steps when Android runs short of memory (Perf.trim).
 */
class BitmapCache(megabytes: Int) : Perf.Trimmable {
    private val lru = object : LruCache<String, Bitmap>(maxOf(4, Perf.pageCacheMb(megabytes)) * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    init {
        Perf.register(this)
    }

    override fun trimTo(fraction: Float) = lru.trimToSize((lru.maxSize() * fraction).toInt())

    operator fun get(key: String): Bitmap? = lru.get(key)
    operator fun set(key: String, value: Bitmap) {
        lru.put(key, value)
    }

    fun containsKey(key: String) = lru.get(key) != null
    fun putAll(m: Map<String, Bitmap>) = m.forEach { (k, v) -> lru.put(k, v) }
    fun clear() = lru.evictAll()
}

/** Small shared picture cache and loader for TMDB images. */
object Img {
    /** A picture kept in memory and the width it was decoded for (0: its own full size). */
    internal class Kept(val bmp: Bitmap, val asked: Int)

    private val cache = object : LruCache<String, Kept>(Perf.pictureCacheMb() * 1024 * 1024) {
        override fun sizeOf(key: String, value: Kept) = value.bmp.byteCount
    }

    /** Decoded for [asked] (0: full size): enough for a view [want] wide. */
    internal fun covers(asked: Int, bmpWidth: Int, want: Int): Boolean =
        asked <= 0 || want in 1..asked || (want > 0 && bmpWidth >= want)

    /**
     * The picture kept for [url], if it is sharp enough for [width]. The same address is asked at
     * different widths (the source page's backdrop full screen, its small card 176 wide): a copy
     * decoded small never stands in for a big one.
     */
    internal fun cached(url: String, width: Int): Bitmap? =
        cache.get(url)?.takeIf { covers(it.asked, it.bmp.width, width) }?.bmp

    /** Any copy kept for [url], whatever its size (a stand-in while the sharp one comes). */
    fun anyCached(url: String): Bitmap? = cache.get(url)?.bmp

    /** Keeps [bmp] for [url]; a smaller copy never replaces a bigger one already kept. */
    internal fun keep(url: String, bmp: Bitmap, asked: Int) {
        val old = cache.get(url)
        if (old != null && old.bmp !== bmp && !biggerThan(asked, bmp.width, old)) return
        cache.put(url, Kept(bmp, asked))
    }

    private fun biggerThan(asked: Int, width: Int, old: Kept): Boolean {
        if (old.asked <= 0) return false
        if (asked <= 0) return true
        return asked > old.asked || width > old.bmp.width
    }

    // Held here: Perf keeps its trimmables weakly.
    private val trimmer = Perf.Trimmable { cache.trimToSize((cache.maxSize() * it).toInt()) }.also { Perf.register(it) }

    fun clear() = cache.evictAll()

    /**
     * Pictures come in six at a time, not one thread each (a home screen asks for a hundred at once,
     * which made weak TVs stutter). The screen opened last goes first: a page in front never waits
     * behind the posters of the one under it. Within a screen, in the order asked. Three at a time
     * on a tight TV, and a little below the screen's priority: decoding never holds up the remote.
     */
    private class Job(val rank: Int, val seq: Long, val run: Runnable) : Runnable, Comparable<Job> {
        override fun run() = run.run()
        override fun compareTo(other: Job) = if (rank != other.rank) other.rank.compareTo(rank) else seq.compareTo(other.seq)
    }

    private val pool = java.util.concurrent.ThreadPoolExecutor(
        Perf.imageThreads, Perf.imageThreads, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.PriorityBlockingQueue<Runnable>(), Perf.quietThreads("img")
    ).also { it.allowCoreThreadTimeOut(true) }

    private val ranks = java.util.WeakHashMap<Activity, Int>()
    private var nextRank = 0
    private val seq = java.util.concurrent.atomic.AtomicLong()

    /** Runs [job] off the main thread, in the picture queue of [a]. */
    fun run(a: Activity, job: Runnable) {
        val rank = synchronized(ranks) { ranks.getOrPut(a) { ++nextRank } }
        pool.execute(Job(rank, seq.incrementAndGet(), job))
    }

    /** Loads a TMDB image into [into]; [skipDark] drops logos too dark to see on the hero. */
    fun load(
        a: Activity,
        size: String,
        path: String,
        width: Int,
        into: ImageView,
        opaque: Boolean = true,
        skipDark: Boolean = false,
        done: (Boolean) -> Unit = {}
    ) {
        if (path.isEmpty()) {
            done(false)
            return
        }
        // A full address (an add-on's picture) is loaded as it is; anything else is a TMDB path.
        val url = if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/$size$path"
        cached(url, width)?.let {
            into.setImageBitmap(it)
            done(true)
            return
        }
        into.tag = url
        // A soft light passes over the card while the picture is on its way.
        if (opaque) into.setImageDrawable(Fx.Shimmer(C.CARD, 0f))
        // Big pictures (the hero, a film page) don't wait behind a row of posters.
        val big = size == "original" || size == "w1280"
        val job = Runnable {
            // Gone from the screen, or given another picture, before its turn came.
            if (a.isFinishing || into.tag != url) {
                a.runOnUiThread { done(false) }
                return@Runnable
            }
            if (opaque && !path.startsWith("http") && size != "w92") tinyFirst(a, path, url, into) { into.tag == url }
            var bmp = Net.bitmap(url, width, opaque) { !a.isFinishing && into.tag == url }
            if (bmp != null && skipDark && isDark(bmp)) bmp = null
            a.runOnUiThread {
                if (bmp != null) keep(url, bmp, width)
                // The view may have been reused for another picture meanwhile.
                if (into.tag == url && bmp != null) Fx.fadeIn(into, bmp)
                done(bmp != null)
            }
        }
        // A thread each, as before: a big picture never waits behind another one stuck on a slow
        // connection (a shared queue could hold a film page's picture for its whole timeout).
        if (big) Thread(job).start() else run(a, job)
    }

    /**
     * Bulanıktan nete: a TMDB picture ([path], wanted as [url]) not on disk yet first shows as its
     * tiny copy (w92, a few kilobytes), softly blurred, while the card still shows its placeholder;
     * the sharp one then fades in over it, as on Apple TV. Call it off the main thread, before the
     * sharp picture is fetched. Nothing in light mode.
     */
    fun tinyFirst(a: Activity, path: String, url: String, into: ImageView, wanted: () -> Boolean) {
        if (Fx.lite || path.isEmpty() || Net.onDisk(url)) return
        val tiny = Net.bitmap("https://image.tmdb.org/t/p/w92$path", 92, true)?.let { Fx.soften(it) ?: it } ?: return
        a.runOnUiThread {
            if (!a.isFinishing && wanted() && into.drawable is Fx.Shimmer) into.setImageBitmap(tiny)
        }
    }

    /** True for logos so dark they would vanish on the dark hero. */
    fun isDark(b: Bitmap): Boolean {
        val s = Bitmap.createScaledBitmap(b, 32, 12, true)
        var sum = 0.0
        var n = 0
        for (x in 0 until s.width) for (y in 0 until s.height) {
            val p = s.getPixel(x, y)
            if (Color.alpha(p) < 100) continue
            sum += (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) / 255.0
            n++
        }
        if (s !== b) s.recycle()
        return n > 0 && sum / n < 0.35
    }

    /** The picture an [ImageView] shows, also while it still fades in over its placeholder (its last layer). */
    fun bitmapOf(v: ImageView): android.graphics.Bitmap? = when (val d = v.drawable) {
        is android.graphics.drawable.BitmapDrawable -> d.bitmap
        is android.graphics.drawable.TransitionDrawable ->
            (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
        else -> null
    }
}
