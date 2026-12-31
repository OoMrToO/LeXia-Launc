package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The next sixty days in one place: films coming to Turkish cinemas, coming out digitally and new
 * episodes of series (31 Aralık): the fourteen days as tiles, chips to narrow the list (Seninkiler, Sinema, Dijital, a
 * platform), then shelves of posters by when they come, each with its day in lime; the last seven days' "Kaçırdıkların"
 * after the nearest ones. A poster the remote rests on opens and plays its trailer ([OpenPoster]); OK held on it:
 * "Hatırlat", "Fragman". The month view lays the same dates out as a calendar.
 */
class CalendarActivity : Activity() {

    /** [kind]: "cinema", "digital" or "episode"; [where] the platforms it comes to. */
    internal class Item(
        val pick: Pick, val date: String, val line: String, val mine: Boolean,
        val kind: String, val where: List<String>
    )

    internal companion object {
        private const val DAY_HIGH = 104
        /** Six posters from edge to edge. */
        private const val CARD = 275
        private const val MISSED = "Kaçırdıkların"

        fun open(a: Activity) {
            a.startActivity(android.content.Intent(a, CalendarActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /**
         * Films coming to Turkish cinemas, coming out digitally and new episodes, the last seven days
         * and the next fourteen, from the saved film list.
         */
        fun gather(ctx: android.content.Context): List<Item> {
            val prefs = Prefs(ctx)
            val out = ArrayList<Item>()
            val o = try {
                PickFile.json(ctx) ?: return out
            } catch (e: Exception) {
                return out
            }
            Remote.loadSaved(ctx)
            val reminded = prefs.allReminders.map { it.key }.toSet()
            val listedFilms = prefs.watchlist.map { it.key }.toSet()
            // A film watched (or begun) is neither coming nor missed.
            val store = MediaPlaybackStore(ctx)
            val watched = prefs.watched
            fun seenFilm(p: Pick) = p.key in watched || store.isBegun(p.key)
            val seen = HashSet<String>()
            // In cinemas: coming soon, and out in the last week.
            for (name in listOf("soon", "cinema")) {
                val a = o.optJSONArray(name)
                for (p in Pick.all(a)) {
                    val d = Episodes.daysUntil(p.release) ?: continue
                    if (d !in -7..60 || p.backdrop.isEmpty() || Remote.isHidden(p) || seenFilm(p) || !seen.add("c:" + p.key)) continue
                    val mine = p.key in reminded || p.key in listedFilms
                    val what = if (d < 0) "Vizyona girdi" else "Vizyona giriyor"
                    out.add(Item(p, p.release, if (p.key in reminded && d >= 0) "$what  ·  Hatırlatılacak" else what, mine, "cinema", emptyList()))
                }
            }
            // Coming out digitally in Turkey (to rent, buy or stream); the platform when it is known.
            val dig = o.optJSONArray("digital")
            for (p in Pick.all(dig)) {
                val d = Episodes.daysUntil(p.digital) ?: continue
                if (d !in -7..45 || p.backdrop.isEmpty() || Remote.isHidden(p) || seenFilm(p)) continue
                val whereNames = PlatformCatalog.validNames(p.where)
                val where = if (whereNames.isNotEmpty()) "Dijitalde  ·  " + whereNames.joinToString(", ") else "Dijital çıkış"
                out.add(Item(p, p.digital, where, p.key in reminded || p.key in listedFilms, "digital", whereNames))
            }
            // Series: yours (watched in LeXia, or in Listem) wherever their days are known from, then the day's list.
            Episodes.load(o)
            SeasonWatch.load(ctx)
            fun where(p: Pick) = PlatformCatalog.validNames(listOfNotNull(p.provider.takeIf { it.isNotEmpty() }) + p.where)
            val episodes = ComingEpisodes(o, prefs, WatchHistory(ctx).entries().map { it.pick }, store)
            for (e in episodes.coming(14, 60)) {
                // Whose it is stands beside the episode; the card's one line has room for the short of it only.
                val whose = if (e.listed) "Listem'de" else if (e.mine) "İzliyorsun" else ""
                val which = when {
                    e.next.kind == "finale" -> "Sezon finali" + if (e.next.season > 0) "  ·  ${e.next.season}. sezon" else ""
                    e.next.kind == "premiere" -> "Yeni sezon" + if (e.next.season > 0) "  ·  ${e.next.season}. sezon başlıyor" else ""
                    e.next.season > 0 && e.next.episode > 0 -> if (whose.isNotEmpty()) "S${e.next.season} · B${e.next.episode}  ·  $whose" else "${e.next.season}. sezon ${e.next.episode}. bölüm"
                    else -> if (whose.isNotEmpty()) "Yeni bölüm  ·  $whose" else "Yeni bölüm"
                }
                out.add(Item(e.pick, e.next.date, which, e.mine, "episode", where(e.pick)))
            }
            // Out and not watched: "Kaçırdıkların" (only films were there, 23 Aralık).
            for (e in episodes.missed()) {
                val which = if (e.waiting > 1) "${e.waiting} bölüm seni bekliyor" else Ep.of(e.next)?.label ?: "Yeni bölüm"
                out.add(Item(e.pick, e.next.date, which, true, "episode", where(e.pick)))
            }
            out.removeAll { it.pick.backdrop.isEmpty() && it.pick.poster.isEmpty() }
            // Your own (watched, Listem, reminders) first within a day.
            return out.sortedWith(compareBy({ it.date }, { if (it.mine) 0 else 1 }))
        }
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private val tr = Locale("tr", "TR")
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var opener: OpenPoster
    private lateinit var strip: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var monthBtn: FrameLayout
    private lateinit var scroll: GlidePage
    private lateinit var col: LinearLayout
    private lateinit var month: GlidePage
    private lateinit var monthGrid: LinearLayout

    private var all: List<Item> = emptyList()
    private var current: Item? = null
    /** The chip chosen: "" all, "mine", "cinema", "digital", "episode" or a platform's name. */
    private var filter = ""
    private var monthOn = false
    /** The filter changed in the month: the list is still the last one's. */
    private var listStale = false
    /** Each day's first card in the list, to go to it from the strip or the month. */
    private val dayRows = HashMap<String, View>()
    private val dayChips = HashMap<String, TextView>()
    private var chosenDay = ""

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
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
        val menu = TopMenu.of(this, ui)
        frame.addView(menu.view, menu.place())
        menu.givesWay(page)

        // The page's name, and the month view at the line's end.
        val top = ui.hbox()
        top.gravity = Gravity.CENTER_VERTICAL
        top.clipChildren = false
        top.addView(ui.headed("Takvim", "Önümüzdeki 60 gün", 50), ui.ll(0, w, weight = 1f))
        monthBtn = FrameLayout(this)
        monthBtn.clipChildren = false
        top.addView(monthBtn, ui.ll(w, ui.u(HomeLook.CHIP)))
        page.addView(top, ui.ll(m, w))

        strip = ui.hbox()
        strip.clipChildren = false
        strip.clipToPadding = false
        page.addView(strip, ui.ll(m, ui.u(DAY_HIGH), top = 22))
        chips = ui.hbox()
        chips.clipChildren = false
        chips.clipToPadding = false
        val chipScroll = GlideRow(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.clipChildren = false
        chipScroll.clipToPadding = false
        chipScroll.addView(chips)
        page.addView(chipScroll, ui.ll(m, w, top = 22))

        // Below: the shelves (or the month), as wide as the screen; what scrolls up is cut at their top.
        val clip = FrameLayout(this)
        val below = FrameLayout(this)
        scroll = RowPage(this, ui.u(20))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = true
        scroll.clipToPadding = false
        col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        col.setPadding(0, ui.u(24), 0, ui.u(120))
        scroll.addView(col)
        below.addView(scroll, ui.fl(m, m))
        month = GlidePage(this)
        month.isFocusable = false
        month.isVerticalScrollBarEnabled = false
        month.visibility = View.GONE
        monthGrid = ui.vbox()
        monthGrid.setPadding(ui.u(TopMenu.SIDE), ui.u(24), ui.u(TopMenu.SIDE - 10), ui.u(80))
        month.addView(monthGrid)
        below.addView(month, ui.fl(m, m))
        clip.addView(below, ui.fl(m, m))
        page.addView(clip, ui.ll(m, 0, weight = 1f, top = 8, left = -TopMenu.SIDE, right = -TopMenu.SIDE))
        Hall(page, col)
        opener = OpenPoster(this, ui, below, prefs, HeroWeb(this, FrameLayout(this)))

        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        frame.alpha = 0f
        // The film list and the watch records read off the main thread.
        PickFile.loadAway(this, { items() }) { got ->
            all = got
            buildStrip()
            buildChips()
            val first = buildList()
            first?.requestFocus()
            if (current == null) firstItem?.let { on(it) }
            frame.animate().alpha(1f).setDuration(D.MED).start()
        }
    }

    override fun onPause() {
        super.onPause()
        opener.shut()
    }

    override fun onResume() {
        super.onResume()
        if (all.isNotEmpty() && MediaPlaybackStore.changes != seenChanges) {
            seenChanges = MediaPlaybackStore.changes
            PickFile.loadAway(this, { items() }) { watchedSince(it) }
        }
        // Back on the poster it stood on: it opens again.
        cards.firstOrNull { it.second.isFocused }?.let { (item, card) -> opener.rest(card, item.pick) }
    }

    private var seenChanges = MediaPlaybackStore.changes

    /**
     * Back from the player: what was watched since has left the list, or moved on to its next episode ([got]). The
     * remote stays where it was: on a button, on the same title, else on the card that took its place.
     */
    private fun watchedSince(got: List<Item>) {
        val was = current
        val inList = col.hasFocus()
        val inMonth = month.hasFocus()
        val at = cards.indexOfFirst { it.first === was }
        all = got
        buildStrip()
        buildChips()
        buildList()
        if (monthOn) buildMonth(focus = inMonth)
        if (monthOn || cards.isEmpty()) return
        val same = cards.firstOrNull { it.first.pick.key == was?.pick?.key && it.first.kind == was.kind } ?: cards[at.coerceIn(0, cards.size - 1)]
        if (inList) same.second.requestFocus() else on(same.first)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        opener.release()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // The month view goes back to the list first.
        if (monthOn) {
            showMonth(false)
            // On the day it stood on in the month.
            if (chosenDay in dayRows) jumpTo(chosenDay) else monthBtn.getChildAt(0)?.requestFocus()
            return
        }
        super.onBackPressed()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    // ---------- What is coming ----------

    private fun items(): List<Item> = gather(this)

    private fun passes(item: Item): Boolean = when (filter) {
        "" -> true
        "mine" -> item.mine
        "cinema", "digital", "episode" -> item.kind == filter
        else -> filter in item.where
    }

    // ---------- The strip, the chips ----------

    /** The fourteen days from today: the short day name, the date, a dot where something comes. */
    private fun buildStrip() {
        strip.removeAllViews()
        dayChips.clear()
        val c = Calendar.getInstance()
        val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayName = SimpleDateFormat("EEE", tr)
        val dates = all.filter { passes(it) }.map { it.date }.toSet()
        for (i in 0 until 14) {
            val date = iso.format(c.time)
            val has = date in dates
            val name = if (i == 0) "Bugün" else dayName.format(c.time).replace(".", "").replaceFirstChar { it.titlecase(tr) }
            // The day's number large, its name small under it.
            val words = android.text.SpannableStringBuilder()
            words.append(c.get(Calendar.DAY_OF_MONTH).toString(), android.text.style.RelativeSizeSpan(1.72f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            words.append("\n")
            words.append(name)
            val chip = ui.text(words, 18, if (has) C.TEXT else C.TEXT3, 700)
            chip.gravity = Gravity.CENTER
            chip.setLineSpacing(0f, 0.94f)
            chip.includeFontPadding = false
            chip.isFocusable = has
            chip.isClickable = has
            chip.setOnFocusChangeListener { _, f ->
                styleDay(chip, date, f)
                ui.lift(chip, f, 1.05f, 16)
            }
            chip.setOnClickListener {
                if (monthOn) showMonth(false)
                jumpTo(date)
            }
            dayChips[date] = chip
            strip.addView(chip, ui.ll(0, ui.match, left = if (i == 0) 0 else 12, weight = 1f))
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        styleDays()
    }

    private fun styleDay(chip: TextView, date: String, focused: Boolean) {
        val on = date == chosenDay
        val has = chip.isFocusable
        // Dark tiles; the chosen card's day lime, a white ring under the remote; a day with nothing only stands there.
        chip.background = if (on) ui.round(C.LIME, 20) else ui.round(if (has) C.SURFACE else Color.argb(6, 255, 255, 255), 20, 1, C.LINE)
        chip.foreground = if (focused) HomeLook.Ring(ui, 20) else null
        chip.setTextColor(if (on) C.ON_LIME else if (has) C.TEXT else Color.argb(80, 255, 255, 255))
    }

    private fun styleDays() {
        for ((d, chip) in dayChips) styleDay(chip, d, chip.isFocused)
    }

    /** Tümü, Seninkiler, Sinema, Dijital, Yeni bölüm, the platforms that come up; and the month view. */
    private fun buildChips() {
        chips.removeAllViews()
        val platforms = all.flatMap { it.where }.filter { PlatformCatalog.valid(it) }.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.map { it.key }.take(5)
        val options = listOf("" to "Tümü", "mine" to "Seninkiler", "cinema" to "Sinema", "digital" to "Dijital", "episode" to "Yeni bölüm") +
            platforms.map { it to it }
        for ((value, label) in options) {
            if (value.isNotEmpty() && value != "mine" && all.none { it.kind == value || value in it.where }) continue
            val chip = HomeLook.chip(ui, label, filter == value)
            chip.setOnClickListener {
                if (filter == value) return@setOnClickListener
                filter = value
                buildChips()
                buildStrip()
                // The month keeps the remote on the chip; the list behind it follows when it is back.
                if (monthOn) { listStale = true; buildMonth(focus = false) } else buildList()
                chips.findViewWithTag<View>("chip:$value")?.requestFocus()
            }
            chip.tag = "chip:$value"
            chips.addView(chip, ui.ll(ui.wrap, ui.u(HomeLook.CHIP), right = 12))
        }
        val was = monthBtn.hasFocus()
        monthBtn.removeAllViews()
        val b = HomeLook.chip(ui, if (monthOn) "Gün gün" else "Ay görünümü", false)
        b.tag = "chip:month"
        b.setOnClickListener {
            showMonth(!monthOn)
            monthBtn.getChildAt(0)?.requestFocus()
        }
        monthBtn.addView(b, ui.fl(ui.wrap, ui.u(HomeLook.CHIP)))
        if (was) b.requestFocus()
    }

    // ---------- The list ----------

    /** A shelf for what comes near and one for each time after it, "Kaçırdıkların" second; returns the first card. */
    private fun buildList(): View? {
        opener.shut()
        firstItem = null
        cards.clear()
        col.removeAllViews()
        dayRows.clear()
        val w = ui.wrap
        val shown = all.filter { passes(it) }
        val missed = shown.filter { (Episodes.daysUntil(it.date) ?: 0) < 0 }.sortedByDescending { it.date }.sortedBy { if (it.kind == "episode") 0 else 1 }
        val shelves = ArrayList(shown.filter { (Episodes.daysUntil(it.date) ?: 0) >= 0 }.sortedBy { it.date }.groupBy { shelfOf(it.date) }.toList())
        // What was missed after the nearest ones, not over them: the page opens on what is coming.
        if (missed.isNotEmpty()) shelves.add(minOf(1, shelves.size), MISSED to missed)
        var first: View? = null
        for ((name, list) in shelves) {
            val beside = if (name == MISSED) "Son 7 günde çıkanlar" else "${list.size} yapım"
            col.addView(ui.headed(name, beside, 46), ui.ll(w, w, left = TopMenu.SIDE, top = if (col.childCount == 0) 0 else 26))
            val card = addRow(list)
            if (first == null) first = card
        }
        if (cards.isNotEmpty()) col.addView(ui.text("Hatırlatmak ya da fragmanını açmak için OK'e basılı tut", 18, C.TEXT3, 600), ui.ll(w, w, left = TopMenu.SIDE, top = 24))
        if (shown.isEmpty()) {
            val e = ui.emptyState(R.drawable.ic_calendar, if (filter.isEmpty()) "Önümüzdeki 60 günde bir şey görünmüyor" else "Bu seçimde bir şey yok",
                "Yakında vizyona girecek ve dijitale çıkacak filmler, yeni bölümler burada görünür. " +
                    "İzlediğin ve Listem'e eklediğin dizilerin bölüm günleri buraya gelir.")
            col.addView(e, ui.ll(ui.match, w, top = 40))
        }
        scroll.scrollTo(0, 0)
        return first
    }

    /** "Bugün", "Bu hafta", "Bu hafta sonu", "Gelecek hafta", then the month by name ("Şubat"). */
    private fun shelfOf(date: String): String {
        val n = Episodes.daysUntil(date) ?: 0
        if (n <= 0) return "Bugün"
        // Monday 0 … Sunday 6.
        val today = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
        val at = today + n
        return when {
            at in 4..6 -> "Bu hafta sonu"
            at < 7 -> "Bu hafta"
            at < 14 -> "Gelecek hafta"
            else -> try {
                SimpleDateFormat("LLLL", tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!).replaceFirstChar { it.titlecase(tr) }
            } catch (e: Exception) { "Daha sonra" }
        }
    }

    /** One shelf of posters; returns its first card. */
    private fun addRow(list: List<Item>): View? {
        val row = ui.posterRow()
        row.clipChildren = false
        row.clipToPadding = false
        var first: View? = null
        for (it in list) {
            val card = card(it)
            row.addView(card)
            if (first == null) first = (card as ViewGroupLike).focusable
        }
        val hs = GlideRow(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.overScrollMode = View.OVER_SCROLL_NEVER
        hs.clipChildren = false
        hs.clipToPadding = false
        hs.setPadding(ui.u(TopMenu.SIDE), ui.u(22), ui.u(TopMenu.SIDE), ui.u(14))
        hs.addView(row)
        col.addView(hs, ui.ll(ui.match, ui.wrap))
        return first
    }

    /** The remote on [date]'s first card; its shelf comes with it. */
    private fun jumpTo(date: String) {
        val card = dayRows[date] ?: return
        card.post { card.requestFocus() }
    }

    /** The column a card sits in, and the part that takes focus. */
    private class ViewGroupLike(ctx: android.content.Context, val focusable: View) : LinearLayout(ctx)

    /** The first card the list drew. */
    private var firstItem: Item? = null
    /** Every card of the list with what it is, in order. */
    private val cards = ArrayList<Pair<Item, View>>()

    /** A card: the poster, its score, its day in lime ("27 Kasım"), its name and what comes. */
    private fun card(item: Item): View {
        if (firstItem == null) firstItem = item
        val p = item.pick
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        cards.add(item to card)
        if ((Episodes.daysUntil(item.date) ?: 0) >= 0) dayRows.getOrPut(item.date) { card }
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        if (p.poster.isNotEmpty()) Img.poster(this, ui, p, ui.u(CARD), img) else Img.load(this, "w780", p.backdrop, ui.u(CARD), img)
        Badges.score(ui, card, p)
        Badges.tag(ui, card, shortDate(item.date))
        if (marked(p)) Badges.corner(ui, card, if (p.isSeries) R.drawable.ic_bookmark_on else R.drawable.ic_bell, C.LIME)
        val fx = Fx.decorate(ui, card, D.CARD)
        val col = ViewGroupLike(this, card)
        col.orientation = LinearLayout.VERTICAL
        col.clipChildren = false
        val title = ui.text(p.title, 20, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val line = ui.text(item.line, 17, C.TEXT2, if (item.mine) 700 else 500)
        line.maxLines = 1
        line.ellipsize = TextUtils.TruncateAt.END
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.05f, 30)
            fx(f)
            if (f) {
                on(item)
                opener.rest(v, p)
            } else opener.leave(v)
        }
        card.setTag(R.id.lexia_pick, p)
        card.setOnClickListener { DetailActivity.grow(this, p, opener.open ?: card) }
        card.setOnLongClickListener { hold(item, card); true }
        col.addView(card, ui.ll(ui.u(CARD), ui.u(CARD * 3 / 2)))
        Badges.caption(ui, col, CARD, title, line)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        return col
    }

    /** "27 Kasım". */
    private fun shortDate(date: String): String = try {
        SimpleDateFormat("d MMMM", tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!)
    } catch (e: Exception) {
        ""
    }

    // ---------- The month ----------

    private fun showMonth(on: Boolean) {
        monthOn = on
        if (on) buildMonth()
        else if (listStale) { listStale = false; buildList() }
        if (on) opener.shut()
        month.visibility = if (on) View.VISIBLE else View.GONE
        scroll.visibility = if (on) View.GONE else View.VISIBLE
        buildChips()
    }

    /**
     * The month as a calendar: seven columns, Monday first; a day with something coming shows its
     * first picture and how many more. OK on a day opens the list at that day.
     */
    private fun buildMonth(focus: Boolean = true) {
        monthGrid.removeAllViews()
        val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val byDate = all.filter { passes(it) }.groupBy { it.date }
        val c = Calendar.getInstance()
        c.set(Calendar.DAY_OF_MONTH, 1)
        val title = ui.headed(SimpleDateFormat("LLLL", tr).format(c.time).replaceFirstChar { it.titlecase(tr) }, c.get(Calendar.YEAR).toString(), 46)
        monthGrid.addView(title, ui.ll(ui.wrap, ui.wrap, bottom = 16))
        val head = ui.hbox()
        for (d in listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")) {
            val t = ui.text(d, 17, C.TEXT3, 700)
            t.gravity = Gravity.CENTER
            head.addView(t, ui.ll(0, ui.wrap, weight = 1f))
        }
        monthGrid.addView(head, ui.ll(ui.match, ui.wrap, bottom = 8))
        // Monday first: blanks before the 1st.
        val lead = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val days = c.getActualMaximum(Calendar.DAY_OF_MONTH)
        val todayIso = iso.format(java.util.Date())
        var cell = 0
        var row = ui.hbox()
        fun flush() {
            monthGrid.addView(row, ui.ll(ui.match, ui.u(150), bottom = 12))
            row = ui.hbox()
        }
        repeat(lead) {
            row.addView(View(this), ui.ll(0, ui.match, weight = 1f, right = 10))
            cell++
        }
        var firstDay: View? = null
        for (day in 1..days) {
            c.set(Calendar.DAY_OF_MONTH, day)
            val date = iso.format(c.time)
            val list = byDate[date].orEmpty()
            val box = FrameLayout(this)
            box.background = ui.round(C.SURFACE, 18, if (date == todayIso) 3 else 1, if (date == todayIso) C.LIME else C.LINE)
            box.clipToOutline = true
            if (list.isNotEmpty()) {
                val img = ImageView(this)
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                img.alpha = 0.85f
                box.addView(img, ui.fl(ui.match, ui.match))
                Img.load(this, "w300", list.first().pick.let { it.backdrop.ifEmpty { it.poster } }, ui.u(220), img)
                val shade = View(this)
                shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(200, 0, 0, 0), Color.TRANSPARENT)
                box.addView(shade, ui.fl(ui.match, ui.match))
                val name = ui.text(list.first().pick.title + if (list.size > 1) "  +${list.size - 1}" else "", 15, C.TEXT, 600)
                name.maxLines = 1
                name.ellipsize = TextUtils.TruncateAt.END
                val nlp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
                nlp.setMargins(ui.u(10), 0, ui.u(10), ui.u(8))
                box.addView(name, nlp)
                box.isFocusable = true
                box.isClickable = true
                box.setOnFocusChangeListener { v, f ->
                    v.foreground = if (f) HomeLook.Ring(ui, 18) else null
                    ui.lift(v, f, 1.05f, 20)
                    if (f) on(list.first())
                }
                box.setOnClickListener {
                    showMonth(false)
                    jumpTo(date)
                }
                if (firstDay == null) firstDay = box
            }
            val num = ui.text(day.toString(), 20, if (list.isEmpty()) C.TEXT3 else C.TEXT, 700)
            val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
            lp.setMargins(ui.u(10), ui.u(6), 0, 0)
            box.addView(num, lp)
            row.addView(box, ui.ll(0, ui.match, weight = 1f, right = 10))
            cell++
            if (cell % 7 == 0) flush()
        }
        if (cell % 7 != 0) {
            repeat(7 - cell % 7) { row.addView(View(this), ui.ll(0, ui.match, weight = 1f, right = 10)) }
            flush()
        }
        month.scrollTo(0, 0)
        if (focus) firstDay?.post { firstDay?.requestFocus() }
    }

    // ---------- The chosen one ----------

    /** The remote is on [item]: its day is the lime one. */
    private fun on(item: Item) {
        current = item
        if (chosenDay != item.date) {
            chosenDay = item.date
            styleDays()
        }
    }

    /** To be reminded of (a film), or in Listem (a series: its episode days). */
    private fun marked(p: Pick) = if (p.isSeries) prefs.watchlist.any { it.key == p.key } else prefs.isReminded(p)

    /** OK held on a card: "Hatırlat" (the day it comes) or "Listeme ekle", and its trailer on the whole screen. */
    private fun hold(item: Item, card: FrameLayout) {
        val p = item.pick
        val on = marked(p)
        val ways = ArrayList<Pair<String, () -> Unit>>()
        ways.add((if (p.isSeries) (if (on) "Listemden çıkar" else "Listeme ekle") else if (on) "Hatırlatmayı kaldır" else "Hatırlat") to { toggleRemind(p, card) })
        if (p.trailer.isNotEmpty() || p.homeTrailer.isNotBlank()) {
            // On from where the card has it.
            val at = opener.where(card)
            ways.add("Fragman" to { TrailerActivity.open(this, p, at) })
        }
        Dialogs.list(this, p.title, ways.map { it.first to "" }, subtitle = item.line) { ways[it].second() }
    }

    private fun toggleRemind(p: Pick, card: FrameLayout) {
        val on = marked(p)
        if (p.isSeries) {
            val list = prefs.watchlist
            prefs.watchlist = if (on) list.filter { it.key != p.key } else listOf(p) + list
            Glass.toast(this, if (on) "Listenden çıkarıldı" else "Listene eklendi")
        } else {
            if (on) prefs.dropReminder(p) else prefs.reminders = prefs.reminders + p
            Glass.toast(this, if (on) "Hatırlatma kapandı" else "Çıktığı gün haber vereceğim")
        }
        if (on) (0 until card.childCount).map { card.getChildAt(it) }.firstOrNull { it.getTag(R.id.lexia_mark) == Badges.CORNER }?.let(card::removeView)
        else Badges.corner(ui, card, if (p.isSeries) R.drawable.ic_bookmark_on else R.drawable.ic_bell, C.LIME)
    }
}
