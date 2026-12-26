package tv.lexia.launcher

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast

/** Small TV-friendly input dialogs. */
object Dialogs {
    /** Asks for one line of text, on the LeXia glass window; OK on the keyboard confirms. */
    fun input(
        a: Activity, title: String, start: String, numeric: Boolean = false,
        subtitle: String = "", hint: String = "", secret: Boolean = numeric, done: (String) -> Unit
    ) {
        val (d, ui, card) = sheet(a, 0, title, subtitle)
        val e = field(a, ui, start, hint, numeric, secret = secret)
        card.addView(e, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 30))
        val ok = {
            d.dismiss()
            done(e.text.toString().trim())
        }
        bar(ui, card, "Tamam" to ok, "Vazgeç" to { d.dismiss() })
        e.setOnEditorActionListener { _, id, _ ->
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { ok(); true } else false
        }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        show(d, card, e)
    }

    /** A text box on dark glass: a white edge while the remote is on it. */
    fun field(a: Activity, ui: Ui, start: String = "", hint: String = "", numeric: Boolean = false, secret: Boolean = false): EditText {
        val e = EditText(a)
        e.setText(start)
        e.setSelection(start.length)
        e.isSingleLine = true
        e.hint = hint
        e.setTextColor(C.TEXT)
        e.setHintTextColor(C.TEXT3)
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(28))
        e.typeface = ui.font(500)
        e.setPadding(ui.u(28), ui.u(20), ui.u(28), ui.u(20))
        e.inputType = when {
            numeric && secret -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            numeric -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        e.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        val idle = ui.round(Color.argb(26, 255, 255, 255), 18, 1, Color.argb(40, 255, 255, 255))
        val on = ui.round(Color.argb(40, 255, 255, 255), 18, 2, Color.WHITE)
        e.background = idle
        e.setOnFocusChangeListener { _, f -> e.background = if (f) on else idle }
        return e
    }

    /**
     * A message on the LeXia glass window with one or two buttons (the first is the main one).
     * Back or a press outside counts as [cancel]. Long texts scroll.
     */
    fun message(
        a: Activity, title: String, text: String, primary: String = "Tamam", secondary: String? = null,
        cancel: () -> Unit = {}, onSecondary: () -> Unit = cancel, onPrimary: () -> Unit = {}
    ) {
        val (d, ui, card) = sheet(a, 0, title, "", wide = text.length > 400)
        var chose = false
        d.setOnDismissListener { if (!chose) cancel() }
        val long = text.length > 600
        val t = ui.text(text, if (long) 19 else 23, C.TEXT2, 400)
        t.setLineSpacing(0f, 1.25f)
        if (long) {
            val scroll = GlidePage(a)
            scroll.isVerticalScrollBarEnabled = false
            // Focusable, so the arrows scroll the text before they move on to the buttons.
            scroll.isFocusable = true
            scroll.addView(t)
            card.addView(scroll, ui.ll(ui.match, ui.u(520), left = 24, right = 24, top = 20))
        } else {
            card.addView(t, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 20))
        }
        val buttons = ArrayList<Pair<String, () -> Unit>>()
        buttons.add(primary to { chose = true; d.dismiss(); onPrimary() })
        if (secondary != null) buttons.add(secondary to { chose = true; d.dismiss(); onSecondary() })
        val first = bar(ui, card, *buttons.toTypedArray())
        show(d, card, first)
    }

    /**
     * A programme's card (the TV guide): its picture when it is a known film or series, what it is,
     * when, what it is about, and its buttons (the first the main one). Back closes it.
     */
    fun programme(
        a: Activity, title: String, subtitle: String, text: String, picture: String,
        buttons: List<Pair<String, () -> Unit>>
    ) {
        val (d, ui, card) = sheet(a, 0, title, subtitle)
        if (picture.isNotBlank()) {
            val img = android.widget.ImageView(a)
            img.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            img.background = ui.round(Color.argb(40, 255, 255, 255), 18)
            img.clipToOutline = true
            card.addView(img, ui.ll(ui.match, ui.u(300), left = 24, right = 24, top = 22))
            Img.load(a, "w1280", picture, ui.u(900), img)
        }
        if (text.isNotBlank()) {
            val t = ui.text(text, 21, C.TEXT2, 400)
            t.setLineSpacing(0f, 1.25f)
            t.maxLines = 5
            t.ellipsize = android.text.TextUtils.TruncateAt.END
            card.addView(t, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 20))
        }
        val first = bar(ui, card, *buttons.map { (label, run) -> label to { d.dismiss(); run() } }.toTypedArray())
        show(d, card, first)
    }

    /**
     * A window with fields or rows of its own: [build] fills the content and returns what the
     * remote starts on; [ok] runs on the main button and says whether the window may close.
     */
    fun form(
        a: Activity, title: String, subtitle: String, okLabel: String, wide: Boolean = false,
        build: (Ui, LinearLayout) -> View?, ok: () -> Boolean
    ) {
        val (d, ui, card) = sheet(a, 0, title, subtitle, wide)
        val content = ui.vbox()
        content.clipChildren = false
        content.clipToPadding = false
        val focus = build(ui, content)
        card.addView(content, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 24))
        bar(ui, card, okLabel to { if (ok()) d.dismiss() }, "Vazgeç" to { d.dismiss() })
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        show(d, card, focus)
    }

    /** The window's buttons in a row, the first one the main one; returns the first. */
    private fun bar(ui: Ui, card: LinearLayout, vararg buttons: Pair<String, () -> Unit>): View? {
        val row = ui.hbox()
        var first: View? = null
        for ((i, b) in buttons.withIndex()) {
            val p = ui.pill(b.first, 64, 23, primary = i == 0)
            p.setOnClickListener { b.second() }
            row.addView(p)
            if (i == 0) first = p
        }
        (row.getChildAt(row.childCount - 1)?.layoutParams as? LinearLayout.LayoutParams)?.rightMargin = 0
        card.addView(row, ui.ll(ui.wrap, ui.wrap, left = 24, top = 34))
        return first
    }

    /** Picks one item from a list. */
    fun choose(a: Activity, title: String, items: List<String>, done: (Int) -> Unit) =
        list(a, title, items.map { it to "" }, done = done)

    /** Picks one item from a list, with the current one marked and selected. */
    fun chooseOne(a: Activity, title: String, items: List<String>, current: Int, done: (Int) -> Unit) =
        list(a, title, items.map { it to "" }, current = current, done = done)

    fun confirm(a: Activity, title: String, message: String, done: () -> Unit) =
        message(a, title, message, "Evet", "Vazgeç", onPrimary = done)

    /**
     * The LeXia list window: an optional icon and a title, a quiet line under it, then one row per
     * choice with an optional value on the right (e.g. "7 film"). The selected row is a white plate
     * with dark text; the current choice carries a check. Back closes it.
     */
    internal fun list(
        a: Activity, title: String, rows: List<Pair<String, String>>, subtitle: String = "",
        icon: Int = 0, current: Int = -1, cancel: () -> Unit = {},
        /** Icon badges for a row, after its name (a site's copies, 17 Aralık); null for none. */
        badges: ((Int) -> List<QualityBadges.Badge>)? = null,
        done: (Int) -> Unit
    ) {
        val (d, ui, card) = sheet(a, icon, title, subtitle)
        var picked = false
        d.setOnDismissListener { if (!picked) cancel() }
        val box = ui.vbox()
        box.clipChildren = false
        box.clipToPadding = false
        box.setPadding(ui.u(14), ui.u(6), ui.u(14), ui.u(6))
        var focus: View? = null
        for ((i, r) in rows.withIndex()) {
            val row = ui.hbox()
            row.isFocusable = true
            // A mouse selects the line it points at, like the arrow keys.
            row.setOnHoverListener { h, e ->
                if (e.action == android.view.MotionEvent.ACTION_HOVER_ENTER && !h.isFocused) h.requestFocusFromTouch()
                false
            }
            row.isClickable = true
            row.setPadding(ui.u(26), 0, ui.u(26), 0)
            val t = ui.text(r.first, 27, C.TEXT, 500)
            t.maxLines = 1
            t.ellipsize = TextUtils.TruncateAt.END
            val marks = badges?.invoke(i)?.takeIf { it.isNotEmpty() }?.let { QualityBadges(a, ui, it, ui.uf(1), 22f, gap = 22f) }
            if (marks != null) {
                if (r.first.isEmpty()) t.visibility = View.GONE
                row.addView(t, ui.ll(ui.wrap, ui.wrap, right = 22))
                row.addView(marks, ui.ll(0, ui.wrap, weight = 1f))
            } else row.addView(t, ui.ll(0, ui.wrap, weight = 1f))
            val v = ui.text(r.second, 23, C.TEXT3, 500)
            v.maxLines = 1
            v.ellipsize = TextUtils.TruncateAt.END
            if (r.second.isNotEmpty()) {
                // A long value gives way, never the row's name (as wide as it stands under the remote).
                t.typeface = ui.font(600)
                val room = ui.u(if (i == current) 540 else 588) - t.paint.measureText(r.first).toInt() - ui.u(8)
                t.typeface = ui.font(500)
                v.maxWidth = maxOf(room, ui.u(200))
                row.addView(v, ui.ll(ui.wrap, ui.wrap, left = 20))
            }
            val check = ImageView(a)
            check.setImageResource(R.drawable.ic_check)
            check.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            if (i == current) row.addView(check, ui.ll(ui.u(28), ui.u(28), left = 20))
            row.setOnFocusChangeListener { _, f ->
                row.background = if (f) ui.round(Color.WHITE, D.PLATE) else null
                t.setTextColor(if (f) C.INK else C.TEXT)
                t.typeface = ui.font(if (f) 600 else 500)
                v.setTextColor(if (f) Color.argb(153, 11, 11, 13) else C.TEXT3)
                check.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
                marks?.chosen(f)
                ui.lift(row, f, 1.025f, 10)
            }
            row.setOnClickListener {
                picked = true
                d.dismiss()
                done(i)
            }
            box.addView(row, ui.ll(ui.match, ui.u(76), bottom = 6))
            if (i == current || (focus == null && current !in rows.indices)) focus = row
        }
        // Long lists scroll; the window never grows past the screen.
        val scroll = GlidePage(a)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.addView(box)
        val h = minOf(rows.size * 82 + 12, 660)
        card.addView(ui.clipBox(scroll), ui.ll(ui.match, ui.u(h), left = -14, right = -14, top = 20))
        show(d, card, focus)
    }

    /** One column of [columns]: its heading, its rows (name, quiet value) and the chosen one. */
    class Column(val title: String, val rows: List<Pair<String, String>>, val current: Int = -1)

    /**
     * The LeXia list window with lists side by side (the trailer's "Ses ve Altyazı": the sound's
     * language on the left, the subtitles on the right). ◀ ▶ go between them; OK chooses
     * ([done] with the column and the row) and closes. Back closes.
     */
    fun columns(
        a: Activity, title: String, columns: List<Column>, subtitle: String = "",
        icon: Int = 0, done: (Int, Int) -> Unit
    ) {
        val (d, ui, card) = sheet(a, icon, title, subtitle, wide = true)
        val sides = ui.hbox()
        sides.clipChildren = false
        sides.clipToPadding = false
        var focus: View? = null
        for ((c, col) in columns.withIndex()) {
            val box = ui.vbox()
            box.clipChildren = false
            box.clipToPadding = false
            box.setPadding(ui.u(14), ui.u(6), ui.u(14), ui.u(6))
            val head = ui.text(col.title.uppercase(java.util.Locale("tr", "TR")), 18, C.TEXT3, 700)
            head.letterSpacing = 0.16f
            box.addView(head, ui.ll(ui.wrap, ui.wrap, left = 26, bottom = 12))
            for ((i, r) in col.rows.withIndex()) {
                val row = ui.hbox()
                row.isFocusable = true
                row.isClickable = true
                row.setPadding(ui.u(26), 0, ui.u(26), 0)
                val t = ui.text(r.first, 27, C.TEXT, 500)
                t.maxLines = 1
                t.ellipsize = TextUtils.TruncateAt.END
                row.addView(t, ui.ll(0, ui.wrap, weight = 1f))
                val v = ui.text(r.second, 21, C.TEXT3, 500)
                v.maxLines = 1
                if (r.second.isNotEmpty()) row.addView(v, ui.ll(ui.wrap, ui.wrap, left = 16))
                val check = ImageView(a)
                check.setImageResource(R.drawable.ic_check)
                check.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
                if (i == col.current) row.addView(check, ui.ll(ui.u(28), ui.u(28), left = 16))
                row.setOnFocusChangeListener { _, f ->
                    row.background = if (f) ui.round(Color.WHITE, D.PLATE) else null
                    t.setTextColor(if (f) C.INK else C.TEXT)
                    t.typeface = ui.font(if (f) 600 else 500)
                    v.setTextColor(if (f) Color.argb(153, 11, 11, 13) else C.TEXT3)
                    check.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
                    ui.lift(row, f, 1.025f, 10)
                }
                row.setOnClickListener {
                    d.dismiss()
                    done(c, i)
                }
                box.addView(row, ui.ll(ui.match, ui.u(76), bottom = 6))
                if (focus == null && i == col.current) focus = row
            }
            if (c > 0) {
                val line = View(a)
                line.setBackgroundColor(Color.argb(26, 255, 255, 255))
                sides.addView(line, ui.ll(ui.u(2), ui.match, top = 10, bottom = 10))
            }
            sides.addView(box, ui.ll(0, ui.wrap, weight = 1f))
        }
        if (focus == null) focus = (sides.getChildAt(0) as? ViewGroup)?.getChildAt(1)
        card.addView(sides, ui.ll(ui.match, ui.wrap, left = -14, right = -14, top = 24))
        show(d, card, focus)
    }

    /**
     * Frosted glass behind a window, as on Apple TV: the page blurred, then dimmed. Dim at once; the blurred page
     * comes a frame later (copied by the graphics chip, no freeze) and gives [glass] its own light.
     */
    internal fun frost(a: Activity, root: View, glass: LiquidGlass? = null) {
        root.background = ColorDrawable(Color.argb(150, 0, 0, 0))
        Fx.blurWindow(a, 16, 3) { blur ->
            if (blur == null) return@blurWindow
            root.background = android.graphics.drawable.LayerDrawable(
                arrayOf(
                    android.graphics.drawable.BitmapDrawable(a.resources, blur),
                    ColorDrawable(Color.argb(125, 0, 0, 0))
                )
            )
            glass?.film = Fx.accent(blur)
        }
    }

    /** A full-screen window with the dark glass card in the middle and its heading. */
    private fun sheet(a: Activity, icon: Int, title: String, subtitle: String, wide: Boolean = false): Triple<Dialog, Ui, LinearLayout> {
        val ui = Ui(a)
        val d = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        val root = FrameLayout(a)
        root.setOnClickListener { d.dismiss() }
        val card = ui.vbox()
        card.isClickable = true
        card.clipChildren = false
        card.clipToPadding = false
        // Liquid Glass: the light on its rim glides as the remote moves.
        val glass = ui.glass(Color.parseColor("#F21C1C21"), D.PANEL, 2)
        card.background = glass
        frost(a, root, glass)
        card.elevation = ui.uf(40)
        card.setPadding(ui.u(50), ui.u(56), ui.u(50), ui.u(46))
        val head = ui.hbox()
        if (icon != 0) {
            val i = ImageView(a)
            i.setImageResource(icon)
            i.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            head.addView(i, ui.ll(ui.u(40), ui.u(40), right = 18))
        }
        head.addView(ui.text(title, 42, C.TEXT, 700))
        card.addView(head, ui.ll(ui.wrap, ui.wrap, left = 24))
        if (subtitle.isNotEmpty()) {
            val st = ui.text(subtitle, 21, C.TEXT3, 400)
            st.setLineSpacing(0f, 1.2f)
            card.addView(st, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 12))
        }
        root.addView(card, FrameLayout.LayoutParams(ui.u(if (wide) 1100 else 760), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        d.setContentView(root)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        // The navigation tick, like everywhere else.
        val sound = Prefs(a).navSound
        root.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (sound && old != null && new != null) Sound.play()
            if (old != null && new != null) glass.sweep(Fx.lastDir)
        }
        return Triple(d, ui, card)
    }

    /** Shows [d] unless its page has closed; false when it was not shown. */
    fun safeShow(d: Dialog): Boolean {
        var c: android.content.Context? = d.context
        while (c is android.content.ContextWrapper && c !is Activity) c = c.baseContext
        if (c is Activity && (c.isFinishing || c.isDestroyed)) return false
        return try {
            d.show()
            true
        } catch (e: android.view.WindowManager.BadTokenException) {
            false
        }
    }

    private fun show(d: Dialog, card: View, focus: View?) {
        // A window asked for by a background job after its page closed (Back pressed meanwhile) used
        // to end LeXia ("BadTokenException"); such a window is simply not shown.
        if (!safeShow(d)) return
        (card.parent as? View)?.let { back ->
            back.alpha = 0f
            back.animate().alpha(1f).setDuration(220).start()
        }
        card.alpha = 0f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(D.MED).start()
        focus?.requestFocus()
    }

    /** Runs [ok] right away if there is no PIN, otherwise after the right PIN. */
    /** Wrong PINs in a row; after [PIN_TRIES] the PIN window waits [PIN_WAIT_MS] before it asks again. */
    private var pinWrong = 0
    private var pinLockedUntil = 0L
    private const val PIN_TRIES = 5
    private const val PIN_WAIT_MS = 60_000L

    fun pin(a: Activity, ok: () -> Unit, cancel: () -> Unit = {}) {
        val pin = Prefs(a).pin
        if (pin.isEmpty()) {
            ok()
            return
        }
        // Too many wrong tries: no guessing one after another, wait a minute.
        val wait = pinLockedUntil - android.os.SystemClock.elapsedRealtime()
        if (wait > 0) {
            Glass.toast(a, "Çok fazla yanlış PIN. ${(wait / 1000).coerceAtLeast(1)} saniye sonra tekrar dene")
            cancel()
            return
        }
        val (d, ui, card) = sheet(a, R.drawable.ic_lock, "PIN girin", "")
        val e = field(a, ui, "", "PIN", numeric = true, secret = true)
        card.addView(e, ui.ll(ui.match, ui.wrap, left = 24, right = 24, top = 30))
        var done = false
        d.setOnDismissListener { if (!done) cancel() }
        val check = {
            done = true
            d.dismiss()
            if (e.text.toString() == pin) {
                pinWrong = 0
                ok()
            } else {
                pinWrong++
                if (pinWrong >= PIN_TRIES) {
                    pinWrong = 0
                    pinLockedUntil = android.os.SystemClock.elapsedRealtime() + PIN_WAIT_MS
                    Glass.toast(a, "PIN $PIN_TRIES kez yanlış girildi. 1 dakika sonra tekrar dene")
                } else {
                    Glass.toast(a, "PIN yanlış")
                }
                cancel()
            }
        }
        bar(ui, card, "Tamam" to check, "Vazgeç" to { d.dismiss() })
        e.setOnEditorActionListener { _, id, _ ->
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { check(); true } else false
        }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        show(d, card, e)
    }
}

/** Set by settings to ask the home screen to drop its cached pictures. */
object Cache {
    @Volatile var clearRequested = false
}

/** Set by settings to start the screensaver as soon as the home screen shows. */
object Saver {
    @Volatile var previewRequested = false
}

/** Genres the home screen's "Sana göre" rows show right now, for their names in the settings. */
object GenreRows {
    @Volatile var names: List<String> = emptyList()
}
