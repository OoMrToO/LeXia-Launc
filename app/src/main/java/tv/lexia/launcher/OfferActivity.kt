package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A few films offered at once, on their posters: "Karar veremedin mi?" (three to choose from, for who looks and plays
 * nothing) and what is new on a platform. Lists of bare names until 31 Aralık. The chosen poster opens into its scene
 * and plays its trailer ([OpenPoster]), its picture stands behind the page; OK opens its page.
 */
class OfferActivity : Activity() {

    /** A film, why it is offered ("Listende bekliyor") and the feeling it is for ("Gülmek istersen", over its poster). */
    internal class Offer(val film: Pick, val why: String, val far: Boolean = false, val mood: String = "")

    /** [groups]: shown one at a time ("Başka üç film"). */
    internal class Show(
        val label: String, val title: String, val line: String, val groups: List<List<Offer>>, val undecided: Boolean = false
    )

    companion object {
        private const val WIDE = 304
        /** Of the best fitting films, how far down one of another mood is looked for. */
        private const val REACH = 60
        /** The question alone on the dark page, then its way to its place while the posters turn over. */
        private const val ASK_MS = 620L
        private const val PLACE_MS = 420L
        /** How long the light stays on each poster ("Sen seç"): quick, then slower and slower. */
        private val STEPS = longArrayOf(90, 90, 95, 105, 120, 140, 170, 210, 270, 350)
        internal var pending: Show? = null

        private val MOODS = mapOf(
            "Gerilim" to "Gerilmek istersen", "Gizem" to "Merak etmek istersen", "Suç" to "Gerilmek istersen", "Korku" to "Korkmak istersen",
            "Komedi" to "Gülmek istersen", "Dram" to "Duygulanmak istersen", "Romantik" to "Âşık olmak istersen",
            "Aksiyon" to "Heyecanlanmak istersen", "Macera" to "Maceraya çıkmak istersen", "Savaş" to "Heyecanlanmak istersen",
            "Vahşi Batı" to "Maceraya çıkmak istersen", "Bilim-Kurgu" to "Hayal kurmak istersen", "Bilim Kurgu" to "Hayal kurmak istersen",
            "Fantastik" to "Hayal kurmak istersen", "Animasyon" to "Neşelenmek istersen", "Aile" to "Ailece izlemek istersen",
            "Belgesel" to "Öğrenmek istersen", "Tarih" to "Geçmişe gitmek istersen", "Müzik" to "Müziğe dalmak istersen"
        )

        /** The feeling [p] is for: its first genre's, the one it is most of. */
        internal fun mood(p: Pick): String = p.genres.firstNotNullOfOrNull { MOODS[it] }.orEmpty()

        internal fun open(a: Activity, show: Show) {
            pending = show
            a.startActivity(Intent(a, OfferActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** What is new on a platform: every title with its kind and genre. */
        internal fun news(where: String, films: List<Pick>) = Show(
            "YENİ GELENLER", "$where yeni", "${films.size} yeni yapım",
            listOf(films.map { p ->
                Offer(p, listOf(if (p.isSeries) "Dizi" else "Film", p.genreWords(1)).filter { it.isNotEmpty() }.joinToString("  ·  "))
            })
        )

        /**
         * Threes of films, none twice, each for a mood of its own: the best of [ranked] (best first), the next one of
         * another mood, and one of [outside] the owner's usual genres when it is of a third. Where the list has no three
         * moods, the next best film without one. Only full threes.
         */
        internal fun threes(ranked: List<Pick>, outside: List<Pick>, listem: Set<String>, most: Int = 4): List<List<Offer>> {
            val left = ranked.toMutableList()
            val far = outside.toMutableList()
            val out = ArrayList<List<Offer>>()
            while (out.size < most && left.size >= 3) {
                val three = ArrayList<Pick>()
                fun other(from: List<Pick>) = from.take(REACH).firstOrNull { o ->
                    mood(o).isNotEmpty() && three.none { it.key == o.key || mood(it) == mood(o) }
                }
                three.add(left[0])
                other(left)?.let { three.add(it) }
                val stranger = other(far)?.also { three.add(it) }
                if (three.size < 3) other(left)?.let { three.add(it) }
                while (three.size < 3) three.add(left.first { o -> three.none { it.key == o.key } })
                val said = HashSet<String>()
                out.add(three.mapIndexed { i, p ->
                    Offer(p, when {
                        p.key in listem -> "Listende bekliyor"
                        p === stranger -> "Alıştığından farklı"
                        i == 0 && out.isEmpty() -> "Zevkine en yakın"
                        else -> "Zevkine yakın"
                    }, far = p === stranger, mood = mood(p).takeIf { it.isNotEmpty() && said.add(it) } ?: "Bir de bu var")
                })
                val used = three.map { it.key }.toSet()
                left.removeAll { it.key in used }
                far.removeAll { it.key in used }
            }
            return out
        }

        /** The pictures of [group] on the TV's disk before it is seen (network: not on the main thread). */
        internal fun ready(group: List<Offer>, screenWidth: Int) {
            for (o in group) {
                if (o.film.poster.startsWith("/")) Net.keep("https://image.tmdb.org/t/p/w500${o.film.poster}")
                if (o.film.backdrop.startsWith("/")) Net.keep(Img.backdrop(o.film.backdrop, screenWidth))
            }
        }
    }

    private lateinit var ui: Ui
    private lateinit var show: Show
    private lateinit var row: LinearLayout
    private lateinit var scroll: HorizontalScrollView
    private lateinit var buttons: LinearLayout
    private lateinit var opener: OpenPoster
    private lateinit var behind: Behind
    private lateinit var facts: TextView
    private lateinit var scene: FrameLayout
    private lateinit var foot: View
    private lateinit var words: LinearLayout
    private lateinit var title: TextView
    private lateinit var line: TextView
    private val handler = Handler(Looper.getMainLooper())
    /** The question stands alone yet; the posters are on their way. */
    private var asking = false
    /** The light goes over the posters ("Sen seç"): where it is, -1 when it does not. */
    private var step = -1
    private var aim = 0
    /** LeXia's choice, while the page says so. */
    private var picked: Pick? = null
    private var play: TextView? = null
    private var at = 0
    /** The film the page is about, and its poster. */
    private var chosen: Pick? = null
    private var chosenCard: View? = null
    private class Card(val film: Pick, val view: View, val col: View, val light: (Boolean) -> Unit)
    private val cards = ArrayList<Card>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val given = pending
        pending = null
        if (given == null || given.groups.firstOrNull().isNullOrEmpty()) {
            finish()
            return
        }
        show = given
        ui = Ui(this)
        val m = ui.match
        val w = ui.wrap
        val frame = Layers(this, C.BG)
        frame.clipChildren = false
        frame.ground = ui.ground()
        scene = FrameLayout(this)
        HomeLook.scene(scene)
        frame.addView(scene, ui.fl(m, m))
        val pictures = List(2) {
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0f
                Fx.grade(this)
                scene.addView(this, ui.fl(m, m))
            }
        }
        val shade = Shade(this, Shades.HOME)
        frame.addView(shade, ui.fl(m, m))
        behind = Behind(this, pictures[0], pictures[1], shade = shade)

        words = ui.vbox()
        words.addView(HomeLook.eyebrow(ui, show.label), ui.ll(w, w))
        title = ui.heading(show.title, 66)
        words.addView(title, ui.ll(w, w, top = 12))
        line = ui.text(show.line, 24, C.TEXT2, 500)
        words.addView(line, ui.ll(w, w, top = 14))
        frame.addView(words, ui.fl(w, w, Gravity.TOP or Gravity.START).apply { leftMargin = ui.u(TopMenu.SIDE); topMargin = ui.u(64) })

        // The posters, as wide as the screen: an open one stays under the words above.
        val shelf = FrameLayout(this)
        shelf.clipChildren = false
        row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        scroll = GlideRow(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.setPadding(ui.u(TopMenu.SIDE), ui.u(30), ui.u(TopMenu.SIDE), ui.u(24))
        scroll.addView(row)
        shelf.addView(scroll, ui.fl(m, w))
        frame.addView(shelf, ui.fl(m, w, Gravity.TOP).apply { topMargin = ui.u(if (show.undecided) 236 else 270) })

        buttons = PageLook.buttons(ui)
        val foot = ui.hbox()
        this.foot = foot
        foot.gravity = Gravity.CENTER_VERTICAL
        foot.clipChildren = false
        foot.addView(buttons, ui.ll(w, w))
        // Which film "İzle" is about, when the remote is down here.
        facts = ui.text("", 22, C.TEXT2, 600)
        facts.maxLines = 1
        facts.ellipsize = TextUtils.TruncateAt.END
        foot.addView(facts, ui.ll(0, w, weight = 1f, left = 20))
        frame.addView(foot, ui.fl(m, w, Gravity.BOTTOM).apply {
            leftMargin = ui.u(TopMenu.SIDE); rightMargin = ui.u(TopMenu.SIDE); bottomMargin = ui.u(50)
        })
        addButtons()

        opener = OpenPoster(this, ui, shelf, Prefs(this), HeroWeb(this, FrameLayout(this)))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        fill()
        if (show.undecided && !Fx.lite) ask()
    }

    private fun addButtons() {
        fun add(v: View) {
            v.id = View.generateViewId()
            PageLook.add(ui, buttons, v)
        }
        val b = HomeLook.play(ui, this, "İzle") { behind.tone }
        b.setOnClickListener {
            val p = chosen ?: return@setOnClickListener
            used()
            Cinemas.play(this, p)
        }
        play = b
        add(b)
        if (!show.undecided) return
        add(PageLook.round(ui, this, "Sen seç", R.drawable.ic_dice).also { it.setOnClickListener { choose() } })
        if (show.groups.size > 1) add(PageLook.round(ui, this, "Başka üç film", R.drawable.ic_replay).also { it.setOnClickListener { another() } })
    }

    // ---------- The question ----------

    /** The question alone on the dark page; then it goes to its place and the posters turn over, one after the other. */
    private fun ask() {
        asking = true
        scene.alpha = 0f
        foot.alpha = 0f
        line.alpha = 0f
        words.alpha = 0f
        for (c in cards) {
            c.col.animate().cancel()
            c.col.alpha = 0f
        }
        words.post {
            if (!asking) return@post
            val size = resources.displayMetrics
            words.pivotX = words.width / 2f
            words.pivotY = words.height / 2f
            words.translationX = size.widthPixels / 2f - (words.left + words.width / 2f)
            words.translationY = size.heightPixels * 0.46f - (words.top + words.height / 2f)
            words.scaleX = 1.22f
            words.scaleY = 1.22f
            words.animate().alpha(1f).scaleX(1.3f).scaleY(1.3f).setDuration(ASK_MS).start()
            handler.postDelayed(asked, ASK_MS)
        }
    }

    private val asked = Runnable { answer() }

    /** The page as it stays; a key pressed meanwhile comes straight here. */
    private fun answer(now: Boolean = false) {
        if (!asking) return
        asking = false
        handler.removeCallbacks(asked)
        val ms = if (now) D.FAST else PLACE_MS
        words.animate().cancel()
        words.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
            .setInterpolator(DecelerateInterpolator(2f)).setDuration(ms).start()
        line.animate().alpha(1f).setStartDelay(ms / 2).setDuration(D.MED).start()
        scene.animate().alpha(1f).setDuration(D.SLOW).start()
        foot.animate().alpha(1f).setStartDelay(ms / 2).setDuration(D.MED).start()
        deal()
        cards.firstOrNull { it.view.isFocused }?.let { opener.rest(it.view, it.film) }
    }

    /** The posters turn over as cards do. */
    private fun deal() {
        for ((i, c) in cards.withIndex()) {
            val v = c.col
            v.animate().cancel()
            v.alpha = 0f
            if (Fx.lite || i > 5) {
                v.alpha = 1f
                continue
            }
            v.cameraDistance = 14_000f * resources.displayMetrics.density
            v.rotationY = 72f
            v.translationY = ui.uf(18)
            v.animate().alpha(1f).rotationY(0f).translationY(0f).setStartDelay(i * 90L).setDuration(PLACE_MS)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    // ---------- "Sen seç" ----------

    /** The light goes over the posters, slower and slower, and stays on one: tonight's film. */
    private fun choose() {
        if (step >= 0 || cards.isEmpty()) return
        used()
        opener.shut()
        // Another one than the last time.
        aim = cards.indices.filter { cards[it].film !== picked }.ifEmpty { listOf(0) }.random()
        unpick()
        if (Fx.lite) return land()
        step = 0
        turn.run()
    }

    private val turn = object : Runnable {
        override fun run() {
            if (step !in STEPS.indices) return land()
            val n = cards.size
            // Counted back from the end: the last step is on the chosen one.
            val on = ((aim - (STEPS.size - 1 - step)) % n + n) % n
            for ((i, c) in cards.withIndex()) {
                c.light(i == on)
                ui.lift(c.view, i == on, 1.05f, 30)
                Motion.to(c.view, Motion.SHOW, if (i == on) 1f else 0.4f)
            }
            handler.postDelayed(this, STEPS[step])
            step++
        }
    }

    private fun land() {
        handler.removeCallbacks(turn)
        step = -1
        val c = cards.getOrNull(aim) ?: return
        for (o in cards) if (o !== c) {
            o.light(false)
            ui.lift(o.view, false, 1.05f, 30)
        }
        picked = c.film
        about(c.film, c.view)
        // It opens and plays its trailer as any poster the remote rests on.
        c.view.requestFocus()
        title.text = "Bu akşam bunu izle"
        line.text = c.film.title
        if (!Fx.lite) {
            title.alpha = 0f
            title.animate().alpha(1f).setDuration(D.SLOW).start()
        }
        Sound.event(Sound.ADD)
    }

    /** The question again: the remote went to another film. */
    private fun unpick() {
        if (picked == null) return
        picked = null
        title.text = show.title
        line.text = show.line
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val back = event.keyCode == KeyEvent.KEYCODE_BACK
        if (!back && (asking || step >= 0)) {
            // The key's own press ends the show, nothing more ([skip]: its release is not another press).
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                skip = event.keyCode
                if (asking) answer(now = true) else land()
            }
            return true
        }
        if (event.keyCode == skip) {
            if (event.action == KeyEvent.ACTION_UP) skip = 0
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private var skip = 0

    // ---------- The films ----------

    /** The next three, in the same places. */
    private fun another() {
        used()
        at = (at + 1) % show.groups.size
        fill()
    }

    /** The posters of the group now offered; the remote on the first one. */
    private fun fill() {
        opener.shut()
        unpick()
        cards.clear()
        row.removeAllViews()
        chosen = null
        chosenCard = null
        val group = show.groups[at]
        for (o in group) row.addView(card(o))
        scroll.scrollTo(0, 0)
        deal()
        about(group[0].film, cards[0].view)
        cards[0].view.requestFocus()
        val app = applicationContext
        val wide = resources.displayMetrics.widthPixels
        if (show.undecided) Perf.later("undecided-notes") {
            group.forEach { Taste.offered(app, it.film.key) }
            group.firstOrNull { it.far }?.let { Taste.exploreShown(app, it.film.key) }
        }
        // The three after these are ready before they are asked for.
        val next = show.groups[(at + 1) % show.groups.size]
        if (next !== group) Perf.fetch("offer-next") { ready(next, wide) }
    }

    private fun card(o: Offer): View {
        val p = o.film
        val card = FrameLayout(this)
        card.id = View.generateViewId()
        card.isFocusable = true
        card.isClickable = true
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        card.contentDescription = p.title
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        Img.poster(this, ui, p, ui.u(WIDE), img)
        Badges.score(ui, card, p)
        val fx = Fx.decorate(ui, card, D.CARD)
        val col = ui.vbox()
        col.clipChildren = false
        val title = ui.text(p.title, 23, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val why = ui.text(o.why, 19, C.TEXT2, 600)
        why.maxLines = 1
        why.ellipsize = TextUtils.TruncateAt.END
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.05f, 30)
            fx(f)
            if (f) {
                about(p, v)
                if (!asking) opener.rest(v, p)
            } else opener.leave(v)
            light()
        }
        card.setTag(R.id.lexia_pick, p)
        card.setOnClickListener {
            used()
            DetailActivity.grow(this, p, opener.open ?: card)
        }
        if (buttons.childCount > 0) card.nextFocusDownId = buttons.getChildAt(0).id
        col.addView(card, ui.ll(ui.u(WIDE), ui.u(WIDE * 3 / 2)))
        Badges.caption(ui, col, WIDE, title, why)
        // The feeling over the poster stays when that one opens (it is not among the words beside it, OpenPoster.under).
        val whole = ui.vbox()
        whole.clipChildren = false
        if (o.mood.isNotEmpty()) {
            val mood = ui.text(o.mood, 23, C.LIME, 800)
            mood.maxLines = 1
            Fx.fitName(mood, ui.u(WIDE))
            whole.addView(mood, ui.ll(ui.u(WIDE), ui.wrap, bottom = 30))
        }
        whole.addView(col, ui.ll(ui.wrap, ui.wrap))
        whole.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 26)
        cards.add(Card(p, card, whole, fx))
        return whole
    }

    /** The page is about [p] now: its picture behind, "İzle" and the way back up are its own. */
    private fun about(p: Pick, card: View) {
        if (p !== picked) unpick()
        chosen = p
        chosenCard = card
        for (i in 0 until buttons.childCount) buttons.getChildAt(i).nextFocusUpId = card.id
        facts.text = listOf(p.title, p.details(2)).filter { it.isNotBlank() }.joinToString("  ·  ")
        play?.let { HomeLook.forFilm(ui, it, p, behind.tone) }
        behind.film(p.backdrop) { _, _ -> }
    }

    /** With the remote on the buttons, the film they are about stays in the light. */
    private fun light() {
        val down = cards.none { it.view.isFocused }
        for (c in cards) Motion.to(c.view, Motion.SHOW, if (down && c.view !== chosenCard) 0.45f else 1f)
    }

    /** The offer was of use: LeXia may ask again after its usual wait. */
    private fun used() {
        if (!show.undecided) return
        val app = applicationContext
        Perf.later("undecided-used") { Taste.nudgeUsed(app, "undecided") }
    }

    override fun onResume() {
        super.onResume()
        if (!::opener.isInitialized) return
        if (!asking) cards.firstOrNull { it.view.isFocused }?.let { opener.rest(it.view, it.film) }
    }

    override fun onRestart() {
        super.onRestart()
        // Something was played from here: the question is answered.
        if (::show.isInitialized && show.undecided && !Taste.undecided()) finish()
    }

    override fun onPause() {
        super.onPause()
        if (!::opener.isInitialized) return
        // Nothing goes on moving behind another page.
        if (asking) answer(now = true)
        if (step >= 0) land()
        opener.shut()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::opener.isInitialized) opener.release()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
