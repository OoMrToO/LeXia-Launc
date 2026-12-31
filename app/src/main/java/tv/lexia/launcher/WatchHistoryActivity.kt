package tv.lexia.launcher

import android.app.Activity
import android.content.Context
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
import java.util.Calendar
import java.util.Locale

/**
 * Kütüphanem (as Netflix's "My Netflix"): Listem and Hatırlattıkların beside what was watched.
 * İzlediklerim: everything watched in LeXia in three tabs. Yarım kalanlar (a press goes on where
 * it stopped), Diziler (where each series is, the next episode), Bitirdiklerim (with the day).
 * What is under way stands on wide cards with its bar, everything else on posters that open (OpenPoster); over them
 * the month in figures ("6 film izledin, bu ay"). The page is Ayarlar's and Takvim's: menu, name, chips (31 Aralık).
 */
class WatchHistoryActivity : Activity(), Leave.Page {

    companion object {
        /** [tab]: open on that tab ("left": Yarım kalanlar, for the green key); empty for the first one with something in it. */
        fun open(context: Activity, tab: String = "") {
            context.startActivity(Intent(context, WatchHistoryActivity::class.java).putExtra(EXTRA_TAB, tab))
            context.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private const val EXTRA_TAB = "tab"
        /** Four wide cards or six posters to a row, 20 apart, across the page. */
        private const val WIDE = 423
        private const val POSTER = 275
        private const val GAP = 20
        /** "Bu akşam bitir": at most this many minutes left. */
        private const val EVENING = 100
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
    private lateinit var opener: OpenPoster
    /** The figures and Listem's buttons over the cards: they go up with the page. */
    private lateinit var top: LinearLayout
    private lateinit var stats: LinearLayout
    private var month = Month(0, 0, "")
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
        val frame = Layers(this, C.BG)
        frame.clipChildren = false
        frame.ground = ui.ground()
        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        page.setPadding(ui.u(TopMenu.SIDE), ui.u(TopMenu.TOP + TopMenu.HIGH + 34 - TopMenu.LIFT), ui.u(TopMenu.SIDE), 0)
        frame.addView(page, ui.fl(m, m))
        val menu = TopMenu.of(this, ui, TopMenu.LIBRARY)
        frame.addView(menu.view, menu.place())
        menu.givesWay(page)

        val head = ui.hbox()
        head.addView(ui.heading("Kütüphanem", 50))
        summary = ui.text("", 22, C.TEXT2, 600)
        summary.maxLines = 1
        summary.ellipsize = TextUtils.TruncateAt.END
        head.addView(summary, ui.ll(0, w, left = 20, weight = 1f))
        page.addView(head, ui.ll(m, w))
        tabBar = ui.hbox()
        tabBar.clipChildren = false
        tabBar.clipToPadding = false
        page.addView(tabBar, ui.ll(m, w, top = 20))

        grid = ui.vbox()
        grid.clipChildren = false
        grid.clipToPadding = false
        // The room under it lets the last row stand at the top as the others do (RowPage).
        grid.setPadding(ui.u(TopMenu.SIDE), ui.u(24), ui.u(TopMenu.SIDE), ui.u(330))
        top = ui.vbox()
        top.clipChildren = false
        top.clipToPadding = false
        stats = ui.hbox()
        top.addView(stats, ui.ll(m, ui.u(124), bottom = 38))
        sifts = ui.hbox()
        sifts.clipChildren = false
        sifts.clipToPadding = false
        sifts.visibility = View.GONE
        top.addView(sifts, ui.ll(w, w, bottom = 36))
        grid.addView(top, ui.ll(m, w))
        val scroll = RowPage(this, ui.u(24))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.addView(grid, FrameLayout.LayoutParams(m, w))
        // As wide as the screen: at the page's edge the first card's light was cut off (25 Aralık).
        val below = FrameLayout(this)
        below.addView(scroll, ui.fl(m, m))
        page.addView(below, ui.ll(m, 0, top = 8, left = -TopMenu.SIDE, right = -TopMenu.SIDE, weight = 1f))
        Hall(page, grid)
        opener = OpenPoster(this, ui, below, prefs, HeroWeb(this, FrameLayout(this)))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        later = LaterCards(frame)
        later.busy = { opener.moving }
        Sound.attach(this)
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()
    }

    override fun onPause() {
        super.onPause()
        opener.shut()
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
            val counted = monthOf(list)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                entries = list
                // The first tab with something in it: what was left half way, else Listem.
                if (tab.isEmpty()) tab = if (leftOff().isNotEmpty()) "left" else if (prefs.watchlist.isNotEmpty()) "list" else "left"
                tell(counted)
                val spot = FocusKeep.save(this)
                buildTabs()
                show()
                if (spot != null && !later.until { FocusKeep.restore(this, spot) }) FocusKeep.first(grid)
            }
        }.start()
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** What this month brought ("6 film, 14 bölüm") and [line], the journey in a few words. */
    private class Month(val films: Int, val episodes: Int, val line: String)

