package tv.lexia.launcher

import android.app.Activity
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

    /**
     * The key for [skip], on the "Sıradaki" card and beside the film's name while its trailer begins. In words:
     * "▶" was taken for the remote's play key (kullanıcı, 26 Aralık).
     */
    const val SKIP_HINT = "Sağ tuş: bu filmi geç"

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

    /**
     * ▶ on the screensaver (kullanıcı, 26 Aralık: "beğenmedim, uyandırmadan atlayayım"): [p] rests as one cut short
     * and does not come again in this screensaver. What is left of [films], the next one in [p]'s place.
     */
    fun skip(prefs: Prefs, films: List<Pick>, p: Pick): List<Pick> {
        mark(prefs, p.key, cut = true)
        return films.filter { it.key != p.key }.ifEmpty { films }
    }

    /** Films whose trailer is not resting first, as they were; then the rest, the soonest back first. */
    fun order(prefs: Prefs, films: List<Pick>): List<Pick> {
        val m = read(prefs)
        val (rest, fresh) = films.partition { m.containsKey(it.key) }
        return fresh + rest.sortedBy { m[it.key] ?: 0L }
    }

    /**
     * The place in [films], from [from] on, of one whose trailer comes: one that has none, or whose trailer was
     * seen while others' were not, is passed over while trailers play (TV, 17 Aralık: pictures stood there without
     * theirs; the home screen's own screensaver too since 25 Aralık).
     */
    fun coming(prefs: Prefs, films: List<Pick>, from: Int): Int {
        val at = from.mod(films.size)
        val ok = allowed(prefs, films)
        return films.indices.map { (at + it) % films.size }.firstOrNull { films[it].homeTrailer.isNotBlank() && ok(films[it]) } ?: at
    }

    /** May the screensaver play [p]'s trailer? A resting one only when no film in [films] has a fresh one. */
    /** [allow] for every film at once: the record is read once. */
    fun allowed(prefs: Prefs, films: List<Pick>): (Pick) -> Boolean {
        val m = read(prefs)
        val fresh = films.any { it.homeTrailer.isNotBlank() && !m.containsKey(it.key) }
        return { p -> !m.containsKey(p.key) || !fresh }
    }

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
 * The pictures the screensaver showed while LeXia runs (kullanıcı, 24 Aralık: "görsellerinin mantığı"): films seen
 * last wait at the back, so a long evening does not begin with the same ones each time, and a film that comes
 * round again comes with another of its own scenes. Main thread only.
 */
internal object SaverScenes {
    /** How often each film was shown; the one seen last stands last. */
    private val times = LinkedHashMap<String, Int>()

    fun seen(p: Pick) {
        val n = times.remove(p.key) ?: 0
        times[p.key] = n + 1
    }

    /** [p] is on the screen already: it goes on with the picture it has. */
    fun first(p: Pick) { times.remove(p.key) }

    fun order(films: List<Pick>): List<Pick> {
        if (times.isEmpty()) return films
        val at = HashMap<String, Int>()
        for (k in times.keys) at[k] = at.size + 1
        return films.sortedBy { at[it.key] ?: 0 }
    }

    /** The picture [p] comes with this time; one chosen by hand ("Resmini seç") always. */
    fun of(p: Pick): String {
        val n = times[p.key] ?: 0
        if (n == 0 || p.looks.size < 2 || Looks.picked(p.kind, p.id) != null) return p.backdrop
        val all = (listOf(p.backdrop) + p.looks.map { it.path }).distinct()
        return all[n % all.size]
    }

    internal fun forget() = times.clear()
}

/**
 * Ekran koruyucu › "Dönüşümlü": a few trailers, then a few films' pictures, then trailers again.
 * Both screensavers (the home screen's and the pages') count with it. A film whose trailer does not come
 * takes no trailer's place.
 */
internal class SaverTurn {
    private var count = 0

    /** The next film may play its trailer (else its picture only). */
    var trailers = true
        private set

    fun trailer() = step(TRAILERS)

    fun picture() {
        if (!trailers) step(PICTURES)
    }

