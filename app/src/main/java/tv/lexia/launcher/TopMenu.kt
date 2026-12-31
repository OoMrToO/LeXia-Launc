package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The menu along the top of LeXia's main pages (31 Aralık): LeXia's mark on the left, the sections in the middle
 * (Ana Ekran · Filmler · Diziler · Platformlar · Yerli Diziler · Kütüphanem) and the round buttons and the clock on the right.
 * The section on the screen has a lime dot; the one under the remote is white. Drawn once, nothing in it moves.
 */
internal class TopMenu(private val a: Activity, private val ui: Ui, here: String, private val go: (String) -> Unit) {

    /** The whole bar, for the top of the page ([place]). */
    val view = FrameLayout(a)
    /** LeXia's mark and name; the home screen puts its greeting in their place for a moment. */
    val brand: LinearLayout = ui.hbox()
    val tabs: LinearLayout = ui.hbox()
    /** Round buttons, then whatever the page adds (weather, the clock). */
    val tools: LinearLayout = ui.hbox()

    /** The section on the screen. */
    var here = here
        private set
    private val styles = ArrayList<() -> Unit>()

    init {
        view.tag = TAG
        view.clipChildren = false
        view.clipToPadding = false
        // The app's own mark, as in the TV's list of apps.
        val mark = ImageView(a)
        mark.setImageResource(R.drawable.ic_launcher)
        brand.addView(mark, ui.ll(ui.u(48), ui.u(48)))
        val name = ui.text("LeXia", 36, C.TEXT, 800)
        name.includeFontPadding = false
        brand.addView(name, ui.ll(ui.wrap, ui.wrap, left = 13))
        view.addView(brand, ui.fl(ui.wrap, ui.match, Gravity.START or Gravity.CENTER_VERTICAL))

        tabs.clipChildren = false
        for ((id, label) in SECTIONS) tabs.addView(tab(id, label), ui.ll(ui.wrap, ui.u(HIGH - 2), right = 4))
        view.addView(tabs, ui.fl(ui.wrap, ui.match, Gravity.CENTER))

        tools.clipChildren = false
        tools.clipToPadding = false
        view.addView(tools, ui.fl(ui.wrap, ui.match, Gravity.END or Gravity.CENTER_VERTICAL))
    }

    /** Where the bar stands on every page. */
    fun place() = ui.fl(ui.match, ui.u(HIGH), Gravity.TOP).apply { setMargins(ui.u(SIDE), ui.u(TOP), ui.u(SIDE), 0) }

