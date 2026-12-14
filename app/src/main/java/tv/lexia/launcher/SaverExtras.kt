package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale

/**
 * Which trailers the screensaver showed lately (13 Aralık, kullanıcı seçti): a trailer seen to the
 * end does not come back for a week; one the remote cut short (the screensaver woken under it)
 * for two. When every film's trailer is resting, the oldest ones come back first.
 */
object SaverMemory {
    private const val DAY = 86_400_000L

    private fun read(prefs: Prefs): MutableMap<String, Long> = try {
        val o = JSONObject(prefs.saverSeen.ifEmpty { "{}" })
        val now = System.currentTimeMillis()
        val out = HashMap<String, Long>()
        for (k in o.keys()) o.optLong(k).takeIf { it > now }?.let { out[k] = it }
        out
    } catch (e: Exception) {
        HashMap()
    }

    /** The trailer of [key] was shown: to the end ([cut] false) or cut short. */
    fun mark(prefs: Prefs, key: String, cut: Boolean) {
        if (key.isEmpty()) return
        val m = read(prefs)
        m[key] = System.currentTimeMillis() + (if (cut) 14 else 7) * DAY
        prefs.saverSeen = JSONObject(m as Map<*, *>).toString()
    }

    /** Films whose trailer is not resting first, as they were; then the rest, the soonest back first. */
    fun order(prefs: Prefs, films: List<Pick>): List<Pick> {
        val m = read(prefs)
        val (rest, fresh) = films.partition { m.containsKey(it.key) }
        return fresh + rest.sortedBy { m[it.key] ?: 0L }
    }

    /** May the screensaver play [p]'s trailer? A resting one only when no film in [films] has a fresh one. */
    fun allow(prefs: Prefs, films: List<Pick>, p: Pick): Boolean {
        val m = read(prefs)
        if (!m.containsKey(p.key)) return true
        return films.none { it.homeTrailer.isNotBlank() && !m.containsKey(it.key) }
    }

    /** Kırmızı tuş on the screensaver: the film goes into Listem, or out of it. True: added. */
    fun toggleList(prefs: Prefs, p: Pick): Boolean {
        val list = prefs.watchlist
        val adding = list.none { it.key == p.key }
        prefs.watchlist = if (adding) listOf(p) + list else list.filter { it.key != p.key }
        return adding
    }

    fun said(p: Pick, added: Boolean): String =
        if (added) "Listene eklendi: ${p.title}" else "Listenden çıkarıldı: ${p.title}"
}

/**
 * "Sıradaki": between two trailers of the screensaver, a short card in the film's own colour with
 * its logo (or name), year, genres and IMDb, and the hint for Listem on the red key. It stays
 * while the trailer gets ready, at least two seconds, then the trailer comes up behind it.
 */
class SaverNextCard(private val a: Activity, private val ui: Ui) : FrameLayout(a) {

    private val glow = View(a)
    private val col = ui.vbox()
    private val label = ui.label("SIRADAKİ")
    private val logo = ImageView(a)
    private val title = ui.text("", 56, C.TEXT, 600)
    private val meta = ui.text("", 22, C.TEXT2, 600)
    private val hint = ui.hbox()
    private val dot = View(a)
    private val hintText = ui.text("", 18, C.TEXT2, 600)
    private val tr = Locale("tr", "TR")
    private var shownAt = 0L
    private var up = false
    private val giveUp = Runnable {
        val came = up
        hide()
        if (!came) onGaveUp?.invoke()
    }

    /** The card went without its trailer ever coming: the screensaver's words come back. */
    var onGaveUp: (() -> Unit)? = null

    var film: Pick? = null
        private set

