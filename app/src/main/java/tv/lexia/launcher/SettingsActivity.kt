package tv.lexia.launcher

import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaSoundStyle
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Ayarlar (31 Aralık): the first page is a board of dark cards, each with its own colour; a page opened from it has its
 * sign and what it is on the left, its list on the right.
 */
class SettingsActivity : Activity() {

    private abstract class Item
    private class Header(val text: String) : Item()
    private class Note(val text: String, val code: Boolean = false) : Item()
    private class Row(
        val title: String,
        val desc: String = "",
        /** An app's own icon; loaded away from the screen. */
        val icon: (() -> Drawable?)? = null,
        val chevron: Boolean = false,
        val value: () -> String = { "" },
        val action: (() -> Unit)? = null,
        /** Named choices; left/right steps through them, OK opens the list (or flips two). */
        val choices: List<String>? = null,
        val selected: () -> Int = { 0 },
        val pick: (Int) -> Unit = {},
        /** The icon of the page this row opens; the big icon on the left turns into it. */
        val pageIcon: Int = 0,
        /** Lines of icon badges under the title (as the source page's), always shown. */
        val badges: List<List<QualityBadges.Badge>> = emptyList(),
        /** Why this does nothing now ("Hava durumu kapalı"); empty: it works. */
        val off: () -> String = { "" },
        /** The light of the page it opens. */
        val tone: Int = 0,
        /** The home row it stands for: OK takes it up, ▲ and ▼ carry it. */
        val carry: String = ""
    ) : Item()

    /**
     * One settings page. [keys] are the settings "Varsayılana döndür" puts back; [preview] is
     * "saver" or "home" for a live picture on the left instead of the big icon.
     */
    private class Page(
        val title: String,
        val iconRes: Int,
        /** Its faint light; 0 none. */
        val tone: Int = 0,
        val keys: List<String> = emptyList(),
        val preview: String = "",
        /** What "Varsayılana döndür" also puts back beyond [keys] (settings kept elsewhere). */
        val reset: (() -> Unit)? = null,
        val items: () -> List<Item>
    )

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var bigIcon: ImageView
    private lateinit var disc: FrameLayout
    private lateinit var subTitle: TextView
    /** The section of glass rows being filled while a page is built. */
    private var group: LinearLayout? = null
    /** What the big icon shows now, so the same icon is not faded in again. */
    private var iconNow: Any? = null
    private lateinit var pageTitle: TextView
    private lateinit var descText: TextView
    private lateinit var scroll: GlidePage
    private lateinit var list: LinearLayout
    /** The list with the white plate behind it, which glides from row to row. */
    private lateinit var listBox: FrameLayout
    private lateinit var plate: View
    private lateinit var rootView: FrameLayout
    /** The two panes of a page opened from the board. */
    private lateinit var panes: LinearLayout
    /** The first page. */
    private lateinit var board: FrameLayout
    private lateinit var cards: LinearLayout
    private lateinit var boardScroll: GlidePage
    private var baseBackground: android.graphics.drawable.Drawable? = null
    private lateinit var previewBox: FrameLayout
    private lateinit var preview: Preview

    private var updateState = ""
    private val stack = ArrayList<Page>()
    private val returnFocus = ArrayList<Int>()
    private val rows = ArrayList<View>()
    private val refreshers = ArrayList<() -> Unit>()


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        SpeedHints.look()

        val root = ui.hbox()

        val left = ui.vbox()
        left.gravity = Gravity.CENTER
        left.setPadding(ui.u(80), 0, ui.u(40), 0)
        bigIcon = ImageView(this)
        bigIcon.setColorFilter(Color.argb(235, 255, 255, 255), PorterDuff.Mode.SRC_IN)
        // The icon sits on a plate of the page's own colour, as on the board.
        disc = FrameLayout(this)
        disc.background = ui.gradient(GradientDrawable.Orientation.TL_BR, C.CARD, C.CARD, radius = 72)
        disc.addView(bigIcon, FrameLayout.LayoutParams(ui.u(130), ui.u(130), Gravity.CENTER))
        left.addView(disc, ui.ll(ui.u(240), ui.u(240)))
        previewBox = FrameLayout(this)
        previewBox.visibility = View.GONE
        left.addView(previewBox, ui.ll(ui.u(Preview.W), ui.u(Preview.H)))
        preview = Preview(this, ui, prefs)
        pageTitle = ui.heading("", 54)
        pageTitle.gravity = Gravity.CENTER
        left.addView(pageTitle, ui.ll(ui.wrap, ui.wrap, top = 44))
        subTitle = ui.text("", 21, C.TEXT3, 500)
        subTitle.gravity = Gravity.CENTER
        subTitle.letterSpacing = 0.04f
        left.addView(subTitle, ui.ll(ui.wrap, ui.wrap, top = 10))
        descText = ui.text("", 23, C.TEXT2, 400)
        descText.gravity = Gravity.CENTER
        descText.maxWidth = ui.u(560)
        descText.setLineSpacing(0f, 1.2f)
        descText.visibility = View.GONE
        left.addView(descText, ui.ll(ui.wrap, ui.wrap, top = 22))
        root.addView(left, ui.ll(0, ui.match, weight = 0.42f))

        scroll = GlidePage(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        list = ui.vbox()
        list.clipChildren = false
        list.clipToPadding = false
        list.setPadding(ui.u(24), ui.u(120), ui.u(110), ui.u(200))
        listBox = FrameLayout(this)
        listBox.clipChildren = false
        listBox.clipToPadding = false
        plate = View(this)
        plate.background = ui.round(Color.WHITE, D.PLATE)
        plate.alpha = 0f
        plate.elevation = ui.uf(8)
        plate.animate().setUpdateListener { ink() }
        // The page lays it out as nothing: where it stands is [plateAt], drawn anew after every layout.
        plate.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> stand() }
        listBox.addView(plate, FrameLayout.LayoutParams(0, 0))
        listBox.addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        list.elevation = ui.uf(9)
        scroll.addView(listBox)
        root.addView(ui.clipBox(scroll), ui.ll(0, ui.match, weight = 0.58f))

