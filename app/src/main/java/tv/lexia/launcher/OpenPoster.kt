package tv.lexia.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * "Açılan afiş": a poster the remote rests on for a second opens sideways into the film's wide
 * scene, its neighbours sliding softly aside; a little later its silent trailer starts inside.
 *
 * The row itself is never laid out again: one card, made once, lies over the poster and only its
 * outline grows; the neighbours are only slid. Nothing is loaded for a poster passed by. The
 * trailer plays in the page's one web player, small; a TV it is heavy on keeps the opening and loses it.
 * So a page only measured slow keeps both: it went away for days without a word (kullanıcı, 26 Aralık: "şu an olmuyor").
 */
internal class OpenPoster(
    private val activity: Activity, private val ui: Ui,
    /** The box the rows are cut at: the card goes under the words above them with its row, not over them. */
    private val frame: FrameLayout, private val prefs: Prefs,
    /** The page's web player: the showcase's own, with YouTube's page loaded. */
    private val web: HeroWeb
) {

    /** The card: always its full size, showing only [shown] of itself. */
    private inner class Card : FrameLayout(activity) {
        val shown = RectF()
        private val radius = ui.uf(D.CARD)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ui.uf(3)
            color = Color.argb(220, 255, 255, 255)
        }
        private val line = RectF()

        init {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) =
                    o.setRoundRect(shown.left.toInt(), shown.top.toInt(), shown.right.toInt(), shown.bottom.toInt(), radius)
            }
        }

        fun tint(c: Int) {
            edge.color = if (c != 0) Fx.blend(c, Color.WHITE, 0.15f) else Color.argb(220, 255, 255, 255)
            // The glow is the whole card's now, as a lifted poster's is its own.
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                outlineSpotShadowColor = if (c != 0) c else Color.BLACK
                outlineAmbientShadowColor = if (c != 0) c else Color.BLACK
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val h = edge.strokeWidth / 2
            line.set(shown.left + h, shown.top + h, shown.right - h, shown.bottom - h)
            canvas.drawRoundRect(line, radius - h, radius - h, edge)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scenes = Workers.single()
    private val clips = Workers.single()
    private val ease = DecelerateInterpolator(2f)

    private var card: Card? = null
    private lateinit var scene: ImageView
    private lateinit var cover: ImageView
    private lateinit var filmStage: FrameLayout
    private lateinit var name: android.widget.TextView
    private lateinit var facts: android.widget.TextView
    private var trailer: HeroTrailer? = null

    private var film: Pick? = null
    private var poster: View? = null
    private var cell: View? = null
    /**
     * The poster under the card: it is let down, so its own glow does not stay below the card (TV
     * photo, 22 Aralık). Never made invisible: it is the one that has the remote.
     */
    private var beneath: View? = null
    private var beneathZ = 0f
    /** The trailer to play in the card: null until looked up. */
    private var clip: Pair<String, Pick?>? = null
    private var clipDue = false
    private var asked = 0
    private var opened = 0f
    private var move: ValueAnimator? = null
    /** Neighbours and how far each is slid when the card is fully open. */
    private var slid: List<Pair<View, Float>> = emptyList()
    private val baseAt = IntArray(2)
    private val nowAt = IntArray(2)

    /** The open card, for the film page to grow out of; null while closed. */
    val open: View? get() = card?.takeIf { opened > 0.95f && film != null && move == null }

    /** Asked just before a frame is drawn, so a scroll and a page laid out again are both followed at once. */
    private val follow = ViewTreeObserver.OnPreDrawListener { track(); true }

    // ---------- The remote ----------

    private val off get() = Fx.lite && !Fx.slowOnly

    /** The remote is on [on], the poster of [p]. */
    fun rest(on: View, p: Pick) {
        drop()
        if (off || p.backdrop.isBlank()) return
        poster = on
        film = p
        clip = null
        clipDue = false
        val mine = ++asked
        main.postDelayed({ if (mine == asked) load(p, mine) }, LOAD_MS)
    }

    /** The remote left [on]: the card closes back into the poster. */
    fun leave(on: View) {
        if (poster === on) drop()
    }

    /** Closes softly; whatever was on its way is forgotten. */
    fun drop() {
        asked++
        main.removeCallbacksAndMessages(null)
        stopTrailer()
        film = null
        if (card == null || opened == 0f && move == null) {
            poster = null
            return
        }
        run(0f, CLOSE_MS)
    }

    /** Closes at once (the page is left or drawn again). */
    fun shut() {
        asked++
        main.removeCallbacksAndMessages(null)
        stopTrailer()
        film = null
        move?.cancel()
        closed()
    }

    fun release() {
        shut()
        trailer?.release()
        trailer = null
        scenes.shutdownNow()
        clips.shutdownNow()
    }

    // ---------- Opening ----------

    private fun may(mine: Int) = mine == asked && !activity.isFinishing && !activity.isDestroyed &&
        !off && activity.hasWindowFocus() && poster?.isFocused == true

    private fun load(p: Pick, mine: Int) {
        if (!may(mine) || scenes.isShutdown) return
        val began = SystemClock.uptimeMillis()
        val size = Img.backdropSize(activity.resources.displayMetrics.widthPixels)
        if (mayPlay()) clips.execute {
            if (mine != asked) return@execute
            val found = trailerOf(p)
            main.post {
                if (mine != asked) return@post
                clip = found
                // Nothing moves yet: YouTube's page is made ready now, so the trailer is there soon after the box is.
                if (found.first.isNotBlank()) player().prepare()
                if (clipDue) startTrailer(mine)
            }
        }
        scenes.execute {
            if (mine != asked) return@execute
            // The file the picture behind the page uses, when it is on disk already; else a small one of its own.
            val behind = "https://image.tmdb.org/t/p/$size${p.backdrop}"
            val b = Net.bitmap(if (Net.onDisk(behind)) behind else "https://image.tmdb.org/t/p/w780${p.backdrop}", ui.u(HEIGHT * 16 / 9), true) { mine == asked } ?: return@execute
            val tone = Fx.accent(b)
            main.post {
                if (mine != asked) return@post
                val left = OPEN_MS - LOAD_MS - (SystemClock.uptimeMillis() - began)
                main.postDelayed({ if (may(mine)) openUp(p, b, tone, mine) }, left.coerceAtLeast(0L))
            }
        }
    }

    private fun build(): Card {
        card?.let { return it }
        val c = Card()
        scene = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        c.addView(scene, ui.fl(ui.match, ui.match))
        filmStage = FrameLayout(activity)
        c.addView(filmStage, ui.fl(ui.match, ui.match))
        val shade = View(activity)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(215, 0, 0, 0), Color.TRANSPARENT)
        c.addView(shade, ui.fl(ui.match, ui.u(150), Gravity.BOTTOM))
        val words = ui.vbox()
        name = ui.text("", 28, C.TEXT, 800)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        words.addView(name)
        facts = ui.text("", 18, C.TEXT2, 600)
        facts.maxLines = 1
        facts.ellipsize = TextUtils.TruncateAt.END
        words.addView(facts, ui.ll(ui.match, ui.wrap, top = 4))
        c.addView(words, ui.fl(ui.match, ui.wrap, Gravity.BOTTOM).apply { setMargins(ui.u(24), 0, ui.u(24), ui.u(20)) })
        // On top, the poster it grows out of; it melts into the scene.
        cover = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        c.addView(cover, FrameLayout.LayoutParams(1, 1))
        c.isFocusable = false
        c.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        c.visibility = View.GONE
        c.elevation = ui.uf(24)
        card = c
        return c
    }

    private fun openUp(p: Pick, b: android.graphics.Bitmap, tone: Int, mine: Int) {
        val from = poster ?: return
        val row = rowOf(from) ?: return
        val own = row.second
        // An older card still closing: put away first.
        move?.cancel()
        closed()
        val c = build()
        from.getLocationInWindow(nowAt)
        val frameAt = IntArray(2)
        frame.getLocationInWindow(frameAt)
        // The poster as drawn, its focus lift included.
        val w0 = from.width * from.scaleX
        val h0 = from.height * from.scaleY
        val x0 = (nowAt[0] - frameAt[0]).toFloat()
        val y0 = (nowAt[1] - frameAt[1]).toFloat()
        val full = h0 * 16f / 9f
        if (w0 < 1f || full <= w0) return
        val edge = ui.uf(20)
        // It opens to the right; near the rows' end as much to the left as is missing.
        val left = shiftLeft(x0, full, frame.width.toFloat(), edge)
        if (c.parent == null) frame.addView(c, FrameLayout.LayoutParams(full.toInt(), h0.toInt()))
        else c.layoutParams = c.layoutParams.also { it.width = full.toInt(); it.height = h0.toInt() }
        c.translationX = x0 - left
        c.translationY = y0
        base = x0 - left to y0
        spot(own, baseAt)
        start = RectF(left, 0f, left + w0, h0)
        size = full to h0
        scene.setImageBitmap(b)
        c.tint(tone)
        name.text = p.title
        facts.text = p.details(2)
        cover.setImageDrawable(picture(from))
        cover.layoutParams = (cover.layoutParams as FrameLayout.LayoutParams).also {
            it.width = w0.toInt(); it.height = h0.toInt(); it.leftMargin = left.toInt()
        }
        val at = row.first.indexOfChild(own)
        slid = (0 until row.first.childCount).filter { it != at }.map { i ->
            row.first.getChildAt(i) to (if (i < at) -left else full - w0 - left)
        }.filter { (v, dx) -> near(v, dx, frameAt[0]) }
        // Its name stands inside the card now: the lines under the poster step back.
        under = (from.parent as? ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.filter { it !== from } }.orEmpty()
        cell = own
        beneath = from
        beneathZ = from.translationZ
        c.visibility = View.VISIBLE
        frame.viewTreeObserver.addOnPreDrawListener(follow)
        place(0f)
        run(1f, GROW_MS)
        main.postDelayed({ if (may(mine)) { clipDue = true; startTrailer(mine) } }, TRAILER_MS)
    }

    private var base = 0f to 0f
    private var size = 0f to 0f
    private var start = RectF()
    private var under: List<View> = emptyList()

    /** Only the neighbours on the screen (or coming onto it) are slid. */
    private fun near(v: View, dx: Float, frameX: Int): Boolean {
        v.getLocationInWindow(nowAt)
        val x = (nowAt[0] - frameX).toFloat()
        return x + v.width + dx.coerceAtLeast(0f) > -v.width && x + dx.coerceAtMost(0f) < frame.width + v.width
    }

    /** The row a poster stands in, and its own place in that row. */
    private fun rowOf(v: View): Pair<ViewGroup, View>? {
        var child = v
        repeat(5) {
            val g = child.parent as? ViewGroup ?: return null
            // A sliding row, or one line of the filtered grid (not the number-and-poster pair of Top 10).
            val line = g is LinearLayout && g.orientation == LinearLayout.HORIZONTAL
            if (line && (g.parent is HorizontalScrollView || g.parent?.parent is android.widget.ScrollView)) return g to child
            child = g
        }
        return null
    }

    private fun picture(v: View): android.graphics.drawable.Drawable? {
        if (v is ImageView) return v.drawable?.let { it.constantState?.newDrawable(activity.resources) ?: it }
        if (v is ViewGroup) for (i in 0 until v.childCount) picture(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun run(to: Float, ms: Long) {
        move?.cancel()
        val from = opened
        val a = ValueAnimator.ofFloat(from, to)
        a.duration = (ms * kotlin.math.abs(to - from)).toLong().coerceAtLeast(1L)
        a.interpolator = ease
        a.addUpdateListener { place(it.animatedValue as Float) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            private var stopped = false
            override fun onAnimationCancel(animation: android.animation.Animator) { stopped = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (move === a) move = null
                if (!stopped && to == 0f) closed()
            }
        })
        move = a
        a.start()
    }

    /** Everything at [t]: 0 the poster, 1 the wide scene. No layout: outline, places and light only. */
    private fun place(t: Float) {
        val c = card ?: return
        opened = t
        c.shown.set(start.left * (1 - t), 0f, start.right + (size.first - start.right) * t, size.second)
        c.invalidateOutline()
        c.invalidate()
        cover.alpha = (1f - t * 1.7f).coerceIn(0f, 1f)
        for ((v, dx) in slid) v.translationX = dx * t
        for (v in under) v.alpha = 1f - t
        // Once the remote has left it, its own way down (Ui.lift) is not touched.
        beneath?.let { if (it.isFocused) it.translationZ = beneathZ * (1f - t * 2f).coerceIn(0f, 1f) }
    }

    /** The list moved under the card: it goes with its poster (nothing is redrawn while it stands still). */
    private fun track() {
        val c = card ?: return
        val own = cell ?: return
        if (!own.isAttachedToWindow) return
        spot(own, nowAt)
        c.translationX = base.first + (nowAt[0] - baseAt[0])
        c.translationY = base.second + (nowAt[1] - baseAt[1])
    }

    /** Where [v] is in the box the card is in: that box moves too as the page above it grows (25 Aralık: the card slid off its poster). */
    private fun spot(v: View, into: IntArray) {
        v.getLocationInWindow(into)
        val (x, y) = into
        frame.getLocationInWindow(into)
        into[0] = x - into[0]
        into[1] = y - into[1]
    }

    private fun closed() {
        val c = card ?: return
        if (cell == null) return
        place(0f)
        frame.viewTreeObserver.removeOnPreDrawListener(follow)
        slid = emptyList()
        under = emptyList()
        cell = null
        beneath = null
        if (film == null) poster = null
        c.visibility = View.GONE
        // The pictures are let go; the empty card stays for the next poster.
        scene.setImageDrawable(null)
        cover.setImageDrawable(null)
    }

    // ---------- The silent trailer ----------

    private fun mayPlay() = prefs.heroTrailer && weight.may(SystemClock.elapsedRealtime()) && !clips.isShutdown

    /**
     * The film's trailer, looked for now: a title of Keşfet's lists mostly comes without one (TV,
     * 22 Aralık: a new series opened and stayed a picture). Off the main thread.
     */
    private fun trailerOf(p: Pick): Pair<String, Pick?> = try {
        val whole = Preload.whole(p)
        StreailerTrailers.lookup(whole)
        whole.homeTrailer to whole
    } catch (_: Exception) {
        "" to null
    }

    /** Starts once both are there: the card has been open a moment, and the trailer is found. */
    private fun startTrailer(mine: Int) {
        val (id, whole) = clip ?: return
        if (id.isBlank() || !mayPlay() || !may(mine)) return
        val t = player()
        t.onShowing = { on -> if (on && mine == asked) watch(mine) }
        t.start(id, whole)
    }

    private fun player(): HeroTrailer {
        build()
        return trailer ?: HeroTrailer(activity, filmStage, web).also {
            it.height = TRAILER_HEIGHT
            trailer = it
        }
    }

    private fun stopTrailer() {
        watching?.let { Choreographer.getInstance().removeFrameCallback(it) }
        watching = null
        trailer?.let { if (it.active) it.stop() }
    }

    private var watching: Choreographer.FrameCallback? = null

    /** The trailer's first seconds: many late frames, and this TV shows the scene only from now on. */
    private fun watch(mine: Int) {
        if (watching != null) return
        val began = SystemClock.uptimeMillis()
        var last = 0L
        var frames = 0
        var late = 0
        val tick = object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (watching !== this || mine != asked) return
                // Its first moment is the player starting, not how the trailer runs.
                if (last > 0L && SystemClock.uptimeMillis() - began > SETTLE_MS) {
                    frames++
                    if (now - last > 50_000_000L) late++
                }
                last = now
                when {
                    frames >= JUDGE_FRAMES && FilmMood.heavy(frames, late) -> {
                        weight.told(true, SystemClock.elapsedRealtime())
                        stopTrailer()
                    }
                    SystemClock.uptimeMillis() - began < WATCH_MS -> Choreographer.getInstance().postFrameCallback(this)
                    else -> {
                        watching = null
                        if (frames >= JUDGE_FRAMES) weight.told(false, SystemClock.elapsedRealtime())
                    }
                }
            }
        }
        watching = tick
        Choreographer.getInstance().postFrameCallback(tick)
    }

    /**
     * What the trailers in the box did to this TV. One that ran badly is put away at once, but it may have
     * been the moment (posters coming in): two in a row, and the box shows only the scene for a day.
     */
    internal class Weight {
        private var bad = 0
        private var until = 0L
        fun may(now: Long) = now >= until
        fun told(heavy: Boolean, now: Long) {
            bad = if (heavy) bad + 1 else 0
            if (bad >= 2) {
                bad = 0
                until = now + REST_MS
            }
        }
    }

    companion object {
        /** The scene is fetched only after this long on one poster, and opens after a second. */
        internal const val LOAD_MS = 550L
        internal const val OPEN_MS = 1_000L
        private const val GROW_MS = 420L
        private const val CLOSE_MS = 220L
        /** From the opening to asking for the silent trailer: as soon as the box stands open ([GROW_MS]). */
        internal const val TRAILER_MS = 460L
        private const val TRAILER_HEIGHT = 480
        private const val WATCH_MS = 7_000L
        private const val SETTLE_MS = 1_500L
        private const val JUDGE_FRAMES = 90
        private const val REST_MS = 24L * 60 * 60 * 1000
        /** A lifted poster's height, in design units. */
        private const val HEIGHT = 324
        /** Main thread only; for the whole app. */
        private val weight = Weight()

        /** How far left of the poster at [x] a card [full] wide begins, to stay [edge] inside a screen [screen] wide. */
        internal fun shiftLeft(x: Float, full: Float, screen: Float, edge: Float): Float =
            (x + full - (screen - edge)).coerceIn(0f, (x - edge).coerceAtLeast(0f))
    }
}
