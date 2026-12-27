package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Keşfet's top half, Apple TV style: the film's own picture filling the page behind everything
 * (it follows the remote), and over it a showcase of a few chosen films (logo, facts, story,
 * Oynat · Fragman · Ayrıntılar) turning every few seconds, its trailer playing without sound
 * after a moment. When the remote goes down into the rows, the showcase shrinks and shows the
 * poster under the remote instead.
 */
internal class ExploreStage(private val activity: Activity, private val ui: Ui, frame: FrameLayout) {

    private val tr = Locale("tr", "TR")
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    // ---------- The picture behind ----------

    private val back = FrameLayout(activity)
    private val pictures = arrayOf(ImageView(activity), ImageView(activity))
    private val behind = Behind(activity, pictures[0], pictures[1])
    private val trailerStage = FrameLayout(activity)
    private val trailer = HeroTrailer(activity, trailerStage)

    /** The showcase itself: sits at the top of the page, above the rows. */
    val panel = FrameLayout(activity)
    private val logo = ImageView(activity)
    private val title = ui.text("", 64, C.TEXT, 800)
    private val titleBig = title.textSize
    private val kicker = ui.label("", C.TEXT2)
    private val meta = ui.text("", 22, C.TEXT2, 500)
    private val story = ui.text("", 22, Color.argb(215, 255, 255, 255), 400)
    /** Oynat · Fragman · Ayrıntılar: only while the showcase has the remote. */
    val buttons = LinearLayout(activity)
    private val dots = LinearLayout(activity)
    /** The trailer's Turkish lines, beside the buttons: the picture's own foot is under the rows. */
    private val captions = androidx.media3.ui.SubtitleView(activity)
    /** The facts and the story: they step back while the trailer plays (the logo and buttons stay). */
    private val about = ui.vbox()
    /** The line under the showcase filling up to the next film. */
    private var fillFrom = 0
    private var fillStart = 0L
    private var fillMs = 0L
    // Small steps, not an animator: cheaper on the TV, and no endless frames for the tests' looper.
    private val fillTick = object : Runnable {
        override fun run() {
            val bar = fillBar ?: return
            val t = ((android.os.SystemClock.uptimeMillis() - fillStart).toFloat() / fillMs).coerceIn(0f, 1f)
            bar.level = (fillFrom + (10_000 - fillFrom) * t).toInt()
            if (t < 1f) handler.postDelayed(this, FILL_STEP_MS)
        }
    }
    private var fillBar: android.graphics.drawable.ClipDrawable? = null
    private val quiet = Runnable {
        if (trailer.active && big && !Fx.lite) about.animate().alpha(0f).setStartDelay(0).setDuration(900).start()
    }

    private var featured: List<Pick> = emptyList()
    private var at = 0
    /** The film the showcase is about now (a featured one, or the poster under the remote). */
    var current: Pick? = null
        private set
    /** The showcase has the remote (its buttons, or the bar above it). */
    var big = true
        private set

    var onPlay: ((Pick) -> Unit)? = null
    var onTrailer: ((Pick) -> Unit)? = null
    var onDetails: ((Pick) -> Unit)? = null

    private val turn = Runnable { if (big && featured.size > 1 && !trailer.active) showFeatured((at + 1) % featured.size) }
    private val trailerSoon = Runnable { startTrailer() }
    private val followFocus = Runnable { pending?.let { show(it, compact = true) } }
    private var pending: Pick? = null