        panes = root
        panes.visibility = View.GONE
        rootView = FrameLayout(this)
        rootView.background = ui.ground()
        baseBackground = rootView.background
        rootView.addView(board(), ui.fl(ui.match, ui.match))
        rootView.addView(root, ui.fl(ui.match, ui.match))
        setContentView(rootView)
        Sound.attach(this)
        Dialogs.pin(this, { push(mainPage()) }, { finish() })
    }

    // ---------- The board (first page) ----------

    private fun board(): View {
        board = FrameLayout(this)
        board.clipChildren = false
        boardScroll = GlidePage(this)
        boardScroll.isVerticalScrollBarEnabled = false
        boardScroll.overScrollMode = View.OVER_SCROLL_NEVER
        cards = ui.vbox()
        cards.clipChildren = false
        cards.clipToPadding = false
        cards.setPadding(ui.u(TopMenu.SIDE), ui.u(22), ui.u(TopMenu.SIDE), ui.u(90))
        boardScroll.addView(cards)
        // What scrolls up goes under the menu's foot, never over it.
        board.addView(ui.clipBox(boardScroll), ui.fl(ui.match, ui.match).apply { topMargin = ui.u(TopMenu.TOP + TopMenu.HIGH + 16) })
        val menu = TopMenu.of(this, ui)
        board.addView(menu.view, menu.place())
        return board
    }

    private fun fillBoard(items: List<Item>) {
        cards.removeAllViews()
        cards.addView(ui.headed("Ayarlar", "Sürüm ${Updater.current}", 50), ui.ll(ui.wrap, ui.wrap, top = 14, bottom = 4))
        var line: LinearLayout? = null
        for (item in items) when (item) {
            is Header -> {
                line = null
                cards.addView(HomeLook.eyebrow(ui, item.text), ui.ll(ui.wrap, ui.wrap, top = 28, bottom = 18))
            }
            is Row -> {
                val open = line
                if (open == null) {
                    line = ui.hbox().also {
                        it.clipChildren = false
                        cards.addView(it, ui.ll(ui.match, ui.u(CARD_HIGH), bottom = 18))
                        it.addView(card(item), ui.ll(0, ui.match, weight = 1f))
                        // Its neighbour's place, until there is one.
                        it.addView(View(this), ui.ll(0, ui.match, left = 20, weight = 1f))
                    }
                } else {
                    open.removeViewAt(1)
                    open.addView(card(item), ui.ll(0, ui.match, left = 20, weight = 1f))
                    line = null
                }
            }
            else -> {}
        }
    }

    /** One section on the board: its sign on its own colour, its name, and how it stands now (or what is in it). */
    private fun card(r: Row): View {
        val tone = if (r.tone != 0) r.tone else C.LIME
        val v = ui.hbox()
        v.tag = r
        v.isFocusable = true
        v.isClickable = true
        v.contentDescription = r.title
        v.setPadding(ui.u(28), 0, ui.u(26), 0)
        v.background = ui.gradient(GradientDrawable.Orientation.TL_BR, Fx.blend(C.SURFACE, tone, 0.13f), C.SURFACE, C.SURFACE, radius = 24).apply { setStroke(maxOf(1, ui.u(1)), C.LINE) }
        val sign = ui.sign(r.pageIcon, tone, 70)
        v.addView(sign, ui.ll(ui.u(70), ui.u(70), right = 24))
        val words = ui.vbox()
        val name = ui.text(r.title, 26, C.TEXT, 800)
        name.letterSpacing = -0.035f
        name.maxLines = 1
        words.addView(name)
        val now = ui.text("", 19, C.TEXT2, 600)
        now.maxLines = 1
        now.ellipsize = android.text.TextUtils.TruncateAt.END
        words.addView(now, ui.ll(ui.match, ui.wrap, top = 5))
        v.addView(words, ui.ll(0, ui.wrap, weight = 1f))
        val go = ImageView(this)
        go.setImageResource(R.drawable.ic_chevron_right)
        go.setColorFilter(C.TEXT3, PorterDuff.Mode.SRC_IN)
        v.addView(go, ui.ll(ui.u(28), ui.u(28), left = 14))
        v.setOnHoverListener { h, e ->
            if (e.action == android.view.MotionEvent.ACTION_HOVER_ENTER && !h.isFocused) h.requestFocusFromTouch()
            false
        }
        v.setOnFocusChangeListener { _, f ->
            v.foreground = if (f) HomeLook.Ring(ui, 24) else null
            ui.lift(v, f, 1.012f, 10)
            Motion.to(sign, Motion.GROW, if (f) 1.07f else 1f)
        }
        v.setOnClickListener {
            r.action?.invoke()
            afterChange()
            refreshValues()
        }
        val show = {
            val s = why(r).ifEmpty { try { r.value() } catch (_: Throwable) { "" } }
            // With nothing to say of how it stands: what is in it, its first words.
            now.text = s.ifEmpty { r.desc.substringBefore(';').substringBefore(':').trimEnd('.') }
        }
        show()
        refreshers.add(show)
        rows.add(v)
        return v
    }

    // ---------- Navigation ----------

    private fun push(p: Page) {
        // OK twice in a row: the page was opened twice, and Geri had to be pressed twice.
        if (sliding) return
        if (stack.isNotEmpty()) returnFocus.add(focusedRow())
        stack.add(p)
        if (stack.size == 1) render(0, true) else slideOut(1) { render(0, true) }
    }

    private fun focusedRow(): Int = rows.indexOfFirst { it.hasFocus() }.coerceAtLeast(0)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (carried != null) return putDown()
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            val back = returnFocus.removeAt(returnFocus.size - 1)
            slideOut(-1) { render(back, true) }
        } else {
            finish()
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private fun render(focus: Int, animate: Boolean) {
        val page = stack.last()
        carried = null
        tone(page)
        plate.animate().cancel()
        plateRun?.cancel()
        plate.alpha = 0f
        plateOn = null
        looks.clear()
        pageTitle.text = page.title
        showIcon(page.iconRes, null, false)
        disc.visibility = if (page.preview.isEmpty()) View.VISIBLE else View.GONE
        subTitle.text = if (stack.size == 1) "LeXia  ·  Sürüm ${Updater.current}" else stack.dropLast(1).joinToString("  ›  ") { it.title }
        previewBox.visibility = if (page.preview.isEmpty()) View.GONE else View.VISIBLE
        showPreview()
        list.removeAllViews()
        rows.clear()
        refreshers.clear()
        // A page whose facts cannot be read says so instead of closing LeXia.
        val items = try { page.items().toMutableList() } catch (_: Throwable) { mutableListOf() }
        if (page.keys.isNotEmpty() || page.reset != null) {
            items.add(Header("SIFIRLA"))
            items.add(
                Row(
                    "Bu sayfayı varsayılana döndür",
                    "Yalnızca bu sayfadaki ayarlar ilk hâline döner. Diğer sayfalar, Listem ve PIN olduğu gibi kalır.",
                    action = {
                        Dialogs.confirm(this, "${page.title} varsayılana dönsün mü?", "Bu sayfadaki ayarlar ilk hâline döner.") {
                            prefs.resetKeys(page.keys)
                            try { page.reset?.invoke() } catch (_: Exception) { }
                            afterChange()
                            Glass.toast(this, "Varsayılana döndü")
                            render(focusedRow(), false)
                        }
                    }
                )
            )
        }
        group = null
        val first = stack.size == 1
        board.visibility = if (first) View.VISIBLE else View.GONE
        panes.visibility = if (first) View.GONE else View.VISIBLE
        if (first) fillBoard(items)
        else for (item in items) {
            when (item) {
                // One glass pane for the whole page (as the other screens' panels); the headings inside it.
                is Header -> {
                    val pane = section()
                    val t = ui.label(item.text, C.TEXT3)
                    pane.addView(t, ui.ll(ui.wrap, ui.wrap, left = 30, top = if (pane.childCount == 0) 18 else 34, bottom = 10))
                }
                is Note -> section().addView(noteView(item), ui.ll(ui.match, ui.wrap, top = 6, bottom = 6))
                is Row -> section().addView(rowView(item, page), ui.ll(ui.match, ui.wrap))
            }
        }
        group = null
        refreshValues()
        // A page opens on its first setting, not on the words above it.
        val at = if (focus == 0 && items.firstOrNull() is Note && items.any { it is Row }) 1 else focus
        rows.getOrNull(at.coerceIn(0, maxOf(0, rows.size - 1)))?.let { row ->
            // The first page is built before the window stands: the remote is put on it then.
            if (!row.requestFocus()) row.post { if (rows.none { it.hasFocus() }) row.requestFocus() }
        }
        if (animate) {
            if (focus == 0) (if (first) boardScroll else scroll).scrollTo(0, 0)
            // Going deeper the new page comes in from the right; going back, from the left.
            val dist = if (Fx.lite) 30f else 160f
            for (v in moving()) {
                v.alpha = 0f
                v.translationX = ui.uf(dist) * slideDir
                v.animate().alpha(1f).translationX(0f).setDuration(D.MED + 60)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
            slideDir = 1
        }
    }

    /**
     * The glass pane the next rows go on: each section (under its small heading) is one rounded
     * pane, like tvOS and iOS settings. The white plate glides over it.
     */
    private fun section(): LinearLayout {
        group?.let { return it }
        val g = ui.vbox()
        g.clipChildren = false
        g.clipToPadding = false
        g.setPadding(ui.u(8), ui.u(8), ui.u(8), ui.u(8))
        g.background = ui.round(C.SURFACE, 26, 1, C.LINE)
        list.addView(g, ui.ll(ui.match, ui.wrap, bottom = 6))
        group = g
        return g
    }

    /** The big icon on the left; a new one fades and settles in, an app's own icon keeps its colours. */
    private fun showIcon(res: Int, drawable: Drawable?, animate: Boolean) {
        val key: Any = drawable ?: res
        if (key == iconNow) return
        iconNow = key
        fun set() {
            if (drawable != null) {
                bigIcon.clearColorFilter()
                bigIcon.setImageDrawable(drawable)
            } else {
                bigIcon.setImageResource(res)
                bigIcon.setColorFilter(Color.argb(235, 255, 255, 255), PorterDuff.Mode.SRC_IN)
            }
        }
        bigIcon.animate().cancel()
        if (!animate || Fx.lite) {
            set()
            bigIcon.alpha = 1f
            bigIcon.scaleX = 1f
            bigIcon.scaleY = 1f
            return
        }
        bigIcon.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(110).withEndAction {
            set()
            bigIcon.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(D.MED)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }.start()
    }

    /** +1 when a page opens (comes from the right), -1 when going back. */
    private var slideDir = 1

    /** The page on screen is on its way out; the next one is not there yet. */
    private var sliding = false

    /** What slides as one page gives way to another. */
    private fun moving(): List<View> = if (board.visibility == View.VISIBLE) listOf(cards) else listOf(listBox, pageTitle)

    /** The page on screen slides out the other way first, then [then] builds the next one. */
    private fun slideOut(dir: Int, then: () -> Unit) {
        if (Fx.lite || rows.isEmpty()) {
            slideDir = dir
            then()
            return
        }
        for (v in moving()) v.animate().alpha(0f).translationX(-ui.uf(120) * dir).setDuration(140).start()
        sliding = true
        list.postDelayed({
            sliding = false
            slideDir = dir
            then()
        }, 140)
    }

    private fun refreshValues() {
        for (r in refreshers) r()
        showPreview()
    }

    /** Rebuilds the live picture on the left, if this page has one. */
    private fun showPreview() {
        val kind = stack.lastOrNull()?.preview ?: ""
        if (kind.isEmpty()) {
            preview.stop()
            previewBox.removeAllViews()
            return
        }
        // The films are read in the background the first time; drawn again when they are there.
        preview.onReady = { if (!isFinishing && !isDestroyed) showPreview() }
        preview.load()
        previewBox.removeAllViews()
        previewBox.addView(when (kind) {
            "saver" -> preview.saver()
            "subtitle" -> subLook().let { (look, size, offset) ->
                preview.subtitle(look, size, offset, subBox ?: LeXiaNuvio.subtitleBox(this).also { subBox = it }, subEdge ?: LeXiaNuvio.subtitleEdge(this).also { subEdge = it })
            }
            else -> preview.home()
        }, ui.fl(ui.match, ui.match))
    }

    /** Settings that take effect outside this screen right away. */
    private fun afterChange() {
        Smooth.dress(this, Guard.page)
        NightSleep.schedule(this)
    }

    private fun rowView(r: Row, page: Page): View {
        // The row: a line (title, value) and, while selected, its description just under it.
        val v = ui.vbox()
        v.setPadding(ui.u(30), 0, ui.u(30), 0)
        v.isFocusable = true
        v.isClickable = true
        // A mouse (or an air remote's pointer) selects the row it points at, like the arrow keys do.
        v.setOnHoverListener { h, e ->
            if (e.action == android.view.MotionEvent.ACTION_HOVER_ENTER && !h.isFocused) h.requestFocusFromTouch()
            false
        }
        val line = ui.hbox()
        var picture: Drawable? = null
        if (r.icon != null) {
            val iv = ImageView(this)
            line.addView(iv, ui.ll(ui.u(48), ui.u(48), right = 22))
            // Forty apps' icons read one after the other held the page back as it opened.
            Perf.later("simge:${r.title}") {
                val d = try { r.icon.invoke() } catch (_: Exception) { null } ?: return@later
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    picture = d
                    iv.setImageDrawable(d)
                    if (v.hasFocus()) showIcon(0, d, true)
                }
            }
        }
        val title = ui.text(r.title, 26, C.TEXT, 700)
        v.tag = r
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        line.addView(title, ui.ll(0, ui.wrap, weight = 1f))
        val value = ui.text("", 23, C.TEXT2, 600)
        value.maxLines = 1
        line.addView(value, ui.ll(ui.wrap, ui.wrap, left = 20))
        // Three or four short choices show side by side while selected: "Yumuşak · Klasik · Kapalı".
        val seg = ui.hbox()
        seg.visibility = View.GONE
        seg.setPadding(ui.u(5), ui.u(5), ui.u(5), ui.u(5))
        seg.background = ui.round(Color.argb(20, 11, 11, 13), 30)
        line.addView(seg, ui.ll(ui.wrap, ui.wrap, left = 20))
        val chev = ui.text(if (r.chevron) "›" else "", 36, C.TEXT3, 400)
        line.addView(chev, ui.ll(ui.wrap, ui.wrap, left = if (r.chevron) 18 else 0))
        v.addView(line, ui.ll(ui.match, ui.u(88)))
        val marks = r.badges.filter { it.isNotEmpty() }.map { QualityBadges(this, ui, it, ui.uf(1), 18f, gap = 16f) }
        for ((i, m) in marks.withIndex()) v.addView(m, ui.ll(ui.match, ui.wrap, top = if (i == 0) -10 else 0, bottom = 14))
        val desc = ui.text(r.desc, 20, Color.argb(160, 11, 11, 13), 400)
        desc.setLineSpacing(0f, 1.25f)
        desc.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED // no single word left on the second line
        desc.visibility = View.GONE
        // Under the title, not under the app's icon before it.
        v.addView(desc, ui.ll(ui.match, ui.wrap, left = if (r.icon != null) 70 else 0, bottom = 24, top = -6))

        val segFits = r.choices?.let { c -> c.size in 3..4 && c.sumOf { it.length } <= 34 } == true
        // Chosen, as it looks: from the plate's coming over it to its leaving, not from the key.
        var focused = false
        // On the white plate the text must be dark and strong enough to read from the sofa.
        val inkSoft = Color.argb(190, 11, 11, 13)
        fun buildSeg() {
            seg.removeAllViews()
            val c = r.choices ?: return
            val on = sel(r)
            for ((i, n) in c.withIndex()) {
                val t = ui.text(n, 22, if (i == on) Color.WHITE else Color.argb(115, 11, 11, 13), 600)
                t.setPadding(ui.u(20), ui.u(8), ui.u(20), ui.u(8))
                if (i == on) t.background = ui.round(C.INK, 24)
                seg.addView(t)
            }
        }
        fun show() {
            // A value that cannot be read leaves the row blank; the page stays open.
            val why = why(r)
            val s = why.ifEmpty { try { r.value() } catch (_: Throwable) { "" } }
            // What does nothing now stands back and says why, instead of pretending to work.
            val back = if (why.isEmpty()) 1f else if (focused) 0.62f else 0.45f
            title.alpha = back
            value.alpha = back
            if (r.carry.isNotEmpty() && carried == r.carry) {
                seg.visibility = View.GONE
                value.visibility = View.VISIBLE
                value.text = "▲ ▼ taşı  ·  OK bırak"
                return
            }
            if (focused && segFits && why.isEmpty()) {
                value.visibility = View.GONE
                seg.visibility = View.VISIBLE
                buildSeg()
                return
            }
            seg.visibility = View.GONE
            value.visibility = View.VISIBLE
            // Choice rows show their arrows only while selected, like tvOS.
            value.text = if (focused && r.choices != null && s.isNotEmpty() && why.isEmpty()) "‹   $s   ›" else s
        }
        fun style() {
            v.background = null
            title.setTextColor(if (focused) C.INK else C.TEXT)
            title.typeface = ui.font(if (focused) 800 else 700)
            value.setTextColor(if (focused) C.INK else C.TEXT2)
            value.typeface = ui.font(if (focused) 700 else 600)
            chev.setTextColor(if (focused) inkSoft else C.TEXT3)
            marks.forEach { it.chosen(focused) }
            show()
        }
        style()
        looks.add(Look(v, line, desc) { on -> if (on != focused) { focused = on; style() } })
        v.setOnFocusChangeListener { _, f ->
            desc.visibility = if (f && r.desc.isNotEmpty()) View.VISIBLE else View.GONE
            if (f) {
                glideTo(v)
                val d = picture
                when {
                    d != null -> showIcon(0, d, true)
                    r.pageIcon != 0 -> showIcon(r.pageIcon, null, true)
                    else -> showIcon(page.iconRes, null, true)
                }
                light(if (r.tone != 0) r.tone else page.tone)
            } else if (plateOn === v) {
                // Focus left the list rows (a note, a dialog): the plate fades until a row takes it.
                v.post { if (plateOn === v && !v.hasFocus()) plate.animate().alpha(0f).setDuration(D.FAST).start() }
            }
        }
        val choices = r.choices
        /** Nothing to do now: the row says why, and the remote is told it was heard. */
        fun idle(): Boolean {
            val why = why(r)
            // A page opens all the same: what is in it can be looked at.
            if (why.isEmpty() || r.chevron) return false
            Glass.toast(this, why)
            return true
        }
        fun choose(i: Int) {
            if (choices == null || i == sel(r)) return
            r.pick(i)
            afterChange()
            refreshValues()
            // The new value rolls in from below, like the digits of the home screen clock.
            val target = if (seg.visibility == View.VISIBLE) seg else value
            target.translationY = ui.uf(22)
            target.alpha = 0f
            target.animate().translationY(0f).alpha(1f).setDuration(D.MED)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        v.setOnClickListener {
            if (r.carry.isNotEmpty()) {
                if (carried == r.carry) putDown() else pickUp(v, r)
            } else if (idle()) {
                return@setOnClickListener
            } else if (choices != null) {
                if (choices.size == 2) {
                    choose(1 - sel(r).coerceIn(0, 1))
                } else {
                    Dialogs.chooseOne(this, r.title, choices, sel(r)) { choose(it) }
                }
            } else {
                r.action?.invoke()
                afterChange()
                refreshValues()
            }
        }
        if (choices != null) {
            v.setOnKeyListener { _, code, e ->
                if (e.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val d = when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (r.carry.isEmpty() || carried != r.carry) return@setOnKeyListener false
                        carryTo(v, if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                        return@setOnKeyListener true
                    }
                    else -> return@setOnKeyListener false
                }
                if (idle()) return@setOnKeyListener true
                val next = sel(r) + d
                if (next in choices.indices) {
                    choose(next)
                    Sound.play()
                } else {
                    // Already at the end: a small nudge instead of nothing.
                    v.animate().translationX(ui.uf(8 * d)).setDuration(70).withEndAction {
                        v.animate().translationX(0f).setDuration(120).start()
                    }.start()
                }
                true
            }
        }
        refreshers.add { show() }
        rows.add(v)
        return v
    }

    /** Why [r] does nothing now; empty: it works. */
    private fun why(r: Row): String = try { r.off() } catch (_: Throwable) { "" }

    // ---------- Carrying a row ----------

    /** The home row taken up to be carried; null: ▲ and ▼ move the remote as ever. */
    private var carried: String? = null

    private fun carryRow(v: View): String = (v.tag as? Row)?.carry.orEmpty()

    /** OK on a row of the home screen: it comes up off the page, and ▲ ▼ carry it. */
    private fun pickUp(v: View, r: Row) {
        carried = r.carry
        for (o in listOf(v, plate)) o.animate().scaleX(1.02f).scaleY(1.04f).setDuration(if (Fx.lite) 0 else D.FAST).start()
        refreshValues()
        Sound.play()
    }

    /** It is put down where it stands, and the order is kept. */
    private fun putDown() {
        if (carried == null) return
        carried = null
        prefs.rowOrder = rows.map { carryRow(it) }.filter { it.isNotEmpty() }
        for (o in rows + plate) if (o.scaleX != 1f) o.animate().scaleX(1f).scaleY(1f).setDuration(if (Fx.lite) 0 else D.FAST).start()
        refreshValues()
        Sound.play()
    }

    /** One place up or down: the neighbour changes places with [v], which keeps the remote. */
    private fun carryTo(v: View, d: Int) {
        val box = v.parent as? LinearLayout ?: return
        val i = box.indexOfChild(v)
        val other = box.getChildAt(i + d)?.takeIf { carryRow(it).isNotEmpty() }
        if (other == null) {
            v.animate().translationY(ui.uf(8 * d)).setDuration(70).withEndAction { v.animate().translationY(0f).setDuration(120).start() }.start()
            return
        }
        val a = rows.indexOf(v)
        val b = rows.indexOf(other)
        rows[a] = other
        rows[b] = v
        // Each goes to its new place from where it stood.
        val was = mapOf(v to v.y, other to other.y)
        box.removeViewAt(i + d)
        box.addView(other, i)
        box.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                box.viewTreeObserver.removeOnPreDrawListener(this)
                if (!Fx.lite) for ((o, y) in was) {
                    o.translationY = y - o.top
                    o.animate().translationY(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
                }
                return true
            }
        })
        glideTo(v)
        v.post { v.requestRectangleOnScreen(android.graphics.Rect(0, -v.height, v.width, v.height * 2)) }
        Sound.play()
    }

    /** The row the plate sits behind. */
    private var plateOn: View? = null

    /** Where the plate stands in [listBox], and its way to the next row. */
    private val plateAt = android.graphics.RectF()
    private var plateRun: android.animation.ValueAnimator? = null

    /** A row as the plate finds it: its first [line], the [desc] under it, and how it is [write]n on the plate and off it. */
    private class Look(val row: View, val line: View, val desc: View, val write: (Boolean) -> Unit)
    private val looks = ArrayList<Look>()

    /** The top of [v] in the list, wherever it is on its way. */
    private fun topIn(v: View): Float {
        var y = 0f
        var p: View? = v
        while (p != null && p !== listBox) { y += p.y; p = p.parent as? View }
        return y
    }

    /** Dark on the plate, light beside it, on its way too: what it passes over never goes out for a moment. */
    private fun ink() {
        val up = plate.alpha >= 0.5f
        for (l in looks) {
            val y = topIn(l.line)
            // Of two rows changing places only the carried one is on the plate.
            val on = up && y + l.line.height / 2f in plateAt.top..plateAt.bottom && (carried == null || l.row === plateOn)
            l.write(on)
            if (l.desc.visibility != View.VISIBLE) continue
            // The second line comes with the plate's edge, not before it.
            val h = maxOf(1, l.desc.height)
            l.desc.alpha = if (!on) 0f else ((plateAt.bottom - y - l.line.height) / h).coerceIn(0f, 1f)
        }
    }

    private fun stand() {
        plate.translationX = plateAt.left
        plate.translationY = plateAt.top
        plate.right = plate.left + plateAt.width().toInt()
        plate.bottom = plate.top + plateAt.height().toInt()
    }

    /**
     * The white plate glides to [row] and takes its size (it grows when the description opens). The edge that goes
     * ahead is there at once and the other follows: both rows can be read while it is on its way.
     */
    private fun glideTo(row: View) {
        row.post {
            if (!row.isAttachedToWindow) return@post
            // Rows sit inside their section's pane: add up the offsets to the list.
            var x = row.left.toFloat()
            var y = row.top.toFloat()
            var p = row.parent as? View
            while (p != null && p !== list) {
                x += p.left
                y += p.top
                p = p.parent as? View
            }
            x += list.left
            y += list.top
            val to = android.graphics.RectF(x, y, x + row.width, y + row.height)
            val first = plate.alpha < 0.05f || plateOn == null || Fx.lite
            plateOn = row
            plateRun?.cancel()
            plate.animate().cancel()
            if (first) {
                plateAt.set(to)
                stand()
                ink()
            } else {
                val from = android.graphics.RectF(plateAt)
                val down = to.top + to.bottom > from.top + from.bottom
                val ease = android.view.animation.DecelerateInterpolator(2f)
                plateRun = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 220
                    interpolator = null
                    addUpdateListener {
                        val t = it.animatedFraction
                        val late = ease.getInterpolation(t)
                        val soon = ease.getInterpolation(minOf(1f, t * 2.4f))
                        fun at(a: Float, b: Float, k: Float) = a + (b - a) * k
                        plateAt.set(
                            at(from.left, to.left, soon), at(from.top, to.top, if (down) late else soon),
                            at(from.right, to.right, soon), at(from.bottom, to.bottom, if (down) soon else late)
                        )
                        stand()
                        ink()
                    }
                    start()
                }
            }
            if (plate.alpha < 1f) plate.animate().alpha(1f).setDuration(D.FAST).start()
        }
    }

    /** Each page a faint light of its own (Görünüm violet, Ana ekran red...); the first page none. */
    private fun tone(page: Page) {
        light(page.tone)
        val base = baseBackground ?: return
        val c = page.tone
        if (c == 0) {
            rootView.background = base
            return
        }
        val g = GradientDrawable()
        g.gradientType = GradientDrawable.RADIAL_GRADIENT
        g.colors = intArrayOf(Color.argb(52, Color.red(c), Color.green(c), Color.blue(c)), Color.argb(0, Color.red(c), Color.green(c), Color.blue(c)))
        g.gradientRadius = resources.displayMetrics.widthPixels * 0.55f
        g.setGradientCenter(0.18f, 0.5f)
        rootView.background = android.graphics.drawable.LayerDrawable(arrayOf(base, g))
    }

    /** The colour of the big sign's plate: the chosen page's own, before it is opened. Only the plate is drawn again. */
    private var lit = 0
    private var litNow = 0
    private var lighting: android.animation.ValueAnimator? = null

    private fun light(tone: Int) {
        val to = if (tone == 0) Fx.blend(C.CARD, Color.WHITE, 0.2f) else Fx.blend(tone, Color.BLACK, 0.06f)
        if (to == lit) return
        lit = to
        lighting?.cancel()
        fun set(c: Int) {
            litNow = c
            (disc.background as? GradientDrawable)?.colors = intArrayOf(c, Fx.blend(c, Color.BLACK, 0.52f))
        }
        if (Fx.lite || litNow == 0) return set(to)
        val mix = android.animation.ArgbEvaluator()
        val from = litNow
        lighting = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener { set(mix.evaluate(it.animatedFraction, from, to) as Int) }
            start()
        }
    }

    private fun noteView(n: Note): View {
        val t = ui.text(n.text, if (n.code) 21 else 23, if (n.code) C.TEXT else C.TEXT2, 400)
        t.setLineSpacing(0f, 1.25f)
        t.setPadding(ui.u(30), ui.u(22), ui.u(30), ui.u(22))
        if (n.code) {
            t.typeface = Typeface.MONOSPACE
            t.background = ui.round(Color.argb(40, 255, 255, 255), 16)
        }
        // Focusable so the remote can scroll through long help text.
        t.isFocusable = true
        val idle = t.background
        t.setOnFocusChangeListener { _, f ->
            t.background = if (f) ui.round(Color.argb(if (n.code) 60 else 28, 255, 255, 255), 16, 2, C.TEXT3) else idle
            if (f) setDesc("")
        }
        rows.add(t)
        return t
    }

    private fun setDesc(s: String) {
        if (descText.visibility != View.VISIBLE) return
        if (descText.text.toString() == s) return
        descText.animate().cancel()
        descText.alpha = 0f
        descText.text = s
        descText.animate().alpha(1f).setDuration(D.FAST).start()
    }

    // ---------- Pages ----------

    private fun onOff(v: Boolean) = if (v) "Açık" else "Kapalı"


    /** An on/off row: left/right or OK switches it. */
    private fun toggle(title: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit, off: () -> String = { "" }) = Row(
        title, desc,
        value = { onOff(get()) },
        choices = listOf("Kapalı", "Açık"),
        selected = { if (get()) 1 else 0 },
        pick = { set(it == 1) },
        off = off
    )

    /** A row with named values: left/right steps, OK opens the list. */
    private fun <T> choice(title: String, desc: String, values: List<T>, names: List<String>, get: () -> T, set: (T) -> Unit, off: () -> String = { "" }) = Row(
        title, desc,
        value = { names.getOrElse(values.indexOf(get())) { names.first() } },
        choices = names,
        selected = { values.indexOf(get()).coerceAtLeast(0) },
        pick = { set(values[it]) },
        off = off
    )

    private fun sub(title: String, desc: String, page: () -> Page, value: () -> String = { "" }, off: () -> String = { "" }) = page().let { p ->
        Row(title, desc, chevron = true, value = value, action = { push(page()) }, pageIcon = p.iconRes, tone = p.tone, off = off)
    }

    /**
     * What is looked for most comes first, each thing in one place, and beside it how it stands now (kullanıcı,
     * 25 Aralık: "çok karışık herşey orda şuan"). Setting the TV up and mending it come last.
     */
    private fun mainPage() = Page("Ayarlar", R.drawable.ic_gear) {
        listOf(
            Header("İZLERKEN"),
            sub("Oynatma", "Kaynağı kim seçsin, en düşük kalite ne olsun, sonraki bölüm nasıl başlasın.", { playPage() },
                value = { if (prefs.playAutoSource) "En iyi kaynak açılır" else "Kaynağı sen seçersin" }),
            sub("Ses ve altyazı", "Film hangi dilde başlasın; sesin tarzı ve altyazının görünümü.", { soundPage() },
                value = { "Ses: " + LANGUAGES.getValue(prefs.playAudioLang.takeIf { it in LANGUAGES } ?: "") }),
            sub("Fragmanlar", "Kendiliğinden oynasınlar mı, sesli mi olsunlar, hangi kalitede açılsınlar.", { trailersPage() },
                value = {
                    when {
                        prefs.lite || !prefs.heroTrailer && !prefs.cardTrailer -> "Sen açınca oynar"
                        !prefs.heroTrailer -> "Yalnızca Keşfet kartlarında"
                        !prefs.cardTrailer -> "Keşfet kartları dışında"
                        else -> "Kendiliğinden oynar"
                    }
                }),
            Row(
                "Medya kaynakları",
                "Filmleri bulan eklentiler ve depolar: ekle, aç ya da kapat, dene, kaldır.",
                chevron = true,
                value = { sourcesCount },
                pageIcon = R.drawable.ic_cloud,
                tone = CYAN,
                action = {
                    startActivity(Intent(this, MediaAddonsActivity::class.java))
                    overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
                }
            ),

            Header("EKRAN"),
            sub("Ana ekran", "Hangi filmler görünsün, satırlar hangi sırayla dursun, uygulamalar nerede olsun.", { homePage() },
                value = { if (prefs.showPicks) "${Prefs.ROWS.keys.count { it !in prefs.hiddenRows }} satır" else "Filmler kapalı" }),
            sub("Görünüm", "Arka plan, yazı boyutu, saat, hava durumu ve gezinme sesleri.", { lookPage() },
                value = { "Yazı: " + TEXT_SIZES[prefs.textSize.coerceIn(0, 3)] }),
            sub("Bildirimler", "Zilde hangi haberleri görmek istediğin.", { noticesPage() },
                value = { NOTICES.count { !told(it.first) }.let { if (it == 0) "Hepsi açık" else "${NOTICES.size - it} haber açık" } }),
            sub("Ekran koruyucu ve uyku", "Kaç dakika sonra başlasın, ne göstersin; TV ne zaman uykuya geçsin.", { sleepPage() },
                value = {
                    when {
                        Sleep.minutesLeft > 0 -> "Uyku ${Sleep.endsText(prefs.clock24)}"
                        Sleep.afterPlayback -> "Film bitince uyku"
                        prefs.saverMin == 0 -> "Kapalı"
                        else -> "${prefs.saverMin} dakikada başlar"
                    }
                }),

            Header("SANA GÖRE"),
            sub("Zevkin ve platformların", "Sevdiğin türler ve kullandığın platformlar; öneriler bunlara göre gelir.", { tastePage() },
                value = {
                    listOfNotNull("${prefs.genres.size} tür".takeIf { prefs.genres.isNotEmpty() }, "${prefs.platforms.size} platform".takeIf { prefs.platforms.isNotEmpty() })
                        .joinToString("  ·  ").ifEmpty { "Hepsi" }
                }),
            sub("Listelerin ve yedeği", "Listem, izlediklerin ve hatırlatmaların; hepsini bir kodla yedekle.", { listsPage() },
                value = { Backup.state(this) }),

            Header("TV VE LEXIA"),
            sub("Açılış ve kumanda", "TV açılınca ne gelsin; Ana Sayfa tuşu ve renkli tuşlar ne açsın.", { startPage() },
                value = { if (HomeButtonService.isOn(this)) "" else "Ana Sayfa tuşu ayarlanmadı" }),
            sub("Güncelleme ve sürüm", "Yeni sürümü kur; bu TV'nin hangi görüntü ve sesleri oynatabildiğini gör.", { versionPage() },
                value = { updateValue() }),
            pinRow(),
            sub("Sorun giderme", "TV yavaşladıysa, bir film açılmıyorsa ya da LeXia'yı sıfırlamak istersen.", { fixPage() },
                value = { if (prefs.lite) "Hafif mod açık" else lightPages().let { if (it.isEmpty()) "" else "Hafif mod: $it" } })
        )
    }

    /** Where the update stands, beside its row and on the first page alike. */
    private fun updateValue(): String = when {
        Updater.readyForHome && updateState != "Kuruluyor…" -> "${Updater.READY_TEXT}  ·  Şimdi kur"
        // While downloading/installing (or after a failure) show the progress here too.
        Updater.busy && updateState.isEmpty() -> Updater.status.ifEmpty { "İndiriliyor…" }
        updateState.isNotEmpty() && !updateState.startsWith("Yeni sürüm") -> updateState
        Updater.available -> "Yeni sürüm #${Updater.latest}  ·  Kur"
        Updater.latest > 0 -> "Güncel"
        else -> "Sürüm ${Updater.current}"
    }

    /** The Nuvio providers that are switched on, to pick the one asked first. */
    private fun favoriteSourceRow(): Row {
        val scrapers = enabledScrapers
        val ids = listOf("") + scrapers.map { it.id }
        val names = listOf("Yok") + scrapers.map { Names.shown(it.name) }
        return choice(
            "Favori kaynak",
            "Oynat'a basınca önce yalnızca burada arar, bulursa hemen açar; sonraki bölümler de buradan gelir. Burada yoksa ötekilere bakar.",
            ids, names,
            { prefs.favSource.takeIf { it in ids } ?: "" },
            { id ->
                prefs.favSource = id
                prefs.favSourceName = names.getOrElse(ids.indexOf(id)) { "" }.takeIf { id.isNotEmpty() }.orEmpty()
            }
        )
    }

    private val heroKindNames = mapOf("picks" to "Günün filmleri", "cinema" to "Sinemada şimdi", "platform" to "Platformlarda yeni")

    /** "Ana ekrandaki filmler": opens the page where any of the three kinds is turned on. */
    private fun heroKindsRow() = sub(
        BIG, "Üstteki büyük resimde hangi filmler sırayla gelsin; birden fazlasını seçebilirsin.",
        { heroKindsPage() },
        value = {
            val k = prefs.heroKinds
            if (k.size == Prefs.HERO_KINDS.size) "Hepsi" else Prefs.HERO_KINDS.filter { it in k }.joinToString(" + ") { heroKindNames[it] ?: it }
        },
        off = { filmsOff() }
    )

    private fun heroKindsPage() = Page(BIG, R.drawable.ic_film, RED, keys = listOf("heroSource")) {
        fun kind(id: String, desc: String) = toggle(heroKindNames.getValue(id), desc, { id in prefs.heroKinds }, { on ->
            val now = prefs.heroKinds
            // At least one kind stays on: the big area is never empty.
            if (on || now.size > 1) prefs.heroKinds = if (on) now + id else now - id
            else Glass.toast(this, "En az biri açık kalmalı")
        })
        listOf(
            kind("picks", "Her gün yenilenen 20 film ve haftanın dizileri."),
            kind("cinema", "Türkiye'de bugün vizyonda olan filmler."),
            kind("platform", "Netflix, Disney+, Prime Video gibi platformlara yeni gelenler.")
        )
    }

    /** Nuvio's subtitle sizes (percent) for LeXia's four steps. */
    private val subPercents = listOf(95, 120, 145, 175)

    /** Altyazı görünümü's style, size and place, read once (the player's store is slow to ask on every row). */
    private var subNow: Triple<Int, Int, Int>? = null

    // Player settings are written to disk one after another off the main thread; the page shows the choice at once.
    private val playerWrites = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val playerShown = java.util.concurrent.ConcurrentHashMap<String, Any>()

    @Suppress("UNCHECKED_CAST")
    // Read from the player's store once and kept: each move over a row asked it again on the screen's
    // thread (only this page changes these values while it is open).
    private fun <T : Any> shown(key: String, read: () -> T): T =
        (playerShown[key] as? T) ?: read().also { playerShown.putIfAbsent(key, it) }

    private fun saveLater(key: String, value: Any, write: () -> Unit) {
        playerShown[key] = value
        try { playerWrites.execute { try { write() } catch (_: Exception) { } } } catch (_: Exception) { }
    }

    /** The player's sound path follows the sound settings (on the writing thread, after the setting itself). */
    private fun fitSound() = com.nuvio.tv.LeXiaSoundPath.fit(applicationContext, prefs.playSoundCharacter || prefs.playHall, prefs.playSpeakerMode)

    private var subBox: Int? = null
    private var subEdge: Int? = null

    private fun subLook(): Triple<Int, Int, Int> =
        subNow ?: (try { LeXiaNuvio.subtitleLookNow(this) } catch (_: Exception) { Triple(0, 120, 5) }).also { subNow = it }

    private fun subtitleLookPage() = Page(
        "Altyazı görünümü", R.drawable.ic_cc, AMBER, keys = listOf("playSubSize"), preview = "subtitle",
        reset = { subtitlesAsNew() }
    ) {
        listOf(
            choice(
                "Stil",
                "Klasik beyaz ve ince kenarlı; Kutulu koyu bir zeminin üstünde; Kalın iri ve belirgin; Sarı eski sinema altyazısı gibi.",
                listOf(0, 1, 2, 3), SUB_LOOKS,
                { subLook().first }, { saveLater("subLook", it) { LeXiaNuvio.setSubtitleLook(applicationContext, it) }; subNow = subLook().copy(first = it) }
            ),
            choice(
                "Boyut",
                "Yazının büyüklüğü. Soldaki resimde hemen görürsün.",
                listOf(0, 1, 2, 3), listOf("Küçük", "Normal", "Büyük", "Çok büyük"),
                { subLook().second.let { now -> subPercents.indices.minByOrNull { kotlin.math.abs(subPercents[it] - now) } ?: 1 } },
                { prefs.playSubSize = it; saveLater("subSize", it) { LeXiaNuvio.setSubtitleSize(applicationContext, subPercents[it]) }; subNow = subLook().copy(second = subPercents[it]) }
            ),
            choice(
                "Konum",
                "Yazının ekranın altından ne kadar yukarıda duracağı. Yüksek, siyah bantlı filmlerde yazıyı görüntünün içine alır.",
                listOf(0, 1, 2), listOf("Alçak", "Normal", "Yüksek"),
                { subLook().third.let { now -> SUB_OFFSETS.indices.minByOrNull { kotlin.math.abs(SUB_OFFSETS[it] - now) } ?: 1 } },
                { saveLater("subOffset", it) { LeXiaNuvio.setSubtitleOffset(applicationContext, SUB_OFFSETS[it]) }; subNow = subLook().copy(third = SUB_OFFSETS[it]) }
            ),
            choice(
                "Kutu koyuluğu",
                "Kutulu stilde yazının arkasındaki zemin. Koyu, parlak sahnelerde bile okunur; Açık, görüntüyü daha az kapatır.",
                listOf(45, 70, 90), listOf("Açık", "Orta", "Koyu"),
                { subBox ?: LeXiaNuvio.subtitleBox(this).also { subBox = it } },
                { saveLater("subBox", it) { LeXiaNuvio.setSubtitleBox(applicationContext, it) }; subBox = it },
                off = { if (subLook().first == 1) "" else "Yalnızca Kutulu stilde" }
            ),
            choice(
                "Yazı kenarı",
                "Harflerin çevresindeki siyah çizgi. Kalın kenar, açık renkli sahnelerde okumayı kolaylaştırır.",
                listOf(0, 2, 3), listOf("Yok", "İnce", "Kalın"),
                { subEdge ?: LeXiaNuvio.subtitleEdge(this).also { subEdge = it } },
                { saveLater("subEdge", it) { LeXiaNuvio.setSubtitleEdge(applicationContext, it) }; subEdge = it },
                off = { if (subLook().first == 1) "Kutulu stilde yok" else "" }
            ),
            choice(
                "HDR filmlerde altyazı",
                "HDR filmde beyaz yazı göz alacak kadar parlar; yalnızca o filmlerde biraz kısılır.",
                listOf(0, 1, 2, 3), listOf("Kapalı", "Hafif kısık", "Kısık", "Belirgin kısık"),
                { shown("hdrSub") { try { LeXiaNuvio.hdrSubtitleDim(this) } catch (_: Exception) { 2 } } },
                { saveLater("hdrSub", it) { LeXiaNuvio.setHdrSubtitleDim(applicationContext, it) } }
            ),
            Note("Türkçe harfleri bozuk gelen altyazılar oynarken kendiliğinden düzelir. Altyazı sesten önce ya da sonra geliyorsa oynatıcıda Altyazı düğmesinden kaydırabilirsin.")
        )
    }

    private fun subtitlesAsNew() {
        saveLater("hdrSub", 2) { LeXiaNuvio.resetSubtitleLook(applicationContext) }
        subNow = Triple(0, 120, 5)
        subBox = 70
        subEdge = 2
    }

    private fun playPage() = Page(
        "Oynatma", R.drawable.ic_play, RED,
        keys = listOf("favSource", "favSourceName", "playAutoSource", "playMinRes", "sitesOff", "cinemaMode"),
        reset = {
            com.nuvio.tv.LeXiaCinema.enabled = true
            frames(true)
            nextAuto(true)
            nextCard(97)
        }
    ) {
        listOf(
            Header("KAYNAK"),
            toggle(
                "En iyi kaynağı kendiliğinden aç",
                "Oynat'a basınca bu TV'ye en uygun kaynak hemen başlar; başkasını seçmek için oynatıcıdan Geri'ye bas. Kapalıyken her seferinde listeden sen seçersin.",
                { prefs.playAutoSource }, { prefs.playAutoSource = it }
            ),
            choice(
                "En düşük kalite",
                "Bundan düşük kaliteli kaynaklar ve sinemada çekilmiş kopyalar listede görünmez, kendiliğinden de açılmaz.",
                listOf(1080, 720, 0), listOf("1080p", "720p", "Hepsi"),
                { prefs.playMinRes }, { prefs.playMinRes = it }
            ),
            favoriteSourceRow(),
            Row(
                "Önerilmeyen siteler",
                "Kaynak listesinde OK'e basılı tutup “Bu siteyi önerme” dediğin siteler. OK ile geri getirebilirsin.",
                value = { prefs.sitesOff.size.let { if (it == 0) "Yok" else "$it site" } },
                action = { sitesOffList() }
            ),
            Header("FİLM BAŞLARKEN"),
            toggle(
                "Sinema modu",
                "Film, iki yana açılan siyah perdeyle başlar; film boyunca bildirim çıkmaz, güncelleme filmin bitmesini bekler.",
                { prefs.cinemaMode }, { prefs.cinemaMode = it; com.nuvio.tv.LeXiaCinema.enabled = it }
            ),
            toggle(
                "Sinema akıcılığı",
                "Kamera kayarken görüntü takılmaz. Film başlarken ve bitince ekran bir iki saniye kararabilir, bu normaldir.",
                { shown("frameRate") { LeXiaNuvio.frameRateMatching(this) } }, { frames(it) }
            ),
            Header("SONRAKİ BÖLÜM"),
            choice(
                "Sonraki bölüme geçiş",
                "Bölüm biterken sonraki bölümün kartı çıkar: kısa bir geri sayımla kendisi başlasın ya da OK'e basmanı beklesin.",
                listOf(true, false), listOf("Kendiliğinden", "Ben seçince"),
                { shown("nextAuto") { LeXiaNuvio.nextEpisodeAuto(this) } }, { nextAuto(it) }
            ),
            choice(
                "Kart ne zaman çıksın",
                "Jenerik başlarken, bölümün bitmesine iki dakika kala ya da en son saniyelerde.",
                listOf(97, -2, 99), listOf("Jenerikle", "Son 2 dakika", "En sonda"),
                { shown("nextCard") { LeXiaNuvio.nextEpisodeCard(this).let { if (it < 0) -2 else if (it >= 99) 99 else 97 } } },
                { nextCard(it) }
            )
        )
    }

    private fun frames(on: Boolean) = saveLater("frameRate", on) { LeXiaNuvio.setFrameRateMatching(applicationContext, on) }
    private fun nextAuto(on: Boolean) = saveLater("nextAuto", on) { LeXiaNuvio.setNextEpisodeAuto(applicationContext, on) }
    private fun nextCard(at: Int) = saveLater("nextCard", at) { LeXiaNuvio.setNextEpisodeCard(applicationContext, at) }

    // The sound settings, as the player's own "Ses ayarları" has them.
    private fun dialogue(): Int = shown("dialogue") { LeXiaNuvio.dialogueBoost(this).let { if (it >= 6) 6 else if (it >= 3) 3 else 0 } }
    private fun dialogue(db: Int) = saveLater("dialogue", db) { LeXiaNuvio.setDialogueBoost(applicationContext, db); fitSound() }
    private fun night(): String = shown("night") { LeXiaNuvio.nightMode(this) }
    private fun night(mode: String) = saveLater("night", mode) { LeXiaNuvio.setNightMode(applicationContext, mode); fitSound() }
    private fun optical(on: Boolean) = saveLater("optical", on) { LeXiaNuvio.setOpticalPassthrough(applicationContext, on); fitSound() }
    // (Written with the two it follows while it was never chosen: one of them changed takes nothing else along.)
    private fun speaker(on: Boolean) { prefs.playHall = prefs.playHall; prefs.playSpeakerMode = on; saveLater("speaker", on) { fitSound() } }
    private fun character(on: Boolean) { prefs.playHall = prefs.playHall; prefs.playSoundCharacter = on; saveLater("character", on) { fitSound() } }
    private fun hall(on: Boolean) { prefs.playHall = on; saveLater("hall", on) { fitSound() } }

    private fun soundPage() = Page(
        "Ses ve altyazı", R.drawable.ic_cc, AMBER,
        keys = listOf("playAudioLang", "playSubLang", "playSubSmart", "playSubSize", "playSpeakerMode", "playSoundCharacter", "playHall", "playSoundOut"),
        reset = {
            subtitlesAsNew()
            prefs.playSoundOut = ""
            speaker(false)
            character(false)
            hall(false)
            night("off")
            dialogue(0)
            optical(false)
        }
    ) {
        listOf(
            Header("DİL"),
            choice(
                "Ses dili",
                "Film birden çok dildeyse hangisiyle başlasın. Orijinal, dosyadaki ilk sestir; çoğunlukla filmin kendi dili.",
                LANGUAGES.keys.toList(), LANGUAGES.values.toList(),
                { prefs.playAudioLang }, { prefs.playAudioLang = it }
            ),
            choice(
                "Altyazı dili",
                "Film bu dilde altyazı taşıyorsa kendiliğinden açılır.",
                listOf("", "tr", "en", "off"), listOf("TV'nin dili", "Türkçe", "İngilizce", "Kapalı"),
                { prefs.playSubLang }, { prefs.playSubLang = it }
            ),
            toggle(
                "Ses aynı dildeyse altyazı açılmasın",
                "Türkçe dublajlı filmde Türkçe altyazı çıkmaz. Kapalıyken altyazı her filmde açılır.",
                { prefs.playSubSmart }, { prefs.playSubSmart = it },
                off = { if (prefs.playSubLang == "off") "Altyazı kapalı" else "" }
            ),
            sub("Altyazı görünümü", "Altyazının stili, boyutu ve yeri; soldaki resimde hemen görürsün.", { subtitleLookPage() },
                value = { SUB_LOOKS[subLook().first.coerceIn(0, SUB_LOOKS.size - 1)] }),
            Header("SES"),
            Row(
                "Ses tarzı",
                "Aşağıdaki beş ayarı birden kurar. Sinema: salon gibi. Net konuşma: tek kelime kaçmaz. Gece: patlamalar kısılır. Filmde değiştirdiğin o filmde kalır.",
                value = { soundStyles.getOrNull(soundStyle())?.name ?: LeXiaSoundStyle.OWN },
                choices = soundStyles.map { it.name },
                selected = { soundStyle() },
                pick = { at ->
                    val to = soundStyles[at].mix
                    speaker(to.speaker)
                    character(to.character)
                    hall(to.hall)
                    dialogue(to.dialogue)
                    night(to.night)
                }
            ),
            choice(
                "Diyalog netleştirme",
                "Biri konuşunca sesi öne çıkar, müzik ve efektler geri çekilir; konuşma bitince geri gelirler.",
                listOf(0, 3, 6), listOf("Kapalı", "Hafif", "Güçlü"),
                { dialogue() }, { dialogue(it) }
            ),
            toggle(
                "TV hoparlörü modu",
                "Ses dolgunlaşır, konuşmalar netleşir; küçük hoparlörü cızırdatan derin basın yerine duyulan bas gelir. Ses sistemi ya da kulaklık bağlıyken çalışmaz.",
                { prefs.playSpeakerMode }, { speaker(it) }
            ),
            toggle(
                "Filme göre ses",
                "Aksiyon ve bilim kurguda geniş, saran bir ses; dram ve dizide konuşması önde bir ses. Belgesel olduğu gibi kalır.",
                { prefs.playSoundCharacter }, { character(it) }
            ),
            toggle(
                "Salon hissi",
                "Müzik ve efektler sinema salonundaymış gibi yankılanır: aksiyonda büyük, dramda küçük bir salon. Konuşma yankılanmaz. Belgesel olduğu gibi kalır.",
                { prefs.playHall }, { hall(it) }
            ),
            choice(
                "Gece sesi",
                "Patlamalar ve müzik kısılır, fısıltılar yükselir; gece sesi açıp kısmadan izlersin.",
                listOf("off", "light", "medium", "strong"), listOf("Kapalı", "Hafif", "Orta", "Güçlü"),
                { night() }, { night(it) }
            ),
            choice(
                "Ses çıkışı",
                "Kendiliğinden çoğu TV'de doğrudur. Oynatıcıdaki ses ayarları TV hoparlöründe çalışmıyorsa \"TV hoparlörü\", ses sistemin optik kabloyla bağlıysa \"Optik kablo\" seç.",
                listOf("", "speaker", "optical"), listOf("Kendiliğinden", "TV hoparlörü", "Optik kablo"),
                { if (shown("optical") { LeXiaNuvio.opticalPassthrough(this) }) "optical" else prefs.playSoundOut },
                { prefs.playSoundOut = if (it == "speaker") it else ""; optical(it == "optical") }
            )
        )
    }

    private val soundStyles = LeXiaSoundStyle.ALL
    /** "Ses tarzı" now, as in the player; -1 for the viewer's own settings. */
    private fun soundStyle(): Int = LeXiaSoundStyle.of(LeXiaSoundStyle.Mix(prefs.playSpeakerMode, prefs.playSoundCharacter, prefs.playHall, dialogue(), night()))

    private fun lookPage() = Page(
        "Görünüm", R.drawable.ic_brush, VIOLET,
        keys = listOf("bg", "greet", "clock24", "weather", "ambience", "navSound", "soundSet", "morningCard", "bigText", "textSize", "glass"),
        preview = "home"
    ) {
        listOf(
            Header("EKRAN"),
            choice(
                "Yazı boyutu",
                "Uygulamadaki bütün yazılar. Seçince altta yeni boyutta bir örnek çıkar.",
                listOf(0, 1, 2, 3), TEXT_SIZES,
                { prefs.textSize }, {
                    prefs.textSize = it
                    // The message is drawn with the new size: what every page will look like.
                    Glass.toast(this, "Yazılar böyle görünecek: Bu akşam ne izlesek?")
                }
            ),
            choice(
                "Arka plan", "Ana ekranın arkasında seçili filmin resmi ya da düz, koyu bir zemin.",
                listOf("film", "plain"), listOf("Film görselleri", "Sade"),
                { prefs.background }, { prefs.background = it }
            ),
            choice(
                "Cam",
                "Menülerin ve yan panellerin arkasından film resmi ne kadar görünsün.",
                listOf(0, 1, 2), listOf("Koyu", "Orta", "Şeffaf"),
                { prefs.glass }, { prefs.glass = it }
            ),
            Header("SELAMLAMA VE SAAT"),
            toggle("Karşılama", "Sol üstte “Günaydın”, “İyi akşamlar” yazar.", { prefs.greet }, { prefs.greet = it }),
            Row(
                "Adın",
                "Karşılamada adınla seslenir: “Günaydın, Ahmet”.",
                value = { prefs.name.ifEmpty { "Yok" } },
                action = { Dialogs.input(this, "Adın", prefs.name) { prefs.name = it; refreshValues() } },
                off = { if (prefs.greet) "" else "Karşılama kapalı" }
            ),
            toggle(
                "Günaydın kartı",
                "Sabah ilk açılışta birkaç saniyelik özet: hava, bugün çıkan bölümler, vizyona girenler, akşam planın.",
                { prefs.morningCard }, { prefs.morningCard = it }
            ),
            choice(
                "Saat biçimi", "24 saat 21:30, 12 saat 9:30 diye gösterir.",
                listOf(true, false), listOf("24 saat", "12 saat"),
                { prefs.clock24 }, { prefs.clock24 = it }
            ),
            Header("HAVA DURUMU"),
            toggle("Hava durumu", "Saatin yanında hava ve derece.", { prefs.weather }, { prefs.weather = it }),
            Row(
                "Şehir",
                "Kendiliğinden bulduğu şehir yanlışsa kendi şehrini yazıp seç.",
                value = { prefs.city.ifEmpty { "Otomatik" } },
                action = { chooseCity() },
                off = { if (prefs.weather) "" else "Hava durumu kapalı" }
            ),
            toggle(
                "Ekranda yağmur ve kar", "Dışarıda yağıyorsa ana ekranda çok hafif damlalar ya da kar taneleri.",
                { prefs.ambience }, { prefs.ambience = it },
                off = { if (!prefs.weather) "Hava durumu kapalı" else if (prefs.lite) "Hafif modda yok" else "" }
            ),
            Header("GEZİNME SESİ"),
            choice(
                "Sesler",
                "Gezinirken hafif bir “tık”, film sayfası açılırken yumuşak bir geçiş, Listem'e eklerken küçük bir zil.",
                listOf("soft", "classic", "off"), listOf("Yumuşak", "Klasik", "Kapalı"),
                { if (!prefs.navSound) "off" else prefs.soundSet },
                {
                    prefs.navSound = it != "off"
                    if (it != "off") prefs.soundSet = it
                    Sound.play()
                }
            )
        )
    }

    private val allGenres = Prefs.GENRES

    /** Why the rows about the home screen's films do nothing now; empty while they are shown. */
    private fun filmsOff() = if (prefs.showPicks) "" else "Film önerileri kapalı"

    private fun homePage() = Page(
        "Ana ekran", R.drawable.ic_home, RED,
        keys = listOf("picks", "rotate", "rotateSec")
    ) {
        listOf(
            Header("FİLMLER"),
            toggle(
                "Film önerileri", "Üstteki büyük resim ve film satırları. Kapatırsan ana ekranda uygulamaların ve Listem kalır.",
                { prefs.showPicks }, { prefs.showPicks = it }
            ),
            heroKindsRow(),
            choice(
                "Büyük resim ne sıklıkta değişsin", "Kumandaya dokunmazken sıradaki filme geçer. Kapalıyken yalnızca sen değiştirirsin.",
                listOf(0, 10, 15, 30), listOf("Kapalı", "10 sn", "15 sn", "30 sn"),
                { if (prefs.autoRotate) prefs.rotateSec else 0 },
                { prefs.autoRotate = it > 0; if (it > 0) prefs.rotateSec = it },
                off = { filmsOff() }
            ),
            Header("DÜZEN"),
            sub("Satırlar", "Top 10, sinema, Listem ve ötekiler: hangileri görünsün, hangi sırayla dursun.", { rowsPage() },
                value = { val gone = prefs.hiddenRows.size; if (gone == 0) "Hepsi görünür" else "$gone gizli" }, off = { filmsOff() }),
            toggle(
                "Sinema köşesi", "“Şu an sinemalarda” ve “Yakında vizyonda” satırlarını birlikte açar ya da kapatır.",
                { CINEMA_ROWS.any { it !in prefs.hiddenRows } },
                { on -> prefs.hiddenRows = if (on) prefs.hiddenRows - CINEMA_ROWS else prefs.hiddenRows + CINEMA_ROWS },
                off = { filmsOff() }
            ),
            sub("Uygulamalar", "Hangileri ana ekranda dursun; yerleri, sırası, boyutu ve şekli.", { appsPage() },
                value = { prefs.favorites?.size?.let { "$it uygulama" } ?: "" })
        )
    }

    private fun tastePage() = Page("Zevkin ve platformların", R.drawable.ic_heart, PINK) {
        listOf(
            sub("Sevdiğin türler", "Ana ekrandaki filmler ve “Sana göre” satırları bu türlerden gelir.", { genresPage() },
                value = { prefs.genres.size.let { if (it == 0) "Hepsi" else "$it seçili" } }),
            sub("Platformlar", "Ana ekran, zil ve ekran koruyucu seçtiğin platformların yeni yapımlarını gösterir.", { platformsPage() },
                value = { prefs.platforms.size.let { if (it == 0) "Hepsi" else "$it seçili" } }),
            sub("LeXia'nın öğrendikleri", "İzlediklerinden sevdiğini ya da sevmediğini düşündüğü türler. Yanlış anladıysa düzelt.", { learnedPage() },
                value = { Taste.fixes(this).size.let { if (it == 0) "" else "$it düzeltme" } }),
            Row(
                "Beğenmediklerin",
                "“Beğenmedim” ya da “Bana önerme” dediklerin. Birini seçersen yine önerilebilir; yarım bıraktığın film Yarım kalanlar'a döner.",
                value = { prefs.disliked.size.let { if (it == 0) "Yok" else "$it yapım" } },
                action = { dislikedList() }
            ),
            Row(
                "Zevkimi sıfırla",
                "LeXia'nın öğrendikleri baştan başlar. İzleme geçmişin, listen ve beğendiklerin silinmez.",
                action = {
                    Dialogs.confirm(this, "Zevkin sıfırlansın mı?", "Öğrenilen türler, son baktıkların ve düzelttiğin türler unutulur. Listelerin ve geçmişin kalır.") {
                        Taste.reset(this)
                        Glass.toast(this, "Zevkin sıfırlandı; öneriler bundan sonra izlediklerinle yeniden kurulur.", long = true)
                        render(focusedRow(), false)
                    }
                }
            )
        )
    }

    /** What LeXia learned, one place for every suggestion; a wrong guess is corrected here and not made any more. */
    private fun learnedPage() = Page("LeXia'nın öğrendikleri", R.drawable.ic_sparkle, PINK, reset = { Taste.clearFixes(this) }) {
        val items = ArrayList<Item>()
        // The kept one, worked out for the home screen already: reading the whole history here held the page back.
        val taste = Taste.cached(this)
        val fixes = Taste.fixes(this)
        items.add(Note("İzlediğin, bitirdiğin ve yarım bıraktığın filmlerden öğrenir; tek bir film yetmez. Yanlış anladığı türü ◀ ▶ ile düzelt."))
        val fixNames = listOf("LeXia karar versin", "Seviyorum", "Fark etmez", "Sevmiyorum")
        val fixValues = listOf<Int?>(null, Taste.FIX_LOVE, Taste.FIX_NEUTRAL, Taste.FIX_HATE)
        fun learned(g: String) = when (taste.level(g)) {
            Taste.Level.STRONG -> "Seviyorsun"
            Taste.Level.WEAK -> "Biraz seviyorsun"
            Taste.Level.TEMPORARY -> "Son günlerde ilgini çekiyor"
            Taste.Level.DISLIKED -> "Pek sevmiyorsun"
            Taste.Level.UNKNOWN -> "Henüz bilmiyor"
        }
        fun short(g: String) = when (taste.level(g)) {
            Taste.Level.STRONG -> "Seviyorsun"
            Taste.Level.WEAK -> "Biraz"
            Taste.Level.TEMPORARY -> "Son günlerde"
            Taste.Level.DISLIKED -> "Sevmiyorsun"
            Taste.Level.UNKNOWN -> "Bilmiyor"
        }
        // What it was learned from: "Bundan öğrendi: Parasite, Oldboy".
        fun from(key: String): String = taste.because(key).let { l ->
            if (l.isEmpty()) "" else (if ((scoreOf(taste, key)) < 0) " Yarım bıraktıkların: " else " Bunlardan öğrendi: ") + l.joinToString(", ")
        }
        val order = listOf(Taste.Level.STRONG, Taste.Level.WEAK, Taste.Level.TEMPORARY, Taste.Level.DISLIKED, Taste.Level.UNKNOWN)
        for (g in allGenres.sortedBy { g -> if (g in fixes) -1 else order.indexOf(taste.level(g)) }) {
            items.add(
                Row(
                    g,
                    if (g in fixes) "Senin sözün geçerli; LeXia bu türü artık tahmin etmiyor." else "LeXia'nın tahmini: ${learned(g)}." + from(g),
                    value = {
                        val f = Taste.fixes(this)
                        if (g in f) fixNames[fixValues.indexOf(f[g]).coerceAtLeast(1)] else short(g)
                    },
                    choices = fixNames,
                    selected = { fixValues.indexOf(Taste.fixes(this)[g]).coerceAtLeast(0) },
                    pick = { Taste.fix(this, g, fixValues[it]) }
                )
            )
        }
        // Topics, moods and lands, the surest first; those the owner corrected stay to be changed back.
        val words = (fixes.keys.filter(Taste::isWord) + taste.words.map { it.first }).distinct().take(14)
        if (words.isNotEmpty()) items.add(Note("Konu, hava ve ülke: sonuna kadar izlediklerinde sık geçenler. Bir iki bölümle bıraktığın dizi sevdiğin sayılmaz."))
        val scores = taste.words.toMap()
        for (t in words) {
            val name = if (t.startsWith("u:")) "${Lands.name(t).replaceFirstChar { it.titlecase(java.util.Locale("tr", "TR")) }} yapımları"
                else t.substring(2).replaceFirstChar { it.titlecase(java.util.Locale("tr", "TR")) }
            val guess = (scores[t] ?: 0.0).let { if (it >= 0.45) "Seviyorsun" else if (it > 0) "Biraz" else if (it < 0) "Sevmiyorsun" else "Bilmiyor" }
            items.add(
                Row(
                    name,
                    if (t in fixes) "Senin sözün geçerli; LeXia bunu artık tahmin etmiyor." else when (t[0]) { 'k' -> "Konu."; 'm' -> "Hava."; else -> "Ülke." } + from(t),
                    value = { Taste.fixes(this)[t]?.let { f -> fixNames[fixValues.indexOf(f).coerceAtLeast(1)] } ?: guess },
                    choices = fixNames,
                    selected = { fixValues.indexOf(Taste.fixes(this)[t]).coerceAtLeast(0) },
                    pick = { Taste.fix(this, t, fixValues[it]) }
                )
            )
        }
        items
    }

    private fun scoreOf(taste: Taste.Profile, key: String) = if (Taste.isWord(key)) taste.words.toMap()[key] ?: 0.0 else taste.score(key)

    private fun genresPage() = Page("Sevdiğin türler", R.drawable.ic_heart, PINK, keys = listOf("genres")) {
        listOf(Note("Hiçbirini seçmezsen bütün türler gelir. Seçtiğin türlerde o gün yeterli film yoksa ötekilerle tamamlanır.")) + allGenres.map { g ->
            Row(
                genreWord(g),
                value = { if (g in prefs.genres) "✓" else "" },
                action = {
                    val s = prefs.genres.toMutableSet()
                    if (!s.remove(g)) s.add(g)
                    prefs.genres = s
                }
            )
        }
    }

    /** Every trailer choice in one place (they were on four pages). */
    private fun trailersPage() = Page(
        "Fragmanlar", R.drawable.ic_film, ORANGE,
        keys = listOf("trailerInApp", "trailerRes", "heroTrailer", "heroTrailerSound", "cardTrailer", "saverSound")
    ) {
        listOf(
            Header("KENDİLİĞİNDEN OYNAYANLAR"),
            toggle(
                "Ana ekranda fragman",
                "Bir filmde birkaç saniye durunca resminin yerine fragmanı oynar. Film sayfası ve Keşfet'in üstündeki büyük resim de buna uyar.",
                // The cards' own choice is written down first: unset, it would go wherever this one goes.
                { prefs.heroTrailer }, { prefs.cardTrailer = prefs.cardTrailer; prefs.heroTrailer = it },
                off = { if (prefs.lite) "Hafif modda oynamaz" else "" }
            ),
            toggle(
                "Bu fragmanlarda ses",
                "Filmin üstünde kalınca fragmanın sesi yavaşça açılır, ayrılınca kısılır.",
                { prefs.heroTrailerSound }, { prefs.heroTrailerSound = it },
                off = { if (prefs.lite || !prefs.heroTrailer) "Fragman oynamıyor" else "" }
            ),
            toggle(
                "Keşfet kartlarında fragman",
                "Kartın üstünde durunca fragmanı sessiz oynar; afişler önce yana açılır. OK'e basılı tut: tam ekran, sesli. Kapalıyken yalnızca resim görünür.",
                { prefs.cardTrailer }, { prefs.cardTrailer = it },
                off = { if (prefs.lite) "Hafif modda oynamaz" else "" }
            ),
            saverSoundRow("Ekran koruyucudaki fragmanlarda ses"),
            Header("TAM EKRAN FRAGMAN"),
            choice(
                "Fragman kalitesi",
                "YouTube'un oynatıcısındaki fragmanlar en çok 1080p açılır; 2K ve 4K ötekilerde geçerli. TV zorlanırsa kendiliğinden hafifler.",
                listOf(1080, 1440, 2160), listOf("1080p", "2K", "4K"),
                { prefs.trailerRes.coerceIn(1080, 2160).let { if (it in 1081..1440) 1440 else it } }, { prefs.trailerRes = it }
            ),
            toggle(
                "Fragmanlar LeXia'da oynasın",
                "Kapatırsan “Fragman”a basınca YouTube uygulaması açılır.",
                { prefs.trailerInApp }, { prefs.trailerInApp = it }
            )
        )
    }

    /** The screensaver's trailers: the same choice on its own page and with the other trailers. */
    private fun saverSoundRow(title: String) = choice(
        title,
        "Ses tuşuyla: sessiz başlar; Ses+ fragmanın sesini açar, Ses− kapatır, TV'nin sesi değişmez. Açık: hep sesli.",
        listOf(1, 0, 2), listOf("Ses tuşuyla", "Kapalı", "Açık"),
        { prefs.saverSound }, { prefs.saverSound = it },
        off = { if (prefs.saverMin == 0) "Ekran koruyucu kapalı" else if (prefs.lite || prefs.saverStyle == "stills") "Fragman oynamıyor" else "" }
    )

    /** Platforms in today's film list: which ones the home screen, the screensaver and the bell follow. */
    private val FIXED_PLATFORMS = PlatformCatalog.turkeyList

    /** The sites left out with "Bu siteyi önerme": OK on one brings it back; "Hepsini geri getir" on top. */
    private fun sitesOffList() {
        val tr = java.util.Locale.forLanguageTag("tr-TR")
        val off = prefs.sitesOff.sortedBy { it.lowercase(tr) }
        if (off.isEmpty()) {
            Glass.toast(this, "Önerilmeyen site yok")
            return
        }
        val names = off
        Dialogs.choose(this, "Önerilmeyen siteler", listOf("Hepsini geri getir") + names) { i ->
            prefs.sitesOff = if (i == 0) emptySet() else prefs.sitesOff - off.getOrNull(i - 1).orEmpty()
            Glass.toast(this, if (i == 0) "Bütün siteler yeniden önerilecek" else "${names.getOrNull(i - 1).orEmpty()} yeniden önerilecek")
            refreshValues()
        }
    }

    /** "Beğenmediklerin": OK on one lets it be suggested again. Their names may have to be asked for. */
    private fun dislikedList() {
        if (prefs.disliked.isEmpty()) {
            Glass.toast(this, "Beğenmediğin bir yapım yok")
            return
        }
        val app = applicationContext
        Perf.fetch("disliked") {
            val all = Leave.all(app)
            runOnUiThread {
                if (isFinishing || isDestroyed || all.isEmpty()) return@runOnUiThread
                Dialogs.choose(this, "Beğenmediklerin", all.map { it.second }) { i ->
                    val (key, name) = all.getOrNull(i) ?: return@choose
                    Leave.again(prefs, MediaPlaybackStore(this), key)
                    Glass.toast(this, "“$name” yine önerilebilir")
                    refreshValues()
                }
            }
        }
    }

    /** A kind of notice comes to the bell. (Two switches held back the coming films: they are one here.) */
    private fun told(id: String) = id !in prefs.noticeOff && !(id == "soon" && prefs.noticeOnlyMine)

    private fun tell(id: String, on: Boolean) {
        prefs.noticeOff = if (on) prefs.noticeOff - id else prefs.noticeOff + id
        if (id == "soon") prefs.noticeOnlyMine = !on
    }

    private fun noticesPage() = Page("Bildirimler", R.drawable.ic_bell, PINK, keys = listOf("noticeOff", "noticeOnlyMine", "noticeHidden", "noticePlatOff", "noticeShortcutsOff")) {
        val items = ArrayList<Item>()
        var head = ""
        for ((id, title, desc) in NOTICES) {
            val at = when (id) { "plat", "platsoon", "platrem", "now" -> "PLATFORMLAR"; "new", "ep", "season", "eptrailer", "paused" -> "DİZİLERİN"; else -> "FİLMLER" }
            if (at != head) items.add(Header(at))
            head = at
            items.add(toggle(title, desc, { told(id) }, { tell(id, it) }))
        }
        items.add(Header("GİZLEDİKLERİN"))
        items.add(Row("Gizlediklerini geri getir",
            "Zilde “Bunu gizle” dediklerin, temizlediklerin ve kapattığın platformlar yeniden görünür.",
            value = {
                val n = prefs.noticePlatOff.size + prefs.noticeShortcutsOff.size + (if (prefs.noticeHidden.length > 2) 1 else 0)
                if (n == 0) "Gizli yok" else "Geri getir"
            },
            action = {
                prefs.noticeHidden = ""
                prefs.noticePlatOff = emptySet()
                prefs.noticeShortcutsOff = emptySet()
                Glass.toast(this, "Gizlenen bildirimler geri geldi")
            }))
        items
    }

    private fun platformsPage() = Page("Platformlar", R.drawable.ic_tv, CYAN, keys = listOf("platforms")) {
        val items = ArrayList<Item>()
        val names = try {
            // The film list as already read for Keşfet (kept in memory), not the whole file again.
            val (films, from) = ExploreActivity.parsed(applicationContext) ?: (emptyList<Pick>() to emptyMap())
            films.filter { "platforms" in (from[it.key] ?: emptySet()) }.map { it.provider }.filter { it.isNotEmpty() }.distinct()
                // The main platforms in Turkey every day, not only those with something new today.
                .let { (it + FIXED_PLATFORMS).distinct() }
        } catch (e: Exception) {
            FIXED_PLATFORMS
        }
        items.add(Note("Kullandığın platformları seç. Hiçbirini seçmezsen hepsinin yeni yapımları gelir."))
        for ((name, here) in names.map { it to (Apps.forPlatform(this, it) != null) }.sortedWith(compareBy({ !it.second }, { it.first }))) {
            items.add(
                Row(
                    name,
                    if (here) "Uygulaması bu TV'de kurulu." else "",
                    value = { if (name in prefs.platforms) "✓" else "" },
                    action = {
                        val set = prefs.platforms.toMutableSet()
                        if (!set.remove(name)) set.add(name)
                        prefs.platforms = set
                    }
                )
            )
        }
        items.add(Header("GÖZ AT"))
        items.add(Row("Bu ay platformlarda yeni", "Her platforma bu ay gelen film ve diziler.",
            chevron = true, action = { PlatformMonthActivity.open(this) }))
        items
    }

    private fun rowsPage() = Page("Satırlar", R.drawable.ic_list, PINK, keys = listOf("rowOrder", "hiddenRows", "rowsByHand", "homeV2"), reset = { prefs.homeV2() }) {
        val items = ArrayList<Item>()
        items.add(Note("OK ile bir satırı tut, ▲ ▼ ile taşı, yeniden OK ile bırak. ◀ ▶ gizler ya da gösterir. En üstteki satır uygulamaların hemen altında durur."))
        val order = prefs.rowOrder
        // What the owner really opens from each row (last 30 days); the order changes only here, on request.
        val use = Taste.rowUse(this)
        for (id in order) {
            val n = use?.get(id) ?: 0
            items.add(
                Row(
                    rowName(id),
                    listOfNotNull(ROW_NOTES[id], use?.let { if (n > 0) "Son 30 günde buradan $n kez açtın." else "Son 30 günde buradan hiç açmadın." }).joinToString(" "),
                    value = { if (id in prefs.hiddenRows) "Gizli" else "Görünür" },
                    choices = listOf("Gizli", "Görünür"),
                    selected = { if (id in prefs.hiddenRows) 0 else 1 },
                    pick = { prefs.hiddenRows = if (it == 1) prefs.hiddenRows - id else prefs.hiddenRows + id },
                    carry = id
                )
            )
        }
        if (use != null) {
            val byUse = Taste.byUse(order, use, prefs.hiddenRows)
            if (byUse != order) {
                items.add(Header("KULLANIMIN"))
                items.add(Row("Kullanımıma göre sırala", "En çok film açtığın satırlar üste gelir, gizli satırlar altta kalır. Sonra yine elinle değiştirebilirsin.",
                    action = { prefs.rowOrder = byUse; render(1, false) }))
            }
        }
        items
    }

    /** "Sana göre: Komedi" for the genre rows once the home screen has chosen them. */
    private fun rowName(id: String): String {
        val g = when (id) { "g1" -> 0; "g2" -> 1; "g3" -> 2; else -> -1 }
        val genre = if (g >= 0) GenreRows.names.getOrNull(g) else null
        // The special day's row stands empty the rest of the year: which days it is for.
        if (id == "special") return "Özel günler (Yılbaşı, Sevgililer Günü, Cadılar Bayramı)"
        prefs.ownRows[id]?.let { return it.title }
        return if (genre != null) "Sana göre: ${genreWord(genre)}" else Prefs.ROWS[id] ?: id
    }

    private fun appsPage() = Page(
        "Uygulamalar", R.drawable.ic_apps, AMBER,
        keys = listOf("recent", "appSort", "order", "hidden", "fav", "knownTv", "appsSide", "card", "appShape")
    ) {
        val pm = packageManager
        val items = ArrayList<Item>()
        items.add(Header("DÜZEN"))
        items.add(
            choice(
                "Uygulamaların yeri",
                "Solda gizliyken ekranda yalnızca filmler kalır; en soldayken bir kez daha ◀ basınca uygulamalar soldan açılır.",
                listOf(false, true), listOf("Filmin altında", "Solda gizli"),
                { prefs.appsSide }, { prefs.appsSide = it },
                off = { filmsOff() }
            )
        )
        items.add(
            choice(
                "Sıralama",
                "Benim sıram: senin dizdiğin gibi. Son kullanılan: en son açtıkların başta. Saate göre: o saatte en çok açtıkların başta.",
                listOf("manual", "recent", "time"), listOf("Benim sıram", "Son kullanılan", "Saate göre"),
                { prefs.appSort }, { prefs.appSort = it }
            )
        )
        items.add(
            choice(
                "Kart boyutu", "Çok uygulaman varsa küçük kartlarla hepsi tek bakışta görünür.",
                listOf(0, 1, 2), listOf("Küçük", "Orta", "Büyük"),
                { prefs.cardSize }, { prefs.cardSize = it }
            )
        )
        items.add(
            choice(
                "Kart şekli",
                "Yuvarlatılmış ve köşeli kart uygulamanın afişini, yuvarlak ve kare simgesini gösterir.",
                listOf("card", "sharp", "circle", "square"), listOf("Yuvarlatılmış", "Köşeli", "Yuvarlak", "Kare"),
                { prefs.appShape }, { prefs.appShape = it }
            )
        )
        items.add(
            Row(
                "Alfabetik sıraya döndür",
                "Elinle dizdiğin sıra silinir, uygulamalar A'dan Z'ye dizilir.",
                action = {
                    prefs.order = emptyList()
                    Glass.toast(this, "Uygulamalar alfabetik sıraya döndü")
                },
                off = { if (prefs.appSort == "manual") "" else "Sıralama: Benim sıram değil" }
            )
        )
        items.add(Header("ANA EKRANDA DURANLAR"))
        val all = Apps.all(this).sortedWith(Abc.by { it.label })
        Apps.favorites(prefs, all)
        for (a in all) {
            items.add(
                Row(
                    a.label,
                    if (a.tv) "" else "TV için yapılmamış; kumandayla kullanması zor olabilir.",
                    icon = { Apps.icon(this, a) },
                    value = { if (a.key in (prefs.favorites ?: emptySet())) "Görünür" else "Gizli" },
                    choices = listOf("Gizli", "Görünür"),
                    selected = { if (a.key in (prefs.favorites ?: emptySet())) 1 else 0 },
                    pick = { if ((a.key in (prefs.favorites ?: emptySet())) != (it == 1)) prefs.toggleFavorite(a.key) }
                )
            )
        }
        items
    }

    /** What comes when the TV is switched on, and what the remote's own keys open. */
    private fun startPage() = Page(
        "Açılış ve kumanda", R.drawable.ic_tv, GREEN,
        keys = listOf("startApp", "bootOpen", "keyRed", "keyGreen", "keyYellow", "keyBlue")
    ) {
        val items = ArrayList<Item>()
        items.add(Header("ANA SAYFA TUŞU"))
        items.add(Row(
            "Ana Sayfa tuşu LeXia'yı açsın",
            "Google TV bu tuşu kendi ekranına bağlar. Bir kez ayarlayınca tuş hep LeXia'yı açar; adım adım gösterir.",
            value = { if (HomeButtonService.isOn(this)) "Açık" else "Ayarla" },
            action = { if (BuildConfig.SETUP) openAccessibility() else HomeGuide.open(this) }
        ))
        items.add(Row(
            "Varsayılan ana ekran yap",
            "TV kendi ana ekranı olarak LeXia'yı kullansın.",
            value = { if (isDefault()) "Varsayılan" else "Ayarla" },
            action = { makeDefault() }
        ))
        items.add(sub(HELP, "TV izin vermezse bilgisayardan bir kez yapılacak adımlar.", { helpPage() }))
        items.add(Header("TV AÇILINCA"))
        items.add(
            toggle(
                "TV açılınca LeXia açılsın",
                "TV kendi ekranıyla açılıyorsa LeXia birkaç saniye sonra öne gelir. Kapalıyken Ana Sayfa tuşuyla açılır.",
                { prefs.bootOpen }, { prefs.bootOpen = it }
            )
        )
        items.add(
            Row(
                "TV açılınca bir uygulama başlasın",
                "TV açılınca doğrudan bu uygulama gelir; LeXia bir tuş uzakta kalır.",
                value = {
                    val k = prefs.startApp
                    if (k.isEmpty()) "Yok" else Apps.all(this).firstOrNull { it.key == k }?.label ?: "Yok"
                },
                action = { chooseStartApp() }
            )
        )
        items.add(Header("RENKLİ TUŞLAR"))
        val keyActions = listOf("night", "bell", "history", "resume", "explore", "search", "apps", "calendar", "none")
        val keyNames = listOf("Sinema Gecesi", "Bildirimler", "Kütüphanem", "Yarım kalanlar", "Keşfet", "Arama", "Uygulamalar", "Takvim", "Hiçbiri")
        for ((color, name) in listOf("red" to "Kırmızı tuş", "green" to "Yeşil tuş", "yellow" to "Sarı tuş", "blue" to "Mavi tuş")) {
            items.add(choice(name, "Ana ekrandayken bu tuşa basınca açılacak yer.", keyActions, keyNames, { prefs.colorKey(color) }, { prefs.setColorKey(color, it) }))
        }
        items.add(Note("Film oynarken: kırmızı tuş altyazıyı, yeşil tuş sesi, sarı tuş kaynakları açar."))
        items
    }

    private fun sleepPage() = Page(
        "Ekran koruyucu ve uyku", R.drawable.ic_moon, NIGHT,
        keys = listOf("saverMin", "saverStyle", "saverContent", "saverSound", "saverSec", "saverClock", "saverWeather", "saverHold", "nightSleep"),
        preview = "saver"
    ) {
        fun off() = if (prefs.saverMin == 0) "Ekran koruyucu kapalı" else ""
        listOf(
            Header("UYKU"),
            Row(
                "Uyku zamanlayıcısı",
                "Süre dolunca TV uykuya geçer. Bir dakika önce uyarır; o sırada bir tuşa basarsan 30 dakika uzar.",
                value = {
                    when {
                        Sleep.minutesLeft > 0 -> "${Sleep.endsText(prefs.clock24)}  ·  ${Sleep.minutesLeft} dk kaldı"
                        Sleep.afterPlayback -> "Film ya da bölüm bitince"
                        else -> "Kapalı"
                    }
                },
                action = {
                    val opts = listOf(0, -1, 30, 60, 90, 120)
                    val names = listOf("Kapalı", "Bu film ya da bölüm bitince", "30 dakika", "1 saat", "1,5 saat", "2 saat")
                    Dialogs.choose(this, "Uyku zamanlayıcısı", names) { i ->
                        Sleep.afterPlayback = opts[i] == -1
                        if (opts[i] <= 0) Sleep.cancel() else Sleep.start(this, opts[i])
                        refreshValues()
                    }
                }
            ),
            choice(
                "Her gece uyku",
                "Unutsan bile TV her gece bu saatte uykuya geçer. Bir dakika önce uyarır; bir tuşa basarsan 30 dakika uzar.",
                NIGHTS, NIGHTS.map { NightSleep.label(it) },
                { prefs.nightSleep }, { prefs.nightSleep = it }
            ),
            Header("EKRAN KORUYUCU"),
            choice(
                "Başlama süresi", "Kumandaya bu kadar süre dokunmazsan başlar.",
                listOf(1, 2, 5, 10, 0), listOf("1 dk", "2 dk", "5 dk", "10 dk", "Kapalı"),
                { prefs.saverMin }, { prefs.saverMin = it }
            ),
            choice(
                "Fragman ya da resim",
                "Fragman maratonu hep fragman oynatır; Dönüşümlü birkaç fragman, birkaç film resmi, sırayla.",
                listOf("trailers", "mix", "stills"), listOf("Fragman maratonu", "Dönüşümlü", "Resimler"),
                { prefs.saverStyle }, { prefs.saverStyle = it },
                off = { off().ifEmpty { if (prefs.lite) "Hafif modda hep resimler" else "" } }
            ),
            choice(
                "Hangi filmler",
                "Karışık: sinemadakiler, yakında gelecekler, platformlara yeni gelenler ve yıllar önce bugün çıkmış bir film.",
                listOf("mix", "cinema", "platform", "history", "picks"),
                listOf("Karışık", "Sinema köşesi", "Platformlarda yeni", "Sinema tarihinde bugün", "Günün filmleri"),
                { prefs.saverContent }, { prefs.saverContent = it }, off = { off() }
            ),
            saverSoundRow("Fragman sesi"),
            choice(
                "Film değişim hızı", "Her film resmi ekranda ne kadar kalsın.",
                listOf(10, 20, 30, 60), listOf("10 sn", "20 sn", "30 sn", "1 dk"),
                { prefs.saverSec }, { prefs.saverSec = it }, off = { off() }
            ),
            choice(
                "Saat", "Ekran koruyucudaki saatin büyüklüğü.",
                listOf(2, 1, 0), listOf("Büyük", "Normal", "Gizli"),
                { prefs.saverClock }, { prefs.saverClock = it }, off = { off() }
            ),
            toggle(
                "Hava durumu",
                "Ekran koruyucuda saatin yanında hava ve derece.",
                { prefs.saverWeather }, { prefs.saverWeather = it },
                off = { off().ifEmpty { if (prefs.weather) "" else "Görünüm'de kapalı" } }
            ),
            choice(
                "Açık kalma süresi",
                "Kumandaya basılana kadar: hep LeXia'nınki kalır. Süre seçersen, dolunca ekran TV'ye kalır: TV kendi ekran koruyucusunu açar ya da uykuya geçer.",
                listOf(-1, 15, 30, 60, 120, 0),
                listOf("Kumandaya basılana kadar", "15 dk", "30 dk", "1 saat", "2 saat", "TV ayarına bırak"),
                { prefs.saverHoldMin }, { prefs.saverHoldMin = it }, off = { off() }
            ),
            Row(
                "Şimdi önizle",
                "Ekran koruyucuyu beklemeden gör. Sağ tuş filmi geçer, fragman oynarken OK filmi açar, başka bir tuş kapatır.",
                chevron = true,
                action = { previewSaver() }
            )
        )
    }

    /** Back to the home screen, where the screensaver starts at once. */
    private fun previewSaver() {
        Saver.previewRequested = true
        Fx.backdrop = null
        val home = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(home)
        finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    private fun pinRow() = Row(
        "Ayar kilidi",
        "4 haneli bir PIN koyarsan ayarlara girerken ve uygulama silerken sorulur.",
        value = { if (prefs.pin.isEmpty()) "Yok" else "Açık" },
        pageIcon = R.drawable.ic_lock,
        tone = GREEN,
        action = {
            if (prefs.pin.isEmpty()) {
                Dialogs.input(this, "4 haneli PIN belirle", "", numeric = true) { a ->
                    if (a.length != 4) {
                        Glass.toast(this, "PIN 4 haneli olmalı")
                        return@input
                    }
                    Dialogs.input(this, "PIN'i tekrar gir", "", numeric = true) { b ->
                        if (a == b) {
                            prefs.pin = a
                            Glass.toast(this, "PIN kaydedildi")
                        } else {
                            Glass.toast(this, "İki PIN birbirini tutmadı")
                        }
                        refreshValues()
                    }
                }
            } else {
                Dialogs.confirm(this, "PIN kaldırılsın mı?", "Ayarlara PIN sormadan girilir.") {
                    prefs.pin = ""
                    refreshValues()
                }
            }
        }
    )

    private fun testDns() {
        Glass.toast(this, "Deneniyor…")
        Thread {
            val ms = com.nuvio.tv.LeXiaDns.test()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                Glass.toast(this, if (ms == null) "Kaynak siteleri bulunamıyor; internet bağlantını kontrol et" else "Bağlantı çalışıyor", long = true)
            }
        }.start()
    }

    /**
     * The pages that LeXia opens light by itself, by name: it said "Kapalı" here while Keşfet's posters no longer
     * opened (26 Aralık). Empty: none.
     */
    private fun lightPages(): String {
        val names = Smooth.lightPages(this).map { if ("Player" in it) "Oynatıcı" else PAGE_NAMES[it] ?: "Başka bir sayfa" }.distinct()
        return if (names.size > 2) "${names.size} sayfa" else names.joinToString(", ")
    }

    /** "Ayarları sıfırla": what is on disk, and what stands beside it. */
    private fun resetAll() {
        prefs.reset()
        // The player keeps some in a store of its own, and some stand in memory: the subtitles, the sound and
        // the address book went on as they were.
        for (p in listOf<Page>(subtitleLookPage(), playPage(), soundPage(), learnedPage(), rowsPage(), fixPage()))
            try { p.reset?.invoke() } catch (_: Exception) { }
        afterChange()
        Sleep.cancel()
    }

    private fun fixPage(): Page = Page(
        "Sorun giderme", R.drawable.ic_build, AMBER,
        keys = listOf("lite", "warmPictures", "dnsMode", "nuvioPlayer", "nuvioEngine", "trailerNative"),
        reset = { com.nuvio.tv.LeXiaDns.mode = 0; Guard.forgivePages(this); Smooth.forget(this) }
    ) {
        listOf(
            Header("TV YAVAŞSA"),
            // The light mode this TV turned on by itself had a row of its own: one switch, and it says which it is.
            Row(
                "Hafif mod",
                "Işık, bulanıklık, yağmur ve kendiliğinden oynayan fragmanlar kapanır; gezinmek akıcı olur. LeXia ağırlaşınca kendisi de açabilir.",
                value = { if (prefs.lite) "Açık" else lightPages().let { if (it.isEmpty()) "Kapalı" else "Kendiliğinden: $it" } },
                choices = listOf("Kapalı", "Açık"),
                selected = { if (prefs.lite || lightPages().isNotEmpty()) 1 else 0 },
                pick = {
                    prefs.lite = it == 1
                    if (it == 0) {
                        Guard.forgivePages(this)
                        Smooth.forget(this)
                    }
                }
            ),
            toggle(
                "Gece önceden hazırlık",
                "Ekran koruyucu açıkken günün afişleri iner, sabah ekranlar anında dolar. Günde yaklaşık 5–10 MB internet kullanır.",
                { prefs.warmPictures }, { prefs.warmPictures = it }
            ),
            sub("Açılış süreleri", "Filmler ve sayfalar bu TV'de kaç saniyede açılıyor.", { timingsPage() }),
            Header("FİLM YA DA FRAGMAN AÇILMIYORSA"),
            Row(
                "Engelli adreslere eriş",
                "İnternet sağlayıcın bazı kaynak sitelerini engelliyorsa Cloudflare'i ya da Google'ı seç; siteler onlar üzerinden bulunur.",
                value = { DNS_NAMES[prefs.dnsMode.coerceIn(0, 2)] },
                choices = DNS_NAMES,
                selected = { prefs.dnsMode.coerceIn(0, 2) },
                pick = { prefs.dnsMode = it; com.nuvio.tv.LeXiaDns.mode = it }
            ),
            Row(
                "Bağlantıyı dene",
                "Seçtiğin ayarla kaynak siteleri bulunuyor mu, hemen bakar.",
                action = { testDns() }
            ),
            toggle(
                "Yeni oynatıcı",
                "Filmler yeni oynatıcıda açılır. Yalnızca hiçbir film açılmıyorsa kapatıp eskisiyle dene.",
                { prefs.nuvioPlayer }, { prefs.nuvioPlayer = it }
            ),
            toggle(
                "Eski oynatıcıda gelişmiş ses",
                "Eski oynatıcı, TV'nin çalamadığı sesleri de çalar. Eski oynatıcıda sorun olursa kapat.",
                { prefs.nuvioEngine }, { prefs.nuvioEngine = it },
                off = { if (prefs.nuvioPlayer) "Yeni oynatıcı açık" else "" }
            ),
            toggle(
                "YouTube yazıları olmadan fragman",
                "Fragmanlar YouTube'un yazıları ve önerileri olmadan oynar. Fragmanlar açılmıyorsa kapatıp dene.",
                { prefs.trailerNative }, { prefs.trailerNative = it },
                off = { if (prefs.trailerInApp) "" else "Fragmanlar YouTube'da açılıyor" }
            ),
            Header("TEMİZLİK VE SIFIRLAMA"),
            Row(
                "Geçici dosyaları temizle",
                "İndirilmiş afişler ve geçici dosyalar silinir, gerekince yeniden iner. Ayarların ve listelerin kalır.",
                action = { clearCache() }
            ),
            Row(
                "Ayarları sıfırla",
                "Bütün ayarların, Listem ve PIN ilk hâline döner. Geri alınamaz.",
                action = {
                    Dialogs.confirm(this, "Her şey sıfırlansın mı?", "Ayarların, Listem ve PIN silinir. Bu işlem geri alınamaz.") {
                        resetAll()
                        Cache.clearRequested = true
                        Glass.toast(this, "Ayarlar sıfırlandı")
                        render(0, true)
                    }
                }
            ),
            Row(
                "LeXia'yı kaldır",
                "TV ana ekransız kalmasın diye önce TV'nin kendi ana ekranı seçilir, sonra LeXia kaldırılır.",
                value = { if (isDefault()) "1. adım: ana ekran" else "Kaldır" },
                action = { uninstallSteps() }
            ),
            Header("KAYIT"),
            Row(
                "Son hata",
                "LeXia kendi kendine kapandıysa nedeni burada durur. OK ile göster, fotoğrafını gönder.",
                value = {
                    val f = App.crashFile(this)
                    if (f.exists()) f.useLines { it.firstOrNull() }?.substringBefore("  ·") ?: "Var"
                    else if (java.io.File(filesDir, "last_background_fault.txt").exists()) "Arka planda, kapanmadı"
                    else if (WithheldRecord.exists(this)) "Kaynak açılmadı" else "Yok"
                },
                action = { showCrash() }
            )
        ) + (if (prefs.setupDone) emptyList() else listOf(
            Row(
                "Kurulum sihirbazı",
                "İlk açılıştaki adım adım kurulumu başlatır.",
                chevron = true,
                action = {
                    prefs.setupStarted = false
                    startActivity(Intent(this, SetupActivity::class.java))
                }
            )
        ))
    }

    /** Hundreds of small files: away from the screen, which stood still meanwhile. */
    private fun clearCache() {
        Glass.toast(this, "Temizleniyor…")
        val dir = cacheDir
        Thread {
            var freed = 0L
            dir.walkBottomUp().forEach {
                if (it != dir) {
                    if (it.isFile) freed += it.length()
                    it.delete()
                }
            }
            runOnUiThread {
                Cache.clearRequested = true
                if (!isFinishing && !isDestroyed) Glass.toast(this, if (freed < 1024 * 1024) "Temizlendi" else "Temizlendi: ${freed / (1024 * 1024)} MB yer açıldı")
            }
        }.start()
    }

    private fun timingsPage() = Page("Açılış süreleri", R.drawable.ic_clock, AMBER) {
        listOf(Note("Bu TV'de ölçülen son 10 açılış. Bir şey yavaş geliyorsa bu sayfanın fotoğrafını göndermen yeter.")) +
            Row("TV hazırlığı", "“Tamam”: TV, LeXia'yı hızlı çalışacak biçimde hazırladı. “Bekliyor”: bunu boş kaldığında yapacak; o zamana kadar sayfalar daha ağır açılır.",
                value = { SpeedHints.state().ifEmpty { "Soruluyor" } }) +
            Timings.names.map { (kind, name) -> Row(name, value = { Timings.line(this, kind).ifEmpty { "Henüz ölçülmedi" } }) } +
            Row("Ölçümleri sıfırla", "Süreler baştan ölçülür; ayarların değişmez.", action = {
                Timings.clear(this)
                Glass.toast(this, "Ölçümler sıfırlandı")
                render(focusedRow(), false)
            })
    }

    private fun listsPage() = Page("Listelerin ve yedeği", R.drawable.ic_library, CYAN) {
        fun many(n: Int) = if (n == 0) "Boş" else "$n yapım"
        listOf(
            Header("LİSTELERİN"),
            Row("Listem", "Sonra izlemek için eklediklerin.", chevron = true, value = { many(prefs.watchlist.size) }, action = { WatchHistoryActivity.open(this, "list") }),
            Row("İzlediklerin", "Bitirdiğin film ve bölümler.", chevron = true, value = { many(prefs.watched.size) }, action = { WatchHistoryActivity.open(this, "done") }),
            Row("Son baktıkların", "Sayfasını en son açtığın film ve diziler.", chevron = true, value = { many(prefs.recent.size) }, action = { WatchHistoryActivity.open(this, "recent") }),
            Row("Hatırlatmalar", "“Hatırlat” dediğin film ve diziler.", chevron = true, value = { many(prefs.allReminders.size) }, action = { WatchHistoryActivity.open(this, "remind") }),
            Header("YEDEK"),
            Row(
                "Listelerini yedekle",
                "Listelerin, kaldığın yerler ve kaynakların sana verilen bir kodla saklanır; yeni TV'de kodu girince geri gelir. İsim ya da hesap istemez.",
                value = { Backup.code(this) ?: "Kapalı" },
                action = { backupNow() }
            ),
            Row(
                "Yedekten geri yükle",
                "Elindeki kodu gir; istersen hepsini, istersen yalnızca kaynakları getir.",
                action = { backupRestore() }
            ),
            Row(
                "Yedeği sil",
                "İnternetteki yedek silinir. Bu TV'deki listelerin yerinde kalır.",
                action = { backupDelete() },
                off = { if (Backup.code(this) == null) "Yedek yok" else "" }
            )
        )
    }

    /** Turns backups on (first press) or shows the code big, with when it was last saved. */
    private fun backupNow() {
        val code = Backup.code(this)
        if (code == null) {
            Glass.toast(this, "Yedek hazırlanıyor…")
            Backup.start(this) { ok ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    render(focusedRow(), false)
                    if (ok) showBackupCode() else Glass.toast(this, "Yedeklenemedi; internet bağlantısını kontrol edip yeniden dene", long = true)
                }
            }
            return
        }
        showBackupCode()
    }

    private fun showBackupCode() {
        val code = Backup.code(this) ?: return
        val at = Backup.lastAt(this)
        val last = if (at == 0L) "Henüz gönderilmedi" else "Son yedek: " + java.text.SimpleDateFormat("d MMMM HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date(at)) +
            if (Backup.whole(this)) "" else " (izlediklerin hariç)"
        Dialogs.list(
            this, code, listOf("Tamam" to "", "Şimdi yedekle" to last),
            subtitle = "Bu kodu bir yere yaz; başka bir TV'de “Yedekten geri yükle”ye girince listelerin, takip ettiklerin, kaldığın yerler, izlediklerin ve kaynak depoların geri gelir. LeXia 3 ay hiç açılmazsa yedek silinir.",
            icon = R.drawable.ic_list
        ) { i ->
            if (i == 1) Thread {
                val ok = Backup.upload(this)
                runOnUiThread { Glass.toast(this, if (!ok) "Yedeklenemedi; internet bağlantısını kontrol et" else if (Backup.whole(this)) "Yedeklendi" else "Yedeklendi, ama izlediklerin sığmadı") }
            }.start()
        }
    }

    private fun backupRestore() {
        Dialogs.input(this, "Yedek kodu (LX-XXXX-XXXX-XXXX)", "") { raw ->
            val code = Backup.normalize(raw)
            if (code == null) {
                Glass.toast(this, "Kod LX ile başlar; ardından 12 harf/rakam gelir (eski kodlarda 8)", long = true)
                return@input
            }
            Dialogs.list(
                this, "Neler gelsin?", listOf(
                    "Yalnızca kaynaklar" to "Eklentiler, kaynak depoları ve favori kaynak. Listem, izlenenler ve ayarlar gelmez; başka birinin TV'si için.",
                    "Hepsi" to "Listem, kendi listelerin, takip ettiklerin, izlediklerin, kaldığın yerler, beğendiklerin, LeXia'nın öğrendikleri ve kaynaklar; bu TV o yedeği kullanmaya devam eder."
                ), subtitle = code, icon = R.drawable.ic_cloud
            ) { which ->
                Glass.toast(this, "Yedek aranıyor…")
                Thread {
                    val came = if (which == 0) Backup.restoreSources(this, code) else Backup.restoreNow(this, code)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        Glass.toast(this, when (came) {
                            Backup.Came.YES -> if (which == 0) "Kaynaklar geldi" else "Listelerin geri geldi"
                            Backup.Came.NONE -> "Bu kodla yedek bulunamadı (kod yanlış ya da 3 ay kullanılmadığı için silinmiş)"
                            Backup.Came.OFFLINE -> "Yedeğe ulaşılamadı; internet bağlantısını kontrol edip yeniden dene"
                            Backup.Came.BROKEN -> "Yedek bulundu ama okunamadı; biraz sonra yeniden dene"
                        }, long = true)
                        render(focusedRow(), false)
                    }
                }.start()
            }
        }
    }

    private fun backupDelete() {
        if (Backup.code(this) == null) return
        Dialogs.confirm(this, "Yedek silinsin mi?", "İnternetteki yedek silinir; bu TV'deki listelerin yerinde kalır.") {
            Thread {
                val ok = Backup.delete(this)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Glass.toast(this, if (ok) "Yedek silindi" else "Silinemedi; internet bağlantısını kontrol et")
                    render(focusedRow(), false)
                }
            }.start()
        }
    }

    /**
     * Uninstalling the default home app can leave a box on a black screen. First the box's own home
     * screen is chosen in its settings; back here, the second press removes LeXia.
     */
    private fun uninstallSteps() {
        if (isDefault()) {
            Dialogs.confirm(
                this, "Önce ana ekranı değiştir",
                "Açılan ekranda TV'nin kendi ana ekranını seç. Sonra geri gelip “LeXia'yı kaldır”a yeniden bas."
            ) {
                // Keep the Home button service from bringing LeXia back while the stock one is chosen.
                HomeButtonService.pause()
                for (action in listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)) {
                    try {
                        startActivity(Intent(action))
                        return@confirm
                    } catch (e: Exception) {
                    }
                }
                Glass.toast(this, "Ayarlar açılamadı")
            }
            return
        }
        Dialogs.confirm(this, "LeXia kaldırılsın mı?", "Ayarların ve Listem silinir. Ana Sayfa tuşu hizmeti de birlikte kalkar.") {
            Dialogs.pin(this, {
                HomeButtonService.pause()
                try {
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    Glass.toast(this, "Kaldırma ekranı açılamadı")
                }
            })
        }
    }

    /**
     * What this TV shows and plays, as the source page's badges (17 Aralık): the picture on one
     * line, the sound on the next; what it cannot is dim with the orange "!".
     */
    private fun tvBadges(tv: TvAbility.Ability): List<List<QualityBadges.Badge>> {
        fun b(icon: Int, word: String, small: String, tint: QualityBadges.Tint, has: Boolean) =
            QualityBadges.Badge(icon, word, small, tint, dim = !has)
        val picture = listOf(
            when {
                tv.height >= 2000 -> b(R.drawable.ic_q_screen, "4K", "UHD", QualityBadges.Tint.GOLD, true)
                tv.height >= 1000 -> b(R.drawable.ic_q_screen, "1080p", "FULL HD", QualityBadges.Tint.VIOLET, true)
                else -> b(R.drawable.ic_q_screen, "720p", "HD", QualityBadges.Tint.PLAIN, true)
            },
            b(R.drawable.ic_q_sun, if (tv.hdr10Plus) "HDR10+" else "HDR10", "", QualityBadges.Tint.SUN, tv.hdr10 || tv.hdr10Plus),
            b(R.drawable.ic_q_sun, "HLG", "", QualityBadges.Tint.SUN, tv.hlg),
            b(R.drawable.ic_q_dv, "DOLBY", "VISION", QualityBadges.Tint.SUN, tv.dolbyVision),
            b(R.drawable.ic_q_chip, "HEVC", "H.265", QualityBadges.Tint.GREEN, tv.hevc),
            b(R.drawable.ic_q_chip, "AV1", "", QualityBadges.Tint.GREEN, tv.av1)
        )
        // Sound only when Android told it (an old TV says nothing: no line rather than a guess).
        val sound = if (tv.sound === TvAbility.Sound.UNKNOWN) emptyList() else listOf(
            "ac3" to ("DD" to ""), "eac3" to ("DD+" to ""), "dts" to ("DTS" to ""),
            "truehd" to ("TRUEHD" to "DOLBY"), "atmos" to ("ATMOS" to "DOLBY")
        ).map { (kind, name) -> b(if (name.second == "DOLBY") R.drawable.ic_q_dv else R.drawable.ic_q_wave, name.first, name.second, QualityBadges.Tint.ORANGE, tv.sound.plays(kind)) }
        return listOf(picture, sound)
    }

    private fun versionPage(): Page = Page("Güncelleme ve sürüm", R.drawable.ic_update, GREEN, keys = listOf("autoUpdate")) {
        listOf(
            Header("GÜNCELLEME"),
            Row(
                "Güncellemeleri denetle",
                "Yeni sürüm var mı bakar; varsa indirip buradan kurar.",
                value = { updateValue() },
                action = { update() }
            ),
            toggle(
                "Otomatik güncelleme",
                "Yeni sürüm kendiliğinden iner; sana yalnızca “Yükle”ye basmak kalır.",
                { prefs.autoUpdate }, { prefs.autoUpdate = it }
            ),
            Header("BU TV"),
            TvAbility.of(this).let { tv ->
                Row(
                    "Neleri oynatabilir",
                    "Soluk olanları bu TV gösteremez ya da çalamaz; kaynak listesi onları sona alır.",
                    badges = tvBadges(tv)
                )
            },
            Row(
                "Yüklü sürüm",
                if (prefs.tester) "Bu TV test cihazı: yeni sürümler herkesten önce gelir. Kapatmak için OK'e 7 kez bas."
                else "Bu TV'de kurulu olan sürüm.",
                value = { "#${BuildConfig.BUILD_NO}" + if (prefs.tester) "  ·  Test cihazı" else "" },
                action = { versionTap() }
            ),
            Row("Film listesi", "Ana ekrandaki filmlerin son yenilendiği gün. Her sabah kendiliğinden yenilenir.", value = { dayText(prefs.pickDate) }),
            Note("© 2026 LeXia Launcher. Tüm hakları saklıdır; uygulama ve tasarımı izinsiz kopyalanamaz, değiştirilip dağıtılamaz.\n" +
                "Film bilgileri ve görseller TMDB'den, puanlar IMDb'den alınır; eksik bölüm resimleri TVmaze'den (CC BY-SA). Yazı tipi: Manrope (SIL Open Font License).")
        )
    }

    private fun chooseCity() = CityPicker.choose(this, prefs) { refreshValues() }

    private var taps = 0
    private var lastTap = 0L

    /** Seven presses in a row on "Yüklü sürüm" make this TV a test TV (or a normal one again). */
    private fun versionTap() {
        val now = System.currentTimeMillis()
        taps = if (now - lastTap < 1500) taps + 1 else 1
        lastTap = now
        if (taps in 4..6) {
            Glass.toast(this, "${7 - taps} kez daha")
        }
        if (taps < 7) return
        taps = 0
        prefs.tester = !prefs.tester
        Glass.toast(this, if (prefs.tester) "Bu TV artık test cihazı: yeni sürümler önce buraya gelir"
            else "Test cihazı kapatıldı: güncellemeler herkesle birlikte gelir", long = true)
        // Redraw this page so the row shows the new state.
        stack[stack.size - 1] = versionPage()
        render(focusedRow(), false)
    }

    /** "2026-11-08" as "8 Kasım 2026". */
    private fun dayText(d: String): String = try {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(d)!!
        java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale("tr", "TR")).format(day)
    } catch (e: Exception) {
        "—"
    }

    private fun showCrash() {
        val f = App.crashFile(this)
        // A background job's fault (LeXia stayed open) comes after the last close, when there is one.
        val quiet = java.io.File(filesDir, "last_background_fault.txt")
        val withheld = WithheldRecord.read(this)
        if (!f.exists() && !quiet.exists() && withheld == null) {
            Glass.toast(this, "Kayıtlı hata yok")
            return
        }
        val text = listOfNotNull(
            if (f.exists()) try { f.readText() } catch (e: Exception) { "" } else null,
            if (quiet.exists()) try { "ARKA PLANDA (LeXia kapanmadı)\n" + quiet.readText() } catch (e: Exception) { null } else null,
            withheld?.let { "KAYNAK AÇILMADI (LeXia kapanmadı)\n$it" }
        ).joinToString("\n\n")
        Dialogs.message(this, "Son hata", text, primary = "Kapat", secondary = "Sil", onSecondary = {
            f.delete()
            quiet.delete()
            WithheldRecord.delete(this)
            refreshValues()
        })
    }

    private fun chooseStartApp() {
        val apps = Apps.all(this)
        Dialogs.choose(this, "TV açılınca başlat", listOf("Yok") + apps.map { it.label }) { i ->
            prefs.startApp = if (i == 0) "" else apps[i - 1].key
            refreshValues()
        }
    }

    private fun helpPage() = Page(HELP, R.drawable.ic_tv, GREEN) {
        val ip = localIp() ?: "<TV-IP>"
        listOf(
            Row(
                "Varsayılan yapmayı dene",
                "Cihaz izin veriyorsa LeXia hemen varsayılan ana ekran olur.",
                value = { if (isDefault()) "Varsayılan" else "Dene" },
                action = { makeDefault() }
            ),
            Header("GOOGLE TV VE ANDROID TV"),
            Note(
                "Google TV ve bazı Android TV modelleri ana ekranın ayarlardan değiştirilmesine izin vermez. " +
                    "Bu durumda aynı ağdaki bir bilgisayardan aşağıdaki adımları bir kez uygula."
            ),
            Note(
                "1. Ayarlar › Sistem › Hakkında › Android TV OS derlemesi satırına 7 kez bas.\n" +
                    "2. Geliştirici seçeneklerinde USB hata ayıklamayı aç (varsa Kablosuz hata ayıklamayı da)."
            ),
            Row(
                "Geliştirici seçeneklerini aç",
                "Hata ayıklama ayarlarının bulunduğu menü.",
                chevron = true,
                action = { system(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
            ),
            Note("3. Bilgisayarda şu komutları çalıştır:"),
            Note(
                "adb connect $ip:5555\n" +
                    "adb shell cmd package set-home-activity tv.lexia.launcher/.MainActivity",
                true
            ),
            Note(
                "Kablosuz hata ayıklama kullanıyorsan, TV ekranında yazan IP ve bağlantı noktasını kullan.\n\n" +
                    "Ana Sayfa tuşu hâlâ Google TV ekranını açıyorsa onu kapat:"
            ),
            Note(
                "adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx\n" +
                    "adb shell pm disable-user --user 0 com.google.android.tvlauncher",
                true
            ),
            Note(
                "Geri almak için aynı komutlarda “disable-user --user 0” yerine “enable” yaz. " +
                    "Eski ana ekran kapatılınca Google TV'nin kendi öneri ekranı da kapanır."
            )
        )
    }

    // ---------- Default launcher ----------

    private fun isDefault(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == packageName
    }

    private fun makeDefault() {
        if (isDefault()) {
            Glass.toast(this, "Zaten varsayılan ana ekran")
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val rm = getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 7)
                    return
                }
            } catch (e: Exception) {
            }
        }
        HomeButtonService.pause()
        for (action in listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (e: Exception) {
            }
        }
        Glass.toast(this, "Bu cihaz izin vermiyor. Kurulum adımlarını izle.", long = true)
        if (stack.isNotEmpty() && stack.last().title != HELP) push(helpPage())
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        refreshValues()
        if (requestCode == 7 && !isDefault()) {
            Glass.toast(this, "Ayarlanamadı. Kurulum adımlarını izle.", long = true)
            if (stack.isNotEmpty() && stack.last().title != HELP) push(helpPage())
        }
    }

    /** The row's chosen value; 0 when it cannot be read (the player's settings store failing). */
    private fun sel(r: Row): Int = try { r.selected() } catch (_: Throwable) { 0 }

    override fun onDestroy() {
        playerWrites.shutdown() // what is queued is still written
        preview.stop()
        super.onDestroy()
    }

    /** "Medya kaynakları"'s count and the providers for "Favori kaynak", read away from the screen. */
    @Volatile private var sourcesCount = ""
    @Volatile private var enabledScrapers: List<NuvioScraperInfo> = emptyList()

    /**
     * The add-on lists live in a settings file and the provider store: reading them on the screen's
     * thread held every move over "Medya kaynakları" (its count is asked each time the row is lit).
     */
    private fun readSources() {
        val app = applicationContext
        Thread {
            try {
                val repos = NuvioJsRepository(app).installedRepositories()
                val count = MediaAddonRepository(app).installedAddons().size + repos.size
                enabledScrapers = repos.flatMap { repo -> repo.scrapers.filter { it.enabled } }
                    .distinctBy { it.id }
                    .sortedWith(Abc.by { it.name })
                sourcesCount = if (count == 0) "Henüz yok" else "$count kurulu"
            } catch (_: Exception) {
            }
            runOnUiThread { if (!isFinishing && !isDestroyed && stack.isNotEmpty()) refreshValues() }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        readSources()
        if (stack.isNotEmpty()) refreshValues()
        if (Updater.waitingForPermission && Updater.canInstall(this)) update()
    }

    override fun onPause() {
        super.onPause()
        // It changed on, and fetched its next pictures, under the app in front; [refreshValues] draws it again (29 Aralık).
        preview.stop()
    }

    private fun setUpdate(s: String) {
        updateState = s
        refreshValues()
    }

    private fun update() {
        if (Updater.busy) {
            // A self-started update waits for the home screen: OK here installs it now. While it
            // downloads, its progress is shown instead of nothing happening (20 Aralık denetimi).
            if (Updater.installWaiting()) setUpdate("Kuruluyor…")
            else setUpdate(Updater.status.ifEmpty { "İndiriliyor…" })
            return
        }
        if (Updater.available) {
            Updater.install(this) { setUpdate(it) }
            return
        }
        setUpdate("Denetleniyor…")
        Updater.check(this) { newer ->
            when (newer) {
                null -> setUpdate("Bağlantı yok")
                true -> setUpdate("Yeni sürüm #${Updater.latest}  ·  Kur")
                false -> setUpdate("Güncel")
            }
        }
    }

    private fun openAccessibility() = SystemSettings.openAccessibility(this)

    private fun system(action: String) {
        HomeButtonService.pause()
        try {
            startActivity(Intent(action))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e2: Exception) {
                Glass.toast(this, "Bu ayar cihazda yok")
            }
        }
    }

    private fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }

    companion object {
        private val SUB_LOOKS = listOf("Klasik", "Kutulu", "Kalın", "Sarı")
        private val SUB_OFFSETS = listOf(0, 5, 12)
        private const val BIG = "Büyük resimdeki filmler"
        private const val HELP = "Bilgisayardan kurulum"
        private val LANGUAGES = linkedMapOf("" to "TV'nin dili", "tr" to "Türkçe", "en" to "İngilizce", "orig" to "Orijinal")
        private val TEXT_SIZES = listOf("Küçük", "Normal", "Büyük", "Çok büyük")
        /** The pages as the owner knows them, for "Kendiliğinden: Keşfet". */
        private val PAGE_NAMES = mapOf(
            "MainActivity" to "Ana ekran", "ExploreActivity" to "Keşfet", "DetailActivity" to "Film sayfası",
            "WatchHistoryActivity" to "Kütüphanem", "PlatformMonthActivity" to "Platformlarda yeni", "SearchActivity" to "Arama",
            "CalendarActivity" to "Takvim", "WeekendActivity" to "Hafta sonu", "CinemaNightActivity" to "Sinema Gecesi",
            "PosterWallActivity" to "Afiş duvarı", "SceneActivity" to "Sahneler", "PersonActivity" to "Kişi sayfası",
            "MediaSourcePickerActivity" to "Kaynaklar", "TrailerActivity" to "Fragman", "SaverActivity" to "Ekran koruyucu",
            "AppsActivity" to "Uygulamalar", "SettingsActivity" to "Ayarlar"
        )
        private val DNS_NAMES = listOf("Kapalı", "Cloudflare", "Google")
        private val NIGHTS = listOf(-1, 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 0, 30, 60, 90, 120)
        private val CINEMA_ROWS = setOf("cinema", "soon")

        /** What a row of the home screen is, where its name does not say it. */
        private val ROW_NOTES = mapOf(
            "special" to "O günlerin filmleri; yılın öteki günlerinde boş durur ve görünmez.",
            "foryou" to "İzlediklerine göre LeXia'nın seçtikleri.",
            "own1" to "Keşfet'te kaydettiğin süzgeçle dolar.",
            "own2" to "Keşfet'te kaydettiğin süzgeçle dolar.",
            "own3" to "Keşfet'te kaydettiğin süzgeçle dolar.",
            "bday" to "Yıllar önce bugün gösterime girmiş bilinen filmler; o gün en az üç film yoksa görünmez.",
            "g1" to "Türü, Sevdiğin türler'den ya da beğendiklerinden gelir.",
            "g2" to "Türü, Sevdiğin türler'den ya da beğendiklerinden gelir.",
            "g3" to "Türü, Sevdiğin türler'den ya da beğendiklerinden gelir."
        )

        // A page's faint light.
        private val RED = Color.parseColor("#E5484D")
        private val ORANGE = Color.parseColor("#C2410C")
        /** A card of the board. */
        private const val CARD_HIGH = 118
        private val AMBER = Color.parseColor("#F5A524")
        private val GREEN = Color.parseColor("#34C759")
        private val CYAN = Color.parseColor("#00A8E1")
        private val NIGHT = Color.parseColor("#3B5BDB")
        private val VIOLET = Color.parseColor("#8A6CFF")
        private val PINK = Color.parseColor("#FF4D8D")

        /** What the bell can tell: its kind, its name (as the bell's own menu says it) and when it comes. */
        private val NOTICES = listOf(
            Triple("new", "Yeni bölüm çıktı", "İzlediğin dizinin yeni bölümü çıkınca."),
            Triple("ep", "Yaklaşan bölümler", "İzlediğin dizinin sıradaki bölümüne kaç gün kaldığı."),
            Triple("season", "Yeni sezon geliyor", "İzlediğin dizinin yeni sezonu iki hafta içinde başlayacaksa."),
            Triple("eptrailer", "Yeni bölüm fragmanı", "Son bölümü bitirdiysen sıradaki bölümün fragmanı gelince."),
            Triple("paused", "Ara verdiğin diziler", "Yarım bırakıp iki haftadır açmadığın bir dizi, ayda bir."),
            Triple("ready", "Artık izlenebilir", "Listendeki filmin ya da izlediğin dizinin kaynağı ilk kez bulununca."),
            Triple("dub", "Türkçe dublajı çıktı", "Listendeki bir filmin dublajlısı bulununca."),
            Triple("rel", "Hatırlattığın filmler", "“Hatırlat” dediğin film vizyona girince."),
            Triple("trailer", "Yeni fragman çıktı", "Beklediğin filmin ya da izlediğin dizinin yeni fragmanı gelince."),
            Triple("night", "Akşam planı", "Bu akşam için seçtiğin filme ne kadar kaldığı."),
            Triple("listold", "Listende bekleyenler", "Haftalardır listende bekleyen bir film, hafta sonları."),
            Triple("soon", "Yakında vizyonda", "Birkaç gün içinde vizyona girecek bütün filmler, listende olmasa da."),
            Triple("now", "Listendeki yapım platforma geldi", "Listendeki bir film ya da dizi seçtiğin platforma gelince."),
            Triple("plat", "Platformlara yeni gelenler", "Seçtiğin platformlara son iki günde gelen yapımlar."),
            Triple("platsoon", "Yarın platformda", "Seçtiğin platformlara yarın gelecek diziler ve yeni sezonlar."),
            Triple("platrem", "Platforma gelmesini beklediklerin", "“Hatırlat” dediğin yapım platforma geldiği gün.")
        )
    }
}
