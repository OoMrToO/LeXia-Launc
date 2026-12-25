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
        frame.background = ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#1A1020"), Color.parseColor("#08090E"), Color.parseColor("#0A1220"))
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

    /** Behind the duel: the chosen film's picture, melted into colour, changing with the remote. */
    private var ambient: ImageView? = null

    private fun glowOf(img: ImageView) {
        val a = ambient ?: return
        val bmp = (img.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        val soft = Fx.blurred(bmp, scale = 10, passes = 3) ?: return
        a.animate().cancel()
        a.animate().alpha(0f).setDuration(160).withEndAction {
            a.setImageBitmap(soft)
            a.animate().alpha(0.55f).setDuration(420).start()
        }.start()
    }

    private fun build() {
        frame.removeAllViews()
        val amb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
        }
        frame.addView(amb, ui.fl(ui.match, ui.match))
        ambient = amb
        frame.addView(View(this).apply { setBackgroundColor(Color.argb(120, 0, 0, 0)) }, ui.fl(ui.match, ui.match))
        val head = ui.vbox()
        head.gravity = Gravity.CENTER_HORIZONTAL
        roundText = ui.label("")
        head.addView(roundText, ui.ll(ui.wrap, ui.wrap))
        head.addView(ui.text("Hangisini izlemek istersin?", 60, C.TEXT, 800), ui.ll(ui.wrap, ui.wrap, top = 12))
        val hl = ui.fl(ui.match, ui.wrap, Gravity.TOP)
        hl.topMargin = ui.u(80)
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
        fl.bottomMargin = ui.u(80)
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
                    i == round -> Color.argb(150, 255, 255, 255)
                    else -> Color.argb(50, 255, 255, 255)
                }, 3
            )
            dots.addView(d, ui.ll(ui.u(40), ui.u(6), left = 6, right = 6))
        }
        stage.removeAllViews()
        val left = card(a)
        stage.addView(left)
        // "VS" on a round glass between the two (HomeLook's round buttons).
        val vs = ui.text("VS", 34, C.TEXT, 800)
        vs.gravity = Gravity.CENTER
        vs.letterSpacing = 0.05f
        vs.background = ui.glass(Color.argb(60, 255, 255, 255), 55, 2, 1f)
        stage.addView(vs, ui.ll(ui.u(110), ui.u(110), left = 30, right = 30, bottom = 110))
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
        box.contentDescription = p.title
        val t = ui.text(p.title, 36, C.TEXT, 800)
        Img.load(this, "w780", p.backdrop, ui.u(620), img) { ok ->
            if (!ok) return@load
            if (box.isFocused) glowOf(img)
            // The name in the film's own light, as on the home screen.
            Img.bitmapOf(img)?.let { HomeLook.tintTitle(t, Fx.accent(it)) }
        }
        // The light sweep and coloured glow every chosen LeXia card has.
        val shine = Fx.decorate(ui, box, 22)
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 5, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        // Which of the two plays better, at a glance: the corner badges of Keşfet (17 Aralık).
        TrMarks.addBadge(ui, box, p)
        col.addView(box, ui.ll(ui.u(620), ui.u(350)))
        // A long name gets a little smaller before it ends in "…" (as under the posters).
        Fx.fitName(t, ui.u(620), 0.72f)
        // Its logo or its name, on a line of one height: the two cards stand level.
        val name = FrameLayout(this)
        val logo = ImageView(this)
        logo.visibility = View.GONE
        name.addView(t, ui.fl(ui.match, ui.wrap, Gravity.CENTER_VERTICAL))
        name.addView(logo, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER_VERTICAL or Gravity.START))
        col.addView(name, ui.ll(ui.u(620), ui.u(LogoName.Place.SLIM.tall), top = 24))
        LogoName.of(this, ui, p, t, logo, LogoName.Place.SLIM)
        val bits = ArrayList<String>()
        if (p.runtime > 0) bits.add(if (p.runtime >= 60) "${p.runtime / 60} sa ${p.runtime % 60} dk" else "${p.runtime} dk")
        if (p.genres.isNotEmpty()) bits.add(p.genres.first())
        val meta = ui.hbox()
        meta.gravity = Gravity.CENTER_VERTICAL
        if (p.imdb > 0) meta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 18))
        meta.addView(ui.text(bits.joinToString("  ·  "), 21, C.TEXT2, 500))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.alpha = 0.6f
        box.setOnFocusChangeListener { _, f ->
            // The chosen one comes forward, the other steps back a little.
            ui.lift(col, f, 1.06f, 24, rest = 0.96f)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            col.animate().alpha(if (f) 1f else 0.6f).setDuration(D.FAST).start()
            shine(f)
            if (f) glowOf(img)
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
        frame.addView(img, ui.fl(ui.match, ui.match))
        val w = resources.displayMetrics.widthPixels
        // Like a cinema screen opening: the picture grows from the middle, then drifts slowly closer.
        img.scaleX = 0.82f
        img.scaleY = 0.82f
        // As the home screen's film (HomeLook): the words centred on the right, the name in its light.
        val shade = Shade(this, Shades.ALONE)
        frame.addView(shade, ui.fl(ui.match, ui.match))
        var tone = 0
        val col = ui.vbox()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.clipToPadding = false
        val label = ui.label("BU AKŞAMIN FİLMİ  ·  DÜELLONUN KAZANANI", Color.parseColor("#FFD9A8"))
        col.addView(label, ui.ll(ui.wrap, ui.wrap))
        val t = ui.text(p.title, 88, C.TEXT, 800)
        t.letterSpacing = -0.02f
        t.maxLines = 2
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.gravity = Gravity.CENTER
        val logo = ImageView(this)
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 20))
        col.addView(t, ui.ll(ui.wrap, ui.wrap, top = 14))
        LogoName.of(this, ui, p, t, logo, LogoName.Place.PAGE) { if (logo.visibility == View.VISIBLE) logo.postDelayed({ Fx.shine(logo) }, 700) }
        if (p.tagline.isNotBlank()) {
            val tag = ui.text(p.tagline, 28, C.TEXT, 400)
            tag.gravity = Gravity.CENTER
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
        row.gravity = Gravity.TOP
        row.clipChildren = false
        row.clipToPadding = false
        val play = HomeLook.play(ui, this, "İzle") { tone }
        play.setOnClickListener { MediaSourcePickerActivity.open(this, p) }
        if (p.id > 0) row.addView(play, ui.ll(ui.wrap, ui.u(76), right = 14))
        fun round(name: String, icon: Int, go: () -> Unit) {
            val b = HomeLook.round(ui, this, name, icon) { tone }
            b.setOnClickListener { go() }
            row.addView(b, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
        }
        if (p.trailer.isNotEmpty()) round("Fragman", R.drawable.ic_film) { TrailerActivity.open(this, p) }
        round("Detaylar", R.drawable.ic_info) { Passage.open(this, p, full = true) }
        round("Yeniden oyna", R.drawable.ic_replay) { start() }
        col.addView(row, ui.ll(ui.wrap, ui.wrap, top = 40))
        val lp = ui.fl(ui.u(900), ui.wrap, Gravity.CENTER_VERTICAL or Gravity.END)
        lp.rightMargin = ui.u(120)
        frame.addView(col, lp)
        Img.load(this, Img.backdropSize(w), p.backdrop, w, img) {
            // The film's colour from the picture itself (nothing else downloaded).
            val c = Img.bitmapOf(img)?.let { b -> shade.suit(shade.need(b), 600); Fx.accent(b) } ?: 0
            if (c != 0) {
                tone = c
                HomeLook.tintTitle(t, c)
                HomeLook.stylePlay(ui, play, c)
                label.setTextColor(Fx.blend(c, Color.WHITE, 0.35f))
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

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
