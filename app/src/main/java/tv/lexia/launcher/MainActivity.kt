package tv.lexia.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity(), Leave.Page {

    companion object {
        /** Hero title logos waited for before the first rows; the rest load after. */
        private const val FIRST_LOGOS = 4
        /**
         * The film list is asked for again this long after it was last: an episode's trailer comes into it through the
         * day (28 Aralık; it was three hours). A list that has not changed is a question and "no", nothing more.
         */
        private const val PICKS_EVERY_MS = 60 * 60 * 1000L
        /** The favourite people's other work ("Senin için") is asked for once a day. */
        private const val FOR_YOU_EVERY_MS = 20 * 60 * 60 * 1000L
        /** Nobody chooses anything now: a list that changed may draw the rows again. */
        private const val LEFT_ALONE_MS = 60_000L
        /** [readyFirst] ran in this run of LeXia. */
        @Volatile private var readied = false

        private val DRIFT_KEYS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        /**
         * Each film once, whichever list it came from: Listem's copy and the day's list's may carry
         * different pictures (their key), so the TMDB id, and the name with the year, decide
         * (TV photo, 2 Aralık: "Kararsız görünüyorsun" offered Odyssey twice).
         */
        internal fun oneEach(list: List<Pick>): List<Pick> {
            val tr = Locale("tr", "TR")
            return list.distinctBy { if (it.id > 0) "${it.kind}:${it.id}" else it.key }
                .distinctBy { it.title.trim().lowercase(tr) + "|" + it.year.take(4) }
        }

        /** How long the greeting stays when the home screen opens. */
        private const val GREETING_MS = 6_000L
        /** "Short" for a weeknight: ends within an hour and 45 minutes. */
        private const val SHORT_MIN = 105
        /** How long a film is on screen before its trailer starts (without sound). */
        private const val HERO_TRAILER_DELAY_MS = 5_000L
        /** The side panel of apps: its width and its tiles' (two 16:9 tiles to a row). */
        private const val SIDE_PANEL_W = 690
        private const val SIDE_TILE_W = 293
        /** This many of the screensaver's pictures in a row that do not come: the line is down. */
        private const val SAVER_MISSED = 3
        /** A row from its heading's air to the next row's: posters, the wide "Devam et" cards, Listem. */
        private const val SHELF_H = 390
        private const val POSTER_H = 624
        private const val CONT_H = 474
        /** A poster in the rows; six and a little of the seventh stand across the screen. */
        private const val POSTER_W = 276
        /** Air over a row's heading; the heading of the row with the remote stands at [HEAD_AT]. */
        private const val HEAD_AIR = 50
        private const val HEAD_AT = 134
        /** The shortcuts (or the apps) under the film: where they begin, how high they are. */
        private const val QUICK_TOP = 772
        private const val QUICK_H = 98
        private const val DOCK_H = 270
        /** The film's picture on the home screen, a part of the screen's size. */
        private const val STAGE = 844f / 1080f
        private const val STORY_W = 600
        /** "Bugün yaş günü" shows from this many films (a row of one or two looks empty). */
        private const val BDAY_MIN = 3
        /** The rows drawn straight from a list, only while they are on ([fillPlainRows], the genre rows). */
        private val PLAIN_ROWS = listOf("top", "tv", "netflix", "cinema", "soon", "bday", "local", "like", "g1", "g2", "g3")
        /** "Yarım kalanlar" scene cards' width (16:9). */
        private const val WIDE_W = 423
        private const val OLD_TILE = "contOld"
        private const val PLAT_H = 336
        /** A new version is not looked for again sooner than this, however often the home screen is come back to. */
        private const val UPDATE_LOOK_MS = 2 * 60_000L
        /** Tag of the "Tüm uygulamalar" card at the end of the app row. */
        private const val ALL_APPS = "__all_apps"
        private const val REQ_VOICE = 41
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private var screenH = 0

    // Layers
    private lateinit var frame: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    /** The focused poster's soft colours under the rows (HomePeek), over the shades, under the content. */
    private lateinit var ambience: FrameLayout
    /** The trailer taking the whole screen while the remote rests (HeroCinema). */
    private lateinit var heroStage: HeroCinema
    private lateinit var backA: ImageView
    private lateinit var backB: ImageView
    private var front: ImageView? = null
    private var kenBurns: Animator? = null
    private var tintColor = 0
    /** The light of the film on screen (Fx.accent), used by the hero's buttons and progress bar. */
    private var filmTint = 0
    private var tintAnim: ValueAnimator? = null
    /** Every shade over the film's picture, drawn as one ([Shades.HOME]). */
    private lateinit var shade: Shade
    /** How deep it is behind the words on the film of the day's picture ([Shade.need]). */
    private var bright: FloatArray? = null
    private lateinit var daylight: View
    private var daylightColor = -1
    private lateinit var ambient: FrameLayout

    // Top bar
    private lateinit var greeting: TextView
    private lateinit var dateText: TextView
    private lateinit var weatherBox: LinearLayout
    private lateinit var weatherIcon: ImageView
    private lateinit var weatherNote: TextView
    private lateinit var tempView: TextView
    private lateinit var netImg: ImageView
    private lateinit var gear: View
    private lateinit var updateCapsule: UpdateCapsule

    // Hero
    private lateinit var hero: LinearLayout
    private lateinit var heroText: LinearLayout
    private lateinit var tagView: TextView
    private lateinit var logoView: ImageView
    private lateinit var titleView: TextView
    private lateinit var badge: LinearLayout
    private lateinit var imdbScore: TextView
    private lateinit var metaView: TextView
    private lateinit var whyView: TextView
    private lateinit var descView: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var trailerBtn: TextView
    private lateinit var resumeBtn: TextView
    /** The title left half way, shown first in the big area ("KALDIĞIN YERDEN"); empty when none. */
    private var resumeKey = ""
    private lateinit var listBtn: TextView
    /** The film of the day's buttons on screen: İzle, Fragman (round), Detaylar (round). */
    private lateinit var heroPlay: TextView
    private lateinit var heroTrailerRound: View
    private lateinit var taglineView: TextView
    private lateinit var heroList: LinearLayout
    private var progressAnim: Animator? = null
    private var progressFill: View? = null

    // Rows
    private lateinit var scroller: GlideRow
    private lateinit var row: LinearLayout
    private lateinit var shelf: LinearLayout
    private lateinit var shelfScroller: GlideRow
    private lateinit var shelfRow: LinearLayout
    private var level = 0
    private lateinit var topShelf: LinearLayout
    private lateinit var topRow: LinearLayout
    private var top10: List<Pick> = emptyList()
    private lateinit var tvShelf: LinearLayout
    private lateinit var cinemaShelf: LinearLayout
    private lateinit var cinemaRow: LinearLayout
    private lateinit var soonShelf: LinearLayout
    private lateinit var soonRow: LinearLayout
    /** "Yerli yapımlar": Turkish films and series from today's list. */
    private lateinit var localShelf: LinearLayout
    private lateinit var localRow: LinearLayout
    private var localList: List<Pick> = emptyList()
    /** "Bugün yaş günü": well-known films that came out on this very day years ago (pick.json "history"). */
    private lateinit var bdayShelf: LinearLayout
    private lateinit var bdayRow: LinearLayout
    private var bdayList: List<Pick> = emptyList()
    /** Netflix's own weekly list for Turkey (pick.json "netflix"): films, then series, each with its place. */
    private lateinit var netflixShelf: LinearLayout
    private lateinit var netflixRow: LinearLayout
    private var netflixList: List<Pick> = emptyList()
    /** The special day's films (Yılbaşı…, [SpecialDays]); the row goes by itself when the day is over. */
    private lateinit var specialShelf: LinearLayout
    private lateinit var specialRow: LinearLayout
    private var specialList: List<Pick> = emptyList()
    private var specialDay = ""
    /** Films coming out digitally in the next weeks (pick.json "digital"): "Platforma geliyor" on the screensaver. */
    private var digitalList: List<Pick> = emptyList()
    /** The screensaver's own heading for films it took from Senin için, Top 10, Listem…: film key to words. */
    private var saverTags: Map<String, String> = emptyMap()
    /** "Beğendiklerine benzer": films like the ones marked "Beğendim". */
    private lateinit var likeShelf: LinearLayout
    private lateinit var likeRow: LinearLayout
    private lateinit var forYouShelf: LinearLayout
    /** "Yeni sezonlar", "Takip ettiklerin", "Kendi listelerin": filled by [refreshNewRows]. */
    private lateinit var seasonShelf: LinearLayout
    private lateinit var seasonRow: LinearLayout
    private lateinit var followShelf: LinearLayout
    private lateinit var followRow: LinearLayout
    private lateinit var mineShelf: LinearLayout
    /** "Kendi satırın" ([OwnRows]): each place's shelf and its row of cards, what it shows and when it was last looked at. */
    private val ownBlocks = HashMap<String, Pair<LinearLayout, LinearLayout>>()
    private val ownShown = HashMap<String, String>()
    private val ownAsked = HashMap<String, Pair<OwnRows.Row, Long>>()
    private lateinit var mineRow: LinearLayout
    /** Each new row's reason per title, for the peek ("Christopher Nolan'ın yeni filmi"). */
    private var rowWhy: Map<String, Map<String, String>> = emptyMap()
    private var newRowsSig = ""
    private lateinit var forYouRow: LinearLayout
    /** Platforms whose app is on this TV (by the names in today's lists), for "SENDE VAR". */
    private var mine: Set<String> = emptySet()
    /** Placeholders of the first start; gone once the film list is here. */
    private var skeletonView: View? = null

    private fun skeleton(): View {
        val box = ui.vbox()
        fun bar(w: Int, h: Int, top: Int, r: Int = 9) {
            val v = View(this)
            v.background = Fx.Shimmer(Color.parseColor("#1A1B23"), ui.uf(r))
            box.addView(v, ui.ll(ui.u(w), ui.u(h), top = top))
        }
        bar(180, 18, 0)
        bar(760, 96, 22, 14)
        bar(520, 18, 24)
        bar(640, 18, 14)
        val pills = ui.hbox()
        for (w in listOf(240, 170, 200)) {
            val v = View(this)
            v.background = Fx.Shimmer(Color.parseColor("#1A1B23"), ui.uf(32))
            pills.addView(v, ui.ll(ui.u(w), ui.u(64), right = 18))
        }
        box.addView(pills, ui.ll(ui.wrap, ui.wrap, top = 34))
        return box
    }

    private fun hideSkeleton() {
        val v = skeletonView ?: return
        skeletonView = null
        v.animate().alpha(0f).setDuration(D.MED).withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
    }

    /** "Son baktıkların": film pages opened lately and not yet in Listem. */
    private lateinit var contShelf: LinearLayout
    /** "Platformlar": one tile per streaming platform; a tile shows what is new there. */
    private lateinit var platShelf: LinearLayout
    private lateinit var platNewShelf: LinearLayout
    private lateinit var platNewRow: LinearLayout
    private var platNewSig = ""
    private lateinit var platRow: LinearLayout
    private var platSig = "-"
    /** The top half while the remote is in the rows: the poster under it, as on Apple TV. */
    private lateinit var opener: OpenPoster
    private lateinit var rowsBox: FrameLayout
    private lateinit var topMenu: TopMenu
    private lateinit var strip: HomeStrip
    /** The six shortcuts under the film; the row of apps stands there instead when it is chosen (Ayarlar). */
    private lateinit var quick: LinearLayout
    private lateinit var nightCard: View
    /** "Bu filmde kal" on the strip: the films do not turn. */
    private var heroHeld = false
    /** The bar at the top (greeting, weather, clock…): it goes quiet while the remote is elsewhere. */
    private lateinit var topBarView: View
    private lateinit var contRow: LinearLayout
    private var contSig = "-"
    private lateinit var recentShelf: LinearLayout
    private lateinit var recentRow: LinearLayout
    private var recentSig = "-"
    /** Today's new titles for apps on this TV (app key to platform name and films), for the badge on its card. */
    private var appNews: Map<String, Pair<String, List<Pick>>> = emptyMap()
    /** The morning card while it is on screen. */
    private var morning: View? = null
    private var likeList: List<Pick> = emptyList()
    private var cinema: List<Pick> = emptyList()
    private var soon: List<Pick> = emptyList()
    private lateinit var remindPill: TextView
    private lateinit var homePill: TextView
    private lateinit var weatherLayer: WeatherLayer
    private lateinit var blackout: View
    /** Home screen films set aside while the screensaver shows cinema films. */
    private var savedPicks: List<Pick>? = null
    /** Films that came out on this day in earlier years, for the screensaver. */
    private var history: List<Pick> = emptyList()
    /** New on streaming platforms in Turkey ("Platformlarda yeni"), with the platform's name. */
    private var platformList: List<Pick> = emptyList()
    /** Bell in the top bar and its unread dot. */
    private lateinit var bell: FrameLayout
    private lateinit var bellDot: TextView
    private var savedIndex = 0
    /** The screensaver's words: over them its plan line, "Film gecesine 2 sa 10 dk · Dune". */
    private lateinit var saverWords: SaverWords
    private lateinit var ambientClock: RollingClock
    /** The clock in the top bar, where the screensaver's clock flies back to. */
    private var barClock: RollingClock? = null
    private lateinit var ambientCorner: SaverCorner
    private lateinit var certView: TextView
    /** "▶ NETFLIX" in red, "SİNEMADA": where the film on screen can be watched. */
    private lateinit var whereView: TextView
    /** "Sana göre" rows: their shelves and card rows, and the genre films from pick.json. */
    private val genreShelves = ArrayList<LinearLayout>()
    private val genreCards = ArrayList<LinearLayout>()
    private var genrePools: List<Pair<String, List<Pick>>> = emptyList()
    private var genreShown: List<Pair<String, List<Pick>>> = emptyList()
    /** Films marked watched (cached per refresh) and a signature of watched/liked marks. */
    private var watchedNow: Set<String> = emptySet()
    /** Watched or turned down: left out of every suggestion. */
    private var skipNow: Set<String> = emptySet()
    /** Text size the screen was built with; a change in the settings rebuilds it. */
    private var builtBig = 1
    private var markSig = ""
    /** Weather for the weather-matched film: Open-Meteo code (-1 unknown) and °C. */
    private var weatherCode = -1
    private var weatherTempC = 15
    private var moodKey = ""
    private val rolling = ArrayList<RollingClock>()
    private lateinit var tvRow: LinearLayout
    private var top10tv: List<Pick> = emptyList()
    private lateinit var hint: TextView

    // Overlays and modes
    private var menu: FrameLayout? = null
    private var menuOwner: View? = null
    /** The side panel, while it is the open overlay. */
    private var sidePanel: FrameLayout? = null
    private var moving: View? = null
    /** Row being moved up or down, and the card that keeps focus meanwhile. */
    private var movingRow: String? = null
    private var rowOwner: View? = null
    private var rowSig = ""
    private var wiggle: Animator? = null
    private var idle = false
    private var swallowUp = false

    // Data
    private var picks: List<Pick> = emptyList()
    private var pickIndex = 0
    private var imageToken = 0
    // Picture caches with a size limit, so low-memory TVs don't run out.
    private val backdrops = BitmapCache(Perf.backdropCacheMb())
    private val logos = BitmapCache(16)
    private val thumbs = BitmapCache(24)
    private val appColors = HashMap<String, Int>()
    private var dockSig = ""
    /** The film the hero starts with on this start; each start moves one film on. */
    private var heroStart = 0
    /** Small handle at the left edge while the apps live in the side panel. */
    private lateinit var edgeTab: FrameLayout
    private var setupShown = false
    private var shelfSig = "-"
    private var lastPicks = 0L
    private var lastWeather = 0L
    /** Looks for a new version every 30 minutes while the home screen is open. */
    private val updateCheck = object : Runnable {
        override fun run() {
            lastUpdateLook = android.os.SystemClock.uptimeMillis()
            Housekeeping.refreshRepos(this@MainActivity)
            // The home screen left open asks too, not only a return to it.
            val due = System.currentTimeMillis() - lastPicks > PICKS_EVERY_MS &&
                android.os.SystemClock.uptimeMillis() - lastKeyAt > LEFT_ALONE_MS
            if ((picksMissed || due) && prefs.showPicks) startPicks()
            // Their "asked today?" checks read their stored lists: off the main thread (every return home).
            val self = this@MainActivity
            Thread {
                Perf.belowScreen()
                SeasonWatch.refresh(self) { runOnUiThread { if (!isFinishing) { updateBell(); drawRowsAgain() } } }
                TrailerWatch.refresh(self) { runOnUiThread { if (!isFinishing) updateBell() } }
                Follow.refresh(self) { runOnUiThread { if (!isFinishing && !isDestroyed) { refreshNewRows(); showTopRows() } } }
            }.start()
            Updater.check(this@MainActivity) {
                remoteChanged()
                showUpdatePill()
                updateBell()
                // Never in the middle of a film: the update waits for the next check.
                if (Updater.available && prefs.autoUpdate && Updater.mayBeginByItself() && Updater.canInstall(this@MainActivity) && !com.nuvio.tv.LeXiaCinema.playing) startUpdate()
            }
            handler.postDelayed(this, 30 * 60 * 1000L)
        }
    }
    /**
     * A scheduled message or featured film starts (or ends) at its minute even between refreshes:
     * every five minutes the home screen looks again.
     */
    private var remoteState = ""
    private val remoteTick = object : Runnable {
        override fun run() {
            remoteChanged()
            handler.postDelayed(this, 5 * 60 * 1000L)
        }
    }

    /** Applies the owner's settings again if anything in them changed (or a scheduled one began). */
    private fun remoteChanged() {
        val state = Remote.sig()
        if (state != remoteState) {
            remoteState = state
            applyRemote()
            applyGenres()
        }
    }
    private var loadingPicks = false
    /** The last film list could not be asked for (no internet yet): asked again once there is. */
    private var picksMissed = false
    /** Times the internet came (back) since this screen was made. */
    private var netCame = 0
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    /** Time between films: the screensaver has its own pace. */
    private val rotateMs: Long get() =
        // The line is down: the screensaver's pictures are not asked for again and again.
        if (idle && saverMissed >= SAVER_MISSED) SaverWords.NO_LINE_MS else (if (idle) prefs.saverSec else prefs.rotateSec) * 1000L
    private val clocks = ArrayList<TextClock>()
    private var allPicks: List<Pick> = emptyList()
    private var genreSig = "-"
    private var weatherSig = ""

    private val rotate = Runnable { autoNext() }
    private lateinit var heroTrailer: HeroTrailer
    private val trailerDelay = Runnable { startHeroTrailer() }
    private val idleTimer = Runnable { enterIdle() }
    /** The top bar's capsule of glass behind the buttons, shown while they are open. */
    private var barGlass: LiquidGlass? = null
    private var barGlassAnim: ValueAnimator? = null
    /** The screensaver's trailer marathon: trailers play until this time, then the pictures come back. */
    private var saverPlays = false
    /**
     * Light mode chosen in Ayarlar, or the home screen crashed twice: no screensaver trailers. A home
     * screen measured as heavy (Smooth) alone does not stop them (TV, 17 Aralık: only posters came).
     */
    private var saverLite = false
    /** The screensaver's trailer on screen has shown (it played, not failed). */
    private var saverShown = false
    /** Trailers started since the screensaver came: the first one gets no "Sıradaki" card. */
    private var saverTrailerCount = 0
    /** The trailer on screen is already in [SaverMemory]. */
    private var saverMarked = false
    /** "Sıradaki" between the screensaver's trailers; made the first time it is needed. */
    private var saverCard: SaverNextCard? = null
    private var saverTag: SaverNowTag? = null
    private val saverTrailer = Runnable { startSaverTrailer() }
    /** Hands the screen back to the TV's own screensaver and sleep setting. */
    private val holdRelease = Runnable {
        holdReleaseQueued = false
        // A menu or a window left open: LeXia's screensaver over it, not the TV's (kullanıcı, 26 Aralık).
        if (!idle && saverHasFilms()) {
            if (PageSaver.showable().isEmpty()) PageSaver.films = picks
            if (PageSaver.showable().isNotEmpty()) return@Runnable PageSaver.open(this)
        }
        holdLet = true
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private var holdReleaseQueued = false
    /** The screen was let go after a long quiet: the next key holds it again. */
    private var holdLet = false


    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // LeXia failed to open three times in a row: a plain page that can still update (Guard.kt).
        if (Guard.safe(this)) {
            startActivity(Intent(this, SafeActivity::class.java))
            finish()
            return
        }
        ui = Ui(this)
        prefs = Prefs(this)
        prefs.homeV2()
        prefs.homeV3()
        val m = ui.match
        val w = ui.wrap
        screenH = resources.displayMetrics.heightPixels

        // Of what stands behind the page only what can be seen is painted (Layers).
        frame = Layers(this, Color.BLACK)

        val base = View(this)
        base.background = ui.ground()
        frame.addView(base, ui.fl(m, m))

        stage = Layers(this)
        backA = ImageView(this)
        backB = ImageView(this)
        for (b in listOf(backA, backB)) {
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            stage.addView(b, ui.fl(m, m))
        }
        frame.addView(stage, ui.fl(m, m))
        // The picture stands small at the top right; the trailer's stage and the screensaver take the whole screen.
        stage.pivotX = resources.displayMetrics.widthPixels.toFloat()
        stage.pivotY = 0f
        stage.scaleX = STAGE
        stage.scaleY = STAGE
        heroTrailer = HeroTrailer(this, stage).also { t ->
            // In the screensaver's trailer marathon the next film comes as soon as one ends; a
            // trailer that could not play leaves its picture for the usual while.
            t.onFinished = {
                if (idle && saverShown) {
                    markSaverTrailer(cut = false)
                    next()
                } else {
                    saverCard?.failed()
                    schedule()
                }
            }
            t.onShowing = { on ->
                if (::heroStage.isInitialized) heroStage.trailerShowing(on)
                if (idle) saverTrailerShowing(on) else trailerLight(on)
            }
            t.onCovering = { on ->
                heroCovered = on
                for (b in listOf(backA, backB)) b.visibility = if (on) View.INVISIBLE else View.VISIBLE
                heroRest()
            }
            t.onCues = { if (::heroStage.isInitialized) heroStage.cues(it) }
        }

        // Dip to black between films, like a cut in the cinema.
        blackout = View(this)
        blackout.setBackgroundColor(Color.BLACK)
        blackout.alpha = 0f
        frame.addView(blackout, ui.fl(m, m))

        weatherLayer = WeatherLayer(this)
        weatherLayer.visibility = View.GONE
        frame.addView(weatherLayer, ui.fl(m, m))

        // The words stand on the left, on the page's own ground; the picture melts into it there and at its foot.
        shade = Shade(this, Shades.HOME)
        frame.addView(shade, ui.fl(m, m))
        // The light of the hour used to lie over the picture and made films look washed out (the
        // viewer asked it gone): it stays hidden. The focused app's colour stays, softer than before.
        daylight = View(this)
        daylight.visibility = View.GONE
        frame.addView(daylight, ui.fl(m, m))
        ambience = FrameLayout(this)
        frame.addView(ambience, ui.fl(m, m))

        content = FrameLayout(this)
        frame.addView(content, ui.fl(m, m))
        heroStage = HeroCinema(
            this, ui, frame, content, stage, shade,
            // Rain or snow and the hour's light: none of them over the film.
            veils = listOf(weatherLayer, daylight),
            film = { picks.getOrNull(pickIndex) },
            logo = { logoView.drawable?.takeIf { logoView.visibility == View.VISIBLE } },
            wordsInPicture = { heroTrailer.wordsInPicture },
            captionLift = { heroTrailer.captionLift },
            nameShownElsewhere = { idle },
            rest = { if (idle) 1f else STAGE },
            withWords = 1f to 1f
        )

        // The rows' own box: a poster that opens (OpenPoster) lies in it, under the menu.
        rowsBox = FrameLayout(this)
        rowsBox.clipChildren = false
        content.addView(rowsBox, ui.fl(m, m))
        root = ui.vbox()
        root.clipChildren = false
        root.clipToPadding = false
        root.setPadding(ui.u(TopMenu.SIDE), 0, ui.u(TopMenu.SIDE), 0)
        rowsBox.addView(root, ui.fl(m, screenH))

        // The film of the day: its words on the left, the strip of films under its picture on the right.
        val first = FrameLayout(this)
        first.clipChildren = false
        first.clipToPadding = false
        val heroLp = ui.fl(ui.u(960), ui.u(556), Gravity.TOP or Gravity.START)
        heroLp.topMargin = ui.u(130)
        first.addView(heroBlock(), heroLp)
        strip = HomeStrip(this, ui, show = ::showFilm, open = { i -> picks.getOrNull(i)?.let { openDetail(it, null, null) } }) { held ->
            heroHeld = held
            if (held) { progressAnim?.cancel(); progressFill?.scaleX = 1f }
            schedule()
        }
        val stripLp = ui.fl(w, ui.u(HomeStrip.HIGH), Gravity.TOP or Gravity.END)
        stripLp.topMargin = ui.u(610)
        first.addView(strip.view, stripLp)
        root.addView(first, ui.ll(m, ui.u(QUICK_TOP)))

        quick = quickCards()
        root.addView(quick, ui.ll(m, ui.u(QUICK_H)))
        row = ui.hbox()
        scroller = rowScroller(row)
        val slp = ui.ll(m, ui.u(DOCK_H))
        slp.topMargin = -ui.u(30)
        slp.leftMargin = -ui.u(TopMenu.SIDE)
        slp.rightMargin = -ui.u(TopMenu.SIDE)
        scroller.visibility = View.GONE
        root.addView(scroller, slp)

        val bar = topBar()
        topBarView = bar
        sayHello()
        content.addView(bar, topMenu.place().apply { height = w })

        val films = topBlock("Bu hafta çok izlenen filmler")
        topShelf = films.first
        topRow = films.second
        root.addView(topShelf, ui.ll(m, ui.u(POSTER_H)))
        val series = topBlock("Bu hafta çok izlenen diziler")
        tvShelf = series.first
        tvRow = series.second
        root.addView(tvShelf, ui.ll(m, ui.u(POSTER_H)))
        val netflix = topBlock("Netflix'te çok izlenen")
        netflixShelf = netflix.first
        netflixRow = netflix.second
        root.addView(netflixShelf, ui.ll(m, ui.u(POSTER_H)))
        val now = topBlock("Şu an sinemalarda")
        cinemaShelf = now.first
        cinemaRow = now.second
        root.addView(cinemaShelf, ui.ll(m, ui.u(POSTER_H)))
        val next = topBlock("Yakında vizyonda")
        soonShelf = next.first
        soonRow = next.second
        root.addView(soonShelf, ui.ll(m, ui.u(POSTER_H)))
        val bday = topBlock("Bugün yaş günü")
        bdayShelf = bday.first
        bdayRow = bday.second
        root.addView(bdayShelf, ui.ll(m, ui.u(POSTER_H)))
        val special = topBlock("")
        specialShelf = special.first
        specialRow = special.second
        root.addView(specialShelf, ui.ll(m, ui.u(POSTER_H)))
        for (i in 0 until 3) {
            val g = topBlock("")
            genreShelves.add(g.first)
            genreCards.add(g.second)
            root.addView(g.first, ui.ll(m, ui.u(POSTER_H)))
        }
        val local = topBlock("Yerli yapımlar")
        localShelf = local.first
        localRow = local.second
        root.addView(localShelf, ui.ll(m, ui.u(POSTER_H)))
        val forYou = topBlock("Senin için")
        forYouShelf = forYou.first
        forYouRow = forYou.second
        root.addView(forYouShelf, ui.ll(m, ui.u(POSTER_H)))
        for ((title, set) in listOf<Pair<String, (Pair<LinearLayout, LinearLayout>) -> Unit>>(
            "Yeni sezonlar" to { b -> seasonShelf = b.first; seasonRow = b.second },
            "Platformlara yeni gelenler" to { b -> platNewShelf = b.first; platNewRow = b.second },
            "Takip ettiklerin" to { b -> followShelf = b.first; followRow = b.second },
            "Kendi listelerin" to { b -> mineShelf = b.first; mineRow = b.second }
        )) {
            val b = topBlock(title)
            set(b)
            root.addView(b.first, ui.ll(m, ui.u(POSTER_H)))
        }
        for (slot in OwnRows.SLOTS) {
            val b = topBlock("")
            ownBlocks[slot] = b
            root.addView(b.first, ui.ll(m, ui.u(POSTER_H)))
        }
        val like = topBlock("Beğendiklerine benzer")
        likeShelf = like.first
        likeRow = like.second
        root.addView(likeShelf, ui.ll(m, ui.u(POSTER_H)))
        val cont = topBlock("Devam et")
        contShelf = cont.first
        contRow = cont.second
        root.addView(contShelf, ui.ll(m, ui.u(CONT_H)))
        val plat = topBlock("Platformlar")
        platShelf = plat.first
        platRow = plat.second
        root.addView(platShelf, ui.ll(m, ui.u(PLAT_H)))
        val seen = topBlock("Son baktıkların")
        recentShelf = seen.first
        recentRow = seen.second
        root.addView(recentShelf, ui.ll(m, ui.u(POSTER_H)))
        root.addView(shelfBlock(), ui.ll(m, ui.u(SHELF_H)))
        // (Its other rows are out of sight by themselves: fadeRows.)
        Hall(root, dims = false)

        // "Açılan afiş" (Keşfet's own): the poster the remote rests on opens wide and plays its trailer.
        opener = OpenPoster(this, ui, rowsBox, prefs, heroTrailer.web)

        edgeTab = edgeHandle()
        content.addView(edgeTab, ui.fl(ui.u(34), ui.u(96), Gravity.START or Gravity.TOP).apply { topMargin = ui.u(440) })

        ambient = ambientBlock()
        frame.addView(ambient, ui.fl(m, m))

        hint = ui.text("", 21, C.TEXT, 500)
        hint.background = ui.round(Color.parseColor("#D91C1C1F"), 28, 1)
        hint.setPadding(ui.u(30), ui.u(14), ui.u(30), ui.u(14))
        hint.visibility = View.GONE
        val hlp = ui.fl(w, w, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        hlp.topMargin = ui.u(56)
        frame.addView(hint, hlp)

        setContentView(frame)
        // The page paints its own black: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        builtBig = prefs.textSize
        heroStart = prefs.heroTurn
        prefs.heroTurn = heroStart + 1
        saverLite = prefs.lite || Guard.fragile(this, "MainActivity")
        Fx.lite = saverLite || Smooth.slow(this, "MainActivity")
        Sound.attach(this)
        watchNetwork()
        val leaves = openStartApp()
        val starts = Opening.due && savedInstanceState == null && !leaves && prefs.setupDone
        Opening.due = false
        if (starts) return open()

        content.alpha = 0f
        // Quick: the home screen is there at once (it took 0,9 s to show in full).
        content.animate().alpha(1f).setDuration(300)
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    private var opening: Opening? = null

    /** LeXia's mark in the middle, then the home screen around it ([Opening]). */
    private fun open() {
        handler.removeCallbacks(greetingAway)
        greetingBox.animate().cancel()
        greetingBox.visibility = View.INVISIBLE
        topMenu.brand.animate().cancel()
        val up = ui.uf(26)
        val fixed = ArrayList<Opening.Part>()
        for (i in 0 until topMenu.tabs.childCount) fixed.add(Opening.Part(topMenu.tabs.getChildAt(i), 0.98f + i * 0.035f, -ui.uf(14)))
        for (i in 0 until topMenu.tools.childCount) fixed.add(Opening.Part(topMenu.tools.getChildAt(i), 1.1f + i * 0.035f, -ui.uf(14)))
        (topBarView as ViewGroup).let { b -> for (i in 0 until b.childCount) if (b.getChildAt(i) !== topMenu.view) fixed.add(Opening.Part(b.getChildAt(i), 1.2f, 0f)) }
        fixed.add(Opening.Part(hero, 1.24f, up))
        if (prefs.showPicks) fixed.add(Opening.Part(strip.view, 1.3f, up))
        for (i in 0 until quick.childCount) fixed.add(Opening.Part(quick.getChildAt(i), 1.28f + i * 0.035f, ui.uf(34)))
        fixed.add(Opening.Part(edgeTab, 1.2f, 0f))
        val o = Opening(this, ui, topMenu.brand, ready = { front != null }, picture = stage, parts = {
            // The first row's heading and its cards (the row itself is the level's to fade).
            val row = (0 until root.childCount).map { root.getChildAt(it) }.firstOrNull { it is ViewGroup && it !== quick && it.visibility == View.VISIBLE && it.top >= quick.top + quick.height && it.top < screenH } as? ViewGroup
            if (row == null) fixed else fixed + (0 until row.childCount).map { Opening.Part(row.getChildAt(it), 1.32f, ui.uf(34)) }
        }) {
            opening = null
            // The greeting takes the mark's place a while later.
            handler.postDelayed(hello, 1_400L)
        }
        opening = o
        frame.addView(o, ui.fl(ui.match, ui.match))
        o.start()
    }

    private val hello = Runnable { if (!idle) sayHello() }

    /** Shows the first-run guide on a TV that isn't set up yet; a set-up TV is marked done quietly. */
    private fun maybeStartSetup() {
        if (prefs.setupDone || setupShown) return
        if (!BuildConfig.SETUP && Updater.canInstall(this) && HomeButtonService.isOn(this)) {
            prefs.setupDone = true
            return
        }
        setupShown = true
        startActivity(android.content.Intent(this, SetupActivity::class.java))
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    /** First start after the TV boots: open the chosen app, if any (true: it opens). */
    private fun openStartApp(): Boolean {
        val boot = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
        val fresh = Math.abs(boot - prefs.lastBoot) > 60000L
        prefs.lastBoot = boot
        val key = prefs.startApp
        if (!fresh || key.isEmpty()) return false
        val app = Apps.all(this).firstOrNull { it.key == key } ?: return false
        HomeButtonService.opened(app.pkg)
        handler.postDelayed({ open(Apps.launchIntent(app)) }, 800)
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        // Nothing waiting on the main thread keeps this closed screen (and its pictures) in memory.
        handler.removeCallbacksAndMessages(null)
        resumeReader.shutdownNow()
        saverKeys.unwatch(this)
        if (::heroTrailer.isInitialized) heroTrailer.release()
        if (::opener.isInitialized) opener.release()
        if (::heroStage.isInitialized) heroStage.release()
        try {
            netCallback?.let { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) }
        } catch (e: Exception) {
        }
    }

    // ---------- Layout pieces ----------

    private fun newClock(): TextClock {
        val c = TextClock(this)
        applyClock(c)
        clocks.add(c)
        return c
    }

    private fun rollingClock(size: Int, weight: Int): RollingClock {
        val c = RollingClock(this, ui, size, weight, C.TEXT, light = weight < 500)
        c.use24 = prefs.clock24
        c.warmAtNight = true
        rolling.add(c)
        return c
    }

    private fun applyClock(c: TextClock) {
        val f = if (prefs.clock24) "HH:mm" else "h:mm a"
        c.format24Hour = f
        c.format12Hour = f
    }

    private fun rowScroller(r: LinearLayout): GlideRow {
        r.clipChildren = false
        r.clipToPadding = false
        val s = GlideRow(this)
        s.isHorizontalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        s.clipChildren = false
        s.clipToPadding = false
        s.setPadding(ui.u(TopMenu.SIDE), ui.u(44), ui.u(TopMenu.SIDE), ui.u(4))
        Fx.softEdges(s, ui)
        s.addView(r)
        return s
    }

    /**
     * The menu ([TopMenu]) with the home screen's own in it: the greeting in the mark's place for a moment, the
     * bell's count, the weather and the clock; and under it, on the right, what needs a look now (an update, no
     * internet, tonight's plan).
     */
    private fun topBar(): View {
        val bar = FrameLayout(this)
        bar.clipChildren = false
        bar.clipToPadding = false
        topMenu = TopMenu(this, ui, TopMenu.HOME) { section ->
            when (section) {
                TopMenu.HOME -> focusFirst()
                TopMenu.LIBRARY -> openHistory()
                else -> openExplore(section)
            }
        }
        bar.addView(topMenu.view, ui.fl(ui.match, ui.u(TopMenu.HIGH)))

        val col = ui.vbox()
        col.gravity = Gravity.CENTER_VERTICAL
        greetingBox = col
        greeting = ui.text("", 24, C.TEXT, 800)
        greeting.includeFontPadding = false
        greeting.maxLines = 1
        greeting.ellipsize = TextUtils.TruncateAt.END
        dateText = ui.text("", 15, C.TEXT2, 600)
        dateText.includeFontPadding = false
        dateText.maxLines = 1
        dateText.ellipsize = TextUtils.TruncateAt.END
        col.addView(greeting, ui.ll(ui.match, ui.wrap))
        col.addView(dateText, ui.ll(ui.match, ui.wrap))
        // Up to the menu's first section.
        topMenu.view.addView(col, ui.fl(ui.u(440), ui.match, Gravity.START or Gravity.CENTER_VERTICAL))

        // ---- What needs a look, under the menu ----
        val notes = ui.hbox()
        notes.clipChildren = false
        // The bar's notes as dark glass capsules with a coloured dot (lime: a plan or a new episode,
        // blue: the Home button); chosen, white with dark words.
        remindPill = barCapsule("", C.LIME)
        remindPill.visibility = View.GONE
        notes.addView(remindPill)

        // Until the Home button opens LeXia: a quiet reminder for the first five days.
        homePill = barCapsule("Ana Sayfa tuşunu ayarla", Color.parseColor("#4FA0FF"))
        homePill.visibility = View.GONE
        homePill.isLongClickable = true
        homePill.setOnClickListener { HomeGuide.open(this) }
        homePill.setOnLongClickListener {
            Dialogs.confirm(this, "Hatırlatma kapansın mı?", "İstediğin zaman Ayarlar › Açılış ve kumanda'dan ayarlayabilirsin.") {
                prefs.homeNudgeOff = true
                refreshHomeNudge()
            }
            true
        }
        notes.addView(homePill)

        // An update waiting. Its light goes past its own edge.
        updateCapsule = UpdateCapsule(ui)
        updateCapsule.view.setOnClickListener { startUpdate() }
        notes.addView(updateCapsule.view)

        // "1 saat içinde yağmur": only when the weather is about to change.
        weatherNote = ui.text("", 18, C.TEXT2, 600)
        weatherNote.visibility = View.GONE
        weatherNote.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(170, 0, 0, 0))
        notes.addView(weatherNote)
        bar.addView(notes, ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END).apply { topMargin = ui.u(TopMenu.HIGH + 18) })

        // ---- The buttons, the weather, the clock ----
        topMenu.tool(R.drawable.ic_search, "Ara") { idleOff(); SearchAll.ask(this, picks) }
        bell = topMenu.tool(R.drawable.ic_bell, "Bildirimler") { openNotices() }
        // How many new notices.
        bellDot = ui.text("", 13, C.ON_LIME, 800)
        bellDot.gravity = Gravity.CENTER
        bellDot.includeFontPadding = false
        bellDot.minWidth = ui.u(22)
        bellDot.setPadding(ui.u(5), 0, ui.u(5), 0)
        bellDot.background = ui.round(C.LIME, 11)
        bellDot.visibility = View.GONE
        bell.addView(bellDot, ui.fl(ui.wrap, ui.u(22), Gravity.TOP or Gravity.END).apply { setMargins(0, ui.u(4), ui.u(4), 0) })
        gear = topMenu.tool(R.drawable.ic_gear, "Ayarlar") { openPanel() }
        // No internet: the network button shows (it opens the TV's network settings); online it is not needed.
        val net = topMenu.tool(R.drawable.ic_wifi, "Ağ ayarları") { SystemSettings.open(this, SystemSettings.Screen.NETWORK) }
        netImg = net.getChildAt(0) as ImageView
        net.visibility = View.GONE
        netButton = net

        weatherBox = ui.hbox()
        weatherBox.visibility = View.GONE
        weatherIcon = ImageView(this)
        weatherIcon.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        weatherBox.addView(weatherIcon, ui.ll(ui.u(28), ui.u(28)))
        tempView = ui.text("", 22, C.TEXT, 700)
        weatherBox.addView(tempView, ui.ll(ui.wrap, ui.wrap, left = 7))
        topMenu.tools.addView(weatherBox, ui.ll(ui.wrap, ui.wrap, left = 14))
        barClock = rollingClock(27, 700)
        topMenu.tools.addView(barClock, ui.ll(ui.wrap, ui.wrap, left = 18))

        bar.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            // The trailer behind the film plays only while the film's buttons are chosen: moving to the
            // menu, a panel or the strip brings the picture back (TV, 25 Kasım: it kept playing).
            if (now != null && ::buttons.isInitialized && !isInside(now, buttons)) stopHeroTrailer()
        }
        return bar
    }

    private lateinit var greetingBox: View
    private val greetingAway = Runnable { hideGreeting() }

    /**
     * "İyi akşamlar, Mert" and the date say hello when the home screen opens (and when it wakes
     * from the screensaver), then slide up and fade away; they do not stay taking room.
     */
    private fun sayHello() {
        if (!::greetingBox.isInitialized) return
        handler.removeCallbacks(greetingAway)
        greetingBox.animate().cancel()
        greetingBox.visibility = View.VISIBLE
        greetingBox.alpha = 0f
        greetingBox.translationY = ui.uf(14)
        greetingBox.animate().alpha(1f).translationY(0f).setDuration(600).setInterpolator(DecelerateInterpolator(2f)).start()
        topMenu.brand.animate().alpha(0f).setDuration(250).start()
        handler.postDelayed(greetingAway, GREETING_MS)
    }

    private fun hideGreeting() {
        if (!::greetingBox.isInitialized) return
        greetingBox.animate().cancel()
        // LeXia's mark takes its place back.
        topMenu.brand.animate().alpha(1f).setStartDelay(350).setDuration(600).withEndAction { topMenu.brand.animate().startDelay = 0 }.start()
        greetingBox.animate().alpha(0f).translationY(-ui.uf(18)).setDuration(700)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
            .withEndAction { greetingBox.visibility = View.INVISIBLE }.start()
    }

    private lateinit var netButton: View

    /** One of the six shortcuts under the film: a glossy mark on a plate that has a breath of its colour. */
    private fun quickCard(icon: Int, name: String, tone: Int, click: () -> Unit): View {
        val card = ui.hbox()
        card.isFocusable = true
        card.isClickable = true
        card.contentDescription = name
        card.setPadding(ui.u(28), 0, ui.u(14), 0)
        val plate = ui.gradient(GradientDrawable.Orientation.TL_BR, Fx.blend(C.BUTTON, tone, 0.16f), C.BUTTON, C.BUTTON, radius = 21)
        plate.setStroke(maxOf(1, ui.u(1)), C.LINE)
        card.background = plate
        val img = ImageView(this)
        img.setImageResource(icon)
        card.addView(img, ui.ll(ui.u(50), ui.u(50)))
        val label = ui.text(name, 20, C.TEXT, 700)
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        card.addView(label, ui.ll(0, ui.wrap, left = 18, weight = 1f))
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, D.GROW_ROW, 18)
            v.foreground = if (f) HomeLook.Ring(ui, 21) else null
            // The mark turns a little toward the hand.
            Motion.to(img, Motion.GROW, if (f) 1.16f else 1f)
            img.animate().rotation(if (f && !Fx.lite) -6f else 0f).setDuration(350).start()
            if (f) {
                shiftTo(0)
                tintTo(0)
            }
        }
        card.setOnClickListener { click() }
        return card
    }

    private fun quickCards(): LinearLayout {
        val line = ui.hbox()
        line.clipChildren = false
        line.clipToPadding = false
        nightCard = quickCard(R.drawable.gem_night, "Sinema Gecesi", Color.parseColor("#A99BFF")) { idleOff(); askWhatToWatch() }
        val cards = listOf(
            nightCard,
            quickCard(R.drawable.gem_weekend, "Hafta Sonu", Color.parseColor("#FFB35C")) { idleOff(); WeekendActivity.open(this) },
            quickCard(R.drawable.gem_calendar, "Takvim", Color.parseColor("#5FE0C8")) { idleOff(); CalendarActivity.open(this) },
            quickCard(R.drawable.gem_wall, "Afiş Duvarı", Color.parseColor("#FF7AA2")) { idleOff(); PosterWallActivity.open(this, false) },
            quickCard(R.drawable.gem_new, "Yeni Gelenler", Color.parseColor("#D8FF6A")) { idleOff(); PlatformMonthActivity.open(this) },
            quickCard(R.drawable.gem_half, "Yarım Kalanlar", Color.parseColor("#D59BFF")) { openHistory("left") }
        )
        cards.forEachIndexed { i, c -> line.addView(c, ui.ll(0, ui.match, left = if (i == 0) 0 else 16, weight = 1f)) }
        return line
    }

    private fun heroBlock(): View {
        hero = ui.vbox()
        hero.clipChildren = false
        hero.clipToPadding = false
        hero.gravity = Gravity.START or Gravity.BOTTOM
        heroText = ui.vbox()
        heroText.gravity = Gravity.START
        heroText.clipChildren = false
        heroText.alpha = 0f

        // Why it is here ("GÜNÜN FİLMİ"), after LeXia's lime bars.
        tagView = ui.text("", 16, C.TEXT, 800)
        tagView.letterSpacing = 0.2f
        val bars = getDrawable(R.drawable.ic_bars)?.mutate()
        bars?.setTint(C.LIME)
        bars?.setBounds(0, 0, ui.u(27), ui.u(20))
        tagView.setCompoundDrawables(bars, null, null, null)
        tagView.compoundDrawablePadding = ui.u(14)
        logoView = ImageView(this)
        logoView.visibility = View.GONE
        titleView = ui.text("", 84, C.TEXT, 800)
        titleView.letterSpacing = -0.055f
        titleView.maxLines = 2
        titleView.ellipsize = TextUtils.TruncateAt.END
        titleView.maxWidth = ui.u(680)
        titleView.setLineSpacing(0f, 0.95f)

        val metaRow = ui.hbox()
        metaRow.gravity = Gravity.CENTER_VERTICAL
        badge = ui.hbox()
        badge.gravity = Gravity.CENTER_VERTICAL
        val star = ImageView(this)
        star.setImageResource(R.drawable.ic_star)
        star.setColorFilter(C.LIME)
        badge.addView(star, ui.ll(ui.u(18), ui.u(18)))
        imdbScore = ui.text("", 20, C.LIME, 800)
        badge.addView(imdbScore, ui.ll(ui.wrap, ui.wrap, left = 7, right = 18))
        // Kept up to date, no longer shown: the line is the score and the facts only (simpler).
        whereView = ui.whereBadge()
        whereView.visibility = View.GONE
        metaRow.addView(badge)
        certView = ui.certBadge()
        metaView = ui.text("", 20, C.TEXT, 700)
        metaView.maxLines = 1
        metaRow.addView(metaView)
        // Two or three lines of its story, in whole sentences.
        taglineView = ui.text("", 22, Color.argb(225, 255, 255, 255), 500)
        taglineView.maxWidth = ui.u(STORY_W)
        taglineView.maxLines = 3
        taglineView.ellipsize = TextUtils.TruncateAt.END
        taglineView.setLineSpacing(0f, 1.22f)
        taglineView.setShadowLayer(ui.uf(12), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))

        whyView = ui.text("", 25, C.TEXT, 500)
        whyView.maxWidth = ui.u(900)
        descView = ui.text("", 20, C.TEXT3, 400)
        descView.maxWidth = ui.u(860)
        descView.maxLines = 2

        heroText.addView(tagView)
        heroText.addView(logoView, ui.ll(ui.wrap, ui.wrap, top = 22))
        heroText.addView(titleView, ui.ll(ui.wrap, ui.wrap, top = 14))
        heroText.addView(metaRow, ui.ll(ui.wrap, ui.wrap, top = 22))
        heroText.addView(taglineView, ui.ll(ui.wrap, ui.wrap, top = 16))
        // First start, before any film list: soft placeholders where the film will be, not an empty screen.
        if (!java.io.File(filesDir, "pick.json").exists()) {
            val sk = skeleton()
            hero.addView(sk)
            skeletonView = sk
        }
        hero.addView(heroText)

        buttons = ui.hbox()
        buttons.clipChildren = false
        buttons.visibility = View.INVISIBLE
        // The film (or series) left half way, when it is the one on show: on from where it stopped.
        resumeBtn = ui.pill("", 64, 23, primary = true)
        resumeBtn.visibility = View.GONE
        resumeBtn.setOnClickListener { picks.getOrNull(pickIndex)?.let { resume(it) } }
        trailerBtn = ui.pill("▶   Fragmanı izle", 64, 23, primary = true)
        trailerBtn.setOnClickListener { picks.getOrNull(pickIndex)?.let { trailer(it) } }
        listBtn = ui.pill("+   Listeme ekle", 64, 23)
        listBtn.setOnClickListener { toggleList() }
        val infoBtn = ui.pill("Detaylar", 64, 23)
        infoBtn.setOnClickListener { picks.getOrNull(pickIndex)?.let { openDetail(it, null, null) } }
        val nextBtn = ui.pill("Sonraki", 64, 23)
        nextBtn.setOnClickListener { next() }
        // On screen: İzle in LeXia's lime, then Fragman, Detaylar and Listem's mark as glass capsules (HomeLook).
        // The pills above stay made (their labels are still kept up to date), not shown.
        heroPlay = HomeLook.play(ui, this, "İzle") { filmColor() }
        heroPlay.setOnClickListener { picks.getOrNull(pickIndex)?.let { playHero(it) } }
        heroTrailerRound = HomeLook.round(ui, this, "Fragman", R.drawable.ic_film) { filmColor() }
        heroTrailerRound.setOnClickListener { picks.getOrNull(pickIndex)?.let { trailer(it) } }
        val infoRound = HomeLook.round(ui, this, "Detaylar", R.drawable.ic_info) { filmColor() }
        infoRound.setOnClickListener { picks.getOrNull(pickIndex)?.let { openDetail(it, null, null) } }
        heroList = HomeLook.round(ui, this, "Listeme ekle", R.drawable.ic_bookmark) { filmColor() }
        HomeLook.markOnly(ui, heroList)
        heroList.setOnClickListener { toggleList() }
        for (b in listOf<View>(heroPlay, heroTrailerRound, infoRound, heroList)) {
            val old = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                old?.onFocusChange(v, f)
                if (f) {
                    shiftTo(0)
                    tintTo(0)
                }
            }
        }
        buttons.gravity = Gravity.CENTER_VERTICAL
        buttons.clipToPadding = false
        for (b in listOf<View>(heroPlay, heroTrailerRound, infoRound, heroList)) buttons.addView(b, ui.ll(ui.wrap, ui.u(HomeLook.CAPSULE), right = 15))
        hero.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 30))
        return hero
    }

    /** A Top 10 row: its title and a scrolling row of ranked posters. */
    private fun topBlock(title: String): Pair<LinearLayout, LinearLayout> {
        val shelf = ui.vbox()
        shelf.clipChildren = false
        shelf.visibility = View.GONE
        // (As high as its letters: in 60 the tails of "ç" and "g" were cut off.)
        shelf.addView(ui.heading(title), ui.ll(ui.wrap, ui.u(70), top = HEAD_AIR - 6))
        // All pictures start at the same height: centred, one with no line under it stood 13 px lower.
        val row = ui.posterRow()
        val sc = rowScroller(row)
        sc.setPadding(ui.u(TopMenu.SIDE), ui.u(16), ui.u(TopMenu.SIDE), ui.u(4))
        val lp = ui.ll(ui.match, ui.wrap)
        lp.leftMargin = -ui.u(TopMenu.SIDE)
        lp.rightMargin = -ui.u(TopMenu.SIDE)
        shelf.addView(sc, lp)
        return shelf to row
    }

    private fun refreshTop() {
        fillPlainRows()
        refreshForYou()
        refreshOwnRows()
        refreshNewRows()
        refreshSpecial()
        showTopRows()
    }

    /** The rows that only show a list. One that is hidden holds no posters: they cost memory and time for nothing. */
    private fun fillPlainRows() {
        val on = plainRowsOn()
        rowsDrawn = on
        fun of(id: String, films: List<Pick>) = if (id in on) films else emptyList()
        fillTop(topRow, of("top", top10), "top") { i, _ -> i + 1 }
        fillTop(tvRow, of("tv", top10tv), "tv") { i, _ -> i + 1 }
        fillTop(netflixRow, of("netflix", netflixList), "netflix") { _, p -> p.place }
        fillPosters(cinemaRow, of("cinema", cinema), "cinema") { "" }
        fillPosters(soonRow, of("soon", soon), "soon", badge = { releaseLabel(it.release) }) { countdown(it.release) }
        fillPosters(bdayRow, of("bday", bdayList).takeIf { it.size >= BDAY_MIN }.orEmpty(), "bday") { "${it.years} yaşında" }
        fillPosters(localRow, of("local", localList).filter { it.key !in skipNow }, "local") { "" }
        refreshLike("like" in on)
    }

    private fun showTopRows() {
        // A row turned on again (Ayarlar › Satırlar, the admin page): it gets its posters now.
        if (rowsDrawn != null && rowsDrawn != plainRowsOn()) {
            fillPlainRows()
            refreshGenreRows()
            return
        }
        val on = prefs.showPicks
        val hidden = prefs.hiddenRows
        // Rows the owner switched off for everyone (admin page) stay hidden too.
        fun vis(id: String, has: Boolean) = if (has && id !in hidden && !Remote.rowOff(id)) View.VISIBLE else View.GONE
        topShelf.visibility = vis("top", top10.isNotEmpty() && on)
        tvShelf.visibility = vis("tv", top10tv.isNotEmpty() && on)
        netflixShelf.visibility = vis("netflix", netflixList.isNotEmpty() && on)
        cinemaShelf.visibility = vis("cinema", cinema.isNotEmpty() && on)
        soonShelf.visibility = vis("soon", soon.isNotEmpty() && on)
        for (i in 0 until 3) genreShelves[i].visibility = vis("g${i + 1}", genreShown.size > i && on)
        // Empty Listem shows a card that says how to fill it, while there are films to add.
        shelf.visibility = vis("list", prefs.watchlist.isNotEmpty() || (on && top10.isNotEmpty()))
        localShelf.visibility = vis("local", localList.isNotEmpty() && on)
        bdayShelf.visibility = vis("bday", bdayList.size >= BDAY_MIN && on)
        specialShelf.visibility = vis("special", specialRow.childCount > 0 && on && SpecialDays.now()?.id == specialDay)
        likeShelf.visibility = vis("like", likeList.size >= 4 && on)
        forYouShelf.visibility = vis("foryou", forYou.size >= 4 && on)
        seasonShelf.visibility = vis("season", seasonRow.childCount > 0)
        followShelf.visibility = vis("follow", followRow.childCount > 0)
        mineShelf.visibility = vis("mylists", mineRow.childCount > 0)
        val own = prefs.ownRows
        for ((slot, b) in ownBlocks) b.first.visibility = vis(slot, b.second.childCount > 0 && slot in own)
        contShelf.visibility = vis("cont", contRow.childCount > 0)
        platShelf.visibility = vis("plat", platRow.childCount > 0 && on)
        platNewShelf.visibility = vis("platnew", platNewRow.childCount > 0)
        recentShelf.visibility = vis("recent", recentRow.childCount > 0)
        updateRootHeight()
        fadeRows()
    }

    private fun isInside(v: View, parent: View): Boolean {
        var x: View? = v
        while (x != null) {
            if (x === parent) return true
            x = x.parent as? View
        }
        return false
    }

    private fun isInBar(v: View): Boolean {
        var x: View? = v
        while (x != null) {
            if (x === topBarView) return true
            x = x.parent as? View
        }
        return false
    }

    /** One tile per platform with new titles today, the user's own platforms first. */
    /**
     * "Platformlara yeni gelenler": what came to the platforms you chose (all, if none), the latest
     * arrival first, with the platform and the day under each poster.
     */
    private fun refreshPlatformNew() {
        val list = streamingFirst().filter {
            !Remote.isHidden(it) && daysUntil(it.added)?.let { days -> days in -29..0 } == true
        }
            .sortedWith(compareByDescending<Pick> { it.added }.thenByDescending { it.release })
            .distinctBy { it.key }.take(24)
        val sig = list.joinToString("|") { it.key + it.provider + it.added }
        if (sig == platNewSig) return
        platNewSig = sig
        fillPosters(platNewRow, list, "platnew") { arrivedLine(it) }
        showTopRows()
    }

    /** A TMDB provider-snapshot observation, not a confirmed platform addition date. */
    private fun arrivedLine(p: Pick): String {
        val d = daysUntil(p.added)?.let { -it }?.takeIf { it >= 0 }
        val day = when (d) { null -> ""; 0 -> "bugün geldi"; 1 -> "dün geldi"; else -> "$d gün önce geldi" }
        val what = when {
            p.newSeason && day.isNotEmpty() -> "yeni sezon · $day"
            p.newSeason -> "yeni sezon"
            day.isNotEmpty() -> day
            else -> ""
        }
        return if (what.isEmpty()) p.provider else "${p.provider}  ·  $what"
    }

    private fun refreshPlatforms() {
        refreshPlatformNew()
        val pool = (platformList + allPicks + localList).distinctBy { it.key }
        val by = LinkedHashMap<String, MutableList<Pick>>()
        for (p in platformList) if (p.provider.isNotEmpty()) by.getOrPut(p.provider) { ArrayList() }.add(p)
        for (p in pool) for (name in p.where) {
            val list = by.getOrPut(name) { ArrayList() }
            if (list.none { it.key == p.key }) list.add(p)
        }
        val mineFirst = prefs.platforms
        val order = by.entries.filter { it.value.size >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, MutableList<Pick>>> { it.key in mineFirst }.thenByDescending { it.value.size })
        val sig = order.joinToString("|") { it.key + ":" + it.value.size }
        if (sig == platSig) return
        platSig = sig
        platRow.removeAllViews()
        for ((name, films) in order.take(12)) {
            val fresh = films.sortedWith(compareByDescending<Pick> { it.added }.thenByDescending { it.release })
            platRow.addView(platformTile(name, fresh))
        }
        showTopRows()
    }

    /** A platform's tile: its real logo on its own dark colour, and how many titles it brought. */
    private fun platformTile(name: String, films: List<Pick>): View {
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.contentDescription = name
        val (deep, light) = Badges.platform(name)
        // Dark enough for a red or a yellow logo; its own light comes up from the foot.
        val ground = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Fx.blend(deep, C.BUTTON, 0.55f), Fx.blend(deep, C.BUTTON, 0.35f), radius = D.CARD)
        ground.setStroke(maxOf(1, ui.u(1)), C.LINE)
        box.background = ground
        box.clipToOutline = true
        box.setTag(R.id.lexia_colour, light)
        val glow = View(this)
        glow.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.5f, 1.15f)
            gradientRadius = ui.uf(220)
            setColors(intArrayOf(Color.argb(105, Color.red(light), Color.green(light), Color.blue(light)), Color.TRANSPARENT))
        }
        box.addView(glow, ui.fl(ui.match, ui.match))
        // Its name until the logo is in, and for one that has none.
        val nameView = ui.text(name, 36, Color.WHITE, 800)
        nameView.maxLines = 1
        nameView.ellipsize = TextUtils.TruncateAt.END
        nameView.gravity = Gravity.CENTER
        box.addView(nameView, ui.fl(ui.match, ui.wrap, Gravity.CENTER).apply { setMargins(ui.u(16), 0, ui.u(16), ui.u(24)) })
        val logo = ImageView(this)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.visibility = View.GONE
        box.addView(logo, ui.fl(ui.u(210), ui.u(82), Gravity.CENTER).apply { bottomMargin = ui.u(24) })
        PlatformMark.into(this, name, logo) { nameView.visibility = View.GONE }
        val count = ui.text("${films.size} yapım", 17, Color.argb(200, 255, 255, 255), 600)
        box.addView(count, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ui.u(18) })
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 4, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.07f, 30)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            if (f) {
                shiftTo(levelOf("plat"))
                tintTo(0)
            }
        }
        box.setOnClickListener { ExploreActivity.openPlatform(this, name, films.count { it.isSeries } > films.size / 2) }
        box.isLongClickable = true
        box.setOnLongClickListener {
            rowMenu("plat", box)
            true
        }
        box.layoutParams = ui.ll(ui.u(330), ui.u(186), right = 24)
        return box
    }

    /**
     * A scene card (16:9) for "Yarım kalanlar", as Apple TV's "Sıradaki": the film's picture with a
     * thin white bar where it was left, and under it its name and what is left ("2. Sezon 5. Bölüm ·
     * 23 dk kaldı"), or that something new came ([fresh]: "YENİ BÖLÜM · 3. Sezon 16. Bölüm"). A title
     * that came without a scene picture gets it from TMDB.
     */
    private fun wideCard(p: Pick, rowId: String, fresh: SeriesMemory.Fresh? = null): View {
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, ui.match))
        if (p.backdrop.isNotEmpty()) {
            Img.load(this, "w780", p.backdrop, ui.u(WIDE_W), img)
        } else {
            Img.load(this, "w500", p.poster, ui.u(WIDE_W), img)
            Thread {
                Perf.belowScreen()
                // Asked of TMDB once: the row is drawn again after every film watched.
                val full = Preload.better(p).takeIf { it.backdrop.isNotEmpty() }
                    ?: try { TmdbDiscover.complete(p)?.also(Preload::keep) } catch (_: Exception) { null }
                val path = full?.backdrop.orEmpty()
                if (path.isNotEmpty()) runOnUiThread { if (!isFinishing) Img.load(this, "w780", path, ui.u(WIDE_W), img) }
            }.start()
        }
        val shade = View(this)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(170, 0, 0, 0), Color.TRANSPARENT)
        box.addView(shade, ui.fl(ui.match, ui.u(110), Gravity.BOTTOM))
        val state = WatchMarks.of(playback, p)
        // Where it was left: a thin lime bar along the picture's foot.
        state?.fraction?.let { fraction ->
            val track = FrameLayout(this)
            track.background = ui.round(Color.argb(90, 255, 255, 255), 3)
            val fill = View(this)
            fill.background = ui.round(C.LIME, 3)
            track.addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
            track.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
                val w = ((r - l) * fraction).toInt().coerceAtLeast(ui.u(6))
                if (fill.layoutParams.width != w) fill.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val tlp = ui.fl(ui.match, ui.u(6), Gravity.BOTTOM)
            tlp.setMargins(ui.u(22), 0, ui.u(22), ui.u(20))
            box.addView(track, tlp)
        }
        val fx = Fx.decorate(ui, box, D.CARD)
        val name = ui.text(p.title, 24, C.TEXT2, 700)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        // Where it goes on, and beside it the Turkish sound or subtitles as a small badge ("TR DUBLAJ";
        // 17 Aralık), from the source it last played from. No picture quality on the home screen.
        val text = ui.text("", 19, C.TEXT3, 500)
        text.text = if (fresh == null) continueLine(p, state) else SpannableString("${fresh.label}  ·  ${fresh.next.season}. Sezon ${fresh.next.number}. Bölüm").apply {
            setSpan(ForegroundColorSpan(C.LIME), 0, fresh.label.length, 0)
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, fresh.label.length, 0)
        }
        text.maxLines = 1
        text.ellipsize = TextUtils.TruncateAt.END
        val info = LinearLayout(this)
        info.orientation = LinearLayout.HORIZONTAL
        info.gravity = Gravity.CENTER_VERTICAL
        info.addView(text, LinearLayout.LayoutParams(0, ui.wrap).apply { weight = 1f })
        fun showBadges(badges: List<QualityBadges.Badge>) {
            if (badges.isEmpty() || info.childCount > 1) return
            if (text.text.isEmpty()) text.visibility = View.GONE
            (text.layoutParams as LinearLayout.LayoutParams).apply { width = ui.wrap; weight = 0f }
            info.addView(QualityBadges(this, ui, badges, ui.uf(1), 18f, gap = 16f),
                LinearLayout.LayoutParams(0, ui.wrap).apply { weight = 1f; if (text.text.isNotEmpty()) leftMargin = ui.u(16) })
        }
        // The last source is a file read + JSON: off the main thread. Read once per source and kept,
        // so the home screen built again draws it at once (no badge popping in at every return).
        val last = playback.last(p.key)
        val seen = "$last#${SourceMemory.playedChanges}"
        val known = resumeBadges[seen]
        if (known != null) showBadges(known)
        else if (last.isNotBlank()) resumeReader.execute {
            val badges = resumeWith(last, p.turkishMade)
            resumeBadges[seen] = badges
            if (badges.isNotEmpty()) runOnUiThread { if (!isFinishing && !isDestroyed) showBadges(badges) }
        }
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.045f, 30)
            fx(f)
            name.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) {
                shiftTo(levelOf(rowId))
                tintTo(0)
                opener.rest(v, p, OpenPoster.Wide(box, words = emptyList()))
            } else opener.leave(v)
        }
        box.setTag(R.id.lexia_pick, p)
        box.setOnClickListener { openDetail(p, box, img) }
        box.isLongClickable = true
        box.setOnLongClickListener {
            rowMenu(rowId, box)
            true
        }
        col.addView(box, ui.ll(ui.u(WIDE_W), ui.u(WIDE_W * 9 / 16)))
        col.addView(name, ui.ll(ui.u(WIDE_W), ui.wrap, top = 16))
        col.addView(info, ui.ll(ui.u(WIDE_W), ui.wrap, top = 4))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        return col
    }

    private val sourceMemory by lazy { SourceMemory(this) }

    /** Reads the Devam et cards' last sources (one at a time, off the main thread). */
    private val resumeReader = Workers.single()
    /** What [resumeWith] found, by the played key and [SourceMemory.playedChanges] (a new source played is read again). */
    private val resumeBadges = java.util.concurrent.ConcurrentHashMap<String, List<QualityBadges.Badge>>()

    /** "TR DUBLAJ" / "TR ALTYAZI": how the source [last] was played from sounds; empty when none is known. */
    private fun resumeWith(last: String, turkishMade: Boolean): List<QualityBadges.Badge> {
        val s = try { sourceMemory.lastPlayed(last) } catch (e: Exception) { null } ?: return emptyList()
        // No picture quality on the home screen (TV, 17 Aralık): only the Turkish sound or subtitles.
        return listOfNotNull(QualityBadges.turkish(s.tags.turkish == "Dublaj" && !turkishMade, s.tags.turkish == "Altyazılı"))
    }

    /** "2. Sezon 5. Bölüm · 23 dk kaldı", "1 sa 12 dk kaldı", "Sıradaki · 2. Sezon 6. Bölüm". */
    private fun continueLine(p: Pick, state: WatchMarks.State?): String {
        val last = playback.last(p.key)
        val m = Regex(":(\\d{1,9}):(\\d{1,9})$").find(last)
        val left = (playback.durationMs(last) - playback.resumePositionMs(last)).takeIf { state?.fraction != null && it > 0 }
        val leftText = left?.let {
            "${lengthText(((it + 59_999) / 60_000).toInt())} kaldı"
        }
        if (p.isSeries && m != null) {
            val again = SeriesMemory(playback).again(p)
            if (state?.fraction == null) {
                val next = (if (playback.isFinished(last)) WatchMarks.next(playback, p, last) else last)?.let { Regex(":(\\d{1,9}):(\\d{1,9})$").find(it) }
                if (next != null) return "${if (again) "Yeniden izliyorsun" else "Sıradaki"}  ·  ${next.groupValues[1]}. Sezon ${next.groupValues[2]}. Bölüm"
            }
            // A second round: said in place of the minutes, which the bar shows.
            return listOfNotNull("Yeniden izliyorsun".takeIf { again }, "${m.groupValues[1]}. Sezon ${m.groupValues[2]}. Bölüm", leftText.takeIf { !again })
                .joinToString("  ·  ")
        }
        return leftText ?: listOf(p.year, p.genreWords(1)).filter { it.isNotBlank() }.joinToString("  ·  ")
    }

    private fun shelfOf(id: String): Pair<View, Int> = when (id) {
        "top" -> topShelf to ui.u(POSTER_H)
        "tv" -> tvShelf to ui.u(POSTER_H)
        "netflix" -> netflixShelf to ui.u(POSTER_H)
        "cinema" -> cinemaShelf to ui.u(POSTER_H)
        "soon" -> soonShelf to ui.u(POSTER_H)
        "g1" -> genreShelves[0] to ui.u(POSTER_H)
        "g2" -> genreShelves[1] to ui.u(POSTER_H)
        "g3" -> genreShelves[2] to ui.u(POSTER_H)
        "local" -> localShelf to ui.u(POSTER_H)
        "bday" -> bdayShelf to ui.u(POSTER_H)
        "special" -> specialShelf to ui.u(POSTER_H)
        "like" -> likeShelf to ui.u(POSTER_H)
        "foryou" -> forYouShelf to ui.u(POSTER_H)
        "season" -> seasonShelf to ui.u(POSTER_H)
        "follow" -> followShelf to ui.u(POSTER_H)
        "mylists" -> mineShelf to ui.u(POSTER_H)
        "own1", "own2", "own3" -> ownBlocks.getValue(id).first to ui.u(POSTER_H)
        "cont" -> contShelf to ui.u(CONT_H)
        "plat" -> platShelf to ui.u(PLAT_H)
        "platnew" -> platNewShelf to ui.u(POSTER_H)
        "recent" -> recentShelf to ui.u(POSTER_H)
        else -> shelf to ui.u(SHELF_H)
    }

    /** The rows below the apps, in the user's order, with their heights. */
    private fun rows(): List<Pair<View, Int>> = prefs.rowOrder.map { shelfOf(it) }

    /** Position of a row for [shiftTo]: 1 = first row under the apps. */
    private fun levelOf(id: String) = prefs.rowOrder.indexOf(id) + 1

    /** Puts the rows under the apps in the saved order. */
    private fun arrangeRows() {
        val order = prefs.rowOrder
        val sig = order.joinToString(",")
        if (sig == rowSig) return
        rowSig = sig
        val views = order.map { shelfOf(it).first }
        for (v in views) root.removeView(v)
        for (v in views) root.addView(v)
        if (level > 0) {
            level = -1
            shiftTo(0)
        }
    }

    private fun updateRootHeight() {
        val lp = root.layoutParams as FrameLayout.LayoutParams
        val height = screenH + start() + extraBelow(Prefs.ROWS.size)
        // The same height: the whole home is not measured again for nothing.
        if (lp.height != height) {
            lp.height = height
            root.layoutParams = lp
        }
        val r = rows()
        if (level > 0 && r[level - 1].first.visibility != View.VISIBLE) shiftTo(0)
    }

    /** Where the first row begins, under the film and the shortcuts (or the apps). */
    private fun start() = ui.u(QUICK_TOP) + if (appsSide()) ui.u(QUICK_H) else ui.u(DOCK_H - 30)

    /** How far the page goes up for the row at [target]: its heading stands right under the menu. */
    private fun rise(target: Int) = if (target <= 0) 0 else start() - ui.u(HEAD_AT - HEAD_AIR) + extraBelow(target - 1)

    /** Height of the visible rows below the apps, down to and including row [upTo]. */
    private fun extraBelow(upTo: Int): Int {
        var h = 0
        rows().forEachIndexed { i, (v, height) -> if (i < upTo && v.visibility == View.VISIBLE) h += height }
        return h
    }

    /** What a poster says about its film now: the marks on it, and in one text ([look]) whether they changed. */
    private class Face(
        val strip: String?, val left: WatchMarks.State?, val watched: Boolean, val playable: Boolean, val have: Boolean, val turkish: String,
        val listed: Boolean
    ) {
        val look = "$strip|${left?.fraction}|${left?.episode}|${left?.finished}|$watched|$playable|$have|$turkish|$listed"
    }

    private fun faceOf(p: Pick) = Face(
        strip = episodeBadge(p),
        left = WatchMarks.of(playback, p),
        watched = p.key in watchedNow,
        playable = playback.isAvailable(p.key),
        have = p.provider in mine || p.where.any { it in mine },
        turkish = TrMarks.label(this, p),
        listed = inList(p)
    )

    /** [row] with a poster for each of [films] ([badge], [line]); posters that are still right stay as they are. */
    private fun fillPosters(row: ViewGroup, films: List<Pick>, rowId: String, badge: (Pick) -> String = { "" }, line: (Pick) -> String) {
        RowFill.fill(row, films.map { p ->
            val face = faceOf(p)
            val b = badge(p)
            val l = line(p)
            RowFill.Card(p, "$b|$l|${face.look}") { posterCard(p, rowId, b, l, face) }
        })
        pictures()
    }

    /** The same for the rows with a big number on each poster. */
    private fun fillTop(row: ViewGroup, films: List<Pick>, rowId: String, rank: (Int, Pick) -> Int) {
        RowFill.fill(row, films.mapIndexed { i, p ->
            val face = faceOf(p)
            val n = rank(i, p)
            RowFill.Card(p, "$n|${face.look}") { posterCard(p, rowId, "", "", face, rank = n) }
        })
        pictures()
    }

    /** Whether [id] can be on the screen: not hidden in Ayarlar › Satırlar nor from the admin page, films on. */
    private fun rowOn(id: String, hidden: Set<String> = prefs.hiddenRows) = id !in hidden && !Remote.rowOff(id) && prefs.showPicks

    /** Which of the plain film rows were on when they were last drawn (one turned on later is drawn then). */
    private var rowsDrawn: Set<String>? = null

    private fun plainRowsOn(): Set<String> {
        val hidden = prefs.hiddenRows
        return PLAIN_ROWS.filterTo(HashSet()) { rowOn(it, hidden) }
    }

    /**
     * A poster in the rows: its score on it, its name and [line] under it. [badge]: a date in its corner;
     * [rank]: its place in a "çok izlenen" row, large at its foot. Resting on it opens it wide ([opener]).
     */
    private fun posterCard(p: Pick, rowId: String, badge: String, line: String, face: Face = faceOf(p), rank: Int = 0): View {
        val col = ui.vbox()
        col.clipChildren = false
        val poster = FrameLayout(this)
        poster.isFocusable = true
        poster.isClickable = true
        poster.background = ui.round(C.CARD, D.CARD)
        poster.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.addView(img, ui.fl(ui.match, ui.match))
        // Its picture comes when its row is near ([pictures]): the posters are large, and the TV's memory is not.
        img.setTag(R.id.lexia_load, Runnable { Img.poster(this, ui, p, ui.u(POSTER_W), img) { ok -> if (!ok) RowFill.again(col) } })
        val strip = if (badge.isEmpty()) face.strip else null
        Badges.score(ui, poster, p)
        if (badge.isNotEmpty()) Badges.tag(ui, poster, badge)
        else if (face.have && rank == 0 && face.left == null && strip == null) Badges.tag(ui, poster, "Sende var")
        strip?.let { addBadge(poster, it, episode = true) }
        WatchMarks.add(ui, poster, face.left, aboveStrip = strip != null, inset = RankMark.over(rank))
        // "TR Dublaj" / "TR Altyazı" when this TV has seen such a source for it (TrMarks); not over a "Sırada" label.
        if (rank > 0 && face.left?.episode == null) TrMarks.addBadge(ui, poster, p, aboveStrip = strip != null, aboveLine = face.left?.fraction != null, topFree = false)
        when {
            face.watched -> addWatchedMark(poster)
            face.listed -> Badges.corner(ui, poster, R.drawable.ic_bookmark_on, C.LIME)
            face.playable && rank == 0 -> Badges.corner(ui, poster, R.drawable.ic_play, C.TEXT)
        }
        val fx = Fx.decorate(ui, poster, D.CARD)
        val title = ui.text(p.title, 20, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        // Why it is in this row, where that is known ("Christopher Nolan'ın yeni filmi"); else what it is.
        val why = if (rowId == "netflix" && p.placeWeeks > 1) "${p.placeWeeks} haftadır listede" else rowWhy[rowId]?.get(p.key).orEmpty()
        val sub = ui.text(line.ifEmpty { why }.ifEmpty { Badges.facts(p) }, 17, C.TEXT2, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        poster.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.05f, 30)
            fx(f)
            if (f) {
                shiftTo(levelOf(rowId))
                tintTo(0)
                opener.rest(v, p)
            } else opener.leave(v)
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { openDetail(p, opener.open ?: poster, img) }
        poster.isLongClickable = true
        poster.setOnLongClickListener {
            opener.drop()
            rowMenu(rowId, poster)
            true
        }
        col.addView(poster, ui.ll(ui.u(POSTER_W), ui.u(POSTER_W * 3 / 2)))
        Badges.caption(ui, col, POSTER_W, title, sub, rank)
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        return col
    }

    /**
     * A series' episode strip: a coming episode ("Bugün yeni bölüm", "Yeni bölüm · Perşembe"),
     * else one that came out this week and is not started ("Yeni bölüm çıktı").
     */
    private fun episodeBadge(p: Pick): String? {
        val memory = SeriesMemory(playback)
        if (playback.isLeft(p.key)) return null
        Episodes.of(p)?.takeIf { !memory.opened(p, it) }?.let { return Episodes.badge(it) }
        return if (Episodes.recent(p)?.let { memory.opened(p, it) } == false) "Yeni bölüm çıktı" else null
    }

    private val playback by lazy { MediaPlaybackStore(this) }

    /**
     * A label on a card: dates sit in the top-left corner; a new episode is a light strip
     * across the bottom, wide enough for "Yeni bölüm · Perşembe" on a narrow poster.
     */
    private fun addBadge(card: FrameLayout, text: String, episode: Boolean = false) {
        if (text.isEmpty()) return
        val b = ui.text(text, if (episode) 16 else 15, if (episode) C.ON_LIME else C.TEXT, 800)
        b.maxLines = 1
        b.ellipsize = TextUtils.TruncateAt.END
        if (episode) {
            b.gravity = Gravity.CENTER
            b.setBackgroundColor(C.LIME)
            b.setPadding(ui.u(6), ui.u(7), ui.u(6), ui.u(7))
            card.addView(b, ui.fl(ui.match, ui.wrap, Gravity.BOTTOM))
            return
        }
        b.background = ui.round(Color.argb(200, 12, 12, 14), D.BADGE)
        b.setPadding(ui.u(10), ui.u(5), ui.u(10), ui.u(5))
        val blp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        blp.setMargins(ui.u(10), ui.u(10), ui.u(10), 0)
        card.addView(b, blp)
    }

    /** Small white check in a poster's top-right corner for films marked "İzledim". */
    private fun addWatchedMark(card: FrameLayout) {
        val box = FrameLayout(this)
        box.background = ui.round(Color.argb(235, 255, 255, 255), 16)
        val i = ImageView(this)
        i.setImageResource(R.drawable.ic_check)
        i.setColorFilter(C.INK, PorterDuff.Mode.SRC_IN)
        val pad = ui.u(5)
        i.setPadding(pad, pad, pad, pad)
        box.addView(i, ui.fl(ui.match, ui.match))
        val lp = ui.fl(ui.u(32), ui.u(32), Gravity.TOP or Gravity.END)
        lp.setMargins(0, ui.u(10), ui.u(10), 0)
        card.addView(box, lp)
    }

    /** Opens a film page: the card's picture grows and turns into it ([Passage]); from a button, the film's scene stays. */
    private fun openDetail(p: Pick, from: View?, img: ImageView?) {
        idleOff()
        // Which row it came from, for Ayarlar › Satırlar ("30 günde 5 kez"); the home never reorders itself.
        if (level > 0) prefs.rowOrder.getOrNull(level - 1)?.let { Taste.rowUsed(this, it) }
        // The row it was opened from: ◀ ▶ on the film page go along it.
        val row = DetailActivity.rowAround(from)
        Passage.open(this, p, from, img?.drawable, row)
    }

    // ---------- Bell: notices ----------

    /** [days]: something you follow that is coming (a film's release, a series' episode), days left; it goes on top. */
    /**
     * [pick]: the film or series it is about (its poster in the row, its picture on a countdown card);
     * [films]: a platform's new titles, opened in place under the row; [tag]: a card's kicker.
     * [series]: a series' own card ([SeriesMemory]), [badge] and [unit] in its corner, pink when [hot];
     * [waiting]: the episodes it is about, which may have been watched somewhere else.
     */
    /** Kinds the bell can turn off from a notice's menu, with the names Ayarlar › Bildirimler uses. */
    private val noticeKinds = mapOf(
        "new" to "Yeni bölüm çıktı", "ep" to "Yaklaşan bölümler", "rel" to "Hatırlattığın filmler",
        "soon" to "Yakında vizyonda", "plat" to "Platformlara yeni gelenler",
        "platsoon" to "Yarın platformda", "platrem" to "Platforma gelmesini beklediklerin", "now" to "Listendeki yapım platforma geldi",
        "ready" to "Artık izlenebilir", "dub" to "Türkçe dublajı çıktı", "night" to "Akşam planı", "listold" to "Listende bekleyenler",
        "paused" to "Ara verdiğin diziler", "season" to "Yeni sezon geliyor", "trailer" to "Yeni fragman çıktı",
        "eptrailer" to "Yeni bölüm fragmanı"
    )

    private fun stage(d: Int) = SeriesMemory.stage(d)

    private fun daysAhead(d: Int, what: String) = SeriesMemory.ahead(d, what)

    /** Put away; with [whole] ("Bunu gizle") a countdown is not told on its day either. */
    private fun hideNotices(which: List<Notice>, whole: Boolean = false) {
        val m = NoticeLog.read(prefs.noticeHidden)
        val now = System.currentTimeMillis()
        for (what in which.flatMap { it.about }) {
            m[what] = now
            if (whole) m["$what:0"] = now
        }
        prefs.noticeHidden = NoticeLog.write(m)
    }

    /**
     * What's worth knowing now: one thing for each series you follow ([seriesNotices]), reminded films
     * on release, films coming to cinemas in the next three days, and a new version.
     */
    private fun notices(): List<Notice> {
        val out = ArrayList<Notice>()
        Remote.activeMessage()?.let { m ->
            out.add(Notice("msg:${m.id}", R.drawable.ic_info, m.title.ifEmpty { "Duyuru" }, m.text) { showMessage(m) })
        }
        MovieNight.get(prefs)?.takeIf { it.at > System.currentTimeMillis() }?.let { plan ->
            out.add(Notice("night:${plan.at}", R.drawable.ic_moon, "Akşam planı: ${MovieNight.day(plan.at)}",
                plan.film.title + " · " + MovieNight.left(plan.at) + " kaldı", pick = plan.film) { openDetail(plan.film, null, null) })
        }
        if (!prefs.homeNudgeOff && HomeGuide.needed(this)) {
            out.add(Notice("home", R.drawable.ic_tv, "Ana Sayfa tuşu LeXia'yı açmıyor",
                "Bir kez ayarlaman yeter; adım adım göstereyim.") { HomeGuide.open(this) })
        }
        if (Updater.available) {
            out.add(Notice("upd:${Updater.latest}", R.drawable.ic_update, "Yeni sürüm hazır: #${Updater.latest}",
                "Kurmak için OK'e bas.") { startUpdate() })
        }
        // Biriktir: those series speak only once three episodes have piled up (below).
        val batching = prefs.batchSeries
        val today = todayIndex()
        val memory = SeriesMemory(playback)
        val trailers = TrailerWatch.news(this, prefs, memory)
        out.addAll(seriesNotices(memory, today, batching, trailers))
        // A new trailer of a film you wait for (TrailerWatch): it plays from the bell.
        for ((p, t) in trailers.values) {
            if (p.isSeries) continue
            out.add(Notice("trailer:${t.video}", R.drawable.ic_film, "Yeni fragman çıktı: ${p.title}",
                t.name.ifBlank { "Fragman" }, pick = p, tag = "YENİ FRAGMAN") { TrailerActivity.openNew(this, p, t.video, t.name) })
        }
        for (p in openReminders()) {
            val d = daysUntil(p.release) ?: continue
            if (d !in -3..7) continue
            val t = if (d < 0) "Vizyonda: " else daysAhead(d, "vizyonda")
            out.add(Notice("rel:${p.key}:${p.release}" + (if (d >= 0) ":${stage(d)}" else ""), R.drawable.ic_film, t + p.title,
                dayName(p.release), days = d.takeIf { it >= 0 }, pick = p, tag = "SİNEMADA", note = "Hatırlatma kurmuştun") { openDetail(p, null, null) })
        }
        // A Listem film not out yet: the week before, it comes to the top with its countdown.
        val remindedKeys = prefs.reminders.map { it.key }.toSet()
        val seenFilms = prefs.watched
        for (p in prefs.watchlist) {
            if (p.isSeries || p.key in remindedKeys || filmSeen(p)) continue
            val d = daysUntil(p.release) ?: continue
            if (d !in 0..7) continue
            out.add(Notice("rel:${p.key}:${p.release}:${stage(d)}", R.drawable.ic_film, daysAhead(d, "vizyonda") + p.title,
                dayName(p.release), days = d, pick = p, tag = "SİNEMADA", note = "Listende bekliyor") { openDetail(p, null, null) })
        }
        // New in a platform's catalog (pick.py reads every catalog daily; JustWatch is usually a day late).
        // Each title once: one read yesterday does not come again with today's, nor one the bell names by itself below.
        val hidden = NoticeLog.read(prefs.noticeHidden)
        val seen = NoticeLog.read(prefs.noticeSeenAt)
        val streaming = nowStreaming()
        val named = streaming.map { it.first.key }.toSet()
        for ((name, all) in platformNews()) {
            fun about(p: Pick) = "plat:$name:${NoticeLog.name(p)}"
            val films = all.filter { it.key !in named && about(it) !in hidden && !NoticeLog.over(listOf(about(it)), seen) }
            if (films.isEmpty()) continue
            out.add(Notice("plat:$name:" + films.map(NoticeLog::name).sorted().joinToString(",").hashCode(), R.drawable.ic_tv,
                "${TrailerActivity.locative(name)} ${films.size} yeni yapım", films.take(3).joinToString(", ") { it.title }, films = films,
                about = films.map(::about)) { showPlatformNews(name, films) })
        }
        // "Yakında" on a platform: what you asked to be reminded of, on its day (and two days after);
        // what comes tomorrow to your platforms, the day before.
        val platRemind = prefs.platReminders
        val gone = platRemind.filter { (Episodes.daysUntil(it.added) ?: -9) < -2 }
        if (gone.isNotEmpty()) prefs.platReminders = platRemind - gone.toSet()
        for (p in platRemind - gone.toSet()) {
            val d = Episodes.daysUntil(p.added) ?: continue
            if (d !in -2..1) continue
            val where = TrailerActivity.locative(p.provider)
            val t = when (d) { 1 -> "Yarın $where: "; 0 -> "Bugün $where: "; else -> "Artık $where: " }
            out.add(Notice("platrem:${p.key}:${p.added}:${stage(maxOf(d, 0))}", R.drawable.ic_tv, t + p.title,
                if (p.newSeason) "Yeni sezon" else "Yeni dizi", days = d.takeIf { it >= 0 }, pick = p,
                tag = capitals(p.provider), note = "Hatırlatma kurmuştun") { openDetail(p, null, null) })
        }
        val remindedPlat = platRemind.map { it.key }.toSet()
        for (p in PlatformMonthActivity.soon(this).filter { Episodes.daysUntil(it.added) == 1 && it.key !in remindedPlat }.distinctBy { it.key + myPlatform(it.provider) }) {
            if (!myPlatform(p.provider) || p.provider in prefs.noticePlatOff) continue
            out.add(Notice("platsoon:${NoticeLog.name(p)}:${p.added}", R.drawable.ic_tv, "Yarın ${TrailerActivity.locative(p.provider)}: ${p.title}",
                if (p.newSeason) "Yeni sezon başlıyor" else "Yeni dizi", pick = p, tag = capitals(p.provider)) { openDetail(p, null, null) })
        }
        // A saved title newly observed in a supported platform's current catalog.
        for ((p, name) in streaming) {
            if (!p.isSeries && (p.key in seenFilms || playback.isBegun(p.key))) continue
            out.add(Notice("now:${p.key}:$name", R.drawable.ic_tv, "Platforma geldi: ${p.title}",
                "Listendeki ${if (p.isSeries) "dizi" else "film"} artık ${TrailerActivity.locative(name)}", pick = p) { openNowStreaming(p, name) })
        }
        val followed = (prefs.watchlist.filter { it.isSeries } + WatchHistory(this).entries().map { it.pick }.filter { it.isSeries })
            .distinctBy { it.key }
        // Biriktir: three or more episodes out and not watched: the marathon can start.
        for (series in followed.filter { it.key in batching && !playback.isLeft(it.key) }) {
            val p = today[series.key] ?: series
            val r = Episodes.recent(p, 120) ?: continue
            if (r.season <= 0 || r.episode <= 0) continue
            val last = Regex(":(\\d{1,9}):(\\d{1,9})$").find(playback.last(p.key))
            val watched = last?.let {
                val (s, e) = it.groupValues[1].toInt() to it.groupValues[2].toInt()
                when {
                    s < r.season -> 0
                    s > r.season -> r.episode
                    playback.isFinished(playback.last(p.key)) -> e
                    else -> e - 1
                }
            } ?: 0
            val piled = r.episode - watched
            if (piled < 3) continue
            out.add(Notice("batch:${p.key}:${r.season}:${r.episode}", R.drawable.ic_tv, "$piled bölüm birikti: ${p.title}",
                "${r.season}. sezon ${watched + 1}–${r.episode}. bölümler", pick = p, tag = "BİRİKTİ",
                series = true, badge = "$piled", unit = "BÖLÜM", hot = true) {
                openDetail(p, null, null)
            })
        }
        // A Listem film whose sources were found for the first time while the TV rested: three days, or until it is begun.
        for (p in prefs.watchlist) {
            if (p.isSeries || p.key in seenFilms) continue
            val at = playback.readyAt(p.key)
            if (at <= 0L || System.currentTimeMillis() - at > 3 * 86400_000L || playback.isBegun(p.key)) continue
            out.add(Notice("ready:${p.key}", R.drawable.ic_film, "Artık izlenebilir: ${p.title}",
                "Listendeki filmin kaynağı bulundu", pick = p) { openDetail(p, null, null) })
        }
        // A Listem film whose sources had no Türkçe dublaj and now have one: three days.
        for (p in prefs.watchlist) {
            if (p.isSeries || p.key in seenFilms) continue
            val at = playback.dubAt(p.key)
            if (at <= 0L || System.currentTimeMillis() - at > 3 * 86400_000L || playback.isDone(p.key) || playback.isLeft(p.key)) continue
            out.add(Notice("dub:${p.key}", R.drawable.ic_film, "Türkçe dublajı çıktı: ${p.title}",
                "Listendeki film artık Türkçe izleniyor", pick = p) { openDetail(p, null, null) })
        }
        listNudge()?.let { out.add(it) }
        pausedSeries()?.takeIf { n -> out.none { it.series && it.pick?.key == n.pick?.key } }?.let { out.add(it) }
        val reminded = prefs.reminders.map { it.key }.toSet()
        for (p in soon.filter { it.key !in reminded && it.key !in prefs.disliked && !filmSeen(it) }.take(12)) {
            val d = daysUntil(p.release) ?: continue
            if (d !in 0..3) continue
            val t = when (d) { 0 -> "Bugün vizyonda: "; 1 -> "Yarın vizyonda: "; else -> "$d gün sonra vizyonda: " }
            out.add(Notice("soon:${NoticeLog.name(p)}:${p.release}", R.drawable.ic_film, t + p.title,
                p.genreWords(2), pick = p) { openDetail(p, null, null) })
        }
        // Kinds turned off in Ayarlar › Bildirimler; films you did not ask about when only yours are
        // wanted; what was put away in the bell; and what was read before today (an update or a plan
        // stays while it is true).
        val off = prefs.noticeOff
        val onlyMine = prefs.noticeOnlyMine
        return out.filter {
            val kind = it.id.substringBefore(':')
            kind !in off && !(onlyMine && kind == "soon") && !it.about.all { what -> what in hidden } &&
                (kind in setOf("msg", "home", "upd", "night") || !NoticeLog.over(it.about, seen))
        }
    }

    /**
     * Dizi hafızası: for each series followed, the one thing that matters now ([SeriesMemory.news]). First what
     * is usually watched at this hour of the week, then tonight's, the episodes waiting, trailers, coming days.
     */
    private fun seriesNotices(
        memory: SeriesMemory, today: Map<String, Pick>, batching: Set<String>, trailers: Map<String, Pair<Pick, TrailerWatch.Fresh>>
    ): List<Notice> {
        val listem = prefs.watchlist.filter { it.isSeries }
        val listed = listem.map { it.key }.toSet()
        val off = prefs.noticeOff
        val seen = NoticeLog.read(prefs.noticeSeenAt)
        val plays = Taste.plays(this)
        return (listem + WatchHistory(this).entries().map { it.pick }.filter { it.isSeries }).distinctBy { it.key }
            .filter { it.key !in batching }
            .mapNotNull { series ->
                val p = today[series.key]?.takeIf { it.imdbId.isNotBlank() || series.imdbId.isBlank() } ?: series
                // Turned off, or read before: the next thing about it.
                memory.news(p, series.key in listed, trailers[series.key]?.second)
                    .firstOrNull { it.kind !in off && !NoticeLog.over(listOf(NoticeLog.about(it.id)), seen) }
            }
            .sortedWith(compareBy(
                { if (SeriesMemory.habit(plays, it.pick.key) >= 2) 0 else 1 },
                { if (it.days == 0) 0 else if (it.episode.isNotEmpty()) 1 else if (it.days == null) 2 else 3 },
                { it.days ?: 0 }
            ))
            .map { n ->
                Notice(n.id, R.drawable.ic_tv, n.title, n.sub, days = n.days, pick = n.pick, tag = n.tag, series = true,
                    badge = n.badge, unit = n.unit, hot = n.episode.isNotEmpty() || (n.days ?: 9) <= 1, waiting = n.waiting,
                    quiet = n.quiet, toWatch = n.episode.isNotEmpty(), note = n.left,
                    act = if (n.episode.isNotEmpty()) "İzle" else if (n.trailer != null || n.video.isNotEmpty()) "Fragman" else "") {
                    when {
                        n.episode.isNotEmpty() -> MediaSourcePickerActivity.open(this, n.pick, resumeEpisode = n.episode)
                        n.trailer != null -> TrailerActivity.openEpisode(this, n.pick, n.trailer)
                        n.video.isNotEmpty() -> TrailerActivity.openNew(this, n.pick, n.video, n.sub)
                        else -> openDetail(n.pick, null, null)
                    }
                }
            }
    }

    /** The rows that say [waiting] was watched somewhere else: the first of them, and all: (name, line under it, episodes). */
    private fun elsewhere(waiting: List<Ep>): List<Triple<String, String, List<Ep>>> {
        val first = waiting.firstOrNull() ?: return emptyList()
        val one = Triple("Bunu başka yerde izledim", "${first.label} izlenmiş sayılır", listOf(first))
        return if (waiting.size == 1) listOf(one)
            else listOf(one, Triple("Hepsini başka yerde izledim", "Çıkan ${waiting.size} bölüm izlenmiş sayılır", waiting))
    }

    /**
     * [episodes] of [p] were watched on its channel or in another app, which LeXia cannot see: the series moves on
     * to the one after them, on every page (kullanıcı, 23 Aralık). Taken back on the series' page: "İzlenmedi yap".
     */
    private fun watchedElsewhere(p: Pick, episodes: List<Ep>) {
        val memory = SeriesMemory(playback)
        val back = playback.snapshot(p.key, *memory.keys(p, episodes).toTypedArray())
        val ids = memory.watchedElsewhere(p, episodes)
        if (ids.isEmpty()) return
        val app = applicationContext
        Thread {
            try {
                val history = WatchHistory(app)
                for (id in ids) history.finished(p, id)
            } catch (_: Throwable) {
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMarks()
                refreshContinue()
                updateBell()
            }
        }.start()
        Glass.undo(this, if (episodes.size == 1) "${episodes[0].label} izlendi sayıldı" else "${episodes.size} bölüm izlendi sayıldı") {
            back()
            Thread {
                try {
                    val history = WatchHistory(app)
                    for (id in ids) history.unfinished(p, id)
                } catch (_: Throwable) {
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    refreshMarks()
                    refreshContinue()
                    updateBell()
                }
            }.start()
        }
    }

    /** [p]'s episode of today while it is still news: not started, the series not fallen quiet. */
    private fun episodeToday(p: Pick): Episodes.Next? {
        val n = Episodes.of(p)?.takeIf { Episodes.daysUntil(it.date) == 0 } ?: return null
        val memory = SeriesMemory(playback)
        return n.takeIf { !memory.opened(p, it) && memory.place(p)?.quiet != true }
    }

    /**
     * Per platform, what came to it in the last days ([Arrivals.fresh]) and is new to the owner's platforms.
     */
    private fun platformNews(): List<Pair<String, List<Pick>>> {
        val not = prefs.disliked.keys
        return streamingFirst()
            .filter { p ->
                p.key !in not && Arrivals.fresh(p) && myPlatform(p.provider) && p.provider !in prefs.noticePlatOff
            }
            .groupBy { it.provider }
            .map { (name, films) -> name to films.distinctBy { it.key } }
    }

    /** "28 Aralık Pazartesi" */
    private fun dayName(date: String): String = try {
        SimpleDateFormat("d MMMM EEEE", tr).format(dayFormat.get()!!.parse(date)!!)
    } catch (_: Exception) { "" }

    private fun todayStr() = dayFormat.get()!!.format(java.util.Date())

    /** One date reader per thread, made once: it was made anew for every film in the date checks. */
    private val dayFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }
    }

    /** Every film in today's lists, by key, with today's facts (where it streams now). */
    private fun todayIndex(): Map<String, Pick> {
        val m = HashMap<String, Pick>()
        for (l in listOf(allPicks, platformList, top10, top10tv, cinema, soon, localList, likeList) + genrePools.map { it.second }) {
            for (p in l) if (!m.containsKey(p.key) || p.provider.isNotEmpty()) m[p.key] = p
        }
        return m
    }

    /**
     * Saved titles that gained a supported platform recently; tell the user for three days.
     */
    private fun nowStreaming(): List<Triple<Pick, String, String>> {
        val known = prefs.nowStreaming
        val saved = (prefs.watchlist + prefs.reminders).associateBy { it.key }
        val events = streamingFirst().filter {
            it.key in saved && myPlatform(it.provider) && Arrivals.fresh(it)
        }.mapNotNull { current ->
            val listed = saved[current.key] ?: return@mapNotNull null
            val previouslyKnown = PlatformCatalog.validNames(
                listOfNotNull(listed.provider.takeIf { it.isNotBlank() }) + listed.where
            )
            val platform = current.provider
            if (platform in previouslyKnown) return@mapNotNull null
            val marker = "${current.key}|$platform|${current.added}"
            Triple(current, platform, marker)
        }
        val added = events.map { it.third }.filter { it !in known }
        if (added.isNotEmpty()) prefs.nowStreaming = (known + added).toList().takeLast(120).toSet()
        return events.map { (pick, name, marker) ->
            Triple(pick, name, marker.substringAfterLast('|'))
        }
    }

    /** Opens the platform's app when it is on this TV, else the film's page. */
    private fun openNowStreaming(p: Pick, name: String) {
        val app = Apps.forPlatform(this, name)
        if (app != null) launch(app) else openDetail(p, null, null)
    }

    /** From Friday evening to Sunday: a film waiting in Listem for two weeks or more, once a week. */
    private fun listNudge(): Notice? {
        val c = Calendar.getInstance()
        val dow = c.get(Calendar.DAY_OF_WEEK)
        val weekend = (dow == Calendar.FRIDAY && c.get(Calendar.HOUR_OF_DAY) >= 17) || dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
        if (!weekend) return null
        val added = prefs.listAdded
        val now = System.currentTimeMillis()
        val not = prefs.disliked.keys
        val old = prefs.watchlist.filter { it.key !in watchedNow && it.key !in not && playback.last(it.key).isBlank() }
            .mapNotNull { p -> added[p.key]?.let { p to (now - it) / (7 * 86400_000L) } }
            .filter { it.second >= 2 }.maxByOrNull { it.second } ?: return null
        val (p, weeks) = old
        c.firstDayOfWeek = Calendar.MONDAY
        val week = "${c.get(Calendar.YEAR)}-${c.get(Calendar.WEEK_OF_YEAR)}"
        return Notice("listold:$week", R.drawable.ic_list, "Listende $weeks haftadır bekliyor: ${p.title}",
            // What it is, to choose by.
            listOfNotNull(
                p.genreWords(1).ifEmpty { null }, p.runtime.takeIf { it > 0 }?.let { lengthText(it) },
                p.imdb.takeIf { it > 0 }?.let { String.format(tr, "IMDb %.1f", it) }
            ).joinToString("  ·  "), pick = p) { openDetail(p, null, null) }
    }

    /**
     * A series left half way and not touched for two weeks to three months: the one played last,
     * once a month (it is a reminder, the series stays in "Yarım kalanlar").
     */
    private fun pausedSeries(): Notice? {
        val now = System.currentTimeMillis()
        val memory = SeriesMemory(playback)
        val e = WatchHistory(this).entries().firstOrNull { e ->
            val age = now - e.playedAt
            e.pick.isSeries && !Remote.isHidden(e.pick) && !playback.isLeft(e.pick.key) && age in 14 * 86400_000L..90 * 86400_000L &&
                // The series took the break, not the owner.
                WatchMarks.of(playback, e.pick)?.episode != null && !memory.wasUpToDate(e.pick)
        } ?: return null
        val p = e.pick
        val ep = WatchMarks.of(playback, p)?.episode ?: return null
        val weeks = (now - e.playedAt) / (7 * 86400_000L)
        val c = Calendar.getInstance()
        val month = "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH)}"
        val (s, b) = Regex("S(\\d+) · B(\\d+)").find(ep)?.destructured ?: return null
        return Notice("paused:${p.key}:$month", R.drawable.ic_tv, "$weeks haftadır ara verdin: ${p.title}",
            "$s. sezon $b. bölümde kaldın", pick = p) { openDetail(p, null, null) }
    }

    // ---------- Kararsız ----------

    private val undecidedCheck = Runnable { maybeUndecided() }
    private var undecidedShownAt = 0L

    /**
     * Five minutes of looking at pages and trailers and nothing played: three films to choose from,
     * two that fit the owner best and one out of the bubble. Once an evening (six hours).
     */
    private fun maybeUndecided() {
        if (!Taste.undecided() || System.currentTimeMillis() - undecidedShownAt < 6 * 60 * 60 * 1000L) return
        // Left unanswered, LeXia waits longer before asking again (6 h, 12 h, a day… up to a week).
        if (!Taste.mayNudge(this, "undecided", 6 * 60 * 60 * 1000L)) return
        if (idle || menu != null || updateWall != null || morning != null || !hasWindowFocus()) return
        val taste = Taste.cached(this)
        val tired = Taste.fatigue(this)
        // One film once: Listem's copy and the day's list's may carry different pictures (their key),
        // so the TMDB id (else name and year) decides (TV photo, 2 Aralık: Odyssey twice).
        val pool = oneEach(prefs.watchlist + allPicks)
            .filter { !it.isSeries && it.poster.isNotEmpty() && it.key !in skipNow && !playback.isDone(it.key) && Surprise.watchable(it) && !Remote.isHidden(it) }
            .filter { p -> p.genres.none { it in taste.disliked } }
        if (pool.size < 3) return
        val best = pool.sortedByDescending { taste.fit(it) * tired(it.key) * ((if (it.imdb > 0) it.imdb else 6.5) - 5.0) }
        val other = Taste.outside(pool, taste).firstOrNull { o -> oneEach(best.take(2) + o).size == 3 }
        val three = if (other != null) best.take(2) + other else best.take(3)
        undecidedShownAt = System.currentTimeMillis()
        // The taste notes are written off the main thread: this opens on a key press.
        val app = applicationContext
        val keys = three.map { it.key }
        val exploreKey = other?.key
        Perf.later("undecided-notes") {
            Taste.nudged(app, "undecided")
            keys.forEach { Taste.offered(app, it) }
            if (exploreKey != null) Taste.exploreShown(app, exploreKey)
        }
        val rows = three.map { p ->
            val bits = listOfNotNull(p.year.take(4).ifEmpty { null }, p.genreWords(1).ifEmpty { null }, p.imdb.takeIf { it > 0 }?.let { String.format(tr, "IMDb %.1f", it) })
            p.title to (if (p === other) "Alıştığından farklı · " else "") + bits.joinToString(" · ")
        }
        Dialogs.list(this, "Kararsız görünüyorsun", rows, subtitle = "Bu üçünden birini deneyebilirsin", icon = R.drawable.ic_film) { i ->
            Taste.nudgeUsed(this, "undecided")
            three.getOrNull(i)?.let { openDetail(it, null, null) }
        }
    }

    // ---------- Günaydın ----------

    private val morningCheck = Runnable { maybeMorning() }

    /** The morning card: once a day, on the first start between 5 and 12, when nothing else is on screen. */
    private fun maybeMorning() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val today = todayStr()
        if (h !in 5..11 || !prefs.morningCard || prefs.morningSeen == today || !prefs.setupDone) return
        if (idle || menu != null || updateWall != null || morning != null || !hasWindowFocus()) return
        if (savedPicks == null && allPicks.isEmpty()) {
            // The film list is not here yet; try again in a moment.
            handler.postDelayed(morningCheck, 4000L)
            return
        }
        prefs.morningSeen = today
        showMorning()
    }

    private fun showMorning() {
        val lines = ArrayList<Pair<Int, String>>()
        if (prefs.weather && tempView.text.isNotEmpty()) {
            lines.add((if (Fx.weatherIcon != 0) Fx.weatherIcon else R.drawable.ic_sun) to "Dışarıda ${tempView.text}" +
                (if (weatherCode in 51..99) ", şemsiyeni unutma" else ""))
        }
        for (p in prefs.watchlist) {
            if (episodeToday(p) != null) lines.add(R.drawable.ic_tv to "Bugün yeni bölüm: ${p.title}")
        }
        val out = soon.filter { daysUntil(it.release) == 0 }.map { it.title } +
            openReminders().filter { daysUntil(it.release) == 0 }.map { it.title }
        if (out.isNotEmpty()) lines.add(R.drawable.ic_film to "Bugün vizyonda: " + out.distinct().take(3).joinToString(", "))
        MovieNight.get(prefs)?.takeIf { it.at > System.currentTimeMillis() && MovieNight.day(it.at).startsWith("Bu akşam") }?.let {
            lines.add(R.drawable.ic_moon to "Akşam planı ${MovieNight.time(it.at)}: ${it.film.title}")
        }
        val plat = appNews.values.firstOrNull()
        if (plat != null) lines.add(R.drawable.ic_tv to "${TrailerActivity.locative(plat.first)} ${plat.second.size} yeni yapım")
        if (lines.isEmpty()) lines.add(R.drawable.ic_film to "Günün filmi hazır: ${picks.firstOrNull()?.title ?: "aşağıda"}")

        val card = ui.vbox()
        card.setPadding(ui.u(48), ui.u(40), ui.u(56), ui.u(40))
        card.background = ui.round(C.SURFACE, D.PANEL, 1, C.LINE)
        card.elevation = ui.uf(40)
        val name = prefs.name.trim()
        card.addView(ui.heading(if (name.isEmpty()) "Günaydın" else "Günaydın, $name", 46))
        val date = java.text.SimpleDateFormat("d MMMM EEEE", tr).format(java.util.Date())
        card.addView(ui.text(date, 21, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, top = 6))
        for ((icon, text) in lines.take(5)) {
            val row = ui.hbox()
            val i = ImageView(this)
            i.setImageResource(icon)
            i.setColorFilter(C.LIME, PorterDuff.Mode.SRC_IN)
            row.addView(i, ui.ll(ui.u(30), ui.u(30)))
            val t = ui.text(text, 23, C.TEXT, 500)
            t.maxLines = 1
            t.ellipsize = TextUtils.TruncateAt.END
            row.addView(t, ui.ll(ui.wrap, ui.wrap, left = 18))
            card.addView(row, ui.ll(ui.wrap, ui.wrap, top = 22))
        }
        val tip = ui.text("Kapatmak için bir tuşa bas", 17, C.TEXT3, 500)
        card.addView(tip, ui.ll(ui.wrap, ui.wrap, top = 26))
        val lp = ui.fl(ui.u(900), ui.wrap, Gravity.CENTER)
        frame.addView(card, lp)
        morning = card
        card.alpha = 0f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.translationY = ui.uf(20)
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(D.SLOW)
            .setInterpolator(DecelerateInterpolator(2f)).start()
        handler.postDelayed({ hideMorning() }, 9000L)
    }

    private fun hideMorning() {
        val c = morning ?: return
        morning = null
        c.animate().alpha(0f).translationY(-ui.uf(16)).setDuration(D.MED).withEndAction { frame.removeView(c) }.start()
    }

    // ---------- The owner's remote settings ----------

    private var updateWall: FrameLayout? = null

    /** Applies remote.json: bell on/off, genre rows, the message (once), and the update wall. */
    private fun applyRemote() {
        if (isFinishing) return
        bell.visibility = if (Remote.isOff("bell")) View.GONE else View.VISIBLE
        if (::nightCard.isInitialized) nightCard.visibility = if (Remote.isOff("surprise")) View.GONE else View.VISIBLE
        refreshGenreRows()
        showTopRows()
        updateBell()
        if (Remote.mustUpdate()) {
            showUpdateWall()
            return
        }
        hideUpdateWall()
        val m = Remote.activeMessage() ?: return
        if (prefs.remoteSeen == m.id) return
        // Shown once, when the home screen is really in front.
        handler.postDelayed({
            if (!isFinishing && !idle && hasWindowFocus() && prefs.remoteSeen != m.id) {
                prefs.remoteSeen = m.id
                showMessage(m)
            }
        }, 2500)
    }

    private fun showMessage(m: Remote.Message) = Dialogs.message(this, m.title.ifEmpty { "Duyuru" }, m.text.trim())

    /**
     * This version is older than the owner allows: a full screen asks to update; the rest of the
     * home screen stays out of reach until it is done.
     */
    private fun showUpdateWall() {
        if (updateWall != null) return
        idleOff()
        val wall = FrameLayout(this)
        PageLook.back(ui, wall)
        wall.isClickable = true
        wall.clipChildren = false // the button grows past its column
        val col = ui.vbox()
        col.gravity = Gravity.CENTER_HORIZONTAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.ic_launcher)
        col.addView(logo, ui.ll(ui.u(150), ui.u(150)))
        col.addView(ui.text("Güncelleme gerekli", 52, C.TEXT, 700), ui.ll(ui.wrap, ui.wrap, top = 40))
        val body = ui.text(
            "Bu sürüm artık desteklenmiyor. Devam etmek için LeXia'nın son sürümünü kur; ayarların ve Listem aynen kalır.",
            25, C.TEXT2, 400
        )
        body.gravity = Gravity.CENTER
        body.maxWidth = ui.u(900)
        body.setLineSpacing(0f, 1.25f)
        col.addView(body, ui.ll(ui.wrap, ui.wrap, top = 18))
        val btn = ui.pill("Şimdi güncelle", 64, 23, primary = true)
        (btn.layoutParams as LinearLayout.LayoutParams).rightMargin = 0
        btn.setOnClickListener {
            val go = {
                if (Updater.available) Updater.install(this) { btn.text = it } else btn.text = "Yeni sürüm bulunamadı · Tekrar dene"
            }
            if (Updater.available) go() else {
                btn.text = "Denetleniyor…"
                Updater.check(this) { go() }
            }
        }
        col.addView(btn, ui.ll(ui.wrap, ui.u(64), top = 44))
        wall.addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER))
        frame.addView(wall, ui.fl(ui.match, ui.match))
        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        updateWall = wall
        btn.requestFocus()
    }

    private fun hideUpdateWall() {
        val w = updateWall ?: return
        frame.removeView(w)
        updateWall = null
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        focusFirst()
    }

    /** Pink dot on the bell while there is something not seen yet. */
    /**
     * The bell's count. The notices are gathered off the main thread: the watch history, the
     * platform lists and the TV's apps were read at every return to the home screen and made the
     * way back stutter (TV, 14 Aralık).
     */
    private fun updateBell() {
        if (!::bellDot.isInitialized) return
        val started = Perf.later("bell") {
            val list = try { notices() } catch (_: Throwable) { null } ?: return@later
            runOnUiThread { if (!isFinishing && !isDestroyed) showBell(list) }
        }
        if (!started) {
            // One is being gathered: once more after it, so the newest change is counted.
            handler.removeCallbacks(bellAgain)
            handler.postDelayed(bellAgain, 600L)
        }
    }

    private val bellAgain = Runnable { if (!isFinishing) updateBell() }

    /** The bell's marks go by the titles' names from 342 on; the ones made before it are read under them once ([NoticeLog.renamed]). */
    private var noticesNamed = false

    private fun nameNotices(): Boolean {
        if (noticesNamed || platformList.isEmpty()) return false
        noticesNamed = true
        val picks = platformList + soon
        val seen = NoticeLog.renamed(prefs.noticeSeenAt, picks)?.also { prefs.noticeSeenAt = it }
        val hidden = NoticeLog.renamed(prefs.noticeHidden, picks)?.also { prefs.noticeHidden = it }
        val told = NoticeLog.renamed(prefs.noticeToldAt, picks)?.also { prefs.noticeToldAt = it }
        return seen != null || hidden != null || told != null
    }

    private fun showBell(list: List<Notice>) {
        // Gathered under the old marks: once more.
        if (nameNotices()) return updateBell()
        bellList = list
        val open = bellPanel?.takeIf { it.layer === menu }
        if (open == null) bellPanel = null else open.take(list)
        val seen = NoticeLog.read(prefs.noticeSeenAt)
        val unread = list.filter { it.isNew(seen) }
        val count = unread.size
        announce(unread)
        bellDot.text = if (count > 9) "9+" else count.toString()
        bellDot.visibility = if (count > 0) View.VISIBLE else View.GONE
    }

    /**
     * Cam bildirim kapsülü: an unread notice not announced before slides down once at the top ("Türkçe dublajı
     * çıktı: …"), one after the other and never again for the same thing ([NoticeLog]). Of many the first two by
     * name, then how many more there are.
     */
    private fun announce(unread: List<Notice>) {
        if (unread.isEmpty() || menu != null || !hasWindowFocus() || NoticeCapsule.telling) return
        val told = NoticeLog.read(prefs.noticeToldAt).keys + prefs.noticesTold.map(NoticeLog::about)
        val fresh = unread.filter { n -> n.about.any { it !in told } && n.drops }
        fun tell(icon: Int, words: Pair<String, String>, pick: Pick?, of: List<Notice>) = NoticeCapsule.say(this, NoticeCapsule.Word(icon, words.first, words.second, pick) {
            val now = System.currentTimeMillis()
            prefs.noticeToldAt = NoticeLog.write(NoticeLog.read(prefs.noticeToldAt) + of.flatMap { it.about }.associateWith { now })
        }, clear = topMenu.tools)
        val named = if (fresh.size > 3) fresh.take(2) else fresh
        for (n in named) tell(n.icon, n.said, n.pick ?: n.films.firstOrNull(), listOf(n))
        val more = fresh.drop(named.size)
        if (more.isNotEmpty()) tell(R.drawable.ic_bell, "${more.size} yeni haber daha var" to "Hepsi zilin içinde", null, more)
    }

    /** The list the bell counted last: it opens with this at once. */
    private var bellList: List<Notice>? = null
    private var bellPanel: BellPanel? = null

    private fun openNotices() {
        if (menu != null) return
        NoticeCapsule.off()
        val panel = BellPanel(this, ui, prefs, bellList ?: notices(), object : BellPanel.Host {
            override fun leave(then: () -> Unit) {
                closeMenu(false)
                idleOff()
                then()
            }
            override fun menu(n: Notice, done: () -> Unit) = noticeMenu(n, done)
            override fun hide(which: List<Notice>) = hideNotices(which)
            override fun changed() = updateBell()
            override fun open(p: Pick) = openDetail(p, null, null)
            override fun hold(p: Pick) = filmWays(p).let { ways -> Dialogs.list(this@MainActivity, p.title, ways.map { it.first to "" }) { ways[it].second() } }
            override fun app(platform: String) = platformApps[platform]
            override fun launch(app: AppEntry) = this@MainActivity.launch(app)
        })
        bellPanel = panel
        showOverlay(panel.layer, panel.first, bell)
        panel.came()
        // Which of the platforms have their app here: known by the time one of them is opened.
        Perf.later("bellapps") {
            for (n in bellList.orEmpty()) if (n.id.startsWith("plat:")) n.id.removePrefix("plat:").substringBeforeLast(':').let { name ->
                if (!platformApps.containsKey(name)) platformApps[name] = Apps.forPlatform(this, name)
            }
        }
        bellDot.visibility = View.GONE
    }

    private fun noticeMenu(n: Notice, done: () -> Unit) {
        val kind = n.id.substringBefore(':')
        val acts = ArrayList<Triple<String, String, () -> Unit>>()
        if (n.pick != null) for ((title, line, eps) in elsewhere(n.waiting)) acts.add(Triple(title, line) { watchedElsewhere(n.pick, eps) })
        // The one film (or series) it is about; a platform's several each have their own (OK held on its poster).
        val ways = (n.pick ?: n.films.singleOrNull())?.let(::filmWays).orEmpty()
        for ((title, act) in ways) acts.add(Triple(title, "", act))
        acts.add(Triple("Bunu gizle", "") { hideNotices(listOf(n), whole = true) })
        if (n.pick?.isSeries == true && playback.last(n.pick.key).isNotEmpty())
            acts.add(Triple(SeriesMemory.LET_GO, "Haber vermem; izlediğin yer silinmez") { letGo(n.pick) })
        val again = "Ayarlar › Bildirimler'den geri açabilirsin."
        if (kind == "plat") {
            val name = n.id.removePrefix("plat:").substringBeforeLast(':')
            acts.add(Triple("$name bildirimlerini kapat", again) { prefs.noticePlatOff = prefs.noticePlatOff + name })
        }
        noticeKinds[kind]?.let { k ->
            acts.add(Triple("Tümünü kapat: $k", again) { prefs.noticeOff = prefs.noticeOff + kind })
        }
        Dialogs.list(this, n.title, acts.map { it.first to it.second }) { i ->
            acts[i].third()
            // (Nothing of the list has changed by those.)
            if (ways.none { it.first == acts[i].first }) done()
        }
    }

    /** What the bell offers for a film beside its page: into Listem (or out of it), and its trailer. */
    private fun filmWays(p: Pick): List<Pair<String, () -> Unit>> {
        val listed = prefs.watchlist.any { it.key == p.key }
        return listOf(
            (if (listed) "Listemden çıkar" else "Listeme ekle") to {
                val back = prefs.keepList()
                prefs.watchlist = if (listed) prefs.watchlist.filter { it.key != p.key } else listOf(p) + prefs.watchlist
                if (!listed) Sound.event(Sound.ADD)
                fun redraw() { updateListBtn(); refreshShelf() }
                redraw()
                Glass.undo(this, "“${p.title}” " + if (listed) "Listem'den çıkarıldı" else "Listene eklendi") { back(); redraw() }
            },
            "Fragman" to { closeMenu(false); idleOff(); TrailerActivity.open(this, p) }
        )
    }

    /** Platform apps on this TV, by platform name, found for the bell (null: not installed). */
    private val platformApps = java.util.Collections.synchronizedMap(HashMap<String, AppEntry?>())

    // ---------- "Sana göre" genre rows ----------

    private val genreTitles = mapOf(
        "Komedi" to "GÜLDÜREN FİLMLER", "Aksiyon" to "AKSİYON DOLU", "Dram" to "ETKİLEYİCİ DRAMLAR",
        "Gerilim" to "GERİLİM SEVENLERE", "Bilim-Kurgu" to "BİLİM KURGU", "Macera" to "MACERAYA ÇIK",
        "Suç" to "SUÇ VE ADALET", "Romantik" to "ROMANTİK FİLMLER", "Animasyon" to "ANİMASYON",
        "Korku" to "KORKU GECESİ", "Fantastik" to "FANTASTİK DÜNYALAR", "Gizem" to "GİZEMLİ HİKÂYELER",
        "Aile" to "AİLECEK İZLEMELİK"
    )

    /** Name of a row for menus: genre rows by their genre once chosen. */
    /** First-seen date in the TMDB provider snapshot; not a confirmed platform addition date. */
    private fun arrivedTag(p: Pick): String {
        val d = daysUntil(p.added)?.let { -it }
        val when_ = when {
            d == null || d < 0 -> return if (p.newSeason) "YENİ SEZON" else capitals(p.provider).ifEmpty { "PLATFORMA BAĞLI" }
            d == 0 -> "BUGÜN GÖRÜLDÜ"
            d == 1 -> "DÜN GÖRÜLDÜ"
            else -> "$d GÜN ÖNCE GÖRÜLDÜ"
        }
        return if (p.newSeason) "YENİ SEZON  ·  $when_" else "KATALOGDA $when_"
    }

    private fun rowTitle(id: String): String? {
        if (id == "special") return (specialShelf.getChildAt(0) as? TextView)?.text?.toString()
        val i = when (id) { "g1" -> 0; "g2" -> 1; "g3" -> 2; else -> -1 }
        val g = if (i >= 0) genreShown.getOrNull(i)?.first else null
        prefs.ownRows[id]?.let { return it.title }
        return if (g != null) "Sana göre: ${genreWord(g)}" else Prefs.ROWS[id]
    }

    /**
     * Up to three genre rows: the genres you chose in the settings, then the ones you liked most,
     * then a different pair each day. Watched films are left out; a genre needs 4 films to show.
     */
    private fun refreshGenreRows() {
        val pools = genrePools.map { (g, films) -> g to films.filter { it.key !in skipNow } }
            .filter { it.second.size >= 4 }
        val byName = pools.toMap()
        val order = ArrayList<String>()
        // Genres as learned (likes, finished and abandoned titles, pages looked at lately), then the likes.
        val taste = Taste.cached(this)
        val liked = (taste.liked + prefs.likedGenres()).distinct().filter { it !in taste.disliked }
        for (g in prefs.genres.sortedBy { liked.indexOf(it).let { i -> if (i < 0) 99 else i } }) if (g in byName) order.add(g)
        for (g in liked) if (g in byName && g !in order) order.add(g)
        // Genres turned down ("İlgimi çekmiyor", or learned for sure) come last.
        val down = prefs.dislikedGenres() + taste.disliked
        val rest = pools.map { it.first }.filter { it !in order && it !in down } + pools.map { it.first }.filter { it !in order && it in down }
        if (rest.isNotEmpty()) {
            val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
            for (k in rest.indices) order.add(rest[(day * 2 + k) % rest.size])
        }
        genreShown = if (Remote.isOff("genres")) emptyList() else order.distinct().take(3).map { it to byName.getValue(it) }
        GenreRows.names = genreShown.map { it.first }
        for (i in 0 until 3) {
            val row = genreCards[i]
            val shown = genreShown.getOrNull(i)?.takeIf { rowOn("g${i + 1}") }
            if (shown == null) {
                row.removeAllViews()
                continue
            }
            (genreShelves[i].getChildAt(0) as? TextView)?.text = genreTitles[shown.first] ?: genreWord(shown.first)
            fillPosters(row, shown.second, "g${i + 1}") { "" }
        }
        showTopRows()
    }

    /** "Yarım kalanlar": films and series left half way (İzlediklerim's first tab), last played first. */
    private fun refreshContinue() {
        val states = WatchHistory(this).going(playback, prefs.contOff).filter { it.first.poster.isNotEmpty() }
        // Watched up to date and a new episode came: first in the row, however long ago it was left (23 Aralık).
        // One being let to pile up ("Biriktir") waits for its three episodes.
        val memory = SeriesMemory(playback)
        val batching = prefs.batchSeries
        val news = HashMap<String, SeriesMemory.Fresh>()
        for ((p, _) in states) memory.fresh(p)?.takeIf { p.key !in batching || it.count >= 3 }?.let { news[p.key] = it }
        // Left untouched for a month: under "Eskiler", shown only when asked; nothing is removed by itself.
        val fresh = states.filter { it.second != WatchState.ABANDONED || it.first.key in news }.map { it.first }
        val old = states.filter { it.second == WatchState.ABANDONED && it.first.key !in news }.map { it.first }
        if (old.isEmpty()) contOld = false
        // What is usually watched at this hour comes first (a Thursday-night series, a weekend film).
        val list = Taste.byHabit(this, fresh).sortedBy { if (it.key in news) 0 else 1 }.take(12)
        readyFirst(list.firstOrNull())
        val sig = list.joinToString("|") { it.key + news[it.key]?.let { n -> " ${n.label} ${n.next}" }.orEmpty() } + "#" + old.joinToString("|") { it.key } + "#" + contOld + "#" + MediaPlaybackStore.changes
        if (sig == contSig) return
        contSig = sig
        // OK on "Eskiler" rebuilds the row: the remote stays on the tile.
        val onTile = contRow.findFocus()?.tag == OLD_TILE
        // The remote was on this row (back from a film just finished, which leaves it): it stays on
        // the row's first card, and the film's info above follows (TV, 10 Aralık: the finished film's
        // name stayed over the row).
        val inRow = contRow.findFocus() != null && !onTile
        contRow.removeAllViews()
        for (p in list) contRow.addView(wideCard(p, "cont", news[p.key]))
        if (old.isNotEmpty()) {
            val tile = oldTile(old.size)
            contRow.addView(tile)
            if (contOld) for (p in old) contRow.addView(wideCard(p, "cont"))
            if (onTile) tile.findViewWithTag<View>(OLD_TILE)?.requestFocus()
        }
        showTopRows()
        if (inRow) contRow.post {
            if (isFinishing || contRow.findFocus() != null) return@post
            val first = contRow.getChildAt(0)
            if ((first == null || first.visibility != View.VISIBLE || !first.requestFocus()) && ::heroPlay.isInitialized) heroPlay.requestFocus()
        }
    }

    /**
     * Kaynak hazırlığı at the TV's start (TV, 10 Aralık: the first "Devam et" was slow): a few
     * seconds after the home is up, the first title of "Yarım kalanlar" (its episode for a series)
     * gets its sources and subtitles looked up, so the add-ons are awake and "Devam et" starts at
     * once. Once per run of LeXia.
     */
    private fun readyFirst(p: Pick?) {
        if (p == null || readied || p.id <= 0) return
        readied = true
        val app = applicationContext
        val last = playback.last(p.key)
        val episode = if (!p.isSeries) "" else
            (if (playback.isFinished(last)) WatchMarks.next(playback, p, last) else last).orEmpty()
        contRow.postDelayed({
            Thread {
                try {
                    if (p.isSeries) {
                        if (episode.isNotEmpty()) {
                            Housekeeping.findEpisodeSources(app, p, episode)
                            SubtitleCache.warm(app, "series", episode)
                        }
                    } else {
                        Housekeeping.findSources(app, p)
                        SubtitleCache.warm(app, "movie", p.imdbId.ifBlank { "tmdb:${p.id}" })
                    }
                } catch (_: Exception) {}
            }.start()
        }, 5_000L)
    }

    /** "Eskiler" in "Yarım kalanlar" open: the titles left untouched for a month show after its tile. */
    private var contOld = false

    /**
     * The "Eskiler" tile at the end of "Yarım kalanlar": how many titles were left untouched for a
     * month. OK shows them (and hides them again); they stay until taken out by hand.
     */
    private fun oldTile(count: Int): View {
        val col = ui.vbox()
        val box = FrameLayout(this)
        box.tag = OLD_TILE
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(Color.argb(46, 255, 255, 255), D.CARD, 1, Color.argb(40, 255, 255, 255))
        val label = ui.vbox()
        label.gravity = Gravity.CENTER
        label.addView(ui.text("Eskiler", 30, C.TEXT, 800), ui.ll(ui.wrap, ui.wrap))
        label.addView(ui.text("$count yapım  ·  bir aydır açılmadı", 18, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, top = 6))
        label.addView(ui.text(if (contOld) "OK  ·  gizle" else "OK  ·  göster", 16, C.TEXT3, 700).also { it.letterSpacing = 0.08f }, ui.ll(ui.wrap, ui.wrap, top = 14))
        box.addView(label, ui.fl(ui.match, ui.match, Gravity.CENTER))
        val ring = View(this)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 4, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.06f, 30)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            if (f) {
                shiftTo(levelOf("cont"))
                tintTo(0)
            }
        }
        box.setOnClickListener {
            contOld = !contOld
            refreshContinue()
        }
        box.isLongClickable = true
        box.setOnLongClickListener {
            rowMenu("cont", box)
            true
        }
        col.addView(box, ui.ll(ui.u(WIDE_W), ui.u(WIDE_W * 9 / 16)))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 20)
        return col
    }

    /** Takes [p] out of "Yarım kalanlar" (its history and place stay; played again, it comes back). */
    private fun dropFromContinue(p: Pick) {
        val before = prefs.contOff[p.key]
        prefs.contOff = prefs.contOff + (p.key to System.currentTimeMillis())
        contSig = "-"
        refreshContinue()
        focusContinue()
        Glass.undo(this, "“${p.title}” Yarım kalanlar'dan çıkarıldı") {
            prefs.contOff = if (before == null) prefs.contOff - p.key else prefs.contOff + (p.key to before)
            contSig = "-"
            refreshContinue()
            focusContinue()
        }
    }

    /** "Beğenmedim, bırak" ([Leave]). */
    private fun dislike(p: Pick) {
        val back = Leave.go(prefs, playback, p)
        leftChanged(p)
        focusContinue()
        Glass.undo(this, Leave.line(p)) { back(); leftChanged(p); focusContinue() }
    }

    override fun leftChanged(p: Pick) {
        contSig = "-"
        refreshContinue()
        refreshMarks()
        updateBell()
        dropResumed()
    }

    /** The film of "Kaldığın yerden" was let go of: the big picture is another's. */
    private fun dropResumed() {
        if (resumeKey.isEmpty() || savedPicks != null || !playback.isLeft(resumeKey)) return
        genreSig = ""
        applyGenres()
    }

    private fun focusContinue() {
        val c = contRow.getChildAt(0)
        if (contShelf.visibility == View.VISIBLE && c != null) ((c as? ViewGroup)?.getChildAt(0) ?: c).requestFocus() else focusFirst()
    }

    /** "Diziyi bıraktım": out of "Yarım kalanlar", the bell and Takvim at once ([MediaPlaybackStore.letGo]). */
    private fun letGo(p: Pick) {
        playback.letGo(p.key)
        contSig = "-"
        refreshContinue()
        refreshMarks()
        updateBell()
        Glass.toast(this, SeriesMemory.letGoLine(p), long = true)
    }

    /** After "İzledim"/"Beğendim" changed on a film page, redraw what depends on them. */
    /** "Son baktıkların": pages you opened that are not in Listem and not watched, newest first. */
    private fun refreshRecent() {
        val inList = prefs.watchlist.map { it.key }.toSet()
        val list = prefs.recent.filter { it.key !in inList && it.key !in skipNow && !Remote.isHidden(it) && it.poster.isNotEmpty() }.take(10)
        val sig = list.joinToString("|") { it.key }
        if (sig == recentSig) return
        recentSig = sig
        fillPosters(recentRow, list, "recent") { "" }
        showTopRows()
    }

    private fun refreshMarks() {
        // Films watched to the end (also those finished only in the player) stay off the home screen, and so
        // does a series between two episodes; only what is all watched carries the "İzledim" check.
        val finished = (allPicks + top10 + top10tv + cinema + soon + localList + platformList + genrePools.flatMap { it.second })
            .asSequence().distinctBy { it.key }
            .filter { playback.isFinished(playback.last(it.key)) }.toList()
        watchedNow = prefs.watched + finished.filter { !it.isSeries || WatchMarks.of(playback, it)?.over == true }.map { it.key }
        skipNow = watchedNow + finished.map { it.key } + prefs.disliked.keys
        val sig = skipNow.sorted().joinToString("|") + "#" + prefs.liked.keys.sorted().joinToString("|") +
            "#" + MediaPlaybackStore.changes
        if (sig == markSig) return
        val first = markSig.isEmpty()
        markSig = sig
        if (first) return
        refreshTop()
        refreshGenreRows()
        genreSig = "-"
        if (currentFocus == null) focusFirst()
    }

    private fun parseDay(d: String): Calendar? = try {
        val c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"))
        c.time = dayFormat.get()!!.parse(d)!!
        c
    } catch (e: Exception) {
        null
    }

    /** "14 Kasım" */
    private fun releaseLabel(d: String): String {
        val c = parseDay(d) ?: return ""
        return SimpleDateFormat("d MMMM", tr).apply {
            timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        }.format(c.time)
    }

    /** Whole days from today to [d]; negative if past. */
    private fun daysUntil(d: String): Int? {
        val c = parseDay(d) ?: return null
        val today = Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"))
        for (x in listOf(c, today)) {
            x.set(Calendar.HOUR_OF_DAY, 12); x.set(Calendar.MINUTE, 0); x.set(Calendar.SECOND, 0); x.set(Calendar.MILLISECOND, 0)
        }
        return ((c.timeInMillis - today.timeInMillis) / 86400000L).toInt()
    }

    /** "Bugün vizyonda", "Yarın", "3 gün kaldı". */
    private fun countdown(d: String): String = when (val n = daysUntil(d)) {
        null -> ""
        0 -> "Bugün vizyonda"
        1 -> "Yarın vizyonda"
        else -> if (n < 0) "Vizyonda" else "$n gün kaldı"
    }

    /** The "Ana Sayfa tuşunu ayarla" button: while Home goes elsewhere, on at most five days, unless turned off. */
    private fun refreshHomeNudge() {
        if (!prefs.setupDone || prefs.homeNudgeOff) {
            homePill.visibility = View.GONE
            return
        }
        // Asking the system which home screens there are is slow on the TV: on the quiet lane, not
        // on each return home.
        val app = applicationContext
        Perf.later("home-nudge") {
            val needed = try { HomeGuide.needed(app) } catch (_: Exception) { false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
                val days = prefs.homeNudgeDays.split(',').filter { it.isNotEmpty() }
                val show = needed && !prefs.homeNudgeOff && (today in days || days.size < 5)
                if (show && today !in days) prefs.homeNudgeDays = (days.takeLast(9) + today).joinToString(",")
                homePill.visibility = if (show) View.VISIBLE else View.GONE
            }
        }
    }

    /** Film gecesi: the countdown on the screensaver and, at the time, the full-screen card. */
    private val nightTick = object : Runnable {
        override fun run() {
            checkNight()
            setDaylight()
            // At nine on a weeknight the hero puts short films first (see shortEvening).
            if (!idle) applyGenres()
            handler.postDelayed(this, 30_000L)
        }
    }

    /** Once a week, from Friday evening: the weekend guide, when nothing else is on screen. */
    private val weekendCheck = Runnable {
        if (prefs.setupDone && !idle && menu == null && updateWall == null && hasWindowFocus() &&
            java.io.File(filesDir, "pick.json").exists() && WeekendActivity.due(this)
        ) {
            WeekendActivity.open(this)
        }
    }

    /** A wash too faint to notice on its own, that makes the screen feel like the time of day. */
    private fun setDaylight() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val c = when (h) {
            in 6..10 -> Color.argb(22, 120, 170, 255)
            in 11..16 -> Color.TRANSPARENT
            in 17..20 -> Color.argb(30, 255, 150, 60)
            21 -> Color.argb(30, 200, 110, 70)
            else -> Color.argb(46, 6, 10, 30)
        }
        if (c == daylightColor) return
        val from = if (daylightColor == -1) c else daylightColor
        daylightColor = c
        val a = ValueAnimator.ofArgb(from, c)
        a.duration = 4000
        a.addUpdateListener { daylight.setBackgroundColor(it.animatedValue as Int) }
        a.start()
    }

    private fun checkNight() {
        val plan = MovieNight.get(prefs)?.takeIf { !Remote.isOff("night") }
        val now = System.currentTimeMillis()
        val ahead = plan != null && plan.at > now
        saverWords.plan.visibility = if (ahead) View.VISIBLE else View.GONE
        if (ahead) saverWords.plan.text = "Akşam planına ${MovieNight.left(plan!!.at)}  ·  ${plan.film.title}"
        if (plan != null && !ahead && prefs.movieNightShown != plan.at && now < plan.at + 2 * 3600_000L) {
            if (idle) exitIdle()
            closeMenu(false)
            MovieNight.card(this, ui, plan) { openDetail(it, null, null) }
            refreshReminder()
        } else if (!ahead && remindPill.tag == "night") {
            refreshReminder()
        }
    }

    /** A film watched, or begun: its day in the cinemas is no news any more. */
    private fun filmSeen(p: Pick) = p.key in prefs.watched || playback.isBegun(p.key)

    /** The films to be reminded of, but for those watched since ("Vizyonda: …" came for them too, 23 Aralık); the reminder is kept. */
    private fun openReminders(): List<Pick> = prefs.reminders.filterNot { filmSeen(it) }

    /** Shows "Bugün vizyonda: …" for reminded films from release day for three days. */
    private fun refreshReminder() {
        remindPill.tag = null
        MovieNight.get(prefs)?.takeIf { it.at > System.currentTimeMillis() }?.let { plan ->
            remindPill.tag = "night"
            remindPill.text = "Akşam planı ${MovieNight.time(plan.at)}: ${plan.film.title}"
            remindPill.visibility = View.VISIBLE
            remindPill.setOnClickListener { openDetail(plan.film, null, null) }
            return
        }
        val due = openReminders().firstOrNull { val n = daysUntil(it.release); n != null && n in -3..0 }
        if (due == null) {
            showEpisodeNotice()
            return
        }
        remindPill.text = if (daysUntil(due.release) == 0) "Bugün vizyonda: ${due.title}" else "Vizyonda: ${due.title}"
        remindPill.visibility = View.VISIBLE
        remindPill.setOnClickListener {
            prefs.reminders = prefs.reminders.filter { it.key != due.key }
            openDetail(due, null, null)
            refreshReminder()
        }
        // Drop reminders that are long past.
        prefs.reminders = prefs.reminders.filter { (daysUntil(it.release) ?: 0) >= -3 }
    }

    /** "Bugün yeni bölüm: …" for a series in Listem whose new episode comes out today. */
    private fun showEpisodeNotice() {
        val seen = prefs.episodesSeen
        var mark = ""
        val show = prefs.watchlist.firstOrNull { p ->
            val n = episodeToday(p) ?: return@firstOrNull false
            mark = "${p.key}:${n.date}"
            mark !in seen
        }
        if (show == null) {
            remindPill.visibility = View.GONE
            return
        }
        val key = mark
        remindPill.text = "Bugün yeni bölüm: ${show.title}"
        remindPill.visibility = View.VISIBLE
        remindPill.setOnClickListener {
            // Keep the list small: only today's notices matter.
            prefs.episodesSeen = prefs.episodesSeen.filter { it.endsWith(key.substringAfterLast(':')) }.toSet() + key
            openDetail(show, null, null)
            refreshReminder()
        }
    }

    private fun shelfBlock(): View {
        shelf = ui.vbox()
        shelf.clipChildren = false
        shelf.visibility = View.GONE
        // (As high as its letters: in 60 the tails of "ç" and "g" were cut off.)
        shelf.addView(ui.heading("Listem"), ui.ll(ui.wrap, ui.u(70), top = HEAD_AIR - 6))
        shelfRow = ui.hbox()
        shelfScroller = rowScroller(shelfRow)
        shelfScroller.setPadding(ui.u(TopMenu.SIDE), ui.u(16), ui.u(TopMenu.SIDE), ui.u(4))
        val lp = ui.ll(ui.match, ui.wrap)
        lp.leftMargin = -ui.u(TopMenu.SIDE)
        lp.rightMargin = -ui.u(TopMenu.SIDE)
        shelf.addView(shelfScroller, lp)
        return shelf
    }

    /** Screensaver layer: just the film, its name and the time. */
    private fun ambientBlock(): FrameLayout {
        val box = FrameLayout(this)
        box.alpha = 0f
        box.visibility = View.GONE
        saverWords = SaverWords(this, ui)
        val clp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
        clp.leftMargin = ui.u(SaverCorner.SIDE)
        clp.bottomMargin = ui.u(SaverCorner.FOOT)
        box.addView(saverWords, clp)
        val right = SaverCorner(this, ui, prefs)
        ambientCorner = right
        ambientClock = right.clock
        rolling.add(ambientClock)
        val tlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END)
        tlp.rightMargin = ui.u(SaverCorner.SIDE)
        tlp.bottomMargin = ui.u(SaverCorner.FOOT)
        box.addView(right, tlp)
        return box
    }

    /** The screensaver's heading of a film shown on another page (as [saverSaid]'s). */
    private fun saverHeading(p: Pick, todays: Boolean): String {
        val ahead = daysUntil(p.release)?.let { it > 0 } == true
        val tag = saverTags[p.key]
        return when {
            ahead && prefs.isReminded(p) -> "HATIRLATTIĞIN FİLM  ·  " + releaseLabel(p.release).uppercase(tr)
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            tag != null -> tag
            ahead -> "YAKINDA  ·  " + releaseLabel(p.release).uppercase(tr) +
                (p.release.take(4).takeIf { it != Calendar.getInstance().get(Calendar.YEAR).toString() }?.let { " $it" } ?: "")
            todays -> "GÜNÜN FİLMLERİ"
            p.provider.isNotEmpty() -> "YENİ  ·  " + capitals(p.provider)
            else -> "ŞU AN SİNEMALARDA"
        }
    }

    /** Screensaver text: its heading, IMDb and genres, and one short line about the film (a countdown for a reminded one). */
    private fun saverSaid(p: Pick): SaverWords.Said {
        val days = daysUntil(p.release)
        val ahead = savedPicks != null && days != null && days > 0
        val countdownFilm = ahead && prefs.isReminded(p)
        val tag = saverTags[p.key]
        val heading = when {
            countdownFilm -> "HATIRLATTIĞIN FİLM  ·  " + releaseLabel(p.release).uppercase(tr)
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            savedPicks == null -> "GÜNÜN FİLMLERİ"
            tag != null -> tag
            p.provider.isNotEmpty() -> "YENİ  ·  " + capitals(p.provider)
            ahead -> "YAKINDA  ·  " + releaseLabel(p.release).uppercase(tr)
            else -> "ŞU AN SİNEMALARDA"
        }
        val facts = SaverWords.facts(p, if (ahead) countdown(p.release) else "")
        // A film you asked to be reminded of: a large countdown instead of its slogan.
        if (countdownFilm) return SaverWords.Said(heading, facts, if (days == 1) "Yarın vizyonda" else "Vizyona $days gün", SaverWords.Look.COUNTDOWN)
        return SaverWords.of(p, heading, facts)
    }

    // ---------- Apps dock ----------

    /** Apps in the side panel instead of the row; only while the film is there to take focus. */
    private fun appsSide() = prefs.appsSide && prefs.showPicks

    /** What the row of apps was drawn from: the same, and it is not drawn again. */
    private fun dockSign(keys: List<String>, side: Boolean) = keys.joinToString("|") + "#" + prefs.cardSize + "#" + side + "#" + prefs.appShape +
        "#" + appNews.entries.joinToString("|") { it.key + ":" + it.value.second.size }

    private fun refreshDock(force: Boolean = false) {
        val apps = Apps.shown(this, prefs)
        val side = appsSide()
        val sig = dockSign(apps.map { it.key }, side)
        if (!force && sig == dockSig) return
        val first = dockSig.isEmpty()
        val focusedKey = currentFocus?.tag as? String
        val hadFocus = row.hasFocus()
        dockSig = sig
        row.removeAllViews()
        for (a in apps) row.addView(tile(a))
        row.addView(allAppsTile())
        scroller.visibility = if (side) View.GONE else View.VISIBLE
        quick.visibility = if (side) View.VISIBLE else View.GONE
        updateRootHeight()
        edgeTab.visibility = if (side) View.VISIBLE else View.GONE
        if (first || (side && hadFocus)) {
            focusFirst()
        } else if (focusedKey != null) {
            (row.findViewWithTag<View>(focusedKey) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
    }

    private fun tile(app: AppEntry): View {
        val pm = packageManager
        val col = ui.vbox()
        col.tag = app.key
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.clipToPadding = false

        val card = FrameLayout(this)
        card.tag = app.key
        card.isFocusable = true
        card.isClickable = true
        card.isLongClickable = true
        val img = ImageView(this)
        val shape = prefs.appShape
        val icons = Apps.iconShape(shape)
        val cw = when (prefs.cardSize) { 0 -> 232; 2 -> 344; else -> 288 }
        // Icon shapes: a square as tall as the banner would be, with the app's own icon.
        val cardW = if (icons) cw * 9 / 16 else cw
        val radius = Apps.radius(shape, cardW)
        val banner = if (icons) null else Apps.banner(this, app)
        val art: Drawable
        if (banner != null) {
            card.background = ui.round(Color.BLACK, radius)
            img.setImageDrawable(banner)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            art = banner
        } else {
            art = Apps.icon(this, app) ?: pm.defaultActivityIcon
            Apps.iconCard(ui, card, app.key, art, if (icons) null else app.label, radius, cw * 9 / 16)
        }
        card.clipToOutline = true
        if (banner != null) card.addView(img, ui.fl(ui.match, ui.match))
        // New today on this app's platform: a small "3 yeni" in the corner until opened once.
        val news = appNews[app.key]
        if (news != null) {
            val b = ui.text("${news.second.size} yeni", 15, C.ON_LIME, 800)
            b.includeFontPadding = false
            b.setPadding(ui.u(10), ui.u(5), ui.u(10), ui.u(5))
            b.background = ui.round(C.LIME, 12)
            b.elevation = ui.uf(4)
            val blp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END)
            blp.setMargins(0, ui.u(8), ui.u(8), 0)
            card.addView(b, blp)
        }
        val fx = Fx.decorate(ui, card, radius)

        val label = ui.text(app.label, 20, C.TEXT, 500)
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.alpha = 0f
        val sub = ui.text("", 16, C.TEXT3, 500)
        sub.gravity = Gravity.CENTER
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.alpha = 0f

        card.setOnFocusChangeListener { _, f ->
            ui.lift(card, f, 1.12f, 36)
            fx(f)
            if (f) sub.text = lastOpened(app.key)
            for (t in listOf(label, sub)) {
                t.animate().alpha(if (f) 1f else 0f).translationY(if (f) ui.uf(8) else 0f)
                    .setDuration(D.FAST).start()
            }
            if (f) {
                shiftTo(0)
                tintTo(appColors.getOrPut(app.key) { colorOf(art) })
            }
        }
        card.setOnClickListener { if (appNews[app.key] != null) showAppNews(app) else launch(app, card) }
        card.setOnLongClickListener {
            appMenu(app, col)
            true
        }

        col.addView(card, ui.ll(ui.u(cardW), ui.u(cw * 9 / 16)))
        // Names under small icons get the width of a banner so they are not cut short.
        col.addView(label, ui.ll(ui.u(maxOf(cardW, 200)), ui.wrap, top = 18))
        col.addView(sub, ui.ll(ui.u(maxOf(cardW, 200)), ui.wrap, top = 4))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 34)
        return col
    }

    /** Last card of the row: opens the page with every app on the box. */
    private fun allAppsTile(): View {
        val col = ui.vbox()
        col.tag = ALL_APPS
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.clipToPadding = false
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        val tileSize = (when (prefs.cardSize) { 0 -> 232; 2 -> 344; else -> 288 }) * 9 / 16
        val tileRadius = Apps.radius(prefs.appShape, tileSize)
        card.background = ui.round(Color.parseColor("#8C1C1C22"), tileRadius, 1)
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_apps)
        icon.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        card.addView(icon, ui.fl(ui.u(56), ui.u(56), Gravity.CENTER))
        val label = ui.text("Tüm uygulamalar", 20, C.TEXT, 500)
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.alpha = 0f
        card.setOnFocusChangeListener { _, f ->
            ui.lift(card, f, 1.12f, 36)
            card.background = if (f) ui.round(Color.WHITE, tileRadius) else ui.round(Color.parseColor("#8C1C1C22"), tileRadius, 1)
            icon.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
            label.animate().alpha(if (f) 1f else 0f).translationY(if (f) ui.uf(8) else 0f).setDuration(D.FAST).start()
            if (f) {
                shiftTo(0)
                tintTo(0)
            }
        }
        card.setOnClickListener { openAllApps() }
        val cw = when (prefs.cardSize) { 0 -> 232; 2 -> 344; else -> 288 }
        col.addView(card, ui.ll(ui.u(cw * 9 / 16), ui.u(cw * 9 / 16)))
        col.addView(label, ui.ll(ui.u(cw), ui.wrap, top = 18))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 34)
        return col
    }

    private fun colorAction(code: Int): String? {
        val color = when (code) {
            KeyEvent.KEYCODE_PROG_RED -> "red"
            KeyEvent.KEYCODE_PROG_GREEN -> "green"
            KeyEvent.KEYCODE_PROG_YELLOW -> "yellow"
            KeyEvent.KEYCODE_PROG_BLUE -> "blue"
            else -> return null
        }
        return prefs.colorKey(color).takeIf { it != "none" }
    }

    private fun runColorAction(act: String) {
        when (act) {
            "night" -> askWhatToWatch()
            "bell" -> openNotices()
            "history" -> openHistory()
            "resume" -> openHistory("left")
            "explore" -> openExplore()
            "search" -> openSearch()
            "apps" -> if (appsSide()) openSideApps(currentFocus) else openAllApps()
            "calendar" -> {
                idleOff()
                CalendarActivity.open(this)
            }
        }
    }

    /**
     * The blurred colour behind Keşfet, Kütüphanem, apps and settings: the film picture on screen,
     * melted (a few milliseconds), instead of drawing the whole home screen again by hand at the
     * moment the page opens (that froze the remote for a moment on the TV).
     */
    private fun pageBackdrop(): android.graphics.Bitmap? {
        val pic = ((if (backA.alpha >= backB.alpha) backA else backB).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        // A little darker, as the home screen's own shades made it.
        return pic?.let { p -> Fx.blurred(p, scale = 24, passes = 4)?.also { android.graphics.Canvas(it).drawColor(Color.argb(70, 0, 0, 0)) } ?: p }
            ?: Fx.snapshotBlur(frame, scale = 28, passes = 4)
    }

    private fun openHistory(tab: String = "") {
        closeMenu(false)
        idleOff()
        Fx.backdrop = pageBackdrop()
        WatchHistoryActivity.open(this, tab)
    }

    private fun openExplore(tab: String = "movie") {
        closeMenu(false)
        idleOff()
        Fx.backdrop = pageBackdrop()
        ExploreActivity.openTab(this, tab)
    }

    private fun openAllApps() {
        closeMenu(false)
        idleOff()
        // Behind the grid: the home screen, blurred; in light mode (no blur) the film picture itself.
        Fx.backdrop = pageBackdrop()
        startActivity(Intent(this, AppsActivity::class.java))
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    /** The handle at the left edge: shows the apps are there; a mouse opens them by pointing at it. */
    private fun edgeHandle(): FrameLayout {
        val tab = FrameLayout(this)
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#1D1F23"))
        val r = ui.uf(18)
        bg.cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        bg.setStroke(maxOf(1, ui.u(1)), C.STROKE)
        tab.background = bg
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_apps)
        icon.setColorFilter(C.LIME, PorterDuff.Mode.SRC_IN)
        tab.addView(icon, ui.fl(ui.u(20), ui.u(20), Gravity.CENTER))
        tab.isClickable = true
        tab.setOnClickListener { openSideApps(currentFocus) }
        tab.setOnHoverListener { _, e ->
            if (e.action == android.view.MotionEvent.ACTION_HOVER_ENTER) openSideApps(currentFocus)
            false
        }
        tab.visibility = View.GONE
        return tab
    }

    /** The apps, sliding in from the left edge. */
    private fun openSideApps(owner: View?) {
        if (menu != null || moving != null || updateWall != null) return
        val layer = FrameLayout(this)
        layer.setBackgroundColor(Color.argb(ui.dimAlpha(), 0, 0, 0))
        layer.isClickable = true

        val panel = ui.vbox()
        // It floats a little off the screen's edge.
        panel.background = ui.round(Color.argb(maxOf(236, ui.panelAlpha()), 0x12, 0x13, 0x16), 32, 1, Color.argb(28, 255, 255, 255))
        panel.elevation = ui.uf(40)
        panel.clipChildren = false
        panel.setPadding(ui.u(42), ui.u(44), ui.u(42), ui.u(36))
        panel.addView(ui.heading("Uygulamalar", 44), ui.ll(ui.wrap, ui.wrap, bottom = 14))

        // Apple TV style: the apps as picture tiles, two to a row; the selected one rises
        // and says its name.
        val box = ui.vbox()
        box.clipChildren = false
        box.clipToPadding = false
        box.setPadding(ui.u(12), ui.u(16), ui.u(12), ui.u(16))
        var first: View? = null
        val pm = packageManager
        var line: LinearLayout? = null
        for ((n, app) in Apps.shown(this, prefs).withIndex()) {
            val item = appTile(app, pm)
            if (n % 2 == 0) {
                line = ui.hbox()
                line.clipChildren = false
                line.clipToPadding = false
                box.addView(line, ui.ll(ui.match, ui.wrap, bottom = 20))
            }
            line?.addView(item, ui.ll(ui.u(SIDE_TILE_W), ui.wrap, right = if (n % 2 == 0) 20 else 0))
            item.setOnClickListener {
                closeMenu(false)
                if (appNews[app.key] != null) showAppNews(app) else launch(app, item)
            }
            item.setOnLongClickListener {
                closeMenu(false)
                showMenu(app.label, listOf(
                    "Ana ekrandan çıkar" to {
                        closeMenu(false)
                        prefs.toggleFavorite(app.key)
                        refreshDock(force = true)
                        openSideApps(owner)
                    },
                    "Uygulama bilgisi" to {
                        closeMenu()
                        HomeButtonService.pause()
                        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
                    }
                ), owner ?: hero)
                true
            }
            if (first == null) first = item
        }
        val scroll = GlidePage(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.addView(box)
        panel.addView(ui.clipBox(scroll), ui.ll(ui.match, 0, left = -12, right = -12, weight = 1f))

        val all = ui.iconPill("Tüm uygulamalar", R.drawable.ic_apps, 66, 21)
        all.setPadding(0, 0, 0, 0)
        val allMark = getDrawable(R.drawable.ic_apps)?.mutate()
        // Beside its words in the middle, not at the button's far edge.
        all.setCompoundDrawables(null, null, null, null)
        all.text = SpannableString("    Tüm uygulamalar").apply {
            allMark?.setBounds(0, 0, ui.u(24), ui.u(24))
            allMark?.setTint(C.TEXT)
            allMark?.let { setSpan(android.text.style.ImageSpan(it, android.text.style.ImageSpan.ALIGN_BASELINE), 0, 1, 0) }
        }
        all.setOnFocusChangeListener { v, f ->
            all.background = if (f) ui.round(Color.WHITE, 33) else ui.round(Color.argb(23, 255, 255, 255), 33, 1, Color.argb(36, 255, 255, 255))
            all.setTextColor(if (f) C.INK else C.TEXT)
            allMark?.setTint(if (f) C.INK else C.TEXT)
            ui.lift(v, f, D.GROW_ROW, 12)
        }
        all.background = ui.round(Color.argb(23, 255, 255, 255), 33, 1, Color.argb(36, 255, 255, 255))
        all.setOnClickListener { openAllApps() }
        panel.addView(all, ui.ll(ui.match, ui.u(66), top = 16))
        if (first == null) first = all

        layer.addView(panel, ui.fl(ui.u(SIDE_PANEL_W), ui.match, Gravity.START).apply { setMargins(ui.u(20), ui.u(20), 0, ui.u(20)) })
        // Right (from the right column) or Back closes it (see dispatchKeyEvent and onBackPressed).
        showOverlay(layer, first, owner ?: hero)
        sidePanel = layer
        panel.translationX = -ui.uf(SIDE_PANEL_W + 40)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    /**
     * An app in the side panel, as on Apple TV: its TV picture (or its icon on its own colour) in a
     * rounded tile; selected, a white ring stands off it and its name comes up at its foot. What came new to
     * its platform is counted in its corner, as on the row of apps.
     */
    private fun appTile(app: AppEntry, pm: android.content.pm.PackageManager): LinearLayout {
        val w = SIDE_TILE_W
        val h = 164
        val col = ui.vbox()
        col.isFocusable = true
        col.isClickable = true
        col.isLongClickable = true
        col.clipChildren = false
        col.clipToPadding = false
        col.contentDescription = app.label
        val tile = FrameLayout(this)
        tile.clipToOutline = true
        val banner = Apps.banner(this, app)
        if (banner != null) {
            tile.background = ui.round(C.BUTTON, 24)
            val img = ImageView(this)
            img.setImageDrawable(banner)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            tile.addView(img, ui.fl(ui.match, ui.match))
        } else Apps.iconCard(ui, tile, app.key, Apps.icon(this, app), null, 24, h)
        // Its name comes up from the tile's foot when it is chosen.
        val foot = FrameLayout(this)
        foot.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(225, 0, 0, 0), Color.argb(130, 0, 0, 0), Color.TRANSPARENT)
        foot.alpha = 0f
        val name = ui.text(app.label, 18, C.TEXT, 700)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        foot.addView(name, ui.fl(ui.match, ui.wrap, Gravity.BOTTOM).apply { setMargins(ui.u(18), 0, ui.u(18), ui.u(13)) })
        tile.addView(foot, ui.fl(ui.match, ui.u(84), Gravity.BOTTOM))
        appNews[app.key]?.let { Badges.tag(ui, tile, "${it.second.size} yeni", top = true) }
        col.addView(tile, ui.ll(ui.u(w), ui.u(h)))
        col.setOnFocusChangeListener { _, f ->
            col.foreground = if (f) HomeLook.Ring(ui, 24) else null
            ui.lift(col, f, D.GROW_ROW, 24)
            foot.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
        }
        return col
    }

    /** One line of the side panel: the app's icon (or a symbol) and its name. */
    private fun sideRow(label: String, icon: Drawable?, res: Int): LinearLayout {
        val item = ui.hbox()
        item.gravity = Gravity.CENTER_VERTICAL
        item.isFocusable = true
        item.isClickable = true
        item.isLongClickable = true
        item.setPadding(ui.u(22), 0, ui.u(22), 0)
        val img = ImageView(this)
        if (icon != null) img.setImageDrawable(icon) else img.setImageResource(res)
        if (icon == null) img.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        img.scaleType = ImageView.ScaleType.FIT_CENTER
        item.addView(img, ui.ll(ui.u(46), ui.u(46)))
        val t = ui.text(label, 24, C.TEXT, 500)
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        item.addView(t, ui.ll(0, ui.wrap, left = 22, weight = 1f))
        item.setOnFocusChangeListener { _, f ->
            item.background = if (f) ui.round(Color.WHITE, D.PLATE) else null
            t.setTextColor(if (f) C.INK else C.TEXT)
            if (icon == null) img.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
            ui.lift(item, f, 1.03f, 10)
        }
        return item
    }

    /**
     * Left on the leftmost card or button opens the side panel. "Leftmost" means nothing to its
     * left on the same line: moving left would leave the row (or go nowhere).
     */
    private fun atLeftEdge(f: View): Boolean {
        val next = android.view.FocusFinder.getInstance().findNextFocus(content, f, View.FOCUS_LEFT) ?: return true
        val a = IntArray(2)
        val b = IntArray(2)
        f.getLocationOnScreen(a)
        next.getLocationOnScreen(b)
        val ca = a[1] + f.height / 2
        val cb = b[1] + next.height / 2
        return Math.abs(ca - cb) > f.height / 2
    }

    /** "Bugün açıldı", "Dün açıldı", "5 gün önce açıldı" or "Henüz açılmadı". */
    private fun lastOpened(key: String): String {
        val t = prefs.usedAt()[key] ?: return "Henüz açılmadı"
        fun noon(at: Long) = Calendar.getInstance().apply {
            timeInMillis = at
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = System.currentTimeMillis()
        val mins = (now - t) / 60000L
        // By the calendar: opened on Monday night, on Wednesday it is two days ago, not "dün".
        val days = Math.round((noon(now) - noon(t)) / 86400000.0).toInt()
        return when {
            mins < 1 -> "Az önce açıldı"
            mins < 60 -> "$mins dakika önce açıldı"
            days <= 0 -> "Bugün açıldı"
            days == 1 -> "Dün açıldı"
            days < 30 -> "$days gün önce açıldı"
            else -> "Uzun süredir açılmadı"
        }
    }

    /** A rich colour from the app's artwork, or 0 if it is mostly grey. */
    private fun colorOf(art: Drawable): Int {
        // Draw a copy: changing the bounds of the shown drawable shrinks it on the card.
        val d = art.constantState?.newDrawable(resources)?.mutate()
        val saved = art.copyBounds()
        return try {
            val b = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
            val src = d ?: art
            src.setBounds(0, 0, 16, 9)
            src.draw(Canvas(b))
            val hsv = FloatArray(3)
            var x = 0.0
            var y = 0.0
            var weight = 0.0
            var sat = 0.0
            for (i in 0 until 16) for (j in 0 until 9) {
                val p = b.getPixel(i, j)
                if (Color.alpha(p) < 128) continue
                Color.colorToHSV(p, hsv)
                val wgt = (hsv[1] * hsv[2]).toDouble()
                if (wgt < 0.12) continue
                val rad = Math.toRadians(hsv[0].toDouble())
                x += Math.cos(rad) * wgt
                y += Math.sin(rad) * wgt
                sat += hsv[1] * wgt
                weight += wgt
            }
            b.recycle()
            if (weight < 4) return 0
            var hue = Math.toDegrees(Math.atan2(y, x)).toFloat()
            if (hue < 0) hue += 360f
            Color.HSVToColor(160, floatArrayOf(hue, (sat / weight).toFloat().coerceIn(0.45f, 0.85f), 0.75f))
        } catch (e: Exception) {
            0
        } finally {
            if (d == null) art.bounds = saved
        }
    }

    private fun tintTo(target: Int) {
        if (target == tintColor && tintAnim == null) return
        tintAnim?.cancel()
        val a = ValueAnimator.ofObject(ArgbEvaluator(), tintColor, target)
        a.duration = 700
        a.addUpdateListener {
            tintColor = it.animatedValue as Int
            // A low wash from the corner: a hint of the app's colour, not a filter over the film.
            shade.tone(Shades.WASH, tintColor)
            shade.set(Shades.WASH, Color.alpha(tintColor) / 255f)
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (tintAnim === animation) tintAnim = null
            }
        })
        tintAnim = a
        a.start()
    }

    private fun focusFirst() {
        // While the update screen is up, only its button takes focus.
        updateWall?.let { w ->
            w.findFocus() ?: (((w.getChildAt(0) as? ViewGroup)?.let { it.getChildAt(it.childCount - 1) })?.requestFocus())
            return
        }
        shiftTo(0)
        if (appsSide()) {
            (0 until buttons.childCount).map { buttons.getChildAt(it) }
                .firstOrNull { it.visibility == View.VISIBLE && it.isFocusable }?.requestFocus()
            return
        }
        (row.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        scroller.glideTo(0)
    }

    /** Platform to what came to it in the last days (its whole month stood under "bugün yeni", 26 Aralık). */
    private fun justCame(list: List<Pick>): Map<String, List<Pick>> =
        list.filter { !Remote.isHidden(it) }.flatMap(Arrivals::each).filter { it.provider.isNotEmpty() && Arrivals.fresh(it) }.groupBy { it.provider }

    /** Off the main thread (it asks the TV for its apps): app key to platform and its new titles, those listed since its list was last opened. */
    private fun newsFor(list: List<Pick>, today: String): Map<String, Pair<String, List<Pick>>> {
        val seen = prefs.platformSeen
        val out = HashMap<String, Pair<String, List<Pick>>>()
        for ((name, came) in justCame(list)) {
            val opened = seen.filter { it.endsWith("|$name") }.maxOfOrNull { it.substringBefore('|') }.orEmpty()
            val films = came.filter { Arrivals.listed(it) > opened }
            if (films.isEmpty() || opened >= today) continue
            val app = Apps.forPlatform(this, name) ?: continue
            if (out.containsKey(app.key)) continue
            out[app.key] = name to films
        }
        return out
    }

    /** First press on a card with a badge: what is new there; the app opens from the top line. */
    private fun showAppNews(app: AppEntry) {
        val (name, films) = appNews[app.key] ?: return launch(app)
        val today = prefs.pickDate
        prefs.platformSeen = prefs.platformSeen.filterNot { it.endsWith("|$name") }.toSet() + "$today|$name"
        val rows = listOf(TrailerActivity.accusative(name) + " aç" to "") +
            films.map { it.title to (if (it.isSeries) "Dizi" else "Film") + (if (it.imdb > 0) String.format(tr, "  ·  IMDb %.1f", it.imdb) else "") }
        val done = {
            handler.post {
                appNews = appNews.filterValues { it.first != name }
                refreshDock()
            }
        }
        Dialogs.list(this, "${TrailerActivity.locative(name)} yeni", rows,
            subtitle = "Bir yapıma bas, sayfası açılsın; ya da doğrudan uygulamaya geç.", icon = R.drawable.ic_tv,
            cancel = { done() }) { i ->
            done()
            if (i == 0) launch(app) else openDetail(films[i - 1], null, null)
        }
    }

    /** From the bell's "Netflix: 4 yeni yapım": all of them in a list; one film opens its page straight away. */
    private fun showPlatformNews(name: String, films: List<Pick>) {
        if (films.size == 1) {
            openDetail(films.first(), null, null)
            return
        }
        Thread {
            val app = Apps.forPlatform(this, name)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val head = if (app != null) listOf(TrailerActivity.accusative(name) + " aç" to "") else emptyList()
                val rows = head + films.map {
                    it.title to (if (it.isSeries) "Dizi" else "Film") + (if (it.imdb > 0) String.format(tr, "  ·  IMDb %.1f", it.imdb) else "")
                }
                Dialogs.list(this, "${TrailerActivity.locative(name)} yeni", rows,
                    subtitle = "Bir yapıma bas, sayfası açılsın.", icon = R.drawable.ic_tv) { i ->
                    if (app != null && i == 0) launch(app) else openDetail(films[i - head.size], null, null)
                }
            }
        }.start()
    }

    /** Opens [app]; from a tile ([from]) the app grows out of it, as on Apple TV (and feels quicker). */
    private fun launch(app: AppEntry, from: View? = null) {
        prefs.markUsed(app.key)
        HomeButtonService.opened(app.pkg)
        open(Apps.launchIntent(app), from)
    }

    private fun open(i: Intent, from: View? = null) {
        try {
            val grow = from?.takeIf { it.isAttachedToWindow && it.width > 0 && !Fx.lite }
                ?.let { android.app.ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), grow)
        } catch (e: Exception) {
            Glass.toast(this, "Açılamadı")
        }
    }

    private fun askWhatToWatch() {
        val films = (allPicks + top10 + genrePools.flatMap { it.second }).filter { it.key !in skipNow && watchableTonight(it) }
        if (films.isEmpty()) {
            Glass.toast(this, "Film listesi henüz yüklenmedi")
            return
        }
        // Sinema Gecesi: one film picked and made ready, instead of questions first.
        CinemaNightActivity.open(this, films)
    }

    /**
     * A film that can be watched at home tonight: out already (not "coming soon"), and if it is
     * still only in cinemas, out on a platform or digitally too. Series are not suggested here.
     */
    private fun watchableTonight(p: Pick): Boolean {
        if (p.isSeries) return false
        val thisYear = Calendar.getInstance().get(Calendar.YEAR)
        if ((p.year.take(4).toIntOrNull() ?: 0) > thisYear) return false
        if ((daysUntil(p.release) ?: 0) > 0) return false
        val inCinemaOnly = cinema.any { it.key == p.key } || soon.any { it.key == p.key }
        if (!inCinemaOnly) return true
        val digitalOut = daysUntil(p.digital)?.let { it <= 0 } == true
        return digitalOut || p.where.isNotEmpty() || p.provider.isNotEmpty()
    }

    /** Google TV's own search (voice or typed). */
    /**
     * Search LeXia's own film list by voice (the remote's microphone through Android's speech screen),
     * or by typing where the TV has no speech input.
     */
    private fun findFilm() {
        val voice = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Film ya da dizi adını söyle")
            .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        if (voice.resolveActivity(packageManager) != null) {
            try {
                startActivityForResult(voice, REQ_VOICE)
                return
            } catch (e: Exception) {
            }
        }
        Dialogs.input(this, "Film ya da dizi ara", "") { showFound(listOf(it)) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val heard = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) ?: return
        showFound(heard)
    }

    /** Films whose title holds what was said (any of the speech guesses); one opens, several are listed. */
    private fun showFound(queries: List<String>) {
        fun norm(s: String) = Typo.norm(s)
        val pool = (allPicks + top10 + top10tv + cinema + soon + genrePools.flatMap { it.second } + history + platformList)
            .filter { it.title.isNotEmpty() }.distinctBy { it.key }
        val wanted = queries.map { norm(it) }.filter { it.length >= 2 }
        // "YouTube", "Netflix'i aç": an app's name opens the app instead of searching films.
        val apps = Apps.all(this)
        for (q in wanted) {
            val bare = q.replace(Regex(" ?(i|yi|u|yu|ı|yı|ü|yü)? ?(ac|aç)$"), "").trim()
            val app = apps.firstOrNull { norm(it.label) == bare || norm(it.label) == q }
                ?: apps.firstOrNull { val l = norm(it.label); bare.length >= 4 && (l.startsWith(bare) || bare.startsWith(l)) && l.length >= 4 }
            if (app != null) {
                launch(app)
                return
            }
        }
        val found = pool.filter { p ->
            val t = norm(p.title)
            wanted.any { q -> t.contains(q) || q.split(' ').filter { it.length > 1 }.let { w -> w.isNotEmpty() && w.all { t.contains(it) } } }
        }.take(12)
        val said = queries.firstOrNull().orEmpty()
        when {
            found.size == 1 -> openDetail(found[0], null, null)
            // Everything else: every film, series and person TMDB knows (Turkish series and platforms' too).
            BuildConfig.TMDB_API_KEY.isNotBlank() -> SearchAll.run(this, said, pool)
            found.isNotEmpty() -> Dialogs.list(
                this, "“$said”", found.map { it.title to listOf(if (it.isSeries) "Dizi" else "Film", it.year).filter { s -> s.isNotEmpty() }.joinToString(" · ") },
                "LeXia'nın bugünkü listesinden", R.drawable.ic_search
            ) { openDetail(found[it], null, null) }
            else -> Dialogs.list(
                this, "“$said” bulunamadı", listOf("TV'nin kendi aramasında ara" to "", "Tekrar söyle" to ""),
                "LeXia yalnızca bugünkü film listesinde arar.", R.drawable.ic_search
            ) { if (it == 0) openSearch() else findFilm() }
        }
    }

    private fun openSearch() {
        val tries = listOf(
            Intent("android.search.action.GLOBAL_SEARCH"),
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_WEB_SEARCH)
        )
        for (i in tries) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (i.resolveActivity(packageManager) == null) continue
            try {
                startActivity(i)
                return
            } catch (e: Exception) {
            }
        }
        Glass.toast(this, "Arama bu TV'de açılamadı. Kumandadaki mikrofon tuşunu deneyebilirsin.", long = true)
    }

    private fun trailer(p: Pick) {
        // The home screen's trailer is playing this film: the trailer page carries on from there.
        val at = if (::heroTrailer.isInitialized && heroTrailer.active && picks.getOrNull(pickIndex)?.key == p.key) heroTrailer.where() else null
        TrailerActivity.find(this, p, at)
    }

    // ---------- Watchlist ----------

    private fun inList(p: Pick) = prefs.watchlist.any { it.key == p.key }

    private fun toggleList() {
        val p = picks.getOrNull(pickIndex) ?: return
        val list = prefs.watchlist
        val adding = list.none { it.key == p.key }
        prefs.watchlist = if (!adding) list.filter { it.key != p.key } else listOf(p) + list
        if (adding) Sound.event(Sound.ADD)
        updateListBtn()
        refreshShelf()
    }

    private fun updateListBtn() {
        val p = picks.getOrNull(pickIndex) ?: return
        listBtn.text = if (inList(p)) "✓   Listemde" else "+   Listeme ekle"
        HomeLook.relabel(heroList, if (inList(p)) "Listemde" else "Listeme ekle", if (inList(p)) R.drawable.ic_bookmark_on else R.drawable.ic_bookmark)
    }

    private fun refreshShelf() {
        val list = prefs.watchlist
        // With the one put first: chosen while it was first already, its "SIRADAKİ" card did not come.
        val sig = list.joinToString("|") { it.key } + "#" + Episodes.version + "#" + prefs.listNext
        if (sig == shelfSig) return
        shelfSig = sig
        shelfRow.removeAllViews()
        list.forEachIndexed { i, p -> shelfRow.addView(shelfCard(p, next = i == 0 && p.key == prefs.listNext)) }
        if (list.isEmpty()) shelfRow.addView(emptyListCard())
        shelfRow.addView(libraryCard(beside = list.isNotEmpty()))
        showTopRows()
    }

    /**
     * The row's last card: Kütüphanem (what was watched, Listem and reminders together). [beside]
     * film cards it keeps the room of their name under it, so it stands level with their pictures.
     */
    private fun libraryCard(beside: Boolean): View {
        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        val inner = ui.vbox()
        inner.gravity = Gravity.CENTER
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_library)
        inner.addView(icon, ui.ll(ui.u(54), ui.u(54)))
        val name = ui.text("Kütüphanem", 24, C.TEXT, 700)
        name.gravity = Gravity.CENTER
        inner.addView(name, ui.ll(ui.wrap, ui.wrap, top = 12))
        card.addView(inner, ui.fl(ui.match, ui.match))
        fun style(f: Boolean) {
            card.background = if (f) ui.round(Color.WHITE, D.CARD) else ui.round(C.GLASS, D.CARD, 1)
            icon.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
            name.setTextColor(if (f) C.INK else C.TEXT)
        }
        style(false)
        card.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(card, f, 1.1f, 30)
            if (f) {
                shiftTo(levelOf("list"))
                tintTo(0)
            }
        }
        card.setOnClickListener { openHistory() }
        col.addView(card, ui.ll(ui.u(300), ui.u(169)))
        if (beside) col.addView(ui.text("", 20, C.TEXT, 500).also { it.visibility = View.INVISIBLE }, ui.ll(ui.u(300), ui.wrap, top = 16))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 30)
        return col
    }

    private fun shelfCard(p: Pick, next: Boolean = false): View {
        return shelfCardInner(p, next).also { col ->
            val card = (col as ViewGroup).getChildAt(0)
            card.isLongClickable = true
            card.setOnLongClickListener {
                (card.getTag(R.id.lexia_menu) as? Runnable)?.run() ?: rowMenu("list", card)
                true
            }
        }
    }

    /** Listem with nothing in it: how to fill it, and OK goes to this week's Top 10. */
    private fun emptyListCard(): View {
        val card = ui.hbox()
        card.isFocusable = true
        card.isClickable = true
        card.setPadding(ui.u(34), ui.u(20), ui.u(44), ui.u(20))
        val e = ui.emptyState(R.drawable.ic_list, "", "", size = 0)
        val icon = e.getChildAt(0)
        e.removeView(icon)
        card.addView(icon, ui.ll(ui.u(120), ui.u(120)))
        val col = ui.vbox()
        col.addView(ui.text("Listen henüz boş", 26, C.TEXT, 700))
        val sub = ui.text("Beğendiğin filmde “Listeme ekle”ye bas, burada dursun. OK: bu haftanın Top 10'una git.", 19, C.TEXT3, 400)
        sub.setLineSpacing(0f, 1.2f)
        sub.maxWidth = ui.u(560)
        col.addView(sub, ui.ll(ui.wrap, ui.wrap, top = 8))
        card.addView(col, ui.ll(ui.wrap, ui.wrap, left = 18))
        fun style(f: Boolean) {
            card.background = if (f) ui.round(Color.argb(60, 255, 255, 255), D.CARD, 2, Color.WHITE) else ui.round(C.GLASS, D.CARD, 1)
        }
        style(false)
        card.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(card, f, 1.04f, 20)
            if (f) {
                shiftTo(levelOf("list"))
                tintTo(0)
            }
        }
        card.setOnClickListener {
            val target = if (topShelf.visibility == View.VISIBLE) topRow else tvRow
            (target.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
        card.isLongClickable = true
        card.setOnLongClickListener {
            rowMenu("list", card)
            true
        }
        card.layoutParams = ui.ll(ui.wrap, ui.u(169))
        return card
    }

    private fun shelfCardInner(p: Pick, next: Boolean = false): View {
        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        episodeBadge(p)?.let { addBadge(card, it, episode = true) }
        val fx = Fx.decorate(ui, card, D.CARD)
        // Sıradaki: the film chosen to watch next, wider, with a "SIRADAKİ" tag and a frame in the film's colour.
        val tag = if (next) ui.text("SIRADAKİ", 14, Color.WHITE, 800).also {
            it.letterSpacing = 0.12f
            it.setPadding(ui.u(12), ui.u(5), ui.u(12), ui.u(5))
            it.background = ui.round(Color.argb(200, 20, 20, 24), 20)
            card.addView(it, FrameLayout.LayoutParams(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START).apply { leftMargin = ui.u(14); topMargin = ui.u(14) })
        } else null
        loadThumb(p.backdrop, img, ui.u(if (next) 420 else 300)) { b ->
            if (tag == null) return@loadThumb
            val c = Fx.accent(b).takeIf { it != 0 } ?: Color.WHITE
            tag.background = ui.round(c, 20)
            tag.setTextColor(if (Color.luminance(c) > 0.55) C.INK else Color.WHITE)
            card.foreground = ui.round(Color.TRANSPARENT, D.CARD, 3, c)
        }

        val label = ui.text(p.title, 20, C.TEXT, 500)
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.alpha = 0f

        card.setOnFocusChangeListener { _, f ->
            ui.lift(card, f, 1.1f, 30)
            fx(f)
            label.animate().alpha(if (f) 1f else 0f).translationY(if (f) ui.uf(6) else 0f).setDuration(D.FAST).start()
            if (f) {
                shiftTo(levelOf("list"))
                tintTo(0)
            }
        }
        // OK opens the film (TV, 29 Kasım: it only opened a menu); the menu is on a long press.
        card.setTag(R.id.lexia_pick, p)
        card.setOnClickListener { openDetail(p, card, img) }
        card.setTag(R.id.lexia_menu, Runnable {
            showMenu(
                p.title,
                listOf(
                    "Detaylar" to { closeMenu(false); openDetail(p, card, img) },
                    "Öne çıkar" to { closeMenu(false); feature(p) },
                    (if (next) "Sıradakinden çıkar" else "Sıradaki yap") to {
                        closeMenu(false)
                        prefs.listNext = if (next) "" else p.key
                        prefs.watchlist = prefs.watchlist
                        refreshShelf()
                        (shelfRow.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
                    },
                    "Fragmanı izle" to { closeMenu(); trailer(p) },
                    "Listeden çıkar" to {
                        closeMenu(false)
                        dropFromList(listOf(p))
                    },
                    "Satır seçenekleri" to { closeMenu(false); rowMenu("list", card) }
                ),
                card
            )
        })
        val w = if (next) 420 else 300
        col.addView(card, ui.ll(ui.u(w), ui.u(if (next) 236 else 169)))
        col.addView(label, ui.ll(ui.u(w), ui.wrap, top = 16))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 30)
        return col
    }

    private fun loadThumb(path: String, into: ImageView, width: Int, done: ((Bitmap) -> Unit)? = null) {
        if (path.isEmpty()) return
        // By width too: the wide "Sıradaki" card never takes a small card's copy, stretched.
        val key = "$path@$width"
        thumbs[key]?.let {
            into.setImageBitmap(it)
            done?.invoke(it)
            return
        }
        into.setImageDrawable(Fx.Shimmer(C.CARD, 0f))
        Img.run(this) {
            if (width >= Img.TINY_FROM) Img.tinyFirst(this, path, "https://image.tmdb.org/t/p/w780$path", into) { true }
            val bmp = Net.bitmap("https://image.tmdb.org/t/p/w780$path", width, true)
            runOnUiThread {
                if (bmp != null) {
                    thumbs[key] = bmp
                    Fx.fadeIn(into, bmp)
                    done?.invoke(bmp)
                }
            }
        }
    }

    /** Show a watchlist film in the hero. */
    private fun feature(p: Pick) {
        var i = picks.indexOfFirst { it.key == p.key }
        if (i < 0) {
            picks = picks + p
            i = picks.size - 1
        }
        pickIndex = i
        showPick()
        shiftTo(0)
        heroPlay.requestFocus()
    }

    /** Slide the screen up to reveal a row below the apps, like tvOS. 0 = top, n = n-th row under the apps. */
    private fun shiftTo(target: Int) {
        if (target == level) return
        level = target
        // Down in the rows the trailer stops; back on the film it starts again after a while.
        if (target > 0) stopHeroTrailer() else queueHeroTrailer()
        // Down in the rows no film stands behind: the poster under the remote opens in its place.
        stage.animate().alpha(if (target > 0) 0f else 1f).setDuration(D.MED).start()
        weather(true)
        heroRest()
        Motion.to(root, Motion.AWAY_Y, -rise(target).toFloat(), pull = Motion.PAGE)
        for (v in listOf(hero, strip.view, quick)) v.animate().alpha(if (target > 0) 0f else 1f).setDuration(D.MED).start()
        fadeRows()
    }

    /** The rows on the screen or coming to it are lit; those that went up under the menu are not. */
    private fun fadeRows() {
        val visible = prefs.rowOrder.filter { shelfOf(it).first.visibility == View.VISIBLE }
        for (id in visible) shelfOf(id).first.animate().alpha(if (levelOf(id) < level) 0f else 1f).setDuration(D.MED).start()
        scroller.animate().alpha(if (level <= 0) 1f else 0f).setDuration(D.MED).start()
        pictures()
    }

    /**
     * The posters near the screen have their pictures, the others give them back: twenty rows of large posters at
     * once would be more than a TV has room for. What was seen lately is still kept ([Img]) and comes back at once.
     */
    private fun pictures() {
        if (!::strip.isInitialized) return
        val visible = prefs.rowOrder.filter { shelfOf(it).first.visibility == View.VISIBLE }
        val here = visible.count { levelOf(it) <= level }
        visible.forEachIndexed { i, id ->
            val near = i + 1 in here - 1..here + 2
            val far = i + 1 < here - 3 || i + 1 > here + 4
            if (!near && !far) return@forEachIndexed
            val cards = ((shelfOf(id).first as ViewGroup).getChildAt(1) as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return@forEachIndexed
            for (k in 0 until cards.childCount) {
                val img = ((cards.getChildAt(k) as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? ImageView ?: continue
                val load = img.getTag(R.id.lexia_load) as? Runnable ?: continue
                if (near && img.drawable == null) load.run()
                else if (far && img.drawable != null) { img.tag = null; img.setImageDrawable(null) }
            }
        }
    }

    // ---------- Menus and panel ----------

    private fun rowMenu(id: String, owner: View) {
        val name = rowTitle(id) ?: return
        val tidy = ArrayList<Pair<String, () -> Unit>>()
        if (id == "cont") {
            (owner.getTag(R.id.lexia_pick) as? Pick)?.let { p ->
                val memory = SeriesMemory(playback)
                val waiting = if (memory.fresh(p) != null) memory.place(p)?.waiting.orEmpty() else emptyList()
                for ((title, _, eps) in elsewhere(waiting)) tidy.add(title to { closeMenu(); watchedElsewhere(p, eps) })
                tidy.add("Yarım kalanlar'dan çıkar" to { closeMenu(false); dropFromContinue(p) })
                tidy.add(Leave.LABEL to { closeMenu(false); dislike(p) })
                if (p.isSeries) tidy.add(SeriesMemory.LET_GO to { closeMenu(false); letGo(p); focusContinue() })
            }
        }
        if (id in OwnRows.SLOTS) tidy.add("Bu satırı kaldır" to { closeMenu(false); dropOwnRow(id) })
        if (id == "list") {
            // Tidy Listem in one press: what you watched, and what has waited over a month.
            val seen = prefs.watched
            val watched = prefs.watchlist.filter { it.key in seen }
            val added = prefs.listAdded
            val month = System.currentTimeMillis() - 30 * 86400_000L
            val old = prefs.watchlist.filter { (added[it.key] ?: Long.MAX_VALUE) < month }
            tidy.add("Bu ay platformlarda yeni" to { closeMenu(false); PlatformMonthActivity.open(this) })
            if (watched.isNotEmpty()) tidy.add("İzlediklerimi çıkar (${watched.size})" to { closeMenu(false); dropFromList(watched) })
            if (old.isNotEmpty()) tidy.add("Bir aydan eskileri çıkar (${old.size})" to { closeMenu(false); dropFromList(old) })
        }
        showMenu(
            name,
            tidy + listOf(
                "Satırı taşı" to { closeMenu(false); startRowMove(id, owner) },
                "Satırı gizle" to {
                    closeMenu(false)
                    prefs.toggleRow(id)
                    showTopRows()
                    focusFirst()
                    Glass.toast(this, "“$name” gizlendi. Ayarlar › Ana ekran › Satırlar'dan geri açabilirsin.", long = true)
                }
            ),
            owner
        )
    }

    private fun dropFromList(films: List<Pick>) {
        val keys = films.map { it.key }.toSet()
        val back = prefs.keepList()
        prefs.watchlist = prefs.watchlist.filter { it.key !in keys }
        fun redraw() {
            refreshShelf()
            updateListBtn()
            val c = shelfRow.getChildAt(0)
            if (shelf.visibility == View.VISIBLE && c != null) {
                if (prefs.watchlist.isEmpty()) c.requestFocus() else (c as? ViewGroup)?.getChildAt(0)?.requestFocus()
            } else focusFirst()
        }
        redraw()
        Glass.undo(this, if (films.size == 1) "“${films[0].title}” Listem'den çıkarıldı" else "${films.size} yapım Listem'den çıkarıldı") {
            back()
            redraw()
        }
    }

    private fun startRowMove(id: String, owner: View) {
        movingRow = id
        rowOwner = owner
        owner.requestFocus()
        val v = shelfOf(id).first
        v.background = ui.round(Color.argb(28, 255, 255, 255), 28, 2, Color.argb(150, 255, 255, 255))
        hint.text = "▲ ▼  ile satırı taşı     ·     OK ile bitir"
        hint.visibility = View.VISIBLE
        hint.alpha = 0f
        hint.animate().alpha(1f).setDuration(D.FAST).start()
    }

    /** Moves the row past the next visible row above or below it. */
    private fun moveRow(d: Int) {
        val id = movingRow ?: return
        val order = prefs.rowOrder
        var j = order.indexOf(id) + d
        while (j in order.indices && shelfOf(order[j]).first.visibility != View.VISIBLE) j += d
        if (j !in order.indices) return
        prefs.moveRow(id, j - order.indexOf(id))
        arrangeRows()
        level = -1
        shiftTo(levelOf(id))
        rowOwner?.requestFocus()
    }

    private fun endRowMove() {
        val id = movingRow ?: return
        movingRow = null
        shelfOf(id).first.background = null
        rowOwner?.requestFocus()
        rowOwner = null
        hint.animate().alpha(0f).setDuration(D.FAST).withEndAction { hint.visibility = View.GONE }.start()
    }

    private fun appMenu(app: AppEntry, col: View) {
        showMenu(
            app.label,
            listOf(
                "Taşı" to { closeMenu(false); startMove(col) },
                "Ana ekrandan çıkar" to {
                    closeMenu(false)
                    prefs.toggleFavorite(app.key)
                    refreshDock(force = true)
                    Glass.toast(this, "Çıkarıldı  ·  “Tüm uygulamalar”dan geri eklenir", long = true)
                },
                "Uygulama bilgisi" to {
                    closeMenu()
                    HomeButtonService.pause()
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
                },
                "Kaldır" to {
                    closeMenu()
                    Dialogs.pin(this, {
                        HomeButtonService.pause()
                        open(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")))
                    })
                }
            ),
            (col as ViewGroup).getChildAt(0)
        )
    }

    private fun showMenu(title: String, items: List<Pair<String, () -> Unit>>, owner: View) {
        if (menu != null || moving != null) return
        val layer = FrameLayout(this)
        layer.setBackgroundColor(Color.argb(170, 0, 0, 0))
        layer.isClickable = true

        val card = ui.vbox()
        card.background = ui.round(Color.parseColor("#F6151619"), 32, 1, C.LINE)
        card.setPadding(ui.u(28), ui.u(34), ui.u(28), ui.u(24))
        card.elevation = ui.uf(40)
        card.clipChildren = false
        val name = ui.text(title, 28, C.TEXT, 800)
        name.letterSpacing = -0.03f
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        card.addView(name, ui.ll(ui.match, ui.wrap, left = 28, bottom = 18))
        var first: View? = null
        for ((label, action) in items) {
            val r = menuRow(label)
            r.setOnClickListener { action() }
            card.addView(r, ui.ll(ui.match, ui.u(74), bottom = 4))
            if (first == null) first = r
        }
        layer.addView(card, ui.fl(ui.u(560), ui.wrap, Gravity.CENTER))
        showOverlay(layer, first, owner)
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.animate().scaleX(1f).scaleY(1f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
    }

    /** Quick settings, sliding in from the right like Control Center. */
    private fun openPanel() {
        if (menu != null) return
        val layer = FrameLayout(this)
        layer.setBackgroundColor(Color.argb(ui.dimAlpha(), 0, 0, 0))
        layer.isClickable = true

        val panel = ui.vbox()
        val r = ui.uf(36)
        panel.background = GradientDrawable().apply {
            setColor(Color.parseColor("#F6121317"))
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            setStroke(maxOf(1, ui.u(1)), C.LINE)
        }
        panel.elevation = ui.uf(40)
        panel.clipChildren = false
        // The chosen row grows into the room at the sides.
        panel.clipToPadding = false
        panel.setPadding(ui.u(40), ui.u(62), ui.u(40), ui.u(40))

        val clock = newClock()
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.uf(76))
        clock.setTextColor(C.TEXT)
        clock.typeface = ui.font(800)
        clock.letterSpacing = -0.05f
        clock.includeFontPadding = false
        panel.addView(clock, ui.ll(ui.wrap, ui.wrap, left = 4))
        panel.addView(ui.text(dateText.text, 20, C.TEXT2, 600), ui.ll(ui.wrap, ui.wrap, left = 6, top = 6, bottom = 34))

        panel.addView(HomeLook.eyebrow(ui, "LEXIA"), ui.ll(ui.wrap, ui.wrap, left = 4, bottom = 14))
        fun card(label: String, icon: Int, tone: String, goes: Boolean = false, press: (PanelCard) -> Unit): PanelCard {
            val c = PanelCard(label, icon, Color.parseColor(tone), goes)
            c.view.setOnClickListener { press(c) }
            panel.addView(c.view, ui.ll(ui.match, ui.u(88), bottom = 10))
            return c
        }
        val own = card("LeXia ayarları", R.drawable.ic_gear, "#D2FC58", goes = true) {
            closeMenu()
            idleOff()
            Fx.backdrop = pageBackdrop()
            startActivity(Intent(this, SettingsActivity::class.java))
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
        // OK goes to the next step in its place; no page opens (kullanıcı onayı, 31 Aralık).
        card("Uyku zamanlayıcı", R.drawable.ic_clock, "#5B6CFF") { c ->
            Sleep.next(this)
            c.say(Sleep.text(prefs.clock24))
        }.say(Sleep.text(prefs.clock24))
        card("Ekran koruyucuyu başlat", R.drawable.ic_moon, "#8B5CF6") {
            closeMenu()
            if (picks.isEmpty() || !prefs.showPicks) Glass.toast(this, "Ekran koruyucu için ana ekranda film olmalı")
            // (The panel has left the screen first.)
            else handler.postDelayed({ if (hasWindowFocus()) enterIdle(force = true) }, D.MED)
        }
        var line: UpdateLine? = null
        val update = card("Güncelleme", R.drawable.ic_update, "#F5A524") { line?.press() }
        line = UpdateLine(this) { update.say(line?.text.orEmpty()) }
        update.say(line.text)
        val first = own.view

        panel.addView(HomeLook.eyebrow(ui, "TELEVİZYON"), ui.ll(ui.wrap, ui.wrap, left = 4, top = 18, bottom = 14))
        val ways = listOf(
            Triple("Wi-Fi ve internet", R.drawable.ic_wifi to "#00A8E1", SystemSettings.Screen.NETWORK),
            Triple("Bluetooth ve kumanda", R.drawable.ic_bluetooth to "#5B6CFF", SystemSettings.Screen.BLUETOOTH),
            Triple("Ekran ve ses", R.drawable.ic_tv to "#F5A524", SystemSettings.Screen.DISPLAY_SOUND),
            Triple("Android ayarları", R.drawable.ic_apps to "#2FB344", SystemSettings.Screen.ALL)
        )
        for (pair in ways.chunked(2)) {
            val row = ui.hbox()
            row.clipChildren = false
            pair.forEachIndexed { i, (label, look, screen) ->
                val box = panelBox(label, look.first, Color.parseColor(look.second))
                box.setOnClickListener {
                    closeMenu()
                    SystemSettings.open(this, screen)
                }
                row.addView(box, ui.ll(0, ui.match, left = if (i == 0) 0 else 12, weight = 1f))
            }
            panel.addView(row, ui.ll(ui.match, ui.u(118), bottom = 12))
        }

        layer.addView(panel, ui.fl(ui.u(560), ui.match, Gravity.END))
        showOverlay(layer, first, gear)
        panel.translationX = ui.uf(560)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    private fun panelPlate(tone: Int): GradientDrawable =
        ui.gradient(GradientDrawable.Orientation.TL_BR, Fx.blend(C.SURFACE, tone, 0.12f), C.SURFACE, C.SURFACE, radius = 22).apply { setStroke(maxOf(1, ui.u(1)), C.LINE) }

    private fun panelRing(v: View) = v.setOnFocusChangeListener { _, f ->
        v.foreground = if (f) HomeLook.Ring(ui, 22) else null
        ui.lift(v, f, 1.02f, 10)
    }

    /** A choice of the side panel, as Ayarlar's own cards: its sign on its colour, its name and how it stands ([say]); [goes]: it opens a page. */
    private inner class PanelCard(label: String, icon: Int, tone: Int, goes: Boolean) {
        val view = ui.hbox()
        private val name = ui.text(label, 23, C.TEXT, 700)
        private val state = ui.text("", 17, C.TEXT2, 500)

        init {
            view.isFocusable = true
            view.isClickable = true
            view.contentDescription = label
            view.gravity = Gravity.CENTER_VERTICAL
            view.setPadding(ui.u(18), 0, ui.u(20), 0)
            view.background = panelPlate(tone)
            view.addView(ui.sign(icon, tone, 54), ui.ll(ui.u(54), ui.u(54), right = 20))
            val words = ui.vbox()
            name.maxLines = 1
            words.addView(name)
            state.maxLines = 1
            state.ellipsize = TextUtils.TruncateAt.END
            state.visibility = View.GONE
            words.addView(state, ui.ll(ui.match, ui.wrap, top = 1))
            view.addView(words, ui.ll(0, ui.wrap, weight = 1f))
            if (goes) {
                val go = ImageView(this@MainActivity)
                go.setImageResource(R.drawable.ic_chevron_right)
                go.setColorFilter(C.TEXT3, PorterDuff.Mode.SRC_IN)
                view.addView(go, ui.ll(ui.u(26), ui.u(26)))
            }
            panelRing(view)
        }

        fun say(s: String) {
            state.text = s
            state.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** One of the TV's own pages, a small box: its sign over its name. */
    private fun panelBox(label: String, icon: Int, tone: Int): View {
        val v = ui.vbox()
        v.isFocusable = true
        v.isClickable = true
        v.contentDescription = label
        v.gravity = Gravity.CENTER_VERTICAL
        v.setPadding(ui.u(16), 0, ui.u(10), 0)
        v.background = panelPlate(tone)
        v.addView(ui.sign(icon, tone, 44), ui.ll(ui.u(44), ui.u(44)))
        val name = ui.text(label, 18, C.TEXT, 700)
        Fx.fitName(name, ui.u(206))
        v.addView(name, ui.ll(ui.wrap, ui.wrap, top = 10))
        panelRing(v)
        return v
    }

    private fun showOverlay(layer: FrameLayout, first: View?, owner: View) {
        // Frosted glass: a blurred copy of the screen behind the panel or menu.
        // Copied by the graphics chip before the menu is drawn, a frame later; the page is not
        // drawn again by hand (that froze the remote for a moment when a menu opened).
        Fx.blurWindow(this, 12, 2) { blur ->
            if (blur != null) layer.background = android.graphics.drawable.LayerDrawable(
                arrayOf(
                    android.graphics.drawable.BitmapDrawable(resources, blur),
                    android.graphics.drawable.ColorDrawable(Color.argb(ui.dimAlpha(), 0, 0, 0))
                )
            )
        }
        if (layer.background == null) layer.background = android.graphics.drawable.ColorDrawable(Color.argb(ui.dimAlpha() + 40, 0, 0, 0))
        frame.addView(layer, ui.fl(ui.match, ui.match))
        menu = layer
        menuOwner = owner
        first?.requestFocus()
        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        layer.alpha = 0f
        layer.animate().alpha(1f).setDuration(D.FAST).start()
    }

    private fun menuRow(label: String): TextView {
        val t = ui.text(label, 24, C.TEXT, 700)
        t.gravity = Gravity.CENTER_VERTICAL
        t.setPadding(ui.u(26), 0, ui.u(26), 0)
        t.isFocusable = true
        t.isClickable = true
        t.setOnFocusChangeListener { _, f ->
            t.background = if (f) ui.round(Color.WHITE, D.PLATE) else null
            t.setTextColor(if (f) C.INK else C.TEXT)
            ui.lift(t, f, 1.03f, 10)
        }
        return t
    }

    private fun closeMenu(refocus: Boolean = true) {
        val layer = menu ?: return
        menu = null
        sidePanel = null
        bellPanel = null
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        frame.removeView(layer)
        if (refocus) menuOwner?.requestFocus()
        menuOwner = null
    }

    // ---------- Move mode ----------

    private fun currentKeys(): List<String> =
        (0 until row.childCount).mapNotNull { (row.getChildAt(it).tag as? String)?.takeIf { k -> k != ALL_APPS } }

    private fun startMove(col: View) {
        val card = (col as ViewGroup).getChildAt(0)
        moving = col
        card.requestFocus()
        val a = ObjectAnimator.ofFloat(card, View.ROTATION, -1.2f, 1.2f)
        a.duration = 140
        a.repeatCount = ValueAnimator.INFINITE // loop-ok: only while an app is being moved
        a.repeatMode = ValueAnimator.REVERSE
        a.start()
        wiggle = a
        hint.text = "◀ ▶  ile taşı     ·     OK ile bitir"
        hint.visibility = View.VISIBLE
        hint.alpha = 0f
        hint.animate().alpha(1f).setDuration(D.FAST).start()
    }

    private fun moveBy(col: View, d: Int) {
        val i = row.indexOfChild(col)
        val n = i + d
        // The "Tüm uygulamalar" card stays last.
        val last = if (row.getChildAt(row.childCount - 1)?.tag == ALL_APPS) row.childCount - 2 else row.childCount - 1
        if (i < 0 || n < 0 || n > last) return
        row.removeViewAt(i)
        row.addView(col, n)
        (col as ViewGroup).getChildAt(0).requestFocus()
    }

    private fun endMove() {
        val col = moving ?: return
        moving = null
        wiggle?.cancel()
        wiggle = null
        (col as ViewGroup).getChildAt(0).rotation = 0f
        val keys = currentKeys()
        prefs.order = keys + prefs.order.filter { it !in keys }
        dockSig = dockSign(keys, appsSide())
        hint.animate().alpha(0f).setDuration(D.FAST).withEndAction { hint.visibility = View.GONE }.start()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A key ends the opening; while nothing of the home screen could be seen it does no more than that.
        opening?.let { o ->
            if (event.action != KeyEvent.ACTION_DOWN) return@let
            val unseen = o.covering
            o.finish()
            if (unseen && (event.keyCode in DRIFT_KEYS || Glass.isOk(event))) return true
        }
        // The screensaver stays on for the volume keys: the trailer's sound, or the TV's volume as always.
        if (idle && (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE)) {
            return if (saverVolumeKey(event)) true else super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastKeyAt = android.os.SystemClock.uptimeMillis()
            Fx.lastDir = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_DPAD_UP -> -2
                KeyEvent.KEYCODE_DPAD_DOWN -> 2
                else -> Fx.lastDir
            }
            // Depth: the picture behind slides a little against the move.
            if (!idle && level <= 0 && event.keyCode in DRIFT_KEYS) Fx.drift(Fx.lastDir, backA, backB)
        }
        if (event.action == KeyEvent.ACTION_DOWN) Sleep.onKey()
        // Kırmızı tuş on the screensaver: the film goes into Listem (or out), the screensaver goes on.
        if (idle && event.keyCode == KeyEvent.KEYCODE_PROG_RED) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) saverToggleList()
            return true
        }
        // ▶ on the screensaver: past this film, the screensaver goes on.
        if (idle && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && savedPicks != null && picks.size > 1) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) saverSkip()
            return true
        }
        // A number key: the search page, writing with the digits ("3863" = Dune).
        SearchActivity.digitOf(event.keyCode)?.let { d ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && updateWall == null && menu == null) {
                if (idle) exitIdle()
                if (::heroStage.isInitialized) heroStage.wake()
                SearchActivity.open(this, d.toString(), picks)
            }
            return true
        }
        // The remote's coloured keys open what Ayarlar › Renkli tuşlar says.
        colorAction(event.keyCode)?.let { act ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && updateWall == null) {
                if (idle) exitIdle()
                if (::heroStage.isInitialized) heroStage.wake()
                closeMenu(false)
                runColorAction(act)
            }
            return true
        }
        // The trailer had the whole screen: the first key brings the home screen back. OK opens
        // the film, Back only wakes; the arrows go on and move as usual.
        if (::heroStage.isInitialized && event.action == KeyEvent.ACTION_DOWN) {
            val wasOn = heroStage.on
            // The screensaver's trailer: OK opens that film (the screensaver ends under it).
            val film = picks.getOrNull(pickIndex)
            heroStage.wake()
            if (wasOn) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // Opened: it interested, so it rests only the usual week.
                    if (idle) markSaverTrailer(cut = false)
                    if (idle) exitIdle()
                    film?.let { openDetail(it, null, null) }
                    swallowUp = true
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    swallowUp = true
                    return true
                }
            }
        }
        // The remote rests again: with the trailer still playing, it takes the stage once more.
        if (::heroStage.isInitialized && event.action == KeyEvent.ACTION_UP && ::heroTrailer.isInitialized) {
            heroStage.rest(heroTrailer.active && level == 0 && menu == null)
        }
        if (swallowUp && event.action == KeyEvent.ACTION_UP) {
            swallowUp = false
            return true
        }
        if (morning != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                hideMorning()
                swallowUp = true
            }
            return true
        }
        if (idle) {
            // The first key only wakes the screen.
            if (event.action == KeyEvent.ACTION_DOWN) {
                exitIdle()
                swallowUp = true
            }
            return true
        }
        resetIdle()
        if (playKey(event)) return true
        // Somebody is here again: the release of a quiet spell (a menu left open) does not come in their middle.
        if (holdReleaseQueued || holdLet) holdScreen()
        if (event.action == KeyEvent.ACTION_DOWN && movingRow == null && moving == null) {
            // Right closes the side panel only from its right column (in the grid it moves across).
            if (sidePanel != null && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                val here = currentFocus
                val panelRoot = sidePanel as? ViewGroup
                val across = if (here != null && panelRoot != null)
                    android.view.FocusFinder.getInstance().findNextFocus(panelRoot, here, View.FOCUS_RIGHT) else null
                if (across == null) {
                    closeMenu()
                    return true
                }
            }
            val f = currentFocus
            if (menu == null && updateWall == null && appsSide() && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT &&
                f != null && atLeftEdge(f)
            ) {
                openSideApps(f)
                return true
            }
        }
        if (movingRow != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> moveRow(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> moveRow(1)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> endRowMove()
                }
            }
            return true
        }
        val col = moving ?: run {
            Fx.edgeNudge(this, event, ui)
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> moveBy(col, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> moveBy(col, 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> endMove()
            }
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (updateWall != null) return
        when {
            menu != null -> closeMenu()
            moving != null -> endMove()
            else -> focusFirst()
        }
    }

    /** When the Home key last brought us here, for "twice: Uygulama geçişi". */
    private var lastHome = 0L

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // Home pressed twice (by Android, or by our Home key helper): the strip of last used apps.
        val home = intent?.hasCategory(Intent.CATEGORY_HOME) == true || intent?.getBooleanExtra(HomeButtonService.HOME_KEY, false) == true
        if (home) {
            val now = android.os.SystemClock.uptimeMillis()
            val twice = now - lastHome < 700
            lastHome = if (twice) 0L else now
            if (twice || AppSwitcher.isOpen) {
                if (idle) exitIdle()
                closeMenu(false)
                if (!AppSwitcher.show(this) { app, from -> launch(app, from) } && twice) Glass.toast(this, "Henüz LeXia'dan bir uygulama açmadın")
                return
            }
        }
        if (idle) exitIdle()
        closeMenu(false)
        endMove()
        focusFirst()
        // Home pressed on the home screen itself (no onResume): look for a new version too, at
        // most every 2 minutes (TV, 29 Kasım: "Güncelleme geldi" did not show).
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastUpdateLook > UPDATE_LOOK_MS) {
            handler.removeCallbacks(updateCheck)
            handler.post(updateCheck)
        }
    }

    /** When a new version was last looked for (uptime); 0: not yet. */
    private var lastUpdateLook = 0L

    // ---------- Screensaver ----------

    /** While our film screensaver may run, stop the TV's own screensaver from replacing it. */
    private fun holdScreen() {
        handler.removeCallbacks(holdRelease)
        holdReleaseQueued = false
        holdLet = false
        if (prefs.saverMin > 0 && prefs.saverHoldMin != 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun resetIdle() {
        handler.removeCallbacks(idleTimer)
        if (prefs.saverMin > 0) handler.postDelayed(idleTimer, prefs.saverMin * 60000L)
    }

    private fun idleOff() = handler.removeCallbacks(idleTimer)

    private fun saverHasFilms() = prefs.saverMin > 0 && prefs.showPicks && picks.isNotEmpty()

    private fun enterIdle(force: Boolean = false) {
        if (idle || updateWall != null) return
        if (menu != null || moving != null || (!force && !hasWindowFocus()) || picks.isEmpty() || !prefs.showPicks) {
            resetIdle()
            // No screensaver to show (no films yet, "Günün filmleri" off): the screen is not held on
            // for ever either. After a while the TV's sleep setting has its say again, once per quiet
            // spell. A menu left open gets LeXia's screensaver over it.
            if (prefs.saverHoldMin != 0 && !holdReleaseQueued) {
                holdReleaseQueued = true
                handler.postDelayed(holdRelease, if (saverHasFilms()) PageSaver.LEFT_OPEN_MS else PageSaver.emptyHoldMin(prefs) * 60000L)
            }
            return
        }
        // The menu closed by itself meanwhile: its own release does not come in the screensaver's middle.
        handler.removeCallbacks(holdRelease)
        holdReleaseQueued = false
        stopHeroTrailer()
        if (::opener.isInitialized) opener.shut()
        idle = true
        heroRest()
        weather(true)
        saverKeys.watch(this, { idle && prefs.saverSound == 1 }) { if (::heroTrailer.isInitialized) heroTrailer else null }
        styleAmbient()
        // Screensaver plays films in cinemas and coming soon, one of each in turn; it starts on the
        // film that was on the screen, so the picture does not jump to another one.
        val onScreen = picks.getOrNull(pickIndex)?.takeIf { it.backdrop.isNotEmpty() }
        // Trailers shown lately wait at the back (SaverMemory).
        val list = (listOfNotNull(onScreen) + SaverMemory.order(prefs, saverFilms())).distinctBy { it.key }
        onScreen?.let { SaverScenes.first(it) }
        saverTrailerCount = 0
        saverMissed = 0
        saverAt = -1
        saverWords.clear()
        // The picture bright as a film's own: dark at its foot only, where the words and the clock stand
        // (as deep as the scene is bright there, [saverOn]), and a little at the screen's edge.
        for (i in listOf(Shades.SIDE, Shades.TOP)) shade.to(i, 0f, 1400)
        stageTo(1f, 1400)
        shade.suit(null, 1400)
        shade.to(Shades.EDGE, SaverWords.EDGE, 1400)
        if (list.size > 1) {
            savedPicks = picks
            savedIndex = pickIndex
            picks = list
            pickIndex = 0
            showPick()
        } else picks.getOrNull(pickIndex)?.let { p -> front?.let(Img::bitmapOf)?.let { saverOn(p, it) } ?: saverWords.say(p, saverSaid(p), 0) }
        content.animate().alpha(0f).setStartDelay(0).setDuration(1400).start()
        tintTo(0)
        ambient.visibility = View.VISIBLE
        ambient.animate().alpha(1f).setStartDelay(600).setDuration(1200).start()
        if (prefs.saverHoldMin > 0) handler.postDelayed(holdRelease, prefs.saverHoldMin * 60000L)
        schedule()
        Housekeeping.prefetch(this)
        Housekeeping.warmPictures(this)
        Housekeeping.putLogosRight(this)
        // "Sessiz fragman maratonu": the films' trailers, silent, one after another, until it is woken.
        // "Dönüşümlü": a few trailers, a few pictures, in turn.
        saverPlays = !saverLite && SaverTurn.plays(prefs.saverStyle)
        saverTurn = if (prefs.saverStyle == "mix") SaverTurn() else null
        handler.removeCallbacks(saverTrailer)
        if (saverTrailersOn()) handler.postDelayed(saverTrailer, 2_500)
    }

    private var saverTurn: SaverTurn? = null

    private fun saverTrailersOn() = idle && saverPlays

    /** Fragman sesi "Ses tuşuyla" on the screensaver: the volume keys are the trailer's, not the TV's. */
    private val saverKeys = SaverSoundKeys()

    /**
     * Volume keys on the screensaver: they never wake it. "Ses tuşuyla": the trailer's sound comes
     * in or goes without the TV's volume changing (true: the key is used); else the TV's volume.
     */
    private fun saverVolumeKey(event: KeyEvent): Boolean =
        prefs.saverSound == 1 && saverKeys.onKey(event, if (::heroTrailer.isInitialized) heroTrailer else null)

    /** Films in a row whose picture did not come; how deep the foot under the words is now. */
    private var saverMissed = 0
    /** The last film asked for when none came: the next turn goes on from there, not from the one that stayed. */
    private var saverAt = -1
    private var saverFoot = SaverWords.EDGE
    /** Films the screensaver has shown: the words' and the clock's place goes by it. */
    private var saverTurns = 0

    /** [p]'s picture is on the screensaver: now its words come, and its time and its trailer begin (kullanıcı, 24 Aralık). */
    private fun saverOn(p: Pick, picture: Bitmap) {
        saverMissed = 0
        SaverScenes.seen(p)
        saverFoot = SaverWords.foot(picture)
        shade.to(Shades.FOOT, saverFoot, 1200)
        SaverWords.place(saverTurns++).let { (x, y) ->
            saverWords.standAt(ui.uf(x), ui.uf(y))
            (ambientClock.parent as View).animate().translationX(ui.uf(x)).translationY(ui.uf(y)).setDuration(2400).start()
        }
        saverWords.say(p, saverSaid(p), filmColor())
        schedule()
        saverTrailerSoon()
    }

    /**
     * The next film's picture does not come: on to the one after it. After three the last one stays a while, its
     * words with it (with none shown yet, this one's over the dark). Only the pictures may be missing: a trailer
     * still plays.
     */
    private fun saverPassOver() {
        val stays = saverWords.film
        if (++saverMissed < if (stays == null) picks.size else SAVER_MISSED) return next()
        saverMissed = maxOf(saverMissed, SAVER_MISSED)
        imageToken++
        saverAt = pickIndex
        if (stays != null) pickIndex = picks.indexOfFirst { it.key == stays.key }.coerceAtLeast(0)
        else picks.getOrNull(pickIndex)?.let { saverWords.say(it, saverSaid(it), 0) }
        schedule()
        saverTrailerSoon()
    }

    /** The trailer of the film on the screensaver follows its picture, when it is the trailers' turn. */
    private fun saverTrailerSoon() {
        handler.removeCallbacks(saverTrailer)
        if (!saverTrailersOn()) return
        if (saverTurn?.trailers != false) handler.postDelayed(saverTrailer, 1_500) else saverTurn?.picture()
    }

    /** The film on the screensaver plays its trailer: silent, full screen. */
    private fun startSaverTrailer() {
        if (!saverTrailersOn() || !::heroTrailer.isInitialized) return
        val p = picks.getOrNull(pickIndex) ?: return
        // Its picture is still on the way: the trailer comes after it ([saverOn]).
        if (saverWords.film?.key != p.key) return
        if (p.homeTrailer.isBlank()) return
        // Shown lately: its picture only, unless every film's trailer was.
        if (!SaverMemory.allow(prefs, picks, p)) return
        saverTurn?.trailer()
        handler.removeCallbacks(rotate)
        progressAnim?.cancel()
        saverShown = false
        saverMarked = false
        if (saverTrailerCount++ > 0) {
            val card = saverCard ?: SaverNextCard(this, ui).also { c ->
                c.onGaveUp = { if (idle) ambient.animate().alpha(1f).setStartDelay(0).setDuration(600).start() }
                frame.addView(c, FrameLayout.LayoutParams(-1, -1))
                saverCard = c
            }
            card.show(p, inList(p), saverWords.heading)
            ambient.animate().cancel()
            ambient.animate().alpha(0f).setStartDelay(0).setDuration(450).start()
        }
        // Which film plays: its name stays small in the corner while the trailer is up.
        (saverTag ?: SaverNowTag(this, ui).also { t ->
            frame.addView(t, FrameLayout.LayoutParams(-1, -1))
            saverTag = t
        }).prepare(p, saverWords.heading)
        // Fragman sesi (Ayarlar › Ekran koruyucu): silent, on the volume key, or with sound.
        val mode = prefs.saverSound
        heroTrailer.sound = mode == 2 || saverKeys.heard
        heroTrailer.soundOnKey = mode == 1 && !saverKeys.heard
        heroTrailer.alone = true
        heroTrailer.start(p.homeTrailer, p)
    }

    /** The screensaver's words and clock make way for the trailer, and come back after it. */
    private fun saverTrailerShowing(on: Boolean) {
        if (on) {
            saverShown = true
            val card = saverCard?.showing == true
            saverCard?.trailerUp()
            saverTag?.up(if (card) 2_700L else 700L)
        } else saverTag?.hide()
        ambient.animate().cancel()
        ambient.animate().alpha(if (on) 0f else 1f).setStartDelay(0).setDuration(if (on) 900L else 600L).start()
        // The trailer plays clean from its first second: no rain or snow, no shade over it.
        weather(!on)
        shade.to(Shades.EDGE, if (on) 0f else SaverWords.EDGE, if (on) 900L else 600L)
        shade.to(Shades.FOOT, if (on) 0f else saverFoot, if (on) 900L else 600L)
        for (i in listOf(Shades.SIDE, Shades.TOP)) shade.to(i, 0f, 600)
        shade.suit(null, 600)
        // The full-screen trailer's way out brings the home screen back: not while the screensaver runs.
        if (!on) {
            content.animate().cancel()
            content.animate().alpha(0f).setStartDelay(0).setDuration(300).start()
        }
    }

    /** Screensaver clock size and weather, as chosen in the settings. */
    private fun styleAmbient() {
        ambientCorner.style(prefs, tempView.text.toString(), Fx.weatherIcon)
        if (Fx.weatherIcon != 0) liveIcon(ambientCorner.weatherIcon, Fx.weatherIcon)
    }

    /** The screensaver's trailer on screen goes into [SaverMemory]: seen to the end, or cut short. */
    private fun markSaverTrailer(cut: Boolean) {
        if (saverMarked || !saverShown) return
        saverMarked = true
        picks.getOrNull(pickIndex)?.let { SaverMemory.mark(prefs, it.key, cut) }
    }

    /** Kırmızı tuş on the screensaver: Listem, with a word, without waking it. */
    private fun saverToggleList() {
        val p = picks.getOrNull(pickIndex) ?: return
        toggleList()
        val added = inList(p)
        saverCard?.takeIf { it.film === p }?.listed(added)
        Glass.toast(this, SaverMemory.said(p, added))
    }

    /** ▶ on the screensaver: the next film, and this one does not come again here ([SaverMemory.skip]). */
    private fun saverSkip() {
        val p = picks.getOrNull(pickIndex) ?: return
        // The next one's picture is on its way: that one was not seen yet.
        if (saverWords.film?.key != p.key) return
        saverMarked = true
        saverMissed = 0
        saverAt = -1
        picks = SaverMemory.skip(prefs, picks, p)
        // The one after it stands in its place now.
        pickIndex -= 1
        saverCard?.hide()
        saverTag?.hide()
        ambient.animate().cancel()
        ambient.animate().alpha(1f).setStartDelay(0).setDuration(600).start()
        next()
    }

    /** The picture (and the trailer) at [s] of the screen's size, from its top right corner. */
    private fun stageTo(s: Float, ms: Long) {
        stage.animate().cancel()
        // (Its fading for the rows was cut off with it.)
        val a = if (level > 0 && !idle) 0f else 1f
        if (Fx.lite) { stage.scaleX = s; stage.scaleY = s; stage.alpha = a }
        else stage.animate().scaleX(s).scaleY(s).alpha(a).setDuration(ms).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    private fun exitIdle() {
        // Woken during a trailer: it was cut short and rests longer.
        if (::heroTrailer.isInitialized && heroTrailer.active) markSaverTrailer(cut = true)
        saverCard?.hide(now = true)
        saverTag?.hide(now = true)
        idle = false
        saverAt = -1
        saverKeys.unwatch(this)
        handler.removeCallbacks(saverTrailer)
        saverPlays = false
        if (::heroTrailer.isInitialized) {
            heroTrailer.stop()
            heroTrailer.alone = false
        }
        saverKeys.reset()
        Housekeeping.stopPrefetch()
        holdScreen()
        savedPicks?.let {
            picks = it
            pickIndex = savedIndex.coerceIn(0, maxOf(0, it.size - 1))
            savedPicks = null
            wordsOld = true
        }
        // The home screen's film comes over the screensaver's with no dark between; the same one just stays (25 Aralık).
        if (wordsOld) {
            waking = true
            showPick()
            waking = false
        }
        heroRest()
        weather(true)
        shade.to(Shades.EDGE..Shades.TOP, 1f, 500)
        stageTo(STAGE, 700)
        suitShade(500)
        if (!wakeUp()) {
            content.animate().alpha(1f).setStartDelay(0).setDuration(500).start()
            ambient.animate().alpha(0f).setStartDelay(0).setDuration(D.MED)
                .withEndAction { if (!idle) ambient.visibility = View.GONE }.start()
        }
        updateGreeting()
        sayHello()
        resetIdle()
    }

    /**
     * Waking from the screensaver: the large clock shrinks and flies into its place in the top bar,
     * the film's words fade, and the home screen rises in under it. False when there is no clock
     * to fly (hidden, light mode), so the plain fade is used.
     */
    private fun wakeUp(): Boolean {
        val to = barClock ?: return false
        val from = ambientClock
        if (Fx.lite || from.visibility != View.VISIBLE || from.width == 0 || to.width == 0 || ambient.alpha < 0.5f) return false
        fun center(v: View): FloatArray {
            val at = IntArray(2)
            (v.parent as View).getLocationInWindow(at)
            return floatArrayOf(at[0] + v.left + v.width / 2f, at[1] + v.top + v.height / 2f)
        }
        val a = center(from)
        val b = center(to)
        from.animate().cancel()
        from.pivotX = from.width / 2f
        from.pivotY = from.height / 2f
        val endScale = to.width.toFloat() / from.width
        // Everything but the clock goes first.
        for (i in 0 until ambient.childCount) {
            val c = ambient.getChildAt(i)
            if (c === from.parent) {
                for (j in 0 until (c as ViewGroup).childCount) c.getChildAt(j).let { if (it !== from) it.animate().alpha(0f).setDuration(200).start() }
            } else c.animate().alpha(0f).setDuration(220).start()
        }
        to.alpha = 0f
        content.alpha = 0f
        content.translationY = ui.uf(26)
        content.animate().alpha(1f).translationY(0f).setStartDelay(120).setDuration(560)
            .setInterpolator(DecelerateInterpolator(2f)).start()
        from.animate().translationX(b[0] - a[0]).translationY(b[1] - a[1]).scaleX(endScale).scaleY(endScale)
            .setStartDelay(0).setDuration(560).setInterpolator(DecelerateInterpolator(2.2f))
            .withEndAction {
                to.alpha = 1f
                ambient.alpha = 0f
                if (!idle) ambient.visibility = View.GONE
                // Back to where the screensaver wants it next time.
                from.translationX = 0f
                from.translationY = 0f
                from.pivotX = from.width.toFloat()
                from.pivotY = from.height.toFloat()
                for (i in 0 until ambient.childCount) {
                    val c = ambient.getChildAt(i)
                    c.alpha = 1f
                    if (c is ViewGroup) for (j in 0 until c.childCount) c.getChildAt(j).alpha = 1f
                }
                styleAmbient()
            }.start()
        return true
    }

    // ---------- Picks ----------

    private fun startPicks() {
        if (loadingPicks) return
        loadingPicks = true
        lastPicks = System.currentTimeMillis()
        picksMissed = false
        val came = netCame
        val logoWidth = ui.u(LogoName.Place.PAGE.asked)
        Thread {
            // An unexpected fault must not leave "loading" on: the list would never be asked again. It
            // still goes on to the app's own fault record.
            try {
                if (!readPicks(logoWidth)) runOnUiThread { missedPicks(came) }
            } catch (e: Exception) {
                runOnUiThread { loadingPicks = false }
                throw e
            }
        }.start()
    }

    /**
     * No host gave the film list: a TV switched on starts LeXia before its Wi-Fi is up, and the
     * saved (yesterday's) list then counted as fresh for hours. Asked again when the internet
     * comes ([came]: how often it had come when this try began), at the half-hourly check, or on a
     * return home ten minutes later.
     */
    private fun missedPicks(came: Int) {
        if (isFinishing || isDestroyed) return
        picksMissed = true
        lastPicks = System.currentTimeMillis() - PICKS_EVERY_MS + 10 * 60_000L
        if (netCame != came && prefs.showPicks) startPicks()
    }

    /** The saved list, then the fresh one (on a background thread); false when no host answered. */
    private fun readPicks(logoWidth: Int): Boolean {
        // Show the last saved list at once, then refresh it from the internet. The file is
        // already being read since the app started (PickFile), and is read once for all pages.
        val saved = PickFile.file(this)
        val oldRoot = PickFile.json(this)
        // The owner's hidden films and featured film apply to the saved list too.
        Remote.loadSaved(this)
        val sigBefore = Remote.filmSig()
        if (oldRoot != null && allPicks.isEmpty()) usePicks(oldRoot, logoWidth, last = false)
        // The owner's settings for every TV (message, lowest version, features off, films).
        Remote.refresh(this)
        runOnUiThread { applyRemote() }
        val t = "?t=" + System.currentTimeMillis()
        // Only a whole film list replaces the saved one: an error page or a cut-off answer from
        // the server keeps the last good list (and the screen) as it is. Taken apart once: the
        // check and the screen use the same reading (it was read twice), and only when it changed.
        // A list that has not changed is not even downloaded (Net.fresh).
        val answer = Net.fresh("/pick.json" + t, saved, whole = oldRoot != null)
        val freshBody = answer?.body
        val differs = freshBody != null &&
            (oldRoot == null || try { saved.readText() != freshBody } catch (e: Exception) { true })
        if (answer != null && !differs) Net.keepTag(saved, answer)
        val freshRoot = if (!differs) null else freshBody?.let { body ->
            try { JSONObject(body).takeIf { (it.optJSONArray("picks")?.length() ?: 0) > 0 } } catch (e: Exception) { null }
        }
        // Its companion: Turkish summaries, slogans and tags (scripts/enrich.py); kept when absent.
        val aiFile = java.io.File(filesDir, "ai.json")
        val ai = Net.fresh("/ai.json" + t, aiFile, whole = true)
        ai?.body?.takeIf { body ->
            try { JSONObject(body).optJSONObject("m") != null } catch (e: Exception) { false }
        }?.let { body ->
            try {
                val tmp = java.io.File(filesDir, "ai.json.tmp")
                tmp.writeText(body)
                if (tmp.renameTo(aiFile)) ai?.let { Net.keepTag(aiFile, it) }
                Smart.reload()
            } catch (e: Exception) {
            }
        }
        // Unchanged since the saved copy (the same text): nothing is drawn again.
        if (freshBody != null && freshRoot != null) {
            try {
                val tmp = java.io.File(filesDir, "pick.json.tmp")
                tmp.writeText(freshBody)
                if (!tmp.renameTo(saved)) saved.writeText(freshBody)
                PickFile.wrote(this, freshRoot)
                answer?.let { Net.keepTag(saved, it) }
            } catch (e: Exception) {
            }
            usePicks(freshRoot, logoWidth, last = true)
        } else if (oldRoot != null && Remote.filmSig() != sigBefore) {
            usePicks(oldRoot, logoWidth, last = true)
        } else {
            runOnUiThread { loadingPicks = false }
        }
        return answer != null
    }

    /** Shows a parsed pick.json (on a background thread). */
    private fun usePicks(root: JSONObject, logoWidth: Int, last: Boolean) {
        run {
            val list = ArrayList<Pick>()
            var date = ""
            try {
                run {
                    val o = root
                    date = o.optString("date")
                    val arr = o.getJSONArray("picks")
                    for (i in 0 until arr.length()) {
                        val x = arr.getJSONObject(i)
                        if (x.optString("type", "movie") != "tv") Pick.from(x).takeIf { !Remote.isHidden(it) }?.let { list.add(it) }
                    }
                }
            } catch (e: Exception) {
            }
            val top = ArrayList<Pick>()
            val topTv = ArrayList<Pick>()
            val nowList = ArrayList<Pick>()
            val soonList = ArrayList<Pick>()
            val genres = ArrayList<Pair<String, List<Pick>>>()
            val plat = ArrayList<Pick>()
            val localTitles = ArrayList<Pick>()
            val digital = ArrayList<Pick>()
            val past = ArrayList<Pick>()
            val netflix = ArrayList<Pick>()
            try {
                val o = root
                for ((k, dst) in listOf("cinema" to nowList, "soon" to soonList)) {
                    val a = o.optJSONArray(k)
                    Pick.all(a).filterTo(dst) { !Remote.isHidden(it) }
                }
                Episodes.load(o)
                EpisodeTrailers.load(o)
                TrailerLoudness.load(o)
                OwnTrailers.load(o)
                // Keşfet › Yerli TV: the morning's list, when the TV's own is missing or older.
                YerliTv.daily(this, o)
                SeasonWatch.load(this)
                val ha = o.optJSONArray("history")
                Pick.all(ha).filterTo(past) { !Remote.isHidden(it) }
                val ga = o.optJSONArray("genres")
                for (i in 0 until (ga?.length() ?: 0)) {
                    val g = ga!!.optJSONObject(i) ?: continue
                    val fa = g.optJSONArray("films") ?: continue
                    val films = Pick.all(fa).filter { it.poster.isNotEmpty() && !Remote.isHidden(it) }
                    if (films.isNotEmpty()) genres.add(g.optString("name") to films)
                }
                val tv = o.optJSONArray("top10tv")
                Pick.all(tv).filterTo(topTv) { !Remote.isHidden(it) }
                val arr = o.optJSONArray("top10")
                Pick.all(arr).filterTo(top) { !Remote.isHidden(it) && !it.notOutYet() }
            } catch (e: Exception) {
            }
            // Title logos are small; fetch them first so the hero doesn't jump.
            try {
                val pa = root.optJSONArray("platforms")
                Pick.all(pa).filterTo(plat) { !Remote.isHidden(it) && it.backdrop.isNotEmpty() }
            } catch (e: Exception) {
            }
            try {
                Pick.all(root.optJSONArray("netflix")).filterTo(netflix) { !Remote.isHidden(it) && it.poster.isNotEmpty() && it.place > 0 }
            } catch (e: Exception) {
            }
            try {
                val la = root.optJSONArray("local")
                Pick.all(la).filterTo(localTitles) { !Remote.isHidden(it) && it.poster.isNotEmpty() }
            } catch (e: Exception) {
            }
            try {
                val da = root.optJSONArray("digital")
                Pick.all(da).filterTo(digital) { !Remote.isHidden(it) && it.backdrop.isNotEmpty() && (daysUntil(it.digital) ?: -1) in 0..45 }
            } catch (e: Exception) {
            }
            // "Bugün yaş günü": only from today's list (the years count from its date); round ages
            // first, then the best rated; weak ones left out.
            val bday = if (date != todayStr() || Remote.isOff("history")) emptyList() else past
                .filter { it.years >= 5 && it.poster.isNotEmpty() && (it.imdb == 0.0 || it.imdb >= 6.5) }
                .sortedWith(compareBy<Pick> { if (it.years % 5 == 0) 0 else 1 }.thenByDescending { it.imdb })
                .take(10)
            val got = HashMap<String, Bitmap>()
            // Title logos for the films the hero will show (today's films, and the others when chosen).
            val heroFilms = (list + (if ("platform" in prefs.heroKinds) plat.take(24) else emptyList()) + (if ("cinema" in prefs.heroKinds) nowList else emptyList())) + topTv
            // Only the first few are waited for: up to 60 logos one by one kept the screen empty for
            // long at start (TV, 13 Aralık). The rest come after the rows, in the background.
            val logoQueue = heroFilms.map { it.logo }.filter { it.isNotEmpty() && !logos.containsKey(it) }.distinct()
            for (logo in logoQueue.take(FIRST_LOGOS)) {
                Img.logo(logo, logoWidth)?.let { got[logo] = it }
            }
            val news = newsFor(plat, date)
            // Which platforms (by name) have their app on this TV: "SENDE VAR" on posters.
            val names = (list + plat + nowList + localTitles).flatMap { it.where + listOfNotNull(it.provider.takeIf { n -> n.isNotEmpty() }) }.toSet()
            val have = names.filter { Apps.forPlatform(this, it) != null }.toSet()
            runOnUiThread {
                if (last) loadingPicks = false
                logos.putAll(got)
                // Before the rows are drawn: they use these lists too.
                if (plat.isNotEmpty()) {
                    platformList = plat
                    appNews = news
                    refreshDock()
                }
                if (localTitles.isNotEmpty()) localList = localTitles
                if (date.isNotEmpty()) {
                    bdayList = bday
                    netflixList = netflix
                }
                if (digital.isNotEmpty()) digitalList = digital.sortedBy { it.digital }
                // Before any poster is drawn: "SENDE VAR" reads it ("Platformlara yeni gelenler" came without it).
                mine = have
                // A fresh list while the remote is down on a poster: it stays on that film.
                val spot = FocusKeep.save(this)
                refreshPlatforms()
                if (top.isNotEmpty() || topTv.isNotEmpty() || nowList.isNotEmpty() || soonList.isNotEmpty()) {
                    top10 = top
                    top10tv = topTv
                    cinema = nowList
                    soon = soonList
                    refreshTop()
                }
                if (past.isNotEmpty()) history = past

                updateBell()
                // The episodes' days are known now: a series with a new one goes first in "Yarım kalanlar".
                drawRowsAgain()
                if (genres.isNotEmpty()) {
                    genrePools = genres
                    refreshGenreRows()
                }
                refreshShelf()
                if (spot != null && FocusKeep.save(this)?.key != spot.key) FocusKeep.restore(this, spot)
                refreshReminder()
                if (list.isNotEmpty()) {
                    hideSkeleton()
                    if (date.isNotEmpty()) prefs.pickDate = date
                    allPicks = list
                    genreSig = "-"
                    applyGenres()
                    refreshPlatforms()
                }
            }
            for (logo in logoQueue.drop(FIRST_LOGOS)) {
                if (isFinishing || isDestroyed) break
                val bmp = Img.logo(logo, logoWidth) ?: continue
                runOnUiThread { if (!logos.containsKey(logo)) logos[logo] = bmp }
            }
        }
    }

    /**
     * Today's films for the hero: the chosen genres (all if too few match), without watched
     * films, liked genres moved forward, and the weather-matched film second.
     */
    private fun applyGenres() {
        val g = prefs.genres
        val sig = g.sorted().joinToString(",") + "#" + markSig + "#" + Remote.filmSig() + "#" + moodKey + "#" +
            prefs.heroSource + platformList.size + "/" + cinema.size + "/" + prefs.platforms.sorted().joinToString(",") + "#" + shortEvening()
        if (sig == genreSig || allPicks.isEmpty()) return
        genreSig = sig
        val choice = g.sorted().joinToString(",") + "#" + Remote.filmSig() + "#" + prefs.heroSource + "#" + prefs.platforms.sorted().joinToString(",")
        val sameChoice = choice == heroChoice
        heroChoice = choice
        val base = heroPool()
        val unseen = base.filter { it.key !in skipNow }.ifEmpty { base }
        val match = if (g.isEmpty()) unseen else unseen.filter { p -> p.genres.any { it in g } }
        // One understanding of the owner (Taste): liked for long or lately first, disliked last; the
        // order inside each group stays, so the hero does not reshuffle itself.
        val taste = Taste.cached(this)
        val liked = (taste.liked.take(4) + prefs.likedGenres().take(3)).toSet()
        val down = prefs.dislikedGenres() + taste.disliked
        var next = (if (match.size >= 3) match else unseen)
            .sortedBy { p -> if (p.genres.any { it in down }) 2 else if (p.genres.any { it in liked }) 0 else 1 }
        // The weather film belongs to today's films; cinema-only and streaming-only stay as chosen.
        if ("picks" in prefs.heroKinds) {
            moodPick()?.let { m -> next = (next.take(1) + m + next.drop(1)).distinctBy { it.key } }
        }
        // Weeknights after nine: films that end early come first (no setting needed).
        if (shortEvening()) next = next.sortedBy { if (!it.isSeries && it.runtime in 1..SHORT_MIN) 0 else 1 }
        pinPicks().takeIf { it.isNotEmpty() }?.let { fs ->
            val keys = fs.map { it.key }.toSet()
            next = fs + next.filter { it.key !in keys }
        }
        // What was left half way comes first, with "Devam et", but only on the day's first opening;
        // after that the turn goes on with other films without it (TV, 30 Kasım: "her açılışta bunu
        // görüyorum"; it stays in the rows).
        val left = leftHalfWay()
        resumeKey = left?.key.orEmpty()
        val today = todayStr()
        // The day is marked once the home screen is left after showing it (onPause), not here: the
        // list is worked out several times as it loads, and it must not vanish under the remote.
        val leftFirst = left != null && prefs.resumeFirstDay != today
        if (left != null) {
            val rest = next.filter { it.key != left.key }
            next = if (leftFirst) listOf(left) + rest else rest.ifEmpty { listOf(left) }
        }
        // The lists come in one after the other as the home screen opens: the film it has begun with stays (25 Aralık:
        // it came up, went dark, and came once more), unless another one has to come first now.
        fun stays(was: List<Pick>, at: Int): Int {
            val on = was.getOrNull(at) ?: return -1
            val first = pinPick() != null || leftFirst
            if (first && next.firstOrNull()?.key != was.first().key) return -1
            // The day's list comes a moment after yesterday's: the film on the screen has its turn, the new ones come
            // after it; not one watched meanwhile, nor against what the owner has chosen since.
            if (sameChoice && on.key !in skipNow && on.key != left?.key && next.none { it.key == on.key }) next = next + on
            return next.indexOfFirst { it.key == on.key }
        }
        savedPicks?.let {
            // The screensaver is showing cinema films; swap in after it ends.
            val kept = stays(it, savedIndex)
            savedPicks = next
            savedIndex = if (kept >= 0) kept else if (pinPick() != null || next.isEmpty()) 0 else heroStart % next.size
            return
        }
        val kept = stays(picks, pickIndex)
        val scene = picks.getOrNull(pickIndex)?.let(::scene)
        picks = next
        // Each start of the TV begins on another film; a featured film (admin page) or the one left
        // half way always comes first.
        pickIndex = if (kept >= 0) kept else if (pinPick() != null || leftFirst || next.isEmpty()) 0 else heroStart % next.size
        if (kept >= 0 && !idle && scene(next[kept]) == scene) keepPick(next[kept]) else showPick()
    }

    /** The film or series last left half way (İzlediklerim), if it was played in the last two weeks. */
    private fun leftHalfWay(): Pick? = WatchHistory(this).entries().firstOrNull { e ->
        System.currentTimeMillis() - e.playedAt < 14L * 24 * 60 * 60 * 1000 &&
            WatchMarks.of(playback, e.pick)?.let { it.fraction != null || (e.pick.isSeries && it.episode != null) } == true &&
            !Remote.isHidden(e.pick) && e.pick.backdrop.isNotEmpty() && !playback.isLeft(e.pick.key)
    }?.pick

    /** "Devam et · 42 dk kaldı", "Devam et · S2 · B5", "Sıradaki · S2 · B6". */
    private fun resumeLabel(p: Pick): String {
        val state = WatchMarks.of(playback, p) ?: return "▶   Oynat"
        val last = playback.last(p.key)
        val pos = playback.resumePositionMs(last)
        val dur = playback.durationMs(last)
        val left = if (pos > 0 && dur > pos) ((dur - pos) / 60_000L).coerceAtLeast(1) else 0L
        val time = when {
            left > 0 -> "${lengthText(left.toInt())} kaldı"
            else -> ""
        }
        return when {
            state.episode != null && state.fraction == null -> "▶   Sıradaki  ·  ${state.episode}"
            state.episode != null -> "▶   Devam et  ·  ${state.episode}" + if (time.isNotEmpty()) "  ·  $time" else ""
            time.isNotEmpty() -> "▶   Devam et  ·  $time"
            else -> "▶   Devam et"
        }
    }

    /** The source page, on the film (it opens where it stopped) or the series' episode to go on with. */
    private fun resume(p: Pick) {
        val last = playback.last(p.key)
        val m = Regex(":(\\d{1,9}):(\\d{1,9})$").find(last)
        val episode = if (p.isSeries && m != null) {
            if (playback.isFinished(last) && playback.resumePositionMs(last) <= 0) WatchMarks.next(playback, p, last).orEmpty()
            else last
        } else ""
        MediaSourcePickerActivity.open(this, p, resumeEpisode = episode)
    }

    /**
     * Sunday to Thursday from 21:00 until morning: there is work or school tomorrow, so films that
     * end within about an hour and three quarters come first. Friday and Saturday nights are free.
     */
    private fun shortEvening(): Boolean {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val d = c.get(Calendar.DAY_OF_WEEK)
        return when {
            h >= 21 -> d != Calendar.FRIDAY && d != Calendar.SATURDAY
            h < 3 -> d != Calendar.SATURDAY && d != Calendar.SUNDAY
            else -> false
        }
    }

    /** "bir buçuk saatte", "1 saat 40 dakikada". */
    private fun shortTime(min: Int): String = when {
        min in 85..95 -> "bir buçuk saatte"
        min < 60 -> "$min dakikada"
        min % 60 == 0 -> "${min / 60} saatte"
        else -> "${min / 60} saat ${min % 60} dakikada"
    }

    /**
     * The films and series behind the home screen, as chosen in Ayarlar › Görünüm › Ana ekrandaki
     * filmler. Series of the week take turns with the films, and well-liked films of the genre rows
     * fill in, in another order each day, so the same few do not keep coming back.
     */
    private fun heroPool(): List<Pick> {
        val now = cinema.filter { it.backdrop.isNotEmpty() }
        val stream = streamingFirst()
        // Today's films that are out (an old list may still hold ones coming later).
        val films = allPicks.filter { (daysUntil(it.release) ?: 0) <= 0 }.ifEmpty { allPicks }
        val series = top10tv.filter { it.backdrop.isNotEmpty() && !Remote.isHidden(it) }
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        fun daily(l: List<Pick>): List<Pick> = if (l.size < 2) l else (day % l.size).let { k -> l.drop(k) + l.take(k) }
        val more = genrePools.flatMap { it.second }
            .filter { it.backdrop.isNotEmpty() && !it.isSeries && it.imdb >= 7.0 && (daysUntil(it.release) ?: 0) <= 0 }
            .distinctBy { it.key }
            .shuffled(java.util.Random(day.toLong()))
        fun turns(vararg lists: List<Pick>, max: Int): List<Pick> {
            val out = ArrayList<Pick>()
            for (i in 0 until lists.maxOf { it.size }) for (l in lists) l.getOrNull(i)?.let { out.add(it) }
            return out.distinctBy { it.key }.take(max)
        }
        // One of each chosen kind in turn: today's film, a series, one in cinemas, one new on streaming, one more.
        val kinds = prefs.heroKinds
        val lists = ArrayList<List<Pick>>()
        if ("picks" in kinds) lists.add(daily(films))
        if ("picks" in kinds || "platform" in kinds) lists.add(daily(series))
        if ("cinema" in kinds) lists.add(now)
        if ("platform" in kinds) lists.add(stream)
        if ("picks" in kinds) lists.add(more)
        return turns(*lists.toTypedArray(), max = 48).ifEmpty { films }
    }

    /** "IMDb 7.2  ·  2024" under a poster. */
    /** "Senin için", with each title's reason (long, for the screen above the rows). */
    private var forYou: List<ForYou.Offer> = emptyList()
    private var forYouWhy: Map<String, String> = emptyMap()
    private var forYouSig = "-"
    /** What the favourite people made, fetched once a day (name to titles). */
    private var forYouWorks: Map<String, List<Pick>> = emptyMap()
    private var forYouWorksAt = 0L
    @Volatile private var forYouFetching = false

    /**
     * "Senin için": from what was finished and liked (people behind them, titles like them, the
     * genres kept), never only what is popular ([ForYou]). Played, Listem'd and turned-down titles are out.
     */
    private fun refreshForYou() {
        val entries = WatchHistory(this).entries()
        val liked = prefs.liked.keys
        val disliked = prefs.disliked.keys
        val loved = entries.filter { it.pick.key in liked }.map { it.pick }
        val since = Taste.since(this)
        val taste = Taste.cached(this)
        // An episode or two, or let go: not something they would want more of ([HowWatched]).
        val finished = entries.filter { it.finishedAt > 0 && it.playedAt >= since && it.pick.key !in taste.faint }.take(40).map { it.pick }
        val favorites = ForYou.favorites(loved + finished, entries.filter { it.pick.key in disliked }.map { it.pick })
        // The favourite people's other work, from TMDB once a day (the first three).
        val now = System.currentTimeMillis()
        if (favorites.isNotEmpty() && !forYouFetching && now - forYouWorksAt > FOR_YOU_EVERY_MS) {
            forYouFetching = true
            val wanted = favorites.take(3)
            Thread {
                val got = HashMap<String, List<Pick>>()
                for (f in wanted) {
                    val page = try { TmdbDiscover.person(f.name, f.directing) } catch (e: Exception) { null } ?: continue
                    got[f.name] = TmdbDiscover.works(page, f.directing).filter { (daysUntil(it.release) ?: 0) <= 0 }.take(20)
                }
                runOnUiThread {
                    forYouFetching = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    // Nobody's page came (no internet): asked again in ten minutes. It was asked again at once, without
                    // end, and the whole row was made anew at every round (29 Aralık).
                    if (got.isEmpty()) {
                        forYouWorksAt = System.currentTimeMillis() - FOR_YOU_EVERY_MS + 10 * 60_000L
                        return@runOnUiThread
                    }
                    forYouWorks = got
                    forYouWorksAt = System.currentTimeMillis()
                    forYouSig = "-"
                    refreshForYou()
                    showTopRows()
                }
            }.start()
        }
        val skip = skipNow + entries.map { it.pick.key } + prefs.watchlist.map { it.key }
        val pool = (allPicks + top10 + top10tv + cinema + genrePools.flatMap { it.second } + platformList + localList)
            .filter { !Remote.isHidden(it) && (daysUntil(it.release) ?: 0) <= 0 }
        val card = ReasonCard.of(this)
        val slot = Tonight.now()
        val suits = Tonight.lens(Taste.plays(this), entries.associate { it.pick.key to it.pick.runtime }, Taste.bedtime(this), slot)
        val list = ForYou.rank(
            pool, taste, favorites, loved, finished, forYouWorks, skip,
            fit = { taste.fit(it) * suits(it) },
            rating = { p -> p.imdb.takeIf { it > 0 } ?: TmdbDiscover.score["${p.kind}:${p.id}"] ?: 0.0 },
            fatigue = Taste.fatigue(this),
            rising = Taste.rising(this),
            reasonWeight = card::weight
        ).filter { !Remote.isHidden(it.pick) }
        val sig = list.joinToString("|") { it.pick.key + it.short }
        if (sig == forYouSig) return
        forYouSig = sig
        forYou = list
        if (rowOn("foryou") && list.size >= 4) {
            val app = applicationContext
            val kinds = list.associate { it.pick.key to it.kind }
            Perf.later("reasons") { ReasonCard.shown(app, kinds) }
        }
        forYouWhy = list.associate { it.pick.key to it.long }
        val short = list.associate { it.pick.key to it.short }
        fillPosters(forYouRow, list.map { it.pick }, "foryou") { short[it.key].orEmpty() }
    }

    /**
     * The newer rows: "Yeni sezonlar" (a watched series' new season, just out or within a month),
     * "Takip ettiklerin" (the followed people's new work, [Follow]) and "Kendi listelerin" ([MyLists]).
     * Also notes whether series lead lately ([Prefs.seriesHabit]). An empty row stays hidden.
     */
    /** "Kendi satırın": drawn from the kept lists, asked of TMDB again when a day old (off the main thread). */
    private fun refreshOwnRows() {
        val rows = prefs.ownRows
        arrangeRows()
        val now = System.currentTimeMillis()
        for ((slot, block) in ownBlocks) {
            val row = rows[slot]
            if (row == null) {
                if (ownShown.remove(slot) != null) {
                    block.second.removeAllViews()
                    showTopRows()
                }
                ownAsked.remove(slot)
                continue
            }
            // Looked at lately and the same choice: nothing to do on the way home.
            val asked = ownAsked[slot]
            if (asked != null && asked.first == row && now - asked.second < 60 * 60_000L) continue
            if (asked?.first != row) block.second.removeAllViews()
            ownAsked[slot] = row to now
            (block.first.getChildAt(0) as? TextView)?.text = row.title
            Perf.fetch("own-$slot") {
                OwnRows.films(applicationContext, slot, row) { films ->
                    val watched = prefs.watched
                    val disliked = prefs.disliked.keys
                    val list = films.filter { !Remote.isHidden(it) && it.poster.isNotEmpty() && it.key !in watched && it.key !in disliked }.take(20)
                    runOnUiThread { showOwnRow(slot, row, list) }
                }
            }
        }
    }

    private fun showOwnRow(slot: String, row: OwnRows.Row, films: List<Pick>) {
        if (isFinishing || isDestroyed || prefs.ownRows[slot] != row) return
        val cards = ownBlocks.getValue(slot).second
        val sig = row.title + films.joinToString("|") { it.key }
        // The remote on one of its posters: not taken away under it, drawn at the next refresh.
        if (sig == ownShown[slot] && cards.childCount > 0 || cards.hasFocus()) return
        ownShown[slot] = sig
        cards.removeAllViews()
        for (p in films) cards.addView(posterCard(p, slot, "", ""))
        showTopRows()
    }

    /** "Bu satırı kaldır": the place is free for another; the choice comes back with "Geri al". */
    private fun dropOwnRow(slot: String) {
        val row = prefs.ownRows[slot] ?: return
        prefs.ownRows = prefs.ownRows - slot
        refreshOwnRows()
        focusFirst()
        Glass.undo(this, "Satır ana ekrandan kaldırıldı") {
            prefs.ownRows = prefs.ownRows + (slot to row)
            refreshOwnRows()
        }
    }

    private fun refreshNewRows() {
        val entries = WatchHistory(this).entries()
        val lately = entries.take(20)
        val habit = lately.size >= 6 && lately.count { it.pick.isSeries } * 10 >= lately.size * 6
        if (habit != prefs.seriesHabit) {
            prefs.seriesHabit = habit
            arrangeRows()
        }
        val seasons = ArrayList<Pair<Pick, String>>()
        val memory = SeriesMemory(playback)
        for (p in entries.map { it.pick }.filter { it.isSeries }.distinctBy { it.key }) {
            if (Remote.isHidden(p) || playback.isLeft(p.key)) continue
            val out = Episodes.recent(p, 30)?.takeIf { it.kind == "premiere" && it.season > 1 && !memory.opened(p, it) }
            val next = Episodes.of(p)?.takeIf { it.kind == "premiere" && it.season > 1 && (daysUntil(it.date) ?: 99) in 0..30 }
            when {
                out != null -> seasons.add(p to "${out.season}. sezon çıktı")
                next != null -> seasons.add(p to "${next.season}. sezon " + releaseLabel(next.date))
            }
        }
        val watchLater = prefs.watchlist.mapTo(HashSet()) { it.key } + prefs.reminders.mapTo(HashSet()) { it.key }
        val disliked = prefs.disliked.keys
        val watched = prefs.watched
        val follow = Follow.works(this)
            .filter { !Remote.isHidden(it.pick) && it.pick.key !in disliked && it.pick.key !in watched }
            .filter { it.pick.key !in watchLater }
            .distinctBy { it.pick.key }
            .take(20)
        val mine = prefs.myLists.flatMap { (name, items) -> items.map { it to name } }.distinctBy { it.first.key }
            .filter { !Remote.isHidden(it.first) }.take(30)
        val sig = (seasons.map { it.first.key + it.second } + follow.map { it.pick.key + it.by } + mine.map { it.first.key + it.second }).joinToString("|")
        if (sig == newRowsSig) return
        newRowsSig = sig
        seasonRow.removeAllViews()
        for ((p, line) in seasons.take(20)) seasonRow.addView(posterCard(p, "season", "", line))
        followRow.removeAllViews()
        for (w in follow) followRow.addView(posterCard(w.pick, "follow", "", w.by))
        mineRow.removeAllViews()
        for ((p, name) in mine) mineRow.addView(posterCard(p, "mylists", "", name))
        rowWhy = mapOf(
            "follow" to follow.associate { w ->
                w.pick.key to (if ((daysUntil(w.date) ?: 0) > 0) "${w.by}: yakında, ${releaseLabel(w.date)}" else "${w.by} takip ettiğin için")
            },
            "mylists" to mine.associate { it.first.key to "“${it.second}” listende" },
            "season" to seasons.associate { it.first.key to it.second }
        )
    }

    /**
     * The special day's row: what is kept at once, a fresh list when it is old; read, asked and
     * ordered by taste off the main thread. The cards are drawn again only when the films changed.
     */
    private fun refreshSpecial() {
        val day = SpecialDays.now()
        if (day == null || "special" in prefs.hiddenRows || Remote.rowOff("special")) {
            if (specialRow.childCount > 0) {
                specialRow.removeAllViews()
                specialList = emptyList()
            }
            return
        }
        val skip = skipNow
        Perf.fetch("special-day") {
            fun show(films: List<Pick>) {
                val taste = Taste.cached(this)
                val list = SpecialDays.row(films, skip) { taste.fit(it) }
                if (list.size < SpecialDays.MIN) return
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (specialDay == day.id && list.map { it.key } == specialList.map { it.key } && specialRow.childCount > 0) return@runOnUiThread
                    // The remote on one of its posters: not taken away under it, drawn at the next refresh.
                    if (specialRow.hasFocus()) return@runOnUiThread
                    specialDay = day.id
                    specialList = list
                    (specialShelf.getChildAt(0) as? TextView)?.text = day.title
                    specialRow.removeAllViews()
                    for (p in list) specialRow.addView(posterCard(p, "special", "", ""))
                    showTopRows()
                }
            }
            show(SpecialDays.kept(this, day))
            SpecialDays.refresh(this, day)?.let { show(it) }
        }
    }

    /** Films like the liked ones (their own "similar" lists), not watched, turned down or liked already. */
    private fun refreshLike(on: Boolean) {
        val liked = prefs.liked.keys
        val pool = (allPicks + top10 + top10tv + cinema + genrePools.flatMap { it.second } + platformList + localList + history)
        val seen = HashSet<String>()
        val out = ArrayList<Pick>()
        for (p in pool) {
            if (p.key !in liked || !seen.add(p.key)) continue
            for (s in p.similar) if (s.poster.isNotEmpty() && s.key !in skipNow && s.key !in liked) out.add(s)
        }
        likeList = out.distinctBy { it.key }.take(14)
        fillPosters(likeRow, if (on && likeList.size >= 4) likeList else emptyList(), "like") { "" }
    }

    /** A platform the user picked in Platformlarım, or (none picked) one whose app is on this TV. */
    private fun myPlatform(name: String): Boolean {
        val mine = prefs.platforms
        return if (mine.isNotEmpty()) name in mine else Apps.forPlatform(this, name) != null
    }

    /** New-on-streaming titles, those of platforms whose app is on this TV first. */
    private fun streamingFirst(): List<Pick> {
        if (platformList.isEmpty()) return emptyList()
        // Only the platforms chosen in Ayarlar › Platformlar, if any are chosen (and still in the list).
        val mine = prefs.platforms
        val valid = platformList.filter { PlatformCatalog.valid(it.provider) }
        val chosen = valid.mapNotNull { Arrivals.forOwner(it, mine) }.ifEmpty { valid.mapNotNull { Arrivals.forOwner(it, emptySet()) } }
        fun words(s: String) = s.lowercase(tr).split(' ', '+', '-', '.').filter { it.length >= 3 && it !in setOf("video", "plus", "the", "app") }
        val labels = Apps.all(this).map { it.label.lowercase(tr) }
        val have = chosen.map { it.provider }.distinct().filter { name -> words(name).any { w -> labels.any { it.contains(w) } } }.toSet()
        return chosen.sortedBy { if (it.provider in have) 0 else 1 }
    }

    /**
     * When the weather (or the time of day) calls for a different film, slip it in right after
     * the current one, so the screen doesn't jump to it.
     */
    private fun useMood() {
        val m = moodPick() ?: return
        val key = m.key + "|" + m.reason
        if (key == moodKey) return
        moodKey = key
        // Title artwork for the hero, ready before the film comes up.
        if (m.logo.isNotEmpty() && !logos.containsKey(m.logo)) {
            val w = ui.u(LogoName.Place.PAGE.asked)
            Thread {
                val bmp = Img.logo(m.logo, w)
                if (bmp != null) runOnUiThread { logos[m.logo] = bmp }
            }.start()
        }
        genreSig = genreSig.substringBeforeLast("#") + "#" + moodKey
        if (picks.isEmpty() || savedPicks != null) return
        val rest = picks.filter { it.key != m.key }
        val at = (rest.indexOfFirst { it.key == picks.getOrNull(pickIndex)?.key } + 1).coerceIn(0, rest.size)
        picks = rest.take(at) + m + rest.drop(at)
        pickIndex = (at - 1).coerceAtLeast(0)
        // Only the counter changes; the bar keeps filling toward the next film.
        buildProgress()
    }

    /** The weather-matched film, with its reason line; null until the weather is known. */
    private fun moodPick(): Pick? {
        if (weatherCode < 0 || !prefs.weather || Remote.isOff("mood")) return null
        val pool = allPicks + genrePools.flatMap { it.second }
        val taste = Taste.cached(this)
        val tired = Taste.fatigue(this)
        val (p, line) = Mood.pick(weatherCode, weatherTempC, pool, skipNow, (taste.liked + prefs.likedGenres()).distinct(),
            down = prefs.dislikedGenres() + taste.disliked, weigh = { taste.fit(it) * tired(it.key) }) ?: return null
        return Mood.withReason(p, line).also { moodFilmKey = it.key }
    }

    private var moodFilmKey = ""

    /** The films the owner features on every TV (admin page › Seçki), first in the hero, in order. */
    private fun pinPicks(): List<Pick> {
        val pin = Remote.activePin() ?: return emptyList<Pick>().also { pinFilmKeys = emptySet() }
        val pool = allPicks + top10 + cinema + soon + genrePools.flatMap { it.second } + platformList
        val out = pin.all.mapNotNull { (k, note) ->
            val p = pool.firstOrNull { it.id > 0 && !it.isSeries && Remote.keyOf(it) == k && it.backdrop.isNotEmpty() } ?: return@mapNotNull null
            if (note.isNotEmpty()) Mood.withReason(p, note) else p
        }.distinctBy { it.key }
        pinFilmKeys = out.map { it.key }.toSet()
        return out
    }

    /** First featured film, if any. */
    private fun pinPick(): Pick? = pinPicks().firstOrNull()

    private var pinFilmKeys: Set<String> = emptySet()

    /** What the owner had chosen for the hero when it was last worked out ([applyGenres]). */
    private var heroChoice = ""

    /**
     * What the screensaver plays: films in cinemas and coming soon, films that came out on this
     * day in earlier years, both in turn ("mix"), or empty to keep today's films.
     */
    private fun saverFilms(): List<Pick> {
        // Never the trailer of what is all watched ("KAÇIRMA" stood over a film just finished, 23 Aralık).
        // Nor of one not liked: it is never suggested again (27 Aralık).
        val watched = prefs.watched
        val not = prefs.disliked.keys
        return (countdownFilms() + SaverScenes.order(saverRest())).distinctBy { it.key }.filterNot { it.key in not || WatchMarks.seen(playback, watched, it) }
    }

    /** Films you asked to be reminded of, coming within 30 days: first in the screensaver, with a countdown. */
    private fun countdownFilms(): List<Pick> = if (prefs.saverContent == "picks") emptyList() else
        prefs.reminders.filter { p -> p.backdrop.isNotEmpty() && daysUntil(p.release)?.let { it in 1..30 } == true }
            .sortedBy { it.release }

    private fun saverRest(): List<Pick> {
        // Only "Karışık" gives its films their own headings ([saverMoreKinds]); another choice keeps none.
        saverTags = emptyMap()
        val now = cinemaMix()
        val past = if (Remote.isOff("history")) emptyList() else history.filter { it.backdrop.isNotEmpty() }
        val stream = streamingFirst().filter { it.backdrop.isNotEmpty() }
        return when (prefs.saverContent) {
            "cinema" -> now
            "history" -> past.ifEmpty { now }
            "platform" -> stream.ifEmpty { now }
            "mix" -> {
                // One from history after every two cinema films, and something new on the platforms after every two.
                val base = ArrayList<Pick>()
                var h = 0
                for ((i, p) in now.withIndex()) {
                    base.add(p)
                    if (i % 2 == 1 && h < past.size) base.add(past[h++])
                }
                while (h < past.size) base.add(past[h++])
                val out = ArrayList<Pick>()
                var s = 0
                for ((i, p) in base.withIndex()) {
                    out.add(p)
                    if (i % 2 == 1 && s < stream.size) out.add(stream[s++])
                }
                while (s < stream.size && s < 6) out.add(stream[s++])
                // This week's series take turns with the films too.
                val series = top10tv.filter { it.backdrop.isNotEmpty() && !Remote.isHidden(it) }
                val mixed = ArrayList<Pick>()
                var t = 0
                for ((i, p) in out.withIndex()) {
                    mixed.add(p)
                    if (i % 3 == 2 && t < series.size) mixed.add(series[t++])
                }
                while (t < series.size && t < 4) mixed.add(series[t++])
                saverMoreKinds(mixed)
            }
            else -> emptyList()
        }
    }

    /**
     * More kinds for "Karışık" (13 Aralık, kullanıcı: a trailer seen rests a week, so the screensaver
     * needs more films): Senin için, coming to a platform (date and platform), this week's Top 10,
     * Listem and well-rated films of the liked genres, one of each in turn after [base]'s.
     * Each says where it came from ([saverTags]).
     */
    private fun saverMoreKinds(base: List<Pick>): List<Pick> {
        val tags = HashMap<String, String>()
        fun ok(p: Pick) = p.backdrop.isNotEmpty() && !Remote.isHidden(p)
        val mine = forYou.filter { ok(it.pick) }.take(12).map { o ->
            tags.getOrPut(o.pick.key) { "SENİN İÇİN" + (o.short.takeIf { it.isNotBlank() && it.length <= 34 }?.let { "  ·  $it" } ?: "") }
            o.pick
        }
        val coming = digitalList.filter(::ok).take(12).onEach { p ->
            val d = daysUntil(p.digital) ?: 0
            val day = when (d) {
                0 -> "BUGÜN"
                1 -> "YARIN"
                else -> releaseLabel(p.digital).uppercase(tr)
            }
            val where = capitals(PlatformCatalog.validNames(p.where).take(2).joinToString(", "))
            tags.getOrPut(p.key) { "PLATFORMA GELİYOR  ·  $day" + (if (where.isNotEmpty()) "  ·  $where" else "") }
        }
        val top = top10.filter(::ok).take(10).onEach { p ->
            tags.getOrPut(p.key) { "TOP 10  ·  BU HAFTA " + (top10.indexOfFirst { it.key == p.key } + 1) + ". SIRADA" }
        }
        val listed = prefs.watchlist.filter(::ok).take(12).onEach { tags.getOrPut(it.key) { "LİSTENDE" } }
        // As the genre rows: learned and chosen genres, never a disliked one; none known, every genre.
        val liked = try {
            val taste = Taste.cached(this)
            (taste.liked + prefs.likedGenres()).distinct().filter { it !in taste.disliked }.take(5)
        } catch (e: Exception) {
            emptyList()
        }.ifEmpty { genrePools.map { it.first } }
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR).toLong()
        val gems = genrePools.filter { it.first in liked }.flatMap { (g, l) -> l.map { g to it } }
            .filter { (_, p) -> ok(p) && !p.isSeries && p.imdb >= 7.0 && (daysUntil(p.release) ?: 0) <= 0 }
            .distinctBy { it.second.key }
            .shuffled(java.util.Random(day))
            .take(12)
            .map { (g, p) ->
                tags.getOrPut(p.key) { "KAÇIRMA  ·  " + genreWord(g).uppercase(tr) }
                p
            }
        // The base list's films keep their own heading (in cinemas, coming soon…).
        for (p in base) tags.remove(p.key)
        saverTags = tags
        val kinds = listOf(base, mine, coming, top, listed, gems)
        val out = ArrayList<Pick>()
        val seen = HashSet<String>()
        val longest = kinds.maxOf { it.size }
        for (i in 0 until longest) for (k in kinds) k.getOrNull(i)?.let { if (seen.add(it.key)) out.add(it) }
        return out
    }

    /** Films in cinemas and coming soon, alternating, only those with a picture. */
    private fun cinemaMix(): List<Pick> {
        val a = cinema.filter { it.backdrop.isNotEmpty() }
        val b = soon.filter { it.backdrop.isNotEmpty() }
        val out = ArrayList<Pick>()
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let { out.add(it) }
            b.getOrNull(i)?.let { out.add(it) }
        }
        return out
    }

    private var rotationHeld = false

    /** When a key was last pressed: the hero waits on Fragman/Listem only while someone is choosing. */
    private var lastKeyAt = 0L

    private var looksSeen = Looks.version

    private val rowsAgain = Runnable {
        if (isFinishing) return@Runnable
        val spot = FocusKeep.save(this)
        refreshMarks()
        if (looksSeen != Looks.version) {
            // A picture chosen by hand on a film page: the wide cards and the film above take it.
            looksSeen = Looks.version
            contSig = "-"
            shelfSig = "-"
            if (level == 0 && !idle) showPick()
        }
        refreshContinue()
        refreshRecent()
        refreshShelf()
        refreshOwnRows()
        if (spot != null && FocusKeep.save(this)?.key != spot.key) FocusKeep.restore(this, spot)
    }

    /** The rows that follow what was watched, a moment later (once, when asked again meanwhile). */
    private fun drawRowsAgain() {
        handler.removeCallbacks(rowsAgain)
        handler.postDelayed(rowsAgain, 220L)
    }

    private fun autoNext() {
        // The remote merely resting on Fragman (where it lands) does not hold the film for ever
        // (TV, 30 Kasım: "sıradaki filme geçiyordu, takıldı"); only a key pressed lately does.
        val choosing = android.os.SystemClock.uptimeMillis() - lastKeyAt < rotateMs
        // Down in the rows the top half belongs to the poster under the remote (HomePeek): the
        // film of the day does not turn behind it while browsing.
        // Not in the screensaver: where the remote was left must not hold it on one film (TV, 30 Kasım).
        val busy = !hasWindowFocus() || (!idle && (menu != null || moving != null || (buttons.hasFocus() && choosing) || level > 0))
        val on = prefs.showPicks && (prefs.autoRotate && !heroHeld || idle)
        when {
            // Just let go: a full turn first, the film does not change under the remote at once.
            on && picks.size > 1 && !busy && rotationHeld -> {
                rotationHeld = false
                schedule()
            }
            on && picks.size > 1 && !busy -> next()
            // Waiting (the remote on Fragman or Listem, a menu, the rows): the bar stays full and
            // the film turns once the remote moves on. It used to fill again and again on the same
            // film (TV, 29 Kasım: "1/16 başa sarıp duruyor").
            on && picks.size > 1 -> {
                rotationHeld = true
                progressAnim?.cancel()
                progressFill?.scaleX = 1f
                handler.removeCallbacks(rotate)
                handler.postDelayed(rotate, 1_000L)
            }
            else -> schedule()
        }
    }

    private fun schedule() {
        rotationHeld = false
        handler.removeCallbacks(rotate)
        // Left (from the screensaver, or the film list came after): onResume begins the turn. It went on
        // behind the other app, looking every second whether the screen was back.
        if (!inFront) return
        handler.postDelayed(rotate, rotateMs)
        turnAt = android.os.SystemClock.uptimeMillis() + rotateMs
        startProgress()
    }

    /** The home screen is the page in front (onResume to onPause). */
    private var inFront = false
    /** The trailer stands whole over the film's picture ([HeroTrailer.onCovering]). */
    private var heroCovered = false
    /** When the film of the day turns (uptime). */
    private var turnAt = 0L

    /**
     * The film of the day's slow zoom and its bar stand still while nobody sees them: down in the rows the
     * poster's picture lies over them, on another page nothing shows, and a trailer covers the zoom. Each of
     * their frames drew the whole screen again, just while the cards (or the trailer) need the TV.
     */
    private fun heroRest() {
        if (inFront && (level <= 0 || idle)) {
            if (heroCovered) kenBurns?.pause() else kenBurns?.resume()
            (progressAnim as? ObjectAnimator)?.takeIf { it.isPaused }?.let {
                it.resume()
                it.currentPlayTime = (rotateMs - (turnAt - android.os.SystemClock.uptimeMillis())).coerceIn(0L, rotateMs)
            }
        } else {
            kenBurns?.pause()
            progressAnim?.pause()
        }
    }

    private fun next() {
        if (picks.isEmpty()) return
        pickIndex = after(if (saverAt >= 0) saverAt else pickIndex)
        saverAt = -1
        showPick()
    }

    /** The film after the [i]th; while the screensaver plays trailers, one whose trailer comes. */
    private fun after(i: Int): Int =
        if (saverTrailersOn() && saverTurn?.trailers != false) SaverMemory.coming(prefs, picks, i + 1) else (i + 1) % picks.size

    /**
     * Rain or snow falls only over the film at the top (or the screensaver's picture): down in the rows
     * it drew the whole screen again on every frame, just while the cards need the TV.
     */
    private fun weather(wanted: Boolean) {
        weatherLayer.animate().cancel()
        if (wanted && (level <= 0 || idle)) {
            weatherLayer.start()
            weatherLayer.animate().alpha(1f).setDuration(600).start()
        } else weatherLayer.animate().alpha(0f).setDuration(600).withEndAction { weatherLayer.stop() }.start()
    }

    /**
     * While the trailer plays the shades over the picture lighten, so it shows in full colour:
     * the vignette and the top go; where the picture melts into the page stays as it is.
     */
    private fun trailerLight(on: Boolean) {
        if (!::shade.isInitialized) return
        val time = if (on) 1400L else 600L
        shade.to(Shades.EDGE, if (on) 0f else 1f, time)
        // Rain or snow only over the still picture: a trailer plays clean.
        if (::weatherLayer.isInitialized) {
            weather(!on)
        }
        shade.to(Shades.TOP, if (on) 0.3f else 1f, time)
        if (on) shade.suit(null, time) else suitShade(time)
    }

    /** The shade behind the words as the picture on the screen needs it: the film of the day's, or in the rows the poster's. */
    private fun suitShade(ms: Long) {
        shade.suit(bright, ms)
    }

    private fun startHeroTrailer() {
        val p = picks.getOrNull(pickIndex) ?: return
        if (!prefs.heroTrailer || Fx.lite || idle || level != 0 || !hasWindowFocus() || menu != null) return
        if (p.homeTrailer.isBlank()) return
        handler.removeCallbacks(rotate)
        progressAnim?.cancel()
        heroTrailer.sound = prefs.heroTrailerSound
        heroTrailer.soundOnKey = false
        heroTrailer.start(p.homeTrailer, p)
    }

    private fun queueHeroTrailer() {
        handler.removeCallbacks(trailerDelay)
        if (prefs.heroTrailer && !Fx.lite && inFront) handler.postDelayed(trailerDelay, HERO_TRAILER_DELAY_MS)
        // The film's Turkish trailer from the trailer add-on, asked quietly while the picture shows:
        // a dubbed one is ready for this trailer or the next, never waited for.
        picks.getOrNull(pickIndex)?.let { StreailerTrailers.prefetch(it) }
    }

    private fun stopHeroTrailer() {
        handler.removeCallbacks(trailerDelay)
        if (::heroTrailer.isInitialized && heroTrailer.active) {
            heroTrailer.stop()
            schedule()
        }
    }

    /** [p]'s words, in their places. */
    private fun words(p: Pick) {
        tagView.text = when {
            p.key == resumeKey -> "KALDIĞIN YERDEN"
            p.key in pinFilmKeys -> "LEXIA SEÇKİSİ"
            shortEvening() && !p.isSeries && p.runtime in 1..SHORT_MIN -> "BU AKŞAM İÇİN KISA"
            p.key == moodFilmKey && pickIndex != 0 -> "HAVAYA GÖRE"
            // The platform's name is on the coloured badge under the title.
            p.provider.isNotEmpty() -> arrivedTag(p)
            p.isSeries -> "HAFTANIN DİZİLERİ"
            "cinema" in prefs.heroKinds && Cinemas.state(p) == "now" -> "ŞU AN SİNEMADA"
            pickIndex == 0 -> "GÜNÜN FİLMİ"
            else -> "BU HAFTA ÖNE ÇIKANLAR"
        }
        val logo = logos[p.logo]
        if (logo != null) {
            HomeLook.logo(logoView, logo, ui, LogoName.Place.PAGE)
            logoView.visibility = View.VISIBLE
            titleView.visibility = View.GONE
        } else {
            logoView.visibility = View.GONE
            titleView.visibility = View.VISIBLE
            titleView.text = p.title
        }
        if (p.imdb > 0) {
            badge.visibility = View.VISIBLE
            imdbScore.text = String.format(tr, "%.1f", p.imdb)
        } else {
            badge.visibility = View.GONE
        }
        certView.text = p.cert
        certView.visibility = if (p.cert.isEmpty()) View.GONE else View.VISIBLE
        // Where to watch it: the platform it is new on, else one it streams on, else cinemas.
        val inCinema = Cinemas.state(p) == "now"
        ui.setWhere(whereView, when {
            p.provider.isNotEmpty() -> p.provider
            inCinema -> ""
            p.where.isNotEmpty() -> p.where.first()
            else -> null
        })
        val parts = ArrayList<String>()
        if (p.year.isNotEmpty()) parts.add(p.year)
        if (p.runtime > 0) parts.add(lengthText(p.runtime))
        if (p.genres.isNotEmpty()) parts.add(p.genreWords())
        metaView.text = if (parts.isNotEmpty() && p.imdb > 0) parts.joinToString("   ·   ")
        else p.meta.replace("  ·  ", "   ·   ")
        whyView.text = if (shortEvening() && !p.isSeries && p.runtime in 1..SHORT_MIN && p.key !in pinFilmKeys)
            "Yarın iş var: bu akşam ${shortTime(p.runtime)} biten bir film." else p.reason
        whyView.visibility = if (whyView.text.isEmpty()) View.GONE else View.VISIBLE
        descView.text = p.overview
        val resuming = p.key == resumeKey
        resumeBtn.visibility = if (resuming) View.VISIBLE else View.GONE
        if (resuming) resumeBtn.text = resumeLabel(p)
        trailerBtn.visibility = if (p.hasTrailer) View.VISIBLE else View.GONE
        updateListBtn()
        // What is on screen: one line of facts, the story's first sentences, İzle (or Devam et), Fragman when there is one.
        val story = p.overview.ifBlank { p.tagline }
        HomeLook.story(taglineView, story, ui.u(STORY_W))
        taglineView.visibility = if (story.isBlank()) View.GONE else View.VISIBLE
        metaView.text = p.details(2).ifBlank { p.meta.replace("  ·  ", "   ·   ") }
        HomeLook.forFilm(ui, heroPlay, p, filmColor(), if (resuming) "Devam et" else "İzle")
        heroTrailerRound.visibility = if (p.hasTrailer) View.VISIBLE else View.GONE
        HomeLook.tintTitle(titleView, filmColor())
    }

    /** The film on the screen stands in the new lists as well: only what is said of it is brought up to date. */
    private fun keepPick(p: Pick) {
        val lines = (0 until heroText.childCount).map(heroText::getChildAt)
        val stood = lines.filter { it.visibility == View.VISIBLE }
        words(p)
        for (v in lines) if (v.visibility == View.VISIBLE && v !in stood) {
            v.animate().cancel()
            v.translationY = 0f
            v.alpha = 0f
            v.animate().alpha(1f).setStartDelay(0).setDuration(D.MED).start()
        }
        // Its trailer plays: the film turns once that is over.
        if (::heroTrailer.isInitialized && heroTrailer.active) return
        queueHeroTrailer()
        buildProgress()
        schedule()
    }

    /** The screensaver has gone on to other films under the home screen's faded words: they are written anew on waking. */
    private var wordsOld = false
    /** Waking, and the picture (its number, [imageToken]) that comes for it: over the last one, without a dip to black. */
    private var waking = false
    private var wokenFor = -1

    private fun showPick() {
        val p = picks.getOrNull(pickIndex) ?: return
        if (::heroTrailer.isInitialized) heroTrailer.stop()
        queueHeroTrailer()
        handler.removeCallbacks(saverTrailer)
        buildProgress()
        schedule()
        loadBackdrop(pickIndex)
        // The screensaver has words of its own: the home screen's fade away with it as they are (until 25 Aralık they were
        // taken down and written again while it faded, and for every film after that, unseen).
        if (idle) {
            wordsOld = true
            return
        }
        wordsOld = false
        buttons.visibility = View.VISIBLE
        heroText.animate().cancel()
        heroText.animate().alpha(0f).translationY(ui.uf(10)).setDuration(240).withEndAction {
            words(p)
            if (Fx.lite) {
                for (i in 0 until heroText.childCount) heroText.getChildAt(i).apply { animate().cancel(); alpha = 1f; translationY = 0f }
                heroText.translationY = ui.uf(16)
                heroText.animate().alpha(1f).translationY(0f).setDuration(D.SLOW)
                    .setInterpolator(DecelerateInterpolator(2.2f)).start()
                return@withEndAction
            }
            // A thin light passes once over the film's logo (or title) as it settles.
            (if (logoView.visibility == View.VISIBLE) logoView else titleView).let { t -> t.post { Fx.shine(t) } }
            // Like opening titles: label, title, badges, then the lines, each a beat after the other.
            heroText.alpha = 1f
            heroText.translationY = 0f
            var beat = 0
            for (i in 0 until heroText.childCount) {
                val c = heroText.getChildAt(i)
                c.animate().cancel()
                if (c.visibility != View.VISIBLE) continue
                c.alpha = 0f
                c.translationY = ui.uf(22)
                c.animate().alpha(1f).translationY(0f).setStartDelay(beat * 85L).setDuration(D.SLOW)
                    .setInterpolator(DecelerateInterpolator(2.2f)).start()
                beat++
            }
        }.start()
    }

    /** The strip shows the film on the screen; its frame's foot fills until the next film. */
    private fun buildProgress() {
        // On the screensaver nobody sees it: it is set again on waking.
        if (idle) return
        val done = progressFill?.scaleX ?: 0f
        strip.set(picks, pickIndex)
        // The lists came again under the same film: the bar goes on from where it was.
        progressFill = strip.fill?.also { if (progressAnim?.isRunning == true) it.scaleX = done }
        progressAnim?.takeIf { it.isRunning }?.let { (it as? ObjectAnimator)?.target = progressFill }
    }

    /** The [i]th film comes to the screen, from the strip. */
    private fun showFilm(i: Int) {
        if (i !in picks.indices || i == pickIndex || idle) return
        pickIndex = i
        showPick()
    }

    private fun startProgress() {
        progressAnim?.cancel()
        val fill = progressFill ?: return
        if ((!prefs.autoRotate || heroHeld) && !idle) {
            fill.scaleX = 1f
            return
        }
        val a = ObjectAnimator.ofFloat(fill, View.SCALE_X, 0f, 1f)
        a.duration = rotateMs
        a.interpolator = LinearInterpolator()
        a.start()
        progressAnim = a
        heroRest()
    }

    private fun loadBackdrop(index: Int) {
        val p = picks.getOrNull(index) ?: return
        imageToken += 1
        val token = imageToken
        if (waking) wokenFor = token
        val path = scene(p)
        val cached = backdrops[path]
        if (cached != null) {
            showBackdrop(cached)
            if (idle) saverOn(p, cached)
            prefetch(index)
            return
        }
        // A small copy comes first and shows as soft colour; the sharp picture then settles over it.
        // Not on the screensaver: there the last film stays, with its words, until the next one is sharp.
        var sharp = false
        if (p.backdrop.isNotEmpty() && !idle) Thread {
            val small = Net.bitmap("https://image.tmdb.org/t/p/w300${p.backdrop}", 300, true)?.let { Fx.soften(it) }
            runOnUiThread {
                if (small != null && !sharp && token == imageToken) {
                    showBackdrop(small)
                    // The sharp one, when it comes, fades over this without another cut.
                    softToken = token
                }
            }
        }.start()
        fetchBackdrop(path) { bmp ->
            sharp = true
            // Gone on to another film meanwhile: that one sees to its own neighbour.
            if (token != imageToken) return@fetchBackdrop
            if (bmp != null) {
                showBackdrop(bmp)
                if (idle) saverOn(p, bmp)
            } else if (idle) return@fetchBackdrop saverPassOver()
            prefetch(index)
        }
    }

    /** The picture [p] is shown with: the screensaver takes another of its own each time it comes round. */
    private fun scene(p: Pick) = if (idle) SaverScenes.of(p) else p.backdrop

    /** The film whose soft placeholder is on screen, so its sharp picture fades in without a cut. */
    private var softToken = -1

    /** The picture of the film after the [index]th is read now (on the screensaver its logo too). */
    private fun prefetch(index: Int) {
        if (picks.size < 2) return
        val p = picks[after(index)]
        val path = scene(p)
        if (!backdrops.containsKey(path)) fetchBackdrop(path) { }
        if (idle) saverWords.ahead(p)
    }

    /** Pictures on their way, and who waits for each: one asked for ahead is not fetched again at its turn. */
    private val fetching = HashMap<String, ArrayList<(Bitmap?) -> Unit>>()

    private fun fetchBackdrop(path: String, done: (Bitmap?) -> Unit) {
        if (path.isEmpty()) {
            done(null)
            return
        }
        fetching[path]?.let { it.add(done); return }
        fetching[path] = arrayListOf(done)
        val width = resources.displayMetrics.widthPixels
        val size = Img.homeBackdropSize(width)
        Thread {
            // A little below the screen: decoding a big picture never holds up the remote.
            Perf.belowScreen()
            // The full-size picture can be several MB and not come (busy network, weak TV): then the
            // 1280 one, so the film is never left blurred (10 Aralık, TV fotoğrafı).
            // Full colour even in light mode: no banding in the skies and dark scenes of the home screen.
            val bmp = Net.bitmap("https://image.tmdb.org/t/p/$size$path", width, true, fullColour = Img.homeFullColour)
                ?: if (size != "w1280") Net.bitmap("https://image.tmdb.org/t/p/w1280$path", width, true, fullColour = Img.homeFullColour) else null
            runOnUiThread {
                if (bmp != null) backdrops[path] = bmp
                fetching.remove(path)?.forEach { it(bmp) }
            }
        }.start()
    }

    /** The picture the screen is going dark for; null while no dip is on its way. */
    private var dip: Bitmap? = null

    private fun showBackdrop(bmp: Bitmap) {
        if (softToken == imageToken && front != null) {
            softToken = -1
            // Still going dark for the soft one: the sharp one takes its place there. (Shown at once, it
            // was covered by the soft one a moment later, and the film stayed blurred.)
            if (dip != null) dip = bmp else reveal(bmp, keepMotion = true)
            return
        }
        val woken = wokenFor == imageToken
        if (front == null || idle || woken) {
            if (dip != null) {
                // The screensaver came in the middle of a dip: that one is over, the dark lifts.
                dip = null
                blackout.animate().cancel()
                blackout.animate().alpha(0f).setDuration(380).start()
            }
            // The film the screensaver begins with is on the screen already: it just goes on.
            if ((idle || woken) && front?.let(Img::bitmapOf) === bmp) useFilmColor(bmp) else reveal(bmp)
            return
        }
        // Dip to black, then open on the next film, like a cut in the cinema.
        blackout.animate().cancel()
        dip = bmp
        blackout.animate().alpha(0.92f).setDuration(380).withEndAction {
            dip?.let { reveal(it, instant = true) }
            dip = null
            blackout.animate().alpha(0f).setDuration(1100).setInterpolator(DecelerateInterpolator(1.5f)).start()
        }.start()
    }

    /** The film's colour reaches the progress bar and, while a hero button is focused, the room light. */
    private fun useFilmColor(bmp: Bitmap) {
        // How bright the picture is where the words stand. (The left was looked at until 25 Aralık, and they are on the right.)
        bright = shade.need(bmp)
        if (!idle) suitShade(700)
        val c = Fx.accent(bmp)
        filmTint = if (c == 0) 0 else Color.argb(120, Color.red(c), Color.green(c), Color.blue(c))
        if (currentFocus?.let { it.parent === buttons } == true) tintTo(filmTint)
        // The name, İzle and a chosen top-bar button take the new film's light.
        if (::heroPlay.isInitialized) {
            HomeLook.stylePlay(ui, heroPlay, c)
            if (titleView.visibility == View.VISIBLE) HomeLook.tintTitle(titleView, c)
        }
    }

    /** The film on screen's own colour (opaque), 0 when its picture has none. */
    private fun filmColor(): Int = if (filmTint == 0) 0 else Color.rgb(Color.red(filmTint), Color.green(filmTint), Color.blue(filmTint))

    /** ▶ on the remote: the film under it (a card's, else the big one) as "İzle" would, on from where it was left. */
    private fun playKey(e: KeyEvent): Boolean {
        if (menu != null || sidePanel != null || updateWall != null || moving != null || movingRow != null) return false
        val p = currentFocus?.getTag(R.id.lexia_pick) as? Pick ?: picks.getOrNull(pickIndex)?.takeIf { level == 0 } ?: return false
        if (!PlayKey.mine(this, e, ::heroTrailer.isInitialized && heroTrailer.heard)) return false
        if (PlayKey.pressed(e)) if (playback.last(p.key).isNotBlank() && !Cinemas.only(this, p)) resume(p) else playHero(p)
        return true
    }

    /** İzle on the film of the day: on from where it was left, else its sources; a film only in cinemas, its page. */
    private fun playHero(p: Pick) {
        when {
            p.key == resumeKey -> resume(p)
            Cinemas.only(this, p) -> openDetail(p, null, null)
            else -> MediaSourcePickerActivity.open(this, p)
        }
    }

    private fun reveal(bmp: Bitmap, instant: Boolean = false, keepMotion: Boolean = false) {
        useFilmColor(bmp)
        val target = if (front === backA) backB else backA
        val old = front
        target.animate().cancel()
        target.setImageBitmap(bmp)
        target.alpha = 0f
        stage.bringChildToFront(target)
        // Sharp over soft: the same picture, so it carries on from the soft one's size.
        val carry = if (keepMotion && old != null) old.scaleX else 0f
        kenBurns?.cancel()
        target.pivotX = stage.width * (if (pickIndex % 2 == 0) 0.7f else 0.3f)
        target.pivotY = stage.height * 0.35f
        val a = ObjectAnimator.ofPropertyValuesHolder(
            target,
            PropertyValuesHolder.ofFloat(View.SCALE_X, if (carry > 1f) carry else 1.02f, 1.1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, if (carry > 1f) carry else 1.02f, 1.1f)
        )
        a.duration = if (carry > 1f) (24000 * (1.1f - carry) / 0.08f).toLong().coerceAtLeast(1000) else 24000
        a.interpolator = LinearInterpolator()
        if (Fx.lite) {
            target.scaleX = 1.02f
            target.scaleY = 1.02f
        } else {
            a.start()
            kenBurns = a
            heroRest()
        }
        front = target
        if (instant) {
            target.alpha = 1f
            old?.alpha = 0f
            return
        }
        target.animate().alpha(1f).setDuration(if (keepMotion) 700 else 1200).withEndAction {
            if (old != null && front === target) old.alpha = 0f
        }.start()
    }

    // ---------- Weather, network, greeting ----------

    /** "yağmur", "kar", "fırtına" for weather that falls; null for the rest. */
    private fun kindOf(code: Int): String? = when (code) {
        in 51..67, in 80..82 -> "yağmur"
        in 71..77, 85, 86 -> "kar"
        in 95..99 -> "fırtına"
        else -> null
    }

    /** The weather in a word, for the line under the greeting: "Yağmurlu", "Açık"… */
    private fun weatherWord(code: Int): String = when (code) {
        0 -> "Açık"
        1, 2 -> "Parçalı bulutlu"
        3 -> "Bulutlu"
        45, 48 -> "Sisli"
        in 51..67 -> "Yağmurlu"
        in 80..82 -> "Sağanak"
        in 71..77, 85, 86 -> "Karlı"
        in 95..99 -> "Fırtınalı"
        else -> "Bulutlu"
    }

    /**
     * The weather icon lives, as in Apple's Weather: the sun turns slowly, the moon glows softly,
     * a cloud drifts, rain and snow bob. Still on weak TVs. It lives for a quarter of a minute, then
     * rests: an endless one kept the whole home screen drawing every frame (13 Aralık, hız turu).
     */
    private fun liveIcon(v: ImageView, icon: Int) {
        (v.getTag(R.id.lexia_anim) as? android.animation.Animator)?.cancel()
        v.rotation = 0f
        v.translationX = 0f
        v.translationY = 0f
        v.alpha = 1f
        if (Fx.lite) return
        val a: android.animation.Animator = when (icon) {
            R.drawable.ic_sun -> ObjectAnimator.ofFloat(v, View.ROTATION, 0f, 360f).apply {
                duration = 40_000
                interpolator = android.view.animation.LinearInterpolator()
            }
            R.drawable.ic_moon -> ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.7f).apply {
                duration = 3_000
                repeatCount = 4
                repeatMode = ValueAnimator.REVERSE
            }
            R.drawable.ic_cloud, R.drawable.ic_fog -> ObjectAnimator.ofFloat(v, View.TRANSLATION_X, -ui.uf(3), ui.uf(3)).apply {
                duration = 4_000
                repeatCount = 4
                repeatMode = ValueAnimator.REVERSE
            }
            else -> ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, -ui.uf(2), ui.uf(2)).apply {
                duration = 1_200
                repeatCount = 10
                repeatMode = ValueAnimator.REVERSE
            }
        }
        v.setTag(R.id.lexia_anim, a)
        a.start()
    }

    private fun liveIcons(run: Boolean) {
        for (v in listOfNotNull(
            if (::weatherIcon.isInitialized) weatherIcon else null,
            if (::ambientCorner.isInitialized) ambientCorner.weatherIcon else null
        )) {
            val a = v.getTag(R.id.lexia_anim) as? android.animation.Animator ?: continue
            if (run) a.resume() else a.pause()
        }
    }

    private fun weatherIconFor(code: Int, day: Boolean): Int = when (code) {
        0, 1 -> if (day) R.drawable.ic_sun else R.drawable.ic_moon
        45, 48 -> R.drawable.ic_fog
        in 51..67, in 80..82 -> R.drawable.ic_rain
        in 71..77, 85, 86 -> R.drawable.ic_snow
        in 95..99 -> R.drawable.ic_storm
        else -> R.drawable.ic_cloud
    }

    private fun loadWeather() {
        lastWeather = System.currentTimeMillis()
        Thread {
            var lat: Double? = if (prefs.city.isNotEmpty()) prefs.cityLat.toDouble() else null
            var lon: Double? = if (prefs.city.isNotEmpty()) prefs.cityLon.toDouble() else null
            if (lat == null) for (address in listOf("https://ipapi.co/json/", "https://get.geojs.io/v1/ip/geo.json")) {
                val b = Net.get(address) ?: continue
                try {
                    val o = JSONObject(b)
                    lat = o.optString("latitude").toDoubleOrNull()
                    lon = o.optString("longitude").toDoubleOrNull()
                } catch (e: Exception) {
                }
                if (lat != null && lon != null) break
            }
            if (lat == null || lon == null) return@Thread
            val body = Net.get(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,weather_code,is_day&hourly=weather_code&forecast_hours=3&timezone=auto"
            ) ?: return@Thread
            try {
                val cur = JSONObject(body).getJSONObject("current")
                // What the next two hours bring, when it is not what falls now.
                val soon = try {
                    val hours = JSONObject(body).getJSONObject("hourly").getJSONArray("weather_code")
                    val now = cur.getInt("weather_code")
                    (1 until minOf(3, hours.length())).firstNotNullOfOrNull { i ->
                        val k = kindOf(hours.getInt(i))
                        if (k != null && k != kindOf(now)) i to k else null
                    }
                } catch (_: Exception) { null }
                val temp = cur.getDouble("temperature_2m").roundToInt()
                val icon = weatherIconFor(cur.getInt("weather_code"), cur.optInt("is_day", 1) == 1)
                val code = cur.getInt("weather_code")
                runOnUiThread {
                    weatherLayer.kind = if (!prefs.ambience || Fx.lite) WeatherLayer.Kind.NONE else when (code) {
                        in 51..67, in 80..82, in 95..99 -> WeatherLayer.Kind.RAIN
                        in 71..77, 85, 86 -> WeatherLayer.Kind.SNOW
                        else -> WeatherLayer.Kind.NONE
                    }
                    tempView.text = "$temp°"
                    weatherIcon.setImageResource(icon)
                    PageSaver.temp = "$temp°"
                    PageSaver.weatherIcon = icon
                    liveIcon(weatherIcon, icon)
                    weatherNote.text = soon?.let { (h, k) -> "${if (h <= 1) "1 saat" else "$h saat"} içinde $k" }.orEmpty()
                    weatherNote.visibility = if (soon != null) View.VISIBLE else View.GONE
                    Fx.weatherTemp = "$temp°"
                    Fx.weatherIcon = icon
                    weatherCode = code
                    weatherTempC = temp
                    useMood()
                    if (prefs.weather) weatherBox.visibility = View.VISIBLE
                    updateGreeting()
                }
            } catch (e: Exception) {
            }
        }.start()
    }

    private fun updateNet() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = try { cm?.getNetworkCapabilities(cm.activeNetwork) } catch (e: Exception) { null }
        val online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val wired = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        netImg.setImageResource(if (wired) R.drawable.ic_ethernet else R.drawable.ic_wifi)
        netImg.alpha = if (online) 1f else 0.35f
        // Online the network button is not needed; without internet it shows, to open the settings.
        if (::netButton.isInitialized) netButton.visibility = if (online) View.GONE else View.VISIBLE
    }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    netCame++
                    updateNet()
                    // Came back online: fill anything that failed to load.
                    if (prefs.showPicks && (picks.isEmpty() || picksMissed)) startPicks()
                    if (prefs.weather && weatherBox.visibility != View.VISIBLE) loadWeather()
                    Img.again()
                }
            }

            override fun onLost(network: Network) {
                runOnUiThread { updateNet() }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        } catch (e: Exception) {
        }
    }

    private fun updateGreeting() {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val hello = when {
            h < 5 -> "İyi geceler"
            h < 12 -> "Günaydın"
            h < 18 -> "İyi günler"
            else -> "İyi akşamlar"
        }
        greeting.text = if (prefs.name.isEmpty()) hello else "$hello, ${prefs.name}"
        greeting.visibility = if (prefs.greet) View.VISIBLE else View.GONE
        dateText.text = smartLine(c)
    }

    /**
     * The line under the greeting says what matters most today: tonight's plan, a followed
     * series' new episode, or else the date and the weather in a word. In capitals, but for a title: its own letters.
     */
    private fun smartLine(c: Calendar): String {
        MovieNight.get(prefs)?.takeIf { it.at > System.currentTimeMillis() }?.let { plan ->
            return "${MovieNight.day(plan.at).uppercase(tr)}  ·  ${plan.film.title}"
        }
        prefs.watchlist.firstOrNull { p -> episodeToday(p) != null }?.let { p ->
            val n = Episodes.of(p)
            return "BUGÜN ${(n?.let { Episodes.what(it) } ?: "yeni bölüm").uppercase(tr)}  ·  ${p.title}"
        }
        val day = SimpleDateFormat("d MMMM EEEE", tr).format(c.time)
        val w = if (prefs.weather && tempView.text.isNotEmpty() && weatherCode >= 0) "  ·  ${weatherWord(weatherCode)}, ${tempView.text}" else ""
        return (day + w).uppercase(tr)
    }

    // ---------- Updates ----------

    private fun showUpdatePill() {
        if (Updater.available && !Updater.busy) {
            updateCapsule.waiting(Updater.latest)
        } else if (Updater.busy && updateCapsule.view.visibility != View.VISIBLE && Updater.status.isNotEmpty()) {
            // A home screen made anew while an update downloads or waits: it shows where it is.
            showUpdateProgress(Updater.status)
        } else if (!Updater.busy) {
            updateCapsule.hide()
        }
    }

    private fun startUpdate() {
        if (!Updater.available) return
        // Started by itself (not by a key): installed only while the home screen is in front, never
        // in the middle of a film or a page the download outlasted.
        Updater.install(this, auto = true) { showUpdateProgress(it) }
    }

    /**
     * A note in the top bar as dark glass with a coloured dot before the words; chosen, the white
     * plate with dark words (as every chosen button), growing a little. No rim: a line round it looked cheap (TV, 22 Aralık).
     */
    private fun barCapsule(label: String, dotColor: Int): TextView {
        val t = ui.text(label, 20, C.TEXT, 600)
        t.gravity = Gravity.CENTER_VERTICAL
        t.isFocusable = true
        t.isClickable = true
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.maxWidth = ui.u(560)
        val dot = GradientDrawable()
        dot.shape = GradientDrawable.OVAL
        dot.setColor(dotColor)
        dot.setBounds(0, 0, ui.u(10), ui.u(10))
        val glass = ui.round(Color.argb(172, 18, 20, 26), 28)
        val white = ui.round(Color.WHITE, 28)
        t.setCompoundDrawables(dot, null, null, null)
        t.compoundDrawablePadding = ui.u(12)
        t.setPadding(ui.u(20), 0, ui.u(24), 0)
        fun style(f: Boolean) {
            t.background = if (f) white else glass
            t.setTextColor(if (f) C.INK else C.TEXT)
        }
        style(false)
        t.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(t, f, 1.06f, 12)
        }
        t.layoutParams = ui.ll(ui.wrap, ui.u(56), right = 18)
        return t
    }

    /** While the update comes: where it is, not a button (only "Tekrar dene" is one again). */
    private fun showUpdateProgress(status: String) {
        val had = updateCapsule.view.isFocused
        updateCapsule.progress(status, Updater.latest)
        if (had && !updateCapsule.view.isFocusable) focusFirst()
    }

    // ---------- Lifecycle ----------

    /** After LeXia closed by itself: what went wrong, shown once, so its photo tells what to fix. */
    private fun showLastCrash() {
        val f = App.crashFile(this)
        val at = try { if (f.exists()) f.lastModified() else 0L } catch (_: Throwable) { 0L }
        if (at == 0L || at <= prefs.crashShown) return
        prefs.crashShown = at
        val text = try { f.readText().take(3000) } catch (_: Throwable) { return }
        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            Dialogs.message(this, "LeXia az önce kapandı", "Aşağıdaki yazının fotoğrafını gönderirsen sorun bulunup düzeltilir.\n\n$text", primary = "Kapat")
        }, 1200L)
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        heroRest()
        // Back from the film's page, where a source may have been found: "Vizyonda" is "İzle" now.
        if (::heroPlay.isInitialized) picks.getOrNull(pickIndex)?.let { HomeLook.forFilm(ui, heroPlay, it, filmColor(), if (it.key == resumeKey) "Devam et" else "İzle") }
        // The evenings LeXia was used: a small JSON read and written, not on the way back home.
        val app = applicationContext
        Perf.later("taste-active") { Taste.active(app) }
        handler.removeCallbacks(undecidedCheck)
        if (Taste.undecided()) handler.postDelayed(undecidedCheck, 1500L)
        liveIcons(true)
        if (level == 0 && !idle) queueHeroTrailer()
        // Ayarlar › Görünüm › Yazı boyutu changed: build the screen again with the new text size.
        if (prefs.textSize != builtBig) {
            recreate()
            return
        }
        HomeButtonService.resume()
        showLastCrash()
        // Back on the home screen after the day's first look at "Kaldığın yerden": new films from now on.
        if (resumeKey.isNotEmpty() && prefs.resumeFirstDay == todayStr() && savedPicks == null && picks.any { it.key == resumeKey } && picks.size > 1) {
            genreSig = ""
            applyGenres()
        }
        dropResumed()
        handler.removeCallbacks(healthy)
        handler.postDelayed(healthy, 20_000L)
        handler.removeCallbacks(liteCheck)
        if (!prefs.lite && !prefs.liteAsked) handler.postDelayed(liteCheck, 25_000L)
        // Read ahead quietly, after the screen has settled; a quick trip away and back does not queue
        // them again (they were posted anew at every return, and ran even after LeXia was left).
        // Keşfet's list, so it opens at once.
        handler.removeCallbacks(exploreWarm)
        handler.postDelayed(exploreWarm, 4_000L)
        // Yerli diziler: the kept episode days reach the bell and the badges (TMDB again only when old).
        handler.removeCallbacks(yerliWarm)
        handler.postDelayed(yerliWarm, 6_000L)
        // The source search, so the first film opened shows its sources at once.
        handler.removeCallbacks(sourcesWarm)
        handler.postDelayed(sourcesWarm, 8_000L)
        // "Yükselişte" badges for Keşfet and the search page.
        handler.removeCallbacks(risingWarm)
        handler.postDelayed(risingWarm, 8_000L)
        // As App sets it for every page: also light where this TV draws the home screen slowly.
        saverLite = prefs.lite || Guard.fragile(this, "MainActivity")
        Fx.lite = saverLite || Smooth.slow(this, "MainActivity")
        NightSleep.schedule(this)
        // Rows drawn again (the film just opened moves to "Son baktıkların"): the remote stays on its film.
        // After the page's slide back (0,17 s), so coming home does not stutter (TV, 29 Kasım).
        drawRowsAgain()
        // Films put in Listem by older versions get a date now, for "Listende 3 haftadır bekliyor".
        if (prefs.listAdded.isEmpty() && prefs.watchlist.isNotEmpty()) prefs.watchlist = prefs.watchlist
        handler.removeCallbacks(morningCheck)
        handler.postDelayed(morningCheck, 3000L)
        // Listem backup: keeps the copy fresh; on a fresh install it can bring the lists back.
        Backup.sync(this) {
            runOnUiThread {
                refreshMarks()
                refreshRecent()
                refreshShelf()
                Glass.toast(this, "Listelerin yedekten geri geldi", long = true)
            }
        }
        maybeStartSetup()
        refreshHomeNudge()
        handler.removeCallbacks(nightTick)
        handler.postDelayed(nightTick, 900L)
        handler.removeCallbacks(weekendCheck)
        handler.postDelayed(weekendCheck, 2500L)
        // The weekend plan: today's film, said once a day.
        handler.removeCallbacks(weekendToday)
        handler.postDelayed(weekendToday, 4_000L)
        updateGreeting()
        updateNet()
        if (Cache.clearRequested) {
            Cache.clearRequested = false
            backdrops.clear()
            logos.clear()
            thumbs.clear()
            appColors.clear()
            Img.clear()
            allPicks = emptyList()
            picks = emptyList()
            lastPicks = 0L
        }
        for (c in clocks) applyClock(c)
        for (c in rolling) c.use24 = prefs.clock24
        hero.visibility = if (prefs.showPicks) View.VISIBLE else View.INVISIBLE
        strip.view.alpha = if (prefs.showPicks) strip.view.alpha else 0f
        stage.visibility = if (prefs.showPicks && prefs.background == "film") View.VISIBLE else View.GONE
        ambience.visibility = stage.visibility
        // The card the remote was on stays chosen while the rows are drawn again (Listem changed on a film page).
        val spot = FocusKeep.save(this)
        refreshDock()
        arrangeRows()
        refreshShelf()
        showTopRows()
        applyGenres()
        FocusKeep.restore(this, spot)
        val now = System.currentTimeMillis()
        if (prefs.showPicks && (allPicks.isEmpty() || now - lastPicks > PICKS_EVERY_MS)) startPicks()
        val wsig = "${prefs.weather}|${prefs.city}|${prefs.ambience}|${prefs.lite}"
        if (!prefs.weather) weatherBox.visibility = View.GONE
        if (prefs.weather && (wsig != weatherSig || now - lastWeather > 30 * 60 * 1000L)) {
            weatherSig = wsig
            loadWeather()
        }
        schedule()
        resetIdle()
        holdScreen()
        refreshReminder()
        updateBell()
        if (!prefs.ambience || Fx.lite) weatherLayer.kind = WeatherLayer.Kind.NONE
        weather(true)
        handler.removeCallbacks(updateCheck)
        if (Updater.waitingForPermission && Updater.canInstall(this)) {
            startUpdate()
            handler.postDelayed(updateCheck, 30 * 60 * 1000L)
        } else {
            showUpdatePill()
            // Not again at every short trip to a film page: the version, the owner's settings and the bell were
            // all asked for anew while the home screen was still coming in. One that waits to be installed is.
            val since = android.os.SystemClock.uptimeMillis() - lastUpdateLook
            if (lastUpdateLook == 0L || since > UPDATE_LOOK_MS || Updater.available) handler.post(updateCheck)
            else handler.postDelayed(updateCheck, 30 * 60 * 1000L - since)
        }
        handler.removeCallbacks(remoteTick)
        remoteState = Remote.sig()
        handler.postDelayed(remoteTick, 5 * 60 * 1000L)
        if (Remote.mustUpdate()) showUpdateWall()
        if (Saver.previewRequested) {
            // "Şimdi önizle" in the settings: start the screensaver as soon as we are back.
            Saver.previewRequested = false
            handler.postDelayed({ enterIdle(force = true) }, 700)
        }
    }

    /** Up for 20 seconds on screen: LeXia opens fine, the crash shield's count goes back to zero. */
    private val healthy = Runnable { Guard.ok(this) }

    private val exploreWarm = Runnable { ExploreActivity.warm(this) }
    private val yerliWarm = Runnable { YerliTv.warm(this) }
    private val sourcesWarm = Runnable { Housekeeping.warmSources(this) }
    private val risingWarm = Runnable { Perf.fetch("rising") { TmdbDiscover.loadRising() } }
    private val weekendToday = Runnable {
        if (!isFinishing && hasWindowFocus()) WeekendActivity.todayOnce(this)?.let {
            Glass.toast(this, "Bugünkü programın: $it", long = true)
        }
    }

    /**
     * TVs with 2 GB of memory or less: offer Hafif mod once (never turned on by itself). Waits until
     * nothing else is on screen (a window, a menu), the screen saver is not running.
     */
    private val liteCheck = Runnable { suggestLite() }

    private fun weakTv(): Boolean = try {
        val am = getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        am.isLowRamDevice || mi.totalMem < 2_600L * 1024 * 1024
    } catch (e: Exception) {
        false
    }

    private fun suggestLite() {
        if (prefs.lite || prefs.liteAsked || isFinishing) return
        if (!weakTv()) {
            prefs.liteAsked = true
            return
        }
        if (!hasWindowFocus() || idle) {
            handler.postDelayed(liteCheck, 60_000L)
            return
        }
        prefs.liteAsked = true
        Dialogs.confirm(
            this, "Hafif mod açılsın mı?",
            "Bu TV'nin belleği az. Hafif mod ışık ve bulanıklık gibi süsleri kapatır, gezinmek daha akıcı olur. " +
                "İstediğin zaman Ayarlar › Sorun giderme'den değiştirebilirsin."
        ) {
            prefs.lite = true
            Fx.lite = true
            recreate()
        }
    }

    override fun onPause() {
        super.onPause()
        opening?.finish()
        inFront = false
        heroRest()
        // Nothing moves while another app is on screen (it ran on at 60 fps behind Netflix).
        if (::updateCapsule.isInitialized) updateCapsule.rest()
        // Another LeXia page left alone shows these films too (PageSaver). Worked out on the quiet
        // lane: "Karışık" asks the taste, Senin için, Listem and every genre row, and doing it here on
        // the main thread made every page opened from home stutter as it slid in (TV, 14 Aralık).
        val first = picks.getOrNull(pickIndex)
        Perf.later("pageSaver") {
            val films = (listOfNotNull(first) + saverFilms()).filter { it.backdrop.isNotEmpty() }.distinctBy { it.key }
            // Every film carries its own heading, as on the home screen's: a film coming in 2027 is
            // "YAKINDA", never "GÜNÜN FİLMLERİ" (TV, 15 Aralık).
            val todays = picks.mapTo(HashSet()) { it.key }
            PageSaver.tags = films.associate { it.key to saverHeading(it, it.key in todays) }
            PageSaver.films = films
        }
        // "Kaldığın yerden" was on the screen first: today it has had its turn.
        if (resumeKey.isNotEmpty() && (savedPicks ?: picks).firstOrNull()?.key == resumeKey) prefs.resumeFirstDay = todayStr()
        handler.removeCallbacks(rowsAgain)
        // The living weather icons rest while another page or app is on screen: no work for nothing.
        liveIcons(false)
        if (::heroStage.isInitialized) heroStage.wake()
        stopHeroTrailer()
        if (::opener.isInitialized) opener.shut()
        handler.removeCallbacks(healthy)
        handler.removeCallbacks(liteCheck)
        handler.removeCallbacks(rotate)
        handler.removeCallbacks(updateCheck)
        handler.removeCallbacks(remoteTick)
        handler.removeCallbacks(nightTick)
        handler.removeCallbacks(weekendCheck)
        handler.removeCallbacks(morningCheck)
        handler.removeCallbacks(exploreWarm)
        handler.removeCallbacks(yerliWarm)
        handler.removeCallbacks(sourcesWarm)
        handler.removeCallbacks(risingWarm)
        handler.removeCallbacks(weekendToday)
        progressAnim?.cancel()
        endMove()
        endRowMove()
        if (idle) exitIdle()
        // After the screensaver's end, which brings the home screen's rain back.
        weatherLayer.animate().cancel()
        weatherLayer.stop()
        handler.removeCallbacks(idleTimer)
        // Last, since leaving the screensaver above turns the hold back on.
        handler.removeCallbacks(holdRelease)
        holdReleaseQueued = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

}
