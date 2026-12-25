package tv.lexia.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView

/**
 * Two pictures over each other, one turning into the other (cila, 25 Aralık). At every moment the two make up one
 * whole picture: each fading on its own, a quarter of what is under them showed through half way, and every change
 * went dark for a moment. [most]: how strongly the page shows them.
 */
internal class Dissolve(private val one: ImageView, private val two: ImageView, private val most: Float = 1f) {
    /** Holds the picture shown, or coming in. */
    var front: ImageView = one
        private set

    /** How far the change is, and whether there was a last picture. */
    private var turning: ValueAnimator? = null
    private var come = 1f
    private var had = false
    /** How much of them is seen (nothing under a trailer), and how much is meant to be. */
    private var lifting: ValueAnimator? = null
    private var seen = 1f
    private var aim = 1f

    private fun other(v: ImageView) = if (v === one) two else one

    /** [d] takes the last one's place; null: that one goes. */
    fun to(d: Drawable?) {
        turning?.cancel()
        // Changed again on the way: the one seen more stays, the next one takes the other's place.
        val last = if (come < 0.5f) other(front) else front
        had = last.drawable != null
        front = other(last)
        front.setImageDrawable(d)
        come = 0f
        stand()
        turning = run(0f, 1f, MS) { come = it }
    }

    /** They step back to [to] of themselves (0: not drawn at all), or come again (1). */
    fun level(to: Float, ms: Long) {
        aim = to
        lifting?.cancel()
        lifting = run(seen, to, ms) { seen = it }
    }

    /** Something else comes now. The last picture, only just on its way back from under a trailer, does not show for a moment. */
    fun next() {
        if (aim == 0f || seen >= 0.2f) return
        turning?.cancel()
        lifting?.cancel()
        front.setImageDrawable(null)
        come = 1f
        seen = aim
        stand()
    }

    private fun run(from: Float, to: Float, ms: Long, step: (Float) -> Unit): ValueAnimator? {
        if (Fx.lite || from == to) {
            step(to)
            stand()
            return null
        }
        return ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            addUpdateListener {
                step(it.animatedValue as Float)
                stand()
            }
            start()
        }
    }

    private fun stand() {
        val last = other(front)
        val coming = if (front.drawable == null) 0f else most * seen * come
        val going = if (had) most * seen * (1 - come) else 0f
        // The upper one lets just so much of the lower one through that the two add up.
        val above = (one.parent as? ViewGroup)?.run { indexOfChild(front) > indexOfChild(last) } != false
        val upper = if (above) coming else going
        val lower = if (above) going else coming
        (if (above) front else last).alpha = upper
        (if (above) last else front).alpha = if (upper >= 1f) 0f else (lower / (1 - upper)).coerceAtMost(1f)
    }

    companion object {
        const val MS = 700L
    }
}

/**
 * Ad ve resim birlikte (25 Aralık): the words about a film on a page with its picture behind. They wait for that picture
 * (at most [Behind.WAIT]); as it comes the last film's go, and the new ones come up while it takes over, so that a name
 * never stands over another film's picture. A film passed over writes none. [lines]: what is written; [late]: that picture
 * takes too long, the last film's has to go from behind the words; [own]: the page brings its new words in itself.
 */
internal class Words(private val late: () -> Unit = {}, private val own: Boolean = false, private val lines: () -> List<View>) {
    private val handler = Handler(Looper.getMainLooper())
    private var next: ((Boolean) -> Unit)? = null
    private var then: () -> Unit = {}
    /** The last film's words are on their way out; and: they are gone, or going. */
    private var going = false
    private var away = false
    private val over = Runnable {
        late()
        now()
    }
    private val write = Runnable {
        val show = next ?: return@Runnable
        val more = then
        drop()
        if (own) back()
        show(true)
        more()
        if (!own) back()
    }

    /** A film's words are still to be written. */
    val wait: Boolean get() = next != null

    /** [show] writes the film's words: with its picture ([now]), or at once when there is none to [wait] for. It is told whether they waited. */
    fun put(wait: Boolean, show: (Boolean) -> Unit) {
        drop()
        if (!wait || Fx.lite) {
            if (own && away) back()
            show(false)
            if (away) back()
            return
        }
        next = show
        handler.postDelayed(over, Behind.WAIT)
    }

    /** The picture is coming in (or will not come). [then]: what its film's words take from it, once they are written. */
    fun now(then: () -> Unit = {}) {
        if (next == null) return then()
        this.then = then
        if (going) return
        handler.removeCallbacks(over)
        going = true
        away = true
        for (v in lines()) v.animate().alpha(0f).setStartDelay(0).setDuration(OUT).start()
        handler.postDelayed(write, OUT)
    }

    private fun back() {
        away = false
        for (v in lines()) {
            v.animate().cancel()
            v.alpha = if (own) 1f else 0f
            if (!own) v.animate().alpha(1f).setStartDelay(0).setDuration(IN).start()
        }
    }

    fun drop() {
        handler.removeCallbacksAndMessages(null)
        next = null
        then = {}
        going = false
    }

    companion object {
        /** The last film's words go, the new one's come: half way with the pictures ([Dissolve.MS]). */
        const val OUT = 180L
        const val IN = 320L
    }
}

