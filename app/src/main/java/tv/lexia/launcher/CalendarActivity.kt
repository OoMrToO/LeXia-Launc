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
 * episodes of series, day by day, with the last seven days' "Kaçırdıkların" first. On top the
 * chosen card's logo, facts, "Hatırlat" and "Fragman", its silent trailer behind; under it a strip
 * of the fourteen days and chips to narrow the list (Seninkiler, Sinema, Dijital, a platform). The
 * month view lays the same dates out as a calendar.
 */
class CalendarActivity : Activity() {

    /** [kind]: "cinema", "digital" or "episode"; [where] the platforms it comes to. */
    internal class Item(
        val pick: Pick, val date: String, val line: String, val mine: Boolean,
        val kind: String, val where: List<String>
    )

    internal companion object {
        /** Rows of days the first screen shows. */
        private const val DAYS_FIRST = 3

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
                val which = when {
                    e.next.kind == "finale" -> "Sezon finali" + if (e.next.season > 0) "  ·  ${e.next.season}. sezon" else ""
                    e.next.kind == "premiere" -> "Yeni sezon" + if (e.next.season > 0) "  ·  ${e.next.season}. sezon başlıyor" else ""
                    e.next.season > 0 && e.next.episode > 0 -> "${e.next.season}. sezon ${e.next.episode}. bölüm"
                    else -> "Yeni bölüm"
                }
                out.add(Item(e.pick, e.next.date, which + if (e.listed) "  ·  Listem'de" else if (e.mine) "  ·  İzliyorsun" else "", e.mine, "episode", where(e.pick)))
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
    private lateinit var backA: ImageView
    private lateinit var backB: ImageView
    private lateinit var behind: Behind
    private lateinit var trailerStage: FrameLayout
    private lateinit var trailer: HeroTrailer
    private val trailerSoon = Runnable { startTrailer() }
    private lateinit var head: LinearLayout
    private lateinit var headTag: TextView
    private lateinit var headLogo: ImageView
    private lateinit var headTitle: TextView
    private lateinit var headLine: TextView
    private lateinit var remindBtn: TextView
    private lateinit var trailerBtn: LinearLayout
    private lateinit var infoBtn: LinearLayout
    /** The chosen card's colour (0 until its picture is here): its name and the main button. */
    private var tone = 0
    private lateinit var strip: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var scroll: GlidePage
    private lateinit var col: LinearLayout
    /** The days further down, still to come. */
    private lateinit var later: LaterCards
    private lateinit var month: GlidePage
    private lateinit var monthGrid: LinearLayout

    private var all: List<Item> = emptyList()
    private var current: Item? = null
    /** The chip chosen: "" all, "mine", "cinema", "digital", "episode" or a platform's name. */
    private var filter = ""
    private var monthOn = false
    /** The filter changed in the month: the list is still the last one's. */
    private var listStale = false
    /** Each day's title in the list, to scroll to it from the strip or the month. */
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
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        val frame = FrameLayout(this)
        frame.background = ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK
        )
        backA = ImageView(this)
        backB = ImageView(this)
        for (b in listOf(backA, backB)) {
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            frame.addView(b, ui.fl(m, (screenH * 0.72f).toInt()))
        }
        // As the home screen (HomeLook): dark from the right, where the chosen card's words stand.
        val shade = Shade(this, Shades.CALENDAR)
        behind = Behind(this, backA, backB, most = 0.55f, shade = shade)
        // The chosen card's silent trailer, behind the shades like its picture.
        trailerStage = FrameLayout(this)
        trailerStage.alpha = 0.7f
        frame.addView(trailerStage, ui.fl(m, (screenH * 0.72f).toInt()))
        trailer = HeroTrailer(this, trailerStage)
        // It ended, or gathers more of itself: the film's picture again, not a dark page.
        trailer.onShowing = { on -> behind.cover(on, if (on) 900 else D.MED) }
        frame.addView(shade, ui.fl(m, m))

        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        page.setPadding(ui.u(110), ui.u(56), ui.u(110), 0)
        frame.addView(page, ui.fl(m, m))

