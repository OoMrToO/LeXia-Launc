package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nuvio.tv.LeXiaPlayerActivity
import java.util.concurrent.Executors

/**
 * Canlı TV, as Apple TV shows it: the chosen channel's programme fills the screen (its film or
 * series picture when there is one), its name, what is on, how far it has gone and "İzle" on the
 * left; glass tabs on top (recent, favourites, every channel, the subscription's groups); the
 * channels as wide cards below. Long press (or MENU) on a card: favourite, order, hide. Number
 * keys jump to a channel, GUIDE opens the TV guide, SEARCH searches. Back from the player lands
 * on the channel last watched.
 */
class LiveTvActivity : Activity() {

    companion object {
        private const val REQUEST_WATCH = 41
        private const val COLUMNS = 5
        /** Rows put on the page at a time; more come as the remote nears the end. */
        private const val ROWS_AT_ONCE = 24
        /** A channel key to open at once (İzle on a programme reminder). */
        const val EXTRA_PLAY = "play"

        fun open(a: Activity) {
            a.startActivity(Intent(a, LiveTvActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private lateinit var ui: Ui
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newFixedThreadPool(4)

    private lateinit var heroA: ImageView
    private lateinit var heroB: ImageView
    private var heroFront = true
    private var heroArt = ""
    private lateinit var info: LinearLayout
    private lateinit var where: TextView
    private lateinit var title: TextView
    private lateinit var about: TextView
    private lateinit var timeRow: LinearLayout
    private lateinit var startText: TextView
    private lateinit var bar: View
    private lateinit var barFill: View
    private lateinit var endText: TextView
    private lateinit var play: TextView
    private lateinit var fav: LinearLayout
    private lateinit var tabsRow: LinearLayout
    private lateinit var tabsScroll: HorizontalScrollView
    private lateinit var rowTitle: TextView
    private lateinit var grid: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var clockText: TextView
    private lateinit var body: FrameLayout
    private lateinit var stateBox: FrameLayout

    private var accent = 0
    private var tab = ""
    /** The section shown: "Abonelik" or "Eklentiler" (empty when the channels come from one kind of place). */
    private var section = ""
    private lateinit var sectionsRow: LinearLayout
    private lateinit var tabsLp: FrameLayout.LayoutParams
    private var shown: List<LiveTv.Channel> = emptyList()
    private var rendered = 0
    private var chosen: LiveTv.Channel? = null
    private var landOn = ""
    private var opening = false
    private var query = ""
    private var failedNow: Set<String> = emptySet()
    private var playAsked = ""
    private var typed = ""
    /** Toplu düzenleme: OK marks channels instead of opening them; the marked ones, in the order marked. */
    private var selecting = false
    private val picked = LinkedHashSet<String>()
    private val typedGo = Runnable { jumpTo(typed); typed = "" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val m = ui.match
        val w = ui.wrap
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.clipChildren = false

        heroA = ImageView(this)
        heroB = ImageView(this)
        for (h in listOf(heroA, heroB)) {
            h.scaleType = ImageView.ScaleType.CENTER_CROP
            h.alpha = 0f
            frame.addView(h, ui.fl(m, m))
        }
        val left = View(this)
        left.background = ui.gradient(
            GradientDrawable.Orientation.LEFT_RIGHT,
            Color.argb(215, 0, 0, 0), Color.argb(120, 0, 0, 0), Color.argb(20, 0, 0, 0), Color.TRANSPARENT
        )
        frame.addView(left, ui.fl(m, m))
        val low = View(this)
        low.background = ui.gradient(
            GradientDrawable.Orientation.BOTTOM_TOP,
            Color.BLACK, Color.argb(235, 0, 0, 0), Color.argb(120, 0, 0, 0), Color.TRANSPARENT
        )
        frame.addView(low, ui.fl(m, ui.u(700), Gravity.BOTTOM))

        // The programme, left.
        info = ui.vbox()
        info.clipChildren = false
        info.clipToPadding = false
        val badgeRow = ui.hbox()
        badgeRow.gravity = Gravity.CENTER_VERTICAL
        val live = ui.text("CANLI", 16, Color.WHITE, 800)
        live.letterSpacing = 0.08f
        live.setPadding(ui.u(12), ui.u(4), ui.u(12), ui.u(4))
        live.background = ui.round(Color.parseColor("#FF3B30"), 8)
        badgeRow.addView(live)
        where = ui.text("", 22, C.TEXT, 600)
        where.alpha = 0.9f
        where.maxLines = 1
        where.ellipsize = TextUtils.TruncateAt.END
        badgeRow.addView(where, ui.ll(w, w, left = 16))
        info.addView(badgeRow)
        title = ui.text("", 64, C.TEXT, 700)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setShadowLayer(ui.uf(10), 0f, ui.uf(2), Color.argb(140, 0, 0, 0))
        info.addView(title, ui.ll(ui.u(980), w, top = 18))
        about = ui.text("", 23, C.TEXT2, 400)
        about.maxLines = 2
        about.ellipsize = TextUtils.TruncateAt.END
        about.setLineSpacing(0f, 1.2f)
        info.addView(about, ui.ll(ui.u(860), w, top = 14))
        timeRow = ui.hbox()
        timeRow.gravity = Gravity.CENTER_VERTICAL
        startText = ui.text("", 19, C.TEXT2, 500)
        timeRow.addView(startText)
        bar = FrameLayout(this)
        bar.background = ui.round(Color.argb(64, 255, 255, 255), 3)
        barFill = View(this)
        barFill.background = ui.round(Color.WHITE, 3)
        (bar as FrameLayout).addView(barFill, ui.fl(0, m))
        timeRow.addView(bar, ui.ll(ui.u(300), ui.u(6), left = 16, right = 16))
        endText = ui.text("", 19, C.TEXT2, 500)
        timeRow.addView(endText)
        info.addView(timeRow, ui.ll(w, w, top = 22))

        val buttons = ui.hbox()
        buttons.gravity = Gravity.TOP
        buttons.clipChildren = false
        buttons.clipToPadding = false
        play = HomeLook.play(ui, this, "İzle") { accent }
        play.setOnClickListener { if (selecting) actions() else chosen?.let(::watch) }
        buttons.addView(play, ui.ll(w, ui.u(76)))
        fav = HomeLook.round(ui, this, "Favorilere ekle", R.drawable.ic_heart_outline) { accent }
        fav.setOnClickListener { chosen?.let { toggleFavourite(it) } }
        buttons.addView(fav, ui.ll(w, w, left = 28))
        val guide = HomeLook.round(ui, this, "TV Rehberi", R.drawable.ic_calendar) { accent }
        guide.setOnClickListener { openGuide() }
        buttons.addView(guide, ui.ll(w, w, left = 28))
        val find = HomeLook.round(ui, this, "Kanal ara", R.drawable.ic_search) { accent }
        find.setOnClickListener { search() }
        buttons.addView(find, ui.ll(w, w, left = 28))
        info.addView(buttons, ui.ll(w, w, top = 30))
        val ilp = ui.fl(w, w, Gravity.TOP or Gravity.START)
        ilp.setMargins(ui.u(96), ui.u(210), 0, 0)
        frame.addView(info, ilp)

        // Glass tabs, top.
        tabsScroll = HorizontalScrollView(this)
        tabsScroll.isHorizontalScrollBarEnabled = false
        tabsScroll.clipChildren = false
        tabsScroll.clipToPadding = false
        tabsRow = ui.hbox()
        tabsRow.setPadding(ui.u(8), ui.u(8), ui.u(8), ui.u(8))
        tabsRow.background = ui.glass(Color.argb(96, 40, 40, 46), 40, 2, 1f)
        tabsScroll.addView(tabsRow)
        val tlp = ui.fl(w, w, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        tlp.setMargins(ui.u(200), ui.u(40), ui.u(200), 0)
        tabsLp = tlp
        frame.addView(tabsScroll, tlp)

        // The two sections, above the tabs: the subscription's channels, and the add-ons'.
        sectionsRow = ui.hbox()
        sectionsRow.setPadding(ui.u(6), ui.u(6), ui.u(6), ui.u(6))
        sectionsRow.background = ui.glass(Color.argb(110, 40, 40, 46), 34, 2, 1f)
        sectionsRow.visibility = View.GONE
        val slp = ui.fl(w, w, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        slp.setMargins(0, ui.u(26), 0, 0)
        frame.addView(sectionsRow, slp)
        section = Prefs(this).liveSection

        clockText = ui.text("", 30, C.TEXT, 400)
        clockText.setShadowLayer(ui.uf(8), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        val clp = ui.fl(w, w, Gravity.TOP or Gravity.END)
        clp.setMargins(0, ui.u(50), ui.u(72), 0)
        frame.addView(clockText, clp)

        // The channels, below.
        body = FrameLayout(this)
        body.clipChildren = false
        val bodyBox = ui.vbox()
        bodyBox.clipChildren = false
        bodyBox.clipToPadding = false
        rowTitle = ui.text("", 26, C.TEXT, 700)
        bodyBox.addView(rowTitle, ui.ll(w, w, left = 96))
        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.isSmoothScrollingEnabled = true
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.setPadding(0, ui.u(18), 0, ui.u(60))
        grid = ui.vbox()
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.setPadding(ui.u(96), 0, ui.u(96), 0)
        scroll.addView(grid)
        bodyBox.addView(ui.clipBox(scroll), ui.ll(m, 0, top = 0, weight = 1f))
        body.addView(bodyBox, ui.fl(m, m))
        val blp = ui.fl(m, ui.u(440), Gravity.BOTTOM)
        frame.addView(body, blp)

        // "Nothing to show" sits in the middle of the screen, not in the cards' strip (its halo was cut, TV 6 Aralık).
        stateBox = FrameLayout(this)
        stateBox.clipChildren = false
        stateBox.visibility = View.GONE
        frame.addView(stateBox, ui.fl(m, m))

        setContentView(frame)
        tickClock()
        playAsked = intent.getStringExtra(EXTRA_PLAY).orEmpty()

        // The subscription's channels that came late: the page shows them.
        LiveTv.onChanged = listChanged
        if (LiveTv.channels.isNotEmpty()) {
            // Already in memory: the page is drawn at once.
            draw(keepFocus = false)
            if (!LiveTv.fresh()) refresh()
            playIfAsked()
        } else {
            // The kept list is read off the main thread (thousands of channels must not hold the page).
            showState(loading = true)
            work.execute {
                val kept = try { LiveTv.cached(applicationContext) } catch (_: Throwable) { emptyList() }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (kept.isNotEmpty()) draw(keepFocus = false)
                    if (!LiveTv.fresh()) refresh()
                    playIfAsked()
                }
            }
        }
    }

    private val listChanged: () -> Unit = { runOnUiThread { if (!isFinishing) { draw(keepFocus = true); playIfAsked() } } }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playAsked = intent.getStringExtra(EXTRA_PLAY).orEmpty()
        playIfAsked()
    }

    /** A reminder's "İzle": that channel opens as soon as the list knows it. */
    private fun playIfAsked() {
        if (playAsked.isEmpty()) return
        val ch = LiveTv.channels.firstOrNull { it.key == playAsked } ?: return
        playAsked = ""
        landOn = ch.key
        watch(ch)
    }

    private fun refresh() {
        work.execute {
            try { LiveTv.load(applicationContext) } catch (_: Throwable) {}
            runOnUiThread { if (!isFinishing) { draw(keepFocus = true); playIfAsked() } }
        }
    }

    private val clockTick = object : Runnable {
        override fun run() {
            tickClock()
            main.postDelayed(this, 20_000L)
        }
    }

    private fun tickClock() {
        clockText.text = LiveTv.clock(System.currentTimeMillis())
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(clockTick)
        main.post(clockTick)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(clockTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving Canlı TV shuts the locked categories again.
        if (isFinishing) LiveTv.unlocked = false
        if (LiveTv.onChanged === listChanged) LiveTv.onChanged = null
        work.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    // ── Tabs ────────────────────────────────────────────────────────────────────

    private fun tabNames(): List<String> {
        val names = ArrayList<String>()
        val byKey = LiveTv.ofSection(LiveTv.channels, section).associateBy { it.key }
        if (LiveTv.recent(this).any { it in byKey }) names.add(RECENT)
        if (LiveTv.favourites(this).any { it in byKey }) names.add(FAVS)
        // The owner's own groups.
        names.addAll(LiveTv.myGroups(this).filter { (_, k) -> k.any { it in byKey } }.map { it.first })
        if (query.isNotEmpty()) names.add(SEARCH)
        names.add(ALL)
        // Radio stations next to all channels, not at the end of a long category list.
        if (LiveTv.channels.any { LiveTv.isRadio(it) } && LiveRadio.GROUP in LiveTv.shownGroups(this) && LiveRadio.GROUP !in LiveTv.shutGroups(this)) names.add(LiveRadio.GROUP)
        // What is on now, by kind ("Şimdi · Film", "Şimdi · Spor"…), from the TV guide.
        names.addAll(LiveTv.nowTabs(this).map { it.first })
        // Where they come from: "Abonelik", "BigBullApp"… (only when there is more than one place).
        val all = LiveTv.ofSection(LiveTv.shownChannels(this), section)
        names.addAll(LiveTv.sourceGroupsOf(section).filter { LiveTv.ofSource(it, all).isNotEmpty() })
        // A category whose channels were all moved elsewhere is left out.
        val used = all.mapTo(HashSet()) { LiveTv.groupIn(it, section) }
        // A locked category keeps its tab (with a lock) while its channels are out of sight.
        val shut = LiveTv.shutGroups(this)
        val lockedUsed = if (shut.isEmpty()) emptySet() else LiveTv.channels.mapTo(HashSet()) { LiveTv.groupIn(it, section) }
        names.addAll(LiveTv.shownGroups(this).filter { it in used || (it in shut && it in lockedUsed) })
        // In a section, a tab with none of its channels goes (a locked category keeps its tab).
        if (section.isEmpty()) return names.distinct()
        // The channel list is read once for every tab (thousands of channels, dozens of tabs).
        val snap = Snap()
        return names.distinct().filter { it == ALL || it == SEARCH || it in shut || channelsOf(it, snap).isNotEmpty() }
    }

    /** What every tab is cut from, read once while the tabs are drawn. */
    private inner class Snap {
        val all = LiveTv.shownChannels(this@LiveTvActivity)
        val byKey = LiveTv.channels.associateBy { it.key }
        val sourceGroups = LiveTv.sourceGroups()
        val myGroups = LiveTv.myGroupNames(this@LiveTvActivity)
        val kinds: Map<String, String> by lazy { LiveTv.tvOnly(all).associate { it.key to LiveTv.kindNow(it) } }
    }

    /** The channels of tab [name], in the section shown. */
    private fun channelsOf(name: String, snap: Snap = Snap()): List<LiveTv.Channel> =
        // A search finds a channel in either section.
        if (name == SEARCH) tabChannels(name, snap) else LiveTv.ofSection(tabChannels(name, snap), section)

    private fun tabChannels(name: String, snap: Snap = Snap()): List<LiveTv.Channel> {
        val all = snap.all
        val byKey = snap.byKey
        return when (name) {
            RECENT -> LiveTv.withoutShut(this, LiveTv.recent(this).mapNotNull { byKey[it] })
            FAVS -> LiveTv.withoutShut(this, LiveTv.favourites(this).mapNotNull { byKey[it] })
            ALL -> LiveTv.tvOnly(all)
            SEARCH -> found(query)
            in snap.myGroups -> LiveTv.withoutShut(this, LiveTv.myGroup(this, name))
            in snap.sourceGroups -> LiveTv.ofSource(name, all)
            // "Şimdi · Film": what is on now, by kind (from the TV guide).
            else -> if (name.startsWith(LiveTv.NOW_PREFIX)) LiveTv.tvOnly(all).filter { LiveTv.NOW_PREFIX + snap.kinds[it.key] == name }
                else all.filter { LiveTv.groupIn(it, section) == name }
        }
    }

    private fun draw(keepFocus: Boolean) {
        drawSections()
        val names = tabNames()
        if (LiveTv.channels.isEmpty()) {
            tabsRow.removeAllViews()
            tabsScroll.visibility = View.GONE
            sectionsRow.visibility = View.GONE
            showState(loading = false)
            return
        }
        tabsScroll.visibility = View.VISIBLE
        stateBox.removeAllViews()
        stateBox.visibility = View.GONE
        body.visibility = View.VISIBLE
        info.visibility = View.VISIBLE
        if (tab !in names) tab = if (RECENT in names) RECENT else ALL
        tabsRow.removeAllViews()
        for (n in names) tabsRow.addView(tabPill(n))
        val focusKey = if (keepFocus) landOn.ifEmpty { chosen?.key.orEmpty() } else landOn
        showTab(tab, focusKey)
    }

    /**
     * "Abonelik" and "Eklentiler" when the channels come from both (else none, and the page is as
     * before). The section chosen is kept; a channel both have is in both, its other ways behind it.
     */
    private fun drawSections() {
        val all = LiveTv.sections()
        if (section !in all) section = all.firstOrNull { it == Prefs(this).liveSection } ?: all.firstOrNull().orEmpty()
        LiveTv.prefer = section
        sectionsRow.removeAllViews()
        sectionsRow.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        tabsLp.topMargin = ui.u(if (all.isEmpty()) 40 else 112)
        tabsScroll.layoutParams = tabsLp
        for (name in all) sectionsRow.addView(sectionPill(name))
    }

    private fun sectionPill(name: String): TextView {
        val t = ui.text(name, 22, C.TEXT, 700)
        t.isFocusable = true
        t.isClickable = true
        t.isSingleLine = true
        t.setPadding(ui.u(34), ui.u(10), ui.u(34), ui.u(10))
        fun style(f: Boolean) {
            val on = name == section
            t.background = when {
                f -> ui.round(Color.WHITE, 26)
                on -> ui.round(Color.argb(64, 255, 255, 255), 26)
                else -> null
            }
            t.setTextColor(if (f) C.INK else if (on) C.TEXT else C.TEXT2)
        }
        style(false)
        t.setOnFocusChangeListener { _, f -> style(f) }
        t.setOnClickListener {
            if (section == name) return@setOnClickListener
            section = name
            Prefs(this).liveSection = name
            LiveTv.prefer = name
            landOn = ""
            for (i in 0 until sectionsRow.childCount) (sectionsRow.getChildAt(i) as? TextView)?.let { p -> p.onFocusChangeListener?.onFocusChange(p, p.isFocused) }
            val names = tabNames()
            if (tab !in names) tab = if (RECENT in names) RECENT else ALL
            tabsRow.removeAllViews()
            for (n in names) tabsRow.addView(tabPill(n))
            showTab(tab, "")
            // The remote stays on the section (the first channel is chosen, not focused).
            t.post { t.requestFocus() }
        }
        // Down goes to the tabs.
        t.setOnKeyListener { _, code, e ->
            if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN && e.action == android.view.KeyEvent.ACTION_DOWN) {
                (tabsRow.findViewWithTag<View>(tab) ?: tabsRow.getChildAt(0))?.requestFocus()
                true
            } else false
        }
        return t
    }

    private fun tabPill(name: String): TextView {
        val t = ui.text(name, 22, C.TEXT, 600)
        t.isFocusable = true
        t.isClickable = true
        t.isSingleLine = true
        t.setPadding(ui.u(26), ui.u(12), ui.u(26), ui.u(12))
        fun style(f: Boolean) {
            val on = name == tab
            t.background = when {
                f -> ui.round(Color.WHITE, 28)
                on -> ui.round(Color.argb(56, 255, 255, 255), 28)
                else -> null
            }
            t.setTextColor(if (f) C.INK else if (on) C.TEXT else C.TEXT2)
        }
        // A locked category: a small lock after its name, until the PIN opens it.
        val lockIcon = if (name in LiveTv.shutGroups(this)) getDrawable(R.drawable.ic_lock)?.mutate()?.apply { setBounds(0, 0, ui.u(22), ui.u(22)) } else null
        if (lockIcon != null) {
            t.setCompoundDrawables(null, null, lockIcon, null)
            t.compoundDrawablePadding = ui.u(10)
        }
        fun tint(f: Boolean) {
            lockIcon?.setTint(if (f) C.INK else if (name == tab) C.TEXT else C.TEXT2)
        }
        style(false)
        tint(false)
        t.tag = name
        t.setOnFocusChangeListener { _, f -> style(f); tint(f) }
        t.setOnClickListener {
            if (tab == name) return@setOnClickListener
            if (name in LiveTv.shutGroups(this)) {
                Dialogs.pin(this, ok = {
                    LiveTv.unlocked = true
                    tab = name
                    landOn = ""
                    draw(keepFocus = false)
                })
                return@setOnClickListener
            }
            tab = name
            for (i in 0 until tabsRow.childCount) (tabsRow.getChildAt(i) as? TextView)?.let { p -> p.onFocusChangeListener?.onFocusChange(p, p.isFocused) }
            showTab(name, "")
        }
        // Down from a tab goes to the first channel, not to a button above the cards.
        t.setOnKeyListener { _, code, e ->
            if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN && e.action == android.view.KeyEvent.ACTION_DOWN) {
                firstTile()?.requestFocus()
                true
            } else false
        }
        return t
    }

    private fun showTab(name: String, focusKey: String) {
        tab = name
        failedNow = LiveTv.failedKeys(this)
        shown = channelsOf(name)
        rowTitle.text = rowTitleText()
        grid.removeAllViews()
        rendered = 0
        val at = shown.indexOfFirst { it.key == focusKey }
        renderUntil(maxOf(ROWS_AT_ONCE * COLUMNS, at + COLUMNS * 2))
        scroll.scrollTo(0, 0)
        val focus = (if (at >= 0) tileAt(at) else null) ?: firstTile()
        if (focus != null) {
            focus.post { focus.requestFocus() }
        } else {
            chosen = null
        }
        landOn = ""
    }

    private fun rowTitleText(): String = when {
        selecting -> "Toplu düzenleme  ·  ${picked.size} kanal seçili  ·  OK seç  ·  Uzun bas: işlemler  ·  Geri: bitir"
        tab == ALL -> "Tüm kanallar  ·  ${shown.size}"
        tab == SEARCH -> if (shown.isEmpty()) "“$query” için kanal yok" else "“$query”  ·  ${shown.size} kanal"
        else -> tab
    }

    private fun renderUntil(count: Int) {
        val end = minOf(count, shown.size)
        var row = grid.getChildAt(grid.childCount - 1) as? LinearLayout
        while (rendered < end) {
            if (rendered % COLUMNS == 0) {
                row = ui.hbox()
                row.clipChildren = false
                row.clipToPadding = false
                grid.addView(row, ui.ll(ui.wrap, ui.wrap, top = if (grid.childCount == 0) 0 else 34))
            }
            val i = rendered
            row!!.addView(tile(shown[i], i), ui.ll(ui.u(TILE_W), ui.wrap, left = if (i % COLUMNS == 0) 0 else TILE_GAP))
            rendered++
        }
    }

    private fun tileAt(i: Int): View? = (grid.getChildAt(i / COLUMNS) as? LinearLayout)?.getChildAt(i % COLUMNS)
    private fun firstTile(): View? = tileAt(0)

    // ── Cards ───────────────────────────────────────────────────────────────────

    private class Tile(val ch: LiveTv.Channel, val img: ImageView, val name: TextView, val line: TextView, val fill: View, val track: View, val card: FrameLayout, val mark: View) {
        var asked = false
    }

    private fun tile(ch: LiveTv.Channel, index: Int): View {
        val box = ui.vbox()
        box.clipChildren = false
        box.clipToPadding = false
        box.isFocusable = true
        box.isClickable = true
        box.isLongClickable = true
        val card = FrameLayout(this)
        card.background = ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#2A2D36"), Color.parseColor("#15161B"), radius = 20)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = ui.u(46)
        img.setPadding(pad, pad, pad, pad)
        card.addView(img, ui.fl(ui.match, ui.match))
        val tag = ui.text(if (ch.number > 0) "${ch.number}  ${ch.name}" else ch.name, 15, Color.WHITE, 800)
        tag.isSingleLine = true
        tag.ellipsize = TextUtils.TruncateAt.END
        tag.maxWidth = ui.u(TILE_W - 40)
        tag.setPadding(ui.u(10), ui.u(4), ui.u(10), ui.u(4))
        tag.background = ui.round(Color.argb(115, 0, 0, 0), 8)
        val tagLp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        tagLp.setMargins(ui.u(12), ui.u(12), 0, 0)
        card.addView(tag, tagLp)
        val track = FrameLayout(this)
        track.background = ui.round(Color.argb(80, 255, 255, 255), 2)
        val fill = View(this)
        fill.background = ui.round(Color.WHITE, 2)
        track.addView(fill, ui.fl(0, ui.match))
        val trLp = ui.fl(ui.match, ui.u(4), Gravity.BOTTOM)
        trLp.setMargins(ui.u(14), 0, ui.u(14), ui.u(12))
        track.visibility = View.GONE
        card.addView(track, trLp)
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, 20, 4, Color.WHITE)
        ring.visibility = View.GONE
        card.addView(ring, ui.fl(ui.match, ui.match))
        // Toplu düzenleme: a white tick on the marked channels.
        val mark = FrameLayout(this)
        mark.background = ui.round(Color.WHITE, 22)
        val tick = ImageView(this)
        tick.setImageResource(R.drawable.ic_check)
        tick.setColorFilter(C.INK, android.graphics.PorterDuff.Mode.SRC_IN)
        mark.addView(tick, ui.fl(ui.match, ui.match).apply { setMargins(ui.u(8), ui.u(8), ui.u(8), ui.u(8)) })
        val markLp = ui.fl(ui.u(44), ui.u(44), Gravity.TOP or Gravity.END)
        markLp.setMargins(0, ui.u(12), ui.u(12), 0)
        mark.visibility = if (selecting && ch.key in picked) View.VISIBLE else View.GONE
        card.addView(mark, markLp)
        // Where it comes from ("Abonelik +1", "Kool Türkiye"): shown when it says something.
        val from = LiveTv.sourceLabel(ch, section)
        val names = LiveTv.sourceNamesIn(ch, section)
        val showFrom = from.isNotEmpty() && !LiveTv.isRadio(ch) &&
            (names.size > 1 || section == LiveTv.ADDONS || (section.isEmpty() && LiveTv.sourceGroups().isNotEmpty() && names[0] != LiveTv.SUBSCRIPTION))
        if (showFrom) {
            val chip = ui.text(from, 14, Color.WHITE, 700)
            chip.isSingleLine = true
            chip.ellipsize = TextUtils.TruncateAt.END
            chip.maxWidth = ui.u(TILE_W / 2)
            chip.setPadding(ui.u(9), ui.u(3), ui.u(9), ui.u(3))
            chip.background = ui.round(Color.argb(140, 0, 0, 0), 8)
            val chipLp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END)
            chipLp.setMargins(0, 0, ui.u(12), ui.u(24))
            card.addView(chip, chipLp)
        }
        box.addView(card, ui.ll(ui.u(TILE_W), ui.u(TILE_H)))
        val name = ui.text(ch.name, 21, C.TEXT, 600)
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        box.addView(name, ui.ll(ui.u(TILE_W), ui.wrap, top = 14))
        val line = ui.text(LiveTv.groupIn(ch, section).ifBlank { " " }, 17, C.TEXT3, 500)
        line.isSingleLine = true
        line.ellipsize = TextUtils.TruncateAt.END
        box.addView(line, ui.ll(ui.u(TILE_W), ui.wrap, top = 4))
        val t = Tile(ch, img, name, line, fill, track, card, mark)
        box.tag = t
        bindNow(t)
        box.setOnFocusChangeListener { _, f ->
            ring.visibility = if (f) View.VISIBLE else View.GONE
            ui.lift(card, f, 1.08f, 24)
            if (f) {
                choose(ch)
                // Near the end of what is on the page: the next rows come.
                if (index >= rendered - COLUMNS * 3 && rendered < shown.size) renderUntil(rendered + ROWS_AT_ONCE * COLUMNS)
                lookAround(index)
            }
        }
        box.setOnClickListener { if (selecting) pick(t) else watch(ch) }
        box.setOnLongClickListener { if (selecting) actions() else menu(ch); true }
        // Up from the first row goes to the tabs; the buttons above stay reachable from there.
        box.setOnKeyListener { _, code, e ->
            if (code == android.view.KeyEvent.KEYCODE_DPAD_UP && e.action == android.view.KeyEvent.ACTION_DOWN && index < COLUMNS) {
                play.requestFocus()
                true
            } else false
        }
        return box
    }

    /** The guide for the cards around [index] (the ones on screen and the next row). */
    private fun lookAround(index: Int) {
        val row = index / COLUMNS
        for (r in maxOf(0, row - 1)..row + 2) for (c in 0 until COLUMNS) {
            val v = tileAt(r * COLUMNS + c) ?: continue
            val t = v.tag as? Tile ?: continue
            if (t.asked) continue
            t.asked = true
            work.execute {
                val n = try { LiveTv.fetchNow(applicationContext, t.ch) } catch (_: Throwable) { null }
                if (n != null) runOnUiThread { if (!isFinishing) bindNow(t) }
            }
        }
    }

    private fun bindNow(t: Tile) {
        val n = LiveTv.nowOf(t.ch)
        // Would not open when last tried: faded, said under it (still opens with OK).
        val dead = t.ch.key in failedNow
        t.card.alpha = if (dead) 0.45f else 1f
        if (n == null) t.line.text = if (dead) "Son denemede açılmadı" else LiveTv.groupIn(t.ch, section).ifBlank { " " }
        if (n != null) {
            t.name.text = n.title
            t.line.text = if (dead) "Son denemede açılmadı" else "${t.ch.name}  ·  ${LiveTv.untilText(n.end)}"
            t.track.visibility = View.VISIBLE
            t.track.post {
                t.fill.layoutParams = (t.fill.layoutParams as FrameLayout.LayoutParams).apply { width = (t.track.width * n.progress).toInt().coerceAtLeast(ui.u(4)) }
                t.fill.requestLayout()
            }
        }
        if (n != null && n.art.isNotBlank()) {
            t.img.scaleType = ImageView.ScaleType.CENTER_CROP
            t.img.setPadding(0, 0, 0, 0)
            Img.load(this, "w500", n.art, ui.u(TILE_W), t.img)
        } else if (t.ch.logo.isNotBlank() && t.img.drawable == null) {
            Img.load(this, "w300", t.ch.logo, ui.u(TILE_W), t.img, opaque = false)
        } else if (t.ch.logo.isBlank() && t.card.findViewWithTag<View>("initials") == null) {
            val big = ui.text(t.ch.name.take(14), 30, C.TEXT2, 700)
            big.tag = "initials"
            big.gravity = Gravity.CENTER
            t.card.addView(big, 1, ui.fl(ui.match, ui.match))
        }
    }

    // ── The chosen channel ──────────────────────────────────────────────────────

    private val chooseLater = Runnable { chosen?.let { showChosen(it, fetch = true) } }

    private fun choose(ch: LiveTv.Channel) {
        chosen = ch
        showChosen(ch, fetch = false)
        main.removeCallbacks(chooseLater)
        main.postDelayed(chooseLater, 260L)
    }

    private fun showChosen(ch: LiveTv.Channel, fetch: Boolean) {
        val n = LiveTv.nowOf(ch)
        val from = LiveTv.sourceNamesIn(ch, section).joinToString(" + ")
        where.text = listOf(ch.name, if (ch.number > 0) "${ch.number}" else "", from).filter { it.isNotBlank() }.joinToString("  ·  ")
        title.text = n?.title ?: ch.name
        about.text = listOf(n?.meta.orEmpty(), n?.about.orEmpty()).filter { it.isNotBlank() }.joinToString("  ·  ").ifBlank { if (n == null) LiveTv.groupIn(ch, section) else "" }
        about.visibility = if (about.text.isNullOrBlank()) View.GONE else View.VISIBLE
        if (n != null) {
            timeRow.visibility = View.VISIBLE
            startText.text = LiveTv.clock(n.start)
            val left = ((n.end - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
            val leftText = if (left >= 60) "${left / 60} sa ${left % 60} dk kaldı" else "$left dk kaldı"
            endText.text = LiveTv.clock(n.end) + "  ·  " + leftText + if (n.next.isNotBlank()) "  ·  Sonra: ${n.next}" else ""
            bar.post {
                barFill.layoutParams = (barFill.layoutParams as FrameLayout.LayoutParams).apply { width = (bar.width * n.progress).toInt() }
                barFill.requestLayout()
            }
        } else {
            timeRow.visibility = View.GONE
        }
        val isFav = LiveTv.isFavourite(this, ch.key)
        HomeLook.relabel(fav, if (isFav) "Favorilerde" else "Favorilere ekle", if (isFav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        hero(n?.art.orEmpty())
        if (fetch) {
            work.execute {
                val got = try { LiveTv.fetchNow(applicationContext, ch) } catch (_: Throwable) { null }
                runOnUiThread { if (!isFinishing && chosen?.key == ch.key && got != null && got !== n) showChosen(ch, fetch = false) }
            }
            // Its link made ready while it is only chosen: OK then opens it at once.
            main.postDelayed({ if (chosen?.key == ch.key) work.execute { runCatching { LiveTv.prefetch(applicationContext, ch.key) } } }, 900L)
        }
    }

    /** The programme's picture across the screen, crossfading; the dark page when there is none. */
    private fun hero(path: String) {
        if (path == heroArt) return
        heroArt = path
        val (front, back) = if (heroFront) heroB to heroA else heroA to heroB
        if (path.isEmpty()) {
            for (h in listOf(heroA, heroB)) h.animate().alpha(0f).setDuration(400).start()
            accent = 0
            HomeLook.stylePlay(ui, play, 0)
            return
        }
        Img.load(this, "w1280", path, ui.u(1920), front) { ok ->
            if (!ok || heroArt != path) return@load
            heroFront = !heroFront
            front.animate().alpha(1f).setDuration(450).start()
            back.animate().alpha(0f).setDuration(450).start()
            Img.bitmapOf(front)?.let { b ->
                accent = Fx.accent(b)
                HomeLook.stylePlay(ui, play, accent)
            }
        }
    }

    private fun toggleFavourite(ch: LiveTv.Channel) {
        val on = LiveTv.toggleFavourite(this, ch.key)
        Glass.toast(this, if (on) "${ch.name} favorilere eklendi" else "${ch.name} favorilerden çıkarıldı")
        if (chosen?.key == ch.key) showChosen(ch, fetch = false)
        // The tabs follow (a first favourite brings "Favoriler").
        val had = (0 until tabsRow.childCount).map { tabsRow.getChildAt(it).tag }
        if (tabNames() != had) {
            landOn = ch.key
            draw(keepFocus = true)
        }
    }

    /** Long press or MENU on a channel: favourite, its place among favourites, hide. */
    private fun menu(ch: LiveTv.Channel) {
        val isFav = LiveTv.isFavourite(this, ch.key)
        val favs = LiveTv.favourites(this)
        val at = favs.indexOf(ch.key)
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add("İzle" to { watch(ch) })
        items.add("Toplu düzenle (birden çok kanal seç)" to { startSelecting(ch) })
        if (tab in LiveTv.myGroupNames(this)) {
            items.add("Bu gruptan çıkar ($tab)" to { removeFromGroup(listOf(ch.key)) })
        }
        items.add((if (isFav) "Favorilerden çıkar" else "Favorilere ekle") to { toggleFavourite(ch) })
        if (isFav && at > 0) items.add("Favorilerde yukarı taşı" to { moveFavourite(ch, -1) })
        if (isFav && at in 0 until favs.size - 1) items.add("Favorilerde aşağı taşı" to { moveFavourite(ch, +1) })
        LiveTv.nowOf(ch)?.pick?.let { p -> items.add((if (p.isSeries) "Dizinin sayfası" else "Filmin sayfası") + ": " + p.title to { DetailActivity.open(this, p, full = true) }) }
        items.add("TV Rehberinde aç" to { openGuide() })
        items.add("Adını değiştir" to { rename(ch) })
        items.add((if (LiveTv.hasOwnNumber(this, ch.key)) "Numarasını değiştir (${ch.number})" else "Numara ver") to { renumber(ch) })
        items.add("Gruba ekle" to { toGroup(listOf(ch.key)) })
        items.add("Kategoriye taşı" to { toCategory(listOf(ch.key)) })
        items.add("Kanalı gizle" to { hide(ch) })
        if (tab in LiveTv.myGroupNames(this)) items.add("Grubu sil ($tab)" to { deleteGroup(tab) })
        if (tab in LiveTv.groups) {
            val locked = tab in LiveTv.lockedGroups(this)
            items.add((if (locked) "Kategorinin kilidini kaldır ($tab)" else "Kategoriyi PIN ile kilitle ($tab)") to { lockCategory(tab, !locked) })
        }
        val dead = LiveTv.failedKeys(this).size
        if (dead > 0) items.add("Açılmayan kanalları gizle ($dead)" to { hideFailed() })
        items.add("Sırala: ${LiveTv.SORT_NAMES[Prefs(this).liveSort.coerceIn(0, 2)].lowercase(java.util.Locale("tr", "TR"))}" to { chooseSort() })
        Dialogs.choose(this, ch.name, items.map { it.first }) { i -> items.getOrNull(i)?.second?.invoke() }
    }

    /** The owner's own name (only in LeXia; the logo follows the new name when one is known). */
    private fun rename(ch: LiveTv.Channel) {
        val own = LiveTv.hasOwnName(this, ch.key)
        Dialogs.input(this, "Kanalın adı", ch.name, subtitle = if (own) "Listedeki adı: ${ch.real} · Boş bırakırsan o ad geri gelir" else "Listedeki adı: ${ch.real}") { typed ->
            val name = typed.trim()
            LiveTv.rename(this, ch.key, if (name == ch.real) "" else name)
            Glass.toast(this, if (name.isBlank() || name == ch.real) "Listedeki ad geri geldi: ${ch.real}" else "Kanalın adı artık $name")
            landOn = ch.key
            draw(keepFocus = true)
        }
    }

    /** The owner's own number: the digits and the number order follow it. */
    private fun renumber(ch: LiveTv.Channel) {
        val start = if (LiveTv.hasOwnNumber(this, ch.key)) ch.number.toString() else ""
        Dialogs.input(this, "Kanal numarası", start, numeric = true,
            subtitle = "${ch.name} · Boş bırakırsan listedeki numara geri gelir", hint = "Örneğin 1", secret = false) { typed ->
            val n = typed.trim().toIntOrNull()?.takeIf { it in 1..9999 } ?: 0
            val other = LiveTv.shownChannels(this).firstOrNull { n > 0 && it.number == n && it.key != ch.key && LiveTv.hasOwnNumber(this, it.key) }
            LiveTv.renumber(this, ch.key, n)
            Glass.toast(this, when {
                n == 0 -> "Listedeki numara geri geldi"
                other != null -> "${ch.name} artık $n · ${other.name} numarasını bıraktı"
                else -> "${ch.name} artık $n"
            }, long = other != null)
            landOn = ch.key
            draw(keepFocus = true)
        }
    }

    private fun hideFailed() {
        val n = LiveTv.hideFailed(this)
        Glass.toast(this, "$n kanal gizlendi · Ayarlar › Gizlenen kanallar'dan geri gelir", long = true)
        draw(keepFocus = true)
    }

    /** Number, name, or most watched first: every list (and the player's ▲ ▼) follows. */
    private fun chooseSort() {
        val p = Prefs(this)
        Dialogs.chooseOne(this, "Kanalları sırala", LiveTv.SORT_NAMES, p.liveSort.coerceIn(0, 2)) { i ->
            if (i == p.liveSort) return@chooseOne
            p.liveSort = i
            landOn = chosen?.key.orEmpty()
            draw(keepFocus = true)
        }
    }

    private fun moveFavourite(ch: LiveTv.Channel, by: Int) {
        if (!LiveTv.moveFavourite(this, ch.key, by)) return
        landOn = ch.key
        if (tab == FAVS) showTab(FAVS, ch.key)
        Glass.toast(this, if (by < 0) "${ch.name} yukarı taşındı" else "${ch.name} aşağı taşındı")
    }

    private fun hide(ch: LiveTv.Channel) {
        val i = shown.indexOfFirst { it.key == ch.key }
        LiveTv.toggleHidden(this, ch.key)
        Glass.toast(this, "${ch.name} gizlendi · Ayarlar › Canlı TV'den geri getirilir", long = true)
        landOn = shown.getOrNull(i + 1)?.key ?: shown.getOrNull(i - 1)?.key.orEmpty()
        draw(keepFocus = true)
    }

    private fun openGuide() {
        if (LiveTv.channels.isEmpty()) return
        LiveGuideActivity.open(this, if (tab == ALL || tab == SEARCH) "Tüm kanallar" else tab)
    }

    /** Channels whose name (letters as Turkish reads them) or number has what was typed. */
    private fun found(q: String): List<LiveTv.Channel> {
        // The country mark counts as letters here ("uk tlc" finds "UK: TLC", "tlc" finds both).
        fun letters(s: String) = LiveTv.norm(s).replace("~", "")
        val k = letters(q)
        if (k.isEmpty()) return emptyList()
        val n = q.trim().toIntOrNull()
        // Each name made into letters once (thousands of channels: not twice per channel).
        return LiveTv.shownChannels(this).asSequence().map { it to letters(it.name) }
            .filter { (ch, l) -> (n != null && ch.number == n) || l.contains(k) }
            .sortedBy { (ch, l) -> if (l.startsWith(k) || (n != null && ch.number == n)) 0 else 1 }
            .map { it.first }.toList()
    }

    private fun search() {
        if (LiveTv.channels.isEmpty()) return
        Dialogs.input(this, "Kanal ara", query, hint = "Kanal adı veya numarası") { q ->
            query = q
            if (q.isEmpty()) {
                if (tab == SEARCH) tab = ALL
                draw(keepFocus = false)
                return@input
            }
            tab = SEARCH
            draw(keepFocus = false)
        }
    }

    private fun jumpTab(name: String, none: String) {
        if (name !in tabNames()) {
            Glass.toast(this, none)
            return
        }
        tab = name
        draw(keepFocus = false)
    }

    /** Number keys on the page: the channel with that number, among every channel. */
    private fun jumpTo(number: String) {
        val n = number.toIntOrNull() ?: return
        // In the section shown (a number the other section has is not a card here).
        val ch = LiveTv.ofSection(LiveTv.shownChannels(this), section).firstOrNull { it.number == n }
        if (ch == null) {
            Glass.toast(this, "$n numaralı kanal yok")
            return
        }
        if (tab != ALL) {
            tab = ALL
            landOn = ch.key
            draw(keepFocus = false)
        } else {
            showTab(ALL, ch.key)
        }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (LiveTv.channels.isNotEmpty() && body.visibility == View.VISIBLE) {
            when (keyCode) {
                in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> {
                    if (typed.length < 4) typed += (keyCode - android.view.KeyEvent.KEYCODE_0).toString()
                    Glass.toast(this, typed)
                    main.removeCallbacks(typedGo)
                    main.postDelayed(typedGo, 1_300L)
                    return true
                }
                android.view.KeyEvent.KEYCODE_GUIDE, android.view.KeyEvent.KEYCODE_PROG_RED -> { openGuide(); return true }
                // The coloured keys, as on a TV box: green favourites, yellow recent, blue search.
                android.view.KeyEvent.KEYCODE_PROG_GREEN -> { jumpTab(FAVS, "Henüz favori kanal yok · uzun bas › Favorilere ekle"); return true }
                android.view.KeyEvent.KEYCODE_PROG_YELLOW -> { jumpTab(RECENT, "Henüz izlenen kanal yok"); return true }
                android.view.KeyEvent.KEYCODE_PROG_BLUE -> { search(); return true }
                android.view.KeyEvent.KEYCODE_SEARCH -> { search(); return true }
                android.view.KeyEvent.KEYCODE_MENU -> { if (selecting) actions() else chosen?.let(::menu); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ── Toplu düzenleme ─────────────────────────────────────────────────────────

    private fun startSelecting(first: LiveTv.Channel?) {
        selecting = true
        picked.clear()
        first?.let { picked.add(it.key) }
        play.text = "İşlemler (${picked.size})"
        landOn = first?.key.orEmpty()
        showTab(tab, landOn)
        Glass.toast(this, "OK ile kanalları seç · Uzun bas ya da İşlemler: ne yapılacağı", long = true)
    }

    private fun stopSelecting(focusKey: String = chosen?.key.orEmpty()) {
        selecting = false
        picked.clear()
        play.text = "İzle"
        landOn = focusKey
        draw(keepFocus = true)
    }

    /** OK on a card while choosing: marked, or no longer. */
    private fun pick(t: Tile) {
        if (!picked.remove(t.ch.key)) picked.add(t.ch.key)
        t.mark.visibility = if (t.ch.key in picked) View.VISIBLE else View.GONE
        play.text = "İşlemler (${picked.size})"
        rowTitle.text = rowTitleText()
    }

    private fun repaintMarks() {
        for (r in 0 until grid.childCount) {
            val row = grid.getChildAt(r) as? LinearLayout ?: continue
            for (c in 0 until row.childCount) (row.getChildAt(c).tag as? Tile)?.let { it.mark.visibility = if (it.ch.key in picked) View.VISIBLE else View.GONE }
        }
        play.text = "İşlemler (${picked.size})"
        rowTitle.text = rowTitleText()
    }

    /** What to do with the marked channels. */
    private fun actions() {
        val keys = picked.toList()
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (keys.isNotEmpty()) {
            val n = keys.size
            val allFav = keys.all { LiveTv.isFavourite(this, it) }
            items.add((if (allFav) "Favorilerden çıkar ($n)" else "Favorilere ekle ($n)") to {
                val changed = LiveTv.favouriteAll(this, keys, on = !allFav)
                Glass.toast(this, if (allFav) "$changed kanal favorilerden çıkarıldı" else "$changed kanal favorilere eklendi")
                stopSelecting()
            })
            items.add("Gruba ekle ($n)" to { toGroup(keys) })
            if (tab in LiveTv.myGroupNames(this)) items.add("Bu gruptan çıkar ($n)" to { removeFromGroup(keys) })
            items.add("Kategoriye taşı ($n)" to { toCategory(keys) })
            items.add("Numara ver ($n)" to { numberAll(keys) })
            items.add("Gizle ($n)" to {
                val gone = LiveTv.hideAll(this, keys)
                Glass.toast(this, "$gone kanal gizlendi · Ayarlar › Canlı TV'den geri getirilir", long = true)
                stopSelecting("")
            })
        }
        items.add("Bu sekmedekilerin hepsini seç (${shown.size})" to { shown.forEach { picked.add(it.key) }; repaintMarks() })
        if (keys.isNotEmpty()) items.add("Seçimi temizle" to { picked.clear(); repaintMarks() })
        items.add("Bitir" to { stopSelecting() })
        Dialogs.choose(this, if (keys.isEmpty()) "Henüz kanal seçilmedi" else "${keys.size} kanal seçili", items.map { it.first }) { i -> items.getOrNull(i)?.second?.invoke() }
    }

    /** Adds [keys] to one of the owner's groups, or to a new one. */
    private fun toGroup(keys: List<String>) {
        val names = LiveTv.myGroupNames(this)
        val items = names + "Yeni grup…"
        Dialogs.choose(this, "Hangi gruba?", items) { i ->
            val name = names.getOrNull(i)
            if (name != null) addTo(name, keys)
            else if (i == names.size) Dialogs.input(this, "Yeni grubun adı", "", subtitle = "Örneğin Maçlar · Canlı TV'de ve oynatıcıda sekme olur", hint = "Grup adı", secret = false) { typed ->
                val n = typed.trim().take(30)
                when {
                    n.isEmpty() -> Unit
                    n in LiveTv.myGroupNames(this) -> addTo(n, keys)
                    LiveTv.groupNameTaken(this, n) -> Glass.toast(this, "“$n” adı kullanılıyor, başka bir ad yaz", long = true)
                    else -> addTo(n, keys)
                }
            }
        }
    }

    private fun addTo(name: String, keys: List<String>) {
        val added = LiveTv.addToGroup(this, name, keys)
        Glass.toast(this, if (added == 0) "Hepsi zaten “$name” grubunda" else "$added kanal “$name” grubuna eklendi")
        if (selecting) stopSelecting() else { landOn = keys.firstOrNull().orEmpty(); draw(keepFocus = true) }
    }

    private fun removeFromGroup(keys: List<String>) {
        val name = tab
        LiveTv.removeFromGroup(this, name, keys)
        Glass.toast(this, "${keys.size} kanal “$name” grubundan çıkarıldı")
        if (selecting) stopSelecting("") else draw(keepFocus = true)
    }

    private fun deleteGroup(name: String) {
        Dialogs.confirm(this, "“$name” grubu silinsin mi?", "Kanallar silinmez, yalnızca bu grup kalkar.") {
            LiveTv.deleteGroup(this, name)
            Glass.toast(this, "“$name” grubu silindi")
            tab = ALL
            draw(keepFocus = false)
        }
    }

    /** A category that opens only with the PIN (one is made first when there is none), or open again. */
    private fun lockCategory(name: String, on: Boolean) {
        if (!on) {
            Dialogs.pin(this, ok = {
                LiveTv.setLocked(this, name, false)
                Glass.toast(this, "“$name” kategorisinin kilidi kaldırıldı")
                draw(keepFocus = true)
            })
            return
        }
        val lock = {
            LiveTv.setLocked(this, name, true)
            LiveTv.unlocked = false
            Glass.toast(this, "“$name” kilitlendi · açmak için PIN sorulur", long = true)
            tab = ALL
            landOn = ""
            draw(keepFocus = false)
        }
        if (Prefs(this).pin.isNotEmpty()) {
            lock()
            return
        }
        Dialogs.input(this, "4 haneli PIN belirle", "", numeric = true,
            subtitle = "Kilitli kategoriler bu PIN ile açılır; ayarlar da aynı PIN'le korunur.") { a ->
            if (a.length != 4 || a.any { !it.isDigit() }) {
                Glass.toast(this, "PIN 4 haneli olmalı")
                return@input
            }
            Dialogs.input(this, "PIN'i tekrar gir", "", numeric = true) { b ->
                if (a != b) {
                    Glass.toast(this, "PIN'ler uyuşmadı")
                    return@input
                }
                Prefs(this).pin = a
                lock()
            }
        }
    }

    /** Moves [keys] into another category (only in LeXia), or back to the list's own. */
    private fun toCategory(keys: List<String>) {
        val cats = LiveTv.groups
        if (cats.isEmpty()) {
            Glass.toast(this, "Kategori bulunamadı")
            return
        }
        val items = cats + "Listedeki kategorisine döndür"
        Dialogs.choose(this, "Hangi kategoriye?", items) { i ->
            if (i !in items.indices) return@choose
            val to = cats.getOrNull(i).orEmpty()
            LiveTv.moveToCategory(this, keys, to)
            Glass.toast(this, if (to.isEmpty()) "${keys.size} kanal kendi kategorisine döndü" else "${keys.size} kanal “$to” kategorisine taşındı")
            if (selecting) stopSelecting() else { landOn = keys.firstOrNull().orEmpty(); draw(keepFocus = true) }
        }
    }

    /** Numbers in the order the channels were marked, from the number typed. */
    private fun numberAll(keys: List<String>) {
        Dialogs.input(this, "İlk numara", "", numeric = true,
            subtitle = "Seçtiğin sırayla numara alırlar: örneğin 101, 102, 103…", hint = "Örneğin 101", secret = false) { typed ->
            val start = typed.trim().toIntOrNull()?.takeIf { it in 1..9999 }
            if (start == null) {
                Glass.toast(this, "1 ile 9999 arasında bir numara yaz")
                return@input
            }
            val last = LiveTv.numberFrom(this, keys, start)
            Glass.toast(this, if (last == start) "Kanal artık $start" else "${keys.size} kanal $start–$last numaralarını aldı")
            stopSelecting()
        }
    }

    override fun onBackPressed() {
        // Back ends choosing first; the next Back leaves Canlı TV.
        if (selecting) {
            stopSelecting()
            return
        }
        super.onBackPressed()
    }

    // ── Watching ────────────────────────────────────────────────────────────────

    private fun watch(ch: LiveTv.Channel) {
        if (opening) return
        val list = shown.ifEmpty { listOf(ch) }
        LiveTv.prefer = section
        LiveTv.watch(this, ch, list, if (tab == ALL) "Tüm kanallar" else tab, REQUEST_WATCH,
            opening = {
                opening = true
                Glass.toast(this, "${ch.name} açılıyor…")
                main.postDelayed({ opening = false }, 4_000L)
            },
            failed = {
                opening = false
                Glass.toast(this, "${ch.name} şu an açılmıyor", long = true)
            }
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_WATCH) return
        opening = false
        landOn = data?.getStringExtra(LeXiaPlayerActivity.RESULT_LIVE_KEY).orEmpty()
        draw(keepFocus = true)
    }

    // ── Nothing to show ─────────────────────────────────────────────────────────

    private fun showState(loading: Boolean) {
        info.visibility = View.GONE
        rowTitle.text = ""
        grid.removeAllViews()
        hero("")
        val box = when {
            loading -> ui.emptyState(R.drawable.ic_tv, "Kanallar yükleniyor", "Aboneliğin ve eklentilerin kanalları okunuyor.")
            !LiveTv.configured(this) -> ui.emptyState(
                R.drawable.ic_tv, "Canlı TV kurulmadı",
                "Aboneliğinin portal adresini ve MAC adresini gir. Eklentilerdeki TV kanalları da burada görünür.",
                action = "Aboneliği ekle"
            ) { LiveTv.setup(this) { draw(keepFocus = false) } }
            else -> ui.emptyState(
                R.drawable.ic_tv, "Kanallar gelmedi",
                LiveTv.problem.ifEmpty { "Abonelikten kanal listesi alınamadı." } + " Adresi ve MAC'i denetleyebilirsin.",
                action = "Aboneliği düzenle"
            ) { LiveTv.setup(this) { draw(keepFocus = false) } }
        }
        body.visibility = View.GONE
        stateBox.removeAllViews()
        stateBox.visibility = View.VISIBLE
        stateBox.addView(box, ui.fl(ui.u(1100), ui.wrap, android.view.Gravity.CENTER))
        box.post { box.findFocus() ?: focusFirst(box) }
    }

    private fun focusFirst(v: View) {
        val list = ArrayList<View>()
        v.addFocusables(list, View.FOCUS_DOWN)
        list.firstOrNull()?.requestFocus()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}

private const val RECENT = "Son izlenenler"
private const val FAVS = "Favoriler"
private const val ALL = "Tüm kanallar"
private const val SEARCH = "Arama"
private const val TILE_W = 318
private const val TILE_H = 179
private const val TILE_GAP = 34
