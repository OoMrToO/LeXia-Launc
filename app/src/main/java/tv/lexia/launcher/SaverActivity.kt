package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.Locale

/**
 * LeXia's screensaver over any page ([PageSaver]): the same films, words and clock as the home
 * screen's, opened on top so the page under it stays as it was (a provider test goes on). Any key
 * closes it and the page is there again; the volume keys only change the volume.
 */
class SaverActivity : Activity() {

    private val ui by lazy { Ui(this) }
    private val prefs by lazy { Prefs(this) }
    private val main = Handler(Looper.getMainLooper())
    private lateinit var stage: FrameLayout
    private lateinit var back: ImageView
    private lateinit var front: ImageView
    private lateinit var words: View
    private lateinit var tag: android.widget.TextView
    private lateinit var title: android.widget.TextView
    private lateinit var meta: android.widget.TextView
    private lateinit var line: android.widget.TextView
    private lateinit var captions: androidx.media3.ui.SubtitleView
    private var currentCues: List<androidx.media3.common.text.Cue> = emptyList()
    private var trailerShowing = false
    private var trailer: HeroTrailer? = null
    private var films: List<Pick> = emptyList()
    private var index = 0
    private var trailersUntil = 0L
    /** Fragman sesi "Ses tuşuyla": the volume keys are the trailer's, not the TV's. */
    private val soundKeys = SaverSoundKeys()
    private val tr = Locale("tr", "TR")

