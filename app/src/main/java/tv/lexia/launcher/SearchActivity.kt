package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Search, as on Apple TV: one box at the top, results changing as the words are typed, films and
 * series as posters in one row, people as round photos in another, the focused title's picture
 * blurred behind everything. Before anything is typed, today's popular titles fill the page.
 */
class SearchActivity : Activity() {

    companion object {
        private const val FIELD = 88
        private const val FIELD_TOP = 122 - TopMenu.LIFT
        private const val BODY_TOP = 254 - TopMenu.LIFT
        private const val KEYS_WIDE = 532
        private const val KEY_GAP = 11
        /** Where the results begin, and how far to the left of it they are cut as they slide. */
        private const val RESULTS_X = 690
        private const val EDGE = 74
        /** The Turkish letters with q, w and x (names are full of them), then the digits: six rows of seven. */
        internal const val LETTERS = "ABCÇDEFGĞHIİJKLMNOÖPQRSŞTUÜVWXYZ0123456789"

        private const val QUERY = "query"

        private const val KEYS_HINT = "Harflerin tuşlarına bas: 3 8 6 3 = Dune"

        /** The digit a number key types; null for any other key. */
        fun digitOf(code: Int): Char? = when (code) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (code - KeyEvent.KEYCODE_0)
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (code - KeyEvent.KEYCODE_NUMPAD_0)
            else -> null
        }

        /** Today's list, so its titles keep their richer data (trailer, IMDb) and fill the empty page. */
        @Volatile internal var pool: List<Pick> = emptyList()

        /** How the picture behind the page is fetched (address, width, still wanted); tests count it. */
        @Volatile internal var backPicture: (String, Int, () -> Boolean) -> Bitmap? = { u, w, wanted -> Net.bitmap(u, w, true, wanted = wanted) }

        /** How long the remote must stay on a title before its picture behind the page is asked for. */
        internal const val BACK_WAIT_MS = 200L

        fun open(ctx: Context, query: String = "", local: List<Pick> = emptyList()) {
            if (local.isNotEmpty()) pool = local
            ctx.startActivity(Intent(ctx, SearchActivity::class.java).putExtra(QUERY, query))
            (ctx as? Activity)?.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** How long the typing must pause before TMDB is asked. */
        private const val TYPE_PAUSE_MS = 450L
    }

    private lateinit var ui: Ui
    private val tr = Locale("tr", "TR")
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Workers.single()
    private val pictures = Workers.single()

    private lateinit var box: EditText
    private lateinit var status: android.widget.TextView
    /** "Tekrar dene" beside the status line, only after a search that could not reach TMDB. */
    private lateinit var retry: android.widget.TextView
    private lateinit var recentHead: LinearLayout
    private lateinit var recentRow: LinearLayout
    /** "TÜRLER": while nothing is typed, genre tiles that open Keşfet on that genre. */
    private lateinit var genreLabel: android.widget.TextView
    private lateinit var genreScroll: GlideRow
    private lateinit var titlesLabel: android.widget.TextView
    private lateinit var titlesRow: LinearLayout
    private lateinit var titlesScroll: GlideRow
    private lateinit var peopleLabel: android.widget.TextView
    private lateinit var peopleRow: LinearLayout
    private lateinit var peopleScroll: GlideRow
    internal val backs = arrayOfNulls<ImageView>(2)
    private lateinit var turn: Dissolve

    /** Bumped on every search, so an answer that comes late is dropped. */
    private var token = 0
    private var lastQuery: String? = null
    @Volatile private var backFor = ""
    private var backSoon = Runnable {}
    /** Pressing OK on the keyboard: the remote goes down to the first result once they are in. */
    private var jumpWhenReady = false

