package tv.lexia.launcher

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Sinema Gecesi's own moment (31 Aralık): a light goes over a few posters, slows down and stops on tonight's film, whose
 * poster then grows until it fills the screen and gives way to the film's page. The page is made ready under it
 * meanwhile, so nothing waits for it; any key goes on at once.
 */
internal class CinemaPick(a: Activity, private val ui: Ui, private val frame: ViewGroup, films: List<Pick>, chosen: Pick) {
    companion object {
        const val MOST = 7
        private const val W = 212
        private const val GAP = 26
        private const val GROW_MS = 620L
        /** The posters' pictures are waited for this long at most. */
        private const val WAIT_MS = 600L
        private val STEPS = longArrayOf(80, 80, 85, 95, 110, 130, 165, 215, 290)

        /** [chosen] among a few others of [pool], not at an end of the line. */
        fun line(pool: List<Pick>, chosen: Pick, random: kotlin.random.Random = kotlin.random.Random): List<Pick> {
            val others = pool.filter { it.key != chosen.key && it.poster.isNotEmpty() }.shuffled(random).take(MOST - 1)
            val at = if (others.size < 3) others.size / 2 else random.nextInt(1, others.size)
            return others.take(at) + chosen + others.drop(at)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val layer = FrameLayout(a)
    private val cards = ArrayList<FrameLayout>()
    private val aim = films.indexOfFirst { it.key == chosen.key }
    private var step = 0
    private var landed = false
    private var begun = false
    /** Still on the screen. */
    var on = true
        private set

    private val turn = object : Runnable {
        override fun run() {
            if (step !in STEPS.indices) return land()
            val n = cards.size
            // Counted back from the end: the last step is on the chosen one.
            val now = ((aim - (STEPS.size - 1 - step)) % n + n) % n
            cards.forEachIndexed { i, c -> light(c, i == now) }
            handler.postDelayed(this, STEPS[step])
            step++
        }
    }

    init {
        layer.background = ui.ground()
        layer.clipChildren = false
        val col = ui.vbox()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.addView(HomeLook.eyebrow(ui, "SİNEMA GECESİ"))
        col.addView(ui.heading("Bu akşamın filmi", 58), ui.ll(ui.wrap, ui.wrap, top = 14, bottom = 54))
        val row = ui.hbox()
        row.clipChildren = false
        var left = films.size
        for ((i, p) in films.withIndex()) {
            val card = FrameLayout(a)
            card.background = ui.round(C.CARD, D.CARD)
            card.clipToOutline = true
            card.alpha = 0.4f
            val img = ImageView(a)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            card.addView(img, ui.fl(ui.match, ui.match))
            Img.poster(a, ui, p, ui.u(W), img) { if (--left == 0) begin() }
            row.addView(card, ui.ll(ui.u(W), ui.u(W * 3 / 2), left = if (i == 0) 0 else GAP))
            cards += card
        }
        col.addView(row)
        layer.addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER))
        frame.addView(layer, ui.fl(ui.match, ui.match))
        handler.postDelayed({ begin() }, WAIT_MS)
    }

    private fun begin() {
        if (begun || !on) return
        begun = true
        handler.post(turn)
    }

    private fun light(c: FrameLayout, lit: Boolean) {
        c.foreground = if (lit) HomeLook.Ring(ui, D.CARD) else null
        ui.lift(c, lit, 1.08f, 30)
        Motion.to(c, Motion.SHOW, if (lit) 1f else 0.4f)
    }

    private fun land() {
        if (landed || !on) return
        landed = true
        Sound.event(Sound.ADD)
        val c = cards.getOrNull(aim) ?: return skip()
        light(c, true)
        // Its light rests on it for a breath, then it comes to the viewer.
        handler.postDelayed({ grow(c) }, 260)
    }

    private fun grow(c: FrameLayout) {
        if (!on || c.width == 0) return skip()
        c.foreground = null
        val at = IntArray(2)
        val home = IntArray(2)
        layer.getLocationInWindow(home)
        (c.parent as View).getLocationInWindow(at)
        val x = layer.width / 2f - (at[0] - home[0] + c.left + c.width / 2f)
        val y = layer.height / 2f - (at[1] - home[1] + c.top + c.height / 2f)
        val big = maxOf(layer.width / c.width.toFloat(), layer.height / c.height.toFloat()) * 1.02f
        for (o in cards) if (o !== c) o.animate().alpha(0f).setDuration(180).start()
        c.bringToFrontKept()
        Motion.set(c, Motion.GROW, 1f)
        val slow = AccelerateDecelerateInterpolator()
        c.animate().translationX(x).translationY(y).scaleX(big).scaleY(big).setInterpolator(slow).setDuration(GROW_MS).start()
        layer.animate().alpha(0f).setStartDelay(GROW_MS * 45 / 100).setDuration(GROW_MS * 55 / 100).withEndAction { away() }.start()
    }

    /** Over its neighbours, without moving in the row. */
    private fun View.bringToFrontKept() { translationZ = ui.uf(60); outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ui.uf(D.CARD)); o.alpha = 0f }
    } }

    /** On to the film at once. */
    fun skip() {
        if (!on) return
        handler.removeCallbacksAndMessages(null)
        layer.animate().cancel()
        layer.animate().alpha(0f).setStartDelay(0).setDuration(D.FAST).withEndAction { away() }.start()
        on = false
    }

    private fun away() {
        on = false
        handler.removeCallbacksAndMessages(null)
        frame.removeView(layer)
    }

    /** The page goes: nothing of it stays. */
    fun drop() {
        layer.animate().cancel()
        cards.forEach { it.animate().cancel() }
        away()
    }
}