    private fun step(of: Int) {
        if (++count < of) return
        count = 0
        trailers = !trailers
    }

    companion object {
        const val TRAILERS = 3
        const val PICTURES = 6

        /**
         * Trailers come with the chosen look, for as long as the screensaver stays. They stopped after half an hour
         * (three hours, alternating) and only pictures came (kullanıcı, 28 Aralık), though since 26 Aralık the
         * screensaver itself stays until the remote is touched.
         */
        fun plays(style: String): Boolean = style == "trailers" || style == "mix"
    }
}

/**
 * "Sıradaki": between two trailers of the screensaver, a short card low on the left, as the film pages:
 * its logo (or name), year, genres and IMDb, and the hints: Listem on the red key, past it on ▶. It stays
 * while the trailer gets ready, at least two seconds, then the trailer comes up behind it.
 */
class SaverNextCard(private val a: Activity, private val ui: Ui) : FrameLayout(a) {

    private val shade = View(a)
    private val col = ui.vbox()
    private val label = HomeLook.eyebrow(ui, "SIRADAKİ")
    private val logo = ImageView(a)
    private val title = ui.text("", 76, C.TEXT, 800).apply { letterSpacing = -0.05f; includeFontPadding = false }
    private val meta = ui.text("", 23, C.TEXT, 700)
    private val hint = ui.hbox()
    private val dot = View(a)
    private val hintText = ui.text("", 18, C.TEXT, 700)
    private val skipText = ui.text(SaverMemory.SKIP_HINT, 18, C.TEXT, 700)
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
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.BL_TR,
            intArrayOf(Color.argb(235, 11, 12, 14), Color.argb(190, 11, 12, 14), Color.argb(110, 11, 12, 14), Color.argb(70, 11, 12, 14))
        )
        addView(shade, LayoutParams(-1, -1))
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.maxWidth = ui.u(1400)
        title.maxWidth = ui.u(1200)
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        meta.maxWidth = ui.u(1400)
        meta.maxLines = 1
        meta.ellipsize = android.text.TextUtils.TruncateAt.END
        hintText.maxWidth = ui.u(1400)
        hintText.maxLines = 1
        hintText.ellipsize = android.text.TextUtils.TruncateAt.END
        for (t in listOf(title, meta, hintText, skipText)) t.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        dot.background = ui.round(Color.parseColor("#E53935"), 7)
        hint.gravity = Gravity.CENTER_VERTICAL
        val red = ui.hbox()
        red.gravity = Gravity.CENTER_VERTICAL
        red.addView(dot, ui.ll(ui.u(14), ui.u(14), right = 11))
        red.addView(hintText)
        // Each key on its own chip, as the chips of the pages.
        for (v in listOf(red, skipText)) {
            v.background = ui.round(Color.argb(30, 255, 255, 255), 23, 1, Color.argb(36, 255, 255, 255))
            v.setPadding(ui.u(20), ui.u(10), ui.u(20), ui.u(10))
        }
        hint.addView(red)
        hint.addView(skipText, ui.ll(ui.wrap, ui.wrap, left = 12))
        col.addView(label)
        col.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 22))
        col.addView(title, ui.ll(ui.wrap, ui.wrap, top = 18))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 18))
        col.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 34))
        addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START).apply { setMargins(ui.u(SaverCorner.SIDE), 0, 0, ui.u(SaverCorner.FOOT)) })
    }

    /** [p] comes next; [kind] the screensaver's heading for it. */
    fun show(p: Pick, inList: Boolean, kind: String = "") {
        film = p
        // Where it comes from: "SIRADAKİ  ·  PLATFORMA GELİYOR  ·  20 ARALIK".
        label.text = if (kind.isBlank()) "SIRADAKİ" else "SIRADAKİ  ·  " + kind.trim()
        title.text = p.title
        HomeLook.tintTitle(title, 0)
        LogoName.name(title, logo)
        logo.setImageDrawable(null)
        if (p.logo.isNotEmpty()) LogoName.wait(title, logo)
        if (p.logo.isNotEmpty()) Img.load(a, Img.logoSize(ui.u(760)), p.logo, ui.u(760), logo, opaque = false, logo = true) { ok ->
            if (film === p) {
                Img.bitmapOf(logo)?.takeIf { ok }?.let { HomeLook.logo(logo, it, ui, 760, 230, 105_000) }
                if (ok) LogoName.came(title, logo) else LogoName.name(title, logo)
            }
        }
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year)
        if (p.genres.isNotEmpty()) bits.add(p.genreWords(2))
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        meta.text = SaverWords.lit(bits.joinToString("   ·   "))
        meta.visibility = if (bits.isEmpty()) View.GONE else View.VISIBLE
        listed(inList)
        shownAt = System.currentTimeMillis()
        up = false
        removeCallbacks(giveUp)
        // A trailer that does not come: the card goes, the picture stays.
        postDelayed(giveUp, 6_000)
        visibility = View.VISIBLE
        animate().cancel()
        col.translationY = ui.uf(22)
        col.animate().translationY(0f).setDuration(700).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        animate().alpha(1f).setDuration(450).start()
    }

    /** The red key's hint, as Listem stands for this film. */
    fun listed(inList: Boolean) {
        hintText.text = if (inList) "Listenden çıkar" else "Listeme ekle"
    }

    /** The card is on screen for a film (it goes two seconds after the trailer comes). */
    val showing: Boolean get() = visibility == View.VISIBLE && film != null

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

