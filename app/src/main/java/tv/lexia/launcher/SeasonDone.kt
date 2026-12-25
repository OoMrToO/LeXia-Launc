package tv.lexia.launcher

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * A season watched to its last episode: a full-screen celebration over the series' own picture, as
 * the film page looks. "✓ 2. SEZON TAMAM", the name in its own light, how many episodes, how long and
 * in how many days, and what comes next: the next season's first episode when it is out ("3. Sezona
 * başla", in the series' colour), or the day it comes ("3. Sezon 14 Mart'ta") with "Haber ver"
 * (Listem: the bell counts down to it) when the series is not followed yet; "Ana ekran". Geri closes.
 */
internal object SeasonDone {

    fun show(
        a: Activity,
        film: Pick,
        season: Int,
        seasonEpisodes: List<MediaEpisode>,
        /** Starts the next season's first episode; null when it is not out. */
        startNext: (() -> Unit)?,
        done: () -> Unit
    ) {
        val ui = Ui(a)
        val prefs = Prefs(a)
        val tr = Locale("tr", "TR")
        val m = ui.match
        val w = ui.wrap
        val d = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        var handled = false
        d.setOnDismissListener { if (!handled) done() }
        /** The series' colour from its picture (0 until it is in). */
        var accent = 0

        val root = FrameLayout(a)
        root.setBackgroundColor(Color.BLACK)
        val picture = ImageView(a)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        picture.alpha = 0f
        root.addView(picture, ui.fl(m, m))
        val left = View(a)
        left.background = ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT,
            Color.argb(242, 0, 0, 0), Color.argb(210, 0, 0, 0), Color.argb(120, 0, 0, 0), Color.argb(25, 0, 0, 0))
        root.addView(left, ui.fl(m, m))
        val low = View(a)
        low.background = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Color.TRANSPARENT, Color.argb(215, 0, 0, 0))
        root.addView(low, ui.fl(m, (a.resources.displayMetrics.heightPixels * 0.5f).toInt(), Gravity.BOTTOM))

        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        // The badge: a gold tick and the season.
        val badge = ui.text("✓   $season. SEZON TAMAM", 17, Color.parseColor("#F2D3A2"), 700)
        badge.letterSpacing = 0.18f
        badge.includeFontPadding = false
        badge.setPadding(ui.u(20), ui.u(10), ui.u(20), ui.u(10))
        badge.background = ui.round(Color.argb(46, 217, 165, 91), 24, 1, Color.argb(140, 217, 165, 91))
        col.addView(badge, ui.ll(w, w))
        val title = ui.text(film.title, 84, C.TEXT, 800)
        title.letterSpacing = -0.025f
        title.maxLines = 2
        title.maxWidth = ui.u(1050)
        title.ellipsize = TextUtils.TruncateAt.END
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        val logo = ImageView(a)
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(w, w, top = 24))
        col.addView(title, ui.ll(w, w, top = 18))
        LogoName.of(a, ui, film, title, logo, LogoName.Place.PAGE)

        // The numbers, large: episodes, time, days.
        val stats = ui.hbox()
        fun stat(value: String, what: String) {
            val box = ui.vbox()
            box.addView(ui.text(value, 44, C.TEXT, 800))
            box.addView(ui.text(what, 18, C.TEXT2, 500), ui.ll(w, w, top = 2))
            stats.addView(box, ui.ll(w, w, right = 48))
        }
        stat(seasonEpisodes.size.toString(), "bölüm")
        val minutes = seasonEpisodes.sumOf { it.runtime }
        if (minutes > 0) stat(if (minutes >= 60) "${minutes / 60} sa ${minutes % 60} dk" else "$minutes dk", "izledin")
        // In how many days: from the first episode played to the last (each episode's last play).
        val store = MediaPlaybackStore(a)
        val times = seasonEpisodes.map { store.updatedAt(it.id) }.filter { it > 0L }
        if (times.size >= 2) {
            val tz = java.util.TimeZone.getDefault()
            fun dayOf(t: Long) = (t + tz.getOffset(t)) / 86_400_000L
            val days = (dayOf(times.max()) - dayOf(times.min()) + 1).toInt()
            if (days in 1..365) stat(if (days == 1) "Tek gün" else "$days gün", "içinde bitirdin")
        }
        col.addView(stats, ui.ll(w, w, top = 30))

        // What comes next: out already, a known day, or nothing yet.
        val next = Episodes.of(film)?.takeIf { it.season > season }
        // "14 Mart'ta": the suffix follows the month's sound.
        val day = next?.let {
            try {
                val at = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(it.date)!!
                val c = java.util.Calendar.getInstance()
                c.setTime(at)
                val sfx = arrayOf("'ta", "'ta", "'ta", "'da", "'ta", "'da", "'da", "'ta", "'de", "'de", "'da", "'ta")
                SimpleDateFormat("d MMMM", tr).format(at) + sfx[c.get(java.util.Calendar.MONTH)]
            } catch (_: Exception) {
                null
            }
        }
        val nextLine = when {
            startNext != null -> "Sıradaki: ${season + 1}. Sezon hazır"
            day != null -> "${season + 1}. Sezon $day geliyor"
            else -> ""
        }
        if (nextLine.isNotEmpty()) col.addView(ui.text(nextLine, 24, C.TEXT, 500).also { it.alpha = 0.88f }, ui.ll(w, w, top = 34))

        // As the film page (HomeLook): the main step filled with the series' colour, the rest round glass.
        val buttons = ui.hbox()
        buttons.clipChildren = false
        buttons.clipToPadding = false
        buttons.gravity = Gravity.TOP
        var first: View? = null
        var play: android.widget.TextView? = null
        if (startNext != null) {
            val go = HomeLook.play(ui, a, "${season + 1}. Sezona başla") { accent }
            go.setOnClickListener {
                handled = true
                d.dismiss()
                startNext()
            }
            buttons.addView(go, ui.ll(w, ui.u(76), right = 22))
            first = go
            play = go
        } else if (day != null && prefs.watchlist.none { it.key == film.key }) {
            val tell = HomeLook.round(ui, a, "Haber ver", R.drawable.ic_bell) { accent }
            tell.setOnClickListener {
                prefs.watchlist = listOf(film) + prefs.watchlist
                Glass.toast(a, "${season + 1}. Sezon yaklaşınca zilde geri sayım başlayacak")
                d.dismiss()
            }
            buttons.addView(tell, ui.ll(w, w, left = 8, right = 8))
            first = tell
        }
        val home = HomeLook.round(ui, a, "Ana ekran", R.drawable.ic_home) { accent }
        home.setOnClickListener {
            d.dismiss()
            try {
                a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } catch (_: Exception) {
            }
        }
        buttons.addView(home, ui.ll(w, w, left = 8, right = 8))
        if (first == null) first = home
        col.addView(buttons, ui.ll(w, w, top = 30))

        val lp = FrameLayout.LayoutParams(w, w, Gravity.CENTER_VERTICAL or Gravity.START)
        lp.leftMargin = ui.u(110)
        root.addView(col, lp)
        d.setContentView(root)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        Dialogs.safeShow(d)

        // The series' picture fades in; its colour lights the name and the main button.
        Img.load(a, Img.backdropSize(a.resources.displayMetrics.widthPixels),
            film.backdrop.ifEmpty { film.poster }, a.resources.displayMetrics.widthPixels, picture) { ok ->
            if (!ok) return@load
            picture.animate().alpha(1f).setDuration(if (Fx.lite) 0L else 700L).start()
            val bmp = (picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                ?: ((picture.drawable as? android.graphics.drawable.TransitionDrawable)?.let { it.getDrawable(it.numberOfLayers - 1) } as? android.graphics.drawable.BitmapDrawable)?.bitmap
            val c = bmp?.let { Fx.accent(it) } ?: 0
            if (c != 0) {
                accent = c
                HomeLook.tintTitle(title, c)
                play?.let { HomeLook.stylePlay(ui, it, c) }
            }
        }
        if (!Fx.lite) {
            col.alpha = 0f
            col.translationY = ui.uf(30)
            col.animate().alpha(1f).translationY(0f).setStartDelay(150).setDuration(600)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        first.requestFocus()
    }
}
