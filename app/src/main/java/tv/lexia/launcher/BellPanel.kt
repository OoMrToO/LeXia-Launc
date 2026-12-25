package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/**
 * Bildirimler (kullanıcı, 25 Aralık: "Bu fikir çok iyi hepsi"): one sentence on top, three boxes that open a preview
 * under them, then what is new. The remote starts on the newest; the chosen card grows to the panel's width, says where
 * the series was left and "İzle", and lends the panel its picture's light. Everything it shows was gathered before
 * ([list], [BellBoxes]); what changed meanwhile comes in on its own ([take]).
 */
internal class BellPanel(private val a: Activity, private val ui: Ui, private val prefs: Prefs, private var list: List<Notice>, private val host: Host) {
    /** What the home screen does for it. */
    interface Host {
        /** Closes the panel for a page that opens; [then] opens it. */
        fun leave(then: () -> Unit)
        /** OK held down on [n]; [done] after something was chosen. */
        fun menu(n: Notice, done: () -> Unit)
        fun hide(which: List<Notice>)
        /** Something changed here: count again, away from the screen, and tell [take]. */
        fun changed()
        fun open(p: Pick)
        fun app(platform: String): AppEntry?
        fun launch(app: AppEntry)
    }

    val layer = FrameLayout(a)
    /** What the remote starts on. */
    val first: View? get() = start
    private var start: View? = null

    private val panel = FrameLayout(a)
    private val base = Color.argb(ui.panelAlpha(), 0x1B, 0x1B, 0x20)
    private val round = ui.uf(36)
    private val rim = LiquidGlass(0, 0f, maxOf(1f, ui.uf(2)), floatArrayOf(round, round, 0f, 0f, 0f, 0f, round, round))
    private val lights = List(2) { ImageView(a) }
    private val summary = ui.text("", 20, C.TEXT2, 500)
    private val clear = ui.pill("Temizle", 56, 21)
    private val boxes = ui.hbox()
    private val preview = FrameLayout(a)
    private val clip = FrameLayout(a)
    private val box = ui.vbox()
    private val page = Page()
    /** What had been read when it was opened: the rest carries the pink mark. */
    private val before = NoticeLog.read(prefs.noticeSeenAt)
    private val opened: Boolean get() = layer.parent != null

    /** The page of notices: with a group's first one its heading is shown too. */
    private inner class Page : GlidePage(a) {
        override val reads get() = false
        public override fun place(rect: Rect): Int {
            val at = (0 until box.childCount).firstOrNull { box.getChildAt(it).let { v -> rect.centerY() - box.top in v.top..v.bottom } } ?: return super.place(rect)
            val head = box.getChildAt(at - 1)?.takeIf { it.tag == HEAD } ?: return super.place(rect)
            return super.place(Rect(rect.left, box.top + head.top, rect.right, rect.bottom))
        }

        fun show(v: View) {
            if (!v.isAttachedToWindow || v.parent == null) return
            val r = Rect(0, 0, v.width, v.height)
            offsetDescendantRectToMyCoords(v, r)
            glideTo(place(r))
        }
    }

