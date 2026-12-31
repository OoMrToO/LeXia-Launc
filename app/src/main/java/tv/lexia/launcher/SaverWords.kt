package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.text.TextUtils
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * The screensaver's words, the same on the home screen and over any page: what the film is to us, its logo
 * (else its name in its own light), its facts, and its slogan or story. They belong to the picture behind
 * them (kullanıcı, 24 Aralık): they stay as long as it does and change with the next one ([say]), line after
 * line as opening titles do. The next film's logo is fetched ahead ([ahead]), so nothing is waited for then.
 */
internal class SaverWords(private val a: Activity, private val ui: Ui) : LinearLayout(a) {

    /** What is written of a film. [line]: its slogan, a countdown, else its story. */
    class Said(val heading: String, val facts: String, val line: String, val look: Look)
    enum class Look { STORY, SLOGAN, COUNTDOWN }

    /** Over the film's words: tonight's plan (the home screen's). */
    val plan: TextView = ui.text("", 22, Color.parseColor("#FFD9A8"), 600)
    private val tag = HomeLook.eyebrow(ui, "")
    private val logo = ImageView(a)
    private val title = ui.text("", 64, C.TEXT, 800).apply { letterSpacing = -0.045f; includeFontPadding = false }
    private val meta = ui.text("", 21, C.TEXT, 700)
    private val line = ui.text("", 22, C.TEXT2, 500)
    private val rows = listOf<View>(tag, logo, title, meta, line)

    /** The heading over the film on the screen, for the trailer's own card. */
    val heading: String get() = tag.text.toString()

    /** The film they tell of; null while they are away. */
    var film: Pick? = null
        private set

    private var next: Pair<String, Bitmap?>? = null

    init {
        orientation = VERTICAL
        // Long names, facts and headings stop before the clock on the right (TV, 17 Aralık: they ran
        // under it and off the screen): the name on two lines, the rest on one, then "…".
        for ((t, most) in listOf(plan to 1, tag to 1, title to 2, meta to 1, line to 2)) {
            t.maxWidth = ui.u(if (t === line) 900 else 1100)
            t.maxLines = most
            t.ellipsize = TextUtils.TruncateAt.END
            t.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        }
        plan.visibility = View.GONE
        logo.visibility = View.GONE
        addView(plan, ui.ll(ui.wrap, ui.wrap, bottom = 28))
        addView(tag)
        addView(logo, ui.ll(ui.wrap, ui.wrap, top = 16, bottom = 8))
        addView(title, ui.ll(ui.wrap, ui.wrap, top = 14))
        addView(meta, ui.ll(ui.wrap, ui.wrap, top = 14))
        addView(line, ui.ll(ui.wrap, ui.wrap, top = 12))
    }

    private var x = 0f
    private var y = 0f

    /** Where the next film's words stand ([place]): they move while nothing is written. */
    fun standAt(x: Float, y: Float) {
        this.x = x
        this.y = y
    }

    /** Nothing written, at once. */
    fun clear() {
        removeCallbacks(coming)
        film = null
        for (v in rows) { v.animate().cancel(); v.alpha = 0f }
    }

    private var write: (() -> Unit)? = null
    private val coming = Runnable { write?.invoke(); write = null }

    /**
     * [p]'s picture comes now ([colour]: its own, 0 when it has none): the last film's words go, and its own
     * come. Until then the last ones stay with their picture.
     */
    fun say(p: Pick, said: Said, colour: Int) {
        film = p
        removeCallbacks(coming)
        write = { write(p, said, colour) }
        if (!seen()) return coming.run()
        for (v in rows) v.animate().cancel()
        for (v in rows) v.animate().alpha(0f).setStartDelay(0).setDuration(LEAVE_MS).start()
        postDelayed(coming, LEAVE_MS + 20)
    }

    /** Anything of the words is on the screen now. */
    private fun seen(): Boolean {
        if (!isAttachedToWindow || rows.none { it.visibility == View.VISIBLE && it.alpha > 0.02f }) return false
        var v: View? = this
        while (v != null) { if (v.alpha < 0.05f || v.visibility != View.VISIBLE) return false; v = v.parent as? View }
        return true
    }

    private fun write(p: Pick, said: Said, colour: Int) {
        translationX = x
        translationY = y
        for (v in rows) v.animate().cancel()
        tag.text = said.heading
        title.text = p.title
        HomeLook.tintTitle(title, colour)
        meta.text = lit(said.facts)
        write(said)
        LogoName.name(title, logo)
        val ready = next?.takeIf { it.first == p.logo }
        when {
            p.logo.isEmpty() -> {}
            ready != null -> ready.second?.let { put(it) }
            else -> {
                LogoName.wait(title, logo)
                fetch(p) { b -> if (film === p) { if (b != null) put(b) else LogoName.name(title, logo) } }
            }
        }
        var beat = 0
        for (v in rows) {
            // Not on this film's list: whole, should it still be needed (a logo that does not come leaves it to the name).
            if (v.visibility == View.GONE && v !== logo) { v.alpha = 1f; continue }
            v.alpha = 0f
            v.translationY = if (Fx.lite) 0f else ui.uf(16)
            v.animate().alpha(1f).translationY(0f).setStartDelay(if (Fx.lite) 0L else 120L + 90L * beat).setDuration(D.SLOW)
                .setInterpolator(DecelerateInterpolator(2f)).start()
            // The logo stands in the name's place, not a beat before it.
            if (v !== logo) beat++
        }
    }

