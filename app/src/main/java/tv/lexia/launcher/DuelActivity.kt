package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.random.Random

/**
 * Film düellosu: two films side by side, pick one; the winner meets the next film. After five
 * rounds the last one standing is tonight's film. For when "Ne izlesem?" is not enough fun.
 */
class DuelActivity : Activity() {

    companion object {
        private const val ROUNDS = 5
        /** A card's width. */
        private const val WIDE = 740
        internal var pending: List<Pick> = emptyList()

        fun open(a: Activity, films: List<Pick>) {
            pending = films
            a.startActivity(Intent(a, DuelActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private lateinit var ui: Ui
    private lateinit var frame: FrameLayout
    private lateinit var stage: LinearLayout
    private lateinit var roundText: TextView
    private lateinit var dots: LinearLayout
    private var all: List<Pick> = emptyList()
    private var line: List<Pick> = emptyList()
    private var champion: Pick? = null
    private var round = 0
    private val tr = Locale("tr", "TR")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        all = pending.filter { it.backdrop.isNotEmpty() && !it.isSeries }.distinctBy { it.key }
        pending = emptyList()
        if (all.size < 2) {
            finish()
            return
        }
        frame = FrameLayout(this)
        frame.background = ui.ground()
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        start()
    }

    /** Six films, better scored ones a little more likely, in random order. */
    private fun start() {
        val left = all.toMutableList()
        val chosen = ArrayList<Pick>()
        while (chosen.size < minOf(ROUNDS + 1, all.size) && left.isNotEmpty()) {
            val weights = left.map { (it.imdb.coerceAtLeast(5.0) - 4.5) }
            var r = Random.nextDouble() * weights.sum()
            var i = 0
            while (i < left.size - 1 && r > weights[i]) {
                r -= weights[i]
                i++
            }
            chosen.add(left.removeAt(i))
        }
        champion = chosen.first()
        line = chosen.drop(1)
        round = 0
        build()
        next()
    }

    private fun build() {
        frame.removeAllViews()
        val head = ui.vbox()
        head.gravity = Gravity.CENTER_HORIZONTAL
        roundText = HomeLook.eyebrow(ui, "")
        head.addView(roundText, ui.ll(ui.wrap, ui.wrap))
        head.addView(ui.text("Hangisini izlemek istersin?", 60, C.TEXT, 800).also { it.letterSpacing = -0.045f }, ui.ll(ui.wrap, ui.wrap, top = 12))
        val hl = ui.fl(ui.match, ui.wrap, Gravity.TOP)
        hl.topMargin = ui.u(64)
        frame.addView(head, hl)
        stage = ui.hbox()
        stage.gravity = Gravity.CENTER
        stage.clipChildren = false
        stage.clipToPadding = false
        frame.addView(stage, ui.fl(ui.match, ui.match, Gravity.CENTER))
        val foot = ui.vbox()
        foot.gravity = Gravity.CENTER_HORIZONTAL
        dots = ui.hbox()
        foot.addView(dots, ui.ll(ui.wrap, ui.wrap))
        foot.addView(ui.text("◀ ▶  seç   ·   OK  kazansın   ·   Kazanan bir sonraki filmle karşılaşır", 21, C.TEXT3, 500), ui.ll(ui.wrap, ui.wrap, top = 28))
        val fl = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
        fl.bottomMargin = ui.u(56)
        frame.addView(foot, fl)
    }

    private fun next() {
        val a = champion ?: return
        val b = line.getOrNull(round)
        if (b == null) {
            winner(a)
            return
        }
        roundText.text = "FİLM DÜELLOSU  ·  ${round + 1}. TUR / ${line.size}"
        dots.removeAllViews()
        for (i in line.indices) {
            val d = View(this)
            d.background = ui.round(
                when {
                    i < round -> Color.WHITE
                    i == round -> C.LIME
                    else -> Color.argb(50, 255, 255, 255)
                }, 3
            )
            dots.addView(d, ui.ll(ui.u(40), ui.u(6), left = 6, right = 6))
        }
        stage.removeAllViews()
        val left = card(a)
        stage.addView(left)
        // "VS" on a dark disc between the two.
        val vs = ui.text("VS", 34, C.TEXT, 800)
        vs.gravity = Gravity.CENTER
        vs.letterSpacing = 0.05f
        vs.setTextColor(C.LIME)
        vs.background = ui.round(C.SURFACE, 48, 1, C.LINE)
        stage.addView(vs, ui.ll(ui.u(96), ui.u(96), left = 38, right = 38, bottom = 150))
        val right = card(b)
        stage.addView(right)
        (left.tag as View).setOnClickListener { pick(a) }
        (right.tag as View).setOnClickListener { pick(b) }
        for ((v, i) in listOf(left to 0, right to 1)) {
            v.alpha = 0f
            v.translationY = ui.uf(30)
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 90L).setDuration(D.SLOW).start()
        }
        (left.tag as View).requestFocus()
    }

    private fun pick(p: Pick) {
        champion = p
        round++
        next()
    }

    private fun card(p: Pick): View {
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, ui.match))
        val t = ui.text(p.title, 38, C.TEXT, 800).also { it.letterSpacing = -0.03f }
        Img.load(this, "w780", p.backdrop, ui.u(WIDE), img)
        // The light sweep and coloured glow every chosen LeXia card has.
        val shine = Fx.decorate(ui, box, 22)
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 5, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        // Which of the two plays better, at a glance: the corner badges of Keşfet (17 Aralık).
        TrMarks.addBadge(ui, box, p)
        col.addView(box, ui.ll(ui.u(WIDE), ui.u(WIDE * 9 / 16)))
        // A long name gets a little smaller before it ends in "…" (as under the posters).
        Fx.fitName(t, ui.u(WIDE), 0.72f)
        // Its logo or its name, on a line of one height: the two cards stand level.
        val name = FrameLayout(this)
        val logo = ImageView(this)
        logo.visibility = View.GONE
        name.addView(t, ui.fl(ui.match, ui.wrap, Gravity.CENTER_VERTICAL))
        name.addView(logo, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER_VERTICAL or Gravity.START))
        col.addView(name, ui.ll(ui.u(WIDE), ui.u(LogoName.Place.SLIM.tall), top = 24))
        LogoName.of(this, ui, p, t, logo, LogoName.Place.SLIM)
        val bits = ArrayList<String>()
        if (p.runtime > 0) bits.add(lengthText(p.runtime))
        if (p.genres.isNotEmpty()) bits.add(p.genreWords(1))
        val meta = ui.hbox()
        meta.gravity = Gravity.CENTER_VERTICAL
        if (p.imdb > 0) meta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 18))
        meta.addView(ui.text(bits.joinToString("  ·  "), 21, C.TEXT2, 500))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.alpha = 0.6f
        box.setOnFocusChangeListener { _, f ->
            // The chosen one comes forward, the other steps back a little.
            ui.lift(col, f, 1.03f, 24, rest = 0.96f)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            col.animate().alpha(if (f) 1f else 0.6f).setDuration(D.FAST).start()
            shine(f)
        }
        // The picture takes focus and the press; the column only carries it.
        col.tag = box
        return col
    }

    /** The last one standing: its picture full screen and what to do now. */
    private fun winner(p: Pick) {
        frame.removeAllViews()
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.alpha = 0f
        val scene = FrameLayout(this)
        HomeLook.scene(scene)
        scene.addView(img, ui.fl(ui.match, ui.match))
        frame.addView(scene, ui.fl(ui.match, ui.match))
        val w = resources.displayMetrics.widthPixels
        // Like a cinema screen opening: the picture grows from the middle, then drifts slowly closer.
        winner = img
        img.scaleX = 0.82f
        img.scaleY = 0.82f
        // As the home screen's film: at the top right, melting into the page where the words are.
        val shade = Shade(this, Shades.HOME)
        frame.addView(shade, ui.fl(ui.match, ui.match))
        var tone = 0
        val col = ui.vbox()
        col.gravity = Gravity.START
        col.clipChildren = false
        col.clipToPadding = false
        val label = HomeLook.eyebrow(ui, "BU AKŞAMIN FİLMİ  ·  DÜELLONUN KAZANANI")
        col.addView(label, ui.ll(ui.wrap, ui.wrap))
        val t = ui.text(p.title, 88, C.TEXT, 800)
        t.letterSpacing = -0.045f
        t.maxLines = 2
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        val logo = ImageView(this)
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 20))
        col.addView(t, ui.ll(ui.wrap, ui.wrap, top = 14))
        LogoName.of(this, ui, p, t, logo, LogoName.Place.PAGE) { if (logo.visibility == View.VISIBLE) logo.postDelayed({ Fx.shine(logo) }, 700) }
        if (p.tagline.isNotBlank()) {
            val tag = ui.text(p.tagline, 28, C.TEXT, 400)
            tag.maxLines = 2
            tag.ellipsize = android.text.TextUtils.TruncateAt.END
            tag.alpha = 0.9f
            col.addView(tag, ui.ll(ui.wrap, ui.wrap, top = 14))
        }
        val meta = ui.hbox()
        meta.gravity = Gravity.CENTER_VERTICAL
        if (p.imdb > 0) meta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 18))
        meta.addView(ui.text(p.details(), 22, C.TEXT2, 500))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 18))
        val row = ui.hbox()
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        val play = HomeLook.play(ui, this, "İzle") { tone }
        HomeLook.forFilm(ui, play, p, tone)
        play.setOnClickListener { Cinemas.play(this, p) }
        if (p.id > 0) row.addView(play, ui.ll(ui.wrap, ui.u(HomeLook.CAPSULE), right = 14))
        fun round(name: String, icon: Int, go: () -> Unit) {
            val b = HomeLook.round(ui, this, name, icon) { tone }
            b.setOnClickListener { go() }
            row.addView(b, ui.ll(ui.wrap, ui.wrap, right = 14))
        }
        if (p.hasTrailer) round("Fragman", R.drawable.ic_film) { TrailerActivity.open(this, p) }
        round("Detaylar", R.drawable.ic_info) { Passage.open(this, p) }
        round("Yeniden oyna", R.drawable.ic_replay) { start() }
        col.addView(row, ui.ll(ui.wrap, ui.wrap, top = 40))
        val lp = ui.fl(ui.u(900), ui.wrap, Gravity.CENTER_VERTICAL or Gravity.START)
        lp.leftMargin = ui.u(TopMenu.SIDE)
        frame.addView(col, lp)
        Img.load(this, Img.backdropSize(w), p.backdrop, w, img) {
            // The film's colour from the picture itself (nothing else downloaded).
            val c = Img.bitmapOf(img)?.let { b -> shade.suit(shade.need(b), 600); Fx.accent(b) } ?: 0
            if (c != 0) {
                tone = c
                HomeLook.tintTitle(t, c)
                HomeLook.stylePlay(ui, play, c)
            }
            img.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(900)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                .withEndAction { if (!Fx.lite) img.animate().scaleX(1.06f).scaleY(1.06f).setDuration(20_000).setInterpolator(android.view.animation.LinearInterpolator()).start() }
                .start()
        }
        col.alpha = 0f
        col.translationY = ui.uf(30)
        col.animate().alpha(1f).translationY(0f).setDuration(D.SLOW).start()
        row.getChildAt(0)?.requestFocus()
        Sound.event(Sound.ADD)
    }

    /** The winner's picture, coming slowly closer; not behind another page. */
    private var winner: ImageView? = null

    override fun onPause() {
        super.onPause()
        winner?.animate()?.cancel()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