    private fun build() {
        layer.setBackgroundColor(Color.argb(ui.dimAlpha(), 0, 0, 0))
        layer.isClickable = true
        panel.background = GradientDrawable().apply {
            setColor(base)
            cornerRadii = floatArrayOf(round, round, 0f, 0f, 0f, 0f, round, round)
        }
        panel.foreground = rim
        panel.elevation = ui.uf(40)
        panel.clipToOutline = true
        panel.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width + round.toInt(), v.height, round)
        }
        light()
        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        col.setPadding(0, ui.u(62), 0, 0)
        panel.addView(col, ui.fl(ui.match, ui.match))

        val head = ui.hbox()
        head.gravity = Gravity.CENTER_VERTICAL
        head.clipChildren = false
        head.clipToPadding = false
        head.addView(ui.text("Bildirimler", 44, C.TEXT, 700), ui.ll(0, ui.wrap, weight = 1f))
        head.addView(clear, ui.ll(ui.wrap, ui.u(56)))
        clear.setOnClickListener { wipe() }
        col.addView(head, ui.ll(ui.match, ui.wrap, left = SIDE, right = SIDE))
        summary.maxLines = 2
        summary.ellipsize = TextUtils.TruncateAt.END
        col.addView(summary, ui.ll(ui.match, ui.wrap, left = SIDE + 2, right = SIDE, top = 4))

        boxes.clipChildren = false
        boxes.clipToPadding = false
        col.addView(boxes, ui.ll(ui.match, ui.u(150), left = SIDE, right = SIDE, top = 24))
        preview.visibility = View.GONE
        preview.background = ui.round(Color.argb(30, 255, 255, 255), 24)
        preview.clipToOutline = true
        col.addView(preview, ui.ll(ui.match, ui.u(PREVIEW), left = SIDE, right = SIDE, top = PREVIEW_AIR))

        page.isVerticalScrollBarEnabled = false
        page.overScrollMode = View.OVER_SCROLL_NEVER
        box.clipChildren = false
        box.clipToPadding = false
        box.setPadding(0, ui.u(10), 0, ui.u(34))
        page.addView(box)
        // What scrolls up is cut at the list's own top, never over the boxes and the title (TV photo, 24 Kasım).
        clip.addView(page, ui.fl(ui.match, ui.match))
        col.addView(clip, ui.ll(ui.match, 0, top = 12, weight = 1f))
        layer.addView(panel, ui.fl(ui.u(WIDE), ui.match, Gravity.END))

        fillBoxes()
        fill(true)
        read()
    }

    /** It comes in from the side; what may be old is counted again behind it. */
    fun came() {
        panel.translationX = ui.uf(WIDE)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
        host.changed()
        Perf.later("bellboxes") {
            val fresh = BellBoxes.gather(a.applicationContext)
            a.runOnUiThread { if (opened) take(fresh) }
        }
    }

    // ---------- The light behind ----------

    private var lit: Bitmap? = null
    private var lamp = 0

    private fun light() {
        val room = FrameLayout(a)
        for (v in lights) {
            v.scaleType = ImageView.ScaleType.FIT_XY
            v.alpha = 0f
            room.addView(v, ui.fl(ui.match, ui.match))
        }
        val solid = Color.argb(255, 0x1B, 0x1B, 0x20)
        val shade = View(a)
        shade.background = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Color.argb(96, 0x14, 0x14, 0x19), Color.argb(150, 0x18, 0x18, 0x1D), solid)
        shade.alpha = 0f
        room.addView(shade, ui.fl(ui.match, ui.match))
        room.tag = shade
        panel.addView(room, ui.fl(ui.match, ui.u(620), Gravity.TOP))
    }

    /** The panel takes the light of [b], a small melted picture; none: it goes back to plain. */
    private fun shine(b: Bitmap?) {
        rim.sweep(Fx.lastDir)
        if (Fx.lite || b === lit) return
        lit = b
        val shade = (lights[0].parent as View).tag as View
        val old = lights[lamp]
        if (b != null) {
            lamp = 1 - lamp
            val v = lights[lamp]
            v.setImageDrawable(BitmapDrawable(a.resources, b).apply { isFilterBitmap = true })
            v.animate().alpha(1f).setDuration(LIGHT_MS).start()
            shade.animate().alpha(1f).setDuration(LIGHT_MS).start()
        } else shade.animate().alpha(0f).setDuration(LIGHT_MS).start()
        old.animate().alpha(0f).setDuration(LIGHT_MS).start()
    }

    /** What a picture gives the panel once it has come: made small and soft away from the screen. */
    private inner class Glow(private val on: () -> Boolean) {
        private var soft: Bitmap? = null
        fun of(img: ImageView) {
            val b = Img.bitmapOf(img) ?: return
            if (Fx.lite) return
            Perf.later("bellglow:${System.identityHashCode(b)}") {
                val s = Fx.blurred(b, scale = maxOf(4, b.width / 26), passes = 3)
                a.runOnUiThread { soft = s; if (opened && on()) shine(s) }
            }
        }
        fun chosen() { soft?.let(::shine) }
    }

    // ---------- The three boxes ----------

    private class Tile(val id: String, val view: FrameLayout, val pic: ImageView, val line: TextView, val glow: Glow, val open: () -> Unit) { var shown = ""; val size = line.textSize }
    private val tiles = ArrayList<Tile>()
    private var last: Tile? = null
    private var data: BellBoxes? = BellBoxes.now

    private fun fillBoxes() {
        val off = prefs.noticeShortcutsOff
        if (!Remote.isOff("calendar") && "calendar" !in off) tile("calendar", "Takvim", R.drawable.ic_calendar) { CalendarActivity.open(a) }
        if (!Remote.isOff("weekend") && "weekend" !in off) tile("weekend", "Hafta sonu", R.drawable.ic_film) { WeekendActivity.open(a) }
        if ("month" !in off) tile("month", "Platformlar", R.drawable.ic_tv) { PlatformMonthActivity.open(a) }
        boxes.visibility = if (tiles.isEmpty()) View.GONE else View.VISIBLE
        tell()
    }

    private fun tile(id: String, name: String, icon: Int, open: () -> Unit) {
        val v = FrameLayout(a)
        v.background = ui.gradient(GradientDrawable.Orientation.TL_BR, Color.rgb(58, 60, 70), Color.rgb(30, 31, 37), radius = 22)
        v.clipToOutline = true
        v.contentDescription = name
        val pic = ImageView(a)
        pic.scaleType = ImageView.ScaleType.CENTER_CROP
        v.addView(pic, ui.fl(ui.match, ui.match))
        val shade = View(a)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(232, 8, 8, 12), Color.argb(130, 8, 8, 12), Color.argb(26, 0, 0, 0))
        v.addView(shade, ui.fl(ui.match, ui.match))
        val sign = if (id == "calendar") leaf() else ImageView(a).also {
            it.setImageResource(icon)
            it.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            it.background = ui.round(Color.argb(140, 10, 10, 14), 21)
            it.setPadding(ui.u(10), ui.u(10), ui.u(10), ui.u(10))
        }
        val sp = ui.fl(if (id == "calendar") ui.u(50) else ui.u(42), if (id == "calendar") ui.u(54) else ui.u(42))
        sp.setMargins(ui.u(12), ui.u(12), 0, 0)
        v.addView(sign, sp)
        val words = ui.vbox()
        val t = ui.text(name, 20, C.TEXT, 700)
        t.maxLines = 1
        val line = ui.text("", 16, Color.argb(215, 255, 255, 255), 500)
        line.maxLines = 1
        line.ellipsize = TextUtils.TruncateAt.END
        words.addView(t)
        words.addView(line)
        val wp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
        wp.setMargins(ui.u(14), 0, ui.u(8), ui.u(11))
        v.addView(words, wp)
        v.isFocusable = true
        v.isClickable = true
        val tile = Tile(id, v, pic, line, Glow { v.isFocused }) { host.leave(open) }
        v.setOnClickListener { tile.open() }
        v.setOnLongClickListener { put(tile, name); true }
        v.setOnFocusChangeListener { _, f ->
            v.foreground = if (f) ui.round(Color.TRANSPARENT, 22, 4, Color.WHITE) else null
            ui.lift(v, f, D.GROW_CARD, 14)
            if (f) {
                last = tile
                tile.glow.chosen()
                peek(tile)
            } else v.post { if (opened && tiles.none { it.view.isFocused }) peek(null) }
        }
        v.setOnKeyListener { _, code, e ->
            // Down goes to where the list begins, whichever box it is over.
            val to = if (code == KeyEvent.KEYCODE_DPAD_DOWN) items.firstOrNull() else null
            if (to != null && e.action == KeyEvent.ACTION_DOWN) { Motion.key(); to.view.requestFocus() }
            to != null
        }
        boxes.addView(v, ui.ll(0, ui.match, left = if (tiles.isEmpty()) 0 else 18, weight = 1f))
        tiles.add(tile)
    }

    /** Today's leaf of a calendar. */
    private fun leaf(): View {
        val c = Calendar.getInstance()
        val v = ui.vbox()
        v.background = ui.round(Color.WHITE, 12)
        v.clipToOutline = true
        val day = ui.text(shortDay(c), 16, Color.WHITE, 800)
        day.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(12))
        day.gravity = Gravity.CENTER
        day.includeFontPadding = false
        day.setBackgroundColor(PINK)
        v.addView(day, ui.ll(ui.match, ui.u(18)))
        val n = ui.text("${c.get(Calendar.DAY_OF_MONTH)}", 24, C.INK, 800)
        n.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(26))
        n.gravity = Gravity.CENTER
        n.includeFontPadding = false
        v.addView(n, ui.ll(ui.match, 0, weight = 1f))
        return v
    }

    private fun shortDay(c: Calendar) = DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]

    /** "Bunu gizle" on a box: gone until Ayarlar › Bildirimler brings it back. */
    private fun put(tile: Tile, name: String) {
        Dialogs.list(a, name, listOf("Bunu gizle" to ""), subtitle = "Ayarlar › Bildirimler'den geri getirebilirsin.") {
            prefs.noticeShortcutsOff = prefs.noticeShortcutsOff + tile.id
            val at = tiles.indexOf(tile)
            tiles.remove(tile)
            boxes.removeView(tile.view)
            (tiles.firstOrNull()?.view?.layoutParams as? LinearLayout.LayoutParams)?.leftMargin = 0
            if (tiles.isEmpty()) { boxes.visibility = View.GONE; peek(null) }
            last = null
            ((tiles.getOrNull(at) ?: tiles.lastOrNull())?.view ?: items.firstOrNull()?.view ?: clear).requestFocus()
        }
    }

    /** What the boxes say, from what was gathered. */
    private fun tell() {
        val d = data ?: return
        for (t in tiles) {
            t.line.text = when (t.id) {
                "calendar" -> BellWords.today(d.week)
                "weekend" -> BellWords.weekend(d.films)
                else -> if (d.count > 0) "${d.count} yeni yapım" else "Yeni yapım yok"
            }
            // From its full size again: said anew, it would get smaller each time.
            t.line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, t.size)
            Fx.fitName(t.line, ui.u(148))
            val face = d.faces[when (t.id) { "calendar" -> 0; "weekend" -> 1; else -> 2 }] ?: continue
            if (t.shown == face.backdrop) continue
            t.shown = face.backdrop
            Img.load(a, "w300", face.backdrop, ui.u(172), t.pic) { ok -> if (ok) t.glow.of(t.pic) }
        }
    }

    private fun take(fresh: BellBoxes) {
        if (fresh.sign == data?.sign) return
        data = fresh
        tell()
        looks.clear()
        open?.let { t -> open = null; peek(t) }
    }

    // ---------- The preview under the boxes ----------

    private var open: Tile? = null
    private val looks = HashMap<String, View>()

    /** What [t] is about, in small, before it is opened; null: the room goes back to the list. */
    private fun peek(t: Tile?) {
        if (t === open) return
        // By what is on the screen: new facts for the preview that stands there do not move the list again.
        val had = preview.visibility == View.VISIBLE
        open = t
        if (t == null || data == null) {
            if (had) { preview.visibility = View.GONE; slide(PREVIEW + PREVIEW_AIR) }
            return
        }
        val look = looks.getOrPut(t.id) { if (t.id == "calendar") weekLook(data!!) else postersLook(t.id == "weekend", data!!) }
        preview.removeAllViews()
        preview.addView(look, ui.fl(ui.match, ui.match))
        if (Fx.lite) look.alpha = 1f
        else {
            look.alpha = 0f
            look.translationY = ui.uf(if (had) 0 else -14)
            look.animate().alpha(1f).translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
        }
        if (!had) { preview.visibility = View.VISIBLE; slide(-(PREVIEW + PREVIEW_AIR)) }
    }

    /** The list makes room, or comes back, in one movement. */
    private fun slide(by: Int) {
        if (Fx.lite || !opened) return
        Motion.set(clip, Motion.AWAY_Y, clip.translationY + ui.u(by))
        Motion.to(clip, Motion.AWAY_Y, 0f, pull = Motion.PAGE)
    }

    /** The next seven days: a face on each that brings something, and the first two by name. */
    private fun weekLook(d: BellBoxes): View {
        val v = ui.vbox()
        v.setPadding(ui.u(12), ui.u(16), ui.u(12), ui.u(14))
        val row = ui.hbox()
        val c = Calendar.getInstance()
        d.week.forEachIndexed { i, day ->
            val cell = ui.vbox()
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.addView(ui.text(shortDay(c), 16, if (i == 0) PINK else C.TEXT2, 700), ui.ll(ui.wrap, ui.wrap))
            cell.addView(ui.text("${c.get(Calendar.DAY_OF_MONTH)}", 24, if (i == 0) PINK else C.TEXT, 700), ui.ll(ui.wrap, ui.wrap, top = -2))
            val face = ImageView(a)
            face.scaleType = ImageView.ScaleType.CENTER_CROP
            face.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(24, 255, 255, 255)) }
            face.clipToOutline = true
            val p = day.items.firstOrNull { it.pick.backdrop.isNotEmpty() }?.pick
            if (p != null) {
                Img.load(a, "w300", p.backdrop, ui.u(60), face)
                if (i == 0) face.foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(ui.u(3), PINK) }
            }
            cell.addView(face, ui.ll(ui.u(60), ui.u(60), top = 6))
            row.addView(cell, ui.ll(0, ui.wrap, weight = 1f))
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        v.addView(row, ui.ll(ui.match, ui.wrap))
        v.addView(line(BellWords.week(d.week)), ui.ll(ui.match, ui.wrap, left = 10, right = 10, top = 12))
        return v
    }

    private fun line(s: CharSequence) = ui.text(s, 18, C.TEXT2, 500).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

    /** Five posters, and the one or two worth naming. */
    private fun postersLook(weekend: Boolean, d: BellBoxes): View {
        val films = if (weekend) d.weekend else d.month
        val v = ui.vbox()
        v.setPadding(ui.u(20), ui.u(16), ui.u(20), ui.u(14))
        val row = ui.hbox()
        for (i in 0 until 5) {
            val p = films.getOrNull(i)
            val img = ImageView(a)
            if (p != null) {
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                img.background = ui.round(C.CARD, 12)
                img.clipToOutline = true
                Img.load(a, "w185", p.poster, ui.u(90), img)
            }
            row.addView(img, ui.ll(ui.u(90), ui.u(135)))
            if (i < 4) row.addView(View(a), ui.ll(0, 1, weight = 1f))
        }
        v.addView(row, ui.ll(ui.match, ui.wrap))
        v.addView(line(if (films.isEmpty()) "Bu hafta yeni bir şey yok" else if (weekend) BellWords.best(films) else BellWords.newest(films)), ui.ll(ui.match, ui.wrap, top = 9))
        return v
    }

    // ---------- The notices ----------

    /** One notice on the page: a card in a row that slides, or a line of its own. */
    private abstract inner class Item(val n: Notice, val group: Int) {
        abstract val view: View
        val fresh = n.isNew(before)
        var strip: GlideRow? = null
        open fun choose(on: Boolean) {}

        fun ready() {
            view.isFocusable = true
            view.isClickable = true
            view.setOnClickListener { press() }
            view.setOnLongClickListener { hold(this); true }
            view.setOnKeyListener { _, code, e ->
                // From the first group up to the box one came from.
                val to = if (code == KeyEvent.KEYCODE_DPAD_UP && group == 0 && (strip != null || items.firstOrNull() === this)) (last ?: tiles.firstOrNull())?.view else null
                if (to != null && e.action == KeyEvent.ACTION_DOWN) { Motion.key(); to.requestFocus() }
                to != null
            }
        }

        protected open fun press() = host.leave(n.open)
    }

    private val items = ArrayList<Item>()

    private fun groupOf(n: Notice): String = if (n.series) "DİZİLERİN" else if (n.days != null) "YAKLAŞANLAR" else when (n.id.substringBefore(':')) {
        "rel", "soon", "night", "trailer", "ready", "dub" -> "FİLMLER"
        "plat", "now" -> "PLATFORMLAR"
        else -> "DİĞER"
    }

    private fun fill(comes: Boolean) {
        box.removeAllViews()
        items.clear()
        expanded = null
        summary.text = BellWords.summary(list)
        clear.visibility = if (list.isEmpty()) View.INVISIBLE else View.VISIBLE
        clear.isFocusable = list.isNotEmpty()
        if (list.isEmpty()) {
            box.addView(ui.emptyState(R.drawable.ic_bell, "Her şey sakin",
                "İzlediğin dizinin yeni bölümü çıkınca, beklediğin film gelince burada görürsün.", size = 0), ui.ll(ui.match, ui.wrap, left = SIDE, right = SIDE, top = 30))
        }
        var group = 0
        for (name in GROUPS) {
            val of = list.filter { groupOf(it) == name }.let { g -> if (name == "YAKLAŞANLAR") g.sortedBy { it.days } else g }
            if (of.isEmpty()) continue
            val heading = ui.text(name, 16, C.TEXT2, 700)
            heading.letterSpacing = 0.12f
            heading.tag = HEAD
            box.addView(heading, ui.ll(ui.wrap, ui.wrap, left = SIDE + 4, top = if (group == 0) 6 else 22, bottom = 10))
            if (name == "YAKLAŞANLAR" || name == "DİZİLERİN") strip(of, group)
            else for (n in of) {
                val row = Row(n, group)
                box.addView(row.view, ui.ll(ui.match, ui.u(ROW), left = SIDE, right = SIDE, bottom = 10))
                items.add(row)
            }
            group++
        }
        if (list.isNotEmpty()) {
            val tip = ui.text(if (list.any { it.waiting.isNotEmpty() }) "Gizlemek ya da izledim demek için OK'e basılı tut"
                else "Gizlemek için OK'e basılı tut", 16, C.TEXT3, 500)
            box.addView(tip, ui.ll(ui.wrap, ui.wrap, left = SIDE + 4, top = 14))
        }
        start = items.firstOrNull { it.fresh }?.view ?: items.firstOrNull()?.view ?: tiles.firstOrNull()?.view
        if (comes && !Fx.lite) for (k in 0 until box.childCount) {
            val v = box.getChildAt(k)
            v.alpha = 0f
            v.translationY = ui.uf(22)
            v.animate().alpha(1f).translationY(0f).setStartDelay(110L + minOf(k, 10) * 40L).setDuration(460)
                .setInterpolator(DecelerateInterpolator(2.2f)).withEndAction { v.animate().startDelay = 0 }.start()
        }
    }

    private fun strip(of: List<Notice>, group: Int) {
        val row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        val one = of.size == 1
        val hs = GlideRow(a)
        hs.isHorizontalScrollBarEnabled = false
        hs.overScrollMode = View.OVER_SCROLL_NEVER
        hs.clipChildren = false
        hs.clipToPadding = false
        hs.setPadding(ui.u(SIDE), ui.u(6), ui.u(SIDE), ui.u(6))
        for (n in of) {
            val card = Card(n, group, one)
            card.strip = hs
            row.addView(card.slot, ui.ll(card.slotWidth(false), card.slotHeight(false), right = if (n === of.last()) 0 else 16))
            items.add(card)
        }
        // They fade out over the panel's side room only: the chosen card stands whole.
        if (!one && !Fx.lite) hs.soften(ui.u(SIDE))
        hs.addView(row)
        box.addView(hs, ui.ll(ui.match, ui.wrap))
    }

    /** Small and pink while it is new; the remote rests on it: a tick, and it is gone. */
    private inner class Mark(on: Boolean) {
        val view = ImageView(a)
        private var left = on
        init {
            view.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PINK) }
            view.setImageResource(R.drawable.ic_check)
            view.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            view.setPadding(ui.u(4), ui.u(4), ui.u(4), ui.u(4))
            view.imageAlpha = 0
            view.scaleX = DOT
            view.scaleY = DOT
            view.visibility = if (on) View.VISIBLE else View.INVISIBLE
        }

        fun read(still: () -> Boolean) {
            if (!left) return
            view.postDelayed({
                if (!left || !still()) return@postDelayed
                left = false
                view.imageAlpha = 255
                Motion.to(view, Motion.GROW, 1f)
                view.postDelayed({
                    view.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(D.MED).withEndAction { view.visibility = View.INVISIBLE }.start()
                }, 1_300)
            }, 700)
        }
    }

    /**
     * What you follow, on its own picture: its logo, what is new and when. It is laid out once, as large as the chosen
     * one is, and stands smaller in its place until the remote comes: growing costs no new layout of its words.
     */
    private inner class Card(n: Notice, group: Int, private val alone: Boolean) : Item(n, group) {
        val slot = FrameLayout(a)
        override val view = FrameLayout(a)
        private val pic = ImageView(a)
        private val info = ui.vbox()
        private val note = ui.text(n.note, 20, Color.argb(225, 255, 255, 255), 500)
        private val play = if (n.act.isEmpty()) null else ui.text(n.act, 22, Color.WHITE, 700)
        private val mark = Mark(fresh)
        private val glow = Glow { view.isFocused }
        private val small get() = if (alone) 1f else REST
        private var deep = 0f

        fun slotWidth(on: Boolean) = (ui.u(CARD_W) * (if (on) 1f else small)).toInt()
        fun slotHeight(on: Boolean) = (ui.u(CARD_H) * (if (on) 1f else small)).toInt()

        init {
            slot.clipChildren = false
            view.background = ui.round(C.CARD, 24)
            view.clipToOutline = true
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = small
            view.scaleY = small
            slot.addView(view, ui.fl(ui.u(CARD_W), ui.u(CARD_H)))
            pic.scaleType = ImageView.ScaleType.CENTER_CROP
            view.addView(pic, ui.fl(ui.match, ui.match))
            val p = n.pick
            val shade = View(a)
            shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(242, 0, 0, 0), Color.argb(182, 0, 0, 0), Color.argb(64, 0, 0, 0), Color.TRANSPARENT)
            view.addView(shade, ui.fl(ui.match, ui.match))
            corner()
            val mp = ui.fl(ui.u(30), ui.u(30), Gravity.TOP or Gravity.START)
            mp.setMargins(ui.u(16), ui.u(16), 0, 0)
            view.addView(mark.view, mp)

            val room = ui.u(CARD_W - 2 * 26)
            val kicker = ui.text(listOf(n.tag, n.sub).filter { it.isNotBlank() }.joinToString("  ·  "), 22, if (fresh) PINK_LIGHT else Color.argb(235, 255, 255, 255), 700)
            kicker.letterSpacing = 0.03f
            kicker.setShadowLayer(ui.uf(8), 0f, ui.uf(1), Color.argb(170, 0, 0, 0))
            // Too long for the card: what the corner already says goes, nothing is cut.
            if (n.sub.isNotBlank() && kicker.paint.measureText(kicker.text.toString()) > room) kicker.text = n.sub
            kicker.maxLines = 1
            kicker.ellipsize = TextUtils.TruncateAt.END
            info.addView(kicker)
            val logo = ImageView(a)
            logo.visibility = View.GONE
            info.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 10))
            val name = ui.text(p?.title ?: n.title, 36, C.TEXT, 800)
            name.maxLines = 1
            name.setShadowLayer(ui.uf(12), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
            Fx.fitName(name, room)
            info.addView(name, ui.ll(ui.match, ui.wrap, top = 4))
            note.maxLines = 1
            note.ellipsize = TextUtils.TruncateAt.END
            // (Beside the button.)
            note.maxWidth = room - (if (play != null) ui.u(170) else 0)
            if (n.note.isNotEmpty()) info.addView(note, ui.ll(ui.wrap, ui.wrap, top = 6))
            val ip = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
            ip.setMargins(ui.u(26), 0, ui.u(26), ui.u(24))
            view.addView(info, ip)
            if (play != null) {
                play.gravity = Gravity.CENTER
                play.setPadding(ui.u(24), 0, ui.u(28), 0)
                a.getDrawable(R.drawable.ic_play)?.mutate()?.let { d ->
                    d.setTint(Color.WHITE)
                    d.setBounds(0, 0, ui.u(24), ui.u(24))
                    play.setCompoundDrawables(d, null, null, null)
                    play.compoundDrawablePadding = ui.u(10)
                }
                HomeLook.stylePlay(ui, play, 0, false)
                play.alpha = 0f
                val pp = ui.fl(ui.wrap, ui.u(54), Gravity.BOTTOM or Gravity.END)
                pp.setMargins(0, 0, ui.u(24), ui.u(22))
                view.addView(play, pp)
            }
            // At rest the words stand lower: where the owner left it is said to the chosen one only.
            if (n.note.isNotEmpty()) {
                val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                note.measure(free, free)
                deep = (note.measuredHeight + ui.u(6)).toFloat()
                note.alpha = 0f
                info.translationY = deep
            }
            if (p != null) {
                Img.load(a, "w780", p.backdrop.ifEmpty { p.poster }, ui.u(CARD_W), pic) { ok ->
                    if (!ok) return@load
                    glow.of(pic)
                    if (play != null) Img.bitmapOf(pic)?.let { HomeLook.stylePlay(ui, play, Fx.accent(it), false) }
                }
                LogoName.of(a, ui, p, name, logo, LogoName.Place.CARD)
            }
            view.contentDescription = n.title
            view.setOnFocusChangeListener { _, f ->
                view.foreground = if (f) ui.round(Color.TRANSPARENT, 24, 4, Color.WHITE) else null
                choose(f)
                if (f) {
                    glow.chosen()
                    mark.read { view.isFocused }
                }
            }
            ready()
        }

        /** "3 GÜN", "BUGÜN", "YENİ": what is near or out in pink. */
        private fun corner() {
            val d = n.days ?: 0
            val cd = ui.vbox()
            cd.gravity = Gravity.CENTER_HORIZONTAL
            cd.setPadding(ui.u(20), ui.u(10), ui.u(20), ui.u(11))
            val badge = n.badge.ifEmpty { when (d) { 0 -> "BUGÜN"; 1 -> "YARIN"; else -> "$d" } }
            val unit = if (n.series) n.unit else if (d > 1) "GÜN" else ""
            cd.background = ui.round(if (if (n.series) n.hot else d <= 1) PINK else Color.argb(150, 0, 0, 0), 16)
            cd.addView(ui.text(badge, if (unit.isNotEmpty()) 44 else 24, C.TEXT, 800))
            if (unit.isNotEmpty()) cd.addView(ui.text(unit, 16, C.TEXT, 700).apply { letterSpacing = 0.16f }, ui.ll(ui.wrap, ui.wrap, top = -6))
            val at = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END)
            at.setMargins(0, ui.u(18), ui.u(18), 0)
            view.addView(cd, at)
        }

        override fun choose(on: Boolean) {
            val quick = Fx.held || Fx.lite
            fun go(v: View, what: Int, x: Float) = if (quick) Motion.set(v, what, x) else Motion.to(v, what, x, pull = Motion.LIGHT)
            if (!alone) flow(this, on) {
                slot.layoutParams = slot.layoutParams.apply { width = slotWidth(on); height = slotHeight(on) }
            }
            go(view, Motion.GROW, if (on) 1f else small)
            Motion.to(view, Motion.RISE, if (on) ui.uf(18) else 0f)
            if (n.note.isNotEmpty()) {
                go(info, Motion.AWAY_Y, if (on) 0f else deep)
                go(note, Motion.SHOW, if (on) 1f else 0f)
            }
            play?.let { go(it, Motion.SHOW, if (on) 1f else 0f) }
            if (alone && on) page.show(slot)
        }
    }

    // ---------- What moves when a card grows ----------

    private var moving: HashMap<View, Pair<Float, Float>>? = null
    private var chosen: Card? = null

    /** The cards beside it and the rows under it give way in one movement: where they stood, then where they stand now. */
    private fun flow(card: Card, on: Boolean, change: () -> Unit) {
        if (on) chosen = card
        val first = moving == null
        if (first) {
            val was = HashMap<View, Pair<Float, Float>>()
            for (i in 0 until box.childCount) box.getChildAt(i).let { was[it] = 0f to it.top + it.translationY }
            for (c in items) if (c is Card) was[c.slot] = c.slot.left + c.slot.translationX to 0f
            moving = was
        }
        change()
        if (!first) return
        box.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                box.viewTreeObserver.removeOnPreDrawListener(this)
                val was = moving ?: return true
                moving = null
                val still = Fx.held || Fx.lite
                for ((v, at) in was) {
                    if (v.parent == null) continue
                    val card = v.parent !== box
                    val by = if (card) at.first - v.left else at.second - v.top
                    val way = if (card) Motion.AWAY_X else Motion.AWAY_Y
                    if (still || kotlin.math.abs(by) < 1f) { if (by != 0f || still) Motion.set(v, way, 0f); continue }
                    Motion.set(v, way, by)
                    Motion.to(v, way, 0f, pull = Motion.LIGHT)
                }
                chosen?.takeIf { it.view.isFocused }?.let { c ->
                    c.strip?.glideTo(c.slot.left)
                    page.show(c.strip!!)
                }
                return true
            }
        })
    }

    // ---------- A line of its own ----------

    /** A platform's new titles, a film, an update: a small picture (two, one behind the other), what it is, a mark. */
    private inner class Row(n: Notice, group: Int) : Item(n, group) {
        override val view = ui.hbox()
        private val plate = ui.round(Color.argb(24, 255, 255, 255), 22)
        private val white = ui.round(Color.WHITE, 22)
        private val mark = Mark(fresh)
        private val glow = Glow { view.isFocused }

        init {
            view.gravity = Gravity.CENTER_VERTICAL
            view.background = plate
            view.setPadding(ui.u(14), 0, ui.u(20), 0)
            val faces = (if (n.films.isNotEmpty()) n.films.take(2) else listOfNotNull(n.pick)).filter { it.backdrop.isNotEmpty() || it.poster.isNotEmpty() }
            var icon: ImageView? = null
            if (faces.isEmpty()) {
                val i = ImageView(a)
                i.setImageResource(n.icon)
                i.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
                view.addView(i, ui.ll(ui.u(34), ui.u(34), left = 12, right = 22))
                icon = i
            } else {
                val stack = FrameLayout(a)
                for ((k, p) in faces.withIndex().reversed()) {
                    val v = ImageView(a)
                    v.scaleType = ImageView.ScaleType.CENTER_CROP
                    v.background = ui.round(C.CARD, 12)
                    v.clipToOutline = true
                    val lp = if (k == 0) ui.fl(ui.u(98), ui.u(62), Gravity.CENTER_VERTICAL) else ui.fl(ui.u(84), ui.u(53), Gravity.CENTER_VERTICAL or Gravity.END)
                    if (k == 1) v.alpha = 0.6f else v.elevation = ui.uf(4)
                    stack.addView(v, lp)
                    Img.load(a, "w300", p.backdrop.ifEmpty { p.poster }, ui.u(98), v) { ok -> if (ok && k == 0) glow.of(v) }
                }
                view.addView(stack, ui.ll(ui.u(if (faces.size > 1) 122 else 98), ui.u(62), right = 18))
            }
            val words = ui.vbox()
            val t = ui.text(n.title, 22, C.TEXT, 600)
            t.maxLines = if (n.sub.isEmpty()) 2 else 1
            t.ellipsize = TextUtils.TruncateAt.END
            val sub = if (n.films.isNotEmpty()) BellWords.titles(n.films) else n.sub
            val s = ui.text(sub, 18, C.TEXT2, 500)
            s.maxLines = 1
            s.ellipsize = TextUtils.TruncateAt.END
            words.addView(t)
            if (sub.isNotEmpty()) words.addView(s, ui.ll(ui.wrap, ui.wrap, top = 2))
            view.addView(words, ui.ll(0, ui.wrap, weight = 1f))
            view.addView(mark.view, ui.ll(ui.u(30), ui.u(30), left = 12))
            view.contentDescription = n.title
            view.setOnFocusChangeListener { _, f ->
                view.background = if (f) white else plate
                t.setTextColor(if (f) C.INK else C.TEXT)
                s.setTextColor(if (f) Color.argb(165, 11, 11, 13) else C.TEXT2)
                icon?.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
                ui.lift(view, f, D.GROW_ROW, 10)
                if (f) {
                    glow.chosen()
                    mark.read { view.isFocused }
                }
            }
            ready()
        }

        override fun press() = if (n.films.size > 1) expand(this) else super.press()
    }

    /** A platform's new titles open in place under its row: its app first when it is on the TV. */
    private var expanded: Pair<Row, View>? = null

    private fun expand(row: Row) {
        val was = expanded
        was?.let { box.removeView(it.second) }
        expanded = null
        if (was?.first === row) {
            row.view.requestFocus()
            return
        }
        val name = row.n.id.removePrefix("plat:").substringBeforeLast(':')
        val hs = GlideRow(a)
        hs.isHorizontalScrollBarEnabled = false
        hs.overScrollMode = View.OVER_SCROLL_NEVER
        hs.clipChildren = false
        hs.clipToPadding = false
        hs.setPadding(ui.u(SIDE), ui.u(10), ui.u(SIDE), ui.u(10))
        val strip = ui.hbox()
        strip.clipChildren = false
        strip.clipToPadding = false
        hs.addView(strip)
        Fx.softEdges(hs, ui)
        val w = ui.u(118)
        val h = ui.u(177)
        fun cell(label: String, picture: FrameLayout.() -> ImageView, press: () -> Unit) {
            val col = ui.vbox()
            col.clipChildren = false
            val tile = FrameLayout(a)
            tile.background = ui.round(C.CARD, D.CARD)
            tile.clipToOutline = true
            tile.picture()
            tile.isFocusable = true
            tile.isClickable = true
            tile.setOnClickListener { press() }
            tile.setOnFocusChangeListener { _, f ->
                tile.foreground = if (f) ui.round(Color.TRANSPARENT, D.CARD, 3, Color.WHITE) else null
                ui.lift(tile, f, D.GROW_CARD, 14)
            }
            col.addView(tile, ui.ll(w, h))
            val t = ui.text(label, 16, C.TEXT2, 600)
            Fx.fitName(t, w)
            col.addView(t, ui.ll(w, ui.wrap, top = 8))
            strip.addView(col, ui.ll(ui.wrap, ui.wrap, right = 16))
        }
        host.app(name)?.let { app ->
            cell(TrailerActivity.accusative(name) + " aç", {
                ImageView(a).also {
                    it.scaleType = ImageView.ScaleType.FIT_CENTER
                    it.setImageDrawable(try { app.info.loadIcon(a.packageManager) } catch (_: Exception) { null })
                    addView(it, ui.fl(ui.u(64), ui.u(64), Gravity.CENTER))
                }
            }) { host.leave { host.launch(app) } }
        }
        for (f in row.n.films) cell(f.title, {
            ImageView(a).also {
                it.scaleType = ImageView.ScaleType.CENTER_CROP
                addView(it, ui.fl(ui.match, ui.match))
                Img.load(a, "w342", f.poster.ifEmpty { f.backdrop }, w, it)
            }
        }) { host.leave { host.open(f) } }
        box.addView(hs, box.indexOfChild(row.view) + 1, ui.ll(ui.match, ui.wrap, bottom = 6))
        expanded = row to hs
        if (!Fx.lite) {
            hs.alpha = 0f
            hs.translationY = -ui.uf(12)
            hs.animate().alpha(1f).translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
        }
        (strip.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
    }

    // ---------- Read, put away, changed ----------

    /** All of it was shown now: the bell's number goes, and none of it is told again. */
    private fun read() {
        val seen = NoticeLog.read(prefs.noticeSeenAt)
        val now = System.currentTimeMillis()
        val more = list.flatMap { it.about }.filter { it !in seen }
        if (more.isEmpty()) return
        for (what in more) seen[what] = now
        prefs.noticeSeenAt = NoticeLog.write(seen)
    }

    private fun hold(item: Item) {
        val at = items.indexOf(item)
        host.menu(item.n) {
            // What was put away goes at once; what is left to say about it comes with the new list.
            val hidden = NoticeLog.read(prefs.noticeHidden)
            list = list.filterNot { n -> n.about.all { it in hidden } }
            again(at)
            host.changed()
        }
    }

    /** Drawn again, the remote where it was: on [at], or on the notice it was on. */
    private fun again(at: Int = -1) {
        val on = items.firstOrNull { it.view.isFocused }
        val index = if (at >= 0) at else items.indexOf(on)
        val inList = at >= 0 || box.findFocus() != null
        fill(false)
        if (!inList) return
        val next = items.firstOrNull { on != null && it.n.about == on.n.about } ?: items.getOrNull(index) ?: items.lastOrNull()
        (next?.view ?: tiles.firstOrNull()?.view)?.requestFocus()
    }

    /** The newest list, counted behind the panel. */
    fun take(fresh: List<Notice>) {
        fun sign(l: List<Notice>) = l.map { it.id + it.title + it.sub + it.note + it.films.size }
        if (going || !opened || sign(fresh) == sign(list)) { if (!going) list = fresh; return }
        list = fresh
        read()
        again()
    }

    private var going = false

    /** "Temizle": they slide away one after another; for a few seconds they can be had back. */
    private fun wipe() {
        if (going || list.isEmpty()) return
        val had = list
        val was = prefs.noticeHidden
        // At once: closed with Geri while they slide, they are gone all the same.
        host.hide(had)
        fun gone() {
            going = false
            list = emptyList()
            (tiles.firstOrNull()?.view ?: clear).requestFocus()
            fill(true)
            host.changed()
            Glass.undo(a, "Bildirimler temizlendi") {
                prefs.noticeHidden = was
                list = had
                fill(true)
                start?.requestFocus()
                host.changed()
            }
        }
        if (Fx.lite) return gone()
        going = true
        val on = Rect()
        val seen = (0 until box.childCount).map { box.getChildAt(it) }.filter { it.getGlobalVisibleRect(on) }
        seen.forEachIndexed { k, v ->
            v.animate().translationX(ui.uf(WIDE)).alpha(0f).setStartDelay(k * 45L).setDuration(300).setInterpolator(AccelerateInterpolator(1.4f)).start()
        }
        box.postDelayed({ if (opened) gone() else host.changed() }, seen.size * 45L + 300)
    }

    // (After everything above it has its value.)
    init { build() }

    companion object {
        private const val WIDE = 640
        private const val SIDE = 44
        private const val CARD_W = 552
        private const val CARD_H = 330
        /** A card at rest beside the chosen one. */
        private const val REST = 0.8f
        private const val ROW = 92
        private const val PREVIEW = 204
        private const val PREVIEW_AIR = 22
        private const val DOT = 0.42f
        private const val LIGHT_MS = 520L
        private const val HEAD = "baslik"
        private val PINK = Color.parseColor("#FF4D8D")
        private val PINK_LIGHT = Color.parseColor("#FF86B2")
        private val GROUPS = listOf("DİZİLERİN", "YAKLAŞANLAR", "FİLMLER", "PLATFORMLAR", "DİĞER")
        private val DAYS = listOf("PAZ", "PZT", "SAL", "ÇAR", "PER", "CUM", "CMT")
    }
}