    init {
        // Behind: two pictures that cross-fade, the silent trailer over them, then shade for the text.
        pictures.forEach {
            it.scaleType = ImageView.ScaleType.CENTER_CROP
            it.alpha = 0f
            Fx.grade(it)
            back.addView(it, ui.fl(ui.match, ui.match))
        }
        back.addView(trailerStage, ui.fl(ui.match, ui.match))
        // With the cinema screen's edge (sinematik evren).
        back.addView(Shade(activity, Shades.EXPLORE), ui.fl(ui.match, ui.match))
        frame.addView(back, 0, ui.fl(ui.match, ui.match))
        trailer.onShowing = { on ->
            behind.cover(on, 900)
            handler.removeCallbacks(quiet)
            if (on) handler.postDelayed(quiet, QUIET_MS) else showAbout()
        }
        // Nobody sees the picture come closer behind it.
        trailer.onCovering = { on -> if (on) zoom?.pause() else zoom?.resume() }
        trailer.onFinished = {
            if (big) {
                handler.postDelayed(turn, 1_500)
                fillTo(1_500)
            }
        }

        // The showcase: bottom left of its space, as on Apple TV.
        val text = ui.vbox()
        text.addView(kicker)
        logo.visibility = View.GONE
        text.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 16))
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.letterSpacing = -0.02f
        text.addView(title, ui.ll(ui.u(1150), ui.wrap, top = 8))
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        about.clipChildren = false
        about.clipToPadding = false
        about.addView(meta, ui.ll(ui.u(1150), ui.wrap, top = 14))
        story.maxLines = 2
        story.ellipsize = TextUtils.TruncateAt.END
        story.setLineSpacing(0f, 1.2f)
        about.addView(story, ui.ll(ui.u(1000), ui.wrap, top = 12))
        text.addView(about, ui.ll(ui.wrap, ui.wrap))
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.clipChildren = false
        buttons.clipToPadding = false
        text.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 26))
        text.clipChildren = false
        text.clipToPadding = false
        panel.clipChildren = false
        panel.clipToPadding = false
        panel.addView(text, ui.fl(ui.match, ui.wrap, Gravity.BOTTOM or Gravity.START))
        dots.orientation = LinearLayout.HORIZONTAL
        dots.gravity = Gravity.CENTER_VERTICAL
        val dlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END)
        dlp.bottomMargin = ui.u(22)
        panel.addView(dots, dlp)
        TrailerCaptions.style(captions, ui)
        // As large as everywhere else, in a box that is not the whole screen.
        captions.setFractionalTextSize(androidx.media3.ui.SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 0.8f * 1080 / LINES_HIGH)
        captions.setBottomPaddingFraction(0f)
        val clp = ui.fl(ui.match, ui.u(LINES_HIGH), Gravity.BOTTOM)
        clp.setMargins(ui.u(LINES_LEFT), 0, 0, ui.u(56))
        panel.addView(captions, clp)
        buildButtons()
    }

    /** The film's own colour, read from the picture behind (0 until it is in): İzle takes it. */
    private var tone = 0
    private var playBtn: android.widget.TextView? = null

    /** As the home screen and the film page (HomeLook): İzle in the film's colour, Fragman and Detaylar round glass. */
    private fun buildButtons() {
        buttons.removeAllViews()
        buttons.gravity = android.view.Gravity.TOP
        val play = HomeLook.play(ui, activity, "İzle") { tone }
        play.setOnClickListener { current?.let { onPlay?.invoke(it) } }
        playBtn = play
        val clip = HomeLook.round(ui, activity, "Fragman", R.drawable.ic_film) { tone }
        clip.setOnClickListener { current?.let { onTrailer?.invoke(it) } }
        val more = HomeLook.round(ui, activity, "Detaylar", R.drawable.ic_info) { tone }
        more.setOnClickListener { current?.let { onDetails?.invoke(it) } }
        for (b in listOf(play, clip, more)) {
            val style = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                style?.onFocusChange(v, f)
                if (f) enterShowcase()
            }
        }
        buttons.addView(play, ui.ll(ui.wrap, ui.u(76), right = 22))
        buttons.addView(clip, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
        buttons.addView(more, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
    }

    /** Films chosen for the showcase (a picture and a story each); the first is shown at once. */
    fun feature(list: List<Pick>, label: String) {
        featured = list.filter { it.backdrop.isNotEmpty() }.take(6)
        kickerText = label
        dots.removeAllViews()
        if (featured.isEmpty()) {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        showFeatured(0)
    }

    private var kickerText = ""

    private fun showFeatured(i: Int) {
        at = i
        val p = featured.getOrNull(i) ?: return
        show(p, compact = false)
        markDots(i)
        handler.removeCallbacks(turn)
        handler.postDelayed(turn, TURN_MS)
        handler.removeCallbacks(trailerSoon)
        if (big) handler.postDelayed(trailerSoon, TRAILER_AFTER_MS)
    }

    /**
     * Where the showcase is: a dot for each film, the one on screen a short line that fills
     * up until the next one comes (it waits while the trailer plays).
     */
    private fun markDots(i: Int) {
        handler.removeCallbacks(fillTick)
        fillBar = null
        dots.removeAllViews()
        if (featured.size < 2) return
        val dim = Color.argb(90, 255, 255, 255)
        for (k in featured.indices) {
            if (k != i) {
                val d = View(activity)
                d.background = ui.round(dim, 5)
                dots.addView(d, ui.ll(ui.u(10), ui.u(10), right = 10))
                continue
            }
            val line = View(activity)
            val bar = android.graphics.drawable.ClipDrawable(ui.round(Color.WHITE, 5), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
            line.background = android.graphics.drawable.LayerDrawable(arrayOf(ui.round(dim, 5), bar))
            dots.addView(line, ui.ll(ui.u(44), ui.u(10), right = 10))
            fillBar = bar
            bar.level = if (Fx.lite) 10_000 else 0
            if (!Fx.lite && big) fillTo(TURN_MS)
        }
    }

    /** The line fills from where it is to the end, in this long. */
    private fun fillTo(ms: Long) {
        val bar = fillBar ?: return
        handler.removeCallbacks(fillTick)
        if (Fx.lite) return
        fillFrom = bar.level
        fillStart = android.os.SystemClock.uptimeMillis()
        fillMs = ms.coerceAtLeast(1)
        handler.postDelayed(fillTick, FILL_STEP_MS)
    }

    /** The facts and story come back (the trailer ended, or the remote moved). */
    private fun showAbout() {
        handler.removeCallbacks(quiet)
        if (about.alpha < 1f) about.animate().alpha(1f).setStartDelay(0).setDuration(350).start()
    }

    /** The remote moved: the words come back for a while, then step back again if the trailer still plays. */
    fun wake() {
        showAbout()
        if (trailer.active && big) handler.postDelayed(quiet, QUIET_MS)
    }

    /** The remote is on a poster below: after a breath, the picture and the facts are its. */
    /** Depth: the picture behind slides a little against the remote's move (Fx.drift). */
    fun drift(dir: Int) = Fx.drift(dir, *pictures)

    fun focusOn(p: Pick) {
        Preload.soon(activity, p)
        if (big) leaveShowcase()
        pending = p
        handler.removeCallbacks(followFocus)
        handler.postDelayed(followFocus, 260)
    }

    /** The remote came up to the showcase: it grows and the featured films turn again. */
    fun enterShowcase() {
        if (big) return
        big = true
        handler.removeCallbacks(followFocus)
        setSize()
        if (featured.isNotEmpty()) showFeatured(at)
    }

    /**
     * Up from the rows' first one: its buttons are away while the remote is below, so the bar over them took it, and the
     * way to "İzle" was up and down again (25 Aralık). [over]: what would take it now.
     */
    fun takesUp(over: View?): Boolean {
        if (big || featured.isEmpty() || !panel.isShown) return false
        val at = IntArray(2)
        panel.getLocationInWindow(at)
        val top = at[1]
        if (over != null) {
            over.getLocationInWindow(at)
            // Something of the page's between the two, or a row.
            if (at[1] >= top) return false
        }
        enterShowcase()
        return buttons.getChildAt(0)?.requestFocus() == true
    }

    private fun leaveShowcase() {
        big = false
        handler.removeCallbacks(fillTick)
        showAbout()
        handler.removeCallbacks(turn)
        handler.removeCallbacks(trailerSoon)
        trailer.stop()
        setSize()
    }

    private var sizeAnim: android.animation.ValueAnimator? = null

    private fun setSize() {
        // The buttons and lines follow at once, whatever the size does: before, a quick change
        // back (a tab for a moment, then a card: back from a film page) returned early below and
        // left İzle and Fragman showing, the showcase growing, while the remote was on the rows.
        buttons.visibility = if (big) View.VISIBLE else View.GONE
        dots.visibility = if (big && featured.size > 1) View.VISIBLE else View.GONE
        story.maxLines = if (big) 2 else 1
        tell(tale)
        kicker.text = if (big) kickerText else ""
        kicker.visibility = if (big && kickerText.isNotEmpty()) View.VISIBLE else View.GONE
        val h = ui.u(if (big) BIG else SMALL)
        val lp = panel.layoutParams ?: return
        // One resize at a time: up and down quickly used to run two of them against each other
        // (the page jumped and stuttered). One still going the other way stops here too.
        sizeAnim?.cancel()
        sizeAnim = null
        if (lp.height == h) return
        val from = panel.height.takeIf { it > 0 } ?: lp.height
        sizeAnim = android.animation.ValueAnimator.ofInt(from, h).apply {
            duration = if (Fx.lite) 0 else 300
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener {
                panel.layoutParams = panel.layoutParams.also { p -> p.height = it.animatedValue as Int }
            }
            start()
        }
    }

    private fun show(p: Pick, compact: Boolean) {
        val same = current?.key == p.key
        current = p
        this.compact = compact
        // Its words are on their way already: in the form that is right by then.
        if (!same || !words.wait) words.put(wait = !same && behind.turns(p.backdrop)) { waited -> write(p, this.compact, fresh = !same, waited) }
        picture(p)
    }

    /** The form the words are to have: small over the rows, or the showcase's. */
    private var compact = false
    private val words = Words(own = true) { listOf(kicker, title, logo, about) }

    /** The lines a new film's words come in by, in order (the logo joins when it is in). */
    private fun enter(compact: Boolean, waited: Boolean) {
        val lines = listOf(title, meta, story)
        panel.animate().cancel()
        handler.removeCallbacks(quiet)
        about.animate().cancel()
        about.alpha = 1f
        if (Fx.lite || compact) {
            // Under the remote in the rows: quick, all at once.
            lines.forEach { it.animate().cancel(); it.alpha = 1f; it.translationY = 0f }
            panel.alpha = if (Fx.lite) 1f else if (waited) 0f else 0.35f
            if (!Fx.lite) panel.animate().alpha(1f).setStartDelay(0).setDuration(if (waited) Words.IN else 260).start()
            return
        }
        // The showcase: the name first, then the facts, then the story, each rising a little.
        panel.alpha = 1f
        val rise = ui.u(16).toFloat()
        lines.forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = rise
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 110L).setDuration(480)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
        }
    }

    private fun write(p: Pick, compact: Boolean, fresh: Boolean, waited: Boolean) {
        if (fresh) enter(compact, waited)
        kicker.text = if (compact) "" else kickerText
        kicker.visibility = if (!compact && kickerText.isNotEmpty()) View.VISIBLE else View.GONE
        title.text = p.title
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, if (compact) titleBig * 44f / 64f else titleBig)
        val place = if (compact) LogoName.Place.LINE else LogoName.Place.PAGE
        meta.text = facts(p)
        playBtn?.let { HomeLook.forFilm(ui, it, p, tone) }
        val known = p.overview.ifBlank { Preload.better(p).overview }
        tell(known)
        if (known.isBlank() && p.id > 0) askStory(p)
        // Its logo is here already and only the size changes: it stays.
        val here = if (!fresh && logo.visibility == View.VISIBLE) Img.bitmapOf(logo) else null
        if (here != null) HomeLook.logo(logo, here, ui, place)
        // (The words of the next film may be waiting for its picture: this one's logo is not put over them.)
        else LogoName.of(activity, ui, p, title, logo, place, on = { current?.key == p.key && !words.wait })
    }

    /** The story of the film whose words stand here, in full. */
    private var tale = ""

    /** Of it, as many whole sentences as the lines there are now hold. */
    private fun tell(all: String) {
        tale = all
        HomeLook.story(story, all, ui.u(1000))
        story.visibility = if (all.isBlank()) View.GONE else View.VISIBLE
    }

    /** "Benzer yapımlar" come without their story: it is asked for while the film stands here, and fades in. */
    private fun askStory(p: Pick) {
        Perf.fetch("story:${p.key}") {
            if (current?.key != p.key) return@fetch
            val came = Preload.story(p)
            if (came.isBlank()) return@fetch
            handler.post {
                if (current?.key != p.key || activity.isDestroyed || tale.isNotBlank()) return@post
                tell(came)
                if (Fx.lite) return@post
                story.animate().cancel()
                story.alpha = 0f
                story.animate().alpha(1f).setStartDelay(0).setDuration(260).start()
            }
        }
    }

    /** "2024 · 2 sa 12 dk · Bilim Kurgu, Macera · IMDb 8.1". */
    private fun facts(p: Pick): String {
        val parts = ArrayList<String>()
        p.details(2).takeIf { it.isNotBlank() }?.let { parts.add(it) }
        if (p.imdb > 0) parts.add(String.format(tr, "IMDb %.1f", p.imdb))
        if (p.cert.isNotEmpty()) parts.add(p.cert)
        return parts.joinToString("   ·   ")
    }

    /** The film's picture fills the page; its words, its colour and the slow zoom come with it. */
    private fun picture(p: Pick) = behind.film(p.backdrop) { v, small ->
        words.now {
            val tone = behind.tone
            // The small lines over the picture take its light (vibrancy).
            Fx.vibrant(kicker, C.TEXT2, tone)
            Fx.vibrant(meta, C.TEXT2, tone)
            this.tone = tone
            playBtn?.let { HomeLook.stylePlay(ui, it, tone) }
        }
        if (v != null) slowZoom(v, small)
    }

    private var zoom: android.animation.Animator? = null
    private var zoomRight = true

    /**
     * As on the home screen: the picture comes in slowly closer (Ken Burns), towards one side, then the other. The sharp
     * one goes on from where its [small] copy is.
     */
    private fun slowZoom(v: ImageView, small: ImageView?) {
        zoom?.cancel()
        zoom = null
        val dm = activity.resources.displayMetrics
        if (small == null) zoomRight = !zoomRight
        v.pivotX = small?.pivotX ?: ((v.width.takeIf { it > 0 } ?: dm.widthPixels) * (if (zoomRight) 0.3f else 0.7f))
        v.pivotY = small?.pivotY ?: ((v.height.takeIf { it > 0 } ?: dm.heightPixels) * 0.35f)
        val from = small?.scaleX?.coerceIn(1.02f, 1.1f) ?: 1.02f
        v.scaleX = from
        v.scaleY = from
        if (Fx.lite) return
        val a = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            v,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, from, 1.1f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, from, 1.1f)
        )
        a.duration = (24_000 * (1.1f - from) / 0.08f).toLong().coerceAtLeast(1)
        a.interpolator = android.view.animation.LinearInterpolator()
        a.start()
        zoom = a
    }

    private fun startTrailer() {
        val p = current ?: return
        val prefs = Prefs(activity)
        if (!big || Fx.lite || !prefs.heroTrailer || p.homeTrailer.isBlank()) return
        if (!activity.hasWindowFocus()) return
        handler.removeCallbacks(turn)
        handler.removeCallbacks(fillTick)
        trailer.sound = prefs.heroTrailerSound
        // One that is heard here: an original one's lines, a dubbed one's while the TV is silent (27 Aralık).
        trailer.onCues = if (prefs.heroTrailerSound) { cues -> TrailerCaptions.show(captions, cues, ui) } else null
        trailer.start(p.homeTrailer, p)
    }

    /** The trailer playing behind the showcase now, and where: "Fragman" carries on from there. */
    fun trailerAt(): Pair<String, Int>? = if (trailer.active) trailer.where() else null

    /** The page's one web player: a poster opened in the rows plays its trailer with it ([OpenPoster]). */
    val web: HeroWeb get() = trailer.web

    /** The page is left (another page on top): no trailer, no turning. */
    fun pause() {
        handler.removeCallbacks(fillTick)
        handler.removeCallbacks(turn)
        handler.removeCallbacks(trailerSoon)
        trailer.stop()
        // After the trailer: its going lets the picture move again.
        zoom?.pause()
    }

    fun resume() {
        zoom?.resume()
        if (big && featured.isNotEmpty()) showFeatured(at)
    }

    fun release() {
        sizeAnim?.cancel()
        zoom?.cancel()
        handler.removeCallbacks(fillTick)
        handler.removeCallbacksAndMessages(null)
        words.drop()
        trailer.release()
    }

    companion object {
        /** The showcase's height with the remote on it, and while the rows have it (design units). */
        const val BIG = 560
        const val SMALL = 330
        /** The lines' box: past İzle, Fragman and Detaylar (design units). */
        private const val LINES_LEFT = 620
        private const val LINES_HIGH = 200
        private const val TURN_MS = 9_000L
        private const val TRAILER_AFTER_MS = 5_000L
        /** How long a film's logo is waited for before its name is written instead. */
        private const val LOGO_WAIT_MS = 600L
        /** How long the trailer plays before the facts and story step back. */
        private const val QUIET_MS = 2_500L
        private const val FILL_STEP_MS = 100L
    }
}