/**
 * While a screensaver trailer plays, which film it is (TV, 16 Aralık: "hangi filmin oynadığını
 * göremiyoruz"). As a film's opening credit (TV photo, 21 Aralık: the big logo with its lines stood
 * half over the picture, "oraya yabancı"): one quiet line high on the left, the film's logo small,
 * a thin rule, then what it is to us and its year and IMDb, and the key that goes past it, over a soft shade from the screen's top
 * edge. It comes once the "Sıradaki" card has gone, stays [STAY_MS] and leaves the picture alone.
 */
class SaverNowTag(private val a: Activity, private val ui: Ui) : FrameLayout(a) {

    private val shade = View(a)
    private val row = ui.hbox()
    private val words = ui.vbox()
    private val status = ui.hbox()
    private val kindText = ui.label("")
    private val logo = ImageView(a)
    private val title = ui.text("", 24, C.TEXT, 700)
    private val rule = View(a)
    private val meta = ui.text("", 16, C.TEXT2, 600)
    private val skip = ui.text(SaverMemory.SKIP_HINT, 16, C.TEXT2, 600)
    private val tr = Locale("tr", "TR")
    private var film: Pick? = null
    private val leave = Runnable { hide() }

    init {
        alpha = 0f
        visibility = View.GONE
        isFocusable = false
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(150, 0, 0, 0), Color.argb(60, 0, 0, 0), Color.TRANSPARENT)
        )
        addView(shade, ui.fl(ui.match, ui.u(240), Gravity.TOP))
        title.maxLines = 1
        title.maxWidth = ui.u(520)
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        meta.maxLines = 1
        meta.maxWidth = ui.u(620)
        meta.ellipsize = android.text.TextUtils.TruncateAt.END
        meta.letterSpacing = 0.04f
        for (t in listOf(title, meta, skip)) t.setShadowLayer(ui.uf(12), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        rule.setBackgroundColor(Color.argb(90, 255, 255, 255))
        // What the film is to us now ("YAKINDA · 20 ARALIK", the platform's logo and "YENİ"), over its facts.
        status.gravity = Gravity.CENTER_VERTICAL
        kindText.letterSpacing = 0.2f
        kindText.maxLines = 1
        kindText.maxWidth = ui.u(520)
        kindText.ellipsize = android.text.TextUtils.TruncateAt.END
        kindText.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        status.addView(kindText)
        words.addView(status, ui.ll(ui.wrap, ui.wrap, bottom = 4))
        words.addView(meta, ui.ll(ui.wrap, ui.wrap))
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(logo, ui.ll(ui.wrap, ui.wrap))
        row.addView(title, ui.ll(ui.wrap, ui.wrap))
        row.addView(rule, ui.ll(ui.u(2), ui.u(36), left = 24, right = 24))
        row.addView(words, ui.ll(ui.wrap, ui.wrap))
        row.addView(skip, ui.ll(ui.wrap, ui.wrap, left = 48))
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        lp.setMargins(ui.u(SaverCorner.SIDE), ui.u(48), 0, 0)
        addView(row, lp)
    }

    /** [p]'s trailer is about to start: its logo is fetched now, so it is ready when the trailer shows. */
    fun prepare(p: Pick, kind: String = "") {
        film = p
        // The day's list itself is no news about the film: no line then.
        val said = kind.trim().takeUnless { it.isEmpty() || it == "GÜNÜN FİLMLERİ" }.orEmpty()
        // The platform's name not at all: its trailer writes it in its own corner already (TV photo,
        // 21 Aralık: "NETFLIX" on the right in the picture and on the left in ours).
        // Compared without the Turkish İ: "NETFLİX" (Turkish capitals) and "NETFLIX" are one name.
        fun plain(x: String) = x.trim().uppercase(Locale.ROOT).replace('İ', 'I')
        val platform = plain(p.provider)
        val k = said.split("·").map { it.trim() }.filter { it.isNotEmpty() && (platform.isEmpty() || plain(it) != platform) }
            .joinToString("  ·  ")
        kindText.text = k
        kindText.setTextColor(Color.argb(235, 255, 255, 255))
        status.visibility = if (k.isEmpty()) View.GONE else View.VISIBLE
        kindText.visibility = if (k.isEmpty()) View.GONE else View.VISIBLE
        title.text = p.title
        title.visibility = View.VISIBLE
        logo.setImageDrawable(null)
        logo.visibility = View.GONE
        if (p.logo.isNotEmpty()) Img.load(a, "w300", p.logo, ui.u(260), logo, opaque = false, logo = true) { ok ->
            if (ok && film === p) {
                Img.bitmapOf(logo)?.let { HomeLook.logo(logo, it, ui, 260, 70, 10_600) }
                logo.visibility = View.VISIBLE
                title.visibility = View.GONE
            }
        }
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year.take(4))
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        meta.text = SaverWords.lit(bits.joinToString("  ·  "))
        meta.visibility = if (bits.isEmpty()) View.GONE else View.VISIBLE
        // Nothing to say beside the name: no rule standing alone.
        rule.visibility = if (k.isEmpty() && bits.isEmpty()) View.GONE else View.VISIBLE
        hide(now = true)
    }

    /** The trailer is on screen: the name comes after [delay] (the "Sıradaki" card's time), then goes. */
    fun up(delay: Long, ms: Long = 900) {
        if (film == null) return
        going = false
        removeCallbacks(leave)
        visibility = View.VISIBLE
        animate().cancel()
        row.animate().cancel()
        row.translationX = -ui.uf(18)
        animate().alpha(1f).setStartDelay(delay).setDuration(ms).start()
        row.animate().translationX(0f).setStartDelay(delay).setDuration(ms + 200)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        postDelayed(leave, delay + STAY_MS)
    }

    /** ⓘ on the remote: the line comes at once and goes by itself as always; pressed while it stands, it goes. */
    fun asked() {
        if (visibility == View.VISIBLE && alpha > 0.5f && !going) hide(ms = 350) else up(0, 350)
    }

    private var going = false

    fun hide(now: Boolean = false, ms: Long = 1200) {
        going = true
        removeCallbacks(leave)
        animate().cancel()
        if (now || visibility != View.VISIBLE) {
            alpha = 0f
            visibility = View.GONE
        } else {
            animate().alpha(0f).setStartDelay(0).setDuration(ms).withEndAction { visibility = View.GONE }.start()
        }
    }

    companion object {
        /** How long the name stays over the trailer: then the picture is the film's alone. */
        const val STAY_MS = 9_000L
    }
}
