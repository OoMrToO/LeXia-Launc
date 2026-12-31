package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import java.util.Calendar
import java.util.Locale

/**
 * Kütüphanem (as Netflix's "My Netflix"): Listem and Hatırlattıkların beside what was watched.
 * İzlediklerim: everything watched in LeXia in three tabs. Yarım kalanlar (a press goes on where
 * it stopped), Diziler (where each series is, the next episode), Bitirdiklerim (with the day).
 * Above them, the month in one line: "Bu ay 6 film, 14 bölüm izledin".
 */
class WatchHistoryActivity : Activity(), Leave.Page {

    companion object {
        /** [tab]: open on that tab ("left": Yarım kalanlar, for the green key); empty for the first one with something in it. */
        fun open(context: Activity, tab: String = "") {
            context.startActivity(Intent(context, WatchHistoryActivity::class.java).putExtra(EXTRA_TAB, tab))
            context.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private const val EXTRA_TAB = "tab"
        private val EPISODE = Regex(":(\\d{1,9}):(\\d{1,9})$")
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var grid: LinearLayout
    /** The cards under the rows the screen shows. */
    private lateinit var later: LaterCards
    private lateinit var tabBar: LinearLayout
    private lateinit var summary: TextView
    private val tr = Locale("tr", "TR")
    private val store by lazy { MediaPlaybackStore(this) }
    private val history by lazy { WatchHistory(this) }
    /** "list" (Listem), "left" (yarım kalanlar), "series", "done", "remind" (Hatırlattıkların), "recent" (Son baktıkların). */
    private var tab = ""
    private var entries: List<WatchHistory.Entry> = emptyList()
    private var seenChanges = -1
    /** Above the grid (HomeLook): the chosen title's picture behind, its name in its light, İzle and round buttons. */
    private lateinit var back: ImageView
    private lateinit var shade: Shade
    private lateinit var heroLabel: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroLogo: ImageView
    private lateinit var heroMeta: LinearLayout
    private lateinit var heroPlay: TextView
    private lateinit var heroInfo: LinearLayout
    private lateinit var heroMore: LinearLayout
    private var heroFor: WatchHistory.Entry? = null
    private var heroPoster: View? = null
    private var tint = 0
    @Volatile private var backFor = ""
    private lateinit var heroBox: LinearLayout
    /** Listem's sift and order (film/dizi, tür, kısa, sıra), as they were left. */
    private lateinit var sifts: LinearLayout
    private var sift = ListSift()
    /** [sift] was read from what was kept. */
    private var siftRead = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        tab = intent.getStringExtra(EXTRA_TAB).orEmpty()
        val m = ui.match
        val w = ui.wrap
        val frame = Layers(this)
        val far = View(this)
        frame.addView(far, ui.fl(m, m))
        val blur = Fx.backdrop
        far.background = if (blur != null) {
            android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.BitmapDrawable(resources, blur),
                android.graphics.drawable.ColorDrawable(Color.argb(ui.dimAlpha() + 70, 0, 0, 0))
            ))
        } else {
            ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK)
        }
        // The chosen title's picture, dark from the right where its words stand and from below.
        back = ImageView(this)
        back.scaleType = ImageView.ScaleType.CENTER_CROP
        back.alpha = 0f
        Fx.grade(back)
        frame.addView(back, ui.fl(m, m))
        // With the cinema screen's edge (sinematik evren).
        shade = Shade(this, Shades.LIBRARY)
        frame.addView(shade, ui.fl(m, m))
        val page = ui.vbox()
        page.setPadding(ui.u(110), ui.u(56), ui.u(110), 0)
        page.clipChildren = false
        page.clipToPadding = false
        // The name and the parts in one glass capsule, as Keşfet's top bar.
        val head = ui.hbox()
        head.gravity = Gravity.CENTER_VERTICAL
        head.clipChildren = false
        head.clipToPadding = false
        head.addView(ui.text("Kütüphanem", 44, C.TEXT, 800))
        tabBar = ui.hbox()
        tabBar.clipChildren = false
        tabBar.clipToPadding = false
        tabBar.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        tabBar.background = ui.glass(Color.argb(30, 255, 255, 255), 36, 2, 0.9f)
        head.addView(tabBar, ui.ll(w, w, left = 32))
        page.addView(head, ui.ll(m, w))
        summary = ui.text("", 22, C.TEXT2, 500)
        page.addView(summary, ui.ll(w, w, top = 10))

        val hero = ui.vbox()
        // The words stand on the buttons, which stay where they are from film to film (25 Aralık).
        hero.gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        hero.clipChildren = false
        hero.clipToPadding = false
        heroLabel = ui.label("")
        hero.addView(heroLabel, ui.ll(w, w))
        heroTitle = ui.text("", 72, C.TEXT, 800)
        heroTitle.letterSpacing = -0.02f
        heroTitle.gravity = Gravity.CENTER
        heroTitle.maxWidth = ui.u(900)
        heroTitle.maxLines = 2
        heroTitle.ellipsize = TextUtils.TruncateAt.END
        heroLogo = ImageView(this)
        heroLogo.visibility = View.GONE
        hero.addView(heroLogo, ui.ll(w, w, top = 16))
        hero.addView(heroTitle, ui.ll(w, w, top = 10))
        heroMeta = ui.hbox()
        heroMeta.gravity = Gravity.CENTER_VERTICAL
        hero.addView(heroMeta, ui.ll(w, w, top = 16))
        val buttons = ui.hbox()
        buttons.gravity = Gravity.TOP
        buttons.clipChildren = false
        buttons.clipToPadding = false
        heroPlay = HomeLook.play(ui, this, "İzle") { tint }
        heroPlay.setOnClickListener { heroFor?.let { heroWatch(it) } }
        heroInfo = HomeLook.round(ui, this, "Detaylar", R.drawable.ic_info) { tint }
        heroInfo.setOnClickListener { heroFor?.let { Passage.open(this, it.pick, full = true) } }
        heroMore = HomeLook.round(ui, this, "Seçenekler", R.drawable.ic_list) { tint }
        heroMore.setOnClickListener { heroPoster?.performLongClick() }
        buttons.addView(heroPlay, ui.ll(w, ui.u(76), right = 14))
        buttons.addView(heroInfo, ui.ll(w, w, left = 8, right = 8))
        buttons.addView(heroMore, ui.ll(w, w, left = 8, right = 8))
        hero.addView(buttons, ui.ll(w, w, top = 30))
        hero.visibility = View.INVISIBLE
        // Listem's glass buttons stand on the free left side, just over the cards (no room taken from them).
        val zone = FrameLayout(this)
        zone.clipChildren = false
        zone.clipToPadding = false
        sifts = ui.hbox()
        sifts.clipChildren = false
        sifts.clipToPadding = false
        sifts.visibility = View.GONE
        zone.addView(sifts, ui.fl(w, w, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = ui.u(16) })
        zone.addView(hero, ui.fl(ui.u(900), m, Gravity.END))
        page.addView(zone, ui.ll(m, ui.u(400), top = 6))
        heroBox = hero
        hero.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) hero.post { fitHero() } }
        grid = ui.vbox()
        grid.clipChildren = false
        grid.clipToPadding = false
        // The room under it lets the last row stand at the top as the others do (RowPage).
        // As wide as the screen: at the page's edge the first card's light was cut off (25 Aralık).
        grid.setPadding(ui.u(110), ui.u(10), ui.u(110), ui.u(260))
        val scroll = RowPage(this, ui.u(10))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.addView(grid, FrameLayout.LayoutParams(m, w))
        page.addView(ui.clipBox(scroll), ui.ll(m, 0, left = -110, right = -110, weight = 1f))
        Hall(page, grid)
        frame.addView(page, ui.fl(m, m))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        later = LaterCards(frame)
        Sound.attach(this)
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()
    }

    override fun onResume() {
        super.onResume()
        // Back from the player: where things stand changed.
        if (seenChanges == MediaPlaybackStore.changes) {
            // Back from a film page: Listem or the reminders may have changed.
            if (tab.isNotEmpty()) {
                val spot = FocusKeep.save(this)
                buildTabs()
                show()
                // The card may be far down: the page is built on until it is there.
                if (spot != null) later.until { FocusKeep.restore(this, spot) }
            }
            return
        }
        seenChanges = MediaPlaybackStore.changes
        Thread {
            // Titles played before the history was kept, while still in the day's list.
            try {
                val o = PickFile.json(this@WatchHistoryActivity) ?: throw IllegalStateException()
                val picks = ArrayList<Pick>()
                for (n in listOf("picks", "platforms", "top10", "top10tv", "cinema", "local", "history")) {
                    val a = o.optJSONArray(n) ?: continue
                    picks.addAll(Pick.all(a))
                }
                history.adopt(picks + prefs.recent + prefs.watchlist, store)
            } catch (_: Throwable) {
            }
            val list = history.entries()
            // The taste behind it is worked out here, not while the page comes.
            val line = monthLine(list)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                entries = list
                // The first tab with something in it: what was left half way, else Listem.
                if (tab.isEmpty()) tab = if (leftOff().isNotEmpty()) "left" else if (prefs.watchlist.isNotEmpty()) "list" else "left"
                summary.text = line
                val spot = FocusKeep.save(this)
                buildTabs()
                show()
                if (spot != null && !later.until { FocusKeep.restore(this, spot) }) FocusKeep.first(grid)
            }
        }.start()
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** "Bu ay 6 film, 14 bölüm izledin." */
    private fun monthLine(entries: List<WatchHistory.Entry>): String {
        val start = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        val month = history.finishes().filter { it.at >= start }
        val episodes = month.count { EPISODE.containsMatchIn(it.mediaKey) }
        val films = month.size - episodes
        val name = java.text.SimpleDateFormat("MMMM", tr).format(java.util.Date())
        val parts = listOfNotNull("$films film".takeIf { films > 0 }, "$episodes bölüm".takeIf { episodes > 0 })
        val line = if (parts.isEmpty()) "${name.replaceFirstChar { it.titlecase(tr) }} ayında henüz bir şey bitirmedin."
        else "Bu ay ${parts.joinToString(", ")} izledin."
        return journey(entries).let { if (it.isEmpty()) line else "$line   $it" }
    }

    /**
     * The viewing journey in a few words, only what is true and worth saying: a genre clearly on the
     * rise, a genre new this month, the series under way, a round number of films. No badges, no streaks.
     */
    private fun journey(entries: List<WatchHistory.Entry>): String {
        val bits = ArrayList<String>()
        Taste.rising(this).firstOrNull()?.let { bits.add("Son ayda ${it.lowercase(tr)} türüne ilgin arttı") }
        Taste.discovered(this).firstOrNull { bits.isEmpty() || !bits[0].contains(it.lowercase(tr)) }
            ?.let { bits.add("Yeni keşfin: ${it.lowercase(tr)}") }
        val now = System.currentTimeMillis()
        val going = entries.count { it.pick.isSeries && now - it.playedAt < 30L * 24 * 60 * 60 * 1000 }
        if (going > 0) bits.add("$going dizi sürüyor")
        val films = entries.count { !it.pick.isSeries && it.finishedAt > 0 }
        if (films >= 25 && bits.size < 3) bits.add("Bugüne kadar $films film bitirdin")
        return bits.take(3).joinToString("  ·  ")
    }

    /** The line again after a correction, worked out away from the screen. */
    private fun tellMonth() {
        val list = entries
        looks.execute {
            val line = monthLine(list)
            runOnUiThread { if (!isFinishing && entries === list) summary.text = line }
        }
    }

    private fun stateOf(e: WatchHistory.Entry) = WatchMarks.of(store, e.pick)

    private fun leftOff() = entries.filter { !it.pick.isSeries && stateOf(it)?.fraction != null && !store.isLeft(it.pick.key) }
    private fun series() = entries.filter { it.pick.isSeries }
    private fun finished() = entries.filter { !it.pick.isSeries && it.finishedAt > 0 && stateOf(it)?.fraction == null }
        .sortedByDescending { it.finishedAt }

    /** Listem and the reminders, as cards of this page (they were not played: no dates). */
    private fun listed() = (if (sift.any) sift.of(prefs.watchlist, prefs.listAdded, prefs.listNext) { p -> Taste.known()?.fit(p) ?: 1.0 } else prefs.watchlist).map { WatchHistory.Entry(it, 0L, 0L) }
    /** Son baktıkların: film pages opened lately, newest first. */
    private fun looked() = prefs.recent.map { WatchHistory.Entry(it, 0L, 0L) }
    /** Days until a date ("yyyy-MM-dd"), or null. */
    private fun until(date: String) = if (date.isBlank()) null else Episodes.daysUntil(date)

    /** The nearest date still to come for [p]: in cinemas, then at home (digital); a series' next episode. */
    private fun nextDate(p: Pick): Int? =
        listOfNotNull(until(p.release), until(p.digital), until(p.added), Episodes.of(p)?.let { until(it.date) }).filter { it >= 0 }.minOrNull()

    /**
     * Beklediklerim: what was asked to be reminded of, and Listem's titles not out yet (not in
     * cinemas, or in cinemas but not at home yet), the nearest first; the ones already out last.
     */
    private fun reminded(): List<WatchHistory.Entry> {
        val seen = prefs.watched
        val waiting = prefs.watchlist.filter { p -> !p.isSeries && p.key !in seen && ((until(p.release) ?: -1) > 0 || (until(p.digital) ?: -1) > 0) }
        return (prefs.allReminders + waiting).distinctBy { it.key }
            .sortedBy { nextDate(it) ?: 9999 }
            .map { WatchHistory.Entry(it, 0L, 0L) }
    }

    private fun buildTabs() {
        tabBar.removeAllViews()
        fun add(label: String, value: String, count: Int) {
            val b = ui.text(if (count > 0) "$label  ·  $count" else label, 21, C.TEXT2, 600)
            b.gravity = Gravity.CENTER
            b.isFocusable = true
            b.isClickable = true
            b.setPadding(ui.u(26), 0, ui.u(26), 0)
            val current = tab == value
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
                if (tab == value) return@setOnClickListener
                fun place(t: String) = (0 until tabBar.childCount).indexOfFirst { tabBar.getChildAt(it).tag == "tab:$t" }
                val way = place(value).compareTo(place(tab))
                tab = value
                buildTabs()
                TabFlow.turn(grid, way) { show() }
                tabBar.findViewWithTag<View>("tab:$value")?.requestFocus()
            }
            tabBar.addView(b, ui.ll(ui.wrap, ui.u(56), right = 4))
        }
        add("Listem", "list", prefs.watchlist.size)
        add("Yarım kalanlar", "left", leftOff().size)
        add("Diziler", "series", series().size)
        add("Bitirdiklerim", "done", finished().size)
        add("Beklediklerim", "remind", reminded().size)
        add("Son baktıkların", "recent", prefs.recent.size)
    }

    /** Listem's glass buttons: Film ve dizi · Tür · 90 dk altı · Sırala; what is chosen is lit. */
    private fun buildSifts() {
        sifts.removeAllViews()
        val all = prefs.watchlist
        // Two titles need no sifting.
        if (tab != "list" || all.size < 3) {
            sift = ListSift()
            siftRead = false
            sifts.visibility = View.GONE
            return
        }
        if (!siftRead) {
            siftRead = true
            sift = ListSift.from(prefs.listSift).fitting(all)
        }
        sifts.visibility = View.VISIBLE
        fun chip(id: String, label: String, on: Boolean, press: () -> Unit) {
            val b = ui.pill(label, 52, 19, primary = on, onPicture = true)
            b.tag = "sift:$id"
            b.id = View.generateViewId()
            b.setOnClickListener { press() }
            sifts.addView(b, ui.ll(ui.wrap, ui.u(52), right = 12))
        }
        fun set(id: String, s: ListSift) {
            sift = s
            prefs.listSift = s.text()
            show()
            (sifts.findViewWithTag<View>("sift:$id") ?: sifts.getChildAt(0))?.requestFocus()
        }
        chip("kind", when (sift.kind) { "movie" -> "Film"; "tv" -> "Dizi"; else -> "Film ve dizi  ▾" }, sift.kind.isNotEmpty()) {
            Dialogs.chooseOne(this, "Ne gösterilsin?", ListSift.KINDS.map { it.second }, ListSift.KINDS.indexOfFirst { it.first == sift.kind }) { i ->
                set("kind", sift.copy(kind = ListSift.KINDS[i].first))
            }
        }
        chip("genre", genreWord(sift.genre).ifEmpty { "Tür  ▾" }, sift.genre.isNotEmpty()) {
            val genres = sift.genres(all)
            Dialogs.list(this, "Tür", listOf("Hepsi" to "") + genres.map { (g, n) -> genreWord(g) to "$n" },
                current = genres.indexOfFirst { it.first == sift.genre } + 1) { i ->
                set("genre", sift.copy(genre = if (i == 0) "" else genres[i - 1].first))
            }
        }
        chip("short", "90 dk altı", sift.short) { set("short", sift.copy(short = !sift.short)) }
        chip("order", if (sift.order.isEmpty()) "Sırala  ▾" else ListSift.ORDERS.first { it.first == sift.order }.second, sift.order.isNotEmpty()) {
            Dialogs.chooseOne(this, "Sırala", ListSift.ORDERS.map { it.second }, ListSift.ORDERS.indexOfFirst { it.first == sift.order }) { i ->
                set("order", sift.copy(order = ListSift.ORDERS[i].first))
            }
        }
        if (sift.any) chip("clear", "Temizle", false) { set("kind", ListSift()) }
    }

    private fun show() {
        later.clear()
        grid.removeAllViews()
        buildSifts()
        val list = when (tab) {
            "list" -> listed()
            "remind" -> reminded()
            "recent" -> looked()
            "series" -> series()
            "done" -> finished()
            else -> leftOff()
        }
        if (list.isEmpty()) {
            val (icon, title, hint) = when (if (tab == "list" && sift.any) "sift" else tab) {
                "sift" -> Triple(R.drawable.ic_list, "Listende buna uyan yok", "Üstteki düğmelerden birini değiştir ya da “Temizle”ye bas.")
                "list" -> Triple(R.drawable.ic_list, "Listen boş", "Bir filmin sayfasında “Listeme ekle”ye bas; sonra izlemek istediklerin burada toplanır.")
                "remind" -> Triple(R.drawable.ic_bell, "Beklediğin film yok", "Çıkmamış bir filmin sayfasında “Hatırlat”a bas ya da Listene ekle; vizyona ve dijitale çıkacağı gün burada sayılır.")
                "recent" -> Triple(R.drawable.ic_history, "Son baktığın yok", "Açtığın film ve dizi sayfaları burada, en yenisi önde görünür.")
                "series" -> Triple(R.drawable.ic_tv, "Henüz dizi yok", "İzlediğin diziler burada, kaldığın bölümle birlikte görünür.")
                "done" -> Triple(R.drawable.ic_check, "Henüz biten film yok", "Sonuna kadar izlediğin filmler burada, izlediğin günle birlikte görünür.")
                else -> Triple(R.drawable.ic_history, "Yarım kalan yok", "Yarıda bıraktığın filmler burada görünür; birine bas, kaldığın yerden sürsün.")
            }
            grid.addView(ui.emptyState(icon, title, hint), ui.ll(ui.match, ui.wrap, top = 10))
            words.drop()
            heroBox.visibility = View.INVISIBLE
            heroFor = null
            return
        }
        // Wide cards with the film's picture, four to a row (as the approved drawing): the watched
        // part under each in the film's own colour.
        val cols = 4
        var row: LinearLayout? = null
        fun add(i: Int, e: WatchHistory.Entry) {
            if (i % cols == 0) row = ui.posterRow().also {
                it.clipChildren = false
                it.clipToPadding = false
                grid.addView(it, ui.ll(ui.match, ui.wrap, bottom = 30))
            }
            row!!.addView(card(e))
        }
        // The rows the screen shows at once; a whole row always stands under the chosen one (24 Aralık).
        list.forEachIndexed { i, e -> if (i < 2 * cols) add(i, e) else later.rows(grid, ahead = 2, resting = Int.MAX_VALUE) { add(i, e) } }
        // The first title above the grid until the remote chooses another.
        val firstPoster = ((grid.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? LinearLayout)?.getChildAt(0)
        heroFor = null
        showHero(list.first(), firstPoster)
        // ▲ from the first row goes to the chosen title's buttons above (straight up, the left cards
        // would reach the tabs and pass them by); ▼ from those buttons comes back to the first card.
        val heroIds = listOf(heroPlay, heroInfo, heroMore).onEach { if (it.id == View.NO_ID) it.id = View.generateViewId() }
        val top = heroIds.firstOrNull { it.visibility == View.VISIBLE && it.isFocusable }
        (grid.getChildAt(0) as? LinearLayout)?.let { row0 ->
            for (i in 0 until row0.childCount) ((row0.getChildAt(i) as? LinearLayout)?.getChildAt(0))?.let { poster ->
                if (poster.id == View.NO_ID) poster.id = View.generateViewId()
                if (top != null) poster.nextFocusUpId = top.id
                // Listem: its buttons stand right over the two cards on the left.
                if (i < 2 && sifts.childCount > 0) poster.nextFocusUpId = sifts.getChildAt(0).id
                if (i == 0) for (k in 0 until sifts.childCount) sifts.getChildAt(k).nextFocusDownId = poster.id
                if (i == 0) heroIds.forEach { it.nextFocusDownId = poster.id }
            }
        }
    }

    /** "42 dk kaldı", "2. Sezon 5. Bölüm · 20 dk kaldı", "Sırada: 2. Sezon 6. Bölüm", "12 Kasım'da izledin". */
    private fun about(p: Pick) = listOfNotNull(p.year.takeIf { it.isNotBlank() }, if (p.isSeries) "Dizi" else p.genres.firstOrNull()?.let(::genreWord)).joinToString("  ·  ")

    /** "12 Kasım'da izledin"; with its year once that is over: "12 Kasım 2025'te izledin". */
    private fun finishedLine(at: Long): String {
        val year = Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.YEAR)
        val old = year != Calendar.getInstance().get(Calendar.YEAR)
        val day = java.text.SimpleDateFormat(if (old) "d MMMM yyyy" else "d MMMM", tr).format(java.util.Date(at))
        return day + (if (old) PersonActivity.yearIn("$year") else suffix(at)) + " izledin"
    }

    private fun lineOf(e: WatchHistory.Entry): String {
        val last = store.last(e.pick.key)
        fun left(key: String): String? {
            val pos = store.resumePositionMs(key)
            val dur = store.durationMs(key)
            if (pos <= 0 || dur <= pos) return null
            val minutes = ((dur - pos) / 60_000L).coerceAtLeast(1)
            return "${lengthText(minutes.toInt())} kaldı"
        }
        return when (tab) {
            "list", "recent" -> Episodes.of(e.pick)?.let { Episodes.badge(it) }
                ?: left(last)
                ?: about(e.pick)
            "remind" -> releaseLine(e.pick)
            "done" -> finishedLine(e.finishedAt)
            "series" -> {
                val m = EPISODE.find(last) ?: return "Henüz bölüm izlenmedi"
                val s = m.groupValues[1].toInt()
                val n = m.groupValues[2].toInt()
                if (store.isFinished(last) && store.resumePositionMs(last) <= 0) {
                    val next = WatchMarks.next(store, e.pick, last)?.let { EPISODE.find(it) }
                    if (next == null) "Bütün bölümleri izledin"
                    else "Sırada: ${next.groupValues[1]}. Sezon ${next.groupValues[2]}. Bölüm"
                } else listOfNotNull("$s. Sezon $n. Bölüm", left(last)).joinToString("  ·  ")
            }
            else -> left(last) ?: ""
        }
    }

    /**
     * The countdown: "Vizyonda: 12 gün", "Yarın sinemalarda", then "Dijitalde: 3 Ocak" once it is in
     * cinemas; a series' next episode; "Çıktı" when nothing is left to wait for.
     */
    private fun releaseLine(p: Pick): String {
        // Reminded from a platform's "Yakında": the day it comes there.
        val onPlatform = until(p.added)
        if (p.provider.isNotBlank() && onPlatform != null && onPlatform >= 0)
            return "${p.provider}: " + when (onPlatform) { 0 -> "bugün"; 1 -> "yarın"; else -> "$onPlatform gün" }
        if (p.isSeries) return Episodes.of(p)?.let { Episodes.badge(it) } ?: "Çıktı"
        fun day(date: String, d: Int): String = when {
            d == 0 -> "bugün"
            d == 1 -> "yarın"
            d < 14 -> "$d gün"
            else -> try {
                java.text.SimpleDateFormat("d MMMM", tr).format(java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!)
            } catch (e: Exception) { "$d gün" }
        }
        val cinema = until(p.release)
        val home = until(p.digital)
        val parts = ArrayList<String>()
        if (cinema != null && cinema > 0) parts.add(if (cinema == 1) "Yarın sinemalarda" else "Vizyonda: " + day(p.release, cinema))
        else if (cinema != null && cinema == 0) parts.add("Bugün sinemalarda")
        else if (cinema != null && home != null && home > 0) parts.add("Sinemada")
        if (home != null && home >= 0) parts.add("Dijitalde: " + day(p.digital, home))
        return parts.joinToString("  ·  ").ifEmpty { "Çıktı" }
    }

    /** "'de", "'da", "'te", "'ta" after "12 Kasım" and the like: the month's last sound decides. */
    private fun suffix(at: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val sfx = arrayOf("'ta", "'ta", "'ta", "'da", "'ta", "'da", "'da", "'ta", "'de", "'de", "'da", "'ta")
        return sfx[c.get(Calendar.MONTH)]
    }

    /** Where a press goes: the film on (it opens where it stopped), a series on its next episode. */
    private fun play(e: WatchHistory.Entry, card: View? = null) {
        val p = e.pick
        if (tab == "done" || tab == "remind" || tab == "recent" || tab == "list" && store.last(p.key).isBlank()) {
            if (card != null) DetailActivity.grow(this, p, card) else Passage.open(this, p)
            return
        }
        resume(p)
    }

    /** On where [p] stopped: the film from its place, a series on its next episode. */
    private fun resume(p: Pick) {
        val last = store.last(p.key)
        val m = EPISODE.find(last)
        val resume = if (p.isSeries && m != null) {
            if (store.isFinished(last) && store.resumePositionMs(last) <= 0) WatchMarks.next(store, p, last).orEmpty() else last
        } else ""
        MediaSourcePickerActivity.open(this, p, resumeEpisode = resume)
    }

    private fun card(e: WatchHistory.Entry): View {
        val p = e.pick
        val cw = 396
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
        // A soft dark foot so the marks stay readable over a bright picture.
        val foot = View(this)
        foot.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(170, 0, 0, 0), Color.TRANSPARENT)
        poster.addView(foot, ui.fl(ui.match, ui.u(90), Gravity.BOTTOM))
        val marks = if (tab != "done" && tab != "remind") stateOf(e) else null
        val bar = if (tab != "done" && tab != "remind") WatchMarks.add(ui, poster, marks) else null
        Img.load(this, "w780", p.backdrop.ifEmpty { p.poster }, ui.u(cw), img) { ok ->
            if (!ok || bar == null) return@load
            val c = Img.bitmapOf(img)?.let { Fx.accent(it) } ?: 0
            if (c != 0) bar.background = ui.round(Fx.blend(c, Color.WHITE, 0.2f), 3)
        }
        // A series with a new episode out this week, not started yet.
        if (tab == "series") Episodes.recent(p)?.let { r ->
            if (!store.isLeft(p.key) && !SeriesMemory(store).opened(p, r)) {
                val b = ui.text("Yeni bölüm çıktı", 13, C.INK, 800)
                b.background = ui.round(Color.argb(240, 255, 255, 255), D.BADGE)
                b.setPadding(ui.u(9), ui.u(4), ui.u(9), ui.u(4))
                val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
                lp.setMargins(ui.u(10), ui.u(10), 0, 0)
                poster.addView(b, lp)
            }
        }
        // "4K UHD" top right, "TR Dublaj" bottom right, as on the other posters (17 Aralık); not beside
        // an episode label ("2. Sezon 5. Bölüm"), where the two ran into each other, as on Keşfet.
        if (marks?.episode == null) TrMarks.addBadge(ui, poster, p, aboveLine = bar != null)
        val fx = Fx.decorate(ui, poster, D.CARD)
        // The whole name on two lines, not sliding (TV, 16 Aralık).
        val title = ui.text(p.title, 21, C.TEXT2, 600)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        val sub = ui.text(lineOf(e), 16, C.TEXT3, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        // Where the owner is in it, as the bell sees it ("2 bölüm geridesin", "… haber vermiyorum").
        val status = if (tab == "series") SeriesMemory(store).status(p, p.key in batching) else null
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.08f, 30)
            fx(f)
            title.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) showHero(e, poster)
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { play(e, poster) }
        poster.isLongClickable = true
        poster.setOnLongClickListener {
            if (tab == "recent") {
                Dialogs.list(this, p.title, listOf("Film sayfasını aç" to "", "Son baktıklarından çıkar" to "")) { i ->
                    if (i == 0) DetailActivity.open(this, p)
                    else {
                        val old = prefs.recent
                        prefs.recent = old.filter { it.key != p.key }
                        redrawTab()
                        Glass.undo(this, "“${p.title}” çıkarıldı") { prefs.recent = old; redrawTab() }
                    }
                }
                return@setOnLongClickListener true
            }
            if (tab == "list" || tab == "remind") {
                // In Beklediklerim a title may be there as a reminder or from Listem.
                val mine = tab == "list" || !prefs.isReminded(p)
                val first = prefs.listNext == p.key
                val rows = listOf("Film sayfasını aç" to "", (if (mine) "Listemden çıkar" else "Hatırlatmayı kaldır") to "") +
                    (if (mine) listOf((if (first) "Sıradakinden çıkar" else "Sıradaki yap") to "Listemin başında, ana ekranda büyük kartla durur") else emptyList())
                Dialogs.list(this, p.title, rows) { i ->
                    if (i == 0) DetailActivity.open(this, p)
                    else if (i == 2) {
                        prefs.listNext = if (first) "" else p.key
                        prefs.watchlist = prefs.watchlist
                        show()
                        tabBar.findViewWithTag<View>("tab:$tab")?.requestFocus()
                    } else {
                        val back = prefs.keepList()
                        if (mine) prefs.watchlist = prefs.watchlist.filter { it.key != p.key }
                        else prefs.dropReminder(p)
                        redrawTab()
                        if (mine) Glass.undo(this, "“${p.title}” Listem'den çıkarıldı") { back(); redrawTab() }
                    }
                }
                return@setOnLongClickListener true
            }
            // Fixing a wrong record: what was marked by mistake goes back.
            val last = store.last(p.key)
            val finished = last.isNotBlank() && store.isFinished(last)
            // As it is now, for "Geri al".
            val marks = store.snapshot(p.key, last, p.imdbId, "tmdb:${p.id}")
            val seen = p.key in prefs.watched
            val rows = ArrayList<Pair<String, String>>()
            val acts = ArrayList<() -> Unit>()
            fun redraw() {
                entries = history.entries()
                tellMonth()
                buildTabs()
                show()
            }
            fun undo(text: String, back: () -> Unit) = Glass.undo(this, text) {
                marks()
                back()
                redraw()
                tabBar.findViewWithTag<View>("tab:$tab")?.requestFocus()
            }
            var after: (() -> Unit)? = null
            fun add(title: String, sub: String, act: () -> Unit) { rows.add(title to sub); acts.add(act) }
            add("Film sayfasını aç", "") { DetailActivity.open(this, p) }
            if (finished) add("İzlendi işaretini geri al", if (p.isSeries) "Son bölüm izlenmedi sayılır"
                else if (store.placeAside(last) > 0) "Yarım kalanlara döner" else "Bitirdiklerim'den çıkar") {
                store.unfinish(last)
                history.unfinished(p, last)
                if (!p.isSeries) prefs.watched = prefs.watched - p.key
            }
            if (last.isNotBlank() && store.resumePositionMs(last) > 0) add("Baştan başlat", "Kaldığın yer sıfırlanır") { store.clear(last); resume(p) }
            if (!finished) add("İzlendi say", if (p.isSeries) "Son izlediğin bölüm bitti sayılır" else "Bitirdiklerim'e geçer") {
                val key = last.ifBlank { p.imdbId.ifBlank { if (p.id > 0) "tmdb:${p.id}" else "" } }
                if (key.isNotBlank()) {
                    store.finish(key)
                    store.saveLast(p.key, key)
                    history.finished(p, key)
                }
                if (!p.isSeries) prefs.watched = prefs.watched + p.key
                after = {
                    undo("“${p.title}” izlendi sayıldı") {
                        if (key.isNotBlank()) history.unfinished(p, key)
                        history.putBack(e)
                        if (!p.isSeries && !seen) prefs.watched = prefs.watched - p.key
                    }
                }
            }
            if (p.isSeries && last.isNotBlank()) {
                if (store.isLeft(p.key)) add("Bırakmadım, izliyorum", "Yeni bölümlerini yine haber veririm") { store.takeUp(p.key) }
                else add(SeriesMemory.LET_GO, "Haber vermem; izlediğin yer silinmez") { store.letGo(p.key) }
            }
            if (!finished && last.isNotBlank() && !store.isLeft(p.key)) add(Leave.LABEL, "Benzerlerini daha az öneririm; kaldığın yer silinmez") {
                val back = Leave.go(prefs, store, p)
                after = { undo(Leave.line(p), back) }
            }
            add("Listeden kaldır", "Kaldığın yer de silinir") {
                if (last.isNotBlank()) store.clear(last)
                history.remove(p.key)
                after = { undo("“${p.title}” kaldırıldı") { history.putBack(e) } }
            }
            Dialogs.list(this, p.title, rows) { i ->
                acts[i]()
                if (i > 0) redraw()
                after?.invoke()
            }
            true
        }
        col.addView(poster, ui.ll(ui.u(cw), ui.u(cw * 9 / 16)))
        col.addView(title, ui.ll(ui.u(cw), ui.wrap, top = 12))
        col.addView(sub, ui.ll(ui.u(cw), ui.wrap, top = 2))
        if (status != null) {
            val line = ui.text(status, 16, C.TEXT2, 600)
            line.maxLines = 1
            line.ellipsize = TextUtils.TruncateAt.END
            col.addView(line, ui.ll(ui.u(cw), ui.wrap, top = 4))
        }
        // How it was watched last ("1080p FULL HD · TR DUBLAJ"), read off the main thread (17 Aralık).
        val seen = FrameLayout(this)
        seen.visibility = View.GONE
        col.addView(seen, ui.ll(ui.u(cw), ui.wrap, top = 8))
        val last = store.last(p.key)
        if (last.isNotBlank()) looks.execute {
            val s = try { sourceMemory.lastPlayed(last, Long.MAX_VALUE) } catch (_: Exception) { null } ?: return@execute
            val marks = listOfNotNull(QualityBadges.picture(s.tags), QualityBadges.turkish(s.tags.turkish == "Dublaj" && !p.turkishMade, s.tags.turkish == "Altyazılı"))
            if (marks.isEmpty()) return@execute
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                seen.addView(QualityBadges(this, ui, marks, ui.uf(1), 17f, gap = 16f))
                seen.visibility = View.VISIBLE
            }
        }
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 28)
        return col
    }

    override fun leftChanged(p: Pick) {
        entries = history.entries()
        redrawTab()
    }

    /** The tab again after one of its titles went or came back, the remote on its name. */
    private fun redrawTab() {
        buildTabs()
        show()
        tabBar.findViewWithTag<View>("tab:$tab")?.requestFocus()
    }

    /** Series the owner lets pile up ("Biriktir"). */
    private val batching by lazy { prefs.batchSeries }

    private val looks = Workers.single()
    private val sourceMemory by lazy { SourceMemory(applicationContext) }

    /** The chosen title above the grid: its picture behind, its name in its light, what a press does. */
    private fun showHero(e: WatchHistory.Entry, poster: View?) {
        heroPoster = poster
        if (heroFor?.pick?.key == e.pick.key) return
        heroFor = e
        val p = e.pick
        heroPlay.visibility = if (tab == "remind") View.GONE else View.VISIBLE
        // Only a title of the grid has the long-press list ("Seçenekler").
        heroMore.visibility = if (heroPoster != null) View.VISIBLE else View.GONE
        val turns = p.backdrop != backFor
        words.put(wait = turns && p.backdrop.isNotBlank() && back.drawable != null && back.alpha > 0f) { waited -> heroWords(e, waited, turns) }
        if (turns) loadBack(p)
    }

    private val words = Words(::leaveBack) { listOf(heroLabel, heroTitle, heroLogo, heroMeta) }

    /** What the page says about [e], together with its picture. [fresh]: that picture's colour is still to come. */
    private fun heroWords(e: WatchHistory.Entry, waited: Boolean, fresh: Boolean) {
        val p = e.pick
        heroBox.visibility = View.VISIBLE
        // Its year and kind stand under the name: over it where it can be watched, then.
        heroLabel.text = capitals(lineOf(e).takeIf { it != about(p) } ?: when {
            p.provider.isNotBlank() -> TrailerActivity.locative(p.provider)
            tab == "list" -> "Listende"
            else -> "Son baktıkların"
        })
        heroTitle.text = p.title
        heroMeta.removeAllViews()
        if (p.imdb > 0) heroMeta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 20))
        val facts = listOfNotNull(p.year.takeIf { it.isNotBlank() }, p.genreWords(2).takeIf { it.isNotBlank() }).joinToString("  ·  ")
        heroMeta.addView(ui.text(facts, 22, C.TEXT2, 500))
        val played = store.last(p.key).isNotBlank()
        val watch = when {
            tab == "done" -> "Tekrar izle"
            tab == "left" || tab == "series" || played -> "Devam et"
            else -> "İzle"
        }
        // On the list, but only in cinemas or not out yet: that is said (Cinemas).
        HomeLook.forFilm(ui, heroPlay, p, tint, watch)
        // A new title never wears the last one's colour, not even until its picture's comes; the name is fitted with it.
        if (fresh) applyTint(0) else fitHero()
        LogoName.of(this, ui, p, heroTitle, heroLogo, LogoName.Place.LIST, after = if (waited) 0L else LogoName.REST_MS, on = { !isFinishing && heroFor?.pick?.key == p.key }) { fitHero() }
    }

    /** "Detaylar" and "Seçenekler" always stand whole: a long name over them gets smaller (24 Aralık). */
    private fun fitHero() {
        fun gaps(meta: Int, buttons: Int) {
            for ((v, top) in listOf(heroMeta to meta, heroPlay.parent as View to buttons))
                (v.layoutParams as LinearLayout.LayoutParams).topMargin = ui.u(top)
        }
        gaps(16, 30)
        // The largest letters ("Yazı boyu") need the lines closer too.
        HomeLook.fit(heroBox, heroTitle, tint, heroLogo, listOf({ gaps(6, 12) }), first = listOf({ gaps(12, 24) }))
    }

    /** "İzle" above the grid: on where it stopped, or from the sources (a finished film again from the start). */
    private fun heroWatch(e: WatchHistory.Entry) {
        val p = e.pick
        if (tab == "done" || (tab == "list" || tab == "recent") && store.last(p.key).isBlank()) Cinemas.play(this, p)
        else if (tab == "recent") resume(p) else play(e)
    }

    private fun applyTint(c: Int) {
        tint = c
        fitHero()
        HomeLook.stylePlay(ui, heroPlay, c)
        heroLabel.setTextColor(if (c == 0) C.TEXT2 else Fx.blend(c, Color.WHITE, 0.35f))
    }

    /** One picture at a time, a moment after the remote stops (passing cards download nothing). */
    private val pictures = Workers.single()
    private val pictureSoon = android.os.Handler(android.os.Looper.getMainLooper())

    private fun loadBack(p: Pick) {
        val path = p.backdrop
        if (path == backFor) return
        backFor = path
        pictureSoon.removeCallbacksAndMessages(null)
        if (path.isBlank()) return leaveBack()
        val width = resources.displayMetrics.widthPixels
        val size = Img.backdropSize(width)
        val sharp = "https://image.tmdb.org/t/p/$size$path"
        var here = false
        // While the sharp picture is not on disk yet, the card's own (w780, already in memory) stands
        // in behind the page at once; the sharp one then fades in over it (bulanıktan nete).
        if (!Fx.lite && !Net.onDisk(sharp)) Img.anyCached("https://image.tmdb.org/t/p/w780$path")?.let { card ->
            val c = Fx.accent(card)
            words.now { applyTint(c) }
            showBack(card, shade.need(card))
            here = true
        }
        // The page's picture in full (as the other pages' own): downloaded only once the
        // remote has stayed on the title 220 ms, and not at all for a title passed meanwhile.
        pictureSoon.postDelayed({ if (!isFinishing && !isDestroyed && backFor == path) pictures.execute {
            if (backFor != path) return@execute
            val b = Net.bitmap(sharp, width, true) { backFor == path }
                ?: if (size != "w1280" && backFor == path) Net.bitmap("https://image.tmdb.org/t/p/w1280$path", width, true) { backFor == path } else null
            val c = b?.let { Fx.accent(it) } ?: 0
            val need = b?.let { shade.need(it) }
            runOnUiThread {
                if (isFinishing || backFor != path) return@runOnUiThread
                // Not come (no internet): the stand-in and its colour stay; the last title's picture does not.
                if (b == null) {
                    words.now()
                    if (!here) leaveBack()
                    return@runOnUiThread
                }
                words.now { applyTint(c) }
                showBack(b, need)
            }
        } }, 220)
    }

    /** The last title's picture goes: this one has none, or it takes long. */
    private fun leaveBack() {
        back.animate().alpha(0f).setDuration(D.MED).withEndAction { back.setImageDrawable(null) }.start()
        shade.suit(null, D.MED)
    }

    /** [b] behind the page: over the picture there, with no dark moment between; without one, coming up from the dark. */
    private fun showBack(b: Bitmap, need: FloatArray?) {
        shade.suit(need, 500)
        back.animate().cancel()
        if (back.drawable != null && back.alpha > 0f) Fx.fadeIn(back, b, 500)
        else {
            back.alpha = 0f
            back.setImageBitmap(b)
        }
        back.animate().alpha(1f).setDuration(D.SLOW).start()
    }

    override fun onDestroy() {
        words.drop()
        pictureSoon.removeCallbacksAndMessages(null)
        pictures.shutdownNow()
        looks.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