    init {
        alpha = 0f
        visibility = View.GONE
        setBackgroundColor(Color.argb(150, 0, 0, 0))
        addView(glow, LayoutParams(-1, -1))
        col.gravity = Gravity.CENTER_HORIZONTAL
        label.letterSpacing = 0.26f
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.maxWidth = ui.u(1400)
        logo.adjustViewBounds = true
        logo.maxWidth = ui.u(620)
        logo.maxHeight = ui.u(170)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        title.gravity = Gravity.CENTER
        title.maxWidth = ui.u(1200)
        title.maxLines = 2
        for (t in listOf(title, meta, hintText)) t.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        dot.background = ui.round(Color.parseColor("#E53935"), 7)
        hint.gravity = Gravity.CENTER_VERTICAL
        hint.addView(dot, ui.ll(ui.u(14), ui.u(14), right = 10))
        hint.addView(hintText)
        col.addView(label)
        col.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 22))
        col.addView(title, ui.ll(ui.wrap, ui.wrap, top = 18))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 18))
        col.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 34))
        addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER))
    }

    /** [p] comes next; [picture] (its backdrop) gives the colour; [kind] the screensaver's heading for it. */
    fun show(p: Pick, picture: Bitmap?, inList: Boolean, kind: String = "") {
        film = p
        // Where it comes from: "SIRADAKİ  ·  PLATFORMA GELİYOR  ·  20 ARALIK".
        label.text = if (kind.isBlank()) "SIRADAKİ" else "SIRADAKİ  ·  " + kind.trim()
        val c = picture?.let { Fx.accent(it) }?.takeIf { it != 0 } ?: Color.parseColor("#E8DCC8")
        label.setTextColor(c)
        glow.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = ui.uf(760)
            colors = intArrayOf(Color.argb(70, Color.red(c), Color.green(c), Color.blue(c)), Color.TRANSPARENT)
        }
        title.text = p.title
        // The name as on a cinema poster, in the film's light (when its logo does not come).
        HomeLook.tintTitle(title, c)
        title.visibility = View.VISIBLE
        logo.setImageDrawable(null)
        logo.visibility = View.GONE
        if (p.logo.isNotEmpty()) Img.load(a, "w500", p.logo, ui.u(620), logo, opaque = false, skipDark = true) { ok ->
            if (ok && film === p) {
                logo.visibility = View.VISIBLE
                title.visibility = View.GONE
            }
        }
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year)
        if (p.genres.isNotEmpty()) bits.add(p.genres.take(2).joinToString(", "))
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        meta.text = bits.joinToString("   ·   ")
        meta.visibility = if (bits.isEmpty()) View.GONE else View.VISIBLE
        listed(inList)
        shownAt = System.currentTimeMillis()
        up = false
        removeCallbacks(giveUp)
        // A trailer that does not come: the card goes, the picture stays.
        postDelayed(giveUp, 6_000)
        visibility = View.VISIBLE
        animate().cancel()
        col.scaleX = 0.96f
        col.scaleY = 0.96f
        col.animate().scaleX(1f).scaleY(1f).setDuration(700).start()
        animate().alpha(1f).setDuration(450).start()
    }

    /** The red key's hint, as Listem stands for this film. */
    fun listed(inList: Boolean) {
        hintText.text = if (inList) "Listenden çıkar" else "Listeme ekle"
    }

    /** The trailer is on screen: the card goes after its two seconds. */
    fun trailerUp() {
        if (visibility != View.VISIBLE || film == null) return
        up = true
        removeCallbacks(giveUp)
        postDelayed(giveUp, (2_000 - (System.currentTimeMillis() - shownAt)).coerceAtLeast(0))
    }

    /** The trailer would not play: the card goes now. */
    fun failed() {
        if (visibility == View.VISIBLE && film != null) {
            removeCallbacks(giveUp)
            giveUp.run()
        }
    }

    fun hide(now: Boolean = false) {
        removeCallbacks(giveUp)
        film = null
        animate().cancel()
        if (now) {
            alpha = 0f
            visibility = View.GONE
        } else if (visibility == View.VISIBLE) {
            animate().alpha(0f).setDuration(600).withEndAction { visibility = View.GONE }.start()
        }
    }
}
