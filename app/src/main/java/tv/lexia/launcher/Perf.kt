package tv.lexia.launcher

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Process
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * LeXia's performance engine, kept small on purpose:
 *  - what this TV can afford, read once from what Android reliably says (low-RAM flag, memory class,
 *    total memory, cores);
 *  - one quiet lane for work nobody is waiting for (lists read ahead, badges), at a lower priority
 *    than the screen and the remote, never the same job twice at once;
 *  - memory given back in steps when Android asks, instead of throwing every picture away at the
 *    first sign (which made the home screen load its pictures again and stutter).
 */
internal object Perf {
    // ---------- What this TV can afford ----------

    /** 0: tight (low-RAM flag, or ≤ 1.5 GB in all, or a small app heap), 1: ordinary, 2: roomy (3 GB+, 4+ cores). */
    @Volatile var tier: Int = 1
        private set
    @Volatile private var known = false
    /** 2 GB or more, and pictures kept outside the app's own heap (Android 8+): more posters may stay ([pictureCacheMb]). */
    @Volatile var roomForPictures = false
        private set

    /** The heap this app may use, in megabytes (largeHeap counts). */
    @Volatile var heapMb: Int = (Runtime.getRuntime().maxMemory() / 1024 / 1024).toInt()
        private set

    val tight: Boolean get() = tier == 0

    /** Reads the device once (Application.onCreate); before that, an ordinary TV is assumed. */
    fun init(ctx: Context) {
        if (known) return
        known = true
        heapMb = (Runtime.getRuntime().maxMemory() / 1024 / 1024).toInt()
        tier = try {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            roomForPictures = Build.VERSION.SDK_INT >= 26 && !am.isLowRamDevice && mi.totalMem / 1024 / 1024 >= ROOM_MB
            classify(am.isLowRamDevice, mi.totalMem / 1024 / 1024, heapMb, Runtime.getRuntime().availableProcessors())
        } catch (e: Exception) {
            1
        }
    }

    /** The tier for these readings (pure, so it can be tested without a TV). */
    internal fun classify(lowRam: Boolean, totalMb: Long, heapMb: Int, cores: Int): Int = when {
        lowRam || (totalMb in 1..1536) || heapMb < 128 -> 0
        totalMb >= 3000 && cores >= 4 && heapMb >= 256 -> 2
        else -> 1
    }

    /** Pictures decoded at once: three on a tight TV (each decode competes with the remote), six otherwise. */
    val imageThreads: Int get() = if (tight) 3 else 6

    /** What a 2 GB TV tells of its memory (the system keeps a part for itself). */
    private const val ROOM_MB = 1_700

    /**
     * The shared poster cache (Img): an eighth of the heap, up to 48 MB; up to 24 MB on a tight TV. Half as
     * much again on a TV with [room] (kullanıcı, 24 Aralık: posters that had been seen were read again).
     * Given back when memory runs low ([trim]).
     */
    fun pictureCacheMb(heap: Int = heapMb, tight: Boolean = this.tight, room: Boolean = roomForPictures): Int = when {
        tight -> minOf(24, heap / 8)
        room -> minOf(72, heap * 3 / 16)
        else -> minOf(48, heap / 8)
    }.coerceAtLeast(4)

    /**
     * The home screen's full-screen pictures (about 8 MB each): four on a tight TV (the page cache
     * halves what is asked there), six on an ordinary one, eight on a roomy one. It was a fifth of the heap, up to 96 MB (twelve pictures),
     * which on a 2 GB TV left the player short and Android then closed the home screen behind it
     * (coming back opened it from scratch, slowly). The next film's picture is still read ahead.
     */
    fun backdropCacheMb(heap: Int = heapMb, tier: Int = this.tier): Int =
        minOf(when (tier) { 0 -> 64; 2 -> 64; else -> 48 }, heap / 5).coerceAtLeast(16)

    /** A page's own picture cache of [wanted] MB, smaller on a tight TV. */
    fun pageCacheMb(wanted: Int): Int = if (tight) maxOf(4, wanted / 2) else wanted

    // ---------- Work nobody is waiting for ----------

    /** Threads a little below normal: the screen and the remote always come first. Glide uses the same. */
    fun quietThreads(name: String, priority: Int = Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE): ThreadFactory {
        val n = AtomicInteger()
        return ThreadFactory { r ->
            Thread({
                try { Process.setThreadPriority(priority) } catch (_: Throwable) {}
                r.run()
            }, "lexia-$name-${n.incrementAndGet()}").also { it.isDaemon = true }
        }
    }

    /** Puts the calling thread a little below the screen and the remote (as [quietThreads]). */
    fun belowScreen() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE) } catch (_: Throwable) {}
    }

    private val lane = ThreadPoolExecutor(
        2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        quietThreads("later", Process.THREAD_PRIORITY_BACKGROUND)
    ).also { it.allowCoreThreadTimeOut(true) }

    /** Jobs that wait for the internet: on a slow one they held [lane] for many seconds, and the bell and a film page's marks stood behind them. */
    private val slow = ThreadPoolExecutor(
        2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        quietThreads("fetch", Process.THREAD_PRIORITY_BACKGROUND)
    ).also { it.allowCoreThreadTimeOut(true) }

    private val running: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Runs [job] on the quiet lane. While a job of the same [name] is waiting or running, another
     * one is dropped (coming home three times quickly reads Keşfet's list once). Errors are swallowed:
     * this work is never worth a crash.
     */
    fun later(name: String, job: () -> Unit): Boolean = on(lane, name, job)

    /** As [later], for a job that asks the internet: it never keeps the TV's own small jobs waiting. */
    fun fetch(name: String, job: () -> Unit): Boolean = on(slow, name, job)

    private fun on(lane: ThreadPoolExecutor, name: String, job: () -> Unit): Boolean {
        if (!running.add(name)) return false
        try {
            lane.execute {
                try { job() } catch (_: Throwable) {} finally { running.remove(name) }
            }
        } catch (e: Throwable) {
            running.remove(name)
            return false
        }
        return true
    }

    /** True while a [later] or [fetch] job of this name is waiting or running. */
    fun busy(name: String) = name in running

    // ---------- Memory given back in steps ----------

    /** Something holding memory LeXia can do without: [fraction] 0.5 halves it, 0 empties it. */
    fun interface Trimmable {
        fun trimTo(fraction: Float)
    }

    private val trimmables: MutableSet<Trimmable> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    /** Keeps [t] (weakly: a closed page's cache goes with the page) to be trimmed when memory runs short. */
    fun register(t: Trimmable) {
        trimmables.add(t)
    }

    /**
     * What a level from Android's onTrimMemory asks of us: 1 keep everything, 0.5 half, 0 all.
     * Moderate pressure while in front, or the screen just hidden, keeps the pictures (coming back to
     * the home screen stays instant); low memory, or LeXia in the background, halves them; critical
     * memory, or LeXia about to be closed, empties them (as before).
     */
    @Suppress("DEPRECATION")
    internal fun keepFor(level: Int): Float = when {
        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> 0f
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> 0.5f
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> 1f
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0f
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> 0.5f
        else -> 1f
    }

    fun trim(level: Int) = trimTo(keepFor(level))

    fun trimTo(fraction: Float) {
        if (fraction >= 1f) return
        val all = synchronized(trimmables) { trimmables.toList() }
        for (t in all) try { t.trimTo(fraction) } catch (_: Throwable) {}
    }
}
