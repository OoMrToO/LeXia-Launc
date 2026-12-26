package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.view.View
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

        // Let go here, it may still stand on a page: asked for again, it is that one, not read and decoded twice.
        override fun entryRemoved(evicted: Boolean, key: String, old: Kept, new: Kept?) {
            if (new == null) remember(key, old.bmp, old.asked)
        }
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

    /** Pictures a page still shows (this does not hold them): not read and decoded once more for the next page. */
    private class About(val bmp: java.lang.ref.WeakReference<Bitmap>, val asked: Int)
    private val about = java.util.concurrent.ConcurrentHashMap<String, About>()

    /** [bmp] was read from [url] for a view [asked] wide. */
    internal fun made(url: String, bmp: Bitmap, asked: Int) {
        if (bmp.width >= 1000) remember(url, bmp, asked)
    }

    private fun remember(url: String, bmp: Bitmap, asked: Int) {
        // Those gone are cleared away now and then, not at every picture.
        if (about.size >= 200) about.values.removeAll { it.bmp.get() == null }
        about[url] = About(java.lang.ref.WeakReference(bmp), asked)
    }

    /** Any copy kept for [url], whatever its size (a stand-in while the sharp one comes). */
    fun anyCached(url: String): Bitmap? = cache.get(url)?.bmp ?: about[url]?.bmp?.get()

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
        missed.clear()
        main.removeCallbacks(look)
        main.removeCallbacks(probe)
        synchronized(waiting) { looking = false }
        probing = false
    }

    /**
     * Pictures come in six at a time, not one thread each (a home screen asks for a hundred at once,
     * which made weak TVs stutter). The screen opened last goes first: a page in front never waits
     * behind the posters of the one under it. Within a screen, what is in sight first (25 Aralık: the row
     * looked at waited behind two hundred posters further down), then in the order asked. Three at a time
     * on a tight TV, and a little below the screen's priority: decoding never holds up the remote.
     */
    internal class Job(val rank: Int, val seq: Long, view: View?, val run: Runnable) {
        val view = view?.let { java.lang.ref.WeakReference(it) }
        /** Its view can be seen now; a job without a view is not held back. */
        @Volatile var inSight = view == null
    }

    /** Which of [jobs] is next: the page in front, then what is in sight, then the one asked first. */
    internal fun next(jobs: List<Job>): Job? =
        jobs.minWithOrNull(compareByDescending<Job> { it.rank }.thenBy { !it.inSight }.thenBy { it.seq })

    private val pool = java.util.concurrent.ThreadPoolExecutor(
        Perf.imageThreads, Perf.imageThreads, 30L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue<Runnable>(), Perf.quietThreads("img")
    ).also { it.allowCoreThreadTimeOut(true) }

    /** The pictures whose turn has not come; also the lock of [looking]. */
    private val waiting = ArrayList<Job>()
    private var looking = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val seen = android.graphics.Rect()

    /** While pictures wait: which of them can be seen now (the page may have moved on). */
    private val look = object : Runnable {
        override fun run() {
            val jobs = synchronized(waiting) {
                if (waiting.isEmpty()) looking = false
                waiting.toList()
            }
            if (jobs.isEmpty()) return
            for (j in jobs) j.view?.let { v -> j.inSight = v.get()?.let { it.isShown && it.getGlobalVisibleRect(seen) } == true }
            main.postDelayed(this, LOOK_MS)
        }
    }

    private val ranks = java.util.WeakHashMap<Activity, Int>()
    private var nextRank = 0
    private val seq = java.util.concurrent.atomic.AtomicLong()

    /** Runs [job] off the main thread, in the picture queue of [a]. */
    fun run(a: Activity, job: Runnable) = queue(a, null, job)

    private fun queue(a: Activity, view: View?, job: Runnable) {
        val rank = synchronized(ranks) { ranks.getOrPut(a) { ++nextRank } }
        val begin = synchronized(waiting) {
            waiting.add(Job(rank, seq.incrementAndGet(), view, job))
            (!looking).also { looking = true }
        }
        if (begin) main.postDelayed(look, FIRST_LOOK_MS)
        // Whose turn it is is settled as a thread comes free, not as it is asked.
        pool.execute { synchronized(waiting) { next(waiting)?.also { waiting.remove(it) } }?.run?.run() }
    }

    /**
     * A small picture that did not come (the server silent for a moment, the Wi-Fi late): its card stayed empty for
     * as long as the page was open. Now a few are asked again every now and then, and all of them as soon as one
     * comes or the internet is back. The view holds how to ask ([R.id.lexia_again]); only touched on the main thread.
     */
    private class Missed(view: ImageView, val ask: Any, val at: Long) {
        val view = java.lang.ref.WeakReference(view)
    }

    private val missed = ArrayList<Missed>()
    private var probing = false
    private val probe = Runnable {
        probing = false
        again(PROBE)
        probeLater()
    }

    private fun probeLater() {
        if (probing || missed.isEmpty()) return
        probing = true
        main.postDelayed(probe, PROBE_MS)
    }

    private fun miss(into: ImageView, ask: Any, once: () -> Unit) {
        into.setTag(R.id.lexia_again, once)
        missed.add(Missed(into, ask, android.os.SystemClock.uptimeMillis()))
        probeLater()
    }

    /** The internet is back: every picture that did not come is asked for again. On the main thread. */
    fun again() {
        Net.together.wake()
        again(Int.MAX_VALUE, 0L)
    }

    private fun again(most: Int, rest: Long = REST_MS) {
        if (missed.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        // Another picture on the view since, or its page is gone: over.
        missed.removeAll { m -> m.view.get().let { it == null || it.tag !== m.ask || !it.isAttachedToWindow } }
        val turn = missed.filter { now - it.at >= rest }.take(most)
        missed.removeAll(turn)
        for (m in turn) (m.view.get()?.getTag(R.id.lexia_again) as? Function0<*>)?.invoke()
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

    /** How soon the waiting pictures are looked over, and how often after. */
    private const val FIRST_LOOK_MS = 50L
    private const val LOOK_MS = 200L

    /** Pictures that did not come: this many tried again each time, this often, one at most [TRIES] times. */
    private const val PROBE = 3
    private const val PROBE_MS = 12_000L
    private const val REST_MS = 3_000L
    private const val TRIES = 8

    /**
     * From this width on a picture first shows as its tiny blurred copy ([tinyFirst]). A poster in a row is small
     * itself: its tiny copy only made every one of them two downloads, and the row came later for it (25 Aralık).
     */
    internal const val TINY_FROM = 400

    /**
     * Loads a TMDB image into [into]; [logo]: a title logo, one too dark to see made lighter (LeXiaLogo). [over]: what
     * [into] shows stays, and the new picture comes in over it. [done] is not called for an ask that a
     * newer one on the same view has replaced, nor once it is no longer [wanted] (the list was changed meanwhile).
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
        wanted: () -> Boolean = { true },
        done: (Boolean) -> Unit = {}
    ) = load(a, size, path, width, into, opaque, logo, urgent, over, 0, wanted, done)

    private fun load(
        a: Activity, size: String, path: String, width: Int, into: ImageView,
        opaque: Boolean, logo: Boolean, urgent: Boolean, over: Boolean, tried: Int, wanted: () -> Boolean, done: (Boolean) -> Unit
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
        val usual = if (size == "w500" && width in 1..SMALL_MAX) "w342" else size
        val sized = if (logo) logoSize(path, width, usual) else usual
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
        val big = size == FULL || size == SCREEN || size == "w1280"
        val job = Runnable {
            // Given another picture (or none) since: this ask is over, its answer too.
            if (into.tag !== ask || !wanted()) return@Runnable
            // Gone from the screen before its turn came.
            if (a.isFinishing) {
                a.runOnUiThread { if (into.tag === ask) done(false) }
                return@Runnable
            }
            if (opaque && !over && width >= TINY_FROM && !path.startsWith("http") && size != "w92") tinyFirst(a, path, url, into) { into.tag === ask }
            // Already on its way for this page ([ahead]): that one, not read and decoded twice.
            var bmp = (if (big) coming[url]?.let { try { it.get() } catch (_: Exception) { null } } else null)
                ?: fetch(url, width, opaque) { !a.isFinishing && into.tag === ask && wanted() }
            // The full-size picture (several MB) did not come: the 1280 one, so nothing stays blurred.
            // A logo's larger copy did not: the usual one.
            val less = if (size == FULL || size == SCREEN) "w1280" else if (logo && sized != "w500") "w500" else ""
            if (bmp == null && less.isNotEmpty() && !path.startsWith("http") && into.tag === ask && !a.isFinishing)
                bmp = fetch("https://image.tmdb.org/t/p/$less$path", width, opaque) { !a.isFinishing && into.tag === ask && wanted() }
            if (bmp != null && logo) bmp = LeXiaLogo.lit(bmp)
            // Its colour with it, here: the card or page that takes it on does not stop to work it out.
            if (bmp != null && opaque) Fx.accent(bmp)
            a.runOnUiThread {
                if (bmp != null) keep(url, bmp, width)
                // The view may have been given another picture meanwhile: then nothing here is shown or said.
                if (into.tag !== ask || !wanted()) return@runOnUiThread
                // Read from disk in a blink (a row scrolled back to): shown at once, as if it had
                // stayed; a picture that kept the card waiting fades in.
                if (bmp != null) {
                    if (!over && android.os.SystemClock.uptimeMillis() - askedAt < INSTANT_MS) into.setImageBitmap(bmp) else Fx.fadeIn(into, bmp)
                    Fx.came(into)
                }
                done(bmp != null)
                // One that had not come before is in: the server answers again, so all the others are asked for too.
                if (bmp != null) { if (tried > 0) again(Int.MAX_VALUE) }
                else if (opaque && !logo && !big && tried < TRIES && into.tag === ask && !a.isDestroyed) miss(into, ask) {
                    // What stands there meanwhile (its named card) stays until the picture is in.
                    load(a, size, path, width, into, opaque, logo, urgent, true, tried + 1, wanted) { if (it) done(true) }
                }
            }
        }
        start?.let { it(url, job); return }
        // A thread each, as before: a big picture never waits behind another one stuck on a slow
        // connection (a shared queue could hold a film page's picture for its whole timeout).
        // [urgent] (a platform's logo): not behind a row of posters either.
        if (big || urgent) Thread { Perf.belowScreen(); job.run() }.start() else queue(a, into, job)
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
     * The TMDB size for a full-screen film picture [widthPx] wide: the screen's own size on a screen 1920 wide
     * (measured on 24 films, 25 Aralık: every one has it, half the original's bytes and a third of the time to
     * decode, since most originals are 4K), the original on a wider one; 1280 on a tight TV (Perf.tight). Read from
     * the device only, so every page (and Preload) asks the same address and a picture is downloaded once.
     */
    fun backdropSize(widthPx: Int, tight: Boolean = Perf.tight): String = when {
        widthPx <= 1280 || tight -> "w1280"
        widthPx <= 1920 -> SCREEN
        else -> FULL
    }

    /** TMDB's 1920×1080 copy of a film picture. */
    internal const val SCREEN = "w1920_and_h1080_bestv2"
    internal const val FULL = "original"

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

    /** The same for the logo at [path]: one whose own file is smaller than that as it is, not stretched by TMDB ([Logos.tell]). */
    fun logoSize(path: String, widthPx: Int, usual: String = logoSize(widthPx)): String =
        if (Logos.ownWidth(path) in 1 until widthPx) FULL else usual

    /**
     * The title logo [path], sharp when drawn [width] wide and light enough to see; null when it does
     * not come. Call it off the main thread.
     */
    fun logo(path: String, width: Int, wanted: () -> Boolean = { true }): Bitmap? {
        val size = logoSize(path, width)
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
