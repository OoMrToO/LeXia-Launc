package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.widget.ImageView
import com.nuvio.tv.LeXiaLogo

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
        cache.get(url)?.takeIf { covers(it.asked, it.bmp.width, width) }?.bmp ?: about[url]?.let { a ->
            a.bmp.get()?.takeIf { covers(a.asked, it.width, width) }
        }

    /** Full-screen pictures a page still shows (this does not hold them): not read and decoded once more for the next page. */
    private class About(val bmp: java.lang.ref.WeakReference<Bitmap>, val asked: Int)
    private val about = java.util.concurrent.ConcurrentHashMap<String, About>()

    /** [bmp] was read from [url] for a view [asked] wide. */
    internal fun made(url: String, bmp: Bitmap, asked: Int) {
        if (bmp.width < 1000) return
        about.values.removeAll { it.bmp.get() == null }
        about[url] = About(java.lang.ref.WeakReference(bmp), asked)
    }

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

    fun clear() {
        cache.evictAll()
        about.clear()
    }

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

    /**
     * One ask of [load]: put on the view the moment it is asked (also for a picture already in memory
     * and for none at all), so only the latest ask may decode, draw or answer. An address alone was not
     * enough: an older ask for the same picture at another width, or one for a picture already shown
     * from memory, still came in over the newer one.
     */
    private class Ask

    /** Where a picture comes from and where its work runs; tests swap them for ones they control. */
    internal var fetch: (String, Int, Boolean, () -> Boolean) -> Bitmap? = { u, w, o, wanted -> Net.bitmap(u, w, o, wanted = wanted) }
    internal var start: ((String, Runnable) -> Unit)? = null

    /** The address of the full-screen film picture [path] on a screen [width] wide. */
    fun backdrop(path: String, width: Int): String =
        if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/${backdropSize(width)}$path"

    /** Big pictures on their way for a page about to open ([ahead]), by address: that page's own ask waits for them. */
    private val coming = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.FutureTask<Bitmap?>>()

    /**
     * Reads the full-screen picture [path] before the page that shows it opens. [soft]: its tiny blurred copy
     * first, when it is not on disk yet; [done]: the picture, now in memory. Both on the main thread, and
     * neither when it does not come.
     */
    fun ahead(a: Activity, path: String, width: Int, soft: (Bitmap) -> Unit, done: (Bitmap) -> Unit) {
        val url = backdrop(path, width)
        val task = java.util.concurrent.FutureTask { fetch(url, width, true) { !a.isFinishing } }
        if (coming.putIfAbsent(url, task) != null) return
        Thread {
            Perf.belowScreen()
            try {
                if (!path.startsWith("http") && !Net.onDisk(url)) Thread {
                    Perf.belowScreen()
                    val tiny = fetch("https://image.tmdb.org/t/p/w92$path", 92, true) { !task.isDone }?.let { Fx.soften(it) ?: it }
                    if (tiny != null) a.runOnUiThread { if (!task.isDone && !a.isDestroyed) soft(tiny) }
                }.start()
                task.run()
                task.get()?.let { Fx.accent(it) }
            } catch (_: Exception) {
            } finally {
                a.runOnUiThread {
                    val b = try { task.get() } catch (_: Exception) { null }
                    if (b != null) keep(url, b, width)
                    coming.remove(url, task)
                    if (b != null && !a.isDestroyed) done(b)
                }
            }
        }.start()
    }

    /** Widest card that TMDB's 342 picture still covers, with room for the focus grow (1.15×). */
    private const val SMALL_MAX = 297

    /** A picture that came within this long after it was asked for is shown without a fade. */
    private const val INSTANT_MS = 120L

    /**
     * Loads a TMDB image into [into]; [logo]: a title logo, one too dark to see made lighter (LeXiaLogo). [over]: what
     * [into] shows stays, and the new picture comes in over it. [done] is not called for an ask that a
     * newer one on the same view has replaced.
     */
    fun load(
        a: Activity,
        size: String,
        path: String,
        width: Int,
        into: ImageView,
        opaque: Boolean = true,
        logo: Boolean = false,
        urgent: Boolean = false,
        over: Boolean = false,
        done: (Boolean) -> Unit = {}
    ) {
        val ask = Ask()
        into.tag = ask
        if (path.isEmpty()) {
            done(false)
            return
        }
        // A full address (an add-on's picture) is loaded as it is; anything else is a TMDB path. A
        // small card (a row poster, 180 px) asks TMDB's 342 picture, not the 500 one: half the
        // download, the same sharpness (still wider than the card grown on focus).
        val sized = if (size == "w500" && width in 1..SMALL_MAX) "w342" else size
        val url = if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/$sized$path"
        cached(url, width)?.let {
            if (over && bitmapOf(into) !== it) Fx.fadeIn(into, it) else into.setImageBitmap(it)
            Fx.came(into)
            done(true)
            return
        }
        // A soft light passes over the card while the picture is on its way.
        if (opaque && !over) into.setImageDrawable(Fx.Shimmer(C.CARD, 0f))
        val askedAt = android.os.SystemClock.uptimeMillis()
        // Big pictures (the hero, a film page) don't wait behind a row of posters.
        val big = size == "original" || size == "w1280"
        val job = Runnable {
            // Given another picture (or none) since: this ask is over, its answer too.
            if (into.tag !== ask) return@Runnable
            // Gone from the screen before its turn came.
            if (a.isFinishing) {
                a.runOnUiThread { if (into.tag === ask) done(false) }
                return@Runnable
            }
            if (opaque && !over && !path.startsWith("http") && size != "w92") tinyFirst(a, path, url, into) { into.tag === ask }
            // Already on its way for this page ([ahead]): that one, not read and decoded twice.
            var bmp = (if (big) coming[url]?.let { try { it.get() } catch (_: Exception) { null } } else null)
                ?: fetch(url, width, opaque) { !a.isFinishing && into.tag === ask }
            // The full-size picture (several MB) did not come: the 1280 one, so nothing stays blurred.
            // A logo's larger copy did not: the usual one.
            val less = if (size == "original") "w1280" else if (logo && size != "w500") "w500" else ""
            if (bmp == null && less.isNotEmpty() && !path.startsWith("http") && into.tag === ask && !a.isFinishing)
                bmp = fetch("https://image.tmdb.org/t/p/$less$path", width, opaque) { !a.isFinishing && into.tag === ask }
            if (bmp != null && logo) bmp = LeXiaLogo.lit(bmp)
            // Its colour with it, here: the card or page that takes it on does not stop to work it out.
            if (bmp != null && opaque) Fx.accent(bmp)
            a.runOnUiThread {
                if (bmp != null) keep(url, bmp, width)
                // The view may have been given another picture meanwhile: then nothing here is shown or said.
                if (into.tag !== ask) return@runOnUiThread
                // Read from disk in a blink (a row scrolled back to): shown at once, as if it had
                // stayed; a picture that kept the card waiting fades in.
                if (bmp != null) {
                    if (!over && android.os.SystemClock.uptimeMillis() - askedAt < INSTANT_MS) into.setImageBitmap(bmp) else Fx.fadeIn(into, bmp)
                    Fx.came(into)
                }
                done(bmp != null)
            }
        }
        start?.let { it(url, job); return }
        // A thread each, as before: a big picture never waits behind another one stuck on a slow
        // connection (a shared queue could hold a film page's picture for its whole timeout).
        // [urgent] (a platform's logo): not behind a row of posters either.
        if (big || urgent) Thread { Perf.belowScreen(); job.run() }.start() else run(a, job)
    }

    /**
     * [p]'s poster into [into]. A film without one, or whose poster does not come, gets its scene with its name on it
     * ([NamedPoster]) instead of an empty card; the real one is asked for again the next time. [done]: as in [load],
     * whether the real one came.
     */
    fun poster(a: Activity, ui: Ui, p: Pick, width: Int, into: ImageView, done: (Boolean) -> Unit = {}) {
        load(a, "w500", p.poster, width, into) { ok ->
            if (!ok && p.title.isNotBlank() && !a.isFinishing) named(a, ui, p, width, into)
            done(ok)
        }
    }

    private fun named(a: Activity, ui: Ui, p: Pick, width: Int, into: ImageView) {
        val key = "named:$width:${p.key}:${p.title}"
        cached(key, width)?.let { into.setImageBitmap(it); return }
        val ask = into.tag
        val font = ui.cinemaFont()
        run(a, Runnable {
            if (into.tag !== ask || a.isFinishing) return@Runnable
            val url = if (p.backdrop.startsWith("http")) p.backdrop else "https://image.tmdb.org/t/p/w780${p.backdrop}"
            val scene = if (p.backdrop.isEmpty()) null else fetch(url, 780, true) { !a.isFinishing && into.tag === ask }
            val b = try { NamedPoster.make(p.title, scene, width, font) } catch (_: Throwable) { return@Runnable }
            Fx.accent(b)
            a.runOnUiThread {
                // Without its scene it is for now only.
                if (scene != null || p.backdrop.isEmpty()) keep(key, b, width)
                if (into.tag === ask) Fx.fadeIn(into, b)
            }
        })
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

    /**
     * The TMDB size for a full-screen film picture [widthPx] wide: "original" on a screen wider than
     * 1280, except on a tight TV (Perf.tight), where the several-MB download and its decoding cost
     * more than the sharpness gives; there the 1280 one. Read from the device only, so every page
     * (and Preload) asks the same address and a picture is downloaded once.
     */
    fun backdropSize(widthPx: Int, tight: Boolean = Perf.tight): String =
        if (widthPx > 1280 && !tight) "original" else "w1280"

    /**
     * The home screen's film picture: the full one on a screen wider than 1280, but not on a weak TV
     * (14 Aralık: always the full one, 4K and several MB a film, made the TV heavy and it fell over).
     */
    fun homeBackdropSize(widthPx: Int): String = backdropSize(widthPx)

    /** Full colour for the home screen's picture, except on a weak TV, where memory is short. */
    val homeFullColour: Boolean get() = !Perf.tight

    /**
     * The TMDB size for a title logo drawn [widthPx] wide: never one that has to be stretched. TMDB
     * lists nothing between w500 and the original (up to 11 MB) for logos, but gives w780 and w1280
     * for every one of them (all 252 of the day's list, 22 Aralık): a fifth of the original's bytes.
     */
    fun logoSize(widthPx: Int): String = when {
        widthPx <= 500 -> "w500"
        widthPx <= 780 -> "w780"
        else -> "w1280"
    }

    /**
     * The title logo [path], sharp when drawn [width] wide and light enough to see; null when it does
     * not come. Call it off the main thread.
     */
    fun logo(path: String, width: Int, wanted: () -> Boolean = { true }): Bitmap? {
        val size = logoSize(width)
        val b = Net.bitmap("https://image.tmdb.org/t/p/$size$path", width, false, wanted = wanted)
            ?: if (size != "w500" && wanted()) Net.bitmap("https://image.tmdb.org/t/p/w500$path", width, false, wanted = wanted) else null
        return b?.let(LeXiaLogo::lit)
    }

    /** The picture an [ImageView] shows, also while it still fades in over its placeholder (its last layer). */
    fun bitmapOf(v: ImageView): android.graphics.Bitmap? = bitmapOf(v.drawable)

    /** The picture in [d], the coming one while it fades in; null for a placeholder. */
    fun bitmapOf(d: android.graphics.drawable.Drawable?): android.graphics.Bitmap? = when (d) {
        is android.graphics.drawable.BitmapDrawable -> d.bitmap
        is android.graphics.drawable.TransitionDrawable ->
            (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
        else -> null
    }
}
