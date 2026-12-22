package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * The home screen's trailer takes the stage: a few seconds after it starts, with the remote
 * resting, the apps, buttons and words fade away, black cinema bands slide in at the top and
 * bottom, the shade lifts and the picture slowly moves closer. Only the film's logo and a quiet
 * "OK: Detaylar" stay. The first key brings everything back; the trailer goes on playing.
 */
internal class HeroCinema(
    private val activity: Activity,
    private val ui: Ui,
    frame: FrameLayout,
    /** Everything on the screen that is not the picture: rows, buttons, top bar. */
    private val content: View,
    /** The picture and the trailer, which move closer. */
    private val stage: View,
    /** Vignette, left, bottom, top shades. */
    private val scrims: List<View>,
    /** Layers over the picture that are the home screen's, not the film's: they fade away and come back. */
    private val veils: List<View> = emptyList(),
    private val film: () -> Pick?,
    private val logo: () -> Drawable?,
    /**
     * The trailer playing may have words written into its picture (a subtitled one): then no
     * bands and no slow zoom, which would cut the lines at the bottom.
     */
    private val wordsInPicture: () -> Boolean = { false },
    /** Our own subtitles may show: the trailer is not dubbed and has no Turkish words in its picture. */
    private val captionsAllowed: () -> Boolean = { false },
    /** The screensaver names the film itself (top-left): the logo and "OK: Detaylar" stay away. */
    private val nameShownElsewhere: () -> Boolean = { false }
) {
    private val handler = Handler(Looper.getMainLooper())
    private val bandH = ui.u(BAND)
    private val top = View(activity)
    private val bottom = View(activity)
    private val caption = LinearLayout(activity)
    /** A light dark rise from the bottom behind the logo and the lines; no more, or the film looks dimmed (22 Aralık). */
    private val shade = View(activity)
    private val logoView = ImageView(activity)
    private val title = ui.text("", 34, C.TEXT, 700)
    /** The trailer's Turkish lines, only while it has the whole screen: in the bottom band, as in a cinema. */
    private val subtitles = androidx.media3.ui.SubtitleView(activity)
    private var captionsOn = false
    private var soundHeard = false
    private var currentCues: List<androidx.media3.common.text.Cue> = emptyList()

    /** The trailer has the whole screen. */
    var on = false
        private set

    private val enterSoon = Runnable { enter() }
    private val veilAlpha = HashMap<View, Float>()

    init {
        for (b in listOf(top, bottom)) {
            b.setBackgroundColor(Color.BLACK)
            b.visibility = View.GONE
        }
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(Color.argb(110, 0, 0, 0), Color.argb(35, 0, 0, 0), Color.argb(0, 0, 0, 0))
        )
        shade.alpha = 0f
        shade.visibility = View.GONE
        frame.addView(shade, ui.fl(ui.match, ui.u(340), Gravity.BOTTOM))
        frame.addView(top, ui.fl(ui.match, bandH, Gravity.TOP))
        frame.addView(bottom, ui.fl(ui.match, bandH, Gravity.BOTTOM))

        caption.orientation = LinearLayout.VERTICAL
        caption.visibility = View.GONE
        logoView.adjustViewBounds = true
        // A small, quiet logo (the film's name only when it has none), low in the corner.
        logoView.maxHeight = ui.u(84)
        logoView.maxWidth = ui.u(360)
        logoView.scaleType = ImageView.ScaleType.FIT_START
        caption.addView(logoView, ui.ll(ui.wrap, ui.wrap))
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        caption.addView(title, ui.ll(ui.u(900), ui.wrap))
        val hint = ui.text("OK: Detaylar", 19, C.TEXT2, 600)
        hint.letterSpacing = 0.06f
        caption.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 10))
        title.setShadowLayer(ui.uf(14), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        hint.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
        lp.setMargins(ui.u(110), 0, 0, bandH + ui.u(20))
        frame.addView(caption, lp)
        TrailerCaptions.style(subtitles, ui)
        subtitles.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(34))
        subtitles.visibility = View.GONE
        frame.addView(subtitles, ui.fl(ui.match, ui.match))
    }

    /** The trailer's subtitle lines as they come. */
    fun cues(list: List<androidx.media3.common.text.Cue>) {
        currentCues = list
        subtitles.setCues(if (on && captionsOn) list else null)
    }

    /** A volume-key sound choice also chooses whether the Turkish captions are needed. */
    fun soundHeard(heard: Boolean) {
        soundHeard = heard
        if (!on) return
        val show = !heard && captionsAllowed()
        if (show == captionsOn) return
        captionsOn = show
        subtitles.animate().cancel()
        if (show) {
            subtitles.setCues(currentCues)
            subtitles.alpha = 0f
            subtitles.visibility = View.VISIBLE
            subtitles.animate().alpha(1f).setDuration(350).start()
        } else {
            subtitles.animate().alpha(0f).setDuration(250).withEndAction {
                if (on && !captionsOn) {
                    subtitles.setCues(null)
                    subtitles.visibility = View.GONE
                }
            }.start()
        }
    }

    /** The trailer's picture came (true) or went (false). */
    fun trailerShowing(showing: Boolean) {
        handler.removeCallbacks(enterSoon)
        if (showing) handler.postDelayed(enterSoon, AFTER_MS) else exit(trailerGoesOn = false)
    }

    /** Any key, a menu, another page: the remote is back, so is the home screen. */
    fun wake() {
        handler.removeCallbacks(enterSoon)
        if (on) exit(trailerGoesOn = true)
    }

    /** The remote rested again with the trailer still playing: the stage comes back after a while. */
    fun rest(trailerPlaying: Boolean) {
        handler.removeCallbacks(enterSoon)
        if (trailerPlaying && !on) handler.postDelayed(enterSoon, AFTER_MS)
    }

    private fun enter() {
        if (on || activity.isFinishing || !activity.hasWindowFocus() || Fx.lite) return
        on = true
        val p = film()
        val l = logo()
        title.text = p?.title.orEmpty()
        if (l != null) {
            logoView.setImageDrawable(l)
            logoView.visibility = View.VISIBLE
            title.visibility = View.GONE
        } else if (p != null && p.logo.isNotEmpty()) {
            // The page has not shown its logo: it is fetched now; the name only if that fails.
            logoView.visibility = View.GONE
            title.visibility = View.GONE
            Img.load(activity, "w500", p.logo, ui.u(360), logoView, opaque = false, skipDark = true) { ok ->
                if (ok) logoView.visibility = View.VISIBLE
                else title.visibility = if (title.text.isNullOrBlank()) View.GONE else View.VISIBLE
            }
        } else {
            logoView.visibility = View.GONE
            title.visibility = if (title.text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        val ease = DecelerateInterpolator(2f)
        content.animate().cancel()
        content.animate().alpha(0f).setDuration(1200).setInterpolator(ease).start()
        // The film in its own colours: no weather, no tint over it.
        veilAlpha.clear()
        for (v in veils) {
            veilAlpha[v] = v.alpha
            v.animate().cancel()
            // The rain stops drawing too: the TV has the 1080p trailer to show.
            v.animate().alpha(0f).setDuration(900).withEndAction { if (on) (v as? WeatherLayer)?.stop() }.start()
        }
        if (scrims.size >= 4) {
            val (vignette, left, low, high) = scrims
            vignette.animate().alpha(0f).setDuration(1400).start()
            // On the screensaver there are no words of ours to read on the picture: nothing dark over it.
            val bare = nameShownElsewhere()
            left.animate().alpha(if (bare) 0f else 0.15f).setDuration(1400).start()
            low.animate().alpha(if (bare) 0f else 0.1f).setDuration(1400).start()
            high.animate().alpha(0f).setDuration(1400).start()
        }
        val clear = wordsInPicture()
        if (!clear) {
            for ((band, from) in listOf(top to -bandH.toFloat(), bottom to bandH.toFloat())) {
                band.animate().cancel()
                band.translationY = from
                band.visibility = View.VISIBLE
                band.animate().translationY(0f).setStartDelay(300).setDuration(1100).setInterpolator(ease).start()
            }
            // The picture moves slowly closer, as a camera would.
            stage.animate().cancel()
            stage.animate().scaleX(ZOOM).scaleY(ZOOM).setDuration(20_000).setInterpolator(DecelerateInterpolator()).start()
        }
        // Our subtitles: inside the bottom band (as in a cinema), or low over a picture with no bands.
        captionsOn = !soundHeard && captionsAllowed()
        if (captionsOn) {
            val h = (subtitles.parent as? View)?.height ?: 0
            if (h > 0) subtitles.setBottomPaddingFraction((if (clear) ui.uf(56) else ui.uf(24)) / h)
            subtitles.setCues(currentCues)
            subtitles.alpha = 0f
            subtitles.visibility = View.VISIBLE
            subtitles.animate().alpha(1f).setStartDelay(1400).setDuration(600).start()
        }
        // The name sits above the band, or just above the picture's own subtitle line.
        (caption.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.bottomMargin = if (clear) ui.u(64) else bandH + ui.u(20)
            caption.layoutParams = it
        }
        shade.animate().cancel()
        if (!nameShownElsewhere()) {
            shade.visibility = View.VISIBLE
            shade.animate().alpha(1f).setStartDelay(600).setDuration(1200).start()
        }
        caption.animate().cancel()
        caption.alpha = 0f
        caption.translationY = ui.uf(20)
        // Not twice on the screensaver (TV, 17 Aralık: the logo top-left and bottom-left).
        caption.visibility = if (nameShownElsewhere()) View.GONE else View.VISIBLE
        caption.animate().alpha(1f).translationY(0f).setStartDelay(1100).setDuration(800).setInterpolator(ease).start()
    }

    /**
     * Back to the home screen. With the trailer still playing, the shades go back to the
     * trailer's lighter ones; when it ended, the home screen's own light takes over afterwards.
     */
    private fun exit(trailerGoesOn: Boolean) {
        if (!on) return
        on = false
        val ease = DecelerateInterpolator(2f)
        content.animate().cancel()
        content.animate().alpha(1f).setDuration(450).setInterpolator(ease).start()
        for ((v, a) in veilAlpha) {
            v.animate().cancel()
            (v as? WeatherLayer)?.start()
            v.animate().alpha(a).setDuration(450).start()
        }
        veilAlpha.clear()
        if (trailerGoesOn && scrims.size >= 4) {
            // The same light as while the trailer plays (MainActivity.trailerLight).
            val (vignette, left, low, high) = scrims
            vignette.animate().alpha(0f).setDuration(450).start()
            left.animate().alpha(0.7f).setDuration(450).start()
            low.animate().alpha(0.8f).setDuration(450).start()
            high.animate().alpha(0.3f).setDuration(450).start()
        }
        top.animate().cancel()
        top.animate().translationY(-bandH.toFloat()).setStartDelay(0).setDuration(450).withEndAction { if (!on) top.visibility = View.GONE }.start()
        bottom.animate().cancel()
        bottom.animate().translationY(bandH.toFloat()).setStartDelay(0).setDuration(450).withEndAction { if (!on) bottom.visibility = View.GONE }.start()
        stage.animate().cancel()
        stage.animate().scaleX(1f).scaleY(1f).setDuration(700).setInterpolator(ease).start()
        shade.animate().cancel()
        shade.animate().alpha(0f).setStartDelay(0).setDuration(300).withEndAction { if (!on) shade.visibility = View.GONE }.start()
        caption.animate().cancel()
        caption.animate().alpha(0f).setStartDelay(0).setDuration(300).withEndAction { if (!on) caption.visibility = View.GONE }.start()
        captionsOn = false
        subtitles.animate().cancel()
        subtitles.animate().alpha(0f).setStartDelay(0).setDuration(250).withEndAction {
            if (!on) {
                subtitles.setCues(null)
                subtitles.visibility = View.GONE
            }
        }.start()
    }

    fun release() = handler.removeCallbacksAndMessages(null)

    private companion object {
        /** How long the trailer plays with the home screen on it before it takes the stage. */
        const val AFTER_MS = 4_000L
        /** Cinema bands (2.39:1 on a 16:9 screen is about 138 of 1080). */
        const val BAND = 120
        const val ZOOM = 1.05f
    }
}