    private val searchSoon = Runnable { search(box.text.toString()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val m = ui.match
        val w = ui.wrap

        val frame = FrameLayout(this)
        frame.background = ui.ground()
        for (i in 0..1) {
            val b = ImageView(this)
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            frame.addView(b, ui.fl(m, m))
            backs[i] = b
        }
        // Only a breath of the chosen title: the page's own dark ground stays.
        turn = Dissolve(backs[0]!!, backs[1]!!, most = 0.2f)

        val menu = TopMenu.of(this, ui, search = false)
        frame.addView(menu.view, menu.place())

        // The search box, from edge to edge: a magnifier, the words, a white ring while the remote is on it.
        val field = ui.hbox()
        field.gravity = Gravity.CENTER_VERTICAL
        field.background = ui.round(C.SURFACE, FIELD / 2, 1, C.LINE)
        field.setPadding(ui.u(38), 0, ui.u(38), 0)
        val glass = ImageView(this)
        glass.setImageResource(R.drawable.ic_search)
        glass.setColorFilter(C.LIME, PorterDuff.Mode.SRC_IN)
        field.addView(glass, ui.ll(ui.u(34), ui.u(34), right = 24))
        box = EditText(this)
        box.background = null
        box.isSingleLine = true
        box.hint = "Film, dizi ya da oyuncu"
        box.setTextColor(C.TEXT)
        box.setHintTextColor(C.TEXT3)
        box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(33))
        box.typeface = ui.font(700)
        box.setPadding(0, 0, 0, 0)
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // The keyboard keeps the page in view (no full-screen typing box), so results show as they come.
        box.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        // The TV's own keyboard comes with OK, not whenever the remote passes over the box.
        box.showSoftInputOnFocus = false
        field.addView(box, ui.ll(0, w, weight = 1f))
        box.setOnFocusChangeListener { _, f -> field.foreground = if (f) HomeLook.Ring(ui, FIELD / 2) else null }
        frame.addView(field, ui.fl(m, ui.u(FIELD)).apply { setMargins(ui.u(TopMenu.SIDE), ui.u(FIELD_TOP), ui.u(TopMenu.SIDE), 0) })

        // On the left the letters, and what was searched before: one press brings it back.
        val left = ui.vbox()
        left.clipChildren = false
        left.addView(keys())
        // "Temizle" beside their name: as the last of them it stood on a line of its own at the screen's foot and was not
        // found (kullanıcı, 31 Aralık).
        recentHead = ui.hbox()
        recentHead.clipChildren = false
        recentHead.gravity = Gravity.CENTER_VERTICAL
        recentHead.visibility = View.GONE
        recentHead.addView(HomeLook.eyebrow(ui, "SON ARAMALARIN"), ui.ll(0, w, weight = 1f))
        val clear = HomeLook.chip(ui, "Temizle", false)
        clear.setOnClickListener {
            Prefs(this).searches = ""
            Prefs(this).searchOpens = ""
            Prefs(this).searchPeople = ""
            firstKey.requestFocus()
            showRecent(false)
        }
        recentHead.addView(clear, ui.ll(w, ui.u(HomeLook.CHIP)))
        left.addView(recentHead, ui.ll(ui.u(KEYS_WIDE), w, top = 14, bottom = 14))
        recentRow = ui.vbox()
        recentRow.clipChildren = false
        left.addView(recentRow)
        frame.addView(left, ui.fl(ui.u(KEYS_WIDE), w).apply { setMargins(ui.u(TopMenu.SIDE), ui.u(BODY_TOP), 0, 0) })

        // On the right what was found, a shelf under a shelf.
        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        page.setPadding(0, ui.u(4), 0, ui.u(60))
        shelves = GlidePage(this)
        shelves.isFocusable = false
        shelves.isVerticalScrollBarEnabled = false
        shelves.overScrollMode = View.OVER_SCROLL_NEVER
        shelves.addView(page)
        val at = ui.fl(m, m)
        at.setMargins(ui.u(RESULTS_X - EDGE), ui.u(BODY_TOP - 4), 0, 0)
        val found = ui.clipBox(shelves)
        frame.addView(found, at)
        menu.givesWay(field, left, found)

        val statusLine = ui.hbox()
        statusLine.clipChildren = false
        statusLine.clipToPadding = false
        status = object : TextView(this) {
            // Nothing to say: no empty line over the shelves.
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) { visibility = if (t.isNullOrEmpty()) View.GONE else View.VISIBLE }
        }
        status.setTextColor(C.TEXT2)
        status.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(21))
        status.typeface = ui.font(600)
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.maxWidth = ui.u(1140)
        status.visibility = View.GONE
        statusLine.addView(status, ui.ll(w, w, right = 24, top = 4, bottom = 14))
        retry = ui.pill("Tekrar dene", 52, 20, primary = true)
        retry.visibility = View.GONE
        retry.setOnClickListener {
            lastQuery = null
            jumpWhenReady = true
            search(box.text.toString())
        }
        statusLine.addView(retry)
        page.addView(statusLine, ui.ll(w, w, left = EDGE))

        titlesLabel = ui.heading("Bugün popüler", 46)
        page.addView(titlesLabel, ui.ll(w, w, left = EDGE))
        titlesRow = row()
        titlesScroll = scroller(titlesRow)
        page.addView(titlesScroll, ui.ll(m, w))

        peopleLabel = ui.heading("Kişiler", 46)
        peopleLabel.visibility = View.GONE
        page.addView(peopleLabel, ui.ll(w, w, left = EDGE, top = 18))
        peopleRow = row()
        peopleScroll = scroller(peopleRow)
        peopleScroll.visibility = View.GONE
        page.addView(peopleScroll, ui.ll(m, w))

        genreLabel = ui.heading("Türler", 46)
        page.addView(genreLabel, ui.ll(w, w, left = EDGE, top = 18))
        val genreRow = row()
        Prefs.GENRES.sortedBy { g -> prefs().likedGenres().indexOf(g).let { if (it < 0) 99 else it } }
            .take(12).forEach { genreRow.addView(genreTile(it)) }
        genreScroll = scroller(genreRow)
        page.addView(genreScroll, ui.ll(m, w))
        Hall(page)

        setContentView(frame)
        // The page paints its own black: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()

        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                handler.removeCallbacks(searchSoon)
                handler.postDelayed(searchSoon, TYPE_PAUSE_MS)
            }
        })
        box.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH || id == EditorInfo.IME_ACTION_DONE) {
                handler.removeCallbacks(searchSoon)
                jumpWhenReady = true
                hideKeyboard()
                search(box.text.toString())
                true
            } else false
        }

        val start = intent.getStringExtra(QUERY).orEmpty().trim()
        if (start.length == 1 && start[0].isDigit()) {
            // A number key on the home screen: the next ones go on here, no keyboard over the page.
            showPopular()
            box.requestFocus()
            type(start[0])
        } else if (start.isNotEmpty()) {
            // Said aloud or typed elsewhere: the results come straight away, the remote on the first.
            box.setText(start)
            box.setSelection(start.length)
            handler.removeCallbacks(searchSoon)
            jumpWhenReady = true
            search(start)
        } else {
            showPopular()
            firstKey.requestFocus()
            // (Asked before the page is on the screen it can go unheard.)
            firstKey.post { if (currentFocus == null) firstKey.requestFocus() }
        }
    }

    // ---------- The letters ----------

    private lateinit var firstKey: View
    private lateinit var shelves: GlidePage

    /** The page's own letters, so that typing hides nothing; the last key brings the TV's own keyboard (and its microphone). */
    private fun keys(): View {
        val all = ui.vbox()
        all.clipChildren = false
        fun place(row: LinearLayout, v: View, wide: Int, press: () -> Unit) {
            v.isFocusable = true
            v.isClickable = true
            v.background = ui.round(C.SURFACE, 16, 1, C.LINE)
            v.setOnFocusChangeListener { _, f ->
                v.foreground = if (f) HomeLook.Ring(ui, 16) else null
                ui.lift(v, f, 1.06f, 8)
            }
            v.setOnClickListener { press() }
            val share = KEYS_WIDE + KEY_GAP
            val from = row.getTag(R.id.lexia_mark) as? Int ?: 0
            // From the whole width, so that seven of them end where the box begins its second half.
            val a = share * from / 7
            val b = share * (from + wide) / 7 - KEY_GAP
            row.setTag(R.id.lexia_mark, from + wide)
            row.addView(v, ui.ll(ui.u(b - a), ui.u(60), left = if (from == 0) 0 else KEY_GAP))
        }
        fun line() = ui.hbox().also { it.clipChildren = false; all.addView(it, ui.ll(ui.wrap, ui.wrap, bottom = KEY_GAP)) }
        for (part in LETTERS.chunked(7)) {
            val row = line()
            for (c in part) {
                val t = ui.text(c.toString(), 23, C.TEXT, 700)
                t.gravity = Gravity.CENTER
                t.includeFontPadding = false
                place(row, t, 1) { write(c.toString().lowercase(tr)) }
                if (!::firstKey.isInitialized) firstKey = t
            }
        }
        val row = line()
        fun mark(icon: Int, name: String, wide: Int, press: () -> Unit): View {
            val i = ImageView(this)
            i.setImageResource(icon)
            i.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            i.scaleType = ImageView.ScaleType.FIT_CENTER
            i.setPadding(0, ui.u(16), 0, ui.u(16))
            i.contentDescription = name
            place(row, i, wide, press)
            return i
        }
        mark(R.drawable.ic_space, "Boşluk", 3) { write(" ") }
        mark(R.drawable.ic_backspace, "Sil", 2) { box.text.let { if (it.isNotEmpty()) it.delete(it.length - 1, it.length) } }
            // Held down: all of it.
            .setOnLongClickListener { box.setText(""); true }
        mark(R.drawable.ic_keyboard, "Klavye", 2) { showKeyboard() }
        return all
    }

    private fun write(s: String) {
        if (s == " " && box.text.isEmpty()) return
        box.append(s)
        box.setSelection(box.text.length)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        pictures.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** OK on the box brings the keyboard back (after it was put away to look at the results). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // The remote's number keys write from anywhere on the page.
        digitOf(event.keyCode)?.let { d ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) type(d)
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER && box.hasFocus()) {
            showKeyboard()
            return true
        }
        Fx.edgeNudge(this, event, ui)
        return super.dispatchKeyEvent(event)
    }

    /** The titles number keys can name ([DigitSearch]); read at the first digit. */
    @Volatile private var digits: DigitSearch? = null

    private fun type(d: Char) {
        val old = box.text.toString()
        // After words, a number key starts over: "3863" is not part of them.
        val next = (if (old.all { it.isDigit() }) old else "") + d
        box.setText(next)
        box.setSelection(next.length)
        if (!box.hasFocus()) box.requestFocus()
        if (next.length == 1) {
            status.text = KEYS_HINT
            if (digits == null && !isDestroyed) worker.execute { if (digits == null) digits = DigitSearch.load(filesDir, pool) }
        }
    }

    // ---------- Searching ----------

    private fun search(raw: String) {
        val q = raw.trim()
        if (q == lastQuery && titlesRow.childCount + peopleRow.childCount > 0) {
            if (jumpWhenReady) jumpToResults()
            return
        }
        lastQuery = q
        val turn = ++token
        retry.visibility = View.GONE
        if (q.length < 2) {
            showPopular()
            return
        }
        showRecent(false)
        showGenres(false)
        status.text = "Aranıyor…"
        if (isDestroyed) return
        worker.execute {
            val local = pool
            // Number keys: each digit three or four letters, as on old phones.
            val byKeys = if (q.any { !it.isDigit() }) emptyList() else
                (digits ?: DigitSearch.load(filesDir, local).also { digits = it }).find(q).filter { it.poster.isNotBlank() }
            // Opened from the search before, by these first letters.
            val mine = try { SearchMemory.find(SearchMemory.read(Prefs(this).searchOpens), q).filter { it.poster.isNotBlank() && !Remote.isHidden(it) } } catch (e: Exception) { emptyList() }
            val known = try { SearchMemory.findPeople(SearchMemory.readPeople(Prefs(this).searchPeople), q) } catch (e: Exception) { emptyList() }
            // A sentence ("kısa bir şey", "güldürsün", "dün izlediğim gibi"): LeXia's own suggestions too.
            val wish = if (byKeys.isEmpty()) Wish.parse(q) else null
            val wished = if (wish == null) emptyList() else try {
                val prefs = prefs()
                val store = MediaPlaybackStore(this)
                val taste = Taste.cached(this)
                val tired = Taste.fatigue(this)
                val skip = prefs.watched + prefs.disliked.keys
                val last = WatchHistory(this).entries().firstOrNull()?.pick
                // "Interstellar tarzında": that title, from today's list or else from TMDB.
                val like = wish.likeTitle.takeIf { it.isNotEmpty() }?.let { t ->
                    local.firstOrNull { Wish.norm(it.title) == t || Wish.norm(it.originalTitle) == t }
                        ?: try { TmdbDiscover.search(t).firstNotNullOfOrNull { it.pick } } catch (e: Exception) { null }
                }
                Wish.rank(wish, local.filter { !store.isDone(it.key) && !Remote.isHidden(it) && it.genres.none { g -> g in taste.disliked } },
                    last, skip, like) { taste.fit(it) * tired(it.key) }.take(20)
            } catch (e: Exception) { emptyList() }
            val found: List<TmdbDiscover.Found>? = if (BuildConfig.TMDB_API_KEY.isBlank()) {
                // No TMDB key in this build: today's list only.
                val n = norm(q)
                local.filter { norm(it.title).contains(n) }.map { TmdbDiscover.Found(it) }
            } else {
                try { TmdbDiscover.search(q) { Taste.cached(this).fit(it) } } catch (e: Exception) { null }
            }
            // Titles of today's list keep their richer data (trailer, IMDb score).
            if (found == null && wished.isNotEmpty()) {
                runOnUiThread { if (turn == token && !isFinishing) showWish(q, wish!!, wished, emptyList(), emptyList(), false) }
                return@execute
            }
            if (found == null && byKeys.isNotEmpty()) {
                runOnUiThread { if (turn == token && !isFinishing) showResults(q, byKeys, emptyList()) }
                return@execute
            }
            if (found == null && (mine.isNotEmpty() || known.isNotEmpty())) {
                runOnUiThread { if (turn == token && !isFinishing) showResults(q, mine, known) }
                return@execute
            }
            if (found == null) {
                runOnUiThread {
                    if (turn == token && !isFinishing) {
                        status.text = "Arama yapılamadı. İnternet bağlantısını kontrol et."
                        retry.visibility = View.VISIBLE
                        // The query is kept, so "Tekrar dene" asks again instead of being skipped.
                        lastQuery = null
                        if (jumpWhenReady) {
                            jumpWhenReady = false
                            hideKeyboard()
                            retry.post { retry.requestFocus() }
                        }
                    }
                }
                return@execute
            }
            val byId = local.filter { it.id > 0 }.associateBy { "${it.kind}:${it.id}" }
            var titles = found.mapNotNull { f -> f.pick?.let { p -> byId["${p.kind}:${p.id}"] ?: p } }
                .filter { it.poster.isNotBlank() }.take(30)
            if (byKeys.isNotEmpty()) {
                // What the digits spell first; then the titles really called so ("1917").
                titles = (byKeys.map { p -> byId["${p.kind}:${p.id}"] ?: p } + titles.filter { q in it.title || q in it.originalTitle })
                    .distinctBy { "${it.kind}:${it.id}" }.take(30)
            }
            titles = SearchMemory.lead(mine, titles).take(30)
            var people = SearchMemory.leadPeople(known, found.filter { it.pick == null && it.person.isNotBlank() }).take(16)
            // Nothing by that spelling: a typo is forgiven ("Intersteller"): today's list by the
            // nearest names, then TMDB asked for the name meant (or the words without their marks).
            var meant: String? = null
            if (titles.isEmpty() && wished.isEmpty()) {
                val near = Typo.closest(q, local.filter { it.poster.isNotBlank() }) { listOf(it.title, it.originalTitle) }
                meant = near.firstOrNull()?.title
                val again = (meant ?: Typo.norm(q).takeIf { it != q.lowercase(tr) })?.takeIf { BuildConfig.TMDB_API_KEY.isNotBlank() }
                    ?.let { try { TmdbDiscover.search(it) { p -> Taste.cached(this).fit(p) } } catch (e: Exception) { null } }
                    .orEmpty()
                val more = again.mapNotNull { f -> f.pick?.let { p -> byId["${p.kind}:${p.id}"] ?: p } }.filter { it.poster.isNotBlank() }
                titles = (near + more).distinctBy { "${it.kind}:${it.id}:${it.key}" }.take(30)
                if (people.isEmpty()) people = again.filter { it.pick == null && it.person.isNotBlank() }.take(16)
                if (meant == null && titles.isNotEmpty()) meant = titles.first().title
            }
            // A title that really is called so ("Aile Arasında") stays first; otherwise the wish leads.
            val nq = Wish.norm(q)
            val titled = titles.take(3).any { Wish.norm(it.title).startsWith(nq) }
            runOnUiThread {
                if (turn != token || isFinishing) return@runOnUiThread
                if (wish != null && wished.size >= 3) showWish(q, wish, wished, titles, people, titled) else showResults(q, titles, people, meant)
            }
        }
    }

    /** The popular titles on the page now (their keys); empty while results stand there. */
    private var popularNow: List<String> = emptyList()

    private fun showPopular() {
        token++
        val list = pool.filter { it.poster.isNotBlank() }.distinctBy { it.key }.take(20)
        titlesLabel.text = "Bugün popüler"
        status.text = if (box.text.length == 1 && box.text[0].isDigit()) KEYS_HINT else ""
        showRecent(true)
        showGenres(true)
        (genreLabel.layoutParams as LinearLayout.LayoutParams).topMargin = ui.u(if (list.isEmpty()) 0 else 18)
        titlesLabel.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        titlesScroll.visibility = titlesLabel.visibility
        // The first letter typed: they are there already, not built (and risen in) again.
        val keys = list.map { it.key }
        if (keys == popularNow && titlesRow.childCount == keys.size) return
        popularNow = keys
        fill(titlesRow, list.map { titleCard(it) })
        titlesScroll.scrollTo(0, 0)
        shelves.scrollTo(0, 0)
        peopleLabel.visibility = View.GONE
        peopleScroll.visibility = View.GONE
        peopleRow.removeAllViews()
        backdrop(list.firstOrNull())
    }

    private fun showResults(q: String, titles: List<Pick>, people: List<TmdbDiscover.Found>, meant: String? = null) {
        popularNow = emptyList()
        val total = titles.size + people.size
        status.text = when {
            total == 0 -> "“$q” için sonuç bulunamadı"
            meant != null -> "“$q” bulunamadı  ·  Bunu mu demek istedin: “$meant”?  ·  $total sonuç"
            else -> "“$q”  ·  $total sonuç"
        }
        // Nothing found: today's popular titles stay, so the page is not empty and the remote has a row.
        val shown = if (total == 0) pool.filter { it.poster.isNotBlank() }.distinctBy { it.key }.take(20) else titles
        titlesLabel.text = if (total == 0) "Bunlara göz at" else "Sonuçlar"
        titlesLabel.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        titlesScroll.visibility = titlesLabel.visibility
        fill(titlesRow, shown.map { titleCard(it, keep = total > 0) })
        titlesScroll.scrollTo(0, 0)
        shelves.scrollTo(0, 0)
        peopleLabel.visibility = if (people.isEmpty()) View.GONE else View.VISIBLE
        peopleScroll.visibility = peopleLabel.visibility
        fill(peopleRow, people.map { personCard(it) })
        peopleScroll.scrollTo(0, 0)
        backdrop(shown.firstOrNull())
        if (total == 0) jumpWhenReady = false
        if (jumpWhenReady) jumpToResults()
    }

    /**
     * Results for a wish: LeXia's suggestions (with what it understood above them) and the titles
     * TMDB found; a real title match first when there is one.
     */
    private fun showWish(q: String, wish: Wish, wished: List<Pick>, titles: List<Pick>, people: List<TmdbDiscover.Found>, titled: Boolean) {
        popularNow = emptyList()
        val all = (if (titled) titles + wished else wished + titles).distinctBy { it.key }.take(30)
        status.text = "LeXia şöyle anladı: ${wish.label}  ·  ${wished.size} öneri"
        titlesLabel.text = if (titled) "Sonuçlar" else if (wish.decide && wish.want.isEmpty()) "LeXia senin için seçti" else "Sana göre"
        titlesLabel.visibility = View.VISIBLE
        titlesScroll.visibility = View.VISIBLE
        fill(titlesRow, all.map { titleCard(it) })
        titlesScroll.scrollTo(0, 0)
        shelves.scrollTo(0, 0)
        peopleLabel.visibility = if (people.isEmpty()) View.GONE else View.VISIBLE
        peopleScroll.visibility = peopleLabel.visibility
        fill(peopleRow, people.map { personCard(it) })
        peopleScroll.scrollTo(0, 0)
        backdrop(all.firstOrNull())
        if (jumpWhenReady) jumpToResults()
    }

    // ---------- Genres ----------

    private var prefsCache: Prefs? = null

    private val playback by lazy { MediaPlaybackStore(this) }
    private var seenChanges = MediaPlaybackStore.changes
    /** Titles marked "İzledim", for the posters. */
    private var watchedKeys: Set<String> = emptySet()

    override fun onResume() {
        super.onResume()
        // Back from the player or a film's page: the posters say what was watched since.
        val watched = prefs().watched
        if (MediaPlaybackStore.changes == seenChanges && watched == watchedKeys) return
        seenChanges = MediaPlaybackStore.changes
        watchedKeys = watched
        WatchMarks.dressAgain(ui, titlesRow, playback, watched)
    }
    private fun prefs() = prefsCache ?: Prefs(this).also { prefsCache = it }

    private fun showGenres(on: Boolean) {
        val vis = if (on) View.VISIBLE else View.GONE
        genreLabel.visibility = vis
        genreScroll.visibility = vis
    }

    /** A genre in its own colours, its name over the bottom; OK opens Keşfet on it. */
    private fun genreTile(name: String): View {
        val (dark, bright) = ExploreActivity.genreColors(name)
        val tile = FrameLayout(this)
        tile.isFocusable = true
        tile.isClickable = true
        tile.background = ui.gradient(GradientDrawable.Orientation.BL_TR, dark, bright, radius = D.CARD)
        tile.clipToOutline = true
        val t = ui.text(genreWord(name), 24, C.TEXT, 800)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
        lp.setMargins(ui.u(20), 0, ui.u(16), ui.u(16))
        tile.addView(t, lp)
        tile.setOnFocusChangeListener { _, f ->
            ui.lift(tile, f, D.GROW_CARD, 30)
            tile.foreground = if (f) HomeLook.Ring(ui, D.CARD) else null
        }
        tile.setOnClickListener { ExploreActivity.openGenre(this, name) }
        tile.layoutParams = ui.ll(ui.u(275), ui.u(140), right = 20)
        return tile
    }

    // ---------- Recent searches ----------

    private fun recent(): List<String> = Prefs(this).searches.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Keeps the current query once a result of it is opened (newest first, at most 8). */
    private fun remember(opened: Pick? = null, person: TmdbDiscover.Found? = null) {
        val q = lastQuery?.trim().orEmpty()
        if (q.length < 2) return
        // What was opened for it stands first the next time ([SearchMemory]).
        val app = applicationContext
        if (person != null) Perf.later("search-person") { Prefs(app).let { it.searchPeople = SearchMemory.addPerson(it.searchPeople, q, person) } }
        if (opened != null) Perf.later("search-opened") { Prefs(app).let { it.searchOpens = SearchMemory.add(it.searchOpens, q, opened) } }
        val list = listOf(q) + recent().filter { !it.equals(q, ignoreCase = true) }
        Prefs(this).searches = list.take(8).joinToString("\n")
    }

    /** The row of earlier searches, shown while the box is empty. */
    private fun showRecent(on: Boolean) {
        val list = if (on) recent() else emptyList()
        recentRow.removeAllViews()
        val vis = if (list.isEmpty()) View.GONE else View.VISIBLE
        recentHead.visibility = vis
        if (list.isEmpty()) return
        // Side by side while they fit, then a line under it; three lines.
        var line: LinearLayout? = null
        var left = 0
        var lines = 0
        fun put(b: TextView): Boolean {
            b.maxWidth = ui.u(KEYS_WIDE)
            b.ellipsize = TextUtils.TruncateAt.END
            b.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = b.measuredWidth
            if (line == null || w > left) {
                if (lines == 3) return false
                line = ui.hbox().also { it.clipChildren = false; recentRow.addView(it, ui.ll(ui.wrap, ui.wrap, bottom = KEY_GAP)) }
                left = ui.u(KEYS_WIDE)
                lines++
            }
            line!!.addView(b, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = KEY_GAP))
            left -= w + ui.u(KEY_GAP)
            return true
        }
        for (q in list) {
            val b = HomeLook.chip(ui, q, false)
            b.setOnClickListener {
                box.setText(q)
                box.setSelection(q.length)
                handler.removeCallbacks(searchSoon)
                jumpWhenReady = true
                hideKeyboard()
                search(q)
            }
            if (!put(b)) break
        }
    }

    private fun jumpToResults() {
        jumpWhenReady = false
        val first = (titlesRow.getChildAt(0)?.tag as? View) ?: (peopleRow.getChildAt(0)?.tag as? View) ?: return
        hideKeyboard()
        first.post { first.requestFocus() }
    }

    private fun fill(row: LinearLayout, cards: List<View>) {
        row.removeAllViews()
        cards.forEachIndexed { i, c ->
            row.addView(c)
            // The new results rise in one after another.
            if (!Fx.lite && i < 8) {
                c.alpha = 0f
                c.translationY = ui.uf(24)
                c.animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(D.MED)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
        }
    }

    // ---------- Cards ----------

    private fun row(): LinearLayout {
        val r = ui.posterRow()
        r.clipChildren = false
        r.clipToPadding = false
        r.setPadding(ui.u(EDGE), ui.u(24), ui.u(TopMenu.SIDE), ui.u(24))
        return r
    }

    private fun scroller(row: LinearLayout): GlideRow {
        val s = GlideRow(this)
        s.isHorizontalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        s.clipChildren = false
        s.clipToPadding = false
        Fx.softEdges(s, ui)
        s.addView(row)
        return s
    }

    /** A film or series: its poster, the name and year under it; OK opens its page. */
    private fun titleCard(p: Pick, keep: Boolean = true): View {
        val cw = 275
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
        Badges.score(ui, poster, p)
        // "4K UHD" top right and "TR Dublaj" bottom right, as in Keşfet (17 Aralık); watched, or where it was left.
        if (!WatchMarks.dress(ui, poster, p, playback, watchedKeys)) ui.risingBadge(poster, p, Gravity.TOP or Gravity.END)
        val fx = Fx.decorate(ui, poster, D.CARD)
        val title = ui.text(p.title, 20, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val score = TmdbDiscover.score["${p.kind}:${p.id}"]?.takeIf { it > 0 && p.imdb <= 0 }?.let { String.format(tr, "TMDB %.1f", it) }
        val sub = ui.text(listOfNotNull(Badges.facts(p).ifEmpty { null }, score).joinToString("  ·  "), 17, C.TEXT2, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        poster.contentDescription = p.title
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.05f, 30)
            fx(f)
            if (f) {
                backdrop(p)
                Preload.soon(this, p)
            }
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener {
            if (keep) remember(p)
            DetailActivity.grow(this, p, poster, DetailActivity.rowAround(poster))
        }
        col.addView(poster, ui.ll(ui.u(cw), ui.u(cw * 3 / 2)))
        Badges.caption(ui, col, cw, title, sub, 0)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        col.tag = poster
        return col
    }

    /** A person: a round photo (or their initials) and the name; OK opens their page. */
    private fun personCard(f: TmdbDiscover.Found): View {
        val size = 160
        val col = ui.vbox()
        col.clipChildren = false
        col.gravity = Gravity.CENTER_HORIZONTAL
        val photo = FrameLayout(this)
        photo.isFocusable = true
        photo.isClickable = true
        val disc = GradientDrawable()
        disc.shape = GradientDrawable.OVAL
        disc.setColor(Color.argb(40, 255, 255, 255))
        photo.background = disc
        photo.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        photo.clipToOutline = true
        val initials = ui.text(
            f.person.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(tr),
            44, C.TEXT2, 700
        )
        initials.gravity = Gravity.CENTER
        photo.addView(initials, ui.fl(ui.match, ui.match))
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        photo.addView(img, ui.fl(ui.match, ui.match))
        if (f.photo.isNotBlank()) Img.load(this, "w185", f.photo, ui.u(size), img)
        val name = ui.text(f.person, 20, C.TEXT, 700)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        name.gravity = Gravity.CENTER
        val sub = ui.text(if (f.directing) "Yönetmen" else "Oyuncu", 16, C.TEXT3, 500)
        sub.gravity = Gravity.CENTER
        photo.setOnFocusChangeListener { _, on ->
            ui.lift(photo, on, 1.1f, 30)
            photo.foreground = if (on) HomeLook.Ring(ui, size / 2) else null
        }
        photo.setOnClickListener {
            remember(person = f)
            PersonActivity.open(this, f.person, f.directing)
        }
        col.addView(photo, ui.ll(ui.u(size), ui.u(size)))
        col.addView(name, ui.ll(ui.u(size + 40), ui.wrap, top = 14))
        col.addView(sub, ui.ll(ui.u(size + 40), ui.wrap, top = 2))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 24)
        col.tag = photo
        return col
    }

    // ---------- The picture behind ----------

    /**
     * The focused title's picture, blurred, cross-fading in behind the page; a title with none (or
     * no title) clears the last one's. Asked for only once the remote stays on it ([BACK_WAIT_MS]):
     * titles passed meanwhile download nothing.
     */
    internal fun backdrop(p: Pick?) {
        val path = if (p == null || Fx.lite) "" else p.backdrop
        if (path == backFor) return
        backFor = path
        handler.removeCallbacks(backSoon)
        if (p == null || path.isBlank()) {
            clearBack()
            return
        }
        if (isDestroyed || isFinishing) return
        backSoon = Runnable {
            if (isDestroyed || isFinishing || backFor != path) return@Runnable
            pictures.execute {
                // Waited behind another picture and the remote moved on meanwhile: not downloaded.
                if (backFor != path) return@execute
                val b: Bitmap? = try {
                    backPicture("https://image.tmdb.org/t/p/w780$path", ui.u(780)) { backFor == path }
                        ?.let { raw -> Fx.blurred(raw, 8, 2) ?: raw }
                } catch (e: Exception) { null }
                runOnUiThread {
                    if (isFinishing || backFor != path) return@runOnUiThread
                    // Nor the last title's when this one's does not come.
                    if (b == null) return@runOnUiThread clearBack()
                    turn.to(android.graphics.drawable.BitmapDrawable(resources, b))
                }
            }
        }
        handler.postDelayed(backSoon, BACK_WAIT_MS)
    }

    /** The last title's picture goes, the same soft 700 ms as a change; the dark page stays. */
    private fun clearBack() = turn.to(null)

    // ---------- Keyboard ----------

    private fun showKeyboard() {
        box.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(box, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(box.windowToken, 0)
    }

    private val marks = Regex("\\p{M}+")
    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(tr), java.text.Normalizer.Form.NFD)
        .replace(marks, "").replace('ı', 'i').trim()
}
