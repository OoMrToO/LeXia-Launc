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
import org.json.JSONObject
import java.util.Locale

/**
 * An actor's or a director's page: photo, a few lines about them, and the films and series they
 * made (TMDB, in Turkish), best known first. A poster opens that film's page.
 */
class PersonActivity : Activity() {

    companion object {
        private const val NAME = "name"
        private const val DIRECTING = "directing"

        private const val FROM_KIND = "fromKind"
        private const val FROM_ID = "fromId"

        /** [from]: the film or series whose page they were opened on; what they made with its people gets rows of its own. */
        fun open(activity: Activity, name: String, directing: Boolean = false, from: Pick? = null) {
            activity.startActivity(Intent(activity, PersonActivity::class.java).putExtra(NAME, name).putExtra(DIRECTING, directing)
                .putExtra(FROM_KIND, from?.kind).putExtra(FROM_ID, from?.id ?: 0))
            activity.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /**
         * The "-de/-da/-te/-ta" a year takes, by how it is read: 2016 (altı) 'da, 2020 (yirmi) 'de,
         * 1974 (dört) 'te, 1940 (kırk) 'ta, 1900 (dokuz yüz) 'de, 2000 (iki bin) 'de.
         */
        internal fun yearIn(year: String): String {
            val n = year.toIntOrNull() ?: return "'de"
            val ones = listOf("", "'de", "'de", "'te", "'te", "'te", "'da", "'de", "'de", "'da")
            val tens = listOf("", "'da", "'de", "'da", "'ta", "'de", "'ta", "'te", "'de", "'da")
            return when {
                n % 10 != 0 -> ones[n % 10]
                n / 10 % 10 != 0 -> tens[n / 10 % 10]
                else -> "'de"
            }
        }
    }

    private lateinit var ui: Ui
    private val tr = Locale("tr", "TR")
    private lateinit var grid: LinearLayout
    private lateinit var label: TextView
    /** The rows under the first two, built once the page stands. */
    private lateinit var later: LaterCards
    private val playback by lazy { MediaPlaybackStore(this) }
    /** The picture of their best-known work, behind the page. */
    private lateinit var back: ImageView
    /** How much of the picture behind has come (0 to 1), and how much of it the rows over it leave. */
    private var came = 0f
    private var left = 1f
    private lateinit var photo: FrameLayout
    private var name_: TextView? = null
    /** Their initials in the photo's place, until the photo comes (or for good, when there is none). */
    private var initials: TextView? = null
    /** Films watched to the end (İzlediklerim) and titles marked "İzledim"; a series only when all of it is watched ([WatchMarks.State.over]). */
    private var watched: Set<String> = emptySet()

    private lateinit var followBtn: TextView
    /** "Birlikte yaptıkları": their other work with the people of the film they were opened from. */
    private lateinit var together: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val name = intent.getStringExtra(NAME).orEmpty()
        val directing = intent.getBooleanExtra(DIRECTING, false)
        val m = ui.match
        val w = ui.wrap
        val frame = FrameLayout(this)
        frame.background = ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK)
        val screenH = resources.displayMetrics.heightPixels
        // Behind, as on the film page: the picture of their best-known work, dark on the left where the
        // words are and falling softly to black under the first screen. It dims as the page goes down.
        back = ImageView(this)
        back.scaleType = ImageView.ScaleType.CENTER_CROP
        back.alpha = 0f
        Fx.grade(back)
        frame.addView(back, ui.fl(m, m))
        // With the cinema screen's edge, as on the film page.
        frame.addView(Shade(this, Shades.PERSON), ui.fl(m, m))
        val scroll = RowPage(this, ui.u(60), pair = true)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        // The room under it lets the last row stand at the top as the others do (RowPage).
        page.setPadding(ui.u(110), 0, ui.u(110), ui.u(620))
        scroll.addView(page)
        frame.addView(scroll, ui.fl(m, m))
        Hall(scroll, page)
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            left = 1f - 0.65f * (y / (screenH * 0.5f)).coerceIn(0f, 1f)
            back.alpha = came * left
        }

        // First screen: the name, their facts and a few lines about them on the left, the photo on the
        // right (as Sinema Gecesi's poster); the first row of their films stands whole below.
        val head = ui.hbox()
        head.clipChildren = false
        head.clipToPadding = false
        head.gravity = Gravity.BOTTOM
        head.setPadding(0, ui.u(70), 0, 0)
        head.minimumHeight = screenH - ui.u(510)
        val info = ui.vbox()
        info.clipChildren = false
        info.clipToPadding = false
        info.addView(ui.label(if (directing) "YÖNETMEN" else "OYUNCU"))
        val title = ui.text(name, 72, C.TEXT, 800)
        title.letterSpacing = -0.025f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setLineSpacing(0f, 0.92f)
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        // The cinema letter from the start: no jump to it when their film's picture comes.
        HomeLook.tintTitle(title, 0)
        name_ = title
        info.addView(title, ui.ll(w, w, top = 12))
        val facts = ui.text(if (directing) "Yönetmen" else "Oyuncu", 22, C.TEXT2, 500)
        facts.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        info.addView(facts, ui.ll(w, w, top = 20))
        val bio = ui.text("Hazırlanıyor…", 22, C.TEXT, 400)
        bio.maxLines = 4
        bio.ellipsize = TextUtils.TruncateAt.END
        bio.maxWidth = ui.u(900)
        bio.setLineSpacing(0f, 1.38f)
        // Plain words over the shade; chosen, the white plate with dark text (OK opens it all).
        val pad = ui.u(20)
        bio.setPadding(pad, ui.u(12), pad, ui.u(12))
        bio.isFocusable = true
        bio.isClickable = true
        val plate = ui.round(Color.WHITE, 18)
        fun styleBio(f: Boolean) {
            bio.background = if (f) plate else null
            bio.setTextColor(if (f) C.INK else Color.argb(225, 255, 255, 255))
            if (f) bio.setShadowLayer(0f, 0f, 0f, 0) else bio.setShadowLayer(ui.uf(12), 0f, ui.uf(1), Color.argb(160, 0, 0, 0))
        }
        styleBio(false)
        bio.setOnFocusChangeListener { v, f ->
            styleBio(f)
            ui.lift(v, f, 1.015f, 14)
        }
        bio.setOnClickListener {
            val open = bio.maxLines == Integer.MAX_VALUE
            bio.maxLines = if (open) 4 else Integer.MAX_VALUE
            bio.ellipsize = if (open) TextUtils.TruncateAt.END else null
        }
        info.addView(bio, ui.ll(w, w, left = -20, top = 22 - 12))
        // Takip et: their new work comes to the home screen ("Takip ettiklerin"); shown once TMDB knows who it is.
        followBtn = ui.iconPill("Takip et", R.drawable.ic_plus, 54, 20)
        followBtn.visibility = View.GONE
        info.addView(followBtn, ui.ll(w, ui.u(54), top = 18))
        head.addView(info, ui.ll(0, w, weight = 1f, right = 60))
        val photo = FrameLayout(this)
        photo.background = ui.round(C.CARD, D.CARD)
        photo.clipToOutline = true
        photo.elevation = ui.uf(30)
        this.photo = photo
        // Until (or when there is no) photo: their initials, large and quiet, not an empty grey card.
        val initials = ui.text(name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase(tr) }, 72, C.TEXT3, 700)
        initials.typeface = ui.cinemaFont()
        initials.gravity = Gravity.CENTER
        photo.addView(initials, ui.fl(m, m))
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        this.initials = initials
        photo.addView(img, ui.fl(m, m))
        head.addView(photo, ui.ll(ui.u(240), ui.u(360)))
        page.addView(head, ui.ll(m, w))

        together = ui.vbox()
        together.clipChildren = false
        together.clipToPadding = false
        page.addView(together, ui.ll(m, w))
        label = ui.label("FİLMLERİ VE DİZİLERİ")
        page.addView(label, ui.ll(w, w, top = 40, bottom = 18))
        grid = ui.vbox()
        grid.clipChildren = false
        grid.clipToPadding = false
        page.addView(grid, ui.ll(m, w))
        setContentView(frame)
        later = LaterCards(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()

        load(name, directing, img, facts, bio)
    }

    /** Asks TMDB for the person; on failure the page says so and offers "Tekrar dene". */
    private fun load(name: String, directing: Boolean, img: ImageView, facts: TextView, bio: TextView) {
        bio.text = "Hazırlanıyor…"
        val fromKind = intent.getStringExtra(FROM_KIND).orEmpty()
        val fromId = intent.getIntExtra(FROM_ID, 0)
        // Asked beside the person's own page, so the page does not wait for two answers in a row.
        val partners = java.util.concurrent.FutureTask {
            try { TmdbDiscover.partners(fromKind, fromId, name) } catch (e: Exception) { emptyList() }
        }
        if (fromId > 0) Thread(partners).start()
        Thread {
            val person = try { TmdbDiscover.person(name, directing) } catch (e: Exception) { null }
            val works = person?.let { TmdbDiscover.works(it, directing) }.orEmpty()
            val seen = try {
                WatchHistory(applicationContext).entries().filter { it.finishedAt > 0 && !it.pick.isSeries }.mapTo(HashSet()) { it.pick.key } + Prefs(applicationContext).watched
            } catch (e: Exception) { emptySet() }
            // A slow answer is left out rather than pushing the page down under the remote.
            val shared = if (person == null || fromId <= 0) emptyList() else try {
                partners.get(1_500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .map { it to TmdbDiscover.together(person, directing, it, "$fromKind:$fromId") }.filter { it.second.isNotEmpty() }
            } catch (e: Exception) { emptyList() }
            // "Sana en uygun" ([Suits.best]): what of theirs the owner has not seen and would like.
            val best = try {
                val pr = Prefs(applicationContext)
                val out = seen + pr.watched + pr.disliked.keys + WatchHistory(applicationContext).entries().map { it.pick.key }
                Suits.best(works.filter { !Remote.isHidden(it) && !it.notOutYet() }, Taste.cached(applicationContext), out) { p ->
                    p.imdb.takeIf { it > 0 } ?: TmdbDiscover.score["${p.kind}:${p.id}"] ?: 0.0
                }
            } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (person == null) {
                    bio.text = "Bu kişinin bilgisi şu an alınamadı."
                    grid.removeAllViews()
                    val e = ui.offlineState({ load(name, directing, img, facts, bio) }, size = 0)
                    grid.addView(e, ui.ll(ui.match, ui.wrap, top = 10))
                    (e.tag as? View)?.requestFocus()
                    return@runOnUiThread
                }
                person.optString("profile_path").takeIf { it.startsWith("/") }?.let {
                    Img.load(this, "w500", it, ui.u(240), img) { ok -> if (ok) initials?.visibility = View.GONE }
                }
                facts.text = factsOf(person, directing)
                val who = Follow.Person(person.optInt("id"), person.optString("name").ifBlank { name }, directing)
                if (who.id > 0) {
                    fun mark(on: Boolean) {
                        followBtn.text = if (on) "Takipte" else "Takip et"
                        ui.setPillIcon(followBtn, if (on) R.drawable.ic_check else R.drawable.ic_plus)
                    }
                    mark(Follow.follows(this, who.id))
                    followBtn.setOnClickListener {
                        val on = Follow.toggle(this, who)
                        mark(on)
                        if (on) Sound.event(Sound.ADD)
                        Glass.toast(this, if (on) "Yeni yapımları ana ekrana gelecek" else "Takipten çıkarıldı")
                    }
                    followBtn.visibility = View.VISIBLE
                }
                bio.text = person.optString("biography").ifBlank { "Hakkında bir yazı yok." }
                watched = seen
                showBehind(works)
                showTogether(shared, best)
                show(works)
            }
        }.start()
    }

    /** Their best-known work's picture behind the page; its colour lights the name and the photo. */
    private fun showBehind(works: List<Pick>) {
        val p = works.firstOrNull { it.backdrop.isNotEmpty() } ?: return
        val width = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(width), p.backdrop, width, back) { ok ->
            if (!ok) return@load
            android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(700).apply {
                addUpdateListener { came = it.animatedFraction; back.alpha = came * left }
            }.start()
            val bmp = when (val d = back.drawable) {
                is android.graphics.drawable.BitmapDrawable -> d.bitmap
                is android.graphics.drawable.TransitionDrawable ->
                    (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
                else -> null
            }
            val c = bmp?.let { Fx.accent(it) } ?: 0
            if (c == 0) return@load
            name_?.let { HomeLook.tintTitle(it, c) }
            HomeLook.glow(photo, c)
        }
    }

    private var seenChanges = MediaPlaybackStore.changes

    override fun onResume() {
        super.onResume()
        if (!::grid.isInitialized) return
        // Back from the player or a film's page: the posters say what was watched since.
        val marked = Prefs(this).watched
        if (MediaPlaybackStore.changes == seenChanges && watched.containsAll(marked)) return
        seenChanges = MediaPlaybackStore.changes
        watched = watched + marked
        WatchMarks.dressAgain(ui, together, playback, watched)
        WatchMarks.dressAgain(ui, grid, playback, watched)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** "Oyuncu · 1974'te Los Angeles'ta doğdu" and the like. */
    private fun factsOf(o: JSONObject, directing: Boolean): String {
        val parts = ArrayList<String>()
        parts.add(when (o.optString("known_for_department")) {
            "Directing" -> "Yönetmen"
            "Writing" -> "Senarist"
            "Production" -> "Yapımcı"
            else -> if (directing) "Yönetmen" else "Oyuncu"
        })
        val born = o.optString("birthday").take(4)
        val place = o.optString("place_of_birth").substringBefore(",").trim()
        if (born.isNotBlank()) parts.add(if (place.isNotBlank()) "$born, $place" else "$born doğumlu")
        val died = o.optString("deathday").take(4)
        if (died.isNotBlank() && died != "null") parts.add("$died${yearIn(died)} öldü")
        return parts.joinToString("  ·  ")
    }

    /** One row for each: "BİRLİKTE YAPTIKLARI · Christopher Nolan". */
    private fun showTogether(shared: List<Pair<TmdbDiscover.Partner, List<Pick>>>, best: List<Pick>) {
        together.removeAllViews()
        val rows = (if (best.isEmpty()) emptyList() else listOf("SANA EN UYGUN" to best)) +
            shared.map { (who, films) -> "BİRLİKTE YAPTIKLARI  ·  ${who.name}" to films }
        for ((name, films) in rows) {
            together.addView(ui.label(name), ui.ll(ui.wrap, ui.wrap, top = 40, bottom = 18))
            val row = ui.posterRow()
            row.clipChildren = false
            row.clipToPadding = false
            for (p in films.take(7)) row.addView(card(p))
            together.addView(row, ui.ll(ui.match, ui.wrap))
        }
    }

    private fun show(works: List<Pick>) {
        grid.removeAllViews()
        if (works.isEmpty()) {
            grid.addView(ui.emptyState(R.drawable.ic_film, "Yapım bulunamadı", "Bu kişinin TMDB'de kayıtlı bir filmi ya da dizisi yok.", size = 0), ui.ll(ui.match, ui.wrap, top = 10))
            return
        }
        // How many of them the viewer has watched to the end (the posters carry "İzledin").
        val seen = works.count { it.key in watched || WatchMarks.of(playback, it)?.over == true }
        if (seen > 0) label.text = "FİLMLERİ VE DİZİLERİ  ·  $seen TANESİNİ İZLEDİN"
        val cols = 7
        var row: LinearLayout? = null
        var first: View? = null
        fun add(i: Int, p: Pick) {
            if (i % cols == 0) row = ui.posterRow().also {
                it.clipChildren = false
                it.clipToPadding = false
                // As far apart as the chosen row stands from the screen's edge: nothing of the one above is left there (25 Aralık).
                grid.addView(it, ui.ll(ui.match, ui.wrap, bottom = 62))
            }
            val c = card(p)
            if (first == null) first = c.tag as View
            row!!.addView(c)
        }
        later.clear()
        // Two rows at once, the others a card at a time: six rows in one go held the page up as it came.
        works.forEachIndexed { i, p -> if (i < 2 * cols) add(i, p) else later.rows(grid, ahead = 2, resting = Int.MAX_VALUE) { add(i, p) } }
        ((together.getChildAt(1) as? LinearLayout)?.getChildAt(0)?.tag as? View ?: first)?.requestFocus()
    }

    private fun card(p: Pick): View {
        // Seven of them from the words' edge to the photo's (they ended 140 short of it until 25 Aralık).
        val cw = 220
        val col = ui.vbox()
        col.clipChildren = false
        val poster = FrameLayout(this)
        poster.isFocusable = true
        poster.isClickable = true
        poster.background = ui.round(C.CARD, D.CARD)
        poster.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.addView(img, ui.fl(ui.match, ui.match))
        Img.poster(this, ui, p, ui.u(cw), img)
        // Watched to the end: a small mark; left half way: the bar the home screen shows.
        // "4K UHD" / "TR Dublaj" corners, as on the other posters (17 Aralık).
        WatchMarks.dress(ui, poster, p, playback, watched)
        val fx = Fx.decorate(ui, poster, D.CARD)
        // The whole name on two lines, not sliding (TV, 16 Aralık).
        val title = ui.text(p.title, 19, C.TEXT2, 500)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        val score = TmdbDiscover.score["${p.kind}:${p.id}"]
        val sub = ui.text(listOfNotNull(p.year.takeIf { it.isNotBlank() }, if (p.isSeries) "Dizi" else null,
            score?.takeIf { it > 0 }?.let { String.format(tr, "TMDB %.1f", it) }).joinToString("  ·  "), 16, C.TEXT3, 500)
        sub.maxLines = 1
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.08f, 30)
            fx(f)
            title.setTextColor(if (f) C.TEXT else C.TEXT2)
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { DetailActivity.grow(this, p, poster, DetailActivity.rowAround(poster)) }
        col.addView(poster, ui.ll(ui.u(cw), ui.u(cw * 3 / 2)))
        col.addView(title, ui.ll(ui.u(cw), ui.wrap, top = 12))
        col.addView(sub, ui.ll(ui.u(cw), ui.wrap, top = 2))
        col.layoutParams = ui.ll(ui.u(cw), ui.wrap, right = 26)
        col.tag = poster
        return col
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