    /** [p] is the next film: its logo is read now. */
    fun ahead(p: Pick) {
        if (p.logo.isEmpty() || next?.first == p.logo) return
        fetch(p) { next = p.logo to it }
    }

    private fun put(b: Bitmap) {
        HomeLook.logo(logo, b, ui, WIDE, TALL, WEIGHT)
        LogoName.came(title, logo)
    }

    private fun fetch(p: Pick, done: (Bitmap?) -> Unit) = Img.run(a) {
        val b = if (a.isFinishing) null else Img.logo(p.logo, ui.u(WIDE))
        a.runOnUiThread { if (!a.isDestroyed) done(b) }
    }

    private fun write(said: Said) {
        val (size, weight, spacing) = when (said.look) {
            // A film you asked to be reminded of: a large countdown.
            Look.COUNTDOWN -> Triple(64, 800, -0.04f)
            Look.SLOGAN -> Triple(30, 600, -0.02f)
            Look.STORY -> Triple(22, 500, 0f)
        }
        line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(size))
        line.typeface = ui.font(weight)
        line.letterSpacing = spacing
        line.setTextColor(if (said.look == Look.STORY) C.TEXT2 else C.TEXT)
        if (said.look == Look.STORY) HomeLook.story(line, said.line, ui.u(900)) else line.text = said.line
        line.visibility = if (line.text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    companion object {
        private const val WIDE = 620
        private const val TALL = 190
        private const val WEIGHT = 70_000
        private const val LEAVE_MS = 350L
        /** After three pictures in a row that did not come, the next is asked for this much later. */
        const val NO_LINE_MS = 60_000L
        /** How strong the screen's edge is in the screensaver, and its foot at least. */
        const val EDGE = 0.35f
        private val TR = Locale("tr", "TR")

        /** [facts] with the film's IMDb in LeXia's lime, as everywhere else. */
        fun lit(facts: String): CharSequence {
            val m = Regex("IMDb \\d+,\\d").find(facts) ?: return facts
            return android.text.SpannableString(facts).apply {
                setSpan(android.text.style.ForegroundColorSpan(C.LIME), m.range.first, m.range.last + 1, 0)
            }
        }

        /** "12 yıl önce bugün gösterime girdi · IMDb 8,0 · 2014 · Dram". [ahead]: how long until it opens. */
        fun facts(p: Pick, ahead: String = ""): String {
            val bits = ArrayList<String>()
            if (p.years > 0) bits.add("${p.years} yıl önce bugün gösterime girdi")
            if (ahead.isNotEmpty()) bits.add(ahead)
            if (p.imdb > 0) bits.add(String.format(TR, "IMDb %.1f", p.imdb))
            if (p.year.isNotEmpty()) bits.add(p.year.take(4))
            if (p.genres.isNotEmpty()) bits.add(p.genreWords(2))
            return bits.joinToString("   ·   ")
        }

        /** The film's slogan, large and light; else its own story in two lines. */
        fun of(p: Pick, heading: String, facts: String): Said {
            val slogan = p.tagline.trim()
            return if (slogan.isNotEmpty()) Said(heading, facts, slogan, Look.SLOGAN)
            else Said(heading, facts, p.overview.trim().ifEmpty { p.reason }, Look.STORY)
        }

        /**
         * How far from their own place the words and the clock stand for the [n]th film: a small round, a step
         * a film. Nothing is burnt into the screen in a long night, and nobody sees it (24 Aralık).
         */
        fun place(n: Int): Pair<Int, Int> {
            val turn = Math.PI / 4 * (n % 8)
            return Math.round(12 * Math.cos(turn)).toInt() to Math.round(9 * Math.sin(turn)).toInt()
        }

        /**
         * How deep the shade at the screen's foot is for [b]: a snowy or white scene left the words on it
         * unread (of 315 real scenes 96 under 4.5 to 1; so 6), a dark one needs next to none.
         */
        fun foot(b: Bitmap): Float {
            val light = maxOf(Fx.brightness(b, 0.05f, 0.62f, 0.45f, 0.95f), Fx.brightness(b, 0.75f, 0.8f, 0.95f, 0.95f))
            return EDGE + (1f - EDGE) * ((light - 0.25f) / 0.35f).coerceIn(0f, 1f)
        }
    }
}
