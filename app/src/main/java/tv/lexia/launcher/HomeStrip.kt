package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * The film strip at the foot of the home screen's picture (31 Aralık): a pause button, "01 / 16" and the frames of six
 * films, the one on the screen wider with a lime ring and the time it has left along its foot. The remote resting on a
 * frame brings that film up; OK opens it. Six frames at a time: the strip turns its page with the film.
 */
internal class HomeStrip(
    private val a: Activity, private val ui: Ui,
    /** The [Int]th film is wanted on the screen. */
    private val show: (Int) -> Unit,
    private val open: (Int) -> Unit,
    /** Whether the films turn by themselves from now on. */
    private val hold: (Boolean) -> Unit
) {
    val view: LinearLayout = ui.hbox()
    /** How far the film on the screen has come: scaled by the page (0..1). */
    var fill: View? = null
        private set
    var held = false
        private set

    private val pause = FrameLayout(a)
    private val pauseMark = ImageView(a)
    private val count = ui.text("", 22, C.TEXT, 800)
    private val of = ui.text("", 18, C.TEXT2, 600)
    private class Frame(val box: FrameLayout, val img: ImageView, val ring: View, val track: FrameLayout, val fill: View, var at: Int = -1)
    private val frames = ArrayList<Frame>()
    private var films: List<Pick> = emptyList()
    private var now = -1
    private var resting: Runnable? = null

    init {
        view.clipChildren = false
        view.clipToPadding = false
        pause.isFocusable = true
        pause.isClickable = true
        pause.addView(pauseMark, ui.fl(ui.u(24), ui.u(24), Gravity.CENTER))
        val on = ui.round(Color.WHITE, 25)
        val off = ui.round(Color.argb(150, 14, 15, 18), 25, 1, Color.argb(85, 255, 255, 255))
        fun style(f: Boolean) {
            pause.background = if (f) on else off
            pauseMark.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
        }
        style(false)
        pause.setOnFocusChangeListener { v, f -> style(f); ui.lift(v, f, D.GROW_SMALL, 10) }
        pause.setOnClickListener { held = !held; mark(); hold(held) }
        mark()
        view.addView(pause, ui.ll(ui.u(50), ui.u(50), right = 10))
        count.fontFeatureSettings = "tnum"
        of.fontFeatureSettings = "tnum"
        // On its own dark ground: it stands on the picture, over snow and sky too.
        val said = ui.hbox()
        said.gravity = Gravity.CENTER_VERTICAL
        said.background = off.constantState?.newDrawable()?.mutate() ?: off
        said.setPadding(ui.u(16), 0, ui.u(16), 0)
        said.addView(count)
        said.addView(of, ui.ll(ui.wrap, ui.wrap, left = 5))
        view.addView(said, ui.ll(ui.wrap, ui.u(50), right = 18))
        repeat(SEEN) { frame() }
        view.visibility = View.INVISIBLE
    }

    private fun mark() {
        pauseMark.setImageResource(if (held) R.drawable.ic_play else R.drawable.ic_pause)
        pause.contentDescription = if (held) "Filmler dönsün" else "Bu filmde kal"
    }

    private fun frame() {
        val box = FrameLayout(a)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(C.CARD, 13)
        // The picture is cut at its corners, the ring off it is not.
        val cut = FrameLayout(a)
        cut.background = ui.round(C.CARD, 13)
        cut.clipToOutline = true
        val img = ImageView(a)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        cut.addView(img, ui.fl(ui.match, ui.match))
        val track = FrameLayout(a)
        track.setBackgroundColor(Color.argb(110, 0, 0, 0))
        val bar = View(a)
        bar.setBackgroundColor(C.LIME)
        bar.pivotX = 0f
        bar.scaleX = 0f
        track.addView(bar, ui.fl(ui.match, ui.match))
        track.visibility = View.GONE
        cut.addView(track, ui.fl(ui.match, ui.u(5), Gravity.BOTTOM))
        box.addView(cut, ui.fl(ui.match, ui.match))
        val ring = View(a)
        ring.background = ui.round(Color.TRANSPARENT, 19, 3, C.LIME)
        ring.visibility = View.GONE
        val lp = ui.fl(ui.match, ui.match)
        lp.setMargins(-ui.u(7), -ui.u(7), -ui.u(7), -ui.u(7))
        box.addView(ring, lp)
        box.clipChildren = false
        val f = Frame(box, img, ring, track, bar)
        box.setOnFocusChangeListener { v, on ->
            ui.lift(v, on, D.GROW_CARD, 16)
            box.foreground = if (on) HomeLook.Ring(ui, 13) else null
            resting?.let(view::removeCallbacks)
            resting = null
            if (on && f.at >= 0 && f.at != now) {
                val at = f.at
                resting = Runnable { if (box.isFocused && f.at == at) show(at) }.also { view.postDelayed(it, REST_MS) }
            }
        }
        box.setOnClickListener { if (f.at >= 0) open(f.at) }
        frames.add(f)
        view.addView(box, ui.ll(ui.u(WIDE), ui.u(HIGH), left = 12))
    }

    /** The film [at] of [list] is on the screen. */
    fun set(list: List<Pick>, at: Int) {
        films = list
        now = at
        if (list.size < 2) {
            view.visibility = View.INVISIBLE
            fill = null
            return
        }
        view.visibility = View.VISIBLE
        count.text = "%02d".format(at + 1)
        of.text = "/ %02d".format(list.size)
        // The last page is a full one too: no lone frame at the end of the list.
        val from = (at / SEEN * SEEN).coerceAtMost(maxOf(0, list.size - SEEN))
        frames.forEachIndexed { i, f ->
            val n = from + i
            val p = list.getOrNull(n)
            f.box.visibility = if (p == null) View.GONE else View.VISIBLE
            if (p == null) { f.at = -1; return@forEachIndexed }
            if (f.at != n || f.img.getTag(R.id.lexia_pick) != p.key) {
                f.at = n
                f.img.setTag(R.id.lexia_pick, p.key)
                f.box.contentDescription = p.title
                Img.load(a, "w300", p.backdrop, ui.u(NOW), f.img)
            }
            val on = n == at
            f.ring.visibility = if (on) View.VISIBLE else View.GONE
            f.track.visibility = f.ring.visibility
            val lp = f.box.layoutParams as LinearLayout.LayoutParams
            val w = ui.u(if (on) NOW else WIDE)
            if (lp.width != w) {
                lp.width = w
                lp.leftMargin = ui.u(if (on) 20 else 12)
                lp.rightMargin = ui.u(if (on) 8 else 0)
                f.box.layoutParams = lp
            }
            if (on) {
                fill = f.fill
                f.fill.scaleX = 0f
            }
        }
    }

    companion object {
        private const val SEEN = 6
        private const val WIDE = 112
        private const val NOW = 122
        const val HIGH = 78
        /** The remote stays this long on a frame before its film comes up: passing by brings nothing. */
        private const val REST_MS = 450L
    }
}
