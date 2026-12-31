package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.util.Locale

/**
 * Kareler (21 Aralık, owner: Keşfet "Sahnelerden seç"): films as scenes on the whole screen, in
 * the cinema's shape (2.39:1 between black bands). Each film's own pictures one after another, then
 * the next film's; the picture moves slowly closer as a camera would and melts into the next.
 * ◀ ▶ a scene back or on, ▲ ▼ the film before or after, OK the film's page, Geri closes. The
 * pictures are the list's own (the title's picture and its looks): one is asked at a time, the
 * next one ready behind it, nothing else kept.
 */
class SceneActivity : Activity() {

    companion object {
        /** What Keşfet handed over; read once in onCreate (a restored page with none closes). */
        @Volatile private var handed: List<Pick> = emptyList()
        private const val EXTRA_AT = "lexia.scene.at"
        /** How long one scene stays before the next. */
        const val SCENE_MS = 7_000L

        fun open(a: Activity, films: List<Pick>, at: Int) {
            if (films.isEmpty()) return
            handed = films
            a.startActivity(Intent(a, SceneActivity::class.java).putExtra(EXTRA_AT, at.coerceIn(0, films.lastIndex)))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** A film's scenes: the picture it shows, its own and its looks, each once. */
        fun frames(p: Pick): List<String> =
            (listOf(p.backdrop, p.identityBackdrop) + p.looks.map { it.path }).filter { it.isNotEmpty() }.distinct()

        /** Every scene in order: (film index, picture). */
        internal fun reel(films: List<Pick>): List<Pair<Int, String>> =
            films.flatMapIndexed { i, p -> frames(p).map { i to it } }
    }

    private lateinit var ui: Ui
    private lateinit var films: List<Pick>
    private lateinit var scenes: List<Pair<Int, String>>
    private val pics = arrayOfNulls<ImageView>(2)
    private var front = 0
    private var at = 0
    private lateinit var logo: ImageView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var count: TextView
    private lateinit var words: View
    private var shownFilm = -1
    private val tr = Locale("tr", "TR")
    private val next = Runnable { go(at + 1) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        films = handed
        if (films.isEmpty()) {
            finish()
            return
        }
        ui = Ui(this)
        scenes = reel(films)
        val first = intent.getIntExtra(EXTRA_AT, 0)
        at = scenes.indexOfFirst { it.first == first }.coerceAtLeast(0)

        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        val sw = resources.displayMetrics.widthPixels
        val picH = Math.round(sw / 2.39f)
        // The picture moves closer inside its own window: the bars over and under it stand still.
        val screen = FrameLayout(this)
        frame.addView(screen, FrameLayout.LayoutParams(-1, picH, Gravity.CENTER))
        for (i in 0..1) {
            val v = ImageView(this)
            v.scaleType = ImageView.ScaleType.CENTER_CROP
            v.alpha = 0f
            screen.addView(v, FrameLayout.LayoutParams(-1, -1))
            pics[i] = v
        }
        frame.addView(Fx.vignette(this), FrameLayout.LayoutParams(-1, -1))
        // The words sit in the lower band, as a film's credits: the logo (or name), then its facts.
        val col = ui.vbox()
        logo = ImageView(this)
        logo.adjustViewBounds = true
        logo.maxHeight = ui.u(64)
        logo.maxWidth = ui.u(320)
        logo.scaleType = ImageView.ScaleType.FIT_START
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(ui.wrap, ui.wrap))
        title = ui.text("", 34, C.TEXT, 800)
        title.letterSpacing = -0.03f
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        col.addView(title, ui.ll(ui.u(900), ui.wrap))
        meta = ui.text("", 17, C.TEXT2, 600)
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        col.addView(meta, ui.ll(ui.u(1100), ui.wrap, top = 8))
        words = col
        val band = (resources.displayMetrics.heightPixels - picH) / 2
        frame.addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = ui.u(TopMenu.SIDE)
            bottomMargin = maxOf(ui.u(18), (band - ui.u(96)) / 2)
        })
        count = HomeLook.eyebrow(ui, "")
        frame.addView(count, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = ui.u(TopMenu.SIDE)
            topMargin = maxOf(ui.u(18), (band - ui.u(24)) / 2)
        })
        val hint = ui.text("◀ ▶  Sahne     ▲ ▼  Film     OK  Detaylar", 16, Color.argb(150, 255, 255, 255), 500)
        frame.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            rightMargin = ui.u(TopMenu.SIDE)
            topMargin = maxOf(ui.u(18), (band - ui.u(24)) / 2)
        })
        setContentView(frame)
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        show(at, first = true)
    }

    /** In front: the scenes change and move only then. */
    private var here = true

    override fun onPause() {
        super.onPause()
        here = false
        pics.forEach { it?.removeCallbacks(next) }
        pics.forEach { it?.animate()?.cancel() }
    }

    override fun onResume() {
        super.onResume()
        here = true
        if (!::scenes.isInitialized || scenes.isEmpty()) return
        pics.forEach { it?.removeCallbacks(next) }
        pics[front]?.postDelayed(next, SCENE_MS)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::scenes.isInitialized) return super.dispatchKeyEvent(event)
        val code = event.keyCode
        val ours = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (!ours) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> go(at + 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> go(at - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> go(filmStart(scenes[at].first + 1))
            KeyEvent.KEYCODE_DPAD_UP -> go(filmStart(scenes[at].first - 1))
            else -> if (event.repeatCount == 0) films.getOrNull(scenes[at].first)?.let { Passage.open(this, it) }
        }
        return true
    }

    /** The first scene of film [f] (round the reel). */
    private fun filmStart(f: Int): Int {
        val n = films.size
        val want = ((f % n) + n) % n
        return scenes.indexOfFirst { it.first == want }.coerceAtLeast(0)
    }

    private fun go(i: Int) {
        val n = scenes.size
        show(((i % n) + n) % n, first = false)
    }

    private fun show(i: Int, first: Boolean) {
        at = i
        val (f, path) = scenes[i]
        val back = if (first) front else 1 - front
        val v = pics[back] ?: return
        val old = pics[1 - back]
        v.removeCallbacks(next)
        old?.removeCallbacks(next)
        count.text = "KARELER  ·  ${f + 1} / ${films.size}"
        val wide = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(wide), path, wide, v) { ok ->
            if (isFinishing || at != i) return@load
            if (!ok) {
                // A picture that would not come: on to the next, not a black screen.
                if (here) v.postDelayed(next, 1_200)
                return@load
            }
            front = back
            v.animate().cancel()
            v.scaleX = 1f
            v.scaleY = 1f
            v.alpha = 0f
            v.bringToFront()
            val lite = Fx.lite
            // The new scene melts in over the old one, which then goes.
            val fade = android.animation.ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f).setDuration(if (lite) 300 else 1_100)
            fade.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (at == i && old !== v) old?.alpha = 0f
                }
            })
            fade.start()
            // A camera's slow move closer, the direction changing from scene to scene.
            if (!lite && here) {
                v.pivotX = if (i % 2 == 0) v.width * 0.35f else v.width * 0.65f
                v.pivotY = v.height / 2f
                v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(SCENE_MS + 1_500)
                    .setInterpolator(android.view.animation.LinearInterpolator()).start()
            }
            if (here) v.postDelayed(next, SCENE_MS)
        }
        if (f != shownFilm) credits(f)
    }

    /** The film's name in the lower band: its logo when it has one, else the name. */
    private fun credits(f: Int) {
        shownFilm = f
        val p = films[f]
        words.animate().cancel()
        words.alpha = 0f
        title.text = p.title
        LogoName.name(title, logo)
        logo.setImageDrawable(null)
        if (p.logo.isNotEmpty()) LogoName.wait(title, logo)
        if (p.logo.isNotEmpty()) Img.load(this, "w500", p.logo, ui.u(320), logo, opaque = false, logo = true) { ok ->
            if (shownFilm == f) { if (ok) LogoName.came(title, logo) else LogoName.name(title, logo) }
        }
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year.take(4))
        if (p.genres.isNotEmpty()) bits.add(p.genreWords(2))
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        meta.text = bits.joinToString("   ·   ")
        words.animate().alpha(1f).setStartDelay(300).setDuration(700).start()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
