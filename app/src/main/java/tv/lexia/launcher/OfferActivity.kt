package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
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

    /** A film and why it is offered ("Listende bekliyor"). */
    internal class Offer(val film: Pick, val why: String, val far: Boolean = false)

    /** [groups]: shown one at a time ("Başka üç film"). [rest]: what Sinema Gecesi may choose from. [app]: the platform's own. */
    internal class Show(
        val label: String, val title: String, val line: String, val groups: List<List<Offer>>,
        val undecided: Boolean = false, val rest: List<Pick> = emptyList(),
        val app: AppEntry? = null, val appWords: String = "", val appFirst: Boolean = false
    )

    companion object {
        private const val WIDE = 304
        internal var pending: Show? = null

        internal fun open(a: Activity, show: Show) {
            pending = show
            a.startActivity(Intent(a, OfferActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** What is new on a platform: every title with its kind and score. */
        internal fun news(where: String, films: List<Pick>, app: AppEntry?, appWords: String, appFirst: Boolean) = Show(
            "YENİ GELENLER", "$where yeni", "${films.size} yeni yapım  ·  OK ile sayfası açılır",
            listOf(films.map { p ->
                Offer(p, listOf(if (p.isSeries) "Dizi" else "Film", p.genreWords(1)).filter { it.isNotEmpty() }.joinToString("  ·  "))
            }),
            app = app, appWords = appWords, appFirst = appFirst
        )

        /**
         * Threes of films, none twice: the two of [ranked] (best first) that come next, and one of [outside] the owner's
         * usual genres when there is one. Only full threes.
         */
        internal fun threes(ranked: List<Pick>, outside: List<Pick>, listem: Set<String>, most: Int = 4): List<List<Offer>> {
            val left = ranked.toMutableList()
            val far = outside.toMutableList()
            val out = ArrayList<List<Offer>>()
            while (out.size < most) {
                val near = left.take(2)
                if (near.size < 2) break
                val other = far.firstOrNull { o -> near.none { it.key == o.key } }
                val last = other ?: left.getOrNull(2) ?: break
                val three = near + last
                out.add(three.mapIndexed { i, p ->
                    Offer(p, when {
                        p.key in listem -> "Listende bekliyor"
                        p === other -> "Alıştığından farklı"
                        i == 0 && out.isEmpty() -> "Zevkine en yakın"
                        else -> "Zevkine yakın"
                    }, far = p === other)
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
    private var play: TextView? = null
    private var at = 0
    /** The film the page is about, and its poster. */
    private var chosen: Pick? = null
    private var chosenCard: View? = null
    private val cards = ArrayList<Pair<Pick, View>>()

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
        val scene = FrameLayout(this)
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

        val words = ui.vbox()
        words.addView(HomeLook.eyebrow(ui, show.label), ui.ll(w, w))
        words.addView(ui.heading(show.title, 66), ui.ll(w, w, top = 12))
        words.addView(ui.text(show.line, 24, C.TEXT2, 500), ui.ll(w, w, top = 14))
        frame.addView(words, ui.fl(w, w, Gravity.TOP or Gravity.START).apply { leftMargin = ui.u(TopMenu.SIDE); topMargin = ui.u(74) })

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
        scroll.setPadding(ui.u(TopMenu.SIDE), ui.u(30), ui.u(TopMenu.SIDE), ui.u(20))
        scroll.addView(row)
        shelf.addView(scroll, ui.fl(m, w))
        frame.addView(shelf, ui.fl(m, w, Gravity.TOP).apply { topMargin = ui.u(270) })

        buttons = PageLook.buttons(ui)
        val foot = ui.hbox()
        foot.gravity = Gravity.CENTER_VERTICAL
        foot.clipChildren = false
        foot.addView(buttons, ui.ll(w, w))
        // Which film "İzle" is about, when the remote is down here.
        facts = ui.text("", 22, C.TEXT2, 600)
        facts.maxLines = 1
        facts.ellipsize = TextUtils.TruncateAt.END
        foot.addView(facts, ui.ll(0, w, weight = 1f, left = 20))
        frame.addView(foot, ui.fl(m, w, Gravity.BOTTOM).apply {
            leftMargin = ui.u(TopMenu.SIDE); rightMargin = ui.u(TopMenu.SIDE); bottomMargin = ui.u(58)
        })
        addButtons()

        opener = OpenPoster(this, ui, shelf, Prefs(this), HeroWeb(this, FrameLayout(this)))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        fill()
    }

    private fun addButtons() {
        fun add(v: View) {
            v.id = View.generateViewId()
            PageLook.add(ui, buttons, v)
        }
        if (show.undecided) {
            val b = HomeLook.play(ui, this, "İzle") { behind.tone }
            b.setOnClickListener {
                val p = chosen ?: return@setOnClickListener
                used()
                Cinemas.play(this, p)
            }
            play = b
            add(b)
            if (show.groups.size > 1) add(PageLook.round(ui, this, "Başka üç film", R.drawable.ic_replay).also { it.setOnClickListener { another() } })
            add(PageLook.round(ui, this, "Sen seç", R.drawable.ic_dice).also {
                it.setOnClickListener {
                    used()
                    CinemaNightActivity.open(this, show.rest)
                    finish()
                }
            })
        }
        show.app?.let { app ->
            add(PageLook.round(ui, this, show.appWords, R.drawable.ic_tv).also { it.setOnClickListener { launch(app) } })
        }
    }

    private fun launch(app: AppEntry) {
        Prefs(this).markUsed(app.key)
        HomeButtonService.opened(app.pkg)
        try {
            startActivity(Apps.launchIntent(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        } catch (e: Exception) {
            Glass.toast(this, "Açılamadı")
        }
    }

    /** The next three, in the same places. */
    private fun another() {
        used()
        at = (at + 1) % show.groups.size
        fill()
    }

    /** The posters of the group now offered; the remote on the first one. */
    private fun fill() {
        opener.shut()
        cards.clear()
        row.removeAllViews()
        chosen = null
        chosenCard = null
        val group = show.groups[at]
        for ((i, o) in group.withIndex()) {
            val col = card(o)
            row.addView(col)
            // Their pictures are on the TV: they only come one after the other.
            if (!Fx.lite && i < 5) {
                col.alpha = 0f
                col.translationY = ui.uf(26)
                col.animate().alpha(1f).translationY(0f).setStartDelay(i * 70L).setDuration(D.SLOW).start()
            }
        }
        scroll.scrollTo(0, 0)
        about(group[0].film, cards[0].second)
        if (show.appFirst) buttons.getChildAt(0)?.requestFocus()
        if (!show.appFirst || buttons.childCount == 0) cards[0].second.requestFocus()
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
        val why = ui.text(o.why, 19, if (show.undecided) C.LIME else C.TEXT2, 600)
        why.maxLines = 1
        why.ellipsize = TextUtils.TruncateAt.END
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.05f, 30)
            fx(f)
            if (f) {
                about(p, v)
                opener.rest(v, p)
            } else opener.leave(v)
            light()
        }
        card.setTag(R.id.lexia_pick, p)
        card.setOnClickListener {
            used()
            DetailActivity.grow(this, p, opener.open ?: card)
        }
        if (buttons.childCount > 0) card.nextFocusDownId = buttons.getChildAt(0).id
        cards.add(p to card)
        col.addView(card, ui.ll(ui.u(WIDE), ui.u(WIDE * 3 / 2)))
        Badges.caption(ui, col, WIDE, title, why)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 26)
        return col
    }

    /** The page is about [p] now: its picture behind, "İzle" and the way back up are its own. */
    private fun about(p: Pick, card: View) {
        chosen = p
        chosenCard = card
        for (i in 0 until buttons.childCount) buttons.getChildAt(i).nextFocusUpId = card.id
        facts.text = listOf(p.title, p.details(2)).filter { it.isNotBlank() }.joinToString("  ·  ")
        play?.let { HomeLook.forFilm(ui, it, p, behind.tone) }
        behind.film(p.backdrop) { _, _ -> }
    }

    /** With the remote on the buttons, the film they are about stays in the light. */
    private fun light() {
        val down = cards.none { it.second.isFocused }
        for ((_, c) in cards) Motion.to(c, Motion.SHOW, if (down && c !== chosenCard) 0.45f else 1f)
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
        cards.firstOrNull { it.second.isFocused }?.let { (p, card) -> opener.rest(card, p) }
    }

    override fun onRestart() {
        super.onRestart()
        // Something was played from here: the question is answered.
        if (::show.isInitialized && show.undecided && !Taste.undecided()) finish()
    }

    override fun onPause() {
        super.onPause()
        if (::opener.isInitialized) opener.shut()
    }

    override fun onDestroy() {
        if (::opener.isInitialized) opener.release()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
