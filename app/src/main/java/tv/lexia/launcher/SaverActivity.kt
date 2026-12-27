package tv.lexia.launcher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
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
    /** The films' pictures in turn: the next one comes over the last. */
    private lateinit var pictures: List<ImageView>
    /** The one on the screen; null until the first is there. */
    private var front: ImageView? = null
    private var drift: ObjectAnimator? = null
    /** What makes the words read: the screen's foot, as deep as the scene is bright there ([SaverWords.foot]). */
    private lateinit var shade: Shade
    /** The words, the clock and the weather. */
    private lateinit var layer: View
    private lateinit var words: SaverWords
    private lateinit var corner: View
    private lateinit var captions: androidx.media3.ui.SubtitleView
    private var currentCues: List<androidx.media3.common.text.Cue> = emptyList()
    private var trailerShowing = false
    private var trailer: HeroTrailer? = null
    private var films: List<Pick> = emptyList()
    /** Every film, for when all but one had no picture to show (the internet away for a while). */
    private var all: List<Pick> = emptyList()
    private var index = 0
    /** Films shown so far: the words' and the clock's place goes by it. */
    private var turns = 0
    /** Films passed over in a row, their pictures not to be had. */
    private var missed = 0
    private var trailersUntil = 0L
    /** Fragman sesi "Ses tuşuyla": the volume keys are the trailer's, not the TV's. */
    private val soundKeys = SaverSoundKeys()
    private val tr = Locale("tr", "TR")

    private val next = Runnable { missed = 0; show(index + 1) }
    private val release = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // One watched since the home screen was left is not shown again (all of them watched: they stay).
        val store = MediaPlaybackStore(this)
        val watched = prefs.watched
        val not = prefs.disliked.keys
        films = PageSaver.showable().let { all -> all.filterNot { it.key in not || WatchMarks.seen(store, watched, it) }.ifEmpty { all } }
        if (films.isEmpty()) return finish()
        // Trailers shown lately wait at the back (SaverMemory); the first film stays the one on screen.
        films = (films.take(1) + SaverMemory.order(prefs, SaverScenes.order(films.drop(1)))).distinctBy { it.key }
        SaverScenes.first(films[0])
        all = films
        soundKeys.watch(this, { prefs.saverSound == 1 }) { trailer }
        // 0 is "leave it to the TV": its own sleep setting decides, the screen is not held on.
        if (prefs.saverHoldMin != 0) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // As the home screen: after the chosen while the TV's own sleep setting has its say again.
        if (prefs.saverHoldMin > 0) main.postDelayed(release, prefs.saverHoldMin * 60_000L)
        stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // Both with the cinema's colour: only one had it, and the picture's colours jumped as it was handed over (24 Aralık).
        val scenes = FrameLayout(this)
        pictures = List(2) { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f; Fx.grade(this) } }
        for (v in pictures) scenes.addView(v, FrameLayout.LayoutParams(-1, -1))
        stage.addView(scenes, FrameLayout.LayoutParams(-1, -1))
        // The trailer's own layer, just above the pictures: its video went on top of the whole stage
        // and covered the film's name, the captions and the "Sıradaki" card (TV, 16 Aralık).
        val film = FrameLayout(this)
        stage.addView(film, FrameLayout.LayoutParams(-1, -1))
        shade = Shade(this, Shades.SAVER)
        shade.set(0 until shade.size, 0f)
        stage.addView(shade, FrameLayout.LayoutParams(-1, -1))
        // Light mode by choice or after crashes; not only because a page was measured heavy (17 Aralık).
        val noTrailers = prefs.lite || Guard.fragile(this, "SaverActivity") || intent.getBooleanExtra(STILL, false)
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
                layer.animate().alpha(if (on) 0f else 1f).setDuration(500).start()
                // It goes with the words: a trailer plays clean.
                for (i in 0 until shade.size) shade.hold(i, if (on) 0f else 1f, 500)
            }
            // Nobody sees the picture behind it: it stands still and is not drawn.
            t.onCovering = { on ->
                scenes.visibility = if (on) View.INVISIBLE else View.VISIBLE
                if (on) drift?.pause() else drift?.resume()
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
        layer = wordsBlock()
        stage.addView(layer, FrameLayout.LayoutParams(-1, -1))
        captions = androidx.media3.ui.SubtitleView(this)
        TrailerCaptions.style(captions, ui)
        stage.addView(captions, FrameLayout.LayoutParams(-1, -1))
        card = SaverNextCard(this, ui)
        card.onGaveUp = { layer.animate().alpha(1f).setDuration(500).start() }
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
        TrailerCaptions.show(captions, if (show) currentCues else emptyList(), ui)
    }

    private fun wordsBlock(): FrameLayout {
        val box = FrameLayout(this)
        words = SaverWords(this, ui)
        box.addView(words, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START).also {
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
        corner = right
        return box
    }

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
        // The line is down (no picture came either): it is not asked again and again.
        main.postDelayed(next, if (trailerShown) 1_200L else if (missed > 0) SaverWords.NO_LINE_MS else prefs.saverSec * 1000L)
    }

    /** A film's picture ready for the screen: its own light, and how deep the foot under its words is. */
    private class Scene(val picture: Bitmap, val colour: Int, val foot: Float)

    /** [film]'s picture on its way, or read ([done]); [then] waits for it. */
    private class Coming(val film: Pick) {
        var done = false
        var scene: Scene? = null
        var then: (() -> Unit)? = null
    }

    private var coming: Coming? = null

    /** Reads [p]'s picture off the main thread; asked for again meanwhile, the one on its way. */
    private fun read(p: Pick): Coming {
        coming?.takeIf { it.film === p && (!it.done || it.scene != null) }?.let { return it }
        val c = Coming(p)
        coming = c
        val width = resources.displayMetrics.widthPixels
        val path = SaverScenes.of(p)
        val url = Img.backdrop(path, width)
        Thread {
            Perf.belowScreen()
            val b = Img.cached(url, width) ?: Img.fetch(url, width, true) { !isFinishing }
                // The full-size one can be several MB and not come: the 1280 one, as on the home screen.
                ?: if (!path.startsWith("http") && !isFinishing) Img.fetch("https://image.tmdb.org/t/p/w1280$path", width, true) { !isFinishing } else null
            val s = b?.let { Scene(it, Fx.accent(it), SaverWords.foot(it)) }
            main.post {
                if (b != null) Img.keep(url, b, width)
                c.scene = s
                c.done = true
                c.then?.invoke()
            }
        }.start()
        return c
    }

    /** Trailers are playing now (the marathon's time, and their turn). */
    private fun trailersNow() = System.currentTimeMillis() < trailersUntil && turn?.trailers != false

    /** The film shown for place [i]; while trailers play, one whose trailer comes. */
    private fun place(i: Int): Int {
        return if (trailer == null || !trailersNow()) i.mod(films.size) else SaverMemory.coming(prefs, films, i)
    }

    /** Film [i]: its picture is waited for, then it comes with its words; its trailer follows when the marathon is on. */
    private fun show(i: Int) {
        if (isFinishing) return
        // Moving on while a trailer was still up (it never finished): it counts as cut short.
        if (trailer?.active == true) mark(cut = true)
        trailerShown = false
        main.removeCallbacks(next)
        trailer?.stop()
        spare.clear()
        index = place(i)
        val p = films[index]
        val c = read(p)
        val go = {
            if (!isFinishing && films.getOrNull(index) === p) c.scene?.let { present(p, it) } ?: passOver(p)
        }
        if (c.done) go() else {
            c.then = go
            // Nothing on the screen yet and a slow line: its words over the dark meanwhile.
            if (front == null) main.postDelayed({
                if (!isFinishing && front == null && words.film == null && films.getOrNull(index) === p) say(p, 0)
            }, 1_500)
        }
    }

    /** The film on the screen is not wanted: the next one, and it does not come again here ([SaverMemory.skip]). */
    private fun skip() {
        val p = films.getOrNull(index) ?: return
        // The next one's picture is on its way: that one was not seen yet.
        if (words.film !== p) return
        marked = true
        films = SaverMemory.skip(prefs, films, p)
        all = all.filter { it !== p }.ifEmpty { all }
        card.hide()
        nowTag.hide()
        layer.animate().alpha(1f).setDuration(500).start()
        missed = 0
        show(index)
    }

    private fun present(p: Pick, s: Scene) {
        missed = 0
        SaverScenes.seen(p)
        val old = front
        val v = pictures.first { it !== old }
        front = v
        v.animate().cancel()
        v.setImageBitmap(s.picture)
        v.alpha = 0f
        (v.parent as FrameLayout).bringChildToFront(v)
        v.animate().alpha(1f).setDuration(1_200).withEndAction {
            if (front === v) old?.apply { alpha = 0f; setImageDrawable(null) }
        }.start()
        // A slow drift, now towards one side, now the other, as on the home screen.
        drift?.cancel()
        v.pivotX = resources.displayMetrics.widthPixels * (if (turns % 2 == 0) 0.7f else 0.3f)
        v.pivotY = resources.displayMetrics.heightPixels * 0.35f
        v.scaleX = 1.02f
        v.scaleY = 1.02f
        if (!Fx.lite) drift = ObjectAnimator.ofPropertyValuesHolder(
            v, PropertyValuesHolder.ofFloat(View.SCALE_X, 1.02f, 1.1f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.02f, 1.1f)
        ).apply { duration = 24_000; interpolator = LinearInterpolator(); start() }
        shade.to(Shades.SAVER_EDGE, SaverWords.EDGE, 1_200)
        shade.to(Shades.SAVER_FOOT, s.foot, 1_200)
        turns++
        if (words.film !== p) say(p, s.colour)
        val then = films[place(index + 1)]
        if (then !== p) {
            read(then)
            words.ahead(then)
        }
        stay(p, s.picture)
    }

    /**
     * [p]'s picture does not come: on to the next one. After three in a row the last one stays, with its own
     * words; only the pictures may be missing, so its trailer still plays.
     */
    private fun passOver(p: Pick) {
        val last = films.firstOrNull { it.key == shownKey }
        films = films.filter { it !== p }.takeIf { it.size > 1 } ?: all
        if (++missed < 3 && films.any { it !== p && it.key != shownKey }) return show(index)
        val stays = last ?: p
        // The one on the screen was gone past (▶): no other film's name over its picture, the dark instead.
        if (last == null) front?.let { f ->
            front = null
            f.animate().cancel()
            f.animate().alpha(0f).setDuration(700).start()
        }
        index = films.indexOfFirst { it.key == stays.key }.coerceAtLeast(0)
        if (words.film?.key != stays.key) say(stays, 0)
        stay(stays, front?.let(Img::bitmapOf), SaverWords.NO_LINE_MS)
    }

    /** The film whose picture is on the screen. */
    private var shownKey = ""

    /** [p] stays [ms], and its trailer comes. */
    private fun stay(p: Pick, picture: Bitmap?, ms: Long = prefs.saverSec.coerceAtLeast(8) * 1000L) {
        shownKey = p.key
        val t = trailer
        val trailersNow = trailersNow()
        if (!trailersNow) turn?.picture()
        if (t != null && trailersNow && p.homeTrailer.isNotBlank() && SaverMemory.allow(prefs, films, p)) {
            turn?.trailer()
            main.postDelayed({
                if (!isFinishing && films.getOrNull(index) === p) {
                    if (started++ > 0) {
                        card.show(p, picture, prefs.watchlist.any { it.key == p.key }, words.heading)
                        layer.animate().alpha(0f).setDuration(450).start()
                    }
                    nowTag.prepare(p, words.heading)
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
            main.postDelayed(next, ms + 60_000L)
        } else {
            main.postDelayed(next, ms)
        }
    }

    /** [p]'s words, a little off the last ones' place (the clock too): nothing burns into the screen. */
    private fun say(p: Pick, colour: Int) {
        val heading = when {
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            PageSaver.tags.containsKey(p.key) -> PageSaver.tags.getValue(p.key)
            p.provider.isNotEmpty() -> "YENİ  ·  " + capitals(p.provider)
            else -> "GÜNÜN FİLMLERİ"
        }
        val (x, y) = SaverWords.place(turns)
        words.standAt(ui.uf(x), ui.uf(y))
        corner.animate().translationX(ui.uf(x)).translationY(ui.uf(y)).setDuration(2_400).start()
        words.say(p, SaverWords.of(p, heading, SaverWords.facts(p)), colour)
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
        // ▶: past this film, the screensaver goes on.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && films.size > 1) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) skip()
            return true
        }
        // OK while a trailer plays: that film, as on the home screen's own (27 Aralık).
        val film = films.getOrNull(index)
        if (Glass.isOk(event) && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && trailerShowing && film != null && !isFinishing) {
            mark(cut = false)
            DetailActivity.open(this, film)
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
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
        drift?.cancel()
        main.removeCallbacksAndMessages(null)
        trailer?.release()
        super.onDestroy()
    }

    companion object {
        /** Pictures only: a film or a trailer is paused under it ([PageSaver]). */
        const val STILL = "still"
    }
}
