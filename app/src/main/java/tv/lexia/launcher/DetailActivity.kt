package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

/** Full-screen film page: picture, story, cast and similar films. */
class DetailActivity : Activity(), Leave.Page {

    companion object {
        /** Tests only: the episode list without the network (null on the TV). */
        @androidx.annotation.VisibleForTesting
        internal var episodeSource: ((Pick) -> List<MediaEpisode>)? = null
        /** The series' record instead of TMDB's; only for tests. */
        internal var factsSource: ((Pick) -> SeriesRhythm.Facts?)? = null

        private const val NO_STORY = "Bu yapımın Türkçe özeti yok."

        /** The page is drawn first; then its sources are looked for. */
        private const val READY_SOURCES_MS = 1_200L
        /** A scene stays this long; the next one comes in over [SCENE_FADE]. */
        private const val SCENE_MS = 9_000L
        /** "Filmin havası" comes once the picture has settled. */
        private const val MOOD_DELAY_MS = 1_600L
        private const val SCENE_FADE = 1_600L
        /** The dark over the frost, so the rows read on it. */
        private val FROST_DIM = Color.argb(120, 8, 10, 14)
        /** How much of the film's light the frost keeps, and the most of it on a bright one (snow, sky, a white room). */
        private const val FROST_KEEP = 0.53f
        private const val FROST_MOST = 0.25f
        /** Keys on pick.json's "cinema" and "soon" lists, read once per run. */
        @Volatile private var cinemaKeys: Pair<Set<String>, Set<String>>? = null
        @Volatile private var cinemaKeysAt = 0L

        private const val EXTRA = "film"
        private const val SURPRISE = "surprise"
        private const val WHY = "why"
        private const val FULL = "full"
        private const val OVER = "over"
        /** How much of the page under the first screen shows (its tabs), so the rows below are felt. */
        private const val PEEK = 150

        /** Keys on pick.json's "Sinemada" and "Yakında" lists; call off the main thread (kept until the file changes). */
        fun cinemaLists(ctx: android.content.Context): Pair<Set<String>, Set<String>>? {
            val file = java.io.File(ctx.filesDir, "pick.json")
            if (cinemaKeysAt != file.lastModified()) cinemaKeys = null
            return cinemaKeys ?: try {
                val o = PickFile.json(ctx) ?: return null
                fun keys(name: String): Set<String> {
                    val a = o.optJSONArray(name) ?: return emptySet()
                    return Pick.all(a).map { it.key }.toSet()
                }
                (keys("cinema") to keys("soon")).also { cinemaKeys = it; cinemaKeysAt = file.lastModified() }
            } catch (_: Exception) {
                null
            }
        }

        /** The films of the row the page was opened from, for ◀ ▶ (set by [open]). */
        @Volatile private var siblings: List<Pick> = emptyList()

        /** The films in the row around [view] (posters carry their film under R.id.lexia_pick). */
        fun rowAround(view: View?): List<Pick> = cardsAround(view).map { it.first }

        /** The same films, each with its card. */
        fun cardsAround(view: View?): List<Pair<Pick, View>> {
            var row: View? = view
            repeat(3) {
                val parent = row?.parent as? android.view.ViewGroup ?: return emptyList()
                val found = ArrayList<Pair<Pick, View>>()
                fun collect(v: View, depth: Int) {
                    (v.getTag(R.id.lexia_pick) as? Pick)?.let { found.add(it to v); return }
                    if (depth > 0 && v is android.view.ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), depth - 1)
                }
                for (i in 0 until parent.childCount) collect(parent.getChildAt(i), 2)
                if (found.size > 1) return found.distinctBy { it.first.key }
                row = parent
            }
            return emptyList()
        }

        /** The poster under the remote grows to fill the screen and becomes the film page ([Passage]). */
        fun grow(a: Activity, p: Pick, from: View, row: List<Pick>? = null) = Passage.open(a, p, from, firstPicture(from), row)

        /** The picture a poster shows (itself, or the first picture inside it). */
        internal fun firstPicture(v: View): android.graphics.drawable.Drawable? {
            if (v is ImageView) return v.drawable
            if (v is ViewGroup) for (i in 0 until v.childCount) firstPicture(v.getChildAt(i))?.let { return it }
            return null
        }

        /**
         * [full]: straight to the full page, no opening card (opened from a "Detaylar" button). [over]: the page
         * it came from waits under it with the same picture ([Passage]).
         */
        fun open(
            ctx: Context, p: Pick, surprise: Boolean = false, why: String = "", row: List<Pick>? = null, full: Boolean = false,
            over: Boolean = false
        ) {
            // Opened outside a row (history, calendar…): no ◀ ▶ through an old row.
            siblings = row ?: emptyList()
            ctx.startActivity(
                Intent(ctx, DetailActivity::class.java)
                    // The fuller copy readied while the remote stayed on its poster (Preload), if any.
                    .putExtra(EXTRA, Preload.better(p).toJson().toString())
                    .putExtra(SURPRISE, surprise)
                    .putExtra(WHY, why)
                    .putExtra(FULL, full)
                    .putExtra(OVER, over)
            )
        }
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var film: Pick
    private lateinit var listBtn: LinearLayout
    /** "Diziyi bıraktım" / "Bıraktın": only for a series an episode of which was opened. */
    private lateinit var leftBtn: LinearLayout
    private lateinit var trailerBtn: View
    private lateinit var playBtn: TextView
    private lateinit var remindBtn: LinearLayout
    private lateinit var nightBtn: LinearLayout
    /** "Uyuduğun yer": where the remote was last touched before the series played on by itself ([DozeWatch]). */
    private lateinit var dozeBtn: LinearLayout
    private lateinit var dozeLine: TextView
    private var introDoze: View? = null
    private lateinit var watchedBtn: LinearLayout
    private lateinit var likeBtn: LinearLayout
    private lateinit var notBtn: LinearLayout
    /** The page's own name (when there is no logo), in the film's light. */
    private var pageTitle: TextView? = null
    private lateinit var scroll: SectionPage
    private lateinit var hero: View
    private lateinit var frame: FrameLayout
    private lateinit var back: ImageView
    private lateinit var stuck: View
    /** Frosted glass: the film's picture blurred, coming up as the page scrolls down (Apple TV). */
    private lateinit var frost: ImageView
    /** The film's pictures, its trailer and the shades over them: all that the frost covers. */
    private lateinit var behind: FrameLayout


    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    /** The film's own colour, read from its picture (0 until it is in). */
    private var filmAccent = 0
    /** The "watched so far" bars on episode cards. */
    private val progressFills = ArrayList<View>()
    /** Lines that take the film's colour ("3. sezon, 5. bölüm"). */
    private val accentTexts = ArrayList<android.widget.TextView>()

    /** The bar's colour: the film's light, lifted a little; soft white before the picture is in. */
    private fun barColor(): Int =
        if (filmAccent != 0) Fx.blend(filmAccent, Color.WHITE, 0.3f) else Color.argb(230, 255, 255, 255)

