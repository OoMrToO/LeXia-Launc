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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object {
        /** Hero title logos waited for before the first rows; the rest load after. */
        private const val FIRST_LOGOS = 4
        /** The film list is asked for again this long after it was last. */
        private const val PICKS_EVERY_MS = 3 * 60 * 60 * 1000L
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
        private const val SIDE_PANEL_W = 700
        private const val SIDE_TILE_W = 284
        /** How long the screensaver's trailer marathon lasts before the pictures come back. */
        private const val SAVER_TRAILERS_MS = 30 * 60_000L
        private const val SHELF_H = 330
        private const val TOP_H = 420
        private const val POSTER_H = 470
        /** "Bugün yaş günü" shows from this many films (a row of one or two looks empty). */
        private const val BDAY_MIN = 3
        /** "Yarım kalanlar" scene cards' width (16:9). */
        private const val WIDE_W = 520
        /** The shelf light under a poster: its height, and how much of it lies under the poster. */
        private const val FLOOR_H = 70
        private const val FLOOR_UNDER = 20
        private const val OLD_TILE = "contOld"
        private const val PLAT_H = 300
        /** After this long without a key, the quiet top bar is fully back. */
        private const val BAR_WAKE_MS = 8_000L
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
    private val tintDrawable = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(0, 0, 0))
    private var tintColor = 0
    /** The light of the film on screen (Fx.accent), used by the hero's buttons and progress bar. */
    private var filmTint = 0
    private var filmFill = Color.WHITE
    private var tintAnim: ValueAnimator? = null
    private val scrims = ArrayList<View>()
    private lateinit var boost: View
    private var boostLevel = 0f
    private lateinit var daylight: View
    private var daylightColor = -1
    private lateinit var ambient: FrameLayout
    private lateinit var ambientTitle: TextView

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
    private lateinit var progress: LinearLayout
    private var progressAnim: Animator? = null
    private var progressFill: View? = null

    // Rows
    private lateinit var scroller: HorizontalScrollView
    private lateinit var row: LinearLayout
    private lateinit var shelf: LinearLayout
    private lateinit var shelfScroller: HorizontalScrollView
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
    private lateinit var peek: HomePeek
    /** The bar at the top (greeting, weather, clock…): it goes quiet while the remote is elsewhere. */
    private lateinit var topBarView: View
    private val barWake = Runnable { quietBar(false) }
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
    private lateinit var ambientMeta: TextView
    private lateinit var ambientTag: TextView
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
    private lateinit var ambientLine: TextView
    /** Screensaver: "Film gecesine 2 sa 10 dk · Dune". */
    private lateinit var nightLine: TextView
    private lateinit var ambientClock: RollingClock
    /** The clock in the top bar, where the screensaver's clock flies back to. */
    private var barClock: RollingClock? = null
    private lateinit var ambientWeather: LinearLayout
    private lateinit var ambientWeatherIcon: ImageView
    private lateinit var ambientTemp: TextView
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
    /** The film print's grain over the picture; gone in light mode (which can come on later). */
    private var grain: View? = null
    /** Looks for a new version every 30 minutes while the home screen is open. */
    private val updateCheck = object : Runnable {
        override fun run() {
            Housekeeping.refreshRepos(this@MainActivity)
            if (picksMissed && prefs.showPicks) startPicks()
            // Their "asked today?" checks read their stored lists: off the main thread (every return home).
            val self = this@MainActivity
            Thread {
                SeasonWatch.refresh(self) { runOnUiThread { if (!isFinishing) { updateBell(); drawRowsAgain() } } }
                TrailerWatch.refresh(self) { runOnUiThread { if (!isFinishing) updateBell() } }
                Follow.refresh(self) { runOnUiThread { if (!isFinishing && !isDestroyed) { refreshNewRows(); showTopRows() } } }
            }.start()
            Updater.check(this@MainActivity) {
                remoteChanged()
                showUpdatePill()
                updateBell()
                // Never in the middle of a film: the update waits for the next check.
                if (Updater.available && prefs.autoUpdate && Updater.canInstall(this@MainActivity) && !com.nuvio.tv.LeXiaCinema.playing) startUpdate()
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
    private val rotateMs: Long get() = (if (idle) prefs.saverSec else prefs.rotateSec) * 1000L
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
    /** The side panel's glass, whose light glides as the remote moves over the apps. */
    private var sideGlass: LiquidGlass? = null
    /** The screensaver's trailer marathon: trailers play until this time, then the pictures come back. */
    private var saverTrailersUntil = 0L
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
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private var holdReleaseQueued = false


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
        val m = ui.match
        val w = ui.wrap
        screenH = resources.displayMetrics.heightPixels
        val screenW = resources.displayMetrics.widthPixels

        frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)

        val base = View(this)
        base.background = ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#1A1F29"), Color.parseColor("#0A0B0E"), Color.BLACK
        )
        frame.addView(base, ui.fl(m, m))

        stage = FrameLayout(this)
        backA = ImageView(this)
        backB = ImageView(this)
        for (b in listOf(backA, backB)) {
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            stage.addView(b, ui.fl(m, m))
        }
        frame.addView(stage, ui.fl(m, m))
        // Sinematik evren: the picture as a film print (still grain, no work while nothing moves).
        grain = Fx.grain(this)
        frame.addView(grain, ui.fl(m, m))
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
            // The full-screen trailer (sinema anı) in 1080p; a TV that stutters goes back to 720p for good.
            t.height = HeroTrailer.fullScreen(this)
            t.onStutter = { t.stepDown() }
            t.onShowing = { on ->
                if (::heroStage.isInitialized) heroStage.trailerShowing(on)
                if (idle) saverTrailerShowing(on) else trailerLight(on)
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

        // Cinematic vignette and scrims keep text readable on any picture.
        val vignette = View(this)
        val vg = GradientDrawable()
        vg.gradientType = GradientDrawable.RADIAL_GRADIENT
        vg.colors = intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(150, 0, 0, 0))
        vg.gradientRadius = screenW * 0.78f
        vg.setGradientCenter(0.62f, 0.32f)
        vignette.background = vg
        frame.addView(vignette, ui.fl(m, m))
        // The words stand on the right (HomeLook): dark only there, the picture bright on the left.
        val left = View(this)
        left.background = HomeLook.rightShade(ui)
        frame.addView(left, ui.fl((screenW * 0.72f).toInt(), m, Gravity.END))
        val bottom = View(this)
        bottom.background = ui.gradient(
            GradientDrawable.Orientation.TOP_BOTTOM,
            Color.argb(0, 0, 0, 0), Color.argb(150, 0, 0, 0), Color.argb(245, 0, 0, 0)
        )
        frame.addView(bottom, ui.fl(m, (screenH * 0.6f).toInt(), Gravity.BOTTOM))
        val top = View(this)
        top.background = ui.gradient(
            GradientDrawable.Orientation.TOP_BOTTOM,
            Color.argb(130, 0, 0, 0), Color.argb(0, 0, 0, 0)
        )
        frame.addView(top, ui.fl(m, ui.u(240), Gravity.TOP))
        scrims.addAll(listOf(vignette, left, bottom, top))
        // Bright pictures (snow, sky, a white room) get a deeper shade behind the text.
        boost = View(this)
        boost.background = ui.gradient(
            GradientDrawable.Orientation.BR_TL,
            Color.argb(170, 0, 0, 0), Color.argb(90, 0, 0, 0), Color.argb(0, 0, 0, 0)
        )
        boost.alpha = 0f
        frame.addView(boost, ui.fl(m, m))
        // The light of the hour used to lie over the picture and made films look washed out (the
        // viewer asked it gone): it stays hidden. The focused app's colour stays, softer than before.
        daylight = View(this)
        daylight.visibility = View.GONE
        frame.addView(daylight, ui.fl(m, m))
        val tint = View(this)
        tint.background = tintDrawable
        frame.addView(tint, ui.fl(m, m))
        ambience = FrameLayout(this)
        frame.addView(ambience, ui.fl(m, m))

        content = FrameLayout(this)
        frame.addView(content, ui.fl(m, m))
        heroStage = HeroCinema(
            this, ui, frame, content, stage, scrims,
            // Rain or snow, the hour's light and the app's colour wash: none of them over the film.
            veils = listOf(weatherLayer, daylight, tint, boost),
            film = { picks.getOrNull(pickIndex) },
            logo = { logoView.drawable?.takeIf { logoView.visibility == View.VISIBLE } },
            // A trailer not known to be dubbed or original may carry Turkish subtitles in its picture.
            wordsInPicture = {
                val key = if (::heroTrailer.isInitialized) heroTrailer.where()?.first else null
                val label = picks.getOrNull(pickIndex)?.trailers?.firstOrNull { it.key == key }?.label?.lowercase(tr).orEmpty()
                !("dubla" in label || "orijinal" in label || "original" in label) || "altyaz" in label
            },
            captionsAllowed = { heroCaptionsAllowed(heroTrailer.where()?.first, picks.getOrNull(pickIndex)) },
            nameShownElsewhere = { idle }
        )
        saverKeys.onHeardChanged = { heard ->
            if (::heroStage.isInitialized) heroStage.soundHeard(heard)
        }

        root = ui.vbox()
        root.clipChildren = false
        root.clipToPadding = false
        root.setPadding(ui.u(110), ui.u(52), ui.u(110), ui.u(50))
        content.addView(root, ui.fl(m, screenH))

        // At least 76 high, taller when the greeting needs it (big text, small TVs): the date never gets cut off.
        val bar = topBar()
        topBarView = bar
        bar.post { sayHello() }
        bar.minimumHeight = ui.u(76)
        root.addView(bar, ui.ll(m, w))
        root.addView(View(this), ui.ll(m, 0, weight = 1f))
        // The film of the day on the right, centred (as the film page's opening).
        val heroLp = ui.ll(ui.u(1000), w)
        heroLp.gravity = Gravity.END
        heroLp.rightMargin = -ui.u(60)
        root.addView(heroBlock(), heroLp)

        row = ui.hbox()
        scroller = rowScroller(row)
        val slp = ui.ll(m, w, top = 26)
        slp.leftMargin = -ui.u(30)
        slp.rightMargin = -ui.u(30)
        root.addView(scroller, slp)

        val films = topBlock("BU HAFTANIN TOP 10 FİLMİ")
        topShelf = films.first
        topRow = films.second
        root.addView(topShelf, ui.ll(m, ui.u(TOP_H)))
        val series = topBlock("BU HAFTANIN TOP 10 DİZİSİ")
        tvShelf = series.first
        tvRow = series.second
        root.addView(tvShelf, ui.ll(m, ui.u(TOP_H)))
        val netflix = topBlock("NETFLIX TÜRKİYE'DE EN ÇOK İZLENENLER")
        netflixShelf = netflix.first
        netflixRow = netflix.second
        root.addView(netflixShelf, ui.ll(m, ui.u(TOP_H)))
        val now = topBlock("ŞU AN SİNEMALARDA")
        cinemaShelf = now.first
        cinemaRow = now.second
        root.addView(cinemaShelf, ui.ll(m, ui.u(POSTER_H)))
        val next = topBlock("YAKINDA VİZYONDA")
        soonShelf = next.first
        soonRow = next.second
        root.addView(soonShelf, ui.ll(m, ui.u(POSTER_H)))
        val bday = topBlock("BUGÜN YAŞ GÜNÜ")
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
        val local = topBlock("YERLİ YAPIMLAR")
        localShelf = local.first
        localRow = local.second
        root.addView(localShelf, ui.ll(m, ui.u(POSTER_H)))
        val forYou = topBlock("SENİN İÇİN")
        forYouShelf = forYou.first
        forYouRow = forYou.second
        root.addView(forYouShelf, ui.ll(m, ui.u(POSTER_H)))
        for ((title, set) in listOf<Pair<String, (Pair<LinearLayout, LinearLayout>) -> Unit>>(
            "YENİ SEZONLAR" to { b -> seasonShelf = b.first; seasonRow = b.second },
            "PLATFORMLARA YENİ GELENLER" to { b -> platNewShelf = b.first; platNewRow = b.second },
            "TAKİP ETTİKLERİN" to { b -> followShelf = b.first; followRow = b.second },
            "KENDİ LİSTELERİN" to { b -> mineShelf = b.first; mineRow = b.second }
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
        val like = topBlock("BEĞENDİKLERİNE BENZER")
        likeShelf = like.first
        likeRow = like.second
        root.addView(likeShelf, ui.ll(m, ui.u(POSTER_H)))
        val cont = topBlock("YARIM KALANLAR")
        contShelf = cont.first
        contRow = cont.second
        root.addView(contShelf, ui.ll(m, ui.u(POSTER_H)))
        val plat = topBlock("PLATFORMLAR")
        platShelf = plat.first
        platRow = plat.second
        root.addView(platShelf, ui.ll(m, ui.u(PLAT_H)))
        val seen = topBlock("SON BAKTIKLARIN")
        recentShelf = seen.first
        recentRow = seen.second
        root.addView(recentShelf, ui.ll(m, ui.u(POSTER_H)))
        root.addView(shelfBlock(), ui.ll(m, ui.u(SHELF_H)))

        peek = HomePeek(this, ui, stage, ambience, content)

        edgeTab = edgeHandle()
        content.addView(edgeTab, ui.fl(ui.u(44), ui.u(150), Gravity.START or Gravity.CENTER_VERTICAL))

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
        openStartApp()

        content.alpha = 0f
        // Quick: the home screen is there at once (it took 0,9 s to show in full).
        content.animate().alpha(1f).setDuration(300)
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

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

    /** First start after the TV boots: open the chosen app, if any. */
    private fun openStartApp() {
        val boot = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
        val fresh = Math.abs(boot - prefs.lastBoot) > 60000L
        prefs.lastBoot = boot
        val key = prefs.startApp
        if (!fresh || key.isEmpty()) return
        val app = Apps.all(this).firstOrNull { it.key == key } ?: return
        HomeButtonService.opened(app.pkg)
        handler.postDelayed({ open(Apps.launchIntent(app)) }, 800)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Nothing waiting on the main thread keeps this closed screen (and its pictures) in memory.
        handler.removeCallbacksAndMessages(null)
        resumeReader.shutdownNow()
        saverKeys.unwatch(this)
        if (::heroTrailer.isInitialized) heroTrailer.release()
        if (::peek.isInitialized) peek.release()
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
        val c = RollingClock(this, ui, size, weight, C.TEXT, light = true)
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

    private fun rowScroller(r: LinearLayout): HorizontalScrollView {
        r.clipChildren = false
        r.clipToPadding = false
        val s = HorizontalScrollView(this)
        s.isHorizontalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        s.clipChildren = false
        s.clipToPadding = false
        s.setPadding(ui.u(30), ui.u(44), ui.u(30), ui.u(4))
        Fx.softEdges(s, ui)
        s.addView(r)
        return s
    }

    private fun topBar(): View {
        val bar = ui.hbox()
        val col = ui.vbox()
        greetingBox = col
        greeting = ui.text("", 34, C.TEXT, 600)
        greeting.letterSpacing = -0.01f
        greeting.maxLines = 1
        greeting.ellipsize = TextUtils.TruncateAt.END
        dateText = ui.text("", 17, C.TEXT3, 600)
        dateText.letterSpacing = 0.18f
        dateText.maxLines = 1
        dateText.ellipsize = TextUtils.TruncateAt.END
        col.addView(greeting, ui.ll(ui.match, ui.wrap))
        col.addView(dateText, ui.ll(ui.wrap, ui.wrap, top = 6))
        // The greeting takes all the free space on the left, so it is never cut short.
        bar.addView(col, ui.ll(0, ui.wrap, weight = 1f))
        // Apple TV's top bar: at rest only the weather and the clock (and what needs a look: an
        // update, no internet, a new notice); the buttons open beside the clock when the remote
        // comes up to the bar, one after another, and close again when it leaves.
        val cluster = ui.hbox()
        cluster.gravity = Gravity.CENTER_VERTICAL
        barCluster = cluster
        val tools = ui.hbox()
        tools.gravity = Gravity.CENTER_VERTICAL
        barTools = tools

        // The bar's notes as dark glass capsules with a coloured dot (pink: a plan or a new episode,
        // blue: the Home button); chosen, white with dark words.
        remindPill = barCapsule("", Color.parseColor("#FF4D8D"))
        remindPill.visibility = View.GONE
        cluster.addView(remindPill)

        // Until the Home button opens LeXia: a quiet reminder for the first five days.
        homePill = barCapsule("Ana Sayfa tuşunu ayarla", Color.parseColor("#4FA0FF"))
        homePill.visibility = View.GONE
        homePill.isLongClickable = true
        homePill.setOnClickListener { HomeGuide.open(this) }
        homePill.setOnLongClickListener {
            Dialogs.confirm(this, "Hatırlatma kapansın mı?", "İstediğin zaman Ayarlar › Ana Sayfa tuşunu yönlendir'den kurabilirsin.") {
                prefs.homeNudgeOff = true
                refreshHomeNudge()
            }
            true
        }
        cluster.addView(homePill)

        // An update waiting: in sight even at rest.
        updateCapsule = UpdateCapsule(ui)
        updateCapsule.view.setOnClickListener { startUpdate() }
        cluster.addView(updateCapsule.view)

        // No internet: the network button shows (it opens the TV's network settings); online it is not needed.
        val net = ui.iconButton(R.drawable.ic_wifi, 60)
        (net.layoutParams as LinearLayout.LayoutParams).rightMargin = ui.u(24)
        netImg = net.getChildAt(0) as ImageView
        net.setOnClickListener { SystemSettings.open(this, SystemSettings.Screen.NETWORK) }
        net.visibility = View.GONE
        netButton = net
        cluster.addView(net)

        weatherBox = ui.hbox()
        weatherBox.visibility = View.GONE
        weatherIcon = ImageView(this)
        weatherIcon.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        weatherBox.addView(weatherIcon, ui.ll(ui.u(34), ui.u(34)))
        tempView = ui.text("", 30, C.TEXT, 500)
        weatherBox.addView(tempView, ui.ll(ui.wrap, ui.wrap, left = 10))
        // "1 saat içinde yağmur": only when the weather is about to change.
        weatherNote = ui.text("", 18, C.TEXT2, 600)
        weatherNote.visibility = View.GONE
        weatherBox.addView(weatherNote, ui.ll(ui.wrap, ui.wrap, left = 14))
        val sep = View(this)
        sep.setBackgroundColor(C.STROKE)
        weatherBox.addView(sep, ui.ll(maxOf(1, ui.u(2)), ui.u(30), left = 26, right = 26))
        cluster.addView(weatherBox)

        barClock = rollingClock(38, 400)
        cluster.addView(barClock)
        // A new notice: a small pink dot beside the clock; the bell itself opens with the buttons.
        newDot = View(this)
        newDot.background = ui.round(Color.parseColor("#FF4D8D"), 6)
        newDot.visibility = View.GONE
        cluster.addView(newDot, ui.ll(ui.u(12), ui.u(12), left = 14))
        bar.addView(cluster)

        // "Ne izlesem?": a spark among the buttons (a die read as a game; TV, 29 Kasım).
        val ask = ui.iconButton(R.drawable.ic_sparkle, 60)
        (ask.layoutParams as LinearLayout.LayoutParams).leftMargin = 0
        ask.setOnClickListener { askWhatToWatch() }
        ask.contentDescription = "Ne izlesem?"
        tools.addView(ask)
        askPill = ask

        bell = ui.iconButton(R.drawable.ic_bell, 60)
        (bell.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.u(14)
        bell.setOnClickListener { openNotices() }
        // How many new notices: a small pink count on the bell.
        bellDot = ui.text("", 13, Color.WHITE, 800)
        bellDot.gravity = Gravity.CENTER
        bellDot.includeFontPadding = false
        bellDot.minWidth = ui.u(24)
        bellDot.setPadding(ui.u(6), 0, ui.u(6), 0)
        bellDot.background = ui.round(Color.parseColor("#FF4D8D"), 12, 2, Color.argb(220, 12, 12, 16))
        bellDot.visibility = View.GONE
        val dlp = ui.fl(ui.wrap, ui.u(24), Gravity.TOP or Gravity.END)
        dlp.setMargins(0, ui.u(4), ui.u(4), 0)
        bell.addView(bellDot, dlp)
        tools.addView(bell)

        // Search lives in Keşfet (its search button opens the search page); the bar keeps fewer buttons.

        // Keşfet: every film of the day, with filters.
        val explore = ui.iconButton(R.drawable.ic_compass, 60)
        (explore.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.u(14)
        explore.setOnClickListener { openExplore() }
        tools.addView(explore)

        // İzlediklerim: what was left half way, the series and where they are, what was finished.
        val watched = ui.iconButton(R.drawable.ic_library, 60)
        watched.contentDescription = "Kütüphanem"
        (watched.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.u(14)
        watched.setOnClickListener { openHistory() }
        tools.addView(watched)

        val g = ui.iconButton(R.drawable.ic_gear, 60)
        (g.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.u(14)
        g.setOnClickListener { openPanel() }
        tools.addView(g)
        gear = g
        // Chosen, a top-bar button takes the film's colour as a thin ring and glow (as the film's buttons),
        // and its name shows under it (a mark alone did not say what it does; TV, 1 Aralık).
        val names = mapOf<View, String>(ask to "Ne izlesem?", bell to "Bildirimler", explore to "Keşfet", watched to "Kütüphanem", g to "Ayarlar")
        bar.clipChildren = false
        bar.clipToPadding = false
        for (i in 0 until tools.childCount) {
            val b = tools.getChildAt(i)
            val label = names[b]?.let { n ->
                (b as? FrameLayout)?.let { box ->
                    box.clipChildren = false
                    box.clipToPadding = false
                    if (b.contentDescription.isNullOrEmpty()) b.contentDescription = n
                    val t = ui.text(n, 16, C.TEXT, 600)
                    t.gravity = Gravity.CENTER
                    t.alpha = 0f
                    t.setShadowLayer(ui.uf(8), 0f, ui.uf(1), Color.argb(170, 0, 0, 0))
                    box.addView(t, ui.fl(ui.u(170), ui.wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.u(74) })
                    t
                }
            }
            val own = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                own?.onFocusChange(v, f)
                HomeLook.ring(ui, v, filmColor(), f)
                label?.animate()?.alpha(if (f) 1f else 0f)?.setDuration(if (f) 180 else 120)?.start()
            }
        }
        // The buttons sit in a capsule of Liquid Glass that appears with them (tvOS 26's top bar);
        // its rim light glides as the remote moves along.
        val capsule = ui.glass(Color.argb(46, 255, 255, 255), 44, 2)
        capsule.alpha = 0
        barGlass = capsule
        tools.background = capsule
        tools.setPadding(ui.u(12), ui.u(8), ui.u(12), ui.u(8))
        tools.clipChildren = false
        tools.clipToPadding = false
        bar.addView(tools, ui.ll(ui.wrap, ui.wrap, left = 26))
        // At rest the buttons are closed: once measured, the clock moves over to the right edge.
        tools.post { setBarOpen(false, animate = false) }
        bar.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            val inBar = now != null && isInBar(now)
            if (inBar && barOpen) barGlass?.sweep(Fx.lastDir)
            setBarOpen(inBar)
            // The trailer behind the film plays only while the film's buttons are chosen: moving to the
            // top bar, a panel or a menu brings the picture back (TV, 25 Kasım: it kept playing).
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
        handler.postDelayed(greetingAway, GREETING_MS)
    }

    private fun hideGreeting() {
        if (!::greetingBox.isInitialized) return
        greetingBox.animate().cancel()
        greetingBox.animate().alpha(0f).translationY(-ui.uf(18)).setDuration(700)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
            .withEndAction { greetingBox.visibility = View.INVISIBLE }.start()
    }

    private lateinit var barCluster: LinearLayout
    private lateinit var barTools: LinearLayout
    private lateinit var netButton: View
    private lateinit var newDot: View
    private var barOpen = true

    /** Opens the top bar's buttons beside the clock (one after another), or closes them. */
    private fun setBarOpen(open: Boolean, animate: Boolean = true) {
        if (!::barTools.isInitialized || (open == barOpen && animate)) return
        barOpen = open
        barGlass?.let { glass ->
            barGlassAnim?.cancel()
            if (!animate || Fx.lite) glass.alpha = if (open) 255 else 0
            else barGlassAnim = ValueAnimator.ofInt(glass.alpha, if (open) 255 else 0).apply {
                duration = if (open) 320L else 260L
                addUpdateListener { glass.alpha = it.animatedValue as Int }
                start()
            }
        }
        val w = barTools.width.toFloat()
        val ease = DecelerateInterpolator(2f)
        barCluster.animate().cancel()
        if (!animate || Fx.lite) barCluster.translationX = if (open) 0f else w
        else barCluster.animate().translationX(if (open) 0f else w).setDuration(if (open) 380L else 450L).setInterpolator(ease).start()
        // The buttons fade with their own animators: the focus "lift" (scale) cancels a view's
        // animate(), which used to leave a button half shown or invisible (TV, 29 Kasım: the die
        // was missing from the capsule).
        barFades.forEach { it.cancel() }
        barFades.clear()
        for (i in 0 until barTools.childCount) {
            val c = barTools.getChildAt(i)
            if (!animate || Fx.lite) {
                c.alpha = if (open) 1f else 0f
                c.translationX = 0f
                continue
            }
            val from = if (open) 0f else c.alpha
            val shift = if (open) -ui.uf(18) else 0f
            if (open) {
                c.alpha = 0f
                c.translationX = shift
            }
            barFades += ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = if (open) 60L + i * 45L else 0L
                duration = if (open) 300L else 220L
                interpolator = ease
                addUpdateListener {
                    val t = it.animatedValue as Float
                    c.alpha = if (open) t else from * (1f - t)
                    if (open) c.translationX = shift * (1f - t)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationCancel(a: android.animation.Animator) {
                        c.alpha = if (barOpen) 1f else 0f
                        c.translationX = 0f
                    }
                })
                start()
            }
        }
    }

    private val barFades = ArrayList<ValueAnimator>()

    private fun heroBlock(): View {
        hero = ui.vbox()
        hero.clipChildren = false
        hero.gravity = Gravity.CENTER_HORIZONTAL
        heroText = ui.vbox()
        heroText.gravity = Gravity.CENTER_HORIZONTAL
        heroText.clipChildren = false
        heroText.alpha = 0f

        tagView = ui.label("")
        logoView = ImageView(this)
        logoView.adjustViewBounds = true
        logoView.maxHeight = ui.u(190)
        logoView.maxWidth = ui.u(700)
        logoView.scaleType = ImageView.ScaleType.FIT_CENTER
        logoView.visibility = View.GONE
        titleView = ui.text("", 84, C.TEXT, 800)
        titleView.gravity = Gravity.CENTER
        titleView.letterSpacing = -0.025f
        titleView.maxLines = 2
        titleView.ellipsize = TextUtils.TruncateAt.END
        titleView.maxWidth = ui.u(940)
        titleView.setLineSpacing(0f, 0.95f)
        titleView.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))

        val metaRow = ui.hbox()
        metaRow.gravity = Gravity.CENTER_VERTICAL
        badge = ui.hbox()
        badge.gravity = Gravity.CENTER_VERTICAL
        val imdb = ui.text("IMDb", 15, Color.BLACK, 800)
        imdb.setPadding(ui.u(9), ui.u(3), ui.u(9), ui.u(3))
        imdb.background = ui.round(Color.parseColor("#F5C518"), D.BADGE)
        badge.addView(imdb)
        imdbScore = ui.text("", 22, C.TEXT, 600)
        badge.addView(imdbScore, ui.ll(ui.wrap, ui.wrap, left = 12, right = 24))
        // Kept up to date, no longer shown: the line is IMDb and the facts only (simpler).
        whereView = ui.whereBadge()
        whereView.visibility = View.GONE
        metaRow.addView(badge)
        certView = ui.certBadge()
        metaView = ui.text("", 23, C.TEXT2, 500)
        metaRow.addView(metaView)
        // The film's slogan under its name (no story on the home screen).
        taglineView = ui.text("", 30, C.TEXT, 400)
        taglineView.gravity = Gravity.CENTER
        taglineView.maxWidth = ui.u(900)
        taglineView.maxLines = 2
        taglineView.ellipsize = TextUtils.TruncateAt.END
        taglineView.alpha = 0.92f
        taglineView.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))

        whyView = ui.text("", 25, C.TEXT, 500)
        whyView.maxWidth = ui.u(900)
        descView = ui.text("", 20, C.TEXT3, 400)
        descView.maxWidth = ui.u(860)
        descView.maxLines = 2
        descView.ellipsize = TextUtils.TruncateAt.END
        descView.setLineSpacing(0f, 1.25f)

        tagView.gravity = Gravity.CENTER
        heroText.addView(tagView)
        heroText.addView(logoView, ui.ll(ui.wrap, ui.wrap, top = 20))
        heroText.addView(titleView, ui.ll(ui.wrap, ui.wrap, top = 12))
        heroText.addView(taglineView, ui.ll(ui.wrap, ui.wrap, top = 22))
        heroText.addView(metaRow, ui.ll(ui.wrap, ui.wrap, top = 18))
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
        infoBtn.setOnClickListener { picks.getOrNull(pickIndex)?.let { openDetail(it, null, null, full = true) } }
        val nextBtn = ui.pill("Sonraki", 64, 23)
        nextBtn.setOnClickListener { next() }
        // On screen: İzle in the film's colour, then Fragman and Detaylar as round glass (HomeLook).
        // The pills above stay made (their labels are still kept up to date), not shown.
        heroPlay = HomeLook.play(ui, this, "İzle") { filmColor() }
        heroPlay.setOnClickListener { picks.getOrNull(pickIndex)?.let { playHero(it) } }
        heroTrailerRound = HomeLook.round(ui, this, "Fragman", R.drawable.ic_film) { filmColor() }
        heroTrailerRound.setOnClickListener { picks.getOrNull(pickIndex)?.let { trailer(it) } }
        val infoRound = HomeLook.round(ui, this, "Detaylar", R.drawable.ic_info) { filmColor() }
        infoRound.setOnClickListener { picks.getOrNull(pickIndex)?.let { openDetail(it, null, null, full = true) } }
        for (b in listOf<View>(heroPlay, heroTrailerRound, infoRound)) {
            val old = b.onFocusChangeListener
            b.setOnFocusChangeListener { v, f ->
                old?.onFocusChange(v, f)
                if (f) {
                    shiftTo(0)
                    tintTo(filmTint)
                }
            }
        }
        progress = ui.hbox()
        buttons.gravity = Gravity.TOP
        buttons.clipToPadding = false
        buttons.setPadding(ui.u(20), ui.u(16), ui.u(20), ui.u(4))
        buttons.addView(heroPlay, ui.ll(ui.wrap, ui.u(76), right = 30))
        buttons.addView(heroTrailerRound, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
        buttons.addView(infoRound, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
        hero.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 30))
        return hero
    }

    /** A Top 10 row: its title and a scrolling row of ranked posters. */
    private fun topBlock(title: String): Pair<LinearLayout, LinearLayout> {
        val shelf = ui.vbox()
        shelf.clipChildren = false
        shelf.visibility = View.GONE
        val label = ui.label(title)
        shelf.addView(label, ui.ll(ui.wrap, ui.wrap, top = 40))
        // All pictures start at the same height: centred, one with no line under it stood 13 px lower.
        val row = ui.posterRow()
        val sc = rowScroller(row)
        sc.setPadding(ui.u(30), ui.u(24), ui.u(30), ui.u(4))
        val lp = ui.ll(ui.match, ui.wrap)
        lp.leftMargin = -ui.u(30)
        lp.rightMargin = -ui.u(30)
        shelf.addView(sc, lp)
        return shelf to row
    }

    /** Big outlined rank number with the poster leaning on it, as on streaming apps. */
    private fun topCard(rank: Int, p: Pick, rowId: String): View {
        val box = FrameLayout(this)
        box.clipChildren = false
        val num = ui.text("$rank", 210, Color.argb(200, 255, 255, 255), 800)
        num.paint.style = android.graphics.Paint.Style.STROKE
        num.paint.strokeWidth = ui.uf(4)
        num.letterSpacing = -0.06f
        num.includeFontPadding = false
        val nlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
        nlp.bottomMargin = -ui.u(18)
        box.addView(num, nlp)
        val poster = FrameLayout(this)
        poster.isFocusable = true
        poster.isClickable = true
        poster.background = ui.round(C.CARD, D.CARD)
        poster.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.addView(img, ui.fl(ui.match, ui.match))
        val strip = episodeBadge(p)
        strip?.let { addBadge(poster, it, episode = true) }
        val marks = WatchMarks.of(playback, p)
        WatchMarks.add(ui, poster, marks, aboveStrip = strip != null)
        // "TR Dublaj" / "TR Altyazı" when this TV has seen such a source for it (TrMarks); not over a "Sırada" label.
        if (marks?.episode == null) TrMarks.addBadge(ui, poster, p, aboveStrip = strip != null, aboveLine = marks?.fraction != null, topFree = false)
        if (p.key in watchedNow) addWatchedMark(poster)
        val fx = Fx.decorate(ui, poster, D.CARD)
        Img.load(this, "w500", p.poster, ui.u(180), img)
        poster.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            fx(f)
            if (f) {
                shiftTo(levelOf(rowId))
                tintTo(0)
                peek.film(p, rowTitle(rowId).orEmpty(), if (rowId == "netflix") netflixLine(p) else rowWhy[rowId]?.get(p.key).orEmpty())
            }
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { openDetail(p, poster, img) }
        poster.isLongClickable = true
        poster.setOnLongClickListener {
            rowMenu(rowId, poster)
            true
        }
        val plp = ui.fl(ui.u(180), ui.u(270), Gravity.END or Gravity.BOTTOM)
        box.addView(poster, plp)
        box.layoutParams = ui.ll(ui.u(if (rank == 10) 330 else 290), ui.u(270), right = 18)
        return box
    }

    /** "Geçen hafta Türkiye'de Netflix'in 1. filmi · 3 haftadır listede" */
    private fun netflixLine(p: Pick): String =
        "Geçen hafta Netflix Türkiye'de ${if (p.isSeries) "diziler" else "filmler"} arasında ${p.place}. sırada" +
            (if (p.placeWeeks > 1) "  ·  ${p.placeWeeks} haftadır listede" else "")

    private fun refreshTop() {
        topRow.removeAllViews()
        top10.forEachIndexed { i, p -> topRow.addView(topCard(i + 1, p, "top")) }
        tvRow.removeAllViews()
        top10tv.forEachIndexed { i, p -> tvRow.addView(topCard(i + 1, p, "tv")) }
        netflixRow.removeAllViews()
        for (p in netflixList) netflixRow.addView(topCard(p.place, p, "netflix"))
        cinemaRow.removeAllViews()
        for (p in cinema) cinemaRow.addView(posterCard(p, "cinema", "", p.genres.take(2).joinToString(", ")))
        soonRow.removeAllViews()
        for (p in soon) soonRow.addView(posterCard(p, "soon", releaseLabel(p.release), countdown(p.release)))
        bdayRow.removeAllViews()
        for (p in bdayList) bdayRow.addView(posterCard(p, "bday", "", "${p.years} yaşında"))
        localRow.removeAllViews()
        for (p in localList.filter { it.key !in skipNow }) localRow.addView(posterCard(p, "local", "", scoreLine(p)))
        refreshLike()
        refreshForYou()
        refreshOwnRows()
        refreshNewRows()
        refreshSpecial()
        showTopRows()
    }

    private fun showTopRows() {
        val on = prefs.showPicks
        val hidden = prefs.hiddenRows
        // Rows the owner switched off for everyone (admin page) stay hidden too.
        fun vis(id: String, has: Boolean) = if (has && id !in hidden && !Remote.rowOff(id)) View.VISIBLE else View.GONE
        topShelf.visibility = vis("top", top10.isNotEmpty() && on)
        tvShelf.visibility = vis("tv", top10tv.isNotEmpty() && on)
        netflixShelf.visibility = vis("netflix", netflixList.isNotEmpty() && on)
        cinemaShelf.visibility = vis("cinema", cinema.isNotEmpty() && on && prefs.cinema)
        soonShelf.visibility = vis("soon", soon.isNotEmpty() && on && prefs.cinema)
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
        for ((slot, b) in ownBlocks) b.first.visibility = vis(slot, b.second.childCount > 0 && slot in prefs.ownRows)
        contShelf.visibility = vis("cont", contRow.childCount > 0)
        platShelf.visibility = vis("plat", platRow.childCount > 0 && on)
        platNewShelf.visibility = vis("platnew", platNewRow.childCount > 0)
        recentShelf.visibility = vis("recent", recentRow.childCount > 0)
        updateRootHeight()
        fadeRows()
    }

    private var barQuiet = false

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

    /** Apple TV's quiet top bar: dimmed while the remote is on the films, full on it. */
    private fun quietBar(quiet: Boolean) {
        if (quiet == barQuiet) return
        barQuiet = quiet
        topBarView.animate().alpha(if (quiet) 0.32f else 1f).setDuration(if (quiet) 500L else 350L).start()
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
        platNewRow.removeAllViews()
        for (p in list) platNewRow.addView(posterCard(p, "platnew", "", arrivedLine(p)))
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

    /** A platform's tile: its colours over its newest film's picture, its name large. */
    private fun platformTile(name: String, films: List<Pick>): View {
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        val (deep, light) = HomePeek.colors(name)
        box.background = ui.round(deep, D.CARD)
        box.clipToOutline = true
        films.firstOrNull { it.backdrop.isNotEmpty() }?.let { f ->
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            box.addView(img, ui.fl(ui.match, ui.match))
            Img.load(this, "w500", f.backdrop, ui.u(330), img)
        }
        val wash = View(this)
        wash.background = ui.gradient(GradientDrawable.Orientation.BL_TR,
            Color.argb(245, Color.red(deep), Color.green(deep), Color.blue(deep)),
            Color.argb(175, Color.red(light), Color.green(light), Color.blue(light)))
        box.addView(wash, ui.fl(ui.match, ui.match))
        val label = ui.vbox()
        val nameView = ui.text(name, 32, Color.WHITE, 800)
        nameView.maxLines = 1
        nameView.ellipsize = TextUtils.TruncateAt.END
        label.addView(nameView)
        label.addView(ui.text("${films.size} yapım", 17, Color.argb(210, 255, 255, 255), 600), ui.ll(ui.wrap, ui.wrap, top = 2))
        val lp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM or Gravity.START)
        lp.setMargins(ui.u(22), 0, ui.u(16), ui.u(18))
        box.addView(label, lp)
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
                peek.platform(name, films)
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
                val full = try { TmdbDiscover.complete(p) } catch (_: Exception) { null }
                val path = full?.backdrop.orEmpty()
                if (path.isNotEmpty()) runOnUiThread { if (!isFinishing) Img.load(this, "w780", path, ui.u(WIDE_W), img) }
            }.start()
        }
        val shade = View(this)
        shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP, Color.argb(170, 0, 0, 0), Color.TRANSPARENT)
        box.addView(shade, ui.fl(ui.match, ui.u(110), Gravity.BOTTOM))
        val state = WatchMarks.of(playback, p)
        // Where it was left: a thin white bar along the picture's foot.
        state?.fraction?.let { fraction ->
            val track = FrameLayout(this)
            track.background = ui.round(Color.argb(90, 255, 255, 255), 3)
            val fill = View(this)
            fill.background = ui.round(Color.WHITE, 3)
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
            setSpan(ForegroundColorSpan(Color.parseColor("#FF7AA8")), 0, fresh.label.length, 0)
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
            val badges = resumeWith(last)
            resumeBadges[seen] = badges
            if (badges.isNotEmpty()) runOnUiThread { if (!isFinishing && !isDestroyed) showBadges(badges) }
        }
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.06f, 30)
            fx(f)
            name.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) {
                shiftTo(levelOf(rowId))
                tintTo(0)
                peek.film(p, rowTitle(rowId).orEmpty(), if (rowId == "foryou") forYouWhy[p.key].orEmpty() else rowWhy[rowId]?.get(p.key).orEmpty())
            }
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
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 28)
        return col
    }

    private val sourceMemory by lazy { SourceMemory(this) }

    /** Reads the Devam et cards' last sources (one at a time, off the main thread). */
    private val resumeReader = Workers.single()
    /** What [resumeWith] found, by the played key and [SourceMemory.playedChanges] (a new source played is read again). */
    private val resumeBadges = java.util.concurrent.ConcurrentHashMap<String, List<QualityBadges.Badge>>()

    /** "TR DUBLAJ" / "TR ALTYAZI": how the source [last] was played from sounds; empty when none is known. */
    private fun resumeWith(last: String): List<QualityBadges.Badge> {
        val s = try { sourceMemory.lastPlayed(last) } catch (e: Exception) { null } ?: return emptyList()
        // No picture quality on the home screen (TV, 17 Aralık): only the Turkish sound or subtitles.
        return listOfNotNull(QualityBadges.turkish(s.tags.turkish == "Dublaj", s.tags.turkish == "Altyazılı"))
    }

    /** "2. Sezon 5. Bölüm · 23 dk kaldı", "1 sa 12 dk kaldı", "Sıradaki · 2. Sezon 6. Bölüm". */
    private fun continueLine(p: Pick, state: WatchMarks.State?): String {
        val last = playback.last(p.key)
        val m = Regex(":(\\d+):(\\d+)$").find(last)
        val left = (playback.durationMs(last) - playback.resumePositionMs(last)).takeIf { state?.fraction != null && it > 0 }
        val leftText = left?.let {
            val min = ((it + 59_999) / 60_000).toInt()
            if (min >= 60) "${min / 60} sa ${min % 60} dk kaldı" else "$min dk kaldı"
        }
        if (p.isSeries && m != null) {
            val again = SeriesMemory(playback).again(p)
            if (state?.fraction == null) {
                val next = (if (playback.isFinished(last)) WatchMarks.next(playback, p, last) else last)?.let { Regex(":(\\d+):(\\d+)$").find(it) }
                if (next != null) return "${if (again) "Yeniden izliyorsun" else "Sıradaki"}  ·  ${next.groupValues[1]}. Sezon ${next.groupValues[2]}. Bölüm"
            }
            // A second round: said in place of the minutes, which the bar shows.
            return listOfNotNull("Yeniden izliyorsun".takeIf { again }, "${m.groupValues[1]}. Sezon ${m.groupValues[2]}. Bölüm", leftText.takeIf { !again })
                .joinToString("  ·  ")
        }
        return leftText ?: (listOf(p.year) + p.genres.take(1)).filter { it.isNotBlank() }.joinToString("  ·  ")
    }

    private fun shelfOf(id: String): Pair<View, Int> = when (id) {
        "top" -> topShelf to ui.u(TOP_H)
        "tv" -> tvShelf to ui.u(TOP_H)
        "netflix" -> netflixShelf to ui.u(TOP_H)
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
        "cont" -> contShelf to ui.u(POSTER_H)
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
        lp.height = screenH + extraBelow(Prefs.ROWS.size)
        root.layoutParams = lp
        val r = rows()
        if (level > 0 && r[level - 1].first.visibility != View.VISIBLE) shiftTo(0)
    }

    /** Height of the visible rows below the apps, down to and including row [upTo]. */
    private fun extraBelow(upTo: Int): Int {
        var h = 0
        rows().forEachIndexed { i, (v, height) -> if (i < upTo && v.visibility == View.VISIBLE) h += height }
        return h
    }

    /**
     * Raf yansıması (sinematik evren): the focused poster's own colour lies on the shelf under it, as
     * on a polished stage. A still drawing that only fades when the remote moves; none in light mode.
     */
    private fun shelfLight(): View = View(this).apply {
        alpha = 0f
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun shelfLight(floor: View, img: ImageView, on: Boolean) {
        floor.animate().cancel()
        if (!on || !Fx.rich || Fx.held) {
            floor.alpha = 0f
            return
        }
        val c = Img.bitmapOf(img)?.let { Fx.accent(it) }?.takeIf { it != 0 } ?: Color.rgb(232, 220, 200)
        floor.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = ui.uf(130)
            setGradientCenter(0.5f, 0.12f)
            colors = intArrayOf(Color.argb(120, Color.red(c), Color.green(c), Color.blue(c)), Color.argb(0, Color.red(c), Color.green(c), Color.blue(c)))
        }
        floor.animate().alpha(1f).setStartDelay(60).setDuration(D.SLOW).start()
    }

    /** Poster with an optional date badge and a line under it, for the cinema rows. */
    private fun posterCard(p: Pick, rowId: String, badge: String, line: String): View {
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
        Img.load(this, "w500", p.poster, ui.u(180), img)
        if (badge.isNotEmpty()) addBadge(poster, badge)
        else addMoneyTag(poster, p)
        val strip = if (badge.isEmpty()) episodeBadge(p) else null
        strip?.let { addBadge(poster, it, episode = true) }
        WatchMarks.add(ui, poster, WatchMarks.of(playback, p), aboveStrip = strip != null)
        if (p.key in watchedNow) addWatchedMark(poster)
        else if (playback.isAvailable(p.key)) addPlayableMark(poster)
        val fx = Fx.decorate(ui, poster, D.CARD)
        val title = ui.text(p.title, 18, C.TEXT, 600)
        // The row's height is fixed: a long name gets a little smaller instead of sliding (TV, 16 Aralık).
        Fx.fitName(title, ui.u(180))
        // Apple TV's quiet rows: the name and the line under a poster show only while it has the remote.
        title.alpha = 0f
        val sub = ui.text(line, 15, C.TEXT3, 500)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.alpha = 0f
        val floor = shelfLight()
        poster.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            fx(f)
            shelfLight(floor, img, f)
            title.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            sub.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            if (f) {
                shiftTo(levelOf(rowId))
                tintTo(0)
                peek.film(p, rowTitle(rowId).orEmpty(), if (rowId == "foryou") forYouWhy[p.key].orEmpty() else rowWhy[rowId]?.get(p.key).orEmpty())
            }
        }
        poster.setTag(R.id.lexia_pick, p)
        poster.setOnClickListener { openDetail(p, poster, img) }
        poster.isLongClickable = true
        poster.setOnLongClickListener {
            rowMenu(rowId, poster)
            true
        }
        col.addView(poster, ui.ll(ui.u(180), ui.u(270)))
        // The light on the shelf under the poster (drawn under it: the focused poster stands higher).
        col.addView(floor, ui.ll(ui.u(260), ui.u(FLOOR_H), left = -40, right = -40, top = -FLOOR_UNDER))
        col.addView(title, ui.ll(ui.u(180), ui.wrap, top = 14 - (FLOOR_H - FLOOR_UNDER)))
        if (line.isNotEmpty()) col.addView(sub, ui.ll(ui.u(180), ui.wrap, top = 3))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 26)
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
        val b = ui.text(text, if (episode) 14 else 15, if (episode) C.INK else C.TEXT, 700)
        b.maxLines = 1
        b.ellipsize = TextUtils.TruncateAt.END
        if (episode) {
            b.gravity = Gravity.CENTER
            b.setBackgroundColor(Color.argb(238, 255, 255, 255))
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

    /**
     * "SENDE VAR" on films on a platform whose app is on this TV: what can be watched without a new
     * subscription, at a glance.
     */
    private fun addMoneyTag(card: FrameLayout, p: Pick) {
        val have = (p.where + listOfNotNull(p.provider.takeIf { it.isNotEmpty() })).any { it in mine }
        if (!have) return
        val b = ui.text("SENDE VAR", 13, C.INK, 800)
        b.letterSpacing = 0.04f
        b.background = ui.round(Color.argb(240, 255, 255, 255), D.BADGE)
        b.setPadding(ui.u(9), ui.u(4), ui.u(9), ui.u(4))
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        lp.setMargins(ui.u(10), ui.u(10), 0, 0)
        card.addView(b, lp)
    }

    /** A small play mark in a poster's top-right corner: sources were found for it this week. */
    private fun addPlayableMark(card: FrameLayout) {
        val box = FrameLayout(this)
        box.background = ui.round(Color.argb(225, 92, 104, 246), 16)
        val i = ImageView(this)
        i.setImageResource(R.drawable.ic_play)
        i.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        val pad = ui.u(6)
        i.setPadding(pad, pad, pad, pad)
        box.addView(i, ui.fl(ui.match, ui.match))
        val lp = ui.fl(ui.u(32), ui.u(32), Gravity.TOP or Gravity.END)
        lp.setMargins(0, ui.u(10), ui.u(10), 0)
        card.addView(box, lp)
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

    /** Opens a film page, growing the card's picture into it. */
    private fun openDetail(p: Pick, from: View?, img: ImageView?, full: Boolean = false) {
        idleOff()
        // Which row it came from, for Ayarlar › Satırlar ("30 günde 5 kez"); the home never reorders itself.
        if (level > 0) prefs.rowOrder.getOrNull(level - 1)?.let { Taste.rowUsed(this, it) }
        // The row it was opened from: ◀ ▶ on the film page go along it.
        val row = DetailActivity.rowAround(from)
        Fx.zoomOpen(frame, from, img?.drawable) {
            try {
                DetailActivity.open(this, p, row = row, full = full)
                overridePendingTransition(0, 0)
            } catch (e: Exception) {
                Fx.zoomReset(frame)
            }
        }
    }

    // ---------- Bell: notices ----------

    /** [days]: something you follow that is coming (a film's release, a series' episode), days left; it goes on top. */
    /**
     * [pick]: the film or series it is about (its poster in the row, its picture on a countdown card);
     * [films]: a platform's new titles, opened in place under the row; [tag]: a card's kicker.
     * [series]: a series' own card ([SeriesMemory]), [badge] and [unit] in its corner, pink when [hot];
     * [waiting]: the episodes it is about, which may have been watched somewhere else.
     */
    private class Notice(
        val id: String, val icon: Int, val title: String, val sub: String, val days: Int? = null,
        val pick: Pick? = null, val films: List<Pick> = emptyList(), val tag: String = "",
        val series: Boolean = false, val badge: String = "", val unit: String = "", val hot: Boolean = false,
        val waiting: List<Ep> = emptyList(), val open: () -> Unit
    )

    /** Kinds the bell can turn off from a notice's menu, with the names Ayarlar › Bildirimler uses. */
    private val noticeKinds = mapOf(
        "new" to "Yeni bölüm çıktı", "ep" to "Yaklaşan bölümler", "rel" to "Hatırlattığın filmler",
        "soon" to "Yakında vizyonda", "plat" to "Platformlara yeni gelenler",
        "platsoon" to "Yarın platformda", "platrem" to "Hatırlattığın platform yapımları", "now" to "Listendeki yapım platforma geldi",
        "ready" to "Artık izlenebilir", "dub" to "Türkçe dublajı çıktı", "night" to "Akşam planı", "listold" to "Listende bekleyenler",
        "paused" to "Ara verdiğin diziler", "season" to "Yeni sezon geliyor", "trailer" to "Yeni fragman çıktı",
        "eptrailer" to "Yeni bölüm fragmanı"
    )

    private fun stage(d: Int) = SeriesMemory.stage(d)

    private fun daysAhead(d: Int, what: String) = SeriesMemory.ahead(d, what)

    /** {id: when} kept in settings; entries older than a month drop out. */
    private fun noticeTimes(json: String): MutableMap<String, Long> {
        val out = HashMap<String, Long>()
        val from = System.currentTimeMillis() - 30 * 86400_000L
        try {
            val o = org.json.JSONObject(json.ifBlank { "{}" })
            for (k in o.keys()) o.optLong(k).takeIf { it > from }?.let { out[k] = it }
        } catch (_: Exception) {
        }
        return out
    }

    private fun timesJson(m: Map<String, Long>) =
        org.json.JSONObject().apply { m.entries.sortedByDescending { it.value }.take(400).forEach { put(it.key, it.value) } }.toString()

    private fun hideNotices(ids: Collection<String>) {
        val m = noticeTimes(prefs.noticeHidden)
        val now = System.currentTimeMillis()
        for (id in ids) m[id] = now
        prefs.noticeHidden = timesJson(m)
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
                t.name.ifBlank { "Fragman" }, pick = p, tag = "YENİ FRAGMAN") { TrailerActivity.open(this, t.video, p.title) })
        }
        for (p in openReminders()) {
            val d = daysUntil(p.release) ?: continue
            if (d !in -3..7) continue
            val t = if (d < 0) "Vizyonda: " else daysAhead(d, "vizyonda")
            out.add(Notice("rel:${p.key}:${p.release}" + (if (d >= 0) ":${stage(d)}" else ""), R.drawable.ic_film, t + p.title,
                "Hatırlatmıştın.", days = d.takeIf { it >= 0 }, pick = p, tag = "SİNEMADA") { openDetail(p, null, null) })
        }
        // A Listem film not out yet: the week before, it comes to the top with its countdown.
        val remindedKeys = prefs.reminders.map { it.key }.toSet()
        val seenFilms = prefs.watched
        for (p in prefs.watchlist) {
            if (p.isSeries || p.key in remindedKeys || filmSeen(p)) continue
            val d = daysUntil(p.release) ?: continue
            if (d !in 0..7) continue
            out.add(Notice("rel:${p.key}:${p.release}:${stage(d)}", R.drawable.ic_film, daysAhead(d, "vizyonda") + p.title,
                "Listende bekliyordu.", days = d, pick = p, tag = "SİNEMADA") { openDetail(p, null, null) })
        }
        // New in a platform's catalog (pick.py reads every catalog daily; JustWatch is usually a day late).
        for ((name, films) in platformNews()) {
            out.add(Notice("plat:$name:" + films.map { it.key }.sorted().joinToString(",").hashCode(), R.drawable.ic_tv,
                "${TrailerActivity.locative(name)} ${films.size} yeni yapım", films.take(3).joinToString(", ") { it.title }, films = films) { showPlatformNews(name, films) })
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
                (if (p.newSeason) "Yeni sezon" else "Yeni") + "  ·  Hatırlatmıştın.", days = d.takeIf { it >= 0 }, pick = p,
                tag = p.provider.uppercase(tr)) { openDetail(p, null, null) })
        }
        val remindedPlat = platRemind.map { it.key }.toSet()
        for (p in PlatformMonthActivity.soon(this).filter { it.key !in remindedPlat }.take(40)) {
            if (Episodes.daysUntil(p.added) != 1 || !myPlatform(p.provider) || p.provider in prefs.noticePlatOff) continue
            out.add(Notice("platsoon:${p.key}:${p.added}", R.drawable.ic_tv, "Yarın ${TrailerActivity.locative(p.provider)}: ${p.title}",
                if (p.newSeason) "Yeni sezon başlıyor" else "Yeni dizi", pick = p, tag = p.provider.uppercase(tr)) { openDetail(p, null, null) })
        }
        // A saved title newly observed in a supported platform's current catalog.
        for ((p, name, day) in nowStreaming()) {
            if (!p.isSeries && (p.key in seenFilms || playback.isBegun(p.key))) continue
            out.add(Notice("now:${p.key}:$name", R.drawable.ic_tv, "Platforma geldi: ${p.title}",
                "${TrailerActivity.locative(name)} ${if (day == todayStr()) "bugün" else "bu hafta"} yayında. Listende bekliyordu.", pick = p) { openNowStreaming(p, name) })
        }
        val followed = (prefs.watchlist.filter { it.isSeries } + WatchHistory(this).entries().map { it.pick }.filter { it.isSeries })
            .distinctBy { it.key }
        // Biriktir: three or more episodes out and not watched: the marathon can start.
        for (series in followed.filter { it.key in batching && !playback.isLeft(it.key) }) {
            val p = today[series.key] ?: series
            val r = Episodes.recent(p, 120) ?: continue
            if (r.season <= 0 || r.episode <= 0) continue
            val last = Regex(":(\\d+):(\\d+)$").find(playback.last(p.key))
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
                "Kaynağı bulundu. Listende bekliyordu.", pick = p) { openDetail(p, null, null) })
        }
        // A Listem film whose sources had no Türkçe dublaj and now have one: three days.
        for (p in prefs.watchlist) {
            if (p.isSeries || p.key in seenFilms) continue
            val at = playback.dubAt(p.key)
            if (at <= 0L || System.currentTimeMillis() - at > 3 * 86400_000L || playback.isDone(p.key)) continue
            out.add(Notice("dub:${p.key}", R.drawable.ic_film, "Türkçe dublajı çıktı: ${p.title}",
                "Dublajlı kaynağı bulundu. Listende bekliyordu.", pick = p) { openDetail(p, null, null) })
        }
        listNudge()?.let { out.add(it) }
        pausedSeries()?.takeIf { n -> out.none { it.series && it.pick?.key == n.pick?.key } }?.let { out.add(it) }
        val reminded = prefs.reminders.map { it.key }.toSet()
        for (p in soon.filter { it.key !in reminded && !filmSeen(it) }.take(12)) {
            val d = daysUntil(p.release) ?: continue
            if (d !in 0..3) continue
            val t = when (d) { 0 -> "Bugün vizyonda: "; 1 -> "Yarın vizyonda: "; else -> "$d gün sonra vizyonda: " }
            out.add(Notice("soon:${p.key}:${p.release}", R.drawable.ic_film, t + p.title,
                p.genres.take(2).joinToString(", "), pick = p) { openDetail(p, null, null) })
        }
        // Kinds turned off in Ayarlar › Bildirimler; films you did not ask about when only yours are
        // wanted; what was put away in the bell; and what was read three days ago (a countdown, an
        // update or a plan stays while it is true).
        val off = prefs.noticeOff
        val onlyMine = prefs.noticeOnlyMine
        val hidden = noticeTimes(prefs.noticeHidden)
        val seen = noticeTimes(prefs.noticeSeenAt)
        val stale = System.currentTimeMillis() - 3 * 86400_000L
        return out.filter {
            val kind = it.id.substringBefore(':')
            kind !in off && !(onlyMine && kind == "soon") && it.id !in hidden &&
                (it.days != null || kind in setOf("msg", "home", "upd", "night") || (seen[it.id] ?: Long.MAX_VALUE) > stale)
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
        val seen = noticeTimes(prefs.noticeSeenAt)
        val stale = System.currentTimeMillis() - 3 * 86400_000L
        val plays = Taste.plays(this)
        return (listem + WatchHistory(this).entries().map { it.pick }.filter { it.isSeries }).distinctBy { it.key }
            .filter { it.key !in batching }
            .mapNotNull { series ->
                val p = today[series.key]?.takeIf { it.imdbId.isNotBlank() || series.imdbId.isBlank() } ?: series
                // Turned off, or read three days ago: the next thing about it.
                memory.news(p, series.key in listed, trailers[series.key]?.second)
                    .firstOrNull { it.kind !in off && (it.days != null || (seen[it.id] ?: Long.MAX_VALUE) > stale) }
            }
            .sortedWith(compareBy(
                { if (SeriesMemory.habit(plays, it.pick.key) >= 2) 0 else 1 },
                { if (it.days == 0) 0 else if (it.episode.isNotEmpty()) 1 else if (it.days == null) 2 else 3 },
                { it.days ?: 0 }
            ))
            .map { n ->
                Notice(n.id, R.drawable.ic_tv, n.title, n.sub, days = n.days, pick = n.pick, tag = n.tag, series = true,
                    badge = n.badge, unit = n.unit, hot = n.episode.isNotEmpty() || (n.days ?: 9) <= 1, waiting = n.waiting) {
                    when {
                        n.episode.isNotEmpty() -> MediaSourcePickerActivity.open(this, n.pick, resumeEpisode = n.episode)
                        n.trailer != null -> TrailerActivity.openEpisode(this, n.pick, n.trailer)
                        n.video.isNotEmpty() -> TrailerActivity.open(this, n.video, n.pick.title)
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
     * Per platform, its films that came into the list in the last two days. A platform met for the
     * first time is learnt quietly (no notice for its whole list); films out of the list for 90 days
     * are forgotten.
     */
    private fun platformNews(): List<Pair<String, List<Pick>>> {
        return streamingFirst()
            .filter { p ->
                p.added.isNotBlank() && daysUntil(p.added)?.let { it in -1..0 } == true &&
                    myPlatform(p.provider) && p.provider !in prefs.noticePlatOff
            }
            .groupBy { it.provider }
            .map { (name, films) -> name to films.distinctBy { it.key } }
    }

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
            PlatformCatalog.valid(it.provider) && it.added.isNotBlank() && it.key in saved &&
                myPlatform(it.provider) && daysUntil(it.added)?.let { days -> days in -3..0 } == true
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
        val old = prefs.watchlist.filter { it.key !in watchedNow && playback.last(it.key).isBlank() }
            .mapNotNull { p -> added[p.key]?.let { p to (now - it) / (7 * 86400_000L) } }
            .filter { it.second >= 2 }.maxByOrNull { it.second } ?: return null
        val (p, weeks) = old
        c.firstDayOfWeek = Calendar.MONDAY
        val week = "${c.get(Calendar.YEAR)}-${c.get(Calendar.WEEK_OF_YEAR)}"
        return Notice("listold:$week", R.drawable.ic_list, "Listende $weeks haftadır bekliyor: ${p.title}",
            "Hafta sonu için iyi bir seçim olabilir.", pick = p) { openDetail(p, null, null) }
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
            "$s. sezon $b. bölümden devam edebilirsin.", pick = p) { openDetail(p, null, null) }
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
            val bits = listOfNotNull(p.year.take(4).ifEmpty { null }, p.genres.firstOrNull(), p.imdb.takeIf { it > 0 }?.let { String.format(tr, "IMDb %.1f", it) })
            p.title to (if (p === other) "Farklı bir şey · " else "") + bits.joinToString(" · ")
        }
        Dialogs.list(this, "Kararsız görünüyorsun", rows, subtitle = "Bu üçünden biri olabilir", icon = R.drawable.ic_film) { i ->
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
        card.background = ui.glass(Color.argb(ui.panelAlpha(), 0x18, 0x18, 0x1E), D.PANEL, 2)
        card.elevation = ui.uf(40)
        val name = prefs.name.trim()
        card.addView(ui.text(if (name.isEmpty()) "Günaydın" else "Günaydın, $name", 46, C.TEXT, 700))
        val date = java.text.SimpleDateFormat("d MMMM EEEE", tr).format(java.util.Date())
        card.addView(ui.text(date, 21, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, top = 6))
        for ((icon, text) in lines.take(5)) {
            val row = ui.hbox()
            val i = ImageView(this)
            i.setImageResource(icon)
            i.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            row.addView(i, ui.ll(ui.u(30), ui.u(30)))
            val t = ui.text(text, 23, C.TEXT, 500)
            t.maxLines = 1
            t.ellipsize = TextUtils.TruncateAt.END
            row.addView(t, ui.ll(ui.wrap, ui.wrap, left = 18))
            card.addView(row, ui.ll(ui.wrap, ui.wrap, top = 22))
        }
        val tip = ui.text("Bir tuşa bas, kapansın", 17, C.TEXT3, 500)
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
    private var askPill: View? = null

    /** Applies remote.json: bell on/off, genre rows, the message (once), and the update wall. */
    private fun applyRemote() {
        if (isFinishing) return
        bell.visibility = if (Remote.isOff("bell")) View.GONE else View.VISIBLE
        askPill?.visibility = if (Remote.isOff("surprise")) View.GONE else View.VISIBLE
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

    private fun showMessage(m: Remote.Message) {
        val lines = m.text.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        WhatsNew.card(this, ui, "DUYURU", m.title.ifEmpty { "LeXia" }, lines)
    }

    /**
     * This version is older than the owner allows: a full screen asks to update; the rest of the
     * home screen stays out of reach until it is done.
     */
    private fun showUpdateWall() {
        if (updateWall != null) return
        idleOff()
        val wall = FrameLayout(this)
        wall.setBackgroundColor(Color.argb(242, 6, 7, 10))
        wall.isClickable = true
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

    private fun showBell(list: List<Notice>) {
        val read = prefs.noticesRead
        val count = list.count { it.id !in read }
        announce(list.filter { it.id !in read })
        bellDot.text = if (count > 9) "9+" else count.toString()
        bellDot.visibility = if (count > 0) View.VISIBLE else View.GONE
        if (::newDot.isInitialized) newDot.visibility = bellDot.visibility
    }

    /**
     * Cam bildirim kapsülü: an unread notice not announced before slides down once at the top
     * ("Türkçe dublajı çıktı: …"); one at a time, never again for the same notice.
     */
    private fun announce(unread: List<Notice>) {
        if (unread.isEmpty() || menu != null || !hasWindowFocus()) return
        val told = prefs.noticesTold
        val fresh = unread.firstOrNull { it.id !in told && it.id.substringBefore(':') != "home" } ?: return
        prefs.noticesTold = told.filterTo(HashSet()) { id -> unread.any { it.id == id } } + fresh.id
        Glass.capsule(this, fresh.icon, fresh.title)
    }

    private fun openNotices() {
        if (menu != null) return
        var list = notices()
        val read = prefs.noticesRead
        val shortcutsOff = prefs.noticeShortcutsOff
        val layer = FrameLayout(this)
        layer.setBackgroundColor(Color.argb(ui.dimAlpha(), 0, 0, 0))
        layer.isClickable = true
        val panel = ui.vbox()
        val base = Color.argb(ui.panelAlpha(), 0x1B, 0x1B, 0x20)
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(base, base))
        val r = ui.uf(36)
        bg.cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        panel.background = bg
        // Liquid Glass over it: the sheen and the rim of light, which glides as the remote moves.
        val glass = LiquidGlass(0, 0f, maxOf(1f, ui.uf(2)), floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r))
        panel.foreground = glass
        panel.elevation = ui.uf(40)
        panel.clipChildren = false
        panel.setPadding(ui.u(44), ui.u(70), ui.u(40), ui.u(40))
        // The panel takes on the light of the film in focus: a soft wash from the top, back to
        // plain on a shortcut.
        var tintNow = base
        var tintAnim: ValueAnimator? = null
        fun tint(img: ImageView?) {
            glass.sweep(Fx.lastDir)
            if (Fx.lite) return
            val bmp = (img?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            val a = bmp?.let { Fx.accent(it) } ?: 0
            val target = if (a == 0) base else Fx.blend(base, Color.argb(Color.alpha(base), Color.red(a), Color.green(a), Color.blue(a)), 0.3f)
            if (target == tintNow) return
            tintAnim?.cancel()
            tintAnim = ValueAnimator.ofObject(ArgbEvaluator(), tintNow, target).apply {
                duration = 700
                addUpdateListener { v ->
                    tintNow = v.animatedValue as Int
                    bg.colors = intArrayOf(tintNow, base)
                }
                start()
            }
        }
        val head = ui.hbox()
        head.gravity = Gravity.CENTER_VERTICAL
        head.clipChildren = false
        head.clipToPadding = false
        head.addView(ui.text("Bildirimler", 44, C.TEXT, 700), ui.ll(0, ui.wrap, weight = 1f))
        val clear = ui.pill("Temizle", 56, 21)
        clear.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        head.addView(clear, ui.ll(ui.wrap, ui.u(56), right = 12))
        panel.addView(head, ui.ll(ui.match, ui.wrap, left = 26))
        val tip = ui.text(if (list.any { it.waiting.isNotEmpty() }) "Gizlemek ya da izledim demek için OK'e basılı tut"
            else "Gizlemek için OK'e basılı tut", 17, C.TEXT3, 500)
        panel.addView(tip, ui.ll(ui.wrap, ui.wrap, left = 26, top = 6, bottom = 26))

        var first: View? = null
        var divider: View? = null
        val shortcuts = ArrayList<View>()
        // A shortcut put away from its menu: gone from the bell until Ayarlar › Bildirimler brings it back.
        fun shortcutMenu(row: View, id: String, name: String) {
            row.setOnLongClickListener {
                Dialogs.list(this, name, listOf("Bunu gizle" to ""), subtitle = "Ayarlar › Bildirimler'den geri getirebilirsin.") {
                    prefs.noticeShortcutsOff = prefs.noticeShortcutsOff + id
                    val at = shortcuts.indexOf(row)
                    shortcuts.remove(row)
                    (row.parent as? ViewGroup)?.removeView(row)
                    if (shortcuts.isEmpty()) divider?.let { d -> (d.parent as? ViewGroup)?.removeView(d) }
                    (shortcuts.getOrNull(at) ?: shortcuts.lastOrNull())?.requestFocus()
                }
                true
            }
        }
        val cal = noticeRow(R.drawable.ic_calendar, "Takvim", "Önümüzdeki iki hafta: vizyonlar ve yeni bölümler", false, focused = { tint(null) })
        cal.setOnClickListener {
            closeMenu(false)
            idleOff()
            startActivity(Intent(this, CalendarActivity::class.java))
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
        val weekend = noticeRow(R.drawable.ic_film, "Hafta sonu rehberi", "Bu hafta sinemada, platformlarda ve dizilerde neler var", false, focused = { tint(null) })
        weekend.setOnClickListener {
            closeMenu(false)
            idleOff()
            WeekendActivity.open(this)
        }
        shortcutMenu(cal, "calendar", "Takvim")
        shortcutMenu(weekend, "weekend", "Hafta sonu rehberi")
        if (!Remote.isOff("calendar") && "calendar" !in shortcutsOff) {
            panel.addView(cal, ui.ll(ui.match, ui.wrap, bottom = 4))
            first = cal
            shortcuts.add(cal)
        }
        if (!Remote.isOff("weekend") && "weekend" !in shortcutsOff) {
            // Right under the calendar (above its divider when there is one).
            val at = if (first === cal) panel.indexOfChild(cal) + 1 else panel.childCount
            panel.addView(weekend, at, ui.ll(ui.match, ui.wrap, bottom = 4))
            if (first == null) first = weekend
            shortcuts.add(weekend)
        }
        // What is new on the platforms this month (watched in LeXia; the platform is only information).
        val fresh = PlatformMonthActivity.fresh(this)
        if (fresh.isNotEmpty() && "month" !in shortcutsOff) {
            val count = fresh.sumOf { it.second.size }
            val where = when (fresh.size) {
                1 -> TrailerActivity.locative(fresh[0].first)
                2 -> "${fresh[0].first} ve ${TrailerActivity.locative(fresh[1].first)}"
                else -> "${fresh[0].first}, ${fresh[1].first} ve diğerlerinde"
            }
            val month = noticeRow(R.drawable.ic_tv, "Bu ay platformlarda yeni", "$where $count yeni yapım", false, focused = { tint(null) })
            month.setOnClickListener {
                closeMenu(false)
                idleOff()
                PlatformMonthActivity.open(this)
            }
            panel.addView(month, ui.ll(ui.match, ui.wrap, bottom = 4))
            if (first == null) first = month
            shortcuts.add(month)
            shortcutMenu(month, "month", "Bu ay platformlarda yeni")
        }
        // The line under the shortcuts, when there are any.
        if (shortcuts.isNotEmpty()) {
            val div = View(this)
            div.setBackgroundColor(C.STROKE)
            panel.addView(div, ui.ll(ui.match, maxOf(1, ui.u(1)), left = 26, right = 26, top = 12, bottom = 12))
            divider = div
        }

        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val box = ui.vbox()
        box.clipChildren = false
        box.clipToPadding = false
        box.setPadding(ui.u(12), ui.u(8), ui.u(12), ui.u(8))
        scroll.addView(box)
        // Your series first, a card for each; then what is coming, nearest on top; then related
        // notices together under TV-friendly headings.
        fun groupOf(n: Notice): String = if (n.series) "DİZİLERİN" else if (n.days != null) "YAKLAŞANLAR" else when (n.id.substringBefore(':')) {
            "rel", "soon", "night", "trailer" -> "FİLMLER"
            "plat", "now" -> "PLATFORMLAR"
            else -> "DİĞER"
        }
        val groupOrder = listOf("DİZİLERİN", "YAKLAŞANLAR", "FİLMLER", "PLATFORMLAR", "DİĞER")
        lateinit var fill: (Boolean) -> Unit
        // Put away, then the list is drawn again with the focus where it was.
        fun after(index: Int) {
            list = notices()
            fill(false)
            val rows = box.getFocusables(View.FOCUS_FORWARD)
            (rows.getOrNull(index) ?: rows.lastOrNull() ?: shortcuts.firstOrNull())?.requestFocus()
                ?: closeMenu()
        }
        fun noticeMenu(n: Notice, index: Int) {
            val kind = n.id.substringBefore(':')
            val acts = ArrayList<Triple<String, String, () -> Unit>>()
            if (n.pick != null) for ((title, line, eps) in elsewhere(n.waiting)) acts.add(Triple(title, line) { watchedElsewhere(n.pick, eps) })
            acts.add(Triple("Bunu gizle", "") { hideNotices(listOf(n.id)) })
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
                after(index)
                updateBell()
            }
        }
        /** A picture that can take the focus: white frame, lifted, the panel takes its light. */
        fun focusFrame(v: FrameLayout, img: ImageView, radius: Int, lift: Float) {
            v.isFocusable = true
            v.isClickable = true
            v.setOnFocusChangeListener { _, f ->
                v.foreground = if (f) ui.round(Color.TRANSPARENT, radius, 3, Color.WHITE) else null
                ui.lift(v, f, lift, 14)
                if (f) tint(img)
            }
        }
        // A platform's new titles open in place under its row: its app first when it is on the TV.
        var expanded: Pair<View, View>? = null
        fun expand(row: View, n: Notice) {
            val was = expanded
            was?.let { box.removeView(it.second) }
            expanded = null
            if (was?.first === row) {
                row.requestFocus()
                return
            }
            val name = n.id.removePrefix("plat:").substringBeforeLast(':')
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            hs.overScrollMode = View.OVER_SCROLL_NEVER
            hs.clipChildren = false
            hs.clipToPadding = false
            val strip = ui.hbox()
            strip.clipChildren = false
            strip.clipToPadding = false
            strip.setPadding(ui.u(14), ui.u(12), ui.u(14), ui.u(12))
            hs.addView(strip)
            Fx.softEdges(hs, ui)
            val w = ui.u(118)
            val h = ui.u(177)
            platformApps[name]?.let { app ->
                val col = ui.vbox()
                val tile = FrameLayout(this)
                tile.background = ui.round(Color.argb(40, 255, 255, 255), 14)
                tile.clipToOutline = true
                val ic = ImageView(this)
                ic.scaleType = ImageView.ScaleType.FIT_CENTER
                ic.setImageDrawable(try { app.info.loadIcon(packageManager) } catch (_: Exception) { null })
                tile.addView(ic, ui.fl(ui.u(64), ui.u(64), Gravity.CENTER))
                focusFrame(tile, ic, 14, 1.06f)
                tile.setOnClickListener {
                    closeMenu(false)
                    launch(app)
                }
                col.addView(tile, ui.ll(w, h))
                val t = ui.text(TrailerActivity.accusative(name) + " aç", 16, C.TEXT2, 600)
                t.maxLines = 1
                t.ellipsize = TextUtils.TruncateAt.END
                col.addView(t, ui.ll(w, ui.wrap, top = 8))
                strip.addView(col, ui.ll(ui.wrap, ui.wrap, right = 16))
            }
            for (f in n.films) {
                val col = ui.vbox()
                val tile = FrameLayout(this)
                tile.background = ui.round(C.CARD, D.CARD)
                tile.clipToOutline = true
                val img = ImageView(this)
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                tile.addView(img, ui.fl(ui.match, ui.match))
                Img.load(this, "w342", f.poster.ifEmpty { f.backdrop }, w, img)
                focusFrame(tile, img, 14, 1.06f)
                tile.setOnClickListener {
                    closeMenu(false)
                    openDetail(f, null, null)
                }
                col.addView(tile, ui.ll(w, h))
                val t = ui.text(f.title, 16, C.TEXT2, 600)
                Fx.fitName(t, w)
                col.addView(t, ui.ll(w, ui.wrap, top = 8))
                strip.addView(col, ui.ll(ui.wrap, ui.wrap, right = 16))
            }
            box.addView(hs, box.indexOfChild(row) + 1, ui.ll(ui.match, ui.wrap, bottom = 8))
            expanded = row to hs
            if (!Fx.lite) {
                hs.alpha = 0f
                hs.translationY = -ui.uf(12)
                hs.animate().alpha(1f).translationY(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2f)).start()
            }
            strip.getChildAt(0)?.let { (it as? ViewGroup)?.getChildAt(0)?.requestFocus() }
        }
        /**
         * What you follow: its picture, its name (logo when there is one) and a large countdown, pink on
         * its last two days; a series' card says "YENİ", "2 BÖLÜM" or "FRAGMAN" there as it changes.
         */
        fun countdownCard(n: Notice, unread: Boolean, w: Int): FrameLayout {
            val p = n.pick
            val card = FrameLayout(this)
            card.background = ui.round(C.CARD, D.CARD)
            card.clipToOutline = true
            val pic = ImageView(this)
            pic.scaleType = ImageView.ScaleType.CENTER_CROP
            card.addView(pic, ui.fl(ui.match, ui.match))
            if (p != null) Img.load(this, "w780", p.backdrop.ifEmpty { p.poster }, w, pic)
            val shade = View(this)
            shade.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP,
                Color.argb(235, 0, 0, 0), Color.argb(110, 0, 0, 0), Color.TRANSPARENT)
            card.addView(shade, ui.fl(ui.match, ui.match))
            val d = n.days ?: 0
            val cd = ui.vbox()
            cd.gravity = Gravity.CENTER_HORIZONTAL
            cd.setPadding(ui.u(18), ui.u(10), ui.u(18), ui.u(12))
            val badge = n.badge.ifEmpty { when (d) { 0 -> "BUGÜN"; 1 -> "YARIN"; else -> "$d" } }
            val unit = if (n.series) n.unit else if (d > 1) "GÜN" else ""
            cd.background = ui.round(if (if (n.series) n.hot else d <= 1) Color.parseColor("#FF4D8D") else Color.argb(150, 0, 0, 0), 16)
            cd.addView(ui.text(badge, if (unit.isNotEmpty()) 44 else 24, C.TEXT, 800))
            if (unit.isNotEmpty()) {
                val lab = ui.text(unit, 14, C.TEXT, 700)
                lab.letterSpacing = 0.18f
                cd.addView(lab, ui.ll(ui.wrap, ui.wrap, top = -4))
            }
            val cdl = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END)
            cdl.setMargins(0, ui.u(16), ui.u(16), 0)
            card.addView(cd, cdl)
            val info = ui.vbox()
            val kicker = ui.text(listOf(n.tag, n.sub).filter { it.isNotBlank() }.joinToString("  ·  "), 15,
                if (unread) Color.parseColor("#FF7AA8") else C.TEXT2, 700)
            kicker.letterSpacing = 0.05f
            // Too long for the card: what the corner already says goes, nothing is cut.
            if (n.sub.isNotBlank() && kicker.paint.measureText(kicker.text.toString()) > w - ui.u(46)) kicker.text = n.sub
            kicker.maxLines = 1
            kicker.ellipsize = TextUtils.TruncateAt.END
            info.addView(kicker)
            val logo = ImageView(this)
            logo.adjustViewBounds = true
            logo.maxHeight = ui.u(68)
            logo.maxWidth = ui.u(300)
            logo.scaleType = ImageView.ScaleType.FIT_START
            logo.visibility = View.GONE
            info.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 10))
            val name = ui.text(p?.title ?: n.title, 28, C.TEXT, 800)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            name.setShadowLayer(ui.uf(12), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
            info.addView(name, ui.ll(ui.match, ui.wrap, top = 6))
            if (p != null && p.logo.isNotEmpty()) Img.load(this, "w500", p.logo, ui.u(300), logo, opaque = false, skipDark = true) { ok ->
                if (ok) {
                    logo.visibility = View.VISIBLE
                    name.visibility = View.GONE
                }
            }
            val il = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
            il.setMargins(ui.u(22), 0, ui.u(22), ui.u(20))
            card.addView(info, il)
            focusFrame(card, pic, 20, 1.03f)
            return card
        }
        fill = { animate ->
            box.removeAllViews()
            expanded = null
            if (list.isEmpty()) {
                val e = ui.emptyState(R.drawable.ic_bell, "Her şey sakin",
                    "Takip ettiğin dizilerin yeni bölümleri, hatırlattığın filmler ve platformlarına gelenler burada görünür.", size = 0)
                box.addView(e, ui.ll(ui.match, ui.wrap, top = 40))
            }
            clear.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
            var index = 0
            for (group in groupOrder) {
                val items = list.filter { groupOf(it) == group }.let { g -> if (group == "YAKLAŞANLAR") g.sortedBy { it.days } else g }
                if (items.isEmpty()) continue
                val heading = ui.text(group, 16, C.TEXT2, 700)
                heading.letterSpacing = 0.12f
                heading.setPadding(ui.u(18), ui.u(18), ui.u(18), ui.u(8))
                box.addView(heading, ui.ll(ui.match, ui.wrap))
                if (group == "YAKLAŞANLAR" || group == "DİZİLERİN") {
                    // One card fills the width; more of them slide sideways.
                    val one = items.size == 1
                    val w = if (one) ui.u(530) else ui.u(440)
                    val strip = ui.hbox()
                    strip.clipChildren = false
                    strip.clipToPadding = false
                    strip.setPadding(ui.u(6), ui.u(8), ui.u(6), ui.u(12))
                    for (n in items) {
                        val card = countdownCard(n, n.id !in read, w)
                        card.setOnClickListener {
                            closeMenu(false)
                            n.open()
                        }
                        val at = index++
                        card.setOnLongClickListener {
                            noticeMenu(n, at)
                            true
                        }
                        strip.addView(card, ui.ll(w, ui.u(250), right = if (one) 0 else 16))
                        if (first == null) first = card
                    }
                    if (one) box.addView(strip, ui.ll(ui.match, ui.wrap))
                    else {
                        val hs = HorizontalScrollView(this)
                        hs.isHorizontalScrollBarEnabled = false
                        hs.overScrollMode = View.OVER_SCROLL_NEVER
                        hs.clipChildren = false
                        hs.clipToPadding = false
                        Fx.softEdges(hs, ui)
                        hs.addView(strip)
                        box.addView(hs, ui.ll(ui.match, ui.wrap))
                    }
                    continue
                }
                for (n in items) {
                    val badge = n.days?.let { d -> when (d) { 0 -> "Bugün"; 1 -> "Yarın"; else -> "$d gün" } }
                    val plat = if (n.id.startsWith("plat:")) n.id.removePrefix("plat:").substringBeforeLast(':') else ""
                    lateinit var row: View
                    row = noticeRow(n.icon, n.title, n.sub, n.id !in read, badge, n.pick, plat,
                        n.films.firstOrNull()?.poster.orEmpty(), focused = { tint(it) })
                    row.setOnClickListener {
                        if (n.films.isNotEmpty()) expand(row, n)
                        else {
                            closeMenu(false)
                            n.open()
                        }
                    }
                    val at = index++
                    row.setOnLongClickListener {
                        noticeMenu(n, at)
                        true
                    }
                    box.addView(row, ui.ll(ui.match, ui.wrap, bottom = 4))
                    if (first == null) first = row
                }
            }
            // The rows come in one after another, softly from below.
            if (animate && !Fx.lite) {
                for (k in 0 until box.childCount) {
                    val v = box.getChildAt(k)
                    v.alpha = 0f
                    v.translationY = ui.uf(22)
                    val delay = 140L + minOf(k, 12) * 45L
                    ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f).apply { startDelay = delay; duration = 420; start() }
                    ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, ui.uf(22), 0f).apply {
                        startDelay = delay
                        duration = 520
                        interpolator = DecelerateInterpolator(2.2f)
                        start()
                    }
                }
            }
        }
        fill(true)
        clear.setOnClickListener {
            hideNotices(list.map { it.id })
            list = notices()
            fill(false)
            updateBell()
            (shortcuts.firstOrNull() ?: box.getFocusables(View.FOCUS_FORWARD).firstOrNull())
                ?.requestFocus() ?: closeMenu()
        }
        // Rows that scroll up are cut at the list's top, so they never draw over the calendar rows
        // and the title (TV photo, 24 Kasım): the panel lets its children draw outside, this box does
        // not. The side room in the list keeps the focused row's lift whole.
        val clip = FrameLayout(this)
        clip.addView(scroll, ui.fl(ui.match, ui.match))
        panel.addView(clip, ui.ll(ui.match, 0, weight = 1f))

        layer.addView(panel, ui.fl(ui.u(640), ui.match, Gravity.END))
        showOverlay(layer, first, bell)
        panel.translationX = ui.uf(640)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
        // Seen now: the dot goes; old ids drop out so the list stays small. When each was first
        // seen is kept, so it leaves the bell three days later.
        prefs.noticesRead = list.map { it.id }.toSet()
        val seenAt = noticeTimes(prefs.noticeSeenAt)
        val now = System.currentTimeMillis()
        for (n in list) if (n.id !in seenAt) seenAt[n.id] = now
        prefs.noticeSeenAt = timesJson(seenAt)
        bellDot.visibility = View.GONE
        if (::newDot.isInitialized) newDot.visibility = View.GONE
    }

    /** Platform apps on this TV, by platform name, found for the bell (null: not installed). */
    private val platformApps = HashMap<String, AppEntry?>()

    /**
     * A notice: its film's poster (a platform's app icon; a plain icon for the rest), title and a
     * small line under it; a countdown badge; a dot when it's new. [focused] gets the picture.
     */
    private fun noticeRow(
        icon: Int, title: String, sub: String, unread: Boolean, badge: String? = null,
        pick: Pick? = null, platform: String = "", fallbackPoster: String = "",
        focused: (ImageView?) -> Unit = {}
    ): View {
        val row = ui.hbox()
        row.isFocusable = true
        row.isClickable = true
        row.setPadding(ui.u(18), ui.u(12), ui.u(22), ui.u(12))
        row.gravity = Gravity.CENTER_VERTICAL
        var i: ImageView? = null
        var thumb: ImageView? = null
        if (pick != null && (pick.poster.isNotEmpty() || pick.backdrop.isNotEmpty())) {
            val v = ImageView(this)
            v.scaleType = ImageView.ScaleType.CENTER_CROP
            v.background = ui.round(C.CARD, D.CARD)
            v.clipToOutline = true
            row.addView(v, ui.ll(ui.u(54), ui.u(80), right = 20))
            Img.load(this, "w185", pick.poster.ifEmpty { pick.backdrop }, ui.u(54), v)
            thumb = v
        } else if (platform.isNotEmpty()) {
            val v = ImageView(this)
            v.background = ui.round(Color.argb(40, 255, 255, 255), 12)
            v.clipToOutline = true
            v.scaleType = ImageView.ScaleType.FIT_CENTER
            v.setPadding(ui.u(8), ui.u(8), ui.u(8), ui.u(8))
            row.addView(v, ui.ll(ui.u(54), ui.u(54), right = 20, top = 13, bottom = 13))
            thumb = v
            // The platform's own icon when its app is here; else its first new title's poster.
            Thread {
                val app = synchronized(platformApps) {
                    if (platformApps.containsKey(platform)) platformApps[platform]
                    else Apps.forPlatform(this, platform).also { platformApps[platform] = it }
                }
                val d = try { app?.info?.loadIcon(packageManager) } catch (_: Exception) { null }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (d != null) v.setImageDrawable(d)
                    else if (fallbackPoster.isNotEmpty()) {
                        v.setPadding(0, 0, 0, 0)
                        v.scaleType = ImageView.ScaleType.CENTER_CROP
                        (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                            lp.height = ui.u(80)
                            lp.topMargin = 0
                            lp.bottomMargin = 0
                            v.layoutParams = lp
                        }
                        Img.load(this, "w185", fallbackPoster, ui.u(54), v)
                    }
                }
            }.start()
        } else {
            val v = ImageView(this)
            v.setImageResource(icon)
            v.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
            row.addView(v, ui.ll(ui.u(34), ui.u(34), left = 4, right = 24))
            i = v
        }
        val col = ui.vbox()
        val t = ui.text(title, 23, C.TEXT, 600)
        t.maxLines = 2
        t.ellipsize = TextUtils.TruncateAt.END
        val s = ui.text(sub, 18, C.TEXT3, 500)
        s.maxLines = 1
        s.ellipsize = TextUtils.TruncateAt.END
        col.addView(t)
        if (sub.isNotEmpty()) col.addView(s, ui.ll(ui.wrap, ui.wrap, top = 4))
        row.addView(col, ui.ll(0, ui.wrap, weight = 1f))
        // A countdown for what is coming: pink on its last two days.
        val soon = badge == "Bugün" || badge == "Yarın"
        val pill = badge?.let { b ->
            val v = ui.text(b, 17, C.TEXT, 700)
            v.setPadding(ui.u(14), ui.u(5), ui.u(14), ui.u(5))
            v.background = ui.round(if (soon) Color.parseColor("#FF4D8D") else Color.argb(46, 255, 255, 255), 14)
            row.addView(v, ui.ll(ui.wrap, ui.wrap, left = 14))
            v
        }
        val dot = View(this)
        dot.background = ui.round(Color.parseColor("#FF4D8D"), 6)
        dot.visibility = if (unread) View.VISIBLE else View.INVISIBLE
        row.addView(dot, ui.ll(ui.u(12), ui.u(12), left = 14))
        row.setOnFocusChangeListener { _, f ->
            row.background = if (f) ui.round(Color.WHITE, D.PLATE) else null
            t.setTextColor(if (f) C.INK else C.TEXT)
            s.setTextColor(if (f) Color.argb(153, 11, 11, 13) else C.TEXT3)
            i?.setColorFilter(if (f) C.INK else C.TEXT, PorterDuff.Mode.SRC_IN)
            if (f) focused(thumb)
            if (pill != null && !soon) {
                pill.background = ui.round(if (f) Color.argb(26, 11, 11, 13) else Color.argb(46, 255, 255, 255), 14)
                pill.setTextColor(if (f) C.INK else C.TEXT)
            }
            ui.lift(row, f, 1.03f, 10)
            // Looked at: its new-dot goes out and stays out.
            if (f && dot.visibility == View.VISIBLE) {
                dot.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(D.MED)
                    .withEndAction { dot.visibility = View.INVISIBLE }.start()
            }
        }
        return row
    }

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
            d == null || d < 0 -> return if (p.newSeason) "YENİ SEZON" else p.provider.uppercase(tr).ifEmpty { "PLATFORMA BAĞLI" }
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
        return if (g != null) "Sana göre: $g" else Prefs.ROWS[id]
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
            row.removeAllViews()
            val shown = genreShown.getOrNull(i) ?: continue
            (genreShelves[i].getChildAt(0) as? TextView)?.text = genreTitles[shown.first] ?: shown.first.uppercase(tr)
            for (p in shown.second) {
                val bits = ArrayList<String>()
                if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
                if (p.year.isNotEmpty()) bits.add(p.year)
                row.addView(posterCard(p, "g${i + 1}", "", bits.joinToString("  ·  ")))
            }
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
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 28)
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
        recentRow.removeAllViews()
        for (p in list) recentRow.addView(posterCard(p, "recent", "", scoreLine(p)))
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
        nightLine.visibility = if (ahead) View.VISIBLE else View.GONE
        if (ahead) nightLine.text = "Akşam planına ${MovieNight.left(plan!!.at)}  ·  ${plan.film.title}"
        if (plan != null && !ahead && prefs.movieNightShown != plan.at && now < plan.at + 2 * 3600_000L) {
            if (idle) exitIdle()
            closeMenu(false)
            MovieNight.card(this, ui, plan) { openDetail(it, null, null, full = true) }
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
        val label = ui.label("LİSTEM")
        shelf.addView(label, ui.ll(ui.wrap, ui.wrap, top = 40))
        shelfRow = ui.hbox()
        shelfScroller = rowScroller(shelfRow)
        shelfScroller.setPadding(ui.u(30), ui.u(26), ui.u(30), ui.u(4))
        val lp = ui.ll(ui.match, ui.wrap)
        lp.leftMargin = -ui.u(30)
        lp.rightMargin = -ui.u(30)
        shelf.addView(shelfScroller, lp)
        return shelf
    }

    /** Screensaver layer: just the film, its name and the time. */
    private fun ambientBlock(): FrameLayout {
        val box = FrameLayout(this)
        box.alpha = 0f
        box.visibility = View.GONE
        val col = ui.vbox()
        val tag = ui.label("GÜNÜN FİLMLERİ")
        ambientTag = tag
        ambientTitle = ui.text("", 44, C.TEXT, 600)
        ambientTitle.setShadowLayer(ui.uf(24), 0f, ui.uf(3), Color.argb(150, 0, 0, 0))
        ambientMeta = ui.text("", 20, C.TEXT2, 600)
        ambientMeta.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        ambientLine = ui.text("", 22, C.TEXT2, 400)
        ambientLine.maxWidth = ui.u(900)
        ambientLine.maxLines = 2
        ambientLine.ellipsize = TextUtils.TruncateAt.END
        ambientLine.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        // Long names, facts and headings stop before the clock on the right (TV, 17 Aralık: they ran
        // under it and off the screen): the name on two lines, the rest on one, then "…".
        ambientTitle.maxWidth = ui.u(1100)
        ambientTitle.maxLines = 2
        ambientTitle.ellipsize = TextUtils.TruncateAt.END
        for (t in listOf(ambientMeta, tag)) {
            t.maxWidth = ui.u(1100)
            t.maxLines = 1
            t.ellipsize = TextUtils.TruncateAt.END
        }
        nightLine = ui.text("", 22, Color.parseColor("#FFD9A8"), 600)
        nightLine.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        nightLine.visibility = View.GONE
        nightLine.maxWidth = ui.u(1100)
        nightLine.maxLines = 1
        nightLine.ellipsize = TextUtils.TruncateAt.END
        col.addView(nightLine, ui.ll(ui.wrap, ui.wrap, bottom = 28))
        col.addView(tag)
        col.addView(ambientTitle, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.addView(ambientMeta, ui.ll(ui.wrap, ui.wrap, top = 10))
        col.addView(ambientLine, ui.ll(ui.wrap, ui.wrap, top = 8))
        val clp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
        clp.leftMargin = ui.u(110)
        clp.bottomMargin = ui.u(90)
        box.addView(col, clp)
        val right = ui.hbox()
        ambientWeather = ui.hbox()
        ambientWeatherIcon = ImageView(this)
        ambientWeatherIcon.setColorFilter(C.TEXT, PorterDuff.Mode.SRC_IN)
        ambientWeather.addView(ambientWeatherIcon, ui.ll(ui.u(44), ui.u(44)))
        ambientTemp = ui.text("", 40, C.TEXT, 400)
        ambientTemp.setShadowLayer(ui.uf(20), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        ambientWeather.addView(ambientTemp, ui.ll(ui.wrap, ui.wrap, left = 12))
        ambientWeather.visibility = View.GONE
        right.addView(ambientWeather, ui.ll(ui.wrap, ui.wrap, right = 40))
        ambientClock = rollingClock(72, 400)
        ambientClock.setShadow(ui.uf(24), ui.uf(3), Color.argb(150, 0, 0, 0))
        // The large clock grows from its bottom-right corner, so it stays inside the screen.
        ambientClock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.pivotX = v.width.toFloat()
            v.pivotY = v.height.toFloat()
        }
        right.addView(ambientClock)
        val tlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END)
        tlp.rightMargin = ui.u(110)
        tlp.bottomMargin = ui.u(80)
        box.addView(right, tlp)
        return box
    }

    /** The screensaver's heading of a film shown on another page (as [setAmbient]'s). */
    private fun saverHeading(p: Pick, todays: Boolean): String {
        val ahead = daysUntil(p.release)?.let { it > 0 } == true
        return when {
            ahead && prefs.isReminded(p) -> "HATIRLATTIĞIN FİLM  ·  " + releaseLabel(p.release).uppercase(tr)
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            saverTags.containsKey(p.key) -> saverTags.getValue(p.key)
            ahead -> "YAKINDA  ·  " + releaseLabel(p.release).uppercase(tr) +
                (p.release.take(4).takeIf { it != Calendar.getInstance().get(Calendar.YEAR).toString() }?.let { " $it" } ?: "")
            todays -> "GÜNÜN FİLMLERİ"
            p.provider.isNotEmpty() -> "YENİ  ·  " + p.provider.uppercase(tr)
            else -> "ŞU AN SİNEMALARDA"
        }
    }

    /** Screensaver text: name, IMDb and genres, and one short line about the film. */
    private fun setAmbient(p: Pick) {
        ambientTitle.text = p.title
        val bits = ArrayList<String>()
        val ahead = daysUntil(p.release)?.let { it > 0 } == true
        if (p.years > 0) bits.add("${p.years} yıl önce bugün gösterime girdi")
        val days = daysUntil(p.release)
        val countdownFilm = ahead && savedPicks != null && prefs.isReminded(p)
        ambientTag.text = when {
            countdownFilm -> "HATIRLATTIĞIN FİLM  ·  " + releaseLabel(p.release).uppercase(tr)
            p.years > 0 -> "SİNEMA TARİHİNDE BUGÜN"
            savedPicks == null -> "GÜNÜN FİLMLERİ"
            saverTags.containsKey(p.key) -> saverTags.getValue(p.key)
            p.provider.isNotEmpty() -> "YENİ  ·  " + p.provider.uppercase(tr)
            ahead -> "YAKINDA  ·  " + releaseLabel(p.release).uppercase(tr)
            else -> "ŞU AN SİNEMALARDA"
        }
        if (savedPicks != null && ahead) bits.add(countdown(p.release))
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        if (p.year.isNotEmpty()) bits.add(p.year)
        if (p.genres.isNotEmpty()) bits.add(p.genres.take(2).joinToString(", "))
        ambientMeta.text = bits.joinToString("   ·   ")
        // A film you asked to be reminded of: a large countdown instead of its slogan.
        if (countdownFilm && days != null) {
            ambientLine.text = if (days == 1) "Yarın vizyonda" else "Vizyona $days gün"
            ambientLine.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(64))
            ambientLine.typeface = ui.font(700)
            ambientLine.setTextColor(C.TEXT)
            ambientLine.letterSpacing = -0.02f
            return
        }
        // The film's slogan, large and light; else its own story in two lines.
        val slogan = p.tagline.trim()
        if (slogan.isNotEmpty()) {
            ambientLine.text = slogan
            ambientLine.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(34))
            ambientLine.typeface = ui.font(400)
            ambientLine.setTextColor(C.TEXT)
            ambientLine.letterSpacing = -0.01f
        } else {
            ambientLine.text = p.overview.trim().ifEmpty { p.reason }
            ambientLine.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.uf(22))
            ambientLine.setTextColor(C.TEXT2)
            ambientLine.letterSpacing = 0f
        }
    }

    // ---------- Apps dock ----------

    /** Apps in the side panel instead of the row; only while the film is there to take focus. */
    private fun appsSide() = prefs.appsSide && prefs.showPicks

    private fun refreshDock(force: Boolean = false) {
        val apps = Apps.shown(this, prefs)
        val side = appsSide()
        val sig = apps.joinToString("|") { it.key } + "#" + prefs.cardSize + "#" + side + "#" + prefs.appShape +
            "#" + appNews.entries.joinToString("|") { it.key + ":" + it.value.second.size }
        if (!force && sig == dockSig) return
        val first = dockSig.isEmpty()
        val focusedKey = currentFocus?.tag as? String
        val hadFocus = row.hasFocus()
        dockSig = sig
        row.removeAllViews()
        for (a in apps) row.addView(tile(a))
        row.addView(allAppsTile())
        scroller.visibility = if (side) View.GONE else View.VISIBLE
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
        val banner = if (icons) null else try { app.info.loadBanner(pm) } catch (e: Exception) { null }
        val art: Drawable
        if (banner != null) {
            card.background = ui.round(Color.BLACK, radius)
            img.setImageDrawable(banner)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            art = banner
        } else {
            art = app.info.loadIcon(pm)
            Apps.iconCard(ui, card, app.key, art, if (icons) null else app.label, radius, cw * 9 / 16)
        }
        card.clipToOutline = true
        if (banner != null) card.addView(img, ui.fl(ui.match, ui.match))
        // New today on this app's platform: a small "3 yeni" in the corner until opened once.
        val news = appNews[app.key]
        if (news != null) {
            val b = ui.text("${news.second.size} yeni", 15, Color.WHITE, 800)
            b.includeFontPadding = false
            b.setPadding(ui.u(10), ui.u(5), ui.u(10), ui.u(5))
            b.background = ui.round(Color.parseColor("#FF4D8D"), 12)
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
                startActivity(Intent(this, CalendarActivity::class.java))
                overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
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

    private fun openExplore() {
        closeMenu(false)
        idleOff()
        Fx.backdrop = pageBackdrop()
        startActivity(Intent(this, ExploreActivity::class.java))
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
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
        bg.setColor(Color.parseColor("#8C1C1C22"))
        val r = ui.uf(22)
        bg.cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        bg.setStroke(maxOf(1, ui.u(1)), C.STROKE)
        tab.background = bg
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_apps)
        icon.setColorFilter(C.TEXT2, PorterDuff.Mode.SRC_IN)
        tab.addView(icon, ui.fl(ui.u(26), ui.u(26), Gravity.CENTER))
        tab.alpha = 0.75f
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
        val bg = GradientDrawable()
        bg.setColor(Color.argb(ui.panelAlpha(), 0x1B, 0x1B, 0x20))
        val r = ui.uf(36)
        bg.cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        panel.background = bg
        val glass = LiquidGlass(0, 0f, maxOf(1f, ui.uf(2)), floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f))
        glass.light = 0.12f
        panel.foreground = glass
        sideGlass = glass
        panel.elevation = ui.uf(40)
        panel.clipChildren = false
        panel.setPadding(ui.u(40), ui.u(64), ui.u(40), ui.u(36))

        val head = ui.label("UYGULAMALAR")
        panel.addView(head, ui.ll(ui.wrap, ui.wrap, left = 26, bottom = 22))

        // Apple TV style: the apps as picture tiles, two to a row; the selected one rises with its
        // name under it.
        val box = ui.vbox()
        box.clipChildren = false
        box.clipToPadding = false
        box.setPadding(ui.u(14), ui.u(14), ui.u(14), ui.u(14))
        var first: View? = null
        val pm = packageManager
        var line: LinearLayout? = null
        for ((n, app) in Apps.shown(this, prefs).withIndex()) {
            val item = appTile(app, pm)
            if (n % 2 == 0) {
                line = ui.hbox()
                line.clipChildren = false
                line.clipToPadding = false
                box.addView(line, ui.ll(ui.match, ui.wrap, bottom = 10))
            }
            line?.addView(item, ui.ll(ui.u(SIDE_TILE_W), ui.wrap, right = if (n % 2 == 0) 24 else 0))
            item.setOnClickListener {
                closeMenu(false)
                launch(app, item)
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
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.addView(box)
        panel.addView(ui.clipBox(scroll), ui.ll(ui.match, 0, weight = 1f))

        val div = View(this)
        div.setBackgroundColor(C.STROKE)
        panel.addView(div, ui.ll(ui.match, maxOf(1, ui.u(1)), left = 26, right = 26, top = 12, bottom = 12))
        val all = sideRow("Tüm uygulamalar", null, R.drawable.ic_apps)
        all.setOnClickListener { openAllApps() }
        panel.addView(all, ui.ll(ui.match, ui.u(78)))
        if (first == null) first = all

        layer.addView(panel, ui.fl(ui.u(SIDE_PANEL_W), ui.match, Gravity.START))
        // Right (from the right column) or Back closes it (see dispatchKeyEvent and onBackPressed).
        showOverlay(layer, first, owner ?: hero)
        sidePanel = layer
        panel.translationX = -ui.uf(SIDE_PANEL_W)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    /**
     * An app in the side panel, as on Apple TV: its TV picture (or its icon on its own colour) in a
     * rounded 16:9 tile; selected, the tile rises with a soft light and a white rim, and the name
     * shows under it.
     */
    private fun appTile(app: AppEntry, pm: android.content.pm.PackageManager): LinearLayout {
        val w = SIDE_TILE_W
        val h = w * 9 / 16
        val col = ui.vbox()
        col.isFocusable = true
        col.isClickable = true
        col.isLongClickable = true
        col.clipChildren = false
        col.clipToPadding = false
        col.gravity = Gravity.CENTER_HORIZONTAL
        val tile = FrameLayout(this)
        tile.clipToOutline = true
        val banner = try { app.info.loadBanner(pm) } catch (e: Exception) { null }
        if (banner != null) {
            tile.background = ui.round(Color.parseColor("#1C1C22"), 16)
            val img = ImageView(this)
            img.setImageDrawable(banner)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            tile.addView(img, ui.fl(ui.match, ui.match))
        } else {
            val icon = try { app.info.loadIcon(pm) } catch (e: Exception) { null }
            Apps.iconCard(ui, tile, app.key, icon, null, 16, h)
        }
        // The light that crosses the glass when it is selected.
        val gloss = View(this)
        gloss.background = ui.gradient(GradientDrawable.Orientation.TL_BR,
            Color.argb(70, 255, 255, 255), Color.argb(10, 255, 255, 255), Color.TRANSPARENT, radius = 16)
        gloss.alpha = 0f
        tile.addView(gloss, ui.fl(ui.match, ui.match))
        col.addView(tile, ui.ll(ui.u(w), ui.u(h)))
        val name = ui.text(app.label, 19, C.TEXT, 600)
        name.gravity = Gravity.CENTER
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.alpha = 0f
        col.addView(name, ui.ll(ui.u(w), ui.wrap, top = 12))
        col.setOnFocusChangeListener { _, f ->
            tile.foreground = if (f) ui.round(Color.TRANSPARENT, 16, 3, Color.WHITE) else null
            tile.animate().cancel()
            tile.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f)
                .translationZ(if (f) ui.uf(24) else 0f).translationY(if (f) -ui.uf(4) else 0f)
                .setDuration(if (Fx.lite) 0L else D.FAST).setInterpolator(DecelerateInterpolator(2f)).start()
            gloss.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            if (f) sideGlass?.sweep(Fx.lastDir)
            name.animate().alpha(if (f) 1f else 0f).translationY(if (f) ui.uf(4) else 0f).setDuration(D.FAST).start()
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
        val now = Calendar.getInstance()
        val then = Calendar.getInstance()
        then.timeInMillis = t
        val mins = (System.currentTimeMillis() - t) / 60000L
        val days = ((now.timeInMillis - t) / 86400000L).toInt()
        return when {
            mins < 1 -> "Az önce açıldı"
            mins < 60 -> "$mins dakika önce açıldı"
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR) && days < 1 -> "Bugün açıldı"
            days <= 1 -> "Dün açıldı"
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
            val al = Color.alpha(tintColor)
            val rgb = tintColor and 0xFFFFFF
            // A low wash from the corner: a hint of the app's colour, not a filter over the film.
            tintDrawable.colors = intArrayOf(
                ((al * 0.35f).toInt() shl 24) or rgb,
                ((al * 0.1f).toInt() shl 24) or rgb,
                0
            )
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
        scroller.smoothScrollTo(0, 0)
    }

    /** Which apps on this TV have new titles today (their platform's list), not yet opened today. */
    /** Off the main thread (it asks the TV for its apps): app key to platform and today's titles. */
    private fun newsFor(list: List<Pick>, today: String): Map<String, Pair<String, List<Pick>>> {
        val seen = prefs.platformSeen
        val out = HashMap<String, Pair<String, List<Pick>>>()
        for ((name, films) in list.filter { !Remote.isHidden(it) }.groupBy { it.provider }) {
            if (name.isEmpty() || "$today|$name" in seen) continue
            val app = Apps.forPlatform(this, name) ?: continue
            if (out.containsKey(app.key)) continue
            out[app.key] = name to films
        }
        return out
    }

    /** First press on a card with a badge: what is new there today; the app opens from the top line. */
    private fun showAppNews(app: AppEntry) {
        val (name, films) = appNews[app.key] ?: return launch(app)
        val today = prefs.pickDate
        prefs.platformSeen = prefs.platformSeen.filter { it.startsWith("$today|") }.toSet() + "$today|$name"
        val rows = listOf(TrailerActivity.accusative(name) + " aç" to "") +
            films.map { it.title to (if (it.isSeries) "Dizi" else "Film") + (if (it.imdb > 0) String.format(tr, "  ·  IMDb %.1f", it.imdb) else "") }
        val done = {
            handler.post {
                appNews = appNews.filterValues { it.first != name }
                refreshDock()
            }
        }
        Dialogs.list(this, "${TrailerActivity.locative(name)} bugün yeni", rows,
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
        fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(tr), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace('ı', 'i').replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()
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
    }

    private fun refreshShelf() {
        val list = prefs.watchlist
        val sig = list.joinToString("|") { it.key } + "#" + Episodes.version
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
            (target.getChildAt(0) as? ViewGroup)?.getChildAt(1)?.requestFocus()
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
                    "Detaylar" to { closeMenu(false); openDetail(p, card, img, full = true) },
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
            Img.tinyFirst(this, path, "https://image.tmdb.org/t/p/w780$path", into) { true }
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
        weather(true)
        root.animate().translationY(-extraBelow(target).toFloat()).setDuration(450)
            .setInterpolator(DecelerateInterpolator(2f)).start()
        // Down in the rows the top half is the poster's (HomePeek); back up, the film of the day returns.
        hero.animate().alpha(if (target > 0) 0f else 1f).setDuration(D.MED).start()
        if (target <= 0) peek.hide()
        fadeRows()
    }

    /**
     * Only rows that fit on screen are shown: the focused one and the one above it. Rows that
     * would be cut at the top or peek in at the bottom fade out, so nothing looks half drawn.
     */
    private fun fadeRows() {
        val order = prefs.rowOrder
        val visible = order.filter { shelfOf(it).first.visibility == View.VISIBLE }
        // Position of the focused row among the visible ones (0 = apps row).
        val t = visible.count { levelOf(it) <= level }
        for (id in order) {
            val v = shelfOf(id).first
            val o = visible.indexOf(id) + 1
            // Only the row with the remote: the top half above it tells about the poster (HomePeek).
            val on = t > 0 && o == t
            v.animate().alpha(if (on) 1f else 0f).setDuration(D.MED).start()
        }
        scroller.animate().alpha(if (t == 0) 1f else 0f).setDuration(D.MED).start()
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
                if (p.isSeries) tidy.add(SeriesMemory.LET_GO to { closeMenu(false); letGo(p); focusContinue() })
            }
        }
        if (id in OwnRows.SLOTS) tidy.add("Bu satırı kaldır" to { closeMenu(false); dropOwnRow(id) })
        if (id == "list") {
            // Tidy Listem in one press: what you watched, and what has waited over a month.
            val watched = prefs.watchlist.filter { it.key in prefs.watched }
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
        card.background = ui.glass(Color.argb(ui.panelAlpha() - 23, 0x1E, 0x1E, 0x22), 36, 2)
        card.setPadding(ui.u(28), ui.u(32), ui.u(28), ui.u(24))
        card.elevation = ui.uf(40)
        card.clipChildren = false
        val name = ui.text(title, 26, C.TEXT2, 600)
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
        val bg = GradientDrawable()
        bg.setColor(Color.argb(ui.panelAlpha(), 0x1B, 0x1B, 0x20))
        val r = ui.uf(36)
        bg.cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        panel.background = bg
        panel.foreground = LiquidGlass(0, 0f, maxOf(1f, ui.uf(2)), floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r))
        panel.elevation = ui.uf(40)
        panel.clipChildren = false
        panel.setPadding(ui.u(44), ui.u(70), ui.u(40), ui.u(40))

        val clock = newClock()
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.uf(66))
        clock.setTextColor(C.TEXT)
        clock.typeface = ui.font(500)
        panel.addView(clock, ui.ll(ui.wrap, ui.wrap, left = 26))
        val date = ui.text(dateText.text, 17, C.TEXT3, 600)
        date.letterSpacing = 0.18f
        panel.addView(date, ui.ll(ui.wrap, ui.wrap, left = 28, top = 4, bottom = 40))

        val items = listOf(
            "Wi-Fi ve internet" to SystemSettings.Screen.NETWORK,
            "Bluetooth ve kumandalar" to SystemSettings.Screen.BLUETOOTH,
            "Ekran ve ses" to SystemSettings.Screen.DISPLAY_SOUND,
            "Tüm Android ayarları" to SystemSettings.Screen.ALL
        )
        var first: View? = null
        for ((label, screen) in items) {
            val item = menuRow(label)
            item.setOnClickListener {
                closeMenu()
                SystemSettings.open(this, screen)
            }
            panel.addView(item, ui.ll(ui.match, ui.u(74), bottom = 4))
            if (first == null) first = item
        }
        val div = View(this)
        div.setBackgroundColor(C.STROKE)
        panel.addView(div, ui.ll(ui.match, maxOf(1, ui.u(1)), left = 26, right = 26, top = 16, bottom = 16))
        val own = menuRow("LeXia ayarları")
        own.setOnClickListener {
            closeMenu()
            idleOff()
            Fx.backdrop = pageBackdrop()
            startActivity(Intent(this, SettingsActivity::class.java))
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
        panel.addView(own, ui.ll(ui.match, ui.u(74)))

        layer.addView(panel, ui.fl(ui.u(560), ui.match, Gravity.END))
        showOverlay(layer, first, gear)
        panel.translationX = ui.uf(560)
        panel.animate().translationX(0f).setDuration(D.MED).setInterpolator(DecelerateInterpolator(2.2f)).start()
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
        val t = ui.text(label, 25, C.TEXT, 500)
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
        dockSig = keys.joinToString("|") + "#" + prefs.cardSize
        hint.animate().alpha(0f).setDuration(D.FAST).withEndAction { hint.visibility = View.GONE }.start()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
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
            if (!idle && event.keyCode in DRIFT_KEYS) Fx.drift(Fx.lastDir, backA, backB)
        }
        if (event.action == KeyEvent.ACTION_DOWN) Sleep.onKey()
        // Kırmızı tuş on the screensaver: the film goes into Listem (or out), the screensaver goes on.
        if (idle && event.keyCode == KeyEvent.KEYCODE_PROG_RED) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) saverToggleList()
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
        if (event.action == KeyEvent.ACTION_UP && ::topBarView.isInitialized) {
            // The bar goes quiet while the remote is elsewhere; it comes back on it, or after a pause.
            handler.post { quietBar(currentFocus?.let { isInBar(it) } != true) }
            handler.removeCallbacks(barWake)
            handler.postDelayed(barWake, BAR_WAKE_MS)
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
        if (now - lastUpdateLook > 2 * 60_000L) {
            lastUpdateLook = now
            handler.removeCallbacks(updateCheck)
            handler.post(updateCheck)
        }
    }

    private var lastUpdateLook = 0L

    // ---------- Screensaver ----------

    /** While our film screensaver may run, stop the TV's own screensaver from replacing it. */
    private fun holdScreen() {
        handler.removeCallbacks(holdRelease)
        holdReleaseQueued = false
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

    private fun enterIdle(force: Boolean = false) {
        if (idle || updateWall != null) return
        if (menu != null || moving != null || (!force && !hasWindowFocus()) || picks.isEmpty() || !prefs.showPicks) {
            resetIdle()
            // No screensaver to show (no films yet, "Günün filmleri" off, a menu left open): the
            // screen is not held on for ever either. After the screensaver's own while, the TV's
            // sleep setting has its say again, once per quiet spell.
            if (prefs.saverHoldMin > 0 && !holdReleaseQueued) {
                holdReleaseQueued = true
                handler.postDelayed(holdRelease, prefs.saverHoldMin * 60000L)
            }
            return
        }
        stopHeroTrailer()
        if (::peek.isInitialized) peek.pause()
        idle = true
        weather(true)
        saverKeys.watch(this, { idle && prefs.saverSound == 1 }) { if (::heroTrailer.isInitialized) heroTrailer else null }
        styleAmbient()
        // Screensaver plays films in cinemas and coming soon, one of each in turn; it starts on the
        // film that was on the screen, so the picture does not jump to another one.
        val onScreen = picks.getOrNull(pickIndex)?.takeIf { it.backdrop.isNotEmpty() }
        // Trailers shown lately wait at the back (SaverMemory).
        val list = (listOfNotNull(onScreen) + SaverMemory.order(prefs, saverFilms())).distinctBy { it.key }
        saverTrailerCount = 0
        if (list.size > 1) {
            savedPicks = picks
            savedIndex = pickIndex
            picks = list
            pickIndex = 0
            showPick()
        }
        content.animate().alpha(0f).setDuration(1400).start()
        for (s in scrims) s.animate().alpha(0.35f).setDuration(1400).start()
        tintTo(0)
        picks.getOrNull(pickIndex)?.let { setAmbient(it) }
        ambient.visibility = View.VISIBLE
        ambient.animate().alpha(1f).setStartDelay(600).setDuration(1200).start()
        if (prefs.saverHoldMin > 0) handler.postDelayed(holdRelease, prefs.saverHoldMin * 60000L)
        schedule()
        Housekeeping.prefetch(this)
        Housekeeping.warmPictures(this)
        // "Sessiz fragman maratonu": the films' trailers, silent, one after another, for half an hour.
        // "Dönüşümlü": a few trailers, a few pictures, in turn.
        val lasts = if (saverLite) 0L else SaverTurn.lasts(prefs.saverStyle, SAVER_TRAILERS_MS)
        saverTrailersUntil = if (lasts > 0) System.currentTimeMillis() + lasts else 0L
        saverTurn = if (prefs.saverStyle == "mix") SaverTurn() else null
        handler.removeCallbacks(saverTrailer)
        if (saverTrailersOn()) handler.postDelayed(saverTrailer, 2_500)
    }

    private var saverTurn: SaverTurn? = null

    private fun saverTrailersOn() = idle && System.currentTimeMillis() < saverTrailersUntil

    /** Fragman sesi "Ses tuşuyla" on the screensaver: the volume keys are the trailer's, not the TV's. */
    private val saverKeys = SaverSoundKeys()

    /**
     * Volume keys on the screensaver: they never wake it. "Ses tuşuyla": the trailer's sound comes
     * in or goes without the TV's volume changing (true: the key is used); else the TV's volume.
     */
    private fun saverVolumeKey(event: KeyEvent): Boolean =
        prefs.saverSound == 1 && saverKeys.onKey(event, if (::heroTrailer.isInitialized) heroTrailer else null)

    /** The film on the screensaver plays its trailer: silent, 720p (light for the TV), full screen. */
    private fun startSaverTrailer() {
        if (!saverTrailersOn() || !::heroTrailer.isInitialized) return
        val p = picks.getOrNull(pickIndex) ?: return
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
            val pic = ((if (backA.alpha >= backB.alpha) backA else backB).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            card.show(p, pic, inList(p), ambientTag.text.toString())
            ambient.animate().cancel()
            ambient.animate().alpha(0f).setStartDelay(0).setDuration(450).start()
        }
        // Which film plays: its name stays small in the corner while the trailer is up.
        (saverTag ?: SaverNowTag(this, ui).also { t ->
            frame.addView(t, FrameLayout.LayoutParams(-1, -1))
            saverTag = t
        }).prepare(p, ambientTag.text.toString())
        // Fragman sesi (Ayarlar › Ekran koruyucu): silent, on the volume key, or with sound.
        val mode = prefs.saverSound
        heroTrailer.sound = mode == 2 || saverKeys.heard
        heroTrailer.soundOnKey = mode == 1 && !saverKeys.heard
        // Full screen in the screensaver: 2K on a 4K screen (720p looked blurry, 9 Aralık).
        heroTrailer.height = HeroTrailer.fullScreen(this)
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
        if (::boost.isInitialized) boost.animate().alpha(if (on) 0f else boostLevel).setDuration(if (on) 900L else 600L).start()
        if (on) for (s in scrims) s.animate().alpha(0f).setDuration(900).start()
        // The full-screen trailer's way out brings the home screen back: not while the screensaver runs.
        if (!on) {
            content.animate().cancel()
            content.animate().alpha(0f).setDuration(300).start()
            for (s in scrims) s.animate().alpha(0.35f).setDuration(600).start()
        }
    }

    /** Screensaver clock size and weather, as chosen in the settings. */
    private fun styleAmbient() {
        ambientClock.visibility = if (prefs.saverClock == 0) View.GONE else View.VISIBLE
        val big = prefs.saverClock == 2
        ambientClock.scaleX = if (big) 1.6f else 1f
        ambientClock.scaleY = ambientClock.scaleX
        val w = prefs.saverWeather && prefs.weather && tempView.text.isNotEmpty()
        ambientWeather.visibility = if (w) View.VISIBLE else View.GONE
        if (w) {
            ambientTemp.text = tempView.text
            if (Fx.weatherIcon != 0) {
                ambientWeatherIcon.setImageResource(Fx.weatherIcon)
                liveIcon(ambientWeatherIcon, Fx.weatherIcon)
            }
        }
        // A big clock needs room so the weather moves left of it.
        (ambientWeather.layoutParams as LinearLayout.LayoutParams).rightMargin = ui.u(if (big) 110 else 40)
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

    private fun exitIdle() {
        // Woken during a trailer: it was cut short and rests longer.
        if (::heroTrailer.isInitialized && heroTrailer.active) markSaverTrailer(cut = true)
        saverCard?.hide(now = true)
        saverTag?.hide(now = true)
        idle = false
        saverKeys.unwatch(this)
        handler.removeCallbacks(saverTrailer)
        saverTrailersUntil = 0L
        if (::heroTrailer.isInitialized) {
            heroTrailer.stop()
            heroTrailer.height = HeroTrailer.fullScreen(this)
        }
        saverKeys.reset()
        Housekeeping.stopPrefetch()
        holdScreen()
        savedPicks?.let {
            picks = it
            pickIndex = savedIndex.coerceIn(0, maxOf(0, it.size - 1))
            savedPicks = null
            showPick()
        }
        weather(true)
        for (s in scrims) s.animate().alpha(1f).setDuration(500).start()
        boost.animate().alpha(boostLevel).setDuration(500).start()
        if (!wakeUp()) {
            content.animate().alpha(1f).setDuration(500).start()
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
        val logoWidth = ui.u(700)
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
     * saved (yesterday's) list then counted as fresh for three hours. Asked again when the internet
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
                Net.bitmap("https://image.tmdb.org/t/p/w500" + logo, logoWidth, false)
                    ?.takeIf { !Img.isDark(it) }
                    ?.let { got[logo] = it }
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
                refreshPlatforms()
                mine = have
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
                val bmp = Net.bitmap("https://image.tmdb.org/t/p/w500" + logo, logoWidth, false)?.takeIf { !Img.isDark(it) } ?: continue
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
        if (savedPicks != null) {
            // The screensaver is showing cinema films; swap in after it ends.
            savedPicks = next
            savedIndex = if (pinPick() != null || next.isEmpty()) 0 else heroStart % next.size
            return
        }
        picks = next
        // Each start of the TV begins on another film; a featured film (admin page) or the one left
        // half way always comes first.
        pickIndex = if (pinPick() != null || leftFirst || next.isEmpty()) 0 else heroStart % next.size
        showPick()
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
            left >= 60 -> "${left / 60} sa ${left % 60} dk kaldı"
            left > 0 -> "$left dk kaldı"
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
        val m = Regex(":(\\d+):(\\d+)$").find(last)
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
    private fun scoreLine(p: Pick): String {
        val bits = ArrayList<String>()
        if (p.imdb > 0) bits.add(String.format(tr, "IMDb %.1f", p.imdb))
        if (p.year.isNotEmpty()) bits.add(p.year)
        return bits.joinToString("  ·  ")
    }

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
        val finished = entries.filter { it.finishedAt > 0 && it.playedAt >= since }.take(40).map { it.pick }
        val favorites = ForYou.favorites(loved + finished, entries.filter { it.pick.key in disliked }.map { it.pick })
        // The favourite people's other work, from TMDB once a day (the first three).
        val now = System.currentTimeMillis()
        if (favorites.isNotEmpty() && !forYouFetching && now - forYouWorksAt > 20 * 3600_000L) {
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
                    if (got.isNotEmpty()) { forYouWorks = got; forYouWorksAt = System.currentTimeMillis() }
                    forYouSig = "-"
                    refreshForYou()
                    showTopRows()
                }
            }.start()
        }
        val skip = skipNow + entries.map { it.pick.key } + prefs.watchlist.map { it.key }
        val pool = (allPicks + top10 + top10tv + cinema + genrePools.flatMap { it.second } + platformList + localList)
            .filter { !Remote.isHidden(it) && (daysUntil(it.release) ?: 0) <= 0 }
        val list = ForYou.rank(
            pool, Taste.cached(this), favorites, loved, finished, forYouWorks, skip,
            rating = { p -> p.imdb.takeIf { it > 0 } ?: TmdbDiscover.score["${p.kind}:${p.id}"] ?: 0.0 },
            fatigue = Taste.fatigue(this),
            rising = Taste.rising(this)
        ).filter { !Remote.isHidden(it.pick) }
        val sig = list.joinToString("|") { it.pick.key + it.short }
        if (sig == forYouSig) return
        forYouSig = sig
        forYou = list
        forYouWhy = list.associate { it.pick.key to it.long }
        forYouRow.removeAllViews()
        for (o in list) forYouRow.addView(posterCard(o.pick, "foryou", "", o.short))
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
            Perf.later("own-$slot") {
                OwnRows.films(applicationContext, slot, row) { films ->
                    val list = films.filter { !Remote.isHidden(it) && it.poster.isNotEmpty() && it.key !in prefs.watched && it.key !in prefs.disliked.keys }.take(20)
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
        for (p in films) cards.addView(posterCard(p, slot, "", scoreLine(p)))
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
        val follow = Follow.works(this)
            .filter { !Remote.isHidden(it.pick) && it.pick.key !in prefs.disliked.keys && it.pick.key !in prefs.watched }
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
        Perf.later("special-day") {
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
                    for (p in list) specialRow.addView(posterCard(p, "special", "", scoreLine(p)))
                    showTopRows()
                }
            }
            show(SpecialDays.kept(this, day))
            SpecialDays.refresh(this, day)?.let { show(it) }
        }
    }

    /** Films like the liked ones (their own "similar" lists), not watched, turned down or liked already. */
    private fun refreshLike() {
        val liked = prefs.liked.keys
        val pool = (allPicks + top10 + top10tv + cinema + genrePools.flatMap { it.second } + platformList + localList + history)
        val seen = HashSet<String>()
        val out = ArrayList<Pick>()
        for (p in pool) {
            if (p.key !in liked || !seen.add(p.key)) continue
            for (s in p.similar) if (s.poster.isNotEmpty() && s.key !in skipNow && s.key !in liked) out.add(s)
        }
        likeList = out.distinctBy { it.key }.take(14)
        likeRow.removeAllViews()
        for (p in likeList) likeRow.addView(posterCard(p, "like", "", scoreLine(p)))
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
        val chosen = if (mine.isEmpty()) valid else valid.filter { it.provider in mine }.ifEmpty { valid }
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
            val w = ui.u(700)
            Thread {
                val bmp = Net.bitmap("https://image.tmdb.org/t/p/w500" + m.logo, w, false)?.takeIf { !Img.isDark(it) }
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
        (progress.getChildAt(1) as? TextView)?.text = "${pickIndex + 1} / ${picks.size}"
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

    /**
     * What the screensaver plays: films in cinemas and coming soon, films that came out on this
     * day in earlier years, both in turn ("mix"), or empty to keep today's films.
     */
    private fun saverFilms(): List<Pick> {
        // Never the trailer of what is all watched ("KAÇIRMA" stood over a film just finished, 23 Aralık).
        val watched = prefs.watched
        return (countdownFilms() + saverRest()).distinctBy { it.key }.filterNot { WatchMarks.seen(playback, watched, it) }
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
            tags.getOrPut(o.pick.key) { "SENİN İÇİN" + (o.short.takeIf { it.isNotBlank() && it.length <= 34 }?.let { "  ·  " + it.uppercase(tr) } ?: "") }
            o.pick
        }
        val coming = digitalList.filter(::ok).take(12).onEach { p ->
            val d = daysUntil(p.digital) ?: 0
            val day = when (d) {
                0 -> "BUGÜN"
                1 -> "YARIN"
                else -> releaseLabel(p.digital).uppercase(tr)
            }
            val where = PlatformCatalog.validNames(p.where).take(2).joinToString(", ").uppercase(tr)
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
                tags.getOrPut(p.key) { "KAÇIRMA  ·  " + g.uppercase(tr) }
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
        val on = prefs.showPicks && (prefs.autoRotate || idle)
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
        handler.postDelayed(rotate, rotateMs)
        startProgress()
    }

    private fun next() {
        if (picks.isEmpty()) return
        pickIndex = (pickIndex + 1) % picks.size
        showPick()
    }

    /**
     * After a few seconds on a film, its picture turns into its trailer without sound; the film
     * stays until the trailer ends (Ayarlar › Görünüm). Not on weak TVs, nor in the screensaver.
     */
    /**
     * While the trailer plays the shades over the picture lighten, so it shows in full colour:
     * only the side and the bottom behind the text stay (lighter), the vignette and the top go.
     */
    /** Our subtitles on the full-screen trailer: not on a dubbed one, nor one with Turkish words in its picture. */
    private fun heroCaptionsAllowed(key: String?, p: Pick?): Boolean {
        val label = p?.trailers?.firstOrNull { it.key == key }?.label?.lowercase(tr).orEmpty()
        return "dubla" !in label && "altyaz" !in label && "türkçe" !in label
    }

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

    private fun trailerLight(on: Boolean) {
        if (scrims.size < 4) return
        val (vignette, left, bottom, top) = scrims
        val time = if (on) 1400L else 600L
        vignette.animate().alpha(if (on) 0f else 1f).setDuration(time).start()
        // Rain or snow only over the still picture: a trailer plays clean.
        if (::weatherLayer.isInitialized) {
            weather(!on)
        }
        top.animate().alpha(if (on) 0.3f else 1f).setDuration(time).start()
        left.animate().alpha(if (on) 0.7f else 1f).setDuration(time).start()
        bottom.animate().alpha(if (on) 0.8f else 1f).setDuration(time).start()
        if (::boost.isInitialized) boost.animate().alpha(if (on) 0f else boostLevel).setDuration(time).start()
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
        if (prefs.heroTrailer && !Fx.lite) handler.postDelayed(trailerDelay, HERO_TRAILER_DELAY_MS)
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

    private fun showPick() {
        val p = picks.getOrNull(pickIndex) ?: return
        if (::heroTrailer.isInitialized) heroTrailer.stop()
        queueHeroTrailer()
        handler.removeCallbacks(saverTrailer)
        if (saverTrailersOn()) {
            if (saverTurn?.trailers != false) handler.postDelayed(saverTrailer, 1_500) else saverTurn?.picture()
        }
        buildProgress()
        schedule()
        loadBackdrop(pickIndex)
        buttons.visibility = View.VISIBLE
        if (idle) {
            for (v in listOf(ambientTitle, ambientMeta, ambientLine)) v.animate().alpha(0f).setDuration(400).start()
            ambientTitle.postDelayed({
                setAmbient(p)
                for (v in listOf(ambientTitle, ambientMeta, ambientLine)) v.animate().alpha(1f).setDuration(800).start()
            }, 420)
        }
        val bind = {
            tagView.text = when {
                p.key == resumeKey -> "KALDIĞIN YERDEN"
                p.key in pinFilmKeys -> "LEXIA SEÇKİSİ"
                shortEvening() && !p.isSeries && p.runtime in 1..SHORT_MIN -> "BU AKŞAM İÇİN KISA"
                p.key == moodFilmKey && pickIndex != 0 -> "HAVAYA GÖRE"
                // The platform's name is on the coloured badge under the title.
                p.provider.isNotEmpty() -> arrivedTag(p)
                p.isSeries -> "HAFTANIN DİZİLERİ"
                "cinema" in prefs.heroKinds && cinema.any { it.key == p.key } -> "ŞU AN SİNEMADA"
                pickIndex == 0 -> "GÜNÜN FİLMİ"
                else -> "BU HAFTA ÖNE ÇIKANLAR"
            }
            val logo = logos[p.logo]
            if (logo != null) {
                logoView.setImageBitmap(logo)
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
            val inCinema = cinema.any { it.key == p.key }
            ui.setWhere(whereView, when {
                p.provider.isNotEmpty() -> p.provider
                inCinema -> ""
                p.where.isNotEmpty() -> p.where.first()
                else -> null
            })
            val parts = ArrayList<String>()
            if (p.year.isNotEmpty()) parts.add(p.year)
            if (p.runtime > 0) parts.add(if (p.runtime >= 60) "${p.runtime / 60} sa ${p.runtime % 60} dk" else "${p.runtime} dk")
            if (p.genres.isNotEmpty()) parts.add(p.genres.joinToString(", "))
            metaView.text = if (parts.isNotEmpty() && p.imdb > 0) parts.joinToString("   ·   ")
            else p.meta.replace("  ·  ", "   ·   ")
            whyView.text = if (shortEvening() && !p.isSeries && p.runtime in 1..SHORT_MIN && p.key !in pinFilmKeys)
                "Yarın iş var: bu akşam ${shortTime(p.runtime)} biten bir film." else p.reason
            whyView.visibility = if (p.reason.isEmpty()) View.GONE else View.VISIBLE
            descView.text = p.overview
            val resuming = p.key == resumeKey
            resumeBtn.visibility = if (resuming) View.VISIBLE else View.GONE
            if (resuming) resumeBtn.text = resumeLabel(p)
            trailerBtn.visibility = if (p.trailer.isEmpty()) View.GONE else View.VISIBLE
            updateListBtn()
            // What is on screen: the slogan, one line of facts, İzle (or Devam et), Fragman when there is one.
            taglineView.text = p.tagline
            taglineView.visibility = if (p.tagline.isBlank()) View.GONE else View.VISIBLE
            metaView.text = p.details(1).ifBlank { p.meta.replace("  ·  ", "   ·   ") }
            heroPlay.text = if (resuming) "Devam et" else "İzle"
            heroTrailerRound.visibility = if (p.trailer.isEmpty()) View.GONE else View.VISIBLE
            HomeLook.tintTitle(titleView, filmColor())
        }
        heroText.animate().cancel()
        heroText.animate().alpha(0f).translationY(ui.uf(10)).setDuration(240).withEndAction {
            bind()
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

    /** Segmented bar: one per film, the current one fills until the next film. */
    /** One thin bar that fills until the next film, and a "3 / 20" counter. */
    private fun buildProgress() {
        progress.removeAllViews()
        progressFill = null
        if (picks.size < 2) return
        val track = FrameLayout(this)
        track.background = ui.round(Color.argb(70, 255, 255, 255), 3)
        track.clipToOutline = true
        val fill = View(this)
        fill.background = ui.round(filmFill, 3)
        fill.pivotX = 0f
        fill.scaleX = 0f
        track.addView(fill, ui.fl(ui.match, ui.match))
        progress.addView(track, ui.ll(ui.u(120), ui.u(4)))
        val count = ui.text("${pickIndex + 1} / ${picks.size}", 17, C.TEXT2, 600)
        count.fontFeatureSettings = "tnum"
        progress.addView(count, ui.ll(ui.wrap, ui.wrap, left = 14))
        progressFill = fill
    }

    private fun startProgress() {
        progressAnim?.cancel()
        val fill = progressFill ?: return
        if (!prefs.autoRotate && !idle) {
            fill.scaleX = 1f
            return
        }
        val a = ObjectAnimator.ofFloat(fill, View.SCALE_X, 0f, 1f)
        a.duration = rotateMs
        a.interpolator = LinearInterpolator()
        a.start()
        progressAnim = a
    }

    private fun loadBackdrop(index: Int) {
        val p = picks.getOrNull(index) ?: return
        imageToken += 1
        val token = imageToken
        val cached = backdrops[p.backdrop]
        if (cached != null) {
            showBackdrop(cached)
            prefetch(index + 1)
            return
        }
        // A small copy comes first and shows as soft colour; the sharp picture then settles over it.
        var sharp = false
        if (p.backdrop.isNotEmpty()) Thread {
            val small = Net.bitmap("https://image.tmdb.org/t/p/w300${p.backdrop}", 300, true)?.let { Fx.soften(it) }
            runOnUiThread {
                if (small != null && !sharp && token == imageToken) {
                    showBackdrop(small)
                    // The sharp one, when it comes, fades over this without another cut.
                    softToken = token
                }
            }
        }.start()
        fetchBackdrop(p.backdrop) { bmp ->
            sharp = true
            if (token == imageToken && bmp != null) showBackdrop(bmp)
            prefetch(index + 1)
        }
    }

    /** The film whose soft placeholder is on screen, so its sharp picture fades in without a cut. */
    private var softToken = -1

    private fun prefetch(index: Int) {
        if (picks.isEmpty()) return
        val p = picks[index % picks.size]
        if (!backdrops.containsKey(p.backdrop)) fetchBackdrop(p.backdrop) { }
    }

    private fun fetchBackdrop(path: String, done: (Bitmap?) -> Unit) {
        if (path.isEmpty()) {
            done(null)
            return
        }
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
                done(bmp)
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
        if (front == null || idle) {
            if (dip != null) {
                // The screensaver came in the middle of a dip: that one is over, the dark lifts.
                dip = null
                blackout.animate().cancel()
                blackout.animate().alpha(0f).setDuration(380).start()
            }
            reveal(bmp)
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
        // How bright the picture is where the words sit (left and bottom).
        val light = Fx.brightness(bmp, 0f, 0.3f, 0.6f, 1f)
        boostLevel = ((light - 0.36f) / 0.26f).coerceIn(0f, 1f)
        if (!idle) boost.animate().alpha(boostLevel).setDuration(700).start()
        val c = Fx.accent(bmp)
        filmTint = if (c == 0) 0 else Color.argb(120, Color.red(c), Color.green(c), Color.blue(c))
        // A pale version on the bar so it still reads as white-ish light, not a coloured stripe.
        filmFill = if (c == 0) Color.WHITE else Fx.blend(c, Color.WHITE, 0.35f)
        progressFill?.background = ui.round(filmFill, 3)
        if (currentFocus?.let { it.parent === buttons } == true) tintTo(filmTint)
        // The name, İzle and a chosen top-bar button take the new film's light.
        if (::heroPlay.isInitialized) {
            HomeLook.stylePlay(ui, heroPlay, c)
            if (titleView.visibility == View.VISIBLE) HomeLook.tintTitle(titleView, c)
        }
        currentFocus?.takeIf { isInBar(it) }?.let { HomeLook.ring(ui, it, c, true) }
    }

    /** The film on screen's own colour (opaque), 0 when its picture has none. */
    private fun filmColor(): Int = if (filmTint == 0) 0 else Color.rgb(Color.red(filmTint), Color.green(filmTint), Color.blue(filmTint))

    /** İzle on the film of the day: on from where it was left, else its sources; a film only in cinemas, its page. */
    private fun playHero(p: Pick) {
        when {
            p.key == resumeKey -> resume(p)
            cinema.any { it.key == p.key } && p.provider.isEmpty() && p.where.isEmpty() -> openDetail(p, null, null, full = true)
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
        // The rows' poster picture stays above the film of the day's (TV, 1 Aralık: the last film's
        // picture covered it, so the rows showed the wrong film behind).
        if (::peek.isInitialized) peek.raise()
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
            if (::ambientWeatherIcon.isInitialized) ambientWeatherIcon else null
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
        dateText.text = smartLine(c).uppercase(tr)
    }

    /**
     * The line under the greeting says what matters most today: tonight's plan, a followed
     * series' new episode, or else the date and the weather in a word.
     */
    private fun smartLine(c: Calendar): String {
        MovieNight.get(prefs)?.takeIf { it.at > System.currentTimeMillis() }?.let { plan ->
            return "${MovieNight.day(plan.at)}  ·  ${plan.film.title}"
        }
        prefs.watchlist.firstOrNull { p -> episodeToday(p) != null }?.let { p ->
            val n = Episodes.of(p)
            return "Bugün ${n?.let { Episodes.what(it).lowercase(tr) } ?: "yeni bölüm"}  ·  ${p.title}"
        }
        val day = SimpleDateFormat("d MMMM EEEE", tr).format(c.time)
        val w = if (prefs.weather && tempView.text.isNotEmpty() && weatherCode >= 0) "  ·  ${weatherWord(weatherCode)}, ${tempView.text}" else ""
        return day + w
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
            Dialogs.message(this, "LeXia az önce kapandı", "Bu yazının fotoğrafını atarsan sebebi düzeltilir.\n\n$text", primary = "Kapat")
        }, 1200L)
    }

    override fun onResume() {
        super.onResume()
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
        grain?.visibility = if (Fx.rich) View.VISIBLE else View.GONE
        NightSleep.schedule(this)
        Fx.zoomReset(frame)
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
        hero.visibility = if (prefs.showPicks) View.VISIBLE else View.GONE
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
            handler.post(updateCheck)
        }
        handler.removeCallbacks(remoteTick)
        remoteState = Remote.sig()
        handler.postDelayed(remoteTick, 5 * 60 * 1000L)
        if (Remote.mustUpdate()) showUpdateWall()
        if (Saver.previewRequested) {
            // "Şimdi önizle" in the settings: start the screensaver as soon as we are back.
            Saver.previewRequested = false
            handler.postDelayed({ enterIdle(force = true) }, 700)
        } else if (prefs.setupDone && !setupShown) {
            // Only while the home screen is really in front, so the card isn't missed.
            handler.postDelayed({ if (!isFinishing && !idle && hasWindowFocus()) WhatsNew.maybeShow(this, ui, prefs) }, 1500)
        }
    }

    /** Up for 20 seconds on screen: LeXia opens fine, the crash shield's count goes back to zero. */
    private val healthy = Runnable { Guard.ok(this) }

    private val exploreWarm = Runnable { ExploreActivity.warm(this) }
    private val yerliWarm = Runnable { YerliTv.warm(this) }
    private val sourcesWarm = Runnable { Housekeeping.warmSources(this) }
    private val risingWarm = Runnable { Perf.later("rising") { TmdbDiscover.loadRising() } }
    private val weekendToday = Runnable {
        if (!isFinishing && hasWindowFocus()) WeekendActivity.todayOnce(this)?.let {
            Glass.toast(this, "Bugünkü programın: $it", long = true)
        }
    }

    /**
     * TVs with 2 GB of memory or less: offer Hafif mod once (never turned on by itself). Waits until
     * nothing else is on screen (the Yenilikler card, a menu), the screen saver is not running.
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
            "Bu TV'nin belleği az. Hafif mod eğilme, ışık ve bulanık cam efektlerini kapatır; " +
                "LeXia daha akıcı gezer. İstediğin zaman Ayarlar › Hız ve bakım › Hafif mod'dan değiştirebilirsin."
        ) {
            prefs.lite = true
            Fx.lite = true
            recreate()
        }
    }

    override fun onPause() {
        super.onPause()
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
        if (::peek.isInitialized) peek.pause()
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