    private fun monthOf(entries: List<WatchHistory.Entry>): Month {
        val start = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        val month = history.finishes().filter { it.at >= start }
        val episodes = month.count { EPISODE.containsMatchIn(it.mediaKey) }
        return Month(month.size - episodes, episodes, journey(entries))
    }

    private fun tell(m: Month) {
        month = m
        summary.text = m.line
    }

    /** The four figures over the cards; none while the library is empty, nor over Listem's own buttons. */
    private fun buildStats() {
        stats.removeAllViews()
        val list = prefs.watchlist.size
        if (tab == "list" || entries.isEmpty() && list == 0) {
            stats.visibility = View.GONE
            return
        }
        stats.visibility = View.VISIBLE
        for ((i, one) in listOf(
            month.films to "film izledin, bu ay", month.episodes to "bölüm izledin, bu ay",
            leftOff().size to "yarım kalan", list to "yapım Listemde"
        ).withIndex()) {
            val box = ui.vbox()
            box.gravity = Gravity.CENTER_VERTICAL
            box.setPadding(ui.u(30), 0, ui.u(20), 0)
            box.background = ui.round(C.SURFACE, 26, 1, C.LINE)
            val n = ui.text(many(one.first), 44, C.LIME, 800)
            n.letterSpacing = -0.04f
            n.includeFontPadding = false
            box.addView(n)
            box.addView(ui.text(one.second, 20, C.TEXT2, 600).apply { maxLines = 1 }, ui.ll(ui.wrap, ui.wrap, top = 2))
            stats.addView(box, ui.ll(0, ui.match, left = if (i == 0) 0 else GAP, weight = 1f))
        }
    }

