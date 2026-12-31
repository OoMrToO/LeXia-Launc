package tv.lexia.launcher

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Film gecesi: a film planned for a time tonight. The home screen counts down to it, and at that
 * time a full-screen card opens the film's platform, its trailer or its page.
 */
object MovieNight {
    class Plan(val film: Pick, val at: Long)

    /** The plan, while it is still ahead or at most three hours past. */
    fun get(prefs: Prefs): Plan? {
        val s = prefs.movieNight
        if (s.isEmpty()) return null
        return try {
            val o = JSONObject(s)
            val at = o.getLong("at")
            if (System.currentTimeMillis() > at + 3 * 3600_000L) {
                prefs.movieNight = ""
                null
            } else Plan(Pick.from(o.getJSONObject("film")), at)
        } catch (e: Exception) {
            prefs.movieNight = ""
            null
        }
    }

    fun clear(prefs: Prefs) {
        prefs.movieNight = ""
    }

    /** A formatter of its own each time: the bell's list is made in the background, and one is not for two at once. */
    fun time(at: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(at))

    /** "Bu akşam 21:00" or "Yarın 21:00"; "Dün 23:00" while a plan just past is still kept ([get]). */
    fun day(at: Long): String {
        val c = Calendar.getInstance()
        val today = c.get(Calendar.DAY_OF_YEAR)
        c.timeInMillis = at
        return (if (c.get(Calendar.DAY_OF_YEAR) == today) "Bu akşam " else if (at < System.currentTimeMillis()) "Dün " else "Yarın ") + time(at)
    }

    /** "2 sa 10 dk", "25 dk". */
    fun left(at: Long): String {
        val m = ((at - System.currentTimeMillis() + 59_999) / 60_000).coerceAtLeast(0)
        return lengthText(m.toInt())
    }

