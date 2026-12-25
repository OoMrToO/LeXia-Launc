package tv.lexia.launcher

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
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

/**
 * Afiş duvarı: the day's films (or series) as a wall of large posters, opened from Keşfet. The
 * chosen poster grows a little, its title, year, genres and score show above the wall, and the
 * page takes on its colour softly. Same list as Keşfet (pick.json, nothing fetched), posters through
 * [Img] (its cache); only the rows near the screen hold their pictures. A poster opens the film page.
 */
class PosterWallActivity : Activity() {

    companion object {
        private const val EXTRA_SERIES = "series"
        /** Posters in a row, and their size in design units (1920 wide). */
        private const val COLS = 7
        private const val CW = 200
        private const val CH = 300
        private const val GAP = 36
        /** Rows kept loaded around the visible ones, and how far before their pictures are let go. */
        private const val NEAR = 2
        private const val FAR = 4

        /** Where the remote was on the wall (film or series tab), kept while the app lives. */
        private val lastKey = HashMap<String, String>()

        fun open(a: Activity, series: Boolean) {
            a.startActivity(Intent(a, PosterWallActivity::class.java).putExtra(EXTRA_SERIES, series))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var scroll: GlidePage
    private lateinit var wall: LinearLayout
    private lateinit var glow: GradientDrawable
    private lateinit var info: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var logo: ImageView
    private lateinit var metaText: TextView
    /** The yellow IMDb box before the facts (HomeLook); hidden without a score. */
    private lateinit var imdbBox: LinearLayout
    private lateinit var imdbScore: TextView
    private lateinit var aboutText: TextView
    private lateinit var tabs: LinearLayout
    private val tr = Locale("tr", "TR")
    private var kind = "movie"
    private var all: List<Pick> = emptyList()
    /** Each row's posters, in order (row index → its cards). */
    private val rows = ArrayList<List<Card>>()
    private var shownPick: Pick? = null
    private var pendingPick: Pick? = null
    private var glowColor = Color.TRANSPARENT
    private var glowAnim: ValueAnimator? = null

    private val playback by lazy { MediaPlaybackStore(this) }
    private var seenChanges = MediaPlaybackStore.changes
    /** Titles marked "İzledim", for the posters. */
    private var watchedKeys: Set<String> = emptySet()

    private class Card(val pick: Pick, val box: FrameLayout, val img: ImageView) {
        var loaded = false
    }

    /** The text and colour follow the remote a moment later, so a fast run over the wall stays light. */
    private val showPending = Runnable { pendingPick?.let { showInfo(it) } }
    private val syncPictures = Runnable { syncPictures() }
    private var syncing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        if (intent.getBooleanExtra(EXTRA_SERIES, false)) kind = "tv"
        val m = ui.match
        val w = ui.wrap

        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        // The film's light: a soft glow from the top right, coloured by the chosen poster.
        val ambient = View(this)
        glow = GradientDrawable()
        glow.gradientType = GradientDrawable.RADIAL_GRADIENT
        glow.setGradientCenter(0.78f, 0f)
        glow.gradientRadius = resources.displayMetrics.widthPixels * 0.75f
        glow.colors = intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT)
        ambient.background = glow
        frame.addView(ambient, ui.fl(m, m))

        val page = ui.vbox()
        page.setPadding(ui.u(110), ui.u(46), ui.u(110), 0)
        page.clipChildren = false
        page.clipToPadding = false

        // Top: the page's name on the left, Filmler · Diziler on the right.
        val head = ui.hbox()
        head.gravity = Gravity.CENTER_VERTICAL
        head.clipChildren = false
        head.clipToPadding = false
        head.addView(ui.text("Afiş duvarı", 24, C.TEXT3, 700), ui.ll(0, w, weight = 1f))
        tabs = ui.hbox()
        tabs.clipChildren = false
        tabs.clipToPadding = false
        tabs.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        tabs.background = ui.glass(Color.argb(30, 255, 255, 255), 36, 2, 0.9f)
        head.addView(tabs, ui.ll(w, w))
        page.addView(head, ui.ll(m, w))

        // The chosen film: one line each, so changing it never lays the page out again.
        info = ui.vbox()
        titleText = ui.text("", 52, C.TEXT, 800)
        titleText.setLines(1)
        titleText.ellipsize = TextUtils.TruncateAt.END
        // Its logo or its name, on a line of one height: the wall under it stays where it is.
        val name = FrameLayout(this)
        name.clipChildren = false
        logo = ImageView(this)
        logo.visibility = View.GONE
        name.addView(titleText, ui.fl(m, w, Gravity.CENTER_VERTICAL))
        name.addView(logo, ui.fl(w, w, Gravity.CENTER_VERTICAL or Gravity.START))
        info.clipChildren = false
        info.addView(name, ui.ll(m, ui.u(LogoName.Place.SLIM.tall)))
        val metaRow = ui.hbox()
        metaRow.gravity = Gravity.CENTER_VERTICAL
        imdbBox = HomeLook.imdb(ui, 0.0)
        imdbScore = imdbBox.getChildAt(1) as TextView
        imdbBox.visibility = View.GONE
        metaRow.addView(imdbBox, ui.ll(w, w, right = 20))
        metaText = ui.text("", 22, C.TEXT2, 600)
        metaText.setLines(1)
        metaText.ellipsize = TextUtils.TruncateAt.END
        metaRow.addView(metaText, ui.ll(0, w, weight = 1f))
        info.addView(metaRow, ui.ll(m, ui.u(36), top = 12))
        aboutText = ui.text("", 20, C.TEXT3, 400)
        aboutText.setLines(2)
        aboutText.ellipsize = TextUtils.TruncateAt.END
        aboutText.setLineSpacing(ui.uf(4), 1f)
        info.addView(aboutText, ui.ll(ui.u(1000), w, top = 12))
        page.addView(info, ui.ll(m, w, top = 6, bottom = 8))

        wall = ui.vbox()
        wall.clipChildren = false
        wall.clipToPadding = false
        // Room on top keeps the first row's grown poster whole (inside the wall: the scroll clips
        // the wall to its own bounds).
        // As wide as the screen: at the page's edge the first poster's light was cut off (25 Aralık).
        wall.setPadding(ui.u(110), ui.u(26), ui.u(110), ui.u(120))
        scroll = WallScroll()
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.addView(wall, FrameLayout.LayoutParams(m, w))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> queueSync() }
        // Rows that scroll up are cut under the film's name, never drawn over it.
        val clip = FrameLayout(this)
        clip.addView(scroll, ui.fl(m, m))
        page.addView(clip, ui.ll(m, 0, left = -110, right = -110, weight = 1f))
        frame.addView(page, ui.fl(m, m))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)

        metaText.text = "Hazırlanıyor…"
        // Keşfet's list, read once and kept (usually ready already): off the main thread all the same.
        Thread {
            val list = load()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                all = list
                buildTabs()
                build(restore = true)
            }
        }.start()
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()
    }

    /** Keşfet's titled films and series, once; hidden and turned-down ones left out. */
    private fun load(): List<Pick> {
        val parsed = ExploreActivity.parsed(applicationContext) ?: return emptyList()
        Remote.loadSaved(this)
        val down = prefs.disliked.keys
        return parsed.first.filter { it.title.isNotEmpty() && it.poster.isNotEmpty() && !Remote.isHidden(it) && it.key !in down }
            .sortedBy { if (it.provider.isNotEmpty()) 0 else 1 }
            .distinctBy { it.key }
            .sortedByDescending { it.imdb }
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        // One glass capsule (as Keşfet's): the chosen tab faintly lit, white while the remote is on it.
        fun tab(label: String, value: String) {
            val b = ui.text(label, 21, C.TEXT2, 600)
            b.gravity = Gravity.CENTER
            b.isFocusable = true
            b.isClickable = true
            b.setPadding(ui.u(28), 0, ui.u(28), 0)
            val current = kind == value
            fun style(f: Boolean) {
                b.background = when {
                    f -> ui.round(Color.WHITE, 30)
                    current -> ui.round(Color.argb(46, 255, 255, 255), 30)
                    else -> null
                }
                b.setTextColor(if (f) C.INK else if (current) C.TEXT else C.TEXT2)
            }
            style(false)
            b.setOnFocusChangeListener { _, f -> style(f) }
            b.tag = "tab:$value"
            b.setOnClickListener {
                if (kind == value) return@setOnClickListener
                kind = value
                buildTabs()
                TabFlow.turn(wall, if (value == "tv") 1 else -1) { build(restore = true, focusWall = false) }
                tabs.findViewWithTag<View>("tab:$value")?.requestFocus()
            }
            tabs.addView(b, ui.ll(ui.wrap, ui.u(54), right = 4))
        }
        tab("Filmler", "movie")
        tab("Diziler", "tv")
    }

    /** Draws the wall for the tab; [restore] puts the remote back on the last poster of this tab. */
    private fun build(restore: Boolean, focusWall: Boolean = true) {
        handler.removeCallbacks(syncPictures)
        syncing = false
        handler.removeCallbacks(showPending)
        // The last tab's posters are still seen while they flow out: only what is on its way is dropped.
        for (r in rows) for (c in r) { c.loaded = false; c.img.tag = null }
        rows.clear()
        wall.removeAllViews()
        scroll.scrollTo(0, 0)
        val list = all.filter { (kind == "tv") == it.isSeries }
        if (list.isEmpty()) {
            showInfo(null)
            wall.addView(ui.emptyState(R.drawable.ic_film, "Şu an gösterilecek yapım yok", "Liste yenilenince burada görünecek."), ui.ll(ui.match, ui.wrap, top = 40))
            tabs.findViewWithTag<View>("tab:$kind")?.requestFocus()
            return
        }
        for (start in list.indices step COLS) {
            val row = ui.hbox()
            row.clipChildren = false
            row.clipToPadding = false
            val cards = ArrayList<Card>()
            for (p in list.subList(start, minOf(start + COLS, list.size))) {
                val c = card(p)
                cards.add(c)
                row.addView(c.box, ui.ll(ui.u(CW), ui.u(CH), right = GAP))
            }
            rows.add(cards)
            wall.addView(row, ui.ll(ui.match, ui.wrap, bottom = GAP))
        }
        val key = if (restore) lastKey[kind] else null
        val target = rows.flatten().firstOrNull { it.pick.key == key } ?: rows[0][0]
        if (focusWall) target.box.requestFocus()
        showInfo(target.pick)
        // Once laid out: the remembered row in its place, then its pictures.
        wall.post {
            if (isFinishing) return@post
            if (target !== rows[0][0]) {
                val r = Rect()
                target.box.getDrawingRect(r)
                wall.offsetDescendantRectToMyCoords(target.box, r)
                scroll.scrollTo(0, (r.top - ui.u(30)).coerceAtLeast(0))
            }
            syncPictures()
        }
    }

    private fun card(p: Pick): Card {
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        // Under the picture: the title, quietly, for a poster still on its way or not found.
        val name = ui.text(p.title, 18, C.TEXT3, 600)
        name.gravity = Gravity.CENTER
        name.maxLines = 3
        name.ellipsize = TextUtils.TruncateAt.END
        name.setPadding(ui.u(16), 0, ui.u(16), 0)
        box.addView(name, ui.fl(ui.match, ui.match, Gravity.CENTER))
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, ui.match))
        // The same corners as Keşfet (watched or where it was left, best quality found, TR), from what was saved.
        WatchMarks.dress(ui, box, p, playback, watchedKeys)
        val c = Card(p, box, img)
        // The same focus as Keşfet's posters (a little growth, the white edge).
        val fx = Fx.decorate(ui, box, D.CARD)
        box.setOnFocusChangeListener { _, f ->
            ui.lift(box, f, D.GROW_CARD, 30)
            fx(f)
            if (f) {
                lastKey[kind] = p.key
                pendingPick = p
                handler.removeCallbacks(showPending)
                handler.postDelayed(showPending, if (Fx.held) 160L else 70L)
            }
        }
        box.setTag(R.id.lexia_pick, p)
        box.contentDescription = p.title
        box.setOnClickListener { DetailActivity.grow(this, p, box, DetailActivity.rowAround(box)) }
        return c
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Once in a while however long the wall glides: its pictures come on the way too, not only once it stands. */
    private fun queueSync() {
        if (syncing) return
        syncing = true
        handler.postDelayed(syncPictures, 60L)
    }

    /** Pictures for the rows on screen and just around them; rows far away let theirs go. */
    private fun syncPictures() {
        syncing = false
        if (isFinishing || rows.isEmpty()) return
        val rowH = ui.u(CH + GAP).coerceAtLeast(1)
        // What shows now, and what will where it is heading.
        val first = (minOf(scroll.scrollY, scroll.goal) / rowH).coerceAtLeast(0)
        val last = ((maxOf(scroll.scrollY, scroll.goal) + scroll.height) / rowH).coerceAtMost(rows.size - 1)
        for (i in rows.indices) {
            when {
                i in (first - NEAR)..(last + NEAR) -> for (c in rows[i]) loadPicture(c)
                i < first - FAR || i > last + FAR -> for (c in rows[i]) release(c)
            }
        }
    }

    private fun loadPicture(c: Card) {
        if (c.loaded) return
        c.loaded = true
        Img.load(this, "w342", c.pick.poster, ui.u(CW), c.img) { ok ->
            // Not found: the quiet title under it shows instead of a card shimmering for ever.
            if (!ok && c.loaded && c.img.drawable is Fx.Shimmer) c.img.setImageDrawable(null)
            // The chosen poster's picture arrived: its colour comes with it.
            if (ok && !isFinishing && c.box.isFocused && shownPick === c.pick) tint(c.pick)
        }
    }

    /** Lets a poster's picture go (its row is far off): the request is dropped, the title shows. */
    private fun release(c: Card) {
        if (!c.loaded) return
        c.loaded = false
        c.img.tag = null
        c.img.setImageDrawable(null)
    }

    private fun showInfo(p: Pick?) {
        shownPick = p
        if (p == null) {
            titleText.text = ""
            LogoName.name(titleText, logo)
            metaText.text = ""
            imdbBox.visibility = View.GONE
            aboutText.text = ""
            tint(null)
            return
        }
        titleText.text = p.title
        LogoName.of(this, ui, p, titleText, logo, LogoName.Place.SLIM, after = LogoName.REST_MS, on = { !isFinishing && shownPick === p })
        metaText.text = meta(p)
        imdbBox.visibility = if (p.imdb > 0) View.VISIBLE else View.GONE
        imdbScore.text = String.format(tr, "%.1f", p.imdb)
        HomeLook.story(aboutText, p.overview, ui.u(1000))
        info.animate().cancel()
        if (Fx.lite || Fx.held) info.alpha = 1f
        else {
            info.alpha = 0.4f
            info.animate().alpha(1f).setDuration(D.FAST).start()
        }
        tint(p)
    }

    /** Year · genres · score (or how many seasons). */
    private fun meta(p: Pick): String {
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year.take(4))
        if (p.genres.isNotEmpty()) bits.add(p.genres.take(2).joinToString(", "))
        if (p.seasons > 0) bits.add("${p.seasons} sezon")
        val tmdb = TmdbDiscover.score["${p.kind}:${p.id}"]
        // IMDb has its own yellow box before the facts.
        if (p.imdb <= 0 && tmdb != null && tmdb > 0) bits.add(String.format(tr, "TMDB %.1f", tmdb))
        return bits.joinToString("   ·   ")
    }

    /** The page's light takes the chosen poster's colour (none until its picture is here). */
    private fun tint(p: Pick?) {
        val bmp = p?.let { pick -> rows.asSequence().flatten().firstOrNull { it.pick === pick } }
            ?.let { Img.bitmapOf(it.img) }
        val accent = bmp?.let { Fx.accent(it) } ?: 0
        // The name in the film's own light, as on the home screen.
        HomeLook.tintTitle(titleText, accent)
        val target = if (accent != 0) Color.argb(if (Fx.lite) 60 else 78, Color.red(accent), Color.green(accent), Color.blue(accent))
        else Color.argb(34, 255, 255, 255)
        if (target == glowColor) return
        glowAnim?.cancel()
        val from = glowColor
        glowColor = target
        if (Fx.lite) {
            glow.colors = intArrayOf(target, Color.TRANSPARENT)
            return
        }
        glowAnim = ValueAnimator.ofObject(ArgbEvaluator(), from, target).apply {
            duration = 450L
            addUpdateListener { glow.colors = intArrayOf(it.animatedValue as Int, Color.TRANSPARENT) }
            start()
        }
    }

    /**
     * Scrolls by rows: the chosen row's top stays a little under the film's name, so the wall moves
     * once per row (not by the poster's edge) and a fast run lands where it should.
     */
    private inner class WallScroll : GlidePage(this@PosterWallActivity) {
        override fun place(rect: Rect): Int = rect.top - ui.u(30)
    }

    override fun onResume() {
        super.onResume()
        // Back from a film page: the wall's pictures as they were (the cache usually still has them).
        if (rows.isNotEmpty()) queueSync()
        // What was watched since.
        val watched = prefs.watched
        if (MediaPlaybackStore.changes == seenChanges && watched == watchedKeys) return
        seenChanges = MediaPlaybackStore.changes
        watchedKeys = watched
        WatchMarks.dressAgain(ui, wall, playback, watched)
    }

    override fun onDestroy() {
        handler.removeCallbacks(syncPictures)
        handler.removeCallbacks(showPending)
        glowAnim?.cancel()
        for (r in rows) for (c in r) release(c)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        Fx.edgeNudge(this, event, ui)
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)
}