/**
 * The film's picture behind the home screen's rows, Keşfet, Takvim and Hafta sonu, and its change for the next film's
 * ([Dissolve]). The big picture is several megabytes: until it is here its small copy stands in, softly. A film without
 * a picture, or one whose picture is late, does not have the last film's under its name. [full]: in full colour in light
 * mode too; [work]: more to do with a picture, off the main thread, before it is shown; [empty]: behind the words of a
 * film with no picture; [shade]: what lies over it, deeper behind the words of a bright one ([Shade.suit]).
 */
internal class Behind(
    private val a: Activity, one: ImageView, two: ImageView, most: Float = 1f, private val full: () -> Boolean = { false },
    private val work: (String, Bitmap) -> Unit = { _, _ -> }, private val empty: () -> Drawable? = { null }, private val shade: Shade? = null
) {
    private val turn = Dissolve(one, two, most)
    /** The film's own colour, 0 until its picture is in. */
    var tone = 0
        private set

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var asked = ""
    private var shown = ""
    private var missed = false
    /** No film's picture is on the page. */
    private var bare = false
    private var told: (ImageView?, ImageView?) -> Unit = { _, _ -> }
    /** What the picture shown needs of the shade over it, and whether a trailer covers it. */
    private var need: FloatArray? = null
    private var covered = false
    private val late = Runnable { if (shown != asked) put(null) }

    /** The picture [path] is on the page already. */
    fun has(path: String) = path.isNotEmpty() && shown == path

    /** The page stands in the dark: its film has no picture. */
    val dark: Boolean get() = bare

    /** Another film's picture is on the page, and [path]'s is to take its place: its words wait for it ([Words]). */
    fun turns(path: String) = path.isNotEmpty() && shown.isNotEmpty() && shown != path && !bare

    /**
     * From now on the page is about the film with the picture [path]. [came]: it is coming in, on the first view given;
     * the second one holds its small copy when the sharp one takes over from that. Neither: it has no picture.
     */
    fun film(path: String, came: (ImageView?, ImageView?) -> Unit) {
        told = came
        if (path == asked && path.isNotEmpty()) {
            if (shown == path) came(turn.front, null)
            // One that did not come is asked for again.
            if (missed) read(path)
            return
        }
        asked = path
        handler.removeCallbacks(late)
        turn.next()
        if (path.isEmpty()) return none()
        handler.postDelayed(late, WAIT)
        read(path)
    }

    private fun read(path: String) {
        missed = false
        val width = a.resources.displayMetrics.widthPixels
        val url = Img.backdrop(path, width)
        // Passed over while it downloaded: kept on disk, not decoded (about 8 MB each).
        val wanted = { asked == path && !a.isFinishing }
        fun show(b: Bitmap?, small: Boolean) {
            var c = 0
            var n: FloatArray? = null
            if (b != null && wanted()) {
                c = Fx.accent(b)
                n = shade?.need(b)
                work(path, b)
            }
            a.runOnUiThread { if (!small || shown != path) here(path, b, c, n) }
        }
        Thread {
            Perf.belowScreen()
            var b = Img.cached(url, width)
            if (b == null && !Fx.lite && path.startsWith("/") && !Net.onDisk(url)) Thread {
                Perf.belowScreen()
                Net.bitmap("https://image.tmdb.org/t/p/w300$path", 300, true, wanted = wanted)?.let { Fx.soften(it) }?.let { show(it, small = true) }
            }.start()
            if (b == null) b = Net.bitmap(url, width, true, fullColour = full(), wanted = wanted)
            // The full one did not come: the 1280 one.
            if (b == null && path.startsWith("/") && wanted()) b = Net.bitmap("https://image.tmdb.org/t/p/w1280$path", width, true, fullColour = full(), wanted = wanted)
            show(b, small = false)
        }.start()
    }

    private fun here(path: String, b: Bitmap?, c: Int, n: FloatArray?) {
        if (asked != path || a.isFinishing || a.isDestroyed) return
        // Its small copy stays when the sharp one does not come.
        if (b == null) {
            missed = true
            if (shown != path) none()
            return
        }
        val small = turn.front.takeIf { shown == path }
        shown = path
        tone = c
        put(b, n)
        told(turn.front, small)
    }

    private fun none() {
        shown = ""
        tone = 0
        put(null)
        told(null, null)
    }

    private fun put(b: Bitmap?, n: FloatArray? = null) {
        handler.removeCallbacks(late)
        if (b == null && bare) return
        bare = b == null
        need = n
        suit(Dissolve.MS)
        turn.to(if (b != null) BitmapDrawable(a.resources, b) else empty())
    }

    /** A trailer plays over the picture ([on]): it is not drawn. It ended, or gathers more of itself: the film's picture again. */
    fun cover(on: Boolean, ms: Long) {
        covered = on
        suit(ms)
        turn.level(if (on) 0f else 1f, ms)
    }

    /** The shade as the picture on the page needs it. */
    fun suit(ms: Long) { shade?.suit(if (covered) null else need, ms) }

    /** The page is about no film any more. */
    fun leave(ms: Long) {
        asked = ""
        shown = ""
        need = null
        handler.removeCallbacks(late)
        cover(true, ms)
    }

    /** The page is about a film again. */
    fun enter(ms: Long) = cover(false, ms)

    companion object {
        /** How long a new film's words (and the last film's picture) wait for its picture. */
        const val WAIT = 700L
    }
}