    private val next = Runnable { show(index + 1) }
    private val release = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // One watched since the home screen was left is not shown again (all of them watched: they stay).
        val store = MediaPlaybackStore(this)
        val watched = prefs.watched
        films = PageSaver.showable().let { all -> all.filterNot { WatchMarks.seen(store, watched, it) }.ifEmpty { all } }
        if (films.isEmpty()) return finish()
        // Trailers shown lately wait at the back (SaverMemory); the first film stays the one on screen.
        films = (films.take(1) + SaverMemory.order(prefs, films.drop(1))).distinctBy { it.key }
        soundKeys.watch(this, { prefs.saverSound == 1 }) { trailer }
        // 0 is "leave it to the TV": its own sleep setting decides, the screen is not held on.
        if (prefs.saverHoldMin != 0) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // As the home screen: after the chosen while the TV's own sleep setting has its say again.
        if (prefs.saverHoldMin > 0) main.postDelayed(release, prefs.saverHoldMin * 60_000L)
        stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        back = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Fx.grade(back)
        front = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        stage.addView(back, FrameLayout.LayoutParams(-1, -1))
        stage.addView(front, FrameLayout.LayoutParams(-1, -1))
        // The trailer's own layer, just above the pictures: its video went on top of the whole stage
        // and covered the film's name, the captions and the "Sıradaki" card (TV, 16 Aralık).
        val film = FrameLayout(this)
        stage.addView(film, FrameLayout.LayoutParams(-1, -1))
        // The words sit on a soft dark fall at the bottom, as on the home screen.
        val fall = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.argb(200, 0, 0, 0), Color.argb(70, 0, 0, 0), Color.TRANSPARENT))
        }
        stage.addView(fall, FrameLayout.LayoutParams(-1, ui.u(560), Gravity.BOTTOM))
        // Light mode by choice or after crashes; not only because a page was measured heavy (17 Aralık).
        val noTrailers = prefs.lite || Guard.fragile(this, "SaverActivity")
        val lasts = if (noTrailers) 0L else SaverTurn.lasts(prefs.saverStyle, 30 * 60_000L)
        turn = if (prefs.saverStyle == "mix") SaverTurn() else null
        trailer = if (lasts > 0) HeroTrailer(this, film).also { t ->
            // Full screen: 2K on a 4K screen, else 1080p; a size down when the TV stutters.
            t.height = HeroTrailer.fullScreen(this)
            t.onStutter = { t.stepDown() }
            t.sound = prefs.saverSound == 2
            // "Ses tuşuyla": the sound track is ready, the volume key brings it in (as on the home screen).
            t.soundOnKey = prefs.saverSound == 1
            t.onShowing = { on ->
                if (on) {
                    trailerShown = true
                    marked = false
                    main.removeCallbacks(next)
                    val wasCard = card.showing
                    card.trailerUp()
                    nowTag.up(if (wasCard) 2_700L else 700L)
                } else nowTag.hide()
                trailerShowing = on
                if (!on) currentCues = emptyList()
                renderCaptions()
                words.animate().alpha(if (on) 0f else 1f).setDuration(500).start()
                // It goes with the words: a trailer plays clean.
                fall.animate().alpha(if (on) 0f else 1f).setDuration(500).start()
            }
            // No Turkish subtitles at all on the original: the film's Turkish trailer instead, once a film
            // (as the trailer page does; TV, 17 Aralık).
            val switched = HashSet<String>()
            t.turkishInstead = { key ->
                films.getOrNull(index)?.takeIf { switched.add(it.key) }?.let { p ->
                    (StreailerTrailers.cached(p)?.takeIf { it.turkish }?.key ?: TrailerActivity.turkishTrailer(p))?.takeIf { it != key }
                }
            }
            t.onCues = { cues ->
                currentCues = cues
                renderCaptions()
            }
            // A trailer that never showed (it would not open) leaves the picture its usual while,
            // not 1 s: the films do not flash past when trailers cannot be played.
            t.onFinished = {
                // It would not open: the film's other trailers first (an unreleased film's main one is often closed).
                val other = if (!trailerShown && !isFinishing) spare.removeFirstOrNull() else null
                if (other != null) t.start(other) else onTrailerDone()
            }
        } else null
        trailersUntil = if (trailer != null) System.currentTimeMillis() + lasts else 0L
        words = wordsBlock()
        stage.addView(words, FrameLayout.LayoutParams(-1, -1))
        captions = androidx.media3.ui.SubtitleView(this)
        TrailerCaptions.style(captions, ui)
        captions.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(34))
        captions.visibility = View.GONE
        stage.addView(captions, FrameLayout.LayoutParams(-1, -1))
        card = SaverNextCard(this, ui)
        card.onGaveUp = { words.animate().alpha(1f).setDuration(500).start() }
        stage.addView(card, FrameLayout.LayoutParams(-1, -1))
        nowTag = SaverNowTag(this, ui)
        stage.addView(nowTag, FrameLayout.LayoutParams(-1, -1))
        setContentView(stage)
        stage.alpha = 0f
        stage.animate().alpha(1f).setDuration(700).start()
        show(0)
    }

    private fun renderCaptions() {
        if (!::captions.isInitialized) return
        // Whether they are to be seen is the trailer's (kullanıcı, 25 Aralık: silent always, with its sound only an original one's).
        val show = trailerShowing && currentCues.isNotEmpty()
        if (show) TrailerCaptions.place(captions, ui.uf(86), trailer?.captionLift ?: 0f)
        captions.setCues(if (show) currentCues else null)
        captions.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun wordsBlock(): FrameLayout {
        val box = FrameLayout(this)
        val col = ui.vbox()
        tag = ui.label("GÜNÜN FİLMLERİ")
        title = ui.text("", 44, C.TEXT, 600)
        meta = ui.text("", 20, C.TEXT2, 600)
        line = ui.text("", 22, C.TEXT2, 400).apply {
            maxWidth = ui.u(900)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        // Long names and facts stop before the clock and weather on the right (TV, 17 Aralık: they ran
        // under them and off the screen): two lines for the name, one for the facts, then "…".
        title.maxWidth = ui.u(1100)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        tag.maxWidth = ui.u(1100)
        tag.maxLines = 1
        tag.ellipsize = TextUtils.TruncateAt.END
        meta.maxWidth = ui.u(1100)
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        for (t in listOf(title, meta, line)) t.setShadowLayer(ui.uf(20), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        col.addView(tag)
        col.addView(title, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.addView(line, ui.ll(ui.wrap, ui.wrap, top = 8))
        box.addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START).also {
            it.leftMargin = ui.u(110)
            it.bottomMargin = ui.u(90)
        })
        val right = ui.hbox()
        if (prefs.saverWeather && prefs.weather && PageSaver.temp.isNotEmpty()) {
            if (PageSaver.weatherIcon != 0) right.addView(ImageView(this).apply {
                setImageResource(PageSaver.weatherIcon)
                setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            }, ui.ll(ui.u(44), ui.u(44)))
            right.addView(ui.text(PageSaver.temp, 40, C.TEXT, 400).apply {
                setShadowLayer(ui.uf(20), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
            }, ui.ll(ui.wrap, ui.wrap, left = 12, right = 40))
        }
        if (prefs.saverClock != 0) {
            val clock = RollingClock(this, ui, 72, 400, C.TEXT, light = true)
            clock.use24 = prefs.clock24
            clock.warmAtNight = true
            clock.setShadow(ui.uf(24), ui.uf(3), Color.argb(150, 0, 0, 0))
            if (prefs.saverClock == 2) {
                clock.scaleX = 1.6f
                clock.scaleY = 1.6f
                clock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    v.pivotX = v.width.toFloat()
                    v.pivotY = v.height.toFloat()
                }
            }
            right.addView(clock)
        }
        box.addView(right, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END).also {
            it.rightMargin = ui.u(110)
            it.bottomMargin = ui.u(80)
        })
        return box
    }

    /** Film [i]: its picture fades in and drifts slowly; its trailer follows when the marathon is on. */
    /** The trailer of the film shown came on screen. */
    private var trailerShown = false
    /** The trailer on screen is already in [SaverMemory]. */
    private var marked = false
    /** Trailers started here: the first one gets no "Sıradaki" card. */
    private var started = 0
    private lateinit var card: SaverNextCard
    private lateinit var nowTag: SaverNowTag

    private fun mark(cut: Boolean) {
        if (marked || !trailerShown) return
        marked = true
        films.getOrNull(index)?.let { SaverMemory.mark(prefs, it.key, cut) }
    }

    /** "Dönüşümlü": whose turn it is, trailers or pictures; null otherwise. */
    private var turn: SaverTurn? = null

    /** The film's other trailers, tried in turn when the first would not open. */
    private val spare = ArrayList<String>()

    private fun onTrailerDone() {
        if (trailerShown) mark(cut = false) else card.failed()
        main.removeCallbacks(next)
        main.postDelayed(next, if (trailerShown) 1_200L else prefs.saverSec * 1000L)
    }

    private fun show(i: Int) {
        if (isFinishing) return
        // Moving on while a trailer was still up (it never finished): it counts as cut short.
        if (trailer?.active == true) mark(cut = true)
        trailerShown = false
        main.removeCallbacks(next)
        trailer?.stop()
        spare.clear()
        index = ((i % films.size) + films.size) % films.size
        // While trailers play, a film whose trailer would not come (none, or already seen while
        // others are not) is passed over: no picture left standing without its trailer (TV, 17 Aralık).
        val trailersNow = System.currentTimeMillis() < trailersUntil && turn?.trailers != false
        if (trailer != null && trailersNow) {
            val ok = SaverMemory.allowed(prefs, films)
            fun comes(p: Pick) = p.homeTrailer.isNotBlank() && ok(p)
            if (!comes(films[index])) (1 until films.size).map { (index + it) % films.size }.firstOrNull { comes(films[it]) }?.let { index = it }
        }
        val p = films[index]
        Img.load(this, Img.backdropSize(resources.displayMetrics.widthPixels), p.backdrop, resources.displayMetrics.widthPixels, front) { ok ->
            if (!ok || isFinishing) return@load
            front.scaleX = 1.0f
            front.scaleY = 1.0f
            front.animate().alpha(1f).setDuration(900).withEndAction {
                back.animate().cancel()
                back.setImageDrawable(front.drawable)
                back.scaleX = 1f
                back.scaleY = 1f
                front.alpha = 0f
                // A slow drift, as on the home screen.
                if (!Fx.lite) back.animate().scaleX(1.08f).scaleY(1.08f).setDuration(prefs.saverSec * 1000L + 2_000).start()
            }.start()
        }
        setWords(p)
        val sec = prefs.saverSec.coerceAtLeast(8)
        val t = trailer
        if (!trailersNow) turn?.picture()
        if (t != null && trailersNow && p.homeTrailer.isNotBlank() && SaverMemory.allow(prefs, films, p)) {
            turn?.trailer()
            main.postDelayed({
                if (!isFinishing && films.getOrNull(index) === p) {
                    if (started++ > 0) {
                        card.show(p, (back.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap, prefs.watchlist.any { it.key == p.key }, tag.text.toString())
                        words.animate().alpha(0f).setDuration(450).start()
                    }
                    nowTag.prepare(p, tag.text.toString())
                    t.sound = prefs.saverSound == 2 || soundKeys.heard
                    t.soundOnKey = prefs.saverSound == 1 && !soundKeys.heard
                    val first = p.homeTrailer
                    spare.clear()
                    (p.trailers.map { it.key } + p.trailer).filter { it.isNotBlank() && it != first }
                        .distinct().take(2).toCollection(spare)
                    t.start(first)
                }
            }, 2_500)
            // A trailer that never comes leaves its picture for the usual while.
            main.postDelayed(next, sec * 1000L + 60_000L)
        } else {
            main.postDelayed(next, sec * 1000L)
        }
    }

    private fun setWords(p: Pick) {
        title.text = p.title
        tag.text = when {
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            PageSaver.tags.containsKey(p.key) -> PageSaver.tags.getValue(p.key)
            p.provider.isNotEmpty() -> "YENİ  ·  " + p.provider.uppercase(tr)
            else -> "GÜNÜN FİLMLERİ"
        }
        val bits = ArrayList<String>()
        if (p.years > 0) bits.add("${p.years} yıl önce bugün gösterime girdi")
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        if (p.year.isNotEmpty()) bits.add(p.year)
        if (p.genres.isNotEmpty()) bits.add(p.genres.take(2).joinToString(", "))
        meta.text = bits.joinToString("   ·   ")
        val slogan = p.tagline.trim()
        if (slogan.isNotEmpty()) {
            line.text = slogan
            line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(34))
            line.setTextColor(C.TEXT)
        } else {
            line.text = p.overview.trim().ifEmpty { p.reason }
            line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(22))
            line.setTextColor(C.TEXT2)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> {
                // The trailer's sound in or out, the TV's volume as it is; else the TV's volume.
                if (prefs.saverSound == 1 && soundKeys.onKey(event, trailer)) return true
                return super.dispatchKeyEvent(event)
            }
        }
        // Kırmızı tuş: the film goes into Listem (or out), the screensaver goes on.
        if (event.keyCode == KeyEvent.KEYCODE_PROG_RED) {
            val p = films.getOrNull(index)
            if (p != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val added = SaverMemory.toggleList(prefs, p)
                if (added) Sound.event(Sound.ADD)
                if (card.film === p) card.listed(added)
                Glass.toast(this, SaverMemory.said(p, added))
            }
            return true
        }
        // Any other key wakes it: the page under it comes back as it was; the key itself is not passed on.
        if (event.action == KeyEvent.ACTION_DOWN && !isFinishing) {
            if (trailer?.active == true) mark(cut = true)
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
        return true
    }

    override fun onPause() {
        super.onPause()
        // Another app or the TV's sleep took over: the screensaver ends.
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        soundKeys.unwatch(this)
        main.removeCallbacksAndMessages(null)
        trailer?.release()
        super.onDestroy()
    }
}
