package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale

internal fun platformArrivals(picks: List<Pick>, from: String, through: String): List<Pick> =
    Follow.fresh(
        picks.filter { PlatformMonthActivity.validPlatform(it.provider) }.map { it to it.added },
        from,
        through
    ).map { it.first }

internal fun digitalReleasesThisMonth(picks: List<Pick>, from: String, through: String): List<Pick> =
    Follow.fresh(
        picks.filterNot { it.isSeries }.map { it to it.digital },
        from,
        through
    ).map { it.first }.reversed()

/**
 * The day [p] is new since, for "Yeni" (its latest one gone by); null when it is not new: it came out in the last 90
 * days, or came to a platform in them within a year of coming out, or with a new season. An old film that changed
 * platforms is not (kullanıcı, 31 Aralık: Kara Şövalye, 2008, stood first).
 */
internal fun newSince(p: Pick): String? {
    fun ago(day: String) = Episodes.daysUntil(day)?.let { -it }?.takeIf { it >= 0 }
    val out = listOf(p.release, p.digital).filter { ago(it) != null }.maxOrNull()
    val came = p.added.takeIf { ago(it) != null }
    val young = ago(p.release)?.let { it <= 365 } == true || p.newSeason
    return listOfNotNull(out, came.takeIf { young }).maxOrNull()?.takeIf { ago(it)!! <= 90 }
}

/** "Yeni"s three parts, by the day [p] is new since. */
internal fun newBand(p: Pick): String = when (newSince(p)?.let { Episodes.daysUntil(it) }?.let { -it } ?: 99) {
    in 0..6 -> "Bu hafta"
    in 7..30 -> "Bu ay"
    else -> "Daha önce"
}

/**
 * Keşfet: films and series in two tabs, as rows to scroll (where you left off, new, most watched,
 * best scored, Turkish, one row per genre; a row's end brings more from TMDB). "Süz" narrows them
 * to a grid by genre, years, score and order.
 */
class ExploreActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var grid: LinearLayout
    private lateinit var countText: TextView
    private lateinit var topMenu: TopMenu
    /** "Süz" in the menu: only where the list can be narrowed. */
    private lateinit var filterTool: View
    /** The page's name and its choices, over the list; none where the showcase stands. */
    private var header: View? = null
    /** A ready choice of Filmler's ("cinema", "new", "top") or a platform (or [SOON]) of Platformlar's; "" all. */
    private var quick = ""
    private val tr = Locale("tr", "TR")
    private var all: List<Pick> = emptyList()

    /** The tab: "movie" or "tv". */
    private var kind = "movie"
    /** "Yerli Diziler": the series on Turkey's channels, by day (kind stays "tv"). */
    private var channels = false
    /** "Platformlar": what came to Turkey's platforms and what is coming, all platforms together. */
    private var platformsTab = false
    /** On that tab, each card's line ("atv · Bu akşam · 48. bölüm") and channel, by [seenKey]. */
    private val tvLine = HashMap<String, String>()
    private val tvChannel = HashMap<String, String>()
    // "Süz": "" = all.
    private var genre = ""
    private var minScore = 0.0
    /** Years: "" any, "2020" the 2020s, "2010", "2000", "old" before 2000. */
    private var years = ""
    private var searchTerm = ""
    private var origin = ""
    private var country = ""
    /** An actor's or director's name from the list's own titles; "" any. */
    private var actor = ""
    private var director = ""
    /** Original language code ("ko"); "" any. */
    private var language = ""
    /** A platform's name ("Netflix"); "" anywhere. */
    private var where = ""
    /** "short" under 90 min, "mid" 90–150, "long" over 150; "" any. */
    private var length = ""
    /** "unwatched", "half" (left half way), "done"; "" all. */
    private var state = ""
    /** Only titles this TV has found in 4K (TrMarks; 17 Aralık). */
    private var only4k = false
    /** "Akıllı bul": a ready-made search and what TMDB found for it. */
    private var smart: Pair<String, List<Pick>>? = null
    /** Which lists each title came from (cinema, soon, platforms, local...). */
    private val sources = HashMap<String, MutableSet<String>>()
    private lateinit var stage: ExploreStage
    /** "Açılan afiş": the poster the remote rests on opens into its scene. */
    private var opener: OpenPoster? = null
    private lateinit var scroll: RowPage
    /** A genre's own page ("Korku"): its showcase and rows; "" for Keşfet's. */
    private var genrePage = ""
    /** The quick filters over the rows (Tür · Yıl · Puan…); rebuilt with the page. */
    private var chips: LinearLayout? = null
    private val playback by lazy { MediaPlaybackStore(this) }
    /** Posters come in four at a time, not all at once. */
    @Volatile private var gen = 0

    /** Titles already on the Filmler/Diziler page (keys), so a later row leaves them out; null elsewhere. */
    private var pageSeen: HashSet<String>? = null

    /** Pictures already on a mood or genre tile of this page, so no two tiles show the same film. */
    private val tilePictures = HashSet<String>()

    companion object {
        private const val EXTRA_WHERE = "where"
        private const val MOOD = "mood:"
        private const val PLAT = "plat:"
        private const val EXTRA_SERIES = "series"
        /** "Dil" choices: original language codes and their names. */
        private val LANGS = listOf(
            "tr" to "Türkçe", "en" to "İngilizce", "ko" to "Korece", "ja" to "Japonca", "es" to "İspanyolca",
            "fr" to "Fransızca", "de" to "Almanca", "it" to "İtalyanca", "hi" to "Hintçe", "zh" to "Çince"
        )

        /** pick.json read and turned into films, with the lists each came from; kept until the file changes. */
        @Volatile private var cache: Triple<Long, List<Pick>, Map<String, Set<String>>>? = null
        private val cacheLock = Any()

        /** The daily list's own rows of Turkish series, ready when it reaches the TV (31 Aralık): "Yerli Diziler". */
        internal val OWN = listOf("yerli_platform", "yerli_loved", "yerli_ended", "yerli_classic")

        internal fun parsed(ctx: android.content.Context): Pair<List<Pick>, Map<String, Set<String>>>? = synchronized(cacheLock) {
            val file = java.io.File(ctx.filesDir, "pick.json")
            val stamp = file.lastModified()
            cache?.takeIf { it.first == stamp && stamp != 0L }?.let { return it.second to it.third }
            val o = PickFile.json(ctx) ?: return null
            val out = ArrayList<Pick>()
            val from = HashMap<String, MutableSet<String>>()
            fun add(name: String) {
                val a = o.optJSONArray(name) ?: return
                for (i in 0 until a.length()) {
                    val p = try { Pick.from(a.getJSONObject(i)) } catch (e: Exception) { continue }
                    out.add(p)
                    from.getOrPut(p.key) { HashSet() }.add(name)
                }
            }
            for (n in listOf("picks", "platforms", "top10", "top10tv", "cinema", "soon", "local", "history", "digital") + OWN) add(n)
            val g = o.optJSONArray("genres")
            for (i in 0 until (g?.length() ?: 0)) {
                val f = g!!.optJSONObject(i)?.optJSONArray("films") ?: continue
                for (j in 0 until f.length()) try { out.add(Pick.from(f.getJSONObject(j))) } catch (e: Exception) { }
            }
            cache = Triple(stamp, out, from)
            out to from
        }

        /** Reads the list in the background ahead of time, so Keşfet opens without "Hazırlanıyor". */
        fun warm(ctx: android.content.Context) {
            val app = ctx.applicationContext
            // On the quiet lane, once at a time: coming home often does not read the list again and again.
            Perf.later("explore-list") { parsed(app) }
            Perf.fetch("rising") { TmdbDiscover.loadRising() }
        }

        /** A genre's two colours (dark, bright), for its tile here and in the search page. */
        fun genreColors(name: String): Pair<Int, Int> {
            val n = name.lowercase(java.util.Locale("tr", "TR"))
            fun c(x: String, y: String) = Color.parseColor(x) to Color.parseColor(y)
            return when {
                "korku" in n -> c("#3A0A0F", "#8E1B24")
                "gerilim" in n -> c("#1B1530", "#4B2E83")
                "komedi" in n -> c("#7A4A00", "#E0A21B")
                "aksiyon" in n -> c("#5A1405", "#D9480F")
                "macera" in n -> c("#0D3B2E", "#2F9E44")
                "bilim" in n -> c("#06243F", "#1C7ED6")
                "fantastik" in n || "fantazi" in n -> c("#2B0B46", "#9C36B5")
                "dram" in n -> c("#1F2A44", "#5C7CFA")
                "romantik" in n -> c("#4A0D2A", "#E64980")
                "animasyon" in n || "aile" in n || "çocuk" in n -> c("#003C4F", "#15AABF")
                "suç" in n -> c("#1A1A1A", "#5C5F66")
                "gizem" in n -> c("#14213D", "#3B5BDB")
                "belgesel" in n -> c("#2B2A1A", "#94812B")
                "tarih" in n || "savaş" in n -> c("#3B2A14", "#A0782C")
                "müzik" in n -> c("#3D0A3A", "#D6336C")
                else -> listOf(c("#1F2A44", "#5C7CFA"), c("#0D3B2E", "#2F9E44"), c("#3B2A14", "#A0782C"), c("#2B0B46", "#9C36B5"))[Math.floorMod(n.hashCode(), 4)]
            }
        }

        private const val EXTRA_GENRE = "genre"

        /** Keşfet opened on a genre's own page ("Korku"): from the search page's genre tiles. */
        fun openGenre(a: Activity, genre: String, series: Boolean = false) {
            a.startActivity(android.content.Intent(a, ExploreActivity::class.java).putExtra(EXTRA_GENRE, genre).putExtra(EXTRA_SERIES, series))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        internal const val EXTRA_TAB = "tab"

        /** One of the menu's sections ([TopMenu.SECTIONS]). */
        fun openTab(a: Activity, tab: String) {
            a.startActivity(android.content.Intent(a, ExploreActivity::class.java).putExtra(EXTRA_TAB, tab))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** Keşfet narrowed to one platform ("Netflix"): from the home screen's platform tiles. */
        fun openPlatform(a: Activity, name: String, series: Boolean) {
            a.startActivity(android.content.Intent(a, ExploreActivity::class.java).putExtra(EXTRA_WHERE, name).putExtra(EXTRA_SERIES, series))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private const val MAX = 35
        /** Narrowed ("Süz", a platform): posters in a row, and how many rows the screen shows at once. */
        private const val GRID_COLS = 6
        /** A poster: six stand side by side. */
        private const val CARD_W = 275
        /** A poster in the rows: larger, in the room the menu leaves (31 Aralık). */
        private const val ROW_W = 300
        /** The page's name and choices, down to the first posters. */
        private const val HEADER = 158
        /** A section's posters have come in ([TabFlow]). */
        private const val SETTLE_MS = 450L
        private const val SOON = "soon"
        private const val GRID_NOW = 2
        /** The longest "Süz" waits for the titles' countries and languages. */
        private const val LEARN_MS = 15_000L
        /** Rows the screen can show when a tab opens: built at once ([LaterCards] brings the others). */
        private const val FIRST_ROWS = 2
        /** Rows that come by themselves once the remote rests; past them only as it nears them. */
        private const val RESTING_ROWS = 3
        /** What must stand below the chosen row: two rows with their titles. */
        private const val ROWS_AHEAD = 4
        /** Cards that must stand past the chosen one in a row. */
        private const val CARDS_AHEAD = 5
        /** The tabs from left to right, as [currentTab] names them. */
        private val TABS = listOf("movie", "tv", "plat", "yerli")
        /** A wide (scene) card, in design units. */
        private const val WIDE_W = 423
        private const val WIDE_H = 238
        /** "Sahnelerden seç": a wider frame than the wide cards, the cinema's shape. */
        private const val SCENE_W = 520
        private const val SCENE_H = 236
        /** Room under the last row, for it to stand at the list's top as the others do ([RowPage]). */
        private const val ROOM = 620
    }

    override fun onDestroy() {
        super.onDestroy()
        opener?.release()
        if (::stage.isInitialized) stage.release()
    }

    override fun onPause() {
        super.onPause()
        // Leaving Keşfet: its trailer player goes now, before the home screen
        // starts its own (TV, 29 Kasım: a freeze on the way out).
        if (isFinishing) {
            opener?.release()
            if (::stage.isInitialized) stage.release()
        } else {
            opener?.shut()
            if (::stage.isInitialized) stage.pause()
        }
    }

    private var resumedOnce = false

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // A genre's own page: back goes to Keşfet's.
        if (genrePage.isNotEmpty()) {
            openGenre("")
            return
        }
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        intent.getStringExtra(EXTRA_GENRE)?.takeIf { it.isNotBlank() }?.let {
            genrePage = it
            if (intent.getBooleanExtra(EXTRA_SERIES, false)) kind = "tv"
        }
        intent.getStringExtra(EXTRA_WHERE)?.takeIf { it.isNotBlank() }?.let {
            where = it
            if (intent.getBooleanExtra(EXTRA_SERIES, false)) kind = "tv"
        }
        when (intent.getStringExtra(EXTRA_TAB)) {
            "tv" -> kind = "tv"
            "plat" -> platformsTab = true
            "yerli" -> channels = true
        }
        val m = ui.match
        val w = ui.wrap

        val frame = Layers(this, C.BG)
        frame.clipChildren = false
        // The page's own ground: a little cold light from above, as the home screen's rows have.
        frame.ground = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(Color.parseColor("#1D2029"), Color.parseColor("#12141A"), C.BG)
            setGradientCenter(0.6f, 0f)
            gradientRadius = ui.uf(1150)
        }
        // Behind the page, the showcase's picture.
        stage = ExploreStage(this, ui, frame)
        stage.onPlay = { p -> Cinemas.play(this, p) }
        stage.onTrailer = { p -> TrailerActivity.find(this, p, stage.trailerAt()) }
        stage.onDetails = { p -> Passage.open(this, p) }

        val page = ui.vbox()
        page.setPadding(0, ui.u(TopMenu.TOP + TopMenu.HIGH + 16 - TopMenu.LIFT), 0, 0)
        page.clipChildren = false
        page.clipToPadding = false
        countText = ui.text("", 20, C.TEXT2, 500)
        page.addView(stage.panel, ui.ll(m, ui.u(ExploreStage.BIG), left = TopMenu.SIDE, right = TopMenu.SIDE))

        grid = ui.vbox()
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.setPadding(0, 0, 0, ui.u(ROOM))
        // The chosen row stands whole under the page's top (TV photo, 25 Kasım: rows stopped half cut), as high as
        // the first one does.
        scroll = RowPage(this, ui.u(6))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        // A little room on top keeps the first row's lifted poster whole.
        scroll.clipToPadding = false
        scroll.setPadding(0, ui.u(24), 0, 0)
        scroll.addView(grid, FrameLayout.LayoutParams(m, w))
        Hall(page, grid)
        // Rows that scroll up are cut at the list's top edge, so they never draw over the showcase
        // and the top bar: the page lets its children draw outside (lifted posters), this box does not.
        // (What is cut is the box within it: the list, and a poster opened over it, OpenPoster.)
        val clip = FrameLayout(this)
        val rows = FrameLayout(this)
        rows.addView(scroll, ui.fl(m, m))
        clip.addView(rows, ui.fl(m, m))
        page.addView(clip, ui.ll(m, 0, weight = 1f))
        frame.addView(page, ui.fl(m, m))
        frame.addView(menu(), topMenu.place())
        topMenu.givesWay(page)
        opener = OpenPoster(this, ui, rows, prefs, stage.web)
        setContentView(frame)
        // Up at the menu or at the choices over the list: the showcase stands again, the list is at its beginning.
        frame.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now == null) return@addOnGlobalFocusChangeListener
            if (topMenu.holds(now) || header != null && now.parent != null && generateSequence(now.parent) { it.parent }.any { it === header }) {
                stage.enterShowcase()
                if (!topMenu.holds(now)) scroll.post { if (now.isFocused) scroll.glideTo(0) }
            }
        }
        // The page paints its own black: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        later = LaterCards(frame)
        later.busy = { opener?.moving == true }
        Sound.attach(this)

        // The list is read off the main thread, so the page opens at once.
        countText.text = "Hazırlanıyor…"
        Thread {
            val list = load()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                all = list
                buildFilters()
                show()
                begin()
            }
        }.start()
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()
    }

    private var seenChanges = MediaPlaybackStore.changes
    /** Titles marked "İzledim", for the posters. */
    private var watchedKeys: Set<String> = emptySet()
    /** Titles in Listem: their posters have its mark. */
    private var listedKeys: Set<String> = emptySet()

    override fun onResume() {
        super.onResume()
        if (resumedOnce && ::stage.isInitialized) stage.resume()
        resumedOnce = true
        val watched = prefs.watched
        val marked = watched != watchedKeys
        watchedKeys = watched
        listedKeys = prefs.watchlist.mapTo(HashSet()) { it.key }
        val played = MediaPlaybackStore.changes != seenChanges
        // The page stays as it is (the list of a filter, or only "İzledim" pressed): its posters alone say it.
        if (all.isNotEmpty() && ::grid.isInitialized && (if (played) filtering() else marked)) WatchMarks.dressAgain(ui, grid, playback, watched)
        // Back from the player: "Kaldığın yerden" and the bars show the new place.
        if (played && all.isNotEmpty()) {
            seenChanges = MediaPlaybackStore.changes
            val focus = currentFocus
            if (!filtering()) {
                // The same poster keeps the remote, not the page's top or a tab.
                val spot = FocusKeep.save(this)
                show()
                // The poster may not be built yet: the page is built on until it is.
                val back = spot != null && later.until { FocusKeep.restore(this, spot) }
                if (!back && focus != null) topMenu.current?.requestFocus()
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU && ::grid.isInitialized && !channels) {
            if (event.action == android.view.KeyEvent.ACTION_UP) openMoreMenu()
            return true
        }
        Fx.edgeNudge(this, event, ui)
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val dir = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                android.view.KeyEvent.KEYCODE_DPAD_UP -> -2
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 2
                else -> 0
            }
            if (dir != 0 && ::stage.isInitialized) stage.drift(dir)
            if (::stage.isInitialized) stage.wake()
            if (dir == -2 && ::stage.isInitialized) {
                val f = window.decorView.findFocus()
                // Only from the first row. A row over it may have slid away above the showcase, and was taken for the page's
                // top: "En çok izlenenler" was passed over on the way up (kullanıcı, 27 Aralık).
                if (f != null && inRows(f) && android.view.FocusFinder.getInstance().findNextFocus(grid, f, View.FOCUS_UP) == null &&
                    stage.takesUp(f.focusSearch(View.FOCUS_UP))) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun inRows(v: View) = ::grid.isInitialized && generateSequence(v.parent) { it.parent }.any { it === grid }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** Every titled film and series in the saved list, once; hidden and turned-down ones left out. */
    private fun load(): List<Pick> {
        // Read once and kept (the home screen warms it up): the page opens at once after that.
        val parsed = parsed(applicationContext) ?: return emptyList()
        Remote.loadSaved(this)
        val out = parsed.first
        for ((k, v) in parsed.second) sources.getOrPut(k) { HashSet() }.addAll(v)
        val down = prefs.disliked.keys
        // The same title can come in several lists; the one with a platform name wins.
        return out.filter { it.title.isNotEmpty() && it.poster.isNotEmpty() && !Remote.isHidden(it) && it.key !in down }
            .sortedBy { if (it.provider.isNotEmpty()) 0 else 1 }
            .distinctBy { it.key }
            // Tekrar ayıklama: the same IMDb title under two TMDB entries shows once (only when sure).
            .distinctBy { it.imdbId.ifBlank { it.key } }
            .sortedWith(compareByDescending<Pick> { it.added }.thenByDescending { it.release }.thenByDescending { yearOf(it) })
    }

    private fun platformsOf(p: Pick) = PlatformCatalog.validNames(
        listOfNotNull(p.provider.takeIf { it.isNotEmpty() }) + p.where
    )

    private fun from(p: Pick, list: String) = sources[p.key]?.contains(list) == true
    private fun isTurkish(p: Pick) = from(p, "local") || "TR" in p.countries

    /** Days from today to the film's date (its Turkish release, else its digital release); null when unknown. */
    private fun days(p: Pick): Int? = Episodes.daysUntil(p.release) ?: Episodes.daysUntil(p.digital)

    private fun yearOf(p: Pick): Int = p.year.take(4).toIntOrNull() ?: 0

    /** Keşfet's rows: the newest first, the better scored first within a year. */
    private fun newestFirst(list: List<Pick>): List<Pick> =
        list.sortedWith(compareByDescending<Pick> { yearOf(it) }.thenByDescending { it.imdb })

    private fun matchesYears(p: Pick): Boolean {
        val (from, to) = yearRange() ?: return true
        return yearOf(p) in from..to
    }

    /** This year (by the TV's clock). */
    private fun thisYear() = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr).get(java.util.Calendar.YEAR)

    /**
     * The years chosen, first to last; null for all. "now" this year, "last" last year, "3y" the
     * last three, "2020" a decade, "old" before 2000 (TV, 2 Aralık: "2020'ler" was too wide to find the new ones).
     */
    private fun yearRange(): Pair<Int, Int>? {
        val y = thisYear()
        return when (years) {
            "" -> null
            "now" -> y to y
            "last" -> y - 1 to y - 1
            "3y" -> y - 2 to y
            "old" -> 1 to 1999
            else -> years.toIntOrNull()?.let { it to it + 9 }
        }
    }

    /** Anything chosen under "Süz": the page is a grid then, not rows. */
    private fun filtering() = genre.isNotEmpty() || minScore > 0 || years.isNotEmpty() || sort.isNotEmpty() ||
        where.isNotEmpty() || length.isNotEmpty() || state.isNotEmpty() || smart != null ||
        actor.isNotEmpty() || director.isNotEmpty() || language.isNotEmpty() || only4k || quick.isNotEmpty() && !platformsTab

    private fun ofKind(p: Pick) = (kind == "tv") == p.isSeries

    private fun matchesSearch(p: Pick): Boolean {
        if (searchTerm.isBlank()) return true
        val q = searchTerm.trim().lowercase(tr)
        return p.title.lowercase(tr).contains(q) || p.originalTitle.lowercase(tr).contains(q) ||
            p.overview.lowercase(tr).contains(q) || p.genres.any { it.lowercase(tr).contains(q) } ||
            p.director.lowercase(tr).contains(q) || p.cast.any { it.name.lowercase(tr).contains(q) }
    }

    private fun matches(p: Pick): Boolean =
        ofKind(p) && matchesSearch(p) &&
            (genre.isEmpty() || genre.split(',').all { it in p.genres }) &&
            (minScore <= 0 || p.imdb >= minScore) && matchesYears(p) &&
            (origin.isEmpty() || (origin == "local") == isTurkish(p)) &&
            (country.isEmpty() || country in p.countries || TmdbDiscover.hasCountry(kind, p.id, country)) &&
            (where.isEmpty() || where in platformsOf(p)) &&
            (actor.isEmpty() || p.cast.any { it.name == actor }) &&
            (director.isEmpty() || p.director.split(",").any { it.trim() == director }) &&
            (language.isEmpty() || TmdbDiscover.language(kind, p.id) == language) &&
            matchesLength(p) &&
            matchesState(p) &&
            (!only4k || TrMarks.has4k(this, p)) && matchesReady(p)

    /** Filmler's ready choices: in cinemas, new in the last 90 days, this week's most watched. */
    private fun matchesReady(p: Pick): Boolean = when (quick) {
        "cinema" -> from(p, "cinema")
        "new" -> newSince(p) != null
        "top" -> from(p, if (kind == "tv") "top10tv" else "top10")
        else -> true
    }

    private fun matchesLength(p: Pick): Boolean = when (length) {
        "short" -> p.runtime in 1..90
        "mid" -> p.runtime in 91..150
        "long" -> p.runtime > 150
        else -> true
    }

    private fun matchesState(p: Pick): Boolean {
        if (state.isEmpty()) return true
        val mark = WatchMarks.of(playback, p)
        val done = p.key in prefs.watched || mark?.over == true
        return when (state) {
            "unwatched" -> !done && mark == null
            "half" -> mark != null && (mark.fraction != null || mark.episode != null) && !done
            "done" -> done
            else -> true
        }
    }

    /** The tabs, "Süz" (with what is chosen) and the marathon. */
    private fun languageName(code: String) = LANGS.firstOrNull { it.first == code }?.second ?: code

    private fun countryName(code: String) = when (code) {
        "TR" -> "Türkiye"; "US" -> "ABD"; "GB" -> "Birleşik Krallık"; "FR" -> "Fransa"; "DE" -> "Almanya"
        "IT" -> "İtalya"; "ES" -> "İspanya"; "JP" -> "Japonya"; "KR" -> "Güney Kore"; "IN" -> "Hindistan"
        "CA" -> "Kanada"; "AU" -> "Avustralya"; else -> code
    }

    private fun buildFilters() {
        topMenu.turn(currentTab())
        filterTool.visibility = if (platformsTab || channels) View.GONE else View.VISIBLE
    }

    /** The menu along the top: Keşfet's own sections turn in place, the others are pages of their own. */
    private fun menu(): View {
        topMenu = TopMenu(this, ui, currentTab()) { id ->
            when {
                id !in TABS -> TopMenu.leave(this, id)
                id != currentTab() || genrePage.isNotEmpty() || where.isNotEmpty() -> turnTo(id)
            }
        }
        topMenu.tool(R.drawable.ic_search, "Ara") { SearchAll.ask(this, all) }
        filterTool = topMenu.tool(R.drawable.ic_tune, "Süz") { openFilters() }
        filterTool.tag = "act:suz"
        // Rastgele, Listelerim, Duvar and Maraton are under ⋯ (and the Menu key).
        topMenu.tool(R.drawable.ic_more, "Daha fazla") { openMoreMenu() }
        val clock = RollingClock(this, ui, 27, 700, C.TEXT)
        clock.use24 = prefs.clock24
        topMenu.tools.addView(clock, ui.ll(ui.wrap, ui.wrap, left = 18))
        return topMenu.view
    }

    /** Into the section just chosen, as soon as it has something to stand on (Platformlar and Yerli Diziler read theirs first). */
    private fun goIn(tries: Int) {
        if (isFinishing || topMenu.current?.isFocused != true) return
        begin()
        if (topMenu.current?.isFocused == true && tries > 0) grid.postDelayed({ goIn(tries - 1) }, 100)
    }

    private fun turnTo(value: String) {
        val way = TABS.indexOf(value).compareTo(TABS.indexOf(currentTab()))
        channels = value == "yerli"
        platformsTab = value == "plat"
        kind = if (value == "tv" || value == "yerli") "tv" else "movie"
        genrePage = ""
        where = ""
        quick = ""
        buildFilters()
        TabFlow.turn(grid, way) { show() }
        // Chosen: the remote goes into the page, and the menu gives way.
        topMenu.current?.requestFocus()
        // (Once the posters have flowed in: the rows ahead of the remote are built then, not while everything moves.)
        grid.postDelayed({ goIn(20) }, if (Fx.lite) 0L else SETTLE_MS)
    }

    /** Diziler and Yerli Diziler begin with a showcase; the pages that are lists to choose from, with their name and choices. */
    private fun hasShowcase() = channels || kind == "tv" && !platformsTab && genrePage.isEmpty() && !filtering()

    private fun showcase(list: List<Pick>, label: String) {
        if (hasShowcase()) stage.feature(list, label)
    }

    /** Where the remote begins on a page: İzle of the showcase, else the first poster. */
    private fun begin() {
        if (hasShowcase() && stage.panel.isShown && stage.buttons.getChildAt(0)?.requestFocus() == true) return
        for (i in 0 until grid.childCount) {
            val v = grid.getChildAt(i)
            if (v !== header && v is ViewGroup && FocusKeep.first(v)) return
        }
        topMenu.current?.requestFocus()
    }

    /** The page's name with what it holds ([countText]), and under it [left] and [right]: what it can be narrowed to. */
    private fun addHeader(name: String, left: List<View>, right: List<View> = emptyList()) {
        val box = FrameLayout(this)
        box.clipChildren = false
        box.clipToPadding = false
        val line = ui.hbox()
        line.gravity = Gravity.BOTTOM
        line.addView(ui.heading(name), ui.ll(ui.wrap, ui.wrap))
        (countText.parent as? ViewGroup)?.removeView(countText)
        line.addView(countText, ui.ll(ui.wrap, ui.wrap, left = 14, bottom = 11))
        box.addView(line, ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START).apply { leftMargin = ui.u(TopMenu.SIDE) })
        fun row(views: List<View>): LinearLayout = ui.hbox().also { h ->
            h.clipChildren = false
            h.clipToPadding = false
            views.forEach { v -> h.addView(v, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10)) }
        }
        val top = ui.u(86)
        if (left.isNotEmpty()) box.addView(row(left), ui.fl(ui.wrap, ui.u(HomeLook.CHIP), Gravity.TOP or Gravity.START).apply { setMargins(ui.u(TopMenu.SIDE), top, 0, 0) })
        if (right.isNotEmpty()) box.addView(row(right), ui.fl(ui.wrap, ui.u(HomeLook.CHIP), Gravity.TOP or Gravity.END).apply { setMargins(0, top, ui.u(TopMenu.SIDE - 10), 0) })
        grid.addView(box, 0, ui.ll(ui.match, ui.u(HEADER)))
        header = box
    }

    /** Choosing [value] of the header's ready ones (again: all). */
    private fun ready(label: String, value: String): TextView {
        val b = HomeLook.chip(ui, label, quick == value)
        b.tag = "quick:$value"
        b.setOnClickListener {
            if (quick == value) return@setOnClickListener
            quick = value
            show()
            if (platformsTab) {
                topMenu.current?.requestFocus()
                wanted = "quick:$value"
            } else header?.findViewWithTag<View>("quick:$value")?.requestFocus()
        }
        return b
    }

    private fun listHeader() {
        val left = if (genrePage.isNotEmpty()) {
            val back = HomeLook.chip(ui, if (kind == "tv") "‹  Diziler" else "‹  Filmler", false)
            back.setOnClickListener { openGenre("") }
            listOf(back)
        } else buildList {
            add(ready("Tümü", ""))
            if (kind == "movie") add(ready("Sinemada", "cinema"))
            add(ready("Yeni", "new"))
            add(ready("Çok izlenen", "top"))
            add(HomeLook.chip(ui, "4K", only4k).also { b ->
                b.tag = "quick:4k"
                b.setOnClickListener {
                    only4k = !only4k
                    show()
                    header?.findViewWithTag<View>("quick:4k")?.requestFocus()
                }
            })
        }
        fun choice(name: String, value: String?, index: Int) = HomeLook.chip(ui, value ?: name, value != null, opens = true).also { b ->
            b.tag = "chip:$index"
            b.setOnClickListener { openFilter(index, reopen = false) }
        }
        val right = listOf(
            choice("Tür", genre.takeIf { it.isNotEmpty() }?.split(",")?.joinToString(" + ", transform = ::genreWord), 0),
            choice("Yıl", yearsName().takeIf { years.isNotEmpty() }, 3),
            choice("Puan", "${minScore.toInt()}+".takeIf { minScore > 0 }, 4),
            choice("Süre", lengthName().takeIf { length.isNotEmpty() }, 2),
            choice("Sırala", sortName().takeIf { sort.isNotEmpty() }, 6)
        )
        addHeader(when {
            genrePage.isNotEmpty() -> pageName()
            where.isNotEmpty() -> where
            kind == "tv" -> "Diziler"
            else -> "Filmler"
        }, left, right)
    }

    /**
     * What is chosen as a home row ([OwnRows]); null when nothing is, or when it holds something a list
     * kept fresh from TMDB cannot follow (a person, 4K, what was watched, a ready-made search).
     */
    private fun ownRow(): OwnRows.Row? {
        if (BuildConfig.TMDB_API_KEY.isBlank() || genrePage.isNotEmpty() || smart != null || searchTerm.isNotEmpty() || only4k || quick.isNotEmpty()) return null
        if (actor.isNotEmpty() || director.isNotEmpty() || origin == "foreign" || state == "half" || state == "done") return null
        val land = country.ifEmpty { if (origin == "local") "TR" else "" }
        val row = OwnRows.Row(kind, genre, years, minScore.toInt(), length, where, land, if (land.isEmpty()) "" else countryName(land),
            language, if (language.isEmpty()) "" else languageName(language), sort == "new")
        return row.takeIf { it != OwnRows.Row(kind, newest = it.newest) }
    }

    private fun addOwnRow(row: OwnRows.Row) {
        val rows = prefs.ownRows
        if (row in rows.values) {
            Glass.toast(this, "Bu satır zaten ana ekranda. Kaldırmak için orada bir afişine basılı tut.", long = true)
            return
        }
        val slot = OwnRows.SLOTS.firstOrNull { it !in rows }
        if (slot == null) {
            Glass.toast(this, "En fazla üç kendi satırın olabilir. Ana ekranda bir satırın afişine basılı tutup kaldırabilirsin.", long = true)
            return
        }
        prefs.ownRows = rows + (slot to row)
        if (slot in prefs.hiddenRows) prefs.toggleRow(slot)
        Sound.event(Sound.ADD)
        (chips?.findViewWithTag<View>("chip:home") as? TextView)?.text = "Ana ekranda"
        Glass.undo(this, "Ana ekrana eklendi, her gün yenilenir") {
            prefs.ownRows = prefs.ownRows - slot
            (chips?.findViewWithTag<View>("chip:home") as? TextView)?.text = "Ana ekrana ekle"
        }
    }

    /** How many of Süz's choices are set (the number on the Süz button). */
    private fun filterCount(): Int = listOf(
        genre.isNotEmpty(), years.isNotEmpty(), minScore > 0, sort.isNotEmpty(), where.isNotEmpty() && genrePage.isEmpty(),
        length.isNotEmpty(), state.isNotEmpty(), origin.isNotEmpty(), country.isNotEmpty(), actor.isNotEmpty(),
        director.isNotEmpty(), language.isNotEmpty(), only4k, smart != null
    ).count { it }

    /** "⋯" (and the Menu key): what used to stand as round buttons in the top bar. */
    private fun openMoreMenu() {
        if (isFinishing) return
        val acts = ArrayList<Pair<Pair<String, String>, () -> Unit>>()
        acts.add(("Rastgele" to if (kind == "tv") "Seçimlerine uyan bir dizi seçer" else "Seçimlerine uyan bir film seçer") to { randomPick() })
        // Kendi listeler: one opens here as a grid, like a ready-made search.
        acts.add(("Listelerim" to "Kendi yaptığın listeler") to {
            MyLists.browse(this) { name, items ->
                smart = name to items
                buildFilters()
                show()
                FocusKeep.first(grid)
            }
        })
        // Afiş duvarı: the same list as large posters, on its own page.
        acts.add(("Afiş duvarı" to "Aynı yapımlar, büyük afişlerle") to { PosterWallActivity.open(this, kind == "tv") })
        // Trailers of what is shown, one after another, in LeXia's own player.
        if (prefs.trailerInApp) {
            // One press, no list to choose: trailers in the owner's taste, one after another.
            acts.add(("Fragman akışı" to "Zevkine göre, arka arkaya") to { startFlow() })
            acts.add(("Fragman maratonu" to "Konusunu sen seç") to { chooseMarathon() })
        }
        Dialogs.list(this, "Keşfet", acts.map { it.first }, icon = R.drawable.ic_compass) { i -> acts.getOrNull(i)?.second?.invoke() }
    }

    /**
     * Over the rows: Tür · Yıl · Puan · Nerede · Sırala · Süre, each opening its choice at once
     * (what is chosen shows on it, lit), then "Tüm süzgeçler" and "Temizle".
     */
    private fun addChips() {
        // Only what is chosen, each opening its choice again, and "Temizle"; nothing chosen, no line
        // at all (21 Aralık: the empty Tür · Yıl · Puan · Sırala line made the top crowded; Süz is up top).
        if (filterCount() == 0 && searchTerm.isEmpty()) {
            chips = null
            return
        }
        val bar = ui.hbox()
        bar.clipChildren = false
        bar.clipToPadding = false
        bar.setPadding(ui.u(TopMenu.SIDE), ui.u(4), ui.u(TopMenu.SIDE), ui.u(4))
        fun chip(value: String?, index: Int) {
            if (value == null) return
            val b = HomeLook.chip(ui, value, true, opens = true)
            b.tag = "chip:$index"
            b.setOnClickListener { if (index == 13) chooseSmart() else openFilter(index, reopen = false) }
            val style = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                style?.onFocusChange(v, f)
                if (f) stage.enterShowcase()
            }
            bar.addView(b, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10))
        }
        // (Tür, Yıl, Puan, Süre and Sırala show their choice in the header, [listHeader].)
        if (genrePage.isEmpty()) chip(where.takeIf { it.isNotEmpty() }, 1)
        chip(stateName().takeIf { state.isNotEmpty() }, 5)
        chip(actor.takeIf { it.isNotEmpty() }, 9)
        chip(director.takeIf { it.isNotEmpty() }, 10)
        chip(language.takeIf { it.isNotEmpty() }?.let { languageName(it) }, 11)
        chip(when (origin) { "local" -> "Yerli"; "foreign" -> "Yabancı"; else -> null }, 7)
        chip(country.takeIf { it.isNotEmpty() }?.let { countryName(it) }, 8)
        chip("Yalnızca 4K".takeIf { only4k }, 12)
        chip(smart?.first, 13)
        ownRow()?.let { row ->
            val there = row in prefs.ownRows.values
            val add = HomeLook.chip(ui, if (there) "Ana ekranda" else "Ana ekrana ekle", false)
            add.tag = "chip:home"
            add.setOnClickListener { addOwnRow(row) }
            val own = add.onFocusChangeListener
            add.setOnFocusChangeListener { v, f ->
                own?.onFocusChange(v, f)
                if (f) stage.enterShowcase()
            }
            bar.addView(add, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10))
        }
        val clear = HomeLook.chip(ui, "Temizle", false)
        clear.tag = "chip:clear"
        clear.setOnClickListener {
            genre = ""; minScore = 0.0; years = ""; sort = ""; if (genrePage.isEmpty()) where = ""; length = ""; state = ""; smart = null; searchTerm = ""; origin = ""; country = ""
            actor = ""; director = ""; language = ""; only4k = false; quick = ""
            buildFilters()
            show()
            topMenu.current?.requestFocus()
        }
        val style = clear.onFocusChangeListener
        clear.setOnFocusChangeListener { v, f ->
            style?.onFocusChange(v, f)
            if (f) stage.enterShowcase()
        }
        bar.addView(clear, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10))
        val holder = GlideRow(this)
        holder.isHorizontalScrollBarEnabled = false
        holder.clipChildren = false
        holder.clipToPadding = false
        holder.addView(bar)
        grid.addView(holder, ui.ll(ui.match, ui.wrap, bottom = 22))
        chips = bar
    }

    private fun randomPick() {
        val candidates = (if (filtering()) all.filter { matches(it) } else all.filter { ofKind(it) }).filter { !Remote.isHidden(it) && it.key !in prefs.disliked.keys }
        if (candidates.isEmpty()) { Glass.toast(this, "Bu seçimlere uyan yapım yok, birini gevşet"); return }
        // Films: Sinema Gecesi picks one from this choice (Listem's other films stay out); series keep
        // the film page's "Başka öner".
        if (kind == "tv") Surprise.start(this, candidates, "Keşfet seçimlerine göre")
        else CinemaNightActivity.open(this, candidates, withListem = false)
    }

    private fun yearsName() = when (years) {
        "now" -> "${thisYear()}"
        "last" -> "${thisYear() - 1}"
        "3y" -> "Son 3 yıl"
        "2020" -> "2020'ler"
        "2010" -> "2010'lar"
        "2000" -> "2000'ler"
        "old" -> "2000'den önce"
        else -> "Tüm yıllar"
    }

    private fun sortName() = when (sort) {
        "new" -> "En yeni"
        "az" -> "A–Z"
        "score" -> "En yüksek puan"
        else -> "Önerilen"
    }

    private fun lengthName() = when (length) {
        "short" -> "90 dakikadan kısa"
        "mid" -> "90–150 dakika"
        "long" -> "2,5 saatten uzun"
        else -> "Süre fark etmez"
    }

    private fun stateName() = when (state) {
        "unwatched" -> "İzlemediklerim"
        "half" -> "Yarım kalanlar"
        "done" -> "İzlediklerim"
        else -> "Hepsi"
    }

    /** "Süz": genres (several at once), platform, length, years, score, watched or not, order. */
    private fun openFilters() {
        val genres = all.filter { ofKind(it) }.flatMap { it.genres }.distinct().sortedBy { it.lowercase(tr) }
        val platforms = all.filter { ofKind(it) }.flatMap { platformsOf(it) }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        val rows = listOf<Pair<String, String>>(
            "Tür" to genre.ifEmpty { "Tüm türler" }.split(",").joinToString(" + ", transform = ::genreWord),
            "Nerede" to where.ifEmpty { "Her yerde" },
            "Süre" to lengthName(),
            "Yıl" to yearsName(),
            "Puan" to if (minScore > 0) "${minScore.toInt()} ve üstü" else "Tüm puanlar",
            "Durum" to stateName(),
            "Sırala" to sortName(),
            "Yerli / yabancı" to when (origin) { "local" -> "Yalnızca yerli"; "foreign" -> "Yalnızca yabancı"; else -> "Tümü" },
            "Yapım ülkesi" to (country.takeIf { it.isNotEmpty() }?.let { countryName(it) } ?: "Tüm ülkeler"),
            "Oyuncu" to actor.ifEmpty { "Tüm oyuncular" },
            "Yönetmen" to director.ifEmpty { "Tüm yönetmenler" },
            "Dil" to (language.takeIf { it.isNotEmpty() }?.let { languageName(it) } ?: "Tüm diller"),
            "Kalite" to if (only4k) "Yalnızca 4K" else "Tümü",
            // What "Akıllı bul" was: ready-made searches, now inside Süz (one button less on the page).
            "Hazır seçimler" to (smart?.first ?: if (kind == "tv") "Az bilinenler, komediler, yerliler…" else "Kısa filmler, az bilinenler, komediler…")
        )
        Dialogs.list(this, "Süz", rows, subtitle = if (kind == "tv") "Diziler" else "Filmler", icon = R.drawable.ic_tune) { i ->
            if (i == rows.lastIndex) chooseSmart() else openFilter(i, reopen = true)
        }
    }

    /**
     * One filter's choice ([i]: 0 Tür, 1 Nerede, 2 Süre, 3 Yıl, 4 Puan, 5 Durum, 6 Sırala,
     * 7 Yerli/yabancı, 8 Yapım ülkesi, 9 Oyuncu, 10 Yönetmen, 11 Dil, 12 Kalite). [reopen]: back to the Süz list after (from there), else
     * the remote stays on the chip.
     */
    private fun openFilter(i: Int, reopen: Boolean) {
        val genres = all.filter { ofKind(it) }.flatMap { it.genres }.distinct().sortedBy { it.lowercase(tr) }
        val platforms = all.filter { ofKind(it) }.flatMap { platformsOf(it) }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        fun apply() {
            smart = null
            buildFilters()
            show()
            if (reopen) openFilters()
            else (chips?.findViewWithTag<View>("chip:$i") ?: header?.findViewWithTag<View>("chip:$i") ?: filterTool)?.requestFocus()
        }
        run {
            when (i) {
                0 -> {
                    // Several genres: each pick adds or removes one; "Tüm türler" clears.
                    val chosen = genre.split(',').filter { it.isNotEmpty() }
                    val labels = listOf("Tüm türler") + genres.map { (if (it in chosen) "✓  " else "") + genreWord(it) }
                    Dialogs.chooseOne(this, "Tür (birden çok seçilebilir)", labels, 0) {
                        genre = if (it == 0) "" else {
                            val g = genres[it - 1]
                            (if (g in chosen) chosen - g else chosen + g).joinToString(",")
                        }
                        apply()
                    }
                }
                1 -> Dialogs.chooseOne(this, "Nerede", listOf("Her yerde") + platforms, (platforms.indexOf(where) + 1).coerceAtLeast(0)) {
                    where = if (it == 0) "" else platforms[it - 1]; apply()
                }
                2 -> {
                    val v = listOf("", "short", "mid", "long")
                    Dialogs.chooseOne(this, "Süre", listOf("Süre fark etmez", "90 dakikadan kısa", "90–150 dakika", "2,5 saatten uzun"), v.indexOf(length).coerceAtLeast(0)) {
                        length = v[it]; apply()
                    }
                }
                3 -> {
                    val v = listOf("", "now", "last", "3y", "2020", "2010", "2000", "old")
                    val y = thisYear()
                    Dialogs.chooseOne(this, "Yıl", listOf("Tüm yıllar", "Bu yıl ($y)", "Geçen yıl (${y - 1})", "Son 3 yıl", "2020'ler", "2010'lar", "2000'ler", "2000'den önce"), v.indexOf(years).coerceAtLeast(0)) {
                        years = v[it]; apply()
                    }
                }
                4 -> {
                    val v = listOf(0.0, 6.0, 7.0, 8.0)
                    Dialogs.chooseOne(this, "Puan", listOf("Tüm puanlar", "6 ve üstü", "7 ve üstü", "8 ve üstü"), v.indexOf(minScore).coerceAtLeast(0)) {
                        minScore = v[it]; apply()
                    }
                }
                5 -> {
                    val v = listOf("", "unwatched", "half", "done")
                    Dialogs.chooseOne(this, "Durum", listOf("Hepsi", "İzlemediklerim", "Yarım kalanlar", "İzlediklerim"), v.indexOf(state).coerceAtLeast(0)) {
                        state = v[it]; apply()
                    }
                }
                7 -> Dialogs.chooseOne(this, "Yerli / yabancı", listOf("Tümü", "Yalnızca yerli", "Yalnızca yabancı"), listOf("", "local", "foreign").indexOf(origin).coerceAtLeast(0)) { origin = listOf("", "local", "foreign")[it]; apply() }
                8 -> {
                    val codes = listOf("", "TR", "US", "GB", "FR", "DE", "IT", "ES", "JP", "KR", "IN", "CA", "AU")
                    val names = listOf("Tüm ülkeler", "Türkiye", "ABD", "Birleşik Krallık", "Fransa", "Almanya", "İtalya", "İspanya", "Japonya", "Güney Kore", "Hindistan", "Kanada", "Avustralya")
                    Dialogs.chooseOne(this, "Yapım ülkesi", names, codes.indexOf(country).coerceAtLeast(0)) { selected ->
                        country = codes[selected]
                        if (country.isEmpty()) apply() else learn(all.filter { ofKind(it) && it.id > 0 && !TmdbDiscover.knowsCountries(kind, it.id) }, ::apply)
                    }
                }
                9, 10 -> {
                    // The names that come most often in this tab's titles, the chosen one first.
                    val names = all.filter { ofKind(it) }.flatMap { p ->
                        if (i == 9) p.cast.take(6).map { it.name } else p.director.split(",").map { it.trim() }
                    }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
                        .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase(tr) })
                        .take(40).map { it.key }
                    val now = if (i == 9) actor else director
                    val shown = (listOfNotNull(now.takeIf { it.isNotEmpty() }) + names).distinct()
                    Dialogs.chooseOne(this, if (i == 9) "Oyuncu" else "Yönetmen", listOf(if (i == 9) "Tüm oyuncular" else "Tüm yönetmenler") + shown,
                        (shown.indexOf(now) + 1).coerceAtLeast(0)) {
                        val v = if (it == 0) "" else shown[it - 1]
                        if (i == 9) actor = v else director = v
                        apply()
                    }
                }
                11 -> {
                    val codes = LANGS.map { it.first }
                    Dialogs.chooseOne(this, "Dil (özgün)", listOf("Tüm diller") + LANGS.map { it.second }, codes.indexOf(language) + 1) { selected ->
                        language = if (selected == 0) "" else codes[selected - 1]
                        // The language is on each title's TMDB page, read once (as for the country).
                        if (language.isEmpty()) apply() else learn(all.filter { ofKind(it) && it.id > 0 && TmdbDiscover.language(kind, it.id) == null }, ::apply)
                    }
                }
                12 -> Dialogs.chooseOne(this, "Kalite", listOf("Tümü", "Yalnızca 4K bulunanlar"), if (only4k) 1 else 0) {
                    only4k = it == 1; apply()
                }
                else -> {
                    val v = listOf("", "score", "new", "az")
                    Dialogs.chooseOne(this, "Sırala", listOf("Önerilen", "En yüksek puan", "En yeni", "Ada göre (A–Z)"), v.indexOf(sort).coerceAtLeast(0)) {
                        sort = v[it]; apply()
                    }
                }
            }
        }
    }

    /**
     * The country and language of [titles] from their TMDB pages, six at a time (one after another the page
     * stood still for up to a minute without a word), then [done]. Those that did not come in time are left out.
     */
    private fun learn(titles: List<Pick>, done: () -> Unit) {
        if (titles.isEmpty()) return done()
        Glass.toast(this, "${titles.size} yapıma bakıyorum…")
        val asked = kind
        val turn = ++learning
        Thread {
            val lanes = Workers.fixed(6)
            for (p in titles) lanes.execute { runCatching { TmdbDiscover.countries(asked, p.id) } }
            lanes.shutdown()
            try { lanes.awaitTermination(LEARN_MS, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
            lanes.shutdownNow()
            // Another choice, or another tab, meanwhile: that one has the page.
            runOnUiThread { if (!isFinishing && !isDestroyed && turn == learning && asked == kind) done() }
        }.start()
    }

    private var learning = 0

    /**
     * "Akıllı bul": ready-made searches over every film and series TMDB knows (not only today's
     * list): tonight's short ones, the best of a genre, little-known gems, ones like the last watched.
     */
    private fun chooseSmart() {
        if (BuildConfig.TMDB_API_KEY.isBlank()) {
            Glass.toast(this, "Bu sürümde TMDB anahtarı yok")
            return
        }
        val tv = kind == "tv"
        val noun = if (tv) "dizi" else "film"
        val last = WatchHistory(this).entries().firstOrNull { it.pick.isSeries == tv && it.pick.id > 0 }?.pick
        val good = mapOf("vote_average.gte" to "7", "vote_count.gte" to "300", "sort_by" to "vote_average.desc")
        val options = ArrayList<Triple<String, String, (Int) -> List<Pick>>>()
        if (!tv) options.add(Triple("Bu akşam: 2 saatten kısa", "Puanı 7 ve üstü, en çok sevilenler", { pg ->
            TmdbDiscover.discover("movie", pg, mapOf("with_runtime.lte" to "120", "with_runtime.gte" to "75", "vote_average.gte" to "7", "vote_count.gte" to "1000", "sort_by" to "popularity.desc"))
        }))
        if (last != null) options.add(Triple("${last.title} gibi", "Son izlediğine benzeyenler", { pg -> TmdbDiscover.similar(last, pg) }))
        options.add(Triple("Puanı 8 ve üstü bilim kurgu", "Türün en iyileri", { pg ->
            TmdbDiscover.discover(kind, pg, mapOf("vote_average.gte" to "8", "vote_count.gte" to "500", "sort_by" to "vote_average.desc"), genre = if (tv) "Bilim Kurgu & Fantazi" else "Bilim-Kurgu")
        }))
        options.add(Triple("Az bilinen ama çok iyi gerilimler", "Az oy almış, puanı yüksek", { pg ->
            TmdbDiscover.discover(kind, pg, mapOf("vote_average.gte" to "7.2", "vote_count.gte" to "150", "vote_count.lte" to "1500", "sort_by" to "vote_average.desc"), genre = if (tv) "Suç" else "Gerilim")
        }))
        options.add(Triple("Kafa yormayan komediler", "En sevilen komediler", { pg -> TmdbDiscover.discover(kind, pg, good + ("sort_by" to "popularity.desc"), genre = "Komedi") }))
        options.add(Triple("Duygusal ${noun}ler", "En sevilen dramlar", { pg -> TmdbDiscover.discover(kind, pg, good + ("sort_by" to "popularity.desc"), genre = "Dram") }))
        options.add(Triple("Ailece izlemelik", "Animasyon ve aile", { pg -> TmdbDiscover.discover(kind, pg, good + ("sort_by" to "popularity.desc"), genre = "Aile") }))
        options.add(Triple("Tüm zamanların en iyileri", "En az 5 bin oy almış, en yüksek puanlılar", { pg ->
            TmdbDiscover.discover(kind, pg, mapOf("vote_count.gte" to "5000", "sort_by" to "vote_average.desc"))
        }))
        options.add(Triple("Yerli yapımlar", "Türkiye'nin en sevilenleri", { pg ->
            TmdbDiscover.discover(kind, pg, mapOf("with_origin_country" to "TR", "vote_count.gte" to "30", "sort_by" to "popularity.desc"))
        }))
        Dialogs.list(this, "Hazır seçimler", options.map { it.first to it.second }, if (tv) "Diziler" else "Filmler", R.drawable.ic_dice) { i ->
            val (title, _, fetch) = options[i]
            Glass.toast(this, "$title aranıyor…")
            Thread {
                val list = (1..2).flatMap { pg -> try { fetch(pg) } catch (e: Exception) { emptyList() } }
                    .filter { !Remote.isHidden(it) && it.key !in prefs.disliked.keys }.distinctBy { it.key }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (list.isEmpty()) {
                        Glass.toast(this, "Sonuç bulunamadı")
                        return@runOnUiThread
                    }
                    smart = title to list
                    buildFilters()
                    show()
                    FocusKeep.first(grid)
                }
            }.start()
        }
    }

    private var flowOpening = false

    /** "Fragman akışı": taste and order are worked out off the main thread, then it opens. */
    private fun startFlow() {
        if (flowOpening) return
        flowOpening = true
        val pool = all
        val want = kind
        Thread({
            val taste = Taste.cached(this)
            val down = prefs.dislikedGenres() + taste.disliked
            val skip = prefs.watched + prefs.disliked.keys
            // The tab's own kind first (Diziler: series), the rest after it.
            val (mine, others) = pool.filter { p -> p.key !in skip && p.genres.none { it in down } }.partition { it.isSeries == (want == "tv") }
            val ordered = SaverMemory.order(prefs, TrailerFlow.order(mine, { taste.fit(it) }) + TrailerFlow.order(others, { taste.fit(it) }))
            val flow = TrailerFlow(ordered, skip, taste.liked)
            val first = flow.next(6)
            runOnUiThread {
                flowOpening = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (first.isEmpty()) Glass.toast(this, "Şu an fragmanı olan yapım yok")
                else TrailerActivity.flow(this, flow, first)
            }
        }, "lexia-flow-open").start()
    }

    /**
     * Ready-made marathons: what the filters show, this week in cinemas, coming soon, a horror night,
     * laughs, new on each platform, Turkish films, the best scored. Only those with two trailers or more.
     */
    private fun chooseMarathon() {
        fun withTrailer(l: List<Pick>) = l.filter { it.trailer.isNotEmpty() }.take(20)
        val themes = ArrayList<Pair<String, List<Pick>>>()
        val here = if (filtering()) "Bu seçimdeki yapımlar" else if (kind == "tv") "Diziler" else "Filmler"
        themes.add(here to withTrailer(all.filter { matches(it) }))
        themes.add("Bu hafta sinemada" to withTrailer(all.filter { from(it, "cinema") }))
        themes.add("Yakında vizyonda" to withTrailer(all.filter { from(it, "soon") }.sortedBy { days(it) ?: 999 }))
        themes.add("Korku gecesi" to withTrailer(all.filter { "Korku" in it.genres }))
        themes.add("Gülme garantili" to withTrailer(all.filter { "Komedi" in it.genres }))
        themes.add("Aksiyon dolu" to withTrailer(all.filter { "Aksiyon" in it.genres }))
        val plats = all.flatMap { platformsOf(it) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3)
        for ((name, _) in plats) themes.add("${TrailerActivity.locative(name)} yeni" to withTrailer(all.filter { name in platformsOf(it) }))
        themes.add("Yerli yapımlar" to withTrailer(all.filter { from(it, "local") }))
        themes.add("En yüksek puanlılar" to withTrailer(all.filter { it.imdb >= 8.0 }))
        val ok = themes.filter { it.second.size >= 2 }
        if (ok.isEmpty()) {
            Glass.toast(this, "Şu an fragmanı olan yapım yok")
            return
        }
        Dialogs.list(this, "Fragman maratonu", ok.map { it.first to "${it.second.size} fragman" },
            subtitle = "Fragmanlar arka arkaya; ▼ ile sıradakine geç.", icon = R.drawable.ic_film) { i ->
            TrailerActivity.marathon(this, ok[i].second)
        }
    }

    /** Order under "Süz": "" recommended (best scored first), "score", "new" newest out, "az" by name. */
    private var sort = ""
    /** What the filters found, in [sort] order, and how much of it is on the page. */
    private var found: List<Pick> = emptyList()
    private var shown = 0
    private var row: LinearLayout? = null
    private var more: View? = null

    /** A title's score for the order: IMDb's from LeXia's list, else TMDB's (titles asked of TMDB). */
    private fun scoreOf(p: Pick): Double = if (p.imdb > 0) p.imdb
        else if (p.tmdb > 0) p.tmdb
        else TmdbDiscover.score["${p.kind}:${p.id}"] ?: 0.0

    private fun ordered(list: List<Pick>): List<Pick> = when (sort) {
        // Years chosen and no order: the newest year first (the better scored first within it).
        "" -> if (quick == "new") list.sortedWith(compareByDescending<Pick> { newSince(it).orEmpty() }.thenByDescending { it.imdb })
            else if (years.isNotEmpty()) list.sortedWith(compareByDescending<Pick> { yearOf(it) }.thenByDescending { scoreOf(it) })
            else list.sortedByDescending { it.imdb }
        "new" -> list.sortedWith(compareBy<Pick> { val d = days(it); if (d == null || d > 0) Int.MAX_VALUE else -d }
            .thenByDescending { yearOf(it) }.thenByDescending { it.imdb })
        "az" -> java.text.Collator.getInstance(tr).let { c -> list.sortedWith { x, y -> c.compare(x.title, y.title) } }
        else -> list.sortedByDescending { scoreOf(it) }
    }

    private fun show() {
        opener?.shut()
        gen++
        later.clear()
        rowsWait = false
        pageSeen = null
        shown = 0
        row = null
        more = null
        grid.removeAllViews()
        header = null
        if (!hasShowcase()) stage.feature(emptyList(), "")
        if (!channels) {
            tvLine.clear()
            tvChannel.clear()
        }
        if (channels) {
            showChannels()
            return
        }
        if (platformsTab) {
            showPlatforms()
            return
        }
        if (!hasShowcase()) listHeader()
        addChips()
        if (!filtering()) {
            showRows()
            return
        }
        cardsFrom = grid.childCount
        local = smart?.second ?: all.filter { matches(it) && inGenrePage(it) }
        found = if (smart != null) local else ordered(local)
        // "Yeni" stands by day: each card says its own.
        if (quick == "new") for (p in found) tvLine[seenKey(p)] = newLine(p)
        tmdbPage = 0
        tmdbBusy = false
        tmdbDone = smart != null || !askTmdb()
        if (!tmdbDone) fetchTmdb(gen)
        if (found.isEmpty()) {
            if (!tmdbDone) {
                countText.text = "Aranıyor…"
                return
            }
            countText.text = "Bu seçimde yapım yok"
            val hint = ui.text("Süz'deki seçimlerden birini gevşet.", 24, C.TEXT2, 400)
            grid.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 40, left = TopMenu.SIDE))
            return
        }
        addMore()
    }

    // ---------- Rows ----------

    /**
     * The page Keşfet narrows to: a genre ("Dram"), a mood ("mood:kafa") or a platform
     * ("plat:Netflix"); empty is Keşfet itself.
     */
    private fun inGenrePage(p: Pick): Boolean = when {
        genrePage.isEmpty() -> true
        genrePage.startsWith(MOOD) -> moods.firstOrNull { it.id == genrePage.removePrefix(MOOD) }?.fits?.invoke(p) ?: true
        genrePage.startsWith(PLAT) -> genrePage.removePrefix(PLAT) in platformsOf(p)
        else -> genrePage in p.genres
    }

    /** The page's name as it is shown: the genre, the mood's title or the platform's name. */
    private fun pageName(): String = when {
        genrePage.startsWith(MOOD) -> moods.firstOrNull { it.id == genrePage.removePrefix(MOOD) }?.title.orEmpty()
        genrePage.startsWith(PLAT) -> genrePage.removePrefix(PLAT)
        else -> genreWord(genrePage)
    }

    /** A mood: what fits it, by genre (and length or age band), and its two colours. */
    private class Mood(val id: String, val title: String, val colors: Pair<Int, Int>, val fits: (Pick) -> Boolean)

    private fun has(p: Pick, vararg words: String) = p.genres.any { g -> val l = g.lowercase(tr); words.any { it in l } }

    private val moods: List<Mood> by lazy {
        fun c(a: String, b: String) = Color.parseColor(a) to Color.parseColor(b)
        listOf(
            Mood("kafa", "Kafa dağıtmalık", c("#7A4A00", "#F2B01E")) { p ->
                has(p, "komedi", "animasyon", "aile", "macera", "çocuk") && !has(p, "korku", "gerilim", "suç", "savaş")
            },
            Mood("gerilim", "Gerilim dolu bir gece", c("#1B1530", "#6741D9")) { p -> has(p, "gerilim", "korku", "gizem", "suç") },
            Mood("duygu", "Duygusal", c("#4A0D2A", "#E64980")) { p -> has(p, "dram", "romantik") && !has(p, "korku", "aksiyon") },
            Mood("aile", "Aileyle izlenir", c("#003C4F", "#15AABF")) { p ->
                !has(p, "korku", "gerilim", "suç", "savaş") && (has(p, "aile", "animasyon", "çocuk") || p.cert == "Genel" || p.cert == "7+")
            },
            Mood("dusun", "Düşündürenler", c("#06243F", "#339AF0")) { p ->
                p.imdb >= 7.5 && has(p, "bilim", "gizem", "belgesel", "tarih", "dram")
            },
            Mood("kisa", "Kısa ve keyifli", c("#0D3B2E", "#40C057")) { p ->
                p.runtime in 1..100 && p.imdb >= 6.5 && !p.isSeries
            }
        )
    }

    /** A genre's own page ([g]), or Keşfet's again (""): its showcase and rows. */
    private fun openGenre(g: String) {
        genrePage = g
        buildFilters()
        show()
        scroll.scrollTo(0, 0)
        begin()
    }

    /** What the showcase turns through: new and much-liked ones with a picture, the best first. */
    private fun showcaseOf(today: List<Pick>, mine: List<Pick>): List<Pick> {
        val fresh = today.filter { val d = days(it); d != null && d in -60..0 && it.imdb >= 6.5 }.sortedByDescending { it.imdb }
        val top = mine.filter { from(it, if (kind == "tv") "top10tv" else "top10") && !it.notOutYet() }
        val best = today.filter { it.imdb >= 7.5 }.sortedByDescending { it.imdb }
        return (fresh.take(3) + top.take(3) + best).filter { it.backdrop.isNotEmpty() }.distinctBy { it.key }.take(6)
    }

    // ---------- Rows built as they come near ----------

    /** Rows and cards of Keşfet the screen does not show yet. */
    private lateinit var later: LaterCards
    /** True while a page of rows is laid out: rows past the first ones wait in [later]. */
    private var lazyRows = false
    /** Rows on the page now that can be seen (not one waiting for TMDB). */
    private var rowsNow = 0
    private var rowWaits = false

    /** Queues a row while the page is laid out lazily; true when it was queued (not built now). */
    private fun defer(build: () -> Unit): Boolean {
        if (!lazyRows || (rowsNow < FIRST_ROWS && !rowWaits)) return false
        rowWaits = true
        val g = gen
        later.rows(grid, ROWS_AHEAD, RESTING_ROWS) {
            if (g == gen) build()
        }
        return true
    }

    /** Lays out a page of rows: the first ones now, the others as [LaterCards] says. */
    private fun lazily(rows: () -> Unit) {
        rowsNow = 0
        rowWaits = false
        lazyRows = true
        try {
            rows()
        } finally {
            lazyRows = false
        }
    }

    private fun showRows() {
        pageSeen = HashSet()
        tilePictures.clear()
        lazily { showRowsNow() }
    }

    /** A row's cards into [line]: what the screen's width shows at once, the others a little later. */
    private fun fill(line: ViewGroup, width: Int, cards: List<() -> View>) {
        rowsNow++
        val shows = 1920 / width + 2
        later.row(line, shows, CARDS_AHEAD, cards.map { make -> { line.addView(make()) } })
    }

    /** [list] with what suits the owner and this time of day in front ([Tonight.order]); as it is while nothing is known. */
    private fun suited(list: List<Pick>): List<Pick> = Tonight.suits()?.let { Tonight.order(list, it) } ?: list

    private fun showRowsNow() {
        val mine = all.filter { ofKind(it) && inGenrePage(it) }
        val noun = if (kind == "tv") "dizi" else "film"
        val sub = genrePage.isNotEmpty()
        // TMDB's own pages ("Daha fazla") only know genres; a mood's or a platform's page keeps to the list.
        val tmdb = !genrePage.contains(':')
        val g = if (tmdb) genrePage else ""
        val name = pageName()
        countText.text = if (sub) "$name  ·  ${mine.size} $noun" else "${mine.size} $noun"
        val today = mine.filter { (days(it) ?: 1) <= 0 || days(it) == null }
        showcase(showcaseOf(today, mine), "ÖNE ÇIKAN DİZİLER")
        // "Kaldığın yerden" lives on the home screen and in Kütüphanem; Keşfet is for finding new things (13 Aralık).
        // Order (13 Aralık, owner's choice): the week's most watched first, then what is new and
        // coming on streaming in one row; platform arrivals live in the Platformlar tab.
        val top = if (!sub) mine.filter { from(it, if (kind == "tv") "top10tv" else "top10") && !it.notOutYet() }
        else today.sortedByDescending { it.imdb }
        addRow(
            when {
                !sub -> "Bu haftanın en çok izlenenleri"
                g.isNotEmpty() -> "En sevilen ${genreWord(g).lowercase(tr)} ${noun}leri"
                else -> "En sevilenler"
            },
            top.take(10), style = Style.RANK
        )
        val recentlyReleased = mine.filter {
            val date = maxOf(it.release, it.digital)
            !from(it, "history") && (Episodes.daysUntil(date) ?: 999) in -90..0
        }.sortedByDescending { maxOf(it.release, it.digital) }
        val upcoming = mine.filter {
            (kind == "tv" || from(it, "soon")) && (days(it) ?: 0) > 0
        }.sortedBy { days(it) ?: Int.MAX_VALUE }
        if (sub) {
            addRow(if (kind == "tv") "Yeni başlayan diziler" else "Yeni çıkan filmler", recentlyReleased,
                more = if (tmdb) { pg: Int -> TmdbDiscover.page(kind, pg, genre = g, newest = true) } else null)
            addRow(if (kind == "tv") "Yakında başlayacak diziler" else "Gelecek vizyon", upcoming, style = Style.WIDE)
            addRow("Puanı 8 ve üstü", today.filter { it.imdb >= 8.0 }.sortedByDescending { it.imdb },
                more = if (tmdb) { pg: Int -> TmdbDiscover.page(kind, pg, genre = g, minScore = 8.0) } else null)
            val related = mine.flatMap { it.similar }.filter { it.isSeries == (kind == "tv") && inGenrePage(it) }.distinctBy { seenKey(it) }
                .filter { !Remote.isHidden(it) && it.key !in prefs.disliked.keys }
            addRow("Benzer yapımlar", suited(newestFirst(related)))
            if (g.isNotEmpty()) addRow("Daha fazla ${genreWord(g).lowercase(tr)}", emptyList()) { TmdbDiscover.page(kind, it, genre = g, newest = true) }
            return
        }
        // Keşfet's own page, seven rows in three card shapes (21 Aralık, owner: "düzen"): Top 10,
        // new, the scenes, moods and genres, coming, the best, the owner's genre. Rows that said the
        // same thing in other words were joined.
        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }
        val through = dateFormat.format(java.util.Date())
        val weekAgo = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr).apply {
            add(java.util.Calendar.DAY_OF_YEAR, -6)
        }.let { dateFormat.format(it.time) }
        val monthEnd = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr).apply {
            set(java.util.Calendar.DAY_OF_MONTH, getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
        }.let { dateFormat.format(it.time) }
        if (kind == "movie") {
            // New: out on streaming in the last week (latest first), this week's platform arrivals,
            // then what came out in the last 90 days; TMDB's week after.
            val listed = digitalReleasesThisMonth(mine, weekAgo, monthEnd).distinctBy { seenKey(it) }
            val (out, coming) = listed.partition { it.digital <= through }
            // TMDB knows few Turkish digital dates (3 films on 14 Aralık): this week's arrivals on the
            // platforms that came out in the last year are "new" too.
            val yearAgo = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr).apply {
                add(java.util.Calendar.YEAR, -1)
            }.let { dateFormat.format(it.time) }
            // A platform's own film has no arrival day: the day it came out is that day.
            val arrivedOn = { p: Pick -> p.added.ifEmpty { p.release.take(10) } }
            val arrived = mine.filter {
                from(it, "platforms") && arrivedOn(it) in weekAgo..through && it.release.take(10) >= yearAgo
            }.sortedByDescending { arrivedOn(it) }
            val fresh = (out.sortedByDescending { it.digital } + arrived).distinctBy { seenKey(it) }
            addRow("Yeni çıkanlar", fresh + recentlyReleased, style = Style.DIGITAL,
                more = { pg: Int -> TmdbDiscover.digitalWeek(kind, pg) })
            addSceneRow(today)
            addTiles(mine, today)
            // Coming: on streaming this month and in cinemas, soonest first.
            val soon = (coming + upcoming).distinctBy { seenKey(it) }.sortedBy { days(it) ?: Int.MAX_VALUE }
            addRow("Yakında", soon, style = Style.WIDE, more = { pg: Int -> TmdbDiscover.upcoming(kind, pg) })
        } else {
            addRow("Bu hafta platformlarda yeni bölüm", emptyList(),
                style = Style.DIGITAL, more = { pg: Int -> TmdbDiscover.digitalWeek(kind, pg) })
            addRow("Yeni başlayan diziler", recentlyReleased,
                more = { pg: Int -> TmdbDiscover.page(kind, pg, newest = true) })
            addSceneRow(today)
            addTiles(mine, today)
            // To start now and see to the end: the one-season ones first; none that was cancelled half way.
            val ended = today.filter { it.whole }
            addRow("Baştan sona izle: biten diziler",
                suited(newestFirst(ended.filter { it.seasons == 1 })) + newestFirst(ended.filter { it.seasons > 1 }))
            addRow("Yakında başlayacak diziler", upcoming, style = Style.WIDE,
                more = { page -> TmdbDiscover.platformWindow("tv", page, through, monthEnd) })
            addTrueStories(today)
            return
        }
        addRow("Puanı 8 ve üstü", suited(today.filter { it.imdb >= 8.0 }.sortedByDescending { it.imdb }),
            more = { pg: Int -> TmdbDiscover.page(kind, pg, minScore = 8.0) })
        addTrueStories(today)
        // One genre row, the owner's own (13 Aralık: the genres liked most; the list's most common
        // one while the taste is still unknown). All genres stay on the tiles.
        val counts = mine.flatMap { it.genres }.groupingBy { it }.eachCount()
        val taste = try { Taste.cached(this) } catch (_: Exception) { null }
        val disliked = taste?.disliked ?: emptySet()
        val genres = ((taste?.liked ?: emptyList()).filter { (counts[it] ?: 0) > 0 } +
            counts.entries.sortedByDescending { it.value }.map { it.key }.filter { it !in disliked })
            .distinct().take(1)
        for (name in genres) {
            addRow(genreWord(name), suited(newestFirst(today.filter { name in it.genres }))) { TmdbDiscover.page(kind, it, genre = name, newest = true) }
        }
    }

    /** Told from real events: the day's own first, the best rated before, then TMDB's (23 Aralık). */
    private fun addTrueStories(today: List<Pick>) {
        val k = kind
        addRow("Gerçek hikâyeler", suited(today.filter { it.based?.contains("true") == true }.sortedByDescending { it.imdb }),
            style = Style.WIDE, more = { pg: Int -> TmdbDiscover.trueStories(k, pg) })
    }

    private enum class Style { POSTER, WIDE, ARRIVAL, DIGITAL, RANK, SOON }

    private fun currentTab() = if (channels) "yerli" else if (platformsTab) "plat" else kind

    // ---------- Platformlar ----------

    /** The "Platformlar" tab: pick.json's platform lists (read off the main thread), the user's platforms first. */
    private fun showPlatforms() {
        val g = gen
        countText.text = "Platformlar hazırlanıyor…"
        val app = applicationContext
        Thread {
            val byPlatform = PlatformMonthActivity.fresh(app)
            val coming = PlatformMonthActivity.soon(app)
            val offline = byPlatform.isEmpty() && coming.isEmpty() && !PlayFailure.online(app)
            runOnUiThread {
                if (isFinishing || g != gen || !platformsTab) return@runOnUiThread
                drawPlatforms(byPlatform, coming, offline)
            }
        }.start()
    }

    private fun drawPlatforms(byPlatform: List<Pair<String, List<Pick>>>, coming: List<Pick>, offline: Boolean = false) {
        val mine = prefs.platforms
        // Chosen in Ayarlar › Platformlar: only those (all of them when none is chosen or none has news).
        val news = byPlatform.filter { it.first in mine }
        val chosen = news.ifEmpty { byPlatform }
        val soon = coming.filter { mine.isEmpty() || it.provider in mine }.ifEmpty { coming }
        val hidden = { p: Pick -> Remote.isHidden(p) || p.key in prefs.disliked.keys }
        val all = PlatformMonthActivity.together(chosen, if (news.isEmpty()) emptySet() else mine).filterNot(hidden)
        if (all.isEmpty() && soon.isEmpty()) {
            countText.text = ""
            if (offline) {
                val e = ui.offlineState({ show() })
                grid.addView(e, ui.ll(ui.match, ui.wrap, top = 40))
                (e.tag as? View)?.requestFocus()
                return
            }
            grid.addView(ui.emptyState(R.drawable.ic_tv, "Platform listesi henüz gelmedi",
                "Liste her gün yenilenir; biraz sonra yeniden bak."), ui.ll(ui.match, ui.wrap, top = 40))
            return
        }
        platformHeader(chosen.map { it.first }, soon.isNotEmpty())
        countText.text = "Son 30 günde ${all.size} yapım"
        if (quick.isNotEmpty()) {
            // One platform's (or what is coming), all of it as posters.
            val list = if (quick == SOON) soon.filterNot(hidden) else byPlatform.firstOrNull { it.first == quick }?.second.orEmpty().filterNot(hidden)
            countText.text = if (quick == SOON) "Önümüzdeki günlerde" else "Son 30 günde gelenler"
            for (p in list) tvLine[seenKey(p)] = if (quick == SOON) PlatformMonthActivity.line(p) else platformArrivalLine(p)
            cardsFrom = grid.childCount
            found = list.distinctBy { seenKey(it) }
            local = found
            tmdbDone = true
            tmdbBusy = false
            val note = countText.text
            if (found.isNotEmpty()) addMore()
            countText.text = note
            return
        }
        lazily { platformRows(chosen, soon.filterNot(hidden), all, hidden) }
    }

    /** Platformlar's name and its platforms, each with its real logo. */
    private fun platformHeader(names: List<String>, coming: Boolean) {
        val held = grid.findFocus() != null
        val left = ArrayList<View>()
        left.add(ready("Tümü", ""))
        for (n in names.take(9)) left.add(platformChip(n))
        addHeader("Platformlarda yeni", left, if (coming) listOf(ready("Yakında", SOON)) else emptyList())
        if ((held || wanted.isNotEmpty()) && (currentFocus == null || topMenu.holds(currentFocus) || held)) header?.findViewWithTag<View>("quick:$quick")?.requestFocus()
        wanted = ""
    }

    private fun platformChip(name: String): View {
        val b = HomeLook.platformChip(ui, this, name, quick == name).first
        b.tag = "quick:$name"
        b.setOnClickListener {
            if (quick == name) return@setOnClickListener
            quick = name
            show()
            // The page is laid out again a moment later: the remote waits on its section.
            topMenu.current?.requestFocus()
            wanted = "quick:$name"
        }
        return b
    }

    /** The chip that takes the remote once the platforms are read again. */
    private var wanted = ""

    private fun platformRows(chosen: List<Pair<String, List<Pick>>>, soon: List<Pick>, all: List<Pick>, hidden: (Pick) -> Boolean) {
        val week = all.filter { (Episodes.daysUntil(it.added) ?: 1) in -6..0 }
        addRow("Bu hafta platformlara gelenler", week, style = Style.ARRIVAL)
        // Turkish films and series sank under the dated arrivals, past the rows' first 20 (TV, 13 Aralık).
        addRow("Platformlarda yerli yapımlar", all.filter { isTurkish(it) }, style = Style.ARRIVAL)
        addRow("Yakında platformlarda", soon, style = Style.SOON)
        addRow("Yeni gelen filmler", all.filter { !it.isSeries }, style = Style.ARRIVAL)
        addRow("Yeni diziler ve yeni sezonlar", all.filter { it.isSeries }, style = Style.ARRIVAL)
        for ((name, list) in chosen) {
            addRow("${TrailerActivity.locative(name)} yeni", list.filterNot(hidden), style = Style.ARRIVAL)
        }
    }

    // ---------- Yerli TV ----------

    /**
     * The "Yerli Diziler" tab: what is kept shows at once; TMDB is asked again when it is old. Without
     * anything kept, the page waits for TMDB and, if it cannot be reached, offers "Tekrar dene".
     */
    private fun showChannels() {
        val g = gen
        // In memory: at once. On disk only: read off the main thread (a tab change is a key press).
        val inMemory = YerliTv.shows
        if (inMemory.isNotEmpty()) drawChannels(inMemory)
        else if (BuildConfig.TMDB_API_KEY.isBlank()) {
            // No day by day here: the list's own series.
            drawChannels(emptyList())
            return
        } else {
            countText.text = "Yayın akışı hazırlanıyor…"
            grid.addView(ui.emptyState(R.drawable.ic_tv, "Yayın akışı hazırlanıyor", "Kanallardaki diziler ve bölüm günleri birkaç saniye içinde gelecek.", size = 0), ui.ll(ui.match, ui.wrap, top = 40))
        }
        if (YerliTv.fresh()) return
        val app = applicationContext
        Thread {
            val kept = if (inMemory.isNotEmpty()) inMemory else YerliTv.cached(app)
            if (inMemory.isEmpty() && kept.isNotEmpty()) runOnUiThread {
                if (isFinishing || g != gen || !channels) return@runOnUiThread
                grid.removeAllViews()
                drawChannels(kept)
            }
            if (YerliTv.fresh()) return@Thread
            val fresh = try { YerliTv.refresh(app) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || g != gen || !channels) return@runOnUiThread
                // Something is already on the page: the new dates are used the next time (the remote keeps its place).
                if (kept.isNotEmpty()) return@runOnUiThread
                grid.removeAllViews()
                if (fresh == null && all.none { it.isSeries && isTurkish(it) }) {
                    stage.feature(emptyList(), "")
                    countText.text = ""
                    val e = ui.offlineState({ show() })
                    grid.addView(e, ui.ll(ui.match, ui.wrap, top = 40))
                    (e.tag as? View)?.requestFocus()
                } else drawChannels(fresh.orEmpty())
            }
        }.start()
    }

    private fun drawChannels(list: List<YerliTv.Show>) {
        tvLine.clear()
        tvChannel.clear()
        val hidden = prefs.disliked.keys
        val shows = list.filter { !Remote.isHidden(it.pick) && it.pick.key !in hidden }
        // Between two seasons no channel may have one: the other rows still stand.
        countText.text = if (shows.isEmpty()) "" else "Bu hafta kanallarda ${shows.size} dizi"
        fun ep(n: Episodes.Next?) = n?.takeIf { it.episode > 0 }?.let { if (it.season > 1) "${it.season}. sezon ${it.episode}. bölüm" else "${it.episode}. bölüm" }
        fun line(s: YerliTv.Show, n: Episodes.Next?): String {
            val bits = arrayListOf(s.channel)
            YerliTv.dayText(n?.date).takeIf { it.isNotEmpty() }?.let { bits.add(it) }
            ep(n)?.let { bits.add(it) }
            when (n?.kind) {
                "finale" -> bits.add("Final")
                "premiere" -> bits.add(if ((n.season) > 1) "Yeni sezon" else "İlk bölüm")
            }
            return bits.joinToString("  ·  ")
        }
        fun mark(s: YerliTv.Show, n: Episodes.Next?): Pick {
            tvLine[seenKey(s.pick)] = line(s, n)
            tvChannel[seenKey(s.pick)] = s.channel
            return s.pick
        }
        fun daysOf(n: Episodes.Next?) = n?.let { Episodes.daysUntil(it.date) }
        val upcoming = { s: YerliTv.Show -> s.next?.takeIf { (daysOf(it) ?: -1) >= 0 } }
        val aired = { s: YerliTv.Show -> s.last?.takeIf { (daysOf(it) ?: 1) <= 0 } }
        val tonight = shows.filter { daysOf(upcoming(it)) == 0 || daysOf(aired(it)) == 0 }
        showcase(tonight.ifEmpty { shows }.take(6).map { it.pick }, if (tonight.isNotEmpty()) "BU AKŞAM KANALLARDA" else "YERLİ DİZİLER")

        val listed = prefs.watchlist.filter { it.isSeries }.map { it.id }.toSet()
        val mine = shows.filter { it.pick.id in listed }
        // Followed ones: the coming episode, or the one that aired, nearest first.
        addRow("Takip ettiklerin", mine.sortedBy { daysOf(upcoming(it)) ?: (7 - (daysOf(aired(it)) ?: -7)) }
            .map { mark(it, upcoming(it) ?: aired(it)) }, style = Style.WIDE)
        addRow("Bu akşam kanallarda", tonight.map { mark(it, if (daysOf(upcoming(it)) == 0) upcoming(it) else aired(it)) }, style = Style.WIDE)
        // Not only what is on a channel now (31 Aralık, kullanıcı: "orda sadece tvde dönen diziler oluyor").
        val ours = all.filter { it.isSeries && isTurkish(it) }
        addRow("Platformlardaki yerli diziler", newestFirst(ours.filter { from(it, "yerli_platform") || platformsOf(it).isNotEmpty() }),
            more = { TmdbDiscover.yerli(TmdbDiscover.Yerli.PLATFORM, it) })
        addRow("En sevilen yerli diziler", ours.filter { from(it, "yerli_loved") || it.imdb >= 7.5 }.sortedByDescending { it.imdb },
            more = { TmdbDiscover.yerli(TmdbDiscover.Yerli.LOVED, it) })
        addRow("Bu hafta kanallarda yayınlananlar", shows.filter { (daysOf(aired(it)) ?: 1) in -7..-1 }
            .sortedByDescending { daysOf(aired(it)) ?: -99 }.map { mark(it, aired(it)) }, style = Style.WIDE)
        addRow("Yeni başlayanlar", shows.filter { s -> Episodes.daysUntil(s.firstAir)?.let { it in -45..14 } == true }
            .sortedBy { it.firstAir }.reversed().map { mark(it, upcoming(it) ?: aired(it)) })
        addRow("Final yapacaklar", shows.filter { upcoming(it)?.kind == "finale" }.sortedBy { daysOf(upcoming(it)) }
            .map { mark(it, upcoming(it)) })
        addRow("Baştan sona izle: biten yerli diziler", newestFirst(ours.filter { from(it, "yerli_ended") || it.whole }),
            more = { TmdbDiscover.yerli(TmdbDiscover.Yerli.ENDED, it) })
        addRow("Unutulmayan yerli diziler", ours.filter { from(it, "yerli_classic") || yearOf(it) in 1..2012 }.sortedByDescending { it.imdb },
            more = { TmdbDiscover.yerli(TmdbDiscover.Yerli.CLASSIC, it) })
        // The week ahead, day by day: a weekly series airs on the weekday of its next (or last) episode.
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr)
        for (offset in 1..6) {
            cal.timeInMillis = System.currentTimeMillis()
            cal.add(java.util.Calendar.DAY_OF_YEAR, offset)
            val wd = cal.get(java.util.Calendar.DAY_OF_WEEK)
            val day = shows.filter { s -> s.weekday == wd && (upcoming(s) != null || (daysOf(aired(s)) ?: -99) >= -7) && !s.pick.ended }
            val title = (if (offset == 1) "Yarın  ·  " else "") + YerliTv.weekdayName(wd)
            addRow(title, day.map { s ->
                val n = upcoming(s)?.takeIf { daysOf(it) == offset }
                tvLine[seenKey(s.pick)] = listOfNotNull(s.channel, ep(n)).joinToString("  ·  ")
                tvChannel[seenKey(s.pick)] = s.channel
                s.pick
            })
        }
        addChannelApps(shows.map { it.channel }.distinct())
    }

    /** The channels' own apps on this TV (atv, Kanal D, tabii...): they put each episode up after it airs. */
    private fun addChannelApps(names: List<String>) {
        val g = gen
        val app = applicationContext
        Thread {
            val found = names.mapNotNull { n -> YerliTv.app(app, n)?.let { n to it } }.distinctBy { it.second.pkg }
            runOnUiThread {
                if (found.isEmpty() || isFinishing || g != gen || !channels) return@runOnUiThread
                addRowTitle("Kanalların uygulamaları")
                val line = ui.posterRow()
                line.clipChildren = false
                line.clipToPadding = false
                line.setPadding(ui.u(TopMenu.SIDE), ui.u(10), ui.u(TopMenu.SIDE), ui.u(10))
                // As the platforms: dark glass, the channel app's own TV banner (or icon) in the middle.
                for ((name, entry) in found) {
                    val col = ui.vbox()
                    col.clipChildren = false
                    val box = FrameLayout(this)
                    box.isFocusable = true
                    box.isClickable = true
                    box.contentDescription = entry.label.ifBlank { name }
                    box.background = ui.round(Color.rgb(14, 16, 22), D.CARD, 1, Color.argb(40, 255, 255, 255))
                    box.clipToOutline = true
                    val c = YerliTv.color(name)
                    val light = View(this)
                    light.background = GradientDrawable().apply {
                        gradientType = GradientDrawable.RADIAL_GRADIENT
                        setGradientCenter(0.5f, 1.15f)
                        gradientRadius = ui.uf(170)
                        colors = intArrayOf(Color.argb(110, Color.red(c), Color.green(c), Color.blue(c)), Color.TRANSPARENT)
                    }
                    box.addView(light, ui.fl(ui.match, ui.match))
                    val art = ImageView(this)
                    art.scaleType = ImageView.ScaleType.FIT_CENTER
                    val banner = Apps.banner(this, entry)
                    art.setImageDrawable(banner ?: Apps.icon(this, entry))
                    val artLp = if (banner != null) ui.fl(ui.u(220), ui.u(110), Gravity.CENTER) else ui.fl(ui.u(84), ui.u(84), Gravity.CENTER)
                    box.addView(art, artLp)
                    val ring = View(this)
                    ring.background = ui.round(Color.TRANSPARENT, D.CARD, 4, Color.WHITE)
                    ring.alpha = 0f
                    box.addView(ring, ui.fl(ui.match, ui.match))
                    HomeLook.glow(box, c)
                    box.setTag(R.id.lexia_colour, c)
                    val label = ui.text(entry.label.ifBlank { name }, 18, C.TEXT2, 600)
                    label.maxLines = 1
                    label.ellipsize = TextUtils.TruncateAt.END
                    box.setOnFocusChangeListener { _, f ->
                        ui.lift(box, f, 1.07f, 30)
                        ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
                        label.setTextColor(if (f) C.TEXT else C.TEXT2)
                    }
                    box.setOnClickListener {
                        try { startActivity(Apps.launchIntent(entry)) } catch (e: Exception) { Glass.toast(this, "Uygulama açılamadı") }
                    }
                    col.addView(box, ui.ll(ui.u(260), ui.u(146)))
                    col.addView(label, ui.ll(ui.u(260), ui.wrap, top = 12))
                    col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 24)
                    line.addView(col)
                }
                val hs = GlideRow(this)
                hs.isHorizontalScrollBarEnabled = false
                hs.clipChildren = false
                hs.clipToPadding = false
                Fx.softEdges(hs, ui)
                hs.addView(line)
                grid.addView(hs, ui.ll(ui.match, ui.wrap, bottom = 34))
                val hint = ui.text("Kanallar bölümleri yayından sonra kendi uygulamalarına koyar.", 18, C.TEXT3, 400)
                grid.addView(hint, ui.ll(ui.wrap, ui.wrap, left = TopMenu.SIDE, bottom = 40))
            }
        }.start()
    }

    /** The channel's name in its colour, on a card of the "Yerli Diziler" tab. */
    private fun channelBadge(box: FrameLayout, p: Pick) {
        val name = tvChannel[seenKey(p)] ?: return
        val t = ui.text(name, 15, Color.WHITE, 800)
        t.setPadding(ui.u(10), ui.u(3), ui.u(10), ui.u(3))
        t.includeFontPadding = false
        t.background = ui.round(YerliTv.color(name), D.BADGE)
        t.elevation = ui.uf(4)
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        lp.setMargins(ui.u(10), ui.u(10), 0, 0)
        box.addView(t, lp)
    }

    /** Small spaced capitals over a row, as on the film page: the titles never compete with the posters. */
    private fun addRowTitle(title: String): View {
        val label = ui.heading(title, 38)
        grid.addView(label, ui.ll(ui.wrap, ui.wrap, top = 14, bottom = 8, left = TopMenu.SIDE))
        return label
    }

    /**
     * A row of posters (20 at first). [more], when given, brings the next TMDB page at the row's end:
     * titles already on the page are left out.
     */
    /** Each card's ◀/▶ goes to its neighbour in [line]; the last card's ▶ stays on it. */
    private fun chainRow(line: android.view.ViewGroup) {
        val boxes = (0 until line.childCount).mapNotNull { i ->
            val c = line.getChildAt(i)
            ((c.tag as? View) ?: c).takeIf { it.isFocusable }
        }
        for (b in boxes) if (b.id == View.NO_ID) b.id = View.generateViewId()
        boxes.forEachIndexed { i, b ->
            b.nextFocusRightId = (boxes.getOrNull(i + 1) ?: b).id
            b.nextFocusLeftId = boxes.getOrNull(i - 1)?.id ?: View.NO_ID
        }
    }

    private fun addRow(title: String, items: List<Pick>, style: Style = Style.POSTER, more: ((Int) -> List<Pick>)? = null) {
        if (defer { addRow(title, items, style, more) }) return
        val online = more != null && BuildConfig.TMDB_API_KEY.isNotBlank()
        // A title shows once on the page, in the highest row that has it (13 Aralık).
        val unique = items.distinctBy { seenKey(it) }.filter { pageSeen?.contains(seenKey(it)) != true }
        if (unique.isEmpty() && !online) return
        val label = addRowTitle(title)
        var rank = 0
        fun make(p: Pick): View = when (style) {
            Style.WIDE -> wideCard(p)
            Style.ARRIVAL -> card(p, platformArrivalLine(p))
            Style.DIGITAL -> card(p, digitalReleaseLine(p))
            Style.SOON -> card(p, PlatformMonthActivity.line(p))
            Style.RANK -> card(p, rank = ++rank)
            Style.POSTER -> card(p)
        }
        val line = ui.posterRow()
        line.clipChildren = false
        line.clipToPadding = false
        line.setPadding(ui.u(TopMenu.SIDE), ui.u(10), ui.u(TopMenu.SIDE), ui.u(10))
        // ◀/▶ stay in the row: the next card, and at the row's end the last one keeps the remote.
        // Left to Android, ▶ in the Top 10 row (the number before each poster) fell to the row below.
        line.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) = chainRow(line)
            override fun onChildViewRemoved(parent: View?, child: View?) = chainRow(line)
        })
        val scroll = GlideRow(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.clipChildren = false
        scroll.clipToPadding = false
        Fx.softEdges(scroll, ui)
        scroll.addView(line)
        grid.addView(scroll, ui.ll(ui.match, ui.wrap, bottom = 34))
        val seen = HashSet<String>()
        val start = unique.take(20)
        start.forEach { p -> seen.add(seenKey(p)); pageSeen?.add(seenKey(p)) }
        // "Yerli Diziler": a show's line changes from row to row, so its card is made with its row.
        if (channels) start.forEach { line.addView(make(it)) }
        else if (start.isNotEmpty()) fill(line, (if (style == Style.WIDE) WIDE_W else ROW_W) + 20, start.map { p -> { make(p) } })
        val page0 = pageSeen
        fun newOnes(next: List<Pick>) = next.filter {
            val k = seenKey(it)
            page0?.contains(k) != true && seen.add(k) && !Remote.isHidden(it) && it.key !in prefs.disliked.keys
        }.also { list -> list.forEach { page0?.add(seenKey(it)) } }
        if (more == null) return
        var page = 1
        var moreCard: View? = null
        fun addMoreCard() {
            moreCard = moreCard(0, wide = style == Style.WIDE, w = ROW_W).also { c ->
                (c.tag as View).setOnClickListener { _ ->
                    val g = gen
                    val box = c.tag as View
                    box.isEnabled = false
                    Thread {
                        val next = try { more(page) } catch (e: Exception) { emptyList() }
                        page++
                        runOnUiThread {
                            if (isFinishing || g != gen) return@runOnUiThread
                            val fresh = newOnes(next)
                            // The new cards go in before the "Daha fazla" card and take the remote; only
                            // then is that card taken away. Taken first, the remote fell elsewhere for a
                            // moment and the list jumped (kumanda kayması).
                            val had = (c.tag as View).hasFocus()
                            if (fresh.isEmpty() && next.isEmpty()) {
                                if (had) (line.getChildAt(line.indexOfChild(c) - 1)?.tag as? View)?.requestFocus()
                                line.removeView(c)
                                Glass.toast(this, "Bu satırda başka yapım bulunamadı")
                                return@runOnUiThread
                            }
                            var first: View? = null
                            var at = line.indexOfChild(c)
                            fresh.forEach { p -> val v = make(p); line.addView(v, at++); if (first == null) first = v.tag as View }
                            line.removeView(c)
                            moreCard = null
                            addMoreCard()
                            if (had || currentFocus == null) (first ?: (moreCard?.tag as? View))?.requestFocus()
                        }
                    }.start()
                }
                line.addView(c)
            }
        }
        if (!online) return
        if (start.size < 10) {
            // A row fed only by TMDB shows once its first page came; with nothing, it is not shown
            // (TV, 13 Aralık: "Bu hafta dijitalde yeni" stood with only its "Daha fazla" card).
            // A short row gets TMDB's first page too, so it is not 3 cards and "Daha fazla".
            val hidden = start.isEmpty()
            if (hidden) {
                label.visibility = View.GONE
                scroll.visibility = View.GONE
            }
            val g = gen
            Thread {
                val next = try { more(page) } catch (e: Exception) { emptyList() }
                page++
                runOnUiThread {
                    if (isFinishing || g != gen) return@runOnUiThread
                    val fresh = newOnes(next)
                    later.finish(line)
                    if (fresh.isEmpty() && hidden) {
                        grid.removeView(label)
                        grid.removeView(scroll)
                        return@runOnUiThread
                    }
                    fresh.forEach { p -> line.addView(make(p)) }
                    label.visibility = View.VISIBLE
                    scroll.visibility = View.VISIBLE
                    addMoreCard()
                    // A row that shows up above the remote moves the rows under it: the chosen row is
                    // put back in its place, so the list does not slide away under the remote.
                    if (hidden) grid.post { this@ExploreActivity.scroll.settle() }
                }
            }.start()
            return
        }
        later.last(line) { addMoreCard() }
    }

    /** One title once in a row, whether it came from today's list or from TMDB. */
    private fun seenKey(p: Pick) = if (p.id > 0) "${p.kind}:${p.id}" else p.key

    /** Rows of the found ones still wait in [later]; their last step brings the "daha göster" card. */
    private var rowsWait = false

    /**
     * The next [MAX] onto the page (as many at first; with the "daha göster" card they fill their rows), then that card if more are left. The rows the screen shows
     * at once, the others a little later ([LaterCards]), as on Keşfet itself: all thirty were made before the first showed
     * (31 Aralık).
     */
    private fun addMore() {
        val old = more
        val held = (old?.tag as? View)?.hasFocus() == true
        more = null
        val from = shown
        shown = minOf(found.size, shown + MAX)
        countText.text = if (found.size > shown) "$shown / ${found.size} yapım" else "${found.size} yapım"
        val list = found
        // "Yeni" stands under "Bu hafta", "Bu ay" and "Daha önce", each beginning a row of its own (31 Aralık).
        val bands = list.take(shown).map(::band)
        fun col(i: Int) = (i - bands.indexOf(bands[i])) % GRID_COLS
        fun head(i: Int) {
            if (bands[i].isNotEmpty() && bands.indexOf(bands[i]) == i) grid.addView(ui.heading(bands[i], 40), ui.ll(ui.wrap, ui.wrap, left = TopMenu.SIDE, top = if (i == 0) 0 else 14, bottom = 10))
        }
        val lines = ArrayList<ArrayList<Int>>()
        for (i in from until shown) if (i == from || col(i) == 0) lines.add(arrayListOf(i)) else lines.last().add(i)
        endCol = if (shown > 0) (col(shown - 1) + 1) % GRID_COLS else 0
        var first: View? = null
        for (i in lines.take(GRID_NOW).flatten()) {
            // The row the last ones ended in goes on.
            head(i)
            val line = row?.takeIf { col(i) != 0 } ?: newLine()
            val c = card(list[i], cw = CARD_W)
            line.addView(c, if (old?.parent === line) line.indexOfChild(old) else -1)
            if (first == null) first = c.tag as? View
        }
        val left = lines.drop(GRID_NOW)
        rowsWait = left.isNotEmpty()
        for (these in left) later.rows(grid, GRID_NOW, Int.MAX_VALUE) {
            head(these.first())
            val line = newLine()
            later.row(line, GRID_COLS, GRID_COLS, these.map { i -> { line.addView(card(list[i], cw = CARD_W)) } })
            if (these === left.last()) later.last(line) {
                rowsWait = false
                addMoreCard()
            }
        }
        if (!rowsWait) addMoreCard()
        // Coming from the "daha göster" card: go on with the first new one. That card goes only then: taken first, the
        // remote fell to the page's top for a moment and the page jumped (as in the rows, "kumanda kayması").
        if (held) first?.requestFocus()
        letGo(old)
    }

    /** The card after the last one goes to this place of its row. */
    private var endCol = 0

    /** Under which name [p] stands in "Yeni"; "" on every other list. */
    private fun band(p: Pick): String = if (quick != "new" || sort.isNotEmpty()) "" else newBand(p)

    /** A "daha göster" card goes, and the row it had to itself. */
    private fun letGo(card: View?) {
        val line = card?.parent as? ViewGroup ?: return
        line.removeView(card)
        if (line.childCount == 0) {
            grid.removeView(line)
            if (row === line) row = null
        }
    }

    private fun newLine(): LinearLayout = ui.posterRow().also {
        it.clipChildren = false
        it.clipToPadding = false
        it.setPadding(ui.u(TopMenu.SIDE), ui.u(10), ui.u(TopMenu.SIDE - 20), 0)
        grid.addView(it, ui.ll(ui.match, ui.wrap, bottom = 26))
        row = it
    }

    /** "N daha göster" after the cards; "Daha fazla" when only TMDB has more. */
    private fun addMoreCard() {
        // It comes after the last row.
        if (rowsWait) return
        val old = more
        val held = (old?.tag as? View)?.hasFocus() == true
        more = null
        if (found.size <= shown && tmdbDone) {
            // Nothing new came: the remote goes to the card before it.
            val line = old?.parent as? ViewGroup
            if (held && line != null) {
                val at = line.indexOfChild(old)
                val before = if (at > 0) line.getChildAt(at - 1) else (grid.getChildAt(grid.indexOfChild(line) - 1) as? ViewGroup)?.let { it.getChildAt(it.childCount - 1) }
                (before?.tag as? View)?.requestFocus()
            }
            letGo(old)
            return
        }
        val line = row?.takeIf { endCol != 0 } ?: newLine()
        val m = moreCard(if (found.size > shown) minOf(MAX, found.size - shown) else 0)
        (m.tag as? View)?.setOnClickListener {
            if (found.size > shown) addMore() else if (!tmdbBusy) fetchTmdb(gen, andShow = true)
        }
        line.addView(m)
        more = m
        if (held) (m.tag as? View)?.requestFocus()
        letGo(old)
    }

    // ---------- The filters asked of TMDB too ----------

    /** What LeXia's own list has for the filters, before TMDB's are added. */
    private var local: List<Pick> = emptyList()
    /** Where the cards start in the grid (after the chips). */
    private var cardsFrom = 0
    private var tmdbPage = 0
    private var tmdbDone = true
    private var tmdbBusy = false
    /** The last TMDB ask came back empty because the TV is off the internet (not because nothing fits). */
    private var tmdbOffline = false

    /**
     * True when TMDB can be asked for this choice: what LeXia's list holds is only what it gathered
     * (TV, 2 Aralık: "Disney+ 2020'ler" found 10 titles). Not for a search, a mood, a country or
     * yerli/yabancı, which TMDB does not know in the same way.
     */
    private fun askTmdb(): Boolean = quick.isEmpty() && BuildConfig.TMDB_API_KEY.isNotBlank() && searchTerm.isEmpty() &&
        origin.isEmpty() && country.isEmpty() && !genrePage.startsWith(MOOD) &&
        (genre.isNotEmpty() || years.isNotEmpty() || minScore > 0 || where.isNotEmpty() || genrePage.isNotEmpty() || length.isNotEmpty())

    private fun idOf(p: Pick) = if (p.id > 0) "${p.kind}:${p.id}" else p.key

    /** The next page of TMDB's titles for the filters; added to the grid (then shown, with [andShow]). */
    private fun fetchTmdb(g: Int, andShow: Boolean = false) {
        tmdbBusy = true
        val page = ++tmdbPage
        val range = yearRange()
        val plat = where.ifEmpty { genrePage.takeIf { it.startsWith(PLAT) }?.removePrefix(PLAT).orEmpty() }
        val genres = (genre.split(',') + listOfNotNull(genrePage.takeIf { it.isNotEmpty() && !it.contains(':') }))
            .filter { it.isNotEmpty() }.distinct().joinToString(",")
        val (lo, hi) = when (length) { "short" -> 0 to 90; "mid" -> 91 to 150; "long" -> 151 to 0; else -> 0 to 0 }
        val k = kind
        // Years chosen or "En yeni": newest first; otherwise the most watched.
        val newest = range != null || sort == "new"
        Thread {
            val got = try {
                (0 until 2).flatMap { i ->
                    TmdbDiscover.filtered(k, (page - 1) * 2 + 1 + i, range?.first ?: 0, range?.second ?: 0, genres, plat, minScore, lo, hi, newest)
                }
            } catch (_: Exception) { emptyList() }
            val offline = got.isEmpty() && !PlayFailure.online(applicationContext)
            runOnUiThread {
                if (isFinishing || g != gen) return@runOnUiThread
                tmdbBusy = false
                tmdbOffline = offline
                if (got.size < 40) tmdbDone = true
                val have = found.mapTo(HashSet()) { idOf(it) }
                val fresh = got.filter { ofKind(it) && matchesState(it) && !Remote.isHidden(it) && it.key !in prefs.disliked.keys && have.add(idOf(it)) }
                addTmdb(fresh, andShow)
            }
        }.start()
    }

    /** TMDB's titles join the grid: in order if the remote is not on the cards yet, else after them. */
    private fun addTmdb(fresh: List<Pick>, andShow: Boolean) {
        val onCards = grid.findFocus()?.let { f ->
            var v: View? = f
            while (v != null && v.parent !== grid) v = v.parent as? View
            v != null && grid.indexOfChild(v) >= cardsFrom
        } == true
        if (!onCards && !andShow) {
            // Laid out again, in order, with TMDB's among them (the first page comes in a moment).
            found = ordered(found + fresh)
            later.clear()
            rowsWait = false
            while (grid.childCount > cardsFrom) grid.removeViewAt(grid.childCount - 1)
            shown = 0
            row = null
            more = null
            if (found.isEmpty()) {
                if (tmdbOffline) {
                    // No internet is not "nothing fits": say so and offer "Tekrar dene".
                    countText.text = ""
                    val e = ui.offlineState({ show() })
                    grid.addView(e, ui.ll(ui.match, ui.wrap, top = 40))
                    (e.tag as? View)?.requestFocus()
                    return
                }
                countText.text = "Bu seçimde yapım yok"
                val hint = ui.text("Süz'deki seçimlerden birini gevşet.", 24, C.TEXT2, 400)
                grid.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 40, left = TopMenu.SIDE))
                return
            }
            addMore()
            return
        }
        found = found + ordered(fresh)
        if (andShow && found.size > shown) addMore() else {
            countText.text = if (found.size > shown) "$shown / ${found.size} yapım" else "${found.size} yapım"
            addMoreCard()
        }
    }

    private fun moreCard(n: Int, wide: Boolean = false, w: Int = CARD_W): View {
        val cw = if (wide) WIDE_W else w
        val ch = if (wide) WIDE_H else cw * 3 / 2
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.glass(Color.argb(28, 255, 255, 255), D.CARD, 2, 0.8f)
        val inner = ui.vbox()
        inner.gravity = Gravity.CENTER
        val plus = ui.text("+", 64, C.TEXT, 300)
        plus.gravity = Gravity.CENTER
        inner.addView(plus)
        val t = ui.text(if (n > 0) "$n daha göster" else "Daha fazla", 21, C.TEXT, 600)
        t.gravity = Gravity.CENTER
        inner.addView(t, ui.ll(ui.wrap, ui.wrap, top = 6))
        box.addView(inner, ui.fl(ui.match, ui.match, Gravity.CENTER))
        box.setOnFocusChangeListener { _, f ->
            ui.lift(box, f, 1.08f, 30)
            box.background = if (f) ui.round(Color.WHITE, D.CARD) else ui.glass(Color.argb(28, 255, 255, 255), D.CARD, 2, 0.8f)
            plus.setTextColor(if (f) C.INK else C.TEXT)
            t.setTextColor(if (f) C.INK else C.TEXT)
        }
        box.setOnClickListener { addMore() }
        col.addView(box, ui.ll(ui.u(cw), ui.u(ch)))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        col.tag = box
        return col
    }

    /** "28 Kasım'da vizyonda", "Yarın vizyonda", "3 Kasım'da çıktı". */
    private fun dateText(p: Pick): String {
        val raw = p.release.ifEmpty { p.digital }
        val d = days(p) ?: return p.year
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"), tr)
        try {
            c.time = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(raw)!!
        } catch (e: Exception) {
            return p.year
        }
        // "14 Kasım'da", "3 Aralık'ta": the suffix follows the month's last sound.
        val sfx = arrayOf("'ta", "'ta", "'ta", "'da", "'ta", "'da", "'da", "'ta", "'de", "'de", "'da", "'ta")
        val day = java.text.SimpleDateFormat("d MMMM", tr).format(c.time) + sfx[c.get(java.util.Calendar.MONTH)]
        return when {
            d == 0 -> "Bugün çıkıyor"
            d == 1 -> "Yarın çıkıyor"
            d > 0 -> "$day çıkıyor"
            else -> "$day çıktı"
        }
    }

    private fun card(p: Pick, subtitle: String? = null, rank: Int = 0, cw: Int = ROW_W): View {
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
        loadInto(img, "w342", p.poster, cw)
        val onAir = tvChannel.containsKey(seenKey(p))
        if (!onAir) Badges.score(ui, poster, p)
        val rises = p.id > 0 && "${p.kind}:${p.id}" in TmdbDiscover.rising
        val listed = p.key in listedKeys
        val seen = WatchMarks.dress(ui, poster, p, playback, watchedKeys, topFree = !listed && !rises, inset = RankMark.over(rank))
        val fx = Fx.decorate(ui, poster, D.CARD)
        val title = ui.text(p.title, 20, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val d = days(p)
        // Not out yet, or just out: when. Else what it is.
        val line = when {
            d != null && d > 0 -> dateText(p)
            from(p, "cinema") -> "Sinemada" + (if (p.runtime > 0) "  ·  " + lengthText(p.runtime) else "")
            else -> Badges.facts(p)
        }
        val sub = ui.text(subtitle ?: tvLine[seenKey(p)] ?: line, 17, C.TEXT2, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        channelBadge(poster, p)
        if (!seen) if (rises) ui.risingBadge(poster, p, Gravity.TOP or Gravity.END) else if (listed) Badges.corner(ui, poster, R.drawable.ic_bookmark_on, C.LIME)
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.05f, 30)
            fx(f)
            if (f) {
                stage.focusOn(p)
                opener?.rest(poster, p)
            } else opener?.leave(poster)
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { DetailActivity.grow(this, p, opener?.open ?: poster, DetailActivity.rowAround(poster)) }
        onHold(poster, p)
        col.addView(poster, ui.ll(ui.u(cw), ui.u(cw * 3 / 2)))
        Badges.caption(ui, col, cw, title, sub, rank)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        col.tag = poster
        return col
    }

    /** OK held on a film's card: its trailer on the whole screen, with sound, on from where the card has it. */
    private fun onHold(card: View, p: Pick) = card.setOnLongClickListener {
        val at = opener?.where(card)
        if (at == null) TrailerActivity.find(this, p) else Passage.trailer(this, p, at, opener?.open ?: card)
        true
    }

    /**
     * The image under [path] (TMDB), into [img], in the pictures' own queue and memory: a poster the home screen has
     * shown is there at once (until 25 Aralık every one was read and decoded again here); not if the page changed meanwhile.
     */
    private fun loadInto(img: ImageView, size: String, path: String, width: Int) {
        val g = gen
        Img.load(this, size, path, ui.u(width), img, wanted = { g == gen })
    }

    /** A card's title logo into [logo], light enough to see; [came] when it is in. */
    private fun loadLogo(logo: ImageView, path: String, width: Int, came: () -> Unit) {
        val g = gen
        Img.load(this, "w300", path, ui.u(width), logo, opaque = false, logo = true, wanted = { g == gen }) { if (it && !isFinishing) came() }
    }

    /** A scene card (16:9): the film's picture, its logo or name over the bottom, the bar where it was left. */
    private fun wideCard(p: Pick, subtitle: String? = null): View {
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
        // (One without a scene has its poster there: a row's cards are of one size.)
        if (p.backdrop.isNotEmpty()) loadInto(img, "w780", p.backdrop, WIDE_W) else loadInto(img, "w500", p.poster, WIDE_W)
        val shade = View(this)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(200, 0, 0, 0), Color.TRANSPARENT)
        box.addView(shade, ui.fl(ui.match, ui.u(130), Gravity.BOTTOM))
        val name = ui.text(p.title, 24, C.TEXT, 800)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        val nlp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM or Gravity.START)
        nlp.setMargins(ui.u(18), 0, ui.u(18), ui.u(22))
        box.addView(name, nlp)
        // What stands on the picture: it gives way when the trailer in the card has ended (OpenPoster).
        val words = arrayListOf<View>(shade, name)
        p.logo.takeIf { it.isNotEmpty() }?.let { path ->
            val logo = ImageView(this)
            words.add(logo)
            logo.scaleType = ImageView.ScaleType.FIT_START
            logo.adjustViewBounds = true
            logo.visibility = View.GONE
            val llp = ui.fl(ui.u(220), ui.u(70), Gravity.BOTTOM or Gravity.START)
            llp.setMargins(ui.u(18), 0, 0, ui.u(22))
            box.addView(logo, llp)
            loadLogo(logo, path, 220) {
                logo.visibility = View.VISIBLE
                name.visibility = View.GONE
            }
        }
        val seen = WatchMarks.dress(ui, box, p, playback, watchedKeys, topFree = !tvChannel.containsKey(seenKey(p)))
        channelBadge(box, p)
        if (!seen) ui.risingBadge(box, p, if (tvChannel.containsKey(seenKey(p))) Gravity.TOP or Gravity.END else Gravity.TOP or Gravity.START)
        val fx = Fx.decorate(ui, box, D.CARD)
        val sub = ui.text(subtitle ?: subline(p), 17, C.TEXT3, 500)
        sub.maxLines = 2
        sub.ellipsize = TextUtils.TruncateAt.END
        box.setOnFocusChangeListener { _, f ->
            ui.lift(box, f, 1.045f, 30)
            fx(f)
            sub.setTextColor(if (f) C.TEXT2 else C.TEXT3)
            if (f) {
                stage.focusOn(p)
                opener?.rest(box, p, OpenPoster.Wide(box, words = words))
            } else opener?.leave(box)
        }
        box.setTag(R.id.lexia_pick, p)
        box.setOnClickListener { DetailActivity.grow(this, p, box, DetailActivity.rowAround(box)) }
        onHold(box, p)
        col.addView(box, ui.ll(ui.u(WIDE_W), ui.u(WIDE_H)))
        col.addView(sub, ui.ll(ui.u(WIDE_W), ui.wrap, top = 12))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        col.tag = box
        return col
    }

    /** "25 Aralık  ·  Netflix": since when it is new, and where. */
    private fun newLine(p: Pick): String {
        val day = newSince(p).orEmpty()
        val where = when {
            p.newSeason && day == p.added -> "Yeni sezon"
            day == p.added && p.provider.isNotEmpty() -> p.provider
            from(p, "cinema") -> "Sinemada"
            else -> if (p.isSeries) "Dizi" else "Film"
        }
        return "${SeriesRhythm.date(day)}  ·  $where"
    }

    private fun platformArrivalLine(p: Pick): String {
        val age = Episodes.daysUntil(p.added)?.let { -it }?.takeIf { it >= 0 }
        val observed = when (age) {
            null -> "son 30 günde"
            0 -> "bugün geldi"
            1 -> "dün geldi"
            else -> "$age gün önce geldi"
        }
        val season = if (p.newSeason) " · yeni sezon" else ""
        return "${p.provider}$season · $observed"
    }

    private fun digitalReleaseLine(p: Pick): String {
        // A platform's own arrival has no digital day: the day it came to the platform instead
        // (TV photo, 16 Aralık: "Dijital yayın tarihi" stood there alone).
        val on = p.digital.ifEmpty { p.added.ifEmpty { p.release } }.take(10)
        val days = Episodes.daysUntil(on) ?: return p.provider.ifEmpty { "Dijitalde" }
        val date = try {
            java.text.SimpleDateFormat("d MMMM", tr).format(java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(on)!!)
        } catch (_: Exception) { return p.provider.ifEmpty { "Dijitalde" } }
        if (p.digital.isEmpty() && p.provider.isNotEmpty() && days <= 0) return "$date · ${p.provider}"
        // A series' day is its latest episode's ([TmdbDiscover.digitalWeek]).
        if (p.isSeries) return if (days == 0) "Bugün yeni bölüm" else "$date · yeni bölüm"
        return when (days) {
            0 -> "Bugün dijitalde"
            1 -> "Yarın dijitalde"
            else -> "$date dijitalde"
        }
    }

    /** The line under a card: the score and the year, or when it comes out. */
    private fun subline(p: Pick): String {
        tvLine[seenKey(p)]?.let { return it }
        val bits = ArrayList<String>()
        val d = days(p)
        if (d != null && d > 0) return dateText(p)
        val tmdb = TmdbDiscover.score["${p.kind}:${p.id}"]
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        else if (tmdb != null && tmdb > 0) bits.add(String.format(tr, "TMDB %.1f", tmdb))
        if (p.genres.isNotEmpty()) bits.add(p.genreWords(1))
        when {
            from(p, "cinema") -> bits.add("Sinemada")
            d != null && d >= -30 -> bits.add(dateText(p))
            p.year.isNotEmpty() -> bits.add(p.year)
        }
        return bits.joinToString("  ·  ")
    }

    /** A genre's tile: its best film's picture under the genre's colour, the name large. */
    private fun genreTile(name: String, count: Int, best: Pick?): View =
        tile(genreWord(name), count, best, genreColors(name)) { openGenre(name) }

    /**
     * "Sahnelerden seç" (Kareler, 21 Aralık): films as cinema frames, wide with thin black bands
     * (2.39:1), a scene of each rather than its poster. Chosen, the frame moves slowly closer and
     * the film's logo comes up; OK opens Kareler on the whole screen from that film. The pictures
     * are the ones the list already has (the title's own and its looks): nothing more is asked.
     */
    private fun addSceneRow(today: List<Pick>) {
        if (defer { addSceneRow(today) }) return
        val films = today.filter { it.backdrop.isNotEmpty() && pageSeen?.contains(seenKey(it)) != true &&
            !Remote.isHidden(it) && it.key !in prefs.disliked.keys }
            .sortedWith(compareByDescending<Pick> { it.looks.isNotEmpty() }.thenByDescending { it.imdb })
            .distinctBy { seenKey(it) }
            .take(12)
        if (films.size < 4) return
        films.forEach { pageSeen?.add(seenKey(it)) }
        addRowTitle("Sahnelerden seç")
        val line = ui.hbox()
        line.clipChildren = false
        line.clipToPadding = false
        line.setPadding(ui.u(TopMenu.SIDE), ui.u(10), ui.u(TopMenu.SIDE), ui.u(10))
        line.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) = chainRow(line)
            override fun onChildViewRemoved(parent: View?, child: View?) = chainRow(line)
        })
        fill(line, SCENE_W, films.mapIndexed { i, p -> { sceneCard(p) { SceneActivity.open(this, films, i) } } })
        val hs = GlideRow(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.clipChildren = false
        hs.clipToPadding = false
        Fx.softEdges(hs, ui)
        hs.addView(line)
        grid.addView(hs, ui.ll(ui.match, ui.wrap, bottom = 34))
    }

    /** One cinema frame: black, the scene between two thin bands; the logo comes up when chosen. */
    private fun sceneCard(p: Pick, open: () -> Unit): View {
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(Color.BLACK, D.CARD)
        box.clipToOutline = true
        val w = ui.u(SCENE_W)
        val picH = Math.round(w / 2.39f)
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, picH, Gravity.CENTER))
        // A scene other than the one on the film's own card, when the list has one.
        val path = SceneActivity.frames(p).let { it.getOrNull(1) ?: it.first() }
        loadInto(img, "w780", path, SCENE_W)
        val logo = ImageView(this)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.adjustViewBounds = true
        logo.alpha = 0f
        val name = ui.text(p.title, 18, C.TEXT, 700)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.gravity = Gravity.CENTER
        name.alpha = 0f
        name.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(200, 0, 0, 0))
        val band = (ui.u(SCENE_H) - picH) / 2
        box.addView(logo, ui.fl(ui.u(200), ui.u(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = band + ui.u(12) })
        box.addView(name, ui.fl(ui.match, ui.wrap, Gravity.BOTTOM).apply { bottomMargin = band + ui.u(14); leftMargin = ui.u(14); rightMargin = ui.u(14) })
        var hasLogo = false
        p.logo.takeIf { it.isNotEmpty() }?.let { lp ->
            loadLogo(logo, lp, 200) { hasLogo = true }
        }
        val fx = Fx.decorate(ui, box, D.CARD)
        val sub = ui.text(listOf(p.year.take(4), p.genreWords(1)).filter { it.isNotEmpty() }.joinToString("  ·  "), 17, C.TEXT3, 500)
        sub.maxLines = 1
        val own = OpenPoster.Wide(box, picH, listOf(logo, name)) { img.animate().cancel() }
        box.setOnFocusChangeListener { _, f ->
            // First: what gave way to the closing card is its own again before it is faded below.
            if (f) opener?.rest(box, p, own) else opener?.leave(box)
            ui.lift(box, f, 1.06f, 30)
            fx(f)
            sub.setTextColor(if (f) C.TEXT2 else C.TEXT3)
            img.animate().cancel()
            // The camera moves slowly closer on the chosen frame (not while a key is held, nor in light mode).
            if (f && !Fx.lite && !Fx.held) img.animate().scaleX(1.12f).scaleY(1.12f).setDuration(9_000)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            else img.animate().scaleX(1f).scaleY(1f).setDuration(if (f) 0 else 400).start()
            val words = if (hasLogo) logo else name
            (if (hasLogo) name else logo).let { it.animate().cancel(); it.alpha = 0f }
            words.animate().cancel()
            words.animate().alpha(if (f) 1f else 0f).setStartDelay(if (f) 250 else 0).setDuration(if (f) 600 else 200).start()
            if (f) stage.focusOn(p)
        }
        box.setTag(R.id.lexia_pick, p)
        box.setOnClickListener { open() }
        onHold(box, p)
        col.addView(box, ui.ll(w, ui.u(SCENE_H)))
        col.addView(sub, ui.ll(w, ui.wrap, top = 12))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        col.tag = box
        return col
    }

    /** Moods and genres in one row of scene tiles (21 Aralık: two rows of tiles were one too many). */
    private fun addTiles(mine: List<Pick>, today: List<Pick>) {
        if (defer { addTiles(mine, today) }) return
        val found = moods.map { m -> m to mine.count { m.fits(it) } }.filter { it.second >= 3 }
        val counts = mine.flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val tiles = ArrayList<() -> View>()
        if (found.size >= 2) found.forEach { (m, n) ->
            tiles.add { tile(m.title, n, tilePick(today.filter { m.fits(it) }), m.colors) { openGenre(MOOD + m.id) } }
        }
        if (counts.size >= 3) counts.take(14).forEach { (name, n) ->
            tiles.add { genreTile(name, n, tilePick(today.filter { name in it.genres })) }
        }
        if (tiles.isEmpty()) return
        addRowTitle("Ruh hâli ve türler")
        tileLine(tiles)
    }

    /** The best-rated film whose picture no other tile shows yet; the best one only when all are taken. */
    private fun tilePick(films: List<Pick>): Pick? {
        val ranked = films.filter { it.backdrop.isNotEmpty() }.sortedByDescending { it.imdb }
        val best = ranked.firstOrNull { it.backdrop !in tilePictures } ?: ranked.firstOrNull()
        best?.let { tilePictures.add(it.backdrop) }
        return best
    }

    private fun tileLine(tiles: List<() -> View>) {
        val line = ui.hbox()
        line.clipChildren = false
        line.clipToPadding = false
        line.setPadding(ui.u(TopMenu.SIDE), ui.u(10), ui.u(TopMenu.SIDE), ui.u(10))
        fill(line, 320, tiles)
        val hs = GlideRow(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.clipChildren = false
        hs.clipToPadding = false
        Fx.softEdges(hs, ui)
        hs.addView(line)
        grid.addView(hs, ui.ll(ui.match, ui.wrap, bottom = 34))
    }

    /**
     * A big tile as a scene card (Türler, Ruh hâline göre): its best film's picture, darkened toward
     * the words; the genre's colour only as a thin line at the top left and a soft light at the
     * bottom left; the name and how many. Chosen: it grows, a white rim and a light in its colour.
     */
    private fun tile(name: String, count: Int, best: Pick?, colors: Pair<Int, Int>, open: () -> Unit): View {
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        val (a, b) = colors
        box.background = ui.round(Fx.blend(a, Color.BLACK, 0.55f), D.CARD)
        box.clipToOutline = true
        if (best != null) {
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            box.addView(img, ui.fl(ui.match, ui.match))
            loadInto(img, "w500", best.backdrop, 320)
        }
        val shade = View(this)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP,
            Color.argb(220, 0, 0, 0), Color.argb(110, 0, 0, 0), Color.argb(35, 0, 0, 0))
        box.addView(shade, ui.fl(ui.match, ui.match))
        // The genre's colour: a soft light rising from the bottom left corner.
        val light = View(this)
        light.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0f, 1f)
            gradientRadius = ui.uf(300)
            setColors(intArrayOf(Color.argb(150, Color.red(b), Color.green(b), Color.blue(b)), Color.TRANSPARENT))
        }
        box.addView(light, ui.fl(ui.match, ui.match))
        val line = View(this)
        line.background = ui.round(Fx.blend(b, Color.WHITE, 0.15f), 2)
        box.addView(line, ui.fl(ui.u(34), ui.u(4), Gravity.TOP or Gravity.START).apply { setMargins(ui.u(22), ui.u(20), 0, 0) })
        val label = ui.vbox()
        // Two lines when the name is long ("Gerilim dolu bir gece" was cut to "Gerilim dolu bir …").
        label.addView(ui.text(name, 30, Color.WHITE, 800).also {
            it.maxLines = 2
            it.setLineSpacing(0f, 0.92f)
            it.ellipsize = TextUtils.TruncateAt.END
            it.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        })
        label.addView(ui.text("$count ${if (kind == "tv") "dizi" else "film"}", 17, Color.argb(195, 255, 255, 255), 600), ui.ll(ui.wrap, ui.wrap, top = 2))
        val lp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM or Gravity.START)
        lp.setMargins(ui.u(22), 0, ui.u(16), ui.u(18))
        box.addView(label, lp)
        return finishTile(col, box, best, b, open)
    }

    /** A tile's white rim, growth and coloured light when chosen; the page's picture follows it. */
    private fun finishTile(col: LinearLayout, box: FrameLayout, best: Pick?, glow: Int, open: () -> Unit): View {
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 4, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        HomeLook.glow(box, glow)
        box.setTag(R.id.lexia_colour, glow)
        box.setOnFocusChangeListener { _, f ->
            ui.lift(box, f, 1.07f, 30)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            if (f && best != null) stage.focusOn(best)
        }
        box.setOnClickListener { open() }
        col.addView(box, ui.ll(ui.u(320), ui.u(180)))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 24)
        col.tag = box
        return col
    }

    /** Each genre's own two colours (deep, then lighter); others get one of a few by their name. */
    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
