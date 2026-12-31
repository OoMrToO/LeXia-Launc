package tv.lexia.launcher

import android.animation.Animator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt

/**
 * What the bell has to say, said once at the top of the home screen. The film's picture comes down as a small round
 * one, opens sideways into a strip of glass in the film's colour with its name and what happened, and closes again.
 * More than one: the strip stays and goes on to the next, each has its own time (kullanıcı, 25 Aralık: "birbirine
 * giriyor peş peşe olunca", "görünümü de basit eski kalıyor"). It never takes the remote.
 */
internal object NoticeCapsule {
    /** [title] large, [line] under it, [pick]'s picture (else [icon]); [seen] is called when its turn comes. */
    class Word(val icon: Int, val title: String, val line: String = "", val pick: Pick? = null, val seen: () -> Unit = {})

    private const val STAY_MS = 3_800L
    private var strip: Strip? = null
    private val waiting = ArrayDeque<Word>()
    private val clock = Handler(Looper.getMainLooper())

    /** Where a strip is still on its way out, and until when: the next one comes down after it, not into it. */
    private var leaving: Activity? = null
    private var leftAt = 0L
    /** The page that waits for it. */
    private var next: Activity? = null
    /** What it is not to cover there. */
    private var nextClear: View? = null
    private const val LEAVE_MS = 620L

    /** One is on the screen, or more are to come. */
    val telling: Boolean get() = strip?.here == true

    /** [clear]: what stands at the top right, not to be covered. */
    fun say(a: Activity, word: Word, clear: View? = null) {
        if (com.nuvio.tv.LeXiaCinema.quiet || a.isFinishing || a.isDestroyed) return
        val s = strip
        if (s != null && s.here && s.page === a) {
            fun same(w: Word) = w.title == word.title && w.line == word.line
            if (!same(s.word) && waiting.none(::same)) waiting.add(word)
            return
        }
        val out = if (s == null && leaving === a) leftAt - SystemClock.uptimeMillis() else 0L
        if (out > 0L) {
            if (waiting.none { it.title == word.title && it.line == word.line }) waiting.add(word)
            next = a
            nextClear = clear
            clock.removeCallbacks(after)
            clock.postDelayed(after, out)
            return
        }
        off()
        begin(a, word, clear)
    }

    /** The first of those said while the last strip was leaving. */
    private val after = Runnable {
        val a = next
        val clear = nextClear
        next = null
        nextClear = null
        if (a == null || a.isFinishing || a.isDestroyed || !a.hasWindowFocus() || com.nuvio.tv.LeXiaCinema.quiet) waiting.clear()
        else waiting.removeFirstOrNull()?.let { begin(a, it, clear) }
    }

    private fun begin(a: Activity, word: Word, clear: View?) {
        val root = a.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        strip = Strip(a, root, word, clear).also { it.come() }
        clock.postDelayed(turn, STAY_MS)
    }

    /** The bell is opened, or its page is gone: what waits is not said. */
    fun off() {
        clock.removeCallbacks(turn)
        clock.removeCallbacks(after)
        next = null
        nextClear = null
        waiting.clear()
        strip?.let {
            leaving = it.page
            leftAt = SystemClock.uptimeMillis() + LEAVE_MS
            it.leave()
        }
        strip = null
    }

    private val turn = object : Runnable {
        override fun run() {
            val s = strip ?: return
            // Only while its page is the one looked at: the rest is said when the owner is back on it.
            val next = if (s.here && s.page.hasWindowFocus() && !com.nuvio.tv.LeXiaCinema.quiet) waiting.removeFirstOrNull() else null
            if (next == null) return off()
            s.goOn(next)
            clock.postDelayed(this, STAY_MS)
        }
    }

    private class Strip(val page: Activity, private val root: FrameLayout, var word: Word, private val clear: View?) {
        private val ui = Ui(page)
        private val tall = ui.u(88)
        private val pad = ui.u(14)
        private val face = tall - 2 * pad
        private val body = Body(page, tall, pad, face + ui.u(18))
        private val disc = ImageView(page)
        private val name = ui.text("", 23, C.TEXT, 700)
        private val line = ui.text("", 17, C.TEXT2, 500)
        private val words = ui.vbox()
        private val moves = ArrayList<Animator>()
        val here: Boolean get() = !page.isFinishing && !page.isDestroyed && body.parent != null

