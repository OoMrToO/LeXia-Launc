package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.Locale

/**
 * The home screen's top half while the remote is down in the rows, as on Apple TV: the poster
 * under the remote fills the screen behind (its picture cross-fading in) and its logo, facts and
 * story stand at the top; on a platform's tile, what is new there. Rest on a poster a few seconds
 * and its picture turns into its trailer, without sound (Ayarlar › Görünüm's hero trailer setting
 * covers it too). Back on the film at the top, it all fades and the home screen's own film returns.
 *
 * Under the rows the poster's picture lives on as its atmosphere: a small, heavily blurred and
 * darkened copy, made once per film off the main thread and kept in a little cache, rising from
 * the bottom of the screen in the film's own colours and cross-fading with the picture. No
 * picture (or one that will not load): the LeXia background, never the previous film's.
 */
internal class HomePeek(
    private val activity: Activity,
    private val ui: Ui,
    stage: FrameLayout,
    ambience: FrameLayout,
    content: FrameLayout,
    /** What lies over the pictures. */
    shade: Shade? = null
) {

    private val tr = Locale("tr", "TR")
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val backs = arrayOf(ImageView(activity), ImageView(activity))
    private val glows = arrayOf(ImageView(activity), ImageView(activity))
    private val behind = Behind(activity, backs[0], backs[1], full = { Img.homeFullColour }, work = { path, b -> glowOf(path, b) }, shade = shade, empty = {
        ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK)
    })
    /** The picture's atmosphere, changing with it. */
    private val glow = Dissolve(glows[0], glows[1])

    private val panel = LinearLayout(activity)
    private val kicker = ui.label("", C.TEXT2)
    private val logo = ImageView(activity)
    private val title = ui.text("", 72, C.TEXT, 800)
    private val meta = ui.text("", 23, C.TEXT2, 500)
    /** The film's slogan (no story: as the film of the day at the top, HomeLook). */
    private val story = ui.text("", 28, Color.argb(235, 255, 255, 255), 400)
    /** IMDb's yellow box, before the facts. */
    private val score = FrameLayout(activity)
    /** A platform's newest, as small scene cards. */
    private val strip = LinearLayout(activity)

    var showing = false
        private set
    @Volatile private var key = ""
    private var pending: Runnable? = null

    /** The silent trailer over the picture; it starts when the remote rests on one poster. */
    private val trailerStage = FrameLayout(activity)
    private val trailer = HeroTrailer(activity, trailerStage)
    private var trailerFilm: Pick? = null
    private val trailerSoon = Runnable { startTrailer() }

    init {
        backs.forEach {
            it.scaleType = ImageView.ScaleType.CENTER_CROP
            it.alpha = 0f
            stage.addView(it, ui.fl(ui.match, ui.match))
        }
        stage.addView(trailerStage, ui.fl(ui.match, ui.match))
        glows.forEach {
            it.scaleType = ImageView.ScaleType.CENTER_CROP
            it.alpha = 0f
            ambience.addView(it, ui.fl(ui.match, ui.match))
        }
        trailer.sound = false
        trailer.onShowing = { on ->
            behind.cover(on, 900)
            // The still picture's atmosphere steps back over the moving one, so it does not veil it.
            glow.level(if (on) 0.5f else 1f, 900)
        }
        // On the right, centred: as the film of the day at the top (HomeLook).
        panel.orientation = LinearLayout.VERTICAL
        panel.gravity = Gravity.CENTER_HORIZONTAL
        panel.alpha = 0f
        panel.visibility = View.GONE
        kicker.gravity = Gravity.CENTER
        panel.addView(kicker)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.adjustViewBounds = true
        logo.maxWidth = ui.u(640)
        logo.visibility = View.GONE
        panel.addView(logo, ui.ll(ui.wrap, ui.u(150), top = 12))
        title.gravity = Gravity.CENTER
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.letterSpacing = -0.02f
        title.maxWidth = ui.u(940)
        title.setShadowLayer(ui.uf(36), 0f, ui.uf(6), Color.argb(150, 0, 0, 0))
        panel.addView(title, ui.ll(ui.wrap, ui.wrap, top = 8))
        story.gravity = Gravity.CENTER
        story.maxLines = 2
        story.maxWidth = ui.u(900)
        story.ellipsize = TextUtils.TruncateAt.END
        story.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        panel.addView(story, ui.ll(ui.wrap, ui.wrap, top = 18))
        val facts = LinearLayout(activity)
        facts.orientation = LinearLayout.HORIZONTAL
        facts.gravity = Gravity.CENTER_VERTICAL
        facts.addView(score, ui.ll(ui.wrap, ui.wrap, right = 24))
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        facts.addView(meta)
        panel.addView(facts, ui.ll(ui.wrap, ui.wrap, top = 16))
        strip.orientation = LinearLayout.HORIZONTAL
        strip.visibility = View.GONE
        panel.addView(strip, ui.ll(ui.wrap, ui.wrap, top = 22))
        val lp = ui.fl(ui.u(1000), ui.wrap, Gravity.TOP or Gravity.END)
        lp.setMargins(0, ui.u(100), ui.u(50), 0)
        content.addView(panel, lp)
    }

    /**
     * Back above the film of the day's pictures, which come to the front of the stage as it changes:
     * otherwise the poster's picture would sit under the old film's. Unseen at the top (alpha 0).
     */
    fun raise() {
        backs.forEach { it.bringToFront() }
        trailerStage.bringToFront()
    }

    /** The poster under the remote, from the row called [row]. */
    /** [why]: the reason it is offered ("Senin için"), said in place of the tagline. */
    fun film(p: Pick, row: String, why: String = "") = run { Preload.soon(activity, p); filmNow(p, row, why) }

    private fun filmNow(p: Pick, row: String, why: String) = later(p.key) {
        kicker.text = row.uppercase(tr)
        kicker.visibility = if (row.isBlank()) View.GONE else View.VISIBLE
        title.text = p.title
        tone = 0
        // A film with a logo keeps its place for it a moment, so its name is not written first and
        // then swapped; none, or a late one: the name.
        handler.removeCallbacks(nameLate)
        if (p.logo.isEmpty()) name()
        else {
            title.visibility = View.GONE
            logo.visibility = View.INVISIBLE
            handler.postDelayed(nameLate, LOGO_WAIT_MS)
        }
        meta.text = facts(p)
        meta.visibility = if (meta.text.isNullOrBlank()) View.GONE else View.VISIBLE
        score.removeAllViews()
        if (p.imdb > 0) score.addView(HomeLook.imdb(ui, p.imdb))
        score.visibility = if (p.imdb > 0) View.VISIBLE else View.GONE
        HomeLook.story(story, why.ifBlank { p.tagline }, ui.u(900))
        story.visibility = if (story.text.isNullOrBlank()) View.GONE else View.VISIBLE
        strip.visibility = View.GONE
        loadLogo(p)
        picture(p.backdrop)
        queueTrailer(p)
    }

    /** A platform's tile: its name, how many new, and its newest few as scene cards. */
    fun platform(name: String, films: List<Pick>) = later("platform:$name") {
        kicker.text = "${TrailerActivity.locative(name)} yeni".uppercase(tr)
        kicker.visibility = View.VISIBLE
        title.text = name
        tone = 0
        handler.removeCallbacks(nameLate)
        name()
        score.removeAllViews()
        score.visibility = View.GONE
        val films2 = films.count { it.isSeries }
        val movies = films.size - films2
        meta.text = listOfNotNull(
            "$movies film".takeIf { movies > 0 },
            "$films2 dizi".takeIf { films2 > 0 }
        ).joinToString("  ·  ")
        meta.visibility = View.VISIBLE
        story.visibility = View.GONE
        strip.removeAllViews()
        // Four of them, whole, in the panel's 1000 (the fourth was cut off at the right until 25 Aralık).
        films.filter { it.backdrop.isNotEmpty() }.take(4).forEachIndexed { i, p -> strip.addView(mini(p), ui.ll(ui.wrap, ui.wrap, left = if (i == 0) 0 else 16)) }
        strip.visibility = if (strip.childCount > 0) View.VISIBLE else View.GONE
        // None of them with a picture: the LeXia background, not the film seen before.
        val first = films.firstOrNull { it.backdrop.isNotEmpty() }
        picture(first?.backdrop.orEmpty())
        stopTrailer()
    }

    /** A new poster under the remote: whatever was playing goes; this one's trailer comes after a rest. */
    private fun queueTrailer(p: Pick) {
        stopTrailer()
        if (p.homeTrailer.isBlank() || Fx.lite || !Prefs(activity).heroTrailer) return
        trailerFilm = p
        handler.postDelayed(trailerSoon, TRAILER_AFTER_MS)
    }

    private fun startTrailer() {
        val p = trailerFilm ?: return
        if (!showing || key != p.key || activity.isFinishing || !activity.hasWindowFocus()) return
        trailer.sound = false
        trailer.start(p.homeTrailer, p)
    }

    private fun stopTrailer() {
        handler.removeCallbacks(trailerSoon)
        trailerFilm = null
        if (trailer.active || trailerStage.childCount > 0) trailer.stop()
    }

    /** The home screen is left or the screensaver starts: the trailer stops, the picture stays. */
    fun pause() = stopTrailer()

    /** The shade over the page as the poster's picture needs it. */
    fun suit(ms: Long) = behind.suit(ms)

    /** Waits a breath, so moving quickly along a row does not flash every film. */
    private fun later(id: String, fill: () -> Unit) {
        pending?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            if (activity.isFinishing) return@Runnable
            if (id != key || !showing) {
                key = id
                fill()
                panel.animate().cancel()
                panel.visibility = View.VISIBLE
                panel.alpha = if (showing) 0.3f else 0f
                panel.animate().alpha(1f).setDuration(if (Fx.lite) 0 else 320).start()
            }
            showing = true
        }
        pending = r
        handler.postDelayed(r, if (showing) 220 else 120)
    }

    /** Back at the top: the panel and the picture go, the home screen's film comes back. */
    fun hide() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
        stopTrailer()
        if (!showing) return
        showing = false
        key = ""
        panel.animate().cancel()
        panel.animate().alpha(0f).setDuration(D.MED).withEndAction { if (!showing) panel.visibility = View.GONE }.start()
        behind.leave(600)
        glow.level(0f, 600)
    }

    /** Year, length (or seasons), the main genre: IMDb is in its own box beside it. */
    private fun facts(p: Pick): String = p.details(1)

    /** The picture's own light, for the name (0 until it is in). */
    private var tone = 0
    private val nameLate = Runnable { name() }

    /** The name in letters, instead of a logo. */
    private fun name() {
        logo.visibility = View.GONE
        title.visibility = View.VISIBLE
        HomeLook.tintTitle(title, tone)
    }

    private fun loadLogo(p: Pick) {
        val path = p.logo.takeIf { it.isNotEmpty() } ?: return
        val want = p.key
        // A thread each (a shared queue could wait behind a download stuck on a slow connection);
        // a film already left is skipped before any work.
        Thread {
            if (key != want) return@Thread
            val b = Img.logo(path, ui.u(640)) { key == want }
            activity.runOnUiThread {
                if (activity.isFinishing || key != want) return@runOnUiThread
                handler.removeCallbacks(nameLate)
                if (b == null) {
                    if (title.visibility != View.VISIBLE) name()
                    return@runOnUiThread
                }
                logo.setImageBitmap(b)
                logo.visibility = View.VISIBLE
                title.visibility = View.GONE
                logo.animate().cancel()
                logo.alpha = if (Fx.lite) 1f else 0f
                if (!Fx.lite) logo.animate().alpha(1f).setDuration(D.MED).start()
            }
        }.start()
    }

    /** The film's picture and its atmosphere come in together, in place of the last ones; none: the LeXia background. */
    private fun picture(path: String) {
        // From the top of the page: over the film of the day.
        if (!showing) {
            behind.enter(600)
            glow.level(1f, 600)
        }
        glow.next()
        behind.film(path) { v, _ ->
            tone = behind.tone
            glow.to(if (v == null) null else (glowCache.get(path) ?: glowCache.get(path + SMALL))?.let { android.graphics.drawable.BitmapDrawable(activity.resources, it) })
            // The small lines over the picture take its light (vibrancy).
            Fx.vibrant(kicker, C.TEXT2, tone)
            Fx.vibrant(meta, C.TEXT2, tone)
            // The name in the picture's own light.
            if (title.visibility == View.VISIBLE) HomeLook.tintTitle(title, tone)
        }
    }

    /** One of a platform's newest, small: its picture and its name. */
    private fun mini(p: Pick): View {
        val col = LinearLayout(activity)
        col.orientation = LinearLayout.VERTICAL
        val box = FrameLayout(activity)
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        val img = ImageView(activity)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, ui.match))
        val shade = View(activity)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(190, 0, 0, 0), Color.TRANSPARENT)
        box.addView(shade, ui.fl(ui.match, ui.u(70), Gravity.BOTTOM))
        val name = ui.text(p.title, 17, C.TEXT, 700)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        val nlp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
        nlp.setMargins(ui.u(12), 0, ui.u(12), ui.u(10))
        box.addView(name, nlp)
        // In the picture queue (bounded), not a thread each: four per platform tile passed over.
        Img.run(activity, Runnable {
            val b = Net.bitmap("https://image.tmdb.org/t/p/w300" + p.backdrop, ui.u(MINI), true) { !activity.isFinishing }
            activity.runOnUiThread { if (b != null && !activity.isFinishing) Fx.fadeIn(img, b) }
        })
        col.addView(box, ui.ll(ui.u(MINI), ui.u(MINI * 9 / 16)))
        return col
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        trailer.release()
    }

    companion object {
        /** How long the remote rests on a poster before its trailer starts. */
        private const val TRAILER_AFTER_MS = 3_500L
        /** How long a film's logo is waited for before its name is written instead. */
        private const val LOGO_WAIT_MS = 600L
        private const val SMALL = " small"
        /** A platform's small card, as wide as four side by side allow. */
        private const val MINI = 236

        /** Atmospheres already made, by picture: about 60 KB each, so a whole row stays cheap. */
        private val glowCache = android.util.LruCache<String, Bitmap>(24)
        // Given back with the other pictures when memory runs short (held here: Perf keeps it weakly).
        private val glowTrim = Perf.Trimmable { glowCache.trimToSize((24 * it).toInt()) }.also { Perf.register(it) }

        /**
         * A film's atmosphere from its picture: shrunk and blurred into colour with no shapes left,
         * kept dark (never brighter than a third, so white text always reads over it), a touch
         * richer in colour, and fading in from about the middle of the screen to the bottom.
         * Made once per picture on a background thread; never in light mode.
         */
        private fun glowOf(path: String, b: Bitmap): Bitmap? {
            if (Fx.lite) return null
            // The small copy's, until the sharp picture is in and has its own.
            val key = if (b.width < 1000) path + SMALL else path
            glowCache.get(key)?.let { return it }
            val g = Fx.blurred(b, 12, 4) ?: return null
            return try {
                val w = g.width
                val h = g.height
                val px = IntArray(w * h)
                g.getPixels(px, 0, w, 0, 0, w, h)
                val hsv = FloatArray(3)
                for (y in 0 until h) {
                    // Smooth rise: nothing over the picture's upper part, full under the rows.
                    val t = ((y.toFloat() / (h - 1).coerceAtLeast(1) - 0.40f) / 0.38f).coerceIn(0f, 1f)
                    val a = (t * t * (3 - 2 * t) * 235).toInt()
                    for (x in 0 until w) {
                        val i = y * w + x
                        Color.colorToHSV(px[i], hsv)
                        hsv[1] = (hsv[1] * 1.15f).coerceAtMost(0.9f)
                        hsv[2] = 0.03f + hsv[2] * 0.30f
                        px[i] = Color.HSVToColor(a, hsv)
                    }
                }
                // A copy of an opaque photo may say it has no transparency: the fade would be lost.
                g.setHasAlpha(true)
                g.setPixels(px, 0, w, 0, 0, w, h)
                glowCache.put(key, g)
                g
            } catch (e: Throwable) {
                null
            }
        }

        /** A platform's colours for its tile: deep, then lighter (as its badge, Ui.setWhere). */
        fun colors(name: String): Pair<Int, Int> {
            val n = name.lowercase(Locale.ROOT)
            fun c(a: String, b: String) = Color.parseColor(a) to Color.parseColor(b)
            return when {
                "netflix" in n -> c("#3D0306", "#E50914")
                "disney" in n -> c("#06123F", "#113CCF")
                "prime" in n || "amazon" in n -> c("#00283A", "#00A8E1")
                "apple" in n || n == "tv+" -> c("#1A1A1C", "#5E5E66")
                "max" == n || "hbo" in n -> c("#020B3D", "#002BE7")
                "mubi" in n -> c("#0E0E0E", "#3A3A3A")
                "crunchyroll" in n -> c("#4A1D06", "#F47521")
                "exxen" in n -> c("#3D3000", "#E0B400")
                "tod" == n -> c("#1E0B40", "#6C2BD9")
                "blutv" in n -> c("#002A4A", "#0091FF")
                "gain" in n -> c("#2B0A26", "#C2187A")
                "tabii" in n -> c("#06302A", "#14A38B")
                else -> c("#1F1A40", "#8A6CFF")
            }
        }
    }
}