    /** Asks the time; today's evening slots still ahead, otherwise tomorrow's. */
    fun choose(a: Activity, film: Pick, done: () -> Unit) {
        val prefs = Prefs(a)
        val slots = listOf(19 to 0, 20 to 0, 20 to 30, 21 to 0, 21 to 30, 22 to 0, 23 to 0)
        val now = System.currentTimeMillis()
        fun at(dayOffset: Int, h: Int, m: Int): Long {
            val c = Calendar.getInstance()
            c.add(Calendar.DAY_OF_YEAR, dayOffset)
            c.set(Calendar.HOUR_OF_DAY, h)
            c.set(Calendar.MINUTE, m)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
        var times = slots.map { at(0, it.first, it.second) }.filter { it > now + 10 * 60_000L }
        if (times.isEmpty()) times = slots.map { at(1, it.first, it.second) }
        val names = times.map { day(it) }
        Dialogs.list(a, "Akşam planı", names.map { it to "" }, subtitle = film.title, icon = R.drawable.ic_moon) { i ->
            val o = JSONObject().put("at", times[i]).put("film", film.toJson())
            prefs.movieNight = o.toString()
            // The plan as a cinema ticket.
            Ticket.show(a, film, times[i])
            done()
        }
    }

    /** At the planned time: the film's picture full screen and what to do now. */
    fun card(a: Activity, ui: Ui, plan: Plan, openDetail: (Pick) -> Unit) {
        val prefs = Prefs(a)
        prefs.movieNightShown = plan.at
        val film = plan.film
        val d = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        val root = FrameLayout(a)
        root.setBackgroundColor(C.BG)
        val img = ImageView(a)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.alpha = 0f
        // As the home screen's film: at the top right, melting into the page where the words are.
        val scene = FrameLayout(a)
        HomeLook.scene(scene)
        scene.addView(img, ui.fl(ui.match, ui.match))
        root.addView(scene, ui.fl(ui.match, ui.match))
        val shade = Shade(a, Shades.HOME)
        root.addView(shade, ui.fl(ui.match, ui.match))

        var tone = 0
        val col = ui.vbox()
        col.gravity = Gravity.START
        col.clipChildren = false
        col.clipToPadding = false
        val label = HomeLook.eyebrow(ui, "AKŞAM PLANI  ·  ${time(plan.at)}")
        col.addView(label, ui.ll(ui.wrap, ui.wrap))
        val title = ui.text(film.title, 84, C.TEXT, 800)
        title.letterSpacing = -0.045f
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        val logo = ImageView(a)
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 20))
        col.addView(title, ui.ll(ui.wrap, ui.wrap, top = 14))
        LogoName.of(a, ui, film, title, logo, LogoName.Place.PAGE)
        col.addView(ui.text("Işıkları kıs, keyifli seyirler.", 28, C.TEXT, 400).also { it.alpha = 0.9f }, ui.ll(ui.wrap, ui.wrap, top = 16))
        val meta = ui.hbox()
        meta.gravity = Gravity.CENTER_VERTICAL
        if (film.imdb > 0) meta.addView(HomeLook.imdb(ui, film.imdb), ui.ll(ui.wrap, ui.wrap, right = 18))
        meta.addView(ui.text(film.details(), 22, C.TEXT2, 500))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 20))

        // The ticket waits at the bottom right; "İzle" tears its stub off and starts the film.
        val ticket = Ticket.build(a, ui, film, plan.at)
        val tlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END)
        tlp.rightMargin = ui.u(30)
        tlp.bottomMargin = ui.u(70)
        ticket.view.scaleX = 0.78f
        ticket.view.scaleY = 0.78f

        val buttons = ui.hbox()
        buttons.gravity = Gravity.CENTER_VERTICAL
        buttons.clipChildren = false
        buttons.clipToPadding = false
        val start = HomeLook.play(ui, a, "İzle") { tone }
        start.setOnClickListener {
            Ticket.tear(ticket.stub) {
                clear(prefs)
                d.dismiss()
                MediaSourcePickerActivity.open(a, film)
            }
        }
        buttons.addView(start, ui.ll(ui.wrap, ui.u(HomeLook.CAPSULE), right = 14))
        fun round(name: String, icon: Int, go: () -> Unit) {
            val b = HomeLook.round(ui, a, name, icon) { tone }
            b.setOnClickListener { go() }
            buttons.addView(b, ui.ll(ui.wrap, ui.wrap, right = 14))
        }
        if (film.hasTrailer) round("Fragman", R.drawable.ic_film) { TrailerActivity.open(a, film) }
        round("Detaylar", R.drawable.ic_info) {
            d.dismiss()
            openDetail(film)
        }
        round("Kapat", R.drawable.ic_close) {
            clear(prefs)
            d.dismiss()
        }
        col.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 40))

        val clp = ui.fl(ui.u(900), ui.wrap, Gravity.CENTER_VERTICAL or Gravity.START)
        clp.leftMargin = ui.u(TopMenu.SIDE)
        root.addView(col, clp)
        root.addView(ticket.view, tlp)
        d.setContentView(root)
        d.setOnCancelListener { clear(prefs) }
        Dialogs.safeShow(d)
        buttons.getChildAt(0)?.requestFocus()
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(D.SLOW).start()
        if (film.backdrop.isNotEmpty()) {
            val w = a.resources.displayMetrics.widthPixels
            Thread {
                val b = Net.bitmap("https://image.tmdb.org/t/p/" + (Img.backdropSize(w)) + film.backdrop, w, true)
                val c = b?.let { Fx.accent(it) } ?: 0
                val need = b?.let(shade::need)
                a.runOnUiThread {
                    if (b != null && d.isShowing) {
                        shade.suit(need, 2_400)
                        // The film's own colour: its name and İzle.
                        if (c != 0) {
                            tone = c
                            HomeLook.tintTitle(title, c)
                            HomeLook.stylePlay(ui, start, c)
                        }
                        img.setImageBitmap(b)
                        img.scaleX = 1.06f
                        img.scaleY = 1.06f
                        img.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(2400).start()
                    }
                }
            }.start()
        }
    }
}