    private fun tab(id: String, label: String): TextView {
        val t = ui.text(label, 21, C.TEXT, 700)
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.isFocusable = true
        t.isClickable = true
        t.tag = "tab:$id"
        t.setPadding(ui.u(24), 0, ui.u(24), 0)
        val dot = a.getDrawable(R.drawable.dot)?.mutate()?.apply { setBounds(0, 0, ui.u(8), ui.u(8)) }
        val on = ui.round(Color.WHITE, HIGH / 2)
        val current = LayerDrawable(arrayOf(ui.round(Color.argb(70, 0, 0, 0), HIGH / 2), ui.round(Color.argb(28, 255, 255, 255), HIGH / 2, 1, Color.argb(31, 255, 255, 255))))
        t.compoundDrawablePadding = ui.u(10)
        fun style(f: Boolean) {
            val now = id == here
            t.background = if (f) on else if (now) current else null
            t.setTextColor(if (f) C.INK else C.TEXT)
            dot?.setTint(if (f) C.INK else C.LIME)
            t.setCompoundDrawables(dot.takeIf { now }, null, null, null)
            // Over a bright sky the words keep their edge.
            if (f || now) t.setShadowLayer(0f, 0f, 0f, 0) else t.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(170, 0, 0, 0))
        }
        style(false)
        styles.add { style(t.isFocused) }
        t.setOnFocusChangeListener { v, f ->
            style(f)
            ui.lift(v, f, D.GROW_ROW, 10)
        }
        t.setOnClickListener { go(id) }
        return t
    }

    /** The tab of the page itself. */
    val current: View? get() = tabs.findViewWithTag("tab:$here")

    /** Another of the page's own sections is on the screen now. */
    fun turn(id: String) {
        if (id == here) return
        here = id
        styles.forEach { it() }
    }

    /** Whether [v] is one of the bar's own. */
    fun holds(v: View?): Boolean = generateSequence(v?.parent) { it.parent }.any { it === view }

    /** The menu is up and away: the remote is in the page. */
    var away = false
        private set
    private var parts: List<View> = emptyList()
    private val leaving = Runnable { move(true) }

    /**
     * Once the remote is in the page the menu glides away over the screen's edge, and the page ([body]) up into its
     * place; ▲ at the page's top brings both back (kullanıcı, 31 Aralık). The page is laid out for its place without
     * the menu ([LIFT] higher) and only moved: nothing is measured again. The menu keeps its own place for the remote.
     * A page that has just come shows its section for a moment first.
     */
    fun givesWay(vararg body: View) {
        parts = body.toList()
        for (v in parts) v.translationY = ui.uf(LIFT)
        var seen = false
        view.viewTreeObserver.addOnGlobalFocusChangeListener { was, now ->
            if (now == null) return@addOnGlobalFocusChangeListener
            view.removeCallbacks(leaving)
            if (holds(now)) {
                seen = true
                val back = away
                move(false)
                // Out of sight nobody could aim at one of them: the remote comes to the page's own section.
                if (back && !holds(was)) current?.takeIf { it !== now }?.requestFocus()
            } else if (!away && parts.any { p -> p === now || generateSequence(now.parent) { it.parent }.any { it === p } }) {
                if (seen) move(true) else view.postDelayed(leaving, FIRST_MS)
                seen = true
            }
        }
    }

    private fun move(up: Boolean) {
        if (up == away) return
        away = up
        Motion.to(view, Motion.AWAY_Y, if (up) -ui.uf(TOP + HIGH + 14) else 0f, pull = Motion.PAGE)
        Motion.to(view, Motion.SHOW, if (up) 0f else 1f)
        for (v in parts) Motion.to(v, Motion.AWAY_Y, if (up) 0f else ui.uf(LIFT), pull = Motion.PAGE)
    }

    /** A round button: only its mark at rest, white under the remote with its name below. */
    fun tool(icon: Int, name: String, click: () -> Unit): FrameLayout {
        val box = FrameLayout(a)
        box.isFocusable = true
        box.isClickable = true
        box.contentDescription = name
        box.clipChildren = false
        box.clipToPadding = false
        val img = ImageView(a)
        img.setImageResource(icon)
        box.addView(img, ui.fl(ui.u(30), ui.u(30), Gravity.CENTER))
        val label = ui.text(name, 17, C.TEXT, 700)
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.alpha = 0f
        label.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(200, 0, 0, 0))
        box.addView(label, ui.fl(ui.u(190), ui.wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.u(HIGH + 6) })
        val on = ui.round(Color.WHITE, HIGH / 2)
        fun style(f: Boolean) {
            box.background = if (f) on else null
            img.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
        }
        style(false)
        box.setOnFocusChangeListener { v, f ->
            style(f)
            ui.lift(v, f, D.GROW_ROW, 10)
            label.animate().alpha(if (f) 1f else 0f).setDuration(if (f) 180 else 120).start()
        }
        box.setOnClickListener { click() }
        tools.addView(box, ui.ll(ui.u(HIGH), ui.u(HIGH), right = 4))
        return box
    }

    companion object {
        const val TAG = "menu"

        /** The bar as a page that is not one of its sections has it (Ayarlar, Arama, Takvim): the way to the sections, the search and the clock. */
        fun of(a: Activity, ui: Ui, here: String = "", search: Boolean = true): TopMenu {
            val menu = TopMenu(a, ui, here) { id -> if (id != here) leave(a, id) }
            if (search) menu.tool(R.drawable.ic_search, "Ara") { SearchAll.ask(a, emptyList()) }
            val clock = RollingClock(a, ui, 27, 700, C.TEXT)
            clock.use24 = Prefs(a).clock24
            menu.tools.addView(clock, ui.ll(ui.wrap, ui.wrap, left = 18))
            return menu
        }

        /** From a page other than the home screen to the section [id]: that page gives way, ◀ and Back lead home. */
        fun leave(a: Activity, id: String) {
            when (id) {
                HOME -> a.startActivity(android.content.Intent(a, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
                LIBRARY -> WatchHistoryActivity.open(a)
                else -> ExploreActivity.openTab(a, id)
            }
            a.finish()
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        const val HOME = "home"
        const val LIBRARY = "lib"
        /** The sections from left to right; Keşfet's four go by its own tabs' names. */
        val SECTIONS = listOf(HOME to "Ana Ekran", "movie" to "Filmler", "tv" to "Diziler", "plat" to "Platformlar", "yerli" to "Yerli Diziler", LIBRARY to "Kütüphanem")
        const val HIGH = 56
        const val TOP = 26
        /** How much higher a page stands without the menu. */
        const val LIFT = 74
        private const val FIRST_MS = 900L
        /** Every page's edge on the left and the right. */
        const val SIDE = 84
    }
}