        // Top: the page's name on the left; the chosen card centred on the right (HomeLook).
        page.addView(ui.label("TAKVİM  ·  ÖNÜMÜZDEKİ 60 GÜN"))
        // The words stand on the buttons; those, the days and the cards stay where they are from film to film (25 Aralık).
        head = ui.vbox()
        head.gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        head.clipChildren = false
        head.clipToPadding = false
        headTag = ui.label("")
        head.addView(headTag, ui.ll(w, w))
        headLogo = ImageView(this)
        headLogo.visibility = View.GONE
        head.addView(headLogo, ui.ll(w, w, top = 10))
        headTitle = ui.text("", 64, C.TEXT, 800)
        headTitle.letterSpacing = -0.025f
        headTitle.maxLines = 1
        headTitle.gravity = Gravity.CENTER
        headTitle.ellipsize = TextUtils.TruncateAt.END
        headTitle.maxWidth = ui.u(900)
        head.addView(headTitle, ui.ll(w, w, top = 8))
        headLine = ui.text("", 21, C.TEXT2, 500)
        headLine.gravity = Gravity.CENTER
        headLine.maxWidth = ui.u(820)
        headLine.maxLines = 2
        headLine.ellipsize = TextUtils.TruncateAt.END
        head.addView(headLine, ui.ll(w, w, top = 10))
        val acts = ui.hbox()
        acts.gravity = Gravity.TOP
        acts.clipChildren = false
        acts.clipToPadding = false
        remindBtn = HomeLook.play(ui, this, "Hatırlat") { tone }
        remindBtn.setOnClickListener { toggleRemind() }
        trailerBtn = HomeLook.round(ui, this, "Fragman", R.drawable.ic_film) { tone }
        trailerBtn.setOnClickListener { current?.pick?.let { p -> TrailerActivity.open(this, p, if (trailer.active) trailer.where() else null) } }
        infoBtn = HomeLook.round(ui, this, "Detaylar", R.drawable.ic_info) { tone }
        infoBtn.setOnClickListener { current?.pick?.let { p -> Passage.open(this, p, full = true) } }
        acts.addView(remindBtn, ui.ll(w, ui.u(76), right = 14))
        acts.addView(trailerBtn, ui.ll(w, w, left = 8, right = 8))
        acts.addView(infoBtn, ui.ll(w, w, left = 8, right = 8))
        head.addView(acts, ui.ll(w, w, top = 24))
        head.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) head.post { fitHead() } }
        val hlp = ui.ll(ui.u(900), ui.u(376), top = -10)
        hlp.gravity = Gravity.END
        page.addView(head, hlp)

        // The fourteen days, and the chips to narrow the list.
        strip = ui.hbox()
        strip.clipChildren = false
        strip.clipToPadding = false
        page.addView(strip, ui.ll(m, w, top = 22))
        chips = ui.hbox()
        chips.clipChildren = false
        chips.clipToPadding = false
        chips.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        chips.background = ui.glass(Color.argb(30, 255, 255, 255), 34, 2, 0.9f)
        val chipScroll = GlideRow(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.clipChildren = false
        chipScroll.clipToPadding = false
        chipScroll.addView(chips)
        page.addView(chipScroll, ui.ll(m, w, top = 14))

        // Below: one row per day (or the month).
        val below = FrameLayout(this)
        scroll = RowPage(this, ui.u(20))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = true
        scroll.clipToPadding = false
        col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        // As wide as the screen: at the page's edge the first card's light was cut off (25 Aralık).
        col.setPadding(ui.u(80), ui.u(20), ui.u(80), ui.u(260))
        scroll.addView(col)
        below.addView(scroll, ui.fl(m, m))
        month = GlidePage(this)
        month.isVerticalScrollBarEnabled = false
        month.visibility = View.GONE
        monthGrid = ui.vbox()
        monthGrid.setPadding(ui.u(80), ui.u(20), ui.u(80), ui.u(120))
        month.addView(monthGrid)
        below.addView(month, ui.fl(m, m))
        page.addView(below, ui.ll(m, 0, weight = 1f, left = -110, right = -110))
        Hall(page, col)

        later = LaterCards(frame)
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
            if (current == null) firstItem?.let { showHead(it) }
            frame.animate().alpha(1f).setDuration(D.MED).start()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(trailerSoon)
        trailer.stop()
    }

    override fun onResume() {
        super.onResume()
        updateButtons()
        if (all.isNotEmpty() && MediaPlaybackStore.changes != seenChanges) {
            seenChanges = MediaPlaybackStore.changes
            PickFile.loadAway(this, { items() }) { watchedSince(it) }
        }
        if (current != null && !Fx.lite && prefs.heroTrailer) {
            handler.removeCallbacks(trailerSoon)
            handler.postDelayed(trailerSoon, 3_000L)
        }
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
        fun stands() = cards.firstOrNull { it.first.pick.key == was?.pick?.key && it.first.kind == was.kind }
        if (was != null) later.until { stands() != null }
        val same = stands() ?: cards[at.coerceIn(0, cards.size - 1)]
        if (inList) same.second.requestFocus() else showHead(same.first)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        trailer.release()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // The month view goes back to the list first.
        if (monthOn) {
            showMonth(false)
            // On the day it stood on in the month.
            if (chosenDay in dayRows) jumpTo(chosenDay) else chips.findViewWithTag<View>("chip:month")?.requestFocus()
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
            val box = ui.vbox()
            box.gravity = Gravity.CENTER_HORIZONTAL
            val name = if (i == 0) "Bugün" else dayName.format(c.time).replace(".", "").replaceFirstChar { it.titlecase(tr) }
            // The day's name small and spaced, its number large (as the approved drawing).
            val words = android.text.SpannableStringBuilder()
            words.append(name.uppercase(tr), android.text.style.RelativeSizeSpan(0.78f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            words.append("\n")
            words.append(c.get(Calendar.DAY_OF_MONTH).toString(), android.text.style.RelativeSizeSpan(1.75f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            val chip = ui.text(words, 18, if (has) C.TEXT else C.TEXT3, 700)
            chip.gravity = Gravity.CENTER
            chip.letterSpacing = 0.04f
            chip.setLineSpacing(0f, 0.95f)
            chip.setPadding(0, ui.u(12), 0, ui.u(12))
            chip.isFocusable = has
            chip.isClickable = has
            chip.setOnFocusChangeListener { _, f ->
                styleDay(chip, date, f)
                ui.lift(chip, f, 1.08f, 16)
            }
            chip.setOnClickListener {
                if (monthOn) showMonth(false)
                jumpTo(date)
            }
            dayChips[date] = chip
            box.addView(chip, ui.ll(ui.u(96), ui.wrap))
            // A dot under the days with something coming.
            val dot = View(this)
            dot.background = ui.round(if (has) Color.WHITE else Color.TRANSPARENT, 3)
            box.addView(dot, ui.ll(ui.u(6), ui.u(6), top = 6))
            strip.addView(box, ui.ll(ui.wrap, ui.wrap, right = 10))
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        styleDays()
    }

    private fun styleDay(chip: TextView, date: String, focused: Boolean) {
        val on = focused || date == chosenDay
        val has = chip.isFocusable
        // Dark glass days (as Keşfet's tiles); the chosen one white.
        chip.background = if (on) ui.round(Color.WHITE, 20) else ui.glass(Color.argb(if (has) 30 else 10, 255, 255, 255), 20, if (has) 2 else 1, 0.8f)
        chip.setTextColor(if (on) C.INK else if (has) C.TEXT else C.TEXT3)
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
            val chip = segment(label, filter == value)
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
            chips.addView(chip, ui.ll(w(), ui.u(52), right = 4))
        }
        val monthBtn = segment(if (monthOn) "‹   Gün gün" else "Ay görünümü", false)
        monthBtn.tag = "chip:month"
        monthBtn.setOnClickListener {
            showMonth(!monthOn)
            chips.findViewWithTag<View>("chip:month")?.requestFocus()
        }
        chips.addView(monthBtn, ui.ll(w(), ui.u(52)))
    }

    private fun w() = ui.wrap

    /** One part of the glass capsule: the chosen one faintly lit, white while the remote is on it. */
    private fun segment(label: String, current: Boolean): TextView {
        val b = ui.text(label, 19, C.TEXT2, 600)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        b.setPadding(ui.u(24), 0, ui.u(24), 0)
        fun style(f: Boolean) {
            b.background = when {
                f -> ui.round(Color.WHITE, 28)
                current -> ui.round(Color.argb(46, 255, 255, 255), 28)
                else -> null
            }
            b.setTextColor(if (f) C.INK else if (current) C.TEXT else C.TEXT2)
        }
        style(false)
        b.setOnFocusChangeListener { _, f -> style(f) }
        return b
    }

    // ---------- The list ----------

    /** Kaçırdıkların first, then one row per day; returns the first card. */
    private fun buildList(): View? {
        firstItem = null
        later.clear()
        cards.clear()
        col.removeAllViews()
        dayRows.clear()
        val w = ui.wrap
        val m = ui.match
        val shown = all.filter { passes(it) }
        // The remote starts on what is coming (today's row), not on what was missed.
        var first: View? = null
        var missedFirst: View? = null
        val missed = shown.filter { (Episodes.daysUntil(it.date) ?: 0) < 0 }.sortedByDescending { it.date }.sortedBy { if (it.kind == "episode") 0 else 1 }
        if (missed.isNotEmpty()) {
            col.addView(ui.label("KAÇIRDIKLARIN  ·  SON 7 GÜNDE ÇIKANLAR"), ui.ll(w, w, left = 30))
            missedFirst = addRow(missed)
        }
        val days = shown.filter { (Episodes.daysUntil(it.date) ?: 0) >= 0 }.groupBy { it.date }.toSortedMap()
        fun day(date: String, list: List<Item>): View? {
            val title = ui.label(dayTitle(date))
            col.addView(title, ui.ll(w, w, left = 30, top = if (col.childCount == 0) 0 else 34))
            dayRows[date] = title
            return addRow(list)
        }
        // The days the screen shows now, the others after them (60 days were built before the first was seen).
        for ((i, d) in days.entries.withIndex()) {
            if (i < DAYS_FIRST) day(d.key, d.value).let { if (first == null) first = it }
            else later.rows(col, ahead = 4, resting = Int.MAX_VALUE) { day(d.key, d.value) }
        }
        if (first == null) first = missedFirst
        if (shown.isEmpty()) {
            headTag.text = "ÖNÜMÜZDEKİ 60 GÜN"
            headTitle.text = if (filter.isEmpty()) "Takvim şimdilik boş" else "Bu seçimde bir şey yok"
            LogoName.name(headTitle, headLogo)
            headLine.text = ""
            val e = ui.emptyState(R.drawable.ic_calendar, "Önümüzdeki 60 günde bir şey görünmüyor",
                "Yakında vizyona girecek ve dijitale çıkacak filmler, yeni bölümler burada görünür. " +
                    "İzlediğin ve Listem'e eklediğin dizilerin bölüm günleri buraya gelir.")
            col.addView(e, ui.ll(m, w, top = 40))
        }
        scroll.scrollTo(0, 0)
        return first
    }

    /** One horizontal row of cards; returns its first card. */
    private fun addRow(list: List<Item>): View? {
        val row = ui.hbox()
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
        hs.setPadding(ui.u(30), ui.u(22), ui.u(30), ui.u(6))
        Fx.softEdges(hs, ui)
        hs.addView(row)
        col.addView(hs, ui.ll(ui.match, ui.wrap))
        return first
    }

    /** Scrolls the list to [date]'s row and puts the remote on its first card. */
    private fun jumpTo(date: String) {
        later.until { date in dayRows }
        val title = dayRows[date] ?: return
        // Built just now: its place is known once it is laid out.
        if (title.isLaidOut) scroll.glideTo(title.top - ui.u(20)) else title.post { scroll.glideTo(title.top - ui.u(20)) }
        val row = col.getChildAt(col.indexOfChild(title) + 1) as? GlideRow
        val firstCard = ((row?.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? ViewGroupLike)?.focusable
        firstCard?.post { firstCard.requestFocus() }
    }

    /** "BUGÜN", "YARIN" or "PERŞEMBE · 13 KASIM". */
    private fun dayTitle(date: String): String {
        val n = Episodes.daysUntil(date) ?: 0
        val day = try {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)
        } catch (e: Exception) {
            null
        } ?: return date
        val text = SimpleDateFormat("EEEE  ·  d MMMM", tr).format(day).uppercase(tr)
        return when (n) {
            0 -> "BUGÜN  ·  " + SimpleDateFormat("d MMMM", tr).format(day).uppercase(tr)
            1 -> "YARIN  ·  " + SimpleDateFormat("d MMMM", tr).format(day).uppercase(tr)
            else -> text
        }
    }

    /** The column a card sits in, and the part that takes focus. */
    private class ViewGroupLike(ctx: android.content.Context, val focusable: View) : LinearLayout(ctx)

    /** A card: the picture, its date ("27 KAS") and what it is (Sinema, Dijital, Yeni bölüm) as badges. */
    /** The first card the list drew: its words stand above before the remote has moved. */
    private var firstItem: Item? = null
    /** Every card of the list with what it is, in order. */
    private val cards = ArrayList<Pair<Item, View>>()

    private fun card(item: Item): View {
        if (firstItem == null) firstItem = item
        val p = item.pick
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        cards.add(item to card)
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        Img.load(this, "w780", p.backdrop.ifEmpty { p.poster }, ui.u(320), img)
        val shade = View(this)
        shade.background = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Color.argb(120, 0, 0, 0), Color.TRANSPARENT)
        card.addView(shade, ui.fl(ui.match, ui.u(70), Gravity.TOP))
        val date = ui.text(shortDate(item.date), 15, C.TEXT, 800)
        date.letterSpacing = 0.06f
        date.setPadding(ui.u(9), ui.u(3), ui.u(9), ui.u(3))
        date.background = ui.round(Color.argb(150, 0, 0, 0), D.BADGE)
        val dlp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        dlp.setMargins(ui.u(10), ui.u(10), 0, 0)
        card.addView(date, dlp)
        val (kindText, kindColor) = when (item.kind) {
            "cinema" -> "Sinema" to Color.parseColor("#FF4D8D")
            "digital" -> "Dijital" to Color.parseColor("#8A6CFF")
            else -> "Yeni bölüm" to Color.parseColor("#2FB344")
        }
        val kind = ui.text(kindText, 14, Color.WHITE, 800)
        kind.setPadding(ui.u(9), ui.u(3), ui.u(9), ui.u(3))
        kind.background = ui.round(kindColor, D.BADGE)
        val klp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END)
        klp.setMargins(0, ui.u(10), ui.u(10), 0)
        card.addView(kind, klp)
        val fx = Fx.decorate(ui, card, D.CARD)
        val col = ViewGroupLike(this, card)
        col.orientation = LinearLayout.VERTICAL
        col.clipChildren = false
        val title = ui.text(p.title, 20, C.TEXT, 600)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.alpha = 0.8f
        val line = ui.text(item.line, 16, if (item.mine) C.TEXT else C.TEXT3, if (item.mine) 600 else 500)
        line.maxLines = 1
        line.ellipsize = TextUtils.TruncateAt.END
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            fx(f)
            title.animate().alpha(if (f) 1f else 0.8f).setDuration(D.FAST).start()
            if (f) showHead(item)
        }
        card.setOnClickListener {
            DetailActivity.grow(this, p, card)
        }
        col.addView(card, ui.ll(ui.u(320), ui.u(180)))
        col.addView(title, ui.ll(ui.u(320), ui.wrap, top = 14))
        col.addView(line, ui.ll(ui.u(320), ui.wrap, top = 3))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 30)
        return col
    }

    /** "27 KAS". */
    private fun shortDate(date: String): String = try {
        SimpleDateFormat("d MMM", tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!).uppercase(tr).replace(".", "")
    } catch (e: Exception) {
        ""
    }

    // ---------- The month ----------

    private fun showMonth(on: Boolean) {
        monthOn = on
        if (on) buildMonth()
        else if (listStale) { listStale = false; buildList() }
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
        val title = ui.label(SimpleDateFormat("MMMM yyyy", tr).format(c.time).uppercase(tr))
        monthGrid.addView(title, ui.ll(ui.wrap, ui.wrap, left = 30, bottom = 14))
        val head = ui.hbox()
        for (d in listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")) {
            val t = ui.text(d, 17, C.TEXT3, 700)
            t.gravity = Gravity.CENTER
            head.addView(t, ui.ll(0, ui.wrap, weight = 1f))
        }
        monthGrid.addView(head, ui.ll(ui.match, ui.wrap, left = 30, right = 30, bottom = 8))
        // Monday first: blanks before the 1st.
        val lead = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val days = c.getActualMaximum(Calendar.DAY_OF_MONTH)
        val todayIso = iso.format(java.util.Date())
        var cell = 0
        var row = ui.hbox()
        fun flush() {
            monthGrid.addView(row, ui.ll(ui.match, ui.u(150), left = 30, right = 30, bottom = 10))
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
            box.background = ui.round(Color.argb(if (date == todayIso) 46 else 18, 255, 255, 255), 16)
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
                val ring = View(this)
                ring.background = ui.round(Color.TRANSPARENT, 16, 3, Color.WHITE)
                ring.alpha = 0f
                box.addView(ring, ui.fl(ui.match, ui.match))
                box.setOnFocusChangeListener { v, f ->
                    ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
                    ui.lift(v, f, 1.05f, 20)
                    if (f) showHead(list.first())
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

    // ---------- The top ----------

    private val words = Words { listOf(headTag, headTitle, headLogo, headLine) }

    private fun showHead(item: Item) {
        current = item
        val p = item.pick
        if (chosenDay != item.date) {
            chosenDay = item.date
            styleDays()
        }
        val picture = p.backdrop.ifEmpty { p.poster }
        words.put(wait = behind.turns(picture)) { waited ->
            val n = Episodes.daysUntil(item.date) ?: 0
            val whenText = when {
                n == 0 -> "Bugün"
                n == 1 -> "Yarın"
                n < 0 -> "${-n} gün önce"
                else -> "$n gün sonra"
            }
            headTag.text = (whenText + "  ·  " + item.line.substringBefore("  ·  ")).uppercase(tr)
            headTitle.text = p.title
            HomeLook.story(headLine, p.overview.ifEmpty { p.details() }, ui.u(820))
            LogoName.name(headTitle, headLogo)
            applyTone(0)
            LogoName.of(this, ui, p, headTitle, headLogo, LogoName.Place.LINE, after = if (waited) 0L else LogoName.REST_MS, on = { !isFinishing && current?.pick?.key == p.key }) { fitHead() }
            updateButtons()
        }
        // Cross-fade the picture behind; the trailer after a breath.
        handler.removeCallbacks(trailerSoon)
        trailer.stop()
        if (!Fx.lite && prefs.heroTrailer && p.homeTrailer.isNotBlank()) handler.postDelayed(trailerSoon, 3_000L)
        behind.film(picture) { _, _ ->
            words.now { applyTone(behind.tone) }
        }
    }

    /** Two lines about a film under a tall logo: the lines a little closer, then the logo smaller. */
    private fun fitHead() {
        fun gaps(part: Float) {
            for ((v, top) in listOf(headLogo to 10, headTitle to 8, headLine to 10, remindBtn.parent as View to 24))
                (v.layoutParams as LinearLayout.LayoutParams).topMargin = ui.u(top * part)
        }
        gaps(1f)
        HomeLook.fit(head, headTitle, tone, headLogo, first = listOf({ gaps(0.6f) }))
    }

    /** The chosen card's colour reaches its name, the main button and the line above. */
    private fun applyTone(c: Int) {
        tone = c
        fitHead()
        HomeLook.stylePlay(ui, remindBtn, c)
        headTag.setTextColor(if (c == 0) C.TEXT2 else Fx.blend(c, Color.WHITE, 0.35f))
    }

    private fun startTrailer() {
        val p = current?.pick ?: return
        if (Fx.lite || !prefs.heroTrailer || !hasWindowFocus()) return
        trailer.sound = false
        trailer.start(p.homeTrailer, p)
    }

    /** "Hatırlat" for a film (the day it comes), "Listeme ekle" for a series (its episode days). */
    private fun updateButtons() {
        val item = current
        remindBtn.visibility = if (item == null) View.GONE else View.VISIBLE
        trailerBtn.visibility = if (item?.pick?.trailer.isNullOrEmpty()) View.GONE else View.VISIBLE
        infoBtn.visibility = if (item == null) View.GONE else View.VISIBLE
        if (item == null) return
        val p = item.pick
        val on = if (p.isSeries) prefs.watchlist.any { it.key == p.key } else prefs.isReminded(p)
        remindBtn.text = if (p.isSeries) {
            if (on) "Listemde" else "Listeme ekle"
        } else {
            if (on) "Hatırlatılacak" else "Hatırlat"
        }
        val icon = getDrawable(if (on) R.drawable.ic_check else if (p.isSeries) R.drawable.ic_plus else R.drawable.ic_bell)?.mutate()
        icon?.setTint(Color.WHITE)
        icon?.setBounds(0, 0, ui.u(28), ui.u(28))
        remindBtn.setCompoundDrawables(icon, null, null, null)
    }

    private fun toggleRemind() {
        val p = current?.pick ?: return
        if (p.isSeries) {
            val list = prefs.watchlist
            prefs.watchlist = if (list.any { it.key == p.key }) list.filter { it.key != p.key } else listOf(p) + list
        } else {
            val on = prefs.isReminded(p)
            if (on) prefs.dropReminder(p) else prefs.reminders = prefs.reminders + p
            Glass.toast(this, if (on) "Hatırlatma kapandı" else "Çıktığı gün haber vereceğim")
        }
        updateButtons()
    }
}
