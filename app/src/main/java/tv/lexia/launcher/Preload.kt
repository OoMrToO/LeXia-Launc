package tv.lexia.launcher

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Film sayfası boş açılmasın: when the remote stays on a poster a moment, its film page is readied in
 * the background: the details TMDB adds to a title that came without them (trailer, logo, cast…)
 * and the page's big picture, on disk. Pressing then opens a full page at once. One at a time;
 * moving on cancels what has not started. Nothing in light mode.
 */
object Preload {
    private const val DWELL_MS = 1500L
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private val busy = AtomicBoolean(false)
    /** Titles completed from TMDB, by key. */
    private val full = LruCache<String, Pick>(60)

    fun soon(a: Activity, p: Pick) {
        pending?.let { handler.removeCallbacks(it) }
        if (Fx.lite || p.id <= 0) return
        val app = a.applicationContext
        val width = a.resources.displayMetrics.widthPixels
        val r = Runnable { go(app, p, width) }
        pending = r
        handler.postDelayed(r, DWELL_MS)
    }

    /** The fuller copy of [p] when one was readied, else [p] itself. */
    fun better(p: Pick): Pick = full.get(p.key) ?: p

    /** [whole], completed elsewhere: the next page of this title need not ask again. */
    internal fun keep(whole: Pick) { full.put(whole.key, whole) }

    /** [p] with its trailer, asked of TMDB when it came without one (network: not on the main thread). */
    internal fun whole(p: Pick): Pick {
        val known = better(p)
        if (known.trailer.isNotEmpty() || p.id <= 0 || full.get(p.key) != null) return known
        return (try { TmdbDiscover.complete(p) } catch (_: Exception) { null })?.also { full.put(p.key, it) } ?: p
    }

    /** The story of [p], asked of TMDB when it came without one: a similar film of the day's list (network: not on the main thread). */
    internal fun story(p: Pick): String = p.overview.ifBlank { whole(p).overview }

    private fun go(app: android.content.Context, p: Pick, width: Int) {
        if (!busy.compareAndSet(false, true)) return
        Thread {
            try {
                val needs = p.trailer.isEmpty() || p.logo.isEmpty() || p.cast.isEmpty()
                val page = if (needs && full.get(p.key) == null) {
                    (try { TmdbDiscover.complete(p) } catch (e: Exception) { null })?.also { full.put(p.key, it) } ?: p
                } else better(p)
                // The film page's own picture and logo, at the sizes it asks for.
                if (page.backdrop.startsWith("/")) Net.keep("https://image.tmdb.org/t/p/" + Img.backdropSize(width) + page.backdrop)
                if (page.logo.startsWith("/")) Net.keep("https://image.tmdb.org/t/p/" + Img.logoSize(page.logo, width * LogoName.Place.PAGE.asked / 1920) + page.logo)
            } catch (e: Exception) {
            } finally {
                busy.set(false)
            }
        }.start()
    }
}
