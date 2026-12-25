package tv.lexia.launcher

import com.nuvio.tv.LeXiaNuvio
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

/** tvOS style settings: big icon and description on the left, list on the right. */
class SettingsActivity : Activity() {

    private abstract class Item
    private class Header(val text: String) : Item()
    private class Note(val text: String, val code: Boolean = false) : Item()
    private class Row(
        val title: String,
        val desc: String = "",
        val icon: Drawable? = null,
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
        val badges: List<List<QualityBadges.Badge>> = emptyList()
    ) : Item()

    /**
     * One settings page. [keys] are the settings "Varsayılana döndür" puts back; [preview] is
     * "saver" or "home" for a live picture on the left instead of the big icon.
     */
    private class Page(
        val title: String,
        val iconRes: Int,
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
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    /** The list with the white plate behind it, which glides from row to row. */
    private lateinit var listBox: FrameLayout
    private lateinit var plate: View
    private lateinit var rootView: LinearLayout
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

        val root = ui.hbox()
        root.background = ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#22262E"), Color.parseColor("#0E1014"), Color.BLACK
        )

        val left = ui.vbox()
        left.gravity = Gravity.CENTER
        left.setPadding(ui.u(80), 0, ui.u(40), 0)
        bigIcon = ImageView(this)
        bigIcon.setColorFilter(Color.argb(235, 255, 255, 255), PorterDuff.Mode.SRC_IN)
        // The icon sits on a round pane of glass with a soft light behind it, like tvOS.
        disc = FrameLayout(this)
        disc.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(Color.argb(46, 255, 255, 255), Color.argb(14, 255, 255, 255))
            gradientRadius = ui.uf(200)
            setStroke(maxOf(1, ui.u(1.5f)), Color.argb(40, 255, 255, 255))
        }
        disc.foreground = LiquidGlass(0, ui.uf(400), maxOf(1f, ui.uf(2)), strength = 0.9f)
        disc.elevation = ui.uf(18)
        disc.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        disc.addView(bigIcon, FrameLayout.LayoutParams(ui.u(190), ui.u(190), Gravity.CENTER))
        left.addView(disc, ui.ll(ui.u(330), ui.u(330)))
        previewBox = FrameLayout(this)
        previewBox.visibility = View.GONE
        left.addView(previewBox, ui.ll(ui.u(Preview.W), ui.u(Preview.H)))
        preview = Preview(this, ui, prefs)
        pageTitle = ui.text("", 52, C.TEXT, 800)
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

        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.isSmoothScrollingEnabled = true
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
        listBox.addView(plate, FrameLayout.LayoutParams(0, 0))
        listBox.addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        list.elevation = ui.uf(9)
        scroll.addView(listBox)
        root.addView(ui.clipBox(scroll), ui.ll(0, ui.match, weight = 0.58f))

        // Frosted glass: the blurred home screen behind the settings.
        Fx.backdrop?.let {
            root.background = android.graphics.drawable.LayerDrawable(
                arrayOf(
                    android.graphics.drawable.BitmapDrawable(resources, it),
                    ui.gradient(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        Color.argb(205, 10, 11, 14), Color.argb(230, 6, 7, 9), Color.argb(242, 0, 0, 0)
                    )
                )
            )
        }
        rootView = root
        baseBackground = root.background
        setContentView(root)
        Sound.attach(this)
        Dialogs.pin(this, { push(mainPage()) }, { finish() })
    }

    // ---------- Navigation ----------

    private fun push(p: Page) {
        if (stack.isNotEmpty()) returnFocus.add(focusedRow())
        stack.add(p)
        if (stack.size == 1) render(0, true) else slideOut(1) { render(0, true) }
    }

    private fun focusedRow(): Int = rows.indexOfFirst { it.hasFocus() }.coerceAtLeast(0)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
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
        tone(page)
        plate.animate().cancel()
        plate.alpha = 0f
        plateOn = null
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
        if (page.keys.isNotEmpty()) {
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
        for (item in items) {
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
        val target = rows.getOrNull(focus.coerceIn(0, maxOf(0, rows.size - 1)))
        target?.requestFocus()
        if (animate) {
            if (focus == 0) scroll.scrollTo(0, 0)
            // Going deeper the new page comes in from the right; going back, from the left.
            val dist = if (Fx.lite) 30f else 160f
            for (v in listOf<View>(listBox, pageTitle)) {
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
        // Liquid Glass: the light on the pane's rim glides as the remote moves through it.
        g.background = ui.glass(Color.argb(22, 255, 255, 255), 30, 2, 0.7f)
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

    /** The page on screen slides out the other way first, then [then] builds the next one. */
    private fun slideOut(dir: Int, then: () -> Unit) {
        if (Fx.lite || list.childCount == 0) {
            slideDir = dir
            then()
            return
        }
        for (v in listOf<View>(listBox, pageTitle)) v.animate().alpha(0f).translationX(-ui.uf(120) * dir).setDuration(140).start()
        list.postDelayed({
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
        Fx.lite = prefs.lite || Guard.fragile(this, Guard.page) || Smooth.slow(this, Guard.page)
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
        if (r.icon != null) {
            val iv = ImageView(this)
            iv.setImageDrawable(r.icon)
            line.addView(iv, ui.ll(ui.u(48), ui.u(48), right = 22))
        }
        val title = ui.text(r.title, 28, C.TEXT, 500)
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        line.addView(title, ui.ll(0, ui.wrap, weight = 1f))
        val value = ui.text("", 26, C.TEXT2, 400)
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
        desc.visibility = View.GONE
        v.addView(desc, ui.ll(ui.match, ui.wrap, bottom = 24, top = -6))

        val segFits = r.choices?.let { c -> c.size in 3..4 && c.sumOf { it.length } <= 34 } == true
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
            val s = try { r.value() } catch (_: Throwable) { "" }
            if (focused && segFits) {
                value.visibility = View.GONE
                seg.visibility = View.VISIBLE
                buildSeg()
                return
            }
            seg.visibility = View.GONE
            value.visibility = View.VISIBLE
            // Choice rows show their arrows only while selected, like tvOS.
            value.text = if (focused && r.choices != null && s.isNotEmpty()) "‹   $s   ›" else s
        }
        fun style() {
            v.background = null
            title.setTextColor(if (focused) C.INK else C.TEXT)
            title.typeface = ui.font(if (focused) 700 else 500)
            value.setTextColor(if (focused) C.INK else C.TEXT2)
            value.typeface = ui.font(if (focused) 600 else 400)
            chev.setTextColor(if (focused) inkSoft else C.TEXT3)
            desc.visibility = if (focused && r.desc.isNotEmpty()) View.VISIBLE else View.GONE
            marks.forEach { it.chosen(focused) }
            show()
        }
        style()
        v.setOnFocusChangeListener { _, f ->
            focused = f
            style()
            if (f) {
                ((v.parent as? View)?.background as? LiquidGlass)?.sweep(Fx.lastDir)
                glideTo(v)
                when {
                    r.icon != null -> showIcon(0, r.icon, true)
                    r.pageIcon != 0 -> showIcon(r.pageIcon, null, true)
                    else -> showIcon(page.iconRes, null, true)
                }
            } else if (plateOn === v) {
                // Focus left the list rows (a note, a dialog): the plate fades until a row takes it.
                v.post { if (plateOn === v && !v.hasFocus()) plate.animate().alpha(0f).setDuration(D.FAST).start() }
            }
        }
        val choices = r.choices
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
            if (choices != null) {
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
                    else -> return@setOnKeyListener false
                }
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

    /** The row the plate sits behind. */
    private var plateOn: View? = null

    /** The white plate glides to [row] and takes its size (it grows when the description opens). */
    private fun glideTo(row: View) {
        row.post {
            if (!row.isAttachedToWindow) return@post
            val lp = plate.layoutParams as FrameLayout.LayoutParams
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
            val first = plate.alpha < 0.05f || plateOn == null || Fx.lite
            plateOn = row
            if (lp.width != row.width || lp.height != row.height) {
                if (first) {
                    lp.width = row.width
                    lp.height = row.height
                    plate.layoutParams = lp
                } else {
                    val w0 = lp.width
                    val h0 = lp.height
                    val a = android.animation.ValueAnimator.ofFloat(0f, 1f)
                    a.duration = 220
                    a.interpolator = android.view.animation.DecelerateInterpolator(2f)
                    a.addUpdateListener {
                        val t = it.animatedValue as Float
                        lp.width = (w0 + (row.width - w0) * t).toInt()
                        lp.height = (h0 + (row.height - h0) * t).toInt()
                        plate.layoutParams = lp
                    }
                    a.start()
                }
            }
            plate.animate().cancel()
            if (first) {
                plate.translationX = x
                plate.translationY = y
                plate.animate().alpha(1f).setDuration(D.FAST).start()
            } else {
                plate.animate().translationX(x).translationY(y).alpha(1f).setDuration(220)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
        }
    }

    /** Each page a faint light of its own (Görünüm violet, Ana ekran red...); the main page none. */
    private fun tone(page: Page) {
        val c = when {
            page.title.startsWith("Görünüm") -> Color.parseColor("#8A6CFF")
            page.title == "Ana ekran" -> Color.parseColor("#E5484D")
            page.title.startsWith("Fragmanlar") -> Color.parseColor("#C2410C")
            page.title.startsWith("Platformlar") -> Color.parseColor("#00A8E1")
            page.title.startsWith("Uygulamalar") -> Color.parseColor("#F5A524")
            page.title.startsWith("Ekran koruyucu") -> Color.parseColor("#3B5BDB")
            page.title.startsWith("Güvenlik") -> Color.parseColor("#34C759")
            page.title == "Satırlar" -> Color.parseColor("#FF4D8D")
            else -> 0
        }
        val base = baseBackground ?: return
        if (c == 0) {
            rootView.background = base
            return
        }
        val g = GradientDrawable()
        g.gradientType = GradientDrawable.RADIAL_GRADIENT
        g.colors = intArrayOf(Color.argb(70, Color.red(c), Color.green(c), Color.blue(c)), Color.argb(0, Color.red(c), Color.green(c), Color.blue(c)))
        g.gradientRadius = resources.displayMetrics.widthPixels * 0.55f
        g.setGradientCenter(0.18f, 0.5f)
        rootView.background = android.graphics.drawable.LayerDrawable(arrayOf(base, g))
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
    private fun toggle(title: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit) = Row(
        title, desc,
        value = { onOff(get()) },
        choices = listOf("Kapalı", "Açık"),
        selected = { if (get()) 1 else 0 },
        pick = { set(it == 1) }
    )

    /** A row with named values: left/right steps, OK opens the list. */
    private fun <T> choice(title: String, desc: String, values: List<T>, names: List<String>, get: () -> T, set: (T) -> Unit) = Row(
        title, desc,
        value = { names.getOrElse(values.indexOf(get())) { names.first() } },
        choices = names,
        selected = { values.indexOf(get()).coerceAtLeast(0) },
        pick = { set(values[it]) }
    )

    private fun sub(title: String, desc: String, page: () -> Page, value: () -> String = { "" }) =
        Row(title, desc, chevron = true, value = value, action = { push(page()) }, pageIcon = page().iconRes)

    private fun mainPage() = Page("Ayarlar", R.drawable.ic_gear) {
        listOf(
            Header("ANA EKRAN"),
            Row(
                "Varsayılan ana ekran yap",
                "TV açıldığında ve Ana Sayfa tuşuna basıldığında bu ekran gelsin.",
                value = { if (isDefault()) "Varsayılan" else "Ayarla" },
                action = { makeDefault() }
            ),
            Row(
                "Ana Sayfa tuşunu yönlendir",
                "Google TV, Ana Sayfa tuşunu kendi ekranına bağlar. Bir kez açınca tuş LeXia'yı açar; " +
                    "adım adım gösterir.",
                value = { onOff(HomeButtonService.isOn(this)) },
                action = { if (BuildConfig.SETUP) openAccessibility() else HomeGuide.open(this) }
            ),
            sub("Google TV için kurulum", "TV izin vermezse bilgisayardan bir kez yapılacak adımlar.", { helpPage() }),

            Header("KİŞİSELLEŞTİR"),
            // Twelve pages became eight; nothing was removed, each choice is in one place (TV, 29 Kasım).
            sub("Ana ekran", "Günün filmleri, sinema köşesi, sevdiğin türler, platformlar ve satırların sırası.", { filmsPage() }),
            sub("Görünüm", "Arka plan, kartlar, cam, yazı boyutu, saat, hava ve sesler.", { lookPage() }),
            sub("Fragmanlar", "Nerede ve hangi kalitede oynasın, arkada fragman ve sesi.", { trailersPage() }),
            sub("Oynatma", "Kaynak seçimi, sinema sesi, ses ve altyazı dili.", { playbackTrackingPage() }),
            Row(
                "Medya kaynakları",
                "Stremio eklentileri ve sağlayıcı depoları: ekle, aç ya da kapat, dene, kaldır.",
                chevron = true,
                value = { sourcesCount },
                action = {
                    startActivity(Intent(this, MediaAddonsActivity::class.java))
                    overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
                }
            ),
            sub("Bildirimler", "Zilde hangi bildirimler çıksın.", { noticesPage() },
                value = { prefs.noticeOff.size.let { if (it == 0) "Hepsi açık" else "$it tür kapalı" } }),
            sub("Uygulamalar ve kumanda", "Ana ekrandaki uygulamalar, yerleri ve sırası; kumandanın renkli tuşları.", { appsPage() }),
            sub("Ekran koruyucu ve uyku", "Ne zaman başlasın, nasıl görünsün, uyku zamanlayıcısı ve gece uykusu.", { sleepPage() },
                value = { if (Sleep.minutesLeft > 0) "Uyku ${Sleep.endsText(prefs.clock24)}" else if (Sleep.afterPlayback) "Film bitince uyku" else "" }),

            Header("SİSTEM"),
            sub("Güvenlik", "Ayarları ve uygulama silmeyi PIN ile kilitle.", { safetyPage() },
                value = { if (prefs.pin.isEmpty()) "" else "Kilitli" }),
            Row(
                "Güncellemeleri denetle",
                "Yüklü sürüm: #${Updater.current}. Yeni sürüm varsa indirip buradan kurar.",
                value = {
                    when {
                        Updater.readyForHome && updateState != "Kuruluyor…" -> "${Updater.READY_TEXT}  ·  Şimdi kur"
                        updateState.isNotEmpty() -> updateState
                        Updater.available -> "Yeni sürüm #${Updater.latest}  ·  Kur"
                        else -> ""
                    }
                },
                action = { update() }
            ),
            toggle(
                "Otomatik güncelleme",
                "Yeni sürüm çıkınca kendiliğinden iner; sana yalnızca “Yükle”ye basmak kalır.",
                { prefs.autoUpdate }, { prefs.autoUpdate = it }
            ),
            sub("Hız ve bakım", "Hafif mod, gece hazırlığı, engelli adresler, önbellek, liste yedeği ve sıfırlama.", { carePage() }),
            sub("Hakkında", "Sürüm ve film listesi bilgileri.", { aboutPage() })
        )
    }

    /** The Nuvio providers that are switched on, to pick the one asked first. */
    private fun favoriteSourceRow(): Row {
        val scrapers = enabledScrapers
        val ids = listOf("") + scrapers.map { it.id }
        val names = listOf("Yok") + scrapers.map { Names.shown(it.name) }
        return choice(
            "Favori kaynak",
            "Seçince Oynat önce yalnızca bu kaynakta arar ve bulduğunu liste göstermeden açar; dizide sonraki bölümler de buradan devam eder. " +
                "Burada bulunamazsa diğer kaynaklar aranır ve liste açılır. Liste Ayarlar › Medya kaynakları'nda açık olan sağlayıcılardır.",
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
        "Ana ekrandaki filmler", "Ana ekranın büyük alanında hangi filmler dönsün; birden fazlasını seçebilirsin.",
        { heroKindsPage() },
        value = {
            val k = prefs.heroKinds
            if (k.size == Prefs.HERO_KINDS.size) "Hepsi" else Prefs.HERO_KINDS.filter { it in k }.joinToString(" + ") { heroKindNames[it] ?: it }
        }
    )

    private fun heroKindsPage() = Page("Ana ekrandaki filmler", R.drawable.ic_film, keys = listOf("heroSource")) {
        fun kind(id: String, desc: String) = toggle(heroKindNames.getValue(id), desc, { id in prefs.heroKinds }, { on ->
            val now = prefs.heroKinds
            // At least one kind stays on: the big area is never empty.
            if (on || now.size > 1) prefs.heroKinds = if (on) now + id else now - id
        })
        listOf(
            Note("Seçtiklerin sırayla döner. En az biri açık kalır."),
            kind("picks", "Her gün seçilen 20 film ve haftanın dizileri."),
            kind("cinema", "Türkiye'de şu an vizyondaki filmler."),
            kind("platform", "Netflix, Disney+, Prime Video gibi platformlara yeni gelenler; TV'nde uygulaması kurulu olanlar önce.")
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
    private fun fitSound() = com.nuvio.tv.LeXiaSoundPath.fit(applicationContext, prefs.playSoundCharacter, prefs.playSpeakerMode)

    private var subBox: Int? = null
    private var subEdge: Int? = null

    private fun subLook(): Triple<Int, Int, Int> =
        subNow ?: (try { LeXiaNuvio.subtitleLookNow(this) } catch (_: Exception) { Triple(0, 120, 5) }).also { subNow = it }

    private fun subtitleLookPage() = Page(
        "Altyazı görünümü", R.drawable.ic_eye, keys = listOf("playSubSize"), preview = "subtitle",
        reset = { saveLater("hdrSub", 2) { LeXiaNuvio.resetSubtitleLook(applicationContext) }; subNow = Triple(0, 120, 5); subBox = 70; subEdge = 2 }
    ) {
        listOf(
            Note("Film oynarken altyazılar böyle görünür. Seçtikçe soldaki resimde hemen görürsün."),
            choice(
                "Stil",
                "Klasik: beyaz, ince siyah kenarlı. Kutulu: koyu yarı saydam zemin üstünde. Kalın: kalın harf, belirgin kenar. Sarı: eski sinema altyazısı gibi.",
                listOf(0, 1, 2, 3), SUB_LOOKS,
                { subLook().first }, { saveLater("subLook", it) { LeXiaNuvio.setSubtitleLook(applicationContext, it) }; subNow = subLook().copy(first = it) }
            ),
            choice(
                "Kutu koyuluğu",
                "Kutulu stilde yazının arkasındaki zeminin ne kadar koyu olacağı. Açık, görüntüyü daha az kapatır; Koyu, parlak sahnelerde bile okunur.",
                listOf(45, 70, 90), listOf("Açık", "Orta", "Koyu"),
                { subBox ?: LeXiaNuvio.subtitleBox(this).also { subBox = it } },
                { saveLater("subBox", it) { LeXiaNuvio.setSubtitleBox(applicationContext, it) }; subBox = it }
            ),
            choice(
                "Yazı kenarı",
                "Klasik, Kalın ve Sarı stillerde harflerin çevresindeki siyah çizgi. Kalın kenar açık renkli sahnelerde okumayı kolaylaştırır.",
                listOf(0, 2, 3), listOf("Yok", "İnce", "Kalın"),
                { subEdge ?: LeXiaNuvio.subtitleEdge(this).also { subEdge = it } },
                { saveLater("subEdge", it) { LeXiaNuvio.setSubtitleEdge(applicationContext, it) }; subEdge = it }
            ),
            choice(
                "Boyut",
                "Oynatıcıdaki Altyazı ayarı düğmesinden de değişir; orada altyazının zamanlaması da düzeltilebilir.",
                listOf(0, 1, 2, 3), listOf("Küçük", "Normal", "Büyük", "Çok büyük"),
                { subLook().second.let { now -> subPercents.indices.minByOrNull { kotlin.math.abs(subPercents[it] - now) } ?: 1 } },
                { prefs.playSubSize = it; saveLater("subSize", it) { LeXiaNuvio.setSubtitleSize(applicationContext, subPercents[it]) }; subNow = subLook().copy(second = subPercents[it]) }
            ),
            choice(
                "Konum",
                "Altyazının ekranın altından ne kadar yukarıda duracağı. Siyah bantlı filmlerde Yüksek, yazıyı görüntünün içine alır.",
                listOf(0, 1, 2), listOf("Alçak", "Normal", "Yüksek"),
                { subLook().third.let { now -> SUB_OFFSETS.indices.minByOrNull { kotlin.math.abs(SUB_OFFSETS[it] - now) } ?: 1 } },
                { saveLater("subOffset", it) { LeXiaNuvio.setSubtitleOffset(applicationContext, SUB_OFFSETS[it]) }; subNow = subLook().copy(third = SUB_OFFSETS[it]) }
            ),
            choice(
                "HDR filmlerde altyazı",
                "HDR filmlerde beyaz altyazı çok parlak görünür ve göz yorar. Altyazı yalnızca HDR filmlerde biraz kısılır; rengi aynı kalır, diğer filmler etkilenmez.",
                listOf(0, 1, 2, 3), listOf("Kapalı", "Hafif kısık", "Kısık", "Belirgin kısık"),
                { shown("hdrSub") { try { LeXiaNuvio.hdrSubtitleDim(this) } catch (_: Exception) { 2 } } },
                { saveLater("hdrSub", it) { LeXiaNuvio.setHdrSubtitleDim(applicationContext, it) } }
            )
        )
    }

    private fun playbackTrackingPage() = Page(
        "Oynatma", R.drawable.ic_tv,
        keys = listOf("favSource", "playAutoSource", "playMinRes", "sitesOff", "cinemaMode", "nuvioPlayer", "nuvioEngine", "playAudioLang", "playSubLang", "playSubSmart", "playSubSize"),
        reset = { saveLater("hdrSub", 2) { LeXiaNuvio.resetSubtitleLook(applicationContext) }; subNow = Triple(0, 120, 5); subBox = 70; subEdge = 2 }
    ) {
        listOf(
            Header("KAYNAK"),
            favoriteSourceRow(),
            toggle(
                "En iyi kaynağı kendiliğinden aç",
                "Oynat'a basınca bu TV'ye en uygun kaynak sormadan başlar; bir dizide sonraki bölümler aynı kaynaktan devam eder. " +
                    "Başka bir kaynak seçmek için oynatıcıdan Geri ile çık: kaynak listesi açılır. Kapalıyken kaynağı her seferinde listeden seçersin.",
                { prefs.playAutoSource }, { prefs.playAutoSource = it }
            ),
            choice(
                "En düşük kalite",
                "Bunun altındaki kaynaklar listede görünmez ve kendiliğinden açılmaz; sinema kopyaları da. Çözünürlüğünü söylemeyen kaynaklar kalır.",
                listOf(1080, 720, 0), listOf("1080p", "720p", "Hepsi"),
                { prefs.playMinRes }, { prefs.playMinRes = it }
            ),
            Row(
                "Önerilmeyen siteler",
                "Kaynak sayfasında bir kaynakta OK'e basılı tutup “Bu siteyi önerme” dediğin siteler. Birini ya da hepsini geri getir.",
                value = { prefs.sitesOff.size.let { if (it == 0) "Yok" else "$it site" } },
                action = { sitesOffList() }
            ),
            toggle(
                "Sinema modu",
                "Film başlarken siyah perde iki yana açılır; film oynarken LeXia hiçbir bildirim göstermez ve güncellemeyi kurmak için filmin bitmesini bekler. " +
                    "Uyku uyarısı yine görünür.",
                { prefs.cinemaMode }, { prefs.cinemaMode = it; com.nuvio.tv.LeXiaCinema.enabled = it }
            ),
            choice(
                "Sinema akıcılığı",
                "Film başlarken TV filmin kendi kare hızına (çoğu filmde 24) geçer, kamera kayarken görüntü takılmaz; film bitince eski hâline döner. " +
                    "Geçişte ekran bir iki saniye kararabilir, bu normaldir. Yeni oynatıcıda çalışır.",
                listOf(true, false), listOf("Açık", "Kapalı"),
                { shown("frameRate") { LeXiaNuvio.frameRateMatching(this) } }, { saveLater("frameRate", it) { LeXiaNuvio.setFrameRateMatching(applicationContext, it) } }
            ),
            toggle(
                "Yeni oynatıcı",
                "Filmler LeXia'nın yeni oynatıcı ekranında açılır: düğmeleri, ses ve altyazı menüleri, girişi atlama, sonraki bölüm. " +
                    "Kapatırsan LeXia'nın önceki oynatıcısı açılır.",
                { prefs.nuvioPlayer }, { prefs.nuvioPlayer = it }
            ),
            toggle(
                "Gelişmiş oynatma motoru",
                "LeXia'nın önceki oynatıcısında da videolar yeni oynatıcının koduyla açılır, TV'nin çözemediği sesler (AC3, DTS, TrueHD) onun çözücüsüyle çalınır. " +
                    "Bir videoda sorun olursa kapatıp eski yolla deneyebilirsin.",
                { prefs.nuvioEngine }, { prefs.nuvioEngine = it }
            ),
            Header("SONRAKİ BÖLÜM"),
            choice(
                "Sonraki bölüme geçiş",
                "Bölüm biterken sonraki bölümün kartı çıkar. “Kendiliğinden”de kısa bir geri sayımdan sonra başlar; " +
                    "“Ben seçince”de sonraki bölüm ancak karttan seçersen başlar. Yeni oynatıcıda çalışır.",
                listOf(true, false), listOf("Kendiliğinden", "Ben seçince"),
                { shown("nextAuto") { LeXiaNuvio.nextEpisodeAuto(this) } }, { saveLater("nextAuto", it) { LeXiaNuvio.setNextEpisodeAuto(applicationContext, it) } }
            ),
            choice(
                "Kart ne zaman çıksın",
                "“Jenerikle” bölümün son birkaç dakikasında, jenerik başlarken çıkar. “Son 2 dakika” her bölümde bitişten iki dakika önce, " +
                    "“En sonda” ise ancak son saniyelerde çıkar.",
                listOf(97, -2, 99), listOf("Jenerikle", "Son 2 dakika", "En sonda"),
                { shown("nextCard") { LeXiaNuvio.nextEpisodeCard(this).let { if (it < 0) -2 else if (it >= 99) 99 else 97 } } },
                { saveLater("nextCard", it) { LeXiaNuvio.setNextEpisodeCard(applicationContext, it) } }
            ),
            Header("SİNEMA SESİ"),
            toggle(
                "TV hoparlörü modu",
                "Ses TV'nin küçük hoparlörlerine göre ayarlanır: konuşmalar netleşir, hoparlörü cızırdatan çok derin baslar azalır, " +
                    "5.1 filmlerin kaybolan bas kanalı sese katılır. Ses sistemi ya da kulaklık bağlıyken kendiliğinden devre dışıdır.",
                { prefs.playSpeakerMode }, { prefs.playSpeakerMode = it; saveLater("speaker", it) { fitSound() } }
            ),
            choice(
                "Gece sesi",
                "Patlamalar ve müzik kısılır, fısıltılar yükselir: geceleri sesi açıp kısmadan izlersin. Yeni oynatıcıda çalışır.",
                listOf("off", "light", "medium", "strong"), listOf("Kapalı", "Hafif", "Orta", "Güçlü"),
                { shown("night") { LeXiaNuvio.nightMode(this) } }, { saveLater("night", it) { LeXiaNuvio.setNightMode(applicationContext, it); fitSound() } }
            ),
            choice(
                "Diyalog netleştirme",
                "Biri konuşmaya başlayınca sesi öne çıkar, arkadaki müzik ve efektler hafifçe geri çekilir; konuşma bitince geri gelirler. " +
                    "Yeni oynatıcıda çalışır.",
                listOf(0, 3, 6), listOf("Kapalı", "Hafif (+3 dB)", "Güçlü (+6 dB)"),
                { shown("dialogue") { LeXiaNuvio.dialogueBoost(this).let { if (it >= 6) 6 else if (it >= 3) 3 else 0 } } },
                { saveLater("dialogue", it) { LeXiaNuvio.setDialogueBoost(applicationContext, it); fitSound() } }
            ),
            toggle(
                "Filme göre ses",
                "Ses filmin karakterine bürünür: aksiyon ve bilim kurguda geniş, saran bir ses; dram ve dizilerde konuşmalar öne çıkar; " +
                    "belgesellerde olduğu gibi kalır. TV hoparlöründe ve kulaklıkta çalışır, ses sistemine olduğu gibi giden seste devre dışıdır.",
                { prefs.playSoundCharacter }, { prefs.playSoundCharacter = it; saveLater("character", it) { fitSound() } }
            ),
            choice(
                "Ses sistemi",
                "HDMI ile bağlı soundbar ya da ev sineması Dolby Atmos, DTS ve TrueHD sesleri kendisi alır, TV çözmeden. " +
                    "Ses sistemin optik kabloyla bağlıysa “Optik kablo”yu seç: bu sesler ona olduğu gibi gönderilir.",
                listOf(false, true), listOf("TV ya da HDMI (kendiliğinden)", "Optik kablo"),
                { shown("optical") { LeXiaNuvio.opticalPassthrough(this) } }, { saveLater("optical", it) { LeXiaNuvio.setOpticalPassthrough(applicationContext, it); fitSound() } }
            ),
            Header("SES VE ALTYAZI"),
            choice(
                "Ses dili",
                "Film birden çok dilde ses taşıyorsa hangisiyle başlasın. Orijinal: dosyanın ilk sesi. Oynatıcıdaki Ses düğmesiyle film sırasında değiştirebilirsin.",
                listOf("", "tr", "en", "orig"), listOf("TV'nin dili", "Türkçe", "İngilizce", "Orijinal"),
                { prefs.playAudioLang }, { prefs.playAudioLang = it }
            ),
            choice(
                "Altyazı dili",
                "Film bu dilde altyazı taşıyorsa kendiliğinden açılır. Oynatıcıdaki Altyazı düğmesiyle film sırasında değiştirebilirsin.",
                listOf("", "tr", "en", "off"), listOf("TV'nin dili", "Türkçe", "İngilizce", "Kapalı"),
                { prefs.playSubLang }, { prefs.playSubLang = it }
            ),
            toggle(
                "Ses aynı dildeyse altyazı açılmasın",
                "Örneğin Türkçe dublajlı bir filmde Türkçe altyazı kendiliğinden açılmaz. Kapalıyken altyazı her zaman açılır.",
                { prefs.playSubSmart }, { prefs.playSubSmart = it }
            ),
            sub("Altyazı görünümü", "Altyazının stili, boyutu ve ekrandaki yeri; önizlemeyle.", { subtitleLookPage() },
                value = { SUB_LOOKS[subLook().first.coerceIn(0, SUB_LOOKS.size - 1)] }),
            Note("Harfleri bozuk gelen Türkçe altyazılar (ş, ğ, ı yerine başka işaretler) oynatılırken kendiliğinden düzeltilir.")
        )
    }
    private fun lookPage() = Page(
        "Görünüm", R.drawable.ic_brush,
        keys = listOf("bg", "card", "appShape", "greet", "clock24", "weather", "ambience", "navSound", "soundSet", "morningCard", "bigText", "textSize", "glass"),
        preview = "home"
    ) {
        listOf(
            Header("EKRAN"),
            choice(
                "Arka plan", "Film görselleri ya da sade, koyu bir degrade.",
                listOf("film", "plain"), listOf("Film görselleri", "Sade"),
                { prefs.background }, { prefs.background = it }
            ),
            choice(
                "Uygulama kartları", "Çok uygulaman varsa küçük kartlarla hepsi tek bakışta görünür.",
                listOf(0, 1, 2), listOf("Küçük", "Orta", "Büyük"),
                { prefs.cardSize }, { prefs.cardSize = it }
            ),
            choice(
                "Uygulama şekli",
                "Yuvarlatılmış ya da köşeli kart uygulamanın afişini gösterir; yuvarlak ve kare uygulamanın simgesini, daha az yer kaplar.",
                listOf("card", "sharp", "circle", "square"), listOf("Yuvarlatılmış", "Köşeli", "Yuvarlak", "Kare"),
                { prefs.appShape }, { prefs.appShape = it }
            ),
            choice(
                "Cam",
                "Yan panellerin, menülerin ve Tüm uygulamalar'ın arkasında film görselinin ne kadar görüneceği.",
                listOf(0, 1, 2), listOf("Koyu", "Orta", "Şeffaf"),
                { prefs.glass }, { prefs.glass = it }
            ),
            choice(
                "Yazı boyutu",
                "Bütün yazıların boyutu; uzaktan okumak için büyüt. Seçince altta yeni boyutta bir örnek çıkar, ana ekran yeniden çizilir.",
                listOf(0, 1, 2, 3), listOf("Küçük", "Normal", "Büyük", "Çok büyük"),
                { prefs.textSize }, {
                    prefs.textSize = it
                    // The message is drawn with the new size: what every page will look like.
                    Glass.toast(this, "Yazılar böyle görünecek: Bu akşam ne izlesek?")
                }
            ),
            Header("ÜST ÇUBUK"),
            toggle("Karşılama", "Sol üstte “Günaydın”, “İyi akşamlar” gibi selamlama.", { prefs.greet }, { prefs.greet = it }),
            Row(
                "Adın",
                "Karşılamada adınla seslenir: “Günaydın, Ahmet”.",
                value = { prefs.name.ifEmpty { "Yok" } },
                action = { Dialogs.input(this, "Adın", prefs.name) { prefs.name = it; refreshValues() } }
            ),
            choice(
                "Saat biçimi", "24 saat (21:30) ya da 12 saat (9:30 ÖS).",
                listOf(true, false), listOf("24 saat", "12 saat"),
                { prefs.clock24 }, { prefs.clock24 = it }
            ),
            toggle("Hava durumu", "Saatin yanında hava ikonu ve derece.", { prefs.weather }, { prefs.weather = it }),
            toggle(
                "Hava ambiyansı", "Dışarıda yağmur ya da kar varsa ekranda çok hafif yağmur damlaları veya kar taneleri.",
                { prefs.ambience }, { prefs.ambience = it }
            ),
            Row(
                "Konum",
                "Otomatik konum bazen yanlış şehir bulur. Şehrini yazıp seçebilirsin.",
                value = { prefs.city.ifEmpty { "Otomatik" } },
                action = { chooseCity() }
            ),
            Header("HİS"),
            choice(
                "Sesler",
                "Gezinirken hafif bir “tık”, film sayfası açılırken yumuşak bir geçiş sesi, geri dönerken alçak bir ton, Listem'e eklerken küçük bir zil. Ses TV'nin sesine göre ayarlanır.",
                listOf("soft", "classic", "off"), listOf("Yumuşak", "Klasik", "Kapalı"),
                { if (!prefs.navSound) "off" else prefs.soundSet },
                {
                    prefs.navSound = it != "off"
                    if (it != "off") prefs.soundSet = it
                    Sound.play()
                }
            ),
            toggle(
                "Günaydın kartı",
                "Sabah ilk açılışta birkaç saniyelik özet: hava, bugün çıkan bölümler, vizyona girenler, akşam planın.",
                { prefs.morningCard }, { prefs.morningCard = it }
            )
        )
    }

    private val allGenres = Prefs.GENRES

    private fun filmsPage() = Page(
        "Ana ekran", R.drawable.ic_film,
        keys = listOf("picks", "rotate", "rotateSec", "cinema", "heroSource")
    ) {
        val items = ArrayList<Item>()
        items.add(Header("GÜNÜN FİLMLERİ"))
        items.add(
            toggle(
                "Öneriler", "Her gün haftanın IMDb puanı yüksek popüler filmleri ana ekranda gösterilir.",
                { prefs.showPicks }, { prefs.showPicks = it }
            )
        )
        items.add(heroKindsRow())
        items.add(toggle("Otomatik geçiş", "Filmler kendiliğinden değişsin mi?", { prefs.autoRotate }, { prefs.autoRotate = it }))
        items.add(
            choice(
                "Geçiş süresi", "Bir sonraki filme kaç saniyede geçilsin.",
                listOf(10, 15, 30), listOf("10 sn", "15 sn", "30 sn"),
                { prefs.rotateSec }, { prefs.rotateSec = it }
            )
        )
        items.add(
            toggle(
                "Sinema köşesi", "“Şu an sinemalarda” ve “Yakında vizyonda” satırları.",
                { prefs.cinema }, { prefs.cinema = it }
            )
        )
        items.add(Header("İÇERİK"))
        items.add(sub("Sevdiğin türler", "Günün filmleri ve öneriler bu türlerden gelir.", { genresPage() },
            value = { prefs.genres.size.let { if (it == 0) "Hepsi" else "$it seçili" } }))
        items.add(Row(
            "Zevkimi sıfırla",
            "LeXia'nın izlediklerinden öğrendiği zevk baştan başlar: \"Senin için\" ve öneriler bundan sonra izlediklerinle yeniden kurulur. " +
                "Beğendim / İlgimi çekmiyor dediklerin, izleme geçmişin ve kaldığın yerler silinmez.",
            action = {
                Dialogs.confirm(this, "Zevkin sıfırlansın mı?", "Öğrenilen türler, son baktıkların ve düzelttiğin türler unutulur. Listelerin ve geçmişin kalır.") {
                    Taste.reset(this)
                    Glass.toast(this, "Zevkin sıfırlandı; öneriler bundan sonra izlediklerinle yeniden kurulur.", long = true)
                    render(focusedRow(), false)
                }
            }
        ))
        items.add(sub("Platformlar", "Netflix, Disney+ gibi hangi platformların yeni yapımları gelsin.", { platformsPage() },
            value = { prefs.platforms.size.let { if (it == 0) "Hepsi" else "$it seçili" } }))
        items.add(sub("Satırlar", "Top 10, sinema ve Listem satırlarının sırası; istemediğini gizle.", { rowsPage() }))
        items
    }

    private fun genresPage() = Page("Sevdiğin türler", R.drawable.ic_heart, keys = listOf("genres"), reset = { Taste.clearFixes(this) }) {
        val items = ArrayList<Item>()
        // What LeXia learned, one place for every suggestion (Sinema Gecesi, ana ekran, arama, hava filmi);
        // a wrong guess is corrected here and the genre is not guessed any more.
        val taste = Taste.profile(this, prefs)
        val fixes = Taste.fixes(this)
        items.add(Header("LEXIA'NIN ÖĞRENDİKLERİ"))
        items.add(Note("İzlediğin, bitirdiğin ve yarım bıraktığın filmlerden öğrenir; tek bir film yetmez. Yanlış anladığı türü sağ/sol ile düzelt."))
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
        val order = listOf(Taste.Level.STRONG, Taste.Level.WEAK, Taste.Level.TEMPORARY, Taste.Level.DISLIKED, Taste.Level.UNKNOWN)
        for (g in allGenres.sortedBy { g -> if (g in fixes) -1 else order.indexOf(taste.level(g)) }) {
            items.add(
                Row(
                    g,
                    if (g in fixes) "Senin sözün geçerli; LeXia bu türü artık tahmin etmiyor." else "LeXia'nın tahmini: ${learned(g)}.",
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
        items.add(Header("GÜNÜN FİLMLERİ"))
        items.add(Note("Hiçbiri seçili değilse tüm türler gösterilir. Seçtiğin türlerde yeterli film yoksa yine tüm filmler gelir."))
        for (g in allGenres) {
            items.add(
                Row(
                    g,
                    "OK ile bu türü seç ya da kaldır.",
                    value = { if (g in prefs.genres) "✓" else "" },
                    action = {
                        val s = prefs.genres.toMutableSet()
                        if (!s.remove(g)) s.add(g)
                        prefs.genres = s
                    }
                )
            )
        }
        items
    }

    /** Every trailer choice in one place (they were on four pages). */
    private fun trailersPage() = Page(
        "Fragmanlar", R.drawable.ic_film,
        keys = listOf("trailerInApp", "trailerNative", "trailerRes", "heroTrailer", "heroTrailerSound")
    ) {
        listOf(
            Header("FRAGMAN SAYFASI"),
            toggle(
                "Fragmanlar LeXia'da oynasın",
                "Fragman YouTube uygulamasına geçmeden, tam ekran burada oynar. OK durdurur, sağ/sol 10 sn sarar. " +
                    "İzin vermeyen fragmanlar yine YouTube'da açılır. Kapalıyken her fragman YouTube'da açılır.",
                { prefs.trailerInApp }, { prefs.trailerInApp = it }
            ),
            toggle(
                "Fragmanlar YouTube çerçevesi olmadan oynasın",
                "Fragman doğrudan LeXia'nın oynatıcısında, YouTube'un yazıları ve önerileri olmadan oynar. " +
                    "Bir fragman açılmazsa sıradaki kendiliğinden başlar; YouTube hiçbirini açtırmazsa fragman bir süre YouTube'un gömülü oynatıcısında açılır. " +
                    "Fragmanlarda sorun görürsen kapat.",
                { prefs.trailerNative }, { prefs.trailerNative = it }
            ),
            choice(
                "Fragman kalitesi",
                "Bütün fragmanlar: ana ekran, ekran koruyucu ve fragman sayfası. 2K önerilir; 4K daha net ama TV'yi ve interneti yorar (fragman sayfasında HDR ekranda HDR de açılır). " +
                    "İnternet yavaşsa ya da fragman takılırsa 1080p seç. TV takılırsa kalite kendiliğinden bir basamak iner, 1080p'nin altına inmez. Filmleri etkilemez.",
                listOf(1080, 1440, 2160), listOf("1080p", "2K", "4K"),
                { prefs.trailerRes.coerceIn(1080, 2160).let { if (it in 1081..1440) 1440 else it } }, { prefs.trailerRes = it }
            ),
            Header("ARKADA FRAGMAN"),
            toggle(
                "Arkada fragman oynasın",
                "Ana ekranda, afişlerde, Keşfet vitrininde ve film sayfasında bir film birkaç saniye seçili kalınca görselinin yerine sessiz fragmanı oynar. Kapalıyken hiçbir yerde kendiliğinden fragman oynamaz. Hafif modda kapalıdır.",
                { prefs.heroTrailer }, { prefs.heroTrailer = it }
            ),
            toggle(
                "Ana ekran fragmanında ses",
                "Film birkaç saniye seçili kalınca fragmanın sesi yavaşça açılır; başka yere geçince yavaşça kısılır.",
                { prefs.heroTrailerSound }, { prefs.heroTrailerSound = it }
            ),
            Note("Ekran koruyucudaki fragmanların sesi: Ekran koruyucu ve uyku › Fragman sesi.")
        )
    }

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

    private fun noticesPage() = Page("Bildirimler", R.drawable.ic_bell, keys = listOf("noticeOff", "noticeOnlyMine", "noticeHidden", "noticePlatOff", "noticeShortcutsOff")) {
        val items = ArrayList<Item>()
        items.add(Note("Zildeki bildirimlerden istemediğini kapat. Kapalı türler zilde ve kırmızı noktada görünmez."))
        items.add(toggle("Yalnızca takip ettiklerim",
            "Listem, hatırlattığın filmler, izlediğin diziler ve platformların. Senin seçmediğin vizyon filmleri zile düşmez.",
            { prefs.noticeOnlyMine }, { prefs.noticeOnlyMine = it }))
        items.add(Row("Gizlediklerini geri getir",
            "Zilde gizlediğin ve temizlediğin bildirimler, kapattığın platformlar ve üstteki kısayollar geri gelir.",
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
        val kinds = listOf(
            Triple("new", "Yeni bölüm çıktı", "İzlediğin dizinin başlamadığın yeni bölümü çıkınca."),
            Triple("ep", "Yaklaşan bölümler", "Listem'deki ve düzenli izlediğin dizilerin yeni bölüm günleri."),
            Triple("season", "Yeni sezon geliyor", "İzlediğin bir dizinin yeni sezonu iki hafta içinde başlayacaksa."),
            Triple("trailer", "Yeni fragman çıktı", "Hatırlattığın ya da Listem'de çıkmasını beklediğin filme, izlediğin diziye yeni fragman gelince."),
            Triple("eptrailer", "Yeni bölüm fragmanı", "İzlediğin dizinin son bölümünü bitirince, sıradaki bölümün fragmanı."),
            Triple("rel", "Hatırlattığın filmler", "Hatırlat dediğin film vizyona girince."),
            Triple("soon", "Yakında vizyonda", "Önümüzdeki günlerde vizyona girecek filmler."),
            Triple("plat", "Platformlara yeni gelenler", "Seçtiğin platformlara son iki günde gelen yapımlar."),
            Triple("platsoon", "Yarın platformda", "Seçtiğin platformlara yarın gelecek diziler ve yeni sezonlar."),
            Triple("platrem", "Hatırlattığın platform yapımları", "Yakında'da Hatırlat dediğin yapım platforma geldiği gün."),
            Triple("now", "Listendeki yapım platforma geldi", "Listem'deki bir yapım seçtiğin bir platforma gelince."),
            Triple("ready", "Artık izlenebilir", "Listem'deki bir filmin ya da izlediğin dizinin yeni bölümünün kaynağı ilk kez bulununca."),
            Triple("dub", "Türkçe dublajı çıktı", "Listem'deki bir filme dublajlı kaynak gelince."),
            Triple("night", "Akşam planı", "Bu akşam izlemeyi planladığın filme kalan süre."),
            Triple("listold", "Listende bekleyenler", "Hafta sonu, Listem'de uzun süredir bekleyen bir film."),
            Triple("paused", "Ara verdiğin diziler", "Yarım bırakıp iki haftadır açmadığın bir dizi, ayda bir.")
        )
        for ((id, title, desc) in kinds) {
            items.add(toggle(title, desc, { id !in prefs.noticeOff }, { on ->
                prefs.noticeOff = if (on) prefs.noticeOff - id else prefs.noticeOff + id
            }))
        }
        items
    }

    private fun platformsPage() = Page("Platformlar", R.drawable.ic_tv, keys = listOf("platforms")) {
        val items = ArrayList<Item>()
        val names = try {
            // The film list as already read for Keşfet (kept in memory), not the whole file again.
            val (films, from) = ExploreActivity.parsed(applicationContext) ?: (emptyList<Pick>() to emptyMap())
            films.filter { "platforms" in (from[it.key] ?: emptySet()) }.map { it.provider }.filter { it.isNotEmpty() }.distinct()
                // The main platforms in Turkey every day, not only those with something new today.
                .let { (it + FIXED_PLATFORMS).distinct() }
        } catch (e: Exception) {
            emptyList()
        }
        items.add(Row("Bu ay platformlarda yeni", "Her platformda son çıkanlar; hepsi LeXia kaynaklarında izlenebilir.",
            chevron = true, action = { PlatformMonthActivity.open(this) }))
        items.add(Note("Ana ekrandaki filmler, ekran koruyucu, zildeki bildirimler ve hafta sonu rehberi seçtiğin " +
            "platformların yeni yapımlarını gösterir. Hiçbirini seçmezsen hepsi gelir; TV'nde uygulaması kurulu olanlar önde."))
        items.add(Header("PLATFORMLARIM"))
        if (names.isEmpty()) {
            items.add(Note("Bugünün listesi henüz gelmedi; birazdan tekrar bak."))
        }
        for (name in names.sorted()) {
            val installed = Apps.forPlatform(this, name) != null
            items.add(
                Row(
                    name,
                    if (installed) "Uygulaması bu TV'de kurulu. OK ile seç ya da kaldır." else "OK ile seç ya da kaldır.",
                    value = { if (name in prefs.platforms) "✓" else "" },
                    action = {
                        val set = prefs.platforms.toMutableSet()
                        if (!set.remove(name)) set.add(name)
                        prefs.platforms = set
                    }
                )
            )
        }
        items
    }

    private fun rowsPage() = Page("Satırlar", R.drawable.ic_list, keys = listOf("rowOrder", "hiddenRows", "rowsByHand")) {
        val items = ArrayList<Item>()
        items.add(Header("SIRALAMA"))
        items.add(Note("İlk satır uygulamaların hemen altında durur. Ana ekranda bir afişe basılı tutup “Satırı taşı” ile de yerini değiştirebilirsin. " +
            "Üç “Sana göre” satırının türleri Ayarlar › Ana ekran › Sevdiğin türler'den gelir; seçmezsen en çok beğendiğin türlerden ve her gün değişen türlerden seçilir. " +
            "Sırayı elle değiştirmediysen, son izlediklerinin çoğu diziyse “Top 10 dizi” “Top 10 film”in üstüne geçer. " +
            "“Bugün yaş günü” yıllar önce tam bugün gösterime girmiş bilinen filmleri yaşlarıyla gösterir; o gün en az 3 film yoksa görünmez."))
        val order = prefs.rowOrder
        // What the owner really opens from each row (last 30 days); the order changes only here, on request.
        val use = Taste.rowUse(this)
        order.forEachIndexed { i, id ->
            val name = rowName(id)
            val n = use?.get(id) ?: 0
            items.add(
                Row(
                    "${i + 1}.  $name",
                    (if (use != null) (if (n > 0) "Son 30 günde buradan $n kez açtın. " else "Son 30 günde buradan açmadın. ") else "") +
                        "OK ile yukarı ya da aşağı taşı, gizle veya göster.",
                    value = { if (id in prefs.hiddenRows) "Gizli" else "Görünür" },
                    action = { editRow(id, i, order.size) }
                )
            )
        }
        // Below the rows, so the row menu keeps its focus place.
        if (use != null) {
            items.add(Header("KULLANIMIN"))
            val byUse = Taste.byUse(order, use, prefs.hiddenRows)
            if (byUse != order) items.add(Row("Kullanımıma göre sırala", "En çok film açtığın satırlar üste gelir; gizli satırlar en altta kalır. Sonra yine elle değiştirebilirsin.",
                chevron = true, action = { prefs.rowOrder = byUse; render(1, false) }))
            val unused = order.filter { it !in prefs.hiddenRows && (use[it] ?: 0) == 0 && it != "list" && it != "cont" }
            if (unused.isNotEmpty()) items.add(Note("Son 30 günde hiç açmadığın satırlar: " + unused.joinToString(", ") { rowName(it) } + ". İstersen gizleyebilirsin."))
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
        return if (genre != null) "Sana göre: $genre" else Prefs.ROWS[id] ?: id
    }

    /** Menu for one row on the rows page; keeps focus on that row after moving it. */
    private fun editRow(id: String, index: Int, count: Int) {
        val name = rowName(id)
        val options = ArrayList<Pair<String, () -> Int>>()
        if (index > 0) options.add("Yukarı taşı" to { prefs.moveRow(id, -1); index - 1 })
        if (index < count - 1) options.add("Aşağı taşı" to { prefs.moveRow(id, 1); index + 1 })
        options.add((if (id in prefs.hiddenRows) "Göster" else "Gizle") to { prefs.toggleRow(id); index })
        Dialogs.choose(this, name, options.map { it.first }) { k ->
            val at = options[k].second()
            // The note above the rows is focusable too, so rows start at 1.
            render(at + 1, false)
        }
    }

    private fun appsPage() = Page(
        "Uygulamalar ve kumanda", R.drawable.ic_apps,
        keys = listOf("recent", "appSort", "startApp", "order", "hidden", "fav", "knownTv", "appsSide", "bootOpen", "keyRed", "keyGreen", "keyYellow", "keyBlue")
    ) {
        val pm = packageManager
        val items = ArrayList<Item>()
        items.add(Header("DÜZEN"))
        items.add(
            choice(
                "Uygulamaların yeri",
                "Filmin altında: ana ekranda bir satır. Solda gizli: ekranda yalnızca film ve satırlar kalır; " +
                    "kumandada en soldayken bir kez daha sola basınca uygulamalar soldan açılır.",
                listOf(false, true), listOf("Filmin altında", "Solda gizli"),
                { prefs.appsSide }, { prefs.appsSide = it }
            )
        )
        items.add(
            choice(
                "Sıralama",
                "Benim sıram: senin dizdiğin gibi. Son kullanılan önde: en son açtıkların başta. Saate göre: o saatlerde " +
                    "en çok açtıkların başa gelir; akşam film uygulaması, sabah haberler gibi. Kullandıkça öğrenir.",
                listOf("manual", "recent", "time"), listOf("Benim sıram", "Son kullanılan önde", "Saate göre"),
                { prefs.appSort }, { prefs.appSort = it }
            )
        )
        items.add(
            Row(
                "TV açılınca başlat",
                "TV açıldığında doğrudan bu uygulama başlar; ana ekran bir tuş uzakta kalır.",
                value = {
                    val k = prefs.startApp
                    if (k.isEmpty()) "Yok" else Apps.all(this).firstOrNull { it.key == k }?.label ?: "Yok"
                },
                action = { chooseStartApp() }
            )
        )
        items.add(
            toggle(
                "TV açılınca LeXia açılsın",
                "Bazı kutular (özellikle uydu alıcılı olanlar) her açılışta kendi ana ekranını getirir. " +
                    "Açıkken LeXia, TV açıldıktan birkaç saniye sonra kendini öne getirir. " +
                    "Kapalıyken TV açılınca yayında kalır; LeXia Ana Sayfa tuşuyla açılır.",
                { prefs.bootOpen }, { prefs.bootOpen = it }
            )
        )
        items.add(
            Row(
                "Sıralamayı sıfırla",
                "Uygulamalar alfabetik sıraya döner.",
                action = {
                    prefs.order = emptyList()
                    Glass.toast(this, "Sıralama sıfırlandı")
                }
            )
        )
        // The remote's colour keys (they had a page of their own).
        val keyActions = listOf("night", "bell", "history", "resume", "explore", "search", "apps", "calendar", "none")
        val keyNames = listOf("Sinema Gecesi", "Bildirimler", "Kütüphanem", "Yarım kalanlar", "Keşfet", "Arama", "Uygulamalar", "Takvim", "Hiçbiri")
        items.add(Header("RENKLİ TUŞLAR"))
        items.add(Note("Ana ekranda kumandanın renkli tuşlarına basınca seçtiğin yer hemen açılır."))
        for ((color, name) in listOf("red" to "Kırmızı tuş", "green" to "Yeşil tuş", "yellow" to "Sarı tuş", "blue" to "Mavi tuş")) {
            items.add(choice(name, "", keyActions, keyNames, { prefs.colorKey(color) }, { prefs.setColorKey(color, it) }))
        }
        items.add(Header("ANA EKRANDAKİ UYGULAMALAR"))
        val all = Apps.all(this).sortedBy { it.label.lowercase() }
        Apps.favorites(prefs, all)
        for (a in all) {
            items.add(
                Row(
                    a.label,
                    "OK ile ana ekrana ekle ya da çıkar." +
                        (if (a.tv) "" else " Bu, TV için yapılmamış bir uygulama; kumandayla kullanımı zor olabilir."),
                    icon = try { a.info.loadIcon(pm) } catch (e: Exception) { null },
                    value = { if (a.key in (prefs.favorites ?: emptySet())) "Ana ekranda" else "—" },
                    action = { prefs.toggleFavorite(a.key) }
                )
            )
        }
        items
    }

    private fun sleepPage() = Page(
        "Ekran koruyucu ve uyku", R.drawable.ic_moon,
        keys = listOf("saverMin", "saverStyle", "saverContent", "saverSound", "saverSec", "saverClock", "saverWeather", "saverHold", "nightSleep"),
        preview = "saver"
    ) {
        listOf(
            Header("EKRAN KORUYUCU"),
            Row(
                "Şimdi önizle",
                "Ekran koruyucu hemen başlar; nasıl göründüğünü beklemeden gör. Kumandada bir tuşa basınca kapanır.",
                chevron = true,
                action = { previewSaver() }
            ),
            choice(
                "Başlama süresi", "Bu kadar süre tuşa basılmazsa yazılar kaybolur, filmler ve saat tam ekran akar.",
                listOf(1, 2, 5, 10, 0), listOf("1 dk", "2 dk", "5 dk", "10 dk", "Kapalı"),
                { prefs.saverMin }, { prefs.saverMin = it }
            ),
            choice(
                "Görünüm",
                "Fragman maratonu: filmlerin fragmanları sırayla, tam ekran oynar (sesi: Fragman sesi); köşede filmin küçük logosu. " +
                    "Yarım saat sonra resimlere döner. Dönüşümlü: birkaç fragman, sonra birkaç film resmi, sonra yine fragman; " +
                    "3 saat sonra resimlerde kalır. Resimler: filmlerin resimleri yavaşça akar, saat ve bilgileriyle. " +
                    "Hafif modda her zaman resimler.",
                listOf("trailers", "mix", "stills"), listOf("Fragman maratonu", "Dönüşümlü", "Resimler"),
                { prefs.saverStyle }, { prefs.saverStyle = it }
            ),
            choice(
                "Fragman sesi",
                "Ses tuşuyla: fragmanlar sessiz başlar. Ses+ fragmanın sesini getirir, Ses− götürür; TV'nin sesi değişmez. " +
                    "Bir kez açtıysan sonraki fragmanlar da sesli; koruyucu bitince yine sessiz. Fragmanın sesi açıkken Ses+ " +
                    "ve sessizken Ses− TV'nin sesini her zamanki gibi değiştirir. Açık: fragmanlar hep sesli, kısık başlar. " +
                    "Ses tuşları koruyucuyu kapatmaz; kapatmak için OK ya da Geri.",
                listOf(1, 0, 2), listOf("Ses tuşuyla", "Kapalı", "Açık"),
                { prefs.saverSound }, { prefs.saverSound = it }
            ),
            choice(
                "İçerik",
                "Karışık: sinemadaki ve yakında vizyona girecek filmler, aralarında “Sinema tarihinde bugün” " +
                    "(yıllar önce tam bugün gösterime girmiş bir film) ve platformlara yeni gelenler.",
                listOf("mix", "cinema", "platform", "history", "picks"),
                listOf("Karışık", "Sinema köşesi", "Platformlarda yeni", "Sinema tarihinde bugün", "Günün filmleri"),
                { prefs.saverContent }, { prefs.saverContent = it }
            ),
            choice(
                "Film değişim hızı", "Ekran koruyucuda her film ekranda ne kadar kalsın.",
                listOf(10, 20, 30, 60), listOf("10 sn", "20 sn", "30 sn", "1 dk"),
                { prefs.saverSec }, { prefs.saverSec = it }
            ),
            choice(
                "Saat", "Ekran koruyucudaki saatin büyüklüğü; istersen gizle.",
                listOf(2, 1, 0), listOf("Büyük", "Normal", "Gizli"),
                { prefs.saverClock }, { prefs.saverClock = it }
            ),
            toggle(
                "Hava durumu",
                "Saatin yanında hava ikonu ve derece. Görünüm › Hava durumu açıkken gösterilir.",
                { prefs.saverWeather }, { prefs.saverWeather = it }
            ),
            choice(
                "Açık kalma süresi",
                "Ekran koruyucu başladıktan sonra bu süre boyunca TV'nin kendi ekran koruyucusu (Google görselleri) araya girmez. " +
                    "Süre dolunca TV kendi ekran koruyucusuna ve uyku ayarına döner. “Kumandaya basılana kadar” seçilirse " +
                    "filmler sen tuşa basana kadar akar; TV kendiliğinden uykuya geçmez.",
                listOf(15, 30, 60, 120, -1, 0),
                listOf("15 dk", "30 dk", "1 saat", "2 saat", "Kumandaya basılana kadar", "TV ayarına bırak"),
                { prefs.saverHoldMin }, { prefs.saverHoldMin = it }
            ),
            Header("UYKU"),
            Row(
                "Uyku zamanlayıcısı",
                "Süre dolunca TV uykuya geçer. Bir dakika önce ekranda uyarı çıkar; o sırada kumandada bir tuşa basarsan 30 dakika ertelenir.",
                value = {
                    when {
                        Sleep.minutesLeft > 0 -> "Kapanış ${Sleep.endsText(prefs.clock24)}  ·  ${Sleep.minutesLeft} dk kaldı"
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
                "Unutsan bile TV her gece bu saatte uykuya geçer. Bir dakika önce uyarı çıkar; bir tuşa basarsan 30 dakika ertelenir.",
                listOf(-1, 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 0, 30, 60, 90, 120),
                listOf(-1, 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 0, 30, 60, 90, 120).map { NightSleep.label(it) },
                { prefs.nightSleep }, { prefs.nightSleep = it }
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

    private fun safetyPage() = Page("Güvenlik", R.drawable.ic_lock) {
        listOf(
            Header("AYAR KİLİDİ"),
            Row(
                "PIN",
                "PIN koyunca ayarlara girmek ve uygulama silmek için PIN sorulur.",
                value = { if (prefs.pin.isEmpty()) "Yok" else "Açık" },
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
                                    Glass.toast(this, "PIN'ler uyuşmadı")
                                }
                                refreshValues()
                            }
                        }
                    } else {
                        Dialogs.confirm(this, "PIN kaldırılsın mı?", "Ayarlar kilitsiz kalır.") {
                            prefs.pin = ""
                            refreshValues()
                        }
                    }
                }
            )
        )
    }

    private fun testDns() {
        Glass.toast(this, "Deneniyor…")
        Thread {
            val ms = com.nuvio.tv.LeXiaDns.test()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                Glass.toast(this, if (ms == null) "Adres bulunamadı · internet bağlantını kontrol et" else "Bağlantı çalışıyor · $ms ms", long = true)
            }
        }.start()
    }

    private fun carePage() = Page("Hız ve bakım", R.drawable.ic_build, keys = listOf("lite", "warmPictures", "dnsMode"), reset = { com.nuvio.tv.LeXiaDns.mode = 0 }) {
        listOf(
            Header("HIZ"),
            toggle(
                "Hafif mod",
                "Yavaş TV'ler için: eğilme, ışık süpürmesi, bulanık cam, yavaş yakınlaşma ve yağmur/kar kapanır. Ekran daha akıcı olur.",
                { prefs.lite }, { prefs.lite = it }
            ),
            // The light mode this TV turned on by itself (crashes, a heavy home screen) was not seen
            // anywhere (TV, 17 Aralık: the screensaver showed only posters).
            Row(
                "Kendiliğinden hafif mod",
                "Ana ekran iki kez kapanır ya da ağır açılırsa LeXia kendini hafifletir. OK ile kapatılır, ölçüm baştan başlar.",
                value = {
                    when {
                        Guard.fragile(this, "MainActivity") -> "Açık · ana ekran kapandı"
                        Smooth.slow(this, "MainActivity") -> "Açık · ana ekran ağır"
                        else -> "Kapalı"
                    }
                },
                action = {
                    Guard.forgivePages(this)
                    Smooth.forget(this)
                    Glass.toast(this, "Kendiliğinden hafif mod kapatıldı")
                    render(focusedRow(), false)
                }
            ),
            toggle(
                "Gece önceden hazırlık",
                "TV boştayken (ekran koruyucu açıkken) günün listelerinin afişleri önceden indirilir; sabah ana ekran ve Keşfet anında dolar. Günde yaklaşık 5–10 MB.",
                { prefs.warmPictures }, { prefs.warmPictures = it }
            ),
            Header("AÇILIŞ SÜRELERİ"),
            Note("Bu TV'de ölçülen son 10 açılış. Bir şey yavaş geliyorsa bu bölümün fotoğrafını göndermen yeter."),
        ) + Timings.names.map { (kind, name) ->
            Row(name, Timings.line(this, kind).ifEmpty { "Henüz ölçülmedi" })
        } + listOf(
            Row("Ölçümleri sıfırla", "Süreler baştan ölçülür; ayarların değişmez.", action = {
                Timings.clear(this)
                Glass.toast(this, "Ölçümler sıfırlandı")
                render(focusedRow(), false)
            }),
            Header("BAĞLANTI"),
            Row(
                "Engelli adreslere eriş",
                "İnternet sağlayıcın bazı kaynak sitelerini, kanal listesini ya da yayın adreslerini engelliyorsa adresler Cloudflare'e ya da Google'a şifreli sorulur; engel aşılır. Yanıt gelmezse TV'nin kendi ayarı kullanılır, internet kesilmez.",
                choices = listOf("Kapalı", "Cloudflare", "Google"),
                selected = { prefs.dnsMode.coerceIn(0, 2) },
                pick = { prefs.dnsMode = it; com.nuvio.tv.LeXiaDns.mode = it }
            ),
            Row(
                "Bağlantıyı dene",
                "Seçili ayarla bir adres bulunur; ne kadar sürdüğü yazılır.",
                action = { testDns() }
            ),
            Header("LİSTELERİN"),
            Row("İzlenen içerikler", "Tamamlanan film ve bölümler izlenenler listesine kaydedilir.", chevron = true, value = { "${prefs.watched.size} içerik" }, action = { WatchHistoryActivity.open(this, "done") }),
            Row("Listem", "Daha sonra izlemek üzere kaydettiğin içerikler.", chevron = true, value = { "${prefs.watchlist.size} içerik" }, action = { WatchHistoryActivity.open(this, "list") }),
            Row("Son baktıkların", "Son açtığın film ve diziler.", chevron = true, value = { "${prefs.recent.size} içerik" }, action = { WatchHistoryActivity.open(this, "recent") }),
            Row("Hatırlatmalar", "Vizyon veya yayın tarihi için eklediğin hatırlatmalar.", chevron = true, value = { "${prefs.allReminders.size} içerik" }, action = { WatchHistoryActivity.open(this, "remind") }),
            Header("LİSTE YEDEĞİ"),
            Row(
                "Listemi yedekle",
                "Listem, kendi listelerin, takip ettiklerin, izlediklerin, beğendiklerin, hatırlatmaların ve LeXia'nın öğrendikleri (zevkin, iyi çalışan siteler) bir kodla saklanır. Yeni TV'de ya da sıfırladıktan sonra kodu gir, hepsi geri gelsin. İsim ya da hesap yok; yedek şifreli, kodu bilmeyen içini göremez. LeXia 3 ay hiç açılmazsa yedek silinir; TV'yi kullandıkça yedeğin kendiliğinden yenilenir.",
                value = { Backup.code(this) ?: "Kapalı" },
                action = { backupNow() }
            ),
            Row(
                "Yedekten geri yükle",
                "Başka bir TV'deki ya da önceki kurulumdaki kodu gir. Hepsini ya da yalnızca kaynakları (eklentiler, depolar) getirebilirsin; yalnızca kaynaklar başka birinin TV'si için.",
                action = { backupRestore() }
            ),
            Row(
                "Yedeği sil",
                "İnternetteki yedek silinir ve bu TV yedeklemeyi bırakır. Bu TV'deki listelerin yerinde kalır.",
                value = { if (Backup.code(this) == null) "" else "Sil" },
                action = { backupDelete() }
            ),
            Header("BAKIM"),
            Row(
                "Önbelleği temizle",
                "İndirilen film görsellerini ve geçici dosyaları siler; ana ekran onları yeniden indirir.",
                action = {
                    var freed = 0L
                    cacheDir.walkBottomUp().forEach {
                        if (it != cacheDir) {
                            if (it.isFile) freed += it.length()
                            it.delete()
                        }
                    }
                    Cache.clearRequested = true
                    Glass.toast(this, "Temizlendi (${freed / 1024} KB)")
                }
            ),
            Row(
                "Ayarları sıfırla",
                "Sıralama, Listem, PIN ve tüm tercihler ilk hâline döner.",
                action = {
                    Dialogs.confirm(this, "Her şey sıfırlansın mı?", "Bu işlem geri alınamaz.") {
                        prefs.reset()
                        Sleep.cancel()
                        Cache.clearRequested = true
                        Glass.toast(this, "Ayarlar sıfırlandı")
                        render(0, true)
                    }
                }
            ),
            Header("KALDIRMA"),
            Row(
                "LeXia'yı kaldır",
                "TV ana ekransız kalmasın diye önce TV'nin kendi ana ekranı seçilir, sonra LeXia kaldırılır.",
                value = { if (isDefault()) "1. adım: ana ekran" else "Kaldır" },
                action = { uninstallSteps() }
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
        val last = if (at == 0L) "Henüz gönderilmedi" else "Son yedek: " + java.text.SimpleDateFormat("d MMMM HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date(at))
        Dialogs.list(
            this, code, listOf("Tamam" to "", "Şimdi yedekle" to last),
            subtitle = "Bu kodu bir yere yaz; başka bir TV'de “Yedekten geri yükle”ye girince listelerin, takip ettiklerin, kaldığın yerler, izlediklerin ve kaynak depoların geri gelir. LeXia 3 ay hiç açılmazsa yedek silinir.",
            icon = R.drawable.ic_list
        ) { i ->
            if (i == 1) Thread {
                val ok = Backup.upload(this)
                runOnUiThread { Glass.toast(this, if (ok) "Yedeklendi" else "Yedeklenemedi; internet bağlantısını kontrol et") }
            }.start()
        }
    }

    private fun backupRestore() {
        Dialogs.input(this, "Yedek kodu (LX-XXXX-XXXX)", "") { raw ->
            val code = Backup.normalize(raw)
            if (code == null) {
                Glass.toast(this, "Kod LX ile başlar ve 8 harf/rakamdan oluşur", long = true)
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
                    val ok = if (which == 0) Backup.restoreSources(this, code) else Backup.restoreNow(this, code)
                    runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                        val done = if (which == 0) "Kaynaklar geldi" else "Listelerin geri geldi"
                        Glass.toast(this, if (ok) done else "Bu kodla yedek bulunamadı (kod yanlış ya da 3 ay kullanılmadığı için silinmiş)", long = true)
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
        ).map { (kind, name) -> b(R.drawable.ic_q_wave, name.first, name.second, QualityBadges.Tint.ORANGE, tv.sound.plays(kind)) }
        return listOf(picture, sound)
    }

    private fun aboutPage() = Page("Hakkında", R.drawable.ic_info) {
        listOf(
            Header("LEXIA LAUNCHER"),
            Row(
                "Yüklü sürüm",
                if (prefs.tester) "Bu TV test cihazı: yeni sürümler herkesten önce gelir. Kapatmak için OK'e 7 kez bas."
                else "TV'de kurulu olan sürüm.",
                value = { "#${BuildConfig.BUILD_NO}" + if (prefs.tester) "  ·  Test cihazı" else "" },
                action = { versionTap() }
            ),
            Row("Film listesi", "Günün filmleri her sabah yenilenir.", value = { dayText(prefs.pickDate) }),
            TvAbility.of(this).let { tv ->
                Row(
                    "Bu TV",
                    "Soluk olanları bu TV gösteremez ya da çalamaz; kaynak listesi onları sona alır.",
                    badges = tvBadges(tv)
                )
            },
            Row(
                "En yeni sürüm",
                "Yayındaki en yeni sürüm. Yeni bir sürüm varsa OK ile kurulur.",
                value = {
                    when {
                        Updater.readyForHome && updateState != "Kuruluyor…" -> "${Updater.READY_TEXT}  ·  Şimdi kur"
                        // While downloading/installing (or after a failure) show the progress here too.
                        Updater.busy && updateState.isEmpty() -> Updater.status.ifEmpty { "İndiriliyor…" }
                        Updater.busy || updateState in listOf("Kuruluyor…", "Tekrar dene", "Bağlantı yok") -> updateState
                        Updater.latest <= 0 -> "—"
                        Updater.available -> "#${Updater.latest}  ·  Yeni, kur"
                        else -> "#${Updater.latest}  ·  Güncel"
                    }
                },
                action = { update() }
            ),
            Row(
                "Kurulum sihirbazı",
                // Done once on this TV: not started again by mistake (TV, 25 Kasım: hard to leave).
                if (prefs.setupDone) "Kurulum bu TV'de yapıldı; ayarlar bu sayfada değiştirilebilir."
                else "İlk açılıştaki adım adım kurulumu başlatır.",
                chevron = !prefs.setupDone,
                action = {
                    if (prefs.setupDone) {
                        Glass.toast(this, "Kurulum zaten yapıldı")
                    } else {
                        prefs.setupStarted = false
                        startActivity(Intent(this, SetupActivity::class.java))
                    }
                }
            ),
            Row(
                "Son hata",
                "Uygulama bir kez kapandıysa nedeni burada saklanır. OK ile göster.",
                value = {
                    val f = App.crashFile(this)
                    if (f.exists()) f.readLines().firstOrNull()?.substringBefore("  ·") ?: "Var"
                    else if (java.io.File(filesDir, "last_background_fault.txt").exists()) "Arka planda, kapanmadı"
                    else if (WithheldRecord.exists(this)) "Kaynak açılmadı" else "Yok"
                },
                action = { showCrash() }
            ),
            Note("© 2026 LeXia Launcher. Tüm hakları saklıdır; uygulama ve tasarımı izinsiz kopyalanamaz, değiştirilip dağıtılamaz.\n" +
                "Film bilgileri ve görseller TMDB'den, puanlar IMDb'den alınır. Yazı tipi: Inter (SIL Open Font License).")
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
        stack[stack.size - 1] = aboutPage()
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

    private fun helpPage() = Page("Ana ekran kurulumu", R.drawable.ic_tv) {
        val ip = localIp() ?: "<TV-IP>"
        listOf(
            Row(
                "Varsayılan yapmayı dene",
                "Cihaz izin veriyorsa LeXia hemen varsayılan ana ekran olur.",
                value = { if (isDefault()) "Bu launcher" else "" },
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
        if (stack.isNotEmpty() && stack.last().iconRes != R.drawable.ic_tv) push(helpPage())
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        refreshValues()
        if (requestCode == 7 && !isDefault()) {
            Glass.toast(this, "Ayarlanamadı. Kurulum adımlarını izle.", long = true)
            if (stack.isNotEmpty() && stack.last().iconRes != R.drawable.ic_tv) push(helpPage())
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
                    .sortedBy { it.name.lowercase(java.util.Locale.forLanguageTag("tr-TR")) }
                sourcesCount = "$count kurulu"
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
    }
}