        init {
            disc.clipToOutline = true
            disc.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height)
            }
            body.addView(disc, ui.fl(face, face, Gravity.CENTER_VERTICAL))
            for (t in listOf(name, line)) {
                t.maxLines = 1
                t.ellipsize = TextUtils.TruncateAt.END
                t.maxWidth = ui.u(700)
            }
            words.addView(name, ui.ll(ui.wrap, ui.wrap))
            words.addView(line, ui.ll(ui.wrap, ui.wrap, top = 1))
            body.addView(words, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER_VERTICAL))
            body.words = words
            body.elevation = ui.uf(30)
            val lp = ui.fl(face + ui.u(18 + 700 + 34) + pad, tall, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            // Under the menu where the page has one: over it, its sections showed through.
            lp.topMargin = ui.u(if (page.window.decorView.findViewWithTag<View>(TopMenu.TAG) != null) TopMenu.TOP + TopMenu.HIGH + 12 else 26)
            root.addView(body, lp)
        }

        /** Its picture and words; how wide the strip has to be for them. */
        private fun fill(): Float {
            name.text = word.title
            line.text = word.line
            line.visibility = if (word.line.isEmpty()) View.GONE else View.VISIBLE
            val p = word.pick
            val picture = p?.let { it.backdrop.ifEmpty { it.poster } }.orEmpty()
            body.tint(0)
            if (picture.isEmpty()) icon()
            else {
                disc.clearColorFilter()
                disc.setPadding(0, 0, 0, 0)
                disc.background = null
                disc.scaleType = ImageView.ScaleType.CENTER_CROP
                val asked = word
                Img.load(page, if (p!!.backdrop.isEmpty()) "w185" else "w300", picture, face, disc, urgent = true) { ok ->
                    if (word === asked) if (ok) Img.bitmapOf(disc)?.let { body.tint(Fx.accent(it)) } else icon()
                }
            }
            val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            words.measure(free, free)
            return (pad + face + ui.u(18) + words.measuredWidth + ui.u(34)).toFloat()
        }

        /** How far left of the middle it stands, [wide], to leave free what is at the right. */
        private fun aside(wide: Float): Float {
            val at = IntArray(2)
            val right = clear?.takeIf { it.isShown && it.width > 0 }?.let { it.getLocationInWindow(at); at[0] } ?: return 0f
            root.getLocationInWindow(at)
            val half = root.width / 2f
            val middle = (right - at[0] - ui.uf(24) - wide / 2).coerceIn(minOf(half, wide / 2 + ui.uf(24)), half)
            return middle - half
        }

        private fun icon() {
            disc.scaleType = ImageView.ScaleType.FIT_CENTER
            disc.setPadding(ui.u(15), ui.u(15), ui.u(15), ui.u(15))
            disc.background = android.graphics.drawable.ColorDrawable(Color.argb(38, 255, 255, 255))
            disc.setImageResource(word.icon)
            disc.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        }

        private fun move(ms: Long, wait: Long = 0L, way: TimeInterpolator = DecelerateInterpolator(1.8f), to: (Float) -> Unit) {
            to(0f)
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ms
                startDelay = wait
                interpolator = way
                addUpdateListener { to(it.animatedValue as Float) }
                moves.add(this)
                start()
            }
        }

        private fun wordsIn(wait: Long) = move(320, wait) { x ->
            words.alpha = x
            words.translationY = (1f - x) * ui.uf(10)
        }

        fun come() {
            word.seen()
            val wide = fill()
            body.translationX = aside(wide)
            if (Fx.lite) {
                body.wide = wide
                return move(D.MED) { x -> body.alpha = x }
            }
            body.wide = tall.toFloat()
            move(360) { x ->
                body.translationY = -(1f - x) * ui.uf(130)
                body.alpha = (x * 2f).coerceAtMost(1f)
            }
            move(480, 240, OvershootInterpolator(0.8f)) { x -> body.wide = tall + (wide - tall) * x }
            // The words come once the glass is wide enough for them.
            wordsIn(480)
            body.postDelayed({ if (body.parent != null) Fx.shine(body, tall / 2f) }, 720)
        }

        /** The strip stays; what it says changes. */
        fun goOn(next: Word) {
            stop()
            val from = body.wide
            val stood = body.translationX
            move(170) { x ->
                words.alpha = 1f - x
                words.translationY = -x * ui.uf(10)
                disc.alpha = 1f - x
            }
            body.postDelayed({
                if (body.parent == null || strip !== this) return@postDelayed
                word = next
                next.seen()
                val wide = fill()
                val stands = aside(wide)
                if (Fx.lite) {
                    body.wide = wide
                    body.translationX = stands
                } else move(420, 0, OvershootInterpolator(0.8f)) { x ->
                    body.wide = from + (wide - from) * x
                    body.translationX = stood + (stands - stood) * x
                }
                move(260) { x -> disc.alpha = x }
                wordsIn(if (wide > from && !Fx.lite) 240 else 120)
            }, 180)
        }

        fun leave() {
            stop()
            if (!here) return done()
            if (Fx.lite) move(D.FAST) { x -> body.alpha = 1f - x }
            else {
                val wide = body.wide
                val seen = words.alpha
                val top = body.translationY
                move(140) { x -> words.alpha = seen * (1f - x) }
                move(300, 60) { x -> body.wide = wide + (tall - wide) * x }
                move(300, 260, android.view.animation.AccelerateInterpolator(1.6f)) { x ->
                    body.translationY = top - x * ui.uf(130)
                    body.alpha = 1f - x * x
                }
            }
            body.postDelayed(::done, LEAVE_MS)
        }

        private fun done() {
            stop()
            root.removeView(body)
            if (leaving === page) leaving = null
        }

        private fun stop() {
            for (m in moves.toList()) m.cancel()
            moves.clear()
        }
    }

    /** Glass as [wide] as it is just now, its middle in the middle; nothing is laid out again while it opens. */
    private class Body(ctx: Context, private val tall: Int, private val pad: Int, private val after: Int) : FrameLayout(ctx) {
        lateinit var words: View
        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val light = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private var fading: ValueAnimator? = null

        init {
            setWillNotDraw(false)
            clipToOutline = true
            glass.color = Color.argb(238, 22, 22, 28)
            rim.strokeWidth = maxOf(1f, tall / 58f)
            rim.shader = LinearGradient(0f, 0f, 0f, tall.toFloat(), Color.argb(120, 255, 255, 255), Color.argb(26, 255, 255, 255), Shader.TileMode.CLAMP)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    val x = side()
                    o.setRoundRect(x.roundToInt(), 0, (v.width - x).roundToInt(), v.height, tall / 2f)
                }
            }
        }

        var wide = tall.toFloat()
            set(x) {
                field = x
                place()
                invalidateOutline()
                invalidate()
            }

        private fun side() = ((width - wide) / 2f).coerceAtLeast(0f)

        private fun place() {
            if (childCount == 0 || width == 0) return
            getChildAt(0).translationX = side() + pad
            words.translationX = side() + pad + after
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            place()
        }

        /** The film's own light, from its picture's side; 0: none. */
        fun tint(c: Int) {
            fading?.cancel()
            // A picture kept in memory comes before the strip is laid out: its width is the one it was given.
            val room = if (width > 0) width else layoutParams?.width ?: 0
            light.shader = if (c == 0) null else LinearGradient(0f, 0f, room * 0.62f, 0f,
                Color.argb(120, Color.red(c), Color.green(c), Color.blue(c)), Color.argb(0, Color.red(c), Color.green(c), Color.blue(c)), Shader.TileMode.CLAMP)
            light.alpha = 0
            if (c != 0) fading = ValueAnimator.ofInt(0, 255).apply {
                duration = D.MED
                addUpdateListener { light.alpha = it.animatedValue as Int; invalidate() }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val x = side()
            val h = height.toFloat()
            canvas.drawRoundRect(x, 0f, width - x, h, h / 2, h / 2, glass)
            if (light.shader != null) {
                canvas.save()
                canvas.translate(x, 0f)
                canvas.drawRoundRect(0f, 0f, width - 2 * x, h, h / 2, h / 2, light)
                canvas.restore()
            }
            val s = rim.strokeWidth / 2
            canvas.drawRoundRect(x + s, s, width - x - s, h - s, h / 2 - s, h / 2 - s, rim)
        }
    }
}
