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
    content: FrameLayout
) {

    private val tr = Locale("tr", "TR")
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val backs = arrayOf(ImageView(activity), ImageView(activity))
    private val glows = arrayOf(ImageView(activity), ImageView(activity))
    private var front = 0
    @Volatile private var pictureFor = ""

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
    /** A premium channel's name, in its kind's colour, under its logo. */
    private val sub = ui.text("", 40, C.TEXT, 800)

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
            backs.forEachIndexed { i, b ->
                b.animate().cancel()
                b.animate().alpha(if (on || i != front) 0f else 1f).setDuration(900).start()
            }
            // The still picture's atmosphere steps back over the moving one, so it does not veil it.
            glows[front].animate().cancel()
            if (glows[front].drawable != null) glows[front].animate().alpha(if (on) 0.5f else 1f).setDuration(900).start()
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
        sub.gravity = Gravity.CENTER
        sub.maxLines = 1
        sub.visibility = View.GONE
        logo.tag = null
        sub.setShadowLayer(ui.uf(24), 0f, ui.uf(4), Color.argb(150, 0, 0, 0))
        panel.addView(sub, ui.ll(ui.wrap, ui.wrap, top = 18))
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
        title.visibility = View.VISIBLE
        HomeLook.tintTitle(title, 0)
        logo.visibility = View.GONE
        sub.visibility = View.GONE
        logo.tag = null
        meta.text = facts(p)
        meta.visibility = if (meta.text.isNullOrBlank()) View.GONE else View.VISIBLE
        score.removeAllViews()
        if (p.imdb > 0) score.addView(HomeLook.imdb(ui, p.imdb))
        score.visibility = if (p.imdb > 0) View.VISIBLE else View.GONE
        story.text = why.ifBlank { p.tagline }
        story.visibility = if (story.text.isNullOrBlank()) View.GONE else View.VISIBLE
        strip.visibility = View.GONE
        loadLogo(p)
        picture(p.backdrop, p.key)
        queueTrailer(p)
    }

    /** A platform's tile: its name, how many new, and its newest few as scene cards. */
    fun platform(name: String, films: List<Pick>) = later("platform:$name") {
        kicker.text = "${TrailerActivity.locative(name)} yeni".uppercase(tr)
        kicker.visibility = View.VISIBLE
        title.text = name
        title.visibility = View.VISIBLE
        HomeLook.tintTitle(title, 0)
        logo.visibility = View.GONE
        sub.visibility = View.GONE
        logo.tag = null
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
        films.filter { it.backdrop.isNotEmpty() }.take(4).forEach { strip.addView(mini(it)) }
        strip.visibility = if (strip.childCount > 0) View.VISIBLE else View.GONE
        // None of them with a picture: the LeXia background, not the film seen before.
        val first = films.firstOrNull { it.backdrop.isNotEmpty() }
        picture(first?.backdrop.orEmpty(), first?.key ?: "platform:$name")
        stopTrailer()
    }

    /**
     * A premium channel's card: its white logo large, its name in its kind's colour, the kind's
     * line, a red "● CANLI" and how many back-up ways it has, a filled "İzle" in the kind's colour
     * (OK on the card plays it). Behind, a soft light in the kind's colour: no picture to show.
     */
    fun channel(ch: PremiumTv.Channel) = later("premium:${ch.key}") {
        val k = ch.kind.color
        kicker.text = "PREMIUM KANALLAR  ·  ${ch.kind.label.uppercase(tr)}"
        kicker.visibility = View.VISIBLE
        title.visibility = View.GONE
        logo.visibility = View.VISIBLE
        PremiumLook.into(activity, logo, ch.brand, ui.u(150))
        sub.text = ch.name
        sub.visibility = View.VISIBLE
        HomeLook.tintTitle(sub, k)
        story.text = ch.kind.line
        story.visibility = View.VISIBLE
        score.removeAllViews()
        val live = ui.text("●  CANLI", 17, Color.WHITE, 800)
        live.letterSpacing = 0.1f
        live.background = ui.round(Color.parseColor("#E5091A"), D.BADGE)
        live.setPadding(ui.u(14), ui.u(5), ui.u(14), ui.u(5))
        score.addView(live)
        score.visibility = View.VISIBLE
        val spare = ch.variants.size - 1
        meta.text = listOfNotNull(ch.kind.label, "${ch.number}. kanal", "$spare yedek yayın".takeIf { spare > 0 }).joinToString("  ·  ")
        meta.visibility = View.VISIBLE
        strip.removeAllViews()
        val watch = ui.text("▶  İzle", 24, Color.WHITE, 700)
        watch.gravity = Gravity.CENTER
        watch.background = ui.round(k, 40, 3, Color.WHITE)
        watch.setPadding(ui.u(40), ui.u(14), ui.u(40), ui.u(14))
        HomeLook.glow(watch, k)
        watch.elevation = ui.uf(18)
        strip.addView(watch)
        strip.visibility = View.VISIBLE
        glowOnly(k, "premium:${ch.kind.name}")
        stopTrailer()
    }

    /** Behind a channel: no picture, a soft light in [c] over the dark (as the opening screen). */
    private fun glowOnly(c: Int, id: String) {
        if (pictureFor == id) return
        pictureFor = id
        show(null, null, GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = activity.resources.displayMetrics.widthPixels * 0.7f
            setGradientCenter(0.3f, 0.3f)
            colors = intArrayOf(Fx.blend(c, Color.BLACK, 0.55f), Fx.blend(c, Color.BLACK, 0.85f), Color.BLACK)
        })
        Fx.vibrant(kicker, C.TEXT2, 0)
        Fx.vibrant(meta, C.TEXT2, 0)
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
        trailer.start(p.homeTrailer)
    }

    private fun stopTrailer() {
        handler.removeCallbacks(trailerSoon)
        trailerFilm = null
        if (trailer.active || trailerStage.childCount > 0) trailer.stop()
    }

    /** The home screen is left or the screensaver starts: the trailer stops, the picture stays. */
    fun pause() = stopTrailer()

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
        pictureFor = ""
        panel.animate().cancel()
        panel.animate().alpha(0f).setDuration(D.MED).withEndAction { if (!showing) panel.visibility = View.GONE }.start()
        backs.forEach { it.animate().cancel(); it.animate().alpha(0f).setDuration(600).start() }
        glows.forEach { it.animate().cancel(); it.animate().alpha(0f).setDuration(600).start() }
    }

    /** Year, length (or seasons), the main genre: IMDb is in its own box beside it. */
    private fun facts(p: Pick): String = p.details(1)

    private fun loadLogo(p: Pick) {
        val path = p.logo.takeIf { it.isNotEmpty() } ?: return
        val want = p.key
        // A thread each (a shared queue could wait behind a download stuck on a slow connection);
        // a film already left is skipped before any work.
        Thread {
            if (key != want) return@Thread
            val b = Net.bitmap("https://image.tmdb.org/t/p/w500$path", ui.u(600), false) { key == want }?.takeIf { !Img.isDark(it) }
            activity.runOnUiThread {
                if (b == null || activity.isFinishing || key != want) return@runOnUiThread
                logo.setImageBitmap(b)
                logo.visibility = View.VISIBLE
                title.visibility = View.GONE
            }
        }.start()
    }

    private fun picture(path: String, id: String) {
        if (pictureFor == id) return
        pictureFor = id
        if (path.isEmpty()) {
            show(null, null)
            Fx.vibrant(kicker, C.TEXT2, 0)
            Fx.vibrant(meta, C.TEXT2, 0)
            return
        }
        Thread {
            if (pictureFor != id) return@Thread
            // The full picture on screens wider than 1280, as the home screen's own: no soft upscaling.
            val size = Img.homeBackdropSize(activity.resources.displayMetrics.widthPixels)
            val wanted = { pictureFor == id && !activity.isFinishing }
            val b: Bitmap? = Net.bitmap("https://image.tmdb.org/t/p/$size$path", activity.resources.displayMetrics.widthPixels, true, fullColour = Img.homeFullColour, wanted = wanted)
                ?: if (size != "w1280" && pictureFor == id && !activity.isFinishing)
                    Net.bitmap("https://image.tmdb.org/t/p/w1280$path", activity.resources.displayMetrics.widthPixels, true, fullColour = Img.homeFullColour, wanted = wanted) else null
            // Moved on while it loaded: no work for a film no longer under the remote.
            val glow = if (b != null && pictureFor == id) glowOf(path, b) else null
            val tone = if (b != null && pictureFor == id && !Fx.lite) Fx.accent(b) else 0
            activity.runOnUiThread {
                if (activity.isFinishing || pictureFor != id || !showing) return@runOnUiThread
                show(b, glow)
                // The small lines over the picture take its light (vibrancy).
                Fx.vibrant(kicker, C.TEXT2, tone)
                Fx.vibrant(meta, C.TEXT2, tone)
                // The name in the picture's own light.
                if (title.visibility == View.VISIBLE) HomeLook.tintTitle(title, tone)
            }
        }.start()
    }

    /** The picture and its atmosphere come in together, the old ones go; none: the LeXia background. */
    private fun show(b: Bitmap?, glow: Bitmap?, plain: android.graphics.drawable.Drawable? = null) {
        val next = 1 - front
        val ms = if (Fx.lite) 0L else 700L
        if (b != null) backs[next].setImageBitmap(b)
        else if (plain != null) backs[next].setImageDrawable(plain)
        else backs[next].setImageDrawable(ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK
        ))
        backs[next].animate().cancel()
        backs[next].alpha = 0f
        backs[next].animate().alpha(1f).setDuration(ms).start()
        backs[front].animate().cancel()
        backs[front].animate().alpha(0f).setDuration(ms).start()
        glows[next].animate().cancel()
        glows[next].setImageBitmap(glow)
        glows[next].alpha = 0f
        if (glow != null) glows[next].animate().alpha(1f).setDuration(ms).start()
        glows[front].animate().cancel()
        glows[front].animate().alpha(0f).setDuration(ms).start()
        front = next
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
            val b = Net.bitmap("https://image.tmdb.org/t/p/w300" + p.backdrop, ui.u(260), true) { !activity.isFinishing }
            activity.runOnUiThread { if (b != null && !activity.isFinishing) Fx.fadeIn(img, b) }
        })
        col.addView(box, ui.ll(ui.u(260), ui.u(146)))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 16)
        return col
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        trailer.release()
    }

    companion object {
        /** How long the remote rests on a poster before its trailer starts. */
        private const val TRAILER_AFTER_MS = 3_500L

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
            glowCache.get(path)?.let { return it }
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
                glowCache.put(path, g)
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
