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
    private lateinit var recentLabel: android.widget.TextView
    private lateinit var recentRow: LinearLayout
    private lateinit var recentScroll: GlideRow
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
    /** Colours read from the posters already on screen (light mode, titles with no backdrop), by key. */
    private val posterTones = HashMap<String, Int>()
    /** Under the titles: the chosen one's name in its own light, IMDb and a line of facts (HomeLook). */
    private lateinit var peek: LinearLayout
    private lateinit var peekLogo: ImageView
    private lateinit var peekTitle: TextView
    private lateinit var peekMeta: LinearLayout
    private var peekFor = ""
    /** The colour of the picture behind the page (for [backFor]); 0 until it is read. */
    private var backTone = 0
    /** Pressing OK on the keyboard: the remote goes down to the first result once they are in. */
    private var jumpWhenReady = false

    private val searchSoon = Runnable { search(box.text.toString()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val m = ui.match
        val w = ui.wrap

        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        for (i in 0..1) {
            val b = ImageView(this)
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            frame.addView(b, ui.fl(m, m))
            backs[i] = b
        }
        turn = Dissolve(backs[0]!!, backs[1]!!, most = 0.75f)
        val shade = View(this)
        shade.background = ui.gradient(
            GradientDrawable.Orientation.TOP_BOTTOM,
            Color.argb(200, 6, 7, 9), Color.argb(150, 6, 7, 9), Color.argb(235, 0, 0, 0)
        )
        frame.addView(shade, ui.fl(m, m))

        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        page.setPadding(ui.u(110), ui.u(70), 0, 0)
        frame.addView(page, ui.fl(m, m))

        // The search box: a magnifier, the words, a white edge while the remote is on it.
        val field = ui.hbox()
        field.gravity = Gravity.CENTER_VERTICAL
        // A glass capsule, as Keşfet's tabs.
        val idle = ui.glass(Color.argb(34, 255, 255, 255), 48, 2, 0.9f)
        val on = ui.round(Color.argb(52, 255, 255, 255), 48, 2, Color.WHITE)
        field.background = idle
        field.setPadding(ui.u(34), 0, ui.u(34), 0)
        val glass = ImageView(this)
        glass.setImageResource(R.drawable.ic_search)
        glass.setColorFilter(C.TEXT2, PorterDuff.Mode.SRC_IN)
        field.addView(glass, ui.ll(ui.u(36), ui.u(36), right = 20))
        box = EditText(this)
        box.background = null
        box.isSingleLine = true
        box.hint = "Film, dizi ya da oyuncu"
        box.setTextColor(C.TEXT)
        box.setHintTextColor(C.TEXT3)
        box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(34))
        box.typeface = ui.font(500)
        box.setPadding(0, 0, 0, 0)
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // The keyboard keeps the page in view (no full-screen typing box), so results show as they come.
        box.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        field.addView(box, ui.ll(0, w, weight = 1f))
        box.setOnFocusChangeListener { _, f -> field.background = if (f) on else idle }
        page.addView(field, ui.ll(ui.u(1160), ui.u(96)))

        val statusLine = ui.hbox()
        statusLine.clipChildren = false
        statusLine.clipToPadding = false
        status = ui.text("", 21, C.TEXT3, 500)
        statusLine.addView(status, ui.ll(w, w, left = 2, right = 24))
        retry = ui.pill("Tekrar dene", 52, 20, primary = true)
        retry.visibility = View.GONE
        retry.setOnClickListener {
            lastQuery = null
            jumpWhenReady = true
            search(box.text.toString())
        }
        statusLine.addView(retry)
        page.addView(statusLine, ui.ll(w, w, top = 18))

        // What was searched before: typing with the remote is slow, so one press brings it back.
        recentLabel = ui.label("SON ARAMALARIN", C.TEXT3)
        recentLabel.visibility = View.GONE
        page.addView(recentLabel, ui.ll(w, w, top = 30))
        recentRow = ui.hbox()
        recentRow.clipChildren = false
        recentRow.clipToPadding = false
        recentRow.setPadding(ui.u(4), ui.u(16), ui.u(110), ui.u(8))
        recentScroll = scroller(recentRow)
        recentScroll.visibility = View.GONE
        page.addView(recentScroll, ui.ll(m, w))

        titlesLabel = ui.label("BUGÜN POPÜLER", C.TEXT3)
        page.addView(titlesLabel, ui.ll(w, w, top = 34, bottom = 6))
        titlesRow = row()
        titlesScroll = scroller(titlesRow)
        page.addView(titlesScroll, ui.ll(m, ui.u(370)))
        peek = ui.vbox()
        peekTitle = ui.text("", 50, C.TEXT, 800)
        peekTitle.letterSpacing = -0.02f
        peekTitle.maxLines = 1
        peekTitle.ellipsize = TextUtils.TruncateAt.END
        // Its logo or its name, on the same line: the rows under it stay where they are.
        val name = FrameLayout(this)
        name.clipChildren = false
        peekLogo = ImageView(this)
        peekLogo.visibility = View.GONE
        name.addView(peekTitle, ui.fl(ui.u(1500), w, Gravity.CENTER_VERTICAL))
        name.addView(peekLogo, ui.fl(w, w, Gravity.CENTER_VERTICAL or Gravity.START))
        peek.clipChildren = false
        peek.addView(name, ui.ll(m, ui.u(LogoName.Place.SLIM.tall)))
        peekMeta = ui.hbox()
        peekMeta.gravity = Gravity.CENTER_VERTICAL
        peek.addView(peekMeta, ui.ll(w, w, top = 10))
        peek.visibility = View.GONE
        page.addView(peek, ui.ll(m, w, top = 2, bottom = 30))

        genreLabel = ui.label("TÜRLER", C.TEXT3)
        page.addView(genreLabel, ui.ll(w, w, top = 4, bottom = 6))
        val genreRow = row()
        Prefs.GENRES.sortedBy { g -> prefs().likedGenres().indexOf(g).let { if (it < 0) 99 else it } }
            .take(12).forEach { genreRow.addView(genreTile(it)) }
        genreScroll = scroller(genreRow)
        page.addView(genreScroll, ui.ll(m, w))

        peopleLabel = ui.label("KİŞİLER", C.TEXT3)
        peopleLabel.visibility = View.GONE
        page.addView(peopleLabel, ui.ll(w, w, top = 4, bottom = 6))
        peopleRow = row()
        peopleScroll = scroller(peopleRow)
        peopleScroll.visibility = View.GONE
        page.addView(peopleScroll, ui.ll(m, ui.u(270)))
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
            box.showSoftInputOnFocus = false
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
            box.requestFocus()
            handler.postDelayed({ if (hasWindowFocus()) showKeyboard() else keyboardWaits = true }, 250)
        }
    }

    /**
     * The keyboard comes with the page. Asked for before the page has the remote (it opened slowly), Android does not open
     * it, and the page stood there without one (31 Aralık, one opening in two on Android's own emulator): asked then.
     */
    private var keyboardWaits = false

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (!has || !keyboardWaits) return
        keyboardWaits = false
        handler.postDelayed({ if (box.hasFocus()) showKeyboard() }, 50)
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
        titlesLabel.text = "BUGÜN POPÜLER"
        status.text = if (box.text.length == 1 && box.text[0].isDigit()) KEYS_HINT else ""
        showRecent(true)
        showGenres(true)
        // Under the films there is room already; without them it follows what is above.
        (genreLabel.layoutParams as LinearLayout.LayoutParams).topMargin = ui.u(if (list.isEmpty()) 34 else 4)
        titlesLabel.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        titlesScroll.visibility = titlesLabel.visibility
        // The first letter typed: they are there already, not built (and risen in) again.
        val keys = list.map { it.key }
        if (keys == popularNow && titlesRow.childCount == keys.size) return
        popularNow = keys
        fill(titlesRow, list.map { titleCard(it) })
        titlesScroll.scrollTo(0, 0)
        showPeek(list.firstOrNull())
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
        titlesLabel.text = if (total == 0) "BUNLARA GÖZ AT" else "FİLMLER VE DİZİLER"
        titlesLabel.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        titlesScroll.visibility = titlesLabel.visibility
        fill(titlesRow, shown.map { titleCard(it, keep = total > 0) })
        titlesScroll.scrollTo(0, 0)
        showPeek(shown.firstOrNull())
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
        titlesLabel.text = if (titled) "FİLMLER VE DİZİLER" else if (wish.decide && wish.want.isEmpty()) "LEXIA SENİN İÇİN SEÇTİ" else "SANA GÖRE"
        titlesLabel.visibility = View.VISIBLE
        titlesScroll.visibility = View.VISIBLE
        fill(titlesRow, all.map { titleCard(it) })
        titlesScroll.scrollTo(0, 0)
        showPeek(all.firstOrNull())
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
        val fx = Fx.decorate(ui, tile, D.CARD)
        tile.setOnFocusChangeListener { _, f ->
            ui.lift(tile, f, 1.08f, 30)
            fx(f)
        }
        tile.setOnClickListener { ExploreActivity.openGenre(this, name) }
        tile.layoutParams = ui.ll(ui.u(250), ui.u(130), right = 24)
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

    /** The row of earlier searches, shown while the box is empty; the last one clears it. */
    private fun showRecent(on: Boolean) {
        val list = if (on) recent() else emptyList()
        recentRow.removeAllViews()
        val vis = if (list.isEmpty()) View.GONE else View.VISIBLE
        recentLabel.visibility = vis
        recentScroll.visibility = vis
        if (list.isEmpty()) return
        list.forEach { q ->
            val b = ui.iconPill(q, R.drawable.ic_history, 58, 21)
            b.setOnClickListener {
                box.setText(q)
                box.setSelection(q.length)
                handler.removeCallbacks(searchSoon)
                jumpWhenReady = true
                hideKeyboard()
                search(q)
            }
            recentRow.addView(b)
        }
        val clear = ui.pill("Temizle", 58, 21)
        clear.setOnClickListener {
            Prefs(this).searches = ""
            Prefs(this).searchOpens = ""
            Prefs(this).searchPeople = ""
            showRecent(false)
            box.requestFocus()
        }
        recentRow.addView(clear)
        recentScroll.scrollTo(0, 0)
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
        val r = ui.hbox()
        r.clipChildren = false
        r.clipToPadding = false
        r.setPadding(0, ui.u(24), ui.u(110), ui.u(24))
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
        val cw = 200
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
        Img.poster(this, ui, p, ui.u(cw), img) { ok ->
            // No picture behind the page to read the name's colour from (light mode, or a title with
            // only a poster): the poster just shown gives it, nothing more downloaded.
            if (!ok || !(Fx.lite || p.backdrop.isBlank())) return@poster
            val c = Img.bitmapOf(img)?.let { Fx.accent(it) } ?: 0
            posterTones[p.key] = c
            if (peekFor == p.key && c != 0) HomeLook.tintTitle(peekTitle, c)
        }
        // "4K UHD" top right and "TR Dublaj" bottom right, as in Keşfet (17 Aralık); watched, or where it was left.
        if (!WatchMarks.dress(ui, poster, p, playback, watchedKeys)) ui.risingBadge(poster, p)
        val fx = Fx.decorate(ui, poster, D.CARD)
        // The name and facts show under the row for the chosen one (showPeek), not under each poster.
        poster.contentDescription = p.title
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.08f, 30)
            fx(f)
            if (f) {
                showPeek(p)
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
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 28)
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
        // A white ring while the remote is on it.
        val ring = View(this)
        val r = GradientDrawable()
        r.shape = GradientDrawable.OVAL
        r.setColor(Color.TRANSPARENT)
        r.setStroke(maxOf(1, ui.u(4)), Color.WHITE)
        ring.background = r
        ring.alpha = 0f
        photo.addView(ring, ui.fl(ui.match, ui.match))
        val name = ui.text(f.person, 19, C.TEXT2, 500)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        name.gravity = Gravity.CENTER
        val sub = ui.text(if (f.directing) "Yönetmen" else "Oyuncu", 16, C.TEXT3, 500)
        sub.gravity = Gravity.CENTER
        photo.setOnFocusChangeListener { _, on ->
            ui.lift(photo, on, 1.1f, 30)
            ring.animate().alpha(if (on) 1f else 0f).setDuration(D.FAST).start()
            name.setTextColor(if (on) C.TEXT else C.TEXT2)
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

    /** The chosen title under the row: its name in its own light (once its picture is read), IMDb, facts. */
    private fun showPeek(p: Pick?) {
        if (p == null) {
            peek.visibility = View.GONE
            peekFor = ""
            return
        }
        peek.visibility = View.VISIBLE
        if (peekFor == p.key) return
        peekFor = p.key
        peekTitle.text = p.title
        HomeLook.tintTitle(peekTitle, 0)
        LogoName.of(this, ui, p, peekTitle, peekLogo, LogoName.Place.SLIM, after = LogoName.REST_MS, on = { !isFinishing && peekFor == p.key })
        peekMeta.removeAllViews()
        if (p.imdb > 0) peekMeta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 20))
        val score = TmdbDiscover.score["${p.kind}:${p.id}"]
        val facts = listOfNotNull(
            p.year.takeIf { it.isNotBlank() },
            if (p.isSeries) "Dizi" else "Film",
            p.genreWords(2).takeIf { it.isNotBlank() },
            score?.takeIf { it > 0 && p.imdb <= 0 }?.let { String.format(tr, "TMDB %.1f", it) }
        ).joinToString("  ·  ")
        peekMeta.addView(ui.text(facts, 22, C.TEXT2, 500))
        // Its colour comes with the picture behind the page (backdrop): nothing else is downloaded.
        if (p.backdrop.isNotBlank() && p.backdrop == backFor && backTone != 0) HomeLook.tintTitle(peekTitle, backTone)
        else if (Fx.lite || p.backdrop.isBlank()) posterTones[p.key]?.takeIf { it != 0 }?.let { HomeLook.tintTitle(peekTitle, it) }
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
        backTone = 0
        handler.removeCallbacks(backSoon)
        if (p == null || path.isBlank()) {
            clearBack()
            return
        }
        if (isDestroyed || isFinishing) return
        val key = p.key
        backSoon = Runnable {
            if (isDestroyed || isFinishing || backFor != path) return@Runnable
            pictures.execute {
                // Waited behind another picture and the remote moved on meanwhile: not downloaded.
                if (backFor != path) return@execute
                var tone = 0
                val b: Bitmap? = try {
                    backPicture("https://image.tmdb.org/t/p/w780$path", ui.u(780)) { backFor == path }
                        ?.let { raw -> tone = Fx.accent(raw); Fx.blurred(raw, 8, 2) ?: raw }
                } catch (e: Exception) { null }
                runOnUiThread {
                    if (isFinishing || backFor != path) return@runOnUiThread
                    backTone = tone
                    if (peekFor == key) HomeLook.tintTitle(peekTitle, tone)
                    // Nor the last title's under this one's name when it does not come.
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