    /** The page takes its picture's colour [c] (0: none in it, everything stays as it is). */
    private fun lightOf(c: Int) {
        if (c == 0 || c == filmAccent) return
        filmAccent = c
        // The opening's İzle and the film's name take its light (HomeLook).
        if (::introPlay.isInitialized) {
            HomeLook.stylePlay(ui, introPlay, c)
            if (introTitle.visibility != View.GONE) HomeLook.tintTitle(introTitle, c)
        }
        // The page's İzle and name too.
        if (::playBtn.isInitialized) stylePlay(playBtn.isFocused)
        pageTitle?.let { if (it.visibility != View.GONE) HomeLook.tintTitle(it, c) }
        // Episode cards drawn before the picture came in take the film's colour now.
        progressFills.forEach { it.setBackgroundColor(barColor()) }
        accentTexts.forEach { it.setTextColor(barColor()) }
        seasonPosters?.show(shownSeason, false)
        shade.tone(Shades.FILM_WASH, c)
        shade.to(Shades.FILM_WASH, 1f, 900)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val createdAt = android.os.SystemClock.uptimeMillis()
        ui = Ui(this)
        prefs = Prefs(this)
        film = try {
            Pick.from(JSONObject(intent.getStringExtra(EXTRA) ?: "{}"))
        } catch (e: Exception) {
            finish()
            return
        }
        // "Fragmanı İzle" opens at once with the trailer add-on's Turkish trailer, asked now in the background.
        // A film with no trailer of its own (a new one from the bell, 17 Aralık) gets the button
        // once the add-on has one.
        val asked = film
        Thread {
            val found = try { StreailerTrailers.lookup(asked) } catch (_: Exception) { null }
            if (found != null) runOnUiThread {
                if (isFinishing || isDestroyed || film.key != asked.key || !::trailerBtn.isInitialized) return@runOnUiThread
                if (trailerBtn.visibility != View.VISIBLE) {
                    trailerBtn.visibility = View.VISIBLE
                    syncIntro()
                }
            }
        }.apply { isDaemon = true }.start()
        // The taste's record is read and written as JSON: not while the page opens.
        val opened = film
        val app = applicationContext
        Perf.later("taste-open-${opened.key}") { Taste.opened(app, opened) }
        Taste.looked()
        val m = ui.match
        val w = ui.wrap
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        behind = FrameLayout(this)
        frame.addView(behind, ui.fl(m, m))
        back = ImageView(this)
        back.scaleType = ImageView.ScaleType.CENTER_CROP
        // The picture the card grew into stands here from the first moment ([Passage]), as does one still in memory.
        val came = Passage.take(film.key)
        back.alpha = if (came != null || Img.cached(Img.backdrop(film.backdrop, screenW), screenW) != null) 1f else 0f
        if (came != null) {
            back.setImageBitmap(came.picture)
            back.scaleX = Passage.CLOSE
            back.scaleY = Passage.CLOSE
            back.translationX = ui.uf(Passage.ASIDE)
        }
        Fx.grade(back)
        behind.addView(back, ui.fl(m, m))
        // The film's other scenes come over it slowly, one after another (sceneTurn).
        for (v in sceneViews) {
            v.scaleType = ImageView.ScaleType.CENTER_CROP
            v.alpha = 0f
            Fx.grade(v)
            behind.addView(v, ui.fl(m, m))
        }
        // The genre's air over the picture, once and briefly (FilmMood); under the trailer and the words.
        mood = FilmMood(this)
        behind.addView(mood, ui.fl(m, m))
        // The picture turns into the trailer, without sound, after a few seconds (as on the home screen).
        trailerStage = FrameLayout(this)
        behind.addView(trailerStage, ui.fl(m, m))
        pageTrailer = HeroTrailer(this, trailerStage)
        pageTrailer?.onShowing = { on ->
            if (on) leaveMood()
            // The trailer plays without the dark edge, as on the home screen, nor what a bright picture needed.
            playing = on
            shade.to(Shades.EDGE, if (on) 0f else 1f, if (on) 1400 else 600)
            shade.suit(if (on) null else need, if (on) 1400 else 600)
        }
        // Nobody sees the scene come closer behind it.
        pageTrailer?.onCovering = { on ->
            sceneCovered = on
            if (on) sceneMove?.pause() else if (front) sceneMove?.resume()
        }
        // The shades that keep the words readable on any picture, with the cinema screen's edge: on the
        // page deep on the left where they stand and gone by two thirds of the width, a light veil at the
        // top, a long, soft fall to black under the first screen, where the rows begin; on the opening
        // card dark from the right. The film's own colour lies softly in it (sand for Dune, green for The Matrix).
        shade = Shade(this, Shades.FILM)
        frost = ImageView(this)
        frost.scaleType = ImageView.ScaleType.CENTER_CROP
        frost.alpha = 0f
        // Until its picture is in (and in light mode, which makes none): only dimmed. One drawing, no layer of its own.
        frost.setBackgroundColor(FROST_DIM)
        frost.forceHasOverlappingRendering(false)
        Img.load(this, Img.backdropSize(screenW), film.backdrop, screenW, back, over = came != null) { ok ->
            // No scene picture: the poster, melted, gives the page its colours instead of black.
            if (!ok) {
                if (came == null) posterBehind() else {
                    frostOf(came.picture)
                    settleBack()
                }
                return@load
            }
            settleBack()
            loadScenes()
            frame.postDelayed(moodSoon, MOOD_DELAY_MS)
            // A picture not in the cache yet comes in fading over the placeholder: its last layer is it.
            val bmp = when (val d = back.drawable) {
                is android.graphics.drawable.BitmapDrawable -> d.bitmap
                is android.graphics.drawable.TransitionDrawable ->
                    (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
                else -> null
            }
            bmp?.let { frostOf(it) }
            ownNeed = bmp?.let(shade::need)
            suit(ownNeed, 700)
            lightOf(bmp?.let { Fx.accent(it) } ?: 0)
        }
        behind.addView(shade, ui.fl(m, m))
        frame.addView(frost, ui.fl(m, m))

        scroll = SectionPage(this, ui.u(24))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        col.setPadding(ui.u(110), 0, ui.u(110), ui.u(70))
        scroll.addView(col)
        frame.addView(scroll, ui.fl(m, m))
        Hall(scroll, col)

        // First screen (as on Apple TV): the name, one line of facts, the story and the buttons on
        // the left, sitting low; the page's tabs peek under them, so the rows below are felt.
        // Vertical rhythm: name → facts 20, facts → story 22, story → buttons 34.
        val top = ui.vbox()
        top.gravity = Gravity.BOTTOM
        top.clipChildren = false
        top.clipToPadding = false
        top.setPadding(0, ui.u(90), 0, ui.u(20))
        top.minimumHeight = screenH - ui.u(PEEK)
        hero = top
        val surprise = intent.getBooleanExtra(SURPRISE, false)
        val kindName = if (film.isSeries) "DİZİ" else "FİLM"
        val upcoming = isUpcoming()
        val tagText = when {
            surprise -> "BU AKŞAM İÇİN SEÇTİM"
            upcoming -> "YAKINDA  ·  " + releaseText().uppercase(Locale("tr", "TR"))
            else -> kindName
        }
        val tag = ui.label(tagText)
        top.addView(tag)
        val why = intent.getStringExtra(WHY) ?: ""
        if (surprise && why.isNotEmpty()) {
            val reason = ui.text("Neden bu film:  $why", 20, C.TEXT2, 500)
            reason.maxWidth = ui.u(860)
            top.addView(reason, ui.ll(w, w, top = 10))
        }
        val logo = ImageView(this)
        logo.visibility = View.GONE
        val title = ui.text(film.title, 72, C.TEXT, 800)
        title.letterSpacing = -0.025f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.maxWidth = ui.u(900)
        title.setLineSpacing(0f, 0.92f)
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        // The name in the film's own light, as on the home screen and the opening (HomeLook).
        HomeLook.tintTitle(title, filmAccent)
        pageTitle = title
        top.addView(logo, ui.ll(w, w, top = 18))
        top.addView(title, ui.ll(w, w, top = 10))
        // The original name, when it is not the one shown ("Orijinal adı: Le Fabuleux Destin…").
        val original = ui.text("", 20, C.TEXT2, 500)
        original.maxLines = 1
        original.ellipsize = TextUtils.TruncateAt.END
        original.maxWidth = ui.u(900)
        original.setShadowLayer(ui.uf(12), 0f, ui.uf(2), Color.argb(140, 0, 0, 0))
        originalName = original
        showOriginalName()
        top.addView(original, ui.ll(w, w, top = 8))
        if (film.logo.isNotEmpty()) {
            LogoName.of(this, ui, film, title, logo, LogoName.Place.PAGE) {
                showOriginalName()
                if (logo.visibility == View.VISIBLE) logo.postDelayed({ Fx.shine(logo) }, 700)
            }
            showOriginalName()
        }
        if (film.tagline.isNotEmpty()) {
            val t = ui.text(film.tagline, 22, C.TEXT, 400)
            t.alpha = 0.82f
            t.maxWidth = ui.u(860)
            t.maxLines = 2
            t.ellipsize = TextUtils.TruncateAt.END
            t.setShadowLayer(ui.uf(14), 0f, ui.uf(2), Color.argb(140, 0, 0, 0))
            HomeLook.story(t, film.tagline, ui.u(860))
            top.addView(t, ui.ll(w, w, top = 14))
        }
        // One line of facts: IMDb · year · length · genres · age rating, then what the best copy
        // found is ("4K · Dolby Vision · Atmos 5.1"), when sources are known.
        val meta = ui.hbox()
        meta.gravity = Gravity.CENTER_VERTICAL
        if (film.imdb > 0) meta.addView(HomeLook.imdb(ui, film.imdb), ui.ll(w, w, right = 22))
        val facts = ui.text(film.details(), 22, C.TEXT2, 500)
        facts.maxLines = 1
        facts.ellipsize = TextUtils.TruncateAt.END
        facts.maxWidth = ui.u(720)
        factLines.add(facts to 3)
        facts.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        meta.addView(facts)
        certBadge = ui.certBadge(film.cert)
        certBadge.visibility = if (film.cert.isEmpty()) View.GONE else View.VISIBLE
        meta.addView(certBadge, ui.ll(w, w, left = 20))
        val quality = ui.hbox()
        quality.gravity = Gravity.CENTER_VERTICAL
        quality.visibility = View.GONE
        meta.addView(quality, ui.ll(w, w, left = 20))
        top.addView(meta, ui.ll(w, w, top = 20))
        top.addView(storyNote(), ui.ll(w, w, top = 12))
        // Which voices and subtitles the found copies have ("Türkçe dublaj · Türkçe altyazılı · Orijinal").
        val voices = ui.hbox()
        voices.gravity = Gravity.CENTER_VERTICAL
        voices.visibility = View.GONE
        showQuality(quality, voices)
        Episodes.of(film)?.let {
            val ep = ui.text(Episodes.line(it), 20, C.TEXT, 600)
            // The film's own colour once its picture is in.
            accentTexts.add(ep)
            if (filmAccent != 0) ep.setTextColor(barColor())
            top.addView(ep, ui.ll(w, w, top = 14))
        }
        storyWaits = film.overview.isBlank() && incomplete()
        if (film.overview.isNotBlank() || storyWaits) {
            // The story at a comfortable reading width (about 70 letters a line), three lines; OK opens it.
            // Resting, it is plain text over the shade; chosen, the white plate with dark text, as everywhere.
            val story = ui.text(film.overview, 22, C.TEXT, 400)
            storyView = story
            story.maxWidth = ui.u(900)
            story.maxLines = 3
            story.ellipsize = TextUtils.TruncateAt.END
            story.setLineSpacing(0f, 1.38f)
            val pad = ui.u(20)
            story.setPadding(pad, ui.u(12), pad, ui.u(12))
            story.isFocusable = true
            story.isClickable = true
            story.contentDescription = "Hikâye. Açmak veya kapatmak için OK tuşuna bas"
            val plate = ui.round(Color.WHITE, 18)
            fun styleStory(focused: Boolean) {
                story.background = if (focused) plate else null
                story.setTextColor(if (focused) C.INK else Color.argb(225, 255, 255, 255))
                if (focused) story.setShadowLayer(0f, 0f, 0f, 0)
                else story.setShadowLayer(ui.uf(12), 0f, ui.uf(1), Color.argb(160, 0, 0, 0))
            }
            styleStory(false)
            story.setOnFocusChangeListener { v, focused ->
                styleStory(focused)
                ui.lift(v, focused, 1.015f, 14)
            }
            tellStory()
            story.setOnClickListener {
                val expanded = story.maxLines == Integer.MAX_VALUE
                story.maxLines = if (expanded) 3 else Integer.MAX_VALUE
                story.ellipsize = if (expanded) TextUtils.TruncateAt.END else null
                story.contentDescription = if (expanded) "Hikâye kısaltıldı. Tamamı için OK tuşuna bas" else "Hikâyenin tamamı açık. Kısaltmak için OK tuşuna bas"
                tellStory()
            }
            // The plate's padding sits outside the words: they line up with the name above.
            top.addView(story, ui.ll(w, w, left = -20, top = 22 - 12))
            // On its way: its lines are kept free, so the buttons below do not jump when it comes.
            if (storyWaits) {
                story.minLines = 3
                story.visibility = View.INVISIBLE
            }
        }
        val buttons = ui.hbox()
        heroButtons = buttons
        buttons.clipChildren = false
        buttons.clipToPadding = false
        buttons.gravity = Gravity.TOP
        // As the home screen's film and the opening (HomeLook): İzle in the film's colour, the rest
        // round glass buttons named below; the film's own marks after a thin line.
        playBtn = HomeLook.play(ui, this, "İzle") { filmAccent }
        playBtn.setOnFocusChangeListener { _, f ->
            stylePlay(f)
            ui.lift(playBtn, f, D.GROW_CARD, 26)
            if (f && !Fx.held) playBtn.post { Fx.shine(playBtn, ui.uf(38)) }
            // The remote stays on "İzle": the film's sources are looked up now, so a press starts it at once.
            playBtn.removeCallbacks(readySources)
            if (f) playBtn.postDelayed(readySources, 2_000)
        }
        if (Cinemas.state(film) == "soon") cinemaState = "soon"
        playBtn.setOnClickListener {
            val fresh = MediaPlaybackStore(this).last(film.key).isBlank()
            if (cinemaState == "soon" && fresh) {
                // Not out yet: the big button sets the reminder itself, no need to look for Hatırlat.
                if (!reminded()) toggleReminder()
                else Glass.toast(this, remindText(), long = true)
            } else if (cinemaState == "now" && fresh && cinemaFound != 1) {
                // In cinemas and not found in the sources (yet): said, and looked for once more.
                if (cinemaFound == 0) Glass.toast(this, "Kaynaklara bakıyorum. Bulunursa bu düğme “İzle” olacak")
                else {
                    Glass.toast(this, "Henüz hiçbir kaynakta yok. Yeniden bakıyorum", long = true)
                    checkCinema(again = true)
                }
            } else if (film.id <= 0) {
                Glass.toast(this, "Bu yapım film kataloğunda bulunamadı, açılamıyor")
            } else if (caughtUp) {
                caughtUpMenu()
            } else {
                // A series continues on the episode it was left at (or the one after a finished one).
                MediaSourcePickerActivity.open(this, film, resumeEpisode = continueEpisode)
            }
        }
        updatePlayBtn()
        if (!film.isSeries && cinemaState.isEmpty()) loadCinemaState()
        // The sources are looked for as the page opens (a moment later, once the page is drawn).
        playBtn.postDelayed(readySources, READY_SOURCES_MS)
        fun act(label: String, icon: Int, go: () -> Unit): LinearLayout {
            val b = HomeLook.round(ui, this, label, icon) { filmAccent }
            b.setOnClickListener { go() }
            return b
        }
        val trailer = act("Fragman", R.drawable.ic_film) {
            // A series followed week by week: the coming episode's trailer first, its own in the page's menu.
            val episode = episodeTrailer()
            if (episode != null) {
                TrailerActivity.openEpisode(this, film, episode)
            } else if (!film.hasTrailer && StreailerTrailers.cached(film) == null) {
                Glass.toast(this, "Fragman bulunamadı")
            } else {
                try {
                    TrailerActivity.open(this, film)
                } catch (e: Exception) {
                    Glass.toast(this, "Açılamadı")
                }
            }
        }
        if (!film.hasTrailer && StreailerTrailers.cached(film) == null &&
            episodeTrailer() == null) trailer.visibility = View.GONE
        // The remote on "Fragman": its trailer is made ready now, if it is not yet, so it starts at once.
        val style = trailer.onFocusChangeListener
        trailer.setOnFocusChangeListener { v, f ->
            style?.onFocusChange(v, f)
            if (f) readyTrailer(true)
        }
        trailerBtn = trailer
        // A title from TMDB (Keşfet's "Daha fazla", a person's films) comes without its trailer.
        // Or one Gemini was not asked about yet (Smart): its Turkish summary and family note, once.
        if (storyWaits || incomplete()) completeFromTmdb()
        // Everything but where the story comes from (Listem, older records): that alone.
        else if (film.based == null && film.id > 0 && !Fx.lite) completeFromTmdb(originsOnly = true)
        dozeBtn = act("Uyuduğun yer", R.drawable.ic_history) { wakeUp() }
        listBtn = act("", R.drawable.ic_plus) { toggleList() }
        // Held: kendi listeler ("Cuma geceleri"), apart from Listem.
        listBtn.setOnLongClickListener { MyLists.addTo(this, film); true }
        updateListBtn()
        watchedBtn = act("İzledim", R.drawable.ic_eye) { toggleWatched() }
        likeBtn = act("Beğendim", R.drawable.ic_heart_outline) { toggleLike() }
        notBtn = act("Bana önerme", R.drawable.ic_not) { toggleNot() }
        leftBtn = act("", R.drawable.ic_close) { toggleLeft() }
        updateMarks()
        if (upcoming) {
            // Not out yet in Turkey: nothing to have watched.
            watchedBtn.visibility = View.GONE
            likeBtn.visibility = View.GONE
            notBtn.visibility = View.GONE
        }
        remindBtn = act("", R.drawable.ic_bell) { toggleReminder() }
        updateRemindBtn()
        if (!upcoming) remindBtn.visibility = View.GONE
        // Film gecesi: plan this one for a time tonight.
        nightBtn = act("", R.drawable.ic_moon) { planNight() }
        updateNightBtn()
        if (upcoming || Remote.isOff("night")) nightBtn.visibility = View.GONE
        val another = act("Başka öner", R.drawable.ic_dice) {
            Surprise.next(this)
            finish()
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
        if (!surprise) another.visibility = View.GONE
        for (b in listOf(playBtn, dozeBtn, trailer, listBtn, nightBtn, watchedBtn, likeBtn, notBtn, leftBtn, remindBtn, another)) {
            val own = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                own?.onFocusChange(v, f)
                if (f) heroInView()
            }
        }
        buttons.addView(playBtn, ui.ll(w, ui.u(76), right = 22))
        // A film LeXia picked for tonight: "Başka öner" right beside "İzle", no scrolling to it.
        for (b in listOf(dozeBtn, another, trailer, listBtn)) buttons.addView(b, ui.ll(w, w, left = 8, right = 8))
        val marks = listOf(nightBtn, watchedBtn, likeBtn, notBtn, leftBtn, remindBtn)
        if (marks.any { it.visibility == View.VISIBLE }) {
            val line = View(this)
            line.setBackgroundColor(Color.argb(46, 255, 255, 255))
            buttons.addView(line, ui.ll(maxOf(1, ui.u(2)), ui.u(44), left = 18, right = 18, top = 16))
        }
        for (b in marks) buttons.addView(b, ui.ll(w, w, left = 8, right = 8))
        top.addView(buttons, ui.ll(w, w, top = 34))
        // Quiet notes under the buttons: tonight's timing, where it streams, the found copies' voices.
        tonight = ui.text("", 18, C.TEXT2, 500)
        // (As a letter, the clock came from another font and stood there as small as a dot.)
        getDrawable(R.drawable.ic_clock)?.mutate()?.let {
            it.setTint(C.TEXT2)
            it.setBounds(0, 0, ui.u(22), ui.u(22))
            tonight.setCompoundDrawables(it, null, null, null)
            tonight.compoundDrawablePadding = ui.u(10)
        }
        top.addView(tonight, ui.ll(w, w, top = 18))
        updateTonight()
        // "Sana uyar": what in it is the owner's; filled off the main thread ([showSuits]).
        suitsLine = ui.text("", 18, C.TEXT2, 500)
        suitsLine?.maxLines = 1
        suitsLine?.ellipsize = TextUtils.TruncateAt.END
        suitsLine?.maxWidth = ui.u(1200)
        suitsLine?.visibility = View.GONE
        top.addView(suitsLine, ui.ll(w, w, top = 12))
        showSuits()
        dozeLine = ui.text("", 18, C.TEXT2, 500)
        top.addView(dozeLine, ui.ll(w, w, top = 12))
        top.addView(resumeLine, ui.ll(w, w, top = 12))
        updateDoze()
        // Where it streams in Turkey ("Nerede izlenir"); nothing is played here.
        whereLine = ui.hbox()
        whereLine.gravity = Gravity.CENTER_VERTICAL
        top.addView(whereLine, ui.ll(w, w, top = 10))
        fillWhere()
        top.addView(voices, ui.ll(w, w, top = 8))
        // "Hangi sağlayıcılarda aranır": the add-ons and providers a source is looked for in, for this kind.
        if (!upcoming) {
            val searched = ui.text("", 16, C.TEXT3, 500)
            searched.maxLines = 1
            searched.ellipsize = TextUtils.TruncateAt.END
            searched.maxWidth = ui.u(1100)
            searched.visibility = View.GONE
            top.addView(searched, ui.ll(w, w, top = 6))
            Thread {
                val names = try { searchedIn(applicationContext, film.isSeries) } catch (e: Exception) { emptyList() }
                runOnUiThread {
                    if (isFinishing || isDestroyed || names.isEmpty()) return@runOnUiThread
                    searched.text = "Kaynak aranacak yerler:  " + names.take(5).joinToString("  ·  ") +
                        (if (names.size > 5) "  +${names.size - 5}" else "")
                    searched.visibility = View.VISIBLE
                }
            }.start()
        }
        // Free / ad-supported services are shown separately so subscription availability isn't confused with free viewing.
        val freePlatforms = film.free.distinct()
        if (freePlatforms.isNotEmpty()) {
            val freeLine = ui.hbox()
            freeLine.gravity = Gravity.CENTER_VERTICAL
            val freeTitle = ui.text("ÜCRETSİZ", 16, Color.parseColor("#9BE6B9"), 800)
            freeTitle.letterSpacing = 0.08f
            freeTitle.includeFontPadding = false
            freeTitle.setPadding(ui.u(10), ui.u(4), ui.u(10), ui.u(4))
            freeTitle.background = ui.round(Color.argb(150, 22, 34, 29), D.BADGE, 1, Color.argb(100, 100, 220, 160))
            freeLine.addView(freeTitle)
            val names = ui.text(freePlatforms.joinToString("  ·  "), 18, C.TEXT, 500)
            names.maxLines = 1
            names.ellipsize = TextUtils.TruncateAt.END
            names.maxWidth = ui.u(900)
            freeLine.addView(names, ui.ll(w, w, left = 12))
            top.addView(freeLine, ui.ll(w, w, top = 10))
        }
        // Opened from a row: a quiet line says the row's other films are a press away.
        val at = siblings.indexOfFirst { it.key == film.key }
        if (at >= 0 && siblings.size > 1) {
            val before = siblings.getOrNull(at - 1)?.title
            val after = siblings.getOrNull(at + 1)?.title
            val hint = listOfNotNull(before?.let { "◀  $it" }, after?.let { "$it  ▶" }).joinToString("        ")
            val line = ui.text(hint, 16, C.TEXT3, 500)
            line.maxLines = 1
            line.ellipsize = TextUtils.TruncateAt.END
            top.addView(line, ui.ll(w, w, top = 12))
        }
        col.addView(top, ui.ll(m, w))

        // A series: its seasons and episodes on this page; an episode opens its sources.
        val hasEpisodes = film.isSeries && film.id > 0
        // Apple TV: the page's parts as tabs, peeking at the bottom of the first screen; each scrolls to its part.
        val tabs = ui.hbox()
        tabs.clipChildren = false
        tabs.clipToPadding = false
        tabs.setPadding(ui.u(6), ui.u(10), ui.u(6), ui.u(10))
        col.addView(tabs, ui.ll(w, w, top = 0, bottom = 20))
        val parts = ArrayList<Pair<String, View>>()
        if (hasEpisodes) {
            val episodesLabel = label("BÖLÜMLER")
            parts.add("Bölümler" to episodesLabel)
            col.addView(episodesLabel, ui.ll(w, w, top = 10))
            episodeSummary = ui.text("", 18, C.TEXT2, 500)
            episodeSummary.visibility = View.GONE
            col.addView(episodeSummary, ui.ll(w, w, top = 6))
            seriesNote = ui.text("", 17, C.TEXT3, 500)
            seriesNote.visibility = View.GONE
            col.addView(seriesNote, ui.ll(w, w, top = 4))
            seasonRow = ui.hbox()
            col.addView(rowOf(seasonRow), rowParams())
            episodeRow = ui.posterRow()
            episodeNote = ui.text("Bölümler yükleniyor…", 18, C.TEXT2, 500)
            episodeRow.addView(episodeNote)
            col.addView(rowOf(episodeRow), rowParams())
            loadEpisodes()
        }
        // Empty (and their tabs away) for a title that came with little, until the rest is here ([completed]).
        fun part(name: String, top: Int): LinearLayout {
            val box = ui.vbox()
            box.clipChildren = false
            box.clipToPadding = false
            box.visibility = View.GONE
            parts.add(name to box)
            col.addView(box, ui.ll(m, w, top = top))
            return box
        }
        castBox = part("Oyuncular", if (hasEpisodes) 40 else 10)
        similarBox = part("Benzerleri", 40)
        // Film serisi ("Yüzüklerin Efendisi"): filled when TMDB answers (loadExtras).
        seriesBox = ui.vbox()
        seriesBox.visibility = View.GONE
        col.addView(seriesBox, ui.ll(m, w))
        val about = aboutBlock()
        parts.add("Hakkında" to about)
        col.addView(about, ui.ll(m, w, top = 46))
        loadExtras()
        for ((name, target) in parts) {
            val chip = HomeLook.segment(ui, name, false, 18)
            chip.setOnClickListener {
                scroll.glideTo(target.top - ui.u(170))
            }
            // The tabs stand on the first screen: choosing one brings the name back into full view.
            val own = chip.onFocusChangeListener
            chip.setOnFocusChangeListener { v, f ->
                own?.onFocusChange(v, f)
                if (f) heroInView()
            }
            tabs.addView(chip, ui.ll(w, ui.u(48), right = 4))
            if (target.visibility == View.GONE) { chip.visibility = View.GONE; laterTabs[target] = chip }
        }
        fillPeople()
        fillSimilar()
        // Not a place on the page: the film's picture, chosen by hand ([LookActivity]).
        if (film.id > 0) {
            val chip = HomeLook.segment(ui, "Resmini seç", false, 18)
            chip.setOnClickListener { LookActivity.open(this, film) }
            val own = chip.onFocusChangeListener
            chip.setOnFocusChangeListener { v, f ->
                own?.onFocusChange(v, f)
                if (f) heroInView()
            }
            tabs.addView(chip, ui.ll(w, ui.u(48), right = 4))
        }
        HomeLook.capsule(ui, tabs)

        // Scrolling down: the picture drifts slower than the page, and the name stays on top.
        stuck = stickyTitle()
        frame.addView(stuck, ui.fl(m, w, Gravity.TOP))
        // A "Detaylar" button asked for the page itself: no opening card, Back closes it as before.
        val full = intent.getBooleanExtra(FULL, false)
        if (!full) {
            intro = buildIntro(screenH)
            frame.addView(intro, ui.fl(m, m))
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            // Going down while the picture still settles: the page's own drift takes it over.
            if (y > 0 && settle != null) {
                settle?.cancel()
                settle = null
                back.translationX = 0f
            }
            // Down to the cast and similar films: the trailer gives the screen back.
            if (y > 0) { stopPageTrailer(); leaveMood() } else queuePageTrailer()
            if (homing == null) standAt(y.toFloat())
        }

        setContentView(frame)
        // The page paints its own black: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        // Açılış süreleri: from here to the page's first drawing.
        frame.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (frame.viewTreeObserver.isAlive) frame.viewTreeObserver.removeOnPreDrawListener(this)
                Timings.add(this@DetailActivity, Timings.DETAIL, android.os.SystemClock.uptimeMillis() - createdAt)
                return true
            }
        })
        Sound.attach(this)
        Sound.event(Sound.OPEN)
        // "Son baktıkların" is written as JSON (twelve whole films): in the background.
        val seen = film
        val keep = prefs
        Perf.later("recent-${seen.key}") { keep.addRecent(seen) }
        playBtn.requestFocus()

        // The shades of what is opened: over the picture the page came with they come in softly.
        val on = listOf(Shades.EDGE) + if (full) Shades.FILM_PAGE else Shades.FILM_CARD
        shade.set(if (full) Shades.FILM_CARD else Shades.FILM_PAGE, 0f)
        // The card's words stand on the right, the page's on the left (dark enough there for any picture).
        shade.hold(Shades.FILM_BRIGHT, if (full) 0f else 1f, 0)
        shade.set(on, if (came != null) 0f else 1f)
        shade.to(on, 1f, 480)
        if (full) {
            enter(col, top)
            return
        }
        // The page opens on its opening card; "Detaylar" (or ▼) brings the page above.
        introOn = true
        scroll.visibility = View.INVISIBLE
        scroll.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        introPlay.requestFocus()
        if (Fx.lite) {
            intro.alpha = 0f
            intro.animate().alpha(1f).setDuration(600).start()
        } else rise(introParts)
    }

    // The opening card (as on Apple TV): the scene picture whole, the film's name on the right, and
    // only İzle · Fragman · Detaylar. The full page (facts, buttons, episodes, cast) is one press away.
    private lateinit var intro: FrameLayout
    private lateinit var introRow: LinearLayout
    private lateinit var introPlay: TextView
    private lateinit var introTrailer: View
    private lateinit var introMore: View
    /** "Hatırlat" on the opening card of a film not out yet; null otherwise. */
    private var introRemind: LinearLayout? = null
    private lateinit var introTitle: TextView
    private val introParts = ArrayList<View>()
    private var introOn = false
    /** Every shade of the page in one: its own, and the opening card's ([Shades.FILM]). */
    private lateinit var shade: Shade

    private fun buildIntro(screenH: Int): FrameLayout {
        val m = ui.match
        val w = ui.wrap
        val box = FrameLayout(this)
        box.clipChildren = false

        val col = ui.vbox()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.clipToPadding = false
        val surprise = intent.getBooleanExtra(SURPRISE, false)
        val tag = when {
            surprise -> "BU AKŞAM İÇİN SEÇTİM"
            isUpcoming() -> "YAKINDA  ·  " + releaseText().uppercase(Locale("tr", "TR"))
            else -> ""
        }
        if (tag.isNotEmpty()) {
            val t = ui.label(tag)
            t.gravity = Gravity.CENTER
            col.addView(t, ui.ll(w, w, bottom = 18))
            introParts.add(t)
        }
        // The film's logo; its name in large letters when there is none, or it is late (LogoName).
        val name = FrameLayout(this)
        val logo = ImageView(this)
        logo.visibility = View.GONE
        val title = ui.text(film.title, 84, C.TEXT, 800)
        title.gravity = Gravity.CENTER
        title.letterSpacing = -0.02f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.maxWidth = ui.u(840)
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(140, 0, 0, 0))
        HomeLook.tintTitle(title, filmAccent)
        introTitle = title
        name.addView(title, ui.fl(w, w, Gravity.CENTER))
        name.addView(logo, ui.fl(w, w, Gravity.CENTER))
        col.addView(name, ui.ll(w, w))
        introParts.add(name)
        if (film.logo.isNotEmpty()) {
            // The same picture as the page's own logo (one copy in the cache).
            LogoName.of(this, ui, film, title, logo, LogoName.Place.OPENING)
        }
        if (film.tagline.isNotEmpty()) {
            val t = ui.text(film.tagline, 30, C.TEXT, 400)
            t.gravity = Gravity.CENTER
            t.maxLines = 2
            t.ellipsize = TextUtils.TruncateAt.END
            t.maxWidth = ui.u(840)
            t.alpha = 0.9f
            t.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(140, 0, 0, 0))
            HomeLook.story(t, film.tagline, ui.u(840))
            col.addView(t, ui.ll(w, w, top = 26))
            introParts.add(t)
        }
        val facts = ui.hbox()
        facts.gravity = Gravity.CENTER_VERTICAL
        if (film.imdb > 0) facts.addView(HomeLook.imdb(ui, film.imdb), ui.ll(w, w, right = 24))
        val line = ui.text(film.details(1), 23, C.TEXT2, 500)
        line.maxLines = 1
        line.ellipsize = TextUtils.TruncateAt.END
        factLines.add(line to 1)
        facts.addView(line)
        col.addView(facts, ui.ll(w, w, top = 16))
        introParts.add(facts)
        val note = storyNote()
        col.addView(note, ui.ll(w, w, top = 16))
        introParts.add(note)

        introRow = ui.hbox()
        introRow.clipChildren = false
        introRow.clipToPadding = false
        introRow.setPadding(ui.u(20), ui.u(16), ui.u(20), ui.u(4))
        introRow.gravity = Gravity.TOP
        // As the home screen's film (HomeLook): İzle in the film's colour, the rest round glass.
        fun button(label: String, icon: Int, go: () -> Unit): View {
            val b = HomeLook.round(ui, this, label, icon) { filmAccent }
            b.setOnClickListener { go() }
            introRow.addView(b, ui.ll(w, w, left = 8, right = 8))
            return b
        }
        // İzle and Fragman are the page's own buttons (resume, next episode, in cinemas, trailer).
        introPlay = HomeLook.play(ui, this, "İzle") { filmAccent }
        introPlay.setOnClickListener { playBtn.performClick() }
        introRow.addView(introPlay, ui.ll(w, ui.u(76), right = 30))
        val playStyle = introPlay.onFocusChangeListener
        introPlay.setOnFocusChangeListener { v, f ->
            playStyle?.onFocusChange(v, f)
            // As on "Oynat": resting on it looks the sources up, so a press starts at once.
            playBtn.removeCallbacks(readySources)
            if (f) playBtn.postDelayed(readySources, 2_000)
        }
        introDoze = button("Uyuduğun yer", R.drawable.ic_history) { wakeUp() }
        introDoze?.visibility = dozeBtn.visibility
        introTrailer = button("Fragman", R.drawable.ic_film) { trailerBtn.performClick() }
        val trailerStyle = introTrailer.onFocusChangeListener
        introTrailer.setOnFocusChangeListener { v, f ->
            trailerStyle?.onFocusChange(v, f)
            if (f) readyTrailer(true)
        }
        // LeXia's pick for tonight: another one is a press away here too.
        if (intent.getBooleanExtra(SURPRISE, false)) {
            button("Başka öner", R.drawable.ic_dice) {
                Surprise.next(this)
                finish()
                overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            }
        }
        // Not out yet: Hatırlat right here, without going into the page.
        if (remindBtn.visibility == View.VISIBLE) {
            introRemind = button("Hatırlat", R.drawable.ic_bell) { toggleReminder() } as LinearLayout
            updateRemindBtn()
        }
        introMore = button("Detaylar", R.drawable.ic_info) { showDetails() }
        col.addView(introRow, ui.ll(w, w, top = 40))
        introParts.add(introRow)
        syncIntro()

        val lp = FrameLayout.LayoutParams(ui.u(1000), w, Gravity.END or Gravity.CENTER_VERTICAL)
        lp.rightMargin = ui.u(50)
        lp.topMargin = ui.u(70)
        box.addView(col, lp)
        return box
    }

    /** The opening's buttons say what the page's say: "Devam et", "Sonraki", "Vizyonda"; no trailer, no Fragman. */
    private fun syncIntro() {
        if (!::introPlay.isInitialized) return
        val t = playBtn.text.toString().removePrefix("▶").trim().substringBefore("  ·").trim()
        introPlay.text = if (t.isEmpty() || t == "Oynat") "İzle" else t
        introTrailer.visibility = trailerBtn.visibility
    }

    /** "Detaylar" or ▼: the opening card steps aside and the full page comes up, its lines rising. */
    private fun showDetails() {
        if (!introOn) return
        introOn = false
        leaveMood()
        endEntrance()
        intro.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        intro.animate().cancel()
        intro.animate().alpha(0f).translationX(ui.uf(40)).setDuration(240)
            .withEndAction { if (!introOn) intro.visibility = View.INVISIBLE }.start()
        shade.to(Shades.FILM_CARD, 0f, 240)
        shade.hold(Shades.FILM_BRIGHT, 0f, 240)
        shade.to(Shades.FILM_PAGE, 1f, 360)
        scroll.animate().cancel()
        scroll.alpha = 1f
        scroll.visibility = View.VISIBLE
        scroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        hero.alpha = 1f
        playBtn.requestFocus()
        enter(hero.parent as View, hero as LinearLayout)
    }

    /** The picture on its way back to the first screen, while the page goes from its rows to the opening card. */
    private var homing: android.animation.ValueAnimator? = null

    /** The picture, its frost and the name on top as they look with the page scrolled to [y]. */
    private fun standAt(y: Float) {
        val screenH = resources.displayMetrics.heightPixels
        if (!Fx.lite) {
            back.translationY = -y * 0.22f
            val z = 1f + (y / screenH).coerceIn(0f, 1f) * 0.05f
            back.scaleX = z
            back.scaleY = z
        }
        // Frosted glass rises as the page goes down: the film stays behind, softly. It stands still
        // (moved with the picture, it ended in a line above the screen's foot).
        val g = (y / (screenH * 0.45f)).coerceIn(0f, 1f)
        frost.alpha = g
        // Under the whole frost nothing can be seen: the TV is not made to paint it either.
        val seen = if (g >= 1f && frost.drawable != null) View.INVISIBLE else View.VISIBLE
        if (behind.visibility != seen) behind.visibility = seen
        val t = ((y - screenH * 0.42f) / (screenH * 0.14f)).coerceIn(0f, 1f)
        stuck.alpha = t
        stuck.translationY = -ui.uf(18) * (1 - t)
    }

    /** From down in the rows the picture comes back softly with the opening card (it snapped into place, 25 Aralık). */
    private fun comeHome() {
        homing?.cancel()
        // Past the whole frost there is nothing to see of the way.
        val from = minOf(scroll.scrollY.toFloat(), resources.displayMetrics.heightPixels * 0.6f)
        if (from <= 0f || Fx.lite) return
        val a = android.animation.ValueAnimator.ofFloat(from, 0f)
        a.duration = 320
        a.interpolator = DecelerateInterpolator(1.6f)
        a.addUpdateListener { if (homing === a) standAt(it.animatedValue as Float) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (homing !== a) return
                homing = null
                standAt(scroll.scrollY.toFloat())
            }
        })
        homing = a
        a.start()
    }

    /** Back from the full page: the opening card again, on "Detaylar". */
    private fun backToIntro() {
        introOn = true
        comeHome()
        endEntrance()
        scroll.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        intro.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        intro.visibility = View.VISIBLE
        intro.animate().cancel()
        intro.animate().alpha(1f).translationX(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
        shade.to(Shades.FILM_CARD, 1f, 320)
        shade.hold(Shades.FILM_BRIGHT, 1f, 320)
        shade.to(Shades.FILM_PAGE, 0f, 320)
        scroll.animate().cancel()
        scroll.animate().alpha(0f).setDuration(220).withEndAction {
            if (!introOn) return@withEndAction
            scroll.visibility = View.INVISIBLE
            scroll.scrollTo(0, 0)
            scroll.alpha = 1f
        }.start()
        introMore.requestFocus()
    }

    /** The opening's moving parts; the first key ends them (nothing waits for an animation). */
    private val entering = ArrayList<View>()
    /** The picture settling into place as the page opens. */
    private var settle: android.animation.ValueAnimator? = null

    /**
     * The page opens like a film's title card: the first screen's lines rise into place one after
     * another (the label, the name, the facts, then the buttons), about a second in all. "Oynat" has
     * the remote from the start. Light mode keeps the plain fade.
     */
    private fun enter(col: View, first: LinearLayout) {
        if (Fx.lite) {
            col.alpha = 0f
            col.translationY = ui.uf(20)
            col.animate().alpha(1f).translationY(0f).setDuration(600).setInterpolator(DecelerateInterpolator(2f)).start()
            return
        }
        rise((0 until first.childCount).map { first.getChildAt(it) })
    }

    /** [views] rise into place one after another, about a second in all. */
    private fun rise(views: List<View>) {
        val rise = ui.uf(24)
        for ((i, v) in views.withIndex()) {
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = rise
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(90L + minOf(i, 8) * 50L)
                .setDuration(480)
                .setInterpolator(DecelerateInterpolator(2.2f))
                .start()
            entering.add(v)
        }
        val ends = ArrayList(views)
        frame.postDelayed({ if (entering.containsAll(ends)) entering.removeAll(ends.toSet()) }, 1400)
    }

    /** A key during the opening: everything in place at once. */
    private fun endEntrance() {
        for (v in entering) {
            v.animate().cancel()
            v.alpha = 1f
            v.translationY = 0f
        }
        entering.clear()
    }

    /**
     * The scene picture fades in a touch closer and slightly aside, then settles into place over a
     * second and a half (a slow camera move). At once in light mode.
     */
    private fun settleBack() {
        back.animate().alpha(1f).setDuration(if (Fx.lite) 700 else 520).start()
        if (Fx.lite) return
        settle?.cancel()
        // Down in the rows already: the page's own drift has it.
        if (::scroll.isInitialized && scroll.scrollY > 0) return
        val drift = ui.uf(Passage.ASIDE)
        val a = android.animation.ValueAnimator.ofFloat(0f, 1f)
        a.duration = 1600
        a.interpolator = DecelerateInterpolator(1.8f)
        a.addUpdateListener {
            val t = it.animatedValue as Float
            val z = Passage.CLOSE + (1f - Passage.CLOSE) * t
            back.scaleX = z
            back.scaleY = z
            back.translationX = drift * (1 - t)
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (settle === a) settle = null
            }
        })
        settle = a
        a.start()
    }

    /** The film has no scene picture (or it did not come): its poster, blurred and dark, behind the page. */
    private fun posterBehind() {
        if (film.poster.isEmpty()) return
        val path = film.poster
        Img.run(this, Runnable {
            val soft = Net.bitmap("https://image.tmdb.org/t/p/w342$path", 342, true)?.let { Fx.blurred(it, scale = 6, passes = 2) }
            val light = soft?.let { Fx.accent(it) } ?: 0
            runOnUiThread {
                if (isFinishing || isDestroyed || soft == null) return@runOnUiThread
                lightOf(light)
                android.graphics.Canvas(soft).drawColor(Color.argb(90, 0, 0, 0))
                back.setImageBitmap(soft)
                frostOf(soft)
                settleBack()
            }
        })
    }

    /** The frost behind the rows, from the page's picture [b]: blurred and dimmed in one small picture. */
    private fun frostOf(b: android.graphics.Bitmap) {
        // A poster melted into the page's picture is small and soft already.
        val soft = (if (b.width < 200) b.copy(android.graphics.Bitmap.Config.ARGB_8888, true) else Fx.blurred(b)) ?: return
        Fx.dusk(soft, FROST_KEEP, FROST_MOST)
        frost.background = null
        frost.setImageBitmap(soft)
        if (::stuck.isInitialized) stuck.invalidate()
    }

    /** Back on the first screen's buttons or tabs: the page at its top, the name fully lit. */
    private fun heroInView() {
        // Only passing by while a row is drawn again.
        if (redrawing) return
        scroll.glideTo(0)
        if (hero.alpha < 1f) hero.animate().alpha(1f).setDuration(D.MED).start()
    }

    /**
     * Scrolled down: a thin strip of dark glass at the top with the film's logo (or name) and its
     * facts, so the page never loses whose it is (as on Apple TV).
     */
    private fun stickyTitle(): View {
        val bar = ui.hbox()
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(ui.u(110), ui.u(24), ui.u(110), ui.u(24))
        // The frost itself, a little deeper: what goes by under the strip is gone, not seen through its words.
        bar.background = android.graphics.drawable.LayerDrawable(
            arrayOf(
                object : android.graphics.drawable.ColorDrawable(Color.rgb(14, 14, 18)) {
                    private val deeper = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                        colorFilter = android.graphics.LightingColorFilter(Color.rgb(150, 150, 154), 0)
                    }
                    override fun draw(canvas: android.graphics.Canvas) {
                        val b = (frost.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return super.draw(canvas)
                        canvas.save()
                        canvas.clipRect(bounds)
                        canvas.concat(frost.imageMatrix)
                        canvas.drawBitmap(b, 0f, 0f, deeper)
                        canvas.restore()
                    }
                },
                ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(40, 255, 255, 255), Color.TRANSPARENT)
            )
        ).also { it.setLayerHeight(1, maxOf(1, ui.u(2))); it.setLayerGravity(1, Gravity.BOTTOM) }
        val t = ui.text(film.title, 30, C.TEXT, 700)
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        if (film.logo.isNotEmpty()) {
            val mark = ImageView(this)
            mark.adjustViewBounds = true
            mark.maxHeight = ui.u(58)
            mark.maxWidth = ui.u(300)
            mark.scaleType = ImageView.ScaleType.FIT_START
            mark.visibility = View.GONE
            bar.addView(mark, ui.ll(ui.wrap, ui.wrap, right = 30))
            Img.load(this, "w500", film.logo, ui.u(300), mark, opaque = false, logo = true) { ok ->
                if (ok) {
                    mark.visibility = View.VISIBLE
                    t.visibility = View.GONE
                }
            }
        }
        bar.addView(t, ui.ll(ui.wrap, ui.wrap, right = 30))
        val line = ui.text(film.details(2), 19, C.TEXT2, 500)
        line.maxLines = 1
        line.ellipsize = android.text.TextUtils.TruncateAt.END
        factLines.add(line to 2)
        bar.addView(line, ui.ll(0, ui.wrap, weight = 1f))
        bar.alpha = 0f
        return bar
    }

    private lateinit var seriesBox: LinearLayout
    private lateinit var aboutFacts: LinearLayout
    /** The first of "Hakkında"'s facts, the film's own ([writeFacts]); the crew and the family note stand after them. */
    private lateinit var ownFacts: LinearLayout

    private lateinit var whereLine: LinearLayout
    private lateinit var certBadge: TextView
    private lateinit var castBox: LinearLayout
    private lateinit var similarBox: LinearLayout
    /** The tabs of parts still empty. */
    private val laterTabs = HashMap<View, View>()

    /** [box] has its row now: it and its tab show. What the remote stands on below it stays where it is on the screen. */
    private fun filled(box: LinearLayout) {
        val below = scroll.scrollY > 0 && window.decorView.findFocus()?.let { f ->
            val at = IntArray(2)
            f.getLocationInWindow(at)
            val y = at[1]
            (box.parent as View).getLocationInWindow(at)
            y > at[1] + box.top
        } == true
        box.visibility = View.VISIBLE
        laterTabs.remove(box)?.visibility = View.VISIBLE
        if (below) box.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (b <= t) return
                v.removeOnLayoutChangeListener(this)
                val more = b - t + (v.layoutParams as LinearLayout.LayoutParams).topMargin
                scroll.post { scroll.scrollBy(0, more) }
            }
        })
    }

    /** "YÖNETMEN VE OYUNCULAR": the director first (each name of a few), then the cast. */
    private fun fillPeople() {
        if (castBox.childCount > 0 || film.cast.isEmpty() && film.director.isEmpty()) return
        val maker = if (film.isSeries) "Yaratıcı" else "Yönetmen"
        castBox.addView(label(if (film.director.isNotEmpty()) maker.uppercase(Locale("tr", "TR")) + " VE OYUNCULAR" else "OYUNCULAR"), ui.ll(ui.wrap, ui.wrap))
        val row = ui.posterRow()
        film.director.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(2).forEach { row.addView(castCard(CastMember(it, maker, ""))) }
        for (c in film.cast) row.addView(castCard(c))
        castBox.addView(rowOf(row), rowParams())
        filled(castBox)
        showFamiliar()
    }

    private fun fillSimilar() {
        if (similarBox.childCount > 0 || film.similar.isEmpty()) return
        similarBox.addView(label(if (film.isSeries) "BENZER DİZİLER" else "BENZER FİLMLER"), ui.ll(ui.wrap, ui.wrap))
        val row = ui.posterRow()
        // The ones that suit the owner first ([Suits.order]; the taste already worked out, nothing is waited for).
        for (s in Suits.order(film.similar, Taste.known())) row.addView(similarCard(s))
        similarBox.addView(rowOf(row), rowParams())
        filled(similarBox)
    }

    /**
     * Where it streams in Turkey, each platform in its own colour ("NETFLIX" on red): "Platformda var", and the one it
     * is still to come to with its day ([Arrivals.where]). Only telling: LeXia plays it from its own sources.
     */
    private fun fillWhere() {
        whereLine.removeAllViews()
        val at = Arrivals.where(film)
        fun badge(name: String, left: Int) {
            val b = ui.whereBadge()
            ui.setWhere(b, name)
            b.text = capitals(name)
            whereLine.addView(b, ui.ll(ui.wrap, ui.wrap, left = left, right = 10))
        }
        if (at.now.isNotEmpty()) whereLine.addView(ui.text("Platformda var", 18, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, right = 14))
        at.now.take(4).forEach { badge(it, 0) }
        if (at.coming.isNotEmpty()) {
            badge(at.coming, if (at.now.isEmpty()) 0 else 16)
            whereLine.addView(ui.text(Arrivals.comingWords(at.day, film.newSeason), 18, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, left = 4))
        }
        whereLine.visibility = if (whereLine.childCount == 0) View.GONE else View.VISIBLE
    }

    /** An episode's length, a film's own; 0 unknown. */
    private fun minutes(): Int = film.runtime.takeIf { it > 0 } ?: seriesFacts?.episodeMinutes ?: 0

    private fun writeFacts() {
        ownFacts.removeAllViews()
        fun fact(name: String, value: String) {
            if (value.isBlank()) return
            ownFacts.addView(ui.text(name.uppercase(Locale("tr", "TR")), 15, C.TEXT3, 700).also { it.letterSpacing = 0.14f }, ui.ll(ui.wrap, ui.wrap, top = if (ownFacts.childCount == 0) 0 else 18))
            ownFacts.addView(ui.text(value, 21, C.TEXT, 500), ui.ll(ui.wrap, ui.wrap, top = 4))
        }
        val several = "," in film.director
        fact("Tür", film.genreWords())
        fact(if (film.isSeries) (if (several) "Yaratıcılar" else "Yaratıcı") else if (several) "Yönetmenler" else "Yönetmen", film.director)
        fact("Yıl", film.year)
        if (minutes() > 0) fact(if (film.isSeries) "Bölüm süresi" else "Süre", lengthText(minutes()))
        if (film.imdb > 0) fact("IMDb", String.format(Locale("tr", "TR"), "%.1f", film.imdb))
        fact("Yaş sınırı", film.cert)
        fact("Başroller", film.cast.take(4).joinToString(", ") { it.name })
    }

    /** What TMDB says of the series as a whole is here. */
    private fun factsCame(facts: SeriesRhythm.Facts?) {
        seriesFacts = facts
        if (!film.isSeries || film.runtime > 0 || minutes() <= 0) return
        writeFacts()
        updateTonight()
    }

    /** Senarist and the rest of the crew under "Hakkında"; the film series as a row of its own. */
    private fun loadExtras() {
        if (film.id <= 0) return
        val asked = film
        Thread {
            Perf.belowScreen()
            val x = try { TmdbDiscover.extras(asked.kind, asked.id) } catch (e: Exception) { null } ?: return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed || film.key != asked.key) return@runOnUiThread
                for ((job, names) in x.crew) {
                    aboutFacts.addView(ui.text(job.uppercase(Locale("tr", "TR")), 15, C.TEXT3, 700).also { it.letterSpacing = 0.14f }, ui.ll(ui.wrap, ui.wrap, top = 18))
                    aboutFacts.addView(ui.text(names, 21, C.TEXT, 500), ui.ll(ui.wrap, ui.wrap, top = 4))
                }
                if (x.parts.isNotEmpty()) {
                    seriesBox.addView(label("SERİNİN FİLMLERİ" + if (x.collection.isNotBlank()) "  ·  " + x.collection else ""), ui.ll(ui.wrap, ui.wrap, top = 40))
                    val row = ui.posterRow()
                    for (p in x.parts) {
                        val card = similarCard(p)
                        // This film among them: shown where it stands, a little quieter.
                        if (p.id == film.id) card.alpha = 0.5f
                        row.addView(card)
                    }
                    seriesBox.addView(rowOf(row), rowParams())
                    seriesBox.visibility = View.VISIBLE
                    markSimilar()
                }
            }
        }.start()
    }

    /** "Hakkında": the whole story and the facts, in two columns, as on Apple TV's film page. */
    private fun aboutBlock(): View {
        val box = ui.vbox()
        box.addView(label("HAKKINDA"))
        val body = ui.hbox()
        body.gravity = Gravity.TOP
        // The two begin on one line: each word's own space above it is another size.
        body.isBaselineAligned = false
        val story = ui.text(film.overview.ifBlank { if (storyWaits) "" else NO_STORY }, 22, Color.argb(225, 255, 255, 255), 400)
        aboutStory = story
        story.setLineSpacing(0f, 1.3f)
        body.addView(story, ui.ll(0, ui.wrap, weight = 1.4f, right = 70))
        val facts = ui.vbox()
        aboutFacts = facts
        ownFacts = ui.vbox()
        facts.addView(ownFacts, ui.ll(ui.match, ui.wrap))
        writeFacts()
        addFamilyNote()
        body.addView(facts, ui.ll(0, ui.wrap, weight = 1f))
        box.addView(body, ui.ll(ui.match, ui.wrap, top = 18))
        return box
    }

    private var aboutStory: TextView? = null
    private var familyShown = false

    /** "AİLE İÇİN · Korkutucu sahneler var": Gemini's note, when the title may not suit a family evening. */
    private fun addFamilyNote() {
        if (familyShown) return
        val note = Smart.get(film)?.note.orEmpty()
        if (note.isBlank()) return
        familyShown = true
        aboutFacts.addView(ui.text("AİLE İÇİN", 15, C.TEXT3, 700).also { it.letterSpacing = 0.14f },
            ui.ll(ui.wrap, ui.wrap, top = if (aboutFacts.childCount == 0) 0 else 18))
        aboutFacts.addView(ui.text(note, 21, C.TEXT, 500), ui.ll(ui.wrap, ui.wrap, top = 4))
    }

    private fun label(s: String): TextView {
        return ui.label(s)
    }

    private fun rowOf(r: LinearLayout): GlideRow {
        r.clipChildren = false
        r.clipToPadding = false
        val s = GlideRow(this)
        s.isHorizontalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        s.clipChildren = false
        s.clipToPadding = false
        s.setPadding(ui.u(30), ui.u(26), ui.u(30), ui.u(10))
        Fx.softEdges(s, ui)
        s.addView(r)
        return s
    }

    private fun rowParams(): LinearLayout.LayoutParams {
        val p = ui.ll(ui.match, ui.wrap)
        p.leftMargin = -ui.u(30)
        p.rightMargin = -ui.u(30)
        return p
    }

    /** Pulls the cast and similar rows into view; the hero fades while they are focused. */
    private fun onRowFocus(v: View) {
        hero.animate().alpha(0.25f).setDuration(D.MED).start()
        v.post {
            val r = android.graphics.Rect()
            v.getDrawingRect(r)
            scroll.offsetDescendantRectToMyCoords(v, r)
            scroll.glideTo(scroll.stand(r, r.bottom - scroll.height + ui.u(140)))
        }
    }

    private val familiar = ArrayList<Pair<String, TextView>>()

    private var suitsLine: TextView? = null

    /** "Sana uyar mı?" ([Suits]): said only when sure, and not of what was watched already. */
    private fun showSuits() {
        val line = suitsLine ?: return
        val app = applicationContext
        val p = film
        Perf.later("suits-${p.key}-${System.identityHashCode(p)}") {
            val said = try {
                val pr = Prefs(app)
                val entries = WatchHistory(app).entries()
                val seen = p.key in pr.watched || p.key in pr.liked || p.key in pr.disliked || entries.any { it.pick.key == p.key }
                if (seen) null else {
                    val taste = Taste.cached(app)
                    val since = Taste.since(app)
                    val liked = pr.liked.keys
                    val disliked = pr.disliked.keys
                    val loved = entries.filter { it.pick.key in liked }.map { it.pick }
                    val finished = entries.filter { it.finishedAt > 0 && it.playedAt >= since && it.pick.key !in taste.faint }.take(40).map { it.pick }
                    Suits.line(p, taste, ForYou.favorites(loved + finished, entries.filter { it.pick.key in disliked }.map { it.pick }), loved)
                }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed || film !== p) return@runOnUiThread
                if (said == null) { line.visibility = View.GONE; return@runOnUiThread }
                val text = android.text.SpannableString("✦  ${said.head}:  ${said.why}")
                text.setSpan(android.text.style.ForegroundColorSpan(C.TEXT), 0, said.head.length + 4, 0)
                line.text = text
                if (line.visibility != View.VISIBLE) {
                    line.alpha = 0f
                    line.visibility = View.VISIBLE
                    line.animate().alpha(1f).setDuration(260).start()
                }
            }
        }
    }

    /** "Nereden tanıyorum?": under each photo, the watched title they were last seen in. */
    private fun showFamiliar() {
        if (familiar.isEmpty()) return
        val app = applicationContext
        val p = film
        Perf.later("familiar-${p.key}") {
            val known = try { Familiar.of(app, p) } catch (_: Exception) { emptyMap() }
            if (known.isNotEmpty()) runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                for ((name, line) in familiar) {
                    val title = known[name] ?: continue
                    line.text = "İzledin: $title"
                    line.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun castCard(c: CastMember): View {
        val col = ui.vbox()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        val photo = FrameLayout(this)
        photo.isFocusable = true
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(Color.parseColor("#2A2B30"))
        photo.background = bg
        photo.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        photo.addView(img, ui.fl(ui.match, ui.match))
        if (c.photo.isNotEmpty()) {
            Img.load(this, "w185", c.photo, ui.u(150), img)
        } else {
            val initials = c.name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }
            val t = ui.text(initials, 40, C.TEXT2, 600)
            t.gravity = Gravity.CENTER
            photo.addView(t, ui.fl(ui.match, ui.match))
        }
        lateinit var nameView: TextView
        photo.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.1f, 24)
            // Chosen: a thin ring in the film's colour (white before it is in) and the name lit.
            HomeLook.ring(ui, v, filmAccent.takeIf { it != 0 } ?: Color.WHITE, f)
            nameView.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) onRowFocus(v)
        }
        // Their page: photo, a few lines, everything they made.
        photo.isClickable = true
        photo.setOnClickListener { PersonActivity.open(this, c.name, directing = c.role == "Yönetmen" || c.role == "Yaratıcı", from = film) }
        col.addView(photo, ui.ll(ui.u(140), ui.u(140)))
        val name = ui.text(c.name, 18, C.TEXT2, 600)
        nameView = name
        name.gravity = Gravity.CENTER
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        col.addView(name, ui.ll(ui.u(170), ui.wrap, top = 16))
        // The role line is always there (empty when unknown), so every card in the row stands level.
        val role = ui.text(c.role, 16, C.TEXT3, 400)
        role.gravity = Gravity.CENTER
        role.maxLines = 1
        role.ellipsize = TextUtils.TruncateAt.END
        if (c.role.isEmpty()) role.visibility = View.INVISIBLE
        col.addView(role, ui.ll(ui.u(170), ui.wrap, top = 4))
        // "İzledin: Dexter", where the viewer knows them from; filled once looked up (showFamiliar).
        val from = ui.text("", 16, C.TEXT, 600)
        from.gravity = Gravity.CENTER
        from.maxLines = 2
        from.ellipsize = TextUtils.TruncateAt.END
        from.visibility = View.GONE
        col.addView(from, ui.ll(ui.u(170), ui.wrap, top = 6))
        familiar.add(Familiar.name(c.name) to from)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 24)
        return col
    }

    private lateinit var seasonRow: LinearLayout
    private lateinit var episodeRow: LinearLayout
    private lateinit var episodeNote: TextView
    private lateinit var episodeSummary: TextView
    private lateinit var seriesNote: TextView
    /** The series as a whole from TMDB (status, channel, season sizes), once the episodes come. */
    private var seriesFacts: SeriesRhythm.Facts? = null
    private var episodeList: List<MediaEpisode> = emptyList()
    private var shownSeason = -1
    private val turkishSeasons = HashSet<Int>()
    private val playback by lazy { MediaPlaybackStore(this) }

    /** The episodes from Nuvio's details source (and TMDB), off the main thread. */
    private fun loadEpisodes() {
        Thread {
            val repository = MediaAddonRepository(this)
            val imdb = film.imdbId.ifBlank {
                try { repository.imdbId("tv", film.id) } catch (_: Exception) { "" }
            }
            val found = try { episodeSource?.invoke(film) ?: repository.fetchEpisodes(film.id, imdb) } catch (_: Exception) { emptyList() }
            val facts = try { factsSource?.invoke(film) ?: repository.tmdbShowFacts(film.id) } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                episodeList = found
                factsCame(facts)
                showStoryNotes()
                if (found.isNotEmpty()) {
                    WatchMarks.keepSeasons(playback, film.key, found)
                    updatePlayBtn()
                }
                if (found.isEmpty()) {
                    episodeNote.text = "Bölüm listesi bulunamadı. İzle ile kaynak sayfasından seçebilirsin."
                    return@runOnUiThread
                }
                // The season of the episode last watched, else the first real season.
                val lastSeason = Regex(":(\\d+):\\d+$").find(playback.last(film.key))?.groupValues?.get(1)?.toIntOrNull()
                val seasons = seasonsOf(found)
                shownSeason = lastSeason?.takeIf { it in seasons } ?: seasons.first()
                showEpisodeSummary()
                renderSeasons()
                renderEpisodes()
            }
        }.start()
    }

    /**
     * Under "BÖLÜMLER": what is left to watch and about how long it takes, and the next new
     * episode's day ("Kalan 14 bölüm · yaklaşık 11 saat · Yeni bölüm Perşembe").
     */
    private fun showEpisodeSummary() {
        val real = episodeList.filter { it.season > 0 }
        val today = today()
        val aired = real.filter { !isUnaired(it, today) }
        if (aired.isEmpty()) return
        val left = aired.filter { !playback.isFinished(it.id) }
        val known = aired.filter { it.runtime > 0 }
        val usual = if (known.isNotEmpty()) known.sumOf { it.runtime } / known.size else minutes().takeIf { it in 10..120 } ?: 45
        val parts = ArrayList<String>()
        if (left.isEmpty()) {
            parts.add("Hepsini izledin")
        } else {
            val minutes = left.sumOf { if (it.runtime > 0) it.runtime else usual }
            parts.add(if (left.size == aired.size) "${aired.size} bölüm" else "Kalan ${left.size} bölüm")
            parts.add(if (minutes < 60) "$minutes dk" else "yaklaşık ${(minutes + 30) / 60} saat")
            // How this owner watches it: "Bu tempoyla Cuma biter (akşamda 2 bölüm)".
            if (left.size < aired.size) Taste.finishLine(this, film.key, left.size)?.let { parts.add(it) }
        }
        real.filter { isUnaired(it, today) }.minByOrNull { it.released.take(10) }?.let { parts.add("Yeni bölüm " + dayName(it.released.take(10))) }
        episodeSummary.text = parts.joinToString("  ·  ")
        episodeSummary.visibility = View.VISIBLE
        showSeriesNote()
    }

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(java.util.Date())

    /**
     * Under the summary: how the series comes out ("ATV  ·  Her Salı yayında  ·  bu sezon 8 bölüm
     * · final 3 Şubat"), a break, or what comes after the season ([SeriesRhythm]).
     */
    private fun showSeriesNote() {
        if (!::seriesNote.isInitialized) return
        val real = episodeList.filter { it.season > 0 && it.episode > 0 }
        val season = real.maxOfOrNull { it.season } ?: return
        val inSeason = real.filter { it.season == season }
        val today = today()
        val text = SeriesRhythm.line(
            today, season,
            inSeason.filter { !isUnaired(it, today) }.associate { it.episode to it.released.take(10) },
            inSeason.filter { isUnaired(it, today) }.associate { it.episode to it.released.take(10) },
            seriesFacts, film.where.isNotEmpty()
        )
        seriesNote.text = text
        seriesNote.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    /** The episode out last (within a week) and not watched yet: its card says "YENİ". */
    private fun freshEpisodeId(today: String): String? {
        return episodeList.filter { it.season > 0 && !isUnaired(it, today) && it.released.length >= 10 }
            .maxByOrNull { it.released.take(10) }
            ?.takeIf { (SeriesRhythm.days(it.released.take(10), today) ?: 99) in 0..7 && !playback.isFinished(it.id) }?.id
    }

    /** The next episode to come out: its card is framed and says "SIRADAKİ". */
    private fun comingEpisodeId(today: String = today()): String? =
        episodeList.filter { it.season > 0 && isUnaired(it, today) }.minByOrNull { it.released.take(10) }?.id

    /** "bugün", "yarın", "Perşembe" within the week, else "27 Kasım". */
    private fun dayName(day: String): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        val at = try { fmt.parse(day) } catch (_: Exception) { null } ?: return day
        val today = fmt.parse(fmt.format(java.util.Date()))?.time ?: return day
        val days = ((at.time - today + 3_600_000L) / 86_400_000L).toInt()
        val tr = Locale.forLanguageTag("tr-TR")
        return when {
            days <= 0 -> "bugün"
            days == 1 -> "yarın"
            days < 7 -> java.text.SimpleDateFormat("EEEE", tr).format(at)
            else -> java.text.SimpleDateFormat("d MMMM", tr).format(at)
        }
    }

    /** Real seasons first, specials last. */
    private fun seasonsOf(list: List<MediaEpisode>) =
        list.map { it.season }.distinct().sortedWith(compareBy({ it <= 0 }, { it }))

    /** A row is being drawn again: the remote leaves it for a moment and comes straight back. */
    private var redrawing = false

    private inline fun redraw(work: () -> Unit) {
        val outer = redrawing
        redrawing = true
        try { work() } finally { redrawing = outer }
    }

    /** The seasons under their own posters; null: the names in a capsule. */
    private var seasonPosters: SeasonPosters? = null

    private fun renderSeasons() {
        val seasons = seasonsOf(episodeList)
        // The posters are there already: only which one is lit changes.
        seasonPosters?.let { it.show(shownSeason); return }
        redraw { seasonRow.removeAllViews() }
        seasonRow.background = null
        seasonRow.setPadding(0, 0, 0, 0)
        if (seasons.size < 2) return
        val posters = seriesFacts?.seasonPosters.orEmpty()
        if (SeasonPosters.worth(seasons, posters)) {
            seasonPosters = SeasonPosters(this, ui, seasonRow, ::barColor).also {
                it.fill(seasons, posters, film.poster, shownSeason, ::onRowFocus) { number -> chooseSeason(seasons, number) }
            }
            // The season being watched may lie far to the right (a long series).
            seasonRow.post { seasonRow.findViewWithTag<View>("season:$shownSeason")?.let { v ->
                val at = (v.parent as View).left
                (seasonRow.parent as? GlideRow)?.let { row -> if (at + v.width > row.width) row.scrollTo(at - row.width / 2, 0) }
            } }
            return
        }
        seasons.forEach { number ->
            val chosen = number == shownSeason
            val pill = HomeLook.segment(ui, SeasonPosters.name(number), chosen, 19)
            val style = pill.onFocusChangeListener
            pill.setOnFocusChangeListener { v, f ->
                style?.onFocusChange(v, f)
                if (f) onRowFocus(v)
            }
            pill.setOnClickListener { chooseSeason(seasons, number) }
            pill.tag = "season:$number"
            seasonRow.addView(pill, ui.ll(ui.wrap, ui.u(50), right = 4))
        }
        HomeLook.capsule(ui, seasonRow)
    }

    private fun chooseSeason(seasons: List<Int>, number: Int) {
        if (shownSeason == number) return
        val way = if (seasons.indexOf(number) > seasons.indexOf(shownSeason)) 1 else -1
        shownSeason = number
        renderSeasons()
        // Its episodes flow in from the side the season lies on, the first of them first (25 Aralık).
        TabFlow.turn(episodeRow, way) {
            renderEpisodes()
            (episodeRow.parent as? GlideRow)?.scrollTo(0, 0)
        }
        showSeason(number)
        seasonRow.findViewWithTag<View>("season:$number")?.takeIf { !it.isFocused }?.requestFocus()
    }

    private fun renderEpisodes(focusTag: String? = null) {
        if (!::episodeRow.isInitialized || episodeList.isEmpty()) return
        val focusedTag = (window.decorView.findFocus()?.tag as? String)?.takeIf { it.startsWith("episode:") }
        // Asked once for the whole row: for every card anew, a long series kept the TV busy for a moment.
        val today = today()
        val coming = comingEpisodeId(today)
        val fresh = freshEpisodeId(today)
        val shown = episodeList.filter { it.season == shownSeason }
        val look = listOf(today, coming, fresh, shown.map { Triple(it, playback.progress(it.id), playback.isFinished(it.id)) })
        // Nothing has changed on them (back from the trailer, a person's page): the cards stay as they are.
        if (look != episodesLook || episodeRow.childCount != shown.size) {
            redraw { episodeRow.removeAllViews() }
            progressFills.clear()
            shown.forEach { episodeRow.addView(episodeCard(it, today, coming, fresh)) }
            episodesLook = look
        }
        (focusTag ?: focusedTag)?.let { tag ->
            (episodeRow.findViewWithTag<View>(tag) ?: focusedTag?.let { episodeRow.findViewWithTag<View>(it) })?.takeIf { !it.isFocused }?.requestFocus()
        }
        enrichSeason(shownSeason)
    }

    /** What the episode cards were drawn from. */
    private var episodesLook: List<Any?>? = null

    /** The shown season's names, summaries and stills in Turkish, once ([EpisodeWords]). */
    private fun enrichSeason(number: Int) {
        if (!turkishSeasons.add(number)) return
        Thread {
            Perf.belowScreen()
            val asked = episodeList
            val from = asked.firstOrNull { it.season == number }?.episode ?: 1
            val known = EpisodeWords.season(film, number, asked, from, MediaAddonRepository(this)::tmdbSeason) { soon -> runOnUiThread { turkishCame(number, soon) } }
            runOnUiThread {
                // The network may only have been away: asked again when the season is next shown.
                if (known == null) turkishSeasons.remove(number) else turkishCame(number, known)
            }
        }.start()
    }

    private fun turkishCame(number: Int, known: List<MediaEpisode>) {
        if (isFinishing || isDestroyed) return
        // Another season may have come meanwhile: only this one's cards change.
        val by = known.filter { it.season == number }.associateBy { it.id }
        episodeList = episodeList.map { by[it.id] ?: it }
        if (shownSeason != number) return
        renderEpisodes()
        if (seasonChosen) showSeason(number)
    }

    /** The film came without what TMDB (or Gemini) can add to it: asked for as the page opens. */
    private fun incomplete() = film.id > 0 &&
        (film.trailer.isEmpty() || film.cast.isEmpty() || (film.originalTitle.isBlank() && !Fx.lite) || (Smart.enabled && Smart.get(film) == null))

    /** The film came without its story (a similar one of the day's list), and the answer is not here yet. */
    private var storyWaits = false

    /** The answer is here: the story fades into its place, or the page says there is none. */
    private fun storyAnswered() {
        if (!storyWaits) return
        storyWaits = false
        aboutStory?.text = film.overview.ifBlank { NO_STORY }
        val v = storyView ?: return
        v.minLines = 0
        if ((storyText ?: film.overview).isBlank()) {
            v.visibility = View.GONE
            return
        }
        tellStory()
        v.visibility = View.VISIBLE
        if (Fx.lite) return
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(220).start()
    }

    private var storyView: TextView? = null
    /** The story shown now: the chosen season's own, else the series' (null). */
    private var storyText: String? = null
    private var storyTold = ""

    /** The story on the page: open, all of it; closed, whole sentences in its three lines and that there is more. */
    private fun tellStory() {
        val v = storyView ?: return
        val text = storyText ?: film.overview
        storyTold = text
        if (v.maxLines == Integer.MAX_VALUE) { v.text = text; return }
        val more = android.text.SpannableString("Devamı")
        val face = ui.font(700)
        more.setSpan(object : android.text.style.MetricAffectingSpan() {
            override fun updateMeasureState(p: android.text.TextPaint) { p.typeface = face }
            override fun updateDrawState(p: android.text.TextPaint) { p.typeface = face }
        }, 0, more.length, 0)
        HomeLook.story(v, text, v.maxWidth - v.paddingLeft - v.paddingRight, more = more)
    }

    /** A season was chosen on the page: the page now shows that season. */
    private var seasonChosen = false

    /**
     * Sezona göre değişen dizi sayfası: a chosen season brings its own summary into the story and
     * its episodes' pictures into the scenes that take turns behind the page, at once.
     */
    private fun showSeason(number: Int) {
        seasonChosen = true
        val own = MediaAddonRepository(this).seasonStory(film.id, number)
        storyText = own.ifBlank { null }
        val text = storyText ?: film.overview
        storyView?.takeIf { storyTold != text }?.let { v ->
            storyTold = text
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(160).withEndAction {
                tellStory()
                v.animate().alpha(1f).setDuration(220).start()
            }.start()
        }
        if (Fx.lite) return
        val stills = episodeList.filter { it.season == number && it.thumbnail.isNotBlank() }.map { it.thumbnail }.distinct()
        if (stills.size < 2) return
        scenes = stills.shuffled().take(8)
        sceneAt = -1
        back.removeCallbacks(sceneTurn)
        back.post(sceneTurn)
    }

    private fun isUnaired(e: MediaEpisode, today: String = today()): Boolean {
        val day = e.released.take(10)
        return day.length == 10 && day > today
    }

    /** An episode: its still (with how much was watched), number and name, air date or length. */
    private fun episodeCard(e: MediaEpisode, today: String, next: String?, fresh: String?): View {
        val unaired = isUnaired(e, today)
        val col = ui.vbox()
        col.clipChildren = false
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        card.tag = "episode:${e.id}"
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        EpisodeStill.fill(this, ui, card, img, ui.u(360), e.episode, e.thumbnail, film.backdrop, film.poster, filmAccent, ui.u(D.CARD).toFloat()) { SpareStills.of(e, it) }
        val progress = playback.progress(e.id)
        val finished = progress == null && playback.isFinished(e.id)
        if (progress != null) {
            val track = FrameLayout(this)
            track.setBackgroundColor(Color.argb(110, 0, 0, 0))
            val fill = View(this)
            fill.setBackgroundColor(barColor())
            progressFills.add(fill)
            track.addView(fill, ui.fl(0, ui.match))
            card.addView(track, ui.fl(ui.match, ui.u(6), Gravity.BOTTOM))
            track.post { fill.layoutParams = fill.layoutParams.apply { width = (track.width * progress.coerceAtLeast(0.03f)).toInt() } }
        }
        if (finished) {
            img.alpha = 0.55f
            val mark = ui.text("✓ İzlendi", 16, C.TEXT, 700)
            mark.setPadding(ui.u(12), ui.u(5), ui.u(12), ui.u(5))
            mark.background = ui.round(Color.argb(200, 0, 0, 0), 14)
            card.addView(mark, ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END).apply { setMargins(0, ui.u(10), ui.u(10), 0) })
        }
        val fx = Fx.decorate(ui, card, D.CARD)
        // No name yet ("TBA"), or none in Turkish: just its number.
        val name = EpisodeWords.name(e, EpisodeWords.isLocal(film))
        val title = ui.text(if (name.isEmpty()) "${e.episode}. Bölüm" else (if (e.episode > 0) "${e.episode}. " else "") + name, 18, C.TEXT, 600)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.alpha = 0.75f
        val when_ = when {
            unaired -> SeriesRhythm.countdown(today, e.released.take(10))
            e.runtime > 0 -> "${e.runtime} dk"
            else -> ""
        }
        val sub = ui.text(when_, 16, C.TEXT3, 500)
        val coming = unaired && e.id == next
        if (unaired) col.alpha = if (coming) 0.9f else 0.6f
        // Haftalık dizi: the next one out framed in the film's colour, the newest one out marked.
        val stamp = when {
            coming -> "SIRADAKİ"
            !finished && progress == null && e.id == fresh -> "YENİ"
            else -> ""
        }
        if (coming) card.foreground = ui.round(Color.TRANSPARENT, D.CARD, 3, if (filmAccent != 0) filmAccent else Color.WHITE)
        if (stamp.isNotEmpty()) {
            val badge = ui.text(stamp, 14, if (stamp == "YENİ") Color.WHITE else C.TEXT, 800)
            badge.letterSpacing = 0.08f
            badge.setPadding(ui.u(12), ui.u(5), ui.u(12), ui.u(5))
            badge.background = ui.round(if (stamp == "YENİ" && filmAccent != 0) Fx.blend(filmAccent, Color.BLACK, 0.3f) else Color.argb(200, 0, 0, 0), 14)
            card.addView(badge, ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START).apply { setMargins(ui.u(10), ui.u(10), 0, 0) })
        }
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            fx(f)
            title.animate().alpha(if (f) 1f else 0.75f).setDuration(D.FAST).start()
            if (f) onRowFocus(v)
        }
        card.setOnClickListener { MediaSourcePickerActivity.open(this, film, resumeEpisode = e.id) }
        // Held: the episode's state by hand (izlendi / izlenmedi / buraya kadar izlendi).
        card.setOnLongClickListener { episodeMenu(e); true }
        col.addView(card, ui.ll(ui.u(360), ui.u(203)))
        col.addView(title, ui.ll(ui.u(360), ui.wrap, top = 14))
        if (when_.isNotBlank()) col.addView(sub, ui.ll(ui.u(360), ui.wrap, top = 4))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 30)
        return col
    }

    /** "Bölüm durumu": mark one episode, or the season up to it, watched; or take the mark back. */
    private fun episodeMenu(e: MediaEpisode) {
        val done = playback.isFinished(e.id)
        val today = today()
        val before = episodeList.filter { it.season == e.season && it.episode in 1 until e.episode && !isUnaired(it, today) }
        val rows = ArrayList<Pair<String, () -> Unit>>()
        // The marks as they are, for "Geri al".
        val marks = playback.snapshot(film.key, e.id, *before.map { it.id }.toTypedArray())
        val known = playback.last(film.key).isNotBlank()
        if (done) rows.add("İzlenmedi yap" to { playback.unfinish(e.id); notWatchedByHand(e) })
        else rows.add("İzlendi olarak işaretle" to { playback.finish(e.id); watchedByHand(e) })
        if (before.isNotEmpty()) rows.add("${e.season}. sezonda buraya kadar izlendi" to {
            for (x in before + e) playback.finish(x.id)
            watchedByHand(e)
        })
        Dialogs.list(this, if (e.episode > 0) "${e.season}. sezon ${e.episode}. bölüm" else EpisodeWords.name(e, EpisodeWords.isLocal(film)).ifEmpty { "Özel bölüm" }, rows.map { it.first to "" }) { i ->
            fun redraw() {
                renderEpisodes()
                if (episodeList.isNotEmpty()) showEpisodeSummary()
                updatePlayBtn()
            }
            rows[i].second()
            redraw()
            // "İzlenmedi yap" is itself a taking back.
            if (!(done && i == 0)) Glass.undo(this, if (i == 0) "${e.season}. sezon ${e.episode}. bölüm izlendi sayıldı" else "${before.size + 1} bölüm izlendi sayıldı") {
                marks()
                if (!done) uncount(listOf(e.id))
                if (!known) { val app = applicationContext; val key = film.key; Thread { try { WatchHistory(app).remove(key) } catch (_: Throwable) { } }.start() }
                redraw()
            }
        }
    }

    /**
     * [e] was marked watched: "Devam et" goes on after it when it is further than where the series was left, and
     * İzlediklerim knows it (before, 23 Aralık, the mark stayed on the episode alone).
     */
    private fun watchedByHand(e: MediaEpisode) {
        val at = Ep.of(e.id) ?: return
        if (Ep.of(playback.last(film.key))?.let { it > at } != true) playback.saveLast(film.key, e.id)
        val app = applicationContext
        val p = film
        Thread { try { WatchHistory(app).finished(p, e.id) } catch (_: Throwable) { } }.start()
    }

    /** [e]'s "İzlendi" was taken back: the series is where it was before it, or not started at all. */
    private fun notWatchedByHand(e: MediaEpisode) {
        var nothing = false
        if (playback.last(film.key) == e.id && playback.resumePositionMs(e.id) <= 0L) {
            val at = Ep.of(e.id)
            val before = episodeList.filter { x -> Ep.of(x.id)?.let { at != null && it < at } == true && (playback.isFinished(x.id) || playback.progress(x.id) != null) }
                .maxByOrNull { Ep.of(it.id)!! }
            nothing = before == null
            if (before != null) playback.saveLast(film.key, before.id) else playback.forgetLast(film.key)
        }
        val app = applicationContext
        val p = film
        Thread {
            try {
                WatchHistory(app).unfinished(p, e.id)
                if (nothing) WatchHistory(app).remove(p.key)
            } catch (_: Throwable) {
            }
        }.start()
    }

    /** The cards of "Benzer filmler" and of the film series, with their films. */
    private val similarCards = ArrayList<Pair<Pick, FrameLayout>>()

    /**
     * "İzledin", or where it was left, on the cards of [similarCards] (23 Aralık: of a film series, which ones were
     * watched was not said). Looked up off the main thread, after the page is there and each time it is back.
     */
    private fun markSimilar() {
        val cards = similarCards.toList()
        if (cards.isEmpty()) return
        Perf.later("similar-marks") {
            val watched = prefs.watched
            val known = cards.filter { (p, _) -> p.key in watched || WatchMarks.of(playback, p) != null }.toSet()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // One dressed before and not known any more: its mark goes.
                for (c in cards) if (c in known || c.second.getTag(R.id.lexia_mark) != null)
                    WatchMarks.dress(ui, c.second, c.first, playback, watched, found = false)
            }
        }
    }

    private fun similarCard(p: Pick): View {
        val col = ui.vbox()
        col.clipChildren = false
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        Img.load(this, "w780", p.backdrop, ui.u(360), img)
        val fx = Fx.decorate(ui, card, D.CARD)
        similarCards.add(p to card)
        // As the episode cards: the name, then a quiet line (year · IMDb).
        val title = ui.text(p.title, 18, C.TEXT, 600)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.alpha = 0.75f
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            fx(f)
            title.animate().alpha(if (f) 1f else 0.75f).setDuration(D.FAST).start()
            if (f) onRowFocus(v)
        }
        card.setOnClickListener {
            Passage.open(this, p, card, img.drawable)
        }
        col.addView(card, ui.ll(ui.u(360), ui.u(203)))
        col.addView(title, ui.ll(ui.u(360), ui.wrap, top = 14))
        val sub = listOfNotNull(
            p.year.takeIf { it.isNotEmpty() },
            if (p.imdb > 0) "IMDb " + String.format(Locale("tr", "TR"), "%.1f", p.imdb) else null
        ).joinToString("  ·  ")
        if (sub.isNotEmpty()) col.addView(ui.text(sub, 16, C.TEXT3, 500), ui.ll(ui.u(360), ui.wrap, top = 4))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 30)
        return col
    }

    private fun releaseDay(): java.util.Date? = try {
        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(film.release)
    } catch (e: Exception) {
        null
    }

    private fun isUpcoming(): Boolean {
        val d = releaseDay() ?: return false
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        return java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d) > today
    }

    private fun releaseText(): String =
        releaseDay()?.let { java.text.SimpleDateFormat("d MMMM", Locale("tr", "TR")).format(it) } ?: ""

    private fun reminded() = prefs.isReminded(film)

    /** "5 Şubat günü ana ekranda hatırlatacağım; yeni fragmanı çıkınca da haber veririm." */
    private fun remindText(): String {
        val day = releaseText().let { if (it.isEmpty()) "Çıktığı gün" else "$it günü" }
        val trailer = if ("trailer" in prefs.noticeOff) "" else "; yeni fragmanı çıkınca da haber veririm"
        return "$day ana ekranda hatırlatacağım$trailer"
    }

    private fun toggleReminder() {
        if (reminded()) {
            prefs.dropReminder(film)
            Glass.toast(this, "Hatırlatma kapandı")
        } else {
            prefs.reminders = prefs.reminders + film
            Glass.toast(this, remindText(), long = true)
        }
        updateRemindBtn()
    }

    private fun nightPlan(): MovieNight.Plan? = MovieNight.get(prefs)?.takeIf { it.film.key == film.key }

    private fun updateNightBtn() {
        val plan = nightPlan()
        HomeLook.relabel(nightBtn, if (plan != null) MovieNight.day(plan.at) else "Bu akşam", R.drawable.ic_moon)
    }

    /** Plans the film for tonight; if it is already planned, change the time or cancel. */
    private fun planNight() {
        val plan = nightPlan()
        if (plan == null) {
            MovieNight.choose(this, film) { updateNightBtn() }
            return
        }
        Dialogs.list(this, "Akşam planı", listOf("Saati değiştir" to MovieNight.day(plan.at), "İptal et" to ""),
            subtitle = film.title, icon = R.drawable.ic_moon) { i ->
            if (i == 0) MovieNight.choose(this, film) { updateNightBtn() }
            else {
                MovieNight.clear(prefs)
                updateNightBtn()
            }
        }
    }

    private fun updateRemindBtn() {
        for (b in listOfNotNull(remindBtn, introRemind)) {
            if (reminded()) HomeLook.relabel(b, "Hatırlatılacak", R.drawable.ic_check)
            else HomeLook.relabel(b, "Hatırlat", R.drawable.ic_bell)
        }
    }

    private var heroButtons: LinearLayout? = null

    /** The film [step] places along the row it was opened from; the page swaps to it softly. */
    private fun moveInRow(step: Int): Boolean {
        val list = siblings
        val at = list.indexOfFirst { it.key == film.key }
        if (at < 0 || list.size < 2) return false
        val next = list.getOrNull(at + step) ?: return false
        stopPageTrailer()
        Sound.event(Sound.OPEN)
        open(this, next, row = list, over = intent.getBooleanExtra(OVER, false))
        Passage.movedTo(next)
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        super.finish()
        return true
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // ▶ on the remote: "İzle"; on an episode's card that episode.
        if (::playBtn.isInitialized && PlayKey.mine(this, event, pageTrailer?.heard == true)) {
            if (PlayKey.pressed(event)) {
                val at = window.decorView.findFocus()
                if ((at?.tag as? String)?.startsWith("episode:") == true) at.performClick() else playBtn.performClick()
            }
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            if (entering.isNotEmpty()) endEntrance()
            if (introOn && event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                showDetails()
                return true
            }
            // ◀ on the first button, ▶ on the last (or the channel keys): the row's other films.
            val k = event.keyCode
            if (k == android.view.KeyEvent.KEYCODE_CHANNEL_UP || k == android.view.KeyEvent.KEYCODE_CHANNEL_DOWN) {
                if (moveInRow(if (k == android.view.KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1)) return true
            }
            if ((k == android.view.KeyEvent.KEYCODE_DPAD_LEFT || k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) && event.repeatCount == 0) {
                val row = heroButtons
                // The window's own view in focus (what currentFocus gives on the TV; tests see it too).
                val focus = window.decorView.findFocus()
                val onRow = focus != null && ((row != null && focus.parent === row) || (introOn && focus.parent === introRow))
                if (onRow && focus != null && (!::scroll.isInitialized || scroll.goal == 0)) {
                    val dir = if (k == android.view.KeyEvent.KEYCODE_DPAD_LEFT) View.FOCUS_LEFT else View.FOCUS_RIGHT
                    val target = focus.focusSearch(dir)
                    // Only past the row's end: on the opening card the buttons are introRow's, not
                    // heroButtons' (▶ on İzle went to the next film instead of Fragman).
                    if ((target == null || target.parent !== focus.parent) && moveInRow(if (dir == View.FOCUS_LEFT) -1 else 1)) return true
                }
            }
            Fx.lastDir = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                android.view.KeyEvent.KEYCODE_DPAD_UP -> -2
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 2
                else -> Fx.lastDir
            }
        }
        Fx.edgeNudge(this, event, ui)
        return super.dispatchKeyEvent(event)
    }

    private fun watched() = film.key in prefs.watched
    private fun liked() = prefs.liked.containsKey(film.key)
    private fun notForMe() = prefs.disliked.containsKey(film.key)

    private fun updateMarks() {
        HomeLook.relabel(watchedBtn, if (watched()) "İzlendi" else "İzledim", if (watched()) R.drawable.ic_check else R.drawable.ic_eye)
        HomeLook.relabel(likeBtn, if (liked()) "Beğendin" else "Beğendim", if (liked()) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        HomeLook.relabel(notBtn, if (notForMe()) "Önerilmiyor" else "Bana önerme", R.drawable.ic_not)
        updateLeft()
    }

    /** Never suggested again; its genres move back. Liking it undoes this, and the other way round. */
    private fun toggleNot() {
        if (notForMe()) {
            if (film.isSeries) prefs.disliked = prefs.disliked - film.key else Leave.back(prefs, playback, film)
            Glass.toast(this, "Yine önerilebilir")
        } else if (waitsHalfWay()) {
            // Not wanted, so not waiting in "Yarım kalanlar" either (27 Aralık).
            val back = Leave.go(prefs, playback, film)
            Glass.undo(this, Leave.line(film)) { back(); updateMarks() }
        } else {
            val like = prefs.liked[film.key]
            Leave.not(prefs, film)
            if (like != null) prefs.liked = prefs.liked - film.key
            Glass.undo(this, "Bir daha önerilmez, benzerleri daha az çıkar") {
                prefs.disliked = prefs.disliked - film.key
                if (like != null) prefs.liked = prefs.liked + (film.key to like)
                updateMarks()
            }
        }
        updateMarks()
    }

    /** Watched films leave the suggestions; they also leave Listem, which is for films to watch. */
    private fun setWatched(on: Boolean) {
        prefs.watched = if (on) prefs.watched + film.key else prefs.watched - film.key
        if (on && inList()) {
            prefs.watchlist = prefs.watchlist.filter { it.key != film.key }
            updateListBtn()
            Glass.toast(this, "Listem'den çıkarıldı")
        }
    }

    /** A film left half way: in "Yarım kalanlar" (a series is let go of with its own button, for its new episodes). */
    private fun waitsHalfWay(): Boolean {
        val last = playback.last(film.key)
        return !film.isSeries && last.isNotEmpty() && !playback.isFinished(last) && playback.resumePositionMs(last) > 0L
    }

    private fun updateLeft() {
        val left = playback.isLeft(film.key)
        HomeLook.relabel(leftBtn, if (left) "Bıraktın" else if (film.isSeries) SeriesMemory.LET_GO else Leave.LABEL, if (left) R.drawable.ic_replay else R.drawable.ic_close)
        // A film: only one that waits half way.
        val begun = playback.last(film.key).isNotEmpty() && (film.isSeries || left || waitsHalfWay())
        leftBtn.visibility = if (begun) View.VISIBLE else View.GONE
    }

    private fun toggleLeft() {
        if (!film.isSeries) {
            if (playback.isLeft(film.key)) {
                Leave.back(prefs, playback, film)
                Glass.toast(this, "“${film.title}” Yarım kalanlar'a geri geldi")
            } else {
                val back = Leave.go(prefs, playback, film)
                Glass.undo(this, Leave.line(film)) { back(); updateMarks() }
            }
            updateMarks()
            return
        }
        if (playback.isLeft(film.key)) {
            playback.takeUp(film.key)
            Glass.toast(this, "“${film.title}” geri geldi, yeni bölümlerini haber veririm")
        } else {
            playback.letGo(film.key)
            Glass.toast(this, SeriesMemory.letGoLine(film), long = true)
        }
        updateLeft()
    }

    override fun leftChanged(p: Pick) = updateMarks()

    private fun toggleWatched() {
        val on = !watched()
        val listed = inList()
        val list = prefs.keepList()
        val place = playback.snapshot(film.key, playback.last(film.key))
        setWatched(on)
        if (on) Glass.undo(this, if (listed) "İzledim olarak işaretlendi, Listem'den çıkarıldı" else "İzledim olarak işaretlendi") {
            prefs.watched = prefs.watched - film.key
            if (listed) list()
            val key = playback.last(film.key)
            val counted = !film.isSeries && key.isNotBlank() && playback.isFinished(key)
            place()
            if (counted && !playback.isFinished(key)) uncount(listOf(key))
            updateListBtn()
            updateMarks()
            updatePlayBtn()
        }
        // A film you liked is one you watched; un-watching drops the like too.
        if (!on && liked()) prefs.liked = prefs.liked - film.key
        updateMarks()
        // Played in LeXia: "Yarım kalanlar" and İzlediklerim follow the mark, and go back with it (23 Aralık).
        val last = playback.last(film.key)
        if (film.isSeries || if (on) playback.resumePositionMs(last) <= 0L else !playback.isFinished(last)) return
        if (on) playback.finish(last) else playback.unfinish(last)
        val app = applicationContext
        val p = film
        Thread {
            try {
                if (on) WatchHistory(app).finished(p, last) else WatchHistory(app).unfinished(p, last)
            } catch (_: Throwable) {
            }
        }.start()
        updatePlayBtn()
    }

    /** These finishes were a mistake: İzlediklerim forgets them too. */
    private fun uncount(keys: List<String>) {
        if (keys.isEmpty()) return
        val app = applicationContext
        val p = film
        Thread { try { val h = WatchHistory(app); for (k in keys) h.unfinished(p, k) } catch (_: Throwable) { } }.start()
    }

    private fun toggleLike() {
        if (liked()) {
            prefs.liked = prefs.liked - film.key
        } else {
            prefs.liked = prefs.liked + (film.key to film.genres)
            prefs.disliked = prefs.disliked - film.key
            if (!watched()) setWatched(true)
            Glass.toast(this, if (film.isSeries) "Buna benzeyen dizileri daha çok önereceğim" else "Buna benzeyen filmleri daha çok önereceğim")
        }
        updateMarks()
    }

    /** The switched-on add-ons with sources and the switched-on providers for a film or series, by name. */
    private fun searchedIn(ctx: android.content.Context, series: Boolean): List<String> {
        val type = if (series) "series" else "movie"
        val addons = MediaAddonRepository(ctx).installedAddons()
            .filter { it.enabled && "stream" in it.resources && (it.types.isEmpty() || type in it.types) }.map { it.name }
        val js = NuvioJsRepository(ctx)
        val providers = if (!js.pluginsEnabled()) emptyList() else js.installedRepositories().filter { it.enabled }
            .flatMap { it.scrapers }
            .filter { it.enabled && (it.supportedTypes.isEmpty() || type in it.supportedTypes || (series && "tv" in it.supportedTypes)) }
            .map { it.name }
        // Never the borrowed engine's name on screen.
        return (addons + providers).map { Names.shown(it) }.filter { it.isNotEmpty() }.distinct()
    }

    private fun inList() = prefs.watchlist.any { it.key == film.key }

    /** The coming episode's trailer, when this is a series the owner follows. */
    private fun episodeTrailer() = SeriesMemory(playback).trailer(film, inList())

    private fun toggleList() {
        val list = prefs.watchlist
        val adding = !inList()
        prefs.watchlist = if (!adding) list.filter { it.key != film.key } else listOf(film) + list
        if (adding) {
            Sound.event(Sound.ADD)
            if (prefs.myLists.isEmpty()) Glass.toast(this, "Listeme eklendi. Basılı tutarsan kendi listene de eklersin.")
        }
        updateListBtn()
    }

    private fun updateListBtn() {
        // A series: the list follows it for new-episode notices.
        val label = if (film.isSeries) {
            if (inList()) "Takipte" else "Takibe al"
        } else {
            if (inList()) "Listemde" else "Listeme ekle"
        }
        HomeLook.relabel(listBtn, label, if (inList()) R.drawable.ic_check else R.drawable.ic_plus)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // From the full page, back to the opening card; from there, out.
        if (::intro.isInitialized && !introOn) {
            Sound.event(Sound.BACK)
            backToIntro()
            return
        }
        // Back from the rows first returns to the top of the page.
        if (scroll.goal > 0) {
            scroll.glideTo(0)
            hero.animate().alpha(1f).setDuration(D.MED).start()
            playBtn.requestFocus()
            return
        }
        Sound.event(Sound.BACK)
        @Suppress("DEPRECATION")
        super.onBackPressed()
        // The page it came from stands under it with the same picture ([Passage]): this one only fades off it.
        if (intent.getBooleanExtra(OVER, false) && !Fx.lite) overridePendingTransition(0, R.anim.lx_fade)
        else overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    private lateinit var tonight: TextView

    private fun timeOfDay(at: Long): String =
        java.text.SimpleDateFormat(if (prefs.clock24) "HH:mm" else "h:mm a", Locale("tr", "TR")).format(java.util.Date(at))

    /**
     * "Şimdi başlarsan bitiş 23:12", "Kaldığın yerden 42 dk · bitiş 21:54", for a series "Bir bölüm
     * 47 dk · bitiş 21:54 · iki bölüm 22:41"; late in the evening also by when to start for it to
     * end before midnight. Nothing for a film not out yet or of unknown length.
     */
    private fun updateTonight() {
        if (!::tonight.isInitialized) return
        val minutes = minutes()
        if (minutes <= 0 || isUpcoming() || cinemaLocked()) {
            tonight.visibility = View.GONE
            return
        }
        val now = System.currentTimeMillis()
        val store = MediaPlaybackStore(this)
        val last = store.last(film.key)
        val left = if (!film.isSeries && last.isNotBlank() && store.resumePositionMs(last) > 0) {
            val dur = store.durationMs(last).takeIf { it > 0 } ?: minutes * 60_000L
            (dur - store.resumePositionMs(last)).coerceAtLeast(60_000L)
        } else minutes * 60_000L
        val parts = ArrayList<String>()
        if (film.isSeries) {
            parts.add("Bir bölüm $minutes dk")
            parts.add("bitiş ${timeOfDay(now + left)}")
            parts.add("iki bölüm ${timeOfDay(now + 2 * left)}")
        } else {
            parts.add(if (left < minutes * 60_000L) "Kaldığın yerden ${left / 60_000L} dk" else "Şimdi başlarsan")
            parts.add("bitiş ${timeOfDay(now + left)}")
        }
        // From six in the evening: if it would run past midnight, the latest start that ends by then.
        val c = java.util.Calendar.getInstance()
        val hour = c.get(java.util.Calendar.HOUR_OF_DAY)
        if (hour >= 18 && !film.isSeries) {
            c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0)
            val midnight = c.timeInMillis
            if (now + left > midnight) {
                parts.add("gece yarısını geçer")
            } else if (midnight - (now + left) < 45 * 60_000L) {
                parts.add("en geç ${timeOfDay(midnight - left)} gibi başlarsan gece yarısından önce biter")
            }
        }
        tonight.text = parts.joinToString("  ·  ")
        tonight.visibility = View.VISIBLE
    }

    /**
     * Quality badges from the sources found lately for this film (or the one it last played from):
     * the best copy this TV shows well, as small outlined badges. Nothing when none is known.
     */
    private fun showQuality(row: LinearLayout, voices: LinearLayout) {
        // A series shows what its last episode played with (10 Aralık).
        val key = if (film.isSeries) MediaPlaybackStore(this).last(film.key)
            else film.imdbId.ifBlank { if (film.id > 0) "tmdb:${film.id}" else "" }
        if (key.isEmpty()) return
        val tv = TvAbility.of(this)
        Thread {
            val memory = SourceMemory(applicationContext)
            val all = (memory.kept(key) + listOfNotNull(memory.lastPlayed(key))).filter { !it.tags.cinemaCopy }
            val langs = listOfNotNull(
                "Türkçe dublaj".takeIf { !film.turkishMade && all.any { it.tags.turkish == "Dublaj" } },
                "Türkçe altyazılı".takeIf { all.any { it.tags.turkish == "Altyazılı" } },
                "Orijinal".takeIf { all.any { (it.tags.turkish.isEmpty() && !it.tags.otherDub) || (film.turkishMade && it.tags.turkish == "Dublaj") } }
            )
            if (all.isNotEmpty() && langs.isNotEmpty()) runOnUiThread {
                if (isFinishing) return@runOnUiThread
                // As badges, the same look as "En iyi kalite" above it (17 Aralık).
                voices.removeAllViews()
                val head = ui.text("DİL SEÇENEKLERİ", 14, C.TEXT2, 800)
                head.letterSpacing = 0.14f
                voices.addView(head, ui.ll(ui.wrap, ui.wrap, right = 16))
                val marks = langs.map { l ->
                    when (l) {
                        "Türkçe dublaj" -> QualityBadges.Badge(R.drawable.ic_q_talk, "TR", "DUBLAJ", QualityBadges.Tint.PLAIN)
                        "Türkçe altyazılı" -> QualityBadges.Badge(R.drawable.ic_q_talk, "TR", "ALTYAZI", QualityBadges.Tint.PLAIN)
                        else -> QualityBadges.Badge(R.drawable.ic_q_wave, "ORİJİNAL", "SES", QualityBadges.Tint.PLAIN)
                    }
                }
                voices.addView(QualityBadges(this, ui, marks, ui.uf(1), 20f, gap = 20f), ui.ll(ui.wrap, ui.wrap))
                voices.visibility = View.VISIBLE
            }
            val known = all.filter { it.tags.troubleOn(tv).isEmpty() && it.tags.resolution > 0 }
            val best = known.maxWithOrNull(compareBy({ it.tags.resolution }, { it.tags.hdr.isNotEmpty() }, { it.tags.audio.isNotEmpty() }))
                ?: return@Thread
            val t = best.tags
            // The same icon badges as the source page (17 Aralık): picture, light, sound.
            val bits = listOfNotNull(QualityBadges.picture(t), QualityBadges.hdr(t), QualityBadges.sound(t))
            if (bits.isEmpty()) return@Thread
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                row.removeAllViews()
                // "En iyi kalite": the best source found that this TV can play as it is.
                val head = ui.text("EN İYİ KALİTE", 14, C.TEXT2, 800)
                head.letterSpacing = 0.14f
                row.addView(head, ui.ll(ui.wrap, ui.wrap, right = 16))
                row.addView(QualityBadges(this, ui, bits, ui.uf(1), 24f, gap = 22f), ui.ll(ui.wrap, ui.wrap))
                row.alpha = 0f
                row.visibility = View.VISIBLE
                row.animate().alpha(1f).setDuration(D.MED).start()
            }
        }.start()
    }

    /** Sources asked for once on this page (Oynat kept the remote two seconds). */
    /** The film or episode whose sources were readied on this page ("" = none yet). */
    private var sourcesReadiedFor = ""

    /**
     * Kaynak hazırlığı: as soon as the page opens, a film (not only in cinemas or still to come), or
     * the episode "Devam et"/"Sonraki" opens, gets its sources looked up in the background. Nuvio
     * keeps that search running, and the source page joins it, so "İzle" starts sooner. Once per
     * film or episode on this page.
     */
    private val readySources = Runnable {
        if (isFinishing || film.id <= 0) return@Runnable
        val p = film
        val app = applicationContext
        if (p.isSeries) {
            val episode = continueEpisode
            if (episode.isEmpty() || episode == sourcesReadiedFor) return@Runnable
            sourcesReadiedFor = episode
            Thread { Perf.belowScreen(); try { Housekeeping.findEpisodeSources(app, p, episode) } catch (_: Exception) {} }.start()
            // Its subtitles too, so the episode starts with them (SubtitleCache).
            SubtitleCache.warm(app, "series", episode)
        } else {
            if (sourcesReadiedFor.isNotEmpty() || isUpcoming() || cinemaState == "soon") return@Runnable
            sourcesReadiedFor = p.key
            Thread { Perf.belowScreen(); try { Housekeeping.findSources(app, p) } catch (_: Exception) {} }.start()
            SubtitleCache.warm(app, "movie", p.imdbId.ifBlank { "tmdb:${p.id}" })
        }
    }

    private var originalName: TextView? = null

    /** The lines of facts (year · length · genres), each with how many genres it names: what comes in later goes into them. */
    private val factLines = ArrayList<Pair<TextView, Int>>(3)

    /** "Orijinal adı: …" under the name, only when it differs from it; under a logo, often in the film's own language, the Turkish name too. */
    private fun showOriginalName() {
        val v = originalName ?: return
        val tr = java.util.Locale("tr", "TR")
        val o = film.originalTitle.trim()
        val differs = o.isNotEmpty() && o.lowercase(tr) != film.title.trim().lowercase(tr)
        val original = "Orijinal adı:  $o"
        v.text = if (!differs) "" else if (pageTitle?.visibility == View.GONE) "${film.title}   ·   $original" else original
        v.visibility = if (differs) View.VISIBLE else View.GONE
    }

    /** The opening's and the page's own "İptal edildi" and "Gerçek olaylardan" ([storyNote]). */
    private val storyNotes = ArrayList<LinearLayout>(2)

    /**
     * What to know before starting it: that a series was cancelled (its story may stop half way), and
     * whether it is told from real events or a book. Nothing known, nothing shown.
     */
    private fun storyNote(): LinearLayout {
        val box = ui.hbox()
        box.gravity = Gravity.CENTER_VERTICAL
        val stopped = ui.certBadge("İptal edildi")
        val origin = ui.text("", 20, C.TEXT2, 500)
        origin.maxLines = 1
        origin.setShadowLayer(ui.uf(12), 0f, ui.uf(2), Color.argb(140, 0, 0, 0))
        box.addView(stopped, ui.ll(ui.wrap, ui.wrap, right = 16))
        box.addView(origin, ui.ll(ui.wrap, ui.wrap))
        storyNotes.add(box)
        showStoryNotes()
        return box
    }

    private fun showStoryNotes() {
        val stopped = film.isSeries && (film.canceled || seriesFacts?.status == "Canceled")
        val text = film.origin
        for (box in storyNotes) {
            val badge = box.getChildAt(0)
            val origin = box.getChildAt(1) as TextView
            // What comes in later (the page is already up) fades in.
            fun show(v: View, on: Boolean) {
                if (on && v.visibility != View.VISIBLE && box.isLaidOut) {
                    v.alpha = 0f
                    v.animate().alpha(1f).setDuration(260).start()
                }
                v.visibility = if (on) View.VISIBLE else View.GONE
            }
            origin.text = text
            show(badge, stopped)
            show(origin, text.isNotEmpty())
            box.visibility = if (stopped || text.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    // ---------- Scenes ----------

    /** Two pictures over [back] that take turns (cross-fade) showing the film's other scenes. */
    private val sceneViews by lazy { listOf(ImageView(this), ImageView(this)) }
    private var scenes: List<String> = emptyList()
    private var sceneAt = -1
    private var sceneFront = -1

    /** How deep it is behind the opening card's words ([Shade.need]) on the picture shown now, and on the page's own. */
    private var need: FloatArray? = null
    private var ownNeed: FloatArray? = null
    /** The trailer plays over the picture. */
    private var playing = false

    private fun suit(of: FloatArray?, ms: Long) {
        need = of
        if (!playing) shade.suit(of, ms)
    }

    /** The film's other scene pictures, asked of TMDB once the page's own picture is in. Not in light mode. */
    private fun loadScenes() {
        if (Fx.lite || film.id <= 0 || scenes.isNotEmpty()) return
        val p = film
        Thread {
            Perf.belowScreen()
            val found = try { TmdbDiscover.scenes(p) } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed || found.isEmpty() || seasonChosen) return@runOnUiThread
                scenes = found
                back.removeCallbacks(sceneTurn)
                if (front) back.postDelayed(sceneTurn, SCENE_MS)
            }
        }.start()
    }

    /** The scene on the page drawing nearer: it rests while another page is in front. */
    private var sceneMove: android.animation.Animator? = null

    /**
     * Film sayfasında sahne resimleri yavaşça değişir: every [SCENE_MS] the next scene fades in over
     * the last (slowly drawing nearer), and after the last one the page's own picture comes back.
     * Not while the page's trailer plays, nor once the page is scrolled down to its rows.
     */
    private val sceneTurn: Runnable = Runnable {
        if (isFinishing || isDestroyed || scenes.isEmpty()) return@Runnable
        back.postDelayed(sceneTurn, SCENE_MS)
        if (pageTrailer?.active == true || (::scroll.isInitialized && scroll.scrollY > 0 && !seasonChosen)) return@Runnable
        sceneAt++
        if (sceneAt >= scenes.size) {
            // Round again: the page's own picture shows (the scenes fade away).
            sceneAt = -1
            sceneViews.forEach { it.animate().alpha(0f).setDuration(SCENE_FADE).start() }
            sceneFront = -1
            suit(ownNeed, SCENE_FADE)
            return@Runnable
        }
        val i = if (sceneFront == 0) 1 else 0
        val target = sceneViews[i]
        val other = sceneViews.getOrNull(sceneFront)
        val w = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(w), scenes[sceneAt], w, target) { ok ->
            if (!ok || isFinishing) return@load
            target.animate().cancel()
            // Over the other scene, under everything else on the page.
            behind.removeView(target)
            behind.addView(target, behind.indexOfChild(back) + 2)
            target.alpha = 0f
            target.animate().alpha(1f).setDuration(SCENE_FADE).start()
            suit(Img.bitmapOf(target)?.let(shade::need), SCENE_FADE)
            sceneMove = android.animation.ObjectAnimator.ofPropertyValuesHolder(
                target,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.05f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.05f)
            ).apply {
                duration = SCENE_MS + SCENE_FADE
                interpolator = android.view.animation.LinearInterpolator()
                start()
                // It came in after the page was left, or behind the trailer.
                if (!front || sceneCovered) pause()
            }
            // The one before fades out only once the new one has come in.
            other?.let { o -> o.postDelayed({ if (sceneFront == i) o.alpha = 0f }, SCENE_FADE) }
            sceneFront = i
        }
    }

    /** The trailer, length and IMDb id of a title that came from TMDB without them; the button appears. */
    private fun completeFromTmdb(originsOnly: Boolean = false) {
        val before = film
        Thread {
            Perf.belowScreen()
            val full = if (originsOnly) (try { TmdbDiscover.origins(before) } catch (e: Exception) { null } ?: before)
            else (try { TmdbDiscover.complete(before) } catch (e: Exception) { null } ?: before)
                .let { try { TmdbDiscover.learn(it) } catch (e: Exception) { it } }
            runOnUiThread {
                if (full !== before) completed(before, full)
                else if (!isFinishing && !isDestroyed && film === before) storyAnswered()
            }
            // YouTube has none of it: Dailymotion may.
            if (!originsOnly && !full.hasTrailer) {
                DailyTrailers.lookup(full)
                if (full.hasTrailer) runOnUiThread { if (!isFinishing && !isDestroyed && film === full) trailerCame() }
            }
        }.start()
    }

    /** [completeFromTmdb]'s answer: [full], for the page of [before]. */
    private fun completed(before: Pick, full: Pick) {
        if (isFinishing || isDestroyed || film !== before) return
        film = full
        for ((line, genres) in factLines) full.details(genres).let { if (line.text.toString() != it) line.text = it }
        showOriginalName()
        showStoryNotes()
        showSuits()
        // What Gemini added: the summary under "Hakkında" and the family note beside it.
        storyAnswered()
        if (::aboutFacts.isInitialized) {
            // What the title came without: its actors, similar ones, length, age and platforms.
            writeFacts()
            addFamilyNote()
            certBadge.text = full.cert
            certBadge.visibility = if (full.cert.isEmpty()) View.GONE else View.VISIBLE
            fillWhere()
            fillPeople()
            fillSimilar()
            markSimilar()
            if (cinemaState.isEmpty() && Cinemas.state(full) == "soon") {
                cinemaState = "soon"
                updatePlayBtn()
            }
        }
        if (full.hasTrailer) trailerCame()
        updateTonight()
    }

    private fun trailerCame() {
        trailerBtn.visibility = View.VISIBLE
        syncIntro()
        queuePageTrailer()
    }

    private lateinit var trailerStage: FrameLayout
    private var pageTrailer: HeroTrailer? = null
    /** The trailer stands whole over the scenes. */
    private var sceneCovered = false
    private val trailerSoon = Runnable {
        if (!isFinishing && hasWindowFocus() && (!::scroll.isInitialized || scroll.scrollY == 0)) pageTrailer?.start(film.homeTrailer, film)
    }

    /**
     * "Fragman" opens at once (kullanıcı, 29 Aralık): the page's trailer is made ready a moment after the page stands,
     * once, and when the remote comes to the button ([atHand]).
     */
    private fun readyTrailer(atHand: Boolean) {
        if (isFinishing || !front || (!film.hasTrailer && episodeTrailer() == null)) return
        trailerReadied = true
        // YouTube's page is heavy: not beside the one playing silently behind this page.
        ReadyTrailer.ready(this, film, episodeTrailer(), web = atHand && pageTrailer?.active != true)
    }

    private var trailerReadied = false
    private val trailerReady = Runnable { if (!trailerReadied) readyTrailer(false) }

    /** After five quiet seconds on the page, the silent trailer (Ayarlar › Görünüm › sessiz fragman). */
    private fun queuePageTrailer() {
        if (!::frame.isInitialized || pageTrailer?.active == true) return
        frame.removeCallbacks(trailerSoon)
        if (prefs.heroTrailer && !Fx.lite && film.hasTrailer) frame.postDelayed(trailerSoon, 5000L)
    }

    private var mood: FilmMood? = null
    private val moodSoon = Runnable {
        val kind = FilmMood.of(film.genres)
        if (kind != null && moodMay()) mood?.play(kind) { moodMay() }
    }

    /** Only on the opening card, with the page in front, the full looks on and no trailer over it. */
    private fun moodMay() = introOn && !Fx.lite && !isFinishing && hasWindowFocus() && pageTrailer?.active != true

    private fun leaveMood(now: Boolean = false) {
        if (::frame.isInitialized) frame.removeCallbacks(moodSoon)
        mood?.leave(now)
    }

    private fun stopPageTrailer() {
        if (::frame.isInitialized) frame.removeCallbacks(trailerSoon)
        if (pageTrailer?.active == true) pageTrailer?.stop()
    }

    /** The page is the one on the screen. */
    private var front = false

    /** "bitiş 23:12" goes with the clock while the page is open. */
    private val everyMinute = object : Runnable {
        override fun run() {
            updateTonight()
            frame.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    /** The episode last played when the page was left: what the player went on to shows on return. */
    private var lastAtPause = ""

    override fun onPause() {
        super.onPause()
        front = false
        if (::frame.isInitialized) frame.removeCallbacks(everyMinute)
        lastAtPause = playback.last(film.key)
        stopPageTrailer()
        if (::frame.isInitialized) frame.removeCallbacks(trailerReady)
        ReadyTrailer.leaving()
        leaveMood(now = true)
        back.removeCallbacks(sceneTurn)
        sceneMove?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        settle?.cancel()
        homing?.cancel()
        pageTrailer?.release()
    }

    override fun onResume() {
        super.onResume()
        front = true
        sceneMove?.resume()
        queuePageTrailer()
        if (::frame.isInitialized && !Fx.lite) { frame.removeCallbacks(trailerReady); frame.postDelayed(trailerReady, 2_500) }
        if (::frame.isInitialized) { frame.removeCallbacks(everyMinute); everyMinute.run() }
        if (scenes.isNotEmpty()) { back.removeCallbacks(sceneTurn); back.postDelayed(sceneTurn, SCENE_MS) }
        if (looksSeen != Looks.version) {
            looksSeen = Looks.version
            freshPicture()
            Glass.toast(this, if (Looks.picked(film.kind, film.id) != null) "Seçtiğin resim artık her yerde görünecek" else "Resmi yine LeXia seçecek")
        }
        // Back from the player: "Oynat" says where it was left, the episodes how far they were watched.
        updatePlayBtn()
        updateLeft()
        markSimilar()
        // On an episode card, back from the player that went on to later episodes: that one, in its season.
        val returned = EpisodeReturn.target(window.decorView.findFocus()?.tag as? String, lastAtPause, playback.last(film.key), episodeList)
        if (returned != null && returned.season != shownSeason && ::seasonRow.isInitialized) {
            shownSeason = returned.season
            renderSeasons()
            renderEpisodes(EpisodeReturn.tag(returned))
            showSeason(returned.season)
        } else {
            renderEpisodes(returned?.let(EpisodeReturn::tag))
        }
        if (episodeList.isNotEmpty()) showEpisodeSummary()
        // Back from an episode: the next one's sources are looked for now.
        if (film.isSeries && ::playBtn.isInitialized) {
            playBtn.removeCallbacks(readySources)
            playBtn.postDelayed(readySources, READY_SOURCES_MS)
        }
    }
    /** The episode "Devam et" opens ("tt…:2:5"); "" for a film or a series not started. */
    private var continueEpisode = ""

    /** "now" while the film is in Turkish cinemas, "soon" before its release, "" otherwise. */
    private var cinemaState = ""

    /** A film in cinemas in the sources: 1 found (İzle), -1 not found, 0 still being looked for. */
    private var cinemaFound = 0

    /** The play pill shows the release instead of İzle: not out yet, or in cinemas and in no source. */
    private fun cinemaLocked(): Boolean =
        cinemaState.isNotEmpty() && (cinemaState == "soon" || cinemaFound != 1) &&
            MediaPlaybackStore(this).last(film.key).isBlank()

    /**
     * In cinemas: whether a source already has it is looked up quietly (10 Aralık, kullanıcı:
     * "vizyona girdi ama var mı"). Found, the pill turns into İzle; else it stays "Vizyonda".
     */
    private fun checkCinema(again: Boolean = false) {
        if (film.id <= 0) return
        if (!again && MediaPlaybackStore(this).isAvailable(film.key)) { cinemaFound = 1; return }
        cinemaFound = 0
        sourcesReadiedFor = film.key
        val app = applicationContext
        val p = film
        Thread {
            Perf.belowScreen()
            val found = try { Housekeeping.findSources(app, p).isNotEmpty() } catch (_: Exception) { false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                cinemaFound = if (found) 1 else -1
                updatePlayBtn()
                updateTonight()
                if (found && again) Glass.toast(this, "Kaynak bulundu, İzle'ye basabilirsin")
            }
        }.start()
    }

    /** Whether the film is on pick.json's "Sinemada" or "Yakında" list (read once, off the main thread). */
    private fun loadCinemaState() {
        Thread {
            Perf.belowScreen()
            cinemaLists(this) ?: return@Thread
            val state = Cinemas.state(film)
            if (state.isEmpty()) return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                cinemaState = state
                if (state == "now") checkCinema()
                updatePlayBtn()
                updateTonight()
            }
        }.start()
    }

    /** The play pill: white as usual; warm (in cinemas) or blue (coming soon) when it shows the release. */
    private fun stylePlay(focused: Boolean) {
        val state = if (cinemaLocked()) cinemaState else ""
        // As the home screen's (HomeLook), and the opening's own the same.
        HomeLook.cinema(ui, playBtn, state)
        HomeLook.stylePlay(ui, playBtn, filmAccent, focused)
        if (!::introPlay.isInitialized) return
        HomeLook.cinema(ui, introPlay, state)
        HomeLook.stylePlay(ui, introPlay, filmAccent)
    }

    /** Every episode out is watched and another is coming: "Yetiştin" on the big button. */
    private var caughtUp = false

    /**
     * "Yetiştin" pressed: how to hear of the next episodes. Each new one (the series is followed),
     * or once three have piled up (Biriktir: for watching them in one go); or the episode list.
     */
    private fun caughtUpMenu() {
        val batching = film.key in prefs.batchSeries
        val followed = inList()
        val rows = ArrayList<Pair<String, () -> Unit>>()
        rows.add((if (followed && !batching) "✓ " else "") + "Her yeni bölümde haber ver" to {
            prefs.batchSeries = prefs.batchSeries - film.key
            if (!inList()) toggleList()
            Glass.toast(this, "Yeni bölüm çıkınca haber vereceğim")
        })
        rows.add((if (batching) "✓ " else "") + "3 bölüm birikince haber ver" to {
            prefs.batchSeries = prefs.batchSeries + film.key
            if (!inList()) toggleList()
            Glass.toast(this, "3 bölüm birikince haber vereceğim; her bölümde rahatsız etmem", long = true)
        })
        rows.add("Bölümleri göster" to {
            // On the opening card the rows are still out of the remote's reach.
            if (introOn) showDetails()
            episodeRow.getChildAt(0)?.let { (it as? ViewGroup)?.getChildAt(0)?.requestFocus() }
        })
        val coming = comingEpisodeId()?.let { id -> episodeList.firstOrNull { it.id == id } }
        val sub = coming?.let { "${it.season}. sezon ${it.episode}. bölüm  ·  " + SeriesRhythm.countdown(today(), it.released.take(10)) }.orEmpty()
        Dialogs.list(this, "Yetiştin", rows.map { it.first to "" }, subtitle = sub) { i -> rows[i].second() }
    }

    /** "Oynat", "Devam et · 42:10", "Devam et · 2. Sezon 5. Bölüm", "Sonraki · 2. Sezon 6. Bölüm". */
    private fun updatePlayBtn() {
        if (!::playBtn.isInitialized) return
        val store = MediaPlaybackStore(this)
        val last = store.last(film.key)
        stylePlay(playBtn.isFocused)
        if (cinemaLocked()) {
            continueEpisode = ""
            playBtn.text = Cinemas.words(film, cinemaState)
            syncIntro()
            return
        }
        val position = if (last.isNotBlank()) store.resumePositionMs(last) else 0L
        val episode = Regex(":(\\d{1,9}):(\\d{1,9})$").find(last)
        continueEpisode = ""
        caughtUp = false
        playBtn.text = when {
            last.isBlank() -> "İzle"
            film.isSeries && episode != null -> {
                val season = episode.groupValues[1].toInt()
                val number = episode.groupValues[2].toInt()
                if (position > 0L || !store.isFinished(last)) {
                    continueEpisode = last
                    "Devam et  ·  $season. Sezon $number. Bölüm"
                } else {
                    // After a season's last episode the next season's first; every episode out watched: the list.
                    val next = WatchMarks.next(store, film, last)
                    val n = next?.let { Regex(":(\\d{1,9}):(\\d{1,9})$").find(it) }
                    val waiting = next?.let { id -> episodeList.firstOrNull { it.id == id || (n != null && it.season == n.groupValues[1].toInt() && it.episode == n.groupValues[2].toInt()) } }
                        ?.takeIf { isUnaired(it) }
                    val coming = if (next == null || waiting != null) comingEpisodeId()?.let { id -> episodeList.firstOrNull { it.id == id } } else null
                    if (coming != null) {
                        // Yetiştin: every episode out is watched; the button says when the next comes.
                        caughtUp = true
                        "Yetiştin  ·  yeni bölüm " + dayName(coming.released.take(10))
                    } else if (next == null || n == null) "Bölümler"
                    else {
                        continueEpisode = next
                        "Sonraki  ·  ${n.groupValues[1]}. Sezon ${n.groupValues[2]}. Bölüm"
                    }
                }
            }
            position > 0L -> "Devam et  ·  ${clock(position)}"
            store.isFinished(last) -> "Yeniden izle"
            else -> "İzle"
        }
        syncIntro()
        updateDoze()
        showResume(if (position > 0L) last else "")
    }

    private var looksSeen = Looks.version

    /** Another picture was chosen for the film: it comes in over the old one, with the frost behind the rows. */
    private fun freshPicture() {
        val w = resources.displayMetrics.widthPixels
        sceneViews.forEach { it.animate().alpha(0f).setDuration(D.MED).start() }
        sceneAt = -1
        sceneFront = -1
        Img.load(this, Img.backdropSize(w), film.backdrop, w, back) { ok ->
            if (!ok || isFinishing) return@load
            back.alpha = 1f
            val bmp = when (val d = back.drawable) {
                is android.graphics.drawable.BitmapDrawable -> d.bitmap
                is android.graphics.drawable.TransitionDrawable ->
                    (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
                else -> null
            }
            bmp?.let { frostOf(it) }
            ownNeed = bmp?.let(shade::need)
            suit(ownNeed, D.MED)
            lightOf(bmp?.let { Fx.accent(it) } ?: 0)
        }
    }

    /** "Uyuduğun yer" beside "Devam et", and which place it is; gone when there is none. */
    private fun updateDoze() {
        if (!::dozeLine.isInitialized) return
        val doze = if (film.isSeries) playback.doze(film.key) else null
        val on = if (doze != null) View.VISIBLE else View.GONE
        dozeBtn.visibility = on
        introDoze?.visibility = on
        dozeLine.visibility = on
        if (doze == null) return
        val at = Ep.of(doze.mediaKey) ?: return
        val minute = doze.positionMs / 60_000L
        dozeLine.text = "Son tuşa bastığın yer: ${at.label}" + if (minute > 0) ", $minute. dakika" else ""
    }

    /** Back to where the viewer fell asleep: what played on by itself is not watched, and it goes on from there. */
    private fun wakeUp() {
        val doze = playback.doze(film.key) ?: return updateDoze()
        val back = playback.wake(film.key)
        uncount(back)
        MediaSourcePickerActivity.open(this, film, resumeEpisode = doze.mediaKey)
    }

    /** "KALDIĞIN KAYNAK" and its badges under the buttons, while the button says "Devam et" (17 Aralık). */
    private val resumeLine by lazy {
        ui.hbox().apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
    }
    private var resumeShown = ""

    /** The source [last] was left on, as the same badges as the source page; nothing when unknown. */
    private fun showResume(last: String) {
        if (last == resumeShown) return
        resumeShown = last
        if (last.isEmpty()) {
            resumeLine.visibility = View.GONE
            return
        }
        Thread {
            val s = try { SourceMemory(applicationContext).lastPlayed(last, Long.MAX_VALUE) } catch (_: Exception) { null }
            val t = s?.tags
            val bits = if (t == null || t.cinemaCopy) emptyList() else listOfNotNull(
                QualityBadges.picture(t), QualityBadges.hdr(t),
                QualityBadges.turkish(t.turkish == "Dublaj" && !film.turkishMade, t.turkish == "Altyazılı")
            )
            runOnUiThread {
                if (isFinishing || isDestroyed || resumeShown != last) return@runOnUiThread
                resumeLine.removeAllViews()
                if (bits.isEmpty()) {
                    resumeLine.visibility = View.GONE
                    return@runOnUiThread
                }
                val head = ui.text("KALDIĞIN KAYNAK", 14, C.TEXT2, 800)
                head.letterSpacing = 0.14f
                resumeLine.addView(head, ui.ll(ui.wrap, ui.wrap, right = 16))
                resumeLine.addView(QualityBadges(this, ui, bits, ui.uf(1), 20f, gap = 20f), ui.ll(ui.wrap, ui.wrap))
                resumeLine.alpha = 0f
                resumeLine.visibility = View.VISIBLE
                resumeLine.animate().alpha(1f).setDuration(D.MED).start()
            }
        }.start()
    }

    /** 42:10 or 1:12:30. */
    private fun clock(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}