    private fun many(n: Int) = String.format(tr, "%,d", n)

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
            val m = monthOf(list)
            runOnUiThread { if (!isFinishing && entries === list) { tell(m); buildStats() } }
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
     * Hatırlatılacaklar: what was asked to be reminded of, and Listem's titles not out yet (not in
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
            val b = HomeLook.chip(ui, if (count > 0) "$label  ·  $count" else label, tab == value)
            b.tag = "tab:$value"
            b.setOnClickListener {
                if (tab == value) return@setOnClickListener
                fun place(t: String) = (0 until tabBar.childCount).indexOfFirst { tabBar.getChildAt(it).tag == "tab:$t" }
                val way = place(value).compareTo(place(tab))
                tab = value
                buildTabs()
                TabFlow.turn(grid, way, keep = 1) { show() }
                tabBar.findViewWithTag<View>("tab:$value")?.requestFocus()
            }
            tabBar.addView(b, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10))
        }
        add("Listem", "list", prefs.watchlist.size)
        add("Yarım kalanlar", "left", leftOff().size)
        add("Diziler", "series", series().size)
        add("Bitirdiklerim", "done", finished().size)
        add("Hatırlatılacaklar", "remind", reminded().size)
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
        fun chip(id: String, label: String, on: Boolean, opens: Boolean = false, press: () -> Unit) {
            val b = HomeLook.chip(ui, label, on, opens = opens)
            b.tag = "sift:$id"
            b.id = View.generateViewId()
            b.setOnClickListener { press() }
            sifts.addView(b, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 10))
        }
        fun set(id: String, s: ListSift) {
            sift = s
            prefs.listSift = s.text()
            show()
            (sifts.findViewWithTag<View>("sift:$id") ?: sifts.getChildAt(0))?.requestFocus()
        }
        chip("kind", when (sift.kind) { "movie" -> "Film"; "tv" -> "Dizi"; else -> "Film ve dizi" }, sift.kind.isNotEmpty(), opens = true) {
            Dialogs.chooseOne(this, "Ne gösterilsin?", ListSift.KINDS.map { it.second }, ListSift.KINDS.indexOfFirst { it.first == sift.kind }) { i ->
                set("kind", sift.copy(kind = ListSift.KINDS[i].first))
            }
        }
        chip("genre", genreWord(sift.genre).ifEmpty { "Tür" }, sift.genre.isNotEmpty(), opens = true) {
            val genres = sift.genres(all)
            Dialogs.list(this, "Tür", listOf("Hepsi" to "") + genres.map { (g, n) -> genreWord(g) to "$n" },
                current = genres.indexOfFirst { it.first == sift.genre } + 1) { i ->
                set("genre", sift.copy(genre = if (i == 0) "" else genres[i - 1].first))
            }
        }
        chip("short", "90 dk altı", sift.short) { set("short", sift.copy(short = !sift.short)) }
        chip("order", if (sift.order.isEmpty()) "Sırala" else ListSift.ORDERS.first { it.first == sift.order }.second, sift.order.isNotEmpty(), opens = true) {
            Dialogs.chooseOne(this, "Sırala", ListSift.ORDERS.map { it.second }, ListSift.ORDERS.indexOfFirst { it.first == sift.order }) { i ->
                set("order", sift.copy(order = ListSift.ORDERS[i].first))
            }
        }
        if (sift.any) chip("clear", "Temizle", false) { set("kind", ListSift()) }
    }

    private fun show() {
        later.clear()
        opener.shut()
        grid.removeViews(1, grid.childCount - 1)
        buildStats()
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
            grid.addView(ui.emptyState(icon, title, hint), ui.ll(ui.match, ui.wrap, top = 40))
            return
        }
        // What is nearly over first, under its own name: "Bu akşam bitir" (31 Aralık).
        tonight = if (tab == "left") tonight(list) else emptyList()
        val cols = if (tonight.isEmpty()) rows(list, tab, first = 2) else {
            fun name(s: String) = grid.addView(ui.heading(s, 40), ui.ll(ui.wrap, ui.wrap, bottom = 16))
            name("Bu akşam bitir")
            val n = rows(tonight, tab, first = 2)
            val rest = list - tonight.toSet()
            if (rest.isNotEmpty()) {
                name("Yarım kalanlar")
                rows(rest, tab, first = 1)
            }
            n
        }
        // From half watched films on to what waits in Listem, on the same page.
        val listed = if (tab == "left") prefs.watchlist else emptyList()
        // (Behind the rows of the first ones still to come.)
        if (listed.isNotEmpty()) later.last(grid) {
            grid.addView(ui.headed("Listem", "${many(listed.size)} yapım", 50), ui.ll(ui.match, ui.wrap, top = 22, bottom = 22))
            rows(listed.map { WatchHistory.Entry(it, 0L, 0L) }, "list", first = 1)
        }
        // ▼ from Listem's buttons comes to the first card, ▲ from the first row's left ones back to them.
        (grid.getChildAt(1) as? LinearLayout)?.let { row0 ->
            for (i in 0 until minOf(cols, row0.childCount)) (row0.getChildAt(i) as? LinearLayout)?.getChildAt(0)?.let { card ->
                if (card.id == View.NO_ID) card.id = View.generateViewId()
                if (sifts.childCount > 0) card.nextFocusUpId = sifts.getChildAt(0).id
                if (i == 0) for (k in 0 until sifts.childCount) sifts.getChildAt(k).nextFocusDownId = card.id
            }
        }
    }

    /** [list] as rows of [kind]'s cards, the [first] ones now, the rest as the remote comes. Returns how many a row holds. */
    private fun rows(list: List<WatchHistory.Entry>, kind: String, first: Int): Int {
        val cols = if (isWide(kind)) 4 else 6
        var row: LinearLayout? = null
        fun add(i: Int, e: WatchHistory.Entry) {
            if (i % cols == 0) row = ui.posterRow().also {
                it.clipChildren = false
                it.clipToPadding = false
                grid.addView(it, ui.ll(ui.match, ui.wrap, bottom = 34))
            }
            row!!.addView(card(e, kind, last = i % cols == cols - 1))
        }
        list.forEachIndexed { i, e -> if (i < first * cols) add(i, e) else later.rows(grid, ahead = 2, resting = Int.MAX_VALUE) { add(i, e) } }
        return cols
    }

    private var tonight: List<WatchHistory.Entry> = emptyList()

    /** The half watched films that end within the evening, the least left first; one row of them. */
    private fun tonight(list: List<WatchHistory.Entry>) = list.map { it to minutesLeft(it) }.filter { it.second in 1..EVENING }.sortedBy { it.second }.take(4).map { it.first }

    /** Minutes of [e] still to watch; 0 when it is not known. */
    private fun minutesLeft(e: WatchHistory.Entry): Int {
        val key = store.last(e.pick.key)
        val at = store.resumePositionMs(key)
        val all = store.durationMs(key)
        return if (at <= 0 || all <= at) 0 else ((all - at) / 60_000L).coerceAtLeast(1).toInt()
    }

    /** What is under way stands wide, with its bar. */
    private fun isWide(kind: String) = kind == "left" || kind == "series"

    /** "42 dk kaldı", "2. Sezon 5. Bölüm · 20 dk kaldı", "Sırada: 2. Sezon 6. Bölüm", "12 Kasım'da izledin". */
    private fun about(p: Pick) = listOfNotNull(p.year.takeIf { it.isNotBlank() }, if (p.isSeries) "Dizi" else p.genres.firstOrNull()?.let(::genreWord)).joinToString("  ·  ")

    /** "12 Kasım'da izledin"; with its year once that is over: "12 Kasım 2025'te izledin". */
    private fun finishedLine(at: Long): String {
        val year = Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.YEAR)
        val old = year != Calendar.getInstance().get(Calendar.YEAR)
        val day = java.text.SimpleDateFormat(if (old) "d MMMM yyyy" else "d MMMM", tr).format(java.util.Date(at))
        return day + (if (old) PersonActivity.yearIn("$year") else suffix(at)) + " izledin"
    }

    private fun lineOf(e: WatchHistory.Entry, kind: String): String {
        val last = store.last(e.pick.key)
        fun left(key: String): String? {
            val pos = store.resumePositionMs(key)
            val dur = store.durationMs(key)
            if (pos <= 0 || dur <= pos) return null
            val minutes = ((dur - pos) / 60_000L).coerceAtLeast(1)
            return "${lengthText(minutes.toInt())} kaldı"
        }
        return when (kind) {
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
            else -> if (e in tonight) "Bitmesine ${lengthText(minutesLeft(e))}" else left(last) ?: ""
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
    private fun play(e: WatchHistory.Entry, kind: String, card: View) {
        val p = e.pick
        if (kind == "done" || kind == "remind" || kind == "recent" || kind == "list" && store.last(p.key).isBlank()) {
            DetailActivity.grow(this, p, opener.open ?: card)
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

    private fun card(e: WatchHistory.Entry, kind: String, last: Boolean): View {
        val p = e.pick
        val wide = isWide(kind)
        val cw = if (wide) WIDE else POSTER
        val high = if (wide) WIDE * 9 / 16 else POSTER * 3 / 2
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
        val marks = if (kind != "done" && kind != "remind") stateOf(e) else null
        val bar = if (kind != "done" && kind != "remind") WatchMarks.add(ui, poster, marks) else null
        if (wide || p.poster.isEmpty()) Img.load(this, "w780", p.backdrop.ifEmpty { p.poster }, ui.u(cw), img)
        else Img.poster(this, ui, p, ui.u(cw), img)
        if (!wide) Badges.score(ui, poster, p)
        if (kind == "list" && prefs.listNext == p.key) Badges.tag(ui, poster, "Sıradaki")
        // A series with a new episode out this week, not started yet.
        if (kind == "series") Episodes.recent(p)?.let { r ->
            if (!store.isLeft(p.key) && !SeriesMemory(store).opened(p, r)) {
                Badges.tag(ui, poster, "Yeni bölüm çıktı", top = true)
            }
        }
        // "4K UHD" top right, "TR Dublaj" bottom right, as on the other posters (17 Aralık); not beside
        // an episode label ("2. Sezon 5. Bölüm"), where the two ran into each other, as on Keşfet.
        if (marks?.episode == null) TrMarks.addBadge(ui, poster, p, aboveLine = bar != null)
        val fx = Fx.decorate(ui, poster, D.CARD)
        val title = ui.text(p.title, 21, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val sub = ui.text(lineOf(e, kind), 17, C.TEXT2, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        // Where the owner is in it, as the bell sees it ("2 bölüm geridesin", "… haber vermiyorum").
        val status = if (kind == "series") SeriesMemory(store).status(p, p.key in batching) else null
        poster.setOnFocusChangeListener { _, f ->
            ui.lift(poster, f, 1.05f, 30)
            fx(f)
            if (!f) opener.leave(poster) else if (!wide) opener.rest(poster, p)
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { play(e, kind, poster) }
        poster.isLongClickable = true
        poster.setOnLongClickListener {
            if (kind == "recent") {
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
            if (kind == "list" || kind == "remind") {
                // In Hatırlatılacaklar a title may be there as a reminder or from Listem.
                val mine = kind == "list" || !prefs.isReminded(p)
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
        col.addView(poster, ui.ll(ui.u(cw), ui.u(high)))
        Badges.caption(ui, col, cw, title, sub)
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
        val played = store.last(p.key)
        if (played.isNotBlank()) looks.execute {
            val s = try { sourceMemory.lastPlayed(played, Long.MAX_VALUE) } catch (_: Exception) { null } ?: return@execute
            val marks = listOfNotNull(QualityBadges.picture(s.tags), QualityBadges.turkish(s.tags.turkish == "Dublaj" && !p.turkishMade, s.tags.turkish == "Altyazılı"))
            if (marks.isEmpty()) return@execute
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                seen.addView(QualityBadges(this, ui, marks, ui.uf(1), 17f, gap = 16f))
                seen.visibility = View.VISIBLE
            }
        }
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = if (last) 0 else GAP)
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

    override fun onDestroy() {
        opener.release()
        looks.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